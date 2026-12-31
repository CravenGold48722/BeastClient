/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.mojang.authlib.GameProfile;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display.TextDisplay;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.ChatInputListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.hacks.antihide.AccountLookup;
import net.wurstclient.hacks.antihide.NameReveal;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.util.ChatUtils;

/**
 * Shows players in /hide (nick, disguise) as who they are: real skin, name
 * tag and tab list entry, looking like everyone else's.
 *
 * <p>
 * What such a plugin does, from the source of a DonutSMP replica
 * (UltimateDonutSMP-V2): the player's profile goes out with another name and
 * skin but <b>keeps its ID</b> - the client needs one ID for the tab list
 * entry, the entity and the chat session. The name tag is switched off with a
 * team of their own, and a text display with the scrambled name rides on
 * them. So the account behind the ID is who they are, and the text display
 * and the team have to go as well, or you'd still see it.
 */
@SearchTags({"anti hide", "unhide", "hide reveal", "anti nick", "AntiNick",
	"disguise", "scramble", "real name", "donut"})
public final class AntiHideHack extends Hack
	implements UpdateListener, ChatInputListener
{
	/** A slow skin download doesn't hold the name back longer than this. */
	private static final long SKIN_WAIT_MS = 10_000;
	private static final Pattern VALID_NAME =
		Pattern.compile("[A-Za-z0-9_]{1,16}");
	
	private final CheckboxSetting inChat = new CheckboxSetting("Names in chat",
		"Also puts the real names in chat messages.\n\n"
			+ "A command like /msg can still need the name that /hide gave"
			+ " them - .antihide shows both.",
		true);
	
	private enum State
	{
		/** Nothing hidden: the name is the account's. */
		OPEN,
		/** Mojang hasn't been asked yet. */
		ASKING,
		/** Not an account's ID: an NPC, a cracked player, or a made-up ID. */
		NO_ACCOUNT,
		HIDDEN;
	}
	
	/** What's known about a tab list entry; a new entry is a new check. */
	private record Check(PlayerInfo info, State state, Disguise disguise)
	{}
	
	private record Disguise(String alias, GameProfile real,
		CompletableFuture<Optional<PlayerSkin>> skin, long sinceMs)
	{
		/** Name and skin change together, not one after the other. */
		private boolean isReady()
		{
			return skin.isDone()
				|| System.currentTimeMillis() - sinceMs > SKIN_WAIT_MS;
		}
		
		private Component reveal(Component text, boolean isNameTag)
		{
			return NameReveal.reveal(text, alias, real.name(), isNameTag);
		}
	}
	
	private final AccountLookup lookup = new AccountLookup();
	private final ConcurrentHashMap<UUID, Check> checks =
		new ConcurrentHashMap<>();
	
	/**
	 * Entity IDs of players seen under their own name. The server never gives
	 * a player a new one while they're on, so whoever has it next is them,
	 * even with a made-up player ID.
	 */
	private final Int2ObjectOpenHashMap<GameProfile> seenOpenly =
		new Int2ObjectOpenHashMap<>();
	
	private List<AbstractClientPlayer> hiddenNearby = List.of();
	
	/**
	 * Whether this server draws everyone's name tag with a text display, going
	 * by the players that aren't hidden; null = none seen yet.
	 */
	private Boolean tagsAreDisplays;
	
	private ClientPacketListener connection;
	private int ownEntityId;
	
	public AntiHideHack()
	{
		super("AntiHide");
		setCategory(Category.RENDER);
		addSetting(inChat);
	}
	
	@Override
	protected void onEnable()
	{
		forget();
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(ChatInputListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(ChatInputListener.class, this);
		forget();
	}
	
	/** Another server: its entity IDs and entries mean someone else. */
	private void forget()
	{
		checks.clear();
		seenOpenly.clear();
		hiddenNearby = List.of();
		tagsAreDisplays = null;
	}
	
	@Override
	public void onUpdate()
	{
		if(MC.getConnection() != connection || MC.player.getId() != ownEntityId)
		{
			forget();
			connection = MC.getConnection();
			ownEntityId = MC.player.getId();
		}
		
		PlayerInfo next = null;
		double nextDistance = Double.POSITIVE_INFINITY;
		List<AbstractClientPlayer> hidden = new ArrayList<>();
		for(AbstractClientPlayer player : MC.level.players())
		{
			PlayerInfo info = connection.getPlayerInfo(player.getUUID());
			if(info == null || player == MC.player)
				continue;
			
			Check check = check(info);
			if(check.state == State.OPEN)
			{
				// (null: too long ago, the cache has dropped it)
				Optional<GameProfile> account =
					lookup.getAccount(player.getUUID());
				if(account != null && account.isPresent())
					seenOpenly.put(player.getId(), account.get());
				
			}else if(check.state != State.HIDDEN)
				check = findLink(player, check);
			
			double distance = player.distanceToSqr(MC.player);
			if(check.state == State.HIDDEN)
				hidden.add(player);
			else if(check.state == State.ASKING && distance < nextDistance)
			{
				next = info;
				nextDistance = distance;
			}
		}
		hiddenNearby = hidden;
		
		if(MC.player.tickCount % 20 == 0)
			updateTagStyle();
		
		if(!lookup.isIdle())
			return;
			
		// the ones you see first, then the rest of the tab list, so they're
		// known by the time they get here
		if(next == null)
			next = connection.getOnlinePlayers().stream()
				.filter(info -> VALID_NAME.matcher(info.getProfile().name())
					.matches())
				.filter(info -> check(info).state == State.ASKING).findFirst()
				.orElse(null);
		if(next != null)
			lookup.requestAccount(next.getProfile().id());
	}
	
	@Override
	public void onReceivedMessage(ChatInputEvent event)
	{
		if(!inChat.isChecked())
			return;
		
		Component message = event.getComponent();
		String plain = message.getString();
		// Beast's own: .antihide says which name is which
		if(plain.startsWith(ChatUtils.prefix().getString()))
			return;
		
		for(Check check : checks.values())
		{
			Disguise disguise = check.disguise;
			if(disguise == null || !disguise.isReady())
				continue;
			String alias = ChatFormatting.stripFormatting(disguise.alias);
			if(!alias.isBlank() && plain.contains(alias))
				message = disguise.reveal(message, false);
		}
		event.setComponent(message);
	}
	
	// ── Who is hidden ──
	
	private Check check(PlayerInfo info)
	{
		UUID id = info.getProfile().id();
		Check check = checks.get(id);
		if(check != null && check.info == info
			&& (check.state != State.ASKING || lookup.getAccount(id) == null))
			return check;
		
		check = judge(info);
		checks.put(id, check);
		return check;
	}
	
	private Check judge(PlayerInfo info)
	{
		GameProfile shown = info.getProfile();
		if(AccountLookup.isSignedByMojang(shown))
		{
			lookup.remember(shown);
			return new Check(info, State.OPEN, null);
		}
		
		// Mojang's IDs are all version 4; NPCs, cracked and Bedrock players
		// have others
		if(shown.id().version() != 4 || MC.isLocalPlayer(shown.id()))
			return new Check(info, State.NO_ACCOUNT, null);
		
		Optional<GameProfile> account = lookup.getAccount(shown.id());
		if(account == null)
			return new Check(info, State.ASKING, null);
		if(account.isEmpty())
			return new Check(info, State.NO_ACCOUNT, null);
		return compare(info, account.get());
	}
	
	/** Another skin alone is no disguise: many servers let you pick one. */
	private Check compare(PlayerInfo info, GameProfile real)
	{
		String shown = info.getProfile().name();
		if(shown.equalsIgnoreCase(real.name()))
			return new Check(info, State.OPEN, null);
		
		return new Check(info, State.HIDDEN, new Disguise(shown, real,
			MC.getSkinManager().get(real), System.currentTimeMillis()));
	}
	
	/** Who it is if the ID doesn't say: only with proof, never a guess. */
	private Check findLink(AbstractClientPlayer player, Check check)
	{
		GameProfile real = seenOpenly.get(player.getId());
		if(real == null && check.state == State.NO_ACCOUNT)
			real = getTeamPartner(check.info.getProfile().name());
		if(real == null || real.id().equals(player.getUUID()))
			return check;
		
		Check linked = compare(check.info, real);
		if(linked.state != State.HIDDEN)
			return check;
		checks.put(player.getUUID(), linked);
		return linked;
	}
	
	/**
	 * The plugin puts the shown and the real name in one team, so that both
	 * get its rules: the account of the only other name in their team, unless
	 * that's someone standing here as well (a real team of two).
	 */
	private GameProfile getTeamPartner(String alias)
	{
		PlayerTeam team = MC.level.getScoreboard().getPlayersTeam(alias);
		if(team == null || team.getPlayers().size() != 2)
			return null;
		
		String partner = team.getPlayers().stream()
			.filter(name -> !name.equals(alias)).findFirst().orElse("");
		if(partner.length() < 3 || !VALID_NAME.matcher(partner).matches()
			|| MC.level.players().stream().anyMatch(
				p -> p.getGameProfile().name().equalsIgnoreCase(partner)))
			return null;
		
		Optional<UUID> id = lookup.getId(partner);
		if(id == null)
		{
			if(lookup.isIdle())
				lookup.requestId(partner);
			return null;
		}
		if(id.isEmpty())
			return null;
		
		Optional<GameProfile> account = lookup.getAccount(id.get());
		if(account == null && lookup.isIdle())
			lookup.requestAccount(id.get());
		return account == null ? null : account.orElse(null);
	}
	
	/** Their disguise, or null if there's none to take off (yet). */
	private Disguise getDisguise(UUID id)
	{
		if(!isEnabled())
			return null;
		
		ClientPacketListener connection = MC.getConnection();
		PlayerInfo info = connection != null && MC.isSameThread()
			? connection.getPlayerInfo(id) : null;
		// (no entry anymore: some plugins take it out of the tab list)
		Check check = info == null ? checks.get(id) : check(info);
		return check == null || check.disguise == null
			|| !check.disguise.isReady() ? null : check.disguise;
	}
	
	// ── What you see (called from the mixins) ──
	
	/** Their real name, or null if they aren't hidden. */
	public String getRealName(UUID id)
	{
		Disguise disguise = getDisguise(id);
		return disguise == null ? null : disguise.real.name();
	}
	
	public PlayerSkin getSkin(PlayerInfo info, PlayerSkin shown)
	{
		Disguise disguise = getDisguise(info.getProfile().id());
		if(disguise == null || !disguise.skin.isDone()
			|| disguise.skin.isCompletedExceptionally())
			return shown;
		return disguise.skin.join().orElse(shown);
	}
	
	/** For a text that's their name: name tag, tab list entry. */
	public Component revealName(UUID id, Component text)
	{
		Disguise disguise = text == null ? null : getDisguise(id);
		return disguise == null ? text : disguise.reveal(text, true);
	}
	
	/**
	 * The team whose prefix, color and tab list position they'd have
	 * without /hide.
	 */
	public PlayerTeam getShownTeam(UUID id, PlayerTeam team)
	{
		Disguise disguise = getDisguise(id);
		if(disguise == null || team != null && !isHideTeam(team, disguise))
			return team;
		
		PlayerTeam real =
			MC.level.getScoreboard().getPlayersTeam(disguise.real.name());
		return real == null || isHideTeam(real, disguise) ? null : real;
	}
	
	/** A team that only switches this player's name tag off. */
	private static boolean isHideTeam(PlayerTeam team, Disguise disguise)
	{
		return team != null
			&& team.getNameTagVisibility() == Team.Visibility.NEVER
			&& team.getPlayerPrefix().getString().isBlank()
			&& team.getPlayerSuffix().getString().isBlank()
			&& team.getPlayers().stream()
				.allMatch(name -> name.equals(disguise.alias)
					|| name.equalsIgnoreCase(disguise.real.name()));
	}
	
	/**
	 * What a text display shows: the text as it is, with the real name, or
	 * null = don't draw it, their own name tag is back.
	 */
	public Component revealDisplay(TextDisplay display, Component text)
	{
		if(hiddenNearby.isEmpty())
			return text;
		
		AbstractClientPlayer player = getOwner(display);
		Disguise disguise =
			player == null ? null : getDisguise(player.getUUID());
		if(disguise == null)
			return text;
		
		Component revealed = disguise.reveal(text, true);
		if(revealed == text)
			return text;
			
		// not seen anyone else's yet: one with more than a name on it is
		// likely the server's usual name tag
		boolean usual = tagsAreDisplays != null ? tagsAreDisplays
			: !ChatFormatting.stripFormatting(revealed.getString()).trim()
				.equals(disguise.real.name());
		return usual ? revealed : null;
	}
	
	/** The hidden player whose name tag this could be. */
	private AbstractClientPlayer getOwner(TextDisplay display)
	{
		if(display.getVehicle() instanceof AbstractClientPlayer player)
			return player;
		
		for(AbstractClientPlayer player : hiddenNearby)
			if(isAtNameTag(display, player))
				return player;
		return null;
	}
	
	private static boolean isAtNameTag(TextDisplay display,
		AbstractClientPlayer player)
	{
		double height = display.getY() - player.getY();
		return Math.abs(display.getX() - player.getX()) < 0.75
			&& Math.abs(display.getZ() - player.getZ()) < 0.75 && height > -0.5
			&& height < 4;
	}
	
	private static List<TextDisplay> getDisplays(AbstractClientPlayer player)
	{
		return MC.level.getEntitiesOfClass(TextDisplay.class,
			player.getBoundingBox().inflate(0.75, 2.5, 0.75),
			display -> display.getVehicle() == player
				|| display.getVehicle() == null
					&& isAtNameTag(display, player));
	}
	
	private void updateTagStyle()
	{
		for(AbstractClientPlayer player : MC.level.players())
		{
			Check check = checks.get(player.getUUID());
			if(check == null || check.state != State.OPEN
				|| player.distanceToSqr(MC.player) > 32 * 32)
				continue;
			
			String name = check.info.getProfile().name();
			tagsAreDisplays = getDisplays(player).stream()
				.anyMatch(d -> d.getText().getString().contains(name));
			if(tagsAreDisplays)
				return;
		}
	}
	
	/**
	 * Whether to draw a hidden player's own name tag: yes if /hide switched
	 * it off, as far as everyone else's would be drawn (vanilla's rules);
	 * null = nothing to change.
	 */
	public Boolean shouldShowNameTag(LivingEntity entity)
	{
		if(hiddenNearby.isEmpty()
			|| !(entity instanceof AbstractClientPlayer player)
			|| Boolean.TRUE.equals(tagsAreDisplays))
			return null;
		
		Disguise disguise = getDisguise(player.getUUID());
		if(disguise == null)
			return null;
		
		boolean switchedOff = isHideTeam(player.getTeam(), disguise);
		for(TextDisplay display : getDisplays(player))
		{
			Component text = display.getText();
			Component shown = revealDisplay(display, text);
			if(shown == null)
				switchedOff = true;
			else if(shown != text)
				// that one is their name tag
				return null;
		}
		if(!switchedOff)
			return null;
		
		return Minecraft.renderNames() && player != MC.getCameraEntity()
			&& !player.isInvisibleTo(MC.player) && player.getPassengers()
				.stream().allMatch(TextDisplay.class::isInstance);
	}
	
	// ── .antihide ──
	
	/** One line per player around you that isn't simply themselves. */
	public List<String> describeNearby()
	{
		List<AbstractClientPlayer> players =
			new ArrayList<>(MC.level.players());
		players.remove(MC.player);
		players
			.sort(Comparator.comparingDouble(p -> p.distanceToSqr(MC.player)));
		
		List<String> lines = new ArrayList<>();
		for(AbstractClientPlayer player : players)
		{
			Check check = checks.get(player.getUUID());
			if(check == null || check.state == State.OPEN)
				continue;
			
			GameProfile shown = check.info.getProfile();
			String alias = ChatFormatting.stripFormatting(shown.name());
			lines.add(switch(check.state)
			{
				case HIDDEN -> alias + " is " + check.disguise.real.name();
				case ASKING -> alias + ": waiting for Mojang's answer";
				default -> alias + ": unknown - " + describeUnknown(shown);
			});
		}
		return lines;
	}
	
	/** What there is to go by, to find out how a server's /hide works. */
	private static String describeUnknown(GameProfile shown)
	{
		String skin = AccountLookup.getSkinOwnerName(shown);
		PlayerTeam team = MC.level.getScoreboard().getPlayersTeam(shown.name());
		Collection<String> names = team == null ? List.of() : team.getPlayers();
		return "ID " + shown.id() + ", skin of " + skin + ", team "
			+ (team == null ? "none" : team.getName() + " with " + names.size()
				+ (names.size() <= 4 ? " " + names : ""));
	}
}
