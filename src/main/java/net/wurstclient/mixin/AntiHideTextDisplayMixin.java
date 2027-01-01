/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import net.wurstclient.WurstClient;

/**
 * AntiHide: the text display that /hide puts over a hidden player - gone, or
 * with their real name where the server draws every name tag that way.
 */
@Mixin(DisplayRenderer.TextDisplayRenderer.class)
public abstract class AntiHideTextDisplayMixin
{
	@Shadow
	private Display.TextDisplay.CachedInfo splitLines(Component text, int width)
	{
		throw new AssertionError();
	}
	
	@Inject(at = @At("TAIL"),
		method = "extractRenderState(Lnet/minecraft/world/entity/Display$TextDisplay;Lnet/minecraft/client/renderer/entity/state/TextDisplayEntityRenderState;F)V")
	private void wurst$realName(Display.TextDisplay display,
		TextDisplayEntityRenderState state, float partialTicks, CallbackInfo ci)
	{
		if(state.textRenderState == null)
			return;
		
		Component text = state.textRenderState.text();
		Component shown = WurstClient.INSTANCE.getHax().antiHideHack
			.revealDisplay(display, text);
		if(shown == null)
			// (nothing to draw: TextDisplayEntityRenderState.hasSubState)
			state.textRenderState = null;
		else if(shown != text)
			state.cachedInfo =
				splitLines(shown, state.textRenderState.lineWidth());
	}
}
