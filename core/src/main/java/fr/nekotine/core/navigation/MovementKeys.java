package fr.nekotine.core.navigation;

/**
 * The movement keys a body holds, always all of them: one that is not named is
 * released. Built from {@link #NONE}, as in
 * {@code MovementKeys.NONE.withHeading(yaw).withForward(true)}.
 *
 * @param heading
 *            the yaw, in degrees (Minecraft convention), the keys move the body
 *            along, independently of where it looks, or {@code null} to follow
 *            the look yaw
 * @param jump
 *            held, the body jumps whenever it can, like a player holding space
 *            (swims up in fluids, climbs ladders)
 */
public record MovementKeys(Float heading, boolean forward, boolean backward, boolean left, boolean right, boolean jump,
		boolean sneak, boolean sprint) {

	/** No key held, the heading following the look. */
	public static final MovementKeys NONE = new MovementKeys(null, false, false, false, false, false, false, false);

	/**
	 * @throws IllegalArgumentException
	 *             if {@code heading} is not finite
	 */
	public MovementKeys {
		if (heading != null && !Float.isFinite(heading)) {
			throw new IllegalArgumentException("heading must be finite: " + heading);
		}
	}

	public MovementKeys withHeading(Float heading) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withForward(boolean forward) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withBackward(boolean backward) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withLeft(boolean left) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withRight(boolean right) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withJump(boolean jump) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withSneak(boolean sneak) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}

	public MovementKeys withSprint(boolean sprint) {
		return new MovementKeys(heading, forward, backward, left, right, jump, sneak, sprint);
	}
}
