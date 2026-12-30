package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.physics.BlockModel;
import java.util.List;
import org.junit.jupiter.api.Test;

class PathWalkerPostTest extends PathWalkerFixture {

	// Story 7.18: thin posts. The walker aims the points around a post into the gap
	// beside it, reaches them only from that gap, and keeps its movement level
	// there.

	/** A Camion wall's footprint: its column and low arm, over z 0 to 0.75. */
	private static final BlockModel.Footprint WALL = new BlockModel.Footprint(0, 1, 0, 0.75);

	/**
	 * The middle of the gap beside a {@link #FENCE} post, in the block to its -Z
	 * side: {@code BlockModel.postGap} gives {-0.25, 0.075} for it.
	 */
	private static final double FENCE_GAP_MINUS = -0.0875;

	/**
	 * The middle of the gap beside a {@link #WALL} post, in the block to its +Z
	 * side: {@code BlockModel.postGap} gives {1.05, 1.25} for it.
	 */
	private static final double WALL_GAP = 1.15;

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (9,
	 * 0), with the posts already in {@link #posts} standing in its columns.
	 *
	 * @return the A* path straight along the run
	 */
	private Path postsRun() {
		floor(-1, -1, 10, 2);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3] = i;
		}
		return path(xyz);
	}

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (9,
	 * 0), with a {@link #FENCE} post in point {@code p}'s column and air on its +Z
	 * side.
	 *
	 * @param p
	 *            the index of the point standing in the post's column
	 * @return the A* path straight along the run
	 */
	private Path postRun(int p) {
		posts.put(p + " 0 0", FENCE);
		return postsRun();
	}

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (0,
	 * 9), with a {@link #FENCE} post in point {@code p}'s column and air on its +X
	 * side.
	 *
	 * @param p
	 *            the index of the point standing in the post's column
	 * @return the A* path straight along the run
	 */
	private Path postRunZ(int p) {
		floor(-1, -1, 2, 10);
		posts.put("0 0 " + p, FENCE);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3 + 2] = i;
		}
		return path(xyz);
	}

	@Test
	void thePointsAroundAPostAreAimedIntoItsGap() {
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawTo(1, 0), false), movement(body.applied()), "the first point was not a centre");
		// Point 2 is a centre: the aimed run starts with the point before the post.
		body.at(1.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(yawTo(2, 0), false), movement(body.applied()), "aimed before the post run");
		// The point before the post, the post's own, and the one after it: the gap.
		body.at(2.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()),
				"the point before the post was not aimed into its gap");
		body.at(3.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), false), movement(body.applied()),
				"the post's own point was not aimed into its gap");
		body.at(4.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(5.5, FENCE_GAP), false), movement(body.applied()),
				"the point after the post was not aimed into its gap");
		// Past the run: centres again, and the line to the last point is taken.
		body.at(5.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawTo(9, 0), false), movement(body.applied()), "the run past the post never ended");
	}

	@Test
	void anAimedPointIsReachedOnlyFromInsideItsGap() {
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()), "not aimed from the start");
		// In the aimed point's block, but on the post's side of the gap: the cursor
		// stays on it, still driving into the gap.
		body.at(3.2, 0, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()),
				"an aimed point on the post's side was passed");
		// Inside the gap: reached, and the cursor moves to the post's own point.
		body.at(3.5, 0, FENCE_GAP);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), false), movement(body.applied()),
				"an aimed point inside its gap was not reached");
	}

	@Test
	void theKeptMovementLevelSprintsAndJumpsThroughAPostGap() {
		// Past a post the movement is the pace's own: the aimed run changes where the
		// body aims, never how it moves, so the fastest pace still sprints and
		// sprint-jumps into the gap.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.at(2.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), true, true), movement(body.applied()),
				"not sprint-jumping into the gap past a post");
		body.at(3.5, 0, FENCE_GAP);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), true, true), movement(body.applied()),
				"not sprint-jumping in the gap past a post");
	}

	@Test
	void aPostIsAimedOnItsMinusOneSideWhenTheOtherIsBlocked() {
		// The +Z column of the post is blocked: the only side the body passes is -1.
		var walker = walker();
		body.at(2.5, 0, 0.5);
		blocked.add("4 0 1");
		blocked.add("4 1 1");
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the point before the post was not aimed on the open side");
		body.at(3.5, 0, FENCE_GAP_MINUS);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the post's own point was not aimed on the open side");
	}

	@Test
	void aPostIsAimedOnTheSideItsNeighbourPointLeavesOpen() {
		// A wall stands beside the point before the post, on +1: A* passes on -1, so
		// the walker aims the whole run, that point included, on -1.
		var walker = walker();
		body.at(2.5, 0, 0.5);
		posts.put("3 0 1", WALL);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the run was aimed into the wall beside the point before the post");
	}

	@Test
	void aRuleRefusingThePlusOneSideAimsThePostOnTheOther() {
		// The walk's rule, not only the blocks, picks the side.
		var path = postRun(4);
		body.at(2.5, 0, 0.5);
		PathRule refusesPlusOne = (view, x, y, z) -> z != 1;
		var walker = walkWith(refusesPlusOne, path);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"a column the rule refuses was aimed through");
	}

	@Test
	void aRuleBlockingThePlusOneSideAimsThePostOnTheOther() {
		// The same run, blocked by the rule's passage rather than its allows: only the
		// override differs from the test above, and it picks the side the same way.
		var path = postRun(4);
		body.at(2.5, 0, 0.5);
		PathRule blocksPlusOne = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return z == 1 ? Passage.BLOCKED : Passage.DEFAULT;
			}
		};
		var walker = walkWith(blocksPlusOne, path);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"a column the rule blocks was aimed through");
	}

	@Test
	void aPathTurningAtAPostLeavesItUnaimed() {
		// The same fence as the straight run's, but the path turns in its column: A*
		// never turns at a post, so no move has an axis to aim, and the body walks the
		// block centres. A wall along the corner keeps it from lining past them.
		floor(-1, -1, 10, 5);
		posts.put("4 0 0", FENCE);
		solid.add("3 0 1");
		solid.add("3 0 2");
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(path(2, 0, 0, 3, 0, 0, 4, 0, 0, 4, 0, 1, 4, 0, 2, 4, 0, 3));
		walker.tick();
		assertEquals(walking(yawTo(3, 0), false), movement(body.applied()), "a post the path turns at was aimed aside");
	}

	@Test
	void aRunAlongZAimsThePointsAroundAPostAside() {
		// The move runs along z: the band is the x gap, and the aim keeps the centre on
		// z.
		var walker = walker();
		body.at(0.5, 0, 2.5);
		walker.follow(postRunZ(4));
		walker.tick();
		assertEquals(walking(yawToAim(FENCE_GAP, 3.5), false), movement(body.applied()),
				"the point before the post was not aimed across the z run");
		body.at(0.95, 0, 3.5);
		walker.tick();
		assertEquals(walking(yawToAim(FENCE_GAP, 4.5), false), movement(body.applied()),
				"the post's own point was not aimed across the z run");
	}

	@Test
	void twoPostsOneApartShareTheMiddlePointsBand() {
		// A wall at 4 and a fence at 6 both aim point 5: its band is their overlap, the
		// wall's narrower one, and the centres come back after the run.
		posts.put("4 0 0", WALL);
		posts.put("6 0 0", FENCE);
		var walker = walker();
		body.at(4.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(5.5, WALL_GAP), false), movement(body.applied()),
				"the point between two posts did not keep their overlap");
		body.at(5.5, 0, WALL_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(6.5, FENCE_GAP), false), movement(body.applied()),
				"the fence was not aimed in its own gap");
		body.at(6.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(7.5, FENCE_GAP), false), movement(body.applied()),
				"the point after the fence was not aimed");
		body.at(7.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawTo(9, 0), false), movement(body.applied()),
				"the centres did not come back after the run");
	}

	@Test
	void aBandOnAnotherAxisIsReplacedByTheLaterPost() {
		// A fence at (4, 0, 2) aims the run along x into the z gap, then the path turns
		// south at (5, 0, 2) past a fence at (5, 0, 1): the point both posts aim takes
		// the later one's band and axis.
		floor(-1, -1, 10, 5);
		posts.put("4 0 2", FENCE);
		posts.put("5 0 1", FENCE);
		var walker = walker();
		body.at(4.5, 0, 2.5);
		walker.follow(path(0, 0, 2, 1, 0, 2, 2, 0, 2, 3, 0, 2, 4, 0, 2, 5, 0, 2, 5, 0, 1, 5, 0, 0));
		walker.tick();
		assertEquals(walking(yawToAim(5 + FENCE_GAP, 2.5), false), movement(body.applied()),
				"a point aimed on another axis kept the first post's band");
	}

	@Test
	void aBandTooNarrowToPassIsReplacedByTheLaterPost() {
		// A wall beside (6, 0, 1) sends the second post's run to its -1 side, across
		// the first post's +1 band: no room to stand in both, so point 5 takes the
		// later post's band.
		posts.put("4 0 0", FENCE);
		posts.put("6 0 0", FENCE);
		blocked.add("6 0 1");
		var walker = walker();
		body.at(4.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(5.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"bands with no room to pass were intersected anyway");
	}

	@Test
	void noLineEndsAtOrCrossesAnAimedPoint() {
		room();
		posts.put("9 0 5", FENCE);
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(roomPath());
		assertEquals(yawTo(7, 5), headingAfterTick(walker), 1e-3, "the line ran to or past the aimed points");
		// On the point before the post: no line, the body walks into the gap.
		body.at(7.5, 0, 5.5);
		walker.tick();
		assertEquals(walking(yawToAim(8.5, 5 + FENCE_GAP), false), movement(body.applied()),
				"a line was taken from an aimed point");
	}

	// Story 7.16 side job: glass panes and end rods are posts too. A north-south
	// pane is 2/16 wide across x, so a run along z past it is aimed across x.

	/** An east-facing end rod's footprint: full width in x, 4/16 across z. */
	private static final BlockModel.Footprint ROD_EAST = new BlockModel.Footprint(0, 1, 6 / 16.0, 10 / 16.0);

	/**
	 * The middle of the gap beside a {@link #PANE_NS} post, on its +X side:
	 * {@code BlockModel.postGap} gives {0.8625, 1.25} for it.
	 */
	private static final double PANE_GAP = 1.05625;

	/**
	 * The middle of the gap beside an east-facing {@link #ROD_EAST} post, in the
	 * block to its +Z side: {@code BlockModel.postGap} gives {0.925, 1.25} for it,
	 * the same band as {@link #FENCE_GAP}'s.
	 */
	private static final double ROD_GAP = 1.0875;

	/**
	 * Floors the fake world along a 1-wide run at x 0 from z 0 to z 9, with the
	 * posts already in {@link #posts} standing in its column.
	 *
	 * @return the A* path straight along the run
	 */
	private Path zRun() {
		floor(-1, -1, 2, 10);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3 + 2] = i;
		}
		return path(xyz);
	}

	/**
	 * Asserts the {@link #movement} of a walking tick aimed at {@code yaw}, the
	 * heading compared within {@code 1e-3}: a body sitting on the aim line, heading
	 * straight along z, sees the yaw written as a float rounding artefact near 0
	 * where the aim is right; the rest of the movement is compared against
	 * {@link #walking} strictly.
	 */
	private void assertAimedWalking(float yaw, boolean jump, String message) {
		var applied = movement(body.applied());
		assertEquals(yaw, yaw(applied), 1e-3, message);
		var expected = walking(yaw, jump);
		assertEquals(expected.subList(1, expected.size()), applied.subList(1, applied.size()), message);
	}

	@Test
	void aPaneStripAlongZIsAimedIntoItsGap() {
		// Posts at points 3 to 6 of a run along z: every point beside the strip, the
		// strip's own included, aims into the gap on +X.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(zRun());
		walker.tick();
		assertEquals(walking(yawTo(0, 1), false), movement(body.applied()), "the first point was not a centre");
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 2.5), false), movement(body.applied()),
				"the point before the strip was not aimed into its gap");
		body.at(PANE_GAP, 0, 2.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 3.5), false), movement(body.applied()),
				"the strip's first point was not aimed into its gap");
		body.at(PANE_GAP, 0, 3.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 4.5), false), movement(body.applied()),
				"a strip point was not aimed into its gap");
		body.at(PANE_GAP, 0, 4.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 5.5), false), movement(body.applied()),
				"a strip point was not aimed into its gap");
		body.at(PANE_GAP, 0, 5.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 6.5), false), movement(body.applied()),
				"the strip's last point was not aimed into its gap");
		body.at(PANE_GAP, 0, 6.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 7.5), false), movement(body.applied()),
				"the point after the strip was not aimed into its gap");
	}

	@Test
	void aPaneStripAlongZIsAimedOnItsMinusXSideWhenThePlusXIsBlocked() {
		// The +X column beside the strip is blocked: the strip is passed on -X.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		for (int z = 2; z <= 7; z++) {
			blocked.add("1 0 " + z);
			blocked.add("1 1 " + z);
		}
		var walker = walker();
		body.at(0.5, 0, 1.5);
		walker.follow(zRun());
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP_MINUS, 2.5), false), movement(body.applied()),
				"the point before the strip was not aimed on the open side");
		body.at(PANE_GAP_MINUS, 0, 2.5);
		walker.tick();
		// The body is on the aim line: the yaw is a float artefact near 0, so the
		// heading holds within a tolerance, the rest of the movement is exact.
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 3.5), false,
				"the strip's first point was not aimed on the open side");
	}

	@Test
	void aStripIsAimedOnTheSideTheBodyAlreadyStandsOn() {
		// Story 7.16's B7, the Secretariat's window seen from its landing: the hop
		// onto the window aimed the body onto the panes' -X band, and the path walked
		// from there runs along the strip. A fresh copy of that path finds both sides
		// free, and would turn the body to the +X band across the panes, which it
		// cannot cross: driven there, it wedges flush on their west face. The strip is
		// aimed on the side the body stands on.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		var walker = walker();
		body.at(PANE_GAP_MINUS, 0, 2.5);
		walker.follow(zRun());
		walker.tick();
		// The body sits on the aim line: the yaw reads as a float artefact near 0.
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 3.5), false,
				"the strip's first point was not aimed on the side the body stands on");
		body.at(PANE_GAP_MINUS, 0, 3.5);
		walker.tick();
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 4.5), false, "a strip point was aimed across the panes");
	}

	@Test
	void anEastRodAlongItsAxisIsAimedIntoItsGap() {
		// A run along x past an east-facing rod: its band is across z, as a fence's is.
		posts.put("4 0 0", ROD_EAST);
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(3.5, ROD_GAP), false), movement(body.applied()),
				"the point before the rod was not aimed into its gap");
		body.at(3.5, 0, ROD_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, ROD_GAP), false), movement(body.applied()),
				"the rod's own point was not aimed into its gap");
	}

	// Story 7.16 B1: an open trapdoor's leaf edge is a floor. The walker stands on
	// the plate, walks along and drops off it, aims into its band like a post gap,
	// jumps a gap onto it, and steps up onto it.

	@Test
	void aLeafEdgeIsStoodOnAndItsBandIsHeld() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, BlockModel.NORTH);
		leaf(2, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0));
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// Aimed at the middle of the plate's band, z 0.09375, not the cell's centre.
		assertKeys(yawToAim(1.5, 0.09375), false, false, movement(body.applied()));
		// Off the band: the centre holds nothing, so the cursor stays on the first
		// point.
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "reached outside the band");
		// Inside the band: reached, and the cursor moves to the second leaf point.
		body.at(1.5, 0, 0.09);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(2.5, 0.09375), yaw(movement(body.applied())), 0.01, "not on to the second point");
	}

	@Test
	void aRowOfLeafEdgesIsWalkedPointToPoint() {
		solid.add("0 -1 0");
		for (int x = 1; x <= 5; x++) {
			leaf(x, -1, 0, BlockModel.NORTH);
		}
		body.at(1.5, 0, 0.09375);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0));
		body.at(2.5, 0, 0.09375);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "not walking +X along the row");
		// The cursor is on the third point, not past it: the centre of its cell is not
		// its band, so the heading stays on the band's line.
		body.at(3.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "the cursor passed the third point");
	}

	@Test
	void aLeafEdgeAcrossAGapIsJumpedAndLandedOnAtWalkingPace() {
		solid.add("0 -1 0");
		leaf(2, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 0, 0, 2, 0, 0));
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(yawToAim(2.5, 0.09375), false, false, movement(body.applied()));
		// From the take-off edge, 0.3 past the centre: jumped, and not sprinted at
		// WALK.
		body.at(0.6, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "jumped before the take-off edge");
		body.at(0.85, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(yawToAim(2.5, 0.09375), true, false, movement(body.applied()));
		// In the air over the gap, then landed off the band: not reached.
		body.onGround = false;
		body.at(1.5, 0.8, 0.5);
		walker.tick();
		body.onGround = true;
		body.at(2.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "reached off the plate's band");
		// Landed in the band: reached, and the path's last point arrived at.
		body.at(2.5, 0, 0.09);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aBodyDropsOffALeafEdgeOnceLandedOnTheNextPoint() {
		leaf(0, -1, 0, BlockModel.NORTH);
		leaf(1, -1, 0, BlockModel.NORTH);
		solid.add("1 -3 0");
		body.at(0.5, 0, 0.09375);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 1, -2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.09375), yaw(movement(body.applied())), 0.01, "not aimed at the leaf");
		// Inside the band of the first leaf point: the cursor moves to the drop.
		body.at(1.5, 0, 0.09375);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(0, yaw(movement(body.applied())), 0.01, "not turned toward the drop's centre");
		// In the air over the drop, level with it: not reached until it lands.
		body.onGround = false;
		body.at(1.5, -2, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// Landed on the drop's floor: reached and arrived at.
		body.onGround = true;
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aLeafEdgeInAGapOverWaterIsJumpedOntoAtTheCentre() {
		solid.add("0 -1 3");
		solid.add("0 -1 1");
		solid.add("0 -1 0");
		leaf(0, 0, 1, BlockModel.NORTH);
		body.at(0.5, 0, 3.5);
		var walker = walker();
		walker.follow(path(0, 0, 3, 0, 0, 1, 0, 0, 0));
		// No aim onto the landing: its floor is a full block, so the centre.
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "aimed the landing");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped before the take-off edge");
		body.at(0.5, 0, 3.1);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(180, true, false, movement(body.applied()));
		// Over the water, then landed at the centre of the leaf's cell.
		body.onGround = false;
		body.at(0.5, 1, 2.5);
		walker.tick();
		body.onGround = true;
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aBodyStepsUpOntoALeafEdgeAlongItsNormal() {
		solid.add("0 -1 0");
		leaf(0, 0, 0, BlockModel.NORTH);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 1, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(180, true, false, movement(body.applied()));
		// Reached in the plate's band, not at the centre of its cell.
		body.onGround = true;
		body.at(0.5, 1, 0.09);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached in the band on the ledge");
		// Off the band, at the cell's centre: not reached.
		body.at(0.5, 0, 0.5);
		var centre = walker();
		centre.follow(path(0, 0, 0, 0, 1, 0));
		body.at(0.5, 1, 0.5);
		assertEquals(WalkStatus.WALKING, centre.tick(), "reached at the cell's centre, off the band");
	}

	@Test
	void aClimbableEdgeIsNotAimedAtItsPlate() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, BlockModel.NORTH);
		climbable.add("1 -1 0");
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "aimed at a climbable edge's plate");
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached at the block centre");
	}

	@Test
	void aPlateAsThinAlongOneAxisAsTheOtherIsNotAimed() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, 0);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "aimed at a full-box plate");
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached at the block centre");
	}

	// Story 7.23 W1: the block beside a leaf's plate clips its band, the way a
	// post's column narrows the band {@code readTrack} reads, so the body is aimed
	// into the room the plate really has. R1's hedge, in the fake world's units
	// with the map's cell 187 as the fake cell 1: the east-facing trapdoor's plate
	// at 187 9 103 leaves the band 186.75..187.4375 across x; the flowering azalea
	// filling 186 10 103 holds the body's box {@code BlockModel.BODY_HALF_WIDTH}
	// off its face at x 187, so the aim is the 187.36875 R1's body stood on at
	// ticks 3 and 4, not the 187.09 it circled until it was STUCK.

	/**
	 * The hedge's plate: an east-facing leaf against the cell's west face, the bank
	 * one step south of it, and the leaves one cell west, a full height at the
	 * point's own level, under their carpet. The band the plate leaves is x
	 * 0.75..1.4375; the leaves' face at x 1 keeps the centre 0.3 off it, so the
	 * walker aims the middle of 1.3..1.4375 - the map's 187.3..187.4375 - and the
	 * carpet wears them, reading passable, bounds nothing further.
	 */
	@Test
	void aLeafPlateBesideABlockALevelHigherIsAimedInsideTheRoomItLeaves() {
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 0 0");
		partial("0 1 0", WEAR);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3,
				"the band ran into the block beside the plate");
		// On the plate with its box against the leaves: the map's tick 5, where the
		// body was lifted a level and never counted the point. The walk drives it
		// back into the room that is there.
		body.at(1.2, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "a body inside the leaves counted as reached");
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3, "given up on the clipped band");
		// Inside the clipped band, at the point's level: the point is the body's.
		body.at(1.35, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the clipped band does not hold the point");
	}

	@Test
	void aDropOntoALeafPlateIsAimedClearOfTheLedge() {
		// The map's 123 13 104 to 124 10 104: the plate hangs against the side of the
		// ledge, and at its middle, 1.09375, the box still stands on the ledge.
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(-90, false, false, movement(body.applied()));
		// Past the plate's middle and still on the ledge: on, not back.
		body.at(1.15, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "turned back on the ledge");
		body.at(1.36, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the plate does not hold the point");
	}

	@Test
	void aDropOntoALeafPlateAlongZIsAimedClearOfTheLedge() {
		// The ledge on the high side of z, below zero: the plate's south face.
		solid.add("0 2 -3");
		leaf(0, -1, -4, BlockModel.SOUTH);
		var walker = walker();
		walker.follow(path(0, 3, -3, 0, 0, -4));
		body.at(0.4, 3, -2.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// The band from -3.4375 to -3.3, clear of the ledge's face at -3.
		assertEquals(Math.toDegrees(Math.atan2(-0.1, -3.36875 + 2.5)), yaw(movement(body.applied())), 0.01);
	}

	@Test
	void aDropOntoALeafPlateIsAimedClearOfAFloorLevelWithTheLedge() {
		// The ledge is left along x, but the plate hangs under a floor north of it.
		solid.add("0 2 0");
		solid.add("1 2 -1");
		leaf(1, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.36875), yaw(movement(body.applied())), 0.01, "aimed under the floor");
	}

	@Test
	void aBodyDroppingOntoALeafPlateLeavesTheLedgeSlowlyAndBrakesInTheAir() {
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.6, 3, 0.5);
		walker.tick();
		body.applied();
		body.at(0.8, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("forward true"), "slowed down far from the edge");
		body.at(1.05, 3, 0.5);
		walker.tick();
		body.applied();
		body.at(1.28, 3, 0.5);
		walker.tick();
		var edge = movement(body.applied());
		assertTrue(edge.contains("forward false"), "ran off the ledge: " + edge);
		// At rest over the edge, it steps on.
		walker.tick();
		assertTrue(movement(body.applied()).contains("forward true"), "stopped on the ledge");
		body.onGround = false;
		body.at(1.34, 2.9, 0.5);
		walker.tick();
		var falling = movement(body.applied());
		assertTrue(falling.containsAll(List.of("forward false", "backward true")), "no brake in the air: " + falling);
	}

	@Test
	void aStepDownFromASlabOntoALeafPlateIsAimedClearOfTheSlab() {
		// Half a block up: the slab holds the box of the body that has to come down
		// off it.
		partial("0 0 0", SLAB);
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 1, 0, 1, 0, 0));
		body.at(0.5, 0.5, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawTo(0.5, 0.4, 1.36875, 0.5), yaw(movement(body.applied())), 0.01, "aimed on the slab");
	}

	@Test
	void aBodyAtRestOverThePlatesBandStillWalksToItsAim() {
		// Held up there by a floor level with the ledge, beside the drop.
		solid.add("0 2 0");
		solid.add("1 2 1");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(1.36, 3, 0.85);
		walker.tick();
		body.applied();
		walker.tick();
		var keys = movement(body.applied());
		assertTrue(keys.contains("forward true"), "stopped beside the drop: " + keys);
		assertEquals(yawTo(1.36, 0.85, 1.36875, 0.5), yaw(keys), 0.01);
	}

	/** The heading from one spot to another. */
	private static double yawTo(double x, double z, double toX, double toZ) {
		return Math.toDegrees(Math.atan2(-(toX - x), toZ - z));
	}

	@Test
	void aDropOntoALeafPlateOnTheFarSideKeepsItsBand() {
		// Clear of the ledge as it is: 1.90625, the middle of a plate on the far face.
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.EAST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(Math.toDegrees(Math.atan2(-(1.90625 - 0.5), 0.1)), yaw(movement(body.applied())), 0.01);
	}

	@Test
	void aLeafPlateBesideAirKeepsItsBand() {
		// The same plate with nothing beside it: no column bounds the band, and its
		// middle is the plate's own 1.09375 (the map's 187.09).
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.09375, 0.5), yaw(movement(body.applied())), 1e-3, "an empty column clipped the band");
		// The spot the hedge row refused is the point here, band and all.
		body.at(1.05, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the plate's own band does not hold the point");
	}

	@Test
	void aLeafPlateBesideALowFloorIsAimedClearOfIt() {
		// A half slab in the column beside the plate, at the body's level: a body whose
		// box is over it is lifted onto it, a level higher than the point.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		partial("0 0 0", SLAB);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3, "aimed over the slab");
		body.at(1.36, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the room beside the slab does not hold the point");
	}

	@Test
	void aBodyOnALowFloorUnderACeilingDropsOntoTheLeafPlateBesideIt() {
		// The map's 146 10 156: with a ceiling two blocks up, the search leaves the
		// start in the closed trapdoor's own block, level with the plate's point.
		partial("0 0 0", new BlockModel.Reading(BlockModel.Kind.FLOOR, 0.1875, 0.1875, 0));
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0));
		body.at(1.05, 0.1875, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(-90, false, false, movement(body.applied()));
		body.at(1.28, 0.1875, 0.5);
		walker.tick();
		var edge = movement(body.applied());
		assertTrue(edge.contains("forward false"), "ran off the trapdoor: " + edge);
		body.at(1.36, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the plate does not hold the point");
	}

	@Test
	void theFarLeafPlateBesideTheCarpetColumnKeepsItsBand() {
		// The map's 185,11,102: a west-facing leaf against the cell's east face, over
		// its bottom-half twin, with the hedge's carpet one cell east at the point's
		// level. Its band is x 0.5625..1.25 (the map's 185.5625..186.25), the seam of
		// the hop the fastest pace flies off it reads that band, and the carpet leaves
		// it as the plate gives it.
		solid.add("0 -1 1");
		leaf(0, -1, 0, BlockModel.EAST);
		partial("1 0 0", WEAR);
		var walker = walker();
		walker.follow(path(0, 0, 1, 0, 0, 0));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(0.90625, 0.5), yaw(movement(body.applied())), 1e-3,
				"the carpet column clipped the plate's band");
		body.at(1.15, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the band past the plate's face does not hold the point");
	}

	@Test
	void aLeafPlateThinAlongZIsClippedAlongZ() {
		// A leaf against the cell's north face is thin along z: the band z
		// -0.25..0.4375 runs across z, into the cell south of the point's. A full
		// block standing there holds the centre 0.3 off its face at z 0, the same
		// clip the hedge's leaves give the plate nailed west, and the middle of the
		// room left, 0.36875, is the aim.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.NORTH);
		solid.add("1 0 -1");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.36875), yaw(movement(body.applied())), 1e-3,
				"the band ran past the block beside the plate");
		body.at(1.5, 0, 0.25);
		assertEquals(WalkStatus.WALKING, walker.tick(), "a body against the block counted as reached");
		body.at(1.5, 0, 0.35);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the clipped band does not hold the point");
	}

	@Test
	void aLeafPlateBesideABlockOnTheFarSideOfItsBandIsClippedThere() {
		// The plate against the cell's east face: its band x 1.5625..2.25 reaches
		// into the cell east of the point's, where the body's box grazes the block
		// standing there. That neighbour is the clip's high side: the centre is kept
		// under its west face less the box's half width, x 1.7, and the band's middle
		// becomes 1.63125.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.EAST);
		solid.add("2 0 0");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.63125, 0.5), yaw(movement(body.applied())), 1e-3,
				"the band reached into the block beside the plate");
		body.at(1.65, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the band clipped at the block's face does not hold the point");
	}

	@Test
	void aLeafPlateBesideAWallOrAPostIsClippedByIt() {
		// Two neighbours that hold no body at all, in the column west of the hedge's
		// plate: a blocked cell is a wall the box meets at its face on the shared
		// cell line, the clip's x 1.3, and a fence post holds the centre 0.3 off its
		// own east end at x 0.625.
		double[] aims = {1.36875, 1.18125};
		for (int side = 0; side <= 1; side++) {
			clearWorld();
			solid.add("1 -1 1");
			leaf(1, -1, 0, BlockModel.WEST);
			if (side == 0) {
				blocked.add("0 0 0");
			} else {
				posts.put("0 0 0", FENCE);
			}
			var walker = walker();
			walker.follow(path(1, 0, 1, 1, 0, 0));
			body.at(1.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			assertEquals(yawToAim(aims[side], 0.5), yaw(movement(body.applied())), 1e-3,
					"a neighbour beside the plate left the band free: case " + side);
			// The arrival's own writes are the next case's starting point.
			body.applied();
		}
	}

	@Test
	void aLeafPlateBesideABlockAtItsHeadLevelOnlyIsClippedToo() {
		// The column west of the hedge's plate again, its feet cell open and a full
		// block only at the head: the body standing west of x 1.3 pushes its head
		// into that block whatever holds its feet, and the clip reads both cells the
		// body fills.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 1 0");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3,
				"a block at the head level alone left the band free");
		body.at(1.35, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the head-level clip does not hold the point");
	}

	@Test
	void aLeafPlateBesideAPlateOnTheSharedFaceIsClippedByIt() {
		// An open trapdoor in the column west of the hedge's plate: nailed to the
		// face the two cells share, its panel is a wall the body meets there and the
		// band clips at x 1.3 like the leaves'; nailed to the far face, the panel
		// stands where no body aimed at this plate ever reaches, and the footprint's
		// own face 3/16 into the cell leaves the band the plate gave it.
		double[] aims = {1.36875, 1.09375};
		for (int side = 0; side <= 1; side++) {
			clearWorld();
			solid.add("1 -1 1");
			leaf(1, -1, 0, BlockModel.WEST);
			leaf(0, 0, 0, side == 0 ? BlockModel.EAST : BlockModel.WEST);
			var walker = walker();
			walker.follow(path(1, 0, 1, 1, 0, 0));
			body.at(1.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			assertEquals(yawToAim(aims[side], 0.5), yaw(movement(body.applied())), 1e-3,
					"a panel beside the plate clipped the band wrong: case " + side);
			body.applied();
		}
	}

	@Test
	void aPostAimsALeafPointAcrossTheOtherAxisAndReplacesItsBand() {
		// A run along +X: the leaf's plate is against WEST, so its band runs along X,
		// and the post at point 2 aims point 1 across Z. One band per point: the post's
		// replaces the leaf's.
		body.at(0.5, 0, 0.5);
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(postRun(2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, FENCE_GAP), yaw(movement(body.applied())), 0.01,
				"the leaf's band was kept over the post's");
	}
}
