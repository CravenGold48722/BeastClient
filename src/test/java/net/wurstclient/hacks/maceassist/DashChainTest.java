/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** When a spear dash gets you to the next target for a smash. */
public class DashChainTest
{
	private static final double LUNGE_3 = 3 * 0.458;
	private static final double GRAVITY = 0.08;
	
	/** Right after a smash: hanging in the air, fall distance reset. */
	private static boolean afterASmash(double distance, double height,
		double push, double thrust, int delay)
	{
		return DashChain.arrives(distance, height, 0, thrust, 0.01, 0, push,
			GRAVITY, delay);
	}
	
	private static boolean afterASmash(double distance, double height,
		double push)
	{
		return afterASmash(distance, height, push, 0, 0);
	}
	
	@Test
	public void aDashReachesWhatFallingAloneDoesnt()
	{
		assertFalse(afterASmash(10, 8, 0));
		assertTrue(afterASmash(10, 8, LUNGE_3));
		assertTrue(afterASmash(12, 12, LUNGE_3));
	}
	
	@Test
	public void lookingDownShortensIt()
	{
		// level, you'd be way past it before you're low enough
		assertFalse(afterASmash(6, 8, LUNGE_3));
		assertTrue(afterASmash(6, 8, LUNGE_3 * Math.cos(Math.toRadians(50))));
	}
	
	@Test
	public void notWhenTheGroundComesFirst()
	{
		assertFalse(afterASmash(14, 5, LUNGE_3));
		// all of a dash is 15 blocks, however high you are
		assertFalse(afterASmash(25, 60, LUNGE_3));
	}
	
	@Test
	public void notWithoutEnoughFallForASmash()
	{
		assertFalse(afterASmash(4, 0.5, LUNGE_3));
		// already falling fast: any drop will do
		assertTrue(DashChain.arrives(4, 4, 0, 0, -1, 10, LUNGE_3, GRAVITY, 0));
	}
	
	@Test
	public void pingCostsHeight()
	{
		assertTrue(afterASmash(8, 5, LUNGE_3, 0, 0));
		assertFalse(afterASmash(8, 5, LUNGE_3, 0, 8));
	}
	
	@Test
	public void yourKeysCarryYouToo()
	{
		assertFalse(afterASmash(15, 12, LUNGE_3, 0, 0));
		assertTrue(afterASmash(15, 12, LUNGE_3, 0.0255, 0));
	}
}
