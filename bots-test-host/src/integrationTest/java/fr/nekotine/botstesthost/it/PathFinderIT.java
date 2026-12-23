package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathFinder;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.nekotine.core.navigation.astar.BlockModel;
import fr.nekotine.core.navigation.astar.SearchStats;
import fr.nekotine.core.navigation.astar.SwimReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.MossyCarpet;
import org.bukkit.block.data.type.Scaffolding;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.type.Wall;
import org.junit.jupiter.api.Test;

/**
 * Story 5.2: the A* pathfinder on a real stone structure built high above spawn
 * (walls, a 1-block step, a drop and a door), completing on the main thread,
 * isolated from edits by its snapshot, rejecting bad calls. Story 7.2: diagonal
 * steps up and drops on a diagonal staircase of isolated pillars. Story 7.4:
 * gap jumps across lanes with 1- to 4-block gaps, flat and one level up, none
 * under a low ceiling, and the pace choosing between a jump and a detour. Story
 * 7.12: gap jumps onto landings 1 to 3 levels down, and onto a gap reached by a
 * 90° turn. Story 7.8: thin blocks walked round, an open trapdoor crossed only
 * along its free faces, and a step walked within the step height. Story 7.9:
 * sneak-height gaps under top slabs and over bottom slabs, hinted
 * {@link PathMove#SNEAK}, and none under full blocks. Story 7.10: a start or a
 * goal on a ladder settles to the ladder's foot. Story 7.14: a ladder or vine
 * column against a wall is climbed up, every column point above its floored
 * foot hinted {@link PathMove#CLIMB}, and comes down the rungs until the fall
 * beats them (Story 7.15's decision); a ladder at the end of a 1-wide corridor
 * is reached; a column approached across its leaf is not entered;
 * {@link BlockModel#climbFaces} reads the press faces off the real blocks. The
 * Package D moves are taken on the real blocks too: a ladder hung a block over
 * the floor is entered by a jump from below and left by a drop off its rungs, a
 * column whose foot hangs over an open trapdoor on a shaft by a leap across the
 * corner (the shaft never a landing), and a wall laid with bottom slabs is left
 * from the rungs onto the slab, a climb exit. Story 7.18: fences and walls are
 * thin posts, passed beside on the open side, and still block where there is no
 * room to pass; on an open ledge a fence gate, open or shut, and a waterlogged
 * post still block. Story 7.15: a hanging scaffolding column is climbed up one
 * level at a time on the real blocks, entered and left like a floor, and
 * dropped off: a body standing inside one steps off its side, and a body
 * dropped beside one lands on its top, never inside it. Story 7.17: a pool is
 * swum through and waded across, its banks dropped into and climbed out of, a
 * body stood in the water floats up to its surface, the water plants float it
 * like water, lava and a rule's ban keep it out, and a plate's or a scaffolding
 * course is no bank to climb. Story 7.19: drops follow the world's
 * {@link GameRules#FALL_DAMAGE} rule.
 */
class PathFinderIT {

	/** Feet level on the platform. */
	private static final int FEET_Y = FLOOR_Y + 1;

	private record Point(int x, int y, int z) {
		static Point of(Location location) {
			return new Point(location.getBlockX(), location.getBlockY(), location.getBlockZ());
		}
	}

	/** A search and what was seen of it. */
	private record Search(CompletableFuture<PathResult> future, CompletableFuture<Boolean> completedOnMain) {
		PathResult result() throws Exception {
			return future.get(10, TimeUnit.SECONDS);
		}
	}

	private static PathFinder finder() {
		return new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
	}

	/**
	 * In one main-thread call: builds the platform plus {@code build}, finds a path
	 * between two feet positions relative to the centre column, then runs
	 * {@code after}.
	 */
	private static Search find(Structure structure, Consumer<Structure> build, int fx, int fy, int fz, int tx, int ty,
			int tz, PathRule rule, Consumer<Structure> after) throws Exception {
		return PaperServer.onMain(() -> {
			structure.platform();
			build.accept(structure);
			var future = finder().find(at(structure, fx, fy, fz), at(structure, tx, ty, tz), rule);
			var onMain = future.handle((path, error) -> Bukkit.isPrimaryThread());
			after.accept(structure);
			return new Search(future, onMain);
		});
	}

	private static Search find(Structure structure, Consumer<Structure> build, int fx, int fz, int tx, int tz,
			PathRule rule) throws Exception {
		return find(structure, build, fx, FEET_Y, fz, tx, FEET_Y, tz, rule, s -> {
		});
	}

	/** @return a location in the middle of the block, as a body would stand. */
	private static Location at(Structure structure, int dx, int y, int dz) {
		return new Location(structure.world, structure.cx + dx + 0.5, y, structure.cz + dz + 0.5);
	}

	private static Point point(Structure structure, int dx, int y, int dz) {
		return new Point(structure.cx + dx, y, structure.cz + dz);
	}

	private static List<Point> points(PathResult path) {
		return path.getPoints().stream().map(Point::of).toList();
	}

