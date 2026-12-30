package fr.nekotine.core.navigation.physics;

import fr.nekotine.core.navigation.BlockView;
import java.util.Collection;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.MossyCarpet;
import org.bukkit.block.data.type.Scaffolding;
import org.bukkit.util.BoundingBox;

/**
 * What one block is to a player-sized body, as {@code AStarPathFinder} reads
 * it: the same model for other navigation code (the
 * {@link fr.nekotine.core.navigation.PathWalker} checks its straight lines with
 * it), so both agree on what a floor is. Thread-safe.
 *
 * <h2>Shapes</h2>
 *
 * <p>
 * Tags and materials come first: wooden doors are {@link Kind#DOOR}s; water and
 * the water plants (seagrass, tall seagrass, kelp, kelp plant) are
 * {@link Kind#LIQUID}; fence gates, lava, bubble columns and the hazards (fire,
 * campfires, magma, cactus, cobweb, powder snow, berry bushes, wither roses,
 * dripstone, sulfur spikes) are {@link Kind#BLOCKED}; fences, walls, glass
 * panes, bars (iron or copper), end rods, lightning rods and chains are
 * {@link Kind#POST}s, thin posts that a body passes beside (see
 * {@link #postGap}) through their collision {@link Footprint}; carpets are
 * {@link Kind#OPEN}, which holds over a floor only:
 * {@link #read(BlockView, Function, int, int, int)} reads what lies under them.
 * A waterlogged post blocks. The blocks whose collision shape depends on their
 * position are classified by material too (moving pistons and bamboo block,
 * firefly bushes are open, scaffolding: a block that stands on something,
 * vanilla's {@code bottom=false}, is a {@link Kind#SCAFFOLD} block the body
 * hangs in and stands on, one held up sideways over air ({@code bottom=true}) a
 * full floor). Every other block is read from its collision shape, the boxes of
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

	/**
	 * Half the body's width, in blocks: its box spans this much on either side of
	 * its centre.
	 */
	public static final double BODY_HALF_WIDTH = 0.3;

	/**
	 * How far the body's box must still overlap its floor when passing a post, in
	 * blocks.
	 */
	public static final double FLOOR_OVERLAP = 0.05;

	/** The narrowest gap between posts a body fits through, in blocks. */
	public static final double POST_SLACK = 0.1;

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
		 * ladder, an iron door); no floor of its own, though the top edge of a plate a
		 * body stands beside holds one (see {@code AStarSearch}).
		 */
		EDGE,

		/**
		 * Neither a floor nor passable: no data (outside the world or an unloaded
		 * chunk), lava and the liquids a body cannot fly over, fence gates, hazards.
		 */
		BLOCKED,

		/**
		 * A fence, a wall, a glass pane, iron or copper bars, an end rod, a lightning
		 * rod or a chain: a thin post, neither a floor nor passable; the body passes it
		 * beside, never through it or on top of it.
		 */
		POST,

		/**
		 * A scaffolding block that stands on something (vanilla's
		 * {@code bottom=false}): the body passes through it, and its top is a floor to
		 * the cell above, which it holds at 1.0.
		 */
		SCAFFOLD,

		/**
		 * Water and the water plants (seagrass, tall seagrass, kelp, kelp plant):
		 * neither a floor nor passable, but a column a jump may pass over, since a body
		 * flies through it and lands on the far side; a bot never lands in it. Lava, a
		 * bubble column and the other hazards stay {@link #BLOCKED}: a body does not
		 * survive the crossing. Kept last: {@code Cell} and {@code AStarSearch}'s
		 * packed cell hold eight values, the grid reads eight kinds.
		 */
		LIQUID
	}

	/**
	 * The area a block's collision boxes cover on the horizontal plane, in block
	 * coordinates, see {@link #footprint(Collection)}.
	 *
	 * @param minX
	 *            the lowest x its boxes reach
	 * @param maxX
	 *            the highest x its boxes reach
	 * @param minZ
	 *            the lowest z its boxes reach
	 * @param maxZ
	 *            the highest z its boxes reach
	 */
	public record Footprint(double minX, double maxX, double minZ, double maxZ) {

		/** A block whose boxes cover all of it: most solid blocks. */
		public static final Footprint FULL = new Footprint(0, 1, 0, 1);
	}

	/**
	 * What a block is to the body.
	 *
	 * @param kind
	 *            what it is
	 * @param low
	 *            for a {@link Kind#FLOOR} or a {@link Kind#SCAFFOLD}, the lowest
	 *            top under the body's footprint, in blocks above the block's
	 *            bottom; 1 otherwise
	 * @param high
	 *            for a {@link Kind#FLOOR} or a {@link Kind#SCAFFOLD}, the highest
	 *            top of its boxes; 1 otherwise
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

		/**
		 * A scaffolding block with another one under it ({@code bottom=false}) a body
		 * hangs in, a floor to the cell above.
		 */
		public static final Reading SCAFFOLD = new Reading(Kind.SCAFFOLD, 1, 1, 0);

		/** A blocked block. */
		public static final Reading BLOCKED = new Reading(Kind.BLOCKED, 1, 1, 0);

		/**
		 * Water or a water plant: a column a jump passes over, never a place to stand.
		 */
		public static final Reading LIQUID = new Reading(Kind.LIQUID, 1, 1, 0);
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
		var waterlogged = data instanceof Waterlogged logged && logged.isWaterlogged();
		// The material and its own state answer water, the water plants, the hazards,
		// the open blocks and scaffolding, so read asks them before it touches a tag
		// or a collision shape: nothing here needs a running server.
		var reading = classifyMaterial(material, waterlogged,
				data instanceof Scaffolding scaffolding && !scaffolding.isBottom());
		if (reading != null) {
			return reading;
		}
		if (Tag.WOODEN_DOORS.isTagged(material)) {
			var open = data.clone();
			if (open instanceof Openable openable) {
				openable.setOpen(true);
			}
			var shape = ofShape(open.getCollisionShape(new Location(world, 0, 0, 0)).getBoundingBoxes());
			return new Reading(Kind.DOOR, 1, 1, shape.kind() == Kind.EDGE ? shape.faces() : 0);
		}
		reading = classifyTags(waterlogged, Tag.FENCE_GATES.isTagged(material), isPost(material),
				Tag.WOOL_CARPETS.isTagged(material));
		if (reading != null) {
			return reading;
		}
		// Nothing but the block's own collision shape decides it.
		return classifyShape(ofShape(data.getCollisionShape(new Location(world, 0, 0, 0)).getBoundingBoxes()),
				waterlogged);
	}

	/**
	 * What the block at a position is to the body, with a carpet read with the
	 * block under it: open over a floor only, where a body on that floor is lifted
	 * onto it by its step height. On a scaffolding block or an open trapdoor, which
	 * hold a body, the two are one {@link Reading#FULL_FLOOR}, that very constant;
	 * on anything else the carpet blocks.
	 *
	 * @param read
	 *            reads one block by itself, as {@link #read(BlockData, World)}; it
	 *            gets {@code null} where the view has no data
	 */
	public static Reading read(BlockView view, Function<BlockData, Reading> read, int x, int y, int z) {
		var data = view.getBlockData(x, y, z);
		var reading = read.apply(data);
		if (isCarpet(data)) {
			var under = view.getBlockData(x, y - 1, z);
			var kind = read.apply(under).kind();
			return kind == Kind.FLOOR || kind == Kind.SCAFFOLD
					|| kind == Kind.EDGE && !Tag.CLIMBABLE.isTagged(under.getMaterial()) ? reading : Reading.BLOCKED;
		}
		boolean holds = reading.kind() == Kind.SCAFFOLD
				|| reading.kind() == Kind.EDGE && !Tag.CLIMBABLE.isTagged(data.getMaterial());
		return holds && isCarpet(view.getBlockData(x, y + 1, z)) ? Reading.FULL_FLOOR : reading;
	}

	private static boolean isCarpet(BlockData data) {
		if (data instanceof MossyCarpet moss) {
			// What grows up the walls beside it is not solid.
			return moss.isBottom();
		}
		return data != null
				&& (Tag.WOOL_CARPETS.isTagged(data.getMaterial()) || data.getMaterial() == Material.MOSS_CARPET);
	}

	/**
	 * The reading {@link #read} takes from a block's material and own state, before
	 * it touches a Bukkit tag or a collision shape: what no running server is
	 * needed to know, so a plain unit test covers it.
	 *
	 * @param material
	 *            the block's material
	 * @param waterlogged
	 *            whether the block holds water (never a material that cannot)
	 * @param scaffoldHanging
	 *            for scaffolding, whether it stands on something (vanilla's
	 *            {@code bottom=false}); see {@link #scaffold}
	 * @return what the block is to the body, or {@code null} when a tag or the
	 *         collision shape decides it
	 */
	static Reading classifyMaterial(Material material, boolean waterlogged, boolean scaffoldHanging) {
		switch (material) {
			case WATER, SEAGRASS, TALL_SEAGRASS, KELP, KELP_PLANT :
				return Reading.LIQUID;
			case LAVA, BUBBLE_COLUMN, FIRE, SOUL_FIRE, CAMPFIRE, SOUL_CAMPFIRE, MAGMA_BLOCK, CACTUS, COBWEB,
					POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE, POINTED_DRIPSTONE, SULFUR_SPIKE, MOVING_PISTON, BAMBOO :
				return Reading.BLOCKED;
			case MOSS_CARPET, PALE_MOSS_CARPET, FIREFLY_BUSH :
				return Reading.OPEN;
			case SCAFFOLDING :
				return scaffold(scaffoldHanging, waterlogged);
			default :
				return null;
		}
	}

	/**
	 * The reading {@link #read} takes from the tags a block is in and whether it
	 * holds water, once {@link #classifyMaterial} has declined. The tag facts are
	 * passed in because {@code org.bukkit.Tag} cannot initialise without a running
	 * server, so this is the seam a plain unit test covers.
	 *
	 * @param waterlogged
	 *            whether the block holds water
	 * @param fenceGate
	 *            whether {@code Tag.FENCE_GATES} tags it
	 * @param post
	 *            whether it is a post (a tagged family or a thin one, see
	 *            {@link #isPost})
	 * @param carpet
	 *            whether {@code Tag.WOOL_CARPETS} tags it
	 * @return what the block is to the body, or {@code null} when its collision
	 *         shape decides it
	 */
	static Reading classifyTags(boolean waterlogged, boolean fenceGate, boolean post, boolean carpet) {
		if (fenceGate) {
			return Reading.BLOCKED;
		}
		if (post) {
			return waterlogged ? Reading.BLOCKED : new Reading(Kind.POST, 1, 1, 0);
		}
		if (carpet) {
			return Reading.OPEN;
		}
		return null;
	}

	/**
	 * The reading {@link #read} takes from a block's own collision shape, applying
	 * the rule that a waterlogged block which is not a floor blocks.
	 *
	 * @param shape
	 *            the block's collision shape as {@link #ofShape} reads it
	 * @param waterlogged
	 *            whether the block holds water
	 * @return what the block is to the body
	 */
	static Reading classifyShape(Reading shape, boolean waterlogged) {
		return shape.kind() != Kind.FLOOR && waterlogged ? Reading.BLOCKED : shape;
	}

	/**
	 * @param material
	 *            the block's material
	 * @return whether it is a thin post Bukkit holds no tag for: a glass pane
	 *         (plain or stained) or an end rod (in every facing: its footprint
	 *         decides how it is passed). The tagged posts (fences, walls, bars in
	 *         every oxidation stage, chains and lightning rods) are caught by their
	 *         tags in {@link #read}
	 */
	private static boolean thinPost(Material material) {
		return material.name().endsWith("GLASS_PANE") || material == Material.END_ROD;
	}

	/**
	 * @param material
	 *            the block's material
	 * @return whether it is a post: one of the tagged families (fences, walls, bars
	 *         in every oxidation stage, chains and lightning rods) or a thin post
	 *         Bukkit holds no tag for (see {@link #thinPost}). The tags need a
	 *         running server, so {@link #read} answers this and hands the fact to
	 *         {@link #classifyTags}
	 */
	private static boolean isPost(Material material) {
		return Tag.FENCES.isTagged(material) || Tag.WALLS.isTagged(material) || Tag.BARS.isTagged(material)
				|| Tag.CHAINS.isTagged(material) || Tag.LIGHTNING_RODS.isTagged(material) || thinPost(material);
	}

	/**
	 * The reading of a scaffolding block, which no collision shape tells. Vanilla's
	 * {@code bottom} is whether the block stands on nothing: a block with no
	 * scaffolding under it, held up sideways over air, is {@code bottom=true}, and
	 * a column standing on the ground is {@code bottom=false} all the way up. So
	 * the {@code bottom=true} block is read as a full floor, never one to hang in,
	 * and a {@code bottom=false} one is a {@link Kind#SCAFFOLD} block a body passes
	 * through and stands on, full of water it blocks like any other passable block.
	 *
	 * @param hanging
	 *            whether the block stands on something (vanilla's {@code
	 *            bottom=false}): a {@code bottom=true} block, or one no state
	 *            tells, is read as a full floor
	 * @param waterlogged
	 *            whether it holds water
	 * @return what it is to the body
	 */
	private static Reading scaffold(boolean hanging, boolean waterlogged) {
		return hanging ? (waterlogged ? Reading.BLOCKED : Reading.SCAFFOLD) : Reading.FULL_FLOOR;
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

	/**
	 * @param boxes
	 *            a block's collision boxes, in block coordinates
	 * @return the area they cover on the horizontal plane, clamped to the block, or
	 *         {@code null} when none of them is a real box (the same ones
	 *         {@link #ofShape} skips)
	 */
	public static Footprint footprint(Collection<BoundingBox> boxes) {
		double minX = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY;
		double maxZ = Double.NEGATIVE_INFINITY;
		boolean any = false;
		for (var box : boxes) {
			if (box.getMaxY() - box.getMinY() <= EPSILON || box.getMaxX() - box.getMinX() <= EPSILON
					|| box.getMaxZ() - box.getMinZ() <= EPSILON) {
				continue;
			}
			any = true;
			minX = Math.min(minX, box.getMinX());
			maxX = Math.max(maxX, box.getMaxX());
			minZ = Math.min(minZ, box.getMinZ());
			maxZ = Math.max(maxZ, box.getMaxZ());
		}
		return any
				? new Footprint(Math.clamp(minX, 0, 1), Math.clamp(maxX, 0, 1), Math.clamp(minZ, 0, 1),
						Math.clamp(maxZ, 0, 1))
				: null;
	}

	/**
	 * @param data
	 *            the block, or {@code null} when it is not known
	 * @param world
	 *            the world the block is in, for its collision shape
	 * @return the area of its collision boxes on the horizontal plane, or
	 *         {@code null} when there is no data or no box
	 */
	public static Footprint footprint(BlockData data, World world) {
		return data == null ? null : footprint(data.getCollisionShape(new Location(world, 0, 0, 0)).getBoundingBoxes());
	}

	/**
	 * The faces a body in a climbable block can press into to climb it: it climbs
	 * while it holds forward toward one of them, and stands on nothing else.
	 * Scaffolding presses none (a body there only descends while sneaking, see
	 * {@code CellGrid.climbable}), and a vine hanging with no horizontal face has
	 * none to press.
	 *
	 * @param data
	 *            the block, or {@code null} when it is not known
	 * @param world
	 *            the world the block is in, for a ladder's shape
	 * @return the {@link #NORTH}, {@link #EAST}, {@link #SOUTH} and {@link #WEST}
	 *         bits a body in that block presses into; 0 when it is not climbable or
	 *         nothing there can be pressed
	 */
	public static int climbFaces(BlockData data, World world) {
		if (data == null) {
			return 0;
		}
		var material = data.getMaterial();
		if (material == Material.SCAFFOLDING || !Tag.CLIMBABLE.isTagged(material)) {
			return 0;
		}
		if (material == Material.LADDER) {
			// The leaf: the one face its own box meets, the face of the wall it is
			// mounted against.
			return read(data, world).faces();
		}
		if (data instanceof MultipleFacing facing) {
			int faces = 0;
			if (facing.hasFace(BlockFace.NORTH)) {
				faces |= NORTH;
			}
			if (facing.hasFace(BlockFace.EAST)) {
				faces |= EAST;
			}
			if (facing.hasFace(BlockFace.SOUTH)) {
				faces |= SOUTH;
			}
			if (facing.hasFace(BlockFace.WEST)) {
				faces |= WEST;
			}
			return faces;
		}
		return 0;
	}

	/** {@link #postGap} for a normal player's width. */
	public static double[] postGap(Footprint feet, Footprint head, Footprint floor, boolean alongX, int side) {
		return postGap(feet, head, floor, alongX, side, BODY_HALF_WIDTH);
	}

	/**
	 * Where the centre of a body passing a post cell may stand on the axis across
	 * the move: clear of the posts, still overlapping the floor, see the class
	 * Javadoc.
	 *
	 * @param feet
	 *            the feet block's footprint when it is a {@link Kind#POST}, else
	 *            {@code null}
	 * @param head
	 *            the head block's footprint when it is a {@link Kind#POST}, else
	 *            {@code null}
	 * @param floor
	 *            the floor block's footprint
	 * @param alongX
	 *            whether the body moves along x: the axis across the move is then
	 *            z, else it is x
	 * @param side
	 *            {@code +1} to pass the posts toward the high end of that axis,
	 *            {@code -1} toward its low end
	 * @param halfWidth
	 *            half the body's width, in blocks
	 * @return the {@code {lo, hi}} the body's centre may span on that axis, in the
	 *         block's coordinates, or {@code null} when they leave less than
	 *         {@link #POST_SLACK} of gap
	 */
	public static double[] postGap(Footprint feet, Footprint head, Footprint floor, boolean alongX, int side,
			double halfWidth) {
		double lo = (alongX ? floor.minZ() : floor.minX()) - halfWidth + FLOOR_OVERLAP;
		double hi = (alongX ? floor.maxZ() : floor.maxX()) + halfWidth - FLOOR_OVERLAP;
		for (var post : new Footprint[]{feet, head}) {
			if (post == null) {
				continue;
			}
			if (side > 0) {
				lo = Math.max(lo, (alongX ? post.maxZ() : post.maxX()) + halfWidth);
			} else {
				hi = Math.min(hi, (alongX ? post.minZ() : post.minX()) - halfWidth);
			}
		}
		return hi - lo < POST_SLACK ? null : new double[]{lo, hi};
	}
}
