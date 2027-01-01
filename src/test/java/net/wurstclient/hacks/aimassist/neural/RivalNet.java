/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import net.wurstclient.hacks.aimassist.neural.PvpSim.Policy;
import net.wurstclient.hacks.aimassist.neural.PvpSim.SimFighter;

/**
 * Someone else's network as an opponent in {@link PvpSim}: AJAX (the mod
 * november_ajax, ../testingagainstneural; said to be LT4 with a sword). User,
 * 2026-12-31: a way to test ours against it, copying nothing from it - so its
 * jar is loaded as it is and only asked what it would press, through the same
 * calls its own mod makes. It plays like there: it turns its own camera (raw,
 * no smoothing), clicks whenever it wants to (no charge check; a miss costs
 * it the charge, like in vanilla) and sees its opponent 3 ticks late.
 *
 * <p>
 * {@code train rival} (or {@code NeuralTrainer rival <its jar> <neural folder>
 * [fights]}): the champion against it, plain diamond and a sword each - the
 * only kit it knows.
 */
final class RivalNet implements Policy
{
	/** How late its own practice bots see their opponent (PracticeBot). */
	private static final int VIEW_DELAY = 3;
	/** LivingEntity.getCurrentSwingDuration: how long an arm swings. */
	private static final int SWING_TICKS = 6;
	/** ServerGamePacketListenerImpl.handleAttack's buffer. */
	private static final double VANILLA_SLACK = 3;
	private static final String PACKAGE =
		"com.minecraftcombatai.novemberajax.brain.";
	
	/** Its classes, found once. */
	private static final class Api
	{
		final Constructor<?> brain, frame;
		final Method decide, keys, yawDelta, pitchDelta;
		final Class<?> frameClass;
		final int forward, back, left, right, jump, sprint, sneak, attack;
		
		Api(Path jar) throws Exception
		{
			if(!Files.isRegularFile(jar))
				throw new IOException("No such jar: " + jar);
			// (never closed: its classes load for as long as it plays)
			ClassLoader loader =
				new URLClassLoader(new URL[]{jar.toUri().toURL()},
					RivalNet.class.getClassLoader());
			Class<?> brainClass = loader.loadClass(PACKAGE + "AjaxBrain");
			frameClass = loader.loadClass(PACKAGE + "AjaxInputs$Frame");
			Class<?> decision =
				loader.loadClass(PACKAGE + "AjaxBrain$Decision");
			brain = brainClass.getConstructor(long.class);
			frame = frameClass.getConstructor();
			decide = brainClass.getMethod("decide", frameClass);
			keys = decision.getMethod("keys");
			yawDelta = decision.getMethod("yawDelta");
			pitchDelta = decision.getMethod("pitchDelta");
			forward = brainClass.getField("FORWARD").getInt(null);
			back = brainClass.getField("BACK").getInt(null);
			left = brainClass.getField("LEFT").getInt(null);
			right = brainClass.getField("RIGHT").getInt(null);
			jump = brainClass.getField("JUMP").getInt(null);
			sprint = brainClass.getField("SPRINT").getInt(null);
			sneak = brainClass.getField("SNEAK").getInt(null);
			attack = brainClass.getField("ATTACK").getInt(null);
		}
	}
	
	private final Api api;
	private final boolean lateView;
	private Object brain, frame;
	
	/** lateView: it sees 3 ticks late, else like our own fighters (0-2). */
	private RivalNet(Api api, boolean lateView)
	{
		this.api = api;
		this.lateView = lateView;
	}
	
	@Override
	public void reset(SplittableRandom random)
	{
		try
		{
			brain = api.brain.newInstance(random.nextLong());
			frame = api.frame.newInstance();
		}catch(ReflectiveOperationException e)
		{
			throw new IllegalStateException(e);
		}
	}
	
