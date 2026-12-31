/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.wurstclient.hacks.aimassist.neural.NeuralTrainer.Spec;

/** Training's free-for-alls with several candidates in each. */
class SharedFfaTest
{
	private static final long GEN_SEED = 77;
	
	/** Every one of them is fought once, against the opponent it drew. */
	@Test
	void groupsCandidatesByOpponent()
	{
		Spec[] kinds = {new Spec(-1, null, new float[1]),
			new Spec(-1, null, new float[1]), new Spec(2, null, null),
			new Spec(2, null, null, false, true), new Spec(3, null, null)};
		Random random = new Random(1);
		Spec[][] opps = new Spec[512][12];
		int expected = 0;
		for(int pair = 0; pair < opps.length; pair++)
			for(int g = 0; g < opps[pair].length; g++)
			{
				opps[pair][g] = kinds[random.nextInt(kinds.length)];
				if(NeuralTrainer.isFfa(GEN_SEED * 31 + pair * 1009L + g))
					expected++;
			}
		assertTrue(expected > 200, "free-for-alls: " + expected);
		
		List<List<int[]>> groups = NeuralTrainer.ffaGroups(opps, GEN_SEED);
		Set<Integer> seen = new HashSet<>();
		for(List<int[]> group : groups)
		{
			assertTrue(group.size() <= NeuralTrainer.FFA_CANDIDATES);
			int[] first = group.get(0);
			for(int[] f : group)
			{
				assertTrue(seen.add(f[0] * 12 + f[1]), "fought twice");
				assertSame(opps[first[0]][first[1]], opps[f[0]][f[1]]);
			}
		}
		assertEquals(expected, seen.size());
		// full, but for the last one of each opponent
		assertTrue(groups.size() <= expected / NeuralTrainer.FFA_CANDIDATES
			+ kinds.length, groups.size() + " groups for " + expected);
	}
	
	/** Each candidate gets its own score, the same every time. */
	@Test
	void scoresEachCandidateOnItsOwn()
	{
		TestNet net = TestNet.get();
		int[] sizes = net.getSizes();
		float[] good = net.getParams();
		// one that can't fight: all its weights are 0
		float[][] cands = {good, new float[good.length], good.clone(),
			good.clone(), good.clone()};
		Spec opp = NeuralTrainer.netSpec(sizes, good);
		
		double[] sum = new double[cands.length];
		int fights = 0;
		for(long seed = 0; fights < 12; seed++)
		{
			if(!NeuralTrainer.isFfa(seed))
				continue;
			double[] scores = NeuralTrainer.fitness(sizes, cands, opp, seed, 0);
			assertEquals(cands.length, scores.length);
			if(fights == 0)
			{
				assertArrayEquals(scores,
					NeuralTrainer.fitness(sizes, cands, opp, seed, 0));
				assertNotEquals(scores[0], scores[2]);
			}
			for(int c = 0; c < scores.length; c++)
				sum[c] += scores[c];
			fights++;
		}
		for(int c = 0; c < sum.length; c++)
			if(c != 1)
				assertTrue(sum[c] > sum[1], "candidate " + c + " scored "
					+ sum[c] + ", the helpless one " + sum[1]);
	}
}
