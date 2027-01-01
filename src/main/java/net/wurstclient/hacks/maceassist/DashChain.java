/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.maceassist;

import java.util.function.IntConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.wurstclient.WurstClient;
import net.wurstclient.util.PacketOrder;

/**
 * One spear dash (Lunge) after another in the air: Corzen01's dash chain
 * (#17) and the dashes between the hits of his spear-mace chain (#8).
 *
 * <p>
 * A dash needs a full attack charge, and the charge counts by the item that
 * was in hand while it built up: ~20 ticks with a spear, 5 with a wind charge
 * or anything else that's no weapon. So after each dash the quick item goes
 * in hand, and the spear only for the tick of the next one.
 */
public final class DashChain
{
	private static final Minecraft MC = WurstClient.MC;
	
	/** Lunge's push per level, sideways only (lunge.json). */
	private static final double PUSH = 0.458;
	/** Lunge does nothing below this (lunge.json). */
	private static final int LEAST_FOOD = 7;
	/** As far as one dash can take you (15 blocks), and a bit. */
	public static final double MAX_DISTANCE = 20;
	/** Ticks a quick item takes to recharge (bare hand, 4 hits a second). */
	private static final int QUICK_CHARGE = 5;
	/** Sideways this close, a hit lands from above. */
	private static final double IN_REACH = 2;
	
	private final IntConsumer selectSlot;
	
	private boolean active;
	private int returnSlot;
	private int ownSlot;
	
	public DashChain(IntConsumer selectSlot)
	{
		this.selectSlot = selectSlot;
	}
	
	public boolean isActive()
	{
		return active;
	}
	
	/**
	 * Ends it without touching the hotbar.
	 *
	 * @return the slot to go back to
	 */
	public int stop()
	{
		active = false;
		return returnSlot;
	}
	
	/** Ticks until a dash can go out: the quick item in hand, charged. */
	public int ticksUntilReady()
	{
		LocalPlayer player = MC.player;
		if(!active || !isQuick(player.getMainHandItem()))
			return QUICK_CHARGE + 1;
		
		// (the tick after a switch, the delay is still the old item's)
		return Math.min(QUICK_CHARGE + 1,
			(int)Math.ceil((1 - player.getAttackStrengthScale(0))
				* player.getCurrentItemAttackStrengthDelay()));
	}
	
	/**
	 * @param returnSlot
	 *            the slot to end on
	 */
	public void start(int returnSlot)
	{
		active = true;
		this.returnSlot = returnSlot;
		ownSlot = MC.player.getInventory().getSelectedSlot();
	}
	
	/**
	 * Once per tick while nothing else has the hotbar.
	 *
	 * @param goOn
	 *            false = end it
	 * @param dashNow
	 *            whether a dash is wanted right now
	 * @return whether a dash went out
	 */
	public boolean onUpdate(boolean goOn, boolean dashNow)
	{
		if(!active)
			return false;
		
		// you picked another item: that's what you want in hand
		LocalPlayer player = MC.player;
		Inventory inventory = player.getInventory();
		if(inventory.getSelectedSlot() != ownSlot)
		{
			active = false;
			return false;
		}
		
		// (the old item would still go out with what this tick already did)
		if(!PacketOrder.canChangeSlotNow())
			return false;
		
		if(!goOn || !canDash())
		{
			selectSlot.accept(returnSlot);
			active = false;
			return false;
		}
		
		if(!isQuick(player.getMainHandItem()))
		{
			select(findQuickItem());
			return false;
		}
		
		int spear = findSpear();
		ItemStack spearStack = inventory.getItem(spear);
		PiercingWeapon weapon = spearStack.get(DataComponents.PIERCING_WEAPON);
		if(!dashNow || weapon == null
			|| player.cannotAttackWithItem(spearStack, 0))
			return false;
		
		// like a click with the spear (Minecraft.startAttack)
		select(spear);
		MC.gameMode.piercingAttack(weapon);
		player.swing(InteractionHand.MAIN_HAND);
		return true;
	}
	
