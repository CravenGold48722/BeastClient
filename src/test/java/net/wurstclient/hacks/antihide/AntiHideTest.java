/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.antihide;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;

public class AntiHideTest
{
	private static final UUID ID =
		UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
	private static final String ALIAS = "xK3aB9_qRt";
	
	/** Scrambled characters are '?', red ones are in {}. */
	private static String read(Component text)
	{
		StringBuilder result = new StringBuilder();
		StringDecomposer.iterateFormatted(text, Style.EMPTY,
			(index, style, codePoint) -> {
				String c =
					style.isObfuscated() ? "?" : Character.toString(codePoint);
				boolean red = style.getColor() != null && style.getColor()
					.getValue() == ChatFormatting.RED.getColor();
				result.append(red ? "{" + c + "}" : c);
				return true;
			});
		return result.toString();
	}
	
	private static String reveal(Component text, boolean isNameTag)
	{
		return read(NameReveal.reveal(text, ALIAS, "Notch", isNameTag));
	}
	
	@Test
	public void putsTheRealNameInPlaceOfTheAlias()
	{
		assertEquals("Notch", reveal(Component.literal(ALIAS), true));
		// written with formatting codes, as plugins do
		assertEquals("[VIP] Notch 20 HP",
			reveal(Component.literal("[VIP] §k" + ALIAS + "§r 20 HP"), true));
		// or spread over components; the color stays
		assertEquals("[VIP] {N}{o}{t}{c}{h}!",
			reveal(Component
				.literal("[VIP] ").append(Component.literal(ALIAS)
					.withStyle(ChatFormatting.RED, ChatFormatting.OBFUSCATED))
				.append("!"), true));
		// an alias that is a formatting code itself
		assertEquals("Notch",
			read(NameReveal.reveal(Component.literal("§k" + ALIAS),
				"§k" + ALIAS, "Notch", true)));
	}
	
	@Test
	public void readsAScrambleThatIsntTheAlias()
	{
		assertEquals("[VIP] Notch",
			reveal(Component.literal("[VIP] §kaaaaaaaa"), true));
		// (a scrambled ornament is too short for a name)
		Component ornament = Component.literal("§kx§r Shop §kx");
		assertSame(ornament, NameReveal.reveal(ornament, ALIAS, "Notch", true));
		// only for name tags: anyone can write scrambled in chat
		Component chat = Component.literal("§kaaaaaaaa§r look at this");
		assertSame(chat, NameReveal.reveal(chat, ALIAS, "Notch", false));
	}
	
	@Test
	public void leavesOtherTextsAlone()
	{
		Component other = Component.literal("jeb_ was here");
		assertSame(other, NameReveal.reveal(other, ALIAS, "Notch", true));
		// part of a longer name
		Component longer = Component.literal(ALIAS + "2 joined");
		assertSame(longer, NameReveal.reveal(longer, ALIAS, "Notch", false));
		// already the real one: only readable
		assertEquals("Notch", reveal(Component.literal("§kNotch"), true));
		Component readable = Component.literal("Notch §kaaaa");
		assertSame(readable, NameReveal.reveal(readable, ALIAS, "Notch", true));
	}
	
	@Test
	public void replacesEveryMention()
	{
		assertEquals("Notch killed Notch",
			reveal(Component.literal(ALIAS + " killed " + ALIAS), false));
	}
	
	private static GameProfile profile(String name, String skinOwner,
		String signature)
	{
		String json =
			"{\"timestamp\":1,\"profileId\":\"" + ID.toString().replace("-", "")
				+ "\",\"profileName\":\"" + skinOwner + "\",\"textures\":{}}";
		String value = Base64.getEncoder().encodeToString(json.getBytes());
		return new GameProfile(ID, name, new PropertyMap(ImmutableMultimap
			.of("textures", new Property("textures", value, signature))));
	}
	
	@Test
	public void onlyAsksAboutProfilesThatDontAddUp()
	{
		assertTrue(AccountLookup
			.isSignedByMojang(profile("Notch", "Notch", "signature")));
		// the name was changed, the skin data still says who it is
		GameProfile renamed = profile(ALIAS, "Notch", "signature");
		assertFalse(AccountLookup.isSignedByMojang(renamed));
		assertEquals("Notch", AccountLookup.getSkinOwnerName(renamed));
		// anyone can write unsigned data
		assertFalse(
			AccountLookup.isSignedByMojang(profile("Notch", "Notch", null)));
		assertFalse(
			AccountLookup.isSignedByMojang(new GameProfile(ID, "Notch")));
	}
	
	@Test
	public void readsMojangsAnswer()
	{
		GameProfile account = AccountLookup
			.parseAccount("{\"id\":\"069a79f444e94726a5befca90e38aaf5\","
				+ "\"name\":\"Notch\",\"properties\":[{\"name\":\"textures\","
				+ "\"value\":\"abc\",\"signature\":\"def\"}],"
				+ "\"profileActions\":[]}");
		assertEquals(ID, account.id());
		assertEquals("Notch", account.name());
		Property skin = account.properties().get("textures").iterator().next();
		assertEquals("abc", skin.value());
		assertEquals("def", skin.signature());
	}
}
