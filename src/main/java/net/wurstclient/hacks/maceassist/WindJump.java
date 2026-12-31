/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import java.util.ArrayDeque;
import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.WurstClient;
import net.wurstclient.util.KeyPresser;
import net.wurstclient.util.Rotation;

/**
 * Jumps in the one tick that adds the most height to a wind charge thrown at
 * your feet (user, 2026-12-31).
 *
 * <p>
 * From the 26.1.2 bytecode: the blast is <b>added</b> to your speed, a jump
 * <b>replaces</b> it ({@code max(0.42, vy)}). So a jump after the blast adds
 * nothing (6.9 blocks up), one before it adds what's left of it when the
 * blast arrives - the most in the very last tick before it (11.5 blocks; two
 * ticks before 11.2, three 8 to 10).
 *
 * <p>
 * When the blast arrives: the wind charge leaves your eyes at 1.5 blocks a
 * tick, its first step in the server tick that handles the throw. Straight
 * down on flat ground it hits in the second step, so its spawn packet comes
 * one server tick before the knockback, whatever the ping: the jump goes into
 * the first client tick after the spawn packet. Without ping, that's one tick
 * after the throw. Sneaking (eyes at 1.27) it hits in the first step, and the
 * jump has to go out before anything came back: from the delay measured on
 * the throws before.
 */
public final class WindJump
{
	private static final Minecraft MC = WurstClient.MC;
	
	/** Blocks per tick (WindChargeItem). */
	private static final double SPEED = 1.5;
	/** The knockback ends this far away: twice the explosion's radius. */
	private static final double REACH = 2 * 1.2;
	/** WindCharge.EXPLOSION_DAMAGE_CALCULATOR's knockback multiplier. */
	private static final double KNOCKBACK = 1.22;
	/** A block hit explodes this far in front of the face. */
	private static final double OFF_THE_FACE = 0.25;
	/** Not at your feet if it takes longer than this to hit something. */
	private static final int MAX_FLIGHT = 4;
	/**
	 * Only a blast that throws you up at least as fast as a jump does: at
	 * your feet or up to ~1.3 blocks from them.
	 */
	private static final double MIN_UP = 0.42;
	/** Blocks a jump has to add to be worth it. */
	private static final double WORTH = 0.1;
	/** Ticks before the blast that are looked at. */
	private static final int LOOKAHEAD = 12;
	/** How far off a packet's arrival can be, either way. */
	private static final double JITTER_MS = 2;
	/** No spawn packet after this long: the server refused the throw. */
	private static final double GIVE_UP_MS = 1500;
	
	/** A throw under way. */
	private record Throw(long nanos, int flightTicks, Vec3 blast)
	{}
	
	private Throw current;
	/** When the server's spawn packet for it came (netty thread); 0 = not. */
	private volatile long spawnNanos;
	/** Throw to spawn packet, ms, of the last few throws. */
	private final ArrayDeque<Double> delays = new ArrayDeque<>();
	private boolean delayNoted;
	
	/** The last client ticks' real lengths, ms. */
	private final double[] tickLengths = {50, 50, 50, 50, 50};
	private int nextTickLength;
	private long lastTickNanos;
	
	public void reset()
	{
		current = null;
		spawnNanos = 0;
		delays.clear();
		lastTickNanos = 0;
	}
	
