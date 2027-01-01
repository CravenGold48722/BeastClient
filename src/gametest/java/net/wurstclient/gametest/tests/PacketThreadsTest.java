/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest.tests;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.WurstClient;
import net.wurstclient.events.ConnectionPacketOutputListener;
import net.wurstclient.events.ConnectionPacketOutputListener.ConnectionPacketOutputEvent;
import net.wurstclient.events.PacketInputListener;
import net.wurstclient.events.PacketInputListener.PacketInputEvent;
import net.wurstclient.events.PacketOutputListener;
import net.wurstclient.events.PacketOutputListener.PacketOutputEvent;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.gametest.SingleplayerTest;
import net.wurstclient.hack.Hack;
import net.wurstclient.hacks.DamageEspHack;
import net.wurstclient.hacks.KickForensicsHack;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.SliderSetting;

/**
 * Packets arrive on the network thread while the game thread works with the
 * same hack. A list that both use without protection crashed the game in the
 * middle of a server transfer (KickForensics, 2026-12-31), and the other tests
 * couldn't see it: their world is quiet, and each hack only ran for 5 ticks.
 *
 * <p>
 * So every hack that listens to packets gets about 100,000 of them a second
 * from a second thread, while its onUpdate runs as often as it can and it's
 * switched off and on.
 */
public final class PacketThreadsTest extends SingleplayerTest
{
	/** AutoQueue films the screen and waits for a server's menus. */
	private static final List<String> SKIP = List.of("AutoQueue");
	
	private static final int ROUNDS = 5;
	private static final long ROUND_MS = 150;
	private static final long PACKET_GAP_NS = 10000;
	
	/** Waiting times that would keep a hack from doing anything in here. */
	private static final List<String> NO_WAITING =
		List.of("newly loaded chunk grace time", "stationary grace time");
	
	private final ConcurrentLinkedQueue<Throwable> errors =
		new ConcurrentLinkedQueue<>();
	private volatile Hack target;
	private volatile boolean stopped;
	
	public PacketThreadsTest(ClientGameTestContext context,
		TestSingleplayerContext spContext)
	{
		super(context, spContext);
	}
	
	@Override
	protected void runImpl()
	{
		logger.info("Testing packets on a second thread");
		runCommand("tp @s 0 -57 0 0 -90");
		for(int i = 0; i < 16; i++)
			runCommand("summon item " + (i - 8) + " -45 5 {Item:{id:"
				+ "\"minecraft:stone\",count:1},PickupDelay:32767,"
				+ "NoGravity:1b}");
		context.waitTicks(10);
		
		List<Packet<?>> packets = context.computeOnClient(this::makePackets);
		List<Hack> hacks = context.computeOnClient(
			mc -> WurstClient.INSTANCE.getHax().getAllHax().stream()
				.filter(h -> h instanceof PacketInputListener
					|| h instanceof PacketOutputListener
					|| h instanceof ConnectionPacketOutputListener)
				.filter(h -> !SKIP.contains(h.getName())).toList());
		
		Thread network =
			new Thread(() -> sendPackets(packets), "Pretend network thread");
		network.setDaemon(true);
		network.start();
		
		ArrayList<String> failed = new ArrayList<>();
		try
		{
			for(Hack hack : hacks)
			{
				String error = testHack(hack);
				if(error == null)
					continue;
				
				failed.add(hack.getName() + ": " + error);
				logger.error("{} isn't safe with two threads: {}",
					hack.getName(), error);
			}
			
		}finally
		{
			target = null;
			stopped = true;
		}
		
		String damageEsp = testDamageEsp();
		if(damageEsp != null)
			failed.add("DamageESP: " + damageEsp);
		
		logger.info("{} hacks got packets from a second thread, {} failed",
			hacks.size(), failed.size());
		runCommand("kill @e[type=item]");
		runCommand("tp @s 0 -57 0 0 0");
		clearInventory();
		clearChat();
		clearParticles();
		clearToasts();
		context.waitTicks(7);
		
		// only now, or the tests after this one fail as well
		if(!failed.isEmpty())
			throw new RuntimeException(
				"Not safe with two threads: " + String.join("; ", failed));
	}
	