	@Override
	public void act(SimFighter me, NeuralObservation o, NeuralAction out)
	{
		me.ownCamera = true;
		if(lateView)
			me.viewDelay = VIEW_DELAY;
		PvpSim.Snapshot them = me.target.seen(me.viewDelay);
		try
		{
			look(me, them);
			Object d = api.decide.invoke(brain, frame);
			int keys = (int)api.keys.invoke(d);
			out.clear();
			out.forward = axis(keys, api.forward, api.back);
			out.strafe = axis(keys, api.left, api.right);
			out.jump = (keys & api.jump) != 0;
			out.sprint = (keys & api.sprint) != 0;
			out.sneak = (keys & api.sneak) != 0;
			out.attack = (keys & api.attack) != 0;
			// it turns, then clicks: the hit is checked with the new camera
			me.turn((float)api.yawDelta.invoke(d),
				(float)api.pitchDelta.invoke(d));
		}catch(ReflectiveOperationException e)
		{
			throw new IllegalStateException(e);
		}
		o.canHit = PvpSim.rayHits(me, them.x, them.y, them.z,
			SimFighter.height(them.sneaking), 0);
		if(out.attack && !o.canHit)
			me.swingAtAir();
	}
	
	private static int axis(int keys, int plus, int minus)
	{
		return ((keys & plus) != 0 ? 1 : 0) - ((keys & minus) != 0 ? 1 : 0);
	}
	
	/** What its mod shows it each tick (the rest keeps the mod's defaults). */
	private void look(SimFighter me, PvpSim.Snapshot them)
		throws ReflectiveOperationException
	{
		int now = me.sim.tick;
		set("sx", me.x);
		set("sy", me.y);
		set("sz", me.z);
		set("syaw", me.yaw);
		set("spitch", me.pitch);
		set("sground", me.onGround);
		set("ssprint", me.sprinting);
		set("ssneak", me.sneaking);
		set("sswing", now - me.lastSwingTick < SWING_TICKS);
		set("shurt", (float)me.hurtTime);
		set("shp", me.health);
		set("sabs", me.absorption);
		set("scharge", me.strength(0.5));
		set("ox", them.x);
		set("oy", them.y);
		set("oz", them.z);
		set("oyaw", them.yaw);
		set("opitch", them.pitch);
		set("oground", them.onGround);
		set("osprint", them.sprint);
		set("osneak", them.sneaking);
		set("oswing",
			now - 1 - me.viewDelay - them.lastSwingTick < SWING_TICKS);
		set("ohurt", (float)them.hurtTime);
		set("ohp", me.target.health);
	}
	
	private void set(String field, Object value)
		throws ReflectiveOperationException
	{
		api.frameClass.getField(field).set(frame, value);
	}
	
