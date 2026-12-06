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
	 * walker only holds the key, whatever the body's food: a bot starts sprinting
	 * only when a vanilla client could (enough food, or flight allowed), and walks
	 * with the key held otherwise.
	 */
	SPRINT,

	/**
	 * As fast as the body can: the walker picks, on each tick, the fastest movement
	 * it knows for where the body is (sprint-jumping along straight flat stretches
	 * with headroom, sprinting elsewhere, walking when the body cannot sprint). The
	 * movements it knows may grow; callers need not change.
	 */
	FASTEST
}
