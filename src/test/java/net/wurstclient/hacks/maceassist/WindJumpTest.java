/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;

import org.junit.jupiter.api.Test;

import net.minecraft.world.phys.Vec3;

/**
 * The jump goes into the tick right before the blast: played out against a
 * server with any ping and any offset between its ticks and ours.
 */
public class WindJumpTest
{
	private static final Vec3 FEET = Vec3.ZERO;
	private static final double EYES = 1.62;
	private static final double TICK = 50;
	/** Straight down on flat ground. */
	private static final Vec3 BELOW = new Vec3(0, 0.25, 0);
	
	private static double[] heights(Vec3 blast, int behind)
	{
		return WindJump.heights(FEET, EYES, blast, 0.42, 0.08, behind);
	}
	
	@Test
	public void theLastTickBeforeTheBlastIsTheHighest()
	{
		for(int behind = 0; behind < 6; behind++)
		{
			double[] h = heights(BELOW, behind);
			System.out.printf(
				"WINDJUMP %d ticks behind: none %.1f, last tick %.1f, two"
					+ " before %.1f, three %.1f, four %.1f blocks%n",
				behind, h[0], h[1], h[2], h[3], h[4]);
			for(int i = 2; i < h.length; i++)
				assertTrue(h[1] > h[i], "tick " + i + " beats the last one");
			assertTrue(h[1] > h[0] + 4, "a jump hardly helps: " + h[1]);
		}
	}
	
	@Test
	public void onlyABlastAtTheFeetCounts()
	{
		assertTrue(WindJump.upwardPush(FEET, EYES, BELOW) > 1);
		// next to them
		assertTrue(
			WindJump.upwardPush(FEET, EYES, new Vec3(0.9, 0.25, 0)) > 0.42);
		// two blocks ahead, at a wall in front of the face, out of reach
		assertTrue(
			WindJump.upwardPush(FEET, EYES, new Vec3(2, 0.25, 0)) < 0.42);
		assertTrue(
			WindJump.upwardPush(FEET, EYES, new Vec3(0.6, 1.6, 0)) < 0.42);
		assertEquals(0, WindJump.upwardPush(FEET, EYES, new Vec3(3, 0.25, 0)));
	}
	
	/**
	 * Throws with every ping from 0 to 250 ms, the server's ticks anywhere
	 * between ours: which tick jumps, against the best one there was.
	 */
	@Test
	public void jumpsInTheRightTickAtAnyPing()
	{
		Random random = new Random(5);
		for(int flight = 1; flight <= 2; flight++)
		{
			int throwsMade = 0;
			int exact = 0;
			int early = 0;
			int late = 0;
			double lost = 0;
			for(double ping = 0; ping <= 250; ping += 10)
				for(int i = 0; i < 400; i++)
				{
					// the throw waits for the server's next tick
					double spawn = ping + random.nextDouble() * TICK;
					// that tick's end: how long the server takes for one,
					// plus what the network adds or takes
					double blast = Math.max(spawn,
						spawn + (flight - 1) * TICK + random.nextDouble() * 8
							+ random.nextGaussian() * 1.5);
					int behind = ping < 10 ? 0 : (int)Math.ceil(ping / TICK);
					double[] h = heights(BELOW, behind);
					
					int jumped = play(ping, spawn, blast, flight, h);
					// the last tick that starts before the blast arrives
					int best = (int)Math.ceil(blast / TICK) - 1;
					throwsMade++;
					if(jumped == best)
						exact++;
					else if(jumped >= 0 && jumped < best)
						early++;
					else
						late++;
					int before = jumped < 0 ? 0 : best - jumped + 1;
					lost += h[1] - h[Math.max(0, before)];
				}
			System.out.printf(
				"WINDJUMP hit in server tick %d: %d throws, %.1f%% exact,"
					+ " %.1f%% early, %.1f%% late or never, %.2f blocks lost"
					+ " on average%n",
				flight, throwsMade, 100.0 * exact / throwsMade,
				100.0 * early / throwsMade, 100.0 * late / throwsMade,
				lost / throwsMade);
			
			// Standing, the spawn packet tells: a perfect jump. Sneaking,
			// nothing comes back in time: only the ping to go by, and too
			// early costs less than too late
			if(flight == 2)
				assertTrue(exact > 0.9 * throwsMade, "exact: " + exact);
			assertTrue(late < 0.02 * throwsMade, "too late: " + late);
			assertTrue(lost / throwsMade < (flight == 2 ? 0.1 : 0.6),
				"blocks lost: " + lost / throwsMade);
		}
	}
	
	/** The client tick (0 = the throw's) that jumps, or -1. */
	private static int play(double ping, double spawn, double blast, int flight,
		double[] heights)
	{
		for(int tick = 0; tick < 20; tick++)
		{
			double now = tick * TICK;
			if(now >= blast)
				return -1;
			double[] window = WindJump.arrival(now, ping,
				spawn <= now ? spawn : Double.NaN, flight, TICK);
			if(WindJump.isBestTick(window[0], window[1], TICK, heights))
				return tick;
		}
		return -1;
	}
}
