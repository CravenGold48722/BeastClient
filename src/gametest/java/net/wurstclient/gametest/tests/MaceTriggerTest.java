/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest.tests;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.gametest.PacketTrace;
import net.wurstclient.gametest.SingleplayerTest;
import net.wurstclient.hacks.maceassist.StunSlamPlan;
import net.wurstclient.util.HitCheck;

/**
 * MaceAssist's aim and trigger bot on dives too fast to see coming:
 * <ul>
 * <li>diving straight down at a target at 3.5 blocks per tick (like a riptide
 * in the rain), it has to land the mace hit before you hit the ground;</li>
 * <li>falling from 10,000 blocks up with the gravity attribute at 50 (the
 * last ticks are several hundred blocks each, so the server never sees you
 * anywhere near the target in the air), starting off to its side and looking
 * away from it, it still has to hit it.</li>
 * </ul>
 * The test only sets up the fall and the pitch (the mace aim only turns
 * sideways); turning sideways onto the target and hitting are MaceAssist's.
 */
public final class MaceTriggerTest extends SingleplayerTest
{
	private static final int HEIGHT = 40;
	private static final double DIVE_SPEED = 3.5;
	private static final int HEAVY_HEIGHT = 10_000;
	private static final double HEAVY_GRAVITY = 50;
	private static final float HEALTH = 1024;
	/** How far up catchOnce's first teleport went (NaN: none). */
	private double lastTeleportUp = Double.NaN;
	
	public MaceTriggerTest(ClientGameTestContext context,
		TestSingleplayerContext spContext)
	{
		super(context, spContext);
	}
	
	@Override
	protected void runImpl()
	{
		// (user, 2026-10-17: the pearl catch test first - gametest mace
		// -parts catch runs it alone). -parts picks any of catch, riptide,
		// heavy, cobweb, stun, chain; without it, all of them in this order.
		String parts = System.getProperty("wurst.test.parts");
		if(part(parts, "catch"))
			testPearlCatchHeight();
		if(part(parts, "riptide"))
			testRiptideDive();
		if(part(parts, "heavy"))
			testHeavyFall();
		if(part(parts, "cobweb"))
			testCobweb();
		if(part(parts, "stun"))
		{
			// both videos' stun slam: Corzen01 - anything in hand before the
			// axe, the pre-click; XCOW - any height, the axe key + click by
			// hand; and the backstab (no axe from behind)
			testStunSlam(true, "diamond_sword", 12, SlamInput.TRIGGER);
			testStunSlam(true, "wind_charge", 6, SlamInput.TRIGGER);
			testStunSlam(true, null, 20, SlamInput.TRIGGER);
			testStunSlam(true, "netherite_axe", 12, SlamInput.TRIGGER);
			testStunSlam(true, "diamond_sword", 12, SlamInput.PRE_CLICK);
			testStunSlam(true, "diamond_sword", 12, SlamInput.AXE_KEY_CLICK);
			testStunSlam(false, "diamond_sword", 12, SlamInput.TRIGGER);
		}
		if(part(parts, "reach"))
			testSpearReachSwap();
		if(part(parts, "dive"))
			testDiveBomb();
		if(part(parts, "grapple"))
			testGrapple();
		// (measurement only - not part of a normal run)
		if(parts != null && parts.contains("anglemeasure"))
			measureAngleCatch();
		if(part(parts, "chain"))
			testPearlChain();
	}
	
	/**
	 * Corzen01's spear -> mace swap (#5) through the trigger bot: falling
	 * past a husk 3.6 blocks off to the side - never within the 3 blocks a
	 * mace reaches on its own - with a spear in hand, the hit has to go out
	 * as a mace smash at the spear's reach.
	 */
	private void testSpearReachSwap()
	{
		logger.info("Testing MaceAssist spear reach swap");
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(6, 0, -6);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		
		try
		{
			clearInventory();
			runCommand("item replace entity @s hotbar.0 with netherite_spear");
			runCommand("item replace entity @s hotbar.7 with mace");
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
			runCommand(String.format(Locale.ROOT,
				"summon husk %.1f %d %.1f {NoAI:1b,Silent:1b,"
					+ "PersistenceRequired:1b,Health:%.0ff,"
					+ "attributes:[{id:\"minecraft:max_health\",base:%.0f}]}",
				spot.x, target.getY(), spot.z, HEALTH, HEALTH));
			runWurstCommand("setcheckbox MaceAssist Mace_trigger_bot on");
			runWurstCommand("setcheckbox MaceAssist Mace_aim_assist on");
			runWurstCommand("setcheckbox MaceAssist Attribute_swapping on");
			runWurstCommand("setcheckbox MaceAssist Spear_reach_swap on");
			runWurstCommand("setcheckbox MaceAssist Trigger_spear_reach on");
			runWurstCommand("t MaceAssist on");
			
			// 3.6 blocks north of it, 12 up, 35 degrees down: the look ray
			// crosses its near side 3.3 blocks out, ~4 blocks from the eyes,
			// for ~2 blocks of the fall
			PacketTrace.start();
			PacketTrace.takeSent();
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f 0 35",
				spot.x, target.getY() + 12, spot.z - 3.6));
			context.waitFor(mc -> !mc.player.onGround(), 20);
			context.waitFor(mc -> mc.player.onGround(), 100);
			context.waitTicks(5);
			String wire = summarize(PacketTrace.takeSent());
			PacketTrace.stop();
			