	/**
	 * A use packet of ours went out.
	 *
	 * @param known
	 *            the movement the server knows for us; a projectile gets it
	 *            on top of its own speed
	 */
	public void onUseSent(ServerboundUseItemPacket packet, Vec3 known)
	{
		LocalPlayer player = MC.player;
		// (nothing else sends one off the client's own thread)
		if(player == null || !MC.isSameThread() || !threwWindCharge(packet))
			return;
		
		current = null;
		Vec3 from = new Vec3(player.getX(), player.getEyeY(), player.getZ());
		Vec3 step = new Rotation(packet.getYRot(), packet.getXRot()).toLookVec()
			.scale(SPEED)
			.add(known.x, player.onGround() ? 0 : known.y, known.z);
		
		for(int tick = 1; tick <= MAX_FLIGHT; tick++)
		{
			Vec3 to = from.add(step);
			BlockHitResult hit = MC.level.clip(new ClipContext(from, to,
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
			if(hit.getType() != HitResult.Type.MISS)
			{
				Vec3 blast = hit.getLocation()
					.add(Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i())
						.scale(OFF_THE_FACE));
				spawnNanos = 0;
				delayNoted = false;
				current = new Throw(System.nanoTime(), tick, blast);
				return;
			}
			from = to;
		}
	}
	
	/**
	 * Whether the use just sent threw a wind charge: the client has used it
	 * too by then, so its cooldown has just started.
	 */
	private boolean threwWindCharge(ServerboundUseItemPacket packet)
	{
		ItemStack held = MC.player.getItemInHand(packet.getHand());
		// (empty: it was the last one)
		if(!held.is(Items.WIND_CHARGE) && !held.isEmpty())
			return false;
		
		float cooldown = MC.player.getCooldowns()
			.getCooldownPercent(new ItemStack(Items.WIND_CHARGE), 0);
		// (no cooldown at all: a server took it off the item)
		return cooldown >= 1 || cooldown <= 0 && !held.isEmpty();
	}
	
	/** Any entity's spawn packet (netty thread: only notes the time). */
	public void onSpawn(ClientboundAddEntityPacket packet)
	{
		LocalPlayer player = MC.player;
		if(player != null && packet.getType() == EntityType.WIND_CHARGE
			&& packet.getData() == player.getId() && spawnNanos == 0)
			spawnNanos = System.nanoTime();
	}
	
	/**
	 * Once per tick, before its movement and after everything that may throw.
	 *
	 * @param timerSpeed
	 *            client ticks per server tick
	 */
	public void onUpdate(double timerSpeed)
	{
		long now = System.nanoTime();
		if(lastTickNanos != 0)
		{
			tickLengths[nextTickLength] = (now - lastTickNanos) / 1e6;
			nextTickLength = (nextTickLength + 1) % tickLengths.length;
		}
		lastTickNanos = now;
		
		Throw t = current;
		if(t == null)
			return;
		
		double tickMs = median(tickLengths);
		double serverTickMs = tickMs * timerSpeed;
		double age = (now - t.nanos) / 1e6;
		long spawned = spawnNanos;
		if(spawned != 0 && !delayNoted)
		{
			delayNoted = true;
			delays.addLast((spawned - t.nanos) / 1e6);
			if(delays.size() > 8)
				delays.removeFirst();
		}
		
		// measured on earlier throws (each waited half a server tick on
		// average), else the tab list's
		double ping = delays.isEmpty() ? tabListPing()
			: Math.max(0, median(delays.stream().mapToDouble(d -> d).toArray())
				- serverTickMs / 2);
		double[] window = arrival(age, ping,
			spawned == 0 ? Double.NaN : (spawned - t.nanos) / 1e6,
			t.flightTicks, serverTickMs);
		
		if(window[1] < 0 && spawned != 0 || age > GIVE_UP_MS)
		{
			current = null;
			return;
		}
		
		LocalPlayer player = MC.player;
		if(!player.onGround() || player.isPassenger() || player.isInWater()
			|| player.isInLava() || MC.screen != null)
			return;
		Vec3 feet = player.position();
		double eyeHeight = player.getEyeHeight();
		if(upwardPush(feet, eyeHeight, t.blast) < MIN_UP)
			return;
		
		int behind = ping < 10 ? 0 : (int)Math.ceil(ping / serverTickMs);
		double jump = player.getAttributeValue(Attributes.JUMP_STRENGTH)
			+ player.getJumpBoostPower();
		double[] heights = heights(feet, eyeHeight, t.blast, jump,
			player.getGravity(), behind);
		if(!isBestTick(window[0], window[1], tickMs, heights))
			return;
		
		KeyPresser.press(MC.options.keyJump);
		current = null;
	}
	
	/** Your ping in milliseconds, as the server measures it. */
	public static double tabListPing()
	{
		PlayerInfo info = MC.getConnection().getPlayerInfo(MC.player.getUUID());
		return info == null ? 0 : Math.max(0, info.getLatency());
	}
	
	private static double median(double[] values)
	{
		double[] sorted = values.clone();
		Arrays.sort(sorted);
		return sorted[sorted.length / 2];
	}
	
	// ── The math (WindJumpTest) ──
	
	/**
	 * When the blast arrives: {earliest, latest} ms from now.
	 *
	 * @param age
	 *            ms since the throw
	 * @param ping
	 *            ms there and back, for as long as the spawn packet isn't in
	 * @param spawn
	 *            ms from the throw to the wind charge's spawn packet; NaN =
	 *            not in yet
	 * @param flightTicks
	 *            the server tick of its flight that hits (1 = the throw's own)
	 */
	static double[] arrival(double age, double ping, double spawn,
		int flightTicks, double serverTickMs)
	{
		double flight = (flightTicks - 1) * serverTickMs;
		if(!Double.isNaN(spawn))
		{
			double earliest = spawn - age + flight - JITTER_MS;
			// (sent when that server tick is done, not when it starts)
			return new double[]{earliest,
				earliest + 2 * JITTER_MS + serverTickMs / 4};
		}
		
		// somewhere in the server tick after the throw got there; the spawn
		// packet hasn't come before now. (No jitter allowed for here: it made
		// 1 jump in 6 go out a tick early, just in case)
		return new double[]{Math.max(ping, age) - age + flight,
			Math.max(ping + serverTickMs, age + JITTER_MS) - age + flight
				+ JITTER_MS};
	}
	
	/** How fast the blast throws someone standing there up, blocks/tick. */
	static double upwardPush(Vec3 feet, double eyeHeight, Vec3 blast)
	{
		double distance = feet.distanceTo(blast) / REACH;
		if(distance > 1)
			return 0;
		// away from the blast, measured from the eyes
		Vec3 away = feet.add(0, eyeHeight, 0).subtract(blast).normalize();
		return (1 - distance) * KNOCKBACK * away.y;
	}
	
	/**
	 * How high you get if the blast arrives [index] ticks into the jump; [0]
	 * = no jump, or one after the blast.
	 *
	 * @param behind
	 *            the server blasts you where you were this many ticks ago
	 */
	static double[] heights(Vec3 feet, double eyeHeight, Vec3 blast,
		double jumpSpeed, double gravity, int behind)
	{
		double[] result = new double[LOOKAHEAD];
		double[] jumped = new double[LOOKAHEAD];
		// (standing still, vanilla keeps pulling you down a little)
		double standing = -gravity * 0.98;
		double speed = jumpSpeed;
		double up = 0;
		
		for(int ticks = 0; ticks < LOOKAHEAD; ticks++)
		{
			if(ticks > 0)
			{
				up += speed;
				speed = (speed - gravity) * 0.98;
				if(up <= 0)
				{
					up = 0;
					speed = standing;
				}
			}
			jumped[ticks] = up;
			
			double known = jumped[Math.max(0, ticks - behind)];
			double push = upwardPush(feet.add(0, known, 0), eyeHeight, blast);
			result[ticks] =
				top(up, (ticks == 0 ? standing : speed) + push, gravity);
		}
		return result;
	}
	
	private static double top(double height, double speed, double gravity)
	{
		while(speed > 0)
		{
			height += speed;
			speed = (speed - gravity) * 0.98;
		}
		return height;
	}
	
	/**
	 * Whether a jump now gets you higher on average than one in any later
	 * tick, with the blast arriving any time between {@code earliest} and
	 * {@code latest} (ms from now).
	 */
	static boolean isBestTick(double earliest, double latest, double tickMs,
		double[] heights)
	{
		double now = average(earliest, latest, tickMs, heights, 0);
		if(now < heights[0] + WORTH)
			return false;
		for(int wait = 1; wait < heights.length; wait++)
			if(average(earliest, latest, tickMs, heights, wait) > now)
				return false;
		return true;
	}
	
	/** The height you get on average if you jump in {@code wait} ticks. */
	private static double average(double earliest, double latest, double tickMs,
		double[] heights, int wait)
	{
		double jump = wait * tickMs;
		double sum = 0;
		double counted = 0;
		for(int ticks = 1; ticks < heights.length; ticks++)
		{
			double from = Math.max(earliest, jump + (ticks - 1) * tickMs);
			double to = Math.min(latest, jump + ticks * tickMs);
			if(to <= from)
				continue;
			double share = (to - from) / (latest - earliest);
			sum += share * heights[ticks];
			counted += share;
		}
		// before the jump, or long after it: nothing gained
		return sum + (1 - counted) * heights[0];
	}
}