	private static void assertAdjacent(PathResult path) {
		var points = points(path);
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			assertTrue(Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1 && (a.x != b.x || a.z != b.z)
					&& b.y - a.y <= 1 && a.y - b.y <= 3, "not adjacent: " + a + " -> " + b);
		}
	}

	/**
	 * As {@link #assertAdjacent}, but a {@link PathMove#PARKOUR} stride may be
	 * non-adjacent (Story 7.16).
	 */
	private static void assertWalkedOrHopped(PathResult path) {
		var points = points(path);
		var moves = moves(path);
		for (int i = 1; i < points.size(); i++) {
			var a = points.get(i - 1);
			var b = points.get(i);
			assertTrue(
					moves.get(i) == PathMove.PARKOUR || Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1
							&& (a.x != b.x || a.z != b.z) && b.y - a.y <= 1 && a.y - b.y <= 3,
					"not walked or hopped: " + a + " -> " + b);
		}
	}

	/**
	 * A 3-high wall along dz = 0 across the platform, with gaps at the given dx.
	 */
	static Consumer<Structure> wallWithGaps(int... gaps) {
		return structure -> {
			int start = -10;
			for (int gap : gaps) {
				if (gap > start) {
					structure.fill(start, FEET_Y, 0, gap - 1, FEET_Y + 2, 0);
				}
				start = gap + 1;
			}
			if (start <= 10) {
				structure.fill(start, FEET_Y, 0, 10, FEET_Y + 2, 0);
			}
		};
	}

	@Test
	void walksAroundAWallAndCompletesOnTheMainThread() throws Exception {
		var structure = structure();
		try {
			var search = find(structure, wallWithGaps(10), 0, -5, 0, 5, PathRule.ANY);
			var path = search.result();
			assertTrue(search.completedOnMain().get(10, TimeUnit.SECONDS), "the future completed off the main thread");
			assertTrue(path.canReachFinalPoint(), "goal not reached: " + points(path));
			assertEquals(point(structure, 0, FEET_Y, -5), points(path).getFirst());
			assertEquals(point(structure, 0, FEET_Y, 5), Point.of(path.getFinalPoint()));
			assertTrue(points(path).contains(point(structure, 10, FEET_Y, 0)), "not through the gap: " + points(path));
			assertAdjacent(path);
			assertEquals(0, path.getNextPointIndex());
			assertEquals(points(path).getFirst(), Point.of(path.getNextPoint()));
			for (var location : path.getPoints()) {
				assertEquals(structure.world, location.getWorld());
				assertEquals(location.getBlockX(), location.getX(), "not a block position: " + location);
				assertEquals(location.getBlockY(), location.getY(), "not a block position: " + location);
				assertEquals(location.getBlockZ(), location.getZ(), "not a block position: " + location);
			}
			// Immutable: changing a returned point changes nothing.
			path.getPoints().getFirst().add(100, 100, 100);
			path.getFinalPoint().add(100, 100, 100);
			assertEquals(point(structure, 0, FEET_Y, -5), points(path).getFirst());
			assertEquals(point(structure, 0, FEET_Y, 5), Point.of(path.getFinalPoint()));
			assertThrows(UnsupportedOperationException.class, () -> path.getPoints().clear());
		} finally {
			clear(structure);
		}
	}

	/**
	 * A sealed 1-wide corridor along +Z: a step up at dz -5, another at -2, a
	 * 2-block drop at 1, a closed oak door at 4.
	 */
	static void course(Structure structure) {
		structure.fill(-1, FEET_Y, -10, -1, FEET_Y + 5, 10).fill(1, FEET_Y, -10, 1, FEET_Y + 5, 10)
				.fill(0, FEET_Y, -10, 0, FEET_Y + 5, -10).fill(0, FEET_Y, 10, 0, FEET_Y + 5, 10)
				.fill(0, FEET_Y, -5, 0, FEET_Y, 0).fill(0, FEET_Y + 1, -2, 0, FEET_Y + 1, 0);
		var lower = structure.world.getBlockAt(structure.cx, FEET_Y, structure.cz + 4);
		var upper = lower.getRelative(0, 1, 0);
		var door = (Door) Material.OAK_DOOR.createBlockData();
		door.setOpen(false);
		door.setHalf(Bisected.Half.BOTTOM);
		lower.setBlockData(door, false);
		door.setHalf(Bisected.Half.TOP);
		upper.setBlockData(door, false);
		structure.placed.add(lower);
		structure.placed.add(upper);
	}

	@Test
	void stepDropAndDoorAreReachedAndHinted() throws Exception {
		var structure = structure();
		try {
			var path = find(structure, PathFinderIT::course, 0, -9, 0, 8, PathRule.ANY).result();
			assertTrue(path.canReachFinalPoint(), "goal not reached: " + points(path));
			assertAdjacent(path);
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = points(path);
			assertEquals(PathMove.START, hinted.getMove(0));
			assertEquals(PathMove.STEP_UP, hinted.getMove(points.indexOf(point(structure, 0, FEET_Y + 1, -5))));
			assertEquals(PathMove.STEP_UP, hinted.getMove(points.indexOf(point(structure, 0, FEET_Y + 2, -2))));
			assertEquals(PathMove.DROP, hinted.getMove(points.indexOf(point(structure, 0, FEET_Y, 1))));
			assertEquals(PathMove.DOOR, hinted.getMove(points.indexOf(point(structure, 0, FEET_Y, 4))));
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			assertEquals(1, moves.stream().filter(m -> m == PathMove.DOOR).count(), "moves: " + moves);
			assertEquals(1, moves.stream().filter(m -> m == PathMove.DROP).count(), "moves: " + moves);
			assertEquals(2, moves.stream().filter(m -> m == PathMove.STEP_UP).count(), "moves: " + moves);
			assertThrows(IndexOutOfBoundsException.class, () -> hinted.getMove(points.size()));
		} finally {
			clear(structure);
		}
	}

	/**
	 * A diagonal staircase of isolated pillars, 1, 2 and 3 high, at (1,1), (2,2)
	 * and (3,3): from (0,0) to the platform at (5,5) over them, a path steps up
	 * diagonally three times and drops diagonally off the top to (4,4).
	 */
	static void diagonalCourse(Structure structure) {
		structure.fill(1, FEET_Y, 1, 1, FEET_Y, 1).fill(2, FEET_Y, 2, 2, FEET_Y + 1, 2).fill(3, FEET_Y, 3, 3,
				FEET_Y + 2, 3);
	}

	/**
	 * Makes the platform's own feet level cost 10 per position, so the cheapest
	 * path goes over the diagonal course rather than around it on the floor.
	 */
	static final PathRule OVER_THE_COURSE = new PathRule() {
		@Override
		public boolean allows(BlockView view, int x, int y, int z) {
			return true;
		}

		@Override
		public double cost(BlockView view, int x, int y, int z) {
			return y == FEET_Y ? 10 : 0;
		}
	};

	/** @return whether the path goes straight from one point to the other */
	private static boolean hops(PathResult path, Point from, Point to) {
		var points = points(path);
		for (int i = 1; i < points.size(); i++) {
			if (points.get(i - 1).equals(from) && points.get(i).equals(to)) {
				return true;
			}
		}
		return false;
	}

	@Test
	void theDiagonalCourseIsClimbedAndDroppedDiagonally() throws Exception {
		var structure = structure();
		try {
			var path = find(structure, PathFinderIT::diagonalCourse, 0, 0, 5, 5, OVER_THE_COURSE).result();
			assertTrue(path.canReachFinalPoint(), "goal not reached: " + points(path));
			assertAdjacent(path);
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var expected = List.of(point(structure, 0, FEET_Y, 0), point(structure, 1, FEET_Y + 1, 1),
					point(structure, 2, FEET_Y + 2, 2), point(structure, 3, FEET_Y + 3, 3),
					point(structure, 4, FEET_Y, 4), point(structure, 5, FEET_Y, 5));
			assertEquals(expected, points(path));
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < expected.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			assertEquals(List.of(PathMove.START, PathMove.STEP_UP, PathMove.STEP_UP, PathMove.STEP_UP, PathMove.DROP,
					PathMove.WALK), moves);
		} finally {
			clear(structure);
		}
	}

	@Test
	void theDiagonalCourseDoesNotCutABlockedCorner() throws Exception {
		var structure = structure();
		try {
			// A 2-high pillar at (2,1): a side of the (1,1) -> (2,2) diagonal.
			Consumer<Structure> blocked = s -> {
				diagonalCourse(s);
				s.fill(2, FEET_Y, 1, 2, FEET_Y + 1, 1);
			};
			var path = find(structure, blocked, 0, 0, 5, 5, OVER_THE_COURSE).result();
			assertTrue(path.canReachFinalPoint(), "goal not reached: " + points(path));
			assertAdjacent(path);
			assertTrue(points(path).contains(point(structure, 3, FEET_Y + 3, 3)),
					"the path does not go over the course: " + points(path));
			assertFalse(hops(path, point(structure, 1, FEET_Y + 1, 1), point(structure, 2, FEET_Y + 2, 2)),
					"the blocked corner is cut: " + points(path));
		} finally {
			clear(structure);
		}
	}

	@Test
	void ruleKeepsThePathOutOfARegionAndRunsOffThreadOnTheSnapshot() throws Exception {
		var structure = structure();
		var onMain = new AtomicBoolean();
		Queue<Object> views = new ConcurrentLinkedQueue<>();
		Queue<Material> floors = new ConcurrentLinkedQueue<>();
		try {
			int cx = structure.cx;
			int cz = structure.cz;
			PathRule rule = (view, x, y, z) -> {
				onMain.compareAndSet(false, Bukkit.isPrimaryThread());
				views.add(view);
				var floor = view.getBlockData(x, y - 1, z);
				if (floor != null) {
					floors.add(floor.getMaterial());
				}
				return !(x >= cx + 7 && x <= cx + 9 && z >= cz - 1 && z <= cz + 1);
			};
			var path = find(structure, wallWithGaps(-8, 8), 6, -5, 6, 5, rule).result();
			assertTrue(path.canReachFinalPoint(), "goal not reached: " + points(path));
			assertAdjacent(path);
			for (var point : points(path)) {
				assertFalse(point.x >= cx + 7 && point.x <= cx + 9 && point.z >= cz - 1 && point.z <= cz + 1,
						"point in the forbidden region: " + point);
			}
			assertTrue(points(path).contains(point(structure, -8, FEET_Y, 0)), "not through the far gap");
			assertFalse(onMain.get(), "the rule was called on the main thread");
			assertFalse(views.isEmpty(), "the rule was never called");
			for (var view : views) {
				assertFalse(view instanceof World, "the rule got a live world");
			}
			assertTrue(floors.contains(Material.STONE), "the rule's view does not show the platform");
		} finally {
			clear(structure);
		}
	}

	@Test
	void enclosedGoalGivesTheClosestReachedPoint() throws Exception {
		var structure = structure();
		try {
			Consumer<Structure> enclosure = s -> s.fill(-1, FEET_Y, 4, 1, FEET_Y + 2, 4)
					.fill(-1, FEET_Y, 6, 1, FEET_Y + 2, 6).fill(-1, FEET_Y, 5, -1, FEET_Y + 2, 5)
					.fill(1, FEET_Y, 5, 1, FEET_Y + 2, 5);
			var path = find(structure, enclosure, 0, -5, 0, 5, PathRule.ANY).result();
			assertFalse(path.canReachFinalPoint(), "an enclosed goal was reached");
			assertEquals(point(structure, 0, FEET_Y, 3), Point.of(path.getFinalPoint()));
			assertAdjacent(path);
		} finally {
			clear(structure);
		}
	}

	@Test
	void editsAfterFindAreNotSeen() throws Exception {
		var structure = structure();
		try {
			var search = find(structure, s -> {
			}, 0, FEET_Y, -5, 0, FEET_Y, 5, PathRule.ANY, s -> s.fill(-10, FEET_Y, 0, 10, FEET_Y + 2, 0));
			var path = search.result();
			assertTrue(path.canReachFinalPoint(), "the wall placed after find was seen");
			assertTrue(points(path).contains(point(structure, 0, FEET_Y, 0)), "not straight: " + points(path));
			assertTrue(PaperServer.onMain(
					() -> structure.world.getBlockAt(structure.cx, FEET_Y, structure.cz).getType() == Material.STONE),
					"the wall was not placed");
		} finally {
			clear(structure);
		}
	}

	@Test
	void badCallsAreRejected() throws Exception {
		var structure = structure();
		var from = at(structure, 0, FEET_Y, 0);
		var to = at(structure, 0, FEET_Y, 3);
		assertFalse(Bukkit.isPrimaryThread());
		var finder = PaperServer.onMain(PathFinderIT::finder);
		assertThrows(IllegalStateException.class, () -> finder.find(from, to, PathRule.ANY));
		PaperServer.onMain(() -> {
			assertThrows(IllegalArgumentException.class, () -> finder.find(null, to, PathRule.ANY));
			assertThrows(IllegalArgumentException.class, () -> finder.find(from, null, PathRule.ANY));
			assertThrows(IllegalArgumentException.class, () -> finder.find(from, to, null));
			assertThrows(IllegalArgumentException.class, () -> finder.find(from, to, PathRule.ANY, null));
			var noWorld = new Location(null, 0, FEET_Y, 0);
			assertThrows(IllegalArgumentException.class, () -> finder.find(noWorld, to, PathRule.ANY));
			var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(structure.world)).findFirst();
			assertTrue(other.isPresent(), "the test server has a single world: " + Bukkit.getWorlds());
			var elsewhere = new Location(other.get(), 0, 64, 0);
			assertThrows(IllegalArgumentException.class, () -> finder.find(from, elsewhere, PathRule.ANY));
			assertNotNull(finder.find(from, to, PathRule.ANY), "a good call failed");
			return null;
		});
	}

	/**
	 * The course {@link #crossesGap} builds: a 3-high wall along dz = 0 with its
	 * one gap at dx 0 filled by {@code feet} (and, for a door, its head block the
	 * upper half), under {@code floor} (stone if null). Returned as a builder so a
	 * caller can read the path across the gap, not only whether it crosses.
	 */
	private static Consumer<Structure> gapInWall(Supplier<BlockData> feet, Supplier<BlockData> head,
			Supplier<BlockData> floor) {
		return s -> {
			s.fill(-10, FEET_Y, 0, 10, FEET_Y + 2, 0);
			var feetBlock = s.world.getBlockAt(s.cx, FEET_Y, s.cz);
			feetBlock.setBlockData(feet.get(), false);
			var headBlock = feetBlock.getRelative(0, 1, 0);
			headBlock.setBlockData(head.get(), false);
			s.placed.add(headBlock);
			feetBlock.getRelative(0, -1, 0).setBlockData(floor.get(), false);
		};
	}

	/**
	 * Whether a path crosses a 3-high wall along dz = 0 through its one gap at dx
	 * 0, whose feet block is {@code feet} (and, for a door, its head block the
	 * upper half), under a stone ceiling at head + 1, over {@code floor} (stone if
	 * null).
	 */
	private static boolean crossesGap(Supplier<BlockData> feet, Supplier<BlockData> head, Supplier<BlockData> floor)
			throws Exception {
		var structure = structure();
		try {
			return find(structure, gapInWall(feet, head, floor), 0, -5, 0, 5, PathRule.ANY).result()
					.canReachFinalPoint();
		} finally {
			clear(structure);
		}
	}

	private static boolean crossesGap(Supplier<BlockData> feet) throws Exception {
		return crossesGap(feet, Material.AIR::createBlockData, Material.STONE::createBlockData);
	}

	/**
	 * Asserts the wall's one gap filled with water is crossed <em>by swimming</em>:
	 * the path reaches its goal, and the move over the gap's water is a hint of
	 * {@link PathMove#SWIM} (Story 7.17's package S2a, which turned the block from
	 * impassable to floatable).
	 */
	private static void swimsGap() throws Exception {
		var structure = structure();
		try {
			var path = find(structure, gapInWall(Material.WATER::createBlockData, Material.AIR::createBlockData,
					Material.STONE::createBlockData), 0, -5, 0, 5, PathRule.ANY).result();
			var where = "the water gap: " + points(path);
			assertTrue(path.canReachFinalPoint(), "not swum, " + where);
			var moves = moves(path);
			int gap = points(path).indexOf(point(structure, 0, FEET_Y, 0));
			assertTrue(gap > 0, "the path never reached the water, " + where);
			assertEquals(PathMove.SWIM, moves.get(gap), "crossed on another move, " + where);
		} finally {
			clear(structure);
		}
	}

	@Test
	void blocksAreClassifiedForAPlayerSizedBody() throws Exception {
		assertTrue(crossesGap(Material.AIR::createBlockData), "air is not passable");
		assertTrue(crossesGap(Material.WHITE_CARPET::createBlockData), "a carpet is not passable");
		assertTrue(crossesGap(() -> door(Bisected.Half.BOTTOM), () -> door(Bisected.Half.TOP),
				Material.STONE::createBlockData), "an oak door is not passable");
		assertFalse(crossesGap(Material.STONE::createBlockData), "stone is passable");
		assertFalse(crossesGap(Material.OAK_FENCE::createBlockData), "an oak fence is passable");
		assertFalse(crossesGap(Material.COBBLESTONE_WALL::createBlockData), "a cobblestone wall is passable");
		assertFalse(crossesGap(Material.OAK_FENCE_GATE::createBlockData), "an oak fence gate is passable");
		// Water is no place to stand, but the surface cell it makes is swum across.
		swimsGap();
		assertFalse(crossesGap(Material.WATER::createBlockData, Material.AIR::createBlockData,
				Material.AIR::createBlockData), "water over nothing is passable");
		assertFalse(crossesGap(() -> Material.OAK_SLAB.createBlockData(d -> ((Waterlogged) d).setWaterlogged(true))),
				"a waterlogged slab is passable");
		assertFalse(crossesGap(Material.FIRE::createBlockData), "fire is passable");
		assertFalse(crossesGap(Material.MAGMA_BLOCK::createBlockData), "magma is passable");
		// Edge cells along the gap: passable, but not waterlogged.
		assertTrue(crossesGap(() -> ladder(false)), "a ladder along the gap is not passable");
		assertFalse(crossesGap(() -> ladder(true)), "a waterlogged ladder is passable");
		assertFalse(crossesGap(() -> Material.OAK_TRAPDOOR.createBlockData(d -> {
			var trapdoor = (TrapDoor) d;
			trapdoor.setFacing(BlockFace.EAST);
			trapdoor.setOpen(true);
			trapdoor.setWaterlogged(true);
		})), "a waterlogged open trapdoor is passable");
		// Classified by material.
		assertFalse(crossesGap(Material.BAMBOO::createBlockData), "bamboo is passable");
		assertFalse(crossesGap(Material.MOVING_PISTON::createBlockData), "a moving piston is passable");
		assertTrue(crossesGap(Material.AIR::createBlockData, Material.AIR::createBlockData,
				Material.SCAFFOLDING::createBlockData), "a scaffolding floor is not a floor");
		// As floors: stone carries the body, magma does not.
		assertTrue(crossesGap(Material.AIR::createBlockData, Material.AIR::createBlockData,
				Material.STONE::createBlockData), "a stone floor is not a floor");
		assertFalse(crossesGap(Material.AIR::createBlockData, Material.AIR::createBlockData,
				Material.MAGMA_BLOCK::createBlockData), "a magma floor is a floor");
	}

	/** A ladder on the gap block's west face, so along the gap. */
	private static BlockData ladder(boolean waterlogged) {
		var ladder = (Ladder) Material.LADDER.createBlockData();
		ladder.setFacing(BlockFace.EAST);
		ladder.setWaterlogged(waterlogged);
		return ladder;
	}

	private static BlockData door(Bisected.Half half) {
		var door = (Door) Material.OAK_DOOR.createBlockData();
		door.setOpen(false);
		door.setHalf(half);
		return door;
	}

	@Test
	void aFailingRuleFailsTheFutureOnTheMainThread() throws Exception {
		var structure = structure();
		var boom = new IllegalStateException("rule bug");
		try {
			var search = find(structure, s -> {
			}, 0, -5, 0, 5, (view, x, y, z) -> {
				throw boom;
			});
			var error = assertThrows(ExecutionException.class, () -> search.future().get(10, TimeUnit.SECONDS));
			assertSame(boom, error.getCause());
			assertTrue(search.completedOnMain().get(10, TimeUnit.SECONDS), "the future failed off the main thread");
		} finally {
			clear(structure);
		}
	}

	@Test
	void unloadedChunksAreImpassableAndStayUnloaded() throws Exception {
		var structure = structure();
		int far = 4000;
		int chunkX = (structure.cx + far) >> 4;
		int chunkZ = structure.cz >> 4;
		try {
			assertFalse(PaperServer.onMain(() -> structure.world.isChunkLoaded(chunkX, chunkZ)),
					"the far chunk is already loaded");
			var path = find(structure, s -> {
			}, 0, 0, far, 0, PathRule.ANY).result();
			assertFalse(path.canReachFinalPoint(), "a goal in an unloaded chunk was reached");
			assertFalse(PaperServer.onMain(() -> structure.world.isChunkLoaded(chunkX, chunkZ)),
					"the search loaded the far chunk");
		} finally {
			clear(structure);
		}
	}

	// Story 7.4: gap jumps.

	/**
	 * A lane 3 blocks wide (dx -1 to 1) along +Z: floor from dz -10 to the take-off
	 * row at dz -1, a gap of {@code gap} blocks with no floor from dz 0, then the
	 * landing floor from dz {@code gap} to 10, one level up if {@code up} (a block
	 * at the feet level).
	 */
	static void gapLane(Structure structure, int gap, boolean up) {
		gapLane(structure, gap, up ? 1 : 0);
	}

	/**
	 * The {@link #gapLane(Structure, int, boolean) gap lane} with its landing floor
	 * {@code rise} levels above the take-off's (-3 to 1; below it if negative), and
	 * nothing under the gap.
	 */
	static void gapLane(Structure structure, int gap, int rise) {
		int landing = FLOOR_Y + rise;
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, -1).fill(-1, landing, gap, 1, landing, 10);
	}

	/**
	 * A gap reached by a turn: a 1-wide approach row at dz -1 from dx -8 to 0 along
	 * +X, a gap of {@code gap} blocks with no floor from dz 0 along +Z, then the
	 * landing floor dx -1 to 1 from dz {@code gap} to 10, one level up if
	 * {@code up}.
	 */
	static void turnLane(Structure structure, int gap, boolean up) {
		int landing = up ? FEET_Y : FLOOR_Y;
		structure.fill(-8, FLOOR_Y, -1, 0, FLOOR_Y, -1).fill(-1, landing, gap, 1, landing, 10);
	}

	/**
	 * The platform split by a 2-block trench (no floor) across it at dz 0 and 1,
	 * bridged at dx 6 to 8.
	 */
	static void trench(Structure structure) {
		structure.fill(-10, FLOOR_Y, -10, 10, FLOOR_Y, -1).fill(-10, FLOOR_Y, 2, 10, FLOOR_Y, 10).fill(6, FLOOR_Y, 0, 8,
				FLOOR_Y, 1);
	}

	/** Finds a path at a pace on {@code build} alone (no platform). */
	private static PathResult findAt(Structure structure, Consumer<Structure> build, int fx, int fz, int tx, int ty,
			int tz, Pace pace) throws Exception {
		return findAt(structure, build, fx, FEET_Y, fz, tx, ty, tz, PathRule.ANY, pace);
	}

	/**
	 * Finds a path at a pace and rule between two feet positions, on {@code build}
	 * alone (no platform).
	 */
	private static PathResult findAt(Structure structure, Consumer<Structure> build, int fx, int fy, int fz, int tx,
			int ty, int tz, PathRule rule, Pace pace) throws Exception {
		return PaperServer.onMain(() -> {
			build.accept(structure);
			return finder().find(at(structure, fx, fy, fz), at(structure, tx, ty, tz), rule, pace);
		}).get(10, TimeUnit.SECONDS);
	}

	private static List<PathMove> moves(PathResult path) {
		var hinted = assertInstanceOf(HintedPathResult.class, path);
		var moves = new ArrayList<PathMove>();
		for (int i = 0; i < path.getPoints().size(); i++) {
			moves.add(hinted.getMove(i));
		}
		return moves;
	}

	@Test
	void gapsAreJumpedAndHintedUpToTheirWidestAtTheFastestPace() throws Exception {
		for (int gap = 1; gap <= 4; gap++) {
			for (boolean up : new boolean[]{false, true}) {
				var structure = structure();
				try {
					int width = gap;
					int ly = up ? FEET_Y + 1 : FEET_Y;
					var path = findAt(structure, s -> gapLane(s, width, up), 0, -8, 0, ly, 8, Pace.FASTEST);
					var where = gap + "-block gap" + (up ? " up" : "") + ": " + points(path);
					if (gap <= (up ? 2 : 3)) {
						assertTrue(path.canReachFinalPoint(), "not jumped, " + where);
						// Story 7.16's P2 costs every flight its measured 11 ticks at any
						// length, so a narrow gap may be crossed on the diagonal that also
						// saves steps: the lane is hopped once, from a take-off before the
						// edge onto the floor past the gap.
						var moves = moves(path);
						var jumps = new ArrayList<Integer>();
						for (int i = 0; i < moves.size(); i++) {
							if (moves.get(i) == PathMove.GAP_JUMP || moves.get(i) == PathMove.PARKOUR) {
								jumps.add(i);
							}
						}
						assertEquals(1, jumps.size(), "not hopped once, " + where);
						int jump = jumps.get(0);
						var landing = points(path).get(jump);
						var takeOff = points(path).get(jump - 1);
						assertTrue(takeOff.z() <= structure.cz - 1, "not from before the edge, " + where);
						assertEquals(FEET_Y, takeOff.y(), where);
						assertTrue(landing.z() >= structure.cz + gap, "short of the gap, " + where);
						assertTrue(Math.abs(landing.x() - structure.cx) <= 1, "off the lane, " + where);
						assertEquals(ly, landing.y(), "landed off the level, " + where);
					} else {
						assertFalse(path.canReachFinalPoint(), "jumped, " + where);
						assertFalse(moves(path).contains(PathMove.GAP_JUMP), where);
					}
				} finally {
					clear(structure);
				}
			}
		}
	}

	// Story 7.12: lower landings and turns onto the take-off.

	/**
	 * Asserts the path reaches its goal with exactly one gap jump, from (x, FEET_Y,
	 * cz - 1) onto (x, ly, cz + gap).
	 *
	 * @return the index of the gap jump's landing point
	 */
	private static int assertOneGapJump(Structure structure, PathResult path, int gap, int ly, String where) {
		assertTrue(path.canReachFinalPoint(), "not jumped, " + where);
		var moves = moves(path);
		assertEquals(1, moves.stream().filter(m -> m == PathMove.GAP_JUMP).count(), where);
		int jump = moves.indexOf(PathMove.GAP_JUMP);
		var landing = points(path).get(jump);
		var takeOff = points(path).get(jump - 1);
		assertEquals(structure.cz - 1, takeOff.z(), "not from the edge, " + where);
		assertEquals(FEET_Y, takeOff.y(), where);
		assertEquals(new Point(takeOff.x(), ly, structure.cz + gap), landing, where);
		return jump;
	}

	@Test
	void gapsOntoALowerLandingAreJumpedAtTheFastestPace() throws Exception {
		for (int gap = 1; gap <= 3; gap++) {
			for (int drop = 1; drop <= 3; drop++) {
				var structure = structure();
				try {
					int width = gap;
					int rise = -drop;
					int ly = FEET_Y - drop;
					var path = findAt(structure, s -> gapLane(s, width, rise), 0, -8, 0, ly, 8, Pace.FASTEST);
					assertOneGapJump(structure, path, gap, ly, gap + "-block gap " + drop + " down: " + points(path));
				} finally {
					clear(structure);
				}
			}
		}
	}

	@Test
	void aOneBlockGapOntoALowerLandingIsJumpedAtWalkingPace() throws Exception {
		var structure = structure();
		try {
			int ly = FEET_Y - 1;
			var path = findAt(structure, s -> gapLane(s, 1, -1), 0, -8, 0, ly, 8, Pace.WALK);
			assertOneGapJump(structure, path, 1, ly, "1-block gap 1 down at walking pace: " + points(path));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aGapReachedByATurnIsJumpedFromTheTurn() throws Exception {
		for (boolean up : new boolean[]{false, true}) {
			int gap = up ? 2 : 3;
			var structure = structure();
			try {
				int ly = up ? FEET_Y + 1 : FEET_Y;
				var path = findAt(structure, s -> turnLane(s, gap, up), -8, -1, 0, ly, 8, Pace.FASTEST);
				var where = gap + "-block gap" + (up ? " up" : "") + " after a turn: " + points(path);
				int jump = assertOneGapJump(structure, path, gap, ly, where);
				var takeOff = points(path).get(jump - 1);
				var before = points(path).get(jump - 2);
				assertEquals(new Point(takeOff.x() - 1, FEET_Y, takeOff.z()), before, "not turned onto, " + where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void atWalkingPaceOnlyAOneBlockGapIsJumped() throws Exception {
		for (int gap = 1; gap <= 2; gap++) {
			var structure = structure();
			try {
				int width = gap;
				var path = findAt(structure, s -> gapLane(s, width, false), 0, -8, 0, FEET_Y, 8, Pace.WALK);
				assertEquals(gap == 1, path.canReachFinalPoint(), gap + "-block gap: " + points(path));
				assertEquals(gap == 1, moves(path).contains(PathMove.GAP_JUMP), gap + "-block gap: " + points(path));
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void noPathJumpsAGapUnderACeilingAtFeetPlusTwo() throws Exception {
		var structure = structure();
		try {
			Consumer<Structure> build = s -> {
				gapLane(s, 2, false);
				s.fill(-1, FEET_Y + 2, 0, 1, FEET_Y + 2, 1);
			};
			var path = findAt(structure, build, 0, -8, 0, FEET_Y, 8, Pace.FASTEST);
			assertFalse(path.canReachFinalPoint(), "the gap under the ceiling is jumped: " + points(path));
			assertFalse(moves(path).contains(PathMove.GAP_JUMP), "a gap jump under the ceiling: " + points(path));
		} finally {
			clear(structure);
		}
	}

	@Test
	void theFastestPaceJumpsATrenchTheWalkingPaceGoesRound() throws Exception {
		var structure = structure();
		try {
			var walking = findAt(structure, PathFinderIT::trench, 0, -5, 0, FEET_Y, 5, Pace.WALK);
			assertTrue(walking.canReachFinalPoint(), "no detour at walking pace: " + points(walking));
			assertWalkedOrHopped(walking);
			assertFalse(moves(walking).contains(PathMove.GAP_JUMP), "jumped at walking pace: " + points(walking));
			// Story 7.16's P2: a flight costs its 11 ticks whatever the pace, so the
			// walking body crosses the trench at the bridge's near corner on two
			// diagonal strides instead of walking the bridge's length: the detour
			// still ends on the bridge (x 6..8, dz 0..1), just hops onto its corner.
			assertTrue(moves(walking).contains(PathMove.PARKOUR), "the bridge end was walked: " + points(walking));
			assertTrue(
					points(walking).stream().anyMatch(
							p -> p.x() >= structure.cx + 6 && p.z() >= structure.cz && p.z() <= structure.cz + 1),
					"not over the bridge: " + points(walking));
			var fastest = findAt(structure, s -> {
			}, 0, -5, 0, FEET_Y, 5, Pace.FASTEST);
			assertTrue(fastest.canReachFinalPoint(), "goal not reached: " + points(fastest));
			assertEquals(List.of(point(structure, 0, FEET_Y, -1), point(structure, 0, FEET_Y, 2)),
					points(fastest).subList(4, 6), "not straight over the trench: " + points(fastest));
			assertEquals(PathMove.GAP_JUMP, moves(fastest).get(5));
		} finally {
			clear(structure);
		}
	}

	// Story 7.8: blocks read by their collision shape, and the body's step height.

	@Test
	void thePathGoesRoundThinBlocksAndThroughAnOpenTrapdoorOnlyAlongIt() throws Exception {
		var structure = structure();
		try {
			// A 3-wide corridor along z: end rods at dz -3, a chain at dz 0 in its middle
			// column, an open trapdoor facing east (its leaf on its west face) at dz 3 in
			// it, the corridor's only free column there.
			Consumer<Structure> corridor = s -> {
				s.fill(-2, FEET_Y, -6, -2, FEET_Y + 2, 6);
				s.fill(2, FEET_Y, -6, 2, FEET_Y + 2, 6);
				for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
					place(s, 0, y, -3, Material.END_ROD.createBlockData());
					place(s, 0, y, 0, Material.IRON_CHAIN.createBlockData());
				}
				var trapdoor = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
				trapdoor.setFacing(BlockFace.EAST);
				trapdoor.setOpen(true);
				place(s, 0, FEET_Y, 3, trapdoor);
				s.fill(-1, FEET_Y, 3, -1, FEET_Y + 2, 3);
				s.fill(1, FEET_Y, 3, 1, FEET_Y + 2, 3);
			};
			var path = find(structure, corridor, 0, -5, 0, 5, PathRule.ANY).result();
			assertTrue(path.canReachFinalPoint(), "no path: " + points(path));
			assertAdjacent(path);
			var points = points(path);
			// End rods are posts (Story 7.16) and so are chains now (Posts 2): the body
			// may walk past them in their cells, beside their columns, but never stands
			// on top of one.
			assertFalse(points.contains(point(structure, 0, FEET_Y + 2, 0)), "stood on the chain at dz 0");
			assertFalse(points.contains(point(structure, 0, FEET_Y + 2, -3)), "stood on the end rods at dz -3");
			// The open trapdoor: on the path, no diagonal into or out of it, never through
			// its west face.
			var trapdoor = point(structure, 0, FEET_Y, 3);
			assertTrue(points.contains(trapdoor), "not through the trapdoor: " + points);
			var west = point(structure, -1, FEET_Y, 3);
			for (int i = 1; i < points.size(); i++) {
				if (points.get(i).equals(trapdoor) || points.get(i - 1).equals(trapdoor)) {
					var a = points.get(i - 1);
					var b = points.get(i);
					assertTrue(a.x() == b.x() || a.z() == b.z(), "a diagonal at the trapdoor: " + points);
					assertFalse(a.equals(west) || b.equals(west), "through the trapdoor's west face: " + points);
				}
			}
		} finally {
			clear(structure);
		}
	}

	private static void place(Structure structure, int dx, int y, int dz, BlockData data) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setBlockData(data, false);
		structure.placed.add(block);
	}

	/**
	 * @return the data of a placed block, as the world holds it now
	 */
	private static BlockData placed(Structure structure, int dx, int y, int dz) {
		return structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz).getBlockData();
	}

	@Test
	void aStepWithinTheStepHeightCostsAWalk() throws Exception {
		var structure = structure();
		try {
			// A 1-wide corridor along z, one block up from dz 0.
			Consumer<Structure> step = s -> {
				s.fill(-1, FEET_Y, -6, -1, FEET_Y + 2, 6);
				s.fill(1, FEET_Y, -6, 1, FEET_Y + 2, 6);
				s.fill(0, FEET_Y, 0, 0, FEET_Y, 6);
			};
			var costs = new double[2];
			double[] heights = {AStarPathFinder.VANILLA_STEP_HEIGHT, 1.1};
			for (int i = 0; i < 2; i++) {
				double height = heights[i];
				var path = PaperServer.onMain(() -> {
					structure.platform();
					step.accept(structure);
					return finder().find(at(structure, 0, FEET_Y, -4), at(structure, 0, FEET_Y + 1, 4), PathRule.ANY,
							Pace.WALK, height);
				}).get(10, TimeUnit.SECONDS);
				assertTrue(path.canReachFinalPoint(), "no path at step height " + height);
				costs[i] = ((SearchStats) path).getCost();
			}
			// Story 7.16's P2 costs the jumped step its measured 8-tick climb (1.7264
			// walk units) against the walked step's one block.
			assertEquals(7 + 1.7264, costs[0], 1e-9, "the step is not jumped at the vanilla step height");
			assertEquals(8, costs[1], 1e-9, "the step is not walked at step height 1.1");
		} finally {
			clear(structure);
		}
	}

	// Story 7.9: sneak-height gaps.

	/**
	 * A 1-wide corridor along z from dz -6 to 6, closed at both ends (no way
	 * round), with {@code head} in the head blocks from dz -1 to 1. When
	 * {@code floor} is not null, it lies one level up from the platform, along the
	 * whole corridor, or, when {@code raised}, only from dz -1 to 1 with full
	 * blocks elsewhere; the heads are then one level up too.
	 */
	private static Consumer<Structure> sneakCorridor(BlockData head, BlockData floor, boolean raised) {
		return s -> {
			s.fill(-1, FEET_Y, -6, -1, FEET_Y + 2, 6);
			s.fill(1, FEET_Y, -6, 1, FEET_Y + 2, 6);
			s.fill(-1, FEET_Y, -7, 1, FEET_Y + 2, -7);
			s.fill(-1, FEET_Y, 7, 1, FEET_Y + 2, 7);
			for (int dz = -6; dz <= 6; dz++) {
				boolean gap = dz >= -1 && dz <= 1;
				if (floor == null) {
					if (gap) {
						place(s, 0, FEET_Y + 1, dz, head);
					}
				} else if (gap || !raised) {
					place(s, 0, FEET_Y, dz, floor);
					if (gap) {
						place(s, 0, FEET_Y + 2, dz, head);
					}
				} else {
					// A raised full floor on both sides of the gap.
					s.fill(0, FEET_Y, dz, 0, FEET_Y, dz);
				}
			}
		};
	}

	/**
	 * A path between the corridor's ends, its points relative to the centre column.
	 */
	private record SneakSearch(PathResult path, List<Point> points, List<PathMove> moves) {

		int indexOf(int dx, int y, int dz) {
			return points.indexOf(new Point(dx, y, dz));
		}
	}

	/**
	 * Builds the platform and {@code build} on a fresh structure, and finds a path
	 * from (0, FEET_Y, -5) to (0, ty, 5) at {@code pace}.
	 */
	private static SneakSearch sneakSearch(Consumer<Structure> build, int ty, Pace pace) throws Exception {
		var structure = structure();
		try {
			var path = findAt(structure, s -> {
				s.platform();
				build.accept(s);
			}, 0, -5, 0, ty, 5, pace);
			var points = points(path).stream().map(p -> new Point(p.x() - structure.cx, p.y(), p.z() - structure.cz))
					.toList();
			return new SneakSearch(path, points, moves(path));
		} finally {
			clear(structure);
		}
	}

	@Test
	void sneakHeightGapsArePathedWithSneakHints() throws Exception {
		// Top slabs over the platform: 1.5 blocks of room.
		var slabs = sneakSearch(sneakCorridor(Bukkit.createBlockData("minecraft:stone_slab[type=top]"), null, false),
				FEET_Y, Pace.FASTEST);
		assertTrue(slabs.path().canReachFinalPoint(), "no path under the top slabs: " + slabs.points());
		assertAdjacent(slabs.path());
		for (int dz = -1; dz <= 1; dz++) {
			int i = slabs.indexOf(0, FEET_Y, dz);
			assertTrue(i > 0, "not under the slab at dz " + dz + ": " + slabs.points());
			assertEquals(PathMove.SNEAK, slabs.moves().get(i), "dz " + dz + ": " + slabs.moves());
		}
		assertEquals(PathMove.WALK, slabs.moves().get(slabs.indexOf(0, FEET_Y, 2)), "out of the gap");
		assertEquals(3, slabs.moves().stream().filter(m -> m == PathMove.SNEAK).count(), "moves: " + slabs.moves());
		// A bottom-slab floor along the corridor, full blocks over it from dz -1 to 1:
		// 1.5 blocks too.
		var overSlabs = sneakSearch(
				sneakCorridor(Material.STONE.createBlockData(), Material.STONE_SLAB.createBlockData(), false),
				FEET_Y + 1, Pace.WALK);
		assertTrue(overSlabs.path().canReachFinalPoint(), "no path over the bottom slabs: " + overSlabs.points());
		for (int dz = -1; dz <= 1; dz++) {
			int i = overSlabs.indexOf(0, FEET_Y + 1, dz);
			assertTrue(i > 0, "not over the slab at dz " + dz + ": " + overSlabs.points());
			assertEquals(PathMove.SNEAK, overSlabs.moves().get(i));
		}
		int out = overSlabs.indexOf(0, FEET_Y + 1, 2);
		assertTrue(out > 0, "not out of the gap: " + overSlabs.points());
		assertEquals(PathMove.WALK, overSlabs.moves().get(out), "out of the gap");
		// Full floors outside the gap: a crouched body straddling a full floor and a
		// slab hits the full block over the slab, so no path.
		var raised = sneakSearch(
				sneakCorridor(Material.STONE.createBlockData(), Material.STONE_SLAB.createBlockData(), true),
				FEET_Y + 1, Pace.WALK);
		assertFalse(raised.path().canReachFinalPoint(), "a path from a full floor into a slab gap: " + raised.points());
		// Full blocks over the platform: no room.
		var full = sneakSearch(sneakCorridor(Material.STONE.createBlockData(), null, false), FEET_Y, Pace.FASTEST);
		assertFalse(full.path().canReachFinalPoint(), "a path under full blocks: " + full.points());
	}

	/**
	 * A climbable ladder column at {@code dx, dz} from {@code FEET_Y} to
	 * {@code height - 1} up.
	 */
	private static Consumer<Structure> ladderColumn(int dx, int dz, int height) {
		return structure -> {
			for (int i = 0; i < height; i++) {
				var block = structure.world.getBlockAt(structure.cx + dx, FEET_Y + i, structure.cz + dz);
				block.setBlockData(ladder(false), false);
				structure.placed.add(block);
			}
		};
	}

	@Test
	void aStartOnALadderIsSettledToItsFoot() throws Exception {
		var structure = structure();
		try {
			var search = find(structure, ladderColumn(0, -6, 6), 0, FEET_Y + 5, -6, 0, FEET_Y, 6, PathRule.ANY, s -> {
			});
			var path = search.result();
			assertTrue(path.canReachFinalPoint(), "a ladder start is not reached: " + points(path));
			assertEquals(point(structure, 0, FEET_Y, -6), points(path).getFirst(), "start not the ladder's foot");
		} finally {
			clear(structure);
		}
	}

	@Test
	void aGoalOnALadderIsSettledToItsFoot() throws Exception {
		var structure = structure();
		try {
			var search = find(structure, ladderColumn(0, 6, 6), 0, FEET_Y, -6, 0, FEET_Y + 5, 6, PathRule.ANY, s -> {
			});
			var path = search.result();
			assertTrue(path.canReachFinalPoint(), "a ladder goal is not reached: " + points(path));
			assertEquals(point(structure, 0, FEET_Y, 6), Point.of(path.getFinalPoint()), "goal not the ladder's foot");
		} finally {
			clear(structure);
		}
	}

	// Story 7.18: thin posts.

	@Test
	void aBodyWalksPastAThinWallPost() throws Exception {
		var structure = structure();
		try {
			// The Camion ledge: a 1-wide stone ledge, its wall north, a drop
			// south and no side route. A 2-high andesite wall [up, north=low]
			// stands on it: the body passes through the post cell, leaning south.
			var armed = (Wall) Bukkit.createBlockData(Material.ANDESITE_WALL);
			armed.setUp(true);
			armed.setHeight(BlockFace.NORTH, Wall.Height.LOW);
			var path = findAt(structure, s -> {
				s.fill(-6, FEET_Y - 1, -1, 6, FEET_Y - 1, 0);
				s.fill(-6, FEET_Y, -1, 6, FEET_Y + 2, -1);
				place(s, 0, FEET_Y, 0, armed);
				place(s, 0, FEET_Y + 1, 0, armed);
			}, -5, 0, 5, FEET_Y, 0, Pace.WALK);
			assertTrue(path.canReachFinalPoint(), "not reached past a wall post: " + points(path));
			assertTrue(points(path).contains(point(structure, 0, FEET_Y, 0)), "not through the post: " + points(path));
			assertFalse(points(path).contains(point(structure, 0, FEET_Y + 1, 0)),
					"stood on the post: " + points(path));
			assertAdjacent(path);
			assertEquals(10, ((SearchStats) path).getCost(), 1e-9, "post moves are not walks at the pace");
		} finally {
			clear(structure);
		}
	}

	/** A connected north-south glass pane: its north and south faces set. */
	private static BlockData pane(Material material) {
		return material.createBlockData(d -> {
			var panes = (MultipleFacing) d;
			panes.setFace(BlockFace.NORTH, true);
			panes.setFace(BlockFace.SOUTH, true);
		});
	}

	/**
	 * A 3-high stone wall at dx 1, from dz -4 to 3: the strip's east side, so the
	 * body can only pass the strip on its west side.
	 */
	private static void eastWall(Structure structure) {
		structure.fill(1, FEET_Y, -4, 1, FEET_Y + 2, 3);
	}

	@Test
	void aBodyWalksAlongAGlassPaneStrip() throws Exception {
		var structure = structure();
		try {
			// A 2-high strip of north-south panes at dx 0, dz -3 to 2, the body starting
			// in its first pane. Nothing leaves the strip sideways but to the west.
			Consumer<Structure> build = s -> {
				eastWall(s);
				for (int dz = -3; dz <= 2; dz++) {
					place(s, 0, FEET_Y, dz, pane(Material.WHITE_STAINED_GLASS_PANE));
					place(s, 0, FEET_Y + 1, dz, pane(Material.WHITE_STAINED_GLASS_PANE));
				}
			};
			var inside = find(structure, build, 0, -3, 0, 1, PathRule.ANY).result();
			assertTrue(inside.canReachFinalPoint(), "not reached along the pane strip: " + points(inside));
			assertAdjacent(inside);
			for (var p : points(inside)) {
				if (p.x() == structure.cx) {
					assertEquals(FEET_Y, p.y(), "on or in the panes: " + p);
				}
			}
			assertTrue(points(inside).contains(point(structure, 0, FEET_Y, 1)), "not through the panes");
			// Past the strip's end: the body walks out of its last pane to the south.
			var beyond = find(structure, build, 0, -3, 0, 3, PathRule.ANY).result();
			assertTrue(beyond.canReachFinalPoint(), "not reached past the strip: " + points(beyond));
			assertAdjacent(beyond);
			// On top of the strip, feet over its head pane: no floor there.
			var top = find(structure, build, 0, FEET_Y, -3, 0, FEET_Y + 2, 0, PathRule.ANY, s -> {
			}).result();
			assertFalse(top.canReachFinalPoint(), "stood on top of the panes: " + points(top));
			assertFalse(points(top).contains(point(structure, 0, FEET_Y + 2, 0)), "on top of the panes");
		} finally {
			clear(structure);
		}
	}

	@Test
	void aBodyWalksAlongBarsAndAVerticalEndRod() throws Exception {
		var structure = structure();
		try {
			// The same strip: iron bars at dz -3 and -2, a vertical end rod column at dz -1
			// and 0, glass panes at dz 1 and 2.
			Consumer<Structure> build = s -> {
				eastWall(s);
				var rod = Material.END_ROD.createBlockData(d -> ((Directional) d).setFacing(BlockFace.UP));
				for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
					place(s, 0, y, -3, pane(Material.IRON_BARS));
					place(s, 0, y, -2, pane(Material.IRON_BARS));
					place(s, 0, y, -1, rod);
					place(s, 0, y, 0, rod);
					place(s, 0, y, 1, pane(Material.WHITE_STAINED_GLASS_PANE));
					place(s, 0, y, 2, pane(Material.WHITE_STAINED_GLASS_PANE));
				}
			};
			var path = find(structure, build, 0, -3, 0, 2, PathRule.ANY).result();
			assertTrue(path.canReachFinalPoint(), "not reached past bars and a rod: " + points(path));
			assertAdjacent(path);
			for (var p : points(path)) {
				if (p.x() == structure.cx) {
					assertEquals(FEET_Y, p.y(), "on or in the posts: " + p);
				}
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aBodyWalksAlongCopperBarsChainsAndLightningRods() throws Exception {
		var structure = structure();
		try {
			// Posts 2: the same strip, copper bars at dz -3 and -2 (connected
			// north-south, like the panes), a vertical iron chain at dz -1, a chain
			// lying along z at dz 0, a lightning rod facing south at dz 1 and a
			// vertical waxed one at dz 2.
			Consumer<Structure> build = s -> {
				eastWall(s);
				var lying = Material.COPPER_CHAIN.createBlockData(d -> ((Orientable) d).setAxis(Axis.Z));
				var south = Material.LIGHTNING_ROD.createBlockData(d -> ((Directional) d).setFacing(BlockFace.SOUTH));
				for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
					place(s, 0, y, -3, pane(Material.COPPER_BARS));
					place(s, 0, y, -2, pane(Material.OXIDIZED_COPPER_BARS));
					place(s, 0, y, -1, Material.IRON_CHAIN.createBlockData());
					place(s, 0, y, 0, lying);
					place(s, 0, y, 1, south);
					place(s, 0, y, 2, Material.WAXED_LIGHTNING_ROD.createBlockData());
				}
			};
			var path = find(structure, build, 0, -3, 0, 2, PathRule.ANY).result();
			assertTrue(path.canReachFinalPoint(), "not reached past bars, chains and rods: " + points(path));
			assertAdjacent(path);
			assertTrue(points(path).contains(point(structure, 0, FEET_Y, 0)),
					"not through the chain lying along z: " + points(path));
			for (var p : points(path)) {
				if (p.x() == structure.cx) {
					assertEquals(FEET_Y, p.y(), "on or in the posts: " + p);
				}
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aWaterloggedPostOnALedgeStillBlocks() throws Exception {
		// The same ledge, where a dry post is passed: a waterlogged wall or
		// fence reads blocked, not a post, and stops the body short.
		for (var material : List.of(Material.ANDESITE_WALL, Material.OAK_FENCE)) {
			var structure = structure();
			try {
				var wet = material.createBlockData();
				((Waterlogged) wet).setWaterlogged(true);
				var path = findAt(structure, s -> {
					s.fill(-6, FEET_Y - 1, -1, 6, FEET_Y - 1, 0);
					s.fill(-6, FEET_Y, -1, 6, FEET_Y + 2, -1);
					place(s, 0, FEET_Y, 0, wet);
					place(s, 0, FEET_Y + 1, 0, wet);
				}, -5, 0, 5, FEET_Y, 0, Pace.WALK);
				assertFalse(path.canReachFinalPoint(),
						"passed the waterlogged " + material + " on the ledge: " + points(path));
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aWaterloggedBarChainOrRodStillBlocks() throws Exception {
		// The same ledge, its drop still open: Posts 2's families hold water (chains
		// and lightning rods like the bars), and waterlogged they block, not post.
		for (var material : List.of(Material.COPPER_BARS, Material.IRON_CHAIN, Material.LIGHTNING_ROD)) {
			var structure = structure();
			try {
				var wet = material.createBlockData(d -> ((Waterlogged) d).setWaterlogged(true));
				var path = findAt(structure, s -> {
					s.fill(-6, FEET_Y - 1, -1, 6, FEET_Y - 1, 0);
					s.fill(-6, FEET_Y, -1, 6, FEET_Y + 2, -1);
					place(s, 0, FEET_Y, 0, wet);
					place(s, 0, FEET_Y + 1, 0, wet);
				}, -5, 0, 5, FEET_Y, 0, Pace.WALK);
				assertFalse(path.canReachFinalPoint(),
						"passed the waterlogged " + material + " on the ledge: " + points(path));
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aFenceGateOnALedgeStillBlocks() throws Exception {
		// The same ledge, its stone wall north and its drop south open, so a post
		// there is passed: a fence gate is not, open or shut.
		for (boolean open : new boolean[]{false, true}) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> {
					s.fill(-6, FEET_Y - 1, -1, 6, FEET_Y - 1, 0);
					s.fill(-6, FEET_Y, -1, 6, FEET_Y + 2, -1);
					place(s, 0, FEET_Y, 0, fenceGate(open));
					place(s, 0, FEET_Y + 1, 0, fenceGate(open));
				}, -5, 0, 5, FEET_Y, 0, Pace.WALK);
				assertFalse(path.canReachFinalPoint(),
						"passed the " + (open ? "open" : "closed") + " gate on the ledge: " + points(path));
			} finally {
				clear(structure);
			}
		}
	}

	/** An oak fence gate, closed or open: the search never reads its shape. */
	private static BlockData fenceGate(boolean open) {
		return Material.OAK_FENCE_GATE.createBlockData(d -> ((Openable) d).setOpen(open));
	}

	@Test
	void aFenceInAOneWideCorridorStillBlocks() throws Exception {
		var structure = structure();
		try {
			Consumer<Structure> corridor = s -> {
				s.fill(-1, FEET_Y, -8, -1, FEET_Y + 2, 8);
				s.fill(1, FEET_Y, -8, 1, FEET_Y + 2, 8);
				s.fill(-1, FEET_Y, -7, 1, FEET_Y + 2, -7);
				s.fill(-1, FEET_Y, 7, 1, FEET_Y + 2, 7);
			};
			assertTrue(find(structure, corridor, 0, -4, 0, 4, PathRule.ANY).result().canReachFinalPoint(),
					"the bare corridor is not walked");
			var fenced = find(structure, s -> {
				corridor.accept(s);
				place(s, 0, FEET_Y, 0, Material.OAK_FENCE.createBlockData());
				place(s, 0, FEET_Y + 1, 0, Material.OAK_FENCE.createBlockData());
			}, 0, -4, 0, 4, PathRule.ANY).result();
			assertFalse(fenced.canReachFinalPoint(), "the fence in the corridor was passed: " + points(fenced));
		} finally {
			clear(structure);
		}
	}

	// Story 7.14: ladders and vines.

	/**
	 * A ladder whose front faces {@code front}, so nailed to the block behind it.
	 */
	private static BlockData ladderFacing(BlockFace front) {
		return Material.LADDER.createBlockData(d -> ((Ladder) d).setFacing(front));
	}

	/** A vine grown against the block at {@code wall} from its cell. */
	private static BlockData vineAgainst(BlockFace wall) {
		return Material.VINE.createBlockData(d -> ((MultipleFacing) d).setFace(wall, true));
	}

	/** A vine hanging from the block above its cell: no horizontal face. */
	private static BlockData hangingVine() {
		return Material.VINE.createBlockData(d -> ((MultipleFacing) d).setFace(BlockFace.UP, true));
	}

	/**
	 * A 4-high stone wall along dz 0 with a 4-cell column of {@code data} against
	 * it at (0, FEET_Y..+3, -1): the block behind the column is its wall, so a
	 * ladder faces north and a vine grows south. The platform lies 4 below the
	 * column's top, one past the search's highest drop, so a body comes down the
	 * last blocks of the way on foot.
	 */
	private static Consumer<Structure> wallColumn(BlockData data) {
		return structure -> {
			structure.fill(-3, FEET_Y, 0, 3, FEET_Y + 3, 0);
			for (int dy = 0; dy <= 3; dy++) {
				place(structure, 0, FEET_Y + dy, -1, data);
			}
		};
	}

	/**
	 * Up and down that column: walked to the floored foot, CLIMB on every column
	 * point above it and on the exit onto the wall top, entered from the top on the
	 * way down, both routes on exact points and moves. The way down leaves the
	 * column as soon as the fall beats the rungs (Story 7.15's decision), three
	 * blocks to the platform and the rest on foot.
	 */
	private static void assertClimbedColumn(Consumer<Structure> build, String where) throws Exception {
		var structure = structure();
		try {
			var up = find(structure, build, 0, FEET_Y, -5, 0, FEET_Y + 4, 0, PathRule.ANY, s -> {
			}).result();
			var ups = moves(up);
			assertTrue(up.canReachFinalPoint(), where + " up: not reached: " + points(up));
			assertEquals(List.of(point(structure, 0, FEET_Y, -5), point(structure, 0, FEET_Y, -4),
					point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -2), point(structure, 0, FEET_Y, -1),
					point(structure, 0, FEET_Y + 1, -1), point(structure, 0, FEET_Y + 2, -1),
					point(structure, 0, FEET_Y + 3, -1), point(structure, 0, FEET_Y + 4, 0)), points(up),
					where + " up: path");
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK,
					PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), ups, where + " up: moves");
			var down = find(structure, build, 0, FEET_Y + 4, 0, 0, FEET_Y, -5, PathRule.ANY, s -> {
			}).result();
			var downs = moves(down);
			assertTrue(down.canReachFinalPoint(), where + " down: not reached: " + points(down));
			assertEquals(
					List.of(point(structure, 0, FEET_Y + 4, 0), point(structure, 0, FEET_Y + 3, -1),
							point(structure, 0, FEET_Y, -2), point(structure, 0, FEET_Y, -3),
							point(structure, 0, FEET_Y, -4), point(structure, 0, FEET_Y, -5)),
					points(down), where + " down: path");
			assertEquals(
					List.of(PathMove.START, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK, PathMove.WALK),
					downs, where + " down: moves");
			assertFalse(ups.contains(PathMove.DROP), where + " up: a drop off the column: " + ups);
			assertFalse(downs.contains(PathMove.STEP_UP), where + " down: a rise was stepped: " + downs);
			// The fall leaves the column and never takes it down: the only point of it
			// below the rung the body stepped into is off the column, on the platform.
			for (var point : points(down)) {
				assertTrue(point.x() != structure.cx || point.z() != structure.cz - 1 || point.y() >= FEET_Y + 3,
						where + " down: the column was fallen down: " + points(down));
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aLadderAgainstAWallIsClimbedUpAndDown() throws Exception {
		assertClimbedColumn(wallColumn(ladderFacing(BlockFace.NORTH)), "ladder");
	}

	@Test
	void aVineAgainstAWallIsClimbedUpAndDown() throws Exception {
		assertClimbedColumn(wallColumn(vineAgainst(BlockFace.SOUTH)), "vine");
	}

	@Test
	void aLadderAtTheEndOfACorridorIsReached() throws Exception {
		var structure = structure();
		try {
			// The Story 7.8 entry: a ladder nailed to the wall closing a 1-wide
			// corridor, its leaf ahead of the body walking up to it.
			Consumer<Structure> corridor = s -> {
				s.fill(-1, FEET_Y, -6, -1, FEET_Y + 2, 4);
				s.fill(1, FEET_Y, -6, 1, FEET_Y + 2, 4);
				s.fill(-1, FEET_Y, 6, 1, FEET_Y + 2, 6);
				for (int dy = 0; dy <= 2; dy++) {
					place(s, 0, FEET_Y + dy, 5, ladderFacing(BlockFace.NORTH));
				}
			};
			var expected = new ArrayList<Point>();
			for (int dz = -5; dz <= 5; dz++) {
				expected.add(point(structure, 0, FEET_Y, dz));
			}
			var foot = find(structure, corridor, 0, FEET_Y, -5, 0, FEET_Y, 5, PathRule.ANY, s -> {
			}).result();
			assertTrue(foot.canReachFinalPoint(), "the ladder foot was not reached: " + points(foot));
			assertEquals(expected, points(foot), "corridor path");
			assertEquals(
					List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK,
							PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK),
					moves(foot), "not every step a walk: " + moves(foot));
			var top = find(structure, corridor, 0, FEET_Y, -5, 0, FEET_Y + 2, 5, PathRule.ANY, s -> {
			}).result();
			assertTrue(top.canReachFinalPoint(), "a goal up the ladder was not reached: " + points(top));
			assertEquals(expected, points(top), "the ladder goal did not settle to its foot");
		} finally {
			clear(structure);
		}
	}

	@Test
	void aColumnApproachedAcrossItsLeafIsNotUsed() throws Exception {
		var structure = structure();
		try {
			// A 1-block stone in a 1-wide corridor, its ladder nailed to the east face
			// the body walks up to: the planks hang over the only way in.
			Consumer<Structure> corridor = s -> {
				s.fill(-10, FEET_Y, -1, 10, FEET_Y + 2, -1);
				s.fill(-10, FEET_Y, 1, 10, FEET_Y + 2, 1);
				place(s, 0, FEET_Y, 0, Material.STONE.createBlockData());
				for (int dy = 0; dy <= 1; dy++) {
					place(s, 1, FEET_Y + dy, 0, ladderFacing(BlockFace.EAST));
				}
			};
			var blocked = find(structure, corridor, -3, FEET_Y, 0, 3, FEET_Y, 0, PathRule.ANY, s -> {
			}).result();
			assertFalse(blocked.canReachFinalPoint(), "walked through the ladder's planks: " + points(blocked));
			assertFalse(
					points(blocked).stream()
							.anyMatch(p -> p.x() == structure.cx + 1 && p.z() == structure.cz && p.y() <= FEET_Y + 1),
					"the column was entered: " + points(blocked));
			assertFalse(moves(blocked).contains(PathMove.CLIMB), "the column was climbed: " + moves(blocked));
			// The same column from the side its planks look away from is enterable: the
			// foot is walked into from there (the stone still seals the corridor).
			var around = find(structure, corridor, 3, FEET_Y, 0, -3, FEET_Y, 0, PathRule.ANY, s -> {
			}).result();
			assertFalse(around.canReachFinalPoint(), "walked over the stone and ladder: " + points(around));
			assertTrue(points(around).contains(new Point(structure.cx + 1, FEET_Y, structure.cz)),
					"the column was refused from its open side too: " + points(around));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aLadderOverTheFloorIsEnteredByAJumpFromBelow() throws Exception {
		var structure = structure();
		try {
			// The Camion's ladder: nailed to a wall with its lowest rung a block over the
			// floor, so the cell under it is stood in and the column is reached only by a
			// jump. Its top is the wall top, an ordinary exit.
			Consumer<Structure> column = s -> {
				s.fill(-3, FEET_Y, 0, 3, FEET_Y + 4, 0);
				for (int dy = 1; dy <= 4; dy++) {
					place(s, 0, FEET_Y + dy, -1, ladderFacing(BlockFace.NORTH));
				}
			};
			var up = find(structure, column, 0, FEET_Y, -5, 0, FEET_Y + 5, 0, PathRule.ANY, s -> {
			}).result();
			assertTrue(up.canReachFinalPoint(), "the wall above a hung ladder was not reached: " + points(up));
			assertEquals(
					List.of(point(structure, 0, FEET_Y, -5), point(structure, 0, FEET_Y, -4),
							point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -2),
							point(structure, 0, FEET_Y, -1), point(structure, 0, FEET_Y + 1, -1),
							point(structure, 0, FEET_Y + 2, -1), point(structure, 0, FEET_Y + 3, -1),
							point(structure, 0, FEET_Y + 4, -1), point(structure, 0, FEET_Y + 5, 0)),
					points(up), "jump-in path");
			assertEquals(
					List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
							PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB),
					moves(up), "the entry from below is not a climb: " + moves(up));
			assertFalse(moves(up).contains(PathMove.STEP_UP), "the column was stepped into: " + moves(up));
			assertFalse(moves(up).contains(PathMove.DROP), "a drop took the column: " + moves(up));
			// Back down: the platform lies 4 below the column's top, past the search's
			// highest drop, so the body slides two rungs and takes the fall that beats the
			// rest of them (Story 7.15's decision). Sliding off the last rung onto the
			// floor
			// under it is still the column's end when no fall is open, as the unit suite
			// pins; here the rungs are never fallen down.
			var down = find(structure, column, 0, FEET_Y + 5, 0, 0, FEET_Y, -5, PathRule.ANY, s -> {
			}).result();
			assertTrue(down.canReachFinalPoint(), "the floor under a hung ladder was not reached: " + points(down));
			assertEquals(List.of(point(structure, 0, FEET_Y + 5, 0), point(structure, 0, FEET_Y + 4, -1),
					point(structure, 0, FEET_Y + 3, -1), point(structure, 0, FEET_Y, -2),
					point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -4), point(structure, 0, FEET_Y, -5)),
					points(down), "drop-off path");
			assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.DROP, PathMove.WALK,
					PathMove.WALK, PathMove.WALK), moves(down), "the column was not left by a drop: " + moves(down));
			for (var point : points(down)) {
				assertTrue(point.x() != structure.cx || point.z() != structure.cz - 1 || point.y() >= FEET_Y + 3,
						"the column was fallen down: " + points(down));
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aColumnOverAShaftIsEnteredByADiagonalJump() throws Exception {
		var structure = structure();
		try {
			// The Hangar's second ladder: the top of the first wall is a floor one corner
			// from the column's foot, and the cell under that foot is an open trapdoor on
			// a shaft too deep to drop. Nothing beside the column is standable, so the
			// only way into it is the leap across the corner.
			Consumer<Structure> column = s -> {
				s.fill(0, FEET_Y, 0, 3, FEET_Y + 3, 0);
				s.fill(-2, FEET_Y + 4, 1, -2, FEET_Y + 5, 1);
				place(s, -1, FEET_Y + 4, 1, ladderFacing(BlockFace.EAST));
				place(s, -1, FEET_Y + 5, 1, ladderFacing(BlockFace.EAST));
				place(s, -1, FEET_Y + 3, 1,
						Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=east,half=top,open=true]"));
			};
			var over = find(structure, column, 0, FEET_Y + 4, 0, -2, FEET_Y + 6, 1, PathRule.ANY, s -> {
			}).result();
			assertTrue(over.canReachFinalPoint(), "the ladder over the shaft was not reached: " + points(over));
			assertEquals(
					List.of(point(structure, 0, FEET_Y + 4, 0), point(structure, -1, FEET_Y + 4, 1),
							point(structure, -1, FEET_Y + 5, 1), point(structure, -2, FEET_Y + 6, 1)),
					points(over), "diagonal jump-in path");
			assertEquals(List.of(PathMove.START, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), moves(over),
					"the corner was not leapt: " + moves(over));
			assertFalse(moves(over).contains(PathMove.DROP), "the trapdoor shaft was a landing: " + moves(over));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aLadderTopOntoASlabFloorIsExitClimbed() throws Exception {
		var structure = structure();
		try {
			// The Camion's roof: a wall laid with bottom slabs along its top, its ladder
			// against it. No cell beside the column's top is standable (the slabs fill it),
			// so the exit is the slab itself, half a block above the last rung's top.
			var slab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
			Consumer<Structure> column = s -> {
				s.fill(-3, FEET_Y, 0, 3, FEET_Y + 3, 0);
				for (int dx = -3; dx <= 3; dx++) {
					place(s, dx, FEET_Y + 4, 0, slab);
				}
				for (int dy = 0; dy <= 3; dy++) {
					place(s, 0, FEET_Y + dy, -1, ladderFacing(BlockFace.NORTH));
				}
			};
			var up = find(structure, column, 0, FEET_Y, -5, 0, FEET_Y + 5, 0, PathRule.ANY, s -> {
			}).result();
			assertTrue(up.canReachFinalPoint(), "the slab roof over a ladder was not reached: " + points(up));
			assertEquals(List.of(point(structure, 0, FEET_Y, -5), point(structure, 0, FEET_Y, -4),
					point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -2), point(structure, 0, FEET_Y, -1),
					point(structure, 0, FEET_Y + 1, -1), point(structure, 0, FEET_Y + 2, -1),
					point(structure, 0, FEET_Y + 3, -1), point(structure, 0, FEET_Y + 5, 0)), points(up),
					"raised top exit path");
			assertEquals(
					List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.CLIMB,
							PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB),
					moves(up), "the exit onto the slabs is not a climb: " + moves(up));
			assertFalse(moves(up).contains(PathMove.STEP_UP), "a column was left by a step up: " + moves(up));
		} finally {
			clear(structure);
		}
	}

	@Test
	void climbFacesAreReadOffLaddersAndVines() throws Exception {
		var structure = structure();
		try {
			var faces = PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(1, FEET_Y, 0, 1, FEET_Y + 3, 0);
				// A ladder on the stone's west side and a vine on its east side, both
				// nailed to it; a vine with a hanging strand only, which no input presses
				// into, and scaffolding, which offers no face to press into at all.
				place(structure, 0, FEET_Y, 0, ladderFacing(BlockFace.WEST));
				place(structure, 2, FEET_Y, 0, vineAgainst(BlockFace.WEST));
				place(structure, 0, FEET_Y + 1, 0, ladderFacing(BlockFace.WEST));
				place(structure, 2, FEET_Y + 1, 0, hangingVine());
				place(structure, 0, FEET_Y + 2, 0, Material.SCAFFOLDING.createBlockData());
				place(structure, 2, FEET_Y + 2, 0, Material.STONE.createBlockData());
				// Read back what the world holds: the faces a climb needs are the ones a
				// placed block really carries, not the ones a fresh BlockData was set to
				// and the world dropped.
				var world = structure.world;
				return new int[]{BlockModel.climbFaces(placed(structure, 0, FEET_Y, 0), world),
						BlockModel.climbFaces(placed(structure, 2, FEET_Y, 0), world),
						BlockModel.climbFaces(placed(structure, 0, FEET_Y + 1, 0), world),
						BlockModel.climbFaces(placed(structure, 2, FEET_Y + 1, 0), world),
						BlockModel.climbFaces(placed(structure, 0, FEET_Y + 2, 0), world),
						BlockModel.climbFaces(placed(structure, 2, FEET_Y + 2, 0), world),
						BlockModel.climbFaces(null, world)};
			});
			assertEquals(BlockModel.EAST, faces[0], "a ladder facing west is nailed to its east side");
			assertEquals(BlockModel.EAST, faces[2], "a second rung is nailed the same way");
			assertEquals(BlockModel.WEST, faces[1], "a vine against the west");
			assertEquals(0, faces[3], "a hanging vine presses into nothing");
			assertEquals(0, faces[4], "scaffolding is not climbed");
			assertEquals(0, faces[5], "stone is not climbed");
			assertEquals(0, faces[6], "no block is not climbed");
		} finally {
			clear(structure);
		}
	}

	// Story 7.15: scaffolding.

	/**
	 * A hanging scaffolding column (the Vi6 map's shape): {@code height} blocks of
	 * {@code bottom=false} scaffolding from {@code FEET_Y} up at {@code dx, dz},
	 * the platform floor under its foot making it standable. A body walks into the
	 * foot, climbs each level, and stands over the top, as it does nowhere else.
	 */
	private static Consumer<Structure> scaffoldColumn(int dx, int dz, int height) {
		var hanging = Material.SCAFFOLDING.createBlockData(d -> ((Scaffolding) d).setBottom(false));
		return structure -> {
			for (int i = 0; i < height; i++) {
				place(structure, dx, FEET_Y + i, dz, hanging);
			}
		};
	}

	@Test
	void aScaffoldingColumnIsClimbedUpAndDown() throws Exception {
		var structure = structure();
		try {
			var column = scaffoldColumn(0, -1, 4);
			var up = find(structure, column, 0, FEET_Y, -5, 0, FEET_Y + 4, -1, PathRule.ANY, s -> {
			}).result();
			var ups = moves(up);
			assertTrue(up.canReachFinalPoint(), "the scaffolding top was not reached: " + points(up));
			assertEquals(List.of(point(structure, 0, FEET_Y, -5), point(structure, 0, FEET_Y, -4),
					point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -2), point(structure, 0, FEET_Y, -1),
					point(structure, 0, FEET_Y + 1, -1), point(structure, 0, FEET_Y + 2, -1),
					point(structure, 0, FEET_Y + 3, -1), point(structure, 0, FEET_Y + 4, -1)), points(up), "up: path");
			assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.WALK, PathMove.WALK, PathMove.WALK,
					PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB, PathMove.CLIMB), ups, "up: moves");
			var down = find(structure, column, 0, FEET_Y + 4, -1, 0, FEET_Y, -5, PathRule.ANY, s -> {
			}).result();
			var downs = moves(down);
			assertTrue(down.canReachFinalPoint(), "the scaffolding foot was not reached: " + points(down));
			// Story 7.15's decision: the cell over the top is 4 above the platform, one
			// past the highest fall, so the body sinks one level and walks off the column
			// into the drop that three more climbs never match.
			assertEquals(
					List.of(point(structure, 0, FEET_Y + 4, -1), point(structure, 0, FEET_Y + 3, -1),
							point(structure, 0, FEET_Y, -2), point(structure, 0, FEET_Y, -3),
							point(structure, 0, FEET_Y, -4), point(structure, 0, FEET_Y, -5)),
					points(down), "down: path");
			assertEquals(
					List.of(PathMove.START, PathMove.CLIMB, PathMove.DROP, PathMove.WALK, PathMove.WALK, PathMove.WALK),
					downs, "down: moves");
			assertFalse(ups.contains(PathMove.DROP), "a drop off the scaffolding column going up: " + ups);
			assertFalse(ups.contains(PathMove.STEP_UP) || downs.contains(PathMove.STEP_UP),
					"a scaffolding rise was stepped: " + ups + " " + downs);
			// The fall leaves the column sideways and never down it: no cell of the column
			// holds a body below the one it stepped off.
			for (var point : points(down)) {
				assertTrue(point.x() != structure.cx || point.z() != structure.cz - 1 || point.y() >= FEET_Y + 3,
						"the column was fallen down: " + points(down));
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aStartInsideAScaffoldingColumnHoldsAndDropsOut() throws Exception {
		// The Start inside row: a body in the column's 3rd cell stands there (the
		// scaffolding below is a floor, and unlike a vine it slides by no input), and
		// Story 7.15's decision has it step off the side: the fall to the platform is
		// the
		// cheapest way out, and the column itself is never fallen down.
		var structure = structure();
		try {
			var path = find(structure, scaffoldColumn(0, -1, 4), 0, FEET_Y + 2, -1, 0, FEET_Y, -5, PathRule.ANY, s -> {
			}).result();
			assertTrue(path.canReachFinalPoint(), "a body inside the column was stuck: " + points(path));
			assertEquals(List.of(point(structure, 0, FEET_Y + 2, -1), point(structure, 0, FEET_Y, -2),
					point(structure, 0, FEET_Y, -3), point(structure, 0, FEET_Y, -4), point(structure, 0, FEET_Y, -5)),
					points(path), "the way out from inside");
			var m = moves(path);
			assertEquals(List.of(PathMove.START, PathMove.DROP, PathMove.WALK, PathMove.WALK, PathMove.WALK), m,
					"the body left the column another way: " + m);
		} finally {
			clear(structure);
		}
	}

	@Test
	void aScaffoldingColumnIsEnteredFromALedgeLikeAFloor() throws Exception {
		// The Mid side entry/exit row: a 1-wide ledge at the column's 3rd level. The
		// body walks along it and into the column at that level as a floor (WALK), then
		// climbs the rest.
		var structure = structure();
		try {
			var build = scaffoldColumn(0, -1, 4).andThen(s -> s.fill(0, FEET_Y + 1, -5, 0, FEET_Y + 1, -2));
			var path = find(structure, build, 0, FEET_Y + 2, -5, 0, FEET_Y + 4, -1, PathRule.ANY, s -> {
			}).result();
			assertTrue(path.canReachFinalPoint(), "the column was not entered from a ledge: " + points(path));
			var ps = points(path);
			var m = moves(path);
			var side = ps.indexOf(point(structure, 0, FEET_Y + 2, -1));
			assertTrue(side > 0, "the column's ledge cell was not entered: " + ps);
			assertEquals(PathMove.WALK, m.get(side), "the ledge was not walked into the column: " + m);
			assertFalse(m.contains(PathMove.DROP), "the ledge entry fell: " + m);
			assertTrue(m.subList(side, m.size()).contains(PathMove.CLIMB),
					"the rest of the column was not climbed: " + m);
		} finally {
			clear(structure);
		}
	}

	@Test
	void aBodyDroppedBesideAScaffoldingColumnLandsOnItsTop() throws Exception {
		// The Drop onto top row: a body high on a pillar, a 4-high column beside it,
		// the goal the column's top. It cannot dive past the top to the platform (too
		// far to fall), so it drops onto the top cell and stands on the scaffolding
		// below, never inside a lower column cell.
		var structure = structure();
		try {
			var build = scaffoldColumn(0, -1, 4).andThen(s -> s.fill(0, FEET_Y, -2, 0, FEET_Y + 5, -2));
			var path = find(structure, build, 0, FEET_Y + 6, -2, 0, FEET_Y + 4, -1, PathRule.ANY, s -> {
			}).result();
			assertTrue(path.canReachFinalPoint(), "the column top was not landed on: " + points(path));
			var top = point(structure, 0, FEET_Y + 4, -1);
			assertEquals(top, points(path).getLast(), "the body did not end on the column top: " + points(path));
			assertTrue(moves(path).contains(PathMove.DROP), "the top was not dropped onto: " + moves(path));
			assertFalse(points(path).contains(point(structure, 0, FEET_Y + 3, -1)),
					"the body dropped through the column: " + points(path));
		} finally {
			clear(structure);
		}
	}

	// Story 7.16 (A4): one real-block structure per parkour kind, searched at WALK
	// and FASTEST. A leap off a rung is the exception to the floor's own reach: the
	// hang carries it (Story 7.16's CLM), so it clears a level gap of 1 block at
	// either pace and a gap of 2 only onto a landing two down, at a sprint.

	/**
	 * A stone field at the floor with the diagonal gap cut out of its middle
	 * corner.
	 */
	static void diagonalGap(Structure s) {
		s.fill(-4, FLOOR_Y, -4, 4, FLOOR_Y, 4);
		for (int[] c : new int[][]{{1, 0}, {2, 0}, {0, 1}, {1, 1}, {2, 1}, {0, 2}, {1, 2}}) {
			place(s, c[0], FLOOR_Y, c[1], Material.AIR.createBlockData());
		}
	}

	/** The diagonal gap with a 2-high stone brick pillar in the take-off's row. */
	static void neo(Structure s) {
		s.fill(-4, FLOOR_Y, -4, 4, FLOOR_Y, 4);
		for (int[] c : new int[][]{{2, 0}, {0, 1}, {1, 1}}) {
			place(s, c[0], FLOOR_Y, c[1], Material.AIR.createBlockData());
		}
		place(s, 1, FEET_Y, 0, Material.STONE_BRICKS.createBlockData());
		place(s, 1, FEET_Y + 1, 0, Material.STONE_BRICKS.createBlockData());
	}

	/**
	 * The wall column's ladder, with a floor either side of a trench {@code gap}
	 * wide and nothing under the trench. The far bank stands {@code drop} levels
	 * below the near one: {@code drop} 0 keeps both level, as the trench always
	 * was, and 2 stands it the two blocks a leap off a rung falls to buy back the
	 * column the hang's own carry lacks.
	 */
	static void climbTrench(Structure s, int gap, int drop) {
		wallColumn(ladderFacing(BlockFace.NORTH)).accept(s);
		s.fill(-5, FLOOR_Y, -1, 5, FLOOR_Y, 0);
		s.fill(-5, FLOOR_Y - drop, -6, 5, FLOOR_Y - drop, -2 - gap);
	}

	/** A 1-wide lane of {@code gap} blocks under a full block 2 above the feet. */
	static void lowCeiling(Structure s, int gap) {
		gapLane(s, gap, false);
		s.fill(-1, FEET_Y + 2, -10, 1, FEET_Y + 2, 10);
	}

	/**
	 * The Secretariat window: bottom slabs to the take-off, a 1-block gap, a full
	 * block ledge 0.5 higher two cells on, and a full block at feet + 2 over the
	 * take-off and the gap.
	 */
	static void secretariat(Structure s) {
		s.fill(-1, FLOOR_Y, 1, 1, FLOOR_Y, 10);
		s.fill(-1, FEET_Y + 2, -10, 1, FEET_Y + 2, 0);
		var slab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
		for (int dz = -10; dz <= -1; dz++) {
			for (int dx = -1; dx <= 1; dx++) {
				place(s, dx, FLOOR_Y, dz, slab);
			}
		}
	}

	/** Open trapdoor leaves along the middle of a lower floor, one block up. */
	static void leafRow(Structure s) {
		s.fill(-3, FLOOR_Y - 1, -8, 3, FLOOR_Y - 1, 8);
		for (int dz = -4; dz <= 4; dz++) {
			place(s, 0, FLOOR_Y, dz, openTrapdoor());
		}
	}

	/** A gap lane whose gap columns hold water at the floor's level. */
	static void waterGap(Structure s, int gap) {
		gapLane(s, gap, false);
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = 0; dz < gap; dz++) {
				place(s, dx, FLOOR_Y, dz, Material.WATER.createBlockData());
			}
		}
	}

	private static BlockData openTrapdoor() {
		var trapdoor = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
		trapdoor.setFacing(BlockFace.EAST);
		trapdoor.setOpen(true);
		return trapdoor;
	}

	/**
	 * @return the index of the one jump on the path (GAP_JUMP or PARKOUR), -1 if
	 *         none
	 */
	private static int oneJump(List<PathMove> moves, String where) {
		assertEquals(1, moves.stream().filter(m -> m == PathMove.GAP_JUMP || m == PathMove.PARKOUR).count(), where);
		for (int i = 0; i < moves.size(); i++) {
			if (moves.get(i) == PathMove.GAP_JUMP || moves.get(i) == PathMove.PARKOUR) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Finds a path from a bottom slab's top (feet at FLOOR_Y + 0.5) eight cells up
	 * the lane.
	 */
	private static PathResult findFromSlab(Structure structure, Consumer<Structure> build, int tx, int ty, int tz,
			Pace pace) throws Exception {
		return PaperServer.onMain(() -> {
			build.accept(structure);
			var from = new Location(structure.world, structure.cx + 0.5, FLOOR_Y + 0.5, structure.cz - 8 + 0.5);
			return finder().find(from, at(structure, tx, ty, tz), PathRule.ANY, pace);
		}).get(10, TimeUnit.SECONDS);
	}

	@Test
	void aDiagonalGapIsHoppedAtSprintPaceAndWalkedRoundAtWalkingPace() throws Exception {
		var structure = structure();
		try {
			var sprint = findAt(structure, PathFinderIT::diagonalGap, 0, 0, 2, FEET_Y, 2, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "not reached: " + points(sprint));
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), moves(sprint), "not hopped: " + points(sprint));
			assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 2, FEET_Y, 2)), points(sprint));

			var walk = findAt(structure, PathFinderIT::diagonalGap, 0, 0, 2, FEET_Y, 2, Pace.WALK);
			assertTrue(walk.canReachFinalPoint(), "not walked round: " + points(walk));
			var walked = moves(walk);
			var landings = points(walk);
			for (int i = 0; i < walked.size(); i++) {
				assertFalse(walked.get(i) == PathMove.PARKOUR && landings.get(i).equals(point(structure, 2, FEET_Y, 2)),
						"hopped onto the corner at walking pace: " + landings);
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aNeoSwingsRoundAStoneBrickPillarAtSprintPaceOnly() throws Exception {
		var structure = structure();
		try {
			var sprint = findAt(structure, PathFinderIT::neo, 0, 0, 2, FEET_Y, 1, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "not reached: " + points(sprint));
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), moves(sprint), "no neo: " + points(sprint));
			assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 2, FEET_Y, 1)), points(sprint));

			var walk = findAt(structure, PathFinderIT::neo, 0, 0, 2, FEET_Y, 1, Pace.WALK);
			assertTrue(walk.canReachFinalPoint(), "not walked round: " + points(walk));
			assertFalse(moves(walk).contains(PathMove.PARKOUR), "swung at walking pace: " + points(walk));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aClimbJumpLeavesALadderForALevelGapOfOneOrADroppingGapOfTwoAtSprintOnly() throws Exception {
		// Story 7.16's CLM charges a leap off a rung with the hang's own carry, not
		// the floor's: CLIMB_EXIT_REACH at the sprinting paces, CLIMB_EXIT_WALK_REACH
		// walked, and at most CLIMB_EXIT_MAX_DROP of the fall under the rung credited
		// back. A 1-block gap sits inside both reaches: the body leaves the rung it
		// hangs on for the landing at its own level, at either pace, in one leap.
		var level = structure();
		try {
			for (var pace : List.of(Pace.FASTEST, Pace.WALK)) {
				var where = "1-block gap off a ladder at " + pace + ": ";
				var path = findAt(level, s -> climbTrench(s, 1, 0), 0, -1, 0, FEET_Y, -3, pace);
				assertTrue(path.canReachFinalPoint(), where + points(path));
				assertEquals(List.of(PathMove.START, PathMove.PARKOUR), moves(path), where + points(path));
				assertEquals(List.of(point(level, 0, FEET_Y, -1), point(level, 0, FEET_Y, -3)), points(path), where);
			}
		} finally {
			clear(level);
		}
		// Two columns out is past the carry of a level leap: the hang charges
		// 2.2 against the 1.75 a sprint brings, so no pace is offered a PARKOUR onto
		// that landing. A sprint still crosses the trench, but the floor's own way -
		// a step aside onto the bank and a GAP_JUMP over, never off the rungs - and
		// walking pace has neither the reach nor a way round.
		var flat = structure();
		try {
			var sprint = findAt(flat, s -> climbTrench(s, 2, 0), 0, -1, 0, FEET_Y, -4, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "level 2-block gap: no route at all: " + points(sprint));
			assertFalse(moves(sprint).contains(PathMove.PARKOUR), "the level 2-gap was leapt: " + points(sprint));
			assertTrue(moves(sprint).contains(PathMove.GAP_JUMP),
					"the level 2-gap was not crossed the floor's way either: " + points(sprint));
			var walk = findAt(flat, s -> climbTrench(s, 2, 0), 0, -1, 0, FEET_Y, -4, Pace.WALK);
			assertFalse(walk.canReachFinalPoint(), "the level 2-gap was crossed walked: " + points(walk));
			assertFalse(moves(walk).contains(PathMove.PARKOUR), "the level 2-gap was leapt: " + points(walk));
		} finally {
			clear(flat);
		}
		// The same gap opened two blocks down is the row the table does carry: the fall
		// buys back the column the hang lacks, so searched at FASTEST the body leaves
		// the rung for that lower landing in one leap and lands on the goal's own cell.
		// Walked, CLIMB_EXIT_WALK_REACH stays under what the credited fall leaves to
		// cross: no leap is offered and the pace finds no way across the trench.
		var dropping = structure();
		try {
			var sprint = findAt(dropping, s -> climbTrench(s, 2, 2), 0, -1, 0, FEET_Y - 2, -4, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "2-block gap onto a landing 2 down: " + points(sprint));
			assertEquals(List.of(PathMove.START, PathMove.PARKOUR), moves(sprint),
					"2-block gap onto a landing 2 down: " + points(sprint));
			assertEquals(List.of(point(dropping, 0, FEET_Y, -1), point(dropping, 0, FEET_Y - 2, -4)), points(sprint),
					"2-block gap onto a landing 2 down: " + points(sprint));
			var walk = findAt(dropping, s -> climbTrench(s, 2, 2), 0, -1, 0, FEET_Y - 2, -4, Pace.WALK);
			assertFalse(walk.canReachFinalPoint(), "the dropping 2-gap was crossed walked: " + points(walk));
			assertFalse(moves(walk).contains(PathMove.PARKOUR),
					"the dropping 2-gap was leapt at walking pace: " + points(walk));
		} finally {
			clear(dropping);
		}
	}

	@Test
	void aHeadHitterClearsAOneBlockGapUnderATwoHighCeilingAtSprintPaceOnly() throws Exception {
		var structure = structure();
		try {
			var sprint = findAt(structure, s -> lowCeiling(s, 1), 0, -8, 0, FEET_Y, 8, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "not reached: " + points(sprint));
			var moves = moves(sprint);
			int jump = oneJump(moves, "under the ceiling: " + points(sprint));
			assertEquals(PathMove.PARKOUR, moves.get(jump), "not a head-hitter: " + points(sprint));
			assertEquals(point(structure, 0, FEET_Y, -1), points(sprint).get(jump - 1));
			assertEquals(point(structure, 0, FEET_Y, 1), points(sprint).get(jump));

			clear(structure);
			var walk = findAt(structure, s -> lowCeiling(s, 1), 0, -8, 0, FEET_Y, 8, Pace.WALK);
			assertFalse(walk.canReachFinalPoint(), "jumped under the ceiling at walking pace: " + points(walk));
			assertFalse(moves(walk).contains(PathMove.PARKOUR), "jumped at walking pace: " + points(walk));

			clear(structure);
			var wide = findAt(structure, s -> lowCeiling(s, 2), 0, -8, 0, FEET_Y, 8, Pace.FASTEST);
			assertFalse(wide.canReachFinalPoint(), "a 2-block gap under the ceiling was jumped: " + points(wide));
			assertFalse(moves(wide).contains(PathMove.PARKOUR), "jumped: " + points(wide));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aHeadHitterRisesHalfABlockOntoTheSecretariatLedgeAtSprintPaceOnly() throws Exception {
		var structure = structure();
		try {
			var sprint = findFromSlab(structure, PathFinderIT::secretariat, 0, FEET_Y, 8, Pace.FASTEST);
			assertTrue(sprint.canReachFinalPoint(), "not reached: " + points(sprint));
			var moves = moves(sprint);
			int jump = oneJump(moves, "the window: " + points(sprint));
			assertEquals(PathMove.PARKOUR, moves.get(jump), "not the window jump: " + points(sprint));
			assertEquals(point(structure, 0, FEET_Y, -1), points(sprint).get(jump - 1));
			assertEquals(point(structure, 0, FEET_Y, 1), points(sprint).get(jump));

			var walk = findFromSlab(structure, PathFinderIT::secretariat, 0, FEET_Y, 8, Pace.WALK);
			assertFalse(walk.canReachFinalPoint(), "jumped the window at walking pace: " + points(walk));
			assertFalse(moves(walk).contains(PathMove.PARKOUR), "jumped at walking pace: " + points(walk));
		} finally {
			clear(structure);
		}
	}

	@Test
	void anOpenTrapdoorLeafTopIsStoodOnWalkedAlongAndDroppedOffAtWalkingPace() throws Exception {
		var structure = structure();
		try {
			var path = findAt(structure, PathFinderIT::leafRow, 0, -4, 1, FLOOR_Y, 4, Pace.WALK);
			assertTrue(path.canReachFinalPoint(), "not reached: " + points(path));
			var points = points(path);
			var moves = moves(path);
			for (int dz = -4; dz <= 3; dz++) {
				assertTrue(points.contains(point(structure, 0, FEET_Y, dz)),
						"off the leaf at dz " + dz + ": " + points);
			}
			assertEquals(PathMove.START, moves.get(0));
			int last = moves.size() - 1;
			assertEquals(PathMove.DROP, moves.get(last), "not dropped off the leaf: " + points);
			assertEquals(point(structure, 1, FLOOR_Y, 4), points.get(last));
			assertFalse(moves.subList(1, last).contains(PathMove.DROP), "dropped on the leaf: " + points);
		} finally {
			clear(structure);
		}
	}

	@Test
	void aOneBlockGapOverWaterIsJumpedAtWalkingPace() throws Exception {
		for (int gap = 1; gap <= 2; gap++) {
			var structure = structure();
			try {
				int width = gap;
				var path = findAt(structure, s -> waterGap(s, width), 0, -8, 0, FEET_Y, 8, Pace.WALK);
				if (gap == 2) {
					assertFalse(path.canReachFinalPoint(), "a 2-block water gap was jumped: " + points(path));
					continue;
				}
				assertTrue(path.canReachFinalPoint(), "not jumped: " + points(path));
				var moves = moves(path);
				int jump = oneJump(moves, "over the water: " + points(path));
				assertEquals(point(structure, 0, FEET_Y, -1), points(path).get(jump - 1));
				assertEquals(point(structure, 0, FEET_Y, 1), points(path).get(jump));
			} finally {
				clear(structure);
			}
		}
	}

	// Story 7.17 (package S4): the swim on the real blocks. The lanes below
	// mirror AStarSearchTest's fixtures (swimPool, wadeLane, sunkPool,
	// deepPool) with the same geometry: a 1-wide lane cut through a stone
	// field, walled at dx ±1 so the water is the only road, its floor at
	// FLOOR_Y and the body's feet at FEET_Y. A surface cell is water at the
	// feet under a floatable head, over more water (which prices the swum
	// block: 10 ticks at 0.098 walked = 2.2020408163, at 0.195 sprinted =
	// 1.1066666667) or over a floor (the waded one: 1.9981481481 and
	// 0.9944700461). The bank out of a pool is the walker's dip-and-rise,
	// priced SwimReach's slowest stand - 64 ticks, 13.8112, at every pace -
	// and the drop into a sunk one the dry fall of the same height (13
	// ticks, 2.8054).

	/**
	 * The 1-wide lane along +Z every swim row is cut in: a stone floor at FLOOR_Y
	 * from dz {@code from} to {@code to}, walls of stone from that floor to two
	 * levels above the feet at dx -1 and 1.
	 */
	static void wetLane(Structure s, int from, int to) {
		s.fill(0, FLOOR_Y, from, 0, FLOOR_Y, to);
		s.fill(-1, FLOOR_Y, from, -1, FEET_Y + 2, to);
		s.fill(1, FLOOR_Y, from, 1, FEET_Y + 2, to);
	}

	/**
	 * {@code AStarSearchTest}'s swimPool: the lane's floor dug out and filled,
	 * water 2 deep at dz 2..4.
	 */
	static void swimLane(Structure s) {
		wetLane(s, -1, 7);
		for (int dz = 2; dz <= 4; dz++) {
			place(s, 0, FLOOR_Y, dz, Material.WATER.createBlockData());
			place(s, 0, FEET_Y, dz, Material.WATER.createBlockData());
		}
	}

	/**
	 * The same lane with its floor left standing: water one block deep at dz 2..4.
	 */
	static void wadeLane(Structure s) {
		wetLane(s, -1, 7);
		for (int dz = 2; dz <= 4; dz++) {
			place(s, 0, FEET_Y, dz, Material.WATER.createBlockData());
		}
	}

	/** {@link #swimLane}'s pool with a water plant, not water, at its surface. */
	static void plantLane(Structure s, Material plant) {
		wetLane(s, -1, 7);
		for (int dz = 2; dz <= 4; dz++) {
			place(s, 0, FLOOR_Y, dz, Material.WATER.createBlockData());
			place(s, 0, FEET_Y, dz, plant.createBlockData());
		}
	}

	/**
	 * A lake 2 deep over its own dug-out floor at dx 0..4, dz 3..4, in a field of
	 * stone that ends east of its last column: the water is the short road from (0,
	 * 2) to (2, 5), the dry ground past its west end the cheap one.
	 */
	static void lake(Structure s) {
		s.fill(-6, FLOOR_Y, -1, 4, FLOOR_Y, 8);
		for (int dx = 0; dx <= 4; dx++) {
			for (int dz = 3; dz <= 4; dz++) {
				place(s, dx, FLOOR_Y, dz, Material.WATER.createBlockData());
				place(s, dx, FEET_Y, dz, Material.WATER.createBlockData());
			}
		}
	}

	/**
	 * {@code AStarSearchTest}'s sunkPool: banks a level above their water at both
	 * ends of the lane, a trench of wade-deep water between them at dz 2..5, wall
	 * to wall so no other road exists.
	 */
	static void sunkPool(Structure s) {
		wetLane(s, -1, 8);
		s.fill(0, FEET_Y, 0, 0, FEET_Y, 1).fill(0, FEET_Y, 6, 0, FEET_Y, 8);
		for (int dz = 2; dz <= 5; dz++) {
			place(s, 0, FEET_Y, dz, Material.WATER.createBlockData());
		}
	}

	/**
	 * {@code AStarSearchTest}'s deepPool: water 3 levels deep at dz 2..4 in the
	 * walled lane, its bank raised to the water's surface level at dz 0..1, so a
	 * body stood deep in the pool floats up to that level.
	 */
	static void deepPool(Structure s) {
		wetLane(s, -1, 5);
		s.fill(0, FEET_Y, 0, 0, FEET_Y + 1, 1);
		for (int dz = 2; dz <= 4; dz++) {
			for (int y = FEET_Y; y <= FEET_Y + 2; y++) {
				place(s, 0, y, dz, Material.WATER.createBlockData());
			}
		}
	}

	/**
	 * The lane's water at dz 0 beside a bank rising from dz 1, {@code rise} the
	 * course the body climbs: 0 a bottom slab over the lane's floor, its top half a
	 * block over the swimmer's feet; 1 a block a level over them; 2 that block with
	 * a bottom slab over it, its top exactly {@code SwimReach.BANK_RISE_MAX} up -
	 * the three rises package S2b's {@code SwimReachIT} stood the body on.
	 */
	static void bankLane(Structure s, int rise) {
		wetLane(s, -1, 4);
		place(s, 0, FEET_Y, 0, Material.WATER.createBlockData());
		if (rise == 0) {
			place(s, 0, FEET_Y, 1, bottomSlab());
			return;
		}
		s.fill(0, FEET_Y, 1, 0, FEET_Y, 4);
		if (rise == 2) {
			place(s, 0, FEET_Y + 1, 1, bottomSlab());
		}
	}

	/**
	 * The same lane with its bank two levels above the water: {@code SwimReachIT}
	 * never stood the body on a floor 2.0 over it, and a floating body climbs
	 * nothing else out of a pool.
	 */
	static void highBankLane(Structure s) {
		wetLane(s, -1, 4);
		place(s, 0, FEET_Y, 0, Material.WATER.createBlockData());
		s.fill(0, FEET_Y, 1, 0, FEET_Y + 1, 4);
	}

	/**
	 * A pond whose two banks are one two levels above its water to the north (dz
	 * -1) and one a level above it to the south (dz 1), the goal's course a step
	 * over the low bank (dz 2): both banks top out at the same level, only one is
	 * ever climbed.
	 */
	static void twoBanks(Structure s) {
		wetLane(s, -1, 3);
		place(s, 0, FLOOR_Y, 0, Material.WATER.createBlockData());
		place(s, 0, FEET_Y, 0, Material.WATER.createBlockData());
		s.fill(0, FEET_Y, -1, 0, FEET_Y + 1, -1);
		s.fill(0, FEET_Y, 1, 0, FEET_Y, 1);
		s.fill(0, FEET_Y, 2, 0, FEET_Y + 1, 2);
	}

	/**
	 * The lane's water at dz 0 beside a bank course at dz 1 stood on {@code plate}
	 * - an open trapdoor's leaf, a scaffolding column - over water: the +1.0 the
	 * climb asks of a floor, on a block that is no bank to the walker (package
	 * S2b's two refusals).
	 */
	static void plateBank(Structure s, BlockData plate) {
		wetLane(s, -1, 2);
		place(s, 0, FLOOR_Y, 0, Material.WATER.createBlockData());
		place(s, 0, FEET_Y, 0, Material.WATER.createBlockData());
		place(s, 0, FLOOR_Y, 1, Material.WATER.createBlockData());
		place(s, 0, FEET_Y, 1, plate);
	}

	/** A bottom stone slab: a floor whose top stands half a block up. */
	private static BlockData bottomSlab() {
		return Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
	}

	/**
	 * The bank climb out of a pool, the walker's dip-and-rise: the slowest stand
	 * {@code SwimReachIT}'s slowest measured stand plus two ticks,
	 * {@link SwimReach#EXIT_STAND_TICKS}, at 0.2158 a tick
	 * ({@code AStarSearch.TICK}), the same at every pace.
	 */
	private static double climbed() {
		return SwimReach.EXIT_STAND_TICKS * 0.2158;
	}

	/**
	 * The pace's walked block: 1 walked at a walk, the sprint's 0.7690662865
	 * otherwise.
	 */
	private static double walked(Pace pace) {
		return pace == Pace.WALK ? 1 : 0.7690662865288667;
	}

	/**
	 * The pace's swum block (see {@code SwimReach}'s {@code SURFACE_SPEED} and
	 * {@code SWIM_SPEED}).
	 */
	private static double swum(Pace pace) {
		return pace == Pace.WALK ? 2.2020408163265308 : 1.1066666666666667;
	}

	/**
	 * The pace's chain-jumped block: 0.2158 over {@code AStarSearch}'s chain speed,
	 * the stride only a FASTEST run takes (Story 7.16's PF-2).
	 */
	private static double chained(Pace pace) {
		return pace == Pace.FASTEST ? 0.5994444444444444 : walked(pace);
	}

	/**
	 * The pace's waded block (see {@code SwimReach}'s {@code WADE_SPEED} and
	 * {@code WADE_FAST_SPEED}).
	 */
	private static double waded(Pace pace) {
		return pace == Pace.WALK ? 1.9981481481481482 : 0.9944700460829493;
	}

	/**
	 * The one move every swim row runs through: the bank-walk, the crossing, the
	 * step out.
	 */
	private static final List<PathMove> POOL_MOVES = List.of(PathMove.START, PathMove.WALK, PathMove.SWIM,
			PathMove.SWIM, PathMove.SWIM, PathMove.WALK, PathMove.WALK);

	@Test
	void aTwoDeepPoolIsSwumThroughAndWalkedOutOf() throws Exception {
		// Package S2a's crossing on the real blocks: the whole lane on one
		// level, hinted SWIM over the water and WALK on the banks, and every
		// water block the pace's swum one, the body floating with more water
		// under its feet. The step out is a WALK priced the water it leaves,
		// so the lane costs 4 swum blocks and 2 walked ones - and the water is
		// the dearer road, which the rows below depend on.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::swimLane, 0, 0, 0, FEET_Y, 6, pace);
				var where = "the pool at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not crossed, " + where);
				assertAdjacent(path);
				assertEquals(POOL_MOVES, moves(path), where);
				for (int dz = 2; dz <= 4; dz++) {
					assertTrue(points(path).contains(point(structure, 0, FEET_Y, dz)),
							"off the surface at dz " + dz + ", " + where);
				}
				assertEquals(2 * walked(pace) + 4 * swum(pace), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aLaneOneBlockDeepIsWadedAtTheWadingSpeed() throws Exception {
		// The same lane with its floor left standing under the water: a standing body,
		// head dry, crossing at the pace's wade speed, hinted SWIM like the deep pool
		// and priced dearer than the bank-walk either side of it.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::wadeLane, 0, 0, 0, FEET_Y, 6, pace);
				var where = "the wade at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not crossed, " + where);
				assertAdjacent(path);
				assertEquals(POOL_MOVES, moves(path), where);
				assertTrue(points(path).contains(point(structure, 0, FEET_Y, 3)), "not in the lane, " + where);
				assertEquals(2 * walked(pace) + 4 * waded(pace), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aWaterPlantSurfaceIsSwumLikeWater() throws Exception {
		// BlockModel reads the water plants as liquid: a pool whose surface block is
		// seagrass, tall seagrass, kelp or a kelp plant floats a body over its water,
		// swum and priced the swum block, exactly like the same pool of plain water.
		for (var plant : List.of(Material.SEAGRASS, Material.TALL_SEAGRASS, Material.KELP, Material.KELP_PLANT)) {
			for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
				var structure = structure();
				try {
					var path = findAt(structure, s -> plantLane(s, plant), 0, 0, 0, FEET_Y, 6, pace);
					var where = plant + " at " + pace + ": " + points(path);
					assertTrue(path.canReachFinalPoint(), "not crossed, " + where);
					assertAdjacent(path);
					assertEquals(POOL_MOVES, moves(path), where);
					assertEquals(2 * walked(pace) + 4 * swum(pace), ((SearchStats) path).getCost(), 1e-9, where);
				} finally {
					clear(structure);
				}
			}
		}
	}

	@Test
	void theSunkPoolIsDroppedIntoSwumAndClimbedOutOf() throws Exception {
		// The whole of package S2b in one lane: off the bank's edge a DROP a level down
		// onto the surface cell under it, the trench swum, and the far bank climbed out
		// on the dip-and-rise. The trench spans the wall to wall lane and its water
		// stands on the floor, so this is the only road: it prices the drop of the same
		// height and the EXIT_STAND_TICKS stand, which no pace changes, and the wades,
		// which are
		// the pace's own water speed.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::sunkPool, 0, FEET_Y + 1, 0, 0, FEET_Y + 1, 7, PathRule.ANY,
						pace);
				var where = "the sunk pool at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not crossed, " + where);
				assertAdjacent(path);
				assertEquals(
						List.of(point(structure, 0, FEET_Y + 1, 0), point(structure, 0, FEET_Y + 1, 1),
								point(structure, 0, FEET_Y, 2), point(structure, 0, FEET_Y, 3),
								point(structure, 0, FEET_Y, 4), point(structure, 0, FEET_Y, 5),
								point(structure, 0, FEET_Y + 1, 6), point(structure, 0, FEET_Y + 1, 7)),
						points(path), where);
				assertEquals(List.of(PathMove.START, PathMove.WALK, PathMove.DROP, PathMove.SWIM, PathMove.SWIM,
						PathMove.SWIM, PathMove.STEP_UP, PathMove.WALK), moves(path), where);
				assertFalse(points(path).stream().anyMatch(p -> Math.abs(p.x() - structure.cx) == 1),
						"a point in the wall, " + where);
				assertEquals(2 * walked(pace) + 2.8054 + 3 * waded(pace) + climbed(), ((SearchStats) path).getCost(),
						1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aBodyStandingInWaterRisesToItsSurfaceAndSwimsOut() throws Exception {
		// Package S3's start-in-water row: the body is stood 2 levels under the pool's
		// surface and the rise to it is no move, so the path's first point is the
		// surface cell of the start's column and no lower cell appears in the plan.
		// From there it swims the pool's length and walks out onto the bank stood at
		// the water's own level.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::deepPool, 0, 3, 0, FEET_Y + 2, 0, pace);
				var where = "the water start at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not reached, " + where);
				assertEquals(point(structure, 0, FEET_Y + 2, 3), points(path).getFirst(),
						"the start did not float up: " + where);
				assertEquals(
						List.of(point(structure, 0, FEET_Y + 2, 3), point(structure, 0, FEET_Y + 2, 2),
								point(structure, 0, FEET_Y + 2, 1), point(structure, 0, FEET_Y + 2, 0)),
						points(path), where);
				assertEquals(List.of(PathMove.START, PathMove.SWIM, PathMove.WALK, PathMove.WALK), moves(path), where);
				assertEquals(2 * swum(pace) + walked(pace), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void theLakeIsWalkedRoundAtWalkingPaceAndSwumAtTheFastest() throws Exception {
		// The water is the short road and the dry ground the cheap one: walked, a block
		// of the lake costs 2.2020408163 against the bank's one, so the crossing - into
		// the water, a diagonal over its corner, out and on - prices 8.52 against the
		// way round past its west end, 7 walked blocks (a dry diagonal cuts no corner
		// of the lake: it asks open ground on both its sides), and not even the
		// weighted search's price buys the water back. The same lake at the fastest
		// pace swims its 4.38 against the same road's 5.38.
		var structure = structure();
		try {
			var walking = findAt(structure, PathFinderIT::lake, 0, FEET_Y, 2, 2, FEET_Y, 5, PathRule.ANY, Pace.WALK);
			var where = "the lake at WALK: " + points(walking);
			assertTrue(walking.canReachFinalPoint(), "not reached, " + where);
			assertFalse(moves(walking).contains(PathMove.SWIM), "swum, " + where);
			assertEquals(7 * walked(Pace.WALK), ((SearchStats) walking).getCost(), 1e-9, where);
			assertFalse(
					points(walking).stream()
							.anyMatch(p -> p.x() >= structure.cx && p.x() <= structure.cx + 4
									&& p.z() >= structure.cz + 3 && p.z() <= structure.cz + 4),
					"stood in the lake, " + where);
			var fastest = findAt(structure, PathFinderIT::lake, 0, FEET_Y, 2, 2, FEET_Y, 5, PathRule.ANY, Pace.FASTEST);
			where = "the lake at FASTEST: " + points(fastest);
			assertTrue(fastest.canReachFinalPoint(), "not reached, " + where);
			// The corner the dry road could not cut, the swim cuts through: two SWIMs, one
			// of them the diagonal across the water's middle, and the blocks that price the
			// water's own exit onto the far bank. The stride onto the lake's edge is no
			// walked block but a chain-jump's - the open field before it runs five clear
			// cells with headroom (Story 7.16's PF-2), so it costs 0.2158 over the chain's
			// 0.36 speed - and the crossing prices 4.38 against the way round's 5.38.
			assertEquals(2, moves(fastest).stream().filter(m -> m == PathMove.SWIM).count(), where);
			assertEquals(chained(Pace.FASTEST) + 2 * swum(Pace.FASTEST) + Math.sqrt(2) * swum(Pace.FASTEST),
					((SearchStats) fastest).getCost(), 1e-9, where);
		} finally {
			clear(structure);
		}
	}

	@Test
	void aBankHalfABlockAboveTheWaterIsClimbedOutOf() throws Exception {
		// A bottom slab laid over the lane's floor, in place of the course a bank
		// stands on: its top is +0.5 over the water's own level, the least rise the
		// dip-and-rise answers to (a floor at the water's level is swimMove's exit, not
		// a climb at all), and the body stands a block up, on the slab's cell. Priced
		// the stand's 64 ticks, 13.8112, at every pace.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> bankLane(s, 0), 0, FEET_Y, 0, 0, FEET_Y + 1, 1, PathRule.ANY, pace);
				var where = "the +0.5 bank at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not climbed, " + where);
				assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 0, FEET_Y + 1, 1)), points(path),
						where);
				assertEquals(List.of(PathMove.START, PathMove.STEP_UP), moves(path), where);
				assertEquals(climbed(), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aBankOneLevelAboveTheWaterIsClimbedOutOf() throws Exception {
		// The pool cell beside a bank whose floor stands +1.0 over the water: the body
		// rises onto it, hinted STEP_UP and priced the 64 ticks of the slowest stand
		// {@code SwimReachIT} measured, at every pace - the manoeuvre's ticks are not
		// the pace's own, so WALK and FASTEST pay the same 13.8112 for one block.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> bankLane(s, 1), 0, FEET_Y, 0, 0, FEET_Y + 1, 1, PathRule.ANY, pace);
				var where = "the +1.0 bank at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not climbed, " + where);
				assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 0, FEET_Y + 1, 1)), points(path),
						where);
				assertEquals(List.of(PathMove.START, PathMove.STEP_UP), moves(path), where);
				assertEquals(climbed(), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aBankOneAndAHalfAboveTheWaterIsClimbedOutOf() throws Exception {
		// The +1.0 bank with a bottom slab laid over its course: the floor's top stands
		// at +1.5, exactly SwimReach.BANK_RISE_MAX, and the body's feet 2 on it. A
		// slab's cell holds no faces to cross, so the rise through its level asks
		// nothing more than the block's own, and costs the stand's 13.8112 again.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> bankLane(s, 2), 0, FEET_Y, 0, 0, FEET_Y + 2, 1, PathRule.ANY, pace);
				var where = "the +1.5 bank at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not climbed, " + where);
				assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 0, FEET_Y + 2, 1)), points(path),
						where);
				assertEquals(List.of(PathMove.START, PathMove.STEP_UP), moves(path), where);
				assertEquals(climbed(), ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aBankTwoLevelsAboveTheWaterIsNotClimbedOutOf() throws Exception {
		// Two courses of bank: the floor's top stands +2.0 over the water, past what
		// the dip-and-rise ever reached, and the cell at +1.0 it would rise through is
		// the bank's own block. A floating body has no other move - the pool is its
		// world and the wall above its bank nothing to climb.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::highBankLane, 0, FEET_Y, 0, 0, FEET_Y + 2, 1, PathRule.ANY,
						pace);
				var where = "the +2.0 bank at " + pace + ": " + points(path);
				assertFalse(path.canReachFinalPoint(), "climbed a +2.0 bank, " + where);
				assertFalse(moves(path).contains(PathMove.STEP_UP), where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void theHighBankIsClimbedRoundByTheLowOne() throws Exception {
		// The pond between a bank 2 levels above it and one a level above it, both
		// topping out at the same level, the goal beyond the low one: the body leaves
		// the water south, where the rise is inside SwimReach.BANK_RISE_MAX, and never
		// north over the +2.0 face - then walks the step up to the goal's course. The
		// climb is the stand's 13.8112, the dry step the jumped rise's 1.7264, and
		// neither is the pace's own.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::twoBanks, 0, FEET_Y, 0, 0, FEET_Y + 2, 2, PathRule.ANY,
						pace);
				var where = "the two banks at " + pace + ": " + points(path);
				assertTrue(path.canReachFinalPoint(), "not climbed out, " + where);
				assertEquals(List.of(point(structure, 0, FEET_Y, 0), point(structure, 0, FEET_Y + 1, 1),
						point(structure, 0, FEET_Y + 2, 2)), points(path), where);
				assertEquals(List.of(PathMove.START, PathMove.STEP_UP, PathMove.STEP_UP), moves(path), where);
				assertFalse(points(path).stream().anyMatch(p -> p.z() < structure.cz),
						"the high bank was climbed, " + where);
				assertEquals(climbed() + 1.7264, ((SearchStats) path).getCost(), 1e-9, where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aPlateOrScaffoldBankIsNotClimbedOutOf() throws Exception {
		// Package S2b's two refusals: a course whose floor stands at the climb's own
		// +1.0, but is an open trapdoor's leaf or a scaffolding column. Both hold a
		// body up to walk on, and both are a point PathWalker's isBank refuses to arm
		// the dip-and-rise at, so the search offers no exit onto them; the water under
		// the course leaves the body no cell to stand in and jump off either.
		for (var plate : List.<Supplier<BlockData>>of(PathFinderIT::openTrapdoor,
				Material.SCAFFOLDING::createBlockData)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> plateBank(s, plate.get()), 0, FEET_Y, 0, 0, FEET_Y + 1, 1,
						PathRule.ANY, Pace.FASTEST);
				var where = "the " + plate.get().getMaterial() + " bank: " + points(path);
				assertFalse(path.canReachFinalPoint(), "rose out of the water onto a plate, " + where);
				assertFalse(moves(path).contains(PathMove.STEP_UP), where);
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aLavaPoolIsNeitherEnteredNorCrossed() throws Exception {
		// What BlockModel reads blocked, not liquid - lava, a bubble column, the
		// hazards - is no water at all: no surface cell to swim into, and no open
		// column to fly, which a plain gap jump reads as much as a parkour one. The
		// lane is walled, so the body stands on its bank and goes no further.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var structure = structure();
			try {
				var path = findAt(structure, PathFinderIT::lavaLane, 0, FEET_Y, 0, 0, FEET_Y, 6, PathRule.ANY, pace);
				var where = "the lava lane at " + pace + ": " + points(path);
				assertFalse(path.canReachFinalPoint(), "crossed the lava, " + where);
				assertFalse(moves(path).contains(PathMove.SWIM), where);
				assertFalse(points(path).stream().anyMatch(p -> p.z() >= structure.cz + 2 && p.z() <= structure.cz + 4),
						"stood in the lava, " + where);
			} finally {
				clear(structure);
			}
		}
	}

	/**
	 * The walled lane with lava 2 deep at dz 2..4, where the pool of the swim rows
	 * is.
	 */
	static void lavaLane(Structure s) {
		wetLane(s, -1, 7);
		for (int dz = 2; dz <= 4; dz++) {
			place(s, 0, FLOOR_Y, dz, Material.LAVA.createBlockData());
			place(s, 0, FEET_Y, dz, Material.LAVA.createBlockData());
		}
	}

	@Test
	void aRuleThatForbidsThePoolLeavesTheBodyOutOfIt() throws Exception {
		// The rule is asked of every cell a swim enters, the first one included: a pool
		// the Jardin keeps its bots out of is no road at all, and the closest the
		// search reaches never stands on the water - it does not duck under the ban
		// into the pool's floor either.
		var structure = structure();
		try {
			int cz = structure.cz;
			PathRule noPond = (view, x, y, z) -> !(y == FEET_Y && z >= cz + 2 && z <= cz + 4);
			var path = findAt(structure, PathFinderIT::swimLane, 0, FEET_Y, 0, 0, FEET_Y, 6, noPond, Pace.FASTEST);
			var where = "the forbidden surface: " + points(path);
			assertFalse(path.canReachFinalPoint(), "swum against the rule, " + where);
			assertFalse(moves(path).contains(PathMove.SWIM), where);
			assertFalse(points(path).stream().anyMatch(p -> p.z() >= cz + 2 && p.z() <= cz + 4 && p.y() >= FEET_Y - 1),
					"stood in the pool, " + where);
		} finally {
			clear(structure);
		}
	}

	/**
	 * Sets whether falls hurt in the world of the courses.
	 *
	 * @return whether they did, to be set back in a finally
	 */
	static boolean fallDamage(boolean hurts) throws Exception {
		return PaperServer.onMain(() -> {
			var world = Bukkit.getWorlds().getFirst();
			boolean was = world.getGameRuleValue(GameRules.FALL_DAMAGE);
			world.setGameRule(GameRules.FALL_DAMAGE, hurts);
			return was;
		});
	}

	/**
	 * A ledge at dx 0..6, dz -1..0, its edge 6 above the floor under it at dz 1..4,
	 * and past its end a step half way down (dx 7..8): the way round, by two drops
	 * of 3.
	 */
	static void deepEdge(Structure s) {
		deepEdgeAlone(s);
		s.fill(7, FLOOR_Y - 6, -1, 8, FLOOR_Y - 3, 0);
	}

	/** The same with no step: the edge is the only way down. */
	private static void deepEdgeAlone(Structure s) {
		s.fill(-1, FLOOR_Y - 6, -1, 9, FLOOR_Y - 6, 4).fill(0, FLOOR_Y - 5, -1, 6, FLOOR_Y, 0);
	}

	@Test
	void dropsFollowTheWorldsFallDamageRule() throws Exception {
		var structure = structure();
		var was = fallDamage(true);
		try {
			int low = FEET_Y - 6;
			var edge = point(structure, 0, FEET_Y, 0);
			var foot = point(structure, 0, low, 1);
			var paces = List.of(Pace.WALK, Pace.FASTEST);
			for (var pace : paces) {
				var stopped = findAt(structure, PathFinderIT::deepEdgeAlone, 0, -1, 0, low, 3, pace);
				assertFalse(stopped.canReachFinalPoint(), "falls hurt, at " + pace + ": " + points(stopped));
				assertEquals(edge, Point.of(stopped.getFinalPoint()), "not at the top: " + points(stopped));
			}
			for (var pace : paces) {
				var round = findAt(structure, PathFinderIT::deepEdge, 0, -1, 0, low, 3, pace);
				assertTrue(round.canReachFinalPoint(), "falls hurt, at " + pace + ": " + points(round));
				assertAdjacent(round);
			}
			fallDamage(false);
			for (var pace : paces) {
				var down = findAt(structure, PathFinderIT::deepEdge, 0, -1, 0, low, 3, pace);
				var where = "falls do not hurt, at " + pace + ": " + points(down) + " " + moves(down);
				assertTrue(down.canReachFinalPoint(), where);
				assertTrue(hops(down, edge, foot), where);
				assertEquals(PathMove.DROP, moves(down).get(points(down).indexOf(foot)), where);
			}
			// The deepest drop, and one more.
			for (int depth = 16; depth <= 17; depth++) {
				int dx = depth == 16 ? -8 : -5;
				int floor = FLOOR_Y - depth;
				Consumer<Structure> shaft = s -> s.fill(dx, FLOOR_Y, 0, dx, FLOOR_Y, 0).fill(dx, floor, 1, dx, floor,
						2);
				var fall = findAt(structure, shaft, dx, 0, dx, floor + 1, 1, Pace.WALK);
				assertEquals(depth == 16, fall.canReachFinalPoint(), depth + " down: " + points(fall));
				// Both ends in the air over it: the start falls to a floor 17 under both, as
				// deep as the snapshot goes.
				var air = findAt(structure, shaft, dx, 1, dx, FEET_Y, 1, Pace.WALK);
				assertEquals(point(structure, dx, depth == 16 ? floor + 1 : FEET_Y, 1), points(air).getFirst(),
						"started " + depth + " up");
			}
		} finally {
			fallDamage(was);
			clear(structure);
		}
	}

	// Story 7.29: a carpet is no air at head height.

	/**
	 * A closed 1-wide corridor along z, blocked but for {@code under} at dz 0 with
	 * a carpet on it.
	 */
	private static PathResult underACarpet(Structure structure, BlockData under, Material carpet) throws Exception {
		return find(structure, s -> {
			s.fill(-1, FEET_Y, -7, -1, FEET_Y + 2, 7).fill(1, FEET_Y, -7, 1, FEET_Y + 2, 7)
					.fill(0, FEET_Y, -7, 0, FEET_Y + 2, -7).fill(0, FEET_Y, 7, 0, FEET_Y + 2, 7);
			place(s, 0, FEET_Y, 0, under);
			place(s, 0, FEET_Y + 1, 0, carpet.createBlockData());
		}, 0, -5, 0, 5, PathRule.ANY).result();
	}

	@Test
	void noBodyPassesUnderACarpet() throws Exception {
		var structure = structure();
		try {
			for (var carpet : List.of(Material.WHITE_CARPET, Material.MOSS_CARPET)) {
				assertFalse(underACarpet(structure, Material.TRIPWIRE.createBlockData(), carpet).canReachFinalPoint(),
						"passed under a carpet on tripwire");
				clear(structure);
				var trapdoor = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
				trapdoor.setFacing(BlockFace.EAST);
				trapdoor.setOpen(true);
				var scaffolding = (Scaffolding) Material.SCAFFOLDING.createBlockData();
				scaffolding.setBottom(false);
				for (var under : List.of(trapdoor, scaffolding)) {
					var path = underACarpet(structure, under, carpet);
					assertTrue(path.canReachFinalPoint(), "not over " + under + ": " + points(path));
					assertTrue(points(path).contains(point(structure, 0, FEET_Y + 1, 0)),
							"not over " + under + ": " + points(path));
					clear(structure);
				}
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aCarpetOverBarsClosesTheWayBesideThem() throws Exception {
		for (var carpeted : List.of(false, true)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> {
					s.fill(-4, FEET_Y - 1, -1, 4, FEET_Y - 1, 0).fill(-4, FEET_Y, -1, 4, FEET_Y + 2, -1);
					var bars = (MultipleFacing) Material.IRON_BARS.createBlockData();
					bars.setFace(BlockFace.NORTH, true);
					place(s, 0, FEET_Y, 0, bars);
					if (carpeted) {
						place(s, 0, FEET_Y + 1, 0, Material.WHITE_CARPET.createBlockData());
					}
				}, -3, 0, 3, FEET_Y, 0, Pace.WALK);
				assertEquals(!carpeted, path.canReachFinalPoint(), "carpeted " + carpeted + ": " + points(path));
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void theMossGrownUpAWallIsWalkedThrough() throws Exception {
		var structure = structure();
		try {
			var grown = (MossyCarpet) Material.PALE_MOSS_CARPET.createBlockData();
			grown.setBottom(false);
			var path = find(structure, s -> {
				s.fill(-1, FEET_Y, -7, -1, FEET_Y + 2, 7).fill(1, FEET_Y, -7, 1, FEET_Y + 2, 7);
				place(s, 0, FEET_Y, 0, Material.PALE_MOSS_CARPET.createBlockData());
				place(s, 0, FEET_Y + 1, 0, grown);
			}, 0, -5, 0, 5, PathRule.ANY).result();
			assertTrue(points(path).contains(point(structure, 0, FEET_Y, 0)), "not through: " + points(path));
			assertTrue(path.canReachFinalPoint(), "not reached: " + points(path));
		} finally {
			clear(structure);
		}
	}

	@Test
	void aCarpetedPanelIsLandedOnLikeAFullBlock() throws Exception {
		for (var carpeted : List.of(false, true)) {
			var structure = structure();
			try {
				var path = findAt(structure, s -> {
					s.fill(0, FLOOR_Y, -10, 0, FLOOR_Y, -1);
					var farPanel = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
					farPanel.setFacing(BlockFace.NORTH);
					farPanel.setOpen(true);
					place(s, 0, FLOOR_Y, 3, farPanel);
					if (carpeted) {
						place(s, 0, FEET_Y, 3, Material.WHITE_CARPET.createBlockData());
					}
				}, 0, -5, 0, FEET_Y, 3, Pace.FASTEST);
				assertEquals(carpeted, path.canReachFinalPoint(), "carpeted " + carpeted + ": " + points(path));
			} finally {
				clear(structure);
			}
		}
	}
}
