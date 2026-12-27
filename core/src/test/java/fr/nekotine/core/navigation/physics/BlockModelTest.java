package fr.nekotine.core.navigation.physics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import java.lang.reflect.Proxy;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

/**
 * Story 7.8: blocks read by their collision shape, from hand-built boxes (the
 * vanilla shapes, in block coordinates), with no server. Story 7.18: the
 * horizontal footprint of those boxes, and the gap left past a post. Story
 * 7.15: scaffolding read by its block states, which no shape tells. Story 7.16
 * (Posts 2): the shapes copper bars, lightning rods and chains keep on the
 * server, from the same boxes. Story 7.17 (package S1): water plants read as
 * water, through the {@link BlockModel#classifyMaterial classify} seam that
 * closes Story 7.16's review T25 — the material, tag and shape decision, with
 * no server.
 */
public class BlockModelTest {

	@Test
	void scaffoldingIsReadByItsBottomAndItsWater() {
		// Story 7.15: a hanging scaffolding block (bottom=false) is the kind a body
		// hangs in, a full-height floor to the cell above; the bottom block of a
		// column, or water in a hanging one, reads as it did before.
		assertEquals(Reading.SCAFFOLD, BlockModel.read(scaffold(false, false), null));
		assertEquals(Reading.FULL_FLOOR, BlockModel.read(scaffold(true, false), null));
		assertEquals(Reading.BLOCKED, BlockModel.read(scaffold(false, true), null));
		assertEquals(0, BlockModel.climbFaces(scaffold(false, false), null), "scaffolding presses into no face");
	}

	@Test
	void waterPlantsReadLiquidAndHazardsBlocked() {
		// Story 7.17 package S1: a body swims through water plants as through water, so
		// seagrass and kelp now read LIQUID, while lava and a bubble column stay
		// hazards.
		// classifyMaterial is the seam (no server), and read reaches the answer through
		// it before it ever touches a tag or a world.
		assertEquals(Reading.LIQUID, BlockModel.classifyMaterial(Material.WATER, false, false));
		assertEquals(Reading.LIQUID, BlockModel.classifyMaterial(Material.SEAGRASS, false, false));
		assertEquals(Reading.LIQUID, BlockModel.classifyMaterial(Material.TALL_SEAGRASS, false, false));
		assertEquals(Reading.LIQUID, BlockModel.classifyMaterial(Material.KELP, false, false));
		assertEquals(Reading.LIQUID, BlockModel.classifyMaterial(Material.KELP_PLANT, false, false));
		assertEquals(Reading.BLOCKED, BlockModel.classifyMaterial(Material.LAVA, false, false));
		assertEquals(Reading.BLOCKED, BlockModel.classifyMaterial(Material.BUBBLE_COLUMN, false, false));
		assertEquals(Reading.OPEN, BlockModel.classifyMaterial(Material.MOSS_CARPET, false, false));
		assertEquals(Reading.OPEN, BlockModel.classifyMaterial(Material.PALE_MOSS_CARPET, false, false));
		assertEquals(Reading.OPEN, BlockModel.classifyMaterial(Material.FIREFLY_BUSH, false, false));
		assertNull(BlockModel.classifyMaterial(Material.STONE, false, false),
				"a plain block is left to a tag or its collision shape");
		// End to end, still with no running server.
		assertEquals(Reading.LIQUID, BlockModel.read(state(Material.WATER), null));
		assertEquals(Reading.LIQUID, BlockModel.read(state(Material.SEAGRASS), null));
		assertEquals(Reading.LIQUID, BlockModel.read(state(Material.TALL_SEAGRASS), null));
		assertEquals(Reading.LIQUID, BlockModel.read(state(Material.KELP), null));
		assertEquals(Reading.LIQUID, BlockModel.read(state(Material.KELP_PLANT), null));
		assertEquals(Reading.BLOCKED, BlockModel.read(state(Material.LAVA), null));
		assertEquals(Reading.BLOCKED, BlockModel.read(state(Material.BUBBLE_COLUMN), null));
	}

	@Test
	void postsAndCarpetReadFromTheirTags() {
		// The tag branches, through classifyTags (Tag cannot initialise without a
		// server): a dry post stands, a waterlogged post and a fence gate block, a wool
		// carpet is open, and none of it consults a collision shape.
		assertEquals(new Reading(Kind.POST, 1, 1, 0), BlockModel.classifyTags(false, false, true, false),
				"a fence post");
		assertEquals(Reading.BLOCKED, BlockModel.classifyTags(true, false, true, false), "a waterlogged post");
		assertEquals(Reading.BLOCKED, BlockModel.classifyTags(false, true, false, false), "a fence gate");
		assertEquals(Reading.OPEN, BlockModel.classifyTags(false, false, false, true), "a wool carpet");
		assertNull(BlockModel.classifyTags(false, false, false, false), "a plain block needs its own shape");
	}

