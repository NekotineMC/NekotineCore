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
	 * liquids, fence gates, hazards.
	 */
	BLOCKED,

	/**
	 * The body passes through, only through its free faces (an open trapdoor, a
	 * ladder, an iron door); not a floor.
	 */
	EDGE,

	/**
	 * A fence or a wall: not passable, not a floor; only a post move enters it.
	 */
	POST;

	/** @return whether the body passes this block only through some faces. */
	boolean faced() {
		return this == DOOR || this == EDGE;
	}

	/** @return whether the body's feet or head may be in this block. */
	boolean passable() {
		return this == OPEN || this == DOOR || this == EDGE;
	}
}
