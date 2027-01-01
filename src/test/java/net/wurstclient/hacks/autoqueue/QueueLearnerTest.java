/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.autoqueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class QueueLearnerTest
{
	private final QueueLearner learner = new QueueLearner();
	
	@Test
	void learnsItemAndMenu()
	{
		learner.used("Unranked Queue", 100);
		learner.clicked("Sword", 13, 130);
		List<QueueStep> steps = learner.arrived(400);
		assertEquals("use \"Unranked Queue\" > click \"Sword\"@13",
			QueueStep.toText(steps));
		assertEquals(steps, QueueStep.parse(QueueStep.toText(steps)));
		
		// back from the fight: nothing new was done
		assertTrue(learner.arrived(900).isEmpty());
	}
	
	@Test
	void chattingWhileQueuedDoesntMatter()
	{
		learner.used("Queue", 0);
		learner.clicked("Sword", 2, 20);
		learner.sentCommand("msg Steve hi", 40);
		assertEquals("use \"Queue\" > click \"Sword\"@2",
			QueueStep.toText(learner.arrived(100)));
	}
	
	@Test
	void commands()
	{
		learner.sentCommand("queue sword", 0);
		assertEquals("command \"queue sword\"",
			QueueStep.toText(learner.arrived(50)));
		
		// any command that opens a menu
		learner.sentCommand("kits", 60);
		learner.clicked("Sword", 4, 90);
		assertEquals("command \"kits\" > click \"Sword\"@4",
			QueueStep.toText(learner.arrived(200)));
		
		// but not one that goes back to the lobby
		learner.sentCommand("queue sword", 300);
		learner.sentCommand("leave", 320);
		assertTrue(learner.arrived(330).isEmpty());
		learner.sentCommand("queue leave", 340);
		assertTrue(learner.arrived(350).isEmpty());
		learner.sentCommand("stats", 360);
		assertTrue(learner.arrived(370).isEmpty());
	}
	
	@Test
	void leavingIsNotQueueing()
	{
		learner.used("Queue", 0);
		learner.clicked("Sword", 2, 20);
		learner.used("Leave Queue", 60);
		assertTrue(learner.arrived(100).isEmpty());
		
		learner.used("Queue", 200);
		learner.clicked("Sword", 2, 220);
		learner.clicked("\u00a7cLeave queue", 2, 260);
		assertTrue(learner.arrived(300).isEmpty());
		
		learner.used("Return to Lobby", 400);
		assertTrue(learner.arrived(410).isEmpty());
	}
	
	@Test
	void forgetsOldStepsAndMenusItDidntSeeOpening()
	{
		learner.used("Queue", 0);
		assertTrue(learner.arrived(20 * 60 * 11).isEmpty());
		
		learner.clicked("Sword", 4, 90);
		assertTrue(learner.arrived(100).isEmpty());
	}
	
	@Test
	void onlyYourOwnLeavingCounts()
	{
		for(String you : List.of("You left the queue.", "Left the queue!",
			"[Queue] You have left the Sword queue",
			"» You were removed from the queue",
			"You've been removed from the queue",
			"You have been removed from the queue"))
			assertTrue(QueueLearner.isYouLeftQueue(you), you);
		
		// queueing again for that would take the player out of the queue
		for(String other : List.of("Steve left the queue",
			"[Queue] Steve left the queue", "You joined the queue",
			"Steve_2 has left the queue"))
			assertFalse(QueueLearner.isYouLeftQueue(other), other);
	}
	
	@Test
	void findsTheItemAgain()
	{
		QueueStep sword = QueueStep.click("Sword (12 playing)", 1);
		assertEquals(1, sword.find(List.of(" ", "Sword (12 playing)")));
		assertEquals(1, sword.find(List.of(" ", "Sword (7 playing)")));
		assertEquals(2, sword.find(List.of(" ", "Axe", "Sword (0 playing)")));
		assertEquals(-1, sword.find(List.of(" ", "Axe", "Sword FFA")));
		assertEquals(-1, sword.find(List.of()));
		
		// two with the same name: the one that was clicked
		assertEquals(1,
			QueueStep.click("Sword", 1).find(List.of("Sword", "Sword")));
		// a background pane only counts in its own slot
		assertEquals(-1, QueueStep.click(" ", 5).find(List.of(" ", "Axe")));
	}
	
	@Test
	void rejectsBrokenText()
	{
		assertTrue(QueueStep.parse("").isEmpty());
		assertTrue(QueueStep.parse("sword").isEmpty());
		assertTrue(QueueStep.parse("click \"Sword\"@3").isEmpty());
		assertTrue(QueueStep.parse("use \"A\" click \"B\"@3").isEmpty());
		assertTrue(QueueStep.parse("use \"A\" > drop \"B\"").isEmpty());
		assertEquals("use \"5' sword\"",
			QueueStep.toText(List.of(QueueStep.use("5\" sword"))));
	}
}
