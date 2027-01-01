/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest;

import static net.wurstclient.gametest.WurstClientTestHelper.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestClientLevelContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldBuilder;
import net.fabricmc.fabric.impl.client.gametest.TestSystemProperties;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.wurstclient.gametest.tests.*;
import net.wurstclient.util.Anim;
import net.wurstclient.util.BeastColors;

public class WurstTest implements FabricClientGameTest
{
	public static final Logger LOGGER = LoggerFactory.getLogger("Wurst Test");
	
	/** Ticks per second while the in-world tests run (vanilla: 20). */
	public static final int TICK_RATE = 60;
	
	/**
	 * {@code -Dwurst.test.only=mace,scaffold} ({@code gametest mace scaffold}):
	 * only the tests whose class name contains one of these, ignoring case.
	 * Unset: all of them. The title screen, world and inventory checks always
	 * run - everything else builds on them - except the world ones when only
	 * anticheat servers are picked (see isAnticheatOnly).
	 */
	private static final List<String> ONLY = Arrays
		.stream(System.getProperty("wurst.test.only", "")
			.toLowerCase(Locale.ROOT).split(","))
		.map(String::trim).filter(s -> !s.isEmpty()).toList();
	
	private static int selectedRun;
	
	public static final boolean IS_MOD_COMPAT_TEST =
		System.getProperty("wurst.test.withMods") != null;
	
	@Override
	public void runTest(ClientGameTestContext context)
	{
		if(!TestSystemProperties.DISABLE_NETWORK_SYNCHRONIZER)
			throw new RuntimeException("Network synchronizer is not disabled");
		
		LOGGER.info("Starting Wurst Client GameTest");
		// the same shade of red in every screenshot
		BeastColors.freezeWave();
		// and no animation caught halfway
		Anim.setInstant(true);
		if(!ONLY.isEmpty())
			LOGGER.info("Only running tests matching {}", ONLY);
			
		// Real anticheat servers (gradle/anticheat.gradle), one at a time:
		// two at once (plus the client, Gradle, maybe an IDE) made the test
		// machine page, and the servers stalled for seconds. The first one
		// was started when the game launched (AnticheatServers), so it's up
		// by the time the singleplayer tests are done.
		List<AnticheatServer> servers = AnticheatServers.get();
		if(!servers.isEmpty() && !servers.get(0).isStarted())
			startServer(servers.get(0));
		
		try
		{
			runAllTests(context, servers);
			
		}finally
		{
			servers.forEach(AnticheatServer::stop);
		}
		
		// a typo shouldn't look like a pass
		if(!ONLY.isEmpty() && selectedRun == 0)
			throw new RuntimeException("No test matches " + ONLY);
		
		LOGGER.info("Test complete");
	}
	
	private void runAllTests(ClientGameTestContext context,
		List<AnticheatServer> servers)
	{
		hideSplashTexts(context);
		waitForTitleScreenFade(context);
		
		LOGGER.info("Reached title screen");
		assertScreenshotEquals(context, "title_screen",
			"https://i.imgur.com/xSAHDXr.png");
		
		if(isSelected("AltManagerTest"))
			AltManagerTest.testAltManagerButton(context);
		if(isSelected("VanillaSpoofTest"))
		{
			VanillaSpoofTest.testTranslationSpoof(context);
			VanillaSpoofTest.testPacketFilter(context);
		}
		
		// Up and idle before the singleplayer world: two servers still
		// booting while that world shut down deadlocked the test harness
		// (Fabric's tick phaser vs. the integrated server's halt, a race that
		// a busy CPU makes likely).
		if(!servers.isEmpty())
			servers.get(0).awaitSettled();
			
		// Only anticheat tests selected (gametest grim/intave/anticheat): no
		// singleplayer world. They don't use it, and closing it moments after
		// it was created hit that same deadlock in 3 of 5 such runs
		// (2026-10-15).
		// a failure doesn't keep the rest from running; the run fails at the
		// end (one chance-based pearl catch below its 3 of 5 cost a whole
		// sweep, 2026-11-04)
		ArrayList<String> failures = new ArrayList<>();
		if(isAnticheatOnly())
			LOGGER.info("Only anticheat tests selected - no test world");
		else
			try
			{
				testInNewWorld(context);
			}catch(RuntimeException | AssertionError e)
			{
				LOGGER.error("The in-world tests failed", e);
				failures.add("in-world: " + e.getMessage());
			}
		
		// joins each server like a player, at the normal 20 ticks/s
		for(int i = 0; i < servers.size(); i++)
		{
			AnticheatServer server = servers.get(i);
			if(i > 0)
			{
				servers.get(i - 1).stop();
				startServer(server);
				server.awaitSettled();
			}
			if(isSelected("AnticheatTest" + server.getName()))
				try
				{
					new AnticheatTest(context, server).run();
				}catch(RuntimeException | AssertionError e)
				{
					LOGGER.error("{} failed", server.getName(), e);
					failures.add(server.getName() + ": " + e.getMessage());
				}
		}
		if(!failures.isEmpty())
			throw new RuntimeException(String.join("; ", failures));
	}
	
