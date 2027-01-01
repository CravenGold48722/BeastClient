/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/**
 * KickForensics recorded packets on the network thread and removed old ones on
 * the game thread without a lock. That broke its queue for good, and every
 * server transfer after that failed (2026-12-31).
 */
public class RecentEntriesTest
{
	@Test
	public void keepsOnlyRecentEntries()
	{
		RecentEntries<Long> entries = new RecentEntries<>(Long::longValue);
		for(long time = 1; time <= 5; time++)
			entries.add(time);
		
		entries.removeBefore(3);
		assertEquals(List.of(3L, 4L, 5L), entries.copy());
		
		entries.removeBefore(100);
		assertEquals(List.of(), entries.copy());
		
		entries.add(7L);
		entries.clear();
		assertEquals(List.of(), entries.copy());
	}
	
	@Test
	public void survivesTwoThreads() throws Exception
	{
		RecentEntries<Long> entries = new RecentEntries<>(Long::longValue);
		AtomicBoolean done = new AtomicBoolean();
		
		// like the network thread: add, then remove what is too old
		CompletableFuture<Void> network = CompletableFuture.runAsync(() -> {
			try
			{
				for(long time = 0; time < 2_000_000; time++)
				{
					entries.add(time);
					entries.removeBefore(time - 3);
				}
			}finally
			{
				done.set(true);
			}
		});
		
		// like the game thread: remove what is too old, then read the rest
		while(!done.get())
		{
			List<Long> copy = entries.copy();
			for(Long time : copy)
				assertNotNull(time);
			if(!copy.isEmpty())
				entries.removeBefore(copy.getLast());
		}
		
		network.get(1, TimeUnit.MINUTES);
		entries.removeBefore(Long.MAX_VALUE);
		assertEquals(List.of(), entries.copy());
	}
}
