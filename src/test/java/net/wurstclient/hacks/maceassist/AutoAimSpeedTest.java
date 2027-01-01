/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;

import org.junit.jupiter.api.Test;

import net.minecraft.util.Mth;
import net.wurstclient.util.AimYield;
import net.wurstclient.util.CameraAim;
import net.wurstclient.util.HumanAim;

/**
 * Mace drops from every height onto a target that stands, strafes, or lands
 * first and runs off: with the auto speed, the crosshair has to be on it
 * before you hit the ground - without turning faster than it has to.
 */
public class AutoAimSpeedTest
{
	private static final double FRAME = 1 / 120.0;
	private static final double GRAVITY = 0.08;
	/** Half a player's width. */
	private static final double HALF_WIDTH = 0.3;
	private static final double NEVER = Double.POSITIVE_INFINITY;
	
	private enum Target
	{
		STANDS,
		STRAFES,
		LANDS_AND_RUNS;
	}
	
	/**
	 * @param onIt
	 *            share of the drops with the crosshair on the target in the
	 *            last two ticks before the ground
	 * @param top
	 *            the fastest the aim turned toward it, average over the drops
	 */
	private record Result(double onIt, double secondsToTarget, double top)
	{}
	
	/** Seconds from the aim's start, 1.5 blocks into the fall. */
	private static double fall(double blocks)
	{
		return AutoAimSpeed.fallSeconds(Math.max(0, blocks), -0.45, GRAVITY);
	}
	
	/**
	 * @param fixed
	 *            the slider's degrees per second; 0 = auto
	 */
	private static Result drops(double fixed, double height, double angle,
		Target target, int runs)
	{
		int hits = 0;
		int reached = 0;
		double toTarget = 0;
		double tops = 0;
		for(int run = 0; run < runs; run++)
		{
			Random random = new Random(run * 31L + (long)angle);
			HumanAim aim = new HumanAim(new Random(run));
			AimYield yield = new AimYield();
			long now = 1_000_000_000L;
			double ground = fall(height - 1.5);
			// eyes 3 blocks over its head
			double reach = fall(height - 1.5 - 3.18);
			// it's in the air too, and lands before you
			double lands = target == Target.LANDS_AND_RUNS
				? ground * (0.4 + 0.4 * random.nextDouble()) : NEVER;
			double distance = 1.5 + 2 * random.nextDouble();
			double runDir = random.nextDouble() * 2 * Math.PI;
			int strafe = random.nextBoolean() ? 1 : -1;
			
			aim.seed(0, 0, now);
			aim.startTurn(now);
			double x = distance * Math.sin(Math.toRadians(angle));
			double z = distance * Math.cos(Math.toRadians(angle));
			double lastNeed = angle;
			double lastStep = 0;
			double top = 0;
			boolean hit = true;
			double first = Double.NaN;
			for(double t = 0; t < ground - 0.05; t += FRAME)
			{
				now += (long)(FRAME * 1e9);
				if(target == Target.STRAFES)
				{
					if(random.nextDouble() < FRAME / 0.5)
						strafe = -strafe;
					// around you at a sprint
					double step = 4.3 * FRAME * strafe / Math.hypot(x, z);
					double oldX = x;
					x += z * step;
					z -= oldX * step;
				}else if(t > lands)
				{
					x += Math.sin(runDir) * 5.6 * FRAME;
					z += Math.cos(runDir) * 5.6 * FRAME;
				}
				
				// (right over it, any direction is on it)
				double far = Math.max(Math.hypot(x, z), 0.1);
				double need = Math.toDegrees(Math.atan2(x, z));
				double tolerance = Math.toDegrees(Math.atan(HALF_WIDTH / far));
				aim.updateTracking(Mth.wrapDegrees(need - lastNeed) / FRAME, 0,
					FRAME);
				lastNeed = need;
				
				double left = Math.abs(Mth.wrapDegrees(need - aim.getYaw()));
				double max = Math.min(fixed, Math.max(340, 8 * left));
				if(fixed == 0)
				{
					double untilLands = t < lands ? lands - t : NEVER;
					max = AutoAimSpeed.speed(left, ground - t,
						Math.min(Math.max(0, reach - t), untilLands));
				}
				aim.hurryReaction(now, ground - t);
				yield.setMayHesitate(ground - t > CameraAim.TIME_TO_HESITATE);
				aim.setPullGain(
					yield.update(0, lastStep, need, FRAME, now / 1_000_000L));
				float before = aim.getYaw();
				aim.pidStep((float)need, 0, FRAME, now, max, tolerance, true);
				lastStep = Mth.wrapDegrees(aim.getYaw() - before);
				if(Double.isNaN(first))
					top = Math.max(top, Math.abs(lastStep) / FRAME);
				
				boolean on =
					Math.abs(Mth.wrapDegrees(need - aim.getYaw())) < tolerance
						|| far < HALF_WIDTH;
				if(on && Double.isNaN(first))
					first = t;
				if(t > ground - 0.15)
					hit &= on;
			}
			if(hit)
				hits++;
			tops += top;
			if(!Double.isNaN(first))
			{
				toTarget += first;
				reached++;
			}
		}
		return new Result(hits / (double)runs, toTarget / reached, tops / runs);
	}
	
