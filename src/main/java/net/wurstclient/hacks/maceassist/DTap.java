/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.WurstClient;
import net.wurstclient.util.HitCheck;
import net.wurstclient.util.Rotation;

/**
 * Corzen01's d-tap (#9): falling with a charged spear, its hit pops the
 * totem, and a mace smash kills before you land.
 *
 * <p>
 * This finds the tick to let go of the spear in. The server hits with a held
 * spear by itself, once per tick, along your look - as far as its reach plus
 * the blocks you moved that tick, so always before the mace is in reach. The
 * mace hit goes out the tick after letting go (vanilla takes no attack in the
 * same one).
 */
public final class DTap
{
	private static final Minecraft MC = WurstClient.MC;
	
	/** What the spear has hit on this fall; null = nothing yet. */
	private Entity speared;
	
	public void reset()
	{
		speared = null;
	}
	
	/**
	 * Once per tick while you fall with a spear held up.
	 *
	 * @param known
	 *            your movement the server knows: the last tick's
	 * @return the target to mace next tick - let go of the spear now - or null
	 */
	public Entity onUpdate(ItemStack spear, Vec3 known,
		Predicate<Entity> isTarget)
	{
		LocalPlayer player = MC.player;
		Vec3 velocity = player.getDeltaMovement();
		Vec3 next = velocity;
		// LivingEntity.travelInAir: move, then gravity and drag
		Vec3 afterNext = next.add(velocity.x * 0.91,
			(velocity.y - player.getGravity()) * 0.98, velocity.z * 0.91);
		
		for(Entity e : MC.level.entitiesForRendering())
		{
			if(!isTarget.test(e))
				continue;
			
			boolean hurts = canHurt(spear, known, e);
			if(hurts && isInSpearReach(spear, known, e))
				speared = e;
				
			// The spear first. But a mace hit without it when the spear isn't
			// charged, or when you'd be on the ground a tick later.
			if(canMaceFrom(next, e)
				&& (e == speared || !hurts || !canMaceFrom(afterNext, e)))
				return e;
		}
		return null;
	}
	
	/** KineticWeapon.damageEntities: charged, and fast enough toward it. */
	private static boolean canHurt(ItemStack spear, Vec3 known, Entity target)
	{
		KineticWeapon weapon = spear.get(DataComponents.KINETIC_WEAPON);
		if(weapon == null || weapon.damageConditions().isEmpty())
			return false;
		
		int ticks = MC.player.getTicksUsingItem() - weapon.delayTicks();
		Vec3 look = sentLook().toLookVec();
		double speed = look.dot(known) * 20;
		double targetSpeed = look.dot(
			target.position().subtract(target.xo, target.yo, target.zo)) * 20;
		return ticks >= 0 && weapon.damageConditions().get().test(ticks, speed,
			Math.max(0, speed - targetSpeed), 1);
	}
	
	/** ProjectileUtil.getHitEntitiesAlong, from where the server has you. */
	private static boolean isInSpearReach(ItemStack spear, Vec3 known,
		Entity target)
	{
		AttackRange range = spear.get(DataComponents.ATTACK_RANGE);
		if(range == null)
			return false;
		
		Vec3 look = sentLook().toLookVec();
		double from = range.effectiveMinRange(MC.player);
		double reach = range.effectiveMaxRange(MC.player) - from
			+ Math.max(0, look.dot(known));
		return HitCheck.rayHits(
			MC.player.getEyePosition().add(look.scale(from)), sentLook(),
			target.getBoundingBox().inflate(range.hitboxMargin()), reach);
	}
	
	/** Whether a mace hit lands after this move, still in the air. */
	private static boolean canMaceFrom(Vec3 move, Entity target)
	{
		LocalPlayer player = MC.player;
		AABB box = target.getBoundingBox().inflate(target.getPickRadius());
		return MC.level.noCollision(player, player.getBoundingBox().move(move))
			&& HitCheck.rayHits(player.getEyePosition().add(move),
				new Rotation(player.getYRot(), player.getXRot()), box,
				player.entityInteractionRange());
	}
	
	/** The rotation in your last movement packet. */
	private static Rotation sentLook()
	{
		return new Rotation(MC.player.yRotLast, MC.player.xRotLast);
	}
}
