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
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.PlayerTeam;
import net.wurstclient.WurstClient;
import net.wurstclient.hacks.AntiHideHack;

/**
 * AntiHide: hidden players' real name in the tab list, in the place it would
 * be sorted to. The two lambdas are vanilla's sort keys (team, then name).
 */
@Mixin(PlayerTabOverlay.class)
public abstract class AntiHideTabMixin
{
	@ModifyExpressionValue(
		method = "getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/PlayerInfo;getTabListDisplayName()Lnet/minecraft/network/chat/Component;"))
	private Component wurst$realDisplayName(Component shown,
		@Local(argsOnly = true) PlayerInfo info)
	{
		return wurst$antiHide().revealName(info.getProfile().id(), shown);
	}
	
	@ModifyExpressionValue(method = {
		"getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;"},
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/PlayerInfo;getTeam()Lnet/minecraft/world/scores/PlayerTeam;"))
	private PlayerTeam wurst$realTeam(PlayerTeam shown,
		@Local(argsOnly = true) PlayerInfo info)
	{
		return wurst$antiHide().getShownTeam(info.getProfile().id(), shown);
	}
	
	@ModifyExpressionValue(method = {
		"getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;"},
		at = @At(value = "INVOKE",
			target = "Lcom/mojang/authlib/GameProfile;name()Ljava/lang/String;"))
	private String wurst$realName(String shown,
		@Local(argsOnly = true) PlayerInfo info)
	{
		return wurst$orReal(shown, info);
	}
	
	@ModifyExpressionValue(method = "lambda$static$2",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/PlayerInfo;getTeam()Lnet/minecraft/world/scores/PlayerTeam;"))
	private static PlayerTeam wurst$sortByRealTeam(PlayerTeam shown,
		@Local(argsOnly = true) PlayerInfo info)
	{
		return wurst$antiHide().getShownTeam(info.getProfile().id(), shown);
	}
	
	@ModifyExpressionValue(method = "lambda$static$3",
		at = @At(value = "INVOKE",
			target = "Lcom/mojang/authlib/GameProfile;name()Ljava/lang/String;"))
	private static String wurst$sortByRealName(String shown,
		@Local(argsOnly = true) PlayerInfo info)
	{
		return wurst$orReal(shown, info);
	}
	
	private static String wurst$orReal(String shown, PlayerInfo info)
	{
		String real = wurst$antiHide().getRealName(info.getProfile().id());
		return real == null ? shown : real;
	}
	
	private static AntiHideHack wurst$antiHide()
	{
		return WurstClient.INSTANCE.getHax().antiHideHack;
	}
}
