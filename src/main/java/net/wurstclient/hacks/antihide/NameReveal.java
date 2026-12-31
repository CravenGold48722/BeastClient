/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.antihide;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;

/**
 * Puts a player's real name where a text shows the one /hide gave them,
 * keeping everything around it (rank, colors, hearts) as it is.
 */
public enum NameReveal
{
	;
	
	/** A scrambled piece of text this long can be a name (Mojang's minimum). */
	private static final int SHORTEST_NAME = 3;
	
	private record Glyph(int codePoint, Style style)
	{}
	
	/**
	 * @param alias
	 *            the name /hide gave them (may contain formatting codes)
	 * @param anyScramble
	 *            whether scrambled (&sect;k) text counts as their name even if
	 *            it isn't the alias - only for texts that are known to be a
	 *            name, like a name tag
	 * @return the text with the real name, or the same object if their name
	 *         isn't in it
	 */
	public static Component reveal(Component text, String alias, String real,
		boolean anyScramble)
	{
		List<Glyph> glyphs = new ArrayList<>();
		StringDecomposer.iterateFormatted(text, Style.EMPTY,
			(index, style, codePoint) -> {
				glyphs.add(new Glyph(codePoint, style));
				return true;
			});
		
		List<int[]> spots = find(glyphs, ChatFormatting.stripFormatting(alias));
		if(spots.isEmpty())
			spots = find(glyphs, real).stream()
				.filter(spot -> isScrambled(glyphs, spot)).toList();
		if(spots.isEmpty() && anyScramble && find(glyphs, real).isEmpty())
			spots = longestScramble(glyphs);
		if(spots.isEmpty())
			return text;
		
		List<Glyph> result = new ArrayList<>();
		int done = 0;
		for(int[] spot : spots)
		{
			result.addAll(glyphs.subList(done, spot[0]));
			Style style = glyphs.get(spot[0]).style().withObfuscated(false);
			real.codePoints().forEach(c -> result.add(new Glyph(c, style)));
			done = spot[1];
		}
		result.addAll(glyphs.subList(done, glyphs.size()));
		return build(result);
	}
	
	/** {start, end} of every place the name stands as a word of its own. */
	private static List<int[]> find(List<Glyph> glyphs, String name)
	{
		List<int[]> spots = new ArrayList<>();
		if(name == null || name.isBlank())
			return spots;
		
		int[] wanted = name.codePoints().toArray();
		for(int start = 0; start + wanted.length <= glyphs.size(); start++)
		{
			int end = start + wanted.length;
			if(start > 0 && isNameCharacter(glyphs.get(start - 1))
				|| end < glyphs.size() && isNameCharacter(glyphs.get(end)))
				continue;
			
			int matched = 0;
			while(matched < wanted.length
				&& glyphs.get(start + matched).codePoint() == wanted[matched])
				matched++;
			if(matched < wanted.length)
				continue;
			
			spots.add(new int[]{start, end});
			start = end - 1;
		}
		return spots;
	}
	
	private static boolean isNameCharacter(Glyph glyph)
	{
		int c = glyph.codePoint();
		return c == '_' || c >= '0' && c <= '9' || c >= 'a' && c <= 'z'
			|| c >= 'A' && c <= 'Z';
	}
	
	private static boolean isScrambled(List<Glyph> glyphs, int[] spot)
	{
		return glyphs.subList(spot[0], spot[1]).stream()
			.allMatch(glyph -> glyph.style().isObfuscated());
	}
	
	private static List<int[]> longestScramble(List<Glyph> glyphs)
	{
		int[] longest = {0, 0};
		int start = 0;
		for(int i = 0; i <= glyphs.size(); i++)
		{
			boolean scrambled =
				i < glyphs.size() && glyphs.get(i).style().isObfuscated()
					&& !Character.isWhitespace(glyphs.get(i).codePoint());
			if(scrambled)
				continue;
			if(i - start > longest[1] - longest[0])
				longest = new int[]{start, i};
			start = i + 1;
		}
		return longest[1] - longest[0] < SHORTEST_NAME ? List.of()
			: List.of(longest);
	}
	
	private static Component build(List<Glyph> glyphs)
	{
		MutableComponent text = Component.empty();
		StringBuilder run = new StringBuilder();
		for(int i = 0; i < glyphs.size(); i++)
		{
			Style style = glyphs.get(i).style();
			run.appendCodePoint(glyphs.get(i).codePoint());
			if(i + 1 < glyphs.size() && glyphs.get(i + 1).style().equals(style))
				continue;
			text.append(Component.literal(run.toString()).setStyle(style));
			run.setLength(0);
		}
		return text;
	}
}
