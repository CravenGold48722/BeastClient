/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest.tests;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.WurstClient;
import net.wurstclient.gametest.SingleplayerTest;
import net.wurstclient.hacks.AutoQueueHack;
import net.wurstclient.settings.TextFieldSetting;
import net.wurstclient.util.GameRecorder;

/**
 * AutoQueue on a pretend duel server: a named item in the lobby opens a menu,
 * a click in it joins the queue, the fight is in another world. The player
 * queues once; the hack must do the next two by itself, although the item in
 * the menu has moved and counts other players. Films it, if ffmpeg is there.
 */
public final class AutoQueueTest extends SingleplayerTest
{
	private static final String QUEUE_ITEM = "Unranked Queue";
	private static final int QUEUE_SLOT = 4;
	
	/** The pretend server's state; server thread. */
	private static volatile boolean running;
	private static volatile int joined;
	private static volatile int wrongClicks;
	private static volatile int swordSlot;
	
	private Vec3 home;
	private float homeYaw, homePitch;
	
	public AutoQueueTest(ClientGameTestContext context,
		TestSingleplayerContext spContext)
	{
		super(context, spContext);
	}
	
	@Override
	protected void runImpl()
	{
		logger.info("Testing AutoQueue");
		home = context.computeOnClient(mc -> mc.player.position());
		homeYaw = context.computeOnClient(mc -> mc.player.getYRot());
		homePitch = context.computeOnClient(mc -> mc.player.getXRot());
		
		running = true;
		joined = 0;
		wrongClicks = 0;
		server.runOnServer(s -> UseItemCallback.EVENT
			.register((player, level, hand) -> onUse(player,
				level.isClientSide(), player.getItemInHand(hand))));
		
		// the video goes into the test's own folder, not the user's
		String userHome = System.getProperty("user.home");
		Path folder =
			WurstClient.INSTANCE.getWurstFolder().resolve("Beast PvP");
		System.setProperty("user.home", folder.toString());
		try
		{
			swordSlot = 13;
			server.runOnServer(this::toLobby);
			context.waitTicks(10);
			context.runOnClient(mc -> hack().setEnabled(true));
			context.waitTicks(20);
			
			// nothing learned yet: it must not touch anything
			context.waitTicks(80);
			assertJoined(0, "before it was shown how");
			
			queueByHand();
			assertJoined(1, "by hand");
			fight();
			String steps = context.computeOnClient(mc -> steps().getValue());
			if(!steps.equals(
				"use \"Unranked Queue\" > click" + " \"Sword (3 playing)\"@13"))
				throw new RuntimeException("Learned the wrong steps: " + steps);
			
			for(int round = 2; round <= 3; round++)
			{
				swordSlot = 13 + round;
				server.runOnServer(this::toLobby);
				int wanted = round;
				context.waitFor(mc -> joined >= wanted, 600);
				context.waitTicks(60);
				assertJoined(round, "by itself");
				if(context.computeOnClient(mc -> mc.screen != null))
					throw new RuntimeException("AutoQueue left a menu open");
				fight();
			}
			if(wrongClicks > 0)
				throw new RuntimeException(
					"AutoQueue clicked something else " + wrongClicks + "x");
			
			context.runOnClient(mc -> hack().setEnabled(false));
			checkVideo(folder);
			
			// and off means off
			server.runOnServer(this::toLobby);
			context.waitTicks(160);
			assertJoined(3, "while off");
			
		}finally
		{
			System.setProperty("user.home", userHome);
			running = false;
			cleanUp();
		}
	}
	
	private void queueByHand()
	{
		input.pressKey(o -> o.keyHotbarSlots[QUEUE_SLOT]);
		context.waitTicks(3);
		input.pressKey(o -> o.keyUse);
		context.waitFor(mc -> mc.screen instanceof AbstractContainerScreen<?> s
			&& s.getMenu().getSlot(swordSlot).hasItem());
		context.waitTicks(5);
		context.runOnClient(mc -> mc.gameMode.handleContainerInput(
			mc.player.containerMenu.containerId, swordSlot, 0,
			ContainerInput.PICKUP, mc.player));
		context.waitTicks(20);
	}
	
	/** An opponent was found: a fight in another world. */
	private void fight()
	{
		int before = joined;
		server.runOnServer(s -> {
			ServerPlayer player = player(s);
			player.closeContainer();
			player.getInventory().clearContent();
			player.getInventory().setItem(0,
				new ItemStack(Items.DIAMOND_SWORD));
			// on top of the bedrock roof
			teleport(player, s.getLevel(Level.NETHER), new Vec3(0.5, 128, 0.5));
		});
		context.waitFor(
			mc -> mc.level != null && mc.level.dimension() == Level.NETHER);
		world.waitForChunksRender();
		context.waitTicks(120);
		if(joined != before)
			throw new RuntimeException("AutoQueue queued during the fight");
		if(!context.computeOnClient(mc -> hack().getRenderName())
			.contains("[fight " + before + "]"))
			throw new RuntimeException("AutoQueue didn't notice fight " + before
				+ ": " + context.computeOnClient(mc -> hack().getRenderName()));
	}
	
