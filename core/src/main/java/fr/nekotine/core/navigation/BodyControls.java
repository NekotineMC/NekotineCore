package fr.nekotine.core.navigation;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.EquipmentSlot;

/**
 * The controls of a {@link Body}, in three groups:
 * <ul>
 * <li>movement: {@link #setMovement};</li>
 * <li>aim: {@link #setLook};</li>
 * <li>hands: {@link #setSlot}, {@link #useItem}, {@link #useItemOn},
 * {@link #leftClick}, {@link #startBreaking}, {@link #attack},
 * {@link #interact}, {@link #swapHands}.</li>
 * </ul>
 *
 * <p>
 * Movement keys, look and slot persist until changed; hand actions other than
 * {@link #setSlot} are one-shots. Through {@link Body#controls}, a write never
 * fails for a priority reason: it may only be dropped by a higher
 * {@link ControlPriority} writing the same group in the same tick.
 *
 * <p>
 * Main thread only: off it, every write throws {@link IllegalStateException}.
 * Arguments are checked when called, before any priority applies.
 */
public interface BodyControls {

	/**
	 * Holds the movement keys of {@code keys} and releases every other one.
	 * Movement group.
	 */
	void setMovement(MovementKeys keys);

	/**
	 * Sets where the body looks, in degrees (Minecraft convention). Aim group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code yaw} or {@code pitch} is not finite
	 */
	void setLook(float yaw, float pitch);

	/**
	 * Selects a hotbar slot. Hands group.
	 *
	 * @param slot
	 *            the hotbar slot, 0 to 8
	 * @throws IllegalArgumentException
	 *             if {@code slot} is not in 0-8
	 */
	void setSlot(int slot);

	/**
	 * Right-clicks with the item in {@code hand}, at the look. One-shot, hands
	 * group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code hand} is not {@link EquipmentSlot#HAND} or
	 *             {@link EquipmentSlot#OFF_HAND}
	 */
	void useItem(EquipmentSlot hand);

	/**
	 * Right-clicks {@code face} of {@code block} with the item in {@code hand}.
	 * One-shot, hands group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code hand} is another slot than {@link EquipmentSlot#HAND}
	 *             or {@link EquipmentSlot#OFF_HAND}, {@code face} is not one of the
	 *             six cube faces or {@code block} is in another world than the body
	 */
	void useItemOn(Block block, BlockFace face, EquipmentSlot hand);

	/** Swings the main hand at nothing in particular. One-shot, hands group. */
	void leftClick();

	/**
	 * Starts breaking {@code face} of {@code block}. One-shot, hands group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code face} is not one of the six cube faces or {@code block}
	 *             is in another world than the body
	 */
	void startBreaking(Block block, BlockFace face);

	/**
	 * Attacks {@code target}. One-shot, hands group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code target} is in another world than the body
	 */
	void attack(Entity target);

	/**
	 * Right-clicks {@code target} with the item in {@code hand}. One-shot, hands
	 * group.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code hand} is another slot than {@link EquipmentSlot#HAND}
	 *             or {@link EquipmentSlot#OFF_HAND}, or {@code target} is in
	 *             another world than the body
	 */
	void interact(Entity target, EquipmentSlot hand);

	/** Swaps the items of the main and off hands. One-shot, hands group. */
	void swapHands();
}
