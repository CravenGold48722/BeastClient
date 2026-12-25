/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** Temporary: what the net saw and did in today's real fights. */
public class TmpFightCheckTest
{
	/** Which inputs of the real fights the simulator never shows the net. */
	@Test
	public void featureShift() throws Exception
	{
		NeuralPolicy shipped = NeuralPolicy.get();
		int[] sizes = shipped.getSizes();
		float[] params = shipped.getParams();
		int n = NeuralObservation.SIZE;
		double[] sum = new double[n], sq = new double[n];
		long[] simCount = {0, 0};
		PvpSim.kitVariety = 0.5;
		class Rec implements PvpSim.Policy
		{
			final OnlineLearner.NetPolicy p =
				new OnlineLearner.NetPolicy(sizes, params);
			
			@Override
			public void reset(java.util.SplittableRandom r)
			{
				p.reset(r);
			}
			
			@Override
			public void act(PvpSim.SimFighter me, NeuralObservation o,
				NeuralAction out)
			{
				float[] in = p.prepare(me, o);
				synchronized(sum)
				{
					for(int i = 0; i < n; i++)
					{
						sum[i] += in[i];
						sq[i] += in[i] * in[i];
					}
					simCount[0]++;
				}
				p.finish(me, o, out, p.batchNet().forward(in));
				if(out.forward < 0)
					simCount[1]++;
			}
		}
		for(int i = 0; i < 300; i++)
			new PvpSim(1000 + i, new Rec(), new Rec(), 1200).run();
		PvpSim.kitVariety = 0;
		
		double[] real = new double[n];
		long realCount = 0;
		Path dir =
			Path.of(System.getenv("APPDATA"), ".minecraft/wurst/neural/fights");
		try(var files = Files.list(dir))
		{
			for(Path p : (Iterable<Path>)files.sorted()::iterator)
			{
				if(p.getFileName().toString().compareTo("1793771000000") < 0)
					continue;
				FightLog.Fight f = FightLog.read(p);
				if(f == null)
					continue;
				for(FightLog.Row r : f.ours)
				{
					if(r.human)
						continue;
					for(int i = 0; i < n; i++)
						real[i] += r.x[i];
					realCount++;
				}
			}
		}
		Integer[] idx = new Integer[n];
		double[] z = new double[n];
		for(int i = 0; i < n; i++)
		{
			idx[i] = i;
			double m = sum[i] / simCount[0];
			double sd = Math.sqrt(Math.max(0, sq[i] / simCount[0] - m * m));
			z[i] = (real[i] / realCount - m) / Math.max(sd, 1e-3);
		}
		java.util.Arrays.sort(idx,
			(a, b) -> Double.compare(Math.abs(z[b]), Math.abs(z[a])));
		System.out.printf("SHIFT sim %d rows (S %.0f%%), real %d rows%n",
			simCount[0], 100.0 * simCount[1] / simCount[0], realCount);
		for(int k = 0; k < 25; k++)
		{
			int i = idx[k];
			double m = sum[i] / simCount[0];
			System.out.printf(
				"SHIFT x[%d]: real mean %.3f, sim mean %.3f sd %.3f -> %.1f SD%n",
				i, real[i] / realCount, m,
				Math.sqrt(Math.max(0, sq[i] / simCount[0] - m * m)), z[i]);
		}
	}
	
	/** The net's S and attack share on real rows, with inputs reset. */
	@Test
	public void whatDrivesS() throws Exception
	{
		NeuralPolicy shipped = NeuralPolicy.get();
		NeuralNet net = new NeuralNet(shipped.getSizes(), shipped.getParams());
		NeuralAction act = new NeuralAction();
		java.util.List<float[]> rows = new java.util.ArrayList<>();
		Path dir =
			Path.of(System.getenv("APPDATA"), ".minecraft/wurst/neural/fights");
		try(var files = Files.list(dir))
		{
			for(Path p : (Iterable<Path>)files.sorted()::iterator)
			{
				if(p.getFileName().toString().compareTo("1793771000000") < 0)
					continue;
				FightLog.Fight f = FightLog.read(p);
				if(f != null)
					for(FightLog.Row r : f.ours)
						if(!r.human)
							rows.add(r.x);
			}
		}
		String[] names = {"as recorded", "gear diff 0 (x77,x78)",
			"no bystander (x69-71)", "no their shield (x29)", "all three",
			"all three + aim error/facing like sim"};
		for(int v = 0; v < names.length; v++)
		{
			int back = 0, fwd = 0, attack = 0, web = 0;
			for(float[] x0 : rows)
			{
				float[] x = x0.clone();
				if(v == 1 || v >= 4)
					x[77] = x[78] = 0;
				if(v == 2 || v >= 4)
				{
					x[69] = -1;
					x[70] = x[71] = 0;
				}
				if(v == 3 || v >= 4)
					x[29] = -1;
				if(v == 5)
				{
					x[21] = Math.min(x[21], 0.32F);
					x[22] = 1;
				}
				act.decode(net.forward(x));
				back += act.forward < 0 ? 1 : 0;
				fwd += act.forward > 0 ? 1 : 0;
				attack += act.attack ? 1 : 0;
				web += act.web ? 1 : 0;
			}
			System.out.printf(
				"DRIVES %-40s S %.0f%% W %.0f%% attack %.0f%% web %.0f%%%n",
				names[v], 100.0 * back / rows.size(), 100.0 * fwd / rows.size(),
				100.0 * attack / rows.size(), 100.0 * web / rows.size());
		}
	}
	
