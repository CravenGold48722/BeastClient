/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.wurstclient.WurstClient;
import net.wurstclient.hacks.AntiHideHack;

/**
 * AntiHide: hidden players' real name, for the name tag and for everything
 * that asks a player for their name (friends, ESPs, ...). The profile stays
 * the server's.
 */
@Mixin(Player.class)
public abstract class AntiHidePlayerMixin
{
	@ModifyReturnValue(at = @At("RETURN"),
		method = "getName()Lnet/minecraft/network/chat/Component;")
	private Component wurst$realName(Component shown)
	{
		// (the integrated server's players have this method as well)
		if(!((Object)this instanceof AbstractClientPlayer player))
			return shown;
		
		String real = wurst$antiHide().getRealName(player.getUUID());
		return real == null ? shown : Component.literal(real);
	}
	
	@ModifyExpressionValue(
		method = "getDisplayName()Lnet/minecraft/network/chat/Component;",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/player/Player;getTeam()Lnet/minecraft/world/scores/PlayerTeam;"))
	private PlayerTeam wurst$realTeam(PlayerTeam team)
	{
		if(!((Object)this instanceof AbstractClientPlayer player))
			return team;
		return wurst$antiHide().getShownTeam(player.getUUID(), team);
	}
	
	@ModifyReturnValue(at = @At("RETURN"),
		method = "getDisplayName()Lnet/minecraft/network/chat/Component;")
	private Component wurst$readableName(Component shown)
	{
		if(!((Object)this instanceof AbstractClientPlayer player))
			return shown;
		return wurst$antiHide().revealName(player.getUUID(), shown);
	}
	
	private static AntiHideHack wurst$antiHide()
	{
		return WurstClient.INSTANCE.getHax().antiHideHack;
	}
}
