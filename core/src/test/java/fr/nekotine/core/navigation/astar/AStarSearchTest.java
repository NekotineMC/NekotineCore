package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.Passage;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModelTest;
import fr.nekotine.core.navigation.physics.ParkourReach;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.bukkit.util.Vector;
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
class AStarSearchTest extends AStarSearchFixture {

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
			assertTrue(moves[i] == PathMove.PARKOUR || Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1
					&& (a.x() != b.x() || a.z() != b.z()) && b.y() - a.y() <= 1
					&& a.y() - b.y() <= AStarSearch.MAX_DROP, "not walked or hopped: " + a + " -> " + b);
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
			assertFalse(point.x() >= 9 && point.z() >= 4 && point.z() <= 6, "point in the forbidden region: " + point);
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
			assertTrue(point.x() >= 0 && point.x() <= 3, "asked outside the view: " + point);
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
		// With no step height given, the vanilla one is used.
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
				var grid = deepCorner(8).set(Cell.BLOCKED, at.x(), at.y(), at.z(), at.x(), at.y(), at.z());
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
				// And from an exact position, not on a block's bottom.
				var exact = new Search(grid).maxDrop(bound).between(new Vector(0.5, 1.4 + up, 0.5),
						new Vector(2.5, 1, 0.5));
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
		return new Search(roofHatch()).pace(pace).maxDrop(DEEP).between(from, to);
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
}