	private static void startServer(AnticheatServer server)
	{
		LOGGER.info("Starting the {} server", server.getName());
		server.start();
	}
	
	private void testInNewWorld(ClientGameTestContext context)
	{
		LOGGER.info("Creating test world");
		TestWorldBuilder worldBuilder = context.worldBuilder();
		worldBuilder.adjustSettings(creator -> {
			String mcVersion = SharedConstants.getCurrentVersion().name();
			creator.setName("E2E Test " + mcVersion);
			creator.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
			creator.getGameRules().set(GameRules.SEND_COMMAND_FEEDBACK, false,
				null);
			applyFlatPresetWithSmoothStone(creator);
		});
		
		try(TestSingleplayerContext spContext = worldBuilder.create())
		{
			testInWorld(context, spContext);
			LOGGER.info("Exiting test world");
		}
	}
	
	/**
	 * Whether every -Dwurst.test.only term only picks anticheat servers
	 * (their tests are AnticheatTestGrim/-Intave, see AnticheatServers).
	 */
	private static boolean isAnticheatOnly()
	{
		return !ONLY.isEmpty() && ONLY.stream().allMatch(
			s -> Stream.of("grim", "intave", "vanilla", "windfall", "shard")
				.anyMatch(n -> ("anticheattest" + n).contains(s)));
	}
	
