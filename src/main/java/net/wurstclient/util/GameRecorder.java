/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Records the game's window into one video file with ffmpeg (Windows only,
 * no sound).
 *
 * <p>
 * It films that window alone, also while something covers it, and nothing
 * while it's minimized. Never the monitor: a test of that filmed the user's
 * browser (2027-01-01). When the picture stops coming, it starts a new part;
 * all parts are joined into the one file at the end.
 *
 * <p>
 * Each part is written in pieces of 2 seconds that play on their own, so a
 * crash costs the last piece and not the recording. Everything slow runs on a
 * thread of its own; all methods can be called from the game thread.
 */
public final class GameRecorder
{
	/** How long the first picture may take (4 s on a busy laptop). */
	private static final long START_TIMEOUT_MS = 12000;
	/** ffmpeg's video time stands still for this long: no more pictures. */
	private static final long STALL_TIMEOUT_MS = 4000;
	private static final long POLL_MS = 200;
	/** Starts in a row without a picture before it gives up. */
	private static final int MAX_FAILURES = 6;
	/** The pause after a try without a picture, longer with each one. */
	private static final long RETRY_MS = 1000;
	private static final long MAX_RETRY_MS = 5000;
	
	private static final String NO_PICTURE = "no picture from the window";
	private static final String PICTURE_STOPPED = "the picture stopped";
	
	private final Path ffmpeg;
	private final long windowHandle;
	private final BooleanSupplier minimized;
	private final Path file;
	private final int maxSeconds;
	private final BooleanSupplier keepGoing;
	private final Consumer<String> log;
	
	private final ArrayList<Path> parts = new ArrayList<>();
	private boolean hardware = true;
	private int failures;
	
	private volatile boolean stopping;
	private volatile boolean finished;
	private volatile String error;
	
	/** The finished parts' length, and the current one's so far (or -1). */
	private volatile long doneMs;
	private volatile long partMs = -1;
	private volatile long partMsAt;
	private volatile String lastOutput;
	/** The latest time getVideoTime() gave, so that it never goes back. */
	private long shownMs;
	
	private final Thread thread = new Thread(this::run, "Beast Recorder");
	private final Thread shutdownHook =
		new Thread(this::stopAndWait, "Beast Recorder shutdown");
	
	/**
	 * @param windowHandle
	 *            the window's Win32 handle (HWND)
	 * @param minimized
	 *            asked several times a second, on another thread
	 * @param maxSeconds
	 *            the recording ends by itself after this long
	 * @param keepGoing
	 *            asked just as often; the recording ends once it says no
	 * @param log
	 *            told when the picture stopped, on another thread
	 */
	public GameRecorder(Path ffmpeg, long windowHandle,
		BooleanSupplier minimized, Path file, int maxSeconds,
		BooleanSupplier keepGoing, Consumer<String> log)
	{
		this.ffmpeg = ffmpeg;
		this.windowHandle = windowHandle;
		this.minimized = minimized;
		this.file = file;
		this.maxSeconds = maxSeconds;
		this.keepGoing = keepGoing;
		this.log = log;
	}
	
	/** ffmpeg.exe from the PATH or from winget's folder, or null. */
	public static Path findFfmpeg()
	{
		ArrayList<String> folders = new ArrayList<>();
		String path = System.getenv("PATH");
		if(path != null)
			folders.addAll(List.of(path.split(File.pathSeparator)));
		String localAppData = System.getenv("LOCALAPPDATA");
		if(localAppData != null)
			folders.add(localAppData + "\\Microsoft\\WinGet\\Links");
		
		for(String folder : folders)
			try
			{
				Path exe = Path.of(folder.replace("\"", "").trim())
					.resolve("ffmpeg.exe");
				if(exe.isAbsolute() && Files.isRegularFile(exe))
					return exe;
				
			}catch(RuntimeException e)
			{
				// not a valid folder name
			}
		
		return null;
	}
	
	/** Starts recording. Call it once. */
	public void start()
	{
		Runtime.getRuntime().addShutdownHook(shutdownHook);
		thread.setDaemon(true);
		thread.start();
	}
	
	/** Ends the recording; the file is complete once it's finished. */
	public void stop()
	{
		stopping = true;
	}
	