	/** It keeps its own list of entities for that: does it still see hits? */
	private String testDamageEsp()
	{
		DamageEspHack hack = WurstClient.INSTANCE.getHax().damageEspHack;
		CheckboxSetting playersOnly = context.computeOnClient(mc -> {
			hack.setEnabled(true);
			return hack.getSettings().values().stream()
				.filter(CheckboxSetting.class::isInstance)
				.map(CheckboxSetting.class::cast)
				.filter(s -> s.getName().equalsIgnoreCase("Players only"))
				.findFirst().orElse(null);
		});
		if(playersOnly == null)
			return "the \"Players only\" setting is gone";
		
		boolean old = playersOnly.isChecked();
		context.runOnClient(mc -> playersOnly.setChecked(false));
		// (the movement hacks carried the player 100 blocks away by now)
		runCommand("tp @s 0 -57 0 0 0");
		runCommand("summon cow 3 -57 3 {NoAI:1b,Tags:[\"hurt\"]}");
		context.waitFor(mc -> {
			for(Entity entity : mc.level.entitiesForRendering())
				if(entity.getType() == EntityType.COW)
					return true;
			return false;
		});
		context.waitTicks(5);
		runCommand("damage @e[tag=hurt,limit=1] 3");
		
		String error = null;
		try
		{
			Field popups = DamageEspHack.class.getDeclaredField("popups");
			popups.setAccessible(true);
			List<?> shown = (List<?>)popups.get(hack);
			for(int i = 0; i < 20 && shown.isEmpty(); i++)
				context.waitTick();
			if(shown.size() != 1)
				error =
					shown.size() + " damage numbers after one hit, it knows "
						+ context.computeOnClient(mc -> describe(mc, hack));
			
			// your player of the last server: same UUID, another ID
			Field tracked =
				DamageEspHack.class.getDeclaredField("trackedEntities");
			tracked.setAccessible(true);
			@SuppressWarnings("unchecked")
			Map<Integer, LivingEntity> entities =
				(Map<Integer, LivingEntity>)tracked.get(hack);
			context.runOnClient(mc -> entities.put(-5, mc.player));
			context.waitTicks(2);
			if(entities.containsKey(-5))
				error = "it keeps the player of the last server";
			
		}catch(ReflectiveOperationException e)
		{
			error = e.toString();
		}
		
		runCommand("tp @e[tag=hurt] 0 -200 0");
		runCommand("kill @e[tag=hurt]");
		context.runOnClient(mc -> {
			playersOnly.setChecked(old);
			hack.setEnabled(false);
		});
		return error;
	}
	
	private String describe(Minecraft mc, DamageEspHack hack)
	{
		StringBuilder text = new StringBuilder();
		try
		{
			for(String name : List.of("trackedEntities", "trackedHealth",
				"HEALTH_DATA_ID"))
			{
				Field field = DamageEspHack.class.getDeclaredField(name);
				field.setAccessible(true);
				text.append(name).append("=").append(field.get(hack))
					.append(", ");
			}
		}catch(ReflectiveOperationException e)
		{
			text.append(e);
		}
		
		for(Entity entity : mc.level.entitiesForRendering())
			if(entity instanceof LivingEntity living)
				text.append(entity.getType().toShortString()).append(" ")
					.append(entity.getId()).append(" has ")
					.append(living.getHealth()).append(" HP, ");
		return text + "enabled=" + hack.isEnabled();
	}
	
	private String testHack(Hack hack)
	{
		errors.clear();
		boolean wasEnabled = context.computeOnClient(mc -> hack.isEnabled());
		double[] waiting = context.computeOnClient(mc -> noWaiting(hack));
		
		for(int i = 0; i < ROUNDS && errors.isEmpty(); i++)
		{
			context.runOnClient(mc -> playRound(hack));
			// real ticks and frames too, but without packets: an exception in
			// there ends the game, and the hacks after this one go untested
			context.waitTick();
		}
		
		// it did well: now with packets in the middle of ticks and frames
		if(errors.isEmpty())
		{
			context.runOnClient(mc -> hack.setEnabled(true));
			target = hack;
			context.waitTicks(3);
			target = null;
		}
		
		context.runOnClient(mc -> {
			hack.setEnabled(wasEnabled);
			for(int i = 0; i < waiting.length; i++)
				if(hack.getSettings()
					.get(NO_WAITING.get(i)) instanceof SliderSetting slider)
					slider.setValue(waiting[i]);
			mc.setScreen(null);
		});
		
		Throwable error = errors.peek();
		if(error == null)
			return null;
		
		StringWriter trace = new StringWriter();
		error.printStackTrace(new PrintWriter(trace));
		logger.error(trace.toString());
		for(StackTraceElement e : error.getStackTrace())
			if(e.getClassName().startsWith("net.wurstclient.")
				&& !e.getClassName().contains("gametest"))
				return error + " at " + e;
		return error.toString();
	}
	