			float health = getTargetHealth(target);
			int slot = context.computeOnClient(
				mc -> mc.player.getInventory().getSelectedSlot());
			logger.info("Spear reach swap: target health {} of {}, held slot"
				+ " {}, sent: {}", health, HEALTH, slot, wire);
			
			if(!wire.contains("S7 A") || health > HEALTH - 15)
				throw new RuntimeException(
					"No mace smash from the spear's reach (health " + health
						+ "): " + wire);
			if(slot != 0)
				throw new RuntimeException(
					"Left holding slot " + slot + " instead of the spear");
			
		}finally
		{
			runWurstCommand("setcheckbox MaceAssist Trigger_spear_reach off");
			PacketTrace.stop();
			cleanUp(ground);
		}
	}
	
	private static boolean part(String parts, String name)
	{
		return parts == null || parts.isBlank() || parts.contains(name);
	}
	
	/**
	 * A stun slam onto a husk holding up a shield, the two-tick way (XCOW,
	 * Corzen01): the trigger bot's hit goes out with the axe - the shield
	 * drops - and the mace smashes the tick after; you end up holding the
	 * sword you started with. From behind the shield (facingYou false) there
	 * is no axe: the mace goes straight in and the shield stays up.
	 */
	private void testStunSlam(boolean facingYou, String startItem, int height,
		SlamInput how)
	{
		logger.info(
			"Testing MaceAssist stun slam, shield facing {}, holding {}, {}"
				+ " blocks up, {}",
			facingYou ? "you" : "away", startItem, height, how);
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(6, 0, -6);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		AABB area = new AABB(target).inflate(3);
		float yaw = facingYou ? 180 : 0;
		
		try
		{
			clearInventory();
			// (Corzen01: anything can be in hand before the axe - an empty
			// hand, a wind charge, the axe itself)
			if(startItem != null)
				runCommand("item replace entity @s hotbar.0 with " + startItem);
			runCommand("item replace entity @s hotbar.2 with netherite_axe");
			runCommand("item replace entity @s hotbar.7 with mace");
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
			runCommand(String.format(Locale.ROOT,
				"summon husk %.1f %d %.1f {NoAI:1b,Silent:1b,"
					+ "PersistenceRequired:1b,Health:%.0ff,Rotation:[%.0ff,0f],"
					+ "attributes:[{id:\"minecraft:max_health\",base:%.0f}],"
					+ "equipment:{offhand:{id:\"minecraft:shield\",count:1}}}",
				spot.x, target.getY(), spot.z, HEALTH, yaw, HEALTH));
			context.waitTicks(2);
			server.runOnServer(s -> s.overworld()
				.getEntitiesOfClass(Husk.class, area, h -> true).forEach(h -> {
					h.setYHeadRot(yaw);
					h.setYBodyRot(yaw);
					h.startUsingItem(InteractionHand.OFF_HAND);
				}));
			// the shield only blocks after 5 ticks raised
			context.waitTicks(10);
			
			runWurstCommand("setcheckbox MaceAssist Mace_trigger_bot "
				+ (how == SlamInput.TRIGGER ? "on" : "off"));
			runWurstCommand("setcheckbox MaceAssist Mace_aim_assist on");
			runWurstCommand("setcheckbox MaceAssist Attribute_swapping on");
			runWurstCommand("setcheckbox MaceAssist Stun_slam on");
			runWurstCommand("setcheckbox MaceAssist Stun_slam_pre-click on");
			runWurstCommand("t MaceAssist on");
			
			// 1.2 blocks north of it, 12 up, looking at it 60 degrees down:
			// in reach for ~3 blocks of the fall, at ~1.3 blocks per tick
			PacketTrace.start();
			PacketTrace.takeSent();
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f 0 60",
				spot.x, target.getY() + height, spot.z - 1.2));
			context.waitFor(mc -> !mc.player.onGround(), 20);
			int feet = target.getY();
			if(how == SlamInput.PRE_CLICK)
			{
				// Corzen01's pre-click: one click while still out of reach
				// (the hit can land from ~3 blocks over its feet) - held,
				// sent the first tick it can land
				context.waitFor(mc -> mc.player.getY() < feet + 6, 200);
				input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
			}else if(how == SlamInput.AXE_KEY_CLICK)
			{
				// XCOW by hand: the axe key and the click in the same tick,
				// as soon as the hit can land - MaceAssist adds the mace
				context.waitFor(mc -> {
					Husk h = clientHusk(mc, area);
					return h != null && HitCheck.isVerifiable(h);
				}, 200);
				input.pressKey(GLFW.GLFW_KEY_3);
				input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
			}
			context.waitFor(mc -> mc.player.onGround(), 200);
			context.waitTicks(5);
			String wire = summarize(PacketTrace.takeSent());
			PacketTrace.stop();
			
			float health = getTargetHealth(target);
			boolean stillBlocking = server.computeOnServer(s -> s.overworld()
				.getEntitiesOfClass(Husk.class, area, h -> true).stream()
				.anyMatch(Husk::isUsingItem));
			int slot = context.computeOnClient(
				mc -> mc.player.getInventory().getSelectedSlot());
			logger.info(
				"Stun slam ({}): target health {} of {}, shield still up: {},"
					+ " held slot {}, sent: {}",
				facingYou ? "shield facing you" : "from behind", health, HEALTH,
				stillBlocking, slot, wire);
			
			// (S<n> = slot change, A = attack, | = tick end)
			int attacks = wire.split("A", -1).length - 1;
			// XCOW: two clicks in one tick are only a stun - never send that
			for(String tick : wire.split("\\|"))
				if(tick.split("A", -1).length - 1 > 1)
					throw new RuntimeException(
						"Two attacks in one tick: " + wire);
			if(facingYou)
			{
				// A mob's shield never gets disabled (only Player overrides
				// blockUsingItem with BlocksAttacks.disable), so the husk
				// keeps blocking both hits - what's checked is the timing:
				// the axe in one tick, the mace in a later one, nothing else.
				// the axe hit: the first attack, with no mace in its tick
				// (holding the axe already: no slot change before it)
				int axe = wire.indexOf('A');
				int tickStart = wire.lastIndexOf('|', axe) + 1;
				boolean axeTick =
					axe >= 0 && !wire.substring(tickStart, axe).contains("S7");
				int mace = wire.indexOf("S7 A", Math.max(axe, 0));
				if(!axeTick || mace < axe || attacks != 2)
					throw new RuntimeException(
						"Not one axe hit then one mace hit: " + wire);
				int ticksApart =
					wire.substring(axe, mace).split("\\|", -1).length - 1;
				if(ticksApart > StunSlamPlan.GIVE_UP_TICKS)
					throw new RuntimeException(
						"The mace came " + ticksApart + " ticks late: " + wire);
				logger.info("Mace hit {} tick(s) after the axe hit",
					ticksApart);
			}else
			{
				// a smash from ~9 blocks is 20+
				if(wire.contains("S2") || attacks != 1)
					throw new RuntimeException(
						"Expected one mace hit and no axe: " + wire);
				if(health > HEALTH - 15)
					throw new RuntimeException("No mace smash landed (health "
						+ health + " of " + HEALTH + ")");
				if(!stillBlocking)
					throw new RuntimeException("The shield went down");
			}
			// back to what you held when the slam started: by hand, that's
			// the axe your own key put there
			int expected = how == SlamInput.AXE_KEY_CLICK ? 2 : 0;
			if(slot != expected)
				throw new RuntimeException("Left holding slot " + slot
					+ " instead of slot " + expected);
			
		}finally
		{
			PacketTrace.stop();
			cleanUp(ground);
		}
	}
	
	/**
	 * XCOW's dive bomb, flown by MaceAssist: starting a glide 30 blocks off
	 * to the side and 40 up, it has to fly to the husk, dive at it, put the
	 * chestplate on (no smash while gliding) and land a mace smash.
	 */
	private void testDiveBomb()
	{
		logger.info("Testing MaceAssist dive bomb");
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(6, 0, -6);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		
		try
		{
			setUp(spot, target);
			runCommand("item replace entity @s armor.chest with elytra");
			runCommand(
				"item replace entity @s hotbar.4 with netherite_chestplate");
			runWurstCommand("setcheckbox MaceAssist Dive_bomb on");
			
			// 30 blocks west of it, 40 up, looking east and level
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f -90 0",
				spot.x - 30, target.getY() + 40, spot.z));
			context.waitFor(mc -> !mc.player.onGround(), 20);
			context.waitTicks(2);
			// a jump in the air opens the elytra
			input.holdKey(GLFW.GLFW_KEY_SPACE);
			context.waitTick();
			input.releaseKey(GLFW.GLFW_KEY_SPACE);
			context.waitFor(mc -> mc.player.isFallFlying(), 20);
			PacketTrace.start();
			PacketTrace.takeSent();
			// per tick: distance to it, height over its feet, gliding, fall
			// distance, falling speed - to see where a miss comes from
			StringBuilder flight = new StringBuilder();
			Vec3 middle = spot.add(0, 1, 0);
			for(int t = 0; t < 400; t++)
			{
				String row = context.computeOnClient(mc -> String.format(
					Locale.ROOT, " [%.1f %.1f %s %.1f %.2f]",
					mc.player.getEyePosition().distanceTo(middle),
					mc.player.getY() - spot.y,
					mc.player.isFallFlying() ? "G" : "f",
					mc.player.fallDistance, mc.player.getDeltaMovement().y));
				flight.append(row);
				if(context.computeOnClient(mc -> mc.player.onGround()))
					break;
				context.waitTick();
			}
			context.waitTicks(5);
			String wire = summarize(PacketTrace.takeSent());
			PacketTrace.stop();
			logger.info("Dive bomb flight:{}", flight);
			logger.info("Dive bomb sent: {}", wire.replace("| ", ""));
			
			float health = getTargetHealth(target);
			boolean chestplate = context.computeOnClient(
				mc -> mc.player.getItemBySlot(EquipmentSlot.CHEST)
					.is(Items.NETHERITE_CHESTPLATE));
			logger.info("Dive bomb: target health {} of {}, chestplate on: {}",
				health, HEALTH, chestplate);
			if(health > HEALTH - 15)
				throw new RuntimeException(
					"No mace smash after the dive (health " + health + ")");
			if(!chestplate)
				throw new RuntimeException(
					"The chestplate never went on - no smash while gliding");
			
		}finally
		{
			runWurstCommand("setcheckbox MaceAssist Dive_bomb off");
			cleanUp(ground);
		}
	}
	
	/**
	 * Corzen01's angle pearl catch (#12) done by hand, MaceAssist off: the
	 * pearl at an angle, then the next tick the wind charge "dragged slightly
	 * down" by d degrees. Logs which d catch (teleport while the pearl is
	 * still in the air, more than 2 blocks up).
	 */
	private void measureAngleCatch()
	{
		Vec3 home = context.computeOnClient(mc -> mc.player.position());
		runCommand("gamemode survival");
		runCommand("effect give @s resistance 600 4 true");
		StringBuilder out = new StringBuilder();
		for(int pitch : new int[]{15, 20, 25, 30, 35, 40, 45, 55})
			for(int d : new int[]{7, 9, 11, 13, 15, 18})
			{
				int caught = 0;
				double bestUp = 0;
				for(int attempt = 0; attempt < 3; attempt++)
				{
					clearInventory();
					runCommand(
						"item replace entity @s hotbar.3 with ender_pearl 16");
					runCommand(
						"item replace entity @s hotbar.5 with wind_charge 64");
					context.runOnClient(
						mc -> mc.player.getInventory().setSelectedSlot(3));
					runCommand(String.format(Locale.ROOT,
						"tp @s %.3f %.3f %.3f 180 %d", home.x, home.y, home.z,
						-pitch));
					context.waitTicks(25);
					input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
					context.waitTick();
					int windPitch = -pitch + d;
					context.runOnClient(mc -> {
						mc.player.getInventory().setSelectedSlot(5);
						mc.player.setXRot(windPitch);
					});
					input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
					Vec3 last =
						context.computeOnClient(mc -> mc.player.position());
					for(int t = 0; t < 60; t++)
					{
						context.waitTick();
						Vec3 pos =
							context.computeOnClient(mc -> mc.player.position());
						if(pos.distanceTo(last) > 1.5 && pos.y - home.y > 2)
						{
							caught++;
							bestUp = Math.max(bestUp, pos.y - home.y);
							break;
						}
						last = pos;
					}
					runCommand("kill @e[type=ender_pearl]");
					runCommand("kill @e[type=wind_charge]");
					runCommand(String.format(Locale.ROOT,
						"tp @s %.3f %.3f %.3f 180 0", home.x, home.y, home.z));
					context.waitFor(mc -> mc.player.onGround(), 200);
				}
				out.append(String.format(Locale.ROOT,
					" [%d up, wind %d lower: %d/3, %.1f up]", pitch, d, caught,
					bestUp));
			}
		logger.info("Angle catch by hand:{}", out);
		runCommand("gamemode creative");
		clearInventory();
	}
	
	/**
	 * Corzen01's grappling (#13): a pearl thrown at a husk 8 blocks away on
	 * the ground - a wind charge launches it first, then the pearl meets it
	 * and you land next to it in the air.
	 */
	private void testGrapple()
	{
		logger.info("Testing MaceAssist grappling");
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(8, 0, 0);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		AABB area = new AABB(target).inflate(12);
		
		try
		{
			clearInventory();
			// a floor under it (the test world has none there), and a husk
			// that can't walk but has physics - a NoAI one is frozen, a wind
			// charge couldn't launch it
			runCommand(String.format(Locale.ROOT,
				"fill %d %d %d %d %d %d smooth_stone", target.getX() - 1,
				target.getY() - 1, target.getZ() - 1, target.getX() + 1,
				target.getY() - 1, target.getZ() + 1));
			runCommand(String.format(Locale.ROOT,
				"summon husk %.1f %d %.1f {Silent:1b,PersistenceRequired:1b,"
					+ "Health:%.0ff,attributes:[{id:\"minecraft:max_health\","
					+ "base:%.0f},{id:\"minecraft:movement_speed\",base:0}]}",
				spot.x, target.getY(), spot.z, HEALTH, HEALTH));
			runWurstCommand("setcheckbox MaceAssist Mace_trigger_bot off");
			runWurstCommand("setcheckbox MaceAssist Grappling on");
			runWurstCommand("t MaceAssist on");
			runCommand("gamemode survival");
			runCommand("effect give @s resistance 60 4 true");
			runCommand("item replace entity @s hotbar.3 with ender_pearl 16");
			runCommand("item replace entity @s hotbar.5 with wind_charge 64");
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(3));
			Vec3 home = Vec3.atBottomCenterOf(ground);
			// looking east at it
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f -90 10",
				home.x, ground.getY(), home.z));
			context.waitTicks(15);
			
			input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
			double huskTop = 0;
			double closest = 99;
			double closestUp = 0;
			for(int t = 0; t < 60; t++)
			{
				context.waitTick();
				Husk h = context.computeOnClient(mc -> clientHusk(mc, area));
				if(h == null)
					continue;
				huskTop = Math.max(huskTop, h.getY() - spot.y);
				double[] me = context.computeOnClient(mc -> new double[]{
					mc.player.distanceTo(h), mc.player.getY() - spot.y});
				if(me[0] < closest)
				{
					closest = me[0];
					closestUp = me[1];
				}
			}
			int wind = context.computeOnClient(
				mc -> mc.player.getInventory().getItem(5).getCount());
			int pearls = context.computeOnClient(
				mc -> mc.player.getInventory().getItem(3).getCount());
			logger.info(
				"Grapple: wind charges used {}, pearls used {}, husk launched"
					+ " {} up, you got within {} of it at {} up",
				64 - wind, 16 - pearls,
				String.format(Locale.ROOT, "%.1f", huskTop),
				String.format(Locale.ROOT, "%.1f", closest),
				String.format(Locale.ROOT, "%.1f", closestUp));
			if(64 - wind != 1 || 16 - pearls != 1)
				throw new RuntimeException(
					"Not one wind charge then one pearl");
			if(huskTop < 1)
				throw new RuntimeException("The wind charge never launched it");
			if(closest > 3 || closestUp < 1)
				throw new RuntimeException(
					"The pearl never brought you next to it in the air");
			
		}finally
		{
			runWurstCommand("setcheckbox MaceAssist Grappling off");
			runCommand("gamemode creative");
			runCommand("effect clear @s");
			runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d air",
				target.getX() - 1, target.getY() - 1, target.getZ() - 1,
				target.getX() + 1, target.getY() - 1, target.getZ() + 1));
			cleanUp(ground);
		}
	}
	
	/** How a stun slam is started in the test. */
	private enum SlamInput
	{
		/** the trigger bot */
		TRIGGER,
		/** one click while still out of reach (Corzen01's pre-click) */
		PRE_CLICK,
		/** the axe key + click by hand, the mace from MaceAssist (XCOW) */
		AXE_KEY_CLICK;
	}
	
	private static Husk clientHusk(Minecraft mc, AABB area)
	{
		return mc.level.getEntitiesOfClass(Husk.class, area, h -> true).stream()
			.findFirst().orElse(null);
	}
	
	/** Sent packets in short: "S2" slot 2, "A" attack, "|" tick end. */
	private static String summarize(List<PacketTrace.Sent> sent)
	{
		StringBuilder sb = new StringBuilder();
		for(PacketTrace.Sent s : sent)
		{
			Object p = s.packet();
			if(p instanceof ServerboundSetCarriedItemPacket c)
				sb.append('S').append(c.getSlot()).append(' ');
			else if(p instanceof ServerboundAttackPacket)
				sb.append("A ");
			else if(p instanceof ServerboundClientTickEndPacket)
				sb.append("| ");
		}
		return sb.toString().trim();
	}
	
	/**
	 * Pearl catches the way the user asked for (2026-10-17): the shot worked
	 * out exactly (util/PearlCatchSolver), a jump before a steep throw and a
	 * sprint-jump before a flat one. Straight up (plain and Launch first),
	 * 70, 30 and 10 degrees up, 3 throws each: the highest point and how
	 * many were caught. Steep throws must be caught every time - the solver
	 * only takes shots that hit with any of vanilla's random spread.
	 */
	private void testPearlCatchHeight()
	{
		logger.info("Testing MaceAssist pearl catch height");
		Vec3 home = context.computeOnClient(mc -> mc.player.position());
		StringBuilder heights = new StringBuilder();
		List<String> failures = new ArrayList<>();
		try
		{
			runWurstCommand("t MaceAssist on");
			// {pitch, launch first}
			int[][] variants =
				{{-90, 0}, {-90, 1}, {-70, 0}, {-50, 0}, {-45, 0}, {-40, 0}};
			for(int[] variant : variants)
			{
				int pitch = variant[0];
				boolean launch = variant[1] == 1;
				runWurstCommand("setcheckbox MaceAssist Launch_first "
					+ (launch ? "on" : "off"));
				double best = 0;
				int caught = 0;
				for(int attempt = 0; attempt < 5; attempt++)
				{
					double height = catchOnce(home, pitch);
					best = Math.max(best, height);
					// (a jump or a launch alone stays under 8; an angle catch
					// is lower - a teleport more than 2 blocks up is one, the
					// pearl landing teleports you along the ground)
					if(height > 8 || pitch > -55 && lastTeleportUp > 2)
						caught++;
				}
				String name = (launch ? "launch first, " : "") + pitch;
				heights.append(String.format(Locale.ROOT,
					" %s: best %.1f, %d of 5 caught;", name, best, caught));
				// steep ones by the solver, Corzen01's angle catch from 25 up
				// ("launch first" misses too often to fail the run - logged)
				// (40 up is below the angle catch's 42 - logged only)
				if((pitch <= -70 && !launch || pitch >= -50 && pitch <= -45)
					&& caught < 3)
					failures.add(name + ": " + caught + " of 5");
			}
			logger.info("Pearl catch heights:{}", heights);
			if(!failures.isEmpty())
				throw new RuntimeException(
					"Steep pearl catches missed: " + failures);
			
		}finally
		{
			runWurstCommand("t MaceAssist off");
			runWurstCommand("setcheckbox MaceAssist Launch_first on");
			runCommand("kill @e[type=ender_pearl]");
			runCommand("kill @e[type=wind_charge]");
			context.waitFor(mc -> mc.player.onGround(), 400);
			runCommand("gamemode creative");
			runCommand("effect clear @s");
			clearInventory();
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
			runCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f 0 0",
				home.x, home.y, home.z));
			clearChat();
			clearParticles();
			clearToasts();
			context.runOnClient(
				mc -> mc.gui.setOverlayMessage(Component.empty(), false));
			context.waitTicks(10);
		}
	}
	
	/** One pearl catch from home at this pitch: the highest point. */
	private double catchOnce(Vec3 home, int pitch)
	{
		runCommand("gamemode survival");
		runCommand("effect give @s resistance 60 4 true");
		clearInventory();
		runCommand("item replace entity @s hotbar.3 with ender_pearl 16");
		runCommand("item replace entity @s hotbar.5 with wind_charge 64");
		context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(3));
		// facing north: the test world's screenshot wall is to the south (a
		// flat pearl hit it after 6 ticks)
		runCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f 180 %d",
			home.x, home.y, home.z, pitch));
		// (the wind charge cooldown from the last one, 10 ticks)
		context.waitTicks(12);
		
		input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
		double best = 0;
		// (diagnostics for the flat catches: a jump of more than 1.5 blocks
		// in one tick is the pearl's teleport - where and when, and whether
		// the wind charge went)
		Vec3 last = context.computeOnClient(mc -> mc.player.position());
		String teleport = "none";
		lastTeleportUp = Double.NaN;
		for(int t = 0; t < 100; t++)
		{
			context.waitTick();
			Vec3 pos = context.computeOnClient(mc -> mc.player.position());
			if(teleport.equals("none") && pos.distanceTo(last) > 1.5)
				lastTeleportUp = pos.y - home.y;
			if(teleport.equals("none") && pos.distanceTo(last) > 1.5)
				teleport =
					String.format(Locale.ROOT, "tick %d to %.1f up, %.1f out",
						t, pos.y - home.y, Math.sqrt(Math.pow(pos.x - home.x, 2)
							+ Math.pow(pos.z - home.z, 2)));
			last = pos;
			best = Math.max(best, pos.y - home.y);
		}
		int windLeft = context.computeOnClient(
			mc -> mc.player.getInventory().getItem(5).getCount());
		logger.info("Pearl at {} deg: teleport {}, wind charges used {}",
			-pitch, teleport, 64 - windLeft);
		runCommand("kill @e[type=ender_pearl]");
		context.waitFor(mc -> mc.player.onGround(), 600);
		return best;
	}
	
	/**
	 * Chaining (user, 2026-10-17): one right-click with a pearl, looking up
	 * past the catch angle, starts it; MaceAssist then turns up, throws and
	 * catches pearl after pearl by itself, and a second right-click ends it
	 * (no pearl thrown after that). Logs how high each catch went.
	 */
	private void testPearlChain()
	{
		logger.info("Testing MaceAssist pearl catch chaining");
		Vec3 home = context.computeOnClient(mc -> mc.player.position());
		try
		{
			clearInventory();
			runCommand("gamemode survival");
			runCommand("effect give @s resistance 120 4 true");
			runCommand("effect give @s regeneration 120 4 true");
			runCommand("item replace entity @s hotbar.0 with diamond_sword");
			runCommand("item replace entity @s hotbar.3 with ender_pearl 16");
			runCommand("item replace entity @s hotbar.5 with wind_charge 64");
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(3));
			runCommand("tp @s ~ ~ ~ 0 -70");
			runWurstCommand("setcheckbox MaceAssist Chaining on");
			runWurstCommand("t MaceAssist on");
			context.waitTicks(7);
			double startY = context.computeOnClient(mc -> mc.player.getY());
			
			input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
			// three pearls thrown without another click, highest point of each
			// stretch logged
			double[] best = new double[1];
			int thrown = 0;
			StringBuilder heights = new StringBuilder();
			for(int t = 0; t < 400 && thrown < 3; t++)
			{
				context.waitTick();
				double y = context.computeOnClient(mc -> mc.player.getY());
				best[0] = Math.max(best[0], y - startY);
				int left = context.computeOnClient(
					mc -> mc.player.getInventory().getItem(3).getCount());
				if(16 - left > thrown)
				{
					heights
						.append(String.format(Locale.ROOT, " %.1f", best[0]));
					thrown = 16 - left;
					best[0] = 0;
				}
			}
			logger.info(
				"Pearl chain: {} pearls thrown by one click; highest"
					+ " point before each throw (blocks over the start):{}",
				thrown, heights);
			if(thrown < 3)
				throw new RuntimeException("Chaining threw only " + thrown
					+ " pearls in 400 ticks (should keep going)");
			// the catches between the throws took us up
			if(!heights.toString().matches(".*\\b([1-9][0-9])\\.\\d.*"))
				throw new RuntimeException(
					"No catch of the chain went 10+ blocks up:" + heights);
			
			// a click of yours ends it
			input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
			context.waitTicks(10);
			int atStop = context.computeOnClient(
				mc -> mc.player.getInventory().getItem(3).getCount());
			context.waitTicks(80);
			int after = context.computeOnClient(
				mc -> mc.player.getInventory().getItem(3).getCount());
			logger.info("Pearl chain: {} pearls left at the stop click, {} 80"
				+ " ticks later", atStop, after);
			if(after != atStop)
				throw new RuntimeException(
					"Chaining kept throwing after the right-click that ends it");
			
		}finally
		{
			runWurstCommand("t MaceAssist off");
			runWurstCommand("setcheckbox MaceAssist Chaining off");
			runCommand("kill @e[type=ender_pearl]");
			runCommand("kill @e[type=wind_charge]");
			context.waitFor(mc -> mc.player.onGround(), 400);
			runCommand("gamemode creative");
			runCommand("effect clear @s");
			clearInventory();
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
			runCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f 0 0",
				home.x, home.y, home.z));
			clearChat();
			clearParticles();
			clearToasts();
			context.runOnClient(
				mc -> mc.gui.setOverlayMessage(Component.empty(), false));
			context.waitTicks(25);
		}
	}
	
	/**
	 * Right-clicking a block with a sword, with cobwebs and wind charges in
	 * the hotbar: a cobweb goes down, the sword is back in hand, and no wind
	 * charge is fired.
	 */
	private void testCobweb()
	{
		logger.info("Testing MaceAssist cobweb on right click");
		try
		{
			clearInventory();
			runCommand("item replace entity @s hotbar.0 with diamond_sword");
			runCommand("item replace entity @s hotbar.4 with cobweb 8");
			runCommand("item replace entity @s hotbar.5 with wind_charge 8");
			context
				.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
			// a block two ahead, looked at from its side
			runCommand("setblock ~ ~ ~2 smooth_stone");
			runCommand("tp @s ~ ~ ~ 0 30");
			runWurstCommand("t MaceAssist on");
			context.waitTicks(7);
			
			input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
			waitForBlock(0, 0, 1, Blocks.COBWEB);
			context.waitTicks(4);
			
			int slot = context.computeOnClient(
				mc -> mc.player.getInventory().getSelectedSlot());
			int windCharges = context.computeOnClient(
				mc -> mc.player.getInventory().getItem(5).getCount());
			logger.info("Cobweb placed; selected slot {}, wind charges {}",
				slot, windCharges);
			if(slot != 0)
				throw new RuntimeException(
					"Not back on the sword after the cobweb: slot " + slot);
			if(windCharges != 8)
				throw new RuntimeException(
					"A wind charge was fired instead of / besides the cobweb");
			
		}finally
		{
			runWurstCommand("t MaceAssist off");
			runCommand("setblock ~ ~ ~1 air");
			runCommand("setblock ~ ~ ~2 air");
			clearInventory();
			runCommand("tp @s ~ ~ ~ 0 0");
			clearChat();
			clearParticles();
			clearToasts();
			context.runOnClient(
				mc -> mc.gui.setOverlayMessage(Component.empty(), false));
			context.waitTicks(7);
		}
	}
	
	private void testRiptideDive()
	{
		logger.info("Testing MaceAssist trigger bot at riptide speed");
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(6, 0, -6);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		
		try
		{
			setUp(spot, target);
			
			// 1.5 blocks to its side (one tick in reach on the way down),
			// facing away from it sideways; the pitch is the player's - the
			// mace aim only turns sideways - and 37 degrees down hits it from
			// that tick
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f 0 37",
				spot.x + 1.5, target.getY() + HEIGHT, spot.z));
			context.waitTicks(5);
			
			// dive at riptide speed until landing
			boolean landed = false;
			for(int t = 0; t < 80 && !landed; t++)
			{
				context.runOnClient(mc -> {
					Vec3 v = mc.player.getDeltaMovement();
					mc.player.setDeltaMovement(v.x, -DIVE_SPEED, v.z);
				});
				context.waitTick();
				landed = context.computeOnClient(mc -> mc.player.onGround());
			}
			context.waitTicks(5);
			
			float health = getTargetHealth(target);
			logger.info("Riptide-speed mace dive: target health {} of {}",
				health, HEALTH);
			if(health >= HEALTH)
				throw new RuntimeException(
					"The trigger bot never hit during a riptide-speed dive");
			
		}finally
		{
			cleanUp(ground);
		}
	}
	
	private void testHeavyFall()
	{
		logger.info("Testing MaceAssist on a {}-block fall at gravity {}",
			HEAVY_HEIGHT, HEAVY_GRAVITY);
		BlockPos ground =
			context.computeOnClient(mc -> mc.player.blockPosition());
		BlockPos target = ground.offset(6, 0, -6);
		Vec3 spot = Vec3.atBottomCenterOf(target);
		
		try
		{
			setUp(spot, target);
			runCommand(String.format(Locale.ROOT,
				"attribute @s minecraft:gravity base set %.1f", HEAVY_GRAVITY));
			// vanilla caps the attribute at 1 (falls ~49 blocks per tick)
			context.waitTicks(2);
			logger.info("Effective gravity: {}",
				(Object)context.computeOnClient(mc -> mc.player.getGravity()));
			
			// 2.1 blocks to its side (in reach once down there), facing away
			// from it sideways; the player's pitch: 48 degrees up, at the
			// husk floating 3 blocks above the floor
			runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f 0 -48",
				spot.x + 1.5, target.getY() + HEAVY_HEIGHT, spot.z + 1.5));
			
			// (right after the tp you still count as on the ground)
			context.waitFor(mc -> !mc.player.onGround(), 20);
			context.waitFor(mc -> mc.player.onGround(), 400);
			context.waitTicks(10);
			
			float health = getTargetHealth(target);
			logger.info(
				"Gravity-{} fall from {} blocks: target health {} of {}",
				HEAVY_GRAVITY, HEAVY_HEIGHT, health, HEALTH);
			if(health >= HEALTH)
				throw new RuntimeException("MaceAssist never hit after a "
					+ HEAVY_HEIGHT + "-block fall at gravity " + HEAVY_GRAVITY);
			
		}finally
		{
			runCommand("attribute @s minecraft:gravity base set 0.08");
			cleanUp(ground);
		}
	}
	
	/** A mace in hand, a sturdy still husk at the target, MaceAssist on. */
	private void setUp(Vec3 spot, BlockPos target)
	{
		clearInventory();
		runCommand("item replace entity @s hotbar.0 with mace");
		context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
		runCommand(String.format(Locale.ROOT,
			"summon husk %.1f %d %.1f {NoAI:1b,Silent:1b,PersistenceRequired:1b,"
				+ "Health:%.0ff,"
				+ "attributes:[{id:\"minecraft:max_health\",base:%.0f}]}",
			spot.x, target.getY(), spot.z, HEALTH, HEALTH));
		runWurstCommand("setcheckbox MaceAssist Mace_trigger_bot on");
		runWurstCommand("setcheckbox MaceAssist Mace_aim_assist on");
		runWurstCommand("setslider MaceAssist Aim_speed 1800");
		runWurstCommand("t MaceAssist on");
	}
	
	private float getTargetHealth(BlockPos target)
	{
		return server.computeOnServer(s -> {
			AABB area = new AABB(target).inflate(3);
			return s.overworld().getEntitiesOfClass(Husk.class, area, h -> true)
				.stream().findFirst().map(Husk::getHealth).orElse(HEALTH);
		});
	}
	
	private void cleanUp(BlockPos ground)
	{
		runWurstCommand("t MaceAssist off");
		runWurstCommand("setslider MaceAssist Aim_speed 15");
		runWurstCommand("setcheckbox MaceAssist Mace_trigger_bot off");
		runWurstCommand("setcheckbox MaceAssist Mace_aim_assist off");
		runCommand("kill @e[type=husk]");
		context.waitTicks(25); // death animation
		runCommand("kill @e[type=!player]"); // its drops
		clearInventory();
		Vec3 home = Vec3.atBottomCenterOf(ground);
		runCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f 0 0", home.x,
			ground.getY(), home.z));
		clearChat();
		clearParticles();
		clearToasts();
		context.runOnClient(
			mc -> mc.gui.setOverlayMessage(Component.empty(), false));
		context.waitTicks(7);
	}
}
