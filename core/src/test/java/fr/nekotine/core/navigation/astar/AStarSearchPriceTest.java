package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModelTest;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The prices of the lanes {@code PathFinderIT} builds out of real blocks, where
 * no other test of the search prices them at every pace, and the values every
 * price is built from. The server test checks the points and the moves only.
 */
class AStarSearchPriceTest extends AStarSearchFixture {

	private static double swim(Pace pace) {
		double speed = pace == Pace.WALK ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED;
		return AStarSearch.WALK_COST * AStarSearch.WALK_SPEED / speed;
	}

	private static final double BANK_CLIMB = SwimReach.EXIT_STAND_TICKS * AStarSearch.TICK;

	/**
	 * The other price tests follow these constants, so a wrong one would go unseen
	 * there. A value that changes here is a new measurement of the game, never a
	 * refactor: measure it again before editing this table.
	 * {@code EXIT_STAND_TICKS} is the slowest measure plus a margin of 2 ticks.
	 * {@code DROP_TICKS}, also a measure plus a margin, is pinned by
	 * {@link AStarSearchTest#theDropPricesAreTheMeasuredFallPlusEight}.
	 */
	@Test
	void thePricesAreBuiltFromTheMeasuredValues() {
		// SPEEDS, in blocks per tick; sneaking is a share of walking
		assertEquals(0.2158, AStarSearch.WALK_SPEED, "WALK_SPEED");
		assertEquals(0.2806, AStarSearch.SPRINT_SPEED, "SPRINT_SPEED");
		assertEquals(0.36, AStarSearch.CHAIN_SPEED, "CHAIN_SPEED");
		assertEquals(0.3, AStarSearch.SNEAK_SPEED, "SNEAK_SPEED");
		assertEquals(0.1176, AStarSearch.CLIMB_UP_SPEED, "CLIMB_UP_SPEED");
		assertEquals(0.15, AStarSearch.CLIMB_DOWN_SPEED, "CLIMB_DOWN_SPEED");
		assertEquals(0.098, SwimReach.SURFACE_SPEED, "SURFACE_SPEED");
		assertEquals(0.195, SwimReach.SWIM_SPEED, "SWIM_SPEED");
		assertEquals(0.108, SwimReach.WADE_SPEED, "WADE_SPEED");
		assertEquals(0.217, SwimReach.WADE_FAST_SPEED, "WADE_FAST_SPEED");
		// TICKS
		assertEquals(11, AStarSearch.HOP_TICKS, "HOP_TICKS");
		assertEquals(8, AStarSearch.RISE_TICKS, "RISE_TICKS");
		assertEquals(3, AStarSearch.CAPPED_TICKS, "CAPPED_TICKS");
		assertEquals(2, AStarSearch.CLIMB_RUN_UP_TICKS, "CLIMB_RUN_UP_TICKS");
		assertEquals(64, SwimReach.EXIT_STAND_TICKS, "EXIT_STAND_TICKS");
		assertArrayEquals(new double[]{13, 14, 16}, AStarSearch.FALL_TICKS, "FALL_TICKS");
		// COSTS built from them, in blocks walked
		assertEquals(0.2158, AStarSearch.TICK, "TICK");
		assertEquals(1.7264, AStarSearch.STEP_UP_COST, 1e-9, "STEP_UP_COST");
		assertEquals(1.8350340136, AStarSearch.CLIMB_UP_COST, 1e-9, "CLIMB_UP_COST");
		assertEquals(1.4386666667, AStarSearch.CLIMB_DOWN_COST, 1e-9, "CLIMB_DOWN_COST");
		assertEquals(1.4142135624, AStarSearch.DIAGONAL_COST, 1e-9, "DIAGONAL_COST");
		// Chosen, not measured
		assertEquals(2, AStarSearch.DOOR_COST, "DOOR_COST");
	}

	@Test
	void theRiseFromThePoolsFloorToItsSurfaceIsFree() {
		var pool = new Grid(0, 5).solid(0, 1, 0, 0, 2, 1).set(Cell.LIQUID, 0, 1, 2, 0, 3, 4);
		for (var pace : Pace.values()) {
			var result = search(pool, PathRule.ANY, pace, new Point(0, 1, 3), new Point(0, 3, 0), 1.0);
			var message = pace + ": " + points(result);
			assertEquals(List.of(new Point(0, 3, 3), new Point(0, 3, 2), new Point(0, 3, 1), new Point(0, 3, 0)),
					points(result), message);
			assertEquals(2 * swim(pace) + walk(pace), result.cost(), 1e-9, message);
		}
	}

	@Test
	void aLakeIsCutAcrossOnADiagonalSwim() {
		var lake = new Grid(0, -1, 0, 4, 8).set(Cell.LIQUID, 0, 0, 3, 4, 1, 4);
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			var result = search(lake, PathRule.ANY, pace, new Point(0, 1, 2), new Point(2, 1, 5), 1.0);
			var message = pace + ": " + points(result) + " " + List.of(result.moves());
			assertTrue(result.reached(), message);
			double stride = pace == Pace.FASTEST ? chainWalk() : walk(pace);
			assertEquals(stride + (2 + AStarSearch.DIAGONAL_COST) * swim(pace), result.cost(), 1e-9, message);
		}
	}

	@Test
	void aBankCostsTheSameClimbHalfABlockOrOneAndAHalfAboveTheWater() {
		var from = new Point(0, 1, 0);
		var half = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).shape(BlockModelTest.BOTTOM_SLAB, 0, 1, 1);
		var oneAndAHalf = new Grid(0, 4).set(Cell.LIQUID, 0, 1, 0, 0, 1, 0).solid(0, 1, 1, 0, 1, 4)
				.shape(BlockModelTest.BOTTOM_SLAB, 0, 2, 1);
		for (var pace : Pace.values()) {
			var low = search(half, PathRule.ANY, pace, from, new Point(0, 2, 1), 1.0);
			assertEquals(List.of(from, new Point(0, 2, 1)), points(low), pace.toString());
			assertEquals(BANK_CLIMB, low.cost(), 1e-9, pace.toString());
			var high = search(oneAndAHalf, PathRule.ANY, pace, from, new Point(0, 3, 1), 1.0);
			assertEquals(List.of(from, new Point(0, 3, 1)), points(high), pace.toString());
			assertEquals(BANK_CLIMB, high.cost(), 1e-9, pace.toString());
		}
	}

	@Test
	void aStepBeyondTheBankIsPricedAsADryStep() {
		var pond = new Grid(0, -1, 0, 0, 3).set(Cell.LIQUID, 0, 0, 0, 0, 1, 0).solid(0, 1, -1, 0, 2, -1)
				.solid(0, 1, 1, 0, 1, 1).solid(0, 1, 2, 0, 2, 2);
		for (var pace : Pace.values()) {
			var result = search(pond, PathRule.ANY, pace, new Point(0, 1, 0), new Point(0, 3, 2), 1.0);
			var message = pace + ": " + points(result);
			assertEquals(List.of(new Point(0, 1, 0), new Point(0, 2, 1), new Point(0, 3, 2)), points(result), message);
			assertEquals(List.of(PathMove.START, PathMove.STEP_UP, PathMove.STEP_UP), List.of(result.moves()), message);
			assertEquals(BANK_CLIMB + AStarSearch.STEP_UP_COST, result.cost(), 1e-9, message);
		}
	}
}
