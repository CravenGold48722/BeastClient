/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.autoqueue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * One thing a player does to join a queue: right-click a hotbar item, send a
 * command, or click an item in a menu. As text:
 * {@code use "Unranked Queue" > click "Sword"@13}.
 *
 * @param name
 *            the item's name, or the command without its slash
 * @param slot
 *            the menu slot that was clicked, -1 for the other types
 */
public record QueueStep(Type type, String name, int slot)
{
	
	private static final Pattern STEP =
		Pattern.compile("(use|command|click) \"([^\"]*)\"(?:@(\\d{1,3}))?");
	
	public enum Type
	{
		USE,
		COMMAND,
		CLICK;
	}
	
	public QueueStep
	{
		name = name.replace('"', '\'');
	}
	
	public static QueueStep use(String itemName)
	{
		return new QueueStep(Type.USE, itemName, -1);
	}
	
	public static QueueStep command(String command)
	{
		return new QueueStep(Type.COMMAND, command, -1);
	}
	
	public static QueueStep click(String itemName, int slot)
	{
		return new QueueStep(Type.CLICK, itemName, slot);
	}
	
	@Override
	public String toString()
	{
		String s = type.name().toLowerCase(Locale.ROOT) + " \"" + name + "\"";
		return slot < 0 ? s : s + "@" + slot;
	}
	
	public static String toText(List<QueueStep> steps)
	{
		return steps.stream().map(QueueStep::toString)
			.collect(Collectors.joining(" > "));
	}
	
	/**
	 * Reads what {@link #toText} wrote. Returns an empty list if anything in
	 * it isn't a step or if it starts with a click (into which menu?).
	 */
	public static List<QueueStep> parse(String text)
	{
		ArrayList<QueueStep> steps = new ArrayList<>();
		Matcher m = STEP.matcher(text);
		int end = 0;
		while(m.find())
		{
			String between = text.substring(end, m.start()).strip();
			if(!between.equals(steps.isEmpty() ? "" : ">"))
				return List.of();
			
			steps.add(new QueueStep(
				Type.valueOf(m.group(1).toUpperCase(Locale.ROOT)), m.group(2),
				m.group(3) == null ? -1 : Integer.parseInt(m.group(3))));
			end = m.end();
		}
		
		if(steps.isEmpty() || steps.get(0).type == Type.CLICK
			|| !text.substring(end).isBlank())
			return List.of();
		return List.copyOf(steps);
	}
	
	/**
	 * Which of these items this step means, or -1. Names with numbers in them
	 * change ("Sword (12 playing)"), so those are left out if the exact name
	 * isn't there. If several items match, it's the one in the same slot.
	 */
	public int find(List<String> names)
	{
		int exact = find(names, name, n -> n.replace('"', '\''));
		if(exact >= 0)
			return exact;
		
		String key = key(name);
		return key.isEmpty() ? -1 : find(names, key, QueueStep::key);
	}
	
	private int find(List<String> names, String wanted,
		java.util.function.UnaryOperator<String> how)
	{
		if(slot >= 0 && slot < names.size()
			&& how.apply(names.get(slot)).equals(wanted))
			return slot;
		
		// a name of only spaces is a menu's background
		if(wanted.isBlank())
			return -1;
		
		for(int i = 0; i < names.size(); i++)
			if(how.apply(names.get(i)).equals(wanted))
				return i;
		return -1;
	}
	
	private static String key(String name)
	{
		return name.replace('"', '\'').replaceAll("§.", "")
			.replaceAll("\\d+", "").replaceAll("\\s+", " ").strip()
			.toLowerCase(Locale.ROOT);
	}
}