	@Test
	public void onTheTargetBeforeTheGround()
	{
		for(Target target : Target.values())
			for(double height : new double[]{4, 6, 10, 20, 40})
				for(double angle : new double[]{30, 90, 170})
				{
					Result auto = drops(0, height, angle, target, 300);
					Result fixed = drops(635.5, height, angle, target, 300);
					System.out.printf(
						"AUTOAIM %-14s %2.0f up (%.2f s) %3.0f off | auto: on"
							+ " it %5.1f%%, there in %.2f s, top %4.0f/s |"
							+ " 635: %5.1f%%, %.2f s, %4.0f/s%n",
						target, height, fall(height - 1.5), angle,
						100 * auto.onIt, auto.secondsToTarget, auto.top,
						100 * fixed.onIt, fixed.secondsToTarget, fixed.top);
					
					String drop = target + ", " + height + " up, " + angle;
					// (below 6 blocks there's 0.2 s for it, reaction included)
					if(height >= 20 || height >= 10 && angle <= 90)
						assertTrue(auto.onIt > 0.97, drop + ": " + auto);
					// a fixed speed too: 60-67% on strafing targets while it
					// hesitated right up to the hit
					if(height >= 10 && angle <= 90)
						assertTrue(fixed.onIt > 0.97, drop + ": 635, " + fixed);
					assertTrue(auto.onIt >= fixed.onIt - 0.02,
						drop + ": 635 is better, " + fixed);
					// with time to spare, no snapping
					if(height >= 20)
						assertTrue(auto.top < 700, drop + ": " + auto);
				}
	}
	
	@Test
	public void fasterOnlyWhenTimeRunsOut()
	{
		// calm with time to spare, however far it is
		assertTrue(AutoAimSpeed.speed(180, 3, 2.5) <= 500);
		assertTrue(AutoAimSpeed.speed(10, 3, 2.5) < 200);
		assertTrue(AutoAimSpeed.speed(180, NEVER, NEVER) <= 500);
		// the closer the ground, the faster
		double last = 0;
		for(double time = 2; time > 0.2; time -= 0.05)
		{
			double speed = AutoAimSpeed.speed(120, time, NEVER);
			assertTrue(speed >= last);
			last = speed;
		}
		assertTrue(last > 1000, "at the end: " + last);
		assertEquals(AutoAimSpeed.FASTEST,
			AutoAimSpeed.speed(180, 0.01, NEVER));
		// getting into reach, or a target that lands first, hurries it a bit
		double calm = AutoAimSpeed.speed(90, 2, NEVER);
		double hurried = AutoAimSpeed.speed(90, 2, 0);
		assertTrue(hurried > calm && hurried <= 1.6 * calm);
	}
	
	@Test
	public void fallsLikeVanilla()
	{
		double y = 0;
		double speed = 0;
		for(int tick = 1; tick <= 60; tick++)
		{
			y += speed;
			speed = (speed - GRAVITY) * 0.98;
			if(tick > 1)
				assertEquals(tick / 20.0,
					AutoAimSpeed.fallSeconds(-y, 0, GRAVITY), 1e-6);
		}
		// thrown up first
		assertTrue(AutoAimSpeed.fallSeconds(5, 1, GRAVITY) > AutoAimSpeed
			.fallSeconds(5, 0, GRAVITY));
		assertEquals(0, AutoAimSpeed.fallSeconds(-1, 0, GRAVITY));
	}
}
