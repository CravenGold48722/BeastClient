/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest.tests;

import java.lang.reflect.Field;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.StringDecomposer;
import net.minecraft.world.entity.Display.TextDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.WurstClient;
import net.wurstclient.gametest.SingleplayerTest;
import net.wurstclient.hacks.AntiHideHack;
import net.wurstclient.mixinterface.IChatComponent;

/**
 * AntiHide against what a real /hide plugin sends (UltimateDonutSMP-V2): the
 * player's own ID with another name, a team that switches the name tag off
 * and a scrambled text display instead. Asks Mojang about two well-known
 * accounts, like it does in a real game.
 */
public final class AntiHideTest extends SingleplayerTest
{
	private static final UUID NOTCH =
		UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
	private static final UUID JEB =
		UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
	private static final String ALIAS = "xK3aB9_qRt";
	private static final int HIDDEN_ID = 990001;
	private static final int OPEN_ID = 990002;
	private static final int NPC_ID = 990003;
	
	/** What's drawn; scrambled characters are '?', null = nothing. */
	private record Look(String name, String tag, String tab, String display,
		String skin)
	{}
	
	private Vec3 home;
	
	public AntiHideTest(ClientGameTestContext context,
		TestSingleplayerContext spContext)
	{
		super(context, spContext);
	}
	
	@Override
	protected void runImpl()
	{
		logger.info("Testing AntiHide");
		home = context.computeOnClient(mc -> mc.player.position());
		runCommand("tp @s " + home.x + " " + home.y + " " + home.z + " 0 0");
		
		try
		{
			testReveal();
			testChat();
			testNamesOnDisplays();
			testMadeUpId();
			testNpc();
			
		}finally
		{
			runWurstCommand("t AntiHide off");
			runCommand("kill @e[type=text_display]");
			runCommand("team remove udsh_069a79f444e");
			context.runOnClient(mc -> mc.getConnection().handleRemoveEntities(
				new ClientboundRemoveEntitiesPacket(HIDDEN_ID, OPEN_ID,
					NPC_ID)));
			clearChat();
			clearToasts();
			context.runOnClient(
				mc -> mc.gui.setOverlayMessage(Component.empty(), false));
			context.waitTicks(7);
		}
	}
	
	private void testReveal()
	{
		join(HIDDEN_ID, NOTCH, ALIAS, -1);
		join(OPEN_ID, JEB, "jeb_", 1);
		runCommand("team add udsh_069a79f444e");
		runCommand("team modify udsh_069a79f444e nametagVisibility never");
		runCommand("team join udsh_069a79f444e " + ALIAS);
		runCommand("team join udsh_069a79f444e Notch");
		summonDisplay(-1, "{text:\"" + ALIAS + "\",obfuscated:true}");
		context.waitTicks(20);
		
		Look before = look(HIDDEN_ID);
		logger.info("  in /hide: {}", before);
		check(before.name.equals(ALIAS) && before.tag == null
			&& before.display.equals("??????????"), "Test setup", before);
		context.takeScreenshot("antihide_off");
		
		runWurstCommand("t AntiHide on");
		context.waitFor(mc -> antiHide().getRealName(NOTCH) != null, 6000);
		context.waitTicks(5);
		Look after = look(HIDDEN_ID);
		logger.info("  revealed: {}", after);
		check(
			after.name.equals("Notch") && "Notch".equals(after.tag)
				&& after.tab.equals("Notch") && after.display == null
				&& !after.skin.equals(before.skin),
			"Not fully revealed", after);
		
		// the way plugins attach it: riding on the player
		context.runOnClient(mc -> display(mc, HIDDEN_ID)
			.startRiding(mc.level.getEntity(HIDDEN_ID), true, false));
		context.waitTicks(3);
		check(look(HIDDEN_ID).equals(after), "Changed by the ride",
			look(HIDDEN_ID));
		context.takeScreenshot("antihide_on");
		
		// someone under their own name stays as they are
		context.waitFor(mc -> antiHide().describeNearby().isEmpty()
			|| antiHide().describeNearby().size() == 1, 6000);
		Look open = look(OPEN_ID);
		logger.info("  not hidden: {}", open);
		check(open.name.equals("jeb_") && "jeb_".equals(open.tag)
			&& open.tab.equals("jeb_"), "Changed an open player", open);
		
		// /hide again with another name: no moment with the new alias
		context.runOnClient(mc -> {
			send(mc, NOTCH, "Another_1");
			check(look(mc, HIDDEN_ID).name.equals("Notch"),
				"Showed the new alias", look(mc, HIDDEN_ID));
			send(mc, NOTCH, ALIAS);
		});
		
		runWurstCommand("t AntiHide off");
		check(look(HIDDEN_ID).equals(before), "Not undone", look(HIDDEN_ID));
		runWurstCommand("t AntiHide on");
	}
	
	/** A server that draws everyone's name tag with a text display. */
	private void testNamesOnDisplays()
	{
		runCommand("kill @e[type=text_display]");
		context.waitTicks(5);
		summonDisplay(1, "\"jeb_ 20 HP\"");
		summonDisplay(-1, "[{text:\"" + ALIAS
			+ "\",obfuscated:true,color:\"red\"},{text:\" 20 HP\",obfuscated:false}]");
		context.waitTicks(45);
		
		Look look = look(HIDDEN_ID);
		logger.info("  names on displays: {}", look);
		check(look.tag == null && "Notch 20 HP".equals(look.display),
			"Not like the others", look);
		context.takeScreenshot("antihide_displays");
		runCommand("kill @e[type=text_display]");
		context.waitTicks(25);
	}
	
