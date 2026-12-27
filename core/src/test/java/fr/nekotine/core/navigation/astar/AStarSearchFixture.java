package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.Passage;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModelTest;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * The hand-built cell grids the search is tested on, and the costs and checks
 * several subjects share.
 */
abstract class AStarSearchFixture {

	static final BlockView NO_BLOCKS = (x, y, z) -> null;

	static final int BUDGET = 100_000;

	/** Some block: the search never reads it, only whether the view covers it. */
	static final BlockData SOME_BLOCK = (BlockData) Proxy.newProxyInstance(AStarSearchFixture.class.getClassLoader(),
			new Class<?>[]{BlockData.class}, (proxy, method, args) -> null);

	/** A view that covers the box, bounds inclusive, and nothing else. */
	static BlockView covering(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		return (x, y,
				z) -> x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ ? SOME_BLOCK : null;
	}

	/** A view over all of a {@code Grid(maxX, maxZ)}. */
	static BlockView covering(int maxX, int maxZ) {
		return covering(0, 0, 0, maxX, 10, maxZ);
	}

	/** A rule that allows every position and overrides the given blocks. */
	static PathRule passages(Map<Point, Passage> overrides) {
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
	static final class Grid implements CellGrid {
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

	record Point(int x, int y, int z) {

		/** Where a body stands in the block, clear of its neighbours. */
		Vector centre() {
			return new Vector(x + 0.5, y, z + 0.5);
		}
	}

	/**
	 * A search of a test: what it does not set is at the default, which is what
	 * shipped code asks for, but for the pace.
	 */
	static final class Search {
		private final CellGrid grid;
		private BlockView view = NO_BLOCKS;
		private PathRule rule = PathRule.ANY;
		private Pace pace = Pace.WALK;
		private double stepHeight = AStarPathFinder.VANILLA_STEP_HEIGHT;
		private int maxDrop = AStarSearch.MAX_DROP;
		private double weight = AStarSearch.WEIGHT;
		private int budget = BUDGET;

		Search(CellGrid grid) {
			this.grid = grid;
		}

		Search view(BlockView view) {
			this.view = view;
			return this;
		}

		Search rule(PathRule rule) {
			this.rule = rule;
			return this;
		}

		Search pace(Pace pace) {
			this.pace = pace;
			return this;
		}

		Search stepHeight(double stepHeight) {
			this.stepHeight = stepHeight;
			return this;
		}

		Search maxDrop(int maxDrop) {
			this.maxDrop = maxDrop;
			return this;
		}

		/** At 1, the path is the cheapest. */
		Search weight(double weight) {
			this.weight = weight;
			return this;
		}

		Search budget(int budget) {
			this.budget = budget;
			return this;
		}

		AStarSearch.Result between(Vector from, Vector to) {
			return AStarSearch.search(grid, view, rule, pace, stepHeight, maxDrop, weight, from, to, budget);
		}

		AStarSearch.Result between(Point from, Point to) {
			return between(from.centre(), to.centre());
		}
	}

	static AStarSearch.Result search(CellGrid grid, PathRule rule, Point from, Point to) {
		return new Search(grid).rule(rule).between(from, to);
	}

	static AStarSearch.Result search(CellGrid grid, PathRule rule, Point from, Point to, int budget) {
		return new Search(grid).rule(rule).budget(budget).between(from, to);
	}

	static AStarSearch.Result search(CellGrid grid, BlockView view, PathRule rule, Point from, Point to) {
		return new Search(grid).view(view).rule(rule).between(from, to);
	}

	/** Searches from an exact start position. */
	static AStarSearch.Result search(CellGrid grid, PathRule rule, double sx, double sy, double sz, Point to) {
		return new Search(grid).rule(rule).between(new Vector(sx, sy, sz), to.centre());
	}

	static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, Point from, Point to) {
		return new Search(grid).rule(rule).pace(pace).between(from, to);
	}

	static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, Point from, Point to, double weight) {
		return new Search(grid).rule(rule).pace(pace).weight(weight).between(from, to);
	}

