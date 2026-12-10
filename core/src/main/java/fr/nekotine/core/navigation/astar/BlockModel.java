package fr.nekotine.core.navigation.astar;

import java.util.Collection;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;

/**
 * What one block is to a player-sized body, as {@link AStarPathFinder} reads
 * it: the same model for other navigation code (the
 * {@link fr.nekotine.core.navigation.PathWalker} checks its straight lines with
 * it), so both agree on what a floor is. Thread-safe.
 *
 * <h2>Shapes</h2>
 *
 * <p>
 * Tags and materials come first: wooden doors are {@link Kind#DOOR}s; fences,
 * walls and fence gates, liquids and hazards (fire, campfires, magma, cactus,
 * cobweb, powder snow, berry bushes, wither roses, dripstone, sulfur spikes)
 * are {@link Kind#BLOCKED}; carpets are {@link Kind#OPEN}. The blocks whose
 * collision shape depends on their position are classified by material too
 * (moving pistons and bamboo block, scaffolding is a full floor, firefly bushes
 * are open). Every other block is read from its collision shape, the boxes of
 * {@link BlockData#getCollisionShape}, in block coordinates:
 * <ul>
 * <li>no box: {@link Kind#OPEN};</li>
 * <li>a box higher than the block: {@link Kind#BLOCKED};</li>
 * <li>a box meeting the body's centred footprint, {@code (0.2, 0.8)} on x and
 * z: a {@link Kind#FLOOR}, whose {@link Reading#low()} is the lowest top of the
 * boxes meeting the footprint and {@link Reading#high()} the highest top of
 * every box, so a bowl keeps its rims (a slab 0.5 and 0.5, stairs 0.5 and 1, a
 * closed bottom trapdoor 0.1875, a cauldron 0.25 and 1), and whose
 * {@link Reading#bottom()} is the lowest bottom of every box (a top slab 0.5, a
 * closed top trapdoor 0.8125, 0 for most blocks): a floor over a body's head
 * leaves a sneaking body the room under it;</li>
 * <li>boxes only outside the footprint: an {@link Kind#EDGE} cell, whose
 * {@link Reading#faces()} are the faces whose band (from the face to the
 * footprint, the other axis within {@code (0.2, 0.8)}) a box meets: an open
 * trapdoor, a ladder, a door's leaf.</li>
 * </ul>
 * A waterlogged block that is not a floor blocks. A wooden door's faces are
 * those of the same door opened (the walker opens it); an iron door is an
 * {@link Kind#EDGE} cell read from its current shape.
 */
public final class BlockModel {

	/** The north face (toward -z), as a bit of {@link Reading#faces()}. */
	public static final int NORTH = 1;

	/** The east face (toward +x), as a bit of {@link Reading#faces()}. */
	public static final int EAST = 2;

	/** The south face (toward +z), as a bit of {@link Reading#faces()}. */
	public static final int SOUTH = 4;

	/** The west face (toward -x), as a bit of {@link Reading#faces()}. */
	public static final int WEST = 8;

	/**
	 * The highest a jump lifts the body's feet onto a floor, in blocks: a rise
	 * above it is no move.
	 */
	public static final double JUMP_RISE = 1.2;

	/**
	 * The room a sneaking body needs between its floor's high top and the block
	 * above its head, in blocks: a cell with less room is no place for the body.
	 */
	public static final double SNEAK_ROOM = 1.5;

	/** The body's centred footprint on x and z, in block coordinates. */
	private static final double FOOT_MIN = 0.2;

	private static final double FOOT_MAX = 0.8;

	private static final double EPSILON = 1e-6;

	/** What a block is to the body. */
	public enum Kind {

		/** A floor to stand on; blocks the body. */
		FLOOR,

		/** The body passes through; not a floor (air, grass, a sign...). */
		OPEN,

		/** A wooden door, open or closed: the body passes through; not a floor. */
		DOOR,

		/**
		 * The body passes through, but only through its free faces (an open trapdoor, a
		 * ladder, an iron door); not a floor.
		 */
		EDGE,

		/**
		 * Neither a floor nor passable: no data (outside the world or an unloaded
		 * chunk), liquids, fences, walls, hazards.
		 */
		BLOCKED
	}

	/**
	 * What a block is to the body.
	 *
	 * @param kind
	 *            what it is
	 * @param low
	 *            for a {@link Kind#FLOOR}, the lowest top under the body's
	 *            footprint, in blocks above the block's bottom; 1 otherwise
	 * @param high
	 *            for a {@link Kind#FLOOR}, the highest top of its boxes; 1
	 *            otherwise
	 * @param faces
	 *            for an {@link Kind#EDGE} or a {@link Kind#DOOR}, the faces the
	 *            body may not cross ({@link #NORTH}, {@link #EAST}, {@link #SOUTH},
	 *            {@link #WEST} bits); 0 otherwise
	 * @param bottom
	 *            for a {@link Kind#FLOOR}, the lowest bottom of its boxes over the
	 *            whole block, in blocks above the block's bottom: how much room it
	 *            leaves under it; 0 otherwise
	 */
	public record Reading(Kind kind, double low, double high, int faces, double bottom) {

		/** A full block. */
		public static final Reading FULL_FLOOR = new Reading(Kind.FLOOR, 1, 1, 0);