	/** On the game thread. */
	private void playRound(Hack hack)
	{
		try
		{
			hack.setEnabled(false);
			hack.setEnabled(true);
			target = hack;
			
			long end = System.currentTimeMillis() + ROUND_MS;
			while(System.currentTimeMillis() < end && errors.isEmpty())
				if(hack instanceof UpdateListener listener)
					listener.onUpdate();
				
			if(hack instanceof KickForensicsHack kickForensics)
				kickForensics.onDisconnected(Component.literal("test"));
			hack.setEnabled(false);
			
		}catch(Throwable e)
		{
			errors.add(e);
			
		}finally
		{
			target = null;
		}
	}
	
	/** On the pretend network thread. */
	private void sendPackets(List<Packet<?>> packets)
	{
		for(int i = 0; !stopped; i = (i + 1) % packets.size())
		{
			long next = System.nanoTime() + PACKET_GAP_NS;
			Hack hack = target;
			try
			{
				if(hack instanceof PacketInputListener listener)
					listener
						.onReceivedPacket(new PacketInputEvent(packets.get(i)));
				
				// answers that vanilla sends from the network thread
				if(i % 8 == 0 && hack instanceof PacketOutputListener listener)
					listener.onSentPacket(
						new PacketOutputEvent(new ServerboundPongPacket(i)));
				if(i % 8 == 0
					&& hack instanceof ConnectionPacketOutputListener listener)
					listener
						.onSentConnectionPacket(new ConnectionPacketOutputEvent(
							new ServerboundPongPacket(i)));
				
			}catch(Throwable e)
			{
				if(errors.size() < 3)
					errors.add(e);
			}
			
			while(System.nanoTime() < next)
				Thread.onSpinWait();
		}
	}
	
	private double[] noWaiting(Hack hack)
	{
		double[] old = new double[NO_WAITING.size()];
		for(int i = 0; i < old.length; i++)
			if(hack.getSettings()
				.get(NO_WAITING.get(i)) instanceof SliderSetting slider)
			{
				old[i] = slider.getValue();
				slider.setValue(0);
			}
		return old;
	}
	
	/** Entities, items, blocks and players coming, changing and leaving. */
	private List<Packet<?>> makePackets(Minecraft mc)
	{
		ArrayList<Integer> items = new ArrayList<>();
		for(Entity entity : mc.level.entitiesForRendering())
			if(entity instanceof ItemEntity)
				items.add(entity.getId());
		if(items.isEmpty())
			throw new IllegalStateException("The items didn't arrive");
		
		Random random = new Random(1);
		Block[] blocks =
			{Blocks.WATER, Blocks.FIRE, Blocks.SAND, Blocks.STONE, Blocks.AIR};
		ArrayList<Packet<?>> packets = new ArrayList<>();
		packets.add(new ClientboundSetSimulationDistancePacket(2));
		packets.add(new ClientboundSetChunkCacheRadiusPacket(32));
		for(int i = 0; i < 4000; i++)
		{
			int id = 1000000 + random.nextInt(500);
			Vec3 pos = new Vec3((6 + random.nextInt(4)) * 16 + 8, -50,
				random.nextInt(32));
			packets.add(switch(i % 9)
			{
				case 0 -> new ClientboundAddEntityPacket(id,
					new UUID(random.nextLong(), random.nextLong()), pos.x,
					pos.y, pos.z, 0, 0, EntityType.ZOMBIE, 0, Vec3.ZERO, 0);
				case 1 -> new ClientboundRemoveEntitiesPacket(id);
				case 2 -> new ClientboundSetEntityDataPacket(
					items.get(random.nextInt(items.size())),
					List.of(new SynchedEntityData.DataValue<>(8,
						EntityDataSerializers.ITEM_STACK,
						new ItemStack(Items.STONE, 1 + random.nextInt(64)))));
				case 3 -> new ClientboundEntityPositionSyncPacket(id,
					new PositionMoveRotation(pos, Vec3.ZERO, 0, 0), true);
				case 4 -> new ClientboundSetEntityMotionPacket(id,
					new Vec3(random.nextDouble(), 0, 0));
				case 5 -> new ClientboundPlayerInfoRemovePacket(
					List.of(new UUID(random.nextLong(), random.nextLong())));
				case 6 -> new ClientboundKeepAlivePacket(i);
				default -> new ClientboundBlockUpdatePacket(
					BlockPos.containing(pos),
					blocks[random.nextInt(blocks.length)].defaultBlockState());
			});
		}
		return packets;
	}
}
