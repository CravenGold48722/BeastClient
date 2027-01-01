/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import net.wurstclient.command.CmdSyntaxError;

/**
 * The strokes of a letter overlap, but each block must be in the template
 * once: AutoBuild's progress is measured against the template's size.
 */
public class AutoBuildTextTemplateTest
{
	@Test
	public void eachBlockCountsOnce() throws CmdSyntaxError
	{
		// L: 7 blocks down, 4 more to the right
		assertEquals(11, size("L", 7));
		// I: two bars of 5 and the 5 blocks between them
		assertEquals(15, size("I", 7));
		assertEquals(22, size("LL", 7));
	}
	
	@Test
	public void thickStrokesCountOnce() throws CmdSyntaxError
	{
		// 2 blocks thick: 2x15 down and 11x2 across, sharing a 2x2 corner
		assertEquals(48, size("L", 14));
	}
	
	private static int size(String text, int height) throws CmdSyntaxError
	{
		return AutoBuildTextTemplateFactory.create(text, height).size();
	}
}