		/** A reading whose {@link #bottom()} is 0. */
		public Reading(Kind kind, double low, double high, int faces) {
			this(kind, low, high, faces, 0);
		}

		/** An open block. */
		public static final Reading OPEN = new Reading(Kind.OPEN, 1, 1, 0);

		/** A blocked block. */
		public static final Reading BLOCKED = new Reading(Kind.BLOCKED, 1, 1, 0);
	}

	private BlockModel() {
	}

	/**
	 * @return the face bit a body moving along ({@code dx}, {@code dz}), one of
	 *         them 0, leaves a block through
	 */
	public static int face(int dx, int dz) {
		if (dx > 0) {
			return EAST;
		}
		if (dx < 0) {
			return WEST;
		}
		return dz > 0 ? SOUTH : NORTH;
	}

	/**
	 * Reads a block, see the class Javadoc. Off the main thread, it only reads the
	 * collision shape of states whose shape does not depend on the world.
	 *
	 * @param data
	 *            the block, or {@code null} when it is not known
	 * @param world
	 *            the world the block is in, for its collision shape
	 * @return what the block is to the body, before any
	 *         {@link fr.nekotine.core.navigation.PathRule#passage} override
	 */
	public static Reading read(BlockData data, World world) {
		if (data == null) {
			return Reading.BLOCKED;
		}
		var material = data.getMaterial();
		if (Tag.WOODEN_DOORS.isTagged(material)) {
			var open = data.clone();
			if (open instanceof Openable openable) {
				openable.setOpen(true);
			}
			var shape = ofShape(open.getCollisionShape(new Location(world, 0, 0, 0)).getBoundingBoxes());
			return new Reading(Kind.DOOR, 1, 1, shape.kind() == Kind.EDGE ? shape.faces() : 0);
		}
		if (Tag.FENCES.isTagged(material) || Tag.WALLS.isTagged(material) || Tag.FENCE_GATES.isTagged(material)) {
			return Reading.BLOCKED;
		}
		switch (material) {
			case WATER, LAVA, BUBBLE_COLUMN, KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS, FIRE, SOUL_FIRE, CAMPFIRE,
					SOUL_CAMPFIRE, MAGMA_BLOCK, CACTUS, COBWEB, POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE,
					POINTED_DRIPSTONE, SULFUR_SPIKE, MOVING_PISTON, BAMBOO :
				return Reading.BLOCKED;
			case MOSS_CARPET, PALE_MOSS_CARPET, FIREFLY_BUSH :
				return Reading.OPEN;
			case SCAFFOLDING :
				return Reading.FULL_FLOOR;
			default :
				break;
		}
		if (Tag.WOOL_CARPETS.isTagged(material)) {
			return Reading.OPEN;
		}
		var reading = ofShape(data.getCollisionShape(new Location(world, 0, 0, 0)).getBoundingBoxes());
		if (reading.kind() != Kind.FLOOR && data instanceof Waterlogged waterlogged && waterlogged.isWaterlogged()) {
			return Reading.BLOCKED;
		}
		return reading;
	}

	/**
	 * Reads a collision shape, see the class Javadoc.
	 *
	 * @param boxes
	 *            the shape's boxes, in block coordinates
	 * @return what a block of that shape is to the body
	 */
	public static Reading ofShape(Collection<BoundingBox> boxes) {
		double low = Double.POSITIVE_INFINITY;
		double top = Double.NEGATIVE_INFINITY;
		double bottom = Double.POSITIVE_INFINITY;
		int faces = 0;
		boolean any = false;
		for (var box : boxes) {
			if (box.getMaxY() - box.getMinY() <= EPSILON || box.getMaxX() - box.getMinX() <= EPSILON
					|| box.getMaxZ() - box.getMinZ() <= EPSILON) {
				continue;
			}
			any = true;
			if (box.getMaxY() > 1 + EPSILON) {
				return Reading.BLOCKED;
			}
			top = Math.max(top, box.getMaxY());
			bottom = Math.min(bottom, box.getMinY());
			boolean alongX = meets(box.getMinX(), box.getMaxX(), FOOT_MIN, FOOT_MAX);
			boolean alongZ = meets(box.getMinZ(), box.getMaxZ(), FOOT_MIN, FOOT_MAX);
			if (alongX && alongZ) {
				low = Math.min(low, box.getMaxY());
				continue;
			}
			if (alongZ) {
				if (box.getMinX() < FOOT_MIN - EPSILON) {
					faces |= WEST;
				}
				if (box.getMaxX() > FOOT_MAX + EPSILON) {
					faces |= EAST;
				}
			}
			if (alongX) {
				if (box.getMinZ() < FOOT_MIN - EPSILON) {
					faces |= NORTH;
				}
				if (box.getMaxZ() > FOOT_MAX + EPSILON) {
					faces |= SOUTH;
				}
			}
		}
		if (!any) {
			return Reading.OPEN;
		}
		if (low != Double.POSITIVE_INFINITY) {
			return new Reading(Kind.FLOOR, Math.max(low, 0), Math.max(top, 0), 0, Math.clamp(bottom, 0, 1));
		}
		return new Reading(Kind.EDGE, 1, 1, faces);
	}

	/** Whether {@code [min, max]} overlaps the open interval {@code (from, to)}. */
	private static boolean meets(double min, double max, double from, double to) {
		return min < to - EPSILON && max > from + EPSILON;
	}
}