	/** What a round of fights came to, ours against it. */
	private record Tally(double wins, int kills, int deaths, long ourHits,
		long ourCrits, long ourSprintHits, long itsHits, long itsClicks,
		double dealt, double taken, long ticks)
	{
		
		static final Tally NONE = new Tally(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
		
		Tally plus(Tally t)
		{
			return new Tally(wins + t.wins, kills + t.kills, deaths + t.deaths,
				ourHits + t.ourHits, ourCrits + t.ourCrits,
				ourSprintHits + t.ourSprintHits, itsHits + t.itsHits,
				itsClicks + t.itsClicks, dealt + t.dealt, taken + t.taken,
				ticks + t.ticks);
		}
	}
	
	/** args: rival &lt;its jar&gt; &lt;neural folder&gt; [fights] */
	static void run(String[] args) throws Exception
	{
		Api api = new Api(Path.of(args[1]));
		int fights = args.length > 3 ? Integer.parseInt(args[3]) : 400;
		NeuralPolicy shipped = NeuralPolicy.get();
		if(shipped == null)
			throw new IllegalStateException("The network in the jar is broken");
		int[] sizes = shipped.getSizes();
		ContinuousTrainer.Champion champion = ContinuousTrainer.readChampion(
			Path.of(args[2]).resolve("aimassist_learned.bin"), sizes,
			java.util.Arrays.hashCode(shipped.getParams()));
		if(champion == null)
			champion = new ContinuousTrainer.Champion(shipped.getParams(), 0);
		System.out.printf("%s against AJAX, %d fights each, plain diamond, a"
			+ " sword, up to %d s (not over: whoever took less damage wins)%n",
			champion.version() > 0 ? "Champion v" + champion.version()
				: "The shipped net",
			fights, NeuralTrainer.MAX_TICKS / 20);
		
		PvpSim.kitVariety = 1;
		PvpSim.plainShare = 1;
		NeuralTrainer.Spec ours =
			NeuralTrainer.netSpec(sizes, champion.params());
		print("flat ground, it sees 3 ticks late (its practice bots do)",
			fight(api, ours::create, true, fights, true, false), fights);
		print("flat ground, it sees as early as ours",
			fight(api, ours::create, true, fights, false, false), fights);
		print("hills, walls and pits (it never trained there)",
			fight(api, ours::create, true, fights, true, true), fights);
		
		// how strong it is here, and whether it plays right at all: against
		// itself it has to be about even
		System.out.printf("%nIts own wins on flat ground, 3 ticks late:%n");
		int few = Math.max(1, fights / 4);
		System.out.printf("  against itself %.0f%%%n",
			100 - 100 / (double)few * fight(api, () -> new RivalNet(api, true),
				false, few, true, false).wins);
		for(Supplier<Policy> scripted : ScriptedPolicies.ALL)
			System.out.printf("  against %s %.0f%%%n",
				scripted.get().getClass().getSimpleName(),
				100 - 100 / (double)few
					* fight(api, scripted, false, few, true, false).wins);
	}
	
	private static Tally fight(Api api, Supplier<Policy> ours,
		boolean onlyGoodHits, int fights, boolean lateView, boolean terrain)
		throws Exception
	{
		List<Future<Tally>> jobs = new ArrayList<>();
		for(int i = 0; i < fights; i++)
		{
			long seed = 0xA7A8L * 100_000 + i;
			jobs.add(NeuralTrainer.POOL.submit(() -> {
				PvpSim sim = new PvpSim(seed, ours.get(),
					new RivalNet(api, lateView), NeuralTrainer.MAX_TICKS);
				sim.a.onlyGoodHits = onlyGoodHits;
				// a vanilla server's rule, like where it learned: with the
				// simulator's own (an anticheat's) most of what it hits
				// 3 ticks late would be refused
				sim.a.serverSlack = sim.b.serverSlack = VANILLA_SLACK;
				if(terrain)
					sim.useTerrain(
						Terrain.random(new SplittableRandom(seed ^ 0x7E44L)));
				int end = sim.run();
				int result = sim.outcome(end);
				return new Tally(result > 0 ? 1 : result < 0 ? 0 : 0.5,
					end > 0 ? 1 : 0, end < 0 ? 1 : 0, sim.a.hits, sim.a.crits,
					sim.a.sprintHits, sim.b.hits, sim.b.swings, sim.b.taken,
					sim.a.taken, sim.tick);
			}));
		}
		Tally sum = Tally.NONE;
		for(Future<Tally> job : jobs)
			sum = sum.plus(job.get());
		return sum;
	}
	
	private static void print(String title, Tally t, int fights)
	{
		double rate = t.wins / fights;
		// 95% of the time the real rate is this near
		double margin = 1.96 * Math.sqrt(rate * (1 - rate) / fights);
		double n = fights;
		System.out.printf("%n%s:%n  ours wins %.1f%% (+-%.1f): %d kills, %d"
			+ " deaths, %.0f s a fight%n  hits a fight: ours %.1f (%.1f crits,"
			+ " %.1f sprint hits), its %.1f of %.1f clicks; damage dealt %.1f,"
			+ " taken %.1f%n", title, rate * 100, margin * 100, t.kills,
			t.deaths, t.ticks / n / 20, t.ourHits / n, t.ourCrits / n,
			t.ourSprintHits / n, t.itsHits / n, t.itsClicks / n, t.dealt / n,
			t.taken / n);
	}
}
