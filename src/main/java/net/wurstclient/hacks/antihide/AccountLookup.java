/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.antihide;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

/**
 * Whose account a player ID belongs to, asked from Mojang: one request at a
 * time, well below the rate limit, and every answer - "no such account" too -
 * is asked for only once.
 *
 * <p>
 * A request holds nothing but the other player's public ID or name.
 */
public final class AccountLookup
{
	private static final String BY_ID =
		"https://sessionserver.mojang.com/session/minecraft/profile/%s?unsigned=false";
	private static final String BY_NAME =
		"https://api.mojang.com/users/profiles/minecraft/%s";
	
	/** Mojang allows about 200 requests per minute; this is at most 120. */
	private static final long SPACING_MS = 500;
	private static final long RATE_LIMITED_MS = 60_000;
	private static final long FAILED_MS = 10_000;
	
	/** Empty = Mojang has no such account. */
	private final Cache<UUID, Optional<GameProfile>> accounts =
		CacheBuilder.newBuilder().maximumSize(5000).build();
	private final Cache<String, Optional<UUID>> ids =
		CacheBuilder.newBuilder().maximumSize(1000).build();
	
	private HttpClient client;
	private volatile boolean busy;
	private volatile long nextRequestMs;
	
	/** The account, empty if there's none, or null if nobody asked yet. */
	public Optional<GameProfile> getAccount(UUID id)
	{
		return accounts.getIfPresent(id);
	}
	
	/** The same for the ID of an account name. */
	public Optional<UUID> getId(String name)
	{
		return ids.getIfPresent(name.toLowerCase());
	}
	
	/** Notes an account that needs no asking (see isSignedByMojang). */
	public void remember(GameProfile account)
	{
		accounts.put(account.id(), Optional.of(account));
	}
	
	/** Whether a request would go out now. */
	public boolean isIdle()
	{
		return !busy && System.currentTimeMillis() >= nextRequestMs;
	}
	
	public void requestAccount(UUID id)
	{
		request(BY_ID.formatted(id.toString().replace("-", "")),
			AccountLookup::parseAccount, answer -> accounts.put(id, answer));
	}
	
	public void requestId(String name)
	{
		request(BY_NAME.formatted(name), AccountLookup::parseId,
			answer -> ids.put(name.toLowerCase(), answer));
	}
	
	private <T> void request(String url, Function<String, T> parser,
		java.util.function.Consumer<Optional<T>> whenKnown)
	{
		busy = true;
		if(client == null)
			client = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10)).build();
		
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(10)).build();
		client.sendAsync(request, BodyHandlers.ofString())
			.whenComplete((response, error) -> {
				long pause = FAILED_MS;
				try
				{
					if(error == null)
						pause = handle(response, parser, whenKnown);
					
				}catch(RuntimeException e)
				{
					System.err.println("[AntiHide] Unexpected answer: " + e);
					
				}finally
				{
					nextRequestMs = System.currentTimeMillis() + pause;
					busy = false;
				}
			});
	}
	
	/** @return how long to wait before the next request, ms. */
	private static <T> long handle(HttpResponse<String> response,
		Function<String, T> parser,
		java.util.function.Consumer<Optional<T>> whenKnown)
	{
		switch(response.statusCode())
		{
			case 200:
			whenKnown.accept(Optional.of(parser.apply(response.body())));
			return SPACING_MS;
			
			case 204, 404:
			whenKnown.accept(Optional.empty());
			return SPACING_MS;
			
			case 403, 429:
			return RATE_LIMITED_MS;
			
			default:
			return FAILED_MS;
		}
	}
	
	// ── Parsing (AntiHideTest) ──
	
	/** An account as the session server describes it. */
	static GameProfile parseAccount(String json)
	{
		JsonObject account = JsonParser.parseString(json).getAsJsonObject();
		ImmutableMultimap.Builder<String, Property> properties =
			ImmutableMultimap.builder();
		for(JsonElement element : account.getAsJsonArray("properties"))
		{
			JsonObject property = element.getAsJsonObject();
			String name = property.get("name").getAsString();
			String value = property.get("value").getAsString();
			JsonElement signature = property.get("signature");
			properties.put(name, new Property(name, value,
				signature == null ? null : signature.getAsString()));
		}
		return new GameProfile(parseId(json), account.get("name").getAsString(),
			new PropertyMap(properties.build()));
	}
	
	static UUID parseId(String json)
	{
		return toUuid(JsonParser.parseString(json).getAsJsonObject().get("id")
			.getAsString());
	}
	
	private static UUID toUuid(String id)
	{
		if(id.length() != 32)
			throw new IllegalArgumentException("Not an account ID: " + id);
		return new UUID(Long.parseUnsignedLong(id, 0, 16, 16),
			Long.parseUnsignedLong(id, 16, 32, 16));
	}
	
	/**
	 * Whether a profile carries Mojang's own statement of who it is: the
	 * signed skin data every online-mode server passes on names the account
	 * it was made for. If that's the profile's own ID and name, nothing is
	 * hidden and nobody has to be asked. /hide has to put other data there,
	 * or keeps data that names someone else than the name tag does.
	 */
	public static boolean isSignedByMojang(GameProfile profile)
	{
		JsonObject owner = getSkinOwner(profile);
		if(owner == null)
			return false;
		
		try
		{
			return owner.get("profileName").getAsString().equals(profile.name())
				&& toUuid(owner.get("profileId").getAsString())
					.equals(profile.id());
			
		}catch(RuntimeException e)
		{
			return false;
		}
	}
	
	/** The name of the account the profile's skin data was made for. */
	public static String getSkinOwnerName(GameProfile profile)
	{
		JsonObject owner = getSkinOwner(profile);
		JsonElement name = owner == null ? null : owner.get("profileName");
		return name == null || !name.isJsonPrimitive() ? null
			: name.getAsString();
	}
	
	private static JsonObject getSkinOwner(GameProfile profile)
	{
		for(Property property : profile.properties().get("textures"))
			try
			{
				if(!property.hasSignature())
					continue;
				byte[] data = Base64.getDecoder().decode(property.value());
				return JsonParser
					.parseString(new String(data, StandardCharsets.UTF_8))
					.getAsJsonObject();
				
			}catch(IllegalArgumentException | IllegalStateException
				| JsonParseException e)
			{
				// not Mojang's: ask
			}
		return null;
	}
}
