package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.physics.BlockModel;

/**
 * The blocks of a search, classified: what {@link AStarSearch} walks on.
 * Injectable so the search runs without a server.
 */
@FunctionalInterface
interface CellGrid {

	/** @return the cell at that position; {@link Cell#BLOCKED} outside the grid. */
	Cell cell(int x, int y, int z);

	/**
	 * @return for an {@link Cell#EDGE} or a {@link Cell#DOOR}, the faces the body
	 *         may not cross ({@link BlockModel#NORTH}... bits); 0 by default
	 */
	default int faces(int x, int y, int z) {
		return 0;
	}

	/**
	 * @return for a floor ({@link Cell#SOLID} or {@link Cell#SCAFFOLD}), its lowest
	 *         top under the body, in blocks above the block's bottom; 1 by default
	 */
	default double low(int x, int y, int z) {
		return 1;
	}

	/**
	 * @return for a floor ({@link Cell#SOLID} or {@link Cell#SCAFFOLD}), its
	 *         highest top under the body; 1 by default
	 */
	default double high(int x, int y, int z) {
		return 1;
	}

	/**
	 * @return for a {@link Cell#SOLID} block, the lowest bottom of its boxes, in
	 *         blocks above the block's bottom: the room it leaves under it; 0 by
	 *         default
	 */
	default double bottom(int x, int y, int z) {
		return 0;
	}

	/**
	 * @return whether a body whose feet are in this block slides down it, and a
	 *         start or goal there settles to its foot; not scaffolding, which a
	 *         body only descends while sneaking; {@code false} by default
	 */
	default boolean climbable(int x, int y, int z) {
		return false;
	}

	/**
	 * @return for a {@link #climbable} block, the {@link BlockModel#NORTH},
	 *         {@link BlockModel#EAST}, {@link BlockModel#SOUTH} or
	 *         {@link BlockModel#WEST} faces a body in it can press into to climb (a
	 *         ladder's leaf, a vine's attached faces); 0 by default
	 */
	default int climbFaces(int x, int y, int z) {
		return 0;
	}

	/**
	 * @return the area the block's collision boxes cover on the horizontal plane,
	 *         in block coordinates; {@link BlockModel.Footprint#FULL} by default
	 */
	default BlockModel.Footprint footprint(int x, int y, int z) {
		return BlockModel.Footprint.FULL;
	}
}
