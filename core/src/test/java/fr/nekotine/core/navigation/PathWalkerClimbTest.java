package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.physics.BlockModel;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PathWalkerClimbTest extends PathWalkerFixture {

	// Story 7.10: the walker releases its keys while a body slides down a ladder
	// its walk starts on, until it first lands, then drives: on the ground, and in
	// the air through a ladder of a walk that has already landed.

	@Test
	void aBodySlidingDownALadderReleasesItsKeys() {
		// The path starts at a ladder's foot at level 1; the body begins off the
		// ground two blocks up that ladder's column, with no key pressed.
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down the ladder");
		// Once landed on the ground at the foot, it walks the path.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "did not walk once landed");
	}

	@Test
	void aBodySlidingDownToTheOnlyPointOfAPathReleasesItsKeys() {
		// A one-point path leaves the cursor at 0: the slide rule fires for the
		// cursor itself, two blocks above the point in its column.
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		walker.follow(path(0, 1, 0));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove past its only point instead of sliding to it");
	}

	@Test
	void aBodySlidingDownALadderAboveTheCursorReleasesItsKeys() {
		// The cursor is the point the ladder hangs over: never landed yet, the
		// body slides down onto it, not only toward the point before the cursor.
		climbable.add("0 3 1");
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down onto the cursor's point");
	}

	@Test
	void aBodySlidingDownALadderBelowTheAdvancedCursorReleasesItsKeys() {
		// The cursor advanced past the ladder's point: the body still hangs above
		// the point before it, in its column, so it slides.
		climbable.add("0 3 1");
		var walker = walker();
		body.at(0.5, 3.0, 1.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down to the point before the cursor");
	}

	@Test
	void aBodyOnALadderAtTheCursorLevelStillDrives() {
		// Feet in the ladder at the same level as the point before the cursor: not
		// above its path, so it drives as before.
		climbable.add("0 1 1");
		var walker = walker();
		body.at(0.5, 1.4, 1.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys on a ladder at its path's level");
	}

	@Test
	void aBodyOnALadderOffThePathColumnStillDrives() {
		// Two blocks above a ladder hanging beside the path, out of the columns of
		// the cursor and the point before it: it drives.
		climbable.add("0 3 -3");
		var walker = walker();
		body.at(0.5, 3.0, -2.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys on a ladder beside the path");
	}

	@Test
	void aBodyThatLandedStillDrivesUpThroughALadder() {
		// The walk landed first: a jump rising off the ground into a ladder block
		// above its cursor's point keeps driving, it does not release the keys.
		climbable.add("0 3 1");
		var walker = walker();
		body.at(0.5, 1.0, 0.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking to the ladder to jump");
		// Airborne two blocks up that point's column: forward and jump stay as the
		// walker drives them, never neutral.
		body.onGround = false;
		body.at(0.5, 3.0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys mid-jump through a ladder");
	}

	@Test
	void aBodyInAirNotOnALadderStillDrives() {
		// Off the ground, feet block not climbable: the walker keeps steering, not
		// releasing its keys, so the body is not left hanging.
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "held keys in the air off a ladder");
	}

	@Test
	void aReusedWalkerSlidesDownTheLadderItsNewWalkStartsOn() {
		// A reused walker that landed on its first walk starts a new one while
		// airborne up a ladder: starting the walk re-arms the descent rule, so it
		// slides again. Without the reset, its landed flag would stay true and it
		// would drive (as RoamingBrain's leave-walk after a landed roam would).
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		// First walk: a grounded tick lands it, then the walker is stopped.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking before it landed");
		walker.stop();
		body.applied();
		// New walk on the same path, the body again two blocks up the ladder column.
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "the reused walker drove instead of sliding");
	}

	// Story 7.14: climbing. A body whose feet are in a climbable block presses into
	// one face of the column it climbs, in the air and on the ground at its foot
	// alike, aims the exit above and beside it, or releases its keys down the
	// path's own descent, forward held and the other keys up; a climb point is
	// reached at its level without ground, ends the lines and sprint-jump stretches
	// before it, and a hinted one needs no block read to count; the column straight
	// ahead is entered on foot, never at a run, and the wall a climb runs along is
	// still pressed on the way to the cell beside it.

	@Test
	void aClimbingBodyHoldsForwardIntoTheFirstPressFace() {
		// A ladder column against its wall's east face: pressing east (yaw -90) keeps
		// the body climbing, forward held, jump, sneak and sprint released.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.EAST | BlockModel.SOUTH);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "not pressing east, the first of the faces");
	}

	@Test
	void aBodyPressesNorthBeforeTheOtherFaces() {
		// The same climb, faces north and west: north wins the order.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.NORTH | BlockModel.WEST);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not pressing north, the first of the faces");
	}

	@Test
	void aClimbableBlockWithNoFaceToPressClimbsNothing() {
		// A vine hanging with no attached face (or a block the read names none for):
		// nothing to press into, so the ordinary drive steers, aiming up the column.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "pressed on a block with no face to press into");
	}

	@Test
	void aBodyEdgingAlongTheWallKeepsPressingIntoIt() {
		// The next cell of the climb is beside the body on its own level. Aiming it
		// straight would take the body off the wall, and a vine has no box of its own
		// to hold it: it sinks out of the column. The face and the point, half half.
		climbable.add("2 1 0");
		climbable.add("2 1 1");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 1, 1, 2, 1, 2), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(45f, false), movement(body.applied()),
				"turned its back on the wall to reach the cell beside it");
		// The same path with no climb on that point: the ordinary aim, straight at it,
		// off the wall. Only the climb the path names beside the body is kept against.
		var plain = walker();
		plain.follow(path(2, 1, 0, 2, 1, 1, 2, 1, 2));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, plain.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "pressed a wall for no climb point");
	}

	@Test
	void aClimbCellAwayFromThePressedWallIsAimedStraight() {
		// The cell beside the body is on the far side of the wall it presses: half and
		// half of the two leaves no press at all, so the point is aimed plain.
		climbable.add("2 1 0");
		climbable.add("3 1 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 0, 4, 1, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "pressed west away from the point east");
	}

	@Test
	void aBodyAtATopExitHoldsForwardTowardTheFloor() {
		// The cursor is the floor beside and above the column's top: pressing into its
		// block climbs the body until it steps onto it, with no jump off the column
		// and no sprint past the exit.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 3, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not up the column first");
		// Rung 2's block has no press face: the exit aims itself.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "not toward the exit east of the column's top");
	}

	@Test
	void thePathsOwnDescentSlidesAfterTheWalkHasLanded() {
		// A path down a ladder column, the walk already landed: the 7.10 descent rule
		// is done, but the cursor is the path's own climb point below in the column,
		// so the keys stay released all the way down.
		climbable.add("2 2 0");
		climbable.add("2 1 0");
		var walker = walker();
		walker.follow(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0));
		body.onGround = true;
		body.at(2.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.applied();
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down the path's descent");
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding on to the last rung");
	}

	@Test
	void aBodyOnTheGroundAtTheColumnFootPressesUp() {
		// A vine foot the body stands in on a floor of its own (the Camion's): the
		// cursor is the climb point above it, and only pressing a face takes it off
		// the floor it stands on, so the press rules from the ground too, forward held
		// and jump, sprint and sneak released.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 3, 0), Set.of(), Set.of(0, 1, 2)));
		body.onGround = true;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "not pressing west from the column's foot");
		// A point two levels above, which no hint and no inference calls a climb, and
		// the same walk with nothing climbable under the body: identical writes. The
		// foot press is only ever a climb point's.
		var plain = walker();
		plain.follow(path(2, 1, 0, 2, 3, 0));
		body.onGround = true;
		body.at(2.2, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, plain.tick());
		var pressed = List.copyOf(body.applied());
		climbable.remove("2 1 0");
		var ordinary = walker();
		ordinary.follow(path(2, 1, 0, 2, 3, 0));
		body.onGround = true;
		body.at(2.2, 1.5, 0.5);
		ordinary.tick();
		assertEquals(pressed, List.copyOf(body.applied()), "a body at no climb point pressed a face");
	}

	@Test
	void aBodyWalksIntoTheColumnInFrontOfIt() {
		// The cursor is a climb point on the body's own level, the pace the fastest:
		// it walks in, with neither a run's speed nor a jump, and finds the climb. A
		// body that arrives sprinting (or leaping) passes the column by: a vine has no
		// box to stop it, and the ladder's foot is no wall to hit.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(1)));
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()), "ran at the column's foot");
		// The very same floor with no climb on it is run and leapt along, as any
		// other flat line is.
		fastest(straight(16)).tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "crept into plain floor");
	}

	@Test
	void aHintedClimbNeedsNoBlockAndNoGround() {
		// A move two levels down a column: the hintless inference sees no climb (the
		// levels are not one apart) and no block is climbable, yet the CLIMB hint
		// makes the point reached in the air, without landing.
		var walker = walker();
		walker.follow(new Hinted(path(0, 2, 0, 0, 0, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(0.5, 0.4, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		// The same path with no hint: a drop, reached only once landed.
		var plain = walker();
		plain.follow(path(0, 2, 0, 0, 0, 0));
		assertEquals(WalkStatus.WALKING, plain.tick(), "the drop point was reached in the air with no hint");
	}

	@Test
	void aClimbPointEndsTheSprintJumpStretch() {
		// Far enough from the end, but 5 blocks from a climb point: no jump.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(5)));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a climb point");
		// Without it, the same stretch is jumped.
		fastest(straight(16)).tick();
		assertEquals(walking(0f, true, true), movement(body.applied()));
	}

	@Test
	void noLineRunsPastAClimbPoint() {
		room();
		var walker = walker();
		walker.follow(new Hinted(roomPath(), Set.of(), Set.of(8)));
		assertEquals(yawTo(7, 5), headingAfterTick(walker), 1e-3, "the line ran to or past the climb point");
	}

	// Story 7.14 Package D: the entries into a column that no move of Packages A to
	// C reaches. The lowest rung of a ladder nailed above the floor is jumped into
	// from the ground, held into its wall; the foot of a column hung over a shaft
	// is leapt at across the corner, aimed plain (the body holds no wall yet); and
	// the floor above a column's top, standing higher than the climb leaves the
	// body, is aimed at and jumped with the wall kept pressed. A column the body
	// walks into stays a walk.

	@Test
	void aRungOverTheFloorIsEnteredByAJumpFromBelow() {
		// The Camion's ladder: nailed to a wall, its lowest rung a block over the
		// floor. The body under it has the rung in its head block and no cell of the
		// column to step into, so it jumps, held into the wall the rungs are nailed to.
		// The path calls that rung a climb, and that flag is what the leap asks for.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		climbFaces.put("2 2 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0), Set.of(), Set.of(1, 2)));
		body.onGround = true;
		body.at(2.5, 0.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, true), movement(body.applied()),
				"walked under a rung only a jump reaches, or turned its back on the wall");
		// The jump takes the body into the rung: from there the climb is the ordinary
		// press, and a jump held inside a column is a body thrown off it.
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "jumped inside the column");
	}

	@Test
	void noLeapIntoAColumnTheBodyWalksInto() {
		// A column's foot standing on a floor is entered at the body's own level, on
		// foot and straight (Story 7.14 Package A): the leap belongs to a column with
		// nothing to stand on, and to a rung over the body's head, not beside it.
		climbable.add("3 1 0");
		climbFaces.put("3 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 0, 3, 2, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "leapt into a column it walks into");
	}

	@Test
	void aColumnOverAShaftIsEnteredByADiagonalLeap() {
		// The Hangar's second ladder: its foot hangs over a shaft, so no cell beside
		// the column is standable and the wall top stands one corner away. The body
		// aims that corner plain: it is in no column yet, with no wall of its own to
		// press. The path names that corner a climb, and that is all a leap needs.
		climbable.add("3 1 1");
		climbFaces.put("3 1 1", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 1, 3, 2, 1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-45f, true), movement(body.applied()),
				"walked off the edge to a foot no floor lets a body walk in on");
		// The rungs take the body: the press of its own block drives the climb from
		// there, and the keys come back off the jump.
		body.at(3.5, 1.5, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "jumped inside the column");
	}

	@Test
	void noLeapIntoAColumnThePathDoesNotClimb() {
		// The flag is what makes a leap: a cell a body can stand in is climbable, and a
		// vine the route only walks past is one of them, so without the hint the body
		// would leap off the edge it stands on into leaves it never meant to take.
		climbable.add("3 1 1");
		climbFaces.put("3 1 1", BlockModel.WEST);
		var walker = walker();
		walker.follow(path(2, 1, 0, 3, 1, 1, 3, 1, 2));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "leapt into a column the path never calls a climb");
	}

	@Test
	void aBodyOnTheBottomRungSlidesToTheFloorBelowIt() {
		// The Camion's ladder coming down: the last move of the column is the floor
		// under its lowest rung, a cell of no climb of its own. A body cannot be driven
		// off a rung, pressing a face climbs it back up, so the descent releases every
		// key and the floor takes the body.
		climbable.add("0 2 0");
		var walker = walker();
		walker.follow(new Hinted(path(0, 2, 0, 0, 1, 0, 0, 1, 1), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(0.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove off the bottom rung instead of sliding to its floor");
		// Landed on that floor, the walk goes on.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking once landed off the column");
	}

	@Test
	void aTopExitWalksAndNeverLeapsAtTheFastestPace() {
		// The floor beside a column's top is a climb, not a step up, and a climb takes
		// no sprint and no jump: at the fastest pace the body still walks the exit, or
		// its own speed carries it past the floor and off the column.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 3, 3, 0), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not up the column first");
		// Rung 2's block has no press face, and a climb takes neither sprint
		// nor jump: the exit aims itself.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()),
				"sprinted or leapt off the top of a column instead of taking its exit");
	}

	@Test
	void aFloorAboveTheColumnIsLeaptForFromTheRungs() {
		// The Camion's roof: a slab over the wall's top course, its face half a block
		// above the rung the climb ends at. Nothing stands beside the column at the
		// body's own level, so the exit is two up, and the body is on no ground to step
		// from: the only rise left in it is a held jump.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		climbFaces.put("2 2 0", BlockModel.NORTH);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 4, -1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "left the column before its top");
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, true), movement(body.applied()),
				"climbed to the top of a column whose exit stands above the climb");
		// The exit is on the wall's side: held into it while the body leaps, the way an
		// along-the-wall climb is.
		var side = walker();
		side.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 3, 4, 0), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, side.tick());
		assertEquals(walking(-135f, true), movement(body.applied()), "let go of the wall to leap off it");
		// A vine hanging with no face to press climbs nothing, least of all with a jump
		// that would throw the body off it: the exit is aimed plain and never leapt.
		climbFaces.clear();
		var vine = walker();
		vine.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 4, -1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, vine.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "leapt out of a column with nothing to press");
	}

	// Story 7.15: scaffolding. A body in or on a scaffold column climbs it with the
	// one key
	// vanilla answers with: jump up, sneak down, never forward, never sprint.
	// Scaffolding is
	// not climbable: it holds nothing to press and slides nothing, and a
	// same-column step one
	// level up or down whose scaffold is under either end is a climb point even
	// with no hint.

	@Test
	void aBodyClimbsUpScaffoldingWithJumpOnly() {
		// A column of scaffolding on the floor: the cursor is the climb point straight
		// above, in the body's own column, and its feet block is a scaffold. At the
		// fastest pace the climb still writes nothing but jump: forward would walk the
		// body out of the cell, sprint throws it past the next level, sneak stops it.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		walker.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0, 3, 2, 0), Set.of(), Set.of(1, 2)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(List.of("heading 0.0", "forward false", "backward false", "left false", "right false", "jump true",
				"sneak false", "sprint false"), movement(body.applied()), "not jump alone up the scaffolding");
		// The jump takes the body into cell 1: the next point is still above, jump
		// held.
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("jump true"), "released jump below its climb point");
		// Into the top cell the cursor is no longer in the column above: the jump comes
		// off, and the body walks the exit on foot.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var exit = movement(body.applied());
		assertTrue(exit.contains("forward true"), "would not walk off the column's top: " + exit);
		assertFalse(exit.contains("jump true"), "jumped past the top of the column: " + exit);
		assertFalse(exit.contains("sneak true"), "snuck on the way out: " + exit);
	}

	@Test
	void aBodySinksDownScaffoldingWithSneakOnly() {
		// The same column coming down: the cursor is the climb point straight below and
		// a scaffold is under the body's feet, so sneak alone sinks it into the cell.
		// It
		// is no slide, the 7.10 release would hang the body in a block that stands it:
		// even off the ground the keys are written, sneak held and forward up.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = false;
		body.at(2.5, 3.5, 0.5);
		walker.follow(new Hinted(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0, 3, 0, 0), Set.of(), Set.of(1, 2, 3)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(
				List.of("heading 0.0", "forward false", "backward false", "left false", "right false", "jump false",
						"sneak true", "sprint false"),
				movement(body.applied()), "not sneak alone down the scaffolding");
		// Sunk into cell 2, the cursor is cell 1 below: sneak stays held all the way.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("sneak true"), "released sneak above its climb point");
		// The last climb reached at the column's foot, the cursor steps out beside it:
		// the sneak comes off and the body walks.
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var exit = movement(body.applied());
		assertTrue(exit.contains("forward true"), "sank past the column's foot: " + exit);
		assertFalse(exit.contains("sneak true"), "still sneaking off the last scaffold: " + exit);
		assertFalse(exit.contains("jump true"), "leapt off the column's foot: " + exit);
	}

	@Test
	void scaffoldingStepsAreClimbsWithoutHints() {
		// A path with no hint at all up a scaffold column: its one-level column steps
		// are climb points from the blocks alone, and the body jumps them.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		var walker = walker();
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		walker.follow(path(2, 0, 0, 2, 1, 0, 2, 2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var up = movement(body.applied());
		assertTrue(up.contains("jump true"), "did not infer the scaffolding climb: " + up);
		assertFalse(up.contains("forward true"), "steered up an inferred climb: " + up);
	}

	@Test
	void aStepOntoScaffoldingFromAboveIsInferredByItsFloor() {
		// A point one down from the body, not scaffold itself but standing on a
		// scaffold: the move down to it is an inferred climb too, reached in the air
		// with no landing. A scaffold under the lower end is what it stands on.
		scaffolding.add("2 0 0");
		body.onGround = false;
		body.at(2.5, 1.2, 0.5);
		var walker = walker();
		walker.follow(path(2, 2, 0, 2, 1, 0));
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the step down onto the scaffold wanted a landing");
		// The same path with no scaffold under the point: a plain drop, landed in.
		scaffolding.clear();
		var plain = walker();
		plain.follow(path(2, 2, 0, 2, 1, 0));
		assertEquals(WalkStatus.WALKING, plain.tick(), "reached a bare drop in the air");
	}

	@Test
	void aBodyStoodInScaffoldingIsDrivenNotSlid() {
		// Scaffolding is not climbable: the body inside the column, cursor beside it on
		// its own level, walks it as an ordinary floor. Off the ground it drives on,
		// the
		// slide rule does not release its keys on a scaffold.
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		walker.follow(path(2, 2, 0, 3, 2, 0, 4, 2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "released or jumped on a scaffold");
	}

	@Test
	void aBodyEnteredEdgeFirstInScaffoldingWalksToItsCentre() {
		// Review pass 1, #3: a body walked onto a column's top from a ledge reaches its
		// climb point with its box still over the neighbour it came from, and the
		// scaffold's own cube squeezes it back out of the column. Off the cell's centre
		// it climbs and walks the way it is aimed, into that centre; once its box is
		// inside the block the climb is one key again. Going down it walks the edge
		// unsneaked, since a sneaking body gets no step and the ledge catches it there.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = false;
		body.at(2.2, 3.5, 0.5);
		walker.follow(new Hinted(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0), Set.of(), Set.of(1, 2, 3)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var edge = movement(body.applied());
		assertFalse(edge.contains("sneak true"), "sank against the ledge it came off: " + edge);
		assertTrue(edge.contains("forward true"), "released forward with its box over the neighbour: " + edge);
		assertTrue(edge.contains("heading -90.0"), "did not walk into the cell's centre: " + edge);
		assertFalse(edge.contains("jump true"), "leapt down the scaffolding: " + edge);
		assertFalse(edge.contains("sprint true"), "sprinted inside the column: " + edge);
		// A hair inside the block, the walk comes off and the sneak alone sinks it.
		body.at(2.4, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var centre = movement(body.applied());
		assertTrue(centre.contains("sneak true"), "released sneak inside the cell: " + centre);
		assertFalse(centre.contains("forward true"), "walked on with its box inside the block: " + centre);
		// Going up, the same: a body whose box crosses the wall it entered through
		// jumps
		// and walks to the centre, never out of the column.
		scaffolding.add("2 3 0");
		body.onGround = true;
		body.at(2.2, 0.5, 0.5);
		var up = walker();
		up.setPace(Pace.FASTEST);
		up.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0), Set.of(), Set.of(1, 2)));
		assertEquals(WalkStatus.WALKING, up.tick());
		var rising = movement(body.applied());
		assertTrue(rising.contains("jump true"), "did not climb from the cell's edge: " + rising);
		assertTrue(rising.contains("forward true"), "released forward with its box over the neighbour: " + rising);
		assertTrue(rising.contains("heading -90.0"), "did not walk into the cell's centre: " + rising);
		assertFalse(rising.contains("sprint true"), "sprinted inside the column: " + rising);
	}

	@Test
	void aScaffoldingDescentIsInferredWithoutHints() {
		// The column coming down with no hint at all: the step one level down whose
		// scaffold is under the body's feet is an inferred climb like the step up, and
		// the body sinks it on sneak, never asking for a landing.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		body.onGround = true;
		body.at(2.5, 3.5, 0.5);
		walker.follow(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var down = movement(body.applied());
		assertTrue(down.contains("sneak true"), "did not infer the scaffolding descent: " + down);
		assertFalse(down.contains("forward true"), "steered down an inferred descent: " + down);
		assertFalse(down.contains("jump true"), "leapt down the scaffolding: " + down);
		// Held level after level, to the column's foot.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("sneak true"), "released sneak above its climb point");
	}
}
