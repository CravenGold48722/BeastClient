/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.windows.User32;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.ChatInputListener;
import net.wurstclient.events.PacketOutputListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.DontSaveState;
import net.wurstclient.hack.Hack;
import net.wurstclient.hacks.autoqueue.QueueLearner;
import net.wurstclient.hacks.autoqueue.QueueStep;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.TextFieldSetting;
import net.wurstclient.util.ChatUtils;
import net.wurstclient.util.GameRecorder;
import net.wurstclient.util.KeyPresser;

/**
 * Queues again after every fight and films the whole session into one video
 * (user, 2027-01-01: an hour of real fights to see what AimAssist's network
 * does wrong). It doesn't know any server's menus: the player queues once by
 * hand, {@link QueueLearner} remembers the item, command and menu clicks that
 * led to a fight, and the same is done again with real keys and clicks.
 */
@SearchTags({"auto queue", "auto requeue", "requeue", "auto duel", "play again",
	"record fights", "pvp club", "mcpvp"})
@DontSaveState
public final class AutoQueueHack extends Hack
	implements UpdateListener, PacketOutputListener, ChatInputListener
{
	/** After arriving somewhere, until what's in the hotbar counts. */
	private static final int SETTLE_TICKS = 40;
	/** How long a menu or item may take to show up. */
	private static final int STEP_TIMEOUT = 100;
	private static final int MAX_FAILURES = 3;
	/** No opponent for this long: the queue may have been lost. */
	private static final int QUEUE_TIMEOUT = 20 * 60 * 5;
	/** Not in any world for this long: the recording ends. */
	private static final long OFFLINE_TIMEOUT_MS = 90000;
	/** The last fight may run this much longer than the session. */
	private static final int OVERTIME_MINUTES = 15;
	private static final long MIN_FREE_BYTES = 8L << 30;
	
	private static final Pattern SLAIN =
		Pattern.compile("(\\w{3,16}) was slain by (\\w{3,16})\\b.*");
	private static final Pattern RESULT = Pattern.compile(
		"match complete|won the (round|match|duel|fight)|winner: |opponent: ",
		Pattern.CASE_INSENSITIVE);
	
	private final SliderSetting length = new SliderSetting("Session length",
		"How long to keep queueing and recording. The fight you're in when"
			+ " the time is up is still finished.",
		60, 0, 240, 5,
		ValueDisplay.INTEGER.withSuffix(" min").withLabel(0, "no limit"));
	
	private final SliderSetting delay = new SliderSetting("Delay",
		"How long to wait in the lobby before queueing again. Up to half of it"
			+ " is added at random.",
		2, 0.5, 30, 0.5, ValueDisplay.DECIMAL.withSuffix("s"));
	
	private final CheckboxSetting record = new CheckboxSetting("Record video",
		"Films the whole session, queueing included, into one video in"
			+ " \u00a76Videos\\Beast PvP\u00a7r (720p, 30 fps, no sound,"
			+ " roughly 2 GB an hour). Next to it is a text file that says at"
			+ " which minute each fight starts and ends.\n"
			+ "Only the Minecraft window is filmed. Needs ffmpeg.",
		true);
	
	private final TextFieldSetting steps = new TextFieldSetting("Queue steps",
		"How to queue. Filled in by itself: turn this hack on and queue once"
			+ " by hand, and it does the same after every fight. Queue for"
			+ " something else by hand and it repeats that from then on.",
		"", s -> s.isEmpty() || !QueueStep.parse(s).isEmpty());
	
	private enum State
	{
		/** In the lobby, or in something that isn't a fight it knows of. */
		IDLE,
		/** Doing the steps. */
		QUEUEING,
		/** Waiting for an opponent. */
		QUEUED,
		FIGHTING,
		/** The steps don't work anymore: waits for new ones. */
		STUCK;
	}
	
	private final QueueLearner learner = new QueueLearner();
	private State state = State.IDLE;
	private int ticks;
	private LocalPlayer lastPlayer;
	
	/** When to look whether the new world is a fight, or -1. */
	private int arrivalCheck = -1;
	private List<QueueStep> arrivedBy = List.of();
	private boolean wasQueued;
	
	private int lobbyTicks;
	private int queueAt;
	private int stepIndex;
	private int stepSince;
	private int actAt;
	private boolean keySent;
	private int queuedAt;
	private int failures;
	
	/** The open menu's item names as of the last tick, for its clicks. */
	private int menuId = -1;
	private List<String> menuNames = List.of();
	
	private long startedAt;
	private volatile long lastInWorld;
	private int fights, kills, deaths;
	
	private GameRecorder recorder;
	private Path index;
	private boolean recorderReported;
	
	public AutoQueueHack()
	{
		super("AutoQueue");
		setCategory(Category.OTHER);
		addSetting(length);
		addSetting(delay);
		addSetting(record);
		addSetting(steps);
	}
	
	@Override
	public String getRenderName()
	{
		return switch(state)
		{
			case QUEUEING, QUEUED -> getName() + " [queued]";
			case FIGHTING -> getName() + " [fight " + fights + "]";
			case STUCK -> getName() + " [stuck]";
			default -> getName();
		};
	}
	
	@Override
	protected void onEnable()
	{
		learner.reset();
		ticks = 0;
		goIdle(0);
		lastPlayer = MC.player;
		arrivalCheck = -1;
		failures = 0;
		fights = 0;
		kills = 0;
		deaths = 0;
		menuId = -1;
		startedAt = Util.getMillis();
		lastInWorld = startedAt;
		startRecorder();
		
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PacketOutputListener.class, this);
		EVENTS.add(ChatInputListener.class, this);
		
		if(steps.getValue().isEmpty())
			ChatUtils.message("AutoQueue: queue for sword once by hand. I'll"
				+ " do the same after every fight.");
		else
			ChatUtils.message("AutoQueue: I'll queue with " + steps.getValue());
		if(!WURST.getHax().aimAssistHack.isEnabled())
			ChatUtils.warning("AimAssist is off, so its network isn't"
				+ " fighting in this session.");
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PacketOutputListener.class, this);
		EVENTS.remove(ChatInputListener.class, this);
		
		String summary =
			fights + " fights, " + kills + " kills, " + deaths + " deaths";
		ChatUtils.message("AutoQueue: " + summary + ".");
		stopRecorder(summary);
		lastPlayer = null;
	}
	
	@Override
	public void onUpdate()
	{
		ticks++;
		lastInWorld = Util.getMillis();
		reportRecorder();
		
		if(MC.player != lastPlayer)
		{
			lastPlayer = MC.player;
			onArrival();
		}
		
		rememberMenu();
		if(arrivalCheck >= 0 && ticks >= arrivalCheck)
			checkArrival();
		
		List<QueueStep> queueSteps = QueueStep.parse(steps.getValue());
		lobbyTicks =
			arrivalCheck < 0 && isInLobby(queueSteps) ? lobbyTicks + 1 : 0;
		
		switch(state)
		{
			case IDLE -> updateIdle(queueSteps);
			case QUEUEING -> updateQueueing(queueSteps);
			case QUEUED -> updateQueued();
			case FIGHTING ->
			{
				if(lobbyTicks >= SETTLE_TICKS)
				{
					note("Fight " + fights + " over, back in the lobby");
					goIdle(0);
				}
			}
			case STUCK ->
				{
				}
		}
		
		// the last fight, or a queue that never found one
		if(isTimeUp(OVERTIME_MINUTES))
			finish();
	}
	
	// ---- arriving somewhere ----
	
	/** A new player object: another world, or a respawn. */
	private void onArrival()
	{
		menuId = -1;
		List<QueueStep> how = learner.arrived(ticks);
		// an item with a name of its own used in a fight (a kit's golden
		// head), then the next round
		if(state == State.FIGHTING && how.size() == 1
			&& how.get(0).type() == QueueStep.Type.USE)
			how = List.of();
			
		// a respawn in the middle of a fight, or a second change right after
		// the first one (the arena loading)
		if(arrivalCheck >= 0)
		{
			arrivalCheck = ticks + SETTLE_TICKS;
			return;
		}
		if(how.isEmpty() && state != State.QUEUED && state != State.QUEUEING)
			return;
		
		arrivedBy = how;
		wasQueued = state == State.QUEUED || state == State.QUEUEING;
		arrivalCheck = ticks + SETTLE_TICKS;
	}
	
	/** Is it a fight? In another lobby, the item to queue with is back. */
	private void checkArrival()
	{
		arrivalCheck = -1;
		List<QueueStep> how =
			arrivedBy.isEmpty() ? QueueStep.parse(steps.getValue()) : arrivedBy;
		if(how.isEmpty())
			return;
		
		if(isInLobby(how))
		{
			if(wasQueued)
				goIdle(0);
			return;
		}
		
		if(!arrivedBy.isEmpty())
		{
			String text = QueueStep.toText(arrivedBy);
			if(!text.equals(steps.getValue()))
			{
				steps.setValue(text);
				ChatUtils.message("AutoQueue: learned how you queue: " + text);
			}
		}
		
		failures = 0;
		fights++;
		state = State.FIGHTING;
		note("Fight " + fights + " starts");
	}
	
	/**
	 * In the lobby you hold the item you queue with. Without such an item (a
	 * command), it's wherever you have neither armor nor items worn by use.
	 */
	private boolean isInLobby(List<QueueStep> queueSteps)
	{
		if(queueSteps.isEmpty() || MC.player.isDeadOrDying()
			|| MC.player.isSpectator())
			return false;
		
		QueueStep first = queueSteps.get(0);
		if(first.type() == QueueStep.Type.USE)
			return first.find(hotbarNames()) >= 0;
		
		for(EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD,
			EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
			if(!MC.player.getItemBySlot(slot).isEmpty())
				return false;
		Inventory inventory = MC.player.getInventory();
		for(int i = 0; i < Inventory.getSelectionSize(); i++)
			if(inventory.getItem(i).isDamageableItem()
				&& !isNamedByServer(inventory.getItem(i)))
				return false;
		return true;
	}
	
	// ---- queueing ----
	
	private void updateIdle(List<QueueStep> queueSteps)
	{
		if(lobbyTicks == 0)
			return;
		
		if(isTimeUp(0))
		{
			finish();
			return;
		}
		
		if(lobbyTicks < SETTLE_TICKS / 2 || ticks < queueAt
			|| MC.screen != null)
			return;
		
		state = State.QUEUEING;
		stepIndex = 0;
		nextStep();
	}
	
	/** Back to waiting in the lobby, then queue again. */
	private void goIdle(int extraTicks)
	{
		state = State.IDLE;
		lobbyTicks = 0;
		queueAt = ticks + extraTicks + (int)(delay.getValue() * 20
			* ThreadLocalRandom.current().nextDouble(1, 1.5));
	}
	
	private void nextStep()
	{
		stepSince = ticks;
		keySent = false;
		actAt = ticks + ThreadLocalRandom.current().nextInt(6, 16);
	}
	
	private void updateQueueing(List<QueueStep> queueSteps)
	{
		if(stepIndex >= queueSteps.size())
		{
			state = State.QUEUED;
			queuedAt = ticks;
			note("Queued");
			return;
		}
		
		if(ticks - stepSince > STEP_TIMEOUT)
		{
			onStepFailed(queueSteps.get(stepIndex));
			return;
		}
		if(ticks < actAt)
			return;
		
		QueueStep step = queueSteps.get(stepIndex);
		boolean done = switch(step.type())
		{
			case USE -> useItem(step);
			case COMMAND -> sendCommand(step);
			case CLICK -> clickItem(step);
		};
		if(!done)
			return;
		
		stepIndex++;
		nextStep();
	}
	
	/** The number key, then a right click a few ticks later. */
	private boolean useItem(QueueStep step)
	{
		// the player opened something: after that
		if(MC.screen != null)
			return false;
		
		int slot = step.find(hotbarNames());
		if(slot < 0)
			return false;
		
		if(MC.player.getInventory().getSelectedSlot() != slot)
		{
			if(!keySent)
			{
				KeyPresser.press(MC.options.keyHotbarSlots[slot]);
				keySent = true;
				actAt = ticks + 5;
				return false;
			}
			
			// that number key is unbound or shared with another one
			MC.player.getInventory().setSelectedSlot(slot);
			IMC.getInteractionManager().syncSelectedSlot();
			actAt = ticks + 3;
			return false;
		}
		
		KeyPresser.press(MC.options.keyUse);
		return true;
	}
	
	private boolean sendCommand(QueueStep step)
	{
		if(MC.screen != null)
			return false;
		
		ChatUtils.sendAsPlayer("/" + step.name());
		return true;
	}
	
	private boolean clickItem(QueueStep step)
	{
		AbstractContainerMenu menu = getOpenMenu();
		if(menu == null)
			return false;
		
		int slot = step.find(getNames(menu));
		if(slot < 0)
			return false;
		
		// it just appeared: a moment to see it and get there
		if(!keySent)
		{
			keySent = true;
			actAt = ticks + ThreadLocalRandom.current().nextInt(5, 14);
			return false;
		}
		
		IMC.getInteractionManager().windowClick_raw(menu.containerId, slot, 0,
			ContainerInput.PICKUP);
		return true;
	}
	
	private void onStepFailed(QueueStep step)
	{
		closeMenu();
		failures++;
		note("Couldn't " + step);
		if(failures < MAX_FAILURES)
		{
			goIdle(20 * 5);
			return;
		}
		
		state = State.STUCK;
		ChatUtils.error("AutoQueue: couldn't " + step + " " + failures
			+ " times. Queue once by hand and I'll learn it again.");
	}
	
	private void updateQueued()
	{
		// a menu that stayed open after the last click
		if(ticks - queuedAt == 30)
			closeMenu();
		
		if(ticks - queuedAt < QUEUE_TIMEOUT || lobbyTicks < SETTLE_TICKS)
			return;
		
		note("No opponent for 5 minutes, queueing again");
		goIdle(0);
	}
	
	private void closeMenu()
	{
		if(getOpenMenu() != null)
			MC.screen.onClose();
	}
	
	// ---- watching the player ----
	
	@Override
	public void onSentPacket(PacketOutputEvent event)
	{
		// other threads can send packets, but nobody clicks there
		if(!MC.isSameThread() || MC.player == null || state == State.QUEUEING)
			return;
		
		Packet<?> packet = event.getPacket();
		if(packet instanceof ServerboundUseItemPacket use)
		{
			ItemStack stack = MC.player.getItemInHand(use.getHand());
			if(isNamedByServer(stack))
				learner.used(stack.getHoverName().getString(), ticks);
			
		}else if(packet instanceof ServerboundChatCommandPacket command)
			learner.sentCommand(command.command(), ticks);
		else if(packet instanceof ServerboundChatCommandSignedPacket command)
			learner.sentCommand(command.command(), ticks);
		else if(packet instanceof ServerboundContainerClickPacket click
			&& click.containerId() == menuId && click.slotNum() >= 0
			&& click.slotNum() < menuNames.size())
			learner.clicked(menuNames.get(click.slotNum()), click.slotNum(),
				ticks);
	}
	
	/** By the time a click is sent, its item is on the cursor already. */
	private void rememberMenu()
	{
		AbstractContainerMenu menu = getOpenMenu();
		menuId = menu == null ? -1 : menu.containerId;
		menuNames = menu == null ? List.of() : getNames(menu);
	}
	
	@Override
	public void onReceivedMessage(ChatInputEvent event)
	{
		String message = event.getComponent().getString().strip();
		
		// queueing twice can mean leaving the queue
		if(state == State.QUEUED && ticks - queuedAt < 100
			&& QueueLearner.isYouLeftQueue(message))
		{
			goIdle(0);
			return;
		}
		
		if(state != State.FIGHTING && arrivalCheck < 0)
			return;
		
		Matcher m = SLAIN.matcher(message);
		if(m.matches())
		{
			String me =
				MC.player == null ? "" : MC.player.getGameProfile().name();
			if(m.group(2).equals(me))
				kills++;
			else if(m.group(1).equals(me))
				deaths++;
			else
				return;
			
		}else if(!RESULT.matcher(message).find())
			return;
		
		note(message.replaceAll("[\\s\u2014-]+", " ").strip());
	}
	
	// ---- the recording ----
	
	private void startRecorder()
	{
		recorder = null;
		index = null;
		recorderReported = false;
		if(!record.isChecked())
			return;
		
		if(Util.getPlatform() != Util.OS.WINDOWS)
		{
			ChatUtils.error("AutoQueue can only record on Windows.");
			return;
		}
		
		Path ffmpeg = GameRecorder.findFfmpeg();
		if(ffmpeg == null)
		{
			ChatUtils.error("AutoQueue can't record: ffmpeg isn't installed"
				+ " (winget install Gyan.FFmpeg).");
			return;
		}
		
		Path videos = Path.of(System.getProperty("user.home"), "Videos");
		Path folder =
			(Files.isDirectory(videos) ? videos : WURST.getWurstFolder())
				.resolve("Beast PvP");
		String name = LocalDateTime.now()
			.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
		try
		{
			Files.createDirectories(folder);
			if(Files.getFileStore(folder).getUsableSpace() < MIN_FREE_BYTES)
			{
				ChatUtils.error(
					"AutoQueue doesn't record: less than 8 GB" + " free.");
				return;
			}
			
		}catch(IOException e)
		{
			ChatUtils.error("AutoQueue can't record: " + e.getMessage());
			return;
		}
		
		Path text = folder.resolve(name + ".txt");
		index = text;
		int minutes = length.getValueI() == 0 ? 60 * 8
			: length.getValueI() + OVERTIME_MINUTES + 5;
		// Windows itself knows whether the window is minimized: the game only
		// hears of it through an event, which the test framework holds back
		long window =
			GLFWNativeWin32.glfwGetWin32Window(MC.getWindow().handle());
		recorder =
			new GameRecorder(ffmpeg, window, () -> User32.IsIconic(window),
				folder.resolve(name + ".mp4"), minutes * 60,
				() -> Util.getMillis() - lastInWorld < OFFLINE_TIMEOUT_MS,
				problem -> MC.execute(() -> onRecorderProblem(text, problem)));
		recorder.start();
	}
	
	private void onRecorderProblem(Path text, String problem)
	{
		// (after the session too: the parts are joined then)
		if(recorder != null && text.equals(index))
			note("Recording: " + problem);
		else
			write(text, "After the end  Recording: " + problem);
		ChatUtils.warning("AutoQueue recording: " + problem + "."
			+ (MC.getWindow().isFullscreen()
				? " If this comes again, leave fullscreen (F11)." : ""));
	}
	
	/** Says once whether the recording works, and once if it breaks off. */
	private void reportRecorder()
	{
		if(recorder == null)
			return;
		
		if(recorder.isFinished())
		{
			ChatUtils.error("AutoQueue: the recording stopped"
				+ (recorder.getError() == null ? "."
					: ": " + recorder.getError()));
			recorder = null;
			
		}else if(!recorderReported && recorder.hasPicture())
		{
			recorderReported = true;
			ChatUtils.message("AutoQueue: recording to " + recorder.getFile());
		}
	}
	
	private void stopRecorder(String summary)
	{
		if(recorder == null)
			return;
		
		note("End: " + summary);
		GameRecorder ended = recorder;
		recorder = null;
		ended.stop();
		if(ended.hasPicture())
			ChatUtils.message("AutoQueue: video saved to " + ended.getFile());
		else if(ended.isFinished())
			onRecorderProblem(index, ended.getError() == null
				? "nothing was filmed" : ended.getError());
		// otherwise the recorder is about to say why there's no video
	}
	
	/** A line in the text file next to the video, with the video's time. */
	private void note(String text)
	{
		if(recorder == null || index == null)
			return;
		
		long s = recorder.getVideoTime() / 1000;
		if(!write(index, String.format(Locale.ROOT, "%d:%02d:%02d  %s",
			s / 3600, s / 60 % 60, s % 60, text)))
			index = null;
	}
	
	private boolean write(Path file, String line)
	{
		// (writing to it failed before)
		if(file == null)
			return false;
		
		try
		{
			Files.writeString(file, line + System.lineSeparator(),
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			return true;
			
		}catch(IOException e)
		{
			ChatUtils.error("AutoQueue: couldn't write " + file);
			return false;
		}
	}
	
	// ---- the end ----
	
	private boolean isTimeUp(int extraMinutes)
	{
		return length.getValueI() > 0 && Util.getMillis()
			- startedAt > (length.getValueI() + extraMinutes) * 60000L;
	}
	
	private void finish()
	{
		ChatUtils.message("AutoQueue: time's up.");
		setEnabled(false);
	}
	
	// ---- items and menus ----
	
	/** A chest-like menu of the server; not the player's own inventory. */
	private AbstractContainerMenu getOpenMenu()
	{
		if(!(MC.screen instanceof AbstractContainerScreen<?> screen)
			|| screen instanceof InventoryScreen
			|| screen instanceof CreativeModeInventoryScreen)
			return null;
		
		AbstractContainerMenu menu = screen.getMenu();
		return menu.containerId == 0 ? null : menu;
	}
	
	private static List<String> getNames(AbstractContainerMenu menu)
	{
		ArrayList<String> names = new ArrayList<>(menu.slots.size());
		for(Slot slot : menu.slots)
			names.add(getName(slot.getItem()));
		return names;
	}
	
	private static List<String> hotbarNames()
	{
		ArrayList<String> names = new ArrayList<>(9);
		for(int i = 0; i < Inventory.getSelectionSize(); i++)
		{
			ItemStack stack = MC.player.getInventory().getItem(i);
			names.add(isNamedByServer(stack) ? getName(stack) : "");
		}
		return names;
	}
	
	private static String getName(ItemStack stack)
	{
		return stack.isEmpty() ? "" : stack.getHoverName().getString();
	}
	
	/** "Unranked Queue" on a sword, but not a plain "Diamond Sword". */
	private static boolean isNamedByServer(ItemStack stack)
	{
		return !stack.isEmpty() && !getName(stack)
			.equals(new ItemStack(stack.getItem()).getHoverName().getString());
	}
}
