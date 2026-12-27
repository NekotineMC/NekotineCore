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
import java.util.List;
import java.util.Map;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class AStarSearchPostTest extends AStarSearchFixture {

	// Story 7.18: post cells and post moves.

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
		var result = new Search(voidLedge()).between(new Point(0, 1, 0).centre(), new Vector(1.5, 1.0, 1.15));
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
			assertEquals(1, p.y(), "stood on or in the pane strip: " + p);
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
			assertFalse(p.x() == 2 && p.y() != 1, "a path point on or in the pane strip: " + p);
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
			assertEquals(1, p.y(), "stood on or in the bar strip: " + p);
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
			assertFalse(p.x() == 2 && p.y() != 1, "stood on the chain: " + p);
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
			assertEquals(1, p.y(), "stood on or in the chain: " + p);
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
			assertFalse(p.x() == 2 && p.y() != 1, "stood on the lightning rod: " + p);
		}
		var corridor = new Grid(0, 2).post(0, 1, 1, ROD_EAST);
		assertFalse(search(corridor, PathRule.ANY, new Point(0, 1, 0), new Point(0, 1, 2)).reached(),
				"crossed an east-facing lightning rod along z");
	}
}
