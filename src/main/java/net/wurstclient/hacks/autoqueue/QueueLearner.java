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
import java.util.regex.Pattern;

/**
 * Watches how the player joins a queue, so AutoQueue can do the same again.
 * Every server calls its items and menus something else, so nothing here
 * knows any of them: it's whatever the player did last before they were sent
 * to another world. Game thread only; times are in ticks.
 */
public final class QueueLearner
{
	/** Longer ago than this, the steps didn't bring the player anywhere. */
	private static final int MAX_WAIT = 20 * 60 * 10;
	/** A menu that a command opened gets its first click within this. */
	private static final int MENU_TIME = 20 * 15;
	
	private static final Pattern QUEUE_COMMAND =
		Pattern.compile("(re)?(queue|duel|play|match|join|(un)?ranked)\\w*");
	private static final Pattern LEAVE_COMMAND =
		Pattern.compile("leave\\w*|l|lobby|hub|spawn|quit|exit");
	
	private static final Pattern LEAVE_ITEM = Pattern.compile(
		"\\b(leave|lobby|hub|spawn|exit|quit)\\b", Pattern.CASE_INSENSITIVE);
	
	/** "[Queue] You left the queue", but not "Steve left the queue". */
	private static final Pattern YOU_LEFT_QUEUE = Pattern.compile(
		"(^|[^\\w\\s]\\s*)(you('ve| have| were)?( been)? )?"
			+ "(left|removed from) the (\\w+ )?queue",
		Pattern.CASE_INSENSITIVE);
	
	private final ArrayList<QueueStep> steps = new ArrayList<>();
	private int lastStep;
	
	private QueueStep otherCommand;
	private int otherCommandTime;
	
	/** Whether a chat message says that the player isn't queued anymore. */
	public static boolean isYouLeftQueue(String message)
	{
		return YOU_LEFT_QUEUE.matcher(message).find();
	}
	
	/** The player right-clicked with an item that the server named. */
	public void used(String itemName, int time)
	{
		if(isLeaveItem(itemName))
			reset();
		else
			start(QueueStep.use(itemName), time);
	}
	
	/** The player sent a command (without its slash). */
	public void sentCommand(String command, int time)
	{
		String[] words = command.strip().toLowerCase(Locale.ROOT).split("\\s+");
		if(LEAVE_COMMAND.matcher(words[0]).matches()
			|| words.length > 1 && words[1].equals("leave"))
		{
			reset();
			return;
		}
		
		QueueStep step = QueueStep.command(command.strip());
		if(QUEUE_COMMAND.matcher(words[0]).matches())
		{
			start(step, time);
			return;
		}
		
		// Anything else (/msg, /stats...) only counts if the player then
		// clicks in the menu it opened.
		otherCommand = step;
		otherCommandTime = time;
	}
	
	/** The player clicked an item in a menu (not in their own inventory). */
	public void clicked(String itemName, int slot, int time)
	{
		if(isLeaveItem(itemName))
		{
			reset();
			return;
		}
		
		if(otherCommand != null && time - otherCommandTime <= MENU_TIME)
			start(otherCommand, otherCommandTime);
		
		// a menu that something else opened, like an NPC
		if(steps.isEmpty())
			return;
		
		QueueStep step = QueueStep.click(itemName, slot);
		if(!step.equals(steps.get(steps.size() - 1)))
			steps.add(step);
		lastStep = time;
	}
	
	/** "Leave Queue", also with color codes in the name. */
	private static boolean isLeaveItem(String itemName)
	{
		return LEAVE_ITEM.matcher(itemName.replaceAll("\u00a7.", "")).find();
	}
	
	private void start(QueueStep step, int time)
	{
		reset();
		steps.add(step);
		lastStep = time;
	}
	
	public void reset()
	{
		steps.clear();
		otherCommand = null;
	}
	
	/**
	 * The player arrived in another world: returns what they did to get there
	 * (empty if nothing) and starts over.
	 */
	public List<QueueStep> arrived(int time)
	{
		List<QueueStep> result =
			time - lastStep <= MAX_WAIT ? List.copyOf(steps) : List.of();
		reset();
		return result;
	}
}