	/**
	 * The cheapest path (weight 1) that walks off drops of up to {@code maxDrop}.
	 */
	static AStarSearch.Result search(CellGrid grid, PathRule rule, Pace pace, int maxDrop, Point from, Point to) {
		return new Search(grid).rule(rule).pace(pace).maxDrop(maxDrop).weight(1).between(from, to);
	}

	static AStarSearch.Result search(CellGrid grid, Pace pace, double stepHeight, Point from, Point to) {
		return new Search(grid).pace(pace).stepHeight(stepHeight).between(from, to);
	}

	static AStarSearch.Result search(CellGrid grid, double stepHeight, Point from, Point to) {
		return new Search(grid).stepHeight(stepHeight).between(from, to);
	}

	static List<Point> points(AStarSearch.Result result) {
		var points = new ArrayList<Point>();
		for (int i = 0; i < result.size(); i++) {
			points.add(new Point(result.xs()[i], result.ys()[i], result.zs()[i]));
		}
		return points;
	}

	static Point last(AStarSearch.Result result) {
		return points(result).getLast();
	}

	static void assertAdjacent(AStarSearch.Result result) {
		var points = points(result);
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			assertTrue(Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1 && (a.x != b.x || a.z != b.z)
					&& b.y - a.y <= 1 && a.y - b.y <= AStarSearch.MAX_DROP, "not adjacent: " + a + " -> " + b);
		}
	}

	/** Whether the path goes straight from one point to the other. */
	static boolean hops(AStarSearch.Result result, Point from, Point to) {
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
	static boolean hops(CellGrid grid, PathRule rule, Pace pace, Point from, Point to) {
		return hops(search(grid, rule, pace, from, to), from, to);
	}

	/**
	 * Asserts the path does not hop straight from one point to the other, yet
	 * reaches the goal some other way.
	 */
	static void assertDetour(CellGrid grid, PathRule rule, Point from, Point to, String message) {
		var result = search(grid, rule, from, to);
		assertFalse(hops(result, from, to), message);
		assertTrue(result.reached(), "no detour (" + message + "): " + points(result));
		assertAdjacent(result);
	}

	/** A 3-high pillar at (0,0): the diagonal drop (0,4,0) -> (1,1,1). */
	static Grid dropCorner() {
		return new Grid(2, 2).solid(0, 1, 0, 0, 3, 0);
	}

	static final Point DROP_FROM = new Point(0, 4, 0);

	static final Point DROP_TO = new Point(1, 1, 1);

	/** The indexes of the gap jumps of a path. */
	static List<Integer> gapJumps(AStarSearch.Result result) {
		var jumps = new ArrayList<Integer>();
		for (int i = 0; i < result.size(); i++) {
			if (result.moves()[i] == PathMove.GAP_JUMP) {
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
	static Grid gapCorridor(int gap) {
		return new Grid(0, 12).set(Cell.OPEN, 0, 0, 3, 0, 0, 2 + gap);
	}

	static final Point GAP_FROM = new Point(0, 1, 0);

	static final Point GAP_GOAL = new Point(0, 1, 12);

	static final Point TAKE_OFF = new Point(0, 1, 2);

	/**
	 * Asserts every move into or out of the cell at {@code p} is straight, and
	 * crosses none of {@code faces} of it.
	 */
	static void assertCrossedOnlyThrough(AStarSearch.Result result, Point p, int faces) {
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

	/** A fence post's footprint: 6/16 to 10/16 of the block, full height. */
	static final BlockModel.Footprint FENCE = new BlockModel.Footprint(6 / 16.0, 10 / 16.0, 6 / 16.0, 10 / 16.0);

	/**
	 * A north-south pane connected to the panes north and south: 2/16 wide, full
	 * depth.
	 */
	static final BlockModel.Footprint PANE_NS = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 0, 1);

	/**
	 * An east-west pane connected to the panes east and west: full width, 2/16
	 * deep.
	 */
	static final BlockModel.Footprint PANE_EW = new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0);

	/**
	 * An unconnected pane, or iron bars: a 2/16 square in the middle of the block.
	 */
	static final BlockModel.Footprint PANE_POST = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 7 / 16.0, 9 / 16.0);

	/** The walk cost of one block at a pace: its ground speed in the time model. */
	static double walk(Pace pace) {
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / ground(pace);
	}

	/**
	 * A pace's measured ground speed: walking, sprinting, or — Story 7.16's PF-2 —
	 * plain sprinting at {@link Pace#FASTEST} too, since a walked block costs the
	 * chain only where the route actually chain-jumps it (see
	 * {@link #chainWalk()}), and the search prices every other block of a FASTEST
	 * run at its sprint.
	 */
	static double ground(Pace pace) {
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
	static double chainWalk() {
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / AStarSearch.CHAIN_SPEED;
	}

	/**
	 * The cost of dropping {@code drop} blocks off an edge: the walked fall's
	 * ticks, 13, 15 and 17 for one, two and three ({@code ParkourReachIT}, both
	 * paces), and on a diagonal the extra half-block of box crossed at the pace's
	 * ground speed (Story 7.16's P2).
	 */
	static double dropCost(int drop, boolean diagonal, Pace pace) {
		return AStarSearch.DROP_TICKS[drop - 1] * AStarSearch.TICK
				+ (diagonal ? (AStarSearch.DIAGONAL_COST - 1) * walk(pace) : 0);
	}

	/**
	 * A wall 2 thick along z at x 4..5, {@code height} high, over a floor at y 0,
	 * with a ladder column against its west face at x 3 from y 1 to y
	 * {@code height}: its leaf faces the wall, the field west of it is open to x 0,
	 * and the wall top is standable one above the wall.
	 */
	static Grid ladderWall(int height) {
		return new Grid(5, 0).solid(4, 1, 0, 5, height, 0).ladder(3, 1, height, 0, BlockModel.EAST);
	}

	/** The field of the matrix's Up row: a 4-high scaffolding column at x 0. */
	static Grid scaffoldColumn() {
		return new Grid(5, 5).scaffold(0, 1, 4, 0);
	}

	/**
	 * What a parkour hop costs as the first move of a path: its 11-tick flight,
	 * flat, whatever the pace and however far the arc carries the body ({@code
	 * ParkourReachIT}: the gap, water, diagonal and neo rows are all 11 ticks
	 * walking or sprinting; Story 7.16's P2).
	 */
	static double parkourCost(Pace pace, double blocks) {
		return AStarSearch.HOP_TICKS * AStarSearch.TICK;
	}

	/**
	 * {@link #gapCorridor(int)} under a ceiling {@code above} levels above the
	 * take-off's feet cell, over that cell and the gap columns: Story 7.16's
	 * head-hitter. {@code shape} is a block leaving room under itself (a slab),
	 * null a full one. The landing column stays open above, so a step up there is
	 * still a place to stand.
	 */
	static Grid headHitter(int gap, int above, List<BoundingBox> shape) {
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

	/** The pace's waded block: the knee-deep speed, costed. */
	static double wade(Pace pace) {
		double speed = pace == Pace.WALK ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED;
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / speed;
	}

	/**
	 * A bank of {@code bank} courses at z 0..1 (x 0..2) beside a two-cell pool
	 * whose surface sits at y 1 over its own floor: a body stands on the bank's top
	 * at y {@code bank + 1}, and the pool's only way in is off that bank (Story
	 * 7.17's package S2b).
	 */
	static Grid dropPool(int bank) {
		return new Grid(0, 0, 0, 2, 4).solid(0, 1, 0, 2, bank, 1).set(Cell.LIQUID, 0, 1, 2, 2, 1, 3);
	}

	/**
	 * {@link #assertAdmissible(CellGrid, PathRule, Point, Point, List)} at every
	 * pace.
	 */
	static void assertAdmissible(CellGrid grid, PathRule rule, Point from, Point to) {
		assertAdmissible(grid, rule, from, to, List.of(Pace.values()));
	}

	/**
	 * Asserts the pace's heuristic of every point of a searched path, each point
	 * asked as its own start against its own subsearch (Story 7.16's PF-1: the
	 * octile heuristic at the pace's cheapest block must stay a lower bound on the
	 * way).
	 */
	static void assertAdmissible(CellGrid grid, PathRule rule, Point from, Point to, List<Pace> paces) {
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
	static double heuristic(Point from, Point to, Pace pace) {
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
}
