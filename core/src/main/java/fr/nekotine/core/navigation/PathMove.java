package fr.nekotine.core.navigation;

/**
 * How a body reaches a point of a path from the point before it: a per-point
 * hint of a {@link HintedPathResult}.
 */
public enum PathMove {

	/** The first point: where the body starts. */
	START,

	/** A walk on the same level, straight or diagonal. */
	WALK,

	/** A walk one block up, straight or diagonal: the body jumps. */
	STEP_UP,

	/**
	 * A walk off an edge, straight or diagonal, landing up to 3 blocks lower.
	 */
	DROP,

	/** A walk into a wooden door, which the body may have to open. */
	DOOR,

	/**
	 * A jump straight along an axis over 1 to 3 gap columns with no floor, landing
	 * on the same level, one level up or up to 3 blocks lower. The point before is
	 * the take-off; a gap of more than 1 block needs sprint.
	 */
	GAP_JUMP,

	/**
	 * A straight walk on one level, within the body's step height (no jump), into
	 * or inside a block only a sneaking body fits under: the body sneaks there.
	 */
	SNEAK
}
