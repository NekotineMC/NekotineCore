package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModelTest;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.util.List;
import org.junit.jupiter.api.Test;

class AStarSearchWaterTest extends AStarSearchFixture {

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
	void aDefaultSearchSeesTheSurfaceOfTheDeepestRise() {
		// The head of a body at the surface is one block above its feet
		assertTrue(SwimReach.MAX_RISE + 1 <= AStarPathFinder.DEFAULT_MARGIN);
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
}