	private void toLobby(MinecraftServer s)
	{
		ServerPlayer player = player(s);
		player.getInventory().clearContent();
		player.getInventory().setItem(QUEUE_SLOT,
			named(Items.IRON_SWORD, QUEUE_ITEM));
		player.getInventory().setItem(8, named(Items.BOOK, "Settings"));
		if(player.level() != s.overworld())
			teleport(player, s.overworld(), home);
	}
	
	private InteractionResult onUse(Player player, boolean client,
		ItemStack stack)
	{
		if(!running || client
			|| !stack.getHoverName().getString().equals(QUEUE_ITEM))
			return InteractionResult.PASS;
		
		SimpleContainer items = new SimpleContainer(27);
		for(int i = 0; i < 27; i++)
			items.setItem(i, named(Items.STONE, " "));
		items.setItem(10, named(Items.DIAMOND_AXE, "Axe (9 playing)"));
		items.setItem(swordSlot,
			named(Items.DIAMOND_SWORD, "Sword (" + (3 + joined) + " playing)"));
		
		player.openMenu(new SimpleMenuProvider((id, inventory,
			p) -> new ChestMenu(MenuType.GENERIC_9x3, id, inventory, items, 3)
			{
				@Override
				public void clicked(int slot, int button, ContainerInput type,
					Player who)
				{
					if(slot == swordSlot)
						joined++;
					else
						wrongClicks++;
					// like a server plugin: the item stays where it is
					sendAllDataToRemote();
				}
			}, Component.literal("Queue")));
		return InteractionResult.SUCCESS;
	}
	
	private void checkVideo(Path folder)
	{
		// stopping takes a moment, and it's done on another thread
		for(int i = 0; i < 20; i++)
			context.waitTicks(10);
		
		try(Stream<Path> files = Files.walk(folder))
		{
			List<Path> all = files.filter(Files::isRegularFile).toList();
			Path video = all.stream().filter(p -> p.toString().endsWith(".mp4"))
				.findFirst().orElse(null);
			if(video == null)
			{
				if(GameRecorder.findFfmpeg() == null)
				{
					logger.warn("AutoQueue: no video, ffmpeg isn't installed");
					return;
				}
				
				String why = "no index either";
				for(Path file : all)
					if(file.toString().endsWith(".txt"))
						why = Files.readString(file);
				// somebody minimized the test's window: there's nothing to film
				if(!why.contains("minimized all the time"))
					throw new RuntimeException("No video: " + why);
				logger.warn("AutoQueue: no video, the window was minimized");
				return;
			}
			
			long size = Files.size(video);
			Path index = Path.of(video.toString().replace(".mp4", ".txt"));
			String text = Files.readString(index);
			logger.info("AutoQueue video: {} KB, index:\n{}", size / 1024,
				text);
			if(size < 20000 || !text.contains("Fight 3 starts")
				|| !text.contains("3 fights"))
				throw new RuntimeException("The video or its index is"
					+ " incomplete: " + size + " bytes, " + text);
			
			for(Path file : all)
				Files.deleteIfExists(file);
			
		}catch(IOException e)
		{
			throw new RuntimeException(e);
		}
	}
	
	private void assertJoined(int expected, String when)
	{
		if(joined != expected)
			throw new RuntimeException("Joined the queue " + joined
				+ "x instead of " + expected + "x " + when);
	}
	
	private void cleanUp()
	{
		context.runOnClient(mc -> {
			hack().setEnabled(false);
			steps().setValue("");
			if(mc.screen != null)
				mc.screen.onClose();
		});
		server.runOnServer(s -> {
			ServerPlayer player = player(s);
			player.getInventory().clearContent();
			teleport(player, s.overworld(), home);
		});
		context.waitFor(
			mc -> mc.level != null && mc.level.dimension() == Level.OVERWORLD);
		world.waitForChunksRender();
		context.runOnClient(mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			mc.gui.getChat().clearMessages(true);
		});
		context.waitTicks(40);
	}
	
	private void teleport(ServerPlayer player, ServerLevel level, Vec3 pos)
	{
		player.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), homeYaw,
			homePitch, true);
	}
	
	private static ServerPlayer player(MinecraftServer s)
	{
		return s.getPlayerList().getPlayers().get(0);
	}
	
	private static ItemStack named(Item item, String name)
	{
		ItemStack stack = new ItemStack(item);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		return stack;
	}
	
	private static AutoQueueHack hack()
	{
		return WurstClient.INSTANCE.getHax().autoQueueHack;
	}
	
	private static TextFieldSetting steps()
	{
		return (TextFieldSetting)hack().getSettings().get("queue steps");
	}
	
}