	private void select(int slot)
	{
		selectSlot.accept(slot);
		ownSlot = slot;
	}
	
	/** Whether you have the items and a dash works here (Lunge's rules). */
	public static boolean canDash()
	{
		LocalPlayer player = MC.player;
		return !player.onGround() && !player.isPassenger()
			&& !player.isFallFlying() && !player.isInWater()
			&& !player.isInLava() && !player.isUsingItem() && MC.screen == null
			&& (player.getFoodData().getFoodLevel() >= LEAST_FOOD
				|| player.hasInfiniteMaterials())
			&& findSpear() != -1 && findQuickItem() != -1;
	}
	
	/** The hotbar slot of the spear with the most Lunge; -1 = none. */
	private static int findSpear()
	{
		int best = -1;
		for(int slot = 0; slot < 9; slot++)
		{
			ItemStack stack = MC.player.getInventory().getItem(slot);
			if(stack.is(ItemTags.SPEARS) && getLunge(stack) > (best == -1 ? 0
				: getLunge(MC.player.getInventory().getItem(best))))
				best = slot;
		}
		return best;
	}
	
	/** Blocks per tick a dash adds, looking level; 0 without a spear. */
	public static double getPush()
	{
		int slot = findSpear();
		return slot == -1 ? 0
			: PUSH * getLunge(MC.player.getInventory().getItem(slot));
	}
	
	private static int getLunge(ItemStack stack)
	{
		ItemEnchantments enchantments = stack.get(DataComponents.ENCHANTMENTS);
		if(enchantments != null)
			for(Holder<Enchantment> enchantment : enchantments.keySet())
				if(enchantment.is(Enchantments.LUNGE))
					return enchantments.getLevel(enchantment);
		return 0;
	}
	
	/** Wind charges first (they're next anyway), else the first that does. */
	private static int findQuickItem()
	{
		int found = -1;
		for(int slot = 0; slot < 9; slot++)
		{
			ItemStack stack = MC.player.getInventory().getItem(slot);
			if(stack.is(Items.WIND_CHARGE))
				return slot;
			if(found == -1 && isQuick(stack))
				found = slot;
		}
		return found;
	}
	
	/** Whether it charges at your bare hand's speed, 5 ticks. */
	private static boolean isQuick(ItemStack stack)
	{
		ItemAttributeModifiers modifiers =
			stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
		return modifiers == null || modifiers.modifiers().stream()
			.noneMatch(entry -> entry.attribute().is(Attributes.ATTACK_SPEED));
	}
	
	// ── The math (DashChainTest) ──
	
	/**
	 * Whether a dash now gets you to a target for a smash: right over it -
	 * not already past it - when you're low enough to hit it, and by then
	 * more than 1.5 blocks into the fall.
	 *
	 * @param distance
	 *            blocks to it, sideways
	 * @param height
	 *            blocks your feet are above its feet
	 * @param speed
	 *            blocks per tick you move toward it (minus its own away)
	 * @param thrust
	 *            blocks per tick your movement keys add every tick
	 * @param fallSpeed
	 *            your vertical speed, negative = down
	 * @param fallen
	 *            your fall distance
	 * @param push
	 *            blocks per tick the dash adds in its direction
	 * @param delay
	 *            ticks until the push arrives (your ping)
	 */
	public static boolean arrives(double distance, double height, double speed,
		double thrust, double fallSpeed, double fallen, double push,
		double gravity, int delay)
	{
		for(int tick = 0; height > -1 && tick < 100; tick++)
		{
			if(Math.abs(distance) <= IN_REACH && height <= 3 && fallen > 1.5)
				return true;
			if(tick == delay)
				speed += push;
			// LivingEntity.travelInAir: keys, move, then gravity and drag
			speed += thrust;
			distance -= speed;
			speed *= 0.91;
			height += fallSpeed;
			fallen = fallSpeed < 0 ? fallen - fallSpeed : 0;
			fallSpeed = (fallSpeed - gravity) * 0.98;
		}
		return false;
	}
}
