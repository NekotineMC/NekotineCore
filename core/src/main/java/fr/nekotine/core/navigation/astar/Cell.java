package fr.nekotine.core.navigation.astar;

/** What one block is to a player-sized body, as the search sees it. */
enum Cell {

	/** A floor to stand on; blocks the body. */
	SOLID,

	/** The body passes through; not a floor (air, grass, a sign...). */
	OPEN,

	/**
	 * A wooden door, open or closed: the body passes through, only through its free
	 * faces; not a floor.
	 */
	DOOR,

	/**
	 * Neither a floor nor passable: outside the snapshot or in an unloaded chunk,
	 * lava, fence gates, hazards.
	 */
	BLOCKED,

	/**
	 * The body passes through, only through its free faces (an open trapdoor, a
	 * ladder, an iron door); no {@link #floor()} of its own, though
	 * {@link AStarSearch} counts the top edge of a plate one body stands beside (an
	 * open trapdoor leaf, an iron door: not a climbable rung) as a floor to it.
	 */
	EDGE,

	/**
	 * A fence or a wall: not passable, not a floor; only a post move enters it.
	 */
	POST,

	/**
	 * A scaffolding block a body hangs in: passable, and a floor to the cell above
	 * its top. Vanilla's {@code bottom=false}, a block that stands on something:
	 * one held up sideways over air is {@code bottom=true}, a full floor.
	 */
	SCAFFOLD,

	/**
	 * Water or a water plant (seagrass, tall seagrass, kelp, kelp plant): neither a
	 * floor nor passable, but a column a jump's arc may pass over, since a body
	 * flies through it and lands on the far side (never into it). Kept last:
	 * {@link AStarSearch} packs a cell into 3 bits, which holds eight values, this
	 * the eighth.
	 */
	LIQUID;

	/** @return whether the body passes this block only through some faces. */
	boolean faced() {
		return this == DOOR || this == EDGE;
	}

	/** @return whether the body's feet or head may be in this block. */
	boolean passable() {
		return this == OPEN || this == DOOR || this == EDGE || this == SCAFFOLD;
	}

	/** @return whether the body stands on this block: a floor to the cell above. */
	boolean floor() {
		return this == SOLID || this == SCAFFOLD;
	}
}