	private void testInWorld(ClientGameTestContext context,
		TestSingleplayerContext spContext)
	{
		TestInput input = context.getInput();
		TestClientLevelContext world = spContext.getClientLevel();
		TestServerContext server = spContext.getServer();
		
		// Disable chunk fade
		context.runOnClient(mc -> mc.options.chunkSectionFadeInTime().set(0.0));
		
		// Make sure RecordingMode isn't hiding the HUD. Without this, every
		// screenshot comparison would fail on a machine that happens to have
		// OBS or a similar program running.
		runWurstCommand(context, "setmode RecordingMode mode off");
		context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
		
		runCommand(server, "time set noon");
		runCommand(server, "tp 0 -57 0");
		runCommand(server, "fill ~ ~-3 ~ ~ ~-1 ~ smooth_stone");
		runCommand(server, "fill ~-12 ~-3 ~10 ~12 ~9 ~10 smooth_stone");
		
		LOGGER.info("Loading chunks");
		context.waitTicks(2);
		// The wall has to reach the client before the chunks count as drawn:
		// with the performance mods the screenshot was taken now and then
		// before the wall's block updates arrived (the template got recorded
		// without it).
		context.waitFor(mc -> mc.level.getBlockState(new BlockPos(0, -55, 10))
			.is(Blocks.SMOOTH_STONE), 100);
		world.waitForChunksRender();
		
		assertScreenshotEquals(context, "in_game",
			"https://i.imgur.com/EfzN9Cd.png");
		
		LOGGER.info("Recording debug menu");
		input.pressKey(GLFW.GLFW_KEY_F3);
		context.takeScreenshot("debug_menu");
		input.pressKey(GLFW.GLFW_KEY_F3);
		
		LOGGER.info("Checking for broken mixins");
		MixinEnvironment.getCurrentEnvironment().audit();
		
		LOGGER.info("Opening inventory");
		input.pressKey(GLFW.GLFW_KEY_E);
		assertScreenshotEquals(context, "inventory",
			"https://i.imgur.com/LyQ5FSD.png");
		input.pressKey(GLFW.GLFW_KEY_ESCAPE);
		
		runWurstCommand(context,
			"setmode WurstLogo visibility only_when_outdated");
		runWurstCommand(context, "setcheckbox HackList animations off");
		
		// Faster ticks, faster tests. Everything below waits in ticks, and the
		// per-frame aim runs on GameClock (ticks, not real time), so it turns
		// the same per tick. (The test client runs at most one tick per frame,
		// so above the frame rate this is "as fast as it renders".)
		runCommand(server, "tick rate " + TICK_RATE);
		
		// the slowest and most fragile ones first
		run(new MaceTriggerTest(context, spContext));
		run(new ScaffoldWalkHackTest(context, spContext));
		
		run(new InGameMenuTest(context, spContext));
		run(new ClickGuiTest(context, spContext));
		run(new RecordingModeTest(context, spContext));
		run(new KeyPresserTest(context, spContext));
		run(new PacketBudgetTest(context, spContext));
		run(new AimAssistComboTest(context, spContext));
		run(new AimAssistTurningTest(context, spContext));
		
		// TODO: Open ClickGUI and Navigator
		
		// Test Wurst hacks
		run(new AutoMineHackTest(context, spContext));
		run(new FreecamHackTest(context, spContext));
		run(new NoFallHackTest(context, spContext));
		run(new NoWeatherHackTest(context, spContext));
		run(new RestockHackTest(context, spContext));
		run(new XRayHackTest(context, spContext));
		run(new PortedFeaturesTest(context, spContext));
		run(new PacketThreadsTest(context, spContext));
		run(new AntiHideTest(context, spContext));
		run(new AutoQueueTest(context, spContext));
		
		// Test Wurst commands
		run(new CopyItemCmdTest(context, spContext));
		run(new GiveCmdTest(context, spContext));
		run(new ModifyCmdTest(context, spContext));
		
		// TODO: Test more Wurst features
		
		// Test special cases
		run(new PistonTest(context, spContext));
		
		if(!inWorldFailures.isEmpty())
			throw new RuntimeException(String.join("; ", inWorldFailures));
	}
	
	private static boolean isSelected(String testName)
	{
		if(ONLY.isEmpty())
			return true;
		
		String name = testName.toLowerCase(Locale.ROOT);
		boolean selected = ONLY.stream().anyMatch(name::contains);
		if(selected)
			selectedRun++;
		return selected;
	}
	
	/** In-world tests that failed; the rest still ran. */
	private static final ArrayList<String> inWorldFailures = new ArrayList<>();
	
	private static void run(SingleplayerTest test)
	{
		String name = test.getClass().getSimpleName();
		if(!isSelected(name))
			return;
		
		try
		{
			test.run();
		}catch(RuntimeException | AssertionError e)
		{
			LOGGER.error("{} failed", name, e);
			inWorldFailures.add(name + ": " + e.getMessage());
		}
	}
	
	// because the grass texture is randomized and smooth stone isn't
	private void applyFlatPresetWithSmoothStone(WorldCreationUiState creator)
	{
		FlatLevelGeneratorSettings config = ((FlatLevelSource)creator
			.getSettings().selectedDimensions().overworld()).settings();
		
		List<FlatLayerInfo> layers =
			List.of(new FlatLayerInfo(1, Blocks.BEDROCK),
				new FlatLayerInfo(2, Blocks.DIRT),
				new FlatLayerInfo(1, Blocks.SMOOTH_STONE));
		
		creator.updateDimensions(
			(drm, dorHolder) -> dorHolder.replaceOverworldGenerator(drm,
				new FlatLevelSource(config.withBiomeAndLayers(layers,
					config.structureOverrides(), config.getBiome()))));
	}
}
