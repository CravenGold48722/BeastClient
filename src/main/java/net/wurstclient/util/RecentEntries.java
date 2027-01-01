/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * The entries of the last few seconds, oldest first. Any thread may use it at
 * any time: packets are recorded on the network thread while the game thread
 * removes the old ones and reads the rest.
 *
 * <p>
 * A plain {@link ArrayDeque} isn't just briefly wrong when two threads remove
 * from it at once. It can keep an empty slot at its start, and then every later
 * loop over it throws a ConcurrentModificationException.
 */
public final class RecentEntries<E>
{
	private final ArrayDeque<E> entries = new ArrayDeque<>();
	private final ToLongFunction<E> timeOf;
	
	public RecentEntries(ToLongFunction<E> timeOf)
	{
		this.timeOf = timeOf;
	}
	
	public synchronized void add(E entry)
	{
		entries.addLast(entry);
	}
	
	public synchronized void removeBefore(long time)
	{
		while(!entries.isEmpty()
			&& timeOf.applyAsLong(entries.peekFirst()) < time)
			entries.removeFirst();
	}
	
	public synchronized void clear()
	{
		entries.clear();
	}
	
	/**
	 * A copy, so that it can be looped over while new entries come in.
	 */
	public synchronized List<E> copy()
	{
		return new ArrayList<>(entries);
	}
}