	/** Whether any picture has arrived yet. */
	public boolean hasPicture()
	{
		return doneMs > 0 || partMs >= 0;
	}
	
	/** Whether it ended (stopped or failed) and the file is complete. */
	public boolean isFinished()
	{
		return finished;
	}
	
	/** What went wrong, or null. */
	public String getError()
	{
		return error;
	}
	
	public Path getFile()
	{
		return file;
	}
	
	/** Where in the video "now" is, in ms. */
	public synchronized long getVideoTime()
	{
		long ms = partMs;
		// it's reported twice a second; longer ago means it stands still
		long now = ms < 0 || finished ? doneMs : doneMs + ms
			+ Math.min(System.currentTimeMillis() - partMsAt, 1500);
		shownMs = Math.max(shownMs, now);
		return shownMs;
	}
	
	/** A part is done; in one step, or its time would count twice. */
	private synchronized void endPart()
	{
		if(partMs > 0)
			doneMs += partMs;
		partMs = -1;
	}
	
	// ---- the recorder's thread ----
	
	private void run()
	{
		boolean tried = false;
		try
		{
			Files.createDirectories(file.getParent());
			while(!isOver())
			{
				if(minimized.getAsBoolean())
				{
					Thread.sleep(POLL_MS);
					continue;
				}
				
				tried = true;
				recordPart();
				// (with something filmed already, it keeps trying)
				if(failures >= MAX_FAILURES && parts.isEmpty())
					break;
			}
			
			if(parts.isEmpty())
				error = "nothing was filmed: "
					+ (!tried ? "the window was minimized all the time"
						: lastOutput != null ? lastOutput : NO_PICTURE);
			else
				joinParts();
			
		}catch(IOException e)
		{
			error = e.toString();
			
		}catch(InterruptedException e)
		{
			Thread.currentThread().interrupt();
			
		}finally
		{
			finished = true;
			// after stop() nobody asks getError() anymore
			if(stopping && error != null)
				log.accept(error);
			try
			{
				Runtime.getRuntime().removeShutdownHook(shutdownHook);
				
			}catch(IllegalStateException e)
			{
				// the game is closing already
			}
		}
	}
	
	private boolean isOver()
	{
		return stopping || getVideoTime() / 1000 >= maxSeconds
			|| !keepGoing.getAsBoolean();
	}
	
	/** Films until it's over or the picture stops. */
	private void recordPart() throws IOException, InterruptedException
	{
		Path part = file.resolveSibling(file.getFileName().toString()
			.replace(".mp4", ".part" + (parts.size() + 1) + ".mp4"));
		Process p =
			new ProcessBuilder(command(ffmpeg, windowHandle, part, hardware))
				.redirectErrorStream(true).start();
		Thread reader =
			new Thread(() -> readOutput(p), "Beast Recorder output");
		reader.setDaemon(true);
		reader.start();
		
		String why = null;
		long lastMs = -1;
		long movedAt = System.currentTimeMillis();
		while(why == null && p.isAlive())
		{
			p.waitFor(POLL_MS, TimeUnit.MILLISECONDS);
			long now = System.currentTimeMillis();
			if(partMs != lastMs || minimized.getAsBoolean())
			{
				lastMs = partMs;
				movedAt = now;
			}
			
			if(isOver())
				why = "";
			else if(now
				- movedAt > (lastMs < 0 ? START_TIMEOUT_MS : STALL_TIMEOUT_MS))
				why = lastMs < 0 ? NO_PICTURE : PICTURE_STOPPED;
		}
		
		boolean stuck = NO_PICTURE.equals(why) || PICTURE_STOPPED.equals(why);
		quit(p, stuck ? 500 : 3000);
		reader.join(2000);
		
		if(partMs > 0)
		{
			parts.add(part);
			failures = 0;
		}else
		{
			Files.deleteIfExists(part);
			if(why == null || stuck)
				failures++;
		}
		endPart();
		
		if(why == null)
			why =
				"ffmpeg ended" + (lastOutput == null ? "" : ": " + lastOutput);
		if(why.isEmpty())
			return;
		
		// never a picture so far: maybe without the graphics chip
		if(failures >= 2 && parts.isEmpty())
			hardware = false;
		if(failures <= 1)
			log.accept(why + ", trying again");
			
		// when ffmpeg ends right away every time, starting it without a pause
		// would keep a whole core busy for the rest of the session
		long until = System.currentTimeMillis()
			+ Math.min(failures * RETRY_MS, MAX_RETRY_MS);
		while(!isOver() && System.currentTimeMillis() < until)
			Thread.sleep(POLL_MS);
	}
	
