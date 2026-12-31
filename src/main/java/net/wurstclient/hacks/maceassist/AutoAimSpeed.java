/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import net.minecraft.util.Mth;

/**
 * MaceAssist's "auto" aim speed (user, 2026-12-31): worked out again every
 * frame from the angle that's left and the time that's left, which comes from
 * how high above the ground you are and how fast you're falling.
 *
 * <ul>
 * <li>With time to spare, a calm turn: quick while the target is far off to
 * the side, slowing down toward it (90 degrees in ~0.5 s).</li>
 * <li>A bit faster to be there when it first matters: when you get into
 * reach, or when a target that's in the air too lands before you - the
 * crosshair is on it, and following, when it runs off.</li>
 * <li>As fast as it takes only when it would be too late otherwise: on the
 * target a moment before you hit the ground.</li>
 * </ul>
 */
public enum AutoAimSpeed
{
	;
	
	/** The calm turn: this many times the degrees left, per second... */
	private static final double CALM = 4.5;
	/** ...between these. */
	private static final double CALM_MIN = 160;
	private static final double CALM_MAX = 500;
	/** How much faster than calm it gets to be there early. */
	private static final double HURRY = 1.6;
	/** Never faster than this, however late it is. */
	static final double FASTEST = 1200;
	
	/**
	 * On the target this long before it has to be, seconds: the last few
	 * degrees ease in, and a hit needs the rotation of the tick before on it.
	 */
	private static final double SPARE = 0.15;
	/** The least time a turn is planned for, seconds. */
	private static final double SHORTEST = 0.05;
	
	/**
	 * The top speed for this frame, degrees per second.
	 *
	 * @param left
	 *            degrees to the target
	 * @param untilGround
	 *            seconds until you hit the ground: after that there's no mace
	 *            hit any more; infinite if you aren't falling
	 * @param untilItMatters
	 *            seconds until you're in reach or the target lands, whichever
	 *            comes first; infinite if neither will
	 */
	public static double speed(double left, double untilGround,
		double untilItMatters)
	{
		double calm = Mth.clamp(CALM * left, CALM_MIN, CALM_MAX);
		double early = Math.min(HURRY * calm, inTime(left, untilItMatters));
		return Math.min(FASTEST,
			Math.max(calm, Math.max(early, inTime(left, untilGround))));
	}
	
	private static double inTime(double left, double seconds)
	{
		return left / Math.max(seconds - SPARE, SHORTEST);
	}
	
	/**
	 * Seconds until something moving up or down at {@code speed} blocks a
	 * tick has fallen {@code drop} blocks (vanilla: the move, then gravity,
	 * then 2% air drag); infinite after 20 s.
	 */
	public static double fallSeconds(double drop, double speed, double gravity)
	{
		if(drop <= 0)
			return 0;
		
		double fallen = 0;
		for(int tick = 0; tick < 400; tick++)
		{
			double step = -speed;
			if(step > 0 && fallen + step >= drop)
				return (tick + (drop - fallen) / step) / 20;
			fallen += step;
			speed = (speed - gravity) * 0.98;
		}
		return Double.POSITIVE_INFINITY;
	}
}