	/** Hides with a made-up player ID: still the same entity. */
	private void testMadeUpId()
	{
		UUID madeUp = UUID.randomUUID();
		context.runOnClient(mc -> mc.getConnection().handleRemoveEntities(
			new ClientboundRemoveEntitiesPacket(OPEN_ID)));
		join(OPEN_ID, madeUp, "qWe45_zz", 1);
		context.waitFor(mc -> antiHide().getRealName(madeUp) != null, 6000);
		Look look = look(OPEN_ID);
		logger.info("  made-up ID: {}", look);
		check(look.name.equals("jeb_") && "jeb_".equals(look.tag),
			"Not recognized by the entity ID", look);
	}
	
	/** An NPC has a player ID as well, but no account behind it. */
	private void testNpc()
	{
		join(NPC_ID, UUID.randomUUID(), "Shopkeeper", 0);
		context.waitFor(
			mc -> antiHide().describeNearby().stream()
				.anyMatch(line -> line.startsWith("Shopkeeper: unknown")),
			6000);
		context.runOnClient(mc -> antiHide().describeNearby()
			.forEach(line -> logger.info("  .antihide: {}", line)));
		check(look(NPC_ID).name.equals("Shopkeeper"), "Changed an NPC",
			look(NPC_ID));
	}
	
	/** Chat has the real name; the command's answer has both. */
	private void testChat()
	{
		clearChat();
		runCommand("tellraw @a \"" + ALIAS + " joined the game\"");
		context.waitTicks(5);
		runWurstCommand("antihide");
		context.waitTicks(5);
		String chat = context.computeOnClient(mc -> {
			StringBuilder lines = new StringBuilder();
			for(GuiMessage message : IChatComponent.get(mc.gui.getChat())
				.getAllMessages())
				lines.append(message.content().getString()).append('\n');
			return lines.toString();
		});
		logger.info("  chat: {}", chat.replace('\n', '|'));
		if(!chat.contains("Notch joined the game")
			|| !chat.contains(ALIAS + " is Notch"))
			throw new RuntimeException("AntiHide: wrong names in chat");
	}
	
	private static AntiHideHack antiHide()
	{
		return WurstClient.INSTANCE.getHax().antiHideHack;
	}
	
	private void check(boolean ok, String problem, Look look)
	{
		if(!ok)
			throw new RuntimeException("AntiHide: " + problem + ": " + look);
	}
	
	/** A player 3 blocks ahead, this far to the side. */
	private void join(int entityId, UUID id, String name, int side)
	{
		context.runOnClient(mc -> {
			send(mc, id, name);
			mc.getConnection()
				.handleAddEntity(new ClientboundAddEntityPacket(entityId, id,
					home.x + side, home.y, home.z + 3, 0, 180,
					EntityType.PLAYER, 0, Vec3.ZERO, 180));
		});
		context.waitTicks(2);
	}
	
	/** The tab list entry, as the server's packet brings it. */
	private static void send(Minecraft mc, UUID id, String name)
	{
		var actions =
			EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
				ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
				ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE);
		var packet = new ClientboundPlayerInfoUpdatePacket(actions, List.of());
		var entry = new ClientboundPlayerInfoUpdatePacket.Entry(id,
			new GameProfile(id, name), true, 20, GameType.SURVIVAL, null, true,
			0, null);
		try
		{
			Field entries = ClientboundPlayerInfoUpdatePacket.class
				.getDeclaredField("entries");
			entries.setAccessible(true);
			entries.set(packet, List.of(entry));
			
		}catch(ReflectiveOperationException e)
		{
			throw new RuntimeException(e);
		}
		
		// (an entry that's already there keeps its profile)
		mc.getConnection().handlePlayerInfoRemove(
			new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(
				List.of(id)));
		mc.getConnection().handlePlayerInfoUpdate(packet);
	}
	
	private void summonDisplay(int side, String text)
	{
		runCommand(String.format(Locale.ROOT,
			"summon text_display %.2f %.2f %.2f {billboard:\"center\",text:%s}",
			home.x + side, home.y + 2.2, home.z + 3, text));
	}
	
	private static TextDisplay display(Minecraft mc, int entityId)
	{
		return mc.level
			.getEntitiesOfClass(TextDisplay.class, mc.level.getEntity(entityId)
				.getBoundingBox().inflate(0.5, 3, 0.5))
			.stream().findFirst().orElse(null);
	}
	
	private Look look(int entityId)
	{
		return context.computeOnClient(mc -> look(mc, entityId));
	}
	
	private static Look look(Minecraft mc, int entityId)
	{
		AbstractClientPlayer player =
			(AbstractClientPlayer)mc.level.getEntity(entityId);
		PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
		var renderers = mc.getEntityRenderDispatcher();
		
		String shown = null;
		TextDisplay display = display(mc, entityId);
		if(display != null
			&& renderers.extractEntity(display,
				1) instanceof TextDisplayEntityRenderState state
			&& state.hasSubState())
		{
			StringBuilder text = new StringBuilder();
			state.cachedInfo.lines()
				.forEach(line -> line.contents().accept(readInto(text)));
			shown = text.toString();
		}
		
		return new Look(player.getName().getString(),
			read(renderers.extractEntity(player, 1).nameTag),
			read(mc.gui.getTabList().getNameForDisplay(info)), shown,
			player.getSkin().body().texturePath().toString());
	}
	
	private static String read(Component text)
	{
		if(text == null)
			return null;
		StringBuilder result = new StringBuilder();
		StringDecomposer.iterateFormatted(text, Style.EMPTY, readInto(result));
		return result.toString();
	}
	
	private static FormattedCharSink readInto(StringBuilder result)
	{
		return (index, style, codePoint) -> {
			result.appendCodePoint(style.isObfuscated() ? '?' : codePoint);
			return true;
		};
	}
}