	@Test
	void aWaterloggedShapeOnlyBlocksANonFloor() {
		// The collision-shape branch: a waterlogged floor stays a floor, a waterlogged
		// non-floor blocks, and a dry shape is the shape's own reading. A north leaf
		// and
		// the open trapdoor pin the EDGE cells they are today.
		assertEquals(new Reading(Kind.FLOOR, 0.5, 0.5, 0),
				BlockModel.classifyShape(BlockModel.ofShape(BOTTOM_SLAB), true), "a waterlogged slab stays a floor");
		assertEquals(Reading.BLOCKED, BlockModel.classifyShape(BlockModel.ofShape(OPEN_TRAPDOOR_WEST), true),
				"a waterlogged open trapdoor blocks");
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.NORTH),
				BlockModel.classifyShape(BlockModel.ofShape(DOOR_NORTH), false), "a north leaf reads an edge");
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.WEST),
				BlockModel.classifyShape(BlockModel.ofShape(OPEN_TRAPDOOR_WEST), false),
				"an open trapdoor reads an edge");
	}

	/**
	 * A scaffolding block state, as the material switch reads it, with no server.
	 */
	private static BlockData scaffold(boolean bottom, boolean waterlogged) {
		return (BlockData) Proxy.newProxyInstance(BlockModelTest.class.getClassLoader(),
				new Class<?>[]{org.bukkit.block.data.type.Scaffolding.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getMaterial" -> Material.SCAFFOLDING;
					case "isBottom" -> bottom;
					case "isWaterlogged" -> waterlogged;
					default -> null;
				});
	}

	/**
	 * A plain block state with no server: it names its material and nothing else,
	 * so {@link BlockModel#read} answers it from the material switch before it ever
	 * touches a tag or a world. It refuses every other call: a regression that
	 * reaches a tag, a {@code clone} or a collision shape fails loudly here.
	 */
	private static BlockData state(Material material) {
		return (BlockData) Proxy.newProxyInstance(BlockModelTest.class.getClassLoader(),
				new Class<?>[]{BlockData.class}, (proxy, method, args) -> {
					if ("getMaterial".equals(method.getName())) {
						return material;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	private static BoundingBox box(double x1, double y1, double z1, double x2, double y2, double z2) {
		return new BoundingBox(x1, y1, z1, x2, y2, z2);
	}

	private static BoundingBox sixteenths(int x1, int y1, int z1, int x2, int y2, int z2) {
		return box(x1 / 16.0, y1 / 16.0, z1 / 16.0, x2 / 16.0, y2 / 16.0, z2 / 16.0);
	}

	public static final List<BoundingBox> FULL = List.of(box(0, 0, 0, 1, 1, 1));

	public static final List<BoundingBox> BOTTOM_SLAB = List.of(box(0, 0, 0, 1, 0.5, 1));

	/** Stairs facing north: the bottom half, and the upper half on the north. */
	static final List<BoundingBox> STAIRS = List.of(box(0, 0, 0, 1, 0.5, 1), box(0, 0.5, 0, 1, 1, 0.5));

	public static final List<BoundingBox> CLOSED_BOTTOM_TRAPDOOR = List.of(sixteenths(0, 0, 0, 16, 3, 16));

	/** An open trapdoor hinged on the block's west face. */
	public static final List<BoundingBox> OPEN_TRAPDOOR_WEST = List.of(sixteenths(0, 0, 0, 3, 16, 16));

	public static final List<BoundingBox> END_ROD = List.of(sixteenths(6, 0, 6, 10, 16, 10));

	public static final List<BoundingBox> CHAIN = List
			.of(sixteenths(6, 0, 6, 10, 16, 10).expand(-0.5 / 16, 0, -0.5 / 16));

	public static final List<BoundingBox> STANDING_LANTERN = List.of(sixteenths(5, 0, 5, 11, 7, 11),
			sixteenths(6, 7, 6, 10, 9, 10));

	public static final List<BoundingBox> PANE_POST = List.of(sixteenths(7, 0, 7, 9, 16, 9));

	/** An unconnected copper bar: the pane post's 2/16 square, full height. */
	static final List<BoundingBox> COPPER_BARS = List.of(sixteenths(7, 0, 7, 9, 16, 9));

	/** A vertical lightning rod: the end rod's 4/16 column, full height. */
	static final List<BoundingBox> LIGHTNING_ROD = List.of(sixteenths(6, 0, 6, 10, 16, 10));

	/** A chain lying along x: full width, its column's band across z and y. */
	static final List<BoundingBox> CHAIN_EAST = List.of(box(0, 6.5 / 16, 6.5 / 16, 1, 9.5 / 16, 9.5 / 16));

	/** A lightning rod facing east: full width, 4/16 across z, centred on y. */
	static final List<BoundingBox> ROD_EAST = List.of(sixteenths(0, 6, 6, 16, 10, 10));

	/** A closed door's leaf, on the block's north face. */
	public static final List<BoundingBox> DOOR_NORTH = List.of(sixteenths(0, 0, 0, 16, 16, 3));

	/** An open door's leaf, on the block's east face. */
	public static final List<BoundingBox> DOOR_EAST = List.of(sixteenths(13, 0, 0, 16, 16, 16));

	/** A cauldron: a bottom 4 pixels high, and 2-pixel rims up to the top. */
	static final List<BoundingBox> CAULDRON = List.of(sixteenths(0, 0, 0, 16, 4, 16), sixteenths(0, 4, 0, 2, 16, 16),
			sixteenths(14, 4, 0, 16, 16, 16), sixteenths(2, 4, 0, 14, 16, 2), sixteenths(2, 4, 14, 14, 16, 16));

	public static final List<BoundingBox> TOP_SLAB = List.of(box(0, 0.5, 0, 1, 1, 1));

	public static final List<BoundingBox> CLOSED_TOP_TRAPDOOR = List.of(sixteenths(0, 13, 0, 16, 16, 16));

	/** A box 0.4 above the block's bottom: 1.4 blocks of room over a full floor. */
	public static final List<BoundingBox> LOW_CEILING = List.of(box(0, 0.4, 0, 1, 1, 1));

	static final List<BoundingBox> FENCE_POST = List.of(sixteenths(6, 0, 6, 10, 24, 10));

	@Test
	void noBoxIsOpen() {
		assertEquals(Reading.OPEN, BlockModel.ofShape(List.of()));
	}

	@Test
	void partialFloorsHaveTheirLowAndHighTops() {
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(FULL));
		assertEquals(new Reading(Kind.FLOOR, 0.5, 0.5, 0), BlockModel.ofShape(BOTTOM_SLAB));
		assertEquals(new Reading(Kind.FLOOR, 0.5, 1, 0), BlockModel.ofShape(STAIRS));
		assertEquals(new Reading(Kind.FLOOR, 0.1875, 0.1875, 0), BlockModel.ofShape(CLOSED_BOTTOM_TRAPDOOR));
	}

	@Test
	void aBowlKeepsItsRimsAsItsHighTop() {
		assertEquals(new Reading(Kind.FLOOR, 0.25, 1, 0), BlockModel.ofShape(CAULDRON));
	}

	@Test
	void thinBlocksUnderTheFootprintAreFloorsTheBodyCannotBeIn() {
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(END_ROD));
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(CHAIN));
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(PANE_POST));
		assertEquals(new Reading(Kind.FLOOR, 7 / 16.0, 9 / 16.0, 0), BlockModel.ofShape(STANDING_LANTERN));
		// Posts 2: read catches these materials as posts before their shape is ever
		// consulted; ofShape alone keeps them the floors the body cannot be in.
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(COPPER_BARS));
		assertEquals(Reading.FULL_FLOOR, BlockModel.ofShape(LIGHTNING_ROD));
		// A band across the block: the top of the chain, or the rod, is its own low
		// floor, room to step onto, still blocking the body's box at the feet.
		assertEquals(new Reading(Kind.FLOOR, 9.5 / 16, 9.5 / 16, 0, 6.5 / 16), BlockModel.ofShape(CHAIN_EAST));
		assertEquals(new Reading(Kind.FLOOR, 10 / 16.0, 10 / 16.0, 0, 6 / 16.0), BlockModel.ofShape(ROD_EAST));
	}

	@Test
	void boxesOnlyAlongFacesMakeAnEdgeCellWithThoseFaces() {
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.WEST), BlockModel.ofShape(OPEN_TRAPDOOR_WEST));
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.NORTH), BlockModel.ofShape(DOOR_NORTH));
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.EAST), BlockModel.ofShape(DOOR_EAST));
		// A corner post meets no face's band.
		assertEquals(new Reading(Kind.EDGE, 1, 1, 0), BlockModel.ofShape(List.of(sixteenths(0, 0, 0, 3, 16, 3))));
		// Two leaves.
		assertEquals(new Reading(Kind.EDGE, 1, 1, BlockModel.SOUTH | BlockModel.WEST),
				BlockModel.ofShape(List.of(sixteenths(0, 0, 0, 3, 16, 16), sixteenths(0, 0, 13, 16, 16, 16))));
	}

	@Test
	void floorsKeepTheLowestBottomOfTheirBoxes() {
		assertEquals(new Reading(Kind.FLOOR, 1, 1, 0, 0.5), BlockModel.ofShape(TOP_SLAB));
		assertEquals(new Reading(Kind.FLOOR, 1, 1, 0, 13 / 16.0), BlockModel.ofShape(CLOSED_TOP_TRAPDOOR));
		assertEquals(0, BlockModel.ofShape(FULL).bottom());
		assertEquals(0, BlockModel.ofShape(BOTTOM_SLAB).bottom());
		assertEquals(0, BlockModel.ofShape(STAIRS).bottom());
		// Over the whole block, not only the footprint: a lantern hanging from a
		// box in a corner.
		assertEquals(0.25,
				BlockModel.ofShape(List.of(box(0, 0.5, 0, 1, 1, 1), box(0, 0.25, 0, 0.1, 0.5, 0.1))).bottom());
		// Degenerate boxes are skipped.
		assertEquals(0.5, BlockModel.ofShape(List.of(box(0, 0, 0, 1, 0, 1), box(0, 0.5, 0, 1, 1, 1))).bottom());
		// Not a floor: 0.
		assertEquals(0, BlockModel.ofShape(OPEN_TRAPDOOR_WEST).bottom());
		assertEquals(0, Reading.OPEN.bottom());
		// The 4-argument reading has bottom 0.
		assertEquals(new Reading(Kind.FLOOR, 1, 1, 0, 0), new Reading(Kind.FLOOR, 1, 1, 0));
		assertEquals(1.5, BlockModel.SNEAK_ROOM);
	}

	@Test
	void aBoxAboveTheBlockBlocks() {
		assertEquals(Reading.BLOCKED, BlockModel.ofShape(FENCE_POST));
	}

	@Test
	void facesAreNamedByTheMoveDirection() {
		assertEquals(BlockModel.NORTH, BlockModel.face(0, -1));
		assertEquals(BlockModel.EAST, BlockModel.face(1, 0));
		assertEquals(BlockModel.SOUTH, BlockModel.face(0, 1));
		assertEquals(BlockModel.WEST, BlockModel.face(-1, 0));
	}

	// Story 7.18: collision footprints and the gap past a post.

	@Test
	void footprintsCoverTheirBoxesOnThePlane() {
		assertEquals(BlockModel.Footprint.FULL, BlockModel.footprint(FULL));
		assertEquals(new BlockModel.Footprint(6 / 16.0, 10 / 16.0, 6 / 16.0, 10 / 16.0),
				BlockModel.footprint(FENCE_POST));
		// The union of the boxes, the lantern's over its neck.
		assertEquals(new BlockModel.Footprint(5 / 16.0, 11 / 16.0, 5 / 16.0, 11 / 16.0),
				BlockModel.footprint(STANDING_LANTERN));
		// Clamped to the block.
		assertEquals(BlockModel.Footprint.FULL, BlockModel.footprint(List.of(box(-1, 0, -1, 2, 1, 2))));
		// Degenerate boxes are skipped, as ofShape does.
		assertEquals(new BlockModel.Footprint(0, 1, 0, 0.5),
				BlockModel.footprint(List.of(box(0, 0, 0, 1, 0, 1), box(0, 0, 0, 1, 1, 0.5))));
		assertNull(BlockModel.footprint(List.of(box(0.5, 0, 0, 0.5, 1, 1))));
		assertNull(BlockModel.footprint(List.of()));
		// Posts 2: the chain's column, and its band lying along x (the z footprint is
		// what decides the orientation of both).
		assertEquals(new BlockModel.Footprint(6.5 / 16, 9.5 / 16, 6.5 / 16, 9.5 / 16), BlockModel.footprint(CHAIN));
		assertEquals(new BlockModel.Footprint(0, 1, 6.5 / 16, 9.5 / 16), BlockModel.footprint(CHAIN_EAST));
		assertEquals(new BlockModel.Footprint(0, 1, 6 / 16.0, 10 / 16.0), BlockModel.footprint(ROD_EAST));
	}

	@Test
	void gapsPassPostsOverTheirFloor() {
		// The Camion's wall: post and arm from the block's z 0 to 12/16.
		var wall = new BlockModel.Footprint(6 / 16.0, 10 / 16.0, 0, 12 / 16.0);
		assertArrayEquals(new double[]{1.05, 1.25}, BlockModel.postGap(wall, wall, BlockModel.Footprint.FULL, true, 1));
		assertNull(BlockModel.postGap(wall, wall, BlockModel.Footprint.FULL, true, -1), "room inside the wall");
		// A fence post: a gap on either side of it.
		var fence = BlockModel.footprint(FENCE_POST);
		assertArrayEquals(new double[]{0.925, 1.25},
				BlockModel.postGap(fence, fence, BlockModel.Footprint.FULL, true, 1));
		assertArrayEquals(new double[]{-0.25, 0.075},
				BlockModel.postGap(fence, fence, BlockModel.Footprint.FULL, true, -1), 1e-9);
		// Only the head is a post: the floor alone bounds the feet's gap.
		assertArrayEquals(new double[]{-0.25, 0.075},
				BlockModel.postGap(null, fence, BlockModel.Footprint.FULL, true, -1), 1e-9);
		// No post at all: the body may lean a quarter-block over either floor edge.
		assertArrayEquals(new double[]{-0.25, 1.25},
				BlockModel.postGap(null, null, BlockModel.Footprint.FULL, true, 1));
		// A full-width post leaves no room on either side.
		assertNull(BlockModel.postGap(BlockModel.Footprint.FULL, null, BlockModel.Footprint.FULL, true, 1));
		assertNull(BlockModel.postGap(null, BlockModel.Footprint.FULL, BlockModel.Footprint.FULL, true, -1));
		// A post leaving less than the slack: no gap.
		assertNull(
				BlockModel.postGap(new BlockModel.Footprint(0, 1, 0, 0.9), null, BlockModel.Footprint.FULL, true, 1));
		// A floor narrower than its block moves both ends of the gap.
		assertArrayEquals(new double[]{-0.05, 1.05},
				BlockModel.postGap(null, null, new BlockModel.Footprint(0.2, 0.8, 0.2, 0.8), true, 1), 1e-9);
		// Along x: the axis across the move is z; along z it is x.
		assertArrayEquals(new double[]{1.05, 1.25},
				BlockModel.postGap(new BlockModel.Footprint(0, 12 / 16.0, 6 / 16.0, 10 / 16.0), null,
						BlockModel.Footprint.FULL, false, 1));
		// Along z, the mirrored Camion: post and arm from the block's x 4/16 to 1,
		// passed on side -1, never on side +1.
		var armed = new BlockModel.Footprint(4 / 16.0, 1, 6 / 16.0, 10 / 16.0);
		assertArrayEquals(new double[]{-0.25, -0.05},
				BlockModel.postGap(armed, armed, BlockModel.Footprint.FULL, false, -1), 1e-9);
		assertNull(BlockModel.postGap(armed, armed, BlockModel.Footprint.FULL, false, 1), "room inside the wall");
		// A fence post along z too: a gap on either side of it.
		assertArrayEquals(new double[]{0.925, 1.25},
				BlockModel.postGap(fence, fence, BlockModel.Footprint.FULL, false, 1));
		assertArrayEquals(new double[]{-0.25, 0.075},
				BlockModel.postGap(fence, fence, BlockModel.Footprint.FULL, false, -1), 1e-9);
		// Posts 2: a copper bar column leaves a gap on either side of its 2/16 square,
		// a chain column of its wider one.
		var bar = BlockModel.footprint(COPPER_BARS);
		assertArrayEquals(new double[]{0.8625, 1.25}, BlockModel.postGap(bar, bar, BlockModel.Footprint.FULL, true, 1),
				1e-9);
		assertArrayEquals(new double[]{-0.25, 0.1375},
				BlockModel.postGap(bar, bar, BlockModel.Footprint.FULL, true, -1), 1e-9);
		var chain = BlockModel.footprint(CHAIN);
		assertArrayEquals(new double[]{0.89375, 1.25},
				BlockModel.postGap(chain, chain, BlockModel.Footprint.FULL, true, 1), 1e-9);
		// A chain lying along x is a wall across z: no gap to a body moving along z, on
		// either side (its across-axis x span is the full block).
		var lying = BlockModel.footprint(CHAIN_EAST);
		assertNull(BlockModel.postGap(lying, lying, BlockModel.Footprint.FULL, false, 1), "room inside the chain");
		assertNull(BlockModel.postGap(lying, lying, BlockModel.Footprint.FULL, false, -1), "room inside the chain");
	}
}
