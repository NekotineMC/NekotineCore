package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.Passage;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModelTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AStarSearchClimbTest extends AStarSearchFixture {

	// Story 7.14: climb cells, climb moves and their costs.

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
			if (to.y() == from.y() || to.y() < from.y() && (to.x() != x || to.z() != z)) {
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
			assertTrue(point.x() != 3 || point.y() >= 4, "the column was fallen down: " + points(down));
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
			assertTrue(point.x() != 2, "the unused column was walked into: " + points(result));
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
			assertTrue(point.x() != 3 || point.y() <= 4, "the column was climbed past its head: " + points(result));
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
			assertTrue(point.x() != 3 || point.y() == 3, "the column was fallen down: " + points(result));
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
			assertTrue(point.x() != 4 || point.z() != 2, "the floored column was entered: " + points(result));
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
			assertTrue(point.x() != 4 || point.z() != 2, "the unused column was walked into: " + points(result));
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
	void noDiagonalDropPassesAColumn() {
		// The corner's fall, with a vine hanging in it: the diagonal drop refuses a
		// column by name, the way the straight one does, since a vine leaves its own
		// cell open. A body is never landed under leaves it could have held.
		var grid = new Grid(2, 2).solid(0, 1, 0, 0, 3, 0).vine(1, 2, 2, 1, BlockModel.NORTH);
		assertDetour(grid, PathRule.ANY, DROP_FROM, DROP_TO, "a column was fallen past");
		for (var point : points(search(grid, PathRule.ANY, DROP_FROM, DROP_TO))) {
			assertFalse(point.x() == 1 && point.y() == 2 && point.z() == 1, "the column was dropped into");
		}
	}

	// Story 7.15: scaffolding columns. A SCAFFOLD cell holds the body's feet and
	// is the floor of the cell above it: the column is walked in, out and along
	// like a floor, and only its two vertical moves are its own, both CLIMB.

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
			if (grid.cell(point.x(), point.y(), point.z()) == Cell.SCAFFOLD) {
				assertTrue(grid.cell(point.x(), point.y() - 1, point.z()).floor(),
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
			assertTrue(point.x() != 3 || point.y() >= 4, "the column was fallen down: " + points(result));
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
			assertTrue(point.x() != 1 || point.y() < 2 || point.y() > 3 || point.z() != 1,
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
}
