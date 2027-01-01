/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.gametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.DeltaTracker;

/** When the client ticks: moving lastMs back or forth moves every tick. */
@Mixin(DeltaTracker.Timer.class)
public interface DeltaTrackerTimerAccessor
{
	@Accessor("lastMs")
	long getLastMs();
	
	@Accessor("lastMs")
	void setLastMs(long lastMs);
}
