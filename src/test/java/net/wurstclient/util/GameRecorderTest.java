/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** {@link GameRecorder} with a pretend ffmpeg that fails. */
@EnabledOnOs(OS.WINDOWS)
class GameRecorderTest
{
	@TempDir
	Path folder;
	
	/**
	 * ffmpeg films for a moment, then ends right away every time. It was
	 * started again without a pause, for the rest of the session.
	 */
	@Test
	void pausesBetweenFailedTries() throws Exception
	{
		Path ffmpeg = folder.resolve("ffmpeg.bat");
		Files.write(ffmpeg,
			List.of("@echo off", "echo run>>\"%~dp0runs.txt\"",
				"if exist \"%~dp0filmed.txt\" exit /b 1",
				"echo yes>\"%~dp0filmed.txt\"", "echo out_time_us=1500000",
				"exit /b 0"));
		
		CopyOnWriteArrayList<String> log = new CopyOnWriteArrayList<>();
		GameRecorder recorder = new GameRecorder(ffmpeg, 1, () -> false,
			folder.resolve("video.mp4"), 600, () -> true, log::add);
		recorder.start();
		
		long end = System.currentTimeMillis() + 6000;
		long last = 0;
		while(System.currentTimeMillis() < end)
		{
			long time = recorder.getVideoTime();
			assertTrue(time >= last, "went back from " + last + " to " + time);
			last = time;
			Thread.sleep(5);
		}
		recorder.stop();
		for(int i = 0; i < 100 && !recorder.isFinished(); i++)
			Thread.sleep(50);
		
		assertTrue(recorder.isFinished(), "didn't stop");
		int runs = Files.readAllLines(folder.resolve("runs.txt")).size();
		assertTrue(runs >= 2 && runs <= 6, runs + " starts in 6 s: " + log);
	}
	
	/** Never a picture: it gives up and says what ffmpeg said. */
	@Test
	void givesUpWithoutAnyPicture() throws Exception
	{
		Path ffmpeg = folder.resolve("ffmpeg.bat");
		Files.write(ffmpeg,
			List.of("@echo off", "echo no such window", "exit /b 1"));
		
		GameRecorder recorder = new GameRecorder(ffmpeg, 1, () -> false,
			folder.resolve("video.mp4"), 600, () -> true, s -> {});
		recorder.start();
		for(int i = 0; i < 600 && !recorder.isFinished(); i++)
			Thread.sleep(50);
		
		assertTrue(recorder.isFinished(), "still trying after 30 s");
		assertEquals("nothing was filmed: no such window", recorder.getError());
	}
	
	/** Minimized all the time: no video, and it says why, after stop() too. */
	@Test
	void saysWhyThereIsNoVideo() throws Exception
	{
		CopyOnWriteArrayList<String> log = new CopyOnWriteArrayList<>();
		GameRecorder recorder =
			new GameRecorder(folder.resolve("ffmpeg.bat"), 1, () -> true,
				folder.resolve("video.mp4"), 600, () -> true, log::add);
		recorder.start();
		Thread.sleep(700);
		recorder.stop();
		for(int i = 0; i < 100 && !recorder.isFinished(); i++)
			Thread.sleep(50);
		Thread.sleep(200);
		
		assertFalse(recorder.hasPicture());
		assertEquals(
			List.of(
				"nothing was filmed: the window was minimized all the time"),
			log);
	}
}
