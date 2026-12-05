package fr.nekotine.core.navigation;

/**
 * How fast a {@link PathWalker} moves its body, chosen by its caller (also
 * through {@link fr.nekotine.core.combat.MeleeController#setPace}). A fastest
 * pace, where the walker picks the fastest movement the body can make, comes
 * later in this same enum, so callers keep passing a {@code Pace}.
 */
public enum Pace {

	/** Walks: forward held, sprint released. */
	WALK,

	/**
	 * Sprints: forward and sprint held on each tick the walker drives forward. The
	 * server decides whether the body really sprints (a hungry player cannot).
	 */
	SPRINT
}
