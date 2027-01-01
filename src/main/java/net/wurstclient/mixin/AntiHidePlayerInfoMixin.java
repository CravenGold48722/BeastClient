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

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.player.PlayerSkin;
import net.wurstclient.WurstClient;

/** AntiHide: hidden players' real skin, on them and in the tab list. */
@Mixin(PlayerInfo.class)
public abstract class AntiHidePlayerInfoMixin
{
	@ModifyReturnValue(at = @At("RETURN"),
		method = "getSkin()Lnet/minecraft/world/entity/player/PlayerSkin;")
	private PlayerSkin wurst$realSkin(PlayerSkin shown)
	{
		return WurstClient.INSTANCE.getHax().antiHideHack
			.getSkin((PlayerInfo)(Object)this, shown);
	}
}
