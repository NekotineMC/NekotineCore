package fr.nekotine.core.navigation.astar;

import org.bukkit.block.data.BlockData;

/**
 * What one block is to a player-sized body, as {@link AStarPathFinder} reads
 * it: the same model for other navigation code (the
 * {@link fr.nekotine.core.navigation.PathWalker} checks its straight lines with
 * it), so both agree on what a floor is. Thread-safe.
 */
public final class BlockModel {

	/** What a block is to the body. */
	public enum Kind {

		/** A floor to stand on; blocks the body. */
		FLOOR,

		/** The body passes through; not a floor (air, grass, a sign...). */
		OPEN,

		/** A wooden door, open or closed: the body passes through; not a floor. */
		DOOR,

		/**
		 * Neither a floor nor passable: no data (outside the world or an unloaded
		 * chunk), liquids, fences, walls, hazards.
		 */
		BLOCKED
	}

	private BlockModel() {
	}

	/**
	 * @param data
	 *            the block, or {@code null} when it is not known
	 * @return what the block is to the body, before any
	 *         {@link fr.nekotine.core.navigation.PathRule#passage} override
	 */
	public static Kind kind(BlockData data) {
		return switch (SnapshotView.classify(data)) {
			case SOLID -> Kind.FLOOR;
			case OPEN -> Kind.OPEN;
			case DOOR -> Kind.DOOR;
			case BLOCKED -> Kind.BLOCKED;
		};
	}
}