	@Test
	public void check() throws Exception
	{
		Path dir =
			Path.of(System.getenv("APPDATA"), ".minecraft/wurst/neural/fights");
		NeuralPolicy shipped = NeuralPolicy.get();
		NeuralNet net = new NeuralNet(shipped.getSizes(), shipped.getParams());
		NeuralAction act = new NeuralAction();
		try(var files = Files.list(dir))
		{
			for(Path p : (Iterable<Path>)files.sorted()::iterator)
			{
				String name = p.getFileName().toString();
				if(name.compareTo("1793771000000") < 0)
					continue;
				FightLog.Fight f = FightLog.read(p);
				if(f == null)
				{
					System.out.println("FIGHT " + name + " unreadable");
					continue;
				}
				TreeMap<Integer, Integer> bits = new TreeMap<>();
				int attacksSent = 0;
				int[] reasons = new int[12];
				int noHits = 0, skipScreen = 0, skipBreak = 0;
				for(FightLog.Event e : f.events)
				{
					if(e.kind() == FightLog.OUR_INPUT)
						bits.put(e.tick(), (int)e.a());
					if(e.kind() == FightLog.OUR_ATTACK)
						attacksSent++;
					if(e.kind() == FightLog.NO_HIT)
					{
						noHits++;
						int m = (int)e.a();
						for(int b = 0; b < reasons.length; b++)
							if((m & 1 << b) != 0)
								reasons[b]++;
					}
					if(e.kind() == FightLog.SKIPPED)
						if((int)e.a() == 1)
							skipScreen++;
						else
							skipBreak++;
				}
				if(noHits > 0 || skipScreen + skipBreak > 0)
					System.out.printf(
						"NOHIT %s: %d wanted hits held back - items %d, our shield %d, reach %d, already %d, using %d, hotbar shield %d, offhand swap %d, unverifiable %d, their shield %d, not ready %d, attack refused %d | skipped: screen %d, shield break %d%n",
						name, noHits, reasons[0], reasons[1], reasons[2],
						reasons[3], reasons[4], reasons[5], reasons[6],
						reasons[7], reasons[8], reasons[9], reasons[10],
						skipScreen, skipBreak);
				int rows = 0, human = 0, wantAttack = 0, canHit = 0,
					wantAndCan = 0, back = 0, fwd = 0, sentS = 0, sentW = 0,
					sprintSent = 0, inReach = 0, critOrSprint = 0, opBlock = 0,
					charged = 0, sprinting = 0, crit = 0, hasShieldUs = 0,
					blockingUs = 0, netShield = 0, eating = 0, busy = 0,
					logits = 0, weak = 0;
				int[] itemAsk = new int[8];
				TreeMap<Integer, Integer> noHitSlots = new TreeMap<>();
				TreeMap<Integer, Integer> busyRuns = new TreeMap<>();
				int run = 0, lastNoHit = -9;
				for(FightLog.Event e : f.events)
				{
					if(e.kind() != FightLog.NO_HIT || ((int)e.a() & 1) == 0)
						continue;
					noHitSlots.merge((int)e.d(), 1, Integer::sum);
					if(e.tick() == lastNoHit + 1)
						run++;
					else
					{
						if(run > 0)
							busyRuns.merge(Math.min(run, 50) / 5 * 5, 1,
								Integer::sum);
						run = 1;
					}
					lastNoHit = e.tick();
				}
				busyRuns.merge(Math.min(run, 50) / 5 * 5, 1, Integer::sum);
				System.out.println("ITEMBUSY " + name + ": selected slot "
					+ noHitSlots + ", runs of busy ticks (by 5) " + busyRuns);
				double logitSum = 0, shieldSum = 0;
				int shieldNear = 0;
				double dist = 0;
				for(FightLog.Row r : f.ours)
				{
					rows++;
					if(r.human)
						human++;
					float[] out = net.forward(r.x);
					act.decode(out);
					itemAsk[0] += act.web ? 1 : 0;
					itemAsk[1] += act.pot ? 1 : 0;
					itemAsk[2] += act.eat ? 1 : 0;
					itemAsk[3] += act.water ? 1 : 0;
					itemAsk[4] += act.pearlIn ? 1 : 0;
					itemAsk[5] += act.pearlOut ? 1 : 0;
					itemAsk[6] += act.windJump ? 1 : 0;
					itemAsk[7] += act.windHit ? 1 : 0;
					boolean can = r.x[20] > 0;
					if(can)
					{
						logits++;
						logitSum += out[9];
						weak += out[9] < 0.6 ? 1 : 0;
						shieldSum += out[11];
						shieldNear += out[11] <= 0 && out[11] > -0.6 ? 1 : 0;
					}
					boolean reach = r.x[0] * 4 <= 3;
					wantAttack += act.attack ? 1 : 0;
					canHit += can ? 1 : 0;
					wantAndCan += act.attack && can ? 1 : 0;
					if(act.attack && can)
					{
						opBlock += r.x[29] > 0 ? 1 : 0;
						charged += r.x[11] <= 0 ? 1 : 0;
						sprinting += r.x[15] > 0 ? 1 : 0;
						crit += r.x[19] > 0 ? 1 : 0;
						hasShieldUs += r.x[30] > 0 ? 1 : 0;
						blockingUs += r.x[28] > 0 ? 1 : 0;
						netShield += act.shield ? 1 : 0;
						eating += r.x[32] > 0 ? 1 : 0;
						busy += r.x[54] > 0 ? 1 : 0;
					}
					inReach += reach ? 1 : 0;
					critOrSprint += r.x[19] > 0 || r.x[15] > 0 ? 1 : 0;
					back += act.forward < 0 ? 1 : 0;
					fwd += act.forward > 0 ? 1 : 0;
					dist += r.x[0] * 4;
					var b = bits.floorEntry(r.tick);
					if(b != null)
					{
						int v = b.getValue();
						sentS += (v & 2) != 0 ? 1 : 0;
						sentW += (v & 1) != 0 ? 1 : 0;
						sprintSent += (v & 64) != 0 ? 1 : 0;
					}
				}
				FightLog.Row last = f.ours.get(f.ours.size() - 1);
				// strafing (sent A/D) by distance: <=3, 3-6, >6 blocks
				int farIdx = NeuralObservation.SIZE - NeuralObservation.GEAR
					- NeuralObservation.LONG - NeuralObservation.FAR;
				int[] n = new int[3], left = new int[3], right = new int[3];
				for(FightLog.Row r : f.ours)
				{
					var b = bits.floorEntry(r.tick);
					if(b == null || r.human)
						continue;
					double d = Math.exp(r.x[farIdx] * Math.log(64)) - 1;
					int k = d <= 3 ? 0 : d <= 6 ? 1 : 2;
					n[k]++;
					left[k] += (b.getValue() & 4) != 0 ? 1 : 0;
					right[k] += (b.getValue() & 8) != 0 ? 1 : 0;
				}
				System.out.printf(
					"STRAFE %s: <=3 blocks %d ticks A %d%% D %d%% | 3-6 %d ticks A %d%% D %d%% | >6 %d ticks A %d%% D %d%%%n",
					f.name, n[0], 100 * left[0] / Math.max(1, n[0]),
					100 * right[0] / Math.max(1, n[0]), n[1],
					100 * left[1] / Math.max(1, n[1]),
					100 * right[1] / Math.max(1, n[1]), n[2],
					100 * left[2] / Math.max(1, n[2]),
					100 * right[2] / Math.max(1, n[2]));
				// each attack: the opponent's hurt time and our charge then
				java.util.Map<Integer, FightLog.Row> at =
					new java.util.HashMap<>();
				for(FightLog.Row r : f.ours)
					at.put(r.tick, r);
				int atk = 0, intoImmunity = 0, uncharged = 0, sprintAtk = 0,
					critAtk = 0, landed = 0, prevAtk = -1;
				java.util.List<Integer> gaps = new java.util.ArrayList<>();
				float prevDealt = 0;
				for(FightLog.Event e : f.events)
				{
					if(e.kind() != FightLog.OUR_ATTACK)
						continue;
					if(prevAtk >= 0)
						gaps.add(e.tick() - prevAtk);
					prevAtk = e.tick();
					FightLog.Row r = at.get(e.tick());
					if(r == null)
						continue;
					atk++;
					intoImmunity += r.x[14] > 0.05 ? 1 : 0;
					uncharged += r.x[11] > 0 ? 1 : 0;
					sprintAtk += r.x[15] > 0 ? 1 : 0;
					critAtk += r.x[19] > 0 ? 1 : 0;
					FightLog.Row after = at.get(e.tick() + 2);
					if(after != null && after.dealt > r.dealt)
						landed++;
				}
				System.out.printf(
					"HITS %s: %d attacks - into their hurt time %d, uncharged %d, sprinting %d, crit-ready %d, did damage %d%n",
					f.name, atk, intoImmunity, uncharged, sprintAtk, critAtk,
					landed);
				java.util.Collections.sort(gaps);
				if(!gaps.isEmpty())
					System.out.printf(
						"GAPS %s: ticks between attacks - min %d, median %d, max %d%n",
						f.name, gaps.get(0), gaps.get(gaps.size() / 2),
						gaps.get(gaps.size() - 1));
				float[] gx = f.ours.get(f.ours.size() / 2).x;
				int g0 = NeuralObservation.SIZE - NeuralObservation.GEAR;
				System.out.printf(
					"GEAR %s: KB me %.1f them %.1f | sharp me %.1f them %.1f | prot me %.1f them %.1f | fire me %.1f them %.1f | items: webs %.1f pots %.1f gapples %.1f pearls %.1f shield %.0f%n",
					f.name, gx[g0], gx[g0 + 1], gx[g0 + 2], gx[g0 + 3],
					gx[g0 + 4], gx[g0 + 5], gx[g0 + 6], gx[g0 + 7], gx[34],
					gx[35], gx[36], gx[44], gx[30]);
				System.out.printf(
					"FIGHT %s vs %s: %d ticks, human %d, result %d, dealt %.1f taken %.1f, attack packets %d%n"
						+ "  net wants: attack %.0f%%  W %.0f%%  S %.0f%% | canHit %.0f%%  in reach(<=3) %.0f%%  want&can %d ticks | sprint/crit ready %.0f%% | dist(<=8) %.1f | sent W %.0f%% S %.0f%% sprint %.0f%%%n",
					name, f.name, rows, human, f.result, last.dealt, last.taken,
					attacksSent, 100.0 * wantAttack / rows, 100.0 * fwd / rows,
					100.0 * back / rows, 100.0 * canHit / rows,
					100.0 * inReach / rows, wantAndCan,
					100.0 * critOrSprint / rows, dist / rows,
					100.0 * sentW / rows, 100.0 * sentS / rows,
					100.0 * sprintSent / rows);
				java.util.TreeSet<Float> webCounts = new java.util.TreeSet<>();
				for(FightLog.Row r : f.ours)
					webCounts.add(r.x[34]);
				System.out.println("WEBS " + name + ": web inputs seen "
					+ webCounts + ", first " + f.ours.get(0).x[34] + " last "
					+ last.x[34]);
				System.out.printf(
					"ITEMASK %s: web %d pot %d eat %d water %d pearlIn %d pearlOut %d windJump %d windHit %d of %d ticks%n",
					name, itemAsk[0], itemAsk[1], itemAsk[2], itemAsk[3],
					itemAsk[4], itemAsk[5], itemAsk[6], itemAsk[7], rows);
				System.out.printf(
					"  of the %d want&can ticks: their shield raised %d, our hit charged %d, sprinting %d, crit-ready %d (we have a shield: %d)%n",
					wantAndCan, opBlock, charged, sprinting, crit, hasShieldUs);
				System.out.printf(
					"  and of those: our shield raised %d, net asked for the shield %d, eating %d, items busy %d%n",
					blockingUs, netShield, eating, busy);
				System.out.printf(
					"  attack output when a hit was possible: mean %.2f, below 0.6 (the adapter's reach) on %d of %d ticks%n",
					logitSum / Math.max(1, logits), weak, logits);
				System.out.printf(
					"  shield output then: mean %.2f, within 0.6 below on (flippable) %d ticks%n",
					shieldSum / Math.max(1, logits), shieldNear);
			}
		}
	}
}
