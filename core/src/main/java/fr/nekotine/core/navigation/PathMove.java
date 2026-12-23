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

	/**
	 * A walk one block up, straight or diagonal: the body jumps. Out of water it is
	 * the walker's dip-and-rise onto the bank, straight only and up to two blocks
	 * (Story 7.17's package S2b).
	 */
	STEP_UP,

	/**
	 * A walk off an edge, straight or diagonal, landing up to 3 blocks lower, 16
	 * where the world does no fall damage (Story 7.19). A straight one lands on
	 * water too, the surface of a pool under its bank (Story 7.17's package S2b).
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
	SNEAK,

	/**
	 * Up or down a ladder or vine column, or into one from beside, from below or
	 * above it, or diagonally into the foot of one hung over a shaft. A column ends
	 * on a climb too: onto its top floor, onto a floor standing higher than the
	 * climb leaves the body at the top (the body has to jump there), or onto the
	 * floor under its last rung (the body slides off that rung, as under a ladder
	 * hung above the floor). One level up out of a scaffolding block, or down into
	 * the one under a body's feet, is a climb too: the body holds jump, or sneak,
	 * alone; a scaffolding column is otherwise entered and left by walking, its
	 * cells stand on one another like floors.
	 */
	CLIMB,

	/**
	 * A parkour jump: a leap a {@link #GAP_JUMP} does not model, which the search
	 * offers only at the paces and geometries its measured reach clears (Story
	 * 7.16). Four shapes: a landing off both axes, over a diagonal gap the body
	 * sweeps clear; a neo, whose straight line a wall blocks while one of its side
	 * columns is clear, so the body turns past the wall; a take-off out of a
	 * climbable cell, the run-up it keeps in the column carrying the jump; and a
	 * head-hitter, a ceiling over the take-off or a swept column capping the jump's
	 * apex, so only a landing that capped apex clears is offered. Like a gap jump
	 * the point before is the take-off, every column the body sweeps is clear up to
	 * the apex, and the landing is a standable floor at the take-off's level, one
	 * above it, or up to 3 blocks lower. Unlike one, the take-off may be a
	 * climbable cell and the arc may pass under a low ceiling. A hop needs sprint
	 * only when the pace's measured reach does not carry the body to its landing.
	 */
	PARKOUR,

	/**
	 * A swim or a wade along the water's surface (Story 7.17's package S2a): a move
	 * on one level whose feet cell is water and whose head cell is the air above
	 * it, so the body floats with its feet in the top water block. Straight or
	 * diagonal between two such cells, or into one from a floor standing at the
	 * water's own level; a move back out of the water onto such a floor is a
	 * {@link #WALK}, onto a bank standing higher a dip-and-rise {@link #STEP_UP},
	 * and a body walks down into a pool off the bank over it (package S2b, the
	 * {@link #DROP} of its own fall). Water deep under its feet is swum, water one
	 * block deep over its own floor is waded, and the two run at the speeds {@code
	 * SwimReach} measured. Nothing drives keys differently on this hint yet: the
	 * walker walks an unrecognised one, so it is the search's knowledge of the
	 * move's cost, not a manoeuvre.
	 */
	SWIM
}
