package fr.nekotine.core.navigation.astar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.Hop;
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
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

class AStarSearchHopTest extends AStarSearchFixture {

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
			assertTrue(capped.hops()[1].apex() < ParkourReach.APEX - 1e-6, "the cap was not recorded: " + message);
			assertTrue(ParkourReach.seamReaches(ParkourReach.REACH, capped.hops()[1].apex(), 0,
					capped.hops()[1].charged()), "the seam refused a hop it kept: " + message);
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
		assertEquals(ParkourReach.charged(Math.hypot(2, 1), false), stride.hops()[1].charged(), 1e-9,
				"the record's charge: " + points(stride));
		assertEquals(ParkourReach.APEX, stride.hops()[1].apex(), 1e-9, "the record's apex: " + points(stride));
		// A head-hitter's arc is capped, and the record says so: an apex under the free
		// one, which is how a walk refuses a leap no walking body cleared.
		var capped = search(headHitter(1, 2, null), PathRule.ANY, Pace.FASTEST, TAKE_OFF, new Point(0, 1, 4));
		assertTrue(capped.reached(), "not hopped: " + points(capped));
		assertEquals(0.2, capped.hops()[1].apex(), 1e-9, "the room under a block: " + points(capped));
		assertEquals(1.2, capped.hops()[1].charged(), 1e-9, "the charge under a block: " + points(capped));
		var slab = search(headHitter(2, 2, BlockModelTest.TOP_SLAB), PathRule.ANY, Pace.FASTEST, TAKE_OFF,
				new Point(0, 1, 5));
		assertEquals(0.7, slab.hops()[1].apex(), 1e-9, "the room under a top slab: " + points(slab));
		assertEquals(2.2, slab.hops()[1].charged(), 1e-9, "the charge under a top slab: " + points(slab));
		// The hop survives the moves built on it, and they record nothing of their own:
		// a walk out of a landing keeps the take-off's cell free of a stale record.
		var along = search(windowJamb(), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 1));
		assertEquals(List.of(PathMove.START, PathMove.PARKOUR, PathMove.WALK), List.of(along.moves()),
				"wrong moves: " + List.of(along.moves()));
		assertTrue(along.hops()[1].charged() > 0, "the hop's charge was lost on the walk: " + points(along));
		assertTrue(along.hops()[1].apex() > 0, "the hop's apex was lost on the walk: " + points(along));
		assertNull(along.hops()[2], "a walk recorded a hop");
		assertNull(along.hops()[0], "the start recorded a hop");
	}

	@Test
	void aHopRoundAPillarRecordsItsWholeOffset() {
		var beside = search(neoRow(), PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		assertEquals(2.2360679775, beside.hops()[1].charged(), 1e-9, points(beside).toString());
		assertEquals(1.25, beside.hops()[1].apex(), 1e-9, points(beside).toString());
		var far = new Point(4, 1, 2);
		var wide = search(diagonalGap(3, 1).solid(2, 1, 1, 2, 2, 1), PathRule.ANY, Pace.FASTEST, NEO_FROM, far);
		assertEquals(3.1622776602, wide.hops()[1].charged(), 1e-9, points(wide).toString());
		// Nothing over the pillar caps the arc: the body goes round it
		var tall = search(neoRow().solid(2, 3, 1, 2, 3, 1), PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		assertEquals(1.25, tall.hops()[1].apex(), 1e-9, points(tall).toString());
	}

	@Test
	void aHopBesideAPostRecordsTheWayToItsBand() {
		// The body's centre comes 0.25 short of the pane's cell; a sill holds it 0.25
		// inside the cell at the nearest.
		var edge = new Point(3, 2, 2);
		var straight = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge);
		assertEquals(1.25, straight.hops()[1].charged(), 1e-9, points(straight).toString());
		assertEquals(0.7, straight.hops()[1].apex(), 1e-9, points(straight).toString());
		var sill = search(sillWindow(1), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge);
		assertEquals(1.75, sill.hops()[1].charged(), 1e-9, points(sill).toString());
		var landing = new Point(3, 1, 2);
		var pane = diagonalGap(2, 1).post(3, 1, 2, PANE_NS).post(3, 2, 2, PANE_NS);
		var diagonal = search(pane, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, landing);
		assertEquals(1.4860679775, diagonal.hops()[1].charged(), 1e-9, points(diagonal).toString());
		// Along a strip of panes it rubs, and is charged its whole offset
		var open = windowPane(PANE_NS).set(Cell.OPEN, 1, 4, 2, 2, 4, 2);
		var along = search(open, PathRule.ANY, Pace.FASTEST, WINDOW_FROM, new Point(3, 2, 0));
		assertEquals(2.8284271247, along.hops()[1].charged(), 1e-9, points(along).toString());
	}

	@Test
	void aHopRecordsItsPillarAndTheOpenColumnBesideIt() {
		var first = search(neoRow(), PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING);
		assertEquals(new Hop.Pillar(2, 1, 2, 2), first.hops()[1].pillar());
		assertNull(first.hops()[1].band());
		// Beside the landing, which is then the open column
		var second = search(diagonalGap(2, 1).solid(3, 1, 1, 3, 2, 1), PathRule.ANY, Pace.FASTEST, NEO_FROM,
				NEO_LANDING);
		assertEquals(new Hop.Pillar(3, 1, 3, 2), second.hops()[1].pillar());
		// The other way, toward -x and -z
		var back = search(diagonalGap(2, 1).solid(2, 1, 2, 2, 2, 2), PathRule.ANY, Pace.FASTEST, NEO_LANDING, NEO_FROM);
		assertEquals(new Hop.Pillar(2, 2, 2, 1), back.hops()[1].pillar());
		assertNull(search(diagonalGap(2, 1), PathRule.ANY, Pace.FASTEST, NEO_FROM, NEO_LANDING).hops()[1].pillar());
	}

	@Test
	void aHopRecordsTheBandItLandsInOnItsTakeOffsSide() {
		var edge = new Point(3, 2, 2);
		var straight = search(windowPane(PANE_NS), PathRule.ANY, Pace.FASTEST, WINDOW_FROM, edge).hops()[1];
		assertBand(true, 2.75, 3.1375, straight);
		assertNull(straight.pillar());
		var alongX = diagonalGap(2, 1).post(3, 1, 2, PANE_NS).post(3, 2, 2, PANE_NS);
		assertBand(true, 2.75, 3.1375,
				search(alongX, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, new Point(3, 1, 2)).hops()[1]);
		var alongZ = diagonalGap(1, 2).post(2, 1, 3, PANE_EW).post(2, 2, 3, PANE_EW);
		assertBand(false, 2.75, 3.1375,
				search(alongZ, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, new Point(2, 1, 3)).hops()[1]);
		// As far along both axes: across x
		var corner = diagonalGap(2, 2).post(3, 1, 3, FENCE).post(3, 2, 3, FENCE);
		assertBand(true, 2.75, 3.075,
				search(corner, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, new Point(3, 1, 3)).hops()[1]);
		// Toward -x and -z: the pane's high side
		var back = diagonalGap(2, 1).post(1, 1, 1, PANE_NS).post(1, 2, 1, PANE_NS);
		assertBand(true, 1.8625, 2.25,
				search(back, PathRule.ANY, Pace.FASTEST, new Point(3, 1, 2), new Point(1, 1, 1)).hops()[1]);
		var backAlongZ = diagonalGap(1, 2).post(1, 1, 1, PANE_EW).post(1, 2, 1, PANE_EW);
		assertBand(false, 1.8625, 2.25,
				search(backAlongZ, PathRule.ANY, Pace.FASTEST, new Point(2, 1, 3), new Point(1, 1, 1)).hops()[1]);
		var straightBack = gapCorridor(1).post(0, 1, 2, PANE_EW).post(0, 2, 2, PANE_EW);
		assertBand(false, 2.8625, 3.25,
				search(straightBack, PathRule.ANY, Pace.FASTEST, new Point(0, 1, 4), TAKE_OFF).hops()[1]);
	}

	private static void assertBand(boolean acrossX, double from, double to, Hop hop) {
		assertEquals(acrossX, hop.band().acrossX(), hop.toString());
		assertEquals(from, hop.band().from(), 1e-9, hop.toString());
		assertEquals(to, hop.band().to(), 1e-9, hop.toString());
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
			assertEquals(plate.getValue(), result.hops()[1].takeOff(), "wrong plate recorded: " + points(result));
			var back = ParkourReach.takeOffBack(plate.getValue());
			assertEquals(ParkourReach.charged(3 + back, false), result.hops()[1].charged(), 1e-9,
					"wrong charge off " + plate.getKey() + ": " + result.hops()[1].charged());
			assertEquals(wide, points(result).get(1), "wrong landing off " + plate.getKey() + ": " + points(result));
		}
		// The plain block records no plate and the block's own charge.
		var block = search(leafGap(2, 1, null), PathRule.ANY, Pace.FASTEST, LEAF_FROM, new Point(0, 2, 0));
		assertEquals(ParkourReach.TAKE_OFF_BLOCK, block.hops()[1].takeOff(), "the block recorded a plate");
		assertEquals(ParkourReach.charged(3, false), block.hops()[1].charged(), 1e-9, "the block's charge moved");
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
			assertEquals(ParkourReach.TAKE_OFF_FAR_PLATE, result.hops()[1].takeOff(), "wrong plate for " + leaf);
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
	void aHopThreeOutAndUpUnderASlabNeedsALowRiseAndSomethingBehindItsLanding() {
		var low = 3 / 16.0;
		for (var pane : new boolean[]{false, true}) {
			var floor = upUnder(BlockModelTest.TOP_SLAB, 2, low, pane).solid(0, 0, 6, 0, 0, 6);
			assertEquals(List.of(1), parkourJumps(acrossTo(floor, 5)), "3/16 up, a floor behind, pane " + pane);
			var high = upUnder(BlockModelTest.TOP_SLAB, 2, 0.25, pane).solid(0, 0, 6, 0, 0, 6);
			assertEquals(List.of(), parkourJumps(acrossTo(high, 5)), "1/4 up, a floor behind, pane " + pane);
			assertEquals(List.of(), parkourJumps(acrossTo(upUnder(BlockModelTest.TOP_SLAB, 2, low, pane), 5)),
					"air behind, pane " + pane);
			// Neither short nor with more room to rise
			for (double rise : new double[]{low, 0.25}) {
				assertEquals(List.of(1), parkourJumps(acrossTo(upUnder(BlockModelTest.TOP_SLAB, 1, rise, pane), 4)));
				assertEquals(List.of(1), parkourJumps(acrossTo(upUnder(CLOSED_TOP_TRAPDOOR, 2, rise, pane), 5)));
			}
		}
	}

	@Test
	void whatCatchesABodyBehindALandingIsTheSameForTheSearchAndTheWalker() {
		for (int level = 0; level <= 3; level++) {
			for (var catches : List.of(Cell.SOLID, Cell.SCAFFOLD, Cell.POST)) {
				var grid = upUnder(BlockModelTest.TOP_SLAB, 2, 3 / 16.0, false).set(catches, 0, level, 6, 0, level, 6);
				assertEquals(List.of(1), parkourJumps(acrossTo(grid, 5)), catches + " at " + level);
			}
			for (var none : List.of(Cell.LIQUID, Cell.DOOR, Cell.EDGE, Cell.BLOCKED)) {
				var grid = upUnder(BlockModelTest.TOP_SLAB, 2, 3 / 16.0, false).set(none, 0, level, 6, 0, level, 6);
				assertEquals(List.of(), parkourJumps(acrossTo(grid, 5)), none + " at " + level);
			}
		}
	}

	private static final List<BoundingBox> CLOSED_TOP_TRAPDOOR = List.of(new BoundingBox(0, 13 / 16.0, 0, 1, 1, 1));

	/** Over {@code gap} columns, onto a landing {@code up} with air behind it. */
	private static Grid upUnder(List<BoundingBox> ceiling, int gap, double up, boolean besidePane) {
		int z = 3 + gap;
		var grid = headHitter(gap, 2, ceiling).shape(List.of(new BoundingBox(0, 0, 0, 1, up, 1)), 0, 1, z)
				.set(Cell.OPEN, 0, 0, z + 1, 0, 0, z + 1);
		return besidePane ? grid.post(0, 2, z, PANE_EW).post(0, 3, z, PANE_EW) : grid;
	}

	private static AStarSearch.Result acrossTo(Grid grid, int z) {
		return search(grid, PathRule.ANY, Pace.FASTEST, TAKE_OFF, new Point(0, 2, z));
	}

	@Test
	void aCeilingOverAnyColumnOfAHopCapsItAndARungDoesNot() {
		var corner = new Point(2, 1, 2);
		for (int x = 1; x <= 2; x++) {
			for (int z = 1; z <= 2; z++) {
				var grid = diagonalGap(1, 1).solid(x, 3, z, x, 3, z);
				var hop = search(grid, PathRule.ANY, Pace.FASTEST, DIAGONAL_FROM, corner).hops()[1];
				assertEquals(0.2, hop.apex(), 1e-9, "under a ceiling at " + x + ", " + z);
				assertEquals(List.of(), parkourJumps(search(grid, PathRule.ANY, Pace.WALK, DIAGONAL_FROM, corner)),
						"at a walk under a ceiling at " + x + ", " + z);
			}
		}
		var landing = new Point(0, 1, 4);
		for (int z = 2; z <= 4; z++) {
			var grid = gapCorridor(1).solid(0, 3, z, 0, 3, z);
			assertEquals(0.2, search(grid, PathRule.ANY, Pace.FASTEST, TAKE_OFF, landing).hops()[1].apex(), 1e-9,
					"under a ceiling at " + z);
			assertFalse(hops(grid, PathRule.ANY, Pace.WALK, TAKE_OFF, landing), "at a walk under a ceiling at " + z);
		}
		var rung = search(gapCorridor(1).ladder(0, 3, 3, 3, BlockModel.WEST), PathRule.ANY, Pace.WALK, TAKE_OFF,
				landing);
		assertEquals(List.of(1), parkourJumps(rung), points(rung).toString());
		assertEquals(1.25, rung.hops()[1].apex(), 1e-9, "under a rung");
	}

	@Test
	void aCeilingOverALeapOffRungsCapsIt() {
		var from = new Point(0, 1, 2);
		var landing = new Point(0, 1, 4);
		var slab = vineTakeOff().shape(BlockModelTest.TOP_SLAB, 0, 3, 3);
		assertEquals(0.7, search(slab, PathRule.ANY, Pace.FASTEST, from, landing).hops()[1].apex(), 1e-9);
		assertFalse(hops(slab, PathRule.ANY, Pace.WALK, from, landing), "leapt at a walk under a slab");
		var block = vineTakeOff().solid(0, 3, 3, 0, 3, 3);
		assertFalse(hops(block, PathRule.ANY, Pace.FASTEST, from, landing), "leapt under a block");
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
		// gap's columns (AStarSearch#gapAllowed). The block over the head is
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
			assertEquals(Cell.LIQUID, grid.cell(POND_FROM.x(), POND_FROM.y() - 1, 1),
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
		assertEquals(ParkourReach.charged(2 + ParkourReach.FAR_LAND, false), far.hops()[1].charged(), 1e-9);
		var side = search(plateOverShaft(1, 0, LEAF_EAST, true), PathRule.ANY, Pace.WALK, PLATE_FROM, to);
		assertEquals(ParkourReach.charged(2, false), side.hops()[1].charged(), 1e-9);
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
	 * What a post move costs at that pace: a walk, scaled as every walked move is.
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
		// every pace, against the matrix's Climb jump row.
		// A body with nothing to stand on has no spring in it, it climbs the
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
		assertTrue(result.hops()[index].charged() > 0, "no hop was recorded: " + message);
		assertTrue(ParkourReach.reaches(reach, result.hops()[index].apex(), 0, result.hops()[index].charged()),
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
		assertNoNeo(neoRow().solid(3, 1, 1, 3, 2, 1), "two pillars in the row");
		assertNoNeo(neoRow().solid(2, 2, 2, 2, 2, 2), "a pillar whose open column has a block at the head");
		assertNoNeo(
				diagonalGap(2, 1).shape(BlockModelTest.DOOR_NORTH, 2, 1, 1).shape(BlockModelTest.DOOR_NORTH, 2, 2, 1),
				"a leaf");
		assertNoNeo(diagonalGap(2, 1).post(2, 1, 1, FENCE).post(2, 2, 1, FENCE), "a post");
		assertNoNeo(diagonalGap(2, 1).door(BlockModelTest.DOOR_NORTH, 2, 1, 1), "a door");
		var opened = passages(Map.of(new Point(2, 1, 1), Passage.OPEN, new Point(2, 2, 1), Passage.OPEN));
		var through = search(neoRow(), covering(7, 7), opened, NEO_FROM, NEO_LANDING);
		assertEquals(List.of(NEO_FROM, NEO_LANDING), points(through), "a wall the rule opens");
		assertNull(through.hops()[1].pillar(), "a wall the rule opens");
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
