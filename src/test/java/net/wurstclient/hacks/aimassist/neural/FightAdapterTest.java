/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import net.wurstclient.hacks.aimassist.neural.OnlineLearner.NetPolicy;
import net.wurstclient.hacks.aimassist.neural.PvpSim.Policy;

/**
 * The in-fight adapter, in the simulator: series of fights against one
 * opponent, the adapter's offset carried from fight to fight like AimAssist
 * keeps it per player. It must do no worse than the same net without it
 * (same fights), learn something (the offset moves), and stay cheap.
 */
public class FightAdapterTest
{
	/**
	 * 100 series: with 40 the two means were 1.2 points of luck apart, and
	 * the check below allows 2.
	 */
	static int SERIES = Integer.getInteger("nn.series", 100),
		FIGHTS = Integer.getInteger("nn.fights", 8);
	
	@Test
	public void adaptsDuringFightsWithoutLosingGround() throws Exception
	{
		TestNet net = TestNet.get();
		int[] sizes = net.getSizes();
		float[] params = net.getParams();
		
		double sumOn = 0, sumOff = 0;
		int n = 0;
		long tests = 0;
		for(Supplier<Policy> opp : opponents(sizes, params))
		{
			double[] on = series(sizes, params, opp, true);
			double[] off = series(sizes, params, opp, false);
			System.out.printf(
				"%-12s adapting %.1f%% (later fights %.1f%%),"
					+ " fixed %.1f%% (later %.1f%%)%n",
				opp.get().getClass().getSimpleName(), on[0] * 100, on[1] * 100,
				off[0] * 100, off[1] * 100);
			sumOn += on[0];
			sumOff += off[0];
			tests += (long)on[2];
			n++;
		}
		System.out.printf("Mean: adapting %.1f%%, fixed %.1f%%; %d tests%n",
			sumOn / n * 100, sumOff / n * 100, tests);
		assertTrue(tests > 0, "never adapted");
		assertTrue(sumOn / n > sumOff / n - 0.02,
			"adapting " + sumOn / n + " vs fixed " + sumOff / n);
	}
	
	@Test
	public void staysFastAndKeepsItsOffset()
	{
		TestNet net = TestNet.get();
		int[] sizes = net.getSizes();
		FightAdapter a = new FightAdapter(sizes, net.getParams(), 1, true);
		float[] in = new float[NeuralObservation.SIZE];
		for(int i = 0; i < 200_000; i++)
		{
			in[i % in.length] = (i % 7) / 7F - 0.5F;
			a.forward(in);
			if(i % 20 == 0)
				a.reward(i % 40 == 0 ? 1 : -1);
		}
		// the fastest of 200 short runs: the average measured whatever else
		// the PC was doing, and failed the build for it
		double ns = Double.POSITIVE_INFINITY;
		for(int run = 0; run < 200; run++)
		{
			long t0 = System.nanoTime();
			int reps = 5000;
			for(int i = 0; i < reps; i++)
			{
				a.forward(in);
				if(i % 20 == 0)
					a.reward(1);
			}
			ns = Math.min(ns, (System.nanoTime() - t0) / (double)reps);
		}
		System.out.printf("%.0f ns a decision%n", ns);
		// 20 us (was 5): the net has 343 inputs since observation version 12
		// (171 before), and the game's plain Java pass doesn't vectorize
		// (~11 us measured, with or without FMA); a game tick is 50,000 us
		assertTrue(ns < 25_000, ns + " ns");
		
		float[] d = a.getDelta();
		FightAdapter b = new FightAdapter(sizes, net.getParams(), 2, true);
		b.setDelta(d);
		assertEquals(java.util.Arrays.toString(d),
			java.util.Arrays.toString(b.getDelta()));
	}
	
	/** Win rate overall, in the second half of each series, tests done. */
	static double[] series(int[] sizes, float[] params,
		Supplier<Policy> opponent, boolean adapting) throws Exception
	{
		List<Future<double[]>> jobs = new ArrayList<>();
		for(int s = 0; s < SERIES; s++)
		{
			long seed = 77_000L + s * 101;
			jobs.add(NeuralTrainer.POOL.submit(
				() -> oneSeries(sizes, params, opponent, adapting, seed)));
		}
		double[] sum = new double[3];
		for(Future<double[]> job : jobs)
		{
			double[] one = job.get();
			for(int i = 0; i < sum.length; i++)
				sum[i] += one[i];
		}
		return new double[]{sum[0] / (SERIES * FIGHTS),
			sum[1] / (SERIES * (FIGHTS / 2)), sum[2]};
	}
	
	/** Wins, wins in its second half, tests done. */
	private static double[] oneSeries(int[] sizes, float[] params,
		Supplier<Policy> opponent, boolean adapting, long seed)
	{
		double sum = 0, later = 0;
		long tests = 0;
		float[] delta = null;
		for(int f = 0; f < FIGHTS; f++)
		{
			NetPolicy me =
				new NetPolicy(sizes, params, adapting).withDelta(delta);
			PvpSim sim = new PvpSim(seed + f, me, opponent.get(), 600);
			sim.a.onlyGoodHits = true;
			int r = sim.outcome(sim.run());
			double w = r > 0 ? 1 : r < 0 ? 0 : 0.5;
			sum += w;
			if(f >= FIGHTS / 2)
				later += w;
			delta = me.getAdapter().getDelta();
			tests += me.getAdapter().getTests();
		}
		return new double[]{sum, later, tests};
	}
	
	static List<Supplier<Policy>> opponents(int[] sizes, float[] params)
	{
		return List.of(ScriptedPolicies.SprintCombo::new,
			ScriptedPolicies.CritTrader::new, ScriptedPolicies.Aggressor::new,
			ScriptedPolicies.Spammer::new, ScriptedPolicies.Counter::new,
			() -> new NetPolicy(sizes, params, false));
	}
}
