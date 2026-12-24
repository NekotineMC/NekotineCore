package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.Passage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

/**
 * Story 5.2: the pure A* search over hand-built cell grids, with no server: the
 * walking model, hints, the caller's rule, unreachable goals, the node budget
 * and determinism. Story 5.4: the rule's passage overrides. Story 7.2: diagonal
 * steps up and drops. Story 7.4: gap jumps and costs at the search's pace.
 * Story 7.13: the expanded-node count and path cost a search reports. Story
 * 7.15: scaffolding columns, walked like floors and climbed one level at a
 * time. Story 7.18: post cells and post moves, fences and walls passed beside.
 * Story 7.16: the parkour jumps, the diagonal gap and the head-hitter, on the
 * reach their {@code ParkourReachIT} measured, and its review package P1a: a
 * parkour landing is come down through, never landed through, and P1b: a leap
 * leaves a column level or lower, a hop flies water only below its own body, a
 * band lands on a solid floor, and a pillar is a full wall; and its "R" refit:
 * a landing raised over the floor takes that rise off the reach, and the only
 * pillar a neo swings is the take-off's row, never its file. Story 7.17's
 * package S2a: the water's surface is swum and waded on same-level moves at the
 * speeds {@code SwimReach} measured, entered and left straight, crossed
 * diagonally past side columns of their own.
 */
class AStarSearchTest {

	private static final BlockView NO_BLOCKS = (x, y, z) -> null;

	private static final int BUDGET = 100_000;

	/** Some block: the search never reads it, only whether the view covers it. */
	private static final BlockData SOME_BLOCK = (BlockData) Proxy.newProxyInstance(
			AStarSearchTest.class.getClassLoader(), new Class<?>[]{BlockData.class}, (proxy, method, args) -> null);

	/** A view that covers the box, bounds inclusive, and nothing else. */
	private static BlockView covering(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		return (x, y,
				z) -> x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ ? SOME_BLOCK : null;
	}

	/** A view over all of a {@code Grid(maxX, maxZ)}. */
	private static BlockView covering(int maxX, int maxZ) {
		return covering(0, 0, 0, maxX, 10, maxZ);
	}

	/** A rule that allows every position and overrides the given blocks. */
	private static PathRule passages(Map<Point, Passage> overrides) {
		return new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return overrides.getOrDefault(new Point(x, y, z), Passage.DEFAULT);
			}
		};
	}

	/**
	 * A box of cells, bounds inclusive: stone at the floor level (y 0 by default),
	 * open up to 10 blocks above, blocked outside (as outside a snapshot).
	 */
	private static final class Grid implements CellGrid {
		final int minX;
		final int minZ;
		final int floorY;
		final int maxX;
		final int maxZ;
		final int maxY;
		final Map<Long, Cell> cells = new HashMap<>();
		final Map<Long, BlockModel.Reading> readings = new HashMap<>();
		final Map<Long, BlockModel.Footprint> footprints = new HashMap<>();
		final Set<Long> climbable = new HashSet<>();

		/**
		 * The faces a climbable cell offers to press into, as {@link BlockModel} reads
		 * them.
		 */
		final Map<Long, Integer> presses = new HashMap<>();

		Grid(int minX, int minZ, int floorY, int maxX, int maxZ) {
			this(minX, minZ, floorY, maxX, maxZ, floorY + 10);
		}

		/**
		 * The same, with a chosen top level: a column deep enough to out-rise a settle.
		 */
		Grid(int minX, int minZ, int floorY, int maxX, int maxZ, int maxY) {
			this.minX = minX;
			this.minZ = minZ;
			this.floorY = floorY;
			this.maxX = maxX;
			this.maxZ = maxZ;
			this.maxY = maxY;
		}

		Grid(int maxX, int maxZ) {
			this(0, 0, 0, maxX, maxZ);
		}

		Grid set(Cell cell, int x1, int y1, int z1, int x2, int y2, int z2) {
			for (int x = x1; x <= x2; x++) {
				for (int y = y1; y <= y2; y++) {
					for (int z = z1; z <= z2; z++) {
						cells.put(AStarSearch.key(x, y, z), cell);
						footprints.remove(AStarSearch.key(x, y, z));
					}
				}
			}
			return this;
		}

		/** Sets a block read from its collision shape, faces and floor tops kept. */
		Grid shape(List<BoundingBox> boxes, int x, int y, int z) {
			var reading = BlockModel.ofShape(boxes);
			cells.put(AStarSearch.key(x, y, z), SnapshotView.cellOf(reading.kind()));
			readings.put(AStarSearch.key(x, y, z), reading);
			var footprint = BlockModel.footprint(boxes);
			if (footprint != null) {
				footprints.put(AStarSearch.key(x, y, z), footprint);
			}
			return this;
		}

		/** Sets a post cell (a fence or a wall) with the footprint of its boxes. */
		Grid post(int x, int y, int z, BlockModel.Footprint footprint) {
			cells.put(AStarSearch.key(x, y, z), Cell.POST);
			footprints.put(AStarSearch.key(x, y, z), footprint);
			return this;
		}

		/** Sets a wooden door, both halves, with the faces of its open shape. */
		Grid door(List<BoundingBox> open, int x, int y, int z) {
			var reading = BlockModel.ofShape(open);
			for (int level = y; level <= y + 1; level++) {
				cells.put(AStarSearch.key(x, level, z), Cell.DOOR);
				readings.put(AStarSearch.key(x, level, z), reading);
			}
			return this;
		}

		/** Marks a box of cells climbable, as a ladder or vine column: a slide. */
		Grid climb(int x1, int y1, int z1, int x2, int y2, int z2) {
			for (int x = x1; x <= x2; x++) {
				for (int y = y1; y <= y2; y++) {
					for (int z = z1; z <= z2; z++) {
						climbable.add(AStarSearch.key(x, y, z));
					}
				}
			}
			return this;
		}

		@Override
		public boolean climbable(int x, int y, int z) {
			return climbable.contains(AStarSearch.key(x, y, z));
		}

		/**
		 * A ladder column: one cell per level, its own box (3/16 of the block, the
		 * shape an open door's leaf has) against {@code leaf}, the wall it is nailed
		 * to, climbable and pressable into that face.
		 */
		Grid ladder(int x, int y1, int y2, int z, int leaf) {
			var planks = leaf == BlockModel.WEST ? BlockModelTest.OPEN_TRAPDOOR_WEST : BlockModelTest.DOOR_EAST;
			for (int y = y1; y <= y2; y++) {
				shape(planks, x, y, z);
				var at = AStarSearch.key(x, y, z);
				climbable.add(at);
				presses.put(at, leaf);
			}
			return this;
		}

		/**
		 * A vine column: open cells (a vine has no box to read) marked climbable,
		 * pressing into {@code faces}, the block behind its leaves. With no face, it is
		 * a hanging vine: nothing to press into.
		 */
		Grid vine(int x, int y1, int y2, int z, int faces) {
			for (int y = y1; y <= y2; y++) {
				var at = AStarSearch.key(x, y, z);
				climbable.add(at);
				presses.put(at, faces);
			}
			return this;
		}

		@Override
		public int climbFaces(int x, int y, int z) {
			return presses.getOrDefault(AStarSearch.key(x, y, z), 0);
		}

		@Override
		public BlockModel.Footprint footprint(int x, int y, int z) {
			return footprints.getOrDefault(AStarSearch.key(x, y, z), BlockModel.Footprint.FULL);
		}

		@Override
		public int faces(int x, int y, int z) {
			var reading = readings.get(AStarSearch.key(x, y, z));
			return reading == null ? 0 : reading.faces();
		}

		@Override
		public double low(int x, int y, int z) {
			var reading = readings.get(AStarSearch.key(x, y, z));
			return reading == null ? 1 : reading.low();
		}

		@Override
		public double high(int x, int y, int z) {
			var reading = readings.get(AStarSearch.key(x, y, z));
			return reading == null ? 1 : reading.high();
		}

		@Override
		public double bottom(int x, int y, int z) {
			var reading = readings.get(AStarSearch.key(x, y, z));
			return reading == null ? 0 : reading.bottom();
		}

		Grid solid(int x1, int y1, int z1, int x2, int y2, int z2) {
			return set(Cell.SOLID, x1, y1, z1, x2, y2, z2);
		}

		/**
		 * A scaffolding column: a body hangs in each block and stands on the one below,
		 * the way the fake holds no block states to read.
		 */
		Grid scaffold(int x, int y1, int y2, int z) {
			return set(Cell.SCAFFOLD, x, y1, z, x, y2, z);
		}

		@Override
		public Cell cell(int x, int y, int z) {
			if (x < minX || x > maxX || z < minZ || z > maxZ || y < floorY || y > maxY) {
				return Cell.BLOCKED;
			}
			return cells.getOrDefault(AStarSearch.key(x, y, z), y == floorY ? Cell.SOLID : Cell.OPEN);
		}
	}

	private record Point(int x, int y, int z) {
	}

	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Point from, Point to, int budget) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, from.x, from.y, from.z, to.x, to.y, to.z, budget);
	}

	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Point from, Point to) {
		return search(grid, rule, from, to, BUDGET);
	}

	private static AStarSearch.Result search(CellGrid grid, BlockView view, PathRule rule, Point from, Point to) {
		return AStarSearch.search(grid, view, rule, from.x, from.y, from.z, to.x, to.y, to.z, BUDGET);
	}

	/** Searches from an exact start position. */
	private static AStarSearch.Result search(CellGrid grid, PathRule rule, double sx, double sy, double sz, Point to) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, sx, sy, sz, to.x, to.y, to.z, BUDGET);
	}

	/** Searches to an exact goal position. */
	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Point from, double gx, double gy,
			double gz) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, from.x, from.y, from.z, gx, gy, gz, BUDGET);
	}

	private static List<Point> points(AStarSearch.Result result) {
		var points = new ArrayList<Point>();
		for (int i = 0; i < result.size(); i++) {
			points.add(new Point(result.xs()[i], result.ys()[i], result.zs()[i]));
		}
		return points;
	}

	private static Point last(AStarSearch.Result result) {
		return points(result).getLast();
	}

	private static void assertAdjacent(AStarSearch.Result result) {
		var points = points(result);
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			assertTrue(Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1 && (a.x != b.x || a.z != b.z)
					&& b.y - a.y <= 1 && a.y - b.y <= AStarSearch.MAX_DROP, "not adjacent: " + a + " -> " + b);
		}
	}

	/**
	 * Asserts the path is walked, climbed, dropped or parkour-hopped: every stride
	 * that is not adjacent (Story 7.16's hops aside) fails the test.
	 */
	private static void assertWalkedOrHopped(AStarSearch.Result result) {
		var points = points(result);
		var moves = result.moves();
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			assertTrue(
					moves[i] == PathMove.PARKOUR || Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1
							&& (a.x != b.x || a.z != b.z) && b.y - a.y <= 1 && a.y - b.y <= AStarSearch.MAX_DROP,
					"not walked or hopped: " + a + " -> " + b);
		}
	}

	/** A wall along z = 5, 3 high, with gaps at the given x. */
	private static Grid wallWithGaps(int... gaps) {
		var grid = new Grid(10, 10).solid(0, 1, 5, 10, 3, 5);
		for (int gap : gaps) {
			grid.set(Cell.OPEN, gap, 1, 5, gap, 3, 5);
		}
		return grid;
	}

	@Test
	void walksAroundAWallThroughItsGap() {
		var result = search(wallWithGaps(10), PathRule.ANY, new Point(2, 1, 2), new Point(2, 1, 8));
		assertTrue(result.reached(), "goal not reached");
		assertEquals(new Point(2, 1, 2), points(result).getFirst());
		assertEquals(new Point(2, 1, 8), last(result));
		assertAdjacent(result);
		assertTrue(points(result).contains(new Point(10, 1, 5)), "path does not go through the gap: " + points(result));
		assertEquals(PathMove.START, result.moves()[0]);
		for (int i = 1; i < result.size(); i++) {
			assertEquals(PathMove.WALK, result.moves()[i], "unexpected move at " + i);
		}
	}

	/**
	 * A 1-wide corridor along z: a step up at z 3, another at z 5, a 2-block drop
	 * at z 7, a wooden door at z 9.
	 */
	static Grid course() {
		return new Grid(0, 12).solid(0, 1, 3, 0, 1, 6).solid(0, 2, 5, 0, 2, 6).set(Cell.DOOR, 0, 1, 9, 0, 2, 9);
	}

	@Test
	void hintsStepDropAndDoor() {
		var result = search(course(), PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 11));
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertAdjacent(result);
		var expected = List.of(new Point(0, 1, 0), new Point(0, 1, 1), new Point(0, 1, 2), new Point(0, 2, 3),
				new Point(0, 2, 4), new Point(0, 3, 5), new Point(0, 3, 6), new Point(0, 1, 7), new Point(0, 1, 8),
				new Point(0, 1, 9), new Point(0, 1, 10), new Point(0, 1, 11));
		assertEquals(expected, points(result));
		assertEquals(
				List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.STEP_UP, PathMove.WALK, PathMove.STEP_UP,
						PathMove.WALK, PathMove.DROP, PathMove.WALK, PathMove.DOOR, PathMove.WALK, PathMove.WALK),
				List.of(result.moves()));
	}

	@Test
	void noStepWithoutHeadroomNorTwoBlockStepNorFourBlockDrop() {
		// Headroom: a ceiling right above the head at the foot of the step.
		var lowCeiling = course().solid(0, 3, 2, 0, 3, 2);
		assertFalse(search(lowCeiling, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 11)).reached());
		// A 2-block step.
		var tall = new Grid(0, 6).solid(0, 1, 3, 0, 2, 6);
		assertFalse(search(tall, PathRule.ANY, new Point(0, 1, 0), new Point(0, 3, 5)).reached());
		// A 4-block drop: from a 4-high ledge.
		var ledge = new Grid(0, 6).solid(0, 1, 0, 0, 4, 2);
		assertFalse(search(ledge, PathRule.ANY, new Point(0, 5, 0), new Point(0, 1, 5)).reached());
		// A 3-block drop is fine.
		var lower = new Grid(0, 6).solid(0, 1, 0, 0, 3, 2);
		var result = search(lower, PathRule.ANY, new Point(0, 4, 0), new Point(0, 1, 5));
		assertTrue(result.reached());
		assertEquals(PathMove.DROP, result.moves()[3]);
	}

	@Test
	void noDiagonalPastACorner() {
		// A pillar at x 1, z 1: the diagonal (0,1,1) -> (1,1,2) has the pillar as
		// a side, so it is refused.
		var grid = new Grid(2, 2).solid(1, 1, 1, 1, 2, 1);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 1), new Point(1, 1, 2));
		assertTrue(result.reached());
		assertEquals(List.of(new Point(0, 1, 1), new Point(0, 1, 2), new Point(1, 1, 2)), points(result));
		var open = search(new Grid(2, 2), PathRule.ANY, new Point(0, 1, 1), new Point(1, 1, 2));
		assertEquals(List.of(new Point(0, 1, 1), new Point(1, 1, 2)), points(open), "the diagonal is not used");
	}

	@Test
	void blockedCellsAreNeitherFloorNorPassable() {
		// A blocked strip across the field (water, an unloaded chunk): no way over.
		var grid = new Grid(10, 10).set(Cell.BLOCKED, 0, 0, 5, 10, 0, 5);
		var result = search(grid, PathRule.ANY, new Point(2, 1, 2), new Point(2, 1, 8));
		assertFalse(result.reached());
		assertEquals(new Point(2, 1, 4), last(result));
	}

	@Test
	void ruleKeepsThePathOutOfAForbiddenRegion() {
		var grid = wallWithGaps(0, 10);
		var from = new Point(7, 1, 2);
		var to = new Point(7, 1, 8);
		var free = search(grid, PathRule.ANY, from, to);
		assertTrue(points(free).contains(new Point(10, 1, 5)), "without the rule, the near gap is not used");
		PathRule rule = (view, x, y, z) -> !(x >= 9 && z >= 4 && z <= 6);
		var result = search(grid, rule, from, to);
		assertTrue(result.reached(), "goal not reached");
		assertAdjacent(result);
		for (var point : points(result)) {
			assertFalse(point.x >= 9 && point.z >= 4 && point.z <= 6, "point in the forbidden region: " + point);
		}
		assertTrue(points(result).contains(new Point(0, 1, 5)), "path does not use the far gap");
	}

	@Test
	void ruleCostDivertsThePathAndIsNeverAskedAboutTheStart() {
		var grid = wallWithGaps(0, 10);
		var from = new Point(7, 1, 2);
		var to = new Point(7, 1, 8);
		var asked = new ArrayList<Point>();
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				asked.add(new Point(x, y, z));
				return true;
			}

			@Override
			public double cost(BlockView view, int x, int y, int z) {
				return x == 10 && z == 5 ? 50 : 0;
			}
		};
		var result = search(grid, rule, from, to);
		assertTrue(result.reached());
		assertTrue(points(result).contains(new Point(0, 1, 5)), "the costly gap is used: " + points(result));
		assertFalse(asked.contains(from), "the rule was asked about the start");
		assertEquals(asked.size(), asked.stream().distinct().count(), "the rule was asked twice about a position");
	}

	@Test
	void badRuleCostFailsTheSearch() {
		var negative = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public double cost(BlockView view, int x, int y, int z) {
				return -1;
			}
		};
		assertThrows(IllegalStateException.class,
				() -> search(new Grid(3, 3), negative, new Point(0, 1, 0), new Point(3, 1, 3)));
	}

	@Test
	void enclosedGoalGivesTheClosestReachedPoint() {
		// Walls 3 high around (5, 1, 8).
		var grid = new Grid(10, 10).solid(4, 1, 7, 6, 3, 9).set(Cell.OPEN, 5, 1, 8, 5, 3, 8);
		var result = search(grid, PathRule.ANY, new Point(5, 1, 0), new Point(5, 1, 8));
		assertFalse(result.reached());
		assertEquals(new Point(5, 1, 6), last(result));
		assertAdjacent(result);
	}

	@Test
	void runningOutOfBudgetCountsAsUnreachable() {
		var grid = new Grid(30, 30);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(30, 1, 30), 5);
		assertFalse(result.reached());
		assertTrue(result.size() >= 2, "no progress toward the goal");
		assertAdjacent(result);
		assertTrue(search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(30, 1, 30)).reached());
		assertThrows(IllegalArgumentException.class,
				() -> search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(1, 1, 1), 0));
	}

	@Test
	void sameInputsGiveTheSamePath() {
		// An open field with pillars: many paths of equal cost.
		var grid = new Grid(20, 20);
		for (int i = 2; i < 20; i += 4) {
			grid.solid(i, 1, i - 1, i, 2, i - 1);
		}
		var first = search(grid, PathRule.ANY, new Point(0, 1, 3), new Point(19, 1, 15));
		for (int run = 0; run < 3; run++) {
			var again = search(grid, PathRule.ANY, new Point(0, 1, 3), new Point(19, 1, 15));
			assertArrayEquals(first.xs(), again.xs());
			assertArrayEquals(first.ys(), again.ys());
			assertArrayEquals(first.zs(), again.zs());
			assertArrayEquals(first.moves(), again.moves());
		}
		assertTrue(first.reached());
	}

	@Test
	void startOnTheGoalAndStartInsideAFloor() {
		var same = search(new Grid(3, 3), PathRule.ANY, new Point(1, 1, 1), new Point(1, 1, 1));
		assertTrue(same.reached());
		assertEquals(List.of(new Point(1, 1, 1)), points(same));
		// Feet block y 0 is the floor itself (standing on a slab): counts from y 1.
		var lifted = search(new Grid(3, 3), PathRule.ANY, new Point(0, 0, 0), new Point(2, 0, 0));
		assertTrue(lifted.reached());
		assertEquals(new Point(0, 1, 0), points(lifted).getFirst());
		assertEquals(new Point(2, 1, 0), last(lifted));
	}

	@Test
	void noDiagonalPastASideTheRuleForbids() {
		// The diagonal (0,1,0) -> (1,1,1) has sides (1,1,0) and (0,1,1).
		PathRule rule = (view, x, y, z) -> !(x == 1 && y == 1 && z == 0);
		var result = search(new Grid(2, 2), rule, new Point(0, 1, 0), new Point(1, 1, 1));
		assertTrue(result.reached());
		assertEquals(List.of(new Point(0, 1, 0), new Point(0, 1, 1), new Point(1, 1, 1)), points(result));
	}

	@Test
	void aDoorIsEnteredAndLeftStraight() {
		// A wall along z 5 across a wide field, with a door at x 5.
		var grid = new Grid(10, 10).solid(0, 1, 5, 10, 3, 5).set(Cell.DOOR, 5, 1, 5, 5, 2, 5);
		var result = search(grid, PathRule.ANY, new Point(1, 1, 1), new Point(9, 1, 9));
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertAdjacent(result);
		var points = points(result);
		int door = points.indexOf(new Point(5, 1, 5));
		assertTrue(door > 0, "path does not go through the door: " + points);
		assertEquals(new Point(5, 1, 4), points.get(door - 1), "door not entered straight");
		assertEquals(new Point(5, 1, 6), points.get(door + 1), "door not left straight");
		assertEquals(PathMove.DOOR, result.moves()[door]);
		assertEquals(PathMove.WALK, result.moves()[door + 1]);
	}

	@Test
	void noDropThroughAForbiddenEdgeOrFall() {
		// A 2-high ledge ending at z 2: the drop lands at (0, 1, 3).
		var ledge = new Grid(0, 6).solid(0, 1, 0, 0, 2, 2);
		var from = new Point(0, 3, 0);
		var to = new Point(0, 1, 5);
		assertTrue(search(ledge, PathRule.ANY, from, to).reached());
		PathRule noEdge = (view, x, y, z) -> !(z == 3 && y == 3);
		assertFalse(search(ledge, noEdge, from, to).reached(), "the drop crossed a forbidden edge");
		PathRule noFall = (view, x, y, z) -> !(z == 3 && y == 2);
		assertFalse(search(ledge, noFall, from, to).reached(), "the drop fell through a forbidden block");
	}

	@Test
	void airborneStartAndGoalAreLowered() {
		var result = search(new Grid(5, 5), PathRule.ANY, new Point(0, 2, 0), new Point(5, 3, 5));
		assertTrue(result.reached(), "airborne goal not reached: " + points(result));
		assertEquals(new Point(0, 1, 0), points(result).getFirst());
		assertEquals(new Point(5, 1, 5), last(result));
		// More than 3 blocks up: kept as is, so unreachable.
		assertFalse(search(new Grid(5, 5), PathRule.ANY, new Point(0, 1, 0), new Point(5, 5, 5)).reached());
	}

	@Test
	void searchesAtNegativeCoordinates() {
		var grid = new Grid(-20, -20, -60, -10, -10).solid(-15, -59, -20, -15, -57, -12);
		var result = search(grid, PathRule.ANY, new Point(-19, -59, -19), new Point(-11, -59, -13));
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertAdjacent(result);
		assertEquals(new Point(-19, -59, -19), points(result).getFirst());
		assertEquals(new Point(-11, -59, -13), last(result));
		assertTrue(
				points(result).contains(new Point(-15, -59, -11)) || points(result).contains(new Point(-15, -59, -10)),
				"path does not go around the wall: " + points(result));
	}

	@Test
	void passageOpenLetsThePathThroughAWall() {
		var wall = wallWithGaps();
		var from = new Point(5, 1, 2);
		var to = new Point(5, 1, 8);
		assertFalse(search(wall, covering(10, 10), PathRule.ANY, from, to).reached());
		var rule = passages(Map.of(new Point(5, 1, 5), Passage.OPEN, new Point(5, 2, 5), Passage.OPEN));
		var result = search(wall, covering(10, 10), rule, from, to);
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertAdjacent(result);
		assertTrue(points(result).contains(new Point(5, 1, 5)), "path does not cross the wall: " + points(result));
	}

	@Test
	void passageFloorBridgesAGap() {
		// A strip of water across the field, at the floor level.
		var grid = new Grid(10, 10).set(Cell.BLOCKED, 0, 0, 5, 10, 0, 5);
		var from = new Point(3, 1, 2);
		var to = new Point(3, 1, 8);
		assertFalse(search(grid, covering(10, 10), PathRule.ANY, from, to).reached());
		var result = search(grid, covering(10, 10), passages(Map.of(new Point(3, 0, 5), Passage.FLOOR)), from, to);
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertTrue(points(result).contains(new Point(3, 1, 5)),
				"path does not walk over the bridge: " + points(result));
	}

	@Test
	void passageBlockedKeepsThePathOutOfAirAndDefaultChangesNothing() {
		var grid = new Grid(4, 6);
		var from = new Point(2, 1, 0);
		var to = new Point(2, 1, 6);
		var free = search(grid, covering(4, 6), PathRule.ANY, from, to);
		assertTrue(points(free).contains(new Point(2, 1, 3)), "the straight line is not used: " + points(free));
		var blocked = search(grid, covering(4, 6), passages(Map.of(new Point(2, 1, 3), Passage.BLOCKED)), from, to);
		assertTrue(blocked.reached(), "goal not reached: " + points(blocked));
		assertAdjacent(blocked);
		assertFalse(points(blocked).contains(new Point(2, 1, 3)), "path enters the blocked cell: " + points(blocked));
		var unchanged = search(grid, covering(4, 6), passages(Map.of()), from, to);
		assertEquals(points(free), points(unchanged));
		assertArrayEquals(free.moves(), unchanged.moves());
	}

	@Test
	void passageIsAskedOnlyWhereTheViewCoversAndOncePerBlock() {
		var asked = new ArrayList<Point>();
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				asked.add(new Point(x, y, z));
				return Passage.DEFAULT;
			}
		};
		var from = new Point(0, 1, 0);
		var to = new Point(6, 1, 6);
		assertTrue(search(new Grid(6, 6), NO_BLOCKS, rule, from, to).reached());
		assertTrue(asked.isEmpty(), "asked outside the view: " + asked);
		assertTrue(search(new Grid(6, 6), covering(0, 0, 0, 3, 10, 6), rule, from, to).reached());
		assertFalse(asked.isEmpty(), "never asked inside the view");
		for (var point : asked) {
			assertTrue(point.x >= 0 && point.x <= 3, "asked outside the view: " + point);
		}
		assertEquals(asked.size(), asked.stream().distinct().count(), "asked twice about a block");
	}

	@Test
	void nullPassageFailsTheSearch() {
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return null;
			}
		};
		assertThrows(IllegalStateException.class,
				() -> search(new Grid(3, 3), covering(3, 3), rule, new Point(0, 1, 0), new Point(3, 1, 3)));
	}

	// Story 7.2: diagonal steps up and drops

	/** Whether the path goes straight from one point to the other. */
	private static boolean hops(AStarSearch.Result result, Point from, Point to) {
		var points = points(result);
		for (int i = 1; i < points.size(); i++) {
			if (points.get(i - 1).equals(from) && points.get(i).equals(to)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the search at that pace hops straight from one point to the other.
	 */
	private static boolean hops(CellGrid grid, PathRule rule, Pace pace, Point from, Point to) {
		return hops(search(grid, rule, pace, from, to), from, to);
	}

	/**
	 * Asserts the path does not hop straight from one point to the other, yet
	 * reaches the goal some other way.
	 */
	private static void assertDetour(CellGrid grid, PathRule rule, Point from, Point to, String message) {
		var result = search(grid, rule, from, to);
		assertFalse(hops(result, from, to), message);
		assertTrue(result.reached(), "no detour (" + message + "): " + points(result));
		assertAdjacent(result);
	}

	/** Asserts the path does not hop straight from one point to the other. */
	private static void assertNoHop(CellGrid grid, PathRule rule, Point from, Point to, String message) {
		var result = search(grid, rule, from, to);
		assertFalse(hops(result, from, to), message);
		assertAdjacent(result);
	}

	/**
	 * Pillars 1, 2 and 3 high at (1,1), (2,2), (3,3): a diagonal staircase of
	 * isolated blocks. A straight staircase along x 5 to a 3-high block at (4,3)
	 * reaches the same top, the long way round.
	 */
	private static Grid pillarStaircase() {
		return new Grid(6, 6).solid(1, 1, 1, 1, 1, 1).solid(2, 1, 2, 2, 2, 2).solid(3, 1, 3, 3, 3, 3)
				.solid(5, 1, 1, 5, 1, 1).solid(5, 1, 2, 5, 2, 2).solid(5, 1, 3, 5, 3, 3).solid(4, 1, 3, 4, 3, 3);
	}

	@Test
	void climbsADiagonalPillarStaircase() {
		var result = search(pillarStaircase(), PathRule.ANY, new Point(0, 1, 0), new Point(3, 4, 3));
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 2, 1), new Point(2, 3, 2), new Point(3, 4, 3)),
				points(result), "the diagonal staircase is not used");
		assertEquals(List.of(PathMove.START, PathMove.STEP_UP, PathMove.STEP_UP, PathMove.STEP_UP),
				List.of(result.moves()));
		// Without the diagonal staircase, the straight one still gets there.
		var straight = pillarStaircase().set(Cell.OPEN, 1, 1, 1, 2, 2, 2);
		var around = search(straight, PathRule.ANY, new Point(0, 1, 0), new Point(3, 4, 3));
		assertTrue(around.reached(), "goal not reached the long way: " + points(around));
		assertAdjacent(around);
	}

	@Test
	void aDiagonalStepUpCostsLessThanAStraightStepAndAWalk() {
		// A 1-high platform over x >= 1 and z >= 1: its corner is a diagonal step.
		var grid = new Grid(3, 3).solid(1, 1, 1, 3, 1, 3);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(1, 2, 1));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 2, 1)), points(result));
		assertEquals(PathMove.STEP_UP, result.moves()[1]);
	}

	/** A 1-high pillar at (1,1): the diagonal step up (0,1,0) -> (1,2,1). */
	private static Grid stepCorner() {
		return new Grid(2, 2).solid(1, 1, 1, 1, 1, 1);
	}

	private static final Point STEP_FROM = new Point(0, 1, 0);

	private static final Point STEP_TO = new Point(1, 2, 1);

	@Test
	void noDiagonalStepUpPastABlockedSideOrADoor() {
		assertTrue(hops(search(stepCorner(), PathRule.ANY, STEP_FROM, STEP_TO), STEP_FROM, STEP_TO),
				"the open diagonal step is not used");
		for (var cell : List.of(Cell.SOLID, Cell.BLOCKED, Cell.DOOR)) {
			for (int y = 1; y <= 3; y++) {
				var xSide = stepCorner().set(cell, 1, y, 0, 1, y, 0);
				assertDetour(xSide, PathRule.ANY, STEP_FROM, STEP_TO,
						"stepped past a " + cell + " side at (1," + y + ",0)");
				var zSide = stepCorner().set(cell, 0, y, 1, 0, y, 1);
				assertDetour(zSide, PathRule.ANY, STEP_FROM, STEP_TO,
						"stepped past a " + cell + " side at (0," + y + ",1)");
			}
			var aboveHead = stepCorner().set(cell, 0, 3, 0, 0, 3, 0);
			assertDetour(aboveHead, PathRule.ANY, STEP_FROM, STEP_TO, "stepped with a " + cell + " above the head");
		}
		// The target head: a door keeps the target standable, so the step is tried.
		assertDetour(stepCorner().set(Cell.DOOR, 1, 3, 1, 1, 3, 1), PathRule.ANY, STEP_FROM, STEP_TO,
				"stepped diagonally under a door head");
		assertNoHop(stepCorner().set(Cell.BLOCKED, 1, 3, 1, 1, 3, 1), PathRule.ANY, STEP_FROM, STEP_TO,
				"stepped diagonally into a blocked head");
		// A door at either end.
		var doorTarget = stepCorner().set(Cell.DOOR, 1, 2, 1, 1, 3, 1);
		var toDoor = search(doorTarget, PathRule.ANY, STEP_FROM, STEP_TO);
		assertTrue(toDoor.reached(), "door not reached straight: " + points(toDoor));
		assertFalse(hops(toDoor, STEP_FROM, STEP_TO), "stepped diagonally into a door");
		var doorSource = stepCorner().set(Cell.DOOR, 0, 1, 0, 0, 2, 0);
		var fromDoor = search(doorSource, PathRule.ANY, STEP_FROM, STEP_TO);
		assertTrue(fromDoor.reached(), "goal not reached straight from the door: " + points(fromDoor));
		assertFalse(hops(fromDoor, STEP_FROM, STEP_TO), "stepped diagonally out of a door");
	}

	@Test
	void noDiagonalStepUpPastASideTheRuleForbids() {
		PathRule rule = (view, x, y, z) -> !(x == 1 && y == 2 && z == 0);
		var result = search(stepCorner(), rule, STEP_FROM, STEP_TO);
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertFalse(hops(result, STEP_FROM, STEP_TO), "stepped past a side the rule forbids at y+1");
		PathRule feet = (view, x, y, z) -> !(x == 0 && y == 1 && z == 1);
		assertDetour(stepCorner(), feet, STEP_FROM, STEP_TO, "stepped past a side the rule forbids at y");
	}

	/** A 3-high pillar at (0,0): the diagonal drop (0,4,0) -> (1,1,1). */
	private static Grid dropCorner() {
		return new Grid(2, 2).solid(0, 1, 0, 0, 3, 0);
	}

	private static final Point DROP_FROM = new Point(0, 4, 0);

	private static final Point DROP_TO = new Point(1, 1, 1);

	@Test
	void dropsDiagonallyOffACorner() {
		var result = search(dropCorner(), PathRule.ANY, DROP_FROM, DROP_TO);
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertEquals(List.of(DROP_FROM, DROP_TO), points(result));
		assertEquals(PathMove.DROP, result.moves()[1]);
		// A 4-block diagonal drop is too high.
		var tall = new Grid(2, 2).solid(0, 1, 0, 0, 4, 0);
		var fromTall = new Point(0, 5, 0);
		var tooHigh = search(tall, PathRule.ANY, fromTall, DROP_TO);
		assertFalse(tooHigh.reached(), "dropped 4 blocks: " + points(tooHigh));
		assertEquals(List.of(fromTall), points(tooHigh));
	}

	@Test
	void noDiagonalDropPastABlockedSideOrADoor() {
		for (var cell : List.of(Cell.SOLID, Cell.BLOCKED, Cell.DOOR)) {
			for (int y = 1; y <= 5; y++) {
				var xSide = dropCorner().set(cell, 1, y, 0, 1, y, 0);
				assertDetour(xSide, PathRule.ANY, DROP_FROM, DROP_TO,
						"dropped past a " + cell + " side at (1," + y + ",0)");
				var zSide = dropCorner().set(cell, 0, y, 1, 0, y, 1);
				assertDetour(zSide, PathRule.ANY, DROP_FROM, DROP_TO,
						"dropped past a " + cell + " side at (0," + y + ",1)");
			}
		}
		// The target column, left non-standable so the drop is tried: its edge
		// feet (y 4) and its fall levels (y 2, 3).
		for (var cell : List.of(Cell.BLOCKED, Cell.DOOR)) {
			for (int y = 2; y <= 4; y++) {
				var column = dropCorner().set(cell, 1, y, 1, 1, y, 1);
				var message = "dropped through a " + cell + " at (1," + y + ",1)";
				if (cell == Cell.BLOCKED && y == 2) {
					// The goal's own head: no way in at all.
					assertNoHop(column, PathRule.ANY, DROP_FROM, DROP_TO, message);
				} else {
					assertDetour(column, PathRule.ANY, DROP_FROM, DROP_TO, message);
				}
			}
		}
		// The edge head.
		for (var cell : List.of(Cell.SOLID, Cell.BLOCKED, Cell.DOOR)) {
			assertDetour(dropCorner().set(cell, 1, 5, 1, 1, 5, 1), PathRule.ANY, DROP_FROM, DROP_TO,
					"dropped under a " + cell + " at the edge head (1,5,1)");
		}
		// A door at the source.
		assertDetour(dropCorner().set(Cell.DOOR, 0, 4, 0, 0, 5, 0), PathRule.ANY, DROP_FROM, DROP_TO,
				"dropped diagonally out of a door");
		// A door at the landing.
		var doorLanding = dropCorner().set(Cell.DOOR, 1, 1, 1, 1, 2, 1);
		var toDoor = search(doorLanding, PathRule.ANY, DROP_FROM, DROP_TO);
		assertTrue(toDoor.reached(), "door not reached straight: " + points(toDoor));
		assertFalse(hops(toDoor, DROP_FROM, DROP_TO), "dropped diagonally into a door");
	}

	@Test
	void noDiagonalDropPastASideEdgeOrFallTheRuleForbids() {
		for (var forbidden : List.of(new Point(1, 2, 0), new Point(0, 4, 1), new Point(1, 1, 0), new Point(1, 4, 1),
				new Point(1, 2, 1))) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			assertDetour(dropCorner(), rule, DROP_FROM, DROP_TO,
					"dropped past " + forbidden + ", which the rule forbids");
		}
	}

	/** A rule that allows everything and charges {@code extra} at one position. */
	private static PathRule costAt(Point at, double extra) {
		return new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public double cost(BlockView view, int x, int y, int z) {
				return at.equals(new Point(x, y, z)) ? extra : 0;
			}
		};
	}

	@Test
	void aDiagonalStepUpCostsItsClimb() {
		// 1-high pillars at (1,1) and (2,1): a diagonal step onto (1,1) is a jumped
		// rise, so it costs its flat 8-tick climb, and a walk to (2,1) one more. The
		// way round (1,1), two walks and the same 8-tick step straight up, costs one
		// walk less: the extra cost at (1,1) that flips the path is exactly one
		// block (Story 7.16's P2, where the step rose sqrt(2) + 1 against a round
		// way of 4). Story 7.16's PF-3 weights the heuristic, so the flip the search
		// OBSERVES sits below the model's one-block crossover (at ~0.75, where the
		// weighted priorities cross); the two pins straddle the model crossover
		// itself (one block) by more than that inflation to stay on their sides.
		var grid = new Grid(2, 2).solid(1, 1, 1, 1, 1, 1).solid(2, 1, 1, 2, 1, 1);
		var from = new Point(0, 1, 0);
		var to = new Point(2, 2, 1);
		var pillar = new Point(1, 2, 1);
		var over = search(grid, costAt(pillar, 0.5), from, to);
		assertTrue(over.reached());
		assertEquals(List.of(from, pillar, to), points(over), "the diagonal step is priced too high");
		assertEquals(PathMove.STEP_UP, over.moves()[1]);
		var around = search(grid, costAt(pillar, 1.5), from, to);
		assertTrue(around.reached());
		assertAdjacent(around);
		assertFalse(points(around).contains(pillar), "the diagonal step is priced too low: " + points(around));
	}

	@Test
	void aDiagonalDropCostsSqrtTwoPlusHalfABlockPerBlock() {
		// A 2-high pillar at (0,0): a diagonal 2-block drop to (1,1,1), then a
		// diagonal walk to (2,1,2), costs sqrt(2) + 1 + sqrt(2). Every way round
		// (1,1,1) costs 2 + sqrt(2) + 1, so the extra cost at (1,1,1) that flips the
		// path is 2 - sqrt(2), about 0.586 (1 if a diagonal drop cost a straight one).
		// Story 7.16's PF-3 weights the heuristic, so the search observes the flip a
		// little above the model's 0.586 (at ~0.75); the pins bracket the model
		// crossover by more than the inflation rather than straddling it by a hair.
		var grid = new Grid(2, 2).solid(0, 1, 0, 0, 2, 0);
		var from = new Point(0, 3, 0);
		var to = new Point(2, 1, 2);
		var landing = new Point(1, 1, 1);
		var over = search(grid, costAt(landing, 0.35), from, to);
		assertTrue(over.reached());
		assertEquals(List.of(from, landing, to), points(over), "the diagonal drop is priced too high");
		assertEquals(PathMove.DROP, over.moves()[1]);
		var around = search(grid, costAt(landing, 1.0), from, to);
		assertTrue(around.reached());
		assertAdjacent(around);
		assertFalse(points(around).contains(landing), "the diagonal drop is priced too low: " + points(around));
	}

	@Test
	void onlyOutsideCornersAreSteppedOrDroppedDiagonally() {
		// A step along a whole row: the diagonal has the step itself as a side.
		var step = new Grid(2, 2).solid(0, 1, 1, 2, 1, 2);
		assertDetour(step, PathRule.ANY, new Point(1, 1, 0), new Point(2, 2, 1), "stepped diagonally onto a wide step");
		// A straight 2-high ledge along a whole row: the ledge is a side.
		var ledge = new Grid(2, 2).solid(0, 1, 0, 2, 2, 0);
		assertDetour(ledge, PathRule.ANY, new Point(1, 3, 0), new Point(2, 1, 1),
				"dropped diagonally off a straight ledge");
	}

	// Story 7.4: gap jumps and pace-scaled costs

	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, Point from, Point to) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, pace, from.x, from.y, from.z, to.x, to.y, to.z, BUDGET);
	}

	/**
	 * The same search at an explicit heuristic {@code weight} (the reference
	 * optimum is weight 1), so a test reads a different weight off one search
	 * without mutating shared state.
	 */
	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, Point from, Point to,
			double weight) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, weight, from.x,
				from.y, from.z, to.x, to.y, to.z, BUDGET);
	}

	/** The indexes of the gap jumps of a path. */
	private static List<Integer> gapJumps(AStarSearch.Result result) {
		var jumps = new ArrayList<Integer>();
		for (int i = 0; i < result.size(); i++) {
			if (result.moves()[i] == PathMove.GAP_JUMP) {
				jumps.add(i);
			}
		}
		return jumps;
	}

	/** The indexes of the parkour jumps of a path, Story 7.16's new move. */
	private static List<Integer> parkourJumps(AStarSearch.Result result) {
		var jumps = new ArrayList<Integer>();
		for (int i = 0; i < result.size(); i++) {
			if (result.moves()[i] == PathMove.PARKOUR) {
				jumps.add(i);
			}
		}
		return jumps;
	}

	/**
	 * A 1-wide corridor along z at x 0, floor at y 0, with no floor (and nothing
	 * under it) at z 3 to {@code 2 + gap}: a gap of {@code gap} blocks between the
	 * take-off (0,1,2) and the landing (0,1,3+gap).
	 */
	private static Grid gapCorridor(int gap) {
		return new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 2 + gap);
	}

	private static final Point GAP_FROM = new Point(0, 1, 0);

	private static final Point GAP_GOAL = new Point(0, 1, 12);

	private static final Point TAKE_OFF = new Point(0, 1, 2);

	@Test
	void flatGapsOfOneToThreeBlocksAreJumpedAtASprintPace() {
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			for (int gap = 1; gap <= 3; gap++) {
				var landing = new Point(0, 1, 3 + gap);
				var result = search(gapCorridor(gap), PathRule.ANY, pace, GAP_FROM, GAP_GOAL);
				assertTrue(result.reached(),
						"a " + gap + "-block gap is not jumped at " + pace + ": " + points(result));
				assertEquals(1, gapJumps(result).size(), "not one gap jump: " + List.of(result.moves()));
				assertTrue(hops(result, TAKE_OFF, landing), "not from the edge to the landing: " + points(result));
				assertEquals(PathMove.GAP_JUMP, result.moves()[points(result).indexOf(landing)]);
			}
			var tooWide = search(gapCorridor(4), PathRule.ANY, pace, GAP_FROM, GAP_GOAL);
			assertFalse(tooWide.reached(), "a 4-block gap is jumped at " + pace + ": " + points(tooWide));
			assertEquals(TAKE_OFF, last(tooWide));
		}
	}

	@Test
	void atWalkingPaceOnlyOneBlockGapsAreJumped() {
		var one = search(gapCorridor(1), PathRule.ANY, Pace.WALK, GAP_FROM, GAP_GOAL);
		assertTrue(one.reached(), "a 1-block gap is not jumped at walking pace: " + points(one));
		assertTrue(hops(one, TAKE_OFF, new Point(0, 1, 4)));
		assertEquals(PathMove.GAP_JUMP, one.moves()[3]);
		// The search without a pace walks too.
		assertEquals(points(one), points(search(gapCorridor(1), PathRule.ANY, GAP_FROM, GAP_GOAL)));
		for (int gap = 2; gap <= 3; gap++) {
			var wide = search(gapCorridor(gap), PathRule.ANY, Pace.WALK, GAP_FROM, GAP_GOAL);
			assertFalse(wide.reached(), "a " + gap + "-block gap is jumped at walking pace: " + points(wide));
		}
	}

	@Test
	void gapsAreJumpedOneLevelUpUpToTwoBlocks() {
		for (int gap = 1; gap <= 3; gap++) {
			// The landing side is a step one block up.
			var grid = gapCorridor(gap).solid(0, 1, 3 + gap, 0, 1, 12);
			var landing = new Point(0, 2, 3 + gap);
			var result = search(grid, PathRule.ANY, Pace.FASTEST, GAP_FROM, new Point(0, 2, 12));
			if (gap <= 2) {
				assertTrue(result.reached(), "a " + gap + "-block gap up is not jumped: " + points(result));
				assertTrue(hops(result, TAKE_OFF, landing), "not from the edge to the landing: " + points(result));
				assertEquals(PathMove.GAP_JUMP, result.moves()[points(result).indexOf(landing)]);
			} else {
				assertFalse(result.reached(), "a 3-block gap up is jumped: " + points(result));
			}
		}
		// A block at the landing's y+2 leaves a jump the tick at 1.02 to come down in
		// (SneakHopIT), and one 0.1875 lower none on its way down.
		var low = gapCorridor(2).solid(0, 1, 5, 0, 1, 12).solid(0, 4, 5, 0, 4, 5);
		assertTrue(search(low, PathRule.ANY, Pace.FASTEST, GAP_FROM, new Point(0, 2, 12)).reached(),
				"not jumped up under a block at the landing's y+2");
	}

	@Test
	void aCeilingOverTheLandingOnlyLetsTheTicksThatFitUnderIt() {
		// The feet of a jump, falling: 1.18, 1.02, 0.80, 0.495, 0.12 (SneakHopIT).
		assertFalse(ParkourReach.comesDownUnder(ParkourReach.APEX, 0.7, 0.5), "half a block up, 2 of room");
		assertTrue(ParkourReach.comesDownUnder(ParkourReach.APEX, 1.2, 0.5), "half a block up, 2.5 of room");
		assertTrue(ParkourReach.comesDownUnder(ParkourReach.APEX, 1.2, 1), "a block up, 2 of room");
		assertFalse(ParkourReach.comesDownUnder(ParkourReach.APEX, 1.0125, 1), "a block up, 1.8125 of room");
		assertTrue(ParkourReach.comesDownUnder(0.7, 0.7, 0.5), "the same ceiling over the whole flight");
		assertTrue(ParkourReach.comesDownUnder(ParkourReach.APEX, 0.2, 0), "a level landing");
	}

	@Test
	void gapsAreJumpedOntoALowerLandingUpToThreeLevelsDown() {
		for (int down = 1; down <= 4; down++) {
			// The take-off side is raised by down blocks, the gap 2 blocks.
			var grid = new Grid(0, 12).solid(0, 1, 0, 0, down, 2).set(Cell.OPEN, 0, 0, 3, 0, 0, 4);
			var from = new Point(0, 1 + down, 0);
			var takeOff = new Point(0, 1 + down, 2);
			var landing = new Point(0, 1, 5);
			var result = search(grid, PathRule.ANY, Pace.FASTEST, from, GAP_GOAL);
			if (down <= AStarSearch.MAX_DROP) {
				assertTrue(result.reached(), "a gap " + down + " down is not jumped: " + points(result));
				assertTrue(hops(result, takeOff, landing), "not from the edge to the landing: " + points(result));
				assertEquals(PathMove.GAP_JUMP, result.moves()[points(result).indexOf(landing)]);
			} else {
				assertFalse(result.reached(), "a gap 4 down is jumped: " + points(result));
			}
		}
	}

	@Test
	void noGapJumpUnderALowCeilingOrThroughADoorOrABlock() {
		assertTrue(search(gapCorridor(2), PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL).reached());
		for (var cell : List.of(Cell.SOLID, Cell.BLOCKED, Cell.DOOR)) {
			// In a gap column, from its floor level up to y+2.
			for (int y = 0; y <= 3; y++) {
				for (int z = 3; z <= 4; z++) {
					var grid = gapCorridor(2).set(cell, 0, y, z, 0, y, z);
					var result = search(grid, PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL);
					assertFalse(hops(result, TAKE_OFF, new Point(0, 1, 5)),
							"jumped past a " + cell + " at (0," + y + "," + z + "): " + points(result));
				}
			}
			// In the take-off and landing columns, up to y+2.
			for (int y = 1; y <= 3; y++) {
				for (int z : new int[]{2, 5}) {
					var grid = gapCorridor(2).set(cell, 0, y, z, 0, y, z);
					var result = search(grid, PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL);
					assertFalse(hops(result, TAKE_OFF, new Point(0, 1, 5)),
							"jumped with a " + cell + " at (0," + y + "," + z + "): " + points(result));
				}
			}
		}
		// A ceiling at y+3 over the gap is fine.
		var high = gapCorridor(2).solid(0, 4, 3, 0, 4, 4);
		assertTrue(search(high, PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL).reached(),
				"a ceiling at y+3 stopped the jump");
	}

	@Test
	void noGapJumpOverAColumnTheRuleForbids() {
		for (var forbidden : List.of(new Point(0, 1, 3), new Point(0, 2, 3), new Point(0, 1, 4), new Point(0, 2, 4),
				new Point(0, 1, 5))) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			var result = search(gapCorridor(2), rule, Pace.FASTEST, GAP_FROM, GAP_GOAL);
			assertFalse(result.reached(), "jumped past " + forbidden + ", which the rule forbids: " + points(result));
		}
		// Landing 2 lower: the gap columns down to the landing feet, and the landing
		// column's levels fallen through.
		var grid = new Grid(0, 12).solid(0, 1, 0, 0, 2, 2).set(Cell.OPEN, 0, 0, 3, 0, 0, 4);
		for (var forbidden : List.of(new Point(0, 3, 5), new Point(0, 2, 5), new Point(0, 1, 3), new Point(0, 4, 4))) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			var result = search(grid, rule, Pace.FASTEST, new Point(0, 3, 0), GAP_GOAL);
			assertFalse(result.reached(), "jumped down past " + forbidden + ": " + points(result));
		}
		// The rule is never asked about a gap column's floor level, below the feet.
		var asked = new ArrayList<Point>();
		PathRule recording = (view, x, y, z) -> asked.add(new Point(x, y, z));
		assertTrue(search(gapCorridor(2), recording, Pace.FASTEST, GAP_FROM, GAP_GOAL).reached());
		assertFalse(asked.contains(new Point(0, 0, 3)), "asked about a gap's floor level");
		assertTrue(asked.contains(new Point(0, 2, 3)), "not asked about a gap column at y+1");
		assertEquals(asked.size(), asked.stream().distinct().count(), "the rule was asked twice about a position");
	}

	/**
	 * A field x 0 to 4 with a 2-block trench across it at z 4 and 5 (no floor),
	 * bridged at x {@code bridge}.
	 */
	private static Grid trench(int bridge) {
		return new Grid(4, 10).set(Cell.OPEN, 0, 0, 4, 4, 0, 5).solid(bridge, 0, 4, bridge, 0, 5);
	}

	@Test
	void thePaceChangesThePathAndTheFastestJumpsRatherThanDetour() {
		var from = new Point(0, 1, 1);
		var to = new Point(0, 1, 8);
		var walking = search(trench(4), PathRule.ANY, Pace.WALK, from, to);
		assertTrue(walking.reached(), "no detour at walking pace: " + points(walking));
		// Story 7.16: the way round now hops the bridge's corner, which no longer
		// reads as adjacent. It is still no gap jump over the 2-wide trench.
		assertWalkedOrHopped(walking);
		assertEquals(List.of(), gapJumps(walking), "a 2-block gap jumped at walking pace");
		assertTrue(points(walking).contains(new Point(4, 1, 4)), "not over the bridge: " + points(walking));
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var fast = search(trench(4), PathRule.ANY, pace, from, to);
			assertTrue(fast.reached());
			assertEquals(
					List.of(from, new Point(0, 1, 2), new Point(0, 1, 3), new Point(0, 1, 6), new Point(0, 1, 7), to),
					points(fast), "the gap is not jumped at " + pace);
			assertEquals(List.of(3), gapJumps(fast));
			// The long way round the trench's ends costs a bridge walk over many
			// blocks; the straight flight and its four walks win on the measured
			// times at both sprint paces (Story 7.16's P2). Story 7.16's PF-2 prices
			// only the walk off the landing (0, 1, 6), which still has five blocks of
			// clear line ahead, at the chain; the two walks to the trench (its void cuts
			// the runway) and the last to the goal are sprinted.
			double jumped = pace == Pace.FASTEST ? chainWalk() + 3 * walk(pace) : 4 * walk(pace);
			assertEquals(jumped + parkourCost(pace, 3), fast.cost(), 1e-9, "the jumped trench's cost at " + pace);
		}
		// A bridge right on the way is walked over, even at the fastest pace.
		var bridged = search(trench(0), PathRule.ANY, Pace.FASTEST, from, to);
		assertEquals(List.of(), gapJumps(bridged), "jumped next to a bridge: " + points(bridged));
	}

	@Test
	void aGapJumpCostsItsFlightWhateverThePace() {
		// x 0 and 1: a 2-block hole at (0, 4..5). From (0, 1, 3) to (0, 1, 7) the hole
		// is
		// crossed on one 11-tick flight, 2.374, and a chained walk out of the landing.
		// Story 7.16's PF-2 prices the two diagonals and two walks that go round the x
		// 1
		// floor at the sprint, so the hop-shaped route is the cheap one and is taken
		// for
		// free; the extra 0.3 on that column below only confirms a route that had to
		// walk
		// would still be tipped over the hole by a little more weight (Story 7.16's P2
		// replaced the per-block gap cost with the measured flight, so the hop never
		// costs the stride).
		var grid = new Grid(1, 10).set(Cell.OPEN, 0, 0, 4, 0, 0, 5);
		var from = new Point(0, 1, 3);
		var landing = new Point(0, 1, 6);
		var to = new Point(0, 1, 7);
		var round = search(grid, PathRule.ANY, Pace.FASTEST, from, to);
		// Story 7.16's PF-2: a FASTEST body now hops the hole outright. The way round
		// the x 1 floor is two diagonals and two walks at the sprint (3.713), dearer
		// than
		// the 11-tick flight and the chained walk off its landing (2.973): the
		// hop-shaped
		// route P2's chain-everywhere model had priced away is restored, and the flight
		// is
		// still costed as its ticks, never the stride it covers.
		assertTrue(hops(round, from, landing), "the flight is not taken at the restored pace: " + points(round));
		assertEquals(parkourCost(Pace.FASTEST, 2) + chainWalk(), round.cost(), 1e-9,
				"the flight is not priced as a flight");
		var over = search(grid, costAt(new Point(1, 1, 4), 0.3), Pace.FASTEST, from, to);
		assertTrue(hops(over, from, landing), "the jump is priced too high: " + points(over));
		// At walking pace a 1-block hole at (0, 4) is crossed on one hop and a
		// walk, 3.374, where the corner is gone round for 3.828: the hop is taken
		// for free, and the walk is back as soon as the landing itself costs a
		// little more than the difference.
		var hole = new Grid(1, 10).set(Cell.OPEN, 0, 0, 4, 0, 0, 4);
		var near = new Point(0, 1, 5);
		var to6 = new Point(0, 1, 6);
		var walkOver = search(hole, PathRule.ANY, Pace.WALK, from, to6);
		assertTrue(hops(walkOver, from, near), "the walking hop was not taken: " + points(walkOver));
		var walkRound = search(hole, costAt(near, 0.6), Pace.WALK, from, to6);
		assertFalse(points(walkRound).contains(near), "the walked hop is priced too low: " + points(walkRound));
	}

	@Test
	void sameInputsGiveTheSameGapPath() {
		var first = search(trench(4), PathRule.ANY, Pace.FASTEST, new Point(2, 1, 1), new Point(2, 1, 8));
		assertEquals(1, gapJumps(first).size(), "no gap jump: " + points(first));
		for (int run = 0; run < 3; run++) {
			var again = search(trench(4), PathRule.ANY, Pace.FASTEST, new Point(2, 1, 1), new Point(2, 1, 8));
			assertArrayEquals(first.xs(), again.xs());
			assertArrayEquals(first.ys(), again.ys());
			assertArrayEquals(first.zs(), again.zs());
			assertArrayEquals(first.moves(), again.moves());
		}
	}

	@Test
	void aNullPaceIsRejected() {
		assertThrows(IllegalArgumentException.class,
				() -> search(new Grid(3, 3), PathRule.ANY, null, GAP_FROM, TAKE_OFF));
	}

	// Story 7.13: the search's own numbers

	@Test
	void expandedIsTheSmallestBudgetThatReaches() {
		var grid = new Grid(20, 20);
		for (int i = 2; i < 20; i += 4) {
			grid.solid(i, 1, i - 1, i, 2, i - 1);
		}
		var from = new Point(0, 1, 3);
		var to = new Point(19, 1, 15);
		var full = search(grid, PathRule.ANY, from, to);
		assertTrue(full.reached());
		int expanded = full.expanded();
		assertTrue(expanded > 1, "expanded " + expanded);
		var exact = search(grid, PathRule.ANY, from, to, expanded);
		assertTrue(exact.reached(), "not reached at a budget of " + expanded);
		assertEquals(expanded, exact.expanded());
		assertArrayEquals(full.xs(), exact.xs());
		assertArrayEquals(full.ys(), exact.ys());
		assertArrayEquals(full.zs(), exact.zs());
		assertArrayEquals(full.moves(), exact.moves());
		assertEquals(full.cost(), exact.cost());
		assertFalse(search(grid, PathRule.ANY, from, to, expanded - 1).reached(),
				"reached at a budget of " + (expanded - 1));
	}

	@Test
	void expandedEqualsTheBudgetWhenItRunsOut() {
		var grid = new Grid(30, 30);
		for (int budget : new int[]{1, 5, 20}) {
			var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(30, 1, 30), budget);
			assertFalse(result.reached());
			assertEquals(budget, result.expanded());
		}
		// Walls 3 high around (5, 1, 8): unreachable, and the budget runs out first.
		var enclosed = new Grid(10, 10).solid(4, 1, 7, 6, 3, 9).set(Cell.OPEN, 5, 1, 8, 5, 3, 8);
		var result = search(enclosed, PathRule.ANY, new Point(5, 1, 0), new Point(5, 1, 8), 20);
		assertFalse(result.reached());
		assertEquals(20, result.expanded());
	}

	@Test
	void expandedIsTheReachableAreaWhenTheGoalIsUnreachable() {
		// The start (2, 1, 2) is shut in a 3 x 3 room by walls 3 high: its 9 cells
		// are all the search can reach.
		var grid = new Grid(10, 10).solid(0, 1, 0, 4, 3, 4).set(Cell.OPEN, 1, 1, 1, 3, 3, 3);
		var result = search(grid, PathRule.ANY, new Point(2, 1, 2), new Point(9, 1, 9));
		assertFalse(result.reached());
		assertEquals(9, result.expanded());
		assertTrue(result.expanded() < BUDGET);
	}

	@Test
	void costIsTheStraightWalkLengthAtThePace() {
		var line = new Grid(10, 0);
		var from = new Point(0, 1, 0);
		var to = new Point(10, 1, 0);
		var walk = search(line, PathRule.ANY, Pace.WALK, from, to);
		assertTrue(walk.reached());
		assertEquals(11, walk.size());
		assertEquals(10, walk.cost(), 1e-9);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var fast = search(line, PathRule.ANY, pace, from, to);
			assertTrue(fast.reached());
			assertEquals(11, fast.size());
			// Story 7.16's PF-2: at FASTEST only the seven blocks that still see five of
			// clear line ahead chain-jump; the last three run out of runway against the
			// wall at x 10 and are sprinted. SPRINT pays its own pace for every block.
			double stride = pace == Pace.FASTEST ? 7 * chainWalk() + 3 * walk(pace) : 10 * walk(pace);
			assertEquals(stride, fast.cost(), 1e-9, "at " + pace);
		}
	}

	@Test
	void startOnTheGoalCostsNothing() {
		var same = search(new Grid(3, 3), PathRule.ANY, new Point(1, 1, 1), new Point(1, 1, 1));
		assertTrue(same.reached());
		assertEquals(0, same.cost());
		assertEquals(1, same.expanded());
	}

	@Test
	void anUnreachedPathCostsTheWayToItsLastPoint() {
		var line = new Grid(10, 0);
		var result = search(line, PathRule.ANY, new Point(0, 1, 0), new Point(10, 1, 0), 4);
		assertFalse(result.reached());
		assertEquals(4, result.expanded());
		assertEquals(result.size() - 1, result.cost(), 1e-9);
	}

	// Story 7.8: blocks read by their collision shape, and the body's step height.

	private static AStarSearch.Result search(CellGrid grid, Pace pace, double stepHeight, Point from, Point to) {
		return AStarSearch.search(grid, NO_BLOCKS, PathRule.ANY, pace, stepHeight, from.x, from.y, from.z, to.x, to.y,
				to.z, BUDGET);
	}

	private static AStarSearch.Result search(CellGrid grid, double stepHeight, Point from, Point to) {
		return search(grid, Pace.WALK, stepHeight, from, to);
	}

	/**
	 * Asserts every move into or out of the cell at {@code p} is straight, and
	 * crosses none of {@code faces} of it.
	 */
	private static void assertCrossedOnlyThrough(AStarSearch.Result result, Point p, int faces) {
		var points = points(result);
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			if (!a.equals(p) && !b.equals(p)) {
				continue;
			}
			int dx = b.x - a.x;
			int dz = b.z - a.z;
			assertTrue(dx == 0 || dz == 0, "a diagonal into or out of " + p + ": " + points);
			// Out of p through the face toward b, into p through the face toward a.
			int face = a.equals(p) ? BlockModel.face(dx, dz) : BlockModel.face(-dx, -dz);
			assertEquals(0, face & faces, "crossed a blocked face of " + p + ": " + points);
			if (b.equals(p)) {
				assertEquals(0, BlockModel.face(dx, dz) & faces, "headed into a leaf of " + p + ": " + points);
			}
		}
	}

	@Test
	void thinBlocksAreWalkedRound() {
		var shapes = Map.of("end rod", BlockModelTest.END_ROD, "chain", BlockModelTest.CHAIN, "lantern",
				BlockModelTest.STANDING_LANTERN, "pane post", BlockModelTest.PANE_POST);
		for (var entry : shapes.entrySet()) {
			// A 3-wide corridor, the thin block in its middle.
			var grid = new Grid(2, 6).shape(entry.getValue(), 1, 1, 3);
			var result = search(grid, PathRule.ANY, new Point(1, 1, 0), new Point(1, 1, 6));
			assertTrue(result.reached(), entry.getKey() + ": not reached: " + points(result));
			assertAdjacent(result);
			assertFalse(points(result).contains(new Point(1, 1, 3)), entry.getKey() + ": walked into it");
		}
	}

	@Test
	void anOpenTrapdoorLeafIsAFloorCrossedOnlyAlongItsFreeFaces() {
		var trapdoor = BlockModelTest.OPEN_TRAPDOOR_WEST;
		// Along x, never through its west face: over its top (Story 7.29).
		var alongX = new Grid(4, 0).shape(trapdoor, 2, 1, 0);
		for (var ends : List.of(List.of(new Point(0, 1, 0), new Point(4, 1, 0)),
				List.of(new Point(2, 1, 0), new Point(0, 1, 0)))) {
			var over = search(alongX, PathRule.ANY, ends.getFirst(), ends.getLast());
			assertTrue(points(over).contains(new Point(2, 2, 0)), "not over the top: " + points(over));
			assertCrossedOnlyThrough(over, new Point(2, 1, 0), BlockModel.WEST);
		}
		assertTrue(search(alongX, PathRule.ANY, new Point(2, 1, 0), new Point(4, 1, 0)).reached(),
				"not left through the east face");
		// Along z: through.
		var alongZ = new Grid(0, 4).shape(trapdoor, 0, 1, 2);
		var through = search(alongZ, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 4));
		assertTrue(through.reached(), "not crossed along z: " + points(through));
		assertTrue(points(through).contains(new Point(0, 1, 2)));
		// As the floor of a column: the leaf's top edge is a floor, and a body walks
		// along it (Story 7.16's decision, which retires Story 7.15's reading of a leaf
		// as no floor at all wherever the two meet).
		var floor = new Grid(4, 4).shape(trapdoor, 2, 0, 2);
		var over = search(floor, PathRule.ANY, new Point(2, 1, 0), new Point(2, 1, 4));
		assertTrue(over.reached(), "the leaf's top was not walked: " + points(over));
		assertEquals(List.of(new Point(2, 1, 0), new Point(2, 1, 1), new Point(2, 1, 2), new Point(2, 1, 3),
				new Point(2, 1, 4)), points(over), "not stood on an open trapdoor: " + points(over));
		// One block above the leaf, the body drops onto it rather than through it.
		var ledge = new Grid(4, 4).solid(2, 2, 0, 2, 2, 1).shape(trapdoor, 2, 0, 2);
		var down = search(ledge, PathRule.ANY, new Point(2, 3, 0), new Point(2, 1, 4));
		assertTrue(down.reached(), "the leaf was not landed on from above: " + points(down));
		assertEquals(new Point(2, 1, 2), points(down).get(2), "not dropped onto the leaf: " + points(down));
		// Heading north into a leaf on the north face, then turning west: never (the
		// body's momentum would carry it onto the leaf); round, heading west into it.
		var turn = new Grid(2, 2).shape(BlockModelTest.DOOR_NORTH, 1, 1, 1).solid(0, 1, 2, 0, 3, 2);
		var turned = search(turn, PathRule.ANY, new Point(1, 1, 2), new Point(0, 1, 1));
		assertTrue(turned.reached());
		assertEquals(5, turned.size(), "not the way round: " + points(turned));
		assertCrossedOnlyThrough(turned, new Point(1, 1, 1), BlockModel.NORTH);
		// In a room: no diagonal into or out of it, never through its west face.
		var room = new Grid(4, 4).shape(trapdoor, 2, 1, 2);
		for (var from : List.of(new Point(1, 1, 1), new Point(1, 1, 2), new Point(2, 1, 0), new Point(3, 1, 2))) {
			for (var to : List.of(new Point(3, 1, 3), new Point(3, 1, 2), new Point(2, 1, 4), new Point(2, 1, 0))) {
				var result = search(room, PathRule.ANY, from, to);
				assertTrue(result.reached());
				assertCrossedOnlyThrough(result, new Point(2, 1, 2), BlockModel.WEST);
			}
		}
	}

	/** A wall along z = 2, 3 high, with a doorway at x 2. */
	private static Grid doorway() {
		return new Grid(4, 4).solid(0, 1, 2, 4, 3, 2).set(Cell.OPEN, 2, 1, 2, 2, 2, 2);
	}

	@Test
	void doorsAreCrossedOnlyThroughTheirFreeFaces() {
		var from = new Point(2, 1, 0);
		var to = new Point(2, 1, 4);
		var doorPoint = new Point(2, 1, 2);
		// A wooden door, whose open leaf lies on its east face: through the doorway.
		var wooden = search(doorway().door(BlockModelTest.DOOR_EAST, 2, 1, 2), PathRule.ANY, from, to);
		assertTrue(wooden.reached(), "not through the wooden door: " + points(wooden));
		assertTrue(points(wooden).contains(doorPoint));
		assertEquals(PathMove.DOOR, wooden.moves()[points(wooden).indexOf(doorPoint)]);
		assertCrossedOnlyThrough(wooden, doorPoint, BlockModel.EAST);
		// Standing in a room, the same door is never crossed through its east face.
		var room = new Grid(4, 4).door(BlockModelTest.DOOR_EAST, 2, 1, 2);
		var across = search(room, PathRule.ANY, new Point(4, 1, 2), new Point(0, 1, 2));
		assertTrue(across.reached());
		assertCrossedOnlyThrough(across, doorPoint, BlockModel.EAST);
		// An iron door: closed, its leaf across the doorway blocks it; open, it lets
		// the body through.
		var closed = doorway().shape(BlockModelTest.DOOR_NORTH, 2, 1, 2).shape(BlockModelTest.DOOR_NORTH, 2, 2, 2);
		assertFalse(search(closed, PathRule.ANY, from, to).reached(), "through a closed iron door");
		var open = doorway().shape(BlockModelTest.DOOR_EAST, 2, 1, 2).shape(BlockModelTest.DOOR_EAST, 2, 2, 2);
		var result = search(open, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not through an open iron door: " + points(result));
		assertCrossedOnlyThrough(result, doorPoint, BlockModel.EAST);
	}

	@Test
	void slabAndTrapdoorFloorsAreWalkedAcross() {
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 6);
		// Bottom slabs on the floor: their feet level is one up, walked up (rise 0.5).
		var slabs = new Grid(0, 6);
		for (int z = 2; z <= 4; z++) {
			slabs.shape(BlockModelTest.BOTTOM_SLAB, 0, 1, z);
		}
		var onSlabs = search(slabs, 0.6, from, to);
		assertTrue(onSlabs.reached(), "slabs not crossed: " + points(onSlabs));
		assertTrue(points(onSlabs).containsAll(List.of(new Point(0, 2, 2), new Point(0, 2, 3), new Point(0, 2, 4))));
		// Walks, the slab rise as a walk, then a 1-block drop at its measured ticks.
		assertEquals(5 + dropCost(1, false, Pace.WALK), onSlabs.cost(), 1e-9);
		// Closed trapdoors as the floor: on the same level, a 0.8125 rise back up.
		var trapdoors = new Grid(0, 6);
		for (int z = 2; z <= 4; z++) {
			trapdoors.shape(BlockModelTest.CLOSED_BOTTOM_TRAPDOOR, 0, 0, z);
		}
		var vanilla = search(trapdoors, 0.6, from, to);
		assertTrue(vanilla.reached(), "trapdoors not crossed: " + points(vanilla));
		assertTrue(points(vanilla).contains(new Point(0, 1, 3)));
		assertEquals(5 + AStarSearch.STEP_UP_COST, vanilla.cost(), 1e-9, "the rise off them is not jumped");
		assertEquals(6, search(trapdoors, 1.1, from, to).cost(), 1e-9, "the rise off them is not walked");
	}

	@Test
	void aFullBlockStepIsWalkedWithinTheStepHeightAndJumpedAbove() {
		var grid = new Grid(0, 4).solid(0, 1, 2, 0, 1, 4);
		var from = new Point(0, 1, 0);
		var to = new Point(0, 2, 4);
		var vanilla = search(grid, 0.6, from, to);
		var tall = search(grid, 1.1, from, to);
		for (var result : List.of(vanilla, tall)) {
			assertTrue(result.reached());
			assertEquals(PathMove.STEP_UP, result.moves()[2]);
		}
		assertEquals(3 + AStarSearch.STEP_UP_COST, vanilla.cost(), 1e-9);
		assertEquals(4, tall.cost(), 1e-9, "not costed as a walk");
		// The old overloads use the vanilla step height.
		assertEquals(vanilla.cost(), search(grid, PathRule.ANY, from, to).cost(), 1e-9);
	}

	@Test
	void aRiseAboveAJumpIsNoMove() {
		// A bottom slab, then a full block one level up: 1.5 above the slab.
		var slab = new Grid(0, 3).shape(BlockModelTest.BOTTOM_SLAB, 0, 1, 1).solid(0, 1, 2, 0, 2, 2);
		for (double step : new double[]{0.6, 1.1}) {
			assertFalse(search(slab, step, new Point(0, 1, 0), new Point(0, 3, 2)).reached(),
					"a 1.5 rise taken at step height " + step);
		}
		// A full block instead of the slab: two jumped steps.
		var full = new Grid(0, 3).solid(0, 1, 1, 0, 1, 2).solid(0, 2, 2, 0, 2, 2);
		assertTrue(search(full, 0.6, new Point(0, 1, 0), new Point(0, 3, 2)).reached());
	}

	@Test
	void aGapIsNotJumpedOntoALandingHigherThanTheTakeOffFloor() {
		// A take-off on a slab, a 1-block pit, a full block landing on the slab's
		// level: the gap jump's rule, that the landing's low top be at most the
		// take-off's
		// high top, refuses it. Story 7.16 measures the same geometry as a jump a body
		// does make (ParkourReachIT's secretariat row: the landing half a block up, 2
		// cells on, with a ceiling over it), so what stays refused is the gap jump, and
		// the path the search finds is the parkour one.
		var fromSlab = new Grid(0, 3).shape(BlockModelTest.BOTTOM_SLAB, 0, 1, 1).set(Cell.OPEN, 0, 0, 2, 0, 0, 2)
				.solid(0, 1, 3, 0, 1, 3);
		var result = search(fromSlab, Pace.SPRINT, 0.6, new Point(0, 2, 1), new Point(0, 2, 3));
		assertFalse(List.of(result.moves()).contains(PathMove.GAP_JUMP),
				"jumped half a block too high: " + List.of(result.moves()));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()),
				"the half block up was not leapt: " + points(result));
		// A landing the apex cannot rise to is no move at all, parkour included: the
		// slab's own top plus a full block is 1.5, above the apex's leave.
		var tooHigh = new Grid(0, 3).shape(BlockModelTest.BOTTOM_SLAB, 0, 1, 1).set(Cell.OPEN, 0, 0, 2, 0, 0, 2)
				.solid(0, 2, 3, 0, 2, 3);
		var risen = search(tooHigh, Pace.SPRINT, 0.6, new Point(0, 2, 1), new Point(0, 3, 3));
		assertFalse(risen.reached(), "a block and a half up was leapt: " + points(risen));
		var fromFull = new Grid(0, 3).solid(0, 1, 1, 0, 1, 1).set(Cell.OPEN, 0, 0, 2, 0, 0, 2).solid(0, 1, 3, 0, 1, 3);
		assertTrue(search(fromFull, Pace.SPRINT, 0.6, new Point(0, 2, 1), new Point(0, 2, 3)).reached());
	}

	@Test
	void aNegativeOrNonFiniteStepHeightIsRejected() {
		var grid = new Grid(2, 2);
		for (double step : new double[]{-0.1, Double.NaN, Double.POSITIVE_INFINITY}) {
			assertThrows(IllegalArgumentException.class,
					() -> search(grid, step, new Point(0, 1, 0), new Point(2, 1, 2)));
		}
	}

	// Story 7.9: sneak cells.

	private static final double SNEAK = AStarSearch.WALK_COST / AStarSearch.SNEAK_SPEED;

	/**
	 * A 1-wide corridor along z from 0 to 6, top slabs in the head blocks of z 2 to
	 * 4.
	 */
	private static Grid slabCeiling() {
		var grid = new Grid(0, 6);
		for (int z = 2; z <= 4; z++) {
			grid.shape(BlockModelTest.TOP_SLAB, 0, 2, z);
		}
		return grid;
	}

	@Test
	void aSlabCeilingIsSneakedUnderAtSneakingSpeedAtEveryPace() {
		for (var pace : Pace.values()) {
			var result = search(slabCeiling(), pace, 0.6, new Point(0, 1, 0), new Point(0, 1, 6));
			assertTrue(result.reached(), pace + ": not reached: " + points(result));
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.SNEAK, PathMove.SNEAK, PathMove.SNEAK,
					PathMove.WALK, PathMove.WALK), List.of(result.moves()), pace.toString());
			double walk = walk(pace);
			// Into, inside and out of the sneak cells at sneaking speed.
			assertEquals(2 * walk + 4 * SNEAK, result.cost(), 1e-9, pace.toString());
		}
	}

	@Test
	void aFullBlockOverABottomSlabIsASneakCell() {
		var from = new Point(0, 2, 0);
		var to = new Point(0, 2, 6);
		// A bottom-slab floor along the corridor, full blocks over z 2-4: 1.5 blocks
		// of room.
		var corridor = new Grid(0, 6).solid(0, 3, 2, 0, 3, 4);
		for (int z = 0; z <= 6; z++) {
			corridor.shape(BlockModelTest.BOTTOM_SLAB, 0, 1, z);
		}
		var result = search(corridor, 0.6, from, to);
		assertTrue(result.reached(), "not reached: " + points(result));
		for (int z = 2; z <= 4; z++) {
			int i = points(result).indexOf(new Point(0, 2, z));
			assertTrue(i > 0, "not through z " + z + ": " + points(result));
			assertEquals(PathMove.SNEAK, result.moves()[i]);
		}
		assertEquals(PathMove.WALK, result.moves()[points(result).indexOf(new Point(0, 2, 5))]);
		// Full floors instead of the slabs outside z 2-4: straddling the edge, a
		// crouched body on the full floor hits the full block over the slab.
		var raised = new Grid(0, 6).solid(0, 1, 0, 0, 1, 1).solid(0, 1, 5, 0, 1, 6).solid(0, 3, 2, 0, 3, 4);
		for (int z = 2; z <= 4; z++) {
			raised.shape(BlockModelTest.BOTTOM_SLAB, 0, 1, z);
		}
		for (double height : new double[]{0.6, 1.1}) {
			assertFalse(search(raised, height, from, to).reached(), "into a slab sneak cell from a full floor");
		}
		assertFalse(search(raised, 0.6, new Point(0, 2, 3), to).reached(),
				"out of a slab sneak cell onto a full floor");
	}

	@Test
	void lessThanASneakingBodysRoomIsNoPath() {
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 6);
		// 1.4 blocks.
		assertFalse(search(new Grid(0, 6).shape(BlockModelTest.LOW_CEILING, 0, 2, 3), PathRule.ANY, from, to).reached(),
				"sneaked under 1.4 blocks");
		// A full block: 1.
		assertFalse(search(new Grid(0, 6).solid(0, 2, 3, 0, 2, 3), PathRule.ANY, from, to).reached());
		// A slab overridden as a full floor by the rule.
		var overridden = search(slabCeiling(), covering(0, 6), passages(Map.of(new Point(0, 2, 3), Passage.FLOOR)),
				from, to);
		assertFalse(overridden.reached(), "sneaked under a full floor override");
		// A closed top trapdoor (1.8125): a sneak cell all the same.
		var trapdoor = search(new Grid(0, 6).shape(BlockModelTest.CLOSED_TOP_TRAPDOOR, 0, 2, 3), PathRule.ANY, from,
				to);
		assertTrue(trapdoor.reached());
		assertEquals(PathMove.SNEAK, trapdoor.moves()[3]);
	}

	@Test
	void aSneakCellIsLeftOnlyByStraightWalksOnItsLevel() {
		// A drop: a sneak cell on a raised floor at z 1, a 1-block drop to z 2.
		var drop = new Grid(0, 3).solid(0, 1, 0, 0, 1, 1);
		assertTrue(search(drop, PathRule.ANY, new Point(0, 2, 1), new Point(0, 1, 3)).reached());
		drop.shape(BlockModelTest.TOP_SLAB, 0, 3, 1);
		assertFalse(search(drop, PathRule.ANY, new Point(0, 2, 1), new Point(0, 1, 3)).reached(),
				"dropped out of a sneak cell");
		assertFalse(search(drop, PathRule.ANY, new Point(0, 1, 3), new Point(0, 2, 1)).reached(),
				"stepped up into a sneak cell");
		// A step up: a full block at z 2, walked up at a 1.1 step height.
		var step = new Grid(0, 2).solid(0, 1, 2, 0, 1, 2);
		assertTrue(search(step, 1.1, new Point(0, 1, 1), new Point(0, 2, 2)).reached());
		step.shape(BlockModelTest.TOP_SLAB, 0, 2, 1);
		for (double height : new double[]{0.6, 1.1}) {
			assertFalse(search(step, height, new Point(0, 1, 1), new Point(0, 2, 2)).reached(),
					"stepped up out of a sneak cell at step height " + height);
		}
		// A gap: a 1-block pit at z 2.
		var gap = new Grid(0, 3).set(Cell.OPEN, 0, 0, 2, 0, 0, 2);
		var jumped = search(gap, Pace.SPRINT, 0.6, new Point(0, 1, 1), new Point(0, 1, 3));
		assertTrue(jumped.reached());
		assertTrue(List.of(jumped.moves()).contains(PathMove.GAP_JUMP));
		gap.shape(BlockModelTest.TOP_SLAB, 0, 2, 1);
		assertFalse(search(gap, Pace.SPRINT, 0.6, new Point(0, 1, 1), new Point(0, 1, 3)).reached(),
				"jumped a gap out of a sneak cell");
		// A door at z 2, its open leaf on its east face.
		var door = new Grid(0, 3).door(BlockModelTest.DOOR_EAST, 0, 1, 2);
		assertTrue(search(door, PathRule.ANY, new Point(0, 1, 1), new Point(0, 1, 3)).reached());
		door.shape(BlockModelTest.TOP_SLAB, 0, 2, 1);
		assertFalse(search(door, PathRule.ANY, new Point(0, 1, 1), new Point(0, 1, 3)).reached(),
				"through a door out of a sneak cell");
		// A door at z 1, then a sneak cell at z 2: no move from the door into it.
		var doorFirst = new Grid(0, 3).door(BlockModelTest.DOOR_EAST, 0, 1, 1);
		assertTrue(search(doorFirst, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 3)).reached());
		doorFirst.shape(BlockModelTest.TOP_SLAB, 0, 2, 2);
		assertFalse(search(doorFirst, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 3)).reached(),
				"from a door into a sneak cell");
		assertFalse(search(doorFirst, PathRule.ANY, new Point(0, 1, 3), new Point(0, 1, 0)).reached(),
				"from a sneak cell into a door");
		// Diagonals: a sneak cell in the middle of a room, entered and left straight.
		var room = new Grid(2, 2).shape(BlockModelTest.TOP_SLAB, 1, 2, 1);
		var cell = new Point(1, 1, 1);
		var corners = List.of(new Point(0, 1, 0), new Point(2, 1, 0), new Point(0, 1, 2), new Point(2, 1, 2));
		for (var corner : corners) {
			var into = search(room, PathRule.ANY, corner, cell);
			assertTrue(into.reached());
			assertEquals(PathMove.SNEAK, into.moves()[into.size() - 1]);
			assertCrossedOnlyThrough(into, cell, 0);
			var out = search(room, PathRule.ANY, cell, corner);
			assertTrue(out.reached());
			assertEquals(PathMove.WALK, out.moves()[1]);
			assertCrossedOnlyThrough(out, cell, 0);
		}
	}

	// Story 7.10: a start or goal in a climbable column settles to its foot.

	/**
	 * A field with a full floor and a climbable column at (0, 0) from y 1 to
	 * {@code height}.
	 */
	private static Grid ladderColumn(int height) {
		return new Grid(5, 5).climb(0, 1, 0, 0, height, 0);
	}

	@Test
	void aStartOnALadderOrVineSettlesToItsFoot() {
		// The same generic climbable column at heights 5 and 6, mirroring the
		// matrix's ladder- and vine-start rows: the feet land on the floor at the
		// foot. The fake grid cannot tell materials apart; the ladder-vs-vine
		// reading is covered by PathFinderIT and PathWalkerIT's vine slide IT.
		for (int height : new int[]{5, 6}) {
			var result = search(ladderColumn(height), PathRule.ANY, new Point(0, height, 0), new Point(5, 1, 5));
			assertTrue(result.reached(), height + "-high column: not reached: " + points(result));
			assertEquals(new Point(0, 1, 0), points(result).getFirst(), height + "-high column: not at the foot");
		}
	}

	@Test
	void aShortColumnSettlesDownTheLadderThenDrops() {
		// The ladder occupies y 3..6 with air at y 1 and 2 over the floor at y 0: the
		// start at the top slides down the ladder to y 2, then drops to the floor.
		var grid = new Grid(5, 5).climb(0, 3, 0, 0, 6, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 6, 0), new Point(5, 1, 5));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(new Point(0, 1, 0), points(result).getFirst(), "start not settled to the floor");
	}

	@Test
	void airWithNoLadderStillSettlesNothingAndGivesAPartialPath() {
		// Feet in air 5 above the floor, not climbable: unchanged, so unreachable.
		var result = search(new Grid(5, 5), PathRule.ANY, new Point(0, 5, 0), new Point(5, 1, 5));
		assertFalse(result.reached(), "the airborne start reached the goal: " + points(result));
		assertEquals(new Point(0, 5, 0), points(result).getFirst(), "the start was settled");
	}

	@Test
	void aGoalOnALadderIsSettledToItsFoot() {
		var result = search(ladderColumn(5), PathRule.ANY, new Point(5, 1, 5), new Point(0, 5, 0));
		assertTrue(result.reached(), "goal not reached: " + points(result));
		assertEquals(new Point(0, 1, 0), last(result), "goal not settled to the foot");
	}

	@Test
	void aRuleThatOverridesALadderIsNotClimbedDown() {
		// The start block overridden OPEN: no longer climbable, so no settle, partial.
		var rule = passages(Map.of(new Point(0, 5, 0), Passage.OPEN));
		var result = search(ladderColumn(5), covering(0, 0, 0, 5, 10, 5), rule, new Point(0, 5, 0), new Point(5, 1, 5));
		assertFalse(result.reached(), "an OPEN override was still slid down: " + points(result));
		assertEquals(new Point(0, 5, 0), points(result).getFirst(), "the override changed the settle");
	}

	// Story 7.18: post cells and post moves.

	/** A fence post's footprint: 6/16 to 10/16 of the block, full height. */
	private static final BlockModel.Footprint FENCE = new BlockModel.Footprint(6 / 16.0, 10 / 16.0, 6 / 16.0,
			10 / 16.0);

	/**
	 * The Camion's wall to the waist: post and arm from the block's z 0 to 12/16.
	 */
	private static final BlockModel.Footprint WALL_FEET = new BlockModel.Footprint(0.25, 0.75, 0, 12 / 16.0);

	/** Its arm above: from the block's z 6/16 to 12/16. */
	private static final BlockModel.Footprint WALL_HEAD = new BlockModel.Footprint(0.25, 0.75, 6 / 16.0, 12 / 16.0);

	@Test
	void aBodyPassesWallPostsLeaningOverTheVoid() {
		// A 1-wide ledge along x at z 0, void beyond; the wall's posts stand on it.
		var ledge = voidLedge();
		var from = new Point(0, 1, 0);
		var to = new Point(2, 1, 0);
		for (var pace : Pace.values()) {
			var result = search(ledge, pace, 0.6, from, to);
			assertTrue(result.reached(), pace + ": not reached: " + points(result));
			assertEquals(List.of(from, new Point(1, 1, 0), to), points(result), pace.toString());
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK), List.of(result.moves()),
					pace.toString());
			assertEquals(2 * walk(pace), result.cost(), 1e-9, pace + ": not two walks at the pace");
		}
	}

	@Test
	void aBodyPassesALoneFencePostBesideIt() {
		// A 1-high fence post in an open field: walked through, never stood on.
		var grid = new Grid(4, 1).post(2, 1, 0, FENCE);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertAdjacent(result);
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
		assertEquals(4, result.cost(), 1e-9, "post moves are not walks at the pace");
		assertFalse(search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(2, 2, 0)).reached(),
				"stood on top of a fence post");
	}

	@Test
	void theBodyPassesTheOpenCellBetweenTwoPosts() {
		// Two 2-high fence posts a block apart: through them, and the open cell.
		var grid = new Grid(4, 1).post(1, 1, 0, FENCE).post(1, 2, 0, FENCE).post(3, 1, 0, FENCE).post(3, 2, 0, FENCE);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertEquals(4, result.cost(), 1e-9);
	}

	@Test
	void aPostWithNoRoomBesideItStillBlocks() {
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 2);
		// A 1-wide corridor along z: no side column to lean into past the fence.
		var corridor = new Grid(0, 2).post(0, 1, 1, FENCE).post(0, 2, 1, FENCE);
		assertFalse(search(corridor, PathRule.ANY, from, to).reached(), "passed a fence in a 1-wide corridor");
		// A blocked column (a fence gate) blocks the same way.
		assertFalse(search(new Grid(0, 2).set(Cell.BLOCKED, 0, 1, 1, 0, 2, 1), PathRule.ANY, from, to).reached());
		// Neither: walked.
		assertTrue(search(new Grid(0, 2), PathRule.ANY, from, to).reached());
	}

	@Test
	void aPostMoveNeedsRoomTheRuleAllows() {
		// The post beside void: the body leans over it, only if the rule allows.
		var grid = new Grid(4, 1).set(Cell.OPEN, 0, 0, 1, 4, 0, 1).post(2, 1, 0, FENCE).post(2, 2, 0, FENCE);
		var from = new Point(0, 1, 0);
		var to = new Point(4, 1, 0);
		assertTrue(search(grid, PathRule.ANY, from, to).reached(), "not reached with the void open");
		var refused = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return !(x == 2 && y == 1 && z == 1);
			}
		};
		assertFalse(search(grid, refused, from, to).reached(), "leaned into a cell the rule refuses");
	}

	@Test
	void aFloorOverrideIsAFullFootprintPastAPost() {
		// The ledge, but the post's floor block is a thin pane post: its own
		// footprint is too narrow for the body to keep the floor beside the wall.
		var grid = new Grid(6, 1).set(Cell.OPEN, 0, 0, 1, 6, 0, 1).shape(BlockModelTest.PANE_POST, 1, 0, 0)
				.post(1, 1, 0, WALL_FEET).post(1, 2, 0, WALL_HEAD);
		var from = new Point(0, 1, 0);
		var to = new Point(1, 1, 0);
		assertFalse(search(grid, covering(6, 1), PathRule.ANY, from, to).reached(), "balanced on a pane post's floor");
		var floored = search(grid, covering(6, 1), passages(Map.of(new Point(1, 0, 0), Passage.FLOOR)), from, to);
		assertTrue(floored.reached(), "the FLOOR override left no gap: " + points(floored));
		assertEquals(List.of(from, to), points(floored));
	}

	@Test
	void theBodyPassesTwoLedgePostsOneApart() {
		// The void ledge, posts at x 2 and x 4 and the open cell x 3 between:
		// the path runs straight through all three, every move a walk.
		var ledge = new Grid(6, 2).set(Cell.OPEN, 0, 0, 1, 6, 0, 2);
		for (int x : new int[]{2, 4}) {
			ledge.post(x, 1, 0, WALL_FEET).post(x, 2, 0, WALL_HEAD);
		}
		var from = new Point(0, 1, 0);
		var to = new Point(6, 1, 0);
		var result = search(ledge, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not reached between two posts: " + points(result));
		assertEquals(List.of(from, new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0), new Point(4, 1, 0),
				new Point(5, 1, 0), to), points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK,
				PathMove.WALK), List.of(result.moves()));
		assertEquals(6, result.cost(), 1e-9, "post moves are not walks at the pace");
	}

	@Test
	void theBodyPassesAMirroredLedgePostOnSideMinusOne() {
		// The Camion ledge mirrored: the void to the north (z -1, -2) and the
		// wall's arms to the south, so only side -1 is open and the pass holds.
		var feet = new BlockModel.Footprint(0.25, 0.75, 4 / 16.0, 1);
		var head = new BlockModel.Footprint(0.25, 0.75, 4 / 16.0, 10 / 16.0);
		var ledge = new Grid(0, -2, 0, 6, 0).set(Cell.OPEN, 0, 0, -2, 6, 0, -1);
		for (int x : new int[]{1, 2}) {
			ledge.post(x, 1, 0, feet).post(x, 2, 0, head);
		}
		var from = new Point(0, 1, 0);
		var to = new Point(2, 1, 0);
		var result = search(ledge, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not passed on side -1: " + points(result));
		assertEquals(List.of(from, new Point(1, 1, 0), to), points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK), List.of(result.moves()));
		assertEquals(2, result.cost(), 1e-9);
	}

	@Test
	void theBodyPassesLedgePostsOnARunAlongZ() {
		// The same ledge along z at x 0, void to the east: the run passes the
		// posts leaning west over it, the move never turning at one.
		var ledge = new Grid(2, 6).set(Cell.OPEN, 1, 0, 0, 2, 0, 6);
		for (int z : new int[]{1, 2}) {
			ledge.post(0, 1, z, new BlockModel.Footprint(0, 12 / 16.0, 0.25, 0.75)).post(0, 2, z,
					new BlockModel.Footprint(0, 12 / 16.0, 6 / 16.0, 10 / 16.0));
		}
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 3);
		var result = search(ledge, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not passed on a run along z: " + points(result));
		assertEquals(List.of(from, new Point(0, 1, 1), new Point(0, 1, 2), to), points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK), List.of(result.moves()));
		assertEquals(3, result.cost(), 1e-9);
	}

	@Test
	void aStartAndAGoalOnALowFenceStayAtTheirLevel() {
		// A 1-high fence is a post cell with an open head: settled at its own
		// level, never lifted on top nor dropped, and reached from the field.
		var grid = new Grid(4, 1).post(2, 1, 0, FENCE);
		var on = new Point(2, 1, 0);
		var out = search(grid, PathRule.ANY, on, new Point(4, 1, 0));
		assertTrue(out.reached(), "a start on a fence reached nothing: " + points(out));
		assertEquals(List.of(on, new Point(3, 1, 0), new Point(4, 1, 0)), points(out));
		var in = search(grid, PathRule.ANY, new Point(0, 1, 0), on);
		assertTrue(in.reached(), "a fence as a goal was not reached: " + points(in));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), on), points(in));
	}

	@Test
	void noDiagonalMoveEntersAPostCell() {
		// A fence at x 1, z 1, its four straight neighbours blocked: the only
		// move that would reach it from (0, 1, 0) is a diagonal, which never takes it.
		var grid = new Grid(2, 2).solid(0, 1, 1, 0, 2, 1).solid(2, 1, 1, 2, 2, 1).set(Cell.BLOCKED, 1, 1, 0, 1, 1, 0)
				.set(Cell.BLOCKED, 1, 1, 2, 1, 2, 2).post(1, 1, 1, FENCE);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(1, 1, 1));
		assertFalse(result.reached(), "a diagonal entered a post cell: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0)), points(result));
	}

	@Test
	void noStepUpEntersAPostCell() {
		// A post cell one block above the body, on a single block the step would
		// cross: the plain block is stepped onto, the post never is.
		var stepped = new Grid(0, 4).solid(0, 1, 2, 0, 1, 2);
		var control = search(stepped, PathRule.ANY, new Point(0, 1, 1), new Point(0, 2, 2));
		assertTrue(control.reached(), "the plain step is not taken: " + points(control));
		assertEquals(List.of(new Point(0, 1, 1), new Point(0, 2, 2)), points(control));
		stepped.post(0, 2, 2, FENCE);
		var result = search(stepped, PathRule.ANY, new Point(0, 1, 1), new Point(0, 2, 2));
		assertFalse(result.reached(), "stepped up into a post cell: " + points(result));
		assertFalse(points(result).contains(new Point(0, 2, 2)), "stepped up into a post cell: " + points(result));
	}

	@Test
	void noDropEntersAPostCell() {
		// A post cell one below the ledge's edge, over its own floor: the plain
		// drop is taken, the one landing on the post is not.
		var drop = new Grid(0, 4).solid(0, 1, 0, 0, 1, 2);
		var control = search(drop, PathRule.ANY, new Point(0, 2, 2), new Point(0, 1, 3));
		assertTrue(control.reached(), "the plain drop is not taken: " + points(control));
		assertEquals(List.of(new Point(0, 2, 2), new Point(0, 1, 3)), points(control));
		assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(control.moves()));
		drop.post(0, 1, 3, FENCE);
		var result = search(drop, PathRule.ANY, new Point(0, 2, 2), new Point(0, 1, 3));
		assertFalse(result.reached(), "dropped into a post cell: " + points(result));
		assertFalse(points(result).contains(new Point(0, 1, 3)), "dropped into a post cell: " + points(result));
	}

	@Test
	void noGapJumpEntersAPostCell() {
		// A post cell landing one block past a 1-block gap: 7.4's plain gap is never
		// taken into it, its column asks for air at the body's feet. Story 7.16's
		// Package A6 lands a parkour hop there instead, in the band the fence leaves
		// toward the take-off (see aHopLandsBesideAPostAndWalksTheStripOn).
		var gap = new Grid(0, 4).set(Cell.OPEN, 0, 0, 2, 0, 0, 2);
		var control = search(gap, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 3));
		assertTrue(control.reached(), "the plain gap is not jumped: " + points(control));
		assertEquals(List.of(new Point(0, 1, 0), new Point(0, 1, 1), new Point(0, 1, 3)), points(control));
		assertEquals(PathMove.GAP_JUMP, control.moves()[2]);
		gap.post(0, 1, 3, FENCE);
		var result = search(gap, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 3));
		assertEquals(List.of(), gapJumps(result), "a gap jump into a post cell: " + List.of(result.moves()));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.PARKOUR), List.of(result.moves()),
				"the band beside the post was not landed: " + points(result) + " " + List.of(result.moves()));
	}

	@Test
	void aPostUnderTheSideColumnRefusesTheMove() {
		// The void ledge, but a fence stands in the side column one below it:
		// 1.5 high, it pokes into the feet layer the body leans through.
		var ledge = new Grid(6, 2).set(Cell.OPEN, 0, 0, 1, 6, 0, 2);
		for (int x : new int[]{1, 2}) {
			ledge.post(x, 1, 0, WALL_FEET).post(x, 2, 0, WALL_HEAD);
		}
		var from = new Point(0, 1, 0);
		var to = new Point(2, 1, 0);
		assertTrue(search(ledge, PathRule.ANY, from, to).reached(), "the plain ledge is not passed");
		assertFalse(search(ledge.post(2, 0, 1, FENCE), PathRule.ANY, from, to).reached(),
				"passed with a post under the side column");
	}

	@Test
	void aPathDoesNotTurnAtAPostCell() {
		// A fence at (1, 1, 1) with a legal side on both its axes: walked into
		// along x, (1, 1, 2) is only reachable by turning at it, which never happens.
		var grid = new Grid(0, 1, 0, 1, 2).set(Cell.OPEN, 0, 0, 2, 0, 0, 2).post(1, 1, 1, FENCE);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 1), new Point(1, 1, 2));
		assertFalse(result.reached(), "the path turned at a post cell: " + points(result));
		assertFalse(points(result).contains(new Point(1, 1, 2)), "the path turned at a post cell: " + points(result));
	}

	@Test
	void aPostMoveKeepsTheSideTheBodyCameInOn() {
		// A 1-wide ledge along x, a post at x 4, a wall in the void column beside the
		// cell before it (on -1) and one beside the post itself (on +1). The body
		// enters the post on +1; -1 is the only side the next cell offers, and a path
		// does not switch sides inside a post cell, so the ledge ends at the post.
		var ledge = new Grid(0, -1, 0, 6, 1).set(Cell.OPEN, 0, 0, -1, 6, 0, -1).set(Cell.OPEN, 0, 0, 1, 6, 0, 1)
				.post(4, 1, 0, FENCE).post(3, 1, -1, FENCE).post(5, 1, 1, FENCE);
		var from = new Point(0, 1, 0);
		var to = new Point(6, 1, 0);
		var switched = search(ledge, PathRule.ANY, from, to);
		assertFalse(switched.reached(), "the path switched sides inside the post: " + points(switched));
		// The wall beside the post taken away: the whole run is walked past it, on +1.
		var result = search(ledge.set(Cell.OPEN, 5, 1, 1, 5, 1, 1), PathRule.ANY, from, to);
		assertTrue(result.reached(), "not passed with one side left open: " + points(result));
		assertEquals(List.of(from, new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0), new Point(4, 1, 0),
				new Point(5, 1, 0), to), points(result));
		assertEquals(6, result.cost(), 1e-9, "post moves are not walks at the pace");
	}

	/**
	 * The Camion's ledge: 1 wide along x at z 0, void north (z 1 and 2), a wall
	 * post 2 high at x 1 and x 2 leaning over it, its gap 1.05 to 1.25 on z.
	 */
	private static Grid voidLedge() {
		var ledge = new Grid(6, 2).set(Cell.OPEN, 0, 0, 1, 6, 0, 2);
		for (int x : new int[]{1, 2}) {
			ledge.post(x, 1, 0, WALL_FEET).post(x, 2, 0, WALL_HEAD);
		}
		return ledge;
	}

	@Test
	void aBodyStandingInTheGapBesideAPostStartsOnTheLedge() {
		// The body's centre stands in the void column, 0.15 past the ledge's face, on
		// its floor top: its box still rests on the ledge beside the post, so the path
		// starts there, not over the void it leans on.
		var result = search(voidLedge(), PathRule.ANY, 1.5, 1.0, 1.15, new Point(3, 1, 0));
		assertTrue(result.reached(), "the gap start reached nothing: " + points(result));
		assertEquals(List.of(new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0)), points(result));
	}

	@Test
	void aGoalInTheGapBesideAPostEndsOnTheLedge() {
		// The same position as a goal: the path ends on the ledge, in the post cell the
		// body leans against.
		var result = search(voidLedge(), PathRule.ANY, new Point(0, 1, 0), 1.5, 1.0, 1.15);
		assertTrue(result.reached(), "the gap goal was not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0)), points(result));
	}

	@Test
	void aBodyFallingInTheGapBesideAPostStillDrops() {
		// The same x and z, half a block under the ledge's floor top: the body stands
		// on nothing, so its own column stays the start, and the void leaves nowhere.
		var result = search(voidLedge(), PathRule.ANY, 1.5, 0.5, 1.15, new Point(3, 1, 0));
		assertFalse(result.reached(), "a falling body was stood on the ledge: " + points(result));
		assertEquals(List.of(new Point(1, 0, 1)), points(result));
	}

	// Pane, bar and rod posts (Story 7.16 side job: glass panes, iron bars and end
	// rods are posts too, passed beside through their footprint).

	/**
	 * A north-south pane connected to the panes north and south: 2/16 wide, full
	 * depth.
	 */
	private static final BlockModel.Footprint PANE_NS = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 0, 1);

	/**
	 * An east-west pane connected to the panes east and west: full width, 2/16
	 * deep.
	 */
	private static final BlockModel.Footprint PANE_EW = new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0);

	@Test
	void aBodyWhoseCentreRestsInAPanesCellStartsOnTheFloorBesideIt() {
		// The pane at x 1 runs from a wall to another pane, with a block beside that
		// one: no move leaves its cell.
		var grid = new Grid(5, 5).set(Cell.SOLID, 0, 1, 0, 0, 2, 0).set(Cell.SOLID, 2, 1, 1, 2, 2, 1)
				.post(1, 1, 0, PANE_EW).post(2, 1, 0, PANE_EW);
		var result = search(grid, PathRule.ANY, 1.44, 1.0, 0.96, new Point(1, 1, 3));
		assertTrue(result.reached(), "the start in the pane's cell reached nothing: " + points(result));
		assertEquals(new Point(1, 1, 1), points(result).getFirst());
	}

	@Test
	void aBodyAlreadyNearestAnUnreachableGoalStaysInItsOwnCell() {
		// The same place in its cell, with moves to leave it: one search, whose answer
		// is where the body stands.
		var grid = new Grid(5, 5).set(Cell.SOLID, 1, 1, 0, 1, 6, 0);
		var goal = new Point(1, 7, 0);
		var centred = search(grid, PathRule.ANY, 1.5, 1.0, 1.5, goal);
		var leaning = search(grid, PathRule.ANY, 1.95, 1.0, 1.5, goal);
		assertFalse(leaning.reached(), "the pillar's top was reached: " + points(leaning));
		assertEquals(List.of(new Point(1, 1, 1)), points(leaning));
		assertEquals(centred.expanded(), leaning.expanded(), "expanded nodes");
	}

	/**
	 * An unconnected pane, or iron bars: a 2/16 square in the middle of the block.
	 */
	private static final BlockModel.Footprint PANE_POST = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 7 / 16.0,
			9 / 16.0);

	/**
	 * A vertical end rod: a 4/16 square in the middle of the block, full height.
	 */
	private static final BlockModel.Footprint ROD_UP = new BlockModel.Footprint(6 / 16.0, 10 / 16.0, 6 / 16.0,
			10 / 16.0);

	/** An end rod facing east or west: full width along x, 4/16 across z. */
	private static final BlockModel.Footprint ROD_EAST = new BlockModel.Footprint(0, 1, 6 / 16.0, 10 / 16.0);

	@Test
	void aBodyWalksAlongAPaneStripWithoutStandingOnIt() {
		// A 1-wide ledge along z at x 0, void to the east, a 2-high north-south pane
		// strip at z 1 to 6: the body walks the strip leaning over the void, feet on
		// the ledge, never on top of the panes.
		var ledge = new Grid(2, 8).set(Cell.OPEN, 1, 0, 0, 2, 0, 8);
		for (int z = 1; z <= 6; z++) {
			ledge.post(0, 1, z, PANE_NS).post(0, 2, z, PANE_NS);
		}
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 7);
		var result = search(ledge, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not walked along the pane strip: " + points(result));
		assertAdjacent(result);
		assertEquals(List.of(from, new Point(0, 1, 1), new Point(0, 1, 2), new Point(0, 1, 3), new Point(0, 1, 4),
				new Point(0, 1, 5), new Point(0, 1, 6), to), points(result));
		assertEquals(7, result.cost(), 1e-9, "post moves are not walks at the pace");
		for (var p : points(result)) {
			assertEquals(1, p.y, "stood on or in the pane strip: " + p);
		}
	}

	@Test
	void aConnectedPaneStripAcrossTheWayIsNotPassed() {
		// A 3-wide corridor along z, closed at z 3 by east-west panes connected along
		// x: a move along z through them has no gap on either side of the panes.
		var corridor = new Grid(2, 6);
		for (int x = 0; x <= 2; x++) {
			corridor.post(x, 1, 3, PANE_EW).post(x, 2, 3, PANE_EW);
		}
		var from = new Point(1, 1, 0);
		var to = new Point(1, 1, 6);
		var result = search(corridor, PathRule.ANY, from, to);
		assertFalse(result.reached(), "passed through a connected pane strip: " + points(result));
		assertTrue(search(new Grid(2, 6), PathRule.ANY, from, to).reached(), "the open corridor is not walked");
	}

	@Test
	void anUnconnectedPaneOrIronBarsPostIsPassedBeside() {
		// An unconnected pane post (iron bars share its footprint): passed beside
		// like a fence post, its cell walked through, never stood on.
		var grid = new Grid(4, 1).post(2, 1, 0, PANE_POST).post(2, 2, 0, PANE_POST);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertAdjacent(result);
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
		assertEquals(4, result.cost(), 1e-9, "post moves are not walks at the pace");
	}

	@Test
	void aVerticalEndRodIsPassedBeside() {
		// A vertical end rod, full height: passed beside along x, never on its top.
		var grid = new Grid(4, 1).post(2, 1, 0, ROD_UP).post(2, 2, 0, ROD_UP);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
	}

	@Test
	void aHorizontalEndRodIsWalkedAlongItsAxisNotAcrossIt() {
		// An east-facing rod is a band across z: a body walks past it along x, its
		// axis, but no move along z crosses it, not even in a 1-wide corridor.
		var ledge = new Grid(4, 1).post(2, 1, 0, ROD_EAST);
		var result = search(ledge, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not walked past along its axis: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
		var corridor = new Grid(0, 2).post(0, 1, 1, ROD_EAST);
		assertFalse(search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 2)).reached(),
				"crossed an east-facing rod along z");
	}

	@Test
	void noPathStandsOnTopOfAPaneStrip() {
		// A 2-high north-south pane strip across a 1-wide ledge: the top of the panes,
		// feet at y 3, has no floor, so no path stands there.
		var grid = new Grid(4, 1).post(2, 1, 0, PANE_NS).post(2, 2, 0, PANE_NS);
		assertFalse(search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(2, 3, 0)).reached(),
				"stood on top of a pane strip");
		var across = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		for (var p : points(across)) {
			assertFalse(p.x == 2 && p.y != 1, "a path point on or in the pane strip: " + p);
		}
	}

	// Posts 2 (Story 7.16 side job: copper bars, lightning rods and chains are
	// posts too, read by their Bukkit tags in BlockModel.read).

	/**
	 * An iron or copper chain column: a 13/32 square in the middle of the block.
	 */
	private static final BlockModel.Footprint CHAIN_COLUMN = new BlockModel.Footprint(6.5 / 16, 9.5 / 16, 6.5 / 16,
			9.5 / 16);

	/** A chain lying along z: the chain's band, full depth. */
	private static final BlockModel.Footprint CHAIN_NS = new BlockModel.Footprint(6.5 / 16, 9.5 / 16, 0, 1);

	/** A chain lying along x: the chain's band, full width. */
	private static final BlockModel.Footprint CHAIN_EW = new BlockModel.Footprint(0, 1, 6.5 / 16, 9.5 / 16);

	@Test
	void aCopperBarColumnStripIsWalkedAlongWithoutStandingOnIt() {
		// A strip of unconnected copper bars: the pane post's 2/16 square, full height
		// (a connected bar is the north-south pane's band): the body walks the ledge
		// through every bar cell, never on top of the strip.
		var ledge = new Grid(2, 8).set(Cell.OPEN, 1, 0, 0, 2, 0, 8);
		for (int z = 1; z <= 6; z++) {
			ledge.post(0, 1, z, PANE_POST).post(0, 2, z, PANE_POST);
		}
		var from = new Point(0, 1, 0);
		var to = new Point(0, 1, 7);
		var result = search(ledge, PathRule.ANY, from, to);
		assertTrue(result.reached(), "not walked along the bar strip: " + points(result));
		assertAdjacent(result);
		assertEquals(List.of(from, new Point(0, 1, 1), new Point(0, 1, 2), new Point(0, 1, 3), new Point(0, 1, 4),
				new Point(0, 1, 5), new Point(0, 1, 6), to), points(result));
		assertEquals(7, result.cost(), 1e-9, "post moves are not walks at the pace");
		for (var p : points(result)) {
			assertEquals(1, p.y, "stood on or in the bar strip: " + p);
		}
	}

	@Test
	void aVerticalChainIsPassedBeside() {
		// A chain column: passed beside like a fence post, its cell walked through,
		// its top never stood on.
		var grid = new Grid(4, 1).post(2, 1, 0, CHAIN_COLUMN).post(2, 2, 0, CHAIN_COLUMN);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
		for (var p : points(result)) {
			assertFalse(p.x == 2 && p.y != 1, "stood on the chain: " + p);
		}
	}

	@Test
	void aHorizontalChainIsWalkedAlongItsAxisNotAcrossIt() {
		// A chain lying along z is the pane strip's shape: walked along its axis the
		// same way, beside its band through every cell, never on top.
		var ledge = new Grid(2, 8).set(Cell.OPEN, 1, 0, 0, 2, 0, 8);
		for (int z = 1; z <= 6; z++) {
			ledge.post(0, 1, z, CHAIN_NS).post(0, 2, z, CHAIN_NS);
		}
		var along = search(ledge, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 7));
		assertTrue(along.reached(), "not walked past along its axis: " + points(along));
		for (var p : points(along)) {
			assertEquals(1, p.y, "stood on or in the chain: " + p);
		}
		// And no move crosses a band along its width, in either lying direction, not
		// even in a 1-wide corridor.
		assertFalse(search(new Grid(2, 0).post(1, 1, 0, CHAIN_NS), PathRule.ANY, new Point(0, 1, 0), new Point(2, 1, 0))
				.reached(), "crossed a z-axis chain along x");
		assertFalse(search(new Grid(0, 2).post(0, 1, 1, CHAIN_EW), PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 2))
				.reached(), "crossed an x-axis chain along z");
	}

	@Test
	void aLightningRodIsPassedBesideLikeAnEndRod() {
		// Every lightning rod, in every oxidation state: the end rod's footprints to
		// the
		// pixel (a vertical one the 4/16 column, a horizontal one the centred band), so
		// it is passed beside in both, and no move along z crosses the band.
		var column = new Grid(4, 1).post(2, 1, 0, ROD_UP).post(2, 2, 0, ROD_UP);
		var result = search(column, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertTrue(result.reached(), "not reached past a lightning rod: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(4, 1, 0)), points(result));
		assertCrossedOnlyThrough(result, new Point(2, 1, 0), 0);
		for (var p : points(result)) {
			assertFalse(p.x == 2 && p.y != 1, "stood on the lightning rod: " + p);
		}
		var corridor = new Grid(0, 2).post(0, 1, 1, ROD_EAST);
		assertFalse(search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 2)).reached(),
				"crossed an east-facing lightning rod along z");
	}

	// Story 7.14: climb cells, climb moves and their costs.

	/** The walk cost of one block at a pace: its ground speed in the time model. */
	private static double walk(Pace pace) {
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / ground(pace);
	}

	/**
	 * A pace's measured ground speed: walking, sprinting, or — Story 7.16's PF-2 —
	 * plain sprinting at {@link Pace#FASTEST} too, since a walked block costs the
	 * chain only where the route actually chain-jumps it (see
	 * {@link #chainWalk()}), and the search prices every other block of a FASTEST
	 * run at its sprint.
	 */
	private static double ground(Pace pace) {
		return pace == Pace.WALK
				? AStarSearch.WALK_SPEED
				: pace == Pace.SPRINT ? AStarSearch.SPRINT_SPEED : AStarSearch.SPRINT_SPEED;
	}

	/**
	 * The cost of one block walked on a chain-jumped straight stretch: the stride
	 * {@link Pace#FASTEST} runs a long, flat, clear line at ({@code
	 * AStarSearch}'s {@code CHAIN_SPEED}), measured by {@code ParkourReachIT}'s
	 * {@code run-fastest} row (Story 7.16's PF-2).
	 */
	private static double chainWalk() {
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / AStarSearch.CHAIN_SPEED;
	}

	/**
	 * The cost of dropping {@code drop} blocks off an edge: the walked fall's
	 * ticks, 13, 15 and 17 for one, two and three ({@code ParkourReachIT}, both
	 * paces), and on a diagonal the extra half-block of box crossed at the pace's
	 * ground speed (Story 7.16's P2).
	 */
	private static double dropCost(int drop, boolean diagonal, Pace pace) {
		return AStarSearch.DROP_TICKS[drop - 1] * AStarSearch.TICK
				+ (diagonal ? (AStarSearch.DIAGONAL_COST - 1) * walk(pace) : 0);
	}

	/**
	 * A wall 2 thick along z at x 4..5, {@code height} high, over a floor at y 0,
	 * with a ladder column against its west face at x 3 from y 1 to y
	 * {@code height}: its leaf faces the wall, the field west of it is open to x 0,
	 * and the wall top is standable one above the wall.
	 */
	private static Grid ladderWall(int height) {
		return new Grid(5, 0).solid(4, 1, 0, 5, height, 0).ladder(3, 1, height, 0, BlockModel.EAST);
	}

	/**
	 * The same wall with a vine column attached to it (a vine has no box to block).
	 */
	private static Grid vineWall(int height) {
		return new Grid(5, 0).solid(4, 1, 0, 5, height, 0).vine(3, 1, height, 0, BlockModel.EAST);
	}

	/**
	 * Every move along a column of a path: each rise or fall between its cells, and
	 * every rise out of one, is {@link PathMove#CLIMB}. Same-level entries and
	 * exits and drops off a floored foot cell pass unchecked.
	 */
	private static void assertClimbedColumn(AStarSearch.Result result, int x, int z) {
		for (int i = 1; i < result.size(); i++) {
			var from = new Point(result.xs()[i - 1], result.ys()[i - 1], result.zs()[i - 1]);
			var to = new Point(result.xs()[i], result.ys()[i], result.zs()[i]);
			if (to.y == from.y || to.y < from.y && (to.x != x || to.z != z)) {
				// A same-level move into or out of the column, or a drop off a floored
				// foot: no climb along the column is crossed.
				continue;
			}
			assertEquals(PathMove.CLIMB, result.moves()[i], from + " -> " + to + ": not a climb");
		}
	}

	@Test
	void climbsALadderUpOntoTheWallTop() {
		var result = search(ladderWall(5), PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertTrue(result.reached(), "the wall top was not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(3, 2, 0), new Point(3, 3, 0), new Point(3, 4, 0), new Point(3, 5, 0), new Point(4, 6, 0)),
				points(result));
		// The foot cell holds a floor, so a plain walk enters it; every point above it,
		// and the rise out onto the wall top, is a climb.
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(result.moves()));
	}

	@Test
	void climbsUpAndDownAVineColumn() {
		var grid = vineWall(5);
		var ground = new Point(0, 1, 0);
		var top = new Point(4, 6, 0);
		var up = search(grid, PathRule.ANY, ground, top);
		assertTrue(up.reached(), "the vine was not climbed up: " + points(up));
		assertEquals(List.of(ground, new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0), new Point(3, 2, 0),
				new Point(3, 3, 0), new Point(3, 4, 0), new Point(3, 5, 0), top), points(up));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(up.moves()));
		var down = search(grid, PathRule.ANY, top, ground);
		assertTrue(down.reached(), "the vine was not come down: " + points(down));
		// The column is entered from the floor beside its top, slid one rung, then left
		// for the fall Story 7.15's decision prefers: three blocks to the ground cost
		// less than sliding the rest of the way down, and cost no damage.
		assertEquals(
				List.of(top, new Point(3, 5, 0), new Point(3, 4, 0), new Point(2, 1, 0), new Point(1, 1, 0), ground),
				points(down));
		assertEquals(
				List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(down.moves()));
		for (var result : List.of(up, down)) {
			assertClimbedColumn(result, 3, 0);
		}
		assertFalse(List.of(up.moves()).contains(PathMove.DROP), "the way up fell");
		// The fall never takes the column: no point of the path hangs in a rung the
		// body
		// could have held.
		for (var point : points(down)) {
			assertTrue(point.x != 3 || point.y >= 4, "the column was fallen down: " + points(down));
		}
	}

	@Test
	void climbsCostTheirOwnSpeedAtEveryPace() {
		var grid = ladderWall(5);
		var ground = new Point(0, 1, 0);
		var top = new Point(4, 6, 0);
		for (var pace : Pace.values()) {
			var up = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, ground, top);
			assertTrue(up.reached(), pace + ": up not reached: " + points(up));
			assertEquals(3 * walk(pace) + 5 * AStarSearch.CLIMB_UP_COST, up.cost(), 1e-9,
					pace + ": up is not 3 walks and 5 blocks climbed");
			var down = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, top, ground);
			assertTrue(down.reached(), pace + ": down not reached: " + points(down));
			assertEquals(List.of(top, new Point(3, 5, 0), new Point(3, 4, 0), new Point(2, 1, 0), new Point(1, 1, 0),
					ground), points(down), pace + ": the way down");
			// A walk into the column's top and two rungs slid, neither of them scaled by
			// the pace, then a 3-block drop at its measured ticks and two walks out.
			assertEquals(
					AStarSearch.WALK_COST + 2 * AStarSearch.CLIMB_DOWN_COST + dropCost(3, false, pace) + 2 * walk(pace),
					down.cost(), 1e-9, pace + ": down is not a walk, two blocks slid, a drop and two walks");
		}
	}

	@Test
	void stepsFromALedgeIntoTheMiddleOfAColumnAndClimbs() {
		// A ledge at the column's level, halfway up the wall: the body walks it, steps
		// sideways into the column, and climbs the cells above it.
		var grid = ladderWall(5).solid(0, 3, 0, 2, 3, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 4, 0), new Point(4, 6, 0));
		assertTrue(result.reached(), "the mid entry did not reach the top: " + points(result));
		assertEquals(List.of(new Point(0, 4, 0), new Point(1, 4, 0), new Point(2, 4, 0), new Point(3, 4, 0),
				new Point(3, 5, 0), new Point(4, 6, 0)), points(result));
		assertEquals(
				List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB),
				List.of(result.moves()));
		for (var pace : Pace.values()) {
			var at = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, new Point(0, 4, 0), new Point(4, 6, 0));
			assertEquals(2 * walk(pace) + AStarSearch.WALK_COST + 2 * AStarSearch.CLIMB_UP_COST, at.cost(), 1e-9,
					pace + ": entering a column is a walk, then one climb per block");
		}
	}

	@Test
	void aRiseOutOfAColumnIsAClimbNotAStepUp() {
		// The Camion's case: a standable cell one level up beside a climbable column
		// with a floor. The body steps up INTO the column, then rises out of it: the
		// rise is a climb, never a step up, and it costs a climb, not a step.
		var grid = new Grid(5, 0).solid(3, 1, 0, 3, 1, 0).solid(4, 1, 0, 4, 2, 0).vine(3, 2, 3, 0, BlockModel.EAST);
		var result = search(grid, PathRule.ANY, new Point(1, 1, 0), new Point(4, 3, 0));
		assertTrue(result.reached(), "the ledge beside the column was not reached: " + points(result));
		assertEquals(List.of(new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 2, 0), new Point(4, 3, 0)),
				points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.STEP_UP, PathMove.CLIMB), List.of(result.moves()));
		assertEquals(walk(Pace.WALK) + AStarSearch.STEP_UP_COST + AStarSearch.CLIMB_UP_COST, result.cost(), 1e-9);
	}

	@Test
	void aColumnApproachedAcrossItsLeafIsNotUsed() {
		// A ladder nailed to the face of a pillar, its leaf toward the only way in: the
		// body would walk through its planks, so the column stays unused.
		var grid = new Grid(5, 0).solid(1, 1, 0, 1, 2, 0).ladder(2, 1, 5, 0, BlockModel.WEST).solid(3, 5, 0, 3, 5, 0);
		var result = search(grid, PathRule.ANY, new Point(1, 3, 0), new Point(3, 6, 0));
		assertFalse(result.reached(), "the column was entered across its leaf: " + points(result));
		for (var point : points(result)) {
			assertTrue(point.x != 2, "the unused column was walked into: " + points(result));
		}
	}

	@Test
	void aCeilingOverAColumnStopsTheClimbThere() {
		// A solid block over the ladder's top cell: a body no longer fits there, so the
		// column ends one cell below it and the wall top stays out of reach.
		var grid = ladderWall(5).solid(3, 6, 0, 3, 6, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertFalse(result.reached(), "climbed past a blocked head: " + points(result));
		for (var point : points(result)) {
			assertTrue(point.x != 3 || point.y <= 4, "the column was climbed past its head: " + points(result));
		}
	}

	@Test
	void aVineWithNoPressFaceIsNotClimbed() {
		// A hanging vine: climbable, but nothing to press into (only its up face is
		// set), so it is no climb cell. It still settles a start or goal (7.10).
		var grid = new Grid(5, 0).solid(4, 1, 0, 5, 5, 0).climb(3, 1, 0, 3, 5, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertFalse(result.reached(), "a vine with no press face was climbed: " + points(result));
		var settled = search(grid, PathRule.ANY, new Point(3, 5, 0), new Point(0, 1, 0));
		assertEquals(new Point(3, 1, 0), points(settled).getFirst(), "the settle of Story 7.10 changed");
	}

	@Test
	void aRuleThatOverridesAColumnIsNotClimbed() {
		// The middle cell forced OPEN: the override leaves no climbable reading, so the
		// column breaks there.
		var rule = passages(Map.of(new Point(3, 3, 0), Passage.OPEN));
		var result = search(ladderWall(5), covering(5, 0), rule, new Point(0, 1, 0), new Point(4, 6, 0));
		assertFalse(result.reached(), "an overridden column was climbed: " + points(result));
	}

	@Test
	void noDiagonalEntersOrLeavesAColumn() {
		// A vine column, its cells open, with every straight neighbour blocked: the
		// cell beside it is reachable only diagonally, and a climb cell takes no
		// diagonal.
		var grid = new Grid(1, 1, 0, 3, 2).solid(2, 1, 0, 2, 1, 0).solid(1, 1, 1, 1, 1, 1).vine(1, 1, 2, 0,
				BlockModel.EAST);
		var out = search(grid, PathRule.ANY, new Point(1, 1, 0), new Point(2, 1, 1));
		assertFalse(out.reached(), "a climb cell was left diagonally: " + points(out));
		var in = search(grid, PathRule.ANY, new Point(2, 1, 1), new Point(1, 1, 0));
		assertFalse(in.reached(), "a climb cell was entered diagonally: " + points(in));
	}

	@Test
	void reachesAGoalInALadderAtTheEndOfACorridor() {
		// The Story 7.8 case this story closes: a 1-wide corridor closed by a wall with
		// a ladder against it, its leaf ahead of the body walking toward it.
		var corridor = new Grid(4, 0).solid(4, 1, 0, 4, 3, 0).ladder(3, 1, 3, 0, BlockModel.EAST);
		var result = search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(3, 1, 0));
		assertTrue(result.reached(), "the ladder cell was not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0)),
				points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK), List.of(result.moves()));
		var above = search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(3, 3, 0));
		assertTrue(above.reached(), "a goal up the column was not reached: " + points(above));
		assertEquals(new Point(3, 1, 0), last(above), "the ladder goal did not settle to its foot");
	}

	@Test
	void aTrapdoorLeafStillRefusesTheApproach() {
		// The matrix's "not a trapdoor" row: an open trapdoor's edge cell at the end of
		// a 1-wide corridor, its leaf ahead. Only a climbable target is exempt.
		var corridor = new Grid(4, 0).shape(BlockModelTest.DOOR_EAST, 4, 1, 0);
		var result = search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(4, 1, 0));
		assertFalse(result.reached(), "an open trapdoor's leaf was walked into: " + points(result));
		assertEquals(new Point(3, 1, 0), last(result), "the path walked past the refusal");
	}

	@Test
	void noDropFallsIntoOrThroughAColumn() {
		// A 3-high wall, its top one drop from the ground: a body beside the column
		// cannot fall down its rungs, the shaft stops the fall at the first climb cell.
		// It is handed to the column, and Story 7.15's decision takes it off the rung
		// the
		// moment the fall beats sliding: no point of the path hangs in a rung below the
		// one the body entered.
		var grid = ladderWall(3);
		var result = search(grid, PathRule.ANY, new Point(4, 4, 0), new Point(0, 1, 0));
		assertTrue(result.reached(), "the ground was not reached off the wall top: " + points(result));
		assertEquals(List.of(new Point(4, 4, 0), new Point(3, 3, 0), new Point(2, 1, 0), new Point(1, 1, 0),
				new Point(0, 1, 0)), points(result));
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(result.moves()));
		assertClimbedColumn(result, 3, 0);
		for (var point : points(result)) {
			assertTrue(point.x != 3 || point.y == 3, "the column was fallen down: " + points(result));
		}
	}

	// Story 7.14 Package D: the routes the Hangar and the Camion's ladder actually
	// take, which no move of Packages A to C reaches.

	@Test
	void aColumnAboveTheFloorIsEnteredByAJumpFromBelow() {
		// The Camion's ladder: nailed to a wall, its lowest rung one block over the
		// floor, so the body standing under it has the ladder in its head block and no
		// cell of the column to walk into. It jumps up into the rung.
		var grid = new Grid(5, 0).solid(4, 1, 0, 4, 5, 0).ladder(3, 2, 5, 0, BlockModel.EAST);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertTrue(result.reached(), "the wall top over the ladder was not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(3, 2, 0), new Point(3, 3, 0), new Point(3, 4, 0), new Point(3, 5, 0), new Point(4, 6, 0)),
				points(result));
		// Three walks to the cell under the rung, then the column all the way up: the
		// entry is a climb, not a step up, and every rise above it is one too.
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(result.moves()));
		assertClimbedColumn(result, 3, 0);
		for (var pace : Pace.values()) {
			var at = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, new Point(0, 1, 0), new Point(4, 6, 0));
			assertEquals(3 * walk(pace) + AStarSearch.STEP_UP_COST + 4 * AStarSearch.CLIMB_UP_COST, at.cost(), 1e-9,
					pace + ": into the column is a jumped walk, then one climb per block");
		}
	}

	@Test
	void noJumpEntersAColumnHungHigherThanTheHead() {
		// The same ladder with its lowest rung one block higher: no body reaches it
		// from the floor, and the wall top stays out of use.
		var grid = new Grid(5, 0).solid(4, 1, 0, 4, 5, 0).ladder(3, 3, 5, 0, BlockModel.EAST);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertFalse(result.reached(), "a column out of reach was climbed: " + points(result));
		assertEquals(new Point(3, 1, 0), last(result), "the body walked up the wall to the rung");
	}

	@Test
	void aColumnOverAShaftIsEnteredByADiagonalJump() {
		// The Hangar's second ladder: against a wall, its foot above a shaft with no
		// floor in it, so no cell beside the column is standable. From the wall top the
		// body jumps diagonally into the rung, then climbs.
		var grid = new Grid(6, 3).solid(0, 2, 1, 3, 2, 1).ladder(4, 3, 5, 2, BlockModel.EAST).solid(5, 3, 2, 5, 5, 2);
		var result = search(grid, PathRule.ANY, new Point(0, 3, 1), new Point(5, 6, 2));
		assertTrue(result.reached(), "the ladder over the shaft was not reached: " + points(result));
		assertEquals(
				List.of(new Point(0, 3, 1), new Point(1, 3, 1), new Point(2, 3, 1), new Point(3, 3, 1),
						new Point(4, 3, 2), new Point(4, 4, 2), new Point(4, 5, 2), new Point(5, 6, 2)),
				points(result));
		// The diagonal into the column is a climb, and no drop takes the shaft.
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(result.moves()));
		assertFalse(List.of(result.moves()).contains(PathMove.DROP), "the shaft was walked into: " + points(result));
		for (var pace : Pace.values()) {
			var at = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, new Point(0, 3, 1), new Point(5, 6, 2));
			assertEquals(3 * walk(pace) + AStarSearch.STEP_UP_COST + 3 * AStarSearch.CLIMB_UP_COST, at.cost(), 1e-9,
					pace + ": into the column is a jumped diagonal walk, then one climb per block");
		}
	}

	@Test
	void noTopExitFromAColumnStandsOnALeaf() {
		// The hangar's shaft (Vi6ClimbIT): the second ladder's foot hangs over an open
		// trapdoor leaf nailed beside the first ladder's column. The leaf's top edge
		// holds a body walked along it or leapt onto, but a straight top exit steps off
		// the last rung into the column's centre, where the plate reaches nothing: the
		// body falls down the shaft. Only the wall top and the diagonal leap enter it.
		var grid = new Grid(4, 2).solid(3, 1, 0, 3, 3, 0).ladder(3, 1, 3, 1, BlockModel.EAST)
				.shape(BlockModelTest.DOOR_EAST, 2, 3, 1).ladder(2, 4, 5, 1, BlockModel.WEST).solid(1, 4, 1, 1, 5, 1);
		var result = search(grid, PathRule.ANY, new Point(3, 1, 1), new Point(1, 6, 1));
		assertTrue(result.reached(), "the ladder over the leaf was not reached: " + points(result));
		assertEquals(List.of(new Point(3, 1, 1), new Point(3, 2, 1), new Point(3, 3, 1), new Point(3, 4, 0),
				new Point(2, 4, 1), new Point(2, 5, 1), new Point(1, 6, 1)), points(result));
	}

	@Test
	void noDiagonalJumpsIntoAFlooredColumn() {
		// The same ladder with a floor under its foot: the body stands there, so the
		// column is walked into (Story 7.14 Package A) and no diagonal ever enters it.
		var grid = new Grid(6, 3).solid(0, 2, 1, 3, 2, 1).ladder(4, 3, 5, 2, BlockModel.EAST).solid(5, 3, 2, 5, 5, 2)
				.solid(4, 2, 2, 4, 2, 2);
		var result = search(grid, PathRule.ANY, new Point(0, 3, 1), new Point(5, 6, 2));
		assertFalse(result.reached(), "a column was jumped into diagonally: " + points(result));
		for (var point : points(result)) {
			assertTrue(point.x != 4 || point.z != 2, "the floored column was entered: " + points(result));
		}
	}

	@Test
	void noDiagonalJumpsAcrossALadderLeaf() {
		// The same shaft and the same jump, with the ladder's planks toward the body
		// instead of away from it: it would cross them to get in. Both side columns are
		// open, so only the leaf refuses the move.
		var grid = new Grid(6, 3).solid(0, 2, 1, 3, 2, 1).ladder(4, 3, 5, 2, BlockModel.WEST).solid(5, 3, 2, 5, 5, 2);
		var result = search(grid, PathRule.ANY, new Point(0, 3, 1), new Point(5, 6, 2));
		assertFalse(result.reached(), "a ladder was entered across its leaf: " + points(result));
		for (var point : points(result)) {
			assertTrue(point.x != 4 || point.z != 2, "the unused column was walked into: " + points(result));
		}
	}

	@Test
	void aLowFloorAboveAColumnTakesARaisedTopExit() {
		// The Camion's top: the wall beside the ladder's last rung is a bottom slab, a
		// floor half a block high with no cell to stand in at the body's own level. The
		// body climbs to the top of its rung and steps onto the slab one level up.
		var grid = ladderWall(5).shape(BlockModelTest.BOTTOM_SLAB, 4, 6, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 7, 0));
		assertTrue(result.reached(), "the slab over the ladder was not reached: " + points(result));
		assertEquals(List.of(new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0),
				new Point(3, 2, 0), new Point(3, 3, 0), new Point(3, 4, 0), new Point(3, 5, 0), new Point(4, 7, 0)),
				points(result));
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(result.moves()));
		assertClimbedColumn(result, 3, 0);
		assertFalse(List.of(result.moves()).contains(PathMove.STEP_UP),
				"the exit out of a column was a step up: " + points(result));
		for (var pace : Pace.values()) {
			var at = search(grid, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, new Point(0, 1, 0), new Point(4, 7, 0));
			assertEquals(3 * walk(pace) + 5 * AStarSearch.CLIMB_UP_COST + AStarSearch.WALK_COST, at.cost(), 1e-9,
					pace + ": out of a column onto a low floor is a climb and a walk");
		}
	}

	@Test
	void noRaisedTopExitOntoAFullBlock() {
		// The same wall one block taller: the floor beside the column's top is a full
		// block, which is not a step up out of a climb cell and not a top exit either
		// (a body there stands one level above the rung it climbs to).
		var grid = ladderWall(5).solid(4, 6, 0, 4, 6, 0);
		var result = search(grid, PathRule.ANY, new Point(0, 1, 0), new Point(4, 7, 0));
		assertFalse(result.reached(), "a column was left onto a full block above it: " + points(result));
		assertEquals(new Point(3, 5, 0), last(result), "the climb went past the column's top");
	}

	@Test
	void slidesOffTheBottomRungOnlyWhenTheFallIsForbidden() {
		// The Camion's ladder coming back down: its lowest rung hangs a block over the
		// floor, so no cell of the column is left to walk out of, and the column ends
		// by
		// sliding off that rung onto the floor under it. Story 7.15's decision takes
		// the
		// fall off a rung as soon as it beats sliding, so the route which keeps the
		// slide
		// is the one where the rule forbids the body the levels of its own fall.
		var grid = new Grid(5, 0).solid(4, 1, 0, 4, 5, 0).ladder(3, 2, 5, 0, BlockModel.EAST);
		PathRule noFall = (view, x, y, z) -> !(x == 2 && y >= 2 && y <= 4 && z == 0);
		var result = search(grid, noFall, new Point(4, 6, 0), new Point(0, 1, 0));
		assertTrue(result.reached(), "the floor under the rungs was not reached: " + points(result));
		assertEquals(List.of(new Point(4, 6, 0), new Point(3, 5, 0), new Point(3, 4, 0), new Point(3, 3, 0),
				new Point(3, 2, 0), new Point(3, 1, 0), new Point(2, 1, 0), new Point(1, 1, 0), new Point(0, 1, 0)),
				points(result));
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.WALK, PathMove.WALK, PathMove.WALK), List.of(result.moves()));
		assertFalse(List.of(result.moves()).contains(PathMove.DROP),
				"the column was fallen off its last rung: " + points(result));
		assertEquals(new Point(3, 1, 0), points(result).get(5), "the descent does not end on the floor");
		// The same wall and the same ladder with the fall open: the body leaves the
		// column three blocks above the ground, which a rung at a time never matches.
		var dropped = search(grid, PathRule.ANY, new Point(4, 6, 0), new Point(0, 1, 0));
		assertTrue(dropped.reached(), "the ground was not reached off the ladder: " + points(dropped));
		assertEquals(List.of(new Point(4, 6, 0), new Point(3, 5, 0), new Point(3, 4, 0), new Point(2, 1, 0),
				new Point(1, 1, 0), new Point(0, 1, 0)), points(dropped), "the Camion's way down");
		assertEquals(
				List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(dropped.moves()));
		assertClimbedColumn(dropped, 3, 0);
	}

	@Test
	void noGapJumpTakesOffFromAClimbCell() {
		// The Camion probe's wrong route: the body stood on the floor inside a column
		// and made the cell it hung in the take-off of a gap jump. Vanilla keeps a
		// body's horizontal speed down while its feet are in a climbable block, so the
		// leap is never a gap jump from a rung, floored or not. Story 7.16 measured
		// what
		// a rung does offer instead: ParkourReachIT's hang-* rows landed a landing 3
		// cells on only two blocks down and only with the sprint key, so the column is
		// a
		// dead end to a gap jump and a shorter leap to a parkour one: the body climbs
		// the
		// rungs to pay for the wider gap with the fall, and never takes it level.
		var corridor = new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 4);
		var open = search(corridor, PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL);
		assertTrue(open.reached(), "a 2-block gap is not jumped at " + Pace.FASTEST + ": " + points(open));
		assertEquals(1, gapJumps(open).size(), "not one gap jump: " + List.of(open.moves()));
		var grid = corridor.vine(0, 1, 3, 2, BlockModel.EAST);
		var result = search(grid, PathRule.ANY, Pace.FASTEST, GAP_FROM, GAP_GOAL);
		assertFalse(List.of(result.moves()).contains(PathMove.GAP_JUMP),
				"a gap jump took off from a rung: " + List.of(result.moves()));
		assertEquals(List.of(5), parkourJumps(result),
				"the rung was not leapt from: " + points(result) + " " + List.of(result.moves()));
		assertFalse(hops(result, TAKE_OFF, new Point(0, 1, 5)), "a rung was leapt 3 cells on level: " + points(result));
		assertTrue(hops(result, new Point(0, 3, 2), new Point(0, 1, 5)),
				"the rung's leap is not the measured one: " + points(result));
		assertWalkerMakesHop(result, 5, Pace.FASTEST, "the rung's leap: " + points(result));
		// At a walking pace the leap the rung offers does not reach the far side
		// either.
		var walking = search(grid, PathRule.ANY, Pace.WALK, GAP_FROM, GAP_GOAL);
		assertFalse(walking.reached(), "a rung was leapt from at " + Pace.WALK + ": " + points(walking));
	}

	@Test
	void noDiagonalDropPassesAColumn() {
		// The corner's fall, with a vine hanging in it: the diagonal drop refuses a
		// column by name, the way the straight one does, since a vine leaves its own
		// cell open. A body is never landed under leaves it could have held.
		var grid = new Grid(2, 2).solid(0, 1, 0, 0, 3, 0).vine(1, 2, 2, 1, BlockModel.NORTH);
		assertDetour(grid, PathRule.ANY, DROP_FROM, DROP_TO, "a column was fallen past");
		for (var point : points(search(grid, PathRule.ANY, DROP_FROM, DROP_TO))) {
			assertFalse(point.x == 1 && point.y == 2 && point.z == 1, "the column was dropped into");
		}
	}

	// Story 7.15: scaffolding columns. A SCAFFOLD cell holds the body's feet and
	// is the floor of the cell above it: the column is walked in, out and along
	// like a floor, and only its two vertical moves are its own, both CLIMB.

	/** The field of the matrix's Up row: a 4-high scaffolding column at x 0. */
	private static Grid scaffoldColumn() {
		return new Grid(5, 5).scaffold(0, 1, 4, 0);
	}

	@Test
	void aScaffoldingColumnIsClimbedUpAndDown() {
		var up = search(scaffoldColumn(), PathRule.ANY, new Point(3, 1, 0), new Point(0, 5, 0));
		assertTrue(up.reached(), "the top of a scaffolding column was not reached: " + points(up));
		assertEquals(
				List.of(new Point(3, 1, 0), new Point(2, 1, 0), new Point(1, 1, 0), new Point(0, 1, 0),
						new Point(0, 2, 0), new Point(0, 3, 0), new Point(0, 4, 0), new Point(0, 5, 0)),
				points(up), "the way up");
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), List.of(up.moves()), "up moves");
		assertEquals(3 + 4 * AStarSearch.CLIMB_UP_COST, up.cost(), 1e-9, "up cost");
		var down = search(scaffoldColumn(), PathRule.ANY, new Point(0, 5, 0), new Point(3, 1, 0));
		assertTrue(down.reached(), "the foot of a scaffolding column was not reached: " + points(down));
		// Story 7.15's decision: the cell over the top is a block too high to fall
		// from,
		// so the body sinks one level and takes the rest of the way down as the drop
		// that
		// four climbs never match.
		assertEquals(List.of(new Point(0, 5, 0), new Point(0, 4, 0), new Point(1, 1, 0), new Point(2, 1, 0),
				new Point(3, 1, 0)), points(down), "the way down");
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(down.moves()), "down moves");
		assertEquals(AStarSearch.CLIMB_DOWN_COST + AStarSearch.DROP_TICKS[2] * AStarSearch.TICK + 2, down.cost(), 1e-9,
				"down cost");
		// Nothing is stepped out of the column, and no body hangs in a cell with no
		// floor
		// under it.
		for (var moves : List.of(List.of(up.moves()), List.of(down.moves()))) {
			assertFalse(moves.contains(PathMove.STEP_UP), "a rise out of the column was stepped: " + moves);
		}
		assertFalse(List.of(up.moves()).contains(PathMove.DROP), "the way up fell: " + List.of(up.moves()));
		var grid = scaffoldColumn();
		for (var point : points(down)) {
			if (grid.cell(point.x, point.y, point.z) == Cell.SCAFFOLD) {
				assertTrue(grid.cell(point.x, point.y - 1, point.z).floor(),
						"a body hung in the column: " + points(down));
			}
		}
	}

	@Test
	void theClimbsOfAScaffoldingColumnCostTheSameAtEveryPace() {
		// The Cost row: walks scale with the pace, the climbs and the fall do not.
		// Story 7.15's decision makes the way down one block slid and a fall; the
		// slide costs its own speed, the fall its ticks and the two walks the pace.
		var scale = walk(Pace.FASTEST);
		var up = search(scaffoldColumn(), PathRule.ANY, Pace.FASTEST, new Point(3, 1, 0), new Point(0, 5, 0));
		assertEquals(
				List.of(new Point(3, 1, 0), new Point(2, 1, 0), new Point(1, 1, 0), new Point(0, 1, 0),
						new Point(0, 2, 0), new Point(0, 3, 0), new Point(0, 4, 0), new Point(0, 5, 0)),
				points(up), "the pace changed the way up");
		assertEquals(3 * scale + 4 * AStarSearch.CLIMB_UP_COST, up.cost(), 1e-9, "the climbs up were scaled");
		var down = search(scaffoldColumn(), PathRule.ANY, Pace.FASTEST, new Point(0, 5, 0), new Point(3, 1, 0));
		assertEquals(List.of(new Point(0, 5, 0), new Point(0, 4, 0), new Point(1, 1, 0), new Point(2, 1, 0),
				new Point(3, 1, 0)), points(down), "the pace changed the way down");
		assertEquals(AStarSearch.CLIMB_DOWN_COST + AStarSearch.DROP_TICKS[2] * AStarSearch.TICK + chainWalk() + scale,
				down.cost(), 1e-9, "down is not one block slid, a fall and two walks at the pace");
	}

	@Test
	void aScaffoldingColumnIsWalkedIntoAndOutOfLikeAFloor() {
		// The Mid side entry/exit row: a ledge at the column's 3rd level.
		var ledge = new Grid(5, 0).solid(1, 2, 0, 3, 2, 0).scaffold(0, 1, 4, 0);
		var in = search(ledge, PathRule.ANY, new Point(3, 3, 0), new Point(0, 5, 0));
		assertTrue(in.reached(), "the column was not entered beside a ledge: " + points(in));
		assertEquals(List.of(new Point(3, 3, 0), new Point(2, 3, 0), new Point(1, 3, 0), new Point(0, 3, 0),
				new Point(0, 4, 0), new Point(0, 5, 0)), points(in), "the way in");
		assertEquals(
				List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB, PathMove.CLIMB),
				List.of(in.moves()), "the entry was not a walk: " + List.of(in.moves()));
		assertEquals(3 + 2 * AStarSearch.CLIMB_UP_COST, in.cost(), 1e-9, "the way in cost");
		var out = search(ledge, PathRule.ANY, new Point(0, 3, 0), new Point(3, 3, 0));
		assertTrue(out.reached(), "the column was not left beside a ledge: " + points(out));
		assertEquals(List.of(new Point(0, 3, 0), new Point(1, 3, 0), new Point(2, 3, 0), new Point(3, 3, 0)),
				points(out), "the way out");
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK), List.of(out.moves()),
				"the exit was not a walk: " + List.of(out.moves()));
	}

	@Test
	void theTopOfAScaffoldingColumnIsLeftLikeAFloor() {
		// The Top walk-off row, as Story 7.15's decision widens it: the cell over the
		// column's top holds a body standing on a full block's top, and it leaves that
		// cell as it leaves any floor. The diagonal onto the ledge beside it costs
		// sqrt(2)
		// where the two walks around its corner cost 2, so the search takes it.
		var grid = new Grid(2, 1).scaffold(0, 1, 4, 0).solid(1, 4, 0, 1, 4, 1);
		var off = search(grid, PathRule.ANY, new Point(0, 5, 0), new Point(1, 5, 1));
		assertTrue(off.reached(), "the ledge beside the column's top was not reached: " + points(off));
		assertEquals(List.of(new Point(0, 5, 0), new Point(1, 5, 1)), points(off), "the way off the top");
		assertEquals(List.of(PathMove.START, PathMove.WALK), List.of(off.moves()),
				"the top was not left on a diagonal walk: " + List.of(off.moves()));
		assertEquals(AStarSearch.DIAGONAL_COST, off.cost(), 1e-9, "the diagonal off the column's top");
		// And it falls off it diagonally: a floor a drop below the ledge, which the two
		// straight moves beside the column never reach at the price.
		var ledge = new Grid(3, 3).scaffold(0, 1, 4, 0).solid(1, 2, 1, 1, 2, 1);
		var down = search(ledge, PathRule.ANY, new Point(0, 5, 0), new Point(1, 3, 1));
		assertTrue(down.reached(), "the floor beside the column was not reached: " + points(down));
		assertEquals(List.of(new Point(0, 5, 0), new Point(1, 3, 1)), points(down), "the fall off the top");
		assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(down.moves()),
				"the top was not dropped off diagonally: " + List.of(down.moves()));
		// The column itself keeps the frozen rule: a body hanging inside it turns
		// straight. The diagonal fall out of its 2nd cell is refused, and Story
		// 7.16's P2 measured times now make it dearer besides: sliding one rung and
		// walking out costs 1.44 + 2 against the 1-block hop's 2.81 + 0.41 + 1, so
		// the body drops straight off the side it came in on and walks the rest of
		// the way.
		var out = search(scaffoldColumn(), PathRule.ANY, new Point(0, 2, 0), new Point(1, 1, 1));
		assertTrue(out.reached(), "the floor beside the column was not reached from inside: " + points(out));
		assertEquals(List.of(new Point(0, 2, 0), new Point(0, 1, 0), new Point(1, 1, 0), new Point(1, 1, 1)),
				points(out), "the way out of the column");
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.WALK, PathMove.WALK), List.of(out.moves()),
				"a diagonal left the column: " + List.of(out.moves()));
		assertEquals(AStarSearch.CLIMB_DOWN_COST + 2 * AStarSearch.WALK_COST, out.cost(), 1e-9,
				"the way out of the column");
		// And from the field, the way up leaves the column at its top: the cell
		// over it is climbed to, never jumped onto from two cells down its side.
		var up = search(grid, PathRule.ANY, new Point(2, 1, 0), new Point(0, 5, 0));
		assertTrue(up.reached(), "the column's top was not reached from the field: " + points(up));
		assertEquals(List.of(new Point(2, 1, 0), new Point(1, 1, 0), new Point(0, 1, 0), new Point(0, 2, 0),
				new Point(0, 3, 0), new Point(0, 4, 0), new Point(0, 5, 0)), points(up), "the way up");
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.CLIMB, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB), List.of(up.moves()), "the way up's moves");
	}

	@Test
	void aBodyInsideAScaffoldingColumnDropsOutAndDropsLandOnItsTop() {
		// The Start inside row: the column holds a body whose feet are in its 2nd
		// cell. Story 7.15's decision had it step off the side it came in on; Story
		// 7.16's P2 measured times hand it to the slide instead: one rung down and
		// out (1.44 + 3 walks) beats the 1-block diagonal hop off the edge (2.81 +
		// 0.41 + 2 walks).
		var in = search(scaffoldColumn(), PathRule.ANY, new Point(0, 2, 0), new Point(3, 1, 0));
		assertTrue(in.reached(), "a body inside the column was stuck: " + points(in));
		assertEquals(List.of(new Point(0, 2, 0), new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0),
				new Point(3, 1, 0)), points(in), "the way out from inside");
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.WALK, PathMove.WALK, PathMove.WALK),
				List.of(in.moves()), "the body left the column another way: " + List.of(in.moves()));
		assertEquals(AStarSearch.CLIMB_DOWN_COST + 3 * AStarSearch.WALK_COST, in.cost(), 1e-9,
				"the way out from inside");
		// The Drop onto top row: a wall block beside a column ending a level below
		// the ledge: the fall lands on the column's top, never inside it.
		var grid = new Grid(4, 0).scaffold(0, 1, 3, 0).solid(1, 3, 0, 1, 4, 0);
		var down = search(grid, PathRule.ANY, new Point(1, 5, 0), new Point(4, 1, 0));
		assertTrue(down.reached(), "the floor under the column was not reached: " + points(down));
		assertEquals(List.of(new Point(1, 5, 0), new Point(0, 4, 0), new Point(0, 3, 0), new Point(0, 2, 0),
				new Point(0, 1, 0), new Point(1, 1, 0), new Point(2, 1, 0), new Point(3, 1, 0), new Point(4, 1, 0)),
				points(down), "the way down the column");
		assertEquals(
				List.of(PathMove.START, PathMove.DROP, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.WALK,
						PathMove.WALK, PathMove.WALK, PathMove.WALK),
				List.of(down.moves()), "the column's top was not landed on: " + List.of(down.moves()));
	}

	@Test
	void aBlockedHeadStopsTheClimbUpAScaffoldingColumn() {
		// The Head blocked row: a solid block above the column's top cell. That
		// cell is not standable, so no path reaches it, nor the block's own top;
		// the climb stops at the last cell with room.
		var capped = scaffoldColumn().solid(0, 6, 0, 0, 6, 0);
		assertFalse(search(capped, PathRule.ANY, new Point(3, 1, 0), new Point(0, 5, 0)).reached(),
				"climbed into a blocked head");
		assertFalse(search(capped, PathRule.ANY, new Point(3, 1, 0), new Point(0, 7, 0)).reached(),
				"the block above the column was reached");
		var to = search(capped, PathRule.ANY, new Point(3, 1, 0), new Point(0, 4, 0));
		assertTrue(to.reached(), "the column below the block was not reached: " + points(to));
		assertEquals(new Point(0, 4, 0), last(to), "the climb did not stop under the block");
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
				PathMove.CLIMB, PathMove.CLIMB), List.of(to.moves()), "up to the last open cell");
	}

	@Test
	void aScaffoldingColumnOverAVoidIsEnteredAboveItsFoot() {
		// The foot of a hanging column holds nothing: no body stands in it, and the
		// column is reached by the usual jump onto the block above, then climbed. On
		// real
		// blocks that foot is vanilla's bottom=true, which reads as a full floor, so
		// this
		// grid of bare cells models the shape only: what is pinned is that the search
		// settles no body into a scaffolding cell with no floor under it.
		var grid = new Grid(5, 5).set(Cell.OPEN, 0, 0, 0, 0, 0, 0).scaffold(0, 1, 3, 0);
		var result = search(grid, PathRule.ANY, new Point(3, 1, 0), new Point(0, 4, 0));
		assertTrue(result.reached(), "the column was not reached from the field: " + points(result));
		assertFalse(points(result).contains(new Point(0, 1, 0)),
				"a body stood in a foot over the void: " + points(result));
		assertTrue(List.of(result.moves()).contains(PathMove.STEP_UP),
				"the column was not entered by a jump: " + List.of(result.moves()));
		assertFalse(List.of(result.moves()).contains(PathMove.DROP),
				"the body fell onto the column: " + List.of(result.moves()));
	}

	// Story 7.15 Package A: the matrix's Drop off row. A body walks off any block
	// it
	// stands on, whichever kind it is, and the search takes the fall as soon as it
	// beats sliding down or climbing; the two kinds it keeps from dropping are the
	// two
	// a body physically cannot leave that way, each pinned with its reason.

	@Test
	void dropsOffADoorOrEdgeCellDiagonally() {
		// The body squeezed against a block at its feet still turns straight, but a
		// fall
		// off the block it stands on needs no room to turn in: a 1-block diagonal drop
		// costs sqrt(2) + 0.5 where the straight drop and the walk cost 2.5.
		for (var cell : List.of(Cell.DOOR, Cell.EDGE)) {
			var grid = new Grid(3, 3).solid(0, 1, 0, 0, 1, 0).set(cell, 0, 2, 0, 0, 2, 0);
			var result = search(grid, PathRule.ANY, new Point(0, 2, 0), new Point(1, 1, 1));
			assertTrue(result.reached(), cell + ": the floor was not reached off the block: " + points(result));
			assertEquals(List.of(new Point(0, 2, 0), new Point(1, 1, 1)), points(result), cell + ": the way down");
			assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(result.moves()),
					cell + ": the block was not dropped off diagonally: " + List.of(result.moves()));
			assertEquals(dropCost(1, true, Pace.WALK), result.cost(), 1e-9, cell + ": the diagonal fall");
			// The same block one level higher, in the body's head: held there against it,
			// it never turns on a diagonal, and the fall it takes is the straight one.
			var capped = grid.set(cell, 0, 3, 0, 0, 3, 0);
			var around = search(capped, PathRule.ANY, new Point(0, 2, 0), new Point(1, 1, 1));
			assertTrue(around.reached(), cell + ": the floor was not reached under the block: " + points(around));
			assertFalse(hops(around, new Point(0, 2, 0), new Point(1, 1, 1)),
					cell + ": a diagonal fell out of a " + cell + " head: " + points(around));
		}
	}

	@Test
	void aDropOffAColumnStopsAtTheHighestFall() {
		// The Drop off row's bound: the field lies 4 blocks under the rung the body
		// steps
		// into from the wall's top, one past the highest fall. The fall would be the
		// cheaper way (3 against sliding then falling), so the route pins MAX_DROP and
		// not
		// the cost: one rung slid, and the 3-block drop the search is allowed.
		var result = search(ladderWall(5), PathRule.ANY, new Point(4, 6, 0), new Point(0, 1, 0));
		assertTrue(result.reached(), "the field was not reached off the ladder: " + points(result));
		assertEquals(List.of(new Point(4, 6, 0), new Point(3, 5, 0), new Point(3, 4, 0), new Point(2, 1, 0),
				new Point(1, 1, 0), new Point(0, 1, 0)), points(result), "the way down");
		assertEquals(
				List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(result.moves()), "the descent: " + List.of(result.moves()));
		assertEquals(AStarSearch.WALK_COST + 2 * AStarSearch.CLIMB_DOWN_COST + dropCost(3, false, Pace.WALK) + 2,
				result.cost(), 1e-9, "the descent's cost");
		assertClimbedColumn(result, 3, 0);
		for (var point : points(result)) {
			assertTrue(point.x != 3 || point.y >= 4, "the column was fallen down: " + points(result));
		}
	}

	@Test
	void aDiagonalDropNeverLandsInAScaffoldingColumn() {
		// The corner's fall with a scaffolding column in it: the cell the body would
		// land
		// in hangs in the block, and no diagonal enters one, so the fall goes straight
		// down the pillar's side and the column is walked out of its own top instead.
		var grid = new Grid(2, 2).solid(0, 1, 0, 0, 3, 0).scaffold(1, 2, 3, 1);
		var result = search(grid, PathRule.ANY, DROP_FROM, DROP_TO);
		assertTrue(result.reached(), "the floor was not reached under the column: " + points(result));
		assertFalse(hops(result, DROP_FROM, DROP_TO), "a column was dropped into: " + points(result));
		for (var point : points(result)) {
			assertTrue(point.x != 1 || point.y < 2 || point.y > 3 || point.z != 1,
					"a column was fallen through: " + points(result));
		}
	}

	@Test
	void noDropLeavesASneakCell() {
		// The kinds a body keeps from dropping, first the sneak cell: a sneaking body
		// backs off an edge, so it never steps off one into a fall. The diagonal drop
		// out of its cell is the cheapest way to the ground beside it, and the path
		// goes
		// straight out of the cell first, on the floor it can stand up on.
		var grid = new Grid(4, 4).solid(0, 1, 0, 1, 1, 0).shape(BlockModelTest.TOP_SLAB, 1, 3, 0);
		var result = search(grid, PathRule.ANY, new Point(1, 2, 0), new Point(2, 1, 1));
		assertTrue(result.reached(), "the ground beside the sneak cell was not reached: " + points(result));
		assertEquals(List.of(new Point(1, 2, 0), new Point(0, 2, 0), new Point(0, 1, 1), new Point(1, 1, 1),
				new Point(2, 1, 1)), points(result), "the way out of the sneak cell");
		assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.DROP, PathMove.WALK, PathMove.WALK),
				List.of(result.moves()), "the sneak cell was left by a fall: " + List.of(result.moves()));
	}

	@Test
	void noDropLeavesAPostCell() {
		// Then the post cell: a body between posts leaves only along the window it was
		// threaded through, and the search models no fall past a post. The cell stands
		// on
		// a ledge over the ground a block below; the diagonal drop down there is
		// refused,
		// so the body walks out along the ledge and drops off the block beside it.
		var grid = new Grid(4, 4).solid(0, 1, 0, 1, 1, 0).post(1, 2, 0, FENCE);
		var result = search(grid, PathRule.ANY, new Point(1, 2, 0), new Point(2, 1, 1));
		assertTrue(result.reached(), "the ground beside the post was not reached: " + points(result));
		assertEquals(new Point(0, 2, 0), points(result).get(1), "the post cell was not left along its window");
		assertEquals(PathMove.WALK, result.moves()[1], "the post cell was left by a fall: " + List.of(result.moves()));
		assertFalse(hops(result, new Point(1, 2, 0), new Point(2, 1, 1)),
				"a post cell was dropped off diagonally: " + points(result));
		assertFalse(hops(result, new Point(1, 2, 0), new Point(2, 1, 0)),
				"a post cell was dropped off straight: " + points(result));
	}

	@Test
	void noDiagonalDropThroughALeafAtItsSource() {
		// A fall off the edge a body stands on crosses that block, and a diagonal
		// leaves through the two faces of the axes it runs along: the drop here runs
		// east and south, so a leaf on the pillar's east face lies on its way out and
		// stops it, one on the west face is behind the body and leaves it free. The
		// straight drop reads the same faces through crosses, which is why the
		// diagonal one must too.
		for (var shape : List.of(Map.entry("east", BlockModelTest.DOOR_EAST),
				Map.entry("west", BlockModelTest.OPEN_TRAPDOOR_WEST))) {
			var onTheWayOut = shape.getKey().equals("east");
			// The block holding the body, as a wooden door and as a lone leaf: the two
			// cells a diagonal drop out of a faced source takes, its feet and head.
			for (var kind : List.of("door", "leaf")) {
				var pillar = dropCorner();
				if (kind.equals("door")) {
					pillar.door(shape.getValue(), 0, 4, 0).set(Cell.OPEN, 0, 5, 0, 0, 5, 0);
				} else {
					pillar.shape(shape.getValue(), 0, 4, 0);
				}
				var message = "a " + shape.getKey() + " " + kind + ": ";
				var result = search(pillar, PathRule.ANY, DROP_FROM, DROP_TO);
				assertTrue(result.reached(), message + "the floor was not reached off the pillar: " + points(result));
				if (onTheWayOut) {
					assertFalse(hops(result, DROP_FROM, DROP_TO),
							message + "dropped diagonally out through the leaf it stands in: " + points(result));
					// The straight drop east, the other way off this side of the pillar, is
					// refused by the same face: the body goes down the free side instead.
					assertFalse(hops(result, DROP_FROM, new Point(1, 1, 0)),
							message + "dropped straight out through the leaf: " + points(result));
					assertAdjacent(result);
				} else {
					assertEquals(List.of(DROP_FROM, DROP_TO), points(result), message + "the way down");
					assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(result.moves()),
							message + "the pillar was not dropped off diagonally: " + List.of(result.moves()));
					assertEquals(dropCost(3, true, Pace.WALK), result.cost(), 1e-9, message + "the diagonal fall");
				}
			}
		}
	}

	@Test
	void aHangingColumnIsLeftByADiagonalDrop() {
		// The Drop off row's diagonal out of a climb cell: a vine nailed to a pillar,
		// its lowest rung a block over the field, so the column holds a body with
		// nothing under it. The field lies diagonally below the rung the body sinks
		// into, and the fall beats the rungs it would slide; no diagonal ever goes
		// down a column.
		var grid = new Grid(3, 3).solid(0, 1, 0, 0, 4, 0).vine(1, 2, 4, 0, BlockModel.WEST);
		var result = search(grid, PathRule.ANY, new Point(0, 5, 0), new Point(2, 1, 1));
		assertTrue(result.reached(), "the field was not reached off the vine: " + points(result));
		assertEquals(List.of(new Point(0, 5, 0), new Point(1, 4, 0), new Point(2, 1, 1)), points(result),
				"the way down");
		assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.DROP), List.of(result.moves()),
				"the vine was not left by a diagonal fall: " + List.of(result.moves()));
		assertEquals(AStarSearch.WALK_COST + AStarSearch.CLIMB_DOWN_COST + dropCost(3, true, Pace.WALK), result.cost(),
				1e-9, "the descent's cost");
		assertClimbedColumn(result, 1, 0);
	}

	@Test
	void noDiagonalWalkOrStepEntersAScaffoldingCell() {
		// The frozen Never read from outside: a column is entered straight, from below
		// or
		// by a corner jump into a foot over a void, never by a diagonal walk or step.
		// Both
		// of its cells stand where the body would come in across a corner: one on the
		// level of the field, one a level over it, and a diagonal only runs through
		// OPEN
		// cells, which a block the body hangs in is not.
		var grid = new Grid(3, 3).scaffold(1, 1, 2, 1);
		var ground = new Point(0, 1, 0);
		var walk = search(grid, PathRule.ANY, ground, new Point(1, 1, 1));
		assertTrue(walk.reached(), "the column was not entered at all: " + points(walk));
		assertFalse(hops(walk, ground, new Point(1, 1, 1)), "a column was entered by a diagonal walk: " + points(walk));
		var rung = search(grid, PathRule.ANY, ground, new Point(1, 2, 1));
		assertTrue(rung.reached(), "the column was not climbed into at all: " + points(rung));
		assertFalse(hops(rung, ground, new Point(1, 2, 1)),
				"a column was entered by a diagonal step up: " + points(rung));
	}

	// Story 7.16: the diagonal gap and the head-hitter (Package A2). The cases the
	// spec's matrix pins, on the reach ParkourReachIT measured: 3.34 cells of box
	// past
	// the take-off at a full apex, 1.85 at a walking pace, and one times the square
	// root
	// of the apex the ceiling leaves.

	private static final Point DIAGONAL_FROM = new Point(1, 1, 1);

	private static final Point DIAGONAL_CORNER = new Point(3, 1, 3);

	/**
	 * A take-off island at (1,1) and a landing at (1+a, 1+b), both a floor 1 high
	 * on a field of the same height: the whole rectangle the two face loses its
	 * floor, so every column the body sweeps between them is void, and the field
	 * around it keeps a way round the gap on foot.
	 */
	private static Grid diagonalGap(int a, int b) {
		var grid = new Grid(7, 7).set(Cell.OPEN, 1, 0, 1, 1 + a, 0, 1 + b);
		return grid.solid(1, 0, 1, 1, 0, 1).solid(1 + a, 0, 1 + b, 1 + a, 0, 1 + b);
	}

	/**
	 * What a parkour hop costs as the first move of a path: its 11-tick flight,
	 * flat, whatever the pace and however far the arc carries the body ({@code
	 * ParkourReachIT}: the gap, water, diagonal and neo rows are all 11 ticks
	 * walking or sprinting; Story 7.16's P2).
	 */
	private static double parkourCost(Pace pace, double blocks) {
		return AStarSearch.HOP_TICKS * AStarSearch.TICK;
	}

	/**
	 * What a hop whose apex a ceiling caps costs: its 3 ticks, the arc cut short on
	 * the ceiling above ({@code ParkourReachIT}'s ceil rows; Story 7.16's P2).
	 */
	private static double cappedCost() {
		return AStarSearch.CAPPED_TICKS * AStarSearch.TICK;
	}

	/**
	 * What a hop out of a climbable column costs: its 11-tick flight and the 2
	 * ticks the clamp of the leaf it leaves costs it ({@code ParkourReachIT}'s
	 * win-25 row, against the ladder wall's 13 for a free take-off; Story 7.16's
	 * P2).
	 */
	private static double climbHopCost() {
		return (AStarSearch.HOP_TICKS + AStarSearch.CLIMB_RUN_UP_TICKS) * AStarSearch.TICK;
	}

	/**
	 * What a hop that lands {@code drop} blocks below its take-off costs: its
	 * falling flight, 13, 14 and 16 ticks for one, two and three, whatever the pace
	 * ({@code ParkourReachIT}'s drop rows; Story 7.16's P2).
	 */
	private static double hopDropCost(int drop) {
		return AStarSearch.FALL_TICKS[Math.min(drop, AStarSearch.FALL_TICKS.length) - 1] * AStarSearch.TICK;
	}

	/**
	 * {@link #gapCorridor(int)} under a ceiling {@code above} levels above the
	 * take-off's feet cell, over that cell and the gap columns: Story 7.16's
	 * head-hitter. {@code shape} is a block leaving room under itself (a slab),
	 * null a full one. The landing column stays open above, so a step up there is
	 * still a place to stand.
	 */
	private static Grid headHitter(int gap, int above, List<BoundingBox> shape) {
		var grid = gapCorridor(gap);
		for (int z = 2; z <= 2 + gap; z++) {
			if (shape == null) {
				grid.solid(0, TAKE_OFF.y + above, z, 0, TAKE_OFF.y + above, z);
			} else {
				grid.shape(shape, 0, TAKE_OFF.y + above, z);
			}
		}
		return grid;
	}

	/**
	 * The Secretariat's window, ParkourReachIT's {@code secretariat} row: feet at y
	 * 2 on a bottom slab whose top is 1.5, a 1-block void at z 2, a full block 2
	 * levels above the feet cell over the take-off and the void (2.5 of room for a
	 * 1.8 body, an apex of 0.70), and the ledge at z 3. Its floor stays the feet in
	 * their own cell level, half the rise being the slab's own: {@code raised}
	 * stands it half a block higher still, on a slab at y 2.
	 */
	private static Grid window(boolean raised) {
		var grid = new Grid(0, 4).shape(BlockModelTest.BOTTOM_SLAB, 0, 1, 1).solid(0, 4, 1, 0, 4, 2).set(Cell.OPEN, 0,
				0, 2, 0, 0, 2);
		if (raised) {
			grid.shape(BlockModelTest.BOTTOM_SLAB, 0, 2, 3);
		} else {
			grid.solid(0, 1, 3, 0, 1, 3);
		}
		return grid;
	}

	/** Asserts the (2,2) diagonal is gone round instead of hopped over. */
	private static void assertNoDiagonalHop(CellGrid grid, String block) {
		var result = search(grid, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, DIAGONAL_CORNER);
		assertFalse(hops(result, DIAGONAL_FROM, DIAGONAL_CORNER),
				"hopped a diagonal through " + block + ": " + points(result));
		assertTrue(result.reached(), "no way round " + block + ": " + points(result));
	}

	/**
	 * Asserts a head-hitter's 1-wide corridor is cut: no hop, and no way round it.
	 */
	private static void assertCorridorCut(CellGrid grid, String block) {
		var landing = new Point(0, 1, 4);
		var result = search(grid, PathRule.ANY, Pace.FASTEST, TAKE_OFF, landing);
		assertFalse(hops(result, TAKE_OFF, landing), "flew the corridor past " + block + ": " + points(result));
		assertFalse(result.reached(), "crossed the corridor past " + block + ": " + points(result));
	}

	@Test
	void aCappedArcRefusesADiagonalBeyondItsSeamReach() {
		// Story 7.16's SEAM: a head-hitter's capped arc flies for fewer ticks than the
		// square-root reach law spends, and the walker lets go of the ground only at
		// the
		// press seam, not the cell centre the reach charges from. A (3,1) diagonal
		// under
		// a top slab (2.5 of room, an apex of 0.70) wants 2.36 cells of box: the old
		// law
		// carried a capped arc 2.499, so it offered the stride, but the seam leaves
		// only
		// 1.96 of the flight to the box past the take-off and the body grazes the far
		// edge and falls - the same over-reach that dropped a bot at the Secretariat's
		// (2,-1) window corner. The search no longer offers that corner to the capped
		// arc: it is gone round, never leapt to.
		var landing = new Point(4, 1, 2);
		var ceiling = cappedDiagonalGap(3, 1);
		var capped = search(ceiling, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
		assertFalse(hops(capped, DIAGONAL_FROM, landing),
				"a (3,1) diagonal was leapt to under a capped arc: " + points(capped));
		assertTrue(capped.reached(), "no way round the capped (3,1) void: " + points(capped));
	}

	@Test
	void aCappedArcStillCarriesTheDiagonalCornersItsSeamLeavesRoomFor() {
		// The kept siblings of {@link #aCappedArcRefusesADiagonalBeyondItsSeamReach}:
		// the
		// same top slab over the shorter (2,1) and (1,2) diagonals, whose box (1.44
		// cells)
		// stays inside the 1.96 the seam leaves - the (2,1) window corner the
		// Secretariat
		// jumps and lands (ParkourReachIT's win-25 rows). They keep their single
		// PARKOUR
		// stride under the cap, and their take-off records the hop's charge and apex,
		// so
		// the walk replays the very same stride. The (3,1) corner the seam refuses is a
		// plain hop once the ceiling goes away - which is to say, it is the cap's seam
		// that takes the stride, not the reach or the void.
		for (int[] ab : new int[][]{{2, 1}, {1, 2}}) {
			var landing = new Point(1 + ab[0], 1, 1 + ab[1]);
			var capped = search(cappedDiagonalGap(ab[0], ab[1]), PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
			var message = "the capped (" + ab[0] + "," + ab[1] + ") diagonal: " + points(capped) + " "
					+ List.of(capped.moves());
			assertEquals(List.of(DIAGONAL_FROM, landing), points(capped), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(capped.moves()), message);
			// The kept stride records a capped arc the walk can replay: an apex under the
			// free one (the slab's word), and a positive charge the seam still reaches.
			assertTrue(capped.hopApex()[1] < ParkourReach.APEX - 1e-6, "the cap was not recorded: " + message);
			assertTrue(ParkourReach.seamReaches(ParkourReach.REACH, capped.hopApex()[1], 0, capped.hopCharged()[1]),
					"the seam refused a hop it kept: " + message);
			// The same corner under open sky at a full apex is still a hop: the map and the
			// reach allow it, only a cap's seam could take it, and this one leaves room.
			var sky = search(diagonalGap(ab[0], ab[1]), PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
			assertEquals(List.of(DIAGONAL_FROM, landing), points(sky), "the open-sky corner was lost: " + points(sky));
		}
		// And the very (3,1) corner the capped seam refuses is a plain hop under the
		// same
		// room at a full apex - so it is the cap that takes it, and the seam the cap
		// reads.
		var wide = new Point(4, 1, 2);
		var open = search(diagonalGap(3, 1), PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, wide);
		assertEquals(List.of(DIAGONAL_FROM, wide), points(open), "the open (3,1) hop was lost: " + points(open));
	}

	/**
	 * A {@link #diagonalGap} swept rectangle under a top slab over every cell the
	 * flight passes, leaving the body 2.5 of room: an apex of 0.70, which is the
	 * head-hitter the seam rule reads (Story 7.16).
	 */
	@Test
	void theSeamRefusesTheSecretariatsRaisedDiagonalCorner() {
		// Story 7.16's SEAM (C2b retires the {@code 199 13 149} offer): the real
		// Secretariat window corner is the hop a bot fell on. Its feet stand at y 2 on
		// a bottom slab (top 1.5); the landing is a full block whose top is half a
		// block over that slab (a shelf of 0.5); a ceiling leaves 2.5 of headroom over
		// the swept line, capping the arc at 0.70. The square-root law charged that
		// flight 1.44 cells of box - inside its 1.92 carry - so it offered the corner.
		// But the arc that meets a raised lip is already on its way back down: the
		// {@code win-25} rows traced it at 12.97 at the face of a 13.0 ledge, missing
		// the top by three hundredths of a block, and the body grazed the column and
		// fell. The lip's height word, not the carry, is what takes that offer away.
		var to = new Point(3, 2, 1);
		var capped = search(secretariatCorner(true), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, to);
		assertFalse(hops(capped, WINDOW_FROM, to), "the (+2,-1) window corner was leapt to: " + points(capped));
		// Off the floor under the window instead, straight and a block up, where the
		// ceiling leaves the jump its height.
		assertEquals(List.of(WINDOW_FROM, new Point(1, 1, 1), to), points(capped));
	}

	@Test
	void theSeamStillCarriesTheRaisedCornerWithoutALipOrUnderFreeSkies() {
		// The kept siblings: the same (+2,-1) diagonal is a plain hop when the landing
		// is at the take-off's own level (shelf 0 - there is no raised lip for the arc
		// to have fallen below), and when its lip is raised but the ceiling is gone (a
		// full apex the seam's carry holds). It is only the capped arc meeting the
		// raised lip that the height word takes away.
		var to = new Point(3, 2, 1);
		var level = search(secretariatCorner(false), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, to);
		assertEquals(List.of(WINDOW_FROM, to), points(level), "the level corner was lost: " + points(level));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(level.moves()),
				"the level corner was not one stride: " + List.of(level.moves()));
		var sky = search(secretariatSky(), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, to);
		assertEquals(List.of(WINDOW_FROM, to), points(sky), "the open-sky corner was lost: " + points(sky));
	}

	/**
	 * The Secretariat's (+2,-1) window corner: a bottom slab the feet stand on at
	 * cell y 2, a single void column below the line, and a full-block landing
	 * column at x 3 whose top is half a block over the slab. {@code raised} gives
	 * that landing a block of rise (a shelf of 0.5); level leaves it on the slab's
	 * own plane. A top slab over the whole line caps the arc at 0.70;
	 * {@link #secretariatSky()} omits it.
	 */
	private static Grid secretariatCorner(boolean raised) {
		// Feet at y 2 on a bottom slab (top 1.5); a void column at x 2; a full block
		// at y 4 over the swept line, leaving 2.5 of room for a 1.8 body (an apex of
		// 0.70); the landing column at x 3. Raised gives it a block of rise (a shelf
		// of 0.5); level leaves it on the slab's own plane.
		var grid = new Grid(5, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 1, 3, 4, 2).set(Cell.OPEN, 2,
				0, 1, 2, 0, 2);
		if (raised) {
			grid.solid(3, 1, 1, 3, 1, 1);
		} else {
			grid.shape(BlockModelTest.BOTTOM_SLAB, 3, 1, 1);
		}
		return grid;
	}

	/**
	 * {@link #secretariatCorner} with its landing raised, under open sky (no
	 * ceiling).
	 */
	private static Grid secretariatSky() {
		var grid = new Grid(5, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).set(Cell.OPEN, 2, 0, 1, 2, 0, 2);
		return grid.solid(3, 1, 1, 3, 1, 1);
	}

	private static Grid cappedDiagonalGap(int a, int b) {
		var ceiling = diagonalGap(a, b);
		for (int i = 0; i <= a; i++) {
			for (int j = 0; j <= b; j++) {
				ceiling.shape(BlockModelTest.TOP_SLAB, 1 + i, 3, 1 + j);
			}
		}
		return ceiling;
	}

	@Test
	void diagonalsOffBothAxesAreHoppedAtSprintPace() {
		// The matrix's Diagonal gap row: a landing off both axes over void columns, on
		// the take-off's own level. Every stride the sweep's shape (1 to 3 cells on
		// each axis, never 3 on both) and the measured reach of a full apex leave them
		// is one PARKOUR point. The (1,1) corner is the flight's cheapest rival and
		// loses to it no more: cutting the void's corner on foot costs sqrt(2) blocks
		// at the pace's ground speed, well under the hop's 11 ticks (Story 7.16's P2
		// behaviour matrix).
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var near = new Point(2, 1, 2);
			var corner = search(diagonalGap(1, 1), PathRule.ANY, pace, DIAGONAL_FROM, near);
			var cornerMessage = "the (1,1) diagonal at " + pace + ": " + points(corner) + " " + List.of(corner.moves());
			assertEquals(List.of(DIAGONAL_FROM, near), points(corner), cornerMessage);
			assertEquals(List.of(PathMove.START, PathMove.WALK), List.of(corner.moves()), cornerMessage);
			assertEquals(AStarSearch.DIAGONAL_COST * walk(pace), corner.cost(), 1e-9, cornerMessage);
			for (int[] ab : new int[][]{{2, 1}, {2, 2}, {3, 1}, {3, 2}}) {
				var landing = new Point(1 + ab[0], 1, 1 + ab[1]);
				var result = search(diagonalGap(ab[0], ab[1]), PathRule.ANY, pace, DIAGONAL_FROM, landing);
				var message = "the (" + ab[0] + "," + ab[1] + ") diagonal at " + pace + ": " + points(result) + " "
						+ List.of(result.moves());
				assertTrue(result.reached(), "not hopped: " + message);
				assertEquals(List.of(DIAGONAL_FROM, landing), points(result), "wrong landing: " + message);
				assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()),
						"wrong moves: " + message);
				assertEquals(List.of(), gapJumps(result), "a gap jump over a diagonal: " + message);
				assertEquals(parkourCost(pace, Math.hypot(ab[0], ab[1])), result.cost(), 1e-9,
						"wrong cost: " + message);
			}
		}
	}

	@Test
	void aDiagonalBeyondTheParkourReachIsNotHopped() {
		// The matrix's Diagonal too far row. (3,3) is past the sweep's shape and past a
		// full apex alike: its box reaches 3.44 cells beyond the take-off, over the
		// 3.34
		// ParkourReachIT landed at gap 3 (gap 4 fell). So the void is gone round.
		var corner = new Point(4, 1, 4);
		var fastest = search(diagonalGap(3, 3), PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, corner);
		assertFalse(hops(fastest, DIAGONAL_FROM, corner), "a (3,3) diagonal was hopped: " + points(fastest));
		assertTrue(fastest.reached(), "no way round the (3,3) void: " + points(fastest));
		// A walking body reaches 1.85 cells past its own box (ParkourReachIT's
		// gap-1-walk
		// landed, gap-2-walk fell): the (2,2) corner wants 2.03 and the (3,1) stride
		// 2.36,
		// and neither is hopped, both gone round instead.
		for (int[] ab : new int[][]{{2, 2}, {3, 1}}) {
			var landing = new Point(1 + ab[0], 1, 1 + ab[1]);
			var walked = search(diagonalGap(ab[0], ab[1]), PathRule.ANY, Pace.WALK, DIAGONAL_FROM, landing);
			assertFalse(hops(walked, DIAGONAL_FROM, landing),
					"a (" + ab[0] + "," + ab[1] + ") diagonal was hopped at WALK: " + points(walked));
			assertTrue(walked.reached(),
					"no way round the (" + ab[0] + "," + ab[1] + ") void at WALK: " + points(walked));
		}
		// The (2,1) stride, 1.44 cells of box, is inside the walking reach: the same
		// point
		// hopped, at one walk unit per block.
		var landing = new Point(3, 1, 2);
		var hop = search(diagonalGap(2, 1), PathRule.ANY, Pace.WALK, DIAGONAL_FROM, landing);
		assertEquals(List.of(DIAGONAL_FROM, landing), points(hop), "the short diagonal was not hopped: " + points(hop));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(hop.moves()),
				"not a parkour stride: " + List.of(hop.moves()));
		assertEquals(parkourCost(Pace.WALK, Math.hypot(2, 1)), hop.cost(), 1e-9, "the walking stride's cost");
	}

	@Test
	void aHeadHitterClearsAGapUnderALowCeiling() {
		// The matrix's Head-hitter row: a full block 2 above the take-off's feet cell,
		// over
		// a flat gap. It leaves the body 0.2 of its 1.8 to pass under (ParkourReachIT's
		// ceil-2-1 landed, ceil-2-2 fell), and a capped apex flies for 3.34 times
		// sqrt(0.2 / 1.25) cells: a 1-block gap, a stride of 2 cells, and no wider. The
		// plain gap jump goes with it, its column no longer open over the body's head.
		var landing = new Point(0, 1, 4);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(headHitter(1, 2, null), PathRule.ANY, pace, TAKE_OFF, landing);
			var message = "a 1-block gap under 2 blocks of room at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertTrue(result.reached(), "not hopped: " + message);
			assertEquals(List.of(TAKE_OFF, landing), points(result), "wrong landing: " + message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), "wrong moves: " + message);
			assertEquals(List.of(), gapJumps(result), "a gap jump under a ceiling: " + message);
			assertEquals(cappedCost(), result.cost(), 1e-9, "wrong cost: " + message);
		}
		// The same ceiling over a 2-block gap: the stride wants 2.2 cells of reach, the
		// capped arc carries 1.34, and the 1-wide corridor is cut.
		var wide = search(headHitter(2, 2, null), PathRule.ANY, Pace.FASTEST, TAKE_OFF, new Point(0, 1, 5));
		assertFalse(wide.reached(), "a 2-block gap was hopped under 2 blocks of room: " + points(wide));
		// A top slab at that level leaves 2.5 of room, an apex of 0.70 and a reach of
		// 2.50
		// (ParkourReachIT's ceil-25 rows): the 2-block gap clears on one point again.
		var ledge = new Point(0, 1, 5);
		var room = search(headHitter(2, 2, BlockModelTest.TOP_SLAB), PathRule.ANY, Pace.FASTEST, TAKE_OFF, ledge);
		assertEquals(List.of(TAKE_OFF, ledge), points(room),
				"the 2-block gap was not hopped under a slab: " + points(room));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(room.moves()),
				"not a parkour stride: " + List.of(room.moves()));
		assertEquals(cappedCost(), room.cost(), 1e-9, "the capped stride's cost");
	}

	@Test
	void aParkourHopRecordsItsChargeAndApex() {
		// Story 7.16's review, W1: the search writes beside each hop what it charged
		// the
		// flight and the apex it flew to, so the walk replays the same law instead of
		// guessing it from the cells. The stride's charge is its band-less offset less
		// the contact the reach check credits, at the free apex.
		var landing = new Point(3, 1, 2);
		var stride = search(diagonalGap(2, 1), PathRule.ANY, Pace.WALK, DIAGONAL_FROM, landing);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(stride.moves()),
				"not a parkour stride: " + points(stride));
		assertEquals(ParkourReach.charged(Math.hypot(2, 1), false), stride.hopCharged()[1], 1e-9,
				"the record's charge: " + points(stride));
		assertEquals(ParkourReach.APEX, stride.hopApex()[1], 1e-9, "the record's apex: " + points(stride));
		// A head-hitter's arc is capped, and the record says so: an apex under the free
		// one, which is how a walk refuses a leap no walking body cleared.
		var capped = search(headHitter(1, 2, null), PathRule.ANY, Pace.FASTEST, TAKE_OFF, new Point(0, 1, 4));
		assertTrue(capped.reached(), "not hopped: " + points(capped));
		assertTrue(capped.hopApex()[1] < ParkourReach.APEX - 1e-6, "the cap was not recorded: " + capped.hopApex()[1]);
		assertTrue(capped.hopCharged()[1] > 0, "no charge was recorded: " + points(capped));
		// The hop survives the moves built on it, and they record nothing of their own:
		// a walk out of a landing keeps the take-off's cell free of a stale record.
		var along = search(windowJamb(), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 1));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR, PathMove.WALK), List.of(along.moves()),
				"wrong moves: " + List.of(along.moves()));
		assertTrue(along.hopCharged()[1] > 0, "the hop's charge was lost on the walk: " + points(along));
		assertTrue(along.hopApex()[1] > 0, "the hop's apex was lost on the walk: " + points(along));
		assertEquals(0, along.hopCharged()[2], 1e-9, "a walk recorded a hop");
		assertEquals(0, along.hopCharged()[0], 1e-9, "the start recorded a hop");
	}

	// Story 7.16's review W5: the plate of the leaf a hop leaves from. A panel
	// nailed to the edge the body comes from loses the floor {@code
	// ParkourReach.NEAR_TAKE_OFF_BACK} before a full block does, so the flight is
	// charged as if the gap were that much wider; far and side panels leave it as
	// the block's. The rows below measure the charge, the refusals it turns, and
	// the code the hint carries for the walk to seam the hop inside the band.

	/**
	 * A 1-wide corridor along z: feet at y 2, the take-off cell (0, 1, 6) the floor
	 * of an open trapdoor's leaf (no leaf, a full block) on an otherwise solid
	 * bank, {@code gap} water columns at z 5 down, and the landing bank
	 * {@code raise} levels up from z {@code 5 - gap}. The water sits where the arc
	 * reads it (Story 7.16's review T17), so 7.4's plain gap is never offered and a
	 * PARKOUR stride is the only crossing (as {@link #pondSurface}).
	 */
	private static Grid leafGap(int gap, int raise, List<BoundingBox> leaf) {
		var grid = new Grid(0, 9).solid(0, 1, 6, 0, 1, 9).set(Cell.LIQUID, 0, 1, 6 - gap, 0, 1, 5).solid(0, raise, 0, 0,
				raise, 5 - gap);
		return leaf == null ? grid : grid.shape(leaf, 0, 1, 6);
	}

	private static final Point LEAF_FROM = new Point(0, 2, 6);

	@Test
	void aLeafPlateOnTheNearEdgeRefusesTheRaisedStrideTheOtherThreeCarry() {
		// A 2-block water gap onto a bank one level up charges the flight 2.2 blocks
		// of the 2.42 a raised landing leaves the arc: the far and side plates, which
		// hold the body as long as a full block did, take it, and the panel nailed to
		// the edge the body comes from loses it 0.8125 early - 3.01 of charge, past
		// the law ({@code ParkourReachIT}'s W5M runs: near take-off centres 0.38 to
		// 0.49 in the cell where a block leaves at 1.3). The corridor is 1-wide, so
		// the refusal is the end of the path.
		var wide = new Point(0, 3, 3);
		var goal = new Point(0, 3, 0);
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_WEST)) {
			var result = search(leafGap(2, 2, leaf), PathRule.ANY, Pace.FASTEST, LEAF_FROM, goal);
			assertTrue(hops(result, LEAF_FROM, wide),
					"refused the raised stride from the " + leaf + " plate: " + points(result));
		}
		var near = search(leafGap(2, 2, LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, LEAF_FROM, goal);
		assertFalse(hops(near, LEAF_FROM, wide),
				"took the raised stride off the near plate: " + points(near) + " " + List.of(near.moves()));
		assertFalse(near.reached(), "the corridor crossed over the near plate's charge: " + points(near));
		// The block the plate replaces carries the same stride: the refusal is the
		// plate's, not the raise's.
		assertTrue(hops(search(leafGap(2, 2, null), PathRule.ANY, Pace.FASTEST, LEAF_FROM, goal), LEAF_FROM, wide),
				"refused the raised stride off the block: ");
		// And the near plate still takes a level stride, whose full 3.34 of reach its
		// charge leaves room in.
		assertTrue(hops(search(leafGap(2, 1, LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, LEAF_FROM, new Point(0, 2, 0)),
				LEAF_FROM, new Point(0, 2, 3)), "refused the level stride off the near plate: ");
	}

	@Test
	void aParkourHopRecordsItsTakeOffPlateWithItsCharge() {
		// Each side records its code beside the charge, and only the near panel
		// shifts the number: the walk seams the hop from the code, and asks the
		// charge of the law as it replays the flight (Story 7.16's review, W1 and
		// W5).
		var wide = new Point(0, 2, 3);
		for (var plate : List.of(Map.entry(LEAF_NORTH, ParkourReach.TAKE_OFF_FAR_PLATE),
				Map.entry(LEAF_SOUTH, ParkourReach.TAKE_OFF_NEAR_PLATE),
				Map.entry(LEAF_EAST, ParkourReach.TAKE_OFF_SIDE_PLATE))) {
			var result = search(leafGap(2, 1, plate.getKey()), PathRule.ANY, Pace.FASTEST, LEAF_FROM,
					new Point(0, 2, 0));
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR, PathMove.WALK, PathMove.WALK, PathMove.WALK),
					List.of(result.moves()),
					"wrong moves off " + plate.getKey() + ": " + List.of(result.moves()) + " via " + points(result));
			assertEquals(plate.getValue(), result.hopPlate()[1], "wrong plate recorded: " + points(result));
			var back = ParkourReach.takeOffBack(plate.getValue());
			assertEquals(ParkourReach.charged(3 + back, false), result.hopCharged()[1], 1e-9,
					"wrong charge off " + plate.getKey() + ": " + result.hopCharged()[1]);
			assertEquals(wide, points(result).get(1), "wrong landing off " + plate.getKey() + ": " + points(result));
		}
		// The plain block records no plate and the block's own charge, and the
		// points a hop did not reach keep 0 like W1's records.
		var block = search(leafGap(2, 1, null), PathRule.ANY, Pace.FASTEST, LEAF_FROM, new Point(0, 2, 0));
		assertEquals(ParkourReach.TAKE_OFF_BLOCK, block.hopPlate()[1], "the block recorded a plate");
		assertEquals(ParkourReach.charged(3, false), block.hopCharged()[1], 1e-9, "the block's charge moved");
		assertEquals(0, block.hopPlate()[0], "the start recorded a plate");
		assertEquals(0, block.hopPlate()[3], "a walk recorded a plate");
	}

	@Test
	void aDiagonalStrideOffANearLeafPlateIsRefusedWhereTheFarOneCarries() {
		// The (3,2) diagonal flies 2.81 charged of the 3.34 a sprinter carries: the
		// far plate takes it, and the near plate's 0.8125 pushes past the law. On a
		// diagonal either of the two near edges is the near plate, and either of the
		// far two a far one, as {@link #leafLanding} reads the landing.
		var landing = new Point(4, 1, 3);
		for (var leaf : List.of(LEAF_SOUTH, LEAF_EAST)) {
			var grid = diagonalGap(3, 2).shape(leaf, 1, 0, 1);
			var result = search(grid, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
			assertTrue(hops(result, DIAGONAL_FROM, landing),
					"the (3,2) diagonal refused its " + leaf + " far plate: " + points(result));
			assertEquals(ParkourReach.TAKE_OFF_FAR_PLATE, result.hopPlate()[1], "wrong plate for " + leaf);
		}
		for (var leaf : List.of(LEAF_WEST, LEAF_NORTH)) {
			var grid = diagonalGap(3, 2).shape(leaf, 1, 0, 1);
			var result = search(grid, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
			assertFalse(hops(result, DIAGONAL_FROM, landing),
					"the (3,2) diagonal took its " + leaf + " near plate: " + points(result));
		}
	}

	@Test
	void aHeadHitterRisesHalfABlockOntoTheWindowLedge() {
		// The matrix's Head-hitter rise row, the Secretariat window: a floor half a
		// block
		// above the slab the body leaves, within the 0.2 the capped arc leaves to land
		// on.
		// The feet never change cell level, the ledge's floor, 2.0, sits exactly at the
		// take-off floor plus the apex minus the margin, 1.5 + 0.7 - 0.2, and a stride
		// of 2 cells is inside the 1.92 that apex carries to a lip half a block up
		// (Story 7.16's "R" refit, ParkourReachIT's secretariat row: the flat 2.50 is
		// what a landing at the take-off's own level gets).
		var from = new Point(0, 2, 1);
		var landing = new Point(0, 2, 3);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(window(false), PathRule.ANY, pace, from, landing);
			var message = "the window jump at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), "not hopped: " + message);
			assertEquals(List.of(from, landing), points(result), "wrong landing: " + message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), "wrong moves: " + message);
			assertEquals(List.of(), gapJumps(result), "the ledge was reached by a gap jump: " + message);
			assertEquals(cappedCost(), result.cost(), 1e-9, "wrong cost: " + message);
		}
	}

	@Test
	void aRaisedLandingTakesItsRiseOffTheCappedArc() {
		// Story 7.16's "R" refit in the shape of ParkourReachIT's ceil-25-2 row: a
		// window ledge 3 cells out, its lip half a block over the slab the body
		// leaves, under the window's own 2.5 of headroom. The apex alone would carry
		// the flat law's 2.50 cells of box across, but the arc falls to the lip's
		// height, not the floor's: 1.92 remain, the stride wants 2.2, and the body
		// drops into the void instead. Give the fall back at the ceiling - 3.0 of
		// room, an apex of 1.20, the win-30 row - and the same jump lands; keep the
		// 0.70 ceiling but the ledge at the slab's own level, no rise off the floor
		// taken out of the flight, and it lands there too.
		var from = new Point(1, 2, 2);
		var landing = new Point(4, 2, 2);
		var ledge = new Grid(6, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 2, 3, 4, 2)
				.set(Cell.OPEN, 2, 0, 2, 3, 0, 2).solid(4, 1, 2, 4, 1, 2);
		var result = search(ledge, PathRule.ANY, Pace.FASTEST, from, landing);
		var message = "the raised 3-cell ledge: " + points(result) + " " + List.of(result.moves());
		assertFalse(hops(result, from, landing), "the lip's rise was not taken off the reach: " + message);
		assertEquals(List.of(), parkourJumps(result), "a stride reached the raised ledge: " + message);
		// The roomier ceiling: a top slab leaves 3.0, capping the apex at 1.20.
		var high = ledge.shape(BlockModelTest.TOP_SLAB, 1, 4, 2).shape(BlockModelTest.TOP_SLAB, 2, 4, 2)
				.shape(BlockModelTest.TOP_SLAB, 3, 4, 2);
		var risen = search(high, PathRule.ANY, Pace.FASTEST, from, landing);
		var risenMessage = "the 1.20 apex refused the ledge: " + points(risen) + " " + List.of(risen.moves());
		assertEquals(List.of(from, landing), points(risen), risenMessage);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(risen.moves()), risenMessage);
		assertEquals(cappedCost(), risen.cost(), 1e-9, "wrong cost: " + risenMessage);
		// The flat lip: the same 0.70 apex over a landing at the take-off floor's own
		// level carries the full 2.50 across, as the old law said it would anywhere.
		var flat = new Grid(6, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 2, 3, 4, 2)
				.set(Cell.OPEN, 2, 0, 2, 3, 0, 2).shape(BlockModelTest.BOTTOM_SLAB, 4, 1, 2);
		var crossed = search(flat, PathRule.ANY, Pace.FASTEST, from, landing);
		var crossedMessage = "the flat 3-cell lip was not hopped: " + points(crossed) + " " + List.of(crossed.moves());
		assertEquals(List.of(from, landing), points(crossed), crossedMessage);
		assertEquals(cappedCost(), crossed.cost(), 1e-9, "wrong cost: " + crossedMessage);
	}

	@Test
	void noHeadHitterLandsAboveTheCappedApexsMargin() {
		// The matrix's Head-hitter too high row: the landing's floor stays 0.2 under
		// the
		// apex the ceiling caps it to, the body landing on the way down. The window
		// ledge
		// half a block higher, a floor at 2.5 against the limit of 2.0, is above it: no
		// jump, and the 1-wide corridor leaves no way round.
		var step = new Point(0, 3, 3);
		var capped = search(window(true), PathRule.ANY, Pace.FASTEST, new Point(0, 2, 1), step);
		assertFalse(capped.reached(), "a floor past the capped apex was hopped: " + points(capped));
		// The very same rise is a jump under open sky: a full apex of 1.25 carries the
		// body
		// to 2.55, so it is the ceiling's 0.7 that refuses it.
		var sky = window(true);
		sky.set(Cell.OPEN, 0, 4, 1, 0, 4, 2);
		var risen = search(sky, PathRule.ANY, Pace.FASTEST, new Point(0, 2, 1), step);
		assertTrue(risen.reached(), "the same rise failed under open sky: " + points(risen));
		// A corridor's landing a whole level up, over a 1-block gap: the arc reaches
		// 1.0
		// above the floor it leaves (0.2 of apex, none to land on), and the block at
		// 2.0 is
		// past it; under open sky the same landing is jumped.
		var up = new Point(0, 2, 4);
		var low = search(headHitter(1, 2, null).solid(0, 1, 4, 0, 1, 4), PathRule.ANY, Pace.FASTEST, TAKE_OFF, up);
		assertFalse(low.reached(), "a block up was hopped under 2 blocks of room: " + points(low));
		assertTrue(search(gapCorridor(1).solid(0, 1, 4, 0, 1, 4), PathRule.ANY, Pace.FASTEST, TAKE_OFF, up).reached(),
				"the same block up was not jumped under open sky");
	}

	@Test
	void theWalkingPaceHopsNoParkourUnderACeiling() {
		// The matrix's WALK pace row, for both kinds: ParkourReachIT landed no capped
		// jump
		// at a walking pace (its ceil-2 and secretariat rows), and the search keeps a
		// capped
		// apex a sprinter's. The corridor the sprint paces hop on one point is cut
		// walking,
		// while the same gap under open sky keeps its plain gap jump.
		var landing = new Point(0, 1, 4);
		var capped = search(headHitter(1, 2, null), PathRule.ANY, Pace.WALK, TAKE_OFF, landing);
		assertFalse(capped.reached(), "a head-hitter was cleared walking: " + points(capped));
		assertFalse(hops(capped, TAKE_OFF, landing), "the corridor was flown at WALK: " + points(capped));
		var open = search(gapCorridor(1), PathRule.ANY, Pace.WALK, TAKE_OFF, landing);
		assertTrue(open.reached(), "the plain 1-block gap was not jumped walking: " + points(open));
		assertEquals(List.of(1), gapJumps(open), "the plain gap jump was lost at WALK: " + List.of(open.moves()));
		assertTrue(parkourJumps(open).isEmpty(), "a parkour stride under open sky at WALK");
		// A diagonal under the same ceiling: the (1,1) corner, 0.62 of box, is inside
		// the 1.34 a capped arc carries, so the sprint paces leap it. A walking body
		// jumps under no ceiling at all: it steps the corner on foot, no PARKOUR move.
		var near = new Point(2, 1, 2);
		var ceiling = diagonalGap(1, 1).solid(1, 3, 1, 2, 3, 2);
		var sprinted = search(ceiling, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, near);
		assertEquals(List.of(DIAGONAL_FROM, near), points(sprinted),
				"the (1,1) diagonal was not hopped under 2 blocks of room: " + points(sprinted));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(sprinted.moves()),
				"not a parkour stride: " + List.of(sprinted.moves()));
		var walked = search(ceiling, PathRule.ANY, Pace.WALK, DIAGONAL_FROM, near);
		assertEquals(List.of(), parkourJumps(walked),
				"a capped diagonal was leapt at WALK: " + List.of(walked.moves()));
		assertTrue(walked.reached(), "no way round the capped void at WALK: " + points(walked));
		// And the (2,1) stride, 1.44 cells of box, is past a capped arc for a sprinter
		// too:
		// a ceiling shortens a diagonal as much as a straight jump.
		var far = new Point(3, 1, 2);
		var tooWide = search(diagonalGap(2, 1).solid(1, 3, 1, 3, 3, 2), PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, far);
		assertFalse(hops(tooWide, DIAGONAL_FROM, far),
				"a (2,1) diagonal was hopped under 2 blocks of room: " + points(tooWide));
	}

	@Test
	void noParkourHopThroughALeafADoorOrAPost() {
		// The matrix's Through a leaf row, for both kinds: every column the body sweeps
		// is
		// asked for, and the arc ends on the first block its box hits. Only a wall on
		// the
		// take-off's own row or file is swung past, the neo's pillar: the (2,2)
		// diagonal's
		// middle column is on neither, so a leaf across the line, a door or a fence
		// there
		// leaves the void to go round.
		for (var leaf : List.of(BlockModelTest.DOOR_NORTH, BlockModelTest.OPEN_TRAPDOOR_WEST)) {
			assertNoDiagonalHop(diagonalGap(2, 2).shape(leaf, 2, 1, 2), "a leaf");
		}
		var doorway = diagonalGap(2, 2);
		doorway.door(BlockModelTest.DOOR_EAST, 2, 1, 2);
		assertNoDiagonalHop(doorway, "a door");
		assertNoDiagonalHop(diagonalGap(2, 2).post(2, 1, 2, FENCE), "a post");
		// The same three in a head-hitter's gap column: it is the block in the flight
		// that
		// ends it, not the ceiling over it, and the 1-wide corridor leaves nowhere
		// else.
		var leaf = headHitter(1, 2, null);
		leaf.shape(BlockModelTest.DOOR_NORTH, 0, 1, 3);
		assertCorridorCut(leaf, "a leaf");
		var barred = headHitter(1, 2, null);
		barred.door(BlockModelTest.DOOR_EAST, 0, 1, 3);
		assertCorridorCut(barred, "a door");
		assertCorridorCut(headHitter(1, 2, null).post(0, 1, 3, FENCE), "a post");
	}

	@Test
	void noParkourHopOverAColumnTheRuleForbids() {
		// The matrix's Rule forbids row, for both kinds: the sweep asks the rule about
		// every column it flies, at the two levels the body's feet pass, and about the
		// landing, and no hop crosses a cell the rule refuses. Story 7.16's review T9
		// re-pins this list: (2, 3, 2) is gone, the block above the head being no feet
		// level a rule stands on (a straight gap never asked it either), only the
		// ceiling the arc reads.
		for (var forbidden : List.of(new Point(1, 1, 2), new Point(2, 1, 1), new Point(2, 1, 3), new Point(2, 2, 2),
				DIAGONAL_CORNER)) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			var result = search(diagonalGap(2, 2), rule, Pace.FASTEST, DIAGONAL_FROM, DIAGONAL_CORNER);
			assertFalse(hops(result, DIAGONAL_FROM, DIAGONAL_CORNER),
					"hopped a diagonal over " + forbidden + ", which the rule forbids: " + points(result));
		}
		// A head-hitter's gap column at either feet level, and its landing: the
		// corridor is
		// cut every time, the rule leaving no other way over.
		for (var forbidden : List.of(new Point(0, 1, 3), new Point(0, 2, 3), new Point(0, 1, 4))) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			var result = search(headHitter(1, 2, null), rule, Pace.FASTEST, TAKE_OFF, new Point(0, 1, 4));
			assertFalse(hops(result, TAKE_OFF, new Point(0, 1, 4)),
					"flew the gap over " + forbidden + ", which the rule forbids: " + points(result));
			assertFalse(result.reached(),
					"crossed the corridor over " + forbidden + ", which the rule forbids: " + points(result));
		}
	}

	// Story 7.16's review package P3: the diagonal sweep is decided by its
	// cheap geometry first, so an open floor costs no read and no rule ask
	// for the columns it never flies, and a hop's columns are asked at the
	// two levels its feet pass.

	/**
	 * A rule that allows every position and records each one it is asked about,
	 * once per cell (the search caches its answer).
	 */
	private static PathRule recording(List<Point> asked) {
		return (view, x, y, z) -> {
			asked.add(new Point(x, y, z));
			return true;
		};
	}

	@Test
	void aDiagonalSweepOverAnOpenFloorAsksTheRuleForNoColumnItFlies() {
		// Review T8: on open floor every swept column is ground, so the void
		// mask drops each (a, b) rectangle before its sweep is read. None of
		// its 74 columns costs a rule ask, an arc read or a node slot. What
		// the search does ask about is where a move stands the body or passes
		// through it, and on a floor with no gap, no column and no post, every
		// such cell is a feet cell: no ask above the level the body walks on,
		// which is what the diagonal sweep used to add at feet +1 and +2
		// (review T9).
		var from = new Point(1, 1, 1);
		var to = new Point(8, 1, 8);
		var asked = new ArrayList<Point>();
		var result = search(new Grid(9, 9), recording(asked), Pace.FASTEST, from, to);
		assertTrue(result.reached(), "the open floor was not crossed: " + points(result));
		assertAdjacent(result);
		assertFalse(List.of(result.moves()).contains(PathMove.PARKOUR),
				"a corner of an open floor was hopped: " + points(result));
		assertFalse(asked.isEmpty(), "the search asked the rule for nothing at all");
		for (var at : asked) {
			assertTrue(at.y() <= 1, "the rule was asked above the body's feet, at " + at);
		}
	}

	@Test
	void aDiagonalHopAsksTheRuleForTheLevelsTheBodyPasses() {
		// Review T9, with the sweep actually run: the (2,2) hop over the void
		// flies the columns between the islands, and the rule is asked about
		// each of them at the feet level and the head level, like a straight
		// gap's columns (AStarSearch#gapsAllowed). The block over the head is
		// the arc's ceiling, read by ceilingRise and never a feet level a rule
		// stands on: (2, 3, 2) is not asked.
		var asked = new ArrayList<Point>();
		var result = search(diagonalGap(2, 2), recording(asked), Pace.FASTEST, DIAGONAL_FROM, DIAGONAL_CORNER);
		var message = "the (2,2) hop over the void: " + points(result) + " " + List.of(result.moves());
		assertEquals(List.of(DIAGONAL_FROM, DIAGONAL_CORNER), points(result), "not hopped: " + message);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
		assertTrue(asked.contains(new Point(2, 1, 2)), "the swept column was never asked: " + asked);
		assertTrue(asked.contains(new Point(2, 2, 2)), "the swept column's head was never asked: " + asked);
		assertFalse(asked.contains(new Point(2, 3, 2)), "the block above the head was asked: " + asked);
		for (var at : asked) {
			assertTrue(at.y() >= 1 && at.y() <= 2, "the rule was asked outside the levels the hop passes, at " + at);
		}
	}

	// Story 7.16: the neo, the climb jump, the gap over water and the leaf edge
	// (Package A3). The neo swings round a full pillar on the take-off's row or
	// file;
	// the climb jump leaves a ladder or vine; the Jardin's landing holds a leaf on
	// its
	// far edge, over a pond column.

	/** The neo's take-off, and its landing: 2 along one axis, 1 along the other. */
	private static final Point NEO_FROM = new Point(1, 1, 1);

	private static final Point NEO_LANDING = new Point(3, 1, 2);

	/**
	 * The neo's pillar on the take-off's row: a full block at (2,1,1), feet and
	 * head.
	 */
	private static Grid neoRow() {
		return diagonalGap(2, 1).solid(2, 1, 1, 2, 2, 1);
	}

	/**
	 * The same neo with its pillar on the take-off's file: (1,1,2) - the run's own
	 * file, which Story 7.16's "R" refit measured as jumped onto rather than swung
	 * round ({@code ParkourReachIT}'s T7).
	 */
	private static Grid neoFile() {
		return diagonalGap(2, 1).solid(1, 1, 2, 1, 2, 2);
	}

	@Test
	void aNeoSwingsRoundAPillarOnTheTakeOffsRowNotItsFile() {
		// The matrix's Neo row: a 1-wide wall between the take-off and the landing, on
		// the take-off's own row, with the side column beside it clear. The pillar is
		// one PARKOUR point at the sprint paces, costed its flight. The same pillar in
		// the file the run goes down is no wall to swing: Story 7.16's "R" refit
		// measured it landed on top of, and the search now goes round it.
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(neoRow(), PathRule.ANY, pace, NEO_FROM, NEO_LANDING);
			var message = "the neo at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), "not hopped: " + message);
			assertEquals(List.of(NEO_FROM, NEO_LANDING), points(result), "wrong landing: " + message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), "wrong moves: " + message);
			assertEquals(parkourCost(pace, Math.hypot(2, 1)), result.cost(), 1e-9, "wrong cost: " + message);
			// The file pillar: refused, but the landing is still reached the long way
			// round, so this pins the refused hop and not an unreachable goal.
			var filed = search(neoFile(), PathRule.ANY, pace, NEO_FROM, NEO_LANDING);
			var filedMessage = "the file neo at " + pace + ": " + points(filed) + " " + List.of(filed.moves());
			assertFalse(hops(filed, NEO_FROM, NEO_LANDING), "swung a pillar in the run's file: " + filedMessage);
			assertTrue(filed.reached(), "no way round the file pillar: " + filedMessage);
		}
	}

	@Test
	void aNeoIsNotJumpedWhenItsSweptSideColumnIsBlocked() {
		// The matrix's Neo blocked side. The (2,1) neo from (1,1,1) to (3,1,2) sweeps
		// the
		// column beside the landing's line (2,1,2) between the take-off and the
		// landing,
		// and that one column alone refuses the hop: no other swept column to swing
		// past
		// it is clear (Story 7.16's review T18; the old (2,1,0) wall sat outside the
		// swept
		// rectangle z 1..2 and never mattered). The landing is still reached the long
		// way
		// round, so the test pins the refused hop, not an unreachable goal.
		var blocked = neoRow().solid(2, 1, 2, 2, 2, 2);
		var result = search(blocked, PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		var message = "the blocked-side neo at FASTEST: " + points(result) + " " + List.of(result.moves());
		assertFalse(hops(result, NEO_FROM, NEO_LANDING), "hopped a neo past its blocked swept side: " + message);
		assertTrue(result.reached(), "no way round the blocked side: " + message);

		// Control: a wall on the pillar's far side (2,1,0), outside the swept
		// rectangle,
		// is no obstacle to the flight, so the same neo still hops straight to the
		// landing.
		var clear = neoRow().solid(2, 1, 0, 2, 2, 0);
		var hopped = search(clear, PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		assertEquals(List.of(NEO_FROM, NEO_LANDING), points(hopped),
				"a wall outside the swept column stopped the neo: " + points(hopped) + " " + List.of(hopped.moves()));
	}

	@Test
	void noNeoThroughALeafOrAgainstTheRule() {
		// The matrix's Through a leaf and Rule forbids rows for the neo: a leaf in the
		// swept side column is no void to fly over, and a rule that forbids any swept
		// cell refuses the hop. Story 7.16's review T19: each forbidden swept cell must
		// still let the search reach the landing the long way round, so the refused hop
		// is
		// pinned to the rule and not to an unreachable goal — and the head-level cell
		// (2,2,2) (the side column's cell at y + 1) belongs with the feet-level ones,
		// which is the one Story 7.16's review T9 leaves asked (only the y + 2 one,
		// (2,3,2), goes away).
		var leaf = neoRow().shape(BlockModelTest.DOOR_NORTH, 2, 1, 2);
		var through = search(leaf, PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		assertFalse(hops(through, NEO_FROM, NEO_LANDING), "hopped a neo through a leaf: " + points(through));
		for (var forbidden : List.of(new Point(2, 1, 1), new Point(2, 1, 2), new Point(2, 2, 2), new Point(1, 1, 2))) {
			PathRule rule = (view, x, y, z) -> !forbidden.equals(new Point(x, y, z));
			var result = search(neoRow(), rule, Pace.FASTEST, NEO_FROM, NEO_LANDING);
			var message = "the neo against a rule on " + forbidden + ": " + points(result) + " "
					+ List.of(result.moves());
			assertFalse(hops(result, NEO_FROM, NEO_LANDING),
					"hopped a neo over " + forbidden + ", which the rule forbids: " + message);
			assertTrue(result.reached(), "a rule off the flight made the landing unreachable: " + message);
		}
		// Forbidding the landing itself is different: no path can end on a forbidden
		// cell,
		// so the meaningful assertion is that the goal is never reached, not that the
		// single hop is refused (which any detour would also satisfy).
		PathRule forbidLanding = (view, x, y, z) -> !NEO_LANDING.equals(new Point(x, y, z));
		assertFalse(search(neoRow(), forbidLanding, Pace.FASTEST, NEO_FROM, NEO_LANDING).reached(),
				"reached a landing the rule forbids");
	}

	@Test
	void aNeoBeyondTheWalkingReachIsNotJumpedWalking() {
		// The matrix's WALK pace row for the neo: a landing 3 along and 1 across is
		// 2.36 cells of box past the take-off, beyond the 1.85 a walking body clears
		// and within the sprint reach. Walking, the search finds no PARKOUR move.
		var far = new Point(4, 1, 2);
		var grid = diagonalGap(3, 1).solid(2, 1, 1, 2, 2, 1);
		var sprint = search(grid, PathRule.ANY, Pace.FASTEST, NEO_FROM, far);
		assertEquals(List.of(NEO_FROM, far), points(sprint), "not hopped at FASTEST: " + points(sprint));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(sprint.moves()),
				"wrong moves at FASTEST: " + List.of(sprint.moves()));
		var walked = search(grid, PathRule.ANY, Pace.WALK, NEO_FROM, far);
		assertEquals(List.of(), parkourJumps(walked), "a neo beyond the walking reach was leapt: " + points(walked));
		assertFalse(hops(walked, NEO_FROM, far), "hopped a neo at WALK: " + points(walked));
	}

	/**
	 * A vine on the corridor (0,1,2) to (0,3,2), climbable and pressing east, over
	 * a 1-block gap at z 3: the climb cell a leap leaves from.
	 */
	private static Grid vineTakeOff() {
		return new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 3).vine(0, 1, 3, 2, BlockModel.EAST);
	}

	@Test
	void aClimbJumpLeavesAVineForTheLandingTwoBlocksOut() {
		// The matrix's Climb jump row: a climbable column whose landing sits 2 blocks
		// from it (one gap column between), on the same level. The body leaves the
		// vine itself, so the jump's first point is the climb cell. The 1-block leap is
		// inside the walking reach too.
		var from = new Point(0, 1, 2);
		var landing = new Point(0, 1, 4);
		for (var pace : Pace.values()) {
			var result = search(vineTakeOff(), PathRule.ANY, pace, from, landing);
			var message = "the vine leap at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), "not leapt: " + message);
			assertEquals(List.of(from, landing), points(result), "wrong landing: " + message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), "wrong moves: " + message);
			assertEquals(climbHopCost(), result.cost(), 1e-9, "wrong cost: " + message);
		}
		// Through a leaf: a trapdoor's leaf in the gap column is a block the leap hits.
		var leaf = vineTakeOff().shape(BlockModelTest.DOOR_NORTH, 0, 1, 3);
		assertFalse(hops(search(leaf, PathRule.ANY, Pace.FASTEST, from, landing), from, landing),
				"leapt through a leaf in the gap");
		// Rule forbids: the gap column refused, the leap is not made.
		PathRule forbidGap = (view, x, y, z) -> !(x == 0 && y == 1 && z == 3);
		assertFalse(hops(search(vineTakeOff(), forbidGap, Pace.FASTEST, from, landing), from, landing),
				"leapt over a column the rule forbids");
	}

	@Test
	void aClimbJumpOverAWiderGapLeapsTwoDownAtSprintOnly() {
		// WALK pace row for the climb jump, and Story 7.16's CLM for the sprinting one:
		// a leap 3 blocks out of the rung the body hangs on is beyond the hang table's
		// carry at either pace - its {@code hang-*-2} level rows fell in every round -
		// and
		// a sprinting body crosses it only from the rung two higher, buying the column
		// back with the fall. See the {@code hang-*} rows of {@code ParkourReachIT}.
		var grid = new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 4).vine(0, 1, 3, 2, BlockModel.EAST);
		var from = new Point(0, 1, 2);
		var landing = new Point(0, 1, 5);
		var sprint = search(grid, PathRule.ANY, Pace.FASTEST, from, landing);
		assertFalse(hops(sprint, from, landing), "the level 3-block leap was made: " + points(sprint));
		assertTrue(hops(sprint, new Point(0, 3, 2), landing),
				"the 3-block leap was not made off the top rung: " + points(sprint));
		var walked = search(grid, PathRule.ANY, Pace.WALK, from, landing);
		assertFalse(hops(walked, from, landing), "the 3-block leap was made walking: " + points(walked));
		assertFalse(hops(walked, new Point(0, 3, 2), landing), "the 3-block drop was made walking: " + points(walked));
	}

	@Test
	void aClimbJumpLeavesALadderAwayFromItsWall() {
		// The same leap off a ladder nailed to a wall: the body presses east into it
		// and leaps west, over the open column at x 2, onto the floor at x 1.
		var grid = new Grid(5, 0).solid(4, 1, 0, 5, 3, 0).ladder(3, 1, 3, 0, BlockModel.EAST).set(Cell.OPEN, 2, 0, 0, 2,
				0, 0);
		var from = new Point(3, 1, 0);
		var landing = new Point(1, 1, 0);
		var result = search(grid, PathRule.ANY, Pace.FASTEST, from, landing);
		assertEquals(List.of(from, landing), points(result), "the ladder leap: " + points(result));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()),
				"wrong moves: " + List.of(result.moves()));
		assertEquals(climbHopCost(), result.cost(), 1e-9, "the ladder leap's cost");
	}

	@Test
	void aClimbJumpLandsOneLevelLower() {
		// The matrix's Climb jump row, same level or lower: a vine from feet 2 over a
		// 1-block gap, the landing a block lower on the far floor.
		var grid = new Grid(0, 12).solid(0, 1, 2, 0, 1, 2).set(Cell.OPEN, 0, 0, 3, 0, 0, 3).vine(0, 2, 3, 2,
				BlockModel.EAST);
		var from = new Point(0, 2, 2);
		var landing = new Point(0, 1, 4);
		var result = search(grid, PathRule.ANY, Pace.FASTEST, from, landing);
		assertEquals(List.of(from, landing), points(result), "the lower leap: " + points(result));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()),
				"wrong moves: " + List.of(result.moves()));
	}

	/**
	 * The Jardin's pond: a 1-block gap whose column is water two levels under the
	 * take-off's feet (the take-off's floor at y 1, the water at y 0), and the
	 * landing (0,2,0) a cell holding an open trapdoor's leaf, the leaf's top the
	 * floor the body lands on. The jump comes from the south, so a leaf on the
	 * landing's south edge faces the take-off, a north one faces away, and an east
	 * or west one is on the side (Story 7.16's Package A5).
	 */
	private static Grid pond(List<BoundingBox> leaf) {
		return new Grid(2, 4).solid(0, 1, 2, 0, 1, 2).set(Cell.LIQUID, 0, 0, 1, 0, 0, 1).shape(leaf, 0, 1, 0);
	}

	/**
	 * The Jardin's pond as the search reads it: the water one level UNDER the
	 * take-off's feet, in the gap column itself (the take-off's floor at y 1, the
	 * body's feet at y 2, the water's surface at y 1). Story 7.16's review T17: the
	 * gap's and the arc's column checks read the water column from the level under
	 * the body's feet ({@code y - 1}) up, so the surface has to sit there for the
	 * LIQUID to be flown over at all; a column whose {@code y - 1} is default OPEN
	 * (the pond {@link #pond(List)} draws two levels down) never consults the
	 * water.
	 */
	private static Grid pondSurface(List<BoundingBox> leaf) {
		return new Grid(2, 4).solid(0, 1, 2, 0, 1, 2).set(Cell.LIQUID, 0, 1, 1, 0, 1, 1).shape(leaf, 0, 1, 0);
	}

	/**
	 * The same near-edge leaf over a dry void (the gap column has no water), the
	 * control that shows it is the wet column which turns 7.4's plain gap jump into
	 * the flown parkour.
	 */
	private static Grid pondDry(List<BoundingBox> leaf) {
		return new Grid(2, 4).solid(0, 1, 2, 0, 1, 2).set(Cell.OPEN, 0, 0, 1, 0, 1, 1).shape(leaf, 0, 1, 0);
	}

	/**
	 * A leaf standing on its cell's south edge (the shapes {@code BlockModelTest}
	 * names).
	 */
	private static final List<BoundingBox> LEAF_SOUTH = List.of(new BoundingBox(0, 0, 13 / 16.0, 1, 1, 1));

	private static final List<BoundingBox> LEAF_NORTH = BlockModelTest.DOOR_NORTH;

	private static final List<BoundingBox> LEAF_EAST = BlockModelTest.DOOR_EAST;

	private static final List<BoundingBox> LEAF_WEST = BlockModelTest.OPEN_TRAPDOOR_WEST;

	private static final Point POND_FROM = new Point(0, 2, 2);

	private static final Point POND_LANDING = new Point(0, 2, 0);

	@Test
	void aOneBlockGapOverWaterIsJumpedOntoALeafsNearEdgeAtEveryPace() {
		// The matrix's Gap over water row, the landing on the leaf's top, and the water
		// set one level UNDER the take-off's feet so the search actually reads it
		// (Story
		// 7.16's review T17): the gap column is read from the level under the body's
		// feet
		// up, so the surface has to sit at y − 1 (the pond() fixture, two levels down,
		// never consults the water). The plain gap demands Cell.OPEN there, so a wet
		// column is no walkable gap — the flown PARKOUR is the only hop the arc offers.
		for (var pace : Pace.values()) {
			var grid = pondSurface(LEAF_SOUTH);
			var result = search(grid, PathRule.ANY, pace, POND_FROM, POND_LANDING);
			var message = "the water gap at " + pace + ": " + points(result) + " " + List.of(result.moves());
			// The fixture really holds water where the arc reads it (the cell under the
			// take-off's feet level), so this is a gap over water and not a dry void.
			assertEquals(Cell.LIQUID, grid.cell(POND_FROM.x, POND_FROM.y - 1, 1),
					"the gap column is not wet: " + message);
			assertTrue(result.reached(), "not jumped: " + message);
			assertEquals(List.of(POND_FROM, POND_LANDING), points(result), "wrong landing: " + message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), "wrong moves: " + message);
			assertEquals(parkourCost(pace, 2), result.cost(), 1e-9, "wrong cost: " + message);
			// Never lands in the water: no node of the body stands in the wet cell.
			assertFalse(points(result).contains(new Point(0, 1, 1)), "landed in the water: " + points(result));
		}
		// The same jump over a dry void is the plain 7.4 gap (Cell.OPEN under the feet
		// is walkable-over, so it is a gap, not the parkour the wet column forces): the
		// move class differs only because the water was read, which is what pins it.
		var dry = search(pondDry(LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, POND_FROM, POND_LANDING);
		assertEquals(List.of(PathMove.START, PathMove.GAP_JUMP), List.of(dry.moves()),
				"a dry gap is not the plain jump: " + points(dry) + " " + List.of(dry.moves()));
		// Void and no floor: the gap column dry and the landing column a shaft to
		// nothing
		// (the grid's default ground plane at y 0 cleared out), so the leap dies.
		var noFloor = new Grid(2, 4).solid(0, 1, 2, 0, 1, 2).set(Cell.OPEN, 0, 0, 1, 0, 1, 1).set(Cell.OPEN, 0, 0, 0, 0,
				1, 0);
		for (var pace : Pace.values()) {
			var result = search(noFloor, PathRule.ANY, pace, POND_FROM, POND_LANDING);
			assertFalse(result.reached(),
					"jumped onto nothing at " + pace + ": " + points(result) + " " + List.of(result.moves()));
		}
		// Through a leaf in the gap column: a block the leap hits, so no jump.
		var leaf = pondSurface(LEAF_SOUTH).shape(BlockModelTest.DOOR_NORTH, 0, 1, 1);
		assertFalse(hops(search(leaf, PathRule.ANY, Pace.FASTEST, POND_FROM, POND_LANDING), POND_FROM, POND_LANDING),
				"jumped a leaf in the water gap");
		// Rule forbids the water column: no jump over it.
		PathRule forbidWater = (view, x, y, z) -> !(x == 0 && y == 2 && z == 1);
		assertFalse(hops(search(pondSurface(LEAF_SOUTH), forbidWater, Pace.FASTEST, POND_FROM, POND_LANDING), POND_FROM,
				POND_LANDING), "jumped over a column the rule forbids");
	}

	@Test
	void aLeafsFarOrSideEdgeOverAVoidIsNoLanding() {
		// Story 7.16's Package A5: the same pond, the leaf nailed to the edge the body
		// does not come from, and nothing past the landing to catch it. The body would
		// hang over the gap it crossed, so the landing is refused at every pace.
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_WEST)) {
			for (var pace : Pace.values()) {
				var result = search(pond(leaf), PathRule.ANY, pace, POND_FROM, POND_LANDING);
				assertFalse(hops(result, POND_FROM, POND_LANDING),
						"jumped onto " + leaf + " at " + pace + ": " + points(result) + " " + List.of(result.moves()));
			}
		}
	}

	/**
	 * The same pond one cell wider, so the cell beyond the landing at z −1 can hold
	 * the ground, or a second leaf, or a slab that stops short of the landing's
	 * feet.
	 */
	private static Grid pondBeyond(List<BoundingBox> leaf, List<BoundingBox> beyond) {
		var grid = new Grid(0, -1, 0, 2, 4).solid(0, 1, 2, 0, 1, 2).set(Cell.LIQUID, 0, 0, 1, 0, 0, 1).shape(leaf, 0, 1,
				0);
		return beyond == null ? grid : grid.shape(beyond, 0, 1, -1);
	}

	@Test
	void aLeafsFarEdgeIsLandedOnWhenTheGroundBeyondCatchesIt() {
		// The Jardin as the map has it: the bank goes on past the landing and its floor
		// is as high as the leaf's top, so the overshoot stands there and the far-edge
		// leaf is a landing after all.
		for (var pace : Pace.values()) {
			var grid = pondBeyond(LEAF_NORTH, null).solid(0, 1, -1, 0, 1, -1);
			var result = search(grid, PathRule.ANY, pace, POND_FROM, POND_LANDING);
			var message = "the far leaf over ground at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(hops(result, POND_FROM, POND_LANDING), "not jumped: " + message);
			assertEquals(POND_LANDING, last(result), "wrong landing: " + message);
		}
		// A second leaf catches nothing: it is no floor to stand past.
		assertFalse(
				hops(search(pondBeyond(LEAF_NORTH, LEAF_NORTH), PathRule.ANY, Pace.FASTEST, POND_FROM, POND_LANDING),
						POND_FROM, POND_LANDING),
				"caught on a second leaf");
		// A floor half a block under the landing's feet catches nothing either. The
		// goal
		// is still reached, by walking the slab, never by a hop onto the leaf.
		var slabbed = search(pondBeyond(LEAF_NORTH, BlockModelTest.BOTTOM_SLAB), PathRule.ANY, Pace.FASTEST, POND_FROM,
				POND_LANDING);
		assertFalse(hops(slabbed, POND_FROM, POND_LANDING),
				"caught on a floor under the feet level: " + points(slabbed));
	}

	/**
	 * A take-off on the bank's lone column at z 6..7 and a landing at (a, 2, 6 − b)
	 * held by a leaf alone: the strip z 2..5 is void on its floor level, the ground
	 * stops at z 2, and the bank stands only at x 0 — no stood-on cell is adjacent
	 * to the landing, so a hop is the only way onto it and the search's choice
	 * between the flight and a rim-walk is never in question (Story 7.16's P2 made
	 * a corner step along a wide bank cheaper than any hop).
	 */
	private static Grid leafIsland(int a, int b, List<BoundingBox> leaf) {
		var grid = new Grid(0, 1, 1, 3, 7).set(Cell.OPEN, 1, 1, 6, 3, 1, 7).set(Cell.OPEN, 0, 1, 2, 3, 1, 5);
		return grid.shape(leaf, a, 1, 6 - b);
	}

	private static final Point ISLAND_FROM = new Point(0, 2, 6);

	@Test
	void aDiagonalHopTakesTheLeafOnItsDominantAxisNearEdge() {
		// 1 along x, 2 along z: the z hop decides, so the landing's south edge is the
		// near one, and its west edge is a side one.
		var to = new Point(1, 2, 4);
		assertTrue(hops(search(leafIsland(1, 2, LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, to), ISLAND_FROM,
				to), "refused the diagonal's near leaf");
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_WEST)) {
			assertFalse(
					hops(search(leafIsland(1, 2, leaf), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, to), ISLAND_FROM, to),
					"hopped onto the diagonal's " + leaf);
		}
		// 2 along x, 1 along z: now the x hop decides, and its near edge is the west
		// one.
		var wide = new Point(2, 2, 5);
		assertTrue(hops(search(leafIsland(2, 1, LEAF_WEST), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, wide), ISLAND_FROM,
				wide), "refused the wide diagonal's near leaf");
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_SOUTH)) {
			assertFalse(hops(search(leafIsland(2, 1, leaf), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, wide), ISLAND_FROM,
					wide), "hopped onto the wide diagonal's " + leaf);
		}
	}

	@Test
	void anEqualDiagonalTakesEitherLeafEdgeFacingTheTakeOff() {
		// 2 along both axes: either of the two near edges, west or south, is a landing,
		// and neither far one is.
		var to = new Point(2, 2, 4);
		for (var leaf : List.of(LEAF_WEST, LEAF_SOUTH)) {
			assertTrue(
					hops(search(leafIsland(2, 2, leaf), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, to), ISLAND_FROM, to),
					"refused the equal diagonal's " + leaf);
		}
		for (var leaf : List.of(LEAF_EAST, LEAF_NORTH)) {
			assertFalse(
					hops(search(leafIsland(2, 2, leaf), PathRule.ANY, Pace.FASTEST, ISLAND_FROM, to), ISLAND_FROM, to),
					"hopped onto the equal diagonal's " + leaf);
		}
	}

	@Test
	void theWindowDiagonalRefusesTheLeafOnItsSideEdgeAndTakesTheNearOne() {
		// The Secretariat's hole as the map has it: 1 along x, 3 along z, onto the leaf
		// of the trapdoor at 198 12 147. Its facing is west, so the plate stands on the
		// cell's east edge: a side edge for a hop the z axis decides, and no landing.
		// Facing north (the plate on the south edge) is the jump the human makes.
		var to = new Point(1, 2, 3);
		var from = new Point(0, 2, 6);
		assertFalse(hops(search(leafIsland(1, 3, LEAF_EAST), PathRule.ANY, Pace.FASTEST, from, to), from, to),
				"the window's east leaf was hopped");
		assertTrue(hops(search(leafIsland(1, 3, LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, from, to), from, to),
				"the window's near leaf was refused");
	}

	@Test
	void aHopOneLevelUpTakesALeafsNearEdgeOnly() {
		// The bank at (0, 1, 6), void at z 4..5, and the landing (0,3,4) a leaf's top
		// one level up on a column whose own floor is gone. The plain gap jump asks no
		// landing face, so the leaf's own edge is the whole ruling here.
		var from = new Point(0, 2, 6);
		var to = new Point(0, 3, 4);
		assertTrue(hops(upPond(LEAF_SOUTH), PathRule.ANY, Pace.FASTEST, from, to),
				"the up hop's near leaf was refused");
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_WEST)) {
			assertFalse(hops(upPond(leaf), PathRule.ANY, Pace.FASTEST, from, to),
					"the up hop's " + leaf + " was taken");
		}
	}

	/** The bank at z 6, void at z 4..5, and (0,2,4) a leaf with air under it. */
	private static Grid upPond(List<BoundingBox> leaf) {
		return new Grid(0, 3, 1, 0, 6).set(Cell.OPEN, 0, 1, 4, 0, 1, 5).shape(leaf, 0, 2, 4);
	}

	/** The paces a body sprints its hops at. */
	private static final List<Pace> SPRINTS = List.of(Pace.SPRINT, Pace.FASTEST);

	/** A step height that climbs a whole block. */
	private static final double WHOLE_STEP = 1.1;

	/** The take-off of {@link #plateOverShaft} and {@link #cornerPlate}. */
	private static final Point PLATE_FROM = new Point(0, 5, 0);

	/**
	 * A 1-wide corridor over a void, run south from {@link #PLATE_FROM}: {@code n}
	 * gap columns, water in the row under the body's feet when {@code wet}, a leaf
	 * whose top stands {@code dy} levels from the take-off's floor, and a floor
	 * beyond it as high as that top.
	 */
	private static Grid plateOverShaft(int n, int dy, List<BoundingBox> leaf, boolean wet) {
		int z = n + 1;
		return new Grid(0, 0, 0, 0, z + 1).set(Cell.OPEN, 0, 0, 1, 0, 0, z).solid(0, 4, 0, 0, 4, 0)
				.set(wet ? Cell.LIQUID : Cell.OPEN, 0, 4, 1, 0, 4, n).shape(leaf, 0, 4 + dy, z)
				.solid(0, 4 + dy, z + 1, 0, 4 + dy, z + 1);
	}

	/** Asserts whether a hop of any kind lands on {@code to} from the take-off. */
	private static void assertHop(boolean offered, Grid grid, Pace pace, double step, Point from, Point to,
			String what) {
		var result = search(grid, pace, step, from, to);
		assertEquals(offered, hops(result, from, to),
				what + " at " + pace + ", step " + step + ": " + points(result) + " " + List.of(result.moves()));
	}

	/**
	 * Asserts the hop onto the {@link #plateOverShaft} leaf over dry and wet gaps:
	 * the plain gap jump's and the parkour one's.
	 */
	private static void assertPlate(boolean offered, int n, int dy, List<BoundingBox> leaf, Pace pace) {
		var to = new Point(0, 5 + dy, n + 1);
		var what = "the leaf " + leaf + " over " + n + " columns, " + dy + " up";
		assertHop(offered, plateOverShaft(n, dy, leaf, false), pace, 0.6, PLATE_FROM, to, "dry, " + what);
		if (n <= AStarSearch.MAX_PARKOUR_GAP) {
			assertHop(offered, plateOverShaft(n, dy, leaf, true), pace, 0.6, PLATE_FROM, to, "wet, " + what);
		}
	}

	@Test
	void aFarPlateIsChargedTheWayToItsFarEdge() {
		// Story 7.22, ParkourReachIT.measureFarPlateLandings, 16 hops a row.
		for (int dy = 1; dy >= -3; dy--) {
			assertPlate(dy < 1, 1, dy, LEAF_SOUTH, Pace.WALK);
			for (var pace : SPRINTS) {
				assertPlate(true, 1, dy, LEAF_SOUTH, pace);
				assertPlate(dy < 1, 2, dy, LEAF_SOUTH, pace);
				assertPlate(dy < 0, 3, dy, LEAF_SOUTH, pace);
			}
		}
	}

	@Test
	void aNearOrSidePlateIsChargedNothingMore() {
		for (var leaf : List.of(LEAF_EAST, LEAF_WEST)) {
			assertPlate(true, 1, 1, leaf, Pace.WALK);
			for (var pace : SPRINTS) {
				assertPlate(true, 2, 1, leaf, pace);
				assertPlate(true, 3, 0, leaf, pace);
			}
		}
		// The near panel one level up is the plain gap jump's alone (see entersFree).
		var up = new Point(0, 6, 2);
		assertHop(true, plateOverShaft(1, 1, LEAF_NORTH, false), Pace.WALK, 0.6, PLATE_FROM, up, "the near leaf");
		for (var pace : SPRINTS) {
			assertPlate(true, 3, 0, LEAF_NORTH, pace);
		}
	}

	@Test
	void aFarPlateRecordsItsExtraCharge() {
		var to = new Point(0, 5, 2);
		var far = search(plateOverShaft(1, 0, LEAF_SOUTH, true), PathRule.ANY, Pace.WALK, PLATE_FROM, to);
		assertEquals(PathMove.PARKOUR, far.moves()[1]);
		assertEquals(ParkourReach.charged(2 + ParkourReach.FAR_LAND, false), far.hopCharged()[1], 1e-9);
		var side = search(plateOverShaft(1, 0, LEAF_EAST, true), PathRule.ANY, Pace.WALK, PLATE_FROM, to);
		assertEquals(ParkourReach.charged(2, false), side.hopCharged()[1], 1e-9);
	}

	@Test
	void aFloorOneStepUnderAFarPlateSavesAShortHop() {
		record Row(int n, int dy, Pace pace) {
		}
		for (var row : List.of(new Row(1, 1, Pace.WALK), new Row(2, 1, Pace.SPRINT), new Row(2, 1, Pace.FASTEST),
				new Row(3, 0, Pace.SPRINT), new Row(3, 0, Pace.FASTEST))) {
			int z = row.n + 1;
			var to = new Point(0, 5 + row.dy, z);
			for (boolean wet : row.n <= AStarSearch.MAX_PARKOUR_GAP ? List.of(false, true) : List.of(false)) {
				var saved = plateOverShaft(row.n, row.dy, LEAF_SOUTH, wet).solid(0, 3 + row.dy, z, 0, 3 + row.dy, z);
				assertHop(true, saved, row.pace, WHOLE_STEP, PLATE_FROM, to, "a step under, " + row);
				assertHop(false, saved, row.pace, 0.6, PLATE_FROM, to, "a step under, " + row);
				var deeper = plateOverShaft(row.n, row.dy, LEAF_SOUTH, wet).solid(0, 2 + row.dy, z, 0, 2 + row.dy, z);
				assertHop(false, deeper, row.pace, WHOLE_STEP, PLATE_FROM, to, "two steps under, " + row);
			}
		}
	}

	/**
	 * A lone take-off at {@link #PLATE_FROM} and, {@code a} cells east and
	 * {@code b} south over a void, a leaf on the far edge of the hop's dominant
	 * axis, with the floor beyond it on that axis.
	 */
	private static Grid cornerPlate(int a, int b, List<BoundingBox> leaf) {
		boolean alongX = leaf == LEAF_EAST;
		return new Grid(0, 0, 0, 4, 4).set(Cell.OPEN, 0, 0, 0, 4, 0, 4).solid(0, 4, 0, 0, 4, 0).shape(leaf, a, 4, b)
				.solid(alongX ? a + 1 : a, 4, alongX ? b : b + 1, alongX ? a + 1 : a, 4, alongX ? b : b + 1);
	}

	@Test
	void aDiagonalHopIsChargedTheWayToAFarPlateToo() {
		// Story 7.22, ParkourReachIT.measureFarPlateLandings: of 16 hops the walked
		// (2,1) fell 4 times, the sprinted (3,2) and (2,3) 2 and 8 times; every other
		// row stood.
		record Row(int a, int b, List<BoundingBox> leaf, boolean walked, boolean sprinted) {
		}
		for (var row : List.of(new Row(1, 1, LEAF_EAST, true, true), new Row(1, 1, LEAF_SOUTH, true, true),
				new Row(2, 1, LEAF_EAST, false, true), new Row(1, 2, LEAF_SOUTH, false, true),
				new Row(2, 2, LEAF_EAST, false, true), new Row(2, 2, LEAF_SOUTH, false, true),
				new Row(3, 1, LEAF_EAST, false, true), new Row(3, 2, LEAF_EAST, false, false),
				new Row(2, 3, LEAF_SOUTH, false, false))) {
			var to = new Point(row.a, 5, row.b);
			var grid = cornerPlate(row.a, row.b, row.leaf);
			assertHop(row.walked, grid, Pace.WALK, 0.6, PLATE_FROM, to, row.toString());
			for (var pace : SPRINTS) {
				assertHop(row.sprinted, grid, pace, 0.6, PLATE_FROM, to, row.toString());
				assertHop(true, cornerBlock(row.a, row.b), pace, 0.6, PLATE_FROM, to, "the block, " + row);
			}
		}
		// A side panel, and a floor one step under the far one, as before.
		var to = new Point(2, 5, 1);
		var side = cornerPlate(2, 1, LEAF_EAST).shape(LEAF_SOUTH, 2, 4, 1);
		assertHop(true, side, Pace.WALK, 0.6, PLATE_FROM, to, "the side leaf");
		var saved = cornerPlate(2, 1, LEAF_EAST).solid(2, 3, 1, 2, 3, 1);
		assertHop(true, saved, Pace.WALK, WHOLE_STEP, PLATE_FROM, to, "a step under");
		assertHop(false, saved, Pace.WALK, 0.6, PLATE_FROM, to, "a step under");
	}

	@Test
	void aRubbingLineIsChargedTheWayToAFarPlateToo() {
		// Past a pillar beside the take-off, 1.41 of 1.85 walked; past ground beside a
		// line over five void columns, 3.16 of 3.34 sprinted: the plate's 0.6 is over.
		var near = new Point(1, 5, 1);
		var pillar = cornerPlate(1, 1, LEAF_EAST).solid(1, 5, 0, 1, 6, 0);
		assertHop(false, pillar, Pace.WALK, 0.6, PLATE_FROM, near, "the plate past a pillar");
		pillar.set(Cell.OPEN, 1, 5, 0, 1, 6, 0);
		assertHop(true, pillar, Pace.WALK, 0.6, PLATE_FROM, near, "the plate with no pillar");
		var block = cornerBlock(1, 1).solid(1, 5, 0, 1, 6, 0);
		assertHop(true, block, Pace.WALK, 0.6, PLATE_FROM, near, "the block past a pillar");
		var wide = new Point(3, 5, 1);
		for (var pace : SPRINTS) {
			assertHop(true, cornerPlate(1, 1, LEAF_EAST).solid(1, 5, 0, 1, 6, 0), pace, 0.6, PLATE_FROM, near,
					"the plate past a pillar");
			assertHop(false, cornerPlate(3, 1, LEAF_EAST).solid(0, 4, 1, 0, 4, 1), pace, 0.6, PLATE_FROM, wide,
					"the wide plate beside ground");
			assertHop(true, cornerBlock(3, 1).solid(0, 4, 1, 0, 4, 1), pace, 0.6, PLATE_FROM, wide,
					"the wide block beside ground");
		}
	}

	@Test
	void aRubbingLineIsHeldToWhatACeilingLeavesOfItsArc() {
		// A top slab leaves 2.5 of room, 2.50 of carry: a (2,1) beside ground flies its
		// 2.24, 2.84 onto a far plate, and a (2,2) its 2.83. The walker replays those
		// numbers, so a hop offered past them would be refused on the take-off.
		for (var pace : SPRINTS) {
			for (boolean capped : List.of(false, true)) {
				var what = capped ? "under a slab" : "under open sky";
				var plate = cornerPlate(2, 1, LEAF_EAST).solid(0, 4, 1, 0, 4, 1);
				var block = cornerBlock(2, 1).solid(0, 4, 1, 0, 4, 1);
				var wide = cornerBlock(2, 2).solid(0, 4, 1, 0, 4, 1);
				if (capped) {
					List.of(plate, block, wide).forEach(grid -> grid.shape(BlockModelTest.TOP_SLAB, 0, 7, 0));
				}
				var near = new Point(2, 5, 1);
				assertHop(!capped, plate, pace, 0.6, PLATE_FROM, near, "the (2,1) plate " + what);
				assertHop(true, block, pace, 0.6, PLATE_FROM, near, "the (2,1) block " + what);
				assertHop(!capped, wide, pace, 0.6, PLATE_FROM, new Point(2, 5, 2), "the (2,2) block " + what);
			}
		}
	}

	/** {@link #cornerPlate} along x with a full block in place of the leaf. */
	private static Grid cornerBlock(int a, int b) {
		return new Grid(0, 0, 0, 4, 4).set(Cell.OPEN, 0, 0, 0, 4, 0, 4).solid(0, 4, 0, 0, 4, 0).solid(a, 4, b, a + 1, 4,
				b);
	}

	@Test
	void aNearPlateTakeOffAndAFarPlateLandingAreChargedTogether() {
		record Row(int n, int dy, Pace pace) {
		}
		for (var row : List.of(new Row(1, 0, Pace.WALK), new Row(1, -1, Pace.WALK), new Row(1, 1, Pace.SPRINT),
				new Row(2, 0, Pace.SPRINT))) {
			var to = new Point(0, 5 + row.dy, row.n + 1);
			for (boolean wet : List.of(false, true)) {
				var grid = plateOverShaft(row.n, row.dy, LEAF_SOUTH, wet);
				assertHop(true, grid, row.pace, 0.6, PLATE_FROM, to, "off a block, " + row);
				assertHop(false, grid.shape(LEAF_NORTH, 0, 4, 0), row.pace, 0.6, PLATE_FROM, to, "off a near, " + row);
				assertHop(true, grid.shape(LEAF_SOUTH, 0, 4, 0), row.pace, 0.6, PLATE_FROM, to, "off a far, " + row);
			}
		}
	}

	@Test
	void aLeapOffAVineIsChargedMoreToAFarPlate() {
		// One gap column charges 1.2 + 0.9: within a sprinted leap's carry from two
		// down (2.29), past it one down (2.05) and past a walked one's deepest (2.02).
		for (var pace : Pace.values()) {
			for (int dy = 0; dy >= -3; dy--) {
				var to = new Point(0, 5 + dy, 2);
				var what = "off the vine, " + dy + " up";
				boolean offered = dy <= -2 && pace != Pace.WALK;
				var plate = plateOverShaft(1, dy, LEAF_SOUTH, false).vine(0, 5, 5, 0, BlockModel.EAST);
				assertHop(offered, plate, pace, 0.6, PLATE_FROM, to, "the plate " + what);
				plate.solid(0, 3 + dy, 2, 0, 3 + dy, 2);
				assertHop(offered, plate, pace, 0.6, PLATE_FROM, to, "the plate a step over a floor " + what);
				assertHop(true, plate, pace, WHOLE_STEP, PLATE_FROM, to, "the plate a step over a floor " + what);
				var block = plateOverShaft(1, dy, LEAF_SOUTH, false).vine(0, 5, 5, 0, BlockModel.EAST).solid(0, 4 + dy,
						2, 0, 4 + dy, 2);
				assertHop(true, block, pace, 0.6, PLATE_FROM, to, "the block " + what);
			}
		}
	}

	@Test
	void theSecretariatsFarPlateOneLevelUpIsNoWalkedHop() {
		// As the map has it, west from 202 12 146 over the pit at x 201.
		var grid = new Grid(198, 146, 10, 203, 146).solid(202, 11, 146, 203, 11, 146).shape(LEAF_SOUTH, 200, 11, 146)
				.shape(LEAF_WEST, 200, 12, 146).solid(198, 11, 146, 199, 12, 146);
		var from = new Point(202, 12, 146);
		var to = new Point(200, 13, 146);
		for (double step : new double[]{0.6, WHOLE_STEP}) {
			assertHop(false, grid, Pace.WALK, step, from, to, "the Secretariat's plate");
			assertHop(true, grid, Pace.FASTEST, step, from, to, "the Secretariat's plate");
		}
	}

	@Test
	void theJardinsFarPlateOverAStepIsHoppedByABodyThatClimbsIt() {
		// As the map has it, north from 190 9 103 over the pond: grass one step under
		// the plate.
		var grid = new Grid(190, 99, 5, 190, 104).solid(190, 8, 103, 190, 8, 104).solid(190, 8, 101, 190, 8, 101)
				.set(Cell.LIQUID, 190, 8, 102, 190, 8, 102).shape(LEAF_NORTH, 190, 9, 101)
				.solid(190, 9, 99, 190, 9, 100);
		var from = new Point(190, 9, 103);
		var to = new Point(190, 10, 101);
		assertHop(true, grid, Pace.WALK, WHOLE_STEP, from, to, "the Jardin's plate");
		assertHop(false, grid, Pace.WALK, 0.6, from, to, "the Jardin's plate");
		assertHop(true, grid, Pace.FASTEST, 0.6, from, to, "the Jardin's plate");
	}

	@Test
	void aLeafsTopEdgeIsStoodOnWalkedAlongAndDroppedOff() {
		// The matrix's Leaf edge row: a row of three north-edge leaves at feet level,
		// walled off on both sides at feet height, so the top edge is the only way
		// along. The body stands on the first, walks the row and drops off its end.
		var grid = new Grid(2, 6).solid(0, 1, 0, 0, 2, 6).solid(2, 1, 0, 2, 2, 6);
		for (int z = 2; z <= 4; z++) {
			grid.shape(BlockModelTest.DOOR_NORTH, 1, 1, z);
		}
		var from = new Point(1, 2, 2);
		var to = new Point(1, 1, 5);
		var result = search(grid, PathRule.ANY, from, to);
		assertTrue(result.reached(), "the leaf row was not walked: " + points(result));
		var points = points(result);
		assertEquals(from, points.getFirst(), "not stood on the leaf: " + points);
		assertTrue(points.containsAll(List.of(new Point(1, 2, 3), new Point(1, 2, 4))),
				"not walked along the leaf's top: " + points);
		assertEquals(to, points.getLast(), "not dropped off the leaf: " + points);
	}

	// Story 7.16: a hop landing beside a post (Package A6). The Secretariat's
	// window
	// jump, route (a) straight and route (b) diagonal, comes down beside the pane
	// strip the 7.18 walker then walks along: the cell's post must leave room for
	// the
	// body on the take-off's side, its floor must hold the body there, and the arc
	// is
	// asked to reach that band rather than the cell's centre.

	/** The window's take-off, on its bottom slab (Story 7.16's {@code window}). */
	private static final Point WINDOW_FROM = new Point(1, 2, 2);

	/**
	 * A pane against the window's west jamb: 2/16 thick, leaving no room beside it.
	 */
	private static final BlockModel.Footprint NARROW_PANE = new BlockModel.Footprint(2 / 16.0, 4 / 16.0, 0, 1);

	/** A wall's post from the cell's west face: only its far side is free. */
	private static final BlockModel.Footprint WEST_WALL = new BlockModel.Footprint(0, 9 / 16.0, 0, 1);

	/**
	 * What a post move costs at that pace: a walk, scaled as every walked move is
	 * (Story 7.18's {@code AStarSearch.postCost}).
	 */
	private static double postCost(Pace pace) {
		return walk(pace);
	}

	/**
	 * The Secretariat's window with its pane, as route (a) jumps it: feet at y 2 on
	 * a bottom slab at x 1 whose top is 1.5, a 1-block void at x 2, a full block 2
	 * levels above the feet cell over both (an apex of 0.70: Story 7.16's "R" refit
	 * carries it 1.92 cells of box onto the lip half a block over the slab, 2.50 to
	 * a landing at the floor's own level), and the window's edge at x 3, z 0 to 2:
	 * a floor half a block over the slab's top, carrying a 2-high pane strip along
	 * z. {@code pane} is the strip's footprint, so the same fixture stands a gap
	 * too narrow for the body or a wall flush with the jamb.
	 */
	private static Grid windowPane(BlockModel.Footprint pane) {
		var grid = new Grid(5, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 2, 2, 4, 2)
				.set(Cell.OPEN, 2, 0, 2, 2, 0, 2).solid(3, 1, 0, 3, 1, 2);
		for (int z = 0; z <= 2; z++) {
			grid.post(3, 2, z, pane).post(3, 3, z, pane);
		}
		return grid;
	}

	/**
	 * {@link #windowPane} with a fence post left standing at the slab's north face,
	 * so the only hop onto the strip leaves the slab straight east: a post is no
	 * pillar a diagonal swings past, and the (2,1) corner's sweep crosses it.
	 */
	private static Grid windowJamb() {
		return windowPane(PANE_NS).post(1, 2, 1, FENCE);
	}

	@Test
	void aHopLandsBesideAPostAndWalksTheStripOn() {
		// The matrix's pane row, route (a): one PARKOUR onto the window's edge, west of
		// the pane, then the 7.18 post walk along it. The stride is costed its cell
		// distance as any other hop is.
		var edge = new Point(3, 2, 2);
		var hop = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge);
		assertEquals(List.of(WINDOW_FROM, edge), points(hop), "not hopped beside the pane: " + points(hop));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(hop.moves()),
				"not a parkour stride: " + List.of(hop.moves()));
		assertEquals(cappedCost(), hop.cost(), 1e-9, "wrong cost: " + points(hop));
		// The same stride with a fence post left standing at the slab's north face: the
		// (2,1) diagonal is gone, so the way onto the strip is the hop and the walk.
		var strip = new Point(3, 2, 1);
		var along = search(windowJamb(), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, strip);
		assertEquals(List.of(WINDOW_FROM, edge, strip), points(along), "the strip was not walked on: " + points(along));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR, PathMove.WALK), List.of(along.moves()),
				"wrong moves: " + List.of(along.moves()));
		assertEquals(cappedCost() + postCost(Pace.FASTEST), along.cost(), 1e-9, "wrong cost: " + points(along));
		// The sprint paces both, and no plain gap jump crosses the window: its landing
		// cell holds a post, and 7.4's gap asks an open column.
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(windowJamb(), PathRule.ANY, pace, WINDOW_FROM, strip);
			assertTrue(hops(result, WINDOW_FROM, edge), "not hopped at " + pace + ": " + points(result));
			assertEquals(List.of(), gapJumps(result), "a plain gap jump onto a post cell at " + pace);
		}
		// Walking has no run to clear the ceiling with, so it holds no capped apex: the
		// window is cut at WALK, the pane being landed on or not.
		var walked = search(windowJamb(), PathRule.ANY, Pace.WALK, WINDOW_FROM, strip);
		assertFalse(hops(walked, WINDOW_FROM, edge), "a capped hop landed beside a post at WALK: " + points(walked));
		assertEquals(List.of(), parkourJumps(walked), "a parkour stride at WALK: " + List.of(walked.moves()));
		assertFalse(walked.reached(), "the window was crossed on foot: " + points(walked));
	}

	@Test
	void aBodyThatHoppedBesideAPaneStaysOnThatSideOfIt() {
		// Story 7.30, 111 12 188: the next pane has an arm to the west, the side the
		// hop comes down on. The east side is free, but behind the panes.
		var arm = new BlockModel.Footprint(0, 9 / 16.0, 0, 9 / 16.0);
		var grid = windowJamb().post(3, 2, 1, arm).post(3, 3, 1, arm);
		var edge = new Point(3, 2, 2);
		var next = new Point(3, 2, 1);
		assertTrue(hops(search(grid, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge), WINDOW_FROM, edge));
		var result = search(grid, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, next);
		assertFalse(result.reached(), "walked on through the pane: " + points(result));
		var further = windowJamb().post(3, 2, 0, arm).post(3, 3, 0, arm);
		assertTrue(search(further, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, next).reached());
		result = search(further, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 0));
		assertFalse(result.reached(), "walked on through the second pane: " + points(result));
		assertTrue(search(grid, PathRule.ANY, Pace.FASTEST, edge, next).reached(), "the east side is not free");
	}

	@Test
	void aDiagonalHopLandsBesideThePostsItFliesAlong() {
		// Route (b): the same jump off both axes, onto the strip's far corner. The
		// (2,1) corner beside the pane is landed on, and the arc comes down west of
		// the pane the way the straight hop does. The (2,2) corner, however, is the
		// window's own lip a body can not clear at this apex: Story 7.16's "R" refit
		// measured it falling into the void ({@code ParkourReachIT}'s win-25-2-2 fell,
		// while its (2,1) and (1,2) rivals landed) - the ledge half a block over the
		// take-off's slab takes that rise off the flight, leaving 1.92 cells of box
		// where the corner wants 2.03. The strip's end is walked to along it instead.
		var landing = new Point(3, 2, 0);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(windowPane(PANE_NS), PathRule.ANY, pace, WINDOW_FROM, landing);
			var message = "the (2,2) diagonal at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertFalse(hops(result, WINDOW_FROM, landing), "the (2,2) lip was hopped: " + message);
			assertTrue(result.reached(), "no way round to the strip's end: " + message);
			assertEquals(List.of(), gapJumps(result), "a plain gap jump onto a post cell at " + pace);
		}
		// One cell short along the strip: the (+2,-1) corner beside the pane is the
		// Secretariat's window lip. At this capped apex onto a lip half a block up, the
		// arc is already back below the ledge when the box reaches it, so Story 7.16's
		// SEAM (C2b retires the 199 13 149 offer) takes the diagonal away: the corner
		// is
		// gone round - the straight edge is hopped and the strip walked on - never
		// leapt
		// to diagonally.
		var next = new Point(3, 2, 1);
		var along = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, landing, next);
		assertEquals(List.of(landing, next), points(along),
				"the strip was not walked from the landing: " + points(along));
		var corner = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, next);
		assertFalse(hops(corner, WINDOW_FROM, next),
				"the (+2,-1) window corner was leapt to under its capped arc: " + points(corner));
		assertTrue(corner.reached(), "no way round onto the strip's corner: " + points(corner));
		// The same diagonal at a walking pace hops nothing under a ceiling, and a wall
		// standing from the strip's west face refuses it at every pace: the body flies
		// along posts, it never crosses one.
		var walked = search(windowPane(PANE_NS), PathRule.ANY, Pace.WALK, WINDOW_FROM, next);
		assertEquals(List.of(), parkourJumps(walked),
				"a capped diagonal was leapt at WALK: " + List.of(walked.moves()));
		assertFalse(walked.reached(), "the window was crossed diagonally on foot: " + points(walked));
		var walled = search(windowPane(WEST_WALL), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, landing);
		assertFalse(hops(walled, WINDOW_FROM, landing),
				"a diagonal flew across a wall: " + points(walled) + " " + List.of(walled.moves()));
	}

	@Test
	void noHopLandsInOrAcrossAPost() {
		// The band must be the take-off's own, and wide enough for the body: a pane
		// against the jamb leaves 3/16 of the block where the body needs its
		// {@code BODY_HALF_WIDTH} on either side of its centre, and a wall standing
		// from
		// the west face is free only past the pane, across it. Neither is a landing,
		// and
		// the window's edge is nowhere else to come down on.
		for (var pane : List.of(NARROW_PANE, WEST_WALL, PANE_EW)) {
			var grid = windowPane(pane);
			var edge = new Point(3, 2, 2);
			for (var pace : Pace.values()) {
				var result = search(grid, PathRule.ANY, pace, WINDOW_FROM, edge);
				assertFalse(hops(result, WINDOW_FROM, edge),
						"hopped onto " + pane + " at " + pace + ": " + points(result));
				assertEquals(List.of(), parkourJumps(result),
						"a parkour stride onto " + pane + " at " + pace + ": " + List.of(result.moves()));
			}
			assertFalse(search(grid, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 1)).reached(),
					"a way onto the strip past " + pane + ": "
							+ points(search(grid, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 1))));
		}
	}

	/** A floor that holds a body only from the block's x 8/16 east: a sill. */
	private static final List<BoundingBox> SILL = List.of(new BoundingBox(0.5, 0, 0, 1, 1, 1));

	/** A pane standing on that sill: 2/16 thick at the block's x 11/16. */
	private static final BlockModel.Footprint SILL_PANE = new BlockModel.Footprint(11 / 16.0, 13 / 16.0, 0, 1);

	/**
	 * The same window over a sill: the take-off's slab under its block of a
	 * ceiling, {@code gap} void columns, then the pane cell on a floor that leaves
	 * the body's band at the block's x 8/16 to 11/16, and ground beyond.
	 */
	private static Grid sillWindow(int gap) {
		return new Grid(8, 8).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 2, 1 + gap, 4, 2)
				.set(Cell.OPEN, 2, 0, 2, 1 + gap, 0, 2).shape(SILL, 2 + gap, 1, 2).post(2 + gap, 2, 2, SILL_PANE)
				.post(2 + gap, 3, 2, SILL_PANE);
	}

	@Test
	void aPostLandingsReachIsMeasuredToTheBand() {
		// A floor holding the body only past its own middle pushes the band in with it,
		// and the arc is asked to reach the band: 1.75 of the 1.92 a capped arc carries
		// two cells onto its lip (Story 7.16's "R" refit), landed, and 2.75 of them
		// three cells on, refused. The cell's
		// centre would have asked 1.20 and 2.20: a pane 3 cells out is past the jump.
		var near = new Point(3, 2, 2);
		var straight = search(sillWindow(1), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, near);
		assertEquals(List.of(WINDOW_FROM, near), points(straight), "the band was not reached: " + points(straight));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(straight.moves()),
				"not a parkour stride: " + List.of(straight.moves()));
		var far = new Point(4, 2, 2);
		var longer = search(sillWindow(2), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, far);
		assertFalse(hops(longer, WINDOW_FROM, far), "a band past the capped reach was landed: " + points(longer));
		assertEquals(List.of(), parkourJumps(longer), "a hop reached the cell centre only: " + List.of(longer.moves()));
	}

	// Story 7.16 review P1a (T1, T2): a parkour landing is come down through,
	// never landed through.

	@Test
	void aParkourDropIsRefusedThroughAWalledLandingColumn() {
		// The triage's T1 grid: the body stands at (0, 5, 0) on a column of stone, a
		// void column at x 1, and the landing column at x 2 rises to y 2 with a stone
		// cap from y 6: the ledge at (2, 3, 0) is two levels down, its feet and head
		// open, but the shaft it lies in closes at the take-off's own head. Before
		// P1a every pace offered this as one PARKOUR stride onto the ledge: the arc's
		// head flies into the unread stone and the walk follows it off the ledge. The
		// stride is now refused and the void leaves no other way over.
		var grid = new Grid(2, 4).solid(0, 0, 0, 0, 4, 0).set(Cell.OPEN, 1, 0, 0, 1, 10, 0).solid(2, 0, 0, 2, 2, 0)
				.solid(2, 6, 0, 2, 10, 0);
		var from = new Point(0, 5, 0);
		var landing = new Point(2, 3, 0);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, landing);
			var message = "a drop was landed through a cap at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(), parkourJumps(result), message);
			assertFalse(result.reached(), message);
		}
		// And the same column with no data instead of stone above the take-off's head
		// stops the arc as every other unscanned column does.
		var unknown = new Grid(2, 4).solid(0, 0, 0, 0, 4, 0).set(Cell.OPEN, 1, 0, 0, 1, 10, 0).solid(2, 0, 0, 2, 2, 0)
				.set(Cell.BLOCKED, 2, 7, 0, 2, 7, 0);
		for (var pace : Pace.values()) {
			var result = search(unknown, PathRule.ANY, pace, from, landing);
			assertEquals(List.of(), parkourJumps(result),
					"a drop was landed under no data at " + pace + ": " + points(result));
			assertFalse(result.reached(), "a drop was crossed under no data at " + pace + ": " + points(result) + " "
					+ List.of(result.moves()));
		}
	}

	@Test
	void aDropDownAnOpenLandingColumnIsStillTaken() {
		// P1a's control: the same drop with the cap gone, so the column stands open
		// past
		// the take-off's head, is crossed in one stride as it always was: the 7.4 gap
		// jump wins it (the parkour arc costs the same), at every pace and its cell
		// distance.
		var grid = new Grid(2, 4).solid(0, 0, 0, 0, 4, 0).set(Cell.OPEN, 1, 0, 0, 1, 10, 0).solid(2, 0, 0, 2, 2, 0);
		var from = new Point(0, 5, 0);
		var landing = new Point(2, 3, 0);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, landing);
			var message = "the open drop was not crossed at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(from, landing), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.GAP_JUMP), List.of(result.moves()), message);
			assertEquals(hopDropCost(2), result.cost(), 1e-9, "wrong cost at " + pace + ": " + message);
		}
	}

	@Test
	void aDropStillPassesUnderASolidBlockAboveItsTakeOffHead() {
		// The guard asks the landing column open up to the take-off's head, level 6 of
		// the shaft, and nothing higher: stone standing one above it leaves the body
		// its
		// full 1.8 under the block, so a sprinting body still comes down on the ledge,
		// hopped as one PARKOUR stride at its cell distance (the 7.4 gap cannot: its
		// columnOpen reads one level higher than this model needs to). A walking body
		// clears no capped jump, the block's does included (Story 7.16's A2 policy).
		var grid = new Grid(2, 4).solid(0, 0, 0, 0, 4, 0).set(Cell.OPEN, 1, 0, 0, 1, 10, 0).solid(2, 0, 0, 2, 2, 0)
				.solid(2, 7, 0, 2, 7, 0);
		var from = new Point(0, 5, 0);
		var landing = new Point(2, 3, 0);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(grid, PathRule.ANY, pace, from, landing);
			var message = "the drop was not hopped under the block at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(from, landing), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertEquals(hopDropCost(2), result.cost(), 1e-9, "wrong cost at " + pace + ": " + message);
		}
	}

	@Test
	void aDiagonalHopIsRefusedOntoATrapdoorLeafsCell() {
		// The triage's T2 grid: the (2,2) diagonal of the void corner onto (3, 1, 3),
		// the
		// landing's head cell holding an open trapdoor. Before P1a the hop was offered:
		// the landing's two cells were only asked to be passable, and a leaf is, and
		// the
		// body came down onto the plate. The walked diagonal of the very same corner
		// never did (its {@code clear} asks plain air); the hop now asks them the same.
		// The corner is still gone round on foot.
		assertNoDiagonalHop(diagonalGap(2, 2).shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 3, 2, 3),
				"a trapdoor over the landing's head");
		// The very same, one level lower: a leaf standing over the landing's feet is no
		// place to land either.
		assertNoDiagonalHop(diagonalGap(2, 2).shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 3, 1, 3),
				"a trapdoor over the landing's feet");
	}

	@Test
	void aDiagonalHopOntoAClearHeadStillStands() {
		// P1a's control: the same field and the same trapdoor, hanging one column past
		// the landing: the (2,2) diagonal's landing is open air feet and head, and the
		// stride is still hopped, costed its flight.
		var grid = diagonalGap(2, 2).shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 4, 2, 3);
		var result = search(grid, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, DIAGONAL_CORNER);
		assertEquals(List.of(DIAGONAL_FROM, DIAGONAL_CORNER), points(result),
				"the clear diagonal was not hopped: " + points(result) + " " + List.of(result.moves()));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()),
				"wrong moves: " + points(result));
		assertEquals(parkourCost(Pace.FASTEST, Math.hypot(2, 2)), result.cost(), 1e-9, "wrong cost: " + points(result));
	}

	@Test
	void abandLandingStillKeepsItsPost() {
		// P1a's exception, Package A6's band: a diagonal coming down beside a pane
		// strip
		// stands with its feet in the post's own cell, which no {@code clear} of plain
		// air would ever allow. The guard leaves band landings alone: with room enough
		// for the arc to carry the lip - the window of Story 7.16's "R" refit held at
		// 3 blocks of headroom, an apex of 1.20 ({@code ParkourReachIT}'s win-30-2-2
		// landed at 2.49) - the (2,2) diagonal onto the window's edge is still hopped,
		// costed its flight.
		var landing = new Point(3, 2, 0);
		var room = windowPane(PANE_NS).set(Cell.OPEN, 1, 4, 2, 2, 4, 2).shape(BlockModelTest.TOP_SLAB, 1, 4, 2)
				.shape(BlockModelTest.TOP_SLAB, 2, 4, 2);
		var result = search(room, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, landing);
		var message = "the band landing was refused: " + points(result) + " " + List.of(result.moves());
		assertEquals(List.of(WINDOW_FROM, landing), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
		assertEquals(cappedCost(), result.cost(), 1e-9, message);
	}

	@Test
	void noHopTakesOffFromAPostCell() {
		// Story 7.18's rule, which this package keeps: a body in a post cell only walks
		// out along it, never off it over a gap. The pane strip ends beside a void the
		// paces would otherwise jump; the way round is walked, at every pace.
		var grid = new Grid(2, 6).set(Cell.OPEN, 0, 0, 3, 0, 0, 3).post(0, 1, 2, PANE_NS).post(0, 2, 2, PANE_NS);
		var from = new Point(0, 1, 2);
		var to = new Point(0, 1, 4);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, to);
			var message = "a hop left a post cell at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), "no way out of the post cell: " + message);
			assertEquals(new Point(0, 1, 1), points(result).get(1), "not walked out of the post cell: " + message);
			assertEquals(PathMove.WALK, result.moves()[1], "a stride left the post cell: " + message);
		}
		// The very same void, hopped from the cell beside the strip: it is the post the
		// search refuses to leave, not the gap. The bridge is one wide, so the flight
		// is cheaper than any way round: at a sprint, two diagonal steps round a 1-hole
		// cost 7.9 ticks against the jump's 11.
		var plain = new Grid(0, 6).set(Cell.OPEN, 0, 0, 3, 0, 0, 3);
		assertTrue(hops(plain, PathRule.ANY, Pace.FASTEST, from, to), "the same gap was not hopped off a floor");
	}

	// Story 7.16 review P1b (T4, T6, T10, T13): what a leap may leave, what a hop
	// may fly, what a band stands on, and what a wall is.

	/**
	 * {@link #vineTakeOff()}'s vine down to its lowest rung, with a block standing
	 * on the floor of the landing column: a step one level over the feet the body
	 * hangs at, the rise the matrix refuses (Story 7.16's review T4).
	 */
	private static Grid vineStep() {
		return new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 3).vine(0, 1, 1, 2, BlockModel.EAST).solid(0, 1, 4, 0, 1,
				4);
	}

	@Test
	void noClimbJumpRisesAboveTheRungItLeaves() {
		// The triage's T4 grid: a body hangs in a column's rung and leaps across the
		// gap onto a step one level over its own feet. Every cell that is no floor
		// packs low = high = 1, so a climb take-off's floor is its feet level and the
		// landing limit reads y + 1.05: before P1b the search offered that rise at
		// every pace, against the class Javadoc and the matrix's Climb jump row
		// alike. A body with nothing to stand on has no spring in it, it climbs the
		// next rung rather than leap up. And the rung was its only hold, so the
		// corridor stays cut.
		var from = new Point(0, 1, 2);
		var step = new Point(0, 2, 4);
		for (var pace : Pace.values()) {
			var result = search(vineStep(), PathRule.ANY, pace, from, step);
			var message = "a climb jump rose a level at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(), parkourJumps(result), message);
			assertFalse(hops(result, from, step), message);
			assertFalse(result.reached(), message);
		}
	}

	@Test
	void aClimbJumpStillLeavesTheColumnLevelOrLower() {
		// P1b's control: the same leap off the same rung with the step gone, and the
		// landing one level below the feet, are still the matrix's Climb jump row, two
		// cells of corridor at every pace, one PARKOUR point costed its flight and the
		// column's clamp. The guard asks a landing above the take-off, never the level
		// and lower ones a body is handed by climbing a rung first.
		var from = new Point(0, 1, 2);
		var level = new Point(0, 1, 4);
		for (var pace : Pace.values()) {
			var result = search(vineTakeOff(), PathRule.ANY, pace, from, level);
			var message = "the level leap from the vine at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(from, level), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertEquals(climbHopCost(), result.cost(), 1e-9, message);
		}
		var bank = new Grid(0, 12).solid(0, 1, 2, 0, 1, 2).set(Cell.OPEN, 0, 0, 3, 0, 0, 3).vine(0, 2, 3, 2,
				BlockModel.EAST);
		var high = new Point(0, 2, 2);
		var lower = new Point(0, 1, 4);
		for (var pace : Pace.values()) {
			var result = search(bank, PathRule.ANY, pace, high, lower);
			var message = "the lower leap from the vine at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(high, lower), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertEquals(hopDropCost(1) + AStarSearch.CLIMB_RUN_UP_TICKS * AStarSearch.TICK, result.cost(), 1e-9,
					message);
		}
	}

	// Story 7.16's CLM: a leap whose take-off is a climbable column is charged the
	// hang table's own carry, not the flat ground's reach. The rows below are the
	// outcomes ParkourReachIT's {@code hang-*} rows pin: a landing one column out
	// lands
	// level and lower at either pace, one two columns out lands only over a
	// two-block
	// fall and only with the sprint key held, and three columns out never lands at
	// all.

	/**
	 * A ladder to leap off: its three rungs in the column at x 5, the lowest at
	 * feet {@code foot}, nailed east into the wall at x 6 and standing on the
	 * pillar under them, with the {@code voids} columns west of the column hollowed
	 * from that floor up to the rung - the gap a leap flies, over a pit a body only
	 * falls in. The deck stands past the gap: the landing {@code voids} columns out
	 * is the cell x {@code 4 - voids}, at feet 1, level with a rung at feet 1 and
	 * two blocks under a rung at feet 3.
	 */
	private static Grid hangRung(int foot, int voids) {
		return new Grid(8, 0).set(Cell.OPEN, 5 - voids, 0, 0, 4, foot, 0).solid(5, 0, 0, 5, foot - 1, 0)
				.solid(6, 0, 0, 6, foot + 2, 0).ladder(5, foot, foot + 2, 0, BlockModel.EAST);
	}

	/**
	 * Asserts that {@code PathWalker} makes the hop the path records at index
	 * {@code index}: the walk replays it with the pace's flat reach, from the
	 * charge and apex {@link AStarSearch#recordHop} kept ({@code PathWalker.tick}),
	 * and the climb exit's charge is recorded as what the hang law spent of that
	 * reach, so the replay lands whatever the search offered (Story 7.16's review,
	 * W1).
	 */
	private static void assertWalkerMakesHop(AStarSearch.Result result, int index, Pace pace, String message) {
		double reach = pace == Pace.WALK ? ParkourReach.WALK_REACH : ParkourReach.REACH;
		assertTrue(result.hopCharged()[index] > 0, "no hop was recorded: " + message);
		assertTrue(ParkourReach.reaches(reach, result.hopApex()[index], 0, result.hopCharged()[index]),
				"the walker refused a leap the search offered: " + message);
	}

	@Test
	void aRungLeapOneColumnOutIsOfferedAtEveryPace() {
		// The table's landed rows, hang-ladder-1 and its -down1, -down2: a body hanging
		// on a rung carries a landing one column out at a walking pace as well as a
		// sprinting one, though the flat reach would have handed it two columns more.
		var from = new Point(5, 1, 0);
		var level = new Point(3, 1, 0);
		for (var pace : Pace.values()) {
			var result = search(hangRung(1, 1), PathRule.ANY, pace, from, level);
			var message = "the level rung leap at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertEquals(List.of(from, level), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertWalkerMakesHop(result, 1, pace, message);
		}
		var lower = new Point(3, 1, 0);
		for (var pace : Pace.values()) {
			var result = search(hangRung(3, 1), PathRule.ANY, pace, new Point(5, 3, 0), lower);
			var message = "the rung's leap one column out and two down at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(new Point(5, 3, 0), lower), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertWalkerMakesHop(result, 1, pace, message);
		}
	}

	@Test
	void noRungLeapTwoColumnsOutStaysLevel() {
		// The correction the CLM suite exists for: the old flat law let a hung body
		// leap
		// two columns (its 3.34 carries the 2.2 a gap of 2 charges), and not one
		// {@code hang-*-2} row landed its level shelf, sprinted or walked, ladder or
		// vine.
		// What the table does hand the sprinting body is its other landed row: climb
		// the
		// column and take the same landing two blocks down, where the fall pays for the
		// column the rung's own level cannot.
		var from = new Point(5, 1, 0);
		var level = new Point(2, 1, 0);
		var rung = new Point(5, 3, 0);
		for (var pace : Pace.values()) {
			var result = search(hangRung(1, 2), PathRule.ANY, pace, from, level);
			var message = "a level rung leap two columns out at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertFalse(hops(result, from, level), message);
			assertEquals(pace != Pace.WALK, hops(result, rung, level), message);
			assertEquals(pace != Pace.WALK, result.reached(), message);
			if (pace != Pace.WALK) {
				assertWalkerMakesHop(result, 3, pace, message);
			}
		}
	}

	@Test
	void aRungLeapTwoColumnsOutLandsTwoDownAtSprintOnly() {
		// The two rows of the table that do make it: hang-ladder-2-down2-fast and
		// hang-vine-2-down2-fast landed every round, and their walked pairs fell in.
		// The
		// flight a fall below the rung adds is what carries the third column.
		var from = new Point(5, 3, 0);
		var lower = new Point(2, 1, 0);
		var grid = hangRung(3, 2);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, lower);
			var message = "the leap two columns out and two down at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(pace != Pace.WALK, hops(result, from, lower), message);
			if (pace == Pace.WALK) {
				assertFalse(result.reached(), "a walked body leapt it: " + message);
				continue;
			}
			assertEquals(List.of(from, lower), points(result), message);
			assertWalkerMakesHop(result, 1, pace, message);
		}
	}

	@Test
	void noRungLeapTwoColumnsOutLandsOneDown() {
		// The table's -down1 pair for a gap of 2: one block of fall is not the two the
		// landed rows had, and no round of hang-ladder-2-down1 or hang-vine-2-down1
		// reached its shelf, sprinted among them.
		var from = new Point(5, 3, 0);
		var lower = new Point(2, 2, 0);
		var grid = hangRung(3, 2).solid(2, 1, 0, 2, 1, 0);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, lower);
			var message = "a one-down rung leap two columns out at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertFalse(hops(result, from, lower), message);
		}
	}

	@Test
	void noRungLeapThreeColumnsOutIsOffered() {
		// The table's gap-3 rows, level to two blocks down, either pace: every one of
		// them fell in, and the search never offers the leap at all — MAX_PARKOUR_GAP
		// stops the column short of the landing, as the measured carry does.
		var from = new Point(5, 3, 0);
		var lower = new Point(1, 1, 0);
		var grid = hangRung(3, 3);
		for (var pace : Pace.values()) {
			var result = search(grid, PathRule.ANY, pace, from, lower);
			var message = "a rung leap three columns out at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertFalse(hops(result, from, lower), message);
			assertFalse(result.reached(), message);
		}
	}

	@Test
	void aLeapOffAFloorStillCarriesTheFlatsReach() {
		// The control for the rows above: the same gap with no column to hang in, so
		// the
		// body has a floor to spring from, keeps this pace's reach entire — two columns
		// out is leapt at the sprinting paces and refused walking, as
		// ParkourReach.REACH
		// and WALK_REACH have always judged it.
		var from = new Point(5, 1, 0);
		var lower = new Point(2, 1, 0);
		var grid = new Grid(8, 0).set(Cell.OPEN, 3, 0, 0, 4, 0, 0);
		assertTrue(hops(grid, PathRule.ANY, Pace.SPRINT, from, lower), "a floor leap two columns out was refused");
		assertFalse(hops(grid, PathRule.ANY, Pace.WALK, from, lower), "a walking body leapt two columns out");
	}

	/**
	 * The 1-wide corridor along z, floor at y 0, its gap column at z 3 hollowed and
	 * holding water at the single level {@code surface}. The Jardin's bank has the
	 * pond's surface at its own floor level, {@code 0}, so a hop flies water one
	 * cell under its feet; a column wet at {@code 1} or {@code 2} is water at the
	 * body's feet or head, and one at {@code 3} water in the sky it rises into
	 * (Story 7.16's review T6).
	 */
	private static Grid waterLane(int surface) {
		return new Grid(0, 8).set(Cell.OPEN, 0, 0, 3, 0, 3, 3).set(Cell.LIQUID, 0, surface, 3, 0, surface, 3);
	}

	@Test
	void aGapHopFliesWaterOnlyBelowItsOwnLevels() {
		// The triage's T6 with T17's row: the Decision lets a hop cross the water below
		// the level it leaves, nothing higher. The pond under the bank is flown, costed
		// its flight, and by a parkour stride alone at every pace: Story 7.4's
		// gap asks an open column, which a wet one is not. The same lane with the water
		// standing at the feet, at the head, or in the sky over it holds a body that
		// swims, which is Story 7.17's, and no arc flies it: the corridor stays cut.
		var landing = new Point(0, 1, 4);
		for (var pace : Pace.values()) {
			var result = search(waterLane(0), PathRule.ANY, pace, TAKE_OFF, landing);
			var message = "the pond below the bank was not hopped at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(TAKE_OFF, landing), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertEquals(List.of(), gapJumps(result), "a plain gap jump flew the water at " + pace);
			assertEquals(parkourCost(pace, 2), result.cost(), 1e-9, message);
		}
		for (int surface : new int[]{1, 2, 3}) {
			for (var pace : Pace.values()) {
				var result = search(waterLane(surface), PathRule.ANY, pace, TAKE_OFF, landing);
				var message = "water at level " + surface + " was flown at " + pace + ": " + points(result) + " "
						+ List.of(result.moves());
				assertEquals(List.of(), parkourJumps(result), message);
				assertFalse(hops(result, TAKE_OFF, landing), message);
				assertFalse(result.reached(), message);
			}
		}
	}

	@Test
	void aDiagonalHopFliesWaterOnlyBelowItsOwnLevels() {
		// The same rule for the columns a diagonal sweeps: the (2,2) corner of a pool
		// standing on its floor keeps its exact landing, one PARKOUR point costed its
		// distance, and the corner is gone round on foot as soon as the water reaches
		// the body's feet, its head, or the sky above it.
		var pool = diagonalGap(2, 2).set(Cell.LIQUID, 2, 0, 2, 2, 0, 2);
		var result = search(pool, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, DIAGONAL_CORNER);
		var message = "the pool below the flight was not hopped: " + points(result) + " " + List.of(result.moves());
		assertEquals(List.of(DIAGONAL_FROM, DIAGONAL_CORNER), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
		assertEquals(parkourCost(Pace.FASTEST, Math.hypot(2, 2)), result.cost(), 1e-9, message);
		assertNoDiagonalHop(diagonalGap(2, 2).set(Cell.LIQUID, 2, 1, 2, 2, 1, 2), "water at a swept column's feet");
		assertNoDiagonalHop(diagonalGap(2, 2).set(Cell.LIQUID, 2, 2, 2, 2, 2, 2), "water at a swept column's head");
		assertNoDiagonalHop(diagonalGap(2, 2).set(Cell.LIQUID, 2, 3, 2, 2, 3, 2), "water over a swept column's head");
	}

	// Story 7.17's packages S2a and S2b: the water's surface. A feet cell of
	// liquid with plain air over its head, standing on more water or on a floor,
	// is a surface cell: swum (deep) or waded (a block over its own floor) on
	// same-level moves, entered and left straight, crossed diagonally, at the
	// speeds SwimReach measured. Package S2b joins a pool's two ends to that
	// model: a body walking off a bank drops straight down onto a surface cell
	// one to MAX_DROP levels under it, costed the dry fall, and climbs up out of
	// the surface onto a bank whose floor stands up to SwimReach.BANK_RISE_MAX
	// above the water, costed the walker's dip-and-rise. A floating body still
	// takes no jump off the water or into it, and neither new move crosses the
	// surface diagonally.

	/** The pace's swum block: {@link SwimReach}'s deep-surface speed, costed. */
	private static double swim(Pace pace) {
		double speed = pace == Pace.WALK ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED;
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / speed;
	}

	/** The pace's waded block: the knee-deep speed, costed. */
	private static double wade(Pace pace) {
		double speed = pace == Pace.WALK ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED;
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / speed;
	}

	private static final Point POOL_FROM = new Point(1, 1, 0);

	private static final Point POOL_GOAL = new Point(1, 1, 6);

	/** The 3-lane pool along z: water two blocks deep at z 2..4, banks at y 1. */
	private static Grid swimPool() {
		return new Grid(2, 8).set(Cell.LIQUID, 0, 0, 2, 2, 1, 4);
	}

	/** The same three cells with water one block deep over its own floor. */
	private static Grid wadeLane() {
		return new Grid(2, 8).set(Cell.LIQUID, 0, 1, 2, 2, 1, 4);
	}

	/** Deep at z 2, knee-deep over its floor at z 3..4: a swim into a wade. */
	private static Grid mixedLane() {
		return new Grid(2, 8).set(Cell.LIQUID, 0, 0, 2, 2, 1, 2).set(Cell.LIQUID, 0, 1, 3, 2, 1, 4);
	}

	/**
	 * The bank-walk into the pool, the four crossed cells, and the bank-walk out.
	 */
	private static final List<Point> POOL_LANE = List.of(new Point(1, 1, 0), new Point(1, 1, 1), new Point(1, 1, 2),
			new Point(1, 1, 3), new Point(1, 1, 4), new Point(1, 1, 5), new Point(1, 1, 6));

	private static final List<PathMove> POOL_MOVES = List.of(PathMove.START, PathMove.WALK, PathMove.SWIM,
			PathMove.SWIM, PathMove.SWIM, PathMove.WALK, PathMove.WALK);

	@Test
	void aTwoDeepPoolIsEnteredSwumAndWalkedOutOfAtEveryPace() {
		// The whole crossing on one level, hinted SWIM over the water and WALK on
		// the banks, and it costs the water's blocks at the pace's measured speed:
		// the entry, the two crossings, and the step out each swim one block. The
		// read is at weight 1, the exact optimum, and the cost is the sum of the
		// per-block prices (Story 7.17's package S2a).
		for (var pace : List.of(Pace.WALK, Pace.SPRINT, Pace.FASTEST)) {
			var result = search(swimPool(), PathRule.ANY, pace, POOL_FROM, POOL_GOAL, 1.0);
			var message = "the pool at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(POOL_LANE, points(result), message);
			assertEquals(POOL_MOVES, List.of(result.moves()), message);
			assertEquals(2 * walk(pace) + 4 * swim(pace), result.cost(), 1e-9, "the pool's cost at " + pace);
			// The water really is the dearer road a block at this pace, or the detour
			// rows below would have nothing to prefer.
			assertTrue(swim(pace) > walk(pace), "swimming beat walking at " + pace);
		}
	}

	@Test
	void aLaneOneBlockDeepIsWadedAtTheWadingSpeed() {
		// The same lane with its floor at the water's under-face: a standing body,
		// head dry, at the pace's wade speed — the Sprint pace too.
		for (var pace : Pace.values()) {
			var result = search(wadeLane(), PathRule.ANY, pace, POOL_FROM, POOL_GOAL, 1.0);
			var message = "the wade at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(POOL_LANE, points(result), message);
			assertEquals(POOL_MOVES, List.of(result.moves()), message);
			assertEquals(2 * walk(pace) + 4 * wade(pace), result.cost(), 1e-9, "the wade's cost at " + pace);
			assertTrue(wade(pace) > walk(pace), "wading beat walking at " + pace);
		}
	}

	@Test
	void aSwimIntoAWadeCostsTheSlowerOfTheTwoCells() {
		// Deep z 2, knee-deep z 3..4: the entry pays the swim, the move from the
		// deep cell into a wade pays the deeper water's price (the swim's at every
		// pace, which {@link SwimReach} measured slower), the wade's own crossing
		// and the step out pay the wade.
		for (var pace : Pace.values()) {
			var result = search(mixedLane(), PathRule.ANY, pace, POOL_FROM, POOL_GOAL, 1.0);
			var message = "the mixed lane at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(POOL_LANE, points(result), message);
			assertEquals(POOL_MOVES, List.of(result.moves()), message);
			assertTrue(swim(pace) > wade(pace), "deep water ran faster than the wade at " + pace);
			assertEquals(2 * walk(pace) + 2 * swim(pace) + 2 * wade(pace), result.cost(), 1e-9,
					"the mixed lane's cost at " + pace);
		}
	}

	@Test
	void aCheapDryDetourGoesRoundThePoolInsteadOfSwimmingIt() {
		// A lake two rows deep from shore to shore, with open ground past its west
		// end: at a walking pace the dry road round it costs 7 and no way through
		// it costs less than 8.5, so even the weighted search's price (1.2 times
		// the optimum) cannot buy the water back. The same lake at a sprinting
		// pace swims the short crossing, so the row only asks Pace.WALK.
		var lake = new Grid(-2, 0, 0, 4, 7).set(Cell.LIQUID, 0, 0, 3, 4, 1, 4);
		var from = new Point(0, 1, 2);
		var to = new Point(2, 1, 5);
		var result = search(lake, PathRule.ANY, Pace.WALK, from, to);
		var message = "the lake at WALK: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertFalse(List.of(result.moves()).contains(PathMove.SWIM), message);
		assertEquals(7 * walk(Pace.WALK), result.cost(), 1e-9, message);
		assertFalse(points(result).stream().anyMatch(p -> p.z() >= 3 && p.z() <= 4 && p.x() >= 0),
				"the path stood in the lake: " + points(result));
	}

	@Test
	void aLavaPoolIsNeitherEnteredNorCrossed() {
		// What the grid reads BLOCKED, not LIQUID - lava, a bubble column, the
		// hazards - is no water at all: no surface cell, so no swim move enters it,
		// and no gap column to fly, which a plain and a parkour gap both read
		// open-or-water. The corridor is one lane wide, so the lane stays cut.
		var lava = new Grid(0, 8).set(Cell.BLOCKED, 0, 0, 2, 0, 1, 4);
		var from = new Point(0, 1, 1);
		var to = new Point(0, 1, 5);
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var result = search(lava, PathRule.ANY, pace, from, to);
			var message = "the lava lane at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertFalse(result.reached(), message);
			assertFalse(points(result).stream().anyMatch(p -> p.z() >= 2 && p.z() <= 4), message);
		}
	}

	@Test
	void aRuleThatForbidsTheSurfaceIsNotEntered() {
		// The rule is asked of every cell the swim enters: relax refuses the
		// target, the entry included, so a body the Jardin keeps out of its pond
		// paths around the grid instead of through it. The whole surface here is
		// forbidden, and the goal past the pool is not reached.
		var pool = swimPool();
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return !(y == 1 && z >= 2 && z <= 4);
			}
		};
		var result = search(pool, rule, Pace.FASTEST, POOL_FROM, POOL_GOAL);
		var message = "the forbidden surface: " + points(result) + " " + List.of(result.moves());
		assertFalse(result.reached(), message);
		assertFalse(points(result).stream().anyMatch(p -> p.y() == 1 && p.z() >= 2 && p.z() <= 4), message);
	}

	@Test
	void aRuleThatForbidsOneSurfaceCellDrivesTheSwimRoundIt() {
		// One cell of the pool's middle the rule refuses, and the search leaves its
		// lane: the diagonal that would cut past it is refused too, because a
		// diagonal asks its rule of every cell it crosses, and the path takes the
		// lane beside, stepping over it to the goal's side.
		var pool = swimPool();
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return !(x == 1 && y == 1 && z == 3);
			}
		};
		var result = search(pool, rule, Pace.WALK, POOL_FROM, POOL_GOAL);
		var message = "the half-forbidden pool: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertFalse(points(result).contains(new Point(1, 1, 3)), message);
		assertFalse(points(result).contains(new Point(0, 2, 3)), "the body ducked under the ban: " + points(result));
	}

	@Test
	void aSurfaceCellNeedsAirOverItsHead() {
		// The head decides the surface cell. A solid block over the water (a bridge
		// plank) leaves no dry head. A wooden door does neither — though a door is
		// passable to a standing body, its lower half stands on a solid block, so a
		// DOOR can never sit over a liquid feet cell in a real world, and the search
		// refuses it (Story 7.17's package S3, the DOOR decision). The one-wide pool
		// made only of such heads stays uncrossed while the same pool open to the sky
		// is swum (package S2a). But an open trapdoor's plate is an EDGE head hinged on
		// a side block, free over water — the Jardin's spruce trapdoor — and now makes
		// a
		// surface cell (package S3).
		var lidded = new Grid(0, 8).set(Cell.LIQUID, 0, 0, 2, 0, 1, 4).solid(0, 2, 3, 0, 2, 3).set(Cell.DOOR, 0, 2, 2,
				0, 2, 2);
		var from = new Point(0, 1, 1);
		var to = new Point(0, 1, 5);
		for (var pace : List.of(Pace.WALK, Pace.SPRINT, Pace.FASTEST)) {
			var result = search(lidded, PathRule.ANY, pace, from, to);
			assertFalse(result.reached(), "the lidded pool was crossed at " + pace + ": " + points(result));
			assertFalse(points(result).contains(new Point(0, 1, 3)),
					"the body floated under the lid: " + points(result));
			assertFalse(points(result).contains(new Point(0, 1, 2)),
					"the body floated in a doorway: " + points(result));
		}
		var open = new Grid(0, 8).set(Cell.LIQUID, 0, 0, 2, 0, 1, 4);
		var swum = search(open, PathRule.ANY, Pace.FASTEST, from, to, 1.0);
		assertTrue(swum.reached(), "the open pool was not crossed: " + points(swum));
		assertEquals(List.of(PathMove.START, PathMove.SWIM, PathMove.SWIM, PathMove.SWIM, PathMove.WALK),
				List.of(swum.moves()), "wrong moves: " + List.of(swum.moves()));
		// An EDGE head (an open trapdoor's plate on the west face) over a one-deep lane
		// is a surface cell: the lane is swum at the water's level. The plate stands on
		// one face only, so a move along z never crosses it.
		var leafy = new Grid(0, 8).set(Cell.LIQUID, 0, 1, 2, 0, 1, 4);
		for (int z = 2; z <= 4; z++) {
			leafy.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 0, 2, z);
		}
		var edged = search(leafy, PathRule.ANY, Pace.FASTEST, from, to, 1.0);
		assertTrue(edged.reached(), "the trapdoor lane was not crossed: " + points(edged));
		assertEquals(List.of(PathMove.START, PathMove.SWIM, PathMove.SWIM, PathMove.SWIM, PathMove.WALK),
				List.of(edged.moves()), "wrong moves over the leaves: " + List.of(edged.moves()));
	}

	@Test
	void theSwimCutsAPoolCornerAndASideColumnRefusesTheDiagonal() {
		// The 2×2 corner pool from the near bank to the far: the cheapest crossing
		// turns through the middle of the water, a SWIM diagonal at the diagonal
		// cost, and its weight-1 optimum says so exactly. Lid the two cells the
		// diagonal's side columns pass, and the corner is gone round on foot,
		// never swum through: this grid's water reaches both walls, so with the
		// diagonal refused there is no way over at all.
		var pool = new Grid(1, 5).set(Cell.LIQUID, 0, 0, 2, 1, 1, 3);
		var from = new Point(0, 1, 1);
		var to = new Point(1, 1, 4);
		for (var pace : List.of(Pace.WALK, Pace.SPRINT, Pace.FASTEST)) {
			var result = search(pool, PathRule.ANY, pace, from, to, 1.0);
			var message = "the corner pool at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(from, new Point(0, 1, 2), new Point(1, 1, 3), to), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.SWIM, PathMove.SWIM, PathMove.WALK), List.of(result.moves()),
					message);
			assertEquals(swim(pace) * (2 + AStarSearch.DIAGONAL_COST), result.cost(), 1e-9,
					"the corner's cost at " + pace);
		}
		var walled = pool.solid(1, 2, 2, 1, 2, 2).solid(0, 2, 3, 0, 2, 3);
		var refused = search(walled, PathRule.ANY, Pace.WALK, from, to);
		assertFalse(refused.reached(), "the diagonal swam past its side column: " + points(refused));
	}

	/**
	 * The sunk pool: banks a level above their water, a trench of wade-deep surface
	 * cells wall to wall and wider than the widest gap jump, from (1, 2, 0) at one
	 * bank's top to (1, 2, 7) at the other (Story 7.17's package S2b).
	 */
	private static Grid sunkPool() {
		return new Grid(2, 7).solid(0, 1, 0, 2, 1, 1).solid(0, 1, 6, 2, 1, 7).set(Cell.LIQUID, 0, 1, 2, 2, 1, 5);
	}

	/**
	 * What the walker's dip-and-rise costs the search: the slowest stand
	 * {@link SwimReach} measured, at every pace (package S2b).
	 */
	private static double exitCost() {
		return SwimReach.EXIT_STAND_TICKS * AStarSearch.TICK;
	}

	@Test
	void aSurfaceOneLevelUnderTheBanksIsReachedByADropAndAClimb() {
		// Banks one level above their pool (package S2b): the body walks off the
		// bank straight down onto a surface cell, swims the trench, and climbs the
		// bank out — the trench spans the grid wall to wall and is wider than the
		// widest gap jump, so no other road exists at any pace, and this is the
		// price of this one.
		var sunk = sunkPool();
		var from = new Point(1, 2, 0);
		var to = new Point(1, 2, 7);
		for (var pace : Pace.values()) {
			var result = search(sunk, PathRule.ANY, pace, from, to, 1.0);
			var message = "the sunk pool at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(from, new Point(1, 2, 1), new Point(1, 1, 2), new Point(1, 1, 3), new Point(1, 1, 4),
					new Point(1, 1, 5), new Point(1, 2, 6), to), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.DROP, PathMove.SWIM, PathMove.SWIM,
					PathMove.SWIM, PathMove.STEP_UP, PathMove.WALK), List.of(result.moves()), message);
			assertEquals(2 * walk(pace) + dropCost(1, false, pace) + 3 * wade(pace) + exitCost(), result.cost(), 1e-9,
					"the sunk pool's cost at " + pace);
		}
	}

	/**
	 * A bank of {@code bank} courses at z 0..1 (x 0..2) beside a two-cell pool
	 * whose surface sits at y 1 over its own floor: a body stands on the bank's top
	 * at y {@code bank + 1}, and the pool's only way in is off that bank (Story
	 * 7.17's package S2b).
	 */
	private static Grid dropPool(int bank) {
		return new Grid(0, 0, 0, 2, 4).solid(0, 1, 0, 2, bank, 1).set(Cell.LIQUID, 0, 1, 2, 2, 1, 3);
	}

	@Test
	void aStraightDropOffABankEndsOnTheWaterUnderIt() {
		// The drop loop ends on a surface cell at 1, 2 and 3 blocks under the
		// bank's top, exactly as it ends on a floor, and costs the dry fall of the
		// same height, whatever the water. Nothing else reaches the pool here: the
		// trench spans the grid and no jump takes the body over it.
		for (int drop = 1; drop <= AStarSearch.MAX_DROP; drop++) {
			var result = search(dropPool(drop), PathRule.ANY, Pace.WALK, new Point(1, drop + 1, 1), new Point(1, 1, 2),
					1.0);
			var message = "the drop into water " + drop + " below: " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(new Point(1, drop + 1, 1), new Point(1, 1, 2)), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(result.moves()), message);
			assertEquals(dropCost(drop, false, Pace.WALK), result.cost(), 1e-9, message);
		}
	}

	@Test
	void aPoolDeeperThanTheDropEndsNoFall() {
		// Water four levels under the bank's top, where falls do damage: the drop loop
		// runs out above it and the pool catches nothing (Story 7.19 falls deeper where
		// they do none). The trench spans the grid, so the goal stays unreached.
		var result = search(dropPool(4), PathRule.ANY, Pace.WALK, new Point(1, 5, 1), new Point(1, 1, 2), 1.0);
		assertFalse(result.reached(), "the body fell four blocks into the pool: " + points(result));
	}

	@Test
	void aBankOneLevelAboveTheWaterIsClimbedOutOf() {
		// The lane's pool cell beside a one-block wall: the bank's floor stands
		// +1.0 over the bottom of the top water block, within SwimReach.BANK_RISE_MAX,
		// and the body rises onto it — the walker's dip-and-rise, hinted STEP_UP
		// and costed SwimReach.EXIT_STAND_TICKS at every pace, the ticks of the
		// manoeuvre not being the pace's own.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).solid(0, 1, 1, 0, 1, 4);
		var from = new Point(0, 1, 0);
		var to = new Point(0, 2, 1);
		for (var pace : Pace.values()) {
			var result = search(lane, PathRule.ANY, pace, from, to, 1.0);
			var message = "the +1.0 bank at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(from, to), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.STEP_UP), List.of(result.moves()), message);
			assertEquals(exitCost(), result.cost(), 1e-9, message);
		}
	}

	@Test
	void aBankHalfABlockAboveTheWaterIsClimbedOutOf() {
		// The same bank with a bottom slab laid over its course: the floor's top
		// stands at +1.5, exactly SwimReach.BANK_RISE_MAX, and the body's feet at
		// +2 on it. A slab's cell holds no faces to cross, so the rise through its
		// level asks nothing more than the block's own.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).solid(0, 1, 1, 0, 1, 4)
				.shape(BlockModelTest.BOTTOM_SLAB, 0, 2, 1);
		var from = new Point(0, 1, 0);
		var to = new Point(0, 3, 1);
		var result = search(lane, PathRule.ANY, Pace.FASTEST, from, to, 1.0);
		var message = "the +1.5 bank: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(List.of(from, to), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.STEP_UP), List.of(result.moves()), message);
		assertEquals(exitCost(), result.cost(), 1e-9, message);
	}

	@Test
	void aBankTwoLevelsAboveTheWaterIsNotClimbedOutOf() {
		// Two courses of bank: the floor's top at +2.0 stands over what the
		// dip-and-rise ever reached — {@code SwimReachIT}'s rows never stood the
		// body on 2.0 — and a floating body has no other move: the pool is its
		// world and the wall above its bank nothing to climb.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).solid(0, 1, 1, 0, 2, 4);
		var result = search(lane, PathRule.ANY, Pace.FASTEST, new Point(0, 1, 0), new Point(0, 3, 1), 1.0);
		assertFalse(result.reached(), "the body climbed a +2.0 bank: " + points(result));
	}

	@Test
	void aBankOverWhoseFloorNothingStandsIsNotClimbedOutOf() {
		// The bank's course is a top slab at exactly the +1.0 the rule asks, but
		// the cell it would stand the body in is solid and so is the one above it:
		// the rise wants a standable target, head room and all, like every move.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).shape(BlockModelTest.TOP_SLAB, 0, 1, 1).solid(0, 2,
				1, 0, 3, 4);
		var result = search(lane, PathRule.ANY, Pace.FASTEST, new Point(0, 1, 0), new Point(0, 2, 1), 1.0);
		assertFalse(result.reached(), "the body climbed where it could not stand: " + points(result));
	}

	@Test
	void aBankWhoseFloorIsAnOpenTrapdoorLeafIsNotClimbedOutOf() {
		// A non-climbable plate is a floor to holds and its top stands at the
		// climb's own +1.0 — but PathWalker's exitDrive reads the block under the
		// point as a plain Kind.FLOOR and refuses a point standing on a plate,
		// which is where a body was aimed: it never arms the dip-and-rise there,
		// so no exit is offered. The water under the leaf's cell keeps the body
		// from standing up into a jump of its own: the goal is unreached (the
		// bank is a solid floor only, package S2b's review).
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).set(Cell.LIQUID, 0, 0, 1, 0, 0, 1)
				.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 0, 1, 1);
		var result = search(lane, PathRule.ANY, Pace.FASTEST, new Point(0, 1, 0), new Point(0, 2, 1), 1.0);
		assertFalse(result.reached(), "the body rose out of the water onto a leaf: " + points(result));
	}

	@Test
	void aBankWhoseFloorIsScaffoldingIsNotClimbedOutOf() {
		// The same course reads as scaffolding, which holds counts as a floor at
		// the climb's own +1.0 too — but a scaffold reads Kind.SCAFFOLD, a body
		// hangs in it rather than standing a bank, and PathWalker's exitDrive never
		// arms the dip-and-rise under it. As in the leaf's row, the water under
		// the course leaves the body no cell to stand and jump from, and the
		// scaffold's top stays unreached.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).set(Cell.LIQUID, 0, 0, 1, 0, 0, 1).scaffold(0, 1,
				1, 1);
		var result = search(lane, PathRule.ANY, Pace.FASTEST, new Point(0, 1, 0), new Point(0, 2, 1), 1.0);
		assertFalse(result.reached(), "the body rose out of the water onto a scaffold: " + points(result));
	}

	@Test
	void aRuleThatForbidsTheBankLeavesNoExitOutOfTheWater() {
		// The climb is relaxed like any move, so the rule is asked of its target:
		// a rule that forbids the bank's cells leaves the body floating, over the
		// same pool and bank that were climbed a test ago.
		var lane = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).solid(0, 1, 1, 0, 1, 4);
		var rule = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return y < 2;
			}
		};
		var result = search(lane, rule, Pace.FASTEST, new Point(0, 1, 0), new Point(0, 2, 1));
		assertFalse(result.reached(), "the climb ignored its rule: " + points(result));
	}

	@Test
	void aDiagonalDropNeverEndsOnTheWater() {
		// The bank's corner over the pool's diagonal cell: only the straight drop
		// ends on a surface, as a diagonal fall wants its whole column open. The
		// goal is reached — stepped down beside the pool and swum into — but never
		// by falling the corner.
		var pool = new Grid(1, 4).set(Cell.LIQUID, 1, 1, 2, 1, 1, 2).solid(0, 1, 0, 0, 1, 1);
		assertDetour(pool, PathRule.ANY, new Point(0, 2, 1), new Point(1, 1, 2),
				"the body fell diagonally off the bank into the water");
	}

	@Test
	void theJardinPondDropsInIsSwumUnderItsLeavesAndClimbedOut() {
		// The Jardin's geometry at the whole of package S2b: water one block deep
		// over its own floor, an open trapdoor's leaf over every cell (package S3's
		// EDGE heads), and banks a level above the water at both ends (S2b's two
		// moves): the body walks down off the bank onto a surface cell under a
		// leaf, swims under the leaves, and climbs the far bank out. A course over
		// the leaves' own tops, a bridge no body crosses, keeps the walk on the
		// plates out of the way: the water is then the only road.
		var pond = new Grid(2, 5).solid(0, 1, 0, 2, 1, 1).solid(0, 1, 4, 2, 1, 5).set(Cell.LIQUID, 0, 1, 2, 2, 1, 3)
				.solid(0, 4, 2, 2, 4, 3);
		for (int x = 0; x <= 2; x++) {
			for (int z = 2; z <= 3; z++) {
				pond.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, x, 2, z);
			}
		}
		var from = new Point(1, 2, 1);
		var to = new Point(1, 2, 4);
		var result = search(pond, PathRule.ANY, Pace.FASTEST, from, to, 1.0);
		var message = "the leafy pond: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(List.of(from, new Point(1, 1, 2), new Point(1, 1, 3), to), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.DROP, PathMove.SWIM, PathMove.STEP_UP), List.of(result.moves()),
				message);
		assertEquals(dropCost(1, false, Pace.FASTEST) + wade(Pace.FASTEST) + exitCost(), result.cost(), 1e-9, message);
	}

	@Test
	void theWayRoundIsTakenBeforeTheDropAndClimb() {
		// The sunk pool again, the grid open past its west end: the drop, the
		// wade and the climb price the crossing at 13 ticks and more against a
		// walked block's one — the way round is cheaper, and the search walks it.
		var grid = new Grid(6, 7).solid(0, 1, 0, 6, 1, 1).solid(0, 1, 6, 6, 1, 7).set(Cell.LIQUID, 0, 1, 2, 2, 1, 5);
		var from = new Point(1, 2, 0);
		var to = new Point(1, 2, 7);
		var result = search(grid, PathRule.ANY, Pace.WALK, from, to, 1.0);
		var message = "the way round the sunk pool: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertFalse(List.of(result.moves()).contains(PathMove.SWIM), message);
		assertFalse(points(result).stream().anyMatch(p -> p.x() <= 2 && p.y() == 1 && p.z() >= 2 && p.z() <= 5),
				"the body crossed the water the way round: " + points(result));
	}

	@Test
	void dropAndClimbPathsStayAdmissible() {
		// The two package S2b moves price above the pace's cheapest block, so the
		// octile bound stays a lower bound across them: the sunk pool the body now
		// crosses, and the bank it drops, checked the way Story 7.16's PF-1 asks —
		// every point of the way as its own start against its own subsearch.
		assertAdmissible(sunkPool(), PathRule.ANY, new Point(1, 2, 0), new Point(1, 2, 7));
		assertAdmissible(dropPool(2), PathRule.ANY, new Point(1, 3, 1), new Point(1, 1, 2));
	}

	@Test
	void swimPathsStayAdmissibleAtEveryPace() {
		// The claim is structural: every water speed SwimReach measured sits under
		// the pace's fastest dry move, so the water never sets the pace's cheapest
		// block and the octile bound stays a lower bound across a swim. Checked the
		// way PF-1 checks it — mirrored bound against the weight-1 optimum — from
		// every bank cell of each swim lane to its goal. A start stood in the water
		// settles up to its column's surface cell (Story 7.17's package S3), which
		// keeps the start's x and z and costs no move: the rise leaves the planar
		// bound untouched, so the same check holds from a wet start.
		assertAdmissibleAcross(swimPool(), POOL_GOAL, new Point(1, 1, 0), new Point(1, 1, 1), new Point(1, 1, 5));
		assertAdmissibleAcross(wadeLane(), POOL_GOAL, new Point(1, 1, 0), new Point(1, 1, 1), new Point(1, 1, 5));
		assertAdmissibleAcross(mixedLane(), POOL_GOAL, new Point(1, 1, 0), new Point(1, 1, 1), new Point(1, 1, 5));
		// A start deep in the pool (feet at its floor) and one floating at the surface
		// both settle to the surface cell below their column and still satisfy the
		// bound.
		assertAdmissibleAcross(swimPool(), POOL_GOAL, new Point(1, 0, 3), new Point(1, 1, 3));
		assertAdmissibleAcross(mixedLane(), POOL_GOAL, new Point(1, 0, 2));
	}

	/**
	 * Asserts the mirrored octile bound never overestimates the weight-1 way from
	 * any of {@code froms} to {@code to}, at every pace (see
	 * {@link #assertAdmissible(CellGrid, PathRule, Point, Point, List)}).
	 */
	private static void assertAdmissibleAcross(CellGrid grid, Point to, Point... froms) {
		for (var pace : Pace.values()) {
			for (var from : froms) {
				var rest = search(grid, PathRule.ANY, pace, from, to, 1.0);
				assertTrue(rest.reached(), pace + " from " + from + ": " + points(rest));
				var h = heuristic(from, to, pace);
				assertTrue(h <= rest.cost() + 1e-9, pace + ": the heuristic overestimates the swim from " + from + ": "
						+ h + " against " + rest.cost());
			}
		}
	}

	// Story 7.17's package S3: a search that starts (or ends) in water. A body
	// whose
	// feet cell is liquid settles to its column's surface cell (the rise is not a
	// move: the start node simply stands there), the same settling reads a goal,
	// and a
	// head a standing body fits — an open trapdoor's EDGE plate over water, not
	// only
	// plain air — makes a surface cell.

	/**
	 * A 3-deep pool along x = 1 (water y 1..3 over a floor at y 0) at z 2..4, with
	 * a dry bank raised to the water's surface level at z 0..1: a body stood there
	 * floats at y 3 and walks out onto the bank.
	 */
	private static Grid deepPool() {
		var grid = new Grid(0, 0, 0, 2, 6).set(Cell.LIQUID, 1, 1, 2, 1, 3, 4);
		return grid.solid(1, 1, 0, 1, 2, 1);
	}

	@Test
	void aStartStandingInWaterRisesToItsSurfaceCellAndSwimsOut() {
		// The spec's start-in-water row: the start's feet are the pool floor + 1, deep
		// under the surface; it settles up to the surface cell of its column, and that
		// cell is the path's first point — the rise is not a move, so the path never
		// steps up or drops. From there it swims to the bank and walks out. WALK and
		// FASTEST (Story 7.17's package S3).
		var start = new Point(1, 1, 3);
		var surface = new Point(1, 3, 3);
		var shore = new Point(1, 3, 0);
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var result = search(deepPool(), PathRule.ANY, pace, start, shore, 1.0);
			var message = pace + ": the water start: " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(surface, points(result).getFirst(), message);
			assertEquals(3, points(result).stream().mapToInt(Point::y).max().orElseThrow(), message);
			assertEquals(3, points(result).stream().mapToInt(Point::y).min().orElseThrow(),
					"the rise leaked into the path: " + points(result));
			assertEquals(List.of(PathMove.START, PathMove.SWIM, PathMove.WALK, PathMove.WALK), List.of(result.moves()),
					message);
		}
	}

	@Test
	void aBodyFloatingAtTheSurfaceStaysOnItsCellNotTheAirAbove() {
		// A body riding the surface (feet 0.3 above the top water block's floor)
		// settles
		// to that surface cell, not to y + 1: the cell holds the feet block a liquid
		// and
		// a floatable head, so it is already a surface cell (Story 7.17's package S3,
		// where S2a lifted it into the air over the water and left it standing on
		// nothing).
		var result = search(wadeLane(), PathRule.ANY, 1.5, 1.3, 3.5, new Point(1, 1, 1));
		var message = "the floating start: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(new Point(1, 1, 3), points(result).getFirst(),
				"the start was lifted out of its surface cell: " + points(result));
		assertFalse(points(result).stream().anyMatch(p -> p.y() == 2),
				"the body floated in the air: " + points(result));
	}

	@Test
	void aGoalStandingInWaterSettlesToItsSurfaceCell() {
		// The same settling reads a goal: its feet are deep under the surface, so the
		// path ends on the goal column's surface cell, not on the pool floor.
		var result = search(swimPool(), PathRule.ANY, new Point(1, 1, 0), new Point(1, 0, 3));
		var message = "the water goal: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(new Point(1, 1, 3), last(result), "the goal did not settle to its surface: " + points(result));
	}

	@Test
	void aDryStartIsStillSettledByTheDryRules() {
		// The water settle only reads a liquid feet cell (the rise loop tests it
		// first), so
		// a dry start is untouched: one standing on a floor keeps its cell, and one
		// with no
		// floor below within MAX_DROP still drops onto the floor under it — the same
		// rules
		// as before package S3 (which is what its "no surface within reach" columns
		// fall
		// back to).
		var flat = new Grid(0, 0, 0, 4, 4).solid(1, 1, 1, 3, 1, 3);
		var standing = search(flat, PathRule.ANY, new Point(2, 2, 2), new Point(2, 2, 3));
		assertTrue(standing.reached(), "the dry floor start broke: " + points(standing));
		assertEquals(new Point(2, 2, 2), points(standing).getFirst(),
				"a dry start moved off its cell: " + points(standing));
		// A body one level above a floor with nothing under it falls to the floor
		// first.
		var drop = new Grid(0, 0, 0, 2, 2).solid(1, 1, 1, 1, 1, 1);
		var fell = search(drop, PathRule.ANY, new Point(1, 3, 1), new Point(1, 2, 1));
		assertTrue(fell.reached(), "the dry drop broke: " + points(fell));
		assertEquals(new Point(1, 2, 1), points(fell).getFirst(),
				"the mid-air start did not settle onto its floor: " + points(fell));
	}

	@Test
	void theJardinPondStartsUnderAnOpenTrapdoor() {
		// The Jardin's pond, 1 deep over a floor: the drop cell holds water under an
		// open
		// spruce trapdoor (an EDGE head, plate on the west face), its neighbours have
		// plain air, and a same-level dry shore lies three blocks east. The trapdoor
		// head
		// makes the drop cell a surface cell, so a path leaves it for the shore (Story
		// 7.17's package S3).
		var pond = new Grid(0, 0, 0, 5, 5).set(Cell.LIQUID, 0, 1, 0, 3, 1, 3);
		pond.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 1, 2, 1);
		var result = search(pond, PathRule.ANY, Pace.FASTEST, new Point(1, 1, 1), new Point(4, 1, 1));
		var message = "the trapdoor pond: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(new Point(1, 1, 1), points(result).getFirst(), "the drop cell is not a surface cell: " + message);
		assertTrue(List.of(result.moves()).contains(PathMove.SWIM), message);
	}

	@Test
	void aSwimMoveIntoAnOpenTrapdoorCellThroughItsPlateIsRefused() {
		// A move into or out of a surface cell through its head plate's face is
		// refused.
		// A 1-wide water lane (walls to north and south), the start under an open
		// trapdoor
		// whose plate stands on the west face, and the goal one block west across
		// that
		// face. Since package S2b the west cell can be reached the long way, round
		// the
		// wall's top and down into the water, so the refusal reads on the moves: the
		// path never steps from one cell to the other across the plate, while the
		// same lane with the plate gone is swum straight — the face, not the water,
		// blocks the move (Story 7.17's packages S3 and S2b).
		var lane = new Grid(0, 0, 0, 3, 2).set(Cell.LIQUID, 0, 1, 1, 1, 1, 1).solid(0, 1, 0, 3, 1, 0).solid(0, 1, 2, 3,
				1, 2);
		lane.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 1, 2, 1);
		var from = new Point(1, 1, 1);
		var to = new Point(0, 1, 1);
		var plate = search(lane, PathRule.ANY, Pace.FASTEST, from, to);
		assertTrue(plate.reached(), "the lane round the plate was not walked: " + points(plate));
		assertFalse(hops(plate, from, to), "the swim crossed the plate's face: " + points(plate));
		var clearLane = new Grid(0, 0, 0, 3, 2).set(Cell.LIQUID, 0, 1, 1, 1, 1, 1).solid(0, 1, 0, 3, 1, 0).solid(0, 1,
				2, 3, 1, 2);
		var swum = search(clearLane, PathRule.ANY, Pace.FASTEST, from, to, 1.0);
		assertTrue(swum.reached(), "the open lane was not swum: " + points(swum));
		assertEquals(List.of(PathMove.START, PathMove.SWIM), List.of(swum.moves()),
				"wrong moves over the open lane: " + List.of(swum.moves()));
	}

	/**
	 * A sealed water shaft one column wide at (2, 1..depth, 1): solid stone on
	 * every side, an open ceiling, and a single dry bank one block east of its top
	 * cell (the only way out). A body stood at its floor (2, 1, 1) can leave only
	 * by settling up to the surface cell (2, depth, 1) and walking the bank (3,
	 * depth, 1) — a rise {@code depth - 1} blocks.
	 */
	private static Grid shaft(int depth) {
		return new Grid(0, 0, 0, 4, 2, depth + 3).set(Cell.LIQUID, 2, 1, 1, 2, depth, 1).solid(1, 1, 1, 1, depth, 1)
				.solid(3, 1, 1, 3, depth - 1, 1).solid(2, 1, 0, 2, depth, 0).solid(2, 1, 2, 2, depth, 2);
	}

	@Test
	void aStartAtTheSurfaceWithinMaxRiseRisesOutButADeeperOneIsStranded() {
		// The rise is capped at MAX_RISE (Story 7.17's package S3). A shaft whose
		// surface
		// stands exactly MAX_RISE levels up still settles and walks out — MAX_RISE + 1
		// blocks of water, a rise of MAX_RISE — but one deeper cannot: the settle never
		// sees its surface within the cap, the body is left at the shaft floor, and the
		// walls hold it there (its cell is neither standable nor a surface), so no path
		// reaches the bank above.
		var inReach = search(shaft(AStarSearch.MAX_RISE + 1), PathRule.ANY, new Point(2, 1, 1),
				new Point(3, AStarSearch.MAX_RISE + 1, 1));
		assertTrue(inReach.reached(), "a surface within MAX_RISE was not risen to: " + points(inReach));
		assertEquals(new Point(2, AStarSearch.MAX_RISE + 1, 1), points(inReach).getFirst(),
				"the start did not settle to its surface: " + points(inReach));
		var tooDeep = search(shaft(AStarSearch.MAX_RISE + 2), PathRule.ANY, new Point(2, 1, 1),
				new Point(3, AStarSearch.MAX_RISE + 2, 1));
		assertFalse(tooDeep.reached(), "the body rose past MAX_RISE: " + points(tooDeep));
	}

	@Test
	void aWaterColumnUnderASolidCeilingFindsNoSurface() {
		// Water up to a solid ceiling has no surface cell: no head in the column is
		// floatable, so the settle leaves the body at its feet level and the sealed
		// shaft
		// holds it there — no path reaches the bank (Story 7.17's package S3). Take the
		// ceiling away and the same shaft, one head from open air, is swum out: the
		// ceiling, not the water or the walls, is what strands it.
		var sealed = new Grid(0, 0, 0, 4, 2).set(Cell.LIQUID, 2, 1, 1, 2, 3, 1).solid(1, 1, 1, 1, 3, 1)
				.solid(3, 1, 1, 3, 2, 1).solid(2, 1, 0, 2, 3, 0).solid(2, 1, 2, 2, 3, 2).solid(2, 4, 1, 2, 4, 1);
		var bank = new Point(3, 3, 1);
		var result = search(sealed, PathRule.ANY, new Point(2, 1, 1), bank);
		assertFalse(result.reached(), "the body rose under its ceiling: " + points(result));
		var open = new Grid(0, 0, 0, 4, 2).set(Cell.LIQUID, 2, 1, 1, 2, 3, 1).solid(1, 1, 1, 1, 3, 1)
				.solid(3, 1, 1, 3, 2, 1).solid(2, 1, 0, 2, 3, 0).solid(2, 1, 2, 2, 3, 2);
		var risen = search(open, PathRule.ANY, Pace.FASTEST, new Point(2, 1, 1), bank, 1.0);
		assertTrue(risen.reached(), "the open shaft was not swum out: " + points(risen));
		assertEquals(new Point(2, 3, 1), points(risen).getFirst(), "the surface was not settled to: " + points(risen));
	}

	/**
	 * {@link #windowPane} with the window's sill strip of an open trapdoor leaf in
	 * place of its stone: the pane leaves the same band, the leaf's near edge
	 * stands a body on it, and no {@link Cell#SOLID} floor holds the cell up (Story
	 * 7.16's review T10).
	 */
	private static Grid windowLeaf() {
		var grid = new Grid(5, 5).shape(BlockModelTest.BOTTOM_SLAB, 1, 1, 2).solid(1, 4, 2, 2, 4, 2).set(Cell.OPEN, 2,
				0, 2, 2, 0, 2);
		for (int z = 0; z <= 2; z++) {
			grid.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 3, 1, z).post(3, 2, z, PANE_NS).post(3, 3, z, PANE_NS);
		}
		return grid;
	}

	@Test
	void noBandLandingStandsOnALeafsEdge() {
		// The triage's T10 grid: a hop stopping short of the pane strip, the strip
		// standing on leaves with nothing solid under them. The band is wide enough, a
		// leaf's top is a floor to stand on, and before P1b the stride was offered.
		// What it landed was a post node over no solid floor, which is no
		// {@code postCell}, so expand never asks a post move out of it and the path
		// ends in a cell the walker leaves by walking through the fence it stopped
		// short of. Over the window's own stone the same band landing still stands.
		var edge = new Point(3, 2, 2);
		for (var pace : Pace.values()) {
			var result = search(windowLeaf(), PathRule.ANY, pace, WINDOW_FROM, edge);
			var message = "a band landing was taken over a leaf at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertEquals(List.of(), parkourJumps(result), message);
			assertFalse(hops(result, WINDOW_FROM, edge), message);
		}
		// The same pane strip diagonally, where the hop flies the posts it lands
		// beside.
		var corner = new Point(3, 2, 0);
		var diagonal = search(windowLeaf(), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, corner);
		assertFalse(hops(diagonal, WINDOW_FROM, corner),
				"a diagonal band landing was taken over a leaf: " + points(diagonal) + " " + List.of(diagonal.moves()));
		// P1b's control: the window as the Secretariat has it, its strip on stone.
		var stone = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge);
		var message = "the band landing over stone was refused: " + points(stone) + " " + List.of(stone.moves());
		assertEquals(List.of(WINDOW_FROM, edge), points(stone), message);
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(stone.moves()), message);
		assertEquals(cappedCost(), stone.cost(), 1e-9, message);
	}

	/**
	 * Asserts the neo of {@code pillar} is not swung past, the field staying
	 * walkable.
	 */
	private static void assertNoNeo(CellGrid grid, String pillar) {
		var result = search(grid, PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		var message = "a neo swung past " + pillar + ": " + points(result) + " " + List.of(result.moves());
		assertFalse(hops(result, NEO_FROM, NEO_LANDING), message);
		assertFalse(points(result).contains(new Point(2, 1, 1)), "the body stood in " + pillar + ": " + points(result));
		assertTrue(result.reached(), "no way round the " + pillar + ": " + points(result));
	}

	@Test
	void aNeoSwingsPastNothingButAFullWall() {
		// The triage's T13 grid: Cell.BLOCKED is what the snapshot has no model of, a
		// cobweb, fire, lava, powder snow, a closed fence gate, a chunk never read, and
		// a column one block high or a course of slabs is an edge the body catches, not
		// a wall it swings. Before P1b all three were a pillar and the hop's box rubbed
		// or passed straight through them. In the world every full cube reads SOLID, so
		// the course below is all that is left standing: the matrix's Neo row, hopped
		// beside its row pillar at the sprint paces for exactly its distance. The same
		// pillar in the run's own file is jumped onto, not swung, and is refused with
		// it (Story 7.16's "R" refit).
		assertNoNeo(diagonalGap(2, 1).set(Cell.BLOCKED, 2, 1, 1, 2, 2, 1), "a column of no data");
		assertNoNeo(diagonalGap(2, 1).solid(2, 1, 1, 2, 1, 1), "a pillar one block high");
		assertNoNeo(diagonalGap(2, 1).shape(BlockModelTest.BOTTOM_SLAB, 2, 1, 1).solid(2, 2, 1, 2, 2, 1),
				"a course of slabs");
		assertNoNeo(neoFile(), "a pillar in the run's own file");
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(neoRow(), PathRule.ANY, pace, NEO_FROM, NEO_LANDING);
			var message = "the neo's full wall was not swung at " + pace + ": " + points(result) + " "
					+ List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(NEO_FROM, NEO_LANDING), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), List.of(result.moves()), message);
			assertEquals(parkourCost(pace, Math.hypot(2, 1)), result.cost(), 1e-9, message);
		}
	}

	@Test
	void aRimHopIsGoneRoundAtEveryPace() {
		// Story 7.16's T14 case, told by the measured times: the (2,1) diagonal over
		// a pond's rim corner, with the bank stood on the whole way beside it. The
		// way round costs a block and a diagonal at the pace's ground speed, the
		// flight its 11 ticks whatever the pace. Sprinting and chaining walk the rim
		// (1.856 and 1.447 against 2.374); a walking body never sees the stride — a
		// line that rides stood-on ground beside it is asked for its offset entire,
		// 2.236 cells against the walking jump's 1.85 — and the old model's (2,1)
		// rim hop that beat the walked L simply closes (Story 7.16's P2).
		var shore = new Grid(0, 1, 1, 3, 7).solid(0, 1, 6, 3, 1, 7).set(Cell.OPEN, 0, 1, 2, 3, 1, 5).shape(LEAF_WEST, 2,
				1, 5);
		var to = new Point(2, 2, 5);
		for (var pace : Pace.values()) {
			var result = search(shore, PathRule.ANY, pace, ISLAND_FROM, to);
			var message = "the rim was hopped at " + pace + ": " + points(result) + " " + List.of(result.moves());
			assertEquals(List.of(ISLAND_FROM, new Point(1, 2, 6), to), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK), List.of(result.moves()), message);
			assertEquals((1 + AStarSearch.DIAGONAL_COST) * walk(pace), result.cost(), 1e-9, message);
		}
	}

	@Test
	void theHeuristicNeverOverestimatesTheWay() {
		// T3's rule, now that costs are times: the heuristic is the octile distance at
		// the cheapest cost per block any of the pace's moves reaches. It is at most
		// the
		// true cost of the way, at the start and again at every point the path passes —
		// each of which is its own start.
		assertAdmissible(new Grid(10, 0), PathRule.ANY, new Point(0, 1, 0), new Point(10, 1, 0));
		assertAdmissible(trench(4), PathRule.ANY, new Point(0, 1, 1), new Point(0, 1, 8));
		assertAdmissible(ladderWall(5), PathRule.ANY, new Point(0, 1, 0), new Point(4, 6, 0));
		assertAdmissible(scaffoldColumn(), PathRule.ANY, new Point(3, 1, 0), new Point(0, 5, 0));
		assertAdmissible(course(), PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 11));
		// Story 7.16's PF-1: the octile shape is checked off-axis, where the old
		// Euclidean bound was loose (an oblique goal is the whole reason it
		// over-expanded)
		// and on a long diagonal that a walking body walks and a sprinting one jumps.
		assertAdmissible(new Grid(40, 40), PathRule.ANY, new Point(0, 1, 0), new Point(40, 1, 20));
		assertAdmissible(new Grid(20, 30), PathRule.ANY, new Point(0, 1, 0), new Point(20, 1, 11));
		assertAdmissible(new Grid(30, 30), PathRule.ANY, new Point(0, 1, 0), new Point(30, 1, 30));
		// A ceiling-capped arc: a single capped flight prices under the octile floor,
		// but
		// the whole way past it is still dearer than the heuristic says, and the search
		// re-opens the node so the route it returns is the cheapest (Story 7.16's
		// PF-4a).
		// A walking body falls in the head-hitter, so only the sprinting paces are
		// asked.
		assertAdmissible(headHitter(1, 2, null), PathRule.ANY, GAP_FROM, GAP_GOAL, List.of(Pace.SPRINT, Pace.FASTEST));
	}

	/**
	 * {@link #assertAdmissible(CellGrid, PathRule, Point, Point, List)} at every
	 * pace.
	 */
	private static void assertAdmissible(CellGrid grid, PathRule rule, Point from, Point to) {
		assertAdmissible(grid, rule, from, to, List.of(Pace.values()));
	}

	/**
	 * Asserts the pace's heuristic of every point of a searched path, each point
	 * asked as its own start against its own subsearch (Story 7.16's PF-1: the
	 * octile heuristic at the pace's cheapest block must stay a lower bound on the
	 * way).
	 */
	private static void assertAdmissible(CellGrid grid, PathRule rule, Point from, Point to, List<Pace> paces) {
		// Story 7.16's PF-3: the search weights its priority, so it may return a way
		// dearer than the cheapest. Admissibility is a claim about the cheapest — that
		// the heuristic never overestimates it — so the reference cost is read off an
		// unweighted (weight 1) search, and the heuristic checked here is the raw
		// octile
		// bound, never the weighted priority.
		for (var pace : paces) {
			var result = search(grid, rule, pace, from, to, 1.0);
			assertTrue(result.reached(), pace + ": nothing reached: " + points(result));
			var direct = heuristic(from, to, pace);
			assertTrue(direct <= result.cost() + 1e-9,
					pace + ": the heuristic overestimates the way: " + direct + " against " + result.cost());
			var line = points(result);
			for (int i = 0; i + 1 < line.size(); i++) {
				var rest = search(grid, rule, pace, line.get(i), to, 1.0);
				assertTrue(rest.reached(), pace + " from " + line.get(i) + ": " + points(rest));
				var h = heuristic(line.get(i), to, pace);
				assertTrue(h <= rest.cost() + 1e-9, pace + ": the heuristic overestimates the way from " + line.get(i)
						+ ": " + h + " against " + rest.cost());
			}
		}
	}

	/**
	 * Story 7.16's P2 heuristic: the octile distance at the pace's cheapest
	 * octile-block, its chained sprint-jump, its farthest flight or its surface
	 * water, whichever runs faster. Mirrors {@link AStarSearch}'s own bound so the
	 * admissibility checks test the search against what it actually uses.
	 */
	private static double heuristic(Point from, Point to, Pace pace) {
		double speed = pace == Pace.WALK
				? AStarSearch.WALK_SPEED
				: pace == Pace.SPRINT ? AStarSearch.SPRINT_SPEED : AStarSearch.CHAIN_SPEED;
		double flight = (pace == Pace.WALK ? 2 : AStarSearch.MAX_GAP + 1) / AStarSearch.HOP_TICKS;
		double water = pace == Pace.WALK
				? Math.max(SwimReach.SURFACE_SPEED, SwimReach.WADE_SPEED)
				: Math.max(SwimReach.SWIM_SPEED, SwimReach.WADE_FAST_SPEED);
		double cheapest = AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / Math.max(Math.max(speed, flight), water);
		double dx = Math.abs(to.x - from.x);
		double dz = Math.abs(to.z - from.z);
		return (Math.max(dx, dz) + (AStarSearch.DIAGONAL_COST - 1) * Math.min(dx, dz)) * cheapest;
	}

	/**
	 * A flat field with holes punched at random in its floor at {@code seed}, the
	 * two corner squares near a start or goal left stood so both have somewhere to
	 * stand. Story 7.16's PF-3: the grid where an admissible search over-explores
	 * the ellipse the cheap flights buy, which the weight is meant to cut.
	 */
	private static Grid holedField(int size, double probability, long seed) {
		var grid = new Grid(size - 1, size - 1);
		var random = new Random(seed);
		for (int x = 0; x < size; x++) {
			for (int z = 0; z < size; z++) {
				if (x + z <= 2 || (size - 1 - x) + (size - 1 - z) <= 2) {
					continue;
				}
				if (random.nextDouble() < probability) {
					grid.set(Cell.OPEN, x, 0, z, x, 0, z);
				}
			}
		}
		return grid;
	}

	@Test
	void theWeightedWayStaysWithinItsBoundOfTheOptimum() {
		// Story 7.16's PF-3: weighting the priority settles nodes sooner, so the search
		// explores far less of a holed field, at the price of a way that is not the
		// cheapest. Because the heuristic stays the unweighted, admissible octile bound
		// and the goal is settled when popped, that price is provably capped: the
		// returned cost is never more than the weight times the cheapest. A hole field
		// of
		// a fixed seed shows both halves of that bargain — the weight really pays a
		// little cost, and it really stays inside the bound while cutting the
		// expansions.
		// The optimum is read off a per-search weight of 1, the weighted way off the
		// production default: no test writes shared state, so it cannot race a search
		// running on another thread.
		var field = holedField(32, 0.15, 1234L);
		var from = new Point(0, 1, 0);
		var to = new Point(31, 1, 31);
		double weight = AStarSearch.WEIGHT;
		assertTrue(weight > 1.0, "the default weight is 1, so there is no bound to check");
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var optimum = search(field, PathRule.ANY, pace, from, to, 1.0);
			var weighted = search(field, PathRule.ANY, pace, from, to);
			assertTrue(optimum.reached(), pace + ": no optimal way: " + points(optimum));
			assertTrue(weighted.reached(), pace + ": no weighted way: " + points(weighted));
			// The weight pays: it can never return a way cheaper than the optimum...
			assertTrue(weighted.cost() >= optimum.cost() - 1e-9,
					pace + ": the weight beat the optimum: " + weighted.cost() + " against " + optimum.cost());
			// ...and never dearer than the bound it states.
			assertTrue(weighted.cost() <= weight * optimum.cost() + 1e-9, pace + ": the weight broke its own bound: "
					+ weighted.cost() + " against " + weight + " times " + optimum.cost());
			// The bargain: this field genuinely costs the weight a little (the bound
			// is not vacuously satisfied by an already-optimal path)...
			assertTrue(weighted.cost() > optimum.cost() + 1e-9,
					pace + ": the weight cost nothing here, so the bound is vacuous");
			// ...and buys back a large slice of the search's expansions.
			assertTrue(weighted.expanded() * 3 < optimum.expanded(), pace + ": the weight did not cut the expansions: "
					+ weighted.expanded() + " against " + optimum.expanded());
		}
	}

	// Story 7.19: where the world does no fall damage, a body walks off drops of
	// up to MAX_HARMLESS_DROP blocks, straight, diagonal or into water, and a start
	// in the air settles as deep. A jump still lands MAX_DROP lower at most, a goal
	// in the air settles no deeper, and a goal not reached is answered as where
	// falls do damage.

	private static final int DEEP = AStarSearch.MAX_HARMLESS_DROP;

	/** The exact search (weight 1) walking off drops of up to {@code maxDrop}. */
	private static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, int maxDrop, Point from,
			Point to) {
		return AStarSearch.search(grid, NO_BLOCKS, rule, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, 1, maxDrop, from.x,
				from.y, from.z, to.x, to.y, to.z, BUDGET);
	}

	/**
	 * A ledge {@code height} blocks over a floor at y 0, at x 0..{@code maxX} and z
	 * 0..1, the floor going on to z 4.
	 */
	private static Grid deepLedge(int height, int maxX) {
		return new Grid(0, 0, 0, maxX, 4, height + 5).solid(0, 1, 0, maxX, height, 1);
	}

	/** A lone pillar {@code height} blocks high at (0, 0). */
	private static Grid deepCorner(int height) {
		return new Grid(0, 0, 0, 2, 2, height + 5).solid(0, 1, 0, 0, height, 0);
	}

	private static void assertDrop(AStarSearch.Result result, Point from, Point to, double cost, String message) {
		message += ": " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(List.of(from, to), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.DROP), List.of(result.moves()), message);
		assertEquals(cost, result.cost(), 1e-9, message);
	}

	private static void assertStays(AStarSearch.Result result, Point from, String message) {
		assertFalse(result.reached(), message + ": " + points(result));
		assertEquals(List.of(from), points(result), message);
	}

	@Test
	void theDropPricesAreTheMeasuredFallPlusEight() {
		assertArrayEquals(new double[]{13, 15, 17, 18, 20, 21, 22, 23, 24, 25, 26, 26, 27, 28, 29, 30},
				AStarSearch.DROP_TICKS);
		assertEquals(DEEP, AStarSearch.DROP_TICKS.length, "a drop with no price, or a price with no drop");
	}

	@Test
	void everyDropToTheHarmlessBoundIsWalkedStraightAndDiagonal() {
		for (int drop = 1; drop <= DEEP; drop++) {
			for (var pace : Pace.values()) {
				var edge = new Point(0, drop + 1, 1);
				var foot = new Point(0, 1, 2);
				assertDrop(search(deepLedge(drop, 0), PathRule.ANY, pace, DEEP, edge, foot), edge, foot,
						dropCost(drop, false, pace), "straight " + drop + " at " + pace);
				var top = new Point(0, drop + 1, 0);
				assertDrop(search(deepCorner(drop), PathRule.ANY, pace, DEEP, top, DROP_TO), top, DROP_TO,
						dropCost(drop, true, pace), "diagonal " + drop + " at " + pace);
			}
		}
	}

	@Test
	void noDropPassesItsBound() {
		for (int bound : new int[]{AStarSearch.MAX_DROP, DEEP}) {
			for (int drop : new int[]{4, 6, DEEP, DEEP + 1}) {
				if (drop <= bound) {
					continue;
				}
				var edge = new Point(0, drop + 1, 1);
				var message = drop + " dropped at bound " + bound;
				assertStays(search(deepLedge(drop, 0), PathRule.ANY, Pace.FASTEST, bound, edge, new Point(0, 1, 2)),
						edge, message);
				var top = new Point(0, drop + 1, 0);
				assertStays(search(deepCorner(drop), PathRule.ANY, Pace.FASTEST, bound, top, DROP_TO), top,
						"diagonal " + message);
			}
		}
	}

	@Test
	void aShallowDropIsTheSameAtBothBounds() {
		for (int drop = 1; drop <= AStarSearch.MAX_DROP; drop++) {
			for (var pace : Pace.values()) {
				var from = new Point(0, drop + 1, 0);
				var to = new Point(2, 1, 4);
				var harmful = search(deepLedge(drop, 2), PathRule.ANY, pace, from, to, 1);
				var harmless = search(deepLedge(drop, 2), PathRule.ANY, pace, DEEP, from, to);
				assertTrue(harmful.reached(), "not reached: " + points(harmful));
				assertEquals(points(harmful), points(harmless), "the path changed");
				assertEquals(List.of(harmful.moves()), List.of(harmless.moves()), "the hints changed");
				assertEquals(harmful.cost(), harmless.cost(), 0, "the cost changed");
			}
		}
	}

	/**
	 * A ledge 6 high at z 0, over a floor at z 1, with a staircase down from its
	 * far end at x {@code far}: 3 high at x {@code far + 1}, then the floor.
	 */
	private static Grid ledgeAndStairs(int far) {
		return new Grid(0, 0, 0, far + 2, 1, 12).solid(0, 1, 0, far, 6, 0).solid(far + 1, 1, 0, far + 1, 3, 0);
	}

	@Test
	void theFasterOfADeepDropAndTheWayRoundIsTaken() {
		var from = new Point(0, 7, 0);
		var under = new Point(0, 1, 1);
		// Right under the ledge, the 6-block drop beats the walk along it and back.
		assertDrop(search(ledgeAndStairs(6), PathRule.ANY, Pace.WALK, DEEP, from, under), from, under,
				dropCost(6, false, Pace.WALK), "the drop");
		var round = search(ledgeAndStairs(6), PathRule.ANY, Pace.WALK, AStarSearch.MAX_DROP, from, under);
		assertTrue(round.reached(), "no way round: " + points(round));
		assertTrue(points(round).contains(new Point(7, 4, 0)), "not by the stairs: " + points(round));
		// Dear to land there, the walk down the stairs wins, and drops no deeper than
		// 3.
		var walked = search(ledgeAndStairs(1), costAt(under, 20), Pace.WALK, DEEP, from, new Point(3, 1, 0));
		var message = "the way round: " + points(walked) + " " + List.of(walked.moves());
		assertTrue(walked.reached(), message);
		assertEquals(List.of(from, new Point(1, 7, 0), new Point(2, 4, 0), new Point(3, 1, 0)), points(walked),
				message);
	}

	@Test
	void aJumpLandsNoLowerWhereFallsDoNoDamage() {
		for (int down = 1; down <= 6; down++) {
			var grid = new Grid(0, 12).solid(0, 1, 0, 0, down, 2).set(Cell.OPEN, 0, 0, 3, 0, 0, 4);
			var from = new Point(0, 1 + down, 0);
			for (int bound : new int[]{AStarSearch.MAX_DROP, DEEP}) {
				var result = search(grid, PathRule.ANY, Pace.FASTEST, bound, from, GAP_GOAL);
				var message = down + " down at bound " + bound + ": " + points(result);
				assertEquals(down <= AStarSearch.MAX_DROP, result.reached(), message);
				if (result.reached()) {
					assertTrue(hops(result, new Point(0, 1 + down, 2), new Point(0, 1, 5)), message);
				}
			}
		}
	}

	@Test
	void aDeepDropEndsOnTheWaterUnderItAndSwimsOn() {
		var from = new Point(1, 7, 1);
		var to = new Point(1, 1, 3);
		var result = search(dropPool(6), PathRule.ANY, Pace.WALK, DEEP, from, to);
		var message = "6 down into the pool: " + points(result) + " " + List.of(result.moves());
		assertTrue(result.reached(), message);
		assertEquals(List.of(from, new Point(1, 1, 2), to), points(result), message);
		assertEquals(List.of(PathMove.START, PathMove.DROP, PathMove.SWIM), List.of(result.moves()), message);
		assertEquals(dropCost(6, false, Pace.WALK) + wade(Pace.WALK), result.cost(), 1e-9, message);
		// Under a lid there is no surface cell: the fall ends on nothing, and lands on
		// no floor under the water either.
		var lidded = dropPool(6).set(Cell.POST, 0, 2, 2, 2, 2, 3);
		assertStays(search(lidded, PathRule.ANY, Pace.WALK, DEEP, from, to), from, "fell onto or through a lid");
		var liquidHead = dropPool(6).set(Cell.LIQUID, 0, 1, 2, 2, 6, 3).solid(0, 7, 2, 2, 7, 3).set(Cell.OPEN, 0, 7, 2,
				2, 7, 2);
		var surface = search(liquidHead, PathRule.ANY, Pace.WALK, DEEP, from, new Point(1, 6, 2));
		assertDrop(surface, from, new Point(1, 6, 2), dropCost(1, false, Pace.WALK), "the water's top");
	}

	@Test
	void aColumnABlockedCellAndTheRuleStopADeepDrop() {
		var from = new Point(0, 9, 1);
		var to = new Point(0, 1, 2);
		assertTrue(search(deepLedge(8, 0), PathRule.ANY, Pace.WALK, DEEP, from, to).reached());
		for (int y = 2; y <= 8; y++) {
			assertStays(search(deepLedge(8, 0).set(Cell.BLOCKED, 0, y, 2, 0, y, 2), PathRule.ANY, Pace.WALK, DEEP, from,
					to), from, "fell through a blocked cell at y " + y);
		}
		for (int y = 2; y <= 9; y++) {
			var forbidden = new Point(0, y, 2);
			PathRule rule = (view, x, level, z) -> !forbidden.equals(new Point(x, level, z));
			assertStays(search(deepLedge(8, 0), rule, Pace.WALK, DEEP, from, to), from,
					"fell through the forbidden " + forbidden);
		}
		// A short ladder half way down: no fall reaches, passes or lands under it.
		assertStays(
				search(deepLedge(8, 0).ladder(0, 4, 5, 2, BlockModel.WEST), PathRule.ANY, Pace.WALK, DEEP, from, to),
				from, "fell past a ladder");
	}

	@Test
	void aDeepDiagonalDropNeedsBothSidesOpenAllTheWayDown() {
		var from = new Point(0, 9, 0);
		for (int y = 1; y <= 10; y++) {
			var side = new Point(1, y, 0);
			var other = new Point(0, y, 1);
			for (var at : List.of(side, other)) {
				var grid = deepCorner(8).set(Cell.BLOCKED, at.x, at.y, at.z, at.x, at.y, at.z);
				var result = search(grid, PathRule.ANY, Pace.WALK, DEEP, from, DROP_TO);
				assertFalse(hops(result, from, DROP_TO), "dropped past the blocked " + at + ": " + points(result));
				if (y <= 9) {
					PathRule rule = (view, x, level, z) -> !at.equals(new Point(x, level, z));
					var ruled = search(deepCorner(8), rule, Pace.WALK, DEEP, from, DROP_TO);
					assertFalse(hops(ruled, from, DROP_TO), "dropped past the forbidden " + at);
				}
			}
		}
	}

	@Test
	void aStartInMidAirSettlesAsDeepAsTheBoundAndAGoalThreeBlocks() {
		var floor = new Point(0, 1, 0);
		for (int up : new int[]{AStarSearch.MAX_DROP, 6, DEEP, DEEP + 1}) {
			var grid = new Grid(0, 0, 0, 2, 0, 25);
			var air = new Point(0, 1 + up, 0);
			for (int bound : new int[]{AStarSearch.MAX_DROP, DEEP}) {
				var message = up + " up at bound " + bound;
				var start = search(grid, PathRule.ANY, Pace.WALK, bound, air, new Point(2, 1, 0));
				assertEquals(up <= bound ? floor : air, points(start).getFirst(), message);
				var goal = search(grid, PathRule.ANY, Pace.WALK, bound, new Point(2, 1, 0), air);
				assertEquals(up <= AStarSearch.MAX_DROP, goal.reached(), message + ": " + points(goal));
				// And from exact positions, the finder's own overload.
				var exact = AStarSearch.search(grid, NO_BLOCKS, PathRule.ANY, Pace.WALK,
						AStarPathFinder.VANILLA_STEP_HEIGHT, bound, 0.5, 1.4 + up, 0.5, 2.5, 1.0, 0.5, BUDGET);
				assertEquals(up <= bound ? floor : air, points(exact).getFirst(), message + ", exact");
			}
		}
	}

	/**
	 * The roof hatch of Solar Industries, around 172 158: a glass roof at y 14 with
	 * a cross of 5 open columns, planks topped at y 9 under it, a carpet under its
	 * middle and an open trapdoor's leaf on the west edge of 171 9 158.
	 */
	private static Grid roofHatch() {
		return new Grid(168, 154, 8, 176, 162, 20).solid(168, 14, 154, 176, 14, 162)
				.set(Cell.OPEN, 172, 14, 157, 172, 14, 159).set(Cell.OPEN, 171, 14, 158, 173, 14, 158)
				.shape(BlockModelTest.OPEN_TRAPDOOR_WEST, 171, 9, 158);
	}

	@Test
	void theRoofHatchIsDroppedThrough() {
		var rim = new Point(171, 15, 159);
		var floor = new Point(172, 9, 159);
		for (var pace : Pace.values()) {
			assertDrop(search(roofHatch(), PathRule.ANY, pace, DEEP, rim, floor), rim, floor, dropCost(6, false, pace),
					"the hatch at " + pace);
			var harmful = search(roofHatch(), PathRule.ANY, pace, AStarSearch.MAX_DROP, rim, floor);
			assertFalse(harmful.reached(), "6 down where falls hurt: " + points(harmful));
		}
	}

	/**
	 * Two ledges 8 high, x 0..2 and x 10..12, across a pit no jump clears, whose
	 * walls no body climbs.
	 */
	private static Grid chasm() {
		return new Grid(0, 0, 0, 12, 0, 13).solid(0, 1, 0, 2, 8, 0).solid(10, 1, 0, 12, 8, 0);
	}

	private static void assertSameAnswer(AStarSearch.Result expected, AStarSearch.Result actual, String message) {
		assertEquals(points(expected), points(actual), message);
		assertEquals(List.of(expected.moves()), List.of(actual.moves()), message);
		assertEquals(expected.reached(), actual.reached(), message);
		assertEquals(expected.cost(), actual.cost(), 0, message);
	}

	@Test
	void anUnreachableGoalTakesNoBodyDownAPit() {
		var from = new Point(0, 9, 0);
		var to = new Point(11, 9, 0);
		for (var pace : Pace.values()) {
			// The pit's far foot is nearer the goal than the rim, and has no way out.
			var stopped = search(chasm(), PathRule.ANY, pace, DEEP, from, to);
			assertFalse(stopped.reached(), "crossed the chasm: " + points(stopped));
			assertEquals(new Point(2, 9, 0), last(stopped), "not on the rim: " + points(stopped));
			var harmful = search(chasm(), PathRule.ANY, pace, AStarSearch.MAX_DROP, from, to);
			assertSameAnswer(harmful, stopped, "not the answer where falls do damage, at " + pace);
			// Both searches count: the ledge's 3 cells and the pit's 7, then the ledge's.
			assertEquals(3, harmful.expanded(), "the ledge, at " + pace);
			assertEquals(10 + 3, stopped.expanded(), "both searches, at " + pace);
			// A ladder up the far wall makes the same goal worth the drop.
			var climbed = search(chasm().ladder(9, 1, 8, 0, BlockModel.EAST), PathRule.ANY, pace, DEEP, from, to);
			assertTrue(climbed.reached(), "the ladder is not used: " + points(climbed));
			assertTrue(hops(climbed, new Point(2, 9, 0), new Point(3, 1, 0)), "no drop: " + points(climbed));
		}
	}

	@Test
	void anUnreachableGoalIsAnsweredFromWhereTheStartFellTo() {
		// In mid-fall 12 over the pit's floor: the body lands there whatever the goal.
		var result = search(chasm(), PathRule.ANY, Pace.WALK, DEEP, new Point(5, 13, 0), new Point(11, 9, 0));
		assertFalse(result.reached(), "climbed out: " + points(result));
		assertEquals(new Point(5, 1, 0), points(result).getFirst(), "the start hangs in the air");
		assertEquals(new Point(9, 1, 0), last(result), "not at the wall under the goal");
	}

	@Test
	void aGoalJumpingOverAShaftIsNotTheShaftsFloor() {
		var grid = new Grid(0, 0, 0, 6, 0, 13).solid(0, 1, 0, 2, 8, 0).solid(4, 1, 0, 6, 8, 0);
		for (int y = 9; y <= 10; y++) {
			var result = search(grid, PathRule.ANY, Pace.WALK, DEEP, new Point(0, 9, 0), new Point(3, y, 0));
			assertFalse(result.reached(), "went down the shaft: " + points(result));
			assertEquals(new Point(2, 9, 0), last(result), "not on the rim: " + points(result));
		}
	}

	@Test
	void aStartInMidFallOverWaterSettlesOnItsSurface() {
		var to = new Point(1, 1, 3);
		for (int up = 1; up <= 6; up++) {
			var from = new Point(1, 1 + up, 2);
			var result = search(dropPool(6), PathRule.ANY, Pace.WALK, DEEP, from, to);
			var message = up + " over the water: " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			assertEquals(List.of(new Point(1, 1, 2), to), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.SWIM), List.of(result.moves()), message);
			assertEquals(wade(Pace.WALK), result.cost(), 1e-9, message);
			// Where falls do damage the start stays where it is, as before.
			var harmful = search(dropPool(6), PathRule.ANY, Pace.WALK, AStarSearch.MAX_DROP, from, to);
			assertEquals(from, points(harmful).getFirst(), "the start settled at MAX_DROP");
		}
	}

	/** The hatch's search as the finder runs it, at the default weight. */
	private static AStarSearch.Result throughTheHatch(Pace pace, Point from, Point to) {
		return AStarSearch.search(roofHatch(), NO_BLOCKS, PathRule.ANY, pace, AStarPathFinder.VANILLA_STEP_HEIGHT,
				AStarSearch.WEIGHT, DEEP, from.x, from.y, from.z, to.x, to.y, to.z, BUDGET);
	}

	@Test
	void theHatchOverTheLeafLandsOnItsTopEdge() {
		// What the search answers today off the two rims beside the leaf's column: the
		// fall stops on the leaf's top edge (Story 7.16's holds), feet at y 10, one
		// over the floor. Whether a body falling 5 holds there is the walker's to tell.
		var leaf = new Point(171, 10, 158);
		var west = new Point(170, 15, 158);
		var south = new Point(171, 15, 159);
		for (var pace : Pace.values()) {
			assertDrop(throughTheHatch(pace, west, leaf), west, leaf, dropCost(5, false, pace), "east at " + pace);
			assertDrop(throughTheHatch(pace, south, leaf), south, leaf, dropCost(5, false, pace), "north at " + pace);
		}
		// A walking body is sent over it on the way to the floor beyond...
		var carpet = new Point(172, 9, 158);
		var north = new Point(171, 9, 157);
		assertEquals(List.of(west, leaf, carpet), points(throughTheHatch(Pace.WALK, west, carpet)));
		assertEquals(List.of(south, leaf, north), points(throughTheHatch(Pace.WALK, south, north)));
		// ...a faster one falls past it, by the columns that reach the floor.
		assertEquals(List.of(west, new Point(171, 15, 157), new Point(172, 9, 157), carpet),
				points(throughTheHatch(Pace.SPRINT, west, carpet)));
		assertEquals(List.of(south, new Point(172, 9, 159), carpet), points(throughTheHatch(Pace.WALK, south, carpet)));
	}

	// Story 7.29: only what a body can do, and all of it.

	/**
	 * A 1-wide lane along x: {@code takeOff} under feet at y 2, a hole of 2 columns
	 * with no bottom, or with water just under the feet, then stairs one level up,
	 * met from their side.
	 */
	private static Grid risingHop(List<BoundingBox> takeOff, boolean wet) {
		var sideways = List.of(new BoundingBox(0, 0, 0, 1, 0.5, 1), new BoundingBox(0, 0.5, 0, 1, 1, 0.5));
		var grid = new Grid(3, 0).set(Cell.OPEN, 1, 0, 0, 3, 0, 0).shape(takeOff, 0, 1, 0).shape(sideways, 3, 2, 0);
		return wet ? grid.set(Cell.LIQUID, 1, 1, 0, 2, 1, 0) : grid;
	}

	@Test
	void aRiseIsCountedToTheTopTheBodyMustClear() {
		var from = new Point(0, 2, 0);
		var to = new Point(3, 3, 0);
		for (var wet : List.of(false, true)) {
			for (var pace : SPRINTS) {
				assertHop(false, risingHop(BlockModelTest.BOTTOM_SLAB, wet), pace, 0.6, from, to,
						"1.5 blocks up off a slab, wet " + wet);
				assertHop(true, risingHop(BlockModelTest.FULL, wet), pace, 0.6, from, to,
						"1 block up off a block, wet " + wet);
			}
		}
	}

	@Test
	void aPanelsTopIsNoPlaceToStandUnderAPanelOnTheSameFace() {
		var from = new Point(0, 2, 0);
		var end = new Point(3, 2, 0);
		for (int level = 2; level <= 3; level++) {
			var blocked = new Grid(3, 0).set(Cell.OPEN, 1, 0, 0, 3, 0, 0).solid(0, 1, 0, 0, 1, 0);
			for (int x = 1; x <= 3; x++) {
				blocked.shape(LEAF_SOUTH, x, 1, 0);
			}
			assertTrue(search(blocked, PathRule.ANY, from, end).reached(), "the row of panels was not walked");
			blocked.shape(LEAF_SOUTH, 3, level, 0);
			for (var pace : Pace.values()) {
				var result = search(blocked, PathRule.ANY, pace, from, end);
				assertFalse(result.reached(), "stood in a panel at y " + level + ": " + points(result));
			}
			blocked.shape(LEAF_NORTH, 3, level, 0);
			assertTrue(search(blocked, PathRule.ANY, from, end).reached(), "no room beside the opposite panel");
		}
	}

	/**
	 * Two banks along z with one empty column between them, the south bank ending
	 * on a panel against its cell's west face, and nothing west of them.
	 */
	private static Grid besideTheHop(boolean wet) {
		return new Grid(2, 4).set(Cell.OPEN, 0, 0, 0, 2, 0, 4).solid(1, 1, 0, 1, 1, 0).shape(LEAF_WEST, 1, 1, 1)
				.set(wet ? Cell.LIQUID : Cell.OPEN, 1, 1, 2, 1, 1, 2).solid(1, 1, 3, 1, 1, 4);
	}

	@Test
	void aHopOffOrOntoASidePanelNeedsTheRoomItHangsOver() {
		var plate = new Point(1, 2, 1);
		var block = new Point(1, 2, 3);
		for (var wet : List.of(false, true)) {
			for (var ends : List.of(List.of(plate, block), List.of(block, plate))) {
				var from = ends.getFirst();
				var to = ends.getLast();
				var where = from + " -> " + to + ", wet " + wet;
				assertHop(true, besideTheHop(wet), Pace.FASTEST, 0.6, from, to, "nothing beside, " + where);
				for (int level = 2; level <= 4; level++) {
					assertHop(false, besideTheHop(wet).shape(LEAF_NORTH, 0, level, 2), Pace.FASTEST, 0.6, from, to,
							"a panel across, " + where);
					assertHop(false, besideTheHop(wet).solid(0, level, 2, 0, level, 2), Pace.FASTEST, 0.6, from, to,
							"a block, " + where);
					assertHop(true, besideTheHop(wet).shape(LEAF_WEST, 0, level, 2), Pace.FASTEST, 0.6, from, to,
							"a panel out of reach, " + where);
					assertHop(true, besideTheHop(wet).solid(2, level, 2, 2, level, 2), Pace.FASTEST, 0.6, from, to,
							"a block on the other side, " + where);
				}
				// A wall along both holds the body off it, over the panel's inner side.
				assertHop(true, besideTheHop(wet).solid(0, 2, 1, 0, 3, 2), Pace.FASTEST, 0.6, from, to,
						"a wall along, " + where);
			}
		}
	}

	@Test
	void aHopDownOntoASidePanelNeedsTheRoomItHangsOverThere() {
		var from = new Point(1, 3, 3);
		var to = new Point(1, 2, 1);
		for (var wet : List.of(false, true)) {
			var free = besideTheHop(wet).solid(1, 2, 3, 1, 2, 4);
			assertHop(true, free, Pace.FASTEST, 0.6, from, to, "down onto a side panel, wet " + wet);
			assertHop(false, free.solid(0, 2, 2, 0, 2, 2), Pace.FASTEST, 0.6, from, to,
					"down past a block beside, wet " + wet);
		}
	}

	@Test
	void aPanelsTopIsSteppedOntoWhereTheFloorUnderItIsOpenToo() {
		var from = new Point(0, 1, 0);
		var to = new Point(3, 2, 0);
		var far = new Grid(3, 0).shape(LEAF_EAST, 2, 1, 0).solid(3, 1, 0, 3, 1, 0);
		var result = search(far, WHOLE_STEP, from, to);
		assertEquals(List.of(from, new Point(1, 1, 0), new Point(2, 2, 0), to), points(result));
		assertEquals(3, result.cost(), 1e-9, "the step was not walked");
		// Both are offered: the floor under a panel along the way is still walked.
		var along = new Grid(3, 0).shape(LEAF_NORTH, 2, 1, 0);
		assertEquals(4, points(search(along, WHOLE_STEP, from, new Point(3, 1, 0))).size());
		assertTrue(search(along, WHOLE_STEP, from, new Point(2, 2, 0)).reached(), "the side panel's top not offered");
	}

	@Test
	void aDiagonalNeedsAPanelOnTheSideItCrosses() {
		// South-east, between a cell at (1, 1) and one at (2, 2), over a floor 1 lower.
		var from = new Point(1, 2, 1);
		for (int rise = 0; rise <= 1; rise++) {
			var to = new Point(2, 2 + rise, 2);
			for (var step : List.of(0.6, WHOLE_STEP)) {
				for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
					for (var leaf : List.of(LEAF_NORTH, LEAF_WEST, LEAF_EAST, LEAF_SOUTH)) {
						boolean ahead = leaf == LEAF_EAST || leaf == LEAF_SOUTH;
						var off = new Grid(3, 3).shape(leaf, 1, 1, 1).solid(2, 1, 2, 2, 1 + rise, 2);
						assertCrossedOnFoot(ahead, off, pace, step, from, to, "off " + leaf + ", rise " + rise);
						var onto = new Grid(3, 3).solid(1, 1, 1, 1, 1, 1).shape(leaf, 2, 1 + rise, 2);
						assertCrossedOnFoot(!ahead, onto, pace, step, from, to, "onto " + leaf + ", rise " + rise);
					}
				}
			}
		}
	}

	/**
	 * Asserts whether that diagonal is walked or stepped up: a hop is no part of
	 * it.
	 */
	private static void assertCrossedOnFoot(boolean offered, Grid grid, Pace pace, double step, Point from, Point to,
			String what) {
		var result = search(grid, pace, step, from, to);
		assertEquals(offered, hops(result, from, to) && result.moves()[1] != PathMove.PARKOUR,
				what + " at " + pace + ", step " + step + ": " + points(result) + " " + List.of(result.moves()));
	}

	@Test
	void aStepIsNotWalkedOffAPanelBehindTheBody() {
		var from = new Point(0, 2, 1);
		var to = new Point(0, 3, 2);
		for (var leaf : List.of(LEAF_NORTH, LEAF_EAST, LEAF_SOUTH)) {
			var grid = new Grid(0, 2).shape(leaf, 0, 1, 1).solid(0, 1, 2, 0, 2, 2);
			assertHop(leaf != LEAF_NORTH, grid, Pace.WALK, WHOLE_STEP, from, to, "a step off " + leaf);
			assertHop(true, grid, Pace.WALK, 0.6, from, to, "a jump off " + leaf);
		}
	}

	@Test
	void aPlainGapJumpIsChargedForTheRunUpANearPanelTakesAway() {
		// Story 7.22's courses: off a near panel a sprint over 3 columns falls short,
		// and over 2 onto one block up; Solar Industries' walk over 1, one block down.
		for (var leaf : List.of(LEAF_NORTH, LEAF_SOUTH)) {
			boolean ahead = leaf == LEAF_SOUTH;
			assertHop(ahead, offAPanel(leaf, 3, 0), Pace.FASTEST, WHOLE_STEP, PLATE_FROM, new Point(0, 5, 4),
					"3 columns off " + leaf);
			assertHop(ahead, offAPanel(leaf, 2, 1), Pace.FASTEST, WHOLE_STEP, PLATE_FROM, new Point(0, 6, 3),
					"2 columns and up off " + leaf);
			assertHop(ahead, offAPanel(leaf, 1, -1), Pace.WALK, WHOLE_STEP, PLATE_FROM, new Point(0, 4, 2),
					"1 column and down off " + leaf);
			assertHop(true, offAPanel(leaf, 1, -1), Pace.FASTEST, WHOLE_STEP, PLATE_FROM, new Point(0, 4, 2),
					"1 column and down off " + leaf);
		}
	}

	/** {@link #plateOverShaft} the other way: off the leaf, onto a full block. */
	private static Grid offAPanel(List<BoundingBox> leaf, int n, int dy) {
		int z = n + 1;
		return new Grid(0, 0, 0, 0, z).set(Cell.OPEN, 0, 0, 0, 0, 0, z).shape(leaf, 0, 4, 0).solid(0, 4 + dy, z, 0,
				4 + dy, z);
	}

	@Test
	void aLadderIsNotEnteredFromAPanelOnItsOwnFace() {
		var from = new Point(2, 2, 0);
		var rung = new Point(1, 2, 0);
		var ledge = new Point(1, 4, 1);
		for (var leaf : List.of(LEAF_WEST, LEAF_NORTH)) {
			var west = new Grid(2, 1).ladder(1, 1, 5, 0, BlockModel.WEST);
			var north = new Grid(2, 1);
			for (int y = 1; y <= 5; y++) {
				north.shape(LEAF_NORTH, 1, y, 0).climb(1, y, 0, 1, y, 0);
				north.presses.put(AStarSearch.key(1, y, 0), BlockModel.NORTH);
			}
			for (var grid : List.of(west, north)) {
				grid.shape(leaf, 2, 1, 0).solid(1, 1, 1, 1, 3, 1);
				var result = search(grid, WHOLE_STEP, from, ledge);
				assertTrue(result.reached(), "the ledge was not climbed to: " + points(result));
				assertEquals(grid == west || leaf == LEAF_WEST, hops(result, from, rung),
						(grid == west ? "a west" : "a north") + " ladder off " + leaf + ": " + points(result));
			}
		}
	}

	@Test
	void aHopIsChargedTheWayToABlockNarrowerThanItsCell() {
		// Solar Industries' flower pot at 108 11 169, 3 columns from its panel.
		var pot = List.of(new BoundingBox(5 / 16.0, 0, 5 / 16.0, 11 / 16.0, 6 / 16.0, 11 / 16.0));
		assertHop(false, offAPanel(LEAF_NORTH, 2, 1).shape(pot, 0, 5, 3), Pace.FASTEST, WHOLE_STEP, PLATE_FROM,
				new Point(0, 6, 3), "2 columns off a near panel");
		assertHop(true, offAPanel(LEAF_NORTH, 1, 1).shape(pot, 0, 5, 2), Pace.FASTEST, WHOLE_STEP, PLATE_FROM,
				new Point(0, 6, 2), "1 column off a near panel");
		for (var wet : List.of(false, true)) {
			assertHop(true, plateOverShaft(2, 0, pot, wet), Pace.FASTEST, WHOLE_STEP, PLATE_FROM, new Point(0, 5, 3),
					"2 columns, wet " + wet);
		}
		assertHop(false, plateOverShaft(3, 0, pot, false), Pace.FASTEST, WHOLE_STEP, PLATE_FROM, new Point(0, 5, 4),
				"3 columns");
		assertHop(true, plateOverShaft(3, 0, BlockModelTest.FULL, false), Pace.FASTEST, WHOLE_STEP, PLATE_FROM,
				new Point(0, 5, 4), "3 columns onto a full block");
	}
}