	private void readOutput(Process p)
	{
		lastOutput = null;
		try(BufferedReader reader = new BufferedReader(
			new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)))
		{
			String line;
			while((line = reader.readLine()) != null)
			{
				long ms = parseProgress(line);
				if(ms > 0)
				{
					// the same time again means no new picture
					if(ms != partMs)
						partMsAt = System.currentTimeMillis();
					partMs = ms;
					
				}else if(!line.matches("\\w+=.*"))
					lastOutput = line;
			}
			
		}catch(IOException e)
		{
			// it was ended
		}
	}
	
	/** The video's length in ms from a line of ffmpeg's -progress, or -1. */
	static long parseProgress(String line)
	{
		// (out_time_ms is in microseconds too, an old mistake of ffmpeg's)
		if(!line.startsWith("out_time_us="))
			return -1;
		
		try
		{
			return Long.parseLong(line.substring(12).trim()) / 1000;
			
		}catch(NumberFormatException e)
		{
			// "N/A" before the first picture
			return -1;
		}
	}
	
	static List<String> command(Path ffmpeg, long windowHandle, Path file,
		boolean hardware)
	{
		String capture = "gfxcapture=hwnd=" + windowHandle
			+ ":max_framerate=30:capture_cursor=0:width=1280:height=720"
			+ ":resize_mode=scale_aspect,";
		
		ArrayList<String> cmd = new ArrayList<>(
			List.of(ffmpeg.toString(), "-hide_banner", "-y", "-loglevel",
				"error", "-progress", "pipe:1", "-filter_complex"));
		if(hardware)
			cmd.addAll(List.of(capture + "hwmap=derive_device=qsv,format=qsv",
				"-c:v", "h264_qsv", "-global_quality", "26", "-preset",
				"veryfast"));
		else
			cmd.addAll(
				List.of(capture + "hwdownload,format=bgra,format=yuv420p",
					"-c:v", "libx264", "-preset", "ultrafast", "-crf", "26"));
		cmd.addAll(List.of("-fps_mode", "cfr", "-r", "30", "-g", "60",
			"-movflags", "+frag_keyframe+empty_moov+default_base_moof",
			"-flush_packets", "1", file.toString()));
		return cmd;
	}
	
	/**
	 * Asks ffmpeg to finish the file (its "q" key). It only looks at that when
	 * a picture arrives, so after the time it's ended the hard way - the file
	 * still plays up to its last piece.
	 */
	private static void quit(Process p, long timeoutMs)
		throws InterruptedException
	{
		try
		{
			OutputStream keys = p.getOutputStream();
			keys.write('q');
			keys.flush();
			
		}catch(IOException e)
		{
			// it just ended by itself
		}
		
		if(!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS))
		{
			p.destroyForcibly();
			p.waitFor(2, TimeUnit.SECONDS);
		}
	}
	
	/** All parts into the one file, without encoding them again. */
	private void joinParts() throws IOException, InterruptedException
	{
		if(parts.size() == 1)
		{
			Files.move(parts.get(0), file);
			return;
		}
		
		Path list = file.resolveSibling(file.getFileName() + ".parts");
		ArrayList<String> lines = new ArrayList<>();
		for(Path part : parts)
			lines.add("file '" + part.getFileName().toString() + "'");
		Files.write(list, lines);
		
		Process p = new ProcessBuilder(ffmpeg.toString(), "-hide_banner", "-y",
			"-loglevel", "error", "-f", "concat", "-safe", "0", "-i",
			list.toString(), "-c", "copy", file.toString())
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		if(p.waitFor() != 0 || !Files.isRegularFile(file))
		{
			error = "couldn't join the " + parts.size()
				+ " parts, they're next to where the video would be";
			return;
		}
		
		Files.delete(list);
		for(Path part : parts)
			Files.delete(part);
	}
	
	/** The game closes: a moment to finish the file. */
	private void stopAndWait()
	{
		stopping = true;
		try
		{
			thread.join(20000);
			
		}catch(InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}
}
