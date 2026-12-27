package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import fr.nekotine.core.navigation.physics.ParkourReach;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

class PathWalkerHopTest extends PathWalkerFixture {

	/** An east-west pane's footprint: full width in x, 2/16 wide across z. */
	private static final BlockModel.Footprint PANE_EW = new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0);

	@Test
	void aHopOffAClippedLeafPlateSeamsFromThePlateStill() {
		// A leap straight off the panel's far end: the plate against the cell's south
		// face holds the body until z 1, so the seam is the plain 0.3, where a full
		// block leaves too. A block at the head of the cell south of the point's clips
		// the band to z 0.7 - and must not move that seam, which reads where the panel
		// ends, not where the body may stand: a body at z 0.75 is short of the seam and
		// holds its run, one on the seam leaps.
		leaf(0, -1, 0, BlockModel.SOUTH);
		floor(0, 3, 0, 3);
		solid.add("0 1 1");
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 0, 0, 3), 1, offAPlate(3, ParkourReach.TAKE_OFF_FAR_PLATE)));
		body.onGround = true;
		body.applied();
		body.at(0.5, 0, 0.75);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the clipped band moved the plate's seam");
		body.at(0.5, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the plate's own seam did not jump");
	}

	// Story 7.16 B2: a parkour hop off both axes, or a straight leap a ceiling
	// caps,
	// is driven as a gap jump is, lined up on its own line, sprinted when its
	// blocks
	// are too far apart for a walking body or a ceiling caps its arc, and refused
	// on
	// the take-off (STUCK) when the body cannot sprint for it.

	/**
	 * A path whose points in {@code hops} are {@link PathMove#PARKOUR} hops, so
	 * described.
	 */
	private record Parkour(Path path, Map<Integer, Hop> hops) implements HintedPathResult {

		/** The hops at those points leave a block, with nothing around. */
		Parkour(Path path, Set<Integer> hops) {
			this(path, hops.stream().collect(Collectors.toMap(i -> i, i -> {
				var from = path.points().get(i - 1);
				var to = path.points().get(i);
				return hop(ParkourReach.charged(Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ()), false),
						ParkourReach.APEX);
			})));
		}

		Parkour(Path path, int index, Hop hop) {
			this(path, Map.of(index, hop));
		}

		@Override
		public Hop getHop(int index) {
			return hops.get(index);
		}

		@Override
		public List<Location> getPoints() {
			return path.getPoints();
		}

		@Override
		public int getNextPointIndex() {
			return 0;
		}

		@Override
		public Location getNextPoint() {
			return path.getNextPoint();
		}

		@Override
		public Location getFinalPoint() {
			return path.getFinalPoint();
		}

		@Override
		public boolean canReachFinalPoint() {
			return path.canReachFinalPoint();
		}

		@Override
		public PathMove getMove(int index) {
			if (index < 0 || index >= path.points().size()) {
				throw new IndexOutOfBoundsException(index);
			}
			return index == 0 ? PathMove.START : hops.containsKey(index) ? PathMove.PARKOUR : PathMove.WALK;
		}
	}

	private static Hop hop(double charged, double apex) {
		return new Hop(charged, apex, ParkourReach.TAKE_OFF_BLOCK, null, null);
	}

	private static Hop offAPlate(double length, int takeOff) {
		return new Hop(ParkourReach.charged(length + ParkourReach.takeOffBack(takeOff), false), ParkourReach.APEX,
				takeOff, null, null);
	}

	/** Its line rubs on the pillar, so it is charged its whole {@code length}. */
	private static Hop roundAPillar(double length, Hop.Pillar pillar) {
		return new Hop(length, ParkourReach.APEX, ParkourReach.TAKE_OFF_BLOCK, null, pillar);
	}

	/** The pillar of the hops from (0,2), in its row; the body passes at (1,3). */
	private static final Hop.Pillar PILLAR = new Hop.Pillar(1, 2, 1, 3);

	/**
	 * Off a block, into the band before a north-south pane in the cells at x 3, or
	 * an east-west one at z 3: the body's centre comes 0.25 short of the cell.
	 */
	private static Hop besideAPane(boolean acrossX, double length) {
		return new Hop(ParkourReach.charged(length + 0.05, false), ParkourReach.APEX, ParkourReach.TAKE_OFF_BLOCK,
				new Hop.Band(acrossX, 2.75, 3.1375), null);
	}

	/** The heading the walker writes from (fromX, fromZ) toward (toX, toZ). */
	private static float headingFrom(double fromX, double fromZ, double toX, double toZ) {
		return (float) Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ)) + 0f;
	}

	/**
	 * The point {@code along} blocks past the centre of the take-off block (fromX,
	 * fromZ), along the hop toward (toX, toZ), as {x, z}.
	 */
	private static double[] seam(int fromX, int fromZ, int toX, int toZ, double along) {
		double length = Math.hypot(toX - fromX, toZ - fromZ);
		return new double[]{fromX + 0.5 + along * (toX - fromX) / length, fromZ + 0.5 + along * (toZ - fromZ) / length};
	}

	/**
	 * A grounded or airborne tick's keys: forward, jump and sprint as asked, no
	 * strafe or backward.
	 */
	private static void assertHopKeys(double yaw, boolean jump, boolean sprint, List<String> movement) {
		assertKeys(yaw, jump, sprint, movement);
		assertFalse(
				movement.contains("backward true") || movement.contains("left true") || movement.contains("right true"),
				"other keys held: " + movement);
	}

	/** A walker following {@code path} from the start block, at {@code pace}. */
	private PathWalker hopWalker(Pace pace, PathResult path) {
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	@Test
	void aTwoOneHopIsWalkedAtWalkingPaceWithItsKeysAndYawPerPhase() {
		// Case 1: (0,0,2) to (2,0,3), PARKOUR at 3, walked at WALK.
		double hop = headingFrom(0.5, 2.5, 2.5, 3.5);
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, false, movement(body.applied()));
		// On the seam, 0.35 block past the take-off centre along the hop: the jump.
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, true, false, movement(body.applied()));
		// In the air over the gap: forward held, jump released, heading on the landing.
		body.onGround = false;
		body.at(1.5, 0.5, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, false, movement(body.applied()));
		body.at(2.5, 0.2, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "reached the landing in the air");
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aTwoOneHopWithNoHintIsAStrideNotALeap() {
		// Case 2: the same points with no hint: a diagonal stride, never a jump.
		var walker = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		assertHopKeys(headingFrom(0.5, 2.5, 2.5, 3.5), false, true, movement(body.applied()));
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aTwoTwoAndAThreeOneHopIsStuckOnTheTakeOffAtWalkingPace() {
		// Case 3: a landing of (2,2) or (3,1) needs sprint, so a walking body stops on
		// the take-off and writes nothing.
		for (var landing : List.of(new int[]{2, 4}, new int[]{3, 3})) {
			var walker = hopWalker(Pace.WALK,
					new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, landing[0], 0, landing[1]), Set.of(3)));
			body.at(0.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, step(walker));
			body.applied();
			body.at(0.5, 0, 2.5);
			assertEquals(WalkStatus.STUCK, step(walker), "a hop to " + landing[0] + "," + landing[1] + " walked");
			assertEquals(NEUTRAL, body.applied());
		}
	}

	@Test
	void aTwoTwoAndAThreeOneHopIsSprintJumpedFromTheSeamAtFastest() {
		// Case 3: at FASTEST the body sprints the run-up and jumps on the seam, its
		// heading the landing's (-45 and -71.56505 degrees).
		for (var landing : List.of(new int[]{2, 4}, new int[]{3, 3})) {
			var walker = hopWalker(Pace.FASTEST,
					new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, landing[0], 0, landing[1]), Set.of(3)));
			body.at(0.5, 0, 1.5);
			step(walker);
			body.at(0.5, 0, 2.5);
			step(walker);
			assertHopKeys(headingFrom(0.5, 2.5, landing[0] + 0.5, landing[1] + 0.5), false, true,
					movement(body.applied()));
			var on = seam(0, 2, landing[0], landing[1], 0.35);
			body.at(on[0], 0, on[1]);
			assertEquals(WalkStatus.WALKING, step(walker));
			assertHopKeys(headingFrom(on[0], on[1], landing[0] + 0.5, landing[1] + 0.5), true, true,
					movement(body.applied()));
		}
	}

	@Test
	void aHopThatNeedsSprintIsStuckForABodyThatCannotSprintAndAWalkableOneIsNot() {
		for (var pace : List.of(Pace.FASTEST, Pace.SPRINT)) {
			body.canSprint = false;
			var walker = hopWalker(pace, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 4), Set.of(3)));
			body.at(0.5, 0, 1.5);
			step(walker);
			body.at(0.5, 0, 2.5);
			assertEquals(WalkStatus.STUCK, step(walker), "a hungry body tried a (2,2) hop at " + pace);
			assertEquals(NEUTRAL, body.applied());
		}
		// The (2,1) hop needs no sprint: the hungry body walks and jumps it on the
		// seam.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, false, movement(body.applied()));
	}

	@Test
	void aSecretariatShapedCappedStraightHopIsStuckAtWalkingPaceAndSprintJumpedFromItsSeam() {
		// A flat 2-block straight leap under a ceiling over its middle column. Walking
		// clears the 2 blocks' distance, so only the ceiling refuses it.
		var points = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4);
		var hop = new Parkour(points, 3, hop(1.2, 0.2));
		blocked.add("0 2 3");
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped leap walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var fastest = hopWalker(Pace.FASTEST, hop);
		body.at(0.5, 0, 1.5);
		step(fastest);
		body.at(0.5, 0, 2.5);
		step(fastest);
		body.at(0.5, 0, 2.85);
		step(fastest);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 3.15);
		assertEquals(WalkStatus.WALKING, step(fastest));
		assertHopKeys(0, true, true, movement(body.applied()));
		// Control: no ceiling, a walking body jumps the same leap without sprint.
		blocked.clear();
		var control = hopWalker(Pace.WALK, new Parkour(points, Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(control);
		body.at(0.5, 0, 2.5);
		step(control);
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(control));
		assertHopKeys(0, true, false, movement(body.applied()));
	}

	@Test
	void aCappedRiseHopIsStuckAtWalkingPaceAndSprintJumpedFromItsSeam() {
		// A rise of one block over a straight 2-block leap, under a ceiling over its
		// middle column: the integer-level stand-in for the Secretariat window jump.
		var points = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 1, 4);
		var hop = new Parkour(points, 3, hop(1.2, 0.2));
		blocked.add("0 2 3");
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped rise walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var fastest = hopWalker(Pace.FASTEST, hop);
		body.at(0.5, 0, 1.5);
		step(fastest);
		body.at(0.5, 0, 2.5);
		step(fastest);
		body.at(0.5, 0, 2.85);
		step(fastest);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 3.15);
		assertEquals(WalkStatus.WALKING, step(fastest));
		assertHopKeys(0, true, true, movement(body.applied()));
		blocked.clear();
		var control = hopWalker(Pace.WALK, new Parkour(points, Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(control);
		body.at(0.5, 0, 2.5);
		step(control);
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(control));
		assertHopKeys(0, true, false, movement(body.applied()));
	}

	@Test
	void aHopIsNotLeapedUntilTheBodyStandsOnItsLine() {
		// Case 6: past the seam but 0.22 block off the line, the body is lined up on
		// the seam and does not jump; on the line it jumps.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		body.applied();
		// 0.32 past the centre along the line, 0.22 to its side.
		body.at(0.688, 0, 2.84);
		assertEquals(WalkStatus.WALKING, step(walker));
		var seam = seam(0, 2, 2, 3, 0.3);
		assertHopKeys(headingFrom(0.688, 2.84, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aRunUpToAHopNeverLinesOntoItsLanding() {
		// Case 7: a line from the run-up must stop at the take-off, never carry over
		// the (1,1) hop to its landing: the body is aimed at the take-off, then the
		// seam.
		floor(0, 0, 1, 3);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3), Set.of(3)));
		body.at(0.5, 0, 0.5);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 1.5);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		// 0.1 block short of the take-off centre: aimed at the seam, not the landing.
		body.at(0.5, 0, 2.4);
		step(walker);
		var seam = seam(0, 2, 1, 3, 0.3);
		assertHopKeys(headingFrom(0.5, 2.4, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 2, 1, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aSprintJumpStopsAtTheTakeOffOfADiagonalLeap() {
		// Case 7: a diagonal run whose next point is a (1,1) hop. From (2.5,2.5) the
		// run's last walked point (5,5) is 4.24 blocks off, under the 5-block reach, so
		// the body does not sprint-jump over the take-off into the hop.
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 1, 0, 1, 2, 0, 2, 3, 0, 3, 4, 0, 4, 5, 0, 5, 6, 0, 6), Set.of(6)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(1.5, 0, 1.5);
		step(walker);
		body.at(2.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(2.5, 2.5, 3.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aLineStopsAtTheTakeOffOfAStraightRunIntoAHop() {
		// Case 7: a straight run of walked points then a (1,1) hop. A line from the run
		// stops at the take-off: its heading stays on the run, not the landing's.
		floor(0, 0, 1, 9);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(
						path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6, 0, 0, 7, 0, 0, 8, 1, 0, 9),
						Set.of(9)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5, 0, 4.0);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 8.5);
		step(walker);
		var seam = seam(0, 8, 1, 9, 0.3);
		assertHopKeys(headingFrom(0.5, 8.5, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 8, 1, 9, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 9.5), true, true, movement(body.applied()));
	}

	@Test
	void aHopsPillarCeilingAndPostsAreNotLookedForInTheBlocks() {
		// The pillar, the column beside it, and a ceiling over each column
		unread.addAll(List.of("1 0 2", "1 1 2", "1 0 3", "1 1 3"));
		for (int x = 0; x <= 2; x++) {
			unread.addAll(List.of(x + " 2 2", x + " 2 3"));
		}
		var hop = new Hop(Math.hypot(2, 1), 0.7, ParkourReach.TAKE_OFF_BLOCK, null, PILLAR);
		hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), 3, hop));
		// The landing's posts and the column the body lands from. Every point's head
		// is asked, for a floor to sneak under
		unread.clear();
		unread.addAll(List.of("3 0 0", "2 -1 0", "2 0 0", "2 1 0", "1 2 0", "2 2 0", "3 2 0"));
		hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0), 2, besideAPane(true, 2)));
	}

	/** Names a hop at point 3, and says nothing of it. */
	private Parkour undescribed() {
		return new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Collections.singletonMap(3, null));
	}

	@Test
	void aPathThatDoesNotDescribeItsHopIsRefused() {
		var walker = walker();
		var refused = assertThrows(IllegalStateException.class, () -> walker.follow(undescribed()));
		assertEquals("path point 3 is a PARKOUR hop with no description", refused.getMessage());
		assertEquals(WalkStatus.IDLE, walker.getStatus());
	}

	@Test
	void aSearchedPathThatDoesNotDescribeItsHopIsNoSilentStuck() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(undescribed());
		assertThrows(IllegalStateException.class, walker::tick);
		assertEquals(WalkStatus.STUCK, walker.getStatus());
		// A walk that has a path keeps it
		var first = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3));
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(first);
		assertEquals(WalkStatus.WALKING, walker.tick());
		walker.walkTo(new Location(world, 2.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(undescribed());
		assertThrows(IllegalStateException.class, walker::tick);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(first, walker.getPath());
	}

	@Test
	void aRefusedPathLeavesTheWalkUnderWay() {
		var walker = walker();
		var first = path(0, 0, 0, 0, 0, 1, 0, 0, 2);
		walker.follow(first);
		assertEquals(WalkStatus.WALKING, step(walker));
		var before = movement(body.applied());
		assertThrows(IllegalStateException.class, () -> walker.follow(undescribed()));
		assertSame(first, walker.getPath());
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(before, movement(body.applied()));
	}

	@Test
	void aNewWalkWhosePathIsRefusedEndsStuckAndDoesNotCarryOnAlongTheOldOne() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		PathRule another = (view, x, y, z) -> true;
		walker.rewalkTo(new Location(world, 2.5, 0, 3.5), finder, another);
		assertEquals(WalkStatus.WALKING, walker.tick());
		finder.searches.getLast().complete(undescribed());
		body.applied();
		assertThrows(IllegalStateException.class, walker::tick);
		assertEquals(WalkStatus.STUCK, walker.getStatus());
		assertEquals(NEUTRAL, body.applied());
		assertEquals(WalkStatus.STUCK, walker.tick());
	}

	@Test
	void aParkourPointOneBlockOffIsWalkedPastItsPost() {
		floor(0, 0, 0, 2);
		posts.put("0 0 1", FENCE);
		for (var band : new Hop.Band[]{null, new Hop.Band(false, 0.75, 1.075)}) {
			var hop = new Hop(0.2, ParkourReach.APEX, ParkourReach.TAKE_OFF_BLOCK, band, null);
			var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2), 1, hop));
			assertEquals(WalkStatus.WALKING, step(walker));
			assertEquals(yawToAim(FENCE_GAP, 1.5), yaw(movement(body.applied())), 1e-3);
		}
	}

	@Test
	void aHopThatFliesOrRisesNothingIsNoHop() {
		for (double none : new double[]{0, -1, Double.NaN}) {
			assertThrows(IllegalArgumentException.class, () -> hop(none, ParkourReach.APEX));
			assertThrows(IllegalArgumentException.class, () -> hop(1.2, none));
		}
	}

	// A hop round a pillar: in the air its heading swings to the column beside the
	// pillar until the body's box has cleared the pillar's face, then aims at the
	// landing again.

	@Test
	void aNeoOnTheTakeOffsRowSwingsPastThePillar() {
		// Case 1: (0,2) to (2,3), PARKOUR at 3, sprinted past the pillar (1,0,2),
		// its side column (1,0,3) open and the corner (2,0,2) open too.
		solid.add("1 0 2");
		double hop = headingFrom(0.5, 2.5, 2.5, 3.5);
		var walker = hopWalker(Pace.SPRINT,
				new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), 3, roundAPillar(Math.hypot(2, 1), PILLAR)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, true, movement(body.applied()));
		// On the seam: the jump, with the landing's heading (B2's jump tick).
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
		// In the air, the box still over the pillar's face: aimed at the side column's
		// centre (1.5, 3.5), not the landing. Forward held, jump released.
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(walker));
		var side = movement(body.applied());
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, true, side);
		assertEquals(-26.565, yaw(side), 0.01, "the side column's heading");
		// Past the pillar's face (centre z over 3.3): aimed at the landing again.
		body.at(1.80, 0.5, 3.40);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.80, 3.40, 2.5, 3.5), false, true, movement(body.applied()));
		body.at(2.5, 0.2, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "reached the landing in the air");
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aNeoTooFarForWalkingIsStuckOnTheTakeOffAndFliesAtSprint() {
		// Case 3: (0,2) to (3,3) is 3.16 blocks off, past the walk's reach: a walking
		// body is stuck on the take-off, and a sprinting one flies the neo.
		solid.add("1 0 2");
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 3, 0, 3), 3, roundAPillar(Math.hypot(3, 1), PILLAR));
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a neo walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(0.5, 2.5, 3.5, 3.5), false, true, movement(body.applied()));
		var on = seam(0, 2, 3, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(on[0], on[1], 3.5, 3.5), true, true, movement(body.applied()));
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, true, movement(body.applied()));
	}

	// Story 7.16's review, W1: the walk replays the search's own reach law with the
	// charge and apex the search recorded for each hinted hop, so it refuses what
	// the
	// search would not have flown at its pace - and keeps the run-up its leap's
	// geometry asks for at a walking pace too.

	/** The hop of case 1, with the record the search keeps for it. */
	private Parkour recordedHop(double charged, double apex) {
		return new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), 3,
				new Hop(charged, apex, ParkourReach.TAKE_OFF_BLOCK, null, PILLAR));
	}

	@Test
	void aHopChargedPastWalkingReachIsStuckOnTheTakeOffAndFlownByASprinter() {
		// The (2,1) hop off the pillar's face rubs it, so its search charged the flight
		// the whole 2.236 block, with no seam credit, and a walking search never offers
		// it. The blocks' centres sit inside the 2.65 block the planar measure used to
		// give a walking body, which flew a hop the law refuses: the charge is what
		// stops the walk on the take-off now, and a sprinting body flies the same one.
		solid.add("1 0 2");
		var hop = recordedHop(Math.hypot(2, 1), ParkourReach.APEX);
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a hop past the walking carry flew at WALK");
		assertEquals(NEUTRAL, body.applied());
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint), "a sprinting body was stopped by the charge");
		var on = seam(0, 2, 2, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertTrue(movement(body.applied()).contains("jump true"), "the recorded hop did not jump on the face");
	}

	@Test
	void aHopChargedInsideWalkingReachFliesAtWalkPaceWhereItsCentresWouldNot() {
		// The same hop banded instead of rubbed: the search charged it 1.95 block -
		// past
		// the walking carry, so a walking search leaves it out, and the record keeps
		// the
		// walk to that word - while a charge of 1.60 is a walking leap, whatever the
		// cells' centres say.
		solid.add("1 0 2");
		var far = hopWalker(Pace.WALK, recordedHop(1.95, ParkourReach.APEX));
		body.at(0.5, 0, 1.5);
		step(far);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(far), "a charge past the walking carry flew at WALK");
		var near = hopWalker(Pace.WALK, recordedHop(1.6, ParkourReach.APEX));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(near));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(near), "a charge inside the walking carry was refused at WALK");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
	}

	@Test
	void aHopRecordedUnderACappedApexIsStuckAtWalkAndFlownAtSprint() {
		// The apex in the record carries the ceiling's word: no walking body was
		// measured clearing a capped arc, at any charge, and a sprinting body flies it
		// with the carry its apex leaves. The charge here is inside the walking reach,
		// so only the apex can stop it.
		var hop = recordedHop(1.6, 0.9);
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped arc walked at WALK");
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint), "a capped arc stopped a sprinting body");
	}

	@Test
	void aCeilingStopsAWalkWhateverTheReachAndASprintByItsReach() {
		var points = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4);
		var walking = hopWalker(Pace.WALK, new Parkour(points, 3, hop(1.2, 1.2)));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walking));
		var sprinting = hopWalker(Pace.SPRINT, new Parkour(points, 3, hop(1.4, 0.2)));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(sprinting));
	}

	@Test
	void aSearchedNeoIsFlownRoundItsPillar() {
		floor(0, 0, 0, 2);
		floor(2, 3, 2, 3);
		solid.addAll(List.of("1 0 2", "1 1 2"));
		var path = searched(Pace.FASTEST, 0, 0, 0, 2, 0, 3);
		assertEquals(PathMove.PARKOUR, path.getMove(3));
		// Charged 2.236, past the 1.85 of a walking body
		var walking = hopWalker(Pace.WALK, path);
		body.at(0.5, 0, 1.5);
		step(walking);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walking));

		var sprinting = hopWalker(Pace.SPRINT, path);
		body.at(0.5, 0, 1.5);
		step(sprinting);
		body.at(0.5, 0, 2.5);
		step(sprinting);
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(sprinting));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
		body.onGround = false;
		body.at(1.2, 0.5, 2.9);
		assertEquals(WalkStatus.WALKING, step(sprinting));
		assertHopKeys(headingFrom(1.2, 2.9, 1.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aSearchedHopBesideAPostIsFlownIntoItsBand() {
		floor(0, 0, 1, 0);
		floor(3, 0, 4, 0);
		posts.put("3 0 0", PANE_NS);
		posts.put("3 1 0", PANE_NS);
		var path = searched(Pace.FASTEST, 0, 0, 0, 3, 0, 0);
		assertEquals(PathMove.PARKOUR, path.getMove(2));
		var walker = hopWalker(Pace.FASTEST, path);
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(-90f, true, true, movement(body.applied()));
		body.onGround = false;
		body.at(2.2, 0.3, 0.2);
		step(walker);
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3);
		body.onGround = true;
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	/**
	 * Floors along z, the take-off at z 1, and an east-west pane at the head of the
	 * landing at {@code z}, or at its feet too.
	 *
	 * @param y
	 *            the landing's feet level
	 */
	private void paneAcross(int y, int z, boolean atItsFeet) {
		clearWorld();
		floor(0, 0, 0, 1);
		solid.add("0 " + (y - 1) + " " + z);
		posts.put("0 " + (y + 1) + " " + z, PANE_EW);
		if (atItsFeet) {
			posts.put("0 " + y + " " + z, PANE_EW);
		}
	}

	/**
	 * Flies the last move of a searched path, a hop beside posts, onto a floor
	 * whose top is at {@code top}.
	 */
	private void assertFlownIntoItsBand(PathWalker walker, HintedPathResult path, double top) {
		int last = path.getPoints().size() - 1;
		assertEquals(PathMove.PARKOUR, path.getMove(last), "not a hop: " + path.getPoints());
		var band = path.getHop(last).band();
		assertNotNull(band);
		var from = path.getPoints().get(last - 1).add(0.5, 0, 0.5);
		var to = path.getPoints().get(last);
		double middle = (band.from() + band.to()) / 2;
		double ax = band.acrossX() ? middle : to.getX() + 0.5;
		double az = band.acrossX() ? to.getZ() + 0.5 : middle;
		double length = Math.hypot(ax - from.getX(), az - from.getZ());
		double ux = (ax - from.getX()) / length;
		double uz = (az - from.getZ()) / length;
		body.onGround = true;
		body.at(from.getX(), from.getY(), from.getZ());
		assertEquals(WalkStatus.WALKING, step(walker), "stuck on the take-off");
		body.at(from.getX() + 0.35 * ux, from.getY(), from.getZ() + 0.35 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the seam");
		body.onGround = false;
		body.at(from.getX() + 0.8 * ux, from.getY() + 0.6, from.getZ() + 0.8 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(ax, az), yaw(movement(body.applied())), 1e-3, "not aimed at the band");
		body.onGround = true;
		body.at(ax, top, az);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aHopDownBesideAPostIsFlownOverWaterOrAPostBesideItsLanding() {
		for (var beside : List.of("water", "a post below")) {
			paneAcross(-1, 4, false);
			if (beside.equals("water")) {
				partial("0 -1 3", new Reading(Kind.LIQUID, 1, 1, 0));
			} else {
				posts.put("0 -2 3", FENCE);
			}
			var path = searched(Pace.FASTEST, 0, 0, 0, 0, -1, 4);
			assertFlownIntoItsBand(hopWalker(Pace.FASTEST, path), path, -1);
		}
	}

	@Test
	void aHopUpBesideAPostIsFlownUnderASlabAndPastARung() {
		paneAcross(1, 3, true);
		partial("0 0 3", SLAB);
		var underneath = new Reading(Kind.FLOOR, 1, 1, 0, 0.5);
		partial("0 2 1", underneath);
		partial("0 2 2", underneath);
		var underSlabs = searched(Pace.FASTEST, 0, 0, 0, 0, 1, 3);
		assertFlownIntoItsBand(hopWalker(Pace.FASTEST, underSlabs), underSlabs, 0.5);

		paneAcross(1, 3, true);
		partial("0 2 2", new Reading(Kind.EDGE, 1, 1, BlockModel.WEST));
		climbable.add("0 2 2");
		var pastARung = searched(Pace.FASTEST, 0, 0, 0, 0, 1, 3);
		assertFlownIntoItsBand(hopWalker(Pace.FASTEST, pastARung), pastARung, 1);
	}

	@Test
	void aHopBesideAPostIsFlownBackOverAStartTheRuleForbids() {
		solid.addAll(List.of("0 -1 0", "1 -1 1", "2 -1 1"));
		posts.put("2 0 1", PANE_NS);
		posts.put("2 1 1", PANE_NS);
		PathRule rule = (view, x, y, z) -> x != 1 || y != 0 || z != 1;
		var path = searched(rule, Pace.FASTEST, 1, 0, 1, 2, 0, 1);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		var finder = new ManualFinder();
		body.at(1.5, 0, 1.5);
		walker.walkTo(new Location(world, 2.5, 0, 1.5), finder, rule);
		finder.searches.getLast().complete(path);
		assertFlownIntoItsBand(walker, path, 0);
	}

	@Test
	void aHopWhoseLineMissesItsPillarIsNotSwungRoundIt() {
		floor(0, 0, 0, 2);
		solid.addAll(List.of("2 0 2", "2 1 2", "2 -1 4"));
		var past = searched(Pace.FASTEST, 0, 0, 0, 2, 0, 4);
		assertEquals(new Hop.Pillar(2, 2, 2, 3), past.getHop(3).pillar());
		assertAimedInTheAir(past, 1.6, 3.2, 2.5, 4.5);

		// The line to the landing's centre would run into this one, not the line to the
		// plate on its near edge
		clearWorld();
		floor(0, 0, 0, 2);
		solid.addAll(List.of("3 0 2", "3 1 2"));
		leaf(3, -1, 3, BlockModel.WEST);
		var ontoAPlate = searched(Pace.FASTEST, 0, 0, 0, 3, 0, 3);
		assertEquals(new Hop.Pillar(3, 2, 3, 3), ontoAPlate.getHop(3).pillar());
		assertAimedInTheAir(ontoAPlate, 1.2, 2.8, 3.09375, 3.5);
	}

	@Test
	void aHopRoundAPillarOntoPostsIsNotSwungIntoThem() {
		// The column beside the pillar is the landing: its centre is in the pane
		floor(0, 0, 0, 2);
		solid.addAll(List.of("1 0 2", "1 1 2", "1 -1 3"));
		posts.put("1 0 3", PANE_NS);
		posts.put("1 1 3", PANE_NS);
		var path = searched(Pace.FASTEST, 0, 0, 0, 1, 0, 3);
		assertEquals(PILLAR, path.getHop(3).pillar());
		assertAimedInTheAir(path, 0.6, 2.9, 1 + PANE_GAP_MINUS, 3.5);
	}

	/** Puts the body over the gap of the hop to point 3. */
	private void assertAimedInTheAir(HintedPathResult path, double x, double z, double aimX, double aimZ) {
		var walker = hopWalker(Pace.FASTEST, path);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.onGround = false;
		// Too slow a step to brake
		body.at(x - 0.05, 0.4, z - 0.05);
		step(walker);
		body.at(x, 0.5, z);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(aimX, aimZ), yaw(movement(body.applied())), 1e-3);
		body.onGround = true;
	}

	@Test
	void aSearchedHopUnderACeilingIsStuckAtWalkAndFlownAtSprint() {
		floor(0, 0, 0, 1);
		floor(0, 3, 0, 3);
		solid.addAll(List.of("0 2 1", "0 2 2"));
		// Charged 1.2, within a walk's reach: only the ceiling stops it
		var path = searched(Pace.FASTEST, 0, 0, 0, 0, 0, 3);
		assertEquals(PathMove.PARKOUR, path.getMove(2));
		var walking = hopWalker(Pace.WALK, path);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.STUCK, step(walking));
		var sprinting = hopWalker(Pace.SPRINT, path);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(sprinting));
	}

	@Test
	void aWalkingNeoIsJumpedOffItsPillarsFaceAndNotFromClearOfIt() {
		// A walking body reaches the (1,1) neo's landing, not the (2,1) one's.
		solid.add("1 0 2");
		var walker = hopWalker(Pace.WALK,
				new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3), 3, roundAPillar(Math.hypot(1, 1), PILLAR)));
		runUpNeoHop(walker);
		var on = seam(0, 2, 1, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 3.5), true, false, movement(body.applied()));
		// A hair back, clear of the face by the contact it is read with: the run-up
		// holds and aims the seam.
		var off = seam(0, 2, 1, 3, 0.1118);
		body.at(off[0], 0, off[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lines = movement(body.applied());
		assertFalse(lines.contains("jump true"), "jumped clear of the pillar's face");
		var seamPoint = seam(0, 2, 1, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(off[0], off[1], seamPoint[0], seamPoint[1]), false, false, lines);
	}

	@Test
	void aDiagonalThatNamesNoPillarIsNeverASwing() {
		// A wall stands where a pillar would
		solid.addAll(List.of("1 0 2", "1 1 2"));
		var points = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3);
		for (var path : List.of(points, new Parkour(points, Set.of(3)))) {
			var walker = hopWalker(Pace.FASTEST, path);
			body.at(0.5, 0, 1.5);
			step(walker);
			body.at(0.5, 0, 2.5);
			step(walker);
			body.onGround = false;
			body.at(1.15, 0.4, 2.85);
			step(walker);
			body.at(1.20, 0.5, 2.90);
			assertEquals(WalkStatus.WALKING, step(walker));
			assertEquals(headingFrom(1.20, 2.90, 2.5, 3.5), yaw(movement(body.applied())), 0.01);
			body.onGround = true;
		}
	}

	@Test
	void aNeoOnTheTakeOffsFileSwingsTheSame() {
		// (0,2) to (1,4) past the pillar (0,3), which no search of the library names: a
		// hop described by hand. The swing is along x here.
		solid.add("0 0 3");
		var walker = hopWalker(Pace.SPRINT, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 4), 3,
				roundAPillar(Math.hypot(1, 2), new Hop.Pillar(0, 3, 1, 3))));
		body.at(0.5, 0, 2.5);
		step(walker);
		var on = seam(0, 2, 1, 4, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 4.5), true, true, movement(body.applied()));
		body.onGround = false;
		body.at(0.85, 0.5, 3.10);
		assertEquals(WalkStatus.WALKING, step(walker));
		var side = movement(body.applied());
		assertHopKeys(headingFrom(0.85, 3.10, 1.5, 3.5), false, true, side);
		assertEquals(-58.40, yaw(side), 0.01, "the side column's heading");
		// Past the pillar's face (centre x over 1.3): aimed at the landing again.
		body.at(1.45, 0.5, 3.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.45, 3.6, 1.5, 4.5), false, true, movement(body.applied()));
	}

	/**
	 * The heading and the other keys of each tick of a run-up, a flight and a walk
	 * on the ground beside the pillar, in blocks from the take-off's centre: along
	 * {@code u}, the way to the pillar, and {@code v}, the way round it. The
	 * landing is {@code length} along and 1 or 2 across.
	 */
	private List<String> roundThePillar(boolean inRow, int su, int sv, int length, int across, int pillarAt) {
		clearWorld();
		int px = inRow ? su * pillarAt : 0;
		int pz = inRow ? 0 : su * pillarAt;
		solid.addAll(List.of(px + " 0 " + pz, px + " 1 " + pz));
		int openX = inRow ? px : sv;
		int openZ = inRow ? sv : pz;
		int x = inRow ? su * length : sv * across;
		int z = inRow ? sv * across : su * length;
		var points = path(inRow ? -su : 0, 0, inRow ? 0 : -su, 0, 0, 0, x, 0, z);
		var walker = hopWalker(Pace.SPRINT,
				new Parkour(points, 2, roundAPillar(Math.hypot(length, across), new Hop.Pillar(px, pz, openX, openZ))));
		var ticks = new ArrayList<String>();
		for (var at : new double[][]{{-0.5, 0, 0}, {-0.05, 0, 0}, {0.1, 0, 0.05}, {0.24, 0, 0.12}, {0.45, 0.42, 0.25},
				{0.7, 0.75, 0.45}, {0.9, 1.0, 0.75}, {1.1, 1.17, 0.85}, {1.35, 1.2, 0.95}, {1.6, 1.1, 1}, {0.6, 0, 0.7},
				{0.6, 0, 0.9}}) {
			body.onGround = at[1] == 0;
			if (length == across && body.onGround && at[0] == 0.6) {
				// Which side of the take-off an equal diagonal leaves by is told along x
				break;
			}
			body.at(0.5 + (inRow ? su * at[0] : sv * at[2]), at[1], 0.5 + (inRow ? sv * at[2] : su * at[0]));
			var status = step(walker);
			var keys = movement(body.applied());
			if (status != WalkStatus.WALKING) {
				ticks.add(status.toString());
				break;
			}
			double yaw = Math.toRadians(yaw(keys));
			double headX = -Math.sin(yaw);
			double headZ = Math.cos(yaw);
			ticks.add(String.format(Locale.ROOT, "%.3f %.3f %s", su * (inRow ? headX : headZ),
					sv * (inRow ? headZ : headX), keys.subList(1, keys.size())).replace("-0.000", "0.000"));
		}
		return ticks;
	}

	@Test
	void aPillarIsSwungRoundTheSameOnEitherAxisAndEitherWay() {
		// Round it, and past one the line misses
		for (var hop : new int[][]{{2, 1, 1}, {1, 1, 1}, {3, 1, 1}, {3, 1, 2}, {2, 2, 2}}) {
			var expected = roundThePillar(true, 1, 1, hop[0], hop[1], hop[2]);
			for (int su : new int[]{1, -1}) {
				for (int sv : new int[]{1, -1}) {
					for (boolean inRow : new boolean[]{true, false}) {
						assertEquals(expected, roundThePillar(inRow, su, sv, hop[0], hop[1], hop[2]),
								"in the row " + inRow + ", signs " + su + " " + sv);
					}
				}
			}
		}
	}

	@Test
	void aHopPastAPillarInTheFileItsLineMissesIsNotSwung() {
		floor(0, 0, 0, 2);
		var past = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 4), 3,
				roundAPillar(Math.hypot(2, 2), new Hop.Pillar(0, 4, 1, 4)));
		assertAimedInTheAir(past, 1.2, 3.6, 2.5, 4.5);
	}

	@Test
	void aNeoBesideATallPillarIsWalkedNotCapped() {
		// W8 (ADV-6, EDG-W6): a (1,1) neo whose pillar stands three blocks high. The
		// ceiling scan must skip the pillar the hop swings round - it reads the block
		// two above the body over a column the search's diagonalHop continues past and
		// the body never flies over. Left unskipped, the 3-high wall caps the arc, the
		// hop is marked as needing sprint, and a walking body (which the search offers
		// this (1,1) neo to) is stopped STUCK on the take-off.
		solid.add("1 0 2"); // the pillar, on the take-off's row
		solid.add("1 1 2");
		solid.add("1 2 2"); // three high: this is the y + 2 cell the ceiling check must skip
		var walker = hopWalker(Pace.WALK,
				new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3), 3, roundAPillar(Math.hypot(1, 1), PILLAR)));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// On the take-off, the cursor on the hop: not capped (the pillar is skipped),
		// so
		// a walking body lines up and walks the hop instead of stopping on the
		// take-off.
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a walking body was refused a (1,1) neo beside a 3-high pillar");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
	}

	// Story 7.16 B4: a body hanging in a climbable column (its feet in the take-off
	// cell, off the ground) takes off the rungs: a climb jump's PARKOUR press is
	// immediate and aimed at the landing, the held keys are forward (sprint as the
	// pace asks), and a hop the body cannot clear from the rungs is STUCK on the
	// take-off, never falling. The take-off cell is (0,1,0), its face NORTH.

	/** A body hanging at (0.5, 1.4, 0.5) in the column, following {@code path}. */
	private PathWalker hangingWalker(Pace pace, PathResult path) {
		body.at(0.5, 1.4, 0.5);
		body.onGround = false;
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	/**
	 * Puts the column (0,1,0) on the fake world: a climbable take-off facing north.
	 */
	private void climbColumn() {
		climbable.add("0 1 0");
		climbFaces.put("0 1 0", BlockModel.NORTH);
	}

	@Test
	void aClimbJumpFliesAtWalkingPaceTwoOutWithItsKeysPerPhase() {
		// Case 1: (0,1,0) to (0,1,2), PARKOUR at 1, walked at WALK from the rungs.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 2), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(0, true, false, movement(body.applied()));
		// In the air, the gap between: forward held, jump released, not reached.
		body.at(0.5, 2.3, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(0, false, false, movement(body.applied()));
		// Grounded on the landing: arrived.
		body.onGround = true;
		body.at(0.5, 1.0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aClimbJumpThreeOutIsSprintJumpedAtSprintAndFastestPace() {
		// Case 2: (0,1,0) to (0,1,3), a sprint pace holds sprint with the jump.
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			climbColumn();
			var walker = hangingWalker(pace, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
			assertEquals(WalkStatus.WALKING, step(walker), pace.toString());
			assertHopKeys(0, true, true, movement(body.applied()));
		}
	}

	@Test
	void aClimbJumpThreeOutIsStuckHangingAtWalkingPace() {
		// Case 3: out of reach at WALK, the body hangs: STUCK on the rungs, keys
		// neutral.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.STUCK, step(walker));
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aClimbJumpThatNeedsSprintIsStuckHangingForABodyThatCannotSprint() {
		// Case 3: a body that cannot sprint refuses a three-out climb jump at FASTEST.
		climbColumn();
		body.canSprint = false;
		var walker = hangingWalker(Pace.FASTEST, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.STUCK, step(walker));
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aCappedClimbJumpIsStuckHangingAtWalkingPace() {
		// Case 3: a ceiling at (0,3,1) caps the two-out leap's arc, hanging at WALK.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 2), 1, hop(1.2, 0.2)));
		assertEquals(WalkStatus.STUCK, step(walker));
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aClimbJumpLandingOneLevelLowerIsPressedAndArrivedOnTheGround() {
		// Case 4: (0,1,0) to (0,0,2): the press is immediate, not repeated in the air,
		// and the landing is reached only once grounded.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 0, 2), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "not pressed off the rungs");
		body.at(0.5, 0.9, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "re-pressed in the air");
		body.onGround = true;
		body.at(0.5, 0.0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aHangingBodyPressesNoClimbJumpWhenNotAClimbJumpOrNotOnTheRungs() {
		// Case 5: three negatives, all walked, no jump pressed and no refusal.
		// (a) An unhinted three-out path while hanging is walked, not leaped.
		climbColumn();
		var plain = hangingWalker(Pace.WALK, path(0, 1, 0, 0, 1, 3));
		assertEquals(WalkStatus.WALKING, step(plain));
		assertFalse(movement(body.applied()).contains("jump true"), "an unhinted path jumped");
		// (b) The hinted path, but no column: the body is not on climbable rungs.
		climbable.clear();
		var noColumn = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(noColumn));
		assertFalse(movement(body.applied()).contains("jump true"), "a climb jump off no column");
		// (c) Feet one level below the take-off cell: the body is not in the column.
		climbColumn();
		body.at(0.5, 0.4, 0.5);
		var below = walker();
		below.setPace(Pace.WALK);
		below.follow(new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(below));
		assertFalse(movement(body.applied()).contains("jump true"), "a climb jump from one level below");
	}

	@Test
	void aHangingBodyOnAPlainClimbStillPressesNorthAndDoesNotJump() {
		// Case 6, the climb regression: hanging, a plain path straight up the column
		// is climbed as before, forward held into the north face, no jump.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, path(0, 1, 0, 0, 2, 0));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "not pressing north");
		assertFalse(movement(body.applied()).contains("jump true"), "a plain climb jumped");
	}

	// Story 7.16 B6a: a parkour hop onto a post cell lands in the band beside the
	// post, on the take-off's side (Package A6 banded the search's landings the
	// same way): its run-up seam, jump tick and air heading aim the band's middle,
	// the landing is only reached and arrived at with the body in the band, and
	// the strip walk handed on from it stays on that side. A walking body still
	// stops, STUCK, on the take-off of a hop it cannot make.

	/**
	 * The middle of the {@link #PANE_NS} band facing the take-off, in cell 3: A6's
	 * side.
	 */
	private static final double PANE_BAND = 3 + PANE_GAP_MINUS;

	/**
	 * The Secretariat's window, flat and aimed: a pane strip of two cells along z
	 * at x 3 (feet and head), the floor under x 0 to 4, and a path that hops the
	 * 2-block straight leap onto the strip's first cell, then walks along it to the
	 * open end. Both sides of the panes are free, so only the hop's band rule can
	 * aim the landing on the take-off's.
	 */
	private void windowStrip() {
		floor(0, -1, 4, 2);
		for (int z = 0; z <= 1; z++) {
			posts.put("3 0 " + z, PANE_NS);
			posts.put("3 1 " + z, PANE_NS);
		}
	}

	private Parkour windowPath() {
		return new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), 2, besideAPane(true, 2));
	}

	@Test
	void aStraightHopOntoAPostCellIsAimedIntoTheBandFacingItsTakeOff() {
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, windowPath());
		// On the take-off: lined up on the seam, which the band's aim still runs
		// straight along x.
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(-90f, yaw(movement(body.applied())), 1e-3, "not lined on the hop's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		// On the seam: the jump.
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(-90f, true, true, movement(body.applied()));
		// In the air: the heading flies to the band's middle, not the cell's centre
		// (which the walk's +1 side would have aimed at instead).
		body.onGround = false;
		body.at(2.2, 0.3, 0.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// Landed in the band: reached, and the strip's own point keeps the body along
		// the panes' take-off side, never past them.
		body.onGround = true;
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a landing in its band was not reached");
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3,
				"the walk handed on from the landing crossed the panes");
		// Past the last pane's end: the hole aims too, and the body walks into it.
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 2.5), yaw(movement(body.applied())), 1e-3,
				"the strip's far end was not aimed on the hop's side");
	}

	@Test
	void aHopLandingIsOnlyReachedAndArrivedAtInsideItsBand() {
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, windowPath());
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = true;
		// On the landing cell but past the pane, on its +X side (x 3.9 clears the
		// pane's box at 3.4375..3.5625, unlike x 3.5 which sits inside it - an
		// unreachable state): east of the band, so not in it, not reached. The heading
		// pulls the body back across the pane into the band.
		body.at(3.9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane reached the landing");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3,
				"a body past the pane was not pulled back into the band");
		// In the band it is reached, and the strip carries the body along it.
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a landing in its band was not reached");
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the strip's second cell in its band was not reached");
		// The last point: standing in its cell east of the pane's box is not arrival.
		body.at(3.9, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the band arrived");
		// And in the band it is.
		body.at(PANE_BAND, 0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	@Test
	void aDiagonalHopOntoAPostCellLinesAndFliesIntoTheBandFacingItsTakeOff() {
		// The (2,1) hop onto the strip's second cell: the band runs across the flight's
		// x, so the seam and the air heading aim the band's middle at (2.94375, 1.5),
		// not the cell's centre at (3.5, 1.5).
		floor(0, -1, 4, 3);
		posts.put("3 0 1", PANE_NS);
		posts.put("3 1 1", PANE_NS);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 1), 2, besideAPane(true, Math.hypot(2, 1))));
		double vx = PANE_BAND - 1.5;
		double vz = 1.5 - 0.5;
		double vl = Math.hypot(vx, vz);
		var seam = new double[]{1.5 + PathWalker.GAP_TAKEOFF * vx / vl, 0.5 + PathWalker.GAP_TAKEOFF * vz / vl};
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(headingFrom(1.5, 0.5, seam[0], seam[1]), yaw(movement(body.applied())), 1e-3,
				"the run-up missed the seam on the band's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the band's seam");
		// The cell centre's old seam is not on this line: the body there is still
		// lining up, short of the new seam.
		double cl = Math.hypot(2, 1);
		body.at(1.5 + PathWalker.GAP_TAKEOFF * 2 / cl, 0, 0.5 + PathWalker.GAP_TAKEOFF * 1 / cl);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped off the cell centre's seam");
		body.at(seam[0], 0, seam[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the band's seam did not jump");
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.4, 0.4, 1.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// The landing is the path's last point: stood in the cell but past the pane, it
		// does not arrive; in the band it does.
		body.onGround = true;
		body.at(3.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane arrived");
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	@Test
	void aHopOntoAPostCellTooWideForItsPaceIsStuckOnTheTakeOffAtWalkingPace() {
		// The refusal of B4 reads the hop, not its landing: a (2,2) diagonal onto a
		// pane cell needs sprint, and a walking body stops, neutral, on its take-off.
		floor(0, -1, 4, 3);
		posts.put("3 0 2", PANE_NS);
		posts.put("3 1 2", PANE_NS);
		var walker = hopWalker(Pace.WALK,
				new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 2), 2, besideAPane(true, Math.hypot(2, 2))));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a walking body took a wide hop onto a post cell");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aDiagonalHopOntoAZsPostCellBandsAcrossZWhereTheFlightDominates() {
		// The window's diagonal as the IT builds it: 2 cells along z, 1 along x, onto
		// a {@link #PANE_EW} strip thin across z. A6 asks the band on the flight's
		// dominant axis, so the landing flies to z 2.94375 (the band's middle, on the
		// take-off's side) with x at the cell's centre - a band across x would be the
		// lesser axis, which is not what the search banded.
		floor(0, -1, 3, 4);
		posts.put("2 0 3", PANE_EW);
		posts.put("2 1 3", PANE_EW);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 1, 0, 1, 2, 0, 3), 2, besideAPane(false, Math.hypot(1, 2))));
		double band = 3 + PANE_GAP_MINUS;
		double vx = 2.5 - 1.5;
		double vz = band - 1.5;
		double vl = Math.hypot(vx, vz);
		var seam = new double[]{1.5 + PathWalker.GAP_TAKEOFF * vx / vl, 1.5 + PathWalker.GAP_TAKEOFF * vz / vl};
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(headingFrom(1.5, 1.5, seam[0], seam[1]), yaw(movement(body.applied())), 1e-3,
				"the run-up missed the seam on the z band's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the band's seam");
		body.at(seam[0], 0, seam[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the band's seam did not jump");
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.0, 0.4, 2.4);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(2.5, band), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// In the cell but past the pane (z 3.5): not arrived. In the band: arrived.
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane arrived");
		body.at(2.5, 0, band);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	// Story 7.16 W6 (review triage): a search started on the take-off can land
	// while the body flies the hop. Adopting it there resumes the new path at the
	// point nearest the body, which past the hop's midpoint lies beyond its
	// landing: the landing is never asked for, and the neo swing and the band or
	// leaf aim it flies are dropped with it. The waited result is adopted on the
	// first grounded tick, the window noSearchStartsInTheAirOverAGap pins for a
	// search to start in.

	@Test
	void aSearchThatLandsInTheAirOverAHopWaitsForTheLanding() {
		// B3's case 1: the neo (0,0,2) to (2,0,3) round the pillar (1,0,2), its
		// side column (1,0,3) open.
		solid.add("1 0 2");
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), 3, roundAPillar(Math.hypot(2, 1), PILLAR));
		// What the search finds for a goal moved north of the landing: round the
		// wall through the side column, which mid-flight reads nearer than the
		// landing, and which carries no hop of its own to swing.
		var around = path(0, 0, 2, 0, 0, 3, 1, 0, 3, 2, 0, 3, 2, 0, 4);
		var finder = new ManualFinder();
		var walker = walker();
		walker.setPace(Pace.SPRINT);
		body.at(0.5, 0, 1.5);
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(hop);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Grounded on the take-off: a goal 2 blocks away searches again.
		walker.walkTo(new Location(world, 2.5, 0, 5.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "no search from the take-off");
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam pressed no jump");
		// In the air, past the hop's midpoint: the search that landed waits, and the
		// heading still swings for the side column.
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		finder.searches.getLast().complete(around);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(hop, walker.getPath(), "a path landed in the air over the hop was adopted");
		var side = movement(body.applied());
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, true, side);
		assertEquals(-26.565, yaw(side), 0.01, "the neo swing was dropped mid-flight");
		// Past the pillar's face: the same hop, aimed at its landing again.
		body.at(1.80, 0.5, 3.40);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(hop, walker.getPath(), "a path landed in the air over the hop was adopted");
		assertHopKeys(headingFrom(1.80, 3.40, 2.5, 3.5), false, true, movement(body.applied()));
		// Landed on the landing: the waited path is adopted there, and resumed
		// after the point nearest the body, (2,0,3).
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(around, walker.getPath(), "the waited path was not adopted on landing");
		assertEquals(0f, yaw(movement(body.applied())), 0.01, "the new path did not resume on (2,0,4)");
		body.at(2.5, 0, 4.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	// Story 7.16 Package C (review W4): a parkour hop's landing is banded on the
	// take-off's side, judged on the landing alone. A block beside the strip's
	// next cell must neither flip the landing to the posts' far side (which would
	// fly the body through them) nor leave it unaimed; and where the landing
	// itself has no take-off-side band, the hop is refused STUCK on the take-off.

	@Test
	void aHopLandingKeepsItsBandWhenTheNextStripsSideCellIsBlocked() {
		// Review W4: {@code (2 0 1)} is the side cell of the walk that follows the
		// hop ({@code (3 0 1)}), not of the landing. A6 measured the landing's band
		// off the landing's own cells, so blocking that neighbour must leave the
		// landing aimed on its take-off's side; the old fold-both-ends rule would
		// instead drop the near band (the neighbour failed it) and aim the landing
		// past the panes.
		windowStrip();
		blocked.add("2 0 1");
		var walker = hopWalker(Pace.FASTEST, windowPath());
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.2, 0.3, 0.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3,
				"a block beside the next strip cell flipped the landing past the panes");
	}

	// Story 7.16 B6b: the arc of a hop onto a leaf's plate flies further
	// than the plate is wide, and the shaft behind the leaf catches
	// nothing, so the flight brakes itself. The room left to the plate's
	// aim is read against the body's own step of the last tick: the
	// forward key gives way to the backward one, and to neither once the
	// body stops gaining. A braking hop keeps the heading of its line,
	// which is the direction it flew. The brake belongs to a plate
	// landing alone: a landing the ground holds, or a leaf nailed along
	// the flight instead of across it, is flown whole; and the band still
	// decides the arrival, so a body carried past the plate is walked
	// back into it.

	/**
	 * The aim of the plate of a leaf in the cell at {@code z}, for a hop running
	 * across z: the middle of the band of centres whose box still overlaps that
	 * plate.
	 */
	private static double plateAim(int z) {
		return z + 3 / 32.0;
	}

	@Test
	void aHopOntoStairsBrakesForTheirHighestTopAsTheSearchCounts() {
		for (double low : new double[]{1, 0.5}) {
			floor(0, 0, 0, 0);
			solid.add("0 -1 3");
			floors.put("0 -1 3", new Reading(Kind.FLOOR, low, 1, 0));
			var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
			body.onGround = true;
			body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
			step(walker);
			body.onGround = false;
			body.at(0.5, 0.2522, 2.42);
			step(walker);
			body.at(0.5, 0.1768, 2.7);
			step(walker);
			var flying = movement(body.applied());
			assertTrue(flying.contains("forward true"),
					"braked over a floor " + low + " high at its lowest: " + flying);
		}
	}

	/**
	 * A hop from (0, 0, 0) over two void cells onto the plate of the leaf at (0,
	 * -1, 3), at {@code pace}.
	 */
	private PathWalker plateHopWalker(Pace pace) {
		floor(0, 0, 0, 0);
		leaf(0, -1, 3, BlockModel.NORTH);
		return hopWalker(pace, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
	}

	@Test
	void aHopOntoALeafPlateBrakesItsArcIntoTheBand() {
		var walker = plateHopWalker(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The take-off aims the plate's band, not its cell's centre, and holds forward.
		assertHopKeys(yawToAim(0.5, plateAim(3)), false, true, movement(body.applied()));
		// The seam: the jump, the forward key still held.
		body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, plateAim(3)), true, true, movement(body.applied()));
		// The flight's first ticks: the plate is further off than a
		// braking arc covers at the body's own speed, so the hop
		// flies whole.
		body.onGround = false;
		body.at(0.5, 0.4, 1.1);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, plateAim(3)), false, true, movement(body.applied()));
		// A step of 0.29 against a room of 0.79: three of them are
		// left to the aim, which is a braking arc, so the air gives
		// the forward key for the backward one.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertTrue(braking.contains("backward true"), "the arc did not brake: " + braking);
		assertFalse(braking.contains("jump true"), "a braking hop jumped again: " + braking);
		assertTrue(braking.contains("sprint true"), "the brake took the sprint off: " + braking);
		// The step no longer gains on the plate: both keys give way
		// and the body falls the rest of the way onto it, with
		// nothing left to slide it off the far edge.
		body.at(0.5, 1.2, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var gliding = movement(body.applied());
		assertFalse(gliding.contains("forward true"), "a gliding hop held forward: " + gliding);
		assertFalse(gliding.contains("backward true"), "the brake did not give way: " + gliding);
		// A gliding body creeps forward as it falls; the brake
		// stays given up rather than rocking the flight between
		// the two keys.
		body.at(0.5, 0.9, 2.34);
		assertEquals(WalkStatus.WALKING, step(walker));
		var creeping = movement(body.applied());
		assertFalse(creeping.contains("forward true"), "the creep steered the body forward: " + creeping);
		assertFalse(creeping.contains("backward true"), "the creep re-armed the brake: " + creeping);
		// Landed past the plate's far edge - the band ends at
		// 3.4375 - the body has overshot the leaf: the walk is not
		// arrived, the ground holds no brake, and the heading
		// pulls it back across the plate.
		body.onGround = true;
		body.at(0.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the plate arrived");
		var pulled = movement(body.applied());
		assertFalse(pulled.contains("backward true"), "a grounded walk held the brake: " + pulled);
		assertEquals(180, Math.abs(yaw(pulled)), 0.01, "overshooting the plate did not pull back: " + pulled);
		// In the band, and only there, the hop is arrived at - and its keys given up.
		body.at(0.5, 0, plateAim(3) + 0.06);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the plate's band did not arrive");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aBrakingHopKeepsTheHeadingOfItsLine() {
		// The (1, 2) diagonal onto the plate of the leaf at (1, -1,
		// 2): the body is off its line, as a braking flight is, so
		// the aim's heading would turn across the plate - and the
		// backward key, held along that heading, would drive the
		// body forward, past its far edge. The brake answers with
		// the line it flew instead.
		floor(0, 0, 0, 0);
		leaf(1, -1, 2, BlockModel.NORTH);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 2), Set.of(1)));
		// The line from the take-off's centre to the aim, which a tick of the sprint's
		// flight travels 0.287 of, 0.243 along z.
		double line = headingFrom(0.5, 0.5, 1.5, plateAim(2));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.67, 0, 0.77);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the diagonal's seam did not jump");
		body.onGround = false;
		body.at(0.82, 0.4, 1.01);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(1.5, plateAim(2)), false, true, movement(body.applied()));
		body.at(1.08, 0.8, 1.25);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(1.5, plateAim(2)), false, true, movement(body.applied()));
		// A step of 0.24 left, 0.60 of them to the aim: braking,
		// and along the line rather than the aim, which would turn
		// the body about as it came level with it.
		body.at(1.25, 1.0, 1.49);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertTrue(braking.contains("backward true"), "the diagonal did not brake: " + braking);
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertEquals(line, yaw(braking), 0.01, "the brake left the hop's line: " + braking);
		assertNotEquals(yawToAim(1.5, plateAim(2)), yaw(braking), 0.01, "the brake kept the aim's turning heading");
	}

	@Test
	void aRunUpAcrossThePlateWaitsForItsLineUp() {
		// Story 7.23's hedge, unit-sized: the plate of the leaf at (0, -1, 1) is
		// nailed to the east, its band ending at x 0.5625, and the body crosses the
		// take-off's seam running west at 0.284 a tick. Times HOP_BRAKE that is 0.88,
		// over the 0.55 left to the band's edge plus the carry's 0.05: the jump waits
		// and the body steers back at its seam.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double ux = (ax - 1.5) / l, uz = (az - 0.5) / l, qx = -uz, qz = ux;
		body.at(1.5, 0, 0.5);
		step(walker);
		// 0.28 past the centre, 0.05 off the line: short of the seam, no press.
		body.at(1.5 + 0.28 * ux - 0.05 * qx, 0, 0.5 + 0.28 * uz - 0.05 * qz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped short of itself");
		// Past the seam and close enough to the line to press, but crossing west at
		// 0.284: the jump waits, forward held, the heading back at the seam the body
		// has just overrun.
		double px = 1.5 + 0.55 * ux + 0.12 * qx, pz = 0.5 + 0.55 * uz + 0.12 * qz;
		body.at(px, 0, pz);
		assertEquals(WalkStatus.WALKING, step(walker));
		var waiting = movement(body.applied());
		assertFalse(waiting.contains("jump true"), "a run-up across the plate pressed its seam");
		assertTrue(waiting.contains("forward true"), "the waiting run-up gave up its keys: " + waiting);
		assertEquals(headingFrom(px, pz, 1.5 + 0.3 * ux, 0.5 + 0.3 * uz), yaw(waiting), 0.01,
				"the wait did not line up on the seam: " + waiting);
	}

	@Test
	void anAlignedRunUpPressesThePlateSeamUnchanged() {
		// The course of aRunUpAcrossThePlateWaitsForItsLineUp, run along the hop's
		// line: the step crosses the plate at 0.12 only, which its brake stops well
		// inside the band, and the jump comes on the seam, aimed at the landing.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double ux = (ax - 1.5) / l, uz = (az - 0.5) / l;
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(1.5 + 0.27 * ux, 0, 0.5 + 0.27 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "an aligned run-up jumped short of the seam");
		body.at(1.5 + 0.51 * ux, 0, 0.5 + 0.51 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "an aligned run-up waited at the seam: " + pressing);
		assertEquals(yawToAim(ax, az), yaw(pressing), 0.01, "the press left the landing's aim: " + pressing);
	}

	@Test
	void aRunUpAcrossThePlateJumpsOnceItsStepIsShed() {
		// The course of aRunUpAcrossThePlateWaitsForItsLineUp, mirrored onto z and
		// run toward the higher side: the plate of the leaf at (1, -1, 1) is nailed
		// to the north, its band ending at z 1.4375.
		floor(0, 0, 0, 0);
		leaf(1, -1, 1, BlockModel.NORTH);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 1), Set.of(1)));
		double ax = 1.5, az = plateAim(1);
		double l = Math.hypot(ax - 0.5, az - 0.5);
		double ux = (ax - 0.5) / l, uz = (az - 0.5) / l, qx = -uz, qz = ux;
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5 + 0.28 * ux - 0.05 * qx, 0, 0.5 + 0.28 * uz - 0.05 * qz);
		assertEquals(WalkStatus.WALKING, step(walker));
		double px = 0.5 + 0.55 * ux + 0.12 * qx, pz = 0.5 + 0.55 * uz + 0.12 * qz;
		body.at(px, 0, pz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "a run-up across the plate pressed its seam");
		// Steered back, the body now crosses at 0.02 a tick: the jump comes.
		body.at(px, 0, pz + 0.02);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "the seam stayed held once the step was shed: " + pressing);
		assertEquals(headingFrom(px, pz + 0.02, ax, az), yaw(pressing), 0.01,
				"the press left the landing's aim: " + pressing);
	}

	@Test
	void aPathAdoptedPastThePlateSeamWaitsForAStepToRead() {
		// A path adopted with the body already on the seam: no step of it is known
		// yet, so the jump waits the one tick that reads it.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double sx = 1.5 + 0.4 * (ax - 1.5) / l, sz = 0.5 + 0.4 * (az - 0.5) / l;
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		body.at(sx, 0, sz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped on a step it never read");
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam stayed held once the step was read");
	}

	@Test
	void aClippedPlateGatesOnItsOwnEdge() {
		// W1's clipped plate: the block beside it holds the aim at 1.36875 off the
		// panel's face at 1.0, but the panel stays where it was - the band's far
		// edge is still plateLo's 0.75. A seam tick crossing at 0.355 bleeds 1.10
		// over the brake's room, inside the 1.31 the plate's edge and the band's
		// carry leave: pressed. Deriving the edge from the clipped aim instead
		// finds 0.975, reads the flight as out of reach, and would hold the seam
		// onto a plate the body is meant to land on.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 0 0");
		partial("0 1 0", WEAR);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(2, 0, 1, 1, 0, 0), Set.of(1)));
		body.at(2.5, 0, 1.5);
		step(walker);
		// Short of the seam.
		body.at(2.365, 0, 1.327);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped short of itself");
		// Past the seam on the line, crossing west at 0.355: a burst-sized step,
		// bled 3.1 times, still short of the plate's edge and its carry.
		body.at(2.01, 0, 1.067);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "the gate answered the clipped aim, not the plate: " + pressing);
		assertEquals(yawToAim(1.36875, 0.5), yaw(pressing), 0.01, "the press left the landing's aim: " + pressing);
	}

	@Test
	void aLeafNailedAlongTheFlightIsFlownWhole() {
		// Story 7.16's pond: the leaf stands against the side of the
		// cell the body walks onto, so its plate is thin along x
		// while the hop runs across z. Flying at it overshoots
		// nothing of the aim, and the flight keeps its keys.
		floor(0, 0, 0, 0);
		leaf(0, -1, 2, BlockModel.WEST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 2), Set.of(1)));
		body.at(0.5, 0, 0.5);
		step(walker);
		// The plate's own aim, x 0.09375, is what the line runs to:
		// the seam sits on it.
		body.at(0.436, 0, 0.814);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		// The body is on the plate's band and within a braking room
		// of it, along an axis the flight does not travel: the hop
		// holds its arc.
		body.at(0.2, 0.9, 2.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.09375, 2.5), false, true, movement(body.applied()));
		body.at(0.12, 0.5, 2.35);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.09375, 2.5), false, true, movement(body.applied()));
	}

	@Test
	void aHopTheGroundHoldsIsFlownWhole() {
		// A landing the floor holds on its own is no plate: its arc
		// is the one Story 7.4 measured, and nothing about it is
		// braked for width. The floor goes on past it: since Story
		// 7.25 a landing with air behind it is braked for.
		floor(0, 0, 0, 0);
		floor(0, 3, 0, 4);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		body.at(0.5, 0.9, 2.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), false, true, movement(body.applied()));
		body.at(0.5, 0.4, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aBodyTooSlowForItsLeapRunsOnOverItsTakeOff() {
		// Story 7.30: it turned on its take-off. The leap from its seam would come
		// down 0.2 short, the one a tick later lands.
		floor(0, 0, 0, 0);
		floor(0, 4, 0, 5);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 0.78);
		step(walker);
		body.at(0.5, 0, 0.81);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 0.954);
		step(walker);
		assertHopKeys(0, true, true, movement(body.applied()));
	}

	@Test
	void aSlowBodyRunsOnForTheHighestTopOfStairs() {
		floor(0, 0, 0, 0);
		solid.add("0 -1 4");
		floors.put("0 -1 4", new Reading(Kind.FLOOR, 0.5, 1, 0));
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 0.78);
		step(walker);
		body.at(0.5, 0, 0.81);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
	}

	@Test
	void aBodyWithNoFloorLeftToRunOnLeaps() {
		floor(0, 0, 0, 0);
		floor(0, 4, 0, 5);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 1.17);
		step(walker);
		body.at(0.5, 0, 1.18);
		step(walker);
		assertHopKeys(0, true, true, movement(body.applied()));
	}

	@Test
	void aBodyOffItsRowLinesUpWhereABlockStandsBesideTheGap() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 3);
		for (boolean blocked : List.of(false, true)) {
			if (blocked) {
				solid.add("1 0 1");
			}
			var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 2), Set.of()));
			body.onGround = true;
			body.at(0.8, 0, 0.6);
			step(walker);
			body.at(0.8, 0, 0.81);
			step(walker);
			assertHopKeys(blocked ? headingFrom(0.8, 0.81, 0.5, 0.8) : headingFrom(0.8, 0.81, 0.5, 2.5), !blocked,
					false, movement(body.applied()));
		}
	}

	/** Flies a sprint's leap from its press, 0.7 past the take-off, at z 0.5. */
	private boolean brakesOnALandingAt(int z) {
		var walker = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, z));
		body.onGround = true;
		body.at(0.5, 0, 1.2);
		step(walker);
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		boolean brakes = false;
		double at = 1.2;
		double stride = 0.48;
		double y = 0;
		for (double rise = 0.42; y + rise > 0; rise = (rise - 0.08) * 0.98) {
			at += stride;
			y += rise;
			body.at(0.5, y, at);
			step(walker);
			var keys = movement(body.applied());
			boolean back = keys.contains("backward true");
			assertNotEquals(back, keys.contains("forward true"), "neither or both keys: " + keys);
			assertTrue(!back || keys.contains("heading 0.0"), "brakes off the hop's line: " + keys);
			brakes |= back;
			stride = stride * (rise == 0.42 ? 0.546 : 0.91)
					+ (back ? -0.0196 : keys.contains("heading 0.0") ? 0.0255 : -0.0255);
		}
		// Where it coasts to, from the landing's centre: its box leaves the block at
		// 0.8.
		assertTrue(!brakes || Math.abs(at + stride * 2 - z - 0.5) < 0.8, "braked to " + at + ", step " + stride);
		return brakes;
	}

	@Test
	void aSprintOntoOneBlockWithAirBehindItBrakes() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 2);
		assertTrue(brakesOnALandingAt(2));
	}

	@Test
	void aHopIsNotBrakedWhereSomethingPastTheLandingCatchesTheBody() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 3);
		assertFalse(brakesOnALandingAt(2), "a floor");
		solid.remove("0 -1 3");
		solid.add("0 -2 3");
		assertFalse(brakesOnALandingAt(2), "a floor one step down");
		solid.remove("0 -2 3");
		solid.add("0 1 3");
		assertFalse(brakesOnALandingAt(2), "a wall");
		solid.remove("0 1 3");
		solid.add("0 -3 3");
		assertTrue(brakesOnALandingAt(2), "a floor too low to step back from");
	}

	/** One tick of a flight, from the last place of the body to this one. */
	private boolean brakes(HintedPathResult path, double fromX, double fromY, double fromZ, double x, double y,
			double z) {
		var walker = hopWalker(Pace.FASTEST, path);
		var takeOff = path.getPoints().get(path.getPoints().size() - 2);
		body.onGround = true;
		body.at(takeOff.getX() + 0.5, 0, takeOff.getZ() + 0.5);
		step(walker);
		body.onGround = false;
		body.at(fromX, fromY, fromZ);
		step(walker);
		body.at(x, y, z);
		assertEquals(WalkStatus.WALKING, step(walker));
		return movement(body.applied()).contains("backward true");
	}

	@Test
	void aHopBesidePostsBrakesOnlyWhereItWouldFlyWellPastThem() {
		// Forward, it comes down at z 3.58, and with no posts coasts on to 4.06
		floor(0, 0, 0, 0);
		floor(0, 3, 0, 3);
		assertTrue(brakes(searched(Pace.FASTEST, 0, 0, 0, 0, 0, 3), 0.5, 1.166, 1.8, 0.5, 1.249, 2));
		posts.put("0 0 3", PANE_EW);
		posts.put("0 1 3", PANE_EW);
		var besideThePane = searched(Pace.FASTEST, 0, 0, 0, 0, 0, 3);
		assertNotNull(besideThePane.getHop(1).band());
		assertFalse(brakes(besideThePane, 0.5, 1.166, 1.8, 0.5, 1.249, 2));
		assertTrue(brakes(besideThePane, 0.5, 1.166, 2, 0.5, 1.249, 2.3), "so fast that it would turn back");
	}

	@Test
	void aHopBesidePostsBrakesTheSameTowardMinusZ() {
		floor(0, 0, 0, 0);
		floor(0, -3, 0, -3);
		posts.put("0 0 -3", PANE_EW);
		posts.put("0 1 -3", PANE_EW);
		var path = searched(Pace.FASTEST, 0, 0, 0, 0, 0, -3);
		assertNotNull(path.getHop(1).band());
		assertFalse(brakes(path, 0.5, 1.166, -0.8, 0.5, 1.249, -1));
		assertTrue(brakes(path, 0.5, 1.166, -1, 0.5, 1.249, -1.3), "so fast that it would turn back");
	}

	@Test
	void aBodyAPillarHoldsIsNotBrakedForThePostsBehindIt() {
		// It slides along the pillar at a sprint, and not at all toward the pane
		floor(0, 0, 0, 2);
		solid.addAll(List.of("1 0 2", "1 1 2", "1 -1 3"));
		posts.put("1 0 3", PANE_NS);
		posts.put("1 1 3", PANE_NS);
		var path = searched(Pace.FASTEST, 0, 0, 0, 1, 0, 3);
		assertEquals(PathMove.PARKOUR, path.getMove(3));
		assertNotNull(path.getHop(3).band());
		assertFalse(brakes(path, 0.7, 0.42, 3.27, 0.7, 0.753, 3.54));
	}

	@Test
	void aHopThatComesDownShortOfTheLandingsCentreIsNotBraked() {
		floor(0, 0, 0, 0);
		floor(0, 5, 0, 5);
		assertFalse(brakesOnALandingAt(5));
	}

	// Story 7.16's review W5: the plate a hop leaves from. A panel nailed to the
	// edge the body came in at loses the floor {@code
	// ParkourReach.NEAR_TAKE_OFF_BACK}
	// before the block's far edge does, so the seam is drawn inside the plate's
	// band - {@code ParkourReachIT}'s W5M runs press the jump at 0.38 to 0.49 of
	// the cell where a block leaves at its 0.8 - and a panel nailed along the line
	// a straight hop runs holds the seam but narrows the band across it, so the
	// heading keeps the band to the seam instead of turning for the landing.

	@Test
	void aHopOffANearLeafPlateJumpsInsideThePlate() {
		// The plate stands against the edge the body entered the cell from: its
		// far edge, 0.1875 into the cell, is where the block's floor ends. The
		// seam sits back by a stride of that last centre still on the panel, so
		// a body at the cell's own centre is past it and leaps; the plain seam
		// would have it walk on 0.3 further, onto the box's last overlap.
		leaf(0, -1, 0, BlockModel.NORTH);
		floor(0, 3, 0, 3);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 0, 0, 3), 1, offAPlate(3, ParkourReach.TAKE_OFF_NEAR_PLATE)));
		body.onGround = true;
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aStraightHopOffASideLeafPlateHoldsItsBandToTheSeam() {
		// The panel runs along the hop: the seam stays the block's, but the band
		// across the line is the plate's own. A body off its middle turns for the
		// landing's centre, and that turn slides the box off the panel before the
		// seam is met; the heading holds the band straight instead, and the jump
		// comes on the plain seam.
		leaf(0, -1, 0, BlockModel.WEST);
		floor(0, 3, 0, 3);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 0, 0, 3), 1, offAPlate(3, ParkourReach.TAKE_OFF_SIDE_PLATE)));
		body.onGround = true;
		body.applied();
		body.at(0.42, 0, 0.4);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lined = movement(body.applied());
		assertFalse(lined.contains("jump true"), "a side plate jumped off its seam: " + lined);
		assertEquals(yawToAim(plateAim(0), 1.4), yaw(lined), 1e-3,
				"the side plate turned for the landing off its band: " + lined);
		body.at(0.42, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the side plate's seam did not jump");
	}

	// Story 7.16 W2 and W3 (review triage): the take-off predicates. A hop counts
	// as
	// taken only where its swing came down - the neo's own side column, with the
	// body's
	// box clear of the take-off block - and a grounded body stands on the block it
	// leaps
	// from only while its box still meets it, so a run-up that skips the seam's
	// window
	// jumps, and a body carried onto its landing walks instead of jumping again.

	/**
	 * The neo of B3's case 1 walked at a sprinting pace: the (2,1) hop (0,0,2) to
	 * (2,0,3) round the pillar (1,0,2), whose side column (1,0,3) is open.
	 */
	private PathWalker neoHopWalker(Pace pace) {
		solid.add("1 0 2");
		return hopWalker(pace,
				new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), 3, roundAPillar(Math.hypot(2, 1), PILLAR)));
	}

	/**
	 * Walks {@code walker} up to the take-off of the (0,0,2) to (2,0,3) hop, the
	 * cursor on its landing.
	 */
	private void runUpNeoHop(PathWalker walker) {
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped off the take-off's centre");
	}

	@Test
	void aSprintStepPastTheTakeOffsEdgeStillJumpsTheHop() {
		// Review W2: a sprint's step is 0.28 block a tick, so the centre can leave the
		// take-off's cell - here 0.54 block along the leap's line, a whole cell over on
		// the
		// run axis - while the body's box still rests on the take-off's edge. It has
		// taken
		// no hop: the cell past a plain diagonal hop's take-off is the void it leaps,
		// and
		// the seam it stands on jumps it.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		// 0.05 block into the next cell on the run axis, 0.1 on the hop's: the box
		// spans
		// x 0.75 to 1.35, still on the take-off block.
		body.at(1.05, 0, 2.6);
		assertEquals(WalkStatus.WALKING, step(walker), "past the take-off's edge refused the hop");
		assertHopKeys(headingFrom(1.05, 2.6, 2.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aBodySetBackIntoTheRunUpCellLinesUpAgainInsteadOfCommitting() {
		// Review W2: the centre's cell is no measure of a hop taken. A body set back
		// (or
		// re-planned) into the cell the run-up came through stands on the take-off's
		// level in a cell that is neither its side column nor the void: it is lined on
		// the seam again, not handed the landing's heading to walk off the edge with.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var on = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(0.5, 1.5, on[0], on[1]), false, true, movement(body.applied()));
	}

	@Test
	void aNeoSwingIsCommittedOnlyWhereTheSwingEnds() {
		// Story 7.16 B3b, the commit W2 narrows: the hop is taken only where its swing
		// comes down - the side column's own ground with the body's box past the plane
		// the
		// pillar stands on. A centre that has crossed into the column while the swing
		// is
		// short of that is still on the run-up: the seam it cannot reach is aimed at,
		// and
		// the landing's heading is not handed it to walk off the take-off with. Once
		// the
		// swing ends there is no seam left: the landing is aimed at and walked, no
		// jump.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		// The centre 0.1 into the side column's cell along the run, 0.2 into it along
		// the
		// swing: 0.7 past the take-off's centre where the swing ends at 0.8, its box
		// from x
		// 0.8 to 1.4 still against the pillar. The line-up holds it there.
		body.at(1.1, 0, 3.2);
		assertEquals(WalkStatus.WALKING, step(walker), "the hop was committed inside the pillar");
		var on = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(1.1, 3.2, on[0], on[1]), false, true, movement(body.applied()));
		// The swing's end: the column's centre, the box clear of the pillar's plane,
		// and
		// the landing ahead is walked.
		body.at(1.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.5, 3.5, 2.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aNeoRunUpAgainstItsPillarJumpsFromTheFaceAndNotFromClearOfIt() {
		// Review W2's pin of the neo run-up: a walking seam is unreachable inside the
		// pillar, so the sprinted neo jumps off the wall's face itself (B3b). Short of
		// the face the body is still lining up, and the jump stays unpressed.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		// A quarter block along the hop's line, from the take-off's centre: the body's
		// box
		// reaches x 1.02, past the pillar's west face, so the face it met bounds the
		// run-up and the sprinted neo is jumped from there.
		var on = seam(0, 2, 2, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
		// The same line a hair back: the box reaches x 0.9, clear of the face by the
		// contact it is read with. Nothing has been met, the run-up holds and aims the
		// seam the walking pace would leap from.
		var off = seam(0, 2, 2, 3, 0.1118);
		body.at(off[0], 0, off[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lines = movement(body.applied());
		assertFalse(lines.contains("jump true"), "jumped clear of the pillar's face");
		var seamPoint = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(off[0], off[1], seamPoint[0], seamPoint[1]), false, true, lines);
	}

	@Test
	void aPathThatTurnsPastItsLandingStaysOnTheHopsSideOfThePosts() {
		windowStrip();
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 2, 0, 1), 2, besideAPane(true, 2)));
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3);
	}

	@Test
	void aBodyGroundedOnItsLandingWalksIntoItsBandAndNeverJumpsAgain() {
		// Review W3: for a straight leap, standing on the take-off's level was the
		// whole
		// test, and the flight's own landing passes it - the leap is 2 blocks, the seam
		// 0.3. A body set down east of the panes (x 3.9 clears their box at 3.4375 to
		// 3.5625), or short of the band's near edge on the floor of the leap, walks
		// into
		// the band instead of sprint-jumping back toward the void column.
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, windowPath());
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		body.onGround = true;
		body.at(3.9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var east = movement(body.applied());
		assertFalse(east.contains("jump true"), "the landing pressed the jump again");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(east), 1e-3,
				"the body east of the panes was not pulled into the band");
		// West of the band's near edge (x 2.75), on the floor of the leap: still the
		// landing's own ground, the take-off's box 1.3 behind it.
		body.at(2.7, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var west = movement(body.applied());
		assertFalse(west.contains("jump true"), "short of the band jumped off the landing");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(west), 1e-3, "a body short of the band was not aimed into it");
	}

	@Test
	void aBodyOnTheBandsFarEdgeIsInsideIt() {
		// Review W3: the pane's band ends exactly where the body's box meets the pane,
		// and
		// a body stood on that edge is in it - the landing is reached, and the strip's
		// next
		// point is flown, rather than the body held out of its own landing by rounding.
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, windowPath());
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.onGround = true;
		// The band's far edge, post.minX less half the body's width, and a hair past
		// it.
		body.at(3 + 7 / 16.0 - BlockModel.BODY_HALF_WIDTH + 1e-9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3,
				"a body on the band's edge did not reach the landing");
	}

	@Test
	void aHungryBodyCarriedOntoALandingItCannotBandWalksIntoItNotStuck() {
		// Review W3: the refusal of a hop the pace cannot make asked only that the body
		// be
		// on the ground, so a hungry body the flight (or a re-plan) set down on the
		// landing
		// outside its band ended STUCK standing on the cell it was aimed at. The
		// take-off
		// it never reached holds no body: it walks back into the band.
		floor(0, -1, 4, 3);
		posts.put("3 0 2", PANE_NS);
		posts.put("3 1 2", PANE_NS);
		var hop = new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 2), 2, besideAPane(true, Math.hypot(2, 2)));
		body.canSprint = false;
		var walker = hopWalker(Pace.FASTEST, hop);
		// Airborne over the take-off: the cursor moves onto the hop out of the body's
		// reach, and the refusal waits for feet on a block.
		body.onGround = false;
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a hungry body was stuck off the take-off");
		// Down on the landing, east of the pane (x 3.9 clears its box) and out of the
		// band: not on the block it leaped from, so walked, not refused.
		body.onGround = true;
		body.at(3.9, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a hungry body was stuck on its landing");
		assertEquals(yawToAim(PANE_BAND, 2.5), yaw(movement(body.applied())), 1e-3,
				"the landing was not aimed into its band");
		// The same body, standing on the take-off's block, is stopped there.
		var onTakeOff = hopWalker(Pace.FASTEST, hop);
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.STUCK, step(onTakeOff), "a hungry body leaped off the take-off");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aHopBrakingForAPlateInWaterKeepsItsBrake() {
		// The braking flight of aHopOntoALeafPlateBrakesItsArcIntoTheBand, the
		// body sunk in two cells of water on the braking ticks: the brake and
		// the glide it settles into keep their own keys, jump not forced over
		// either.
		water.add("0 0 2");
		water.add("0 1 2");
		var walker = plateHopWalker(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the run-up jumped");
		body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		body.at(0.5, 0.4, 1.1);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the flight jumped again");
		// The braking tick, sunk in water: the arc brakes with its keys alone.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertTrue(braking.contains("backward true"), "the arc did not brake: " + braking);
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertFalse(braking.contains("jump true"), "the water forced a jump into the brake: " + braking);
		// The glide that follows, no longer gaining on the aim, in the same
		// water: no key of its own and no held jump.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var gliding = movement(body.applied());
		assertFalse(gliding.contains("backward true"), "a gliding hop still braked: " + gliding);
		assertFalse(gliding.contains("forward true"), "a gliding hop held forward: " + gliding);
		assertFalse(gliding.contains("jump true"), "the water forced a jump into the glide: " + gliding);
	}

	@Test
	void aParkourLandingPastTheCursorIsNotTakenForAStray() {
		// The flight of Story 7.9 driven rather than placed (review W3): a walk to
		// a goal presses its seam, flies the hop, and comes down stood past the
		// cursor it leapt from. The corridor the straying reads covers the flight,
		// so the finder is not asked for the landing it drove.
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 2.5, 0, 4.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3, 2, 0, 4), Set.of(3)));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the run to the seam was given up");
		assertEquals(1, finder.searches.size(), "the body on the take-off's row read as a stray");
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the seam tick was given up");
		body.onGround = false;
		body.at(1.5, 0.5, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker), "the flight was given up");
		assertEquals(1, finder.searches.size(), "a hop's flight read as a stray");
		// Stood on the landing, past every point its cursor had reached.
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the landing was given up");
		assertEquals(1, finder.searches.size(), "a parkour landing past the cursor re-searched");
	}

	// Story 7.24: a body that comes onto a take-off from the landing's side stands
	// past the seam while it still moves away from the landing. It goes back to
	// the block's centre and runs up, once, before it leaps; and a leap that comes
	// down short three times in one walk to a goal ends it.

	@Test
	void aBodyMovingAwayFromItsLandingGoesBackToTheCentreAndRunsUp() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		// In from over the gap, up a ladder there: it comes down past the seam.
		body.onGround = false;
		body.at(0.5, 0.3, 3.05);
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "leapt while moving away");
		// Short of the seam, short of the centre: still going back.
		body.at(0.5, 0, 2.6);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "turned before the centre");
		// Level with the centre: the run-up, then the press where every run-up's is.
		body.at(0.5, 0, 2.48);
		step(walker);
		assertEquals(walking(0f, false, true), movement(body.applied()), "did not run up from the centre");
		body.at(0.5, 0, 2.5 + PathWalker.GAP_TAKEOFF - 0.05);
		step(walker);
		assertEquals(walking(0f, false, true), movement(body.applied()), "leapt short of the seam");
		// Knocked back a hair past the seam: it went back once already, and leaps.
		body.at(0.5, 0, 2.95);
		body.onGround = false;
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.9);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "went back twice on one take-off");
	}

	/** A heading straight back reads -180 or 180: both are written as 180. */
	private static List<String> headingBack(List<String> movement) {
		return movement.stream().map(c -> c.equals("heading -180.0") ? "heading 180.0" : c).toList();
	}

	@Test
	void aBodyAtRestPastTheSeamLeapsAtOnce() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		body.at(0.5, 0, 2.9);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "a new path held the press");
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "a body at rest held the press");
	}

	@Test
	void aBodyMovingBackOnALeafPlateHoldsItsPressAndStaysThere() {
		// The plate stands on the take-off's far edge: behind it the cell has no floor
		// to go back on.
		leaf(0, -1, 0, BlockModel.SOUTH);
		var walker = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, 3));
		body.at(0.5, 0, 1.0);
		step(walker);
		body.at(0.5, 0, 0.95);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false, true), movement(body.applied()), "not held in place while moving back");
		body.at(0.5, 0, 0.96);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "held once it moved back no longer");
	}

	/** Leaps the gap and comes down six blocks under it. */
	private WalkStatus missTheGap(PathWalker walker) {
		leapTheGap(walker);
		body.onGround = true;
		body.at(0.5, -6, 4.2);
		return step(walker);
	}

	@Test
	void theThirdMissOfOneLeapEndsTheWalkStuck() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss < PathWalker.LEAP_TRIES; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker), "given up on miss " + miss);
			assertEquals(miss + 1, finder.searches.size(), "miss " + miss + " was not searched again");
			finder.searches.getLast().complete(gapPath(2));
		}
		assertEquals(WalkStatus.STUCK, missTheGap(walker), "missed three times and still walking");
		assertEquals(NEUTRAL, movement(body.applied()), "keys left held");
		assertEquals(PathWalker.LEAP_TRIES, finder.searches.size(), "the last miss was searched again");
	}

	@Test
	void aMissCountsWhenANewPathLandsWithTheBody() {
		// The goal moves on every try, and its answer lands in the flight: a path that
		// goes on over the very block the body falls to. Read against that path the
		// body would be on its way, not down short.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		int far = 7;
		for (int miss = 1; miss <= PathWalker.LEAP_TRIES; miss++) {
			body.onGround = true;
			body.at(0.5, 0, 2.4);
			step(walker);
			walker.walkTo(new Location(world, 0.5, 0, 0.5 + (far += 2)), finder, PathRule.ANY);
			leapTheGap(walker);
			finder.searches.getLast().complete(path(0, -6, 4, 0, -6, 3, 0, -6, 2));
			body.onGround = true;
			body.at(0.5, -6, 4.2);
			assertEquals(miss < PathWalker.LEAP_TRIES ? WalkStatus.WALKING : WalkStatus.STUCK, step(walker),
					"miss " + miss + " under a moving goal");
			if (miss < PathWalker.LEAP_TRIES) {
				walker.walkTo(new Location(world, 0.5, 0, 0.5 + (far += 2)), finder, PathRule.ANY);
				finder.searches.getLast().complete(gapPath(2));
			}
		}
	}

	@Test
	void aLandedLeapForgetsItsMisses() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss <= 2; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker));
			finder.searches.getLast().complete(gapPath(2));
		}
		leapTheGap(walker);
		body.onGround = true;
		body.at(0.5, 0, 5.3);
		assertEquals(WalkStatus.WALKING, step(walker), "the landing ended the walk");
		// Back over the same gap for a goal that moved: a third miss, the first since.
		walker.walkTo(new Location(world, 0.5, 0, 9.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gapPath(2));
		assertEquals(WalkStatus.WALKING, missTheGap(walker), "a landed leap kept its misses");
	}

	@Test
	void aNewWalkForgetsTheMissesOfTheLast() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss <= 2; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker));
			finder.searches.getLast().complete(gapPath(2));
		}
		walker.stop();
		walkOverTheGap(walker);
		assertEquals(WalkStatus.WALKING, missTheGap(walker), "a new walk kept the last one's misses");
	}

	@Test
	void aBodyCarriedOffItsLeapHasNotMissedIt() {
		// Teleported out of the flight, ten blocks aside: a stray, searched for again,
		// however often it happens.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
			leapTheGap(walker);
			body.onGround = true;
			body.at(10.5, -6, 4.2);
			assertEquals(WalkStatus.WALKING, step(walker), "teleport " + i + " was counted as a miss");
			assertEquals(i + 1, finder.searches.size(), "teleport " + i + " was not searched again");
			finder.searches.getLast().complete(gapPath(2));
		}
	}

	@Test
	void aBodyDownOnItsPathPastTheLandingHasNotMissedIt() {
		// The path drops on past the landing: a leap too long for it comes down where
		// the walk goes anyway.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		walker.stop();
		walker.walkTo(new Location(world, 0.5, -3, 7.5), finder, PathRule.ANY);
		for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
			finder.searches.getLast().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5, 0, -3, 6, 0, -3, 7));
			leapTheGap(walker);
			body.at(0.5, 0.2, 5.3);
			step(walker);
			body.onGround = true;
			body.at(0.5, -3, 6.5);
			assertEquals(WalkStatus.WALKING, step(walker), "coming down on the path " + i + " times ended the walk");
			// Round again for a goal that moved.
			walker.walkTo(new Location(world, 0.5, -3, 7.5 + 2 * i), finder, PathRule.ANY);
		}
	}

	@Test
	void aPathAdoptedWhileTheBodyMovesAwayDoesNotReleaseTheLeap() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		// The goal moves while the body stands: a search starts, and is still running.
		walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "the moved goal was not searched");
		body.onGround = false;
		body.at(0.5, 0.3, 3.1);
		step(walker);
		// Its answer is adopted on the very tick the body is due to leap, still moving
		// away.
		body.at(0.5, 0.1, 3.05);
		step(walker);
		finder.searches.getLast().complete(gapPath(2));
		body.onGround = true;
		body.at(0.5, 0, 2.95);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())),
				"a new path forgot the body moved away");
	}

	@Test
	void aBodyStoppedOnItsWayBackLeapsFromThere() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		body.onGround = false;
		body.at(0.5, 0.3, 3.05);
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.95);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "did not go back");
		// Someone stands on the centre: the body gets no further.
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "pushed on against what stops it");
	}

	@Test
	void aBodyPushedInItsLeapHasNotMissedIt() {
		// A hit in flight throws the body back, and a short teleport puts it a block
		// aside: it comes down under the gap, near its leap, and neither is a miss.
		for (boolean hit : new boolean[]{true, false}) {
			var walker = walker();
			body.onGround = true;
			var finder = walkOverTheGap(walker);
			for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
				leapTheGap(walker);
				if (hit) {
					body.at(0.5, 0.6, 3.8);
					step(walker);
				}
				body.onGround = true;
				body.at(hit ? 0.5 : 2.5, -6, hit ? 3.5 : 4.2);
				assertEquals(WalkStatus.WALKING, step(walker), (hit ? "hit " : "teleport ") + i + " was a miss");
				assertEquals(i + 1, finder.searches.size(), "not searched again");
				finder.searches.getLast().complete(gapPath(2));
			}
		}
	}

	// Story 7.22: the last tick a leap may be pressed on, and the seam of a plate
	// whose aim a post took over.

	/** The walker on the run-up of {@link #gapPath}, falling to its take-off. */
	private PathWalker fallingToTheTakeOff(int gap, double z) {
		var walker = paced(Pace.FASTEST, gapPath(gap));
		body.at(0.5, 0, 2.5);
		walker.tick();
		body.onGround = false;
		body.at(0.5, 0.04, z);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped in the air");
		body.onGround = true;
		return walker;
	}

	@Test
	void aBodyWhoseLastStepLeftTheTakeOffStillJumpsTheGap() {
		// The map's 103 16 146: down half a block onto the take-off at a run, the box
		// is off the block on the only tick with the ground flag set.
		var walker = fallingToTheTakeOff(3, 3.166);
		body.at(0.5, 0, 3.361);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the last tick to jump on was not used");
		// One tick later the block is gone from under the step before too.
		body.at(0.5, 0, 3.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped a step past the block");
	}

	@Test
	void aBodyOverTheLandingDoesNotJumpFromTheBlockItsStepLeft() {
		var walker = fallingToTheTakeOff(1, 3.25);
		body.at(0.5, 0, 3.75);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped with the box over the landing");
	}

	@Test
	void aBodyTeleportedOffTheTakeOffDoesNotJump() {
		var walker = fallingToTheTakeOff(3, 2.7);
		body.at(0.5, 0, 3.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped where a teleport put it down");
	}

	@Test
	void aBodyThatStartsPastTheTakeOffDoesNotJump() {
		body.at(0.5, 0, 3.4);
		var walker = paced(Pace.FASTEST, gapPath(3));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped with no step before");
	}

	@Test
	void aBodyWhoseLastStepLeftTheTakeOffOfADiagonalHopDoesNotJump() {
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		body.onGround = false;
		body.at(1.15, 0.04, 2.825);
		step(walker);
		body.onGround = true;
		// On the hop's line and past its seam, the box off the block along x.
		body.at(1.4, 0, 2.95);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "a diagonal hop left from past its block");
	}

	@Test
	void aNearLeafPlateAPostAimsAsideIsStillJumpedFromInsideThePlate() {
		// The map's 188 10 101: a post by the point before the plate aims both beside
		// it, across the walk. The panel still ends 0.1875 into its cell.
		floor(0, 0, 0, 1);
		posts.put("0 0 1", FENCE);
		leaf(0, -1, 2, BlockModel.NORTH);
		floor(0, 5, 0, 5);
		var walker = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5));
		body.at(FENCE_GAP, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(yawToAim(FENCE_GAP, 2.5), false, true), movement(body.applied()),
				"the post does not aim the plate");
		body.at(FENCE_GAP, 0, 2.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(yawToAim(0.5, 5.5), true, true), movement(body.applied()),
				"the plate was left for a full block's seam");
	}

	@Test
	void aBodyMovingBackOnAPlateAPostAimsAsideHoldsItsPressAndStaysThere() {
		floor(0, 0, 0, 1);
		posts.put("0 0 1", FENCE);
		leaf(0, -1, 2, BlockModel.NORTH);
		floor(0, 5, 0, 5);
		var walker = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5));
		body.at(FENCE_GAP, 0, 1.5);
		step(walker);
		body.onGround = false;
		body.at(FENCE_GAP, 0.1, 2.3);
		step(walker);
		body.onGround = true;
		body.at(FENCE_GAP, 0, 2.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Toward the landing, not back to the cell's centre, which is over nothing.
		assertEquals(walking(yawToAim(0.5, 5.5), false, true), movement(body.applied()));
	}
}
