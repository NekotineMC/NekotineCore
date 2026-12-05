package fr.nekotine.core.navigation;

/**
 * How fast a {@link PathWalker} moves its body, chosen by its caller (also
 * through {@link fr.nekotine.core.combat.MeleeController#setPace}). More
 * constants may be added.
 */
public enum Pace {

	/** Walks: forward held, sprint released. */
	WALK,

	/**
	 * Sprints: forward and sprint held on each tick the walker drives forward. The
	 * walker only holds the key: a bot sends START_SPRINTING on each press,
	 * whatever its food, and no fallback for a hungry body is modelled.
	 */
	SPRINT
}
