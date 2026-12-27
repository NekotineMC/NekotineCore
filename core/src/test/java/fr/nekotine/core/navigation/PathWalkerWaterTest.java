package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.junit.jupiter.api.Test;

class PathWalkerWaterTest extends PathWalkerFixture {

	// Story 7.17's Package W0: while water stands at the body deeper than the
	// swim threshold (four tenths of the feet-to-eye distance, the cut
	// BotPlayer.jump draws), the walker holds jump, so a bot's held jump
	// (jumpInLiquid) swims the head up instead of tapping it; shallower water,
	// where the key would only bunny-hop the body over a wet floor, holds
	// nothing. The input alone: no pace, cursor, arrival or hint rule reads
	// water yet, a climb, a sneak point, the walk into a climb cell and a hop
	// braking or gliding for a leaf's plate keep their own keys, and a dry body
	// writes exactly what it wrote before.

	@Test
	void aBodyWithItsFeetInWaterHoldsJumpAlongTheWalk() {
		// One-deep source water over the floor: its top stands 8/9 of the cell
		// over feet at 0, past the 0.648 of a 1.62 eye.
		water.add("0 0 0");
		water.add("0 0 1");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "a walking tick in water held no jump");
		// The next driving tick, feet still in water deep enough: held as well.
		body.at(0.5, 0, 1.2);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "the hold lapsed on the next tick");
	}

	@Test
	void aBodyStandingOnAWaterloggedSlabHoldsNothing() {
		// The review finding 1 case: feet sunk into a waterlogged bottom slab,
		// at its cell's 0.5 top, the slab's water standing at 8/9 of the cell.
		// Its 0.389 over the feet is under the 0.648 threshold: a held jump
		// there would be a ground jump every 10 ticks, so nothing is held.
		water.add("0 0 0");
		var walker = walker();
		walker.follow(straight(3));
		body.at(0.5, 0.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a waterlogged slab's cell held jump");
		body.at(0.5, 0.5, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "the hold came back on the next slab tick");
	}

	@Test
	void aBodyInThinFlowingWaterHoldsNothing() {
		// A level-6 stand: its surface at (8 - 6) / 9 = 0.222 of the cell, well
		// under the threshold. Ankle-deep water is walked through dry-footed.
		water.add("0 0 0");
		waterLevels.put("0 0 0", 6);
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "thin flowing water held jump");
	}

	@Test
	void aBodyInWaterTwoCellsDeepHoldsJump() {
		// The feet cell of a two-deep pool: its own water stands full under the
		// cell above it, and the column's top is a 1.889 - past the threshold.
		water.add("0 0 0");
		water.add("0 1 0");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "deep water held no jump");
	}

	@Test
	void aBodyInWaterHoldsJumpThroughAStepAndItsAir() {
		// The walk up the step of aStepIsJumpedFromTheGroundWithinReach, the
		// body's cells wet and the water over its feet two cells deep: the
		// branch's single-tick tap joins a hold that outlives the tap, through
		// the air and onto the step.
		water.add("0 0 0");
		water.add("0 0 1");
		water.add("0 1 1");
		water.add("0 1 2");
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "no jump held on a level tick in water");
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "the step's tap was not held");
		// In the air: the branch released its tap, the water keeps the hold.
		body.onGround = false;
		body.at(0.5, 0.4, 1.6);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "the hold lapsed in the air over the step");
		// On the step, its feet cell wet: still held.
		body.onGround = true;
		body.at(0.5, 1, 2.5);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "no jump held on the step in water");
	}

	@Test
	void aBodyWithOnlyItsEyeInWaterHoldsJumpToo() {
		// Feet on a block under water that comes up past the eye: the feet cell
		// is dry, the eye cell wet, and its column tops at 1 + 8/9 over the
		// feet, past the threshold. (Feet in air over a water surface is no
		// case: their eye is dry too, above the same surface.)
		floor(0, 0, 0, 0);
		water.add("0 1 0");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "the eye alone in water held no jump");
	}

	@Test
	void aBodyInWaterHoldsJumpWhileWaitingForTheFirstPath() {
		// Waiting for the first path of a goal writes neutral keys, but a body
		// sunk past the swim threshold keeps its jump up while the search
		// runs. Given up, the stuck finish writes its plain neutral, wet or
		// not.
		water.add("0 0 0");
		var walker = walker(5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), new ManualFinder(), PathRule.ANY);
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck early at tick " + i);
			assertEquals(
					List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
							"sneak false", "sprint false"),
					body.applied(), "the wait held no jump in water, or more than it, at tick " + i);
		}
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the hold");
	}

	@Test
	void aBodyOutOfWaterWritesTheKeysItWroteBefore() {
		// The straight walk of cursorAdvancesAndTheBodyArrives, re-asserted: dry
		// cells, the usual keys, nothing held.
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a dry tick held jump");
		body.at(0.5, 0, 1.2);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a dry tick held jump");
	}

	@Test
	void aClimbingBodyInWaterKeepsItsOwnKeys() {
		// The first press of aClimbingBodyHoldsForwardIntoTheFirstPressFace, the
		// column flooded: a climb steers the rungs, and the water forces nothing
		// on top of its keys.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.EAST | BlockModel.SOUTH);
		water.add("2 1 0");
		water.add("2 2 0");
		water.add("2 3 0");
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "the water forced a jump on the rungs");
	}

	@Test
	void aSneakingBodyInWaterKeepsItsOwnKeys() {
		// The run of aHintedPathIsSneakedThroughAtTheFastestPaceWithNoSprintOrJump
		// over a flooded sneak point: the first sneak tick stands in two cells
		// of water, and the sneak point keeps its released jump.
		var walker = walker();
		walker.follow(new Hinted(straight(12), Set.of(5, 6, 7)));
		for (int z = 0; z <= 3; z++) {
			body.at(0.5, 0, z + 0.5);
			walker.tick();
			assertFalse(movement(body.applied()).contains("jump true"), "jumped before the sneak point");
		}
		water.add("0 0 4");
		water.add("0 1 4");
		body.at(0.5, 0, 4.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(sneaking(0f), movement(body.applied()), "the water forced a jump through the sneak point");
	}

	@Test
	void aBodyWalkingIntoAFloodedClimbCellKeepsItsOwnKeys() {
		// The run-in of aBodyWalksIntoTheColumnInFrontOfIt, the body's own cell
		// under two cells of water: the walk into a climb column's cell is that
		// climb's approach, and keeps its quiet keys: no run's speed, no jump.
		water.add("0 0 0");
		water.add("0 1 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(1)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, false), movement(body.applied()), "the flooded column's foot was leapt at");
	}

	// Story 7.17's Package W0b: the dip-and-rise bank exit. A swimmer whose feet
	// stand under the surface, against a bank wall the walk cannot climb, dips -
	// it releases the held jump and keeps forward until its feet reach
	// SwimReach.EXIT_DIP under the bank's top, or the floor under the wall stops
	// them - then rises: forward, jump and the sprint the body can give, held
	// against the face until the wall kick stands it on the bank. A rise that fails
	// to sustain its climb is retried; SwimReach.EXIT_TRIES failed rises, or an
	// exit that outlasts the walker's own EXIT_TICKS bound, leave the walk STUCK.
	// While the exit is armed it suspends the walker's stall watchdog, and it hands
	// the drive back the moment the body stands dry under itself or finds a climb.
	// A point the water covers, a corner that is no face, a body that still floats
	// away from the face, and everything dry keep the W0 keys.

	/**
	 * The W0b pool: two cells of source water over a floor at z 3 and 4 - the
	 * surface stands at 1 and 8/9 - and a bank wall on z 5 whose standable top cell
	 * is y 2, above the water and two blocks over the pool floor: a rise no jump
	 * reaches, so the walk finds no climb in it. The bank's ground goes on past the
	 * wall to z 6.
	 */
	private void exitPool() {
		solid.add("0 -1 3");
		solid.add("0 -1 4");
		solid.add("0 0 5");
		solid.add("0 1 5");
		solid.add("0 1 6");
		water.add("0 0 3");
		water.add("0 1 3");
		water.add("0 0 4");
		water.add("0 1 4");
	}

	/** Out of the pool and along the bank top. */
	private Path exitPath() {
		return path(0, 0, 3, 0, 0, 4, 0, 2, 5, 0, 2, 6);
	}

	@Test
	void aSwimmerAgainstABankItCannotClimbDipsBeforeItRises() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not release the held jump");
		// Sunk past a SwimReach.EXIT_DIP of wall under the bank's top: the rise
		// starts, and at the walk pace too it holds jump and sprint, since that
		// burst is what stood a sprinted body on the M1b banks.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise did not hold jump and sprint");
	}

	@Test
	void theRiseHoldsJumpAndTheSprintTheBodyCanGiveAtEveryPace() {
		exitPool();
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(exitPath());
		body.onGround = false;
		// A bank whose dip depth already stands under the feet: the arm tick
		// falls straight through to the rise.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise at the fastest pace did not sprint");
		// The rise of a body with no food: the jump alone, the sprint no body
		// can give.
		var tired = walker();
		tired.setPace(Pace.FASTEST);
		tired.follow(exitPath());
		body.at(0.5, 0.3, 4.7);
		step(tired);
		body.canSprint = false;
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(tired));
		assertEquals(walking(0f, true, false), movement(body.applied()), "a rise the body cannot sprint held sprint");
	}

	@Test
	void aDipAlreadyPastItsTargetRisesOnTheArmingTick() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		// Feet already a SwimReach.EXIT_DIP under the bank's top when the exit
		// arms: the depth condition alone starts the rise on the arming tick.
		body.onGround = false;
		body.at(0.5, 0.0, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"feet past the dip target did not start the rise on the arm tick");
	}

	@Test
	void aDipStoppedByTheFloorAboveItsTargetRisesFromTheStand() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		// A shelf under the wall, its stand a hair above where the dip aims: the
		// feet never reach the target, and it is the stand alone that ends the
		// dip - the rise starts on the tick the floor stops the body on it.
		body.onGround = true;
		body.at(0.5, 0.6, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"the floor above the dip target did not turn the dip to a rise");
	}

	@Test
	void aRiseThatGainsNothingIsTriedAgainWithAFreshDip() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		step(walker);
		// The rise, held against a bob the body never out-grows: the first six
		// ticks of it ride (the arm's own start tick, then five of stall), and
		// the seventh is called a failure - the same tick goes back to dipping.
		body.at(0.5, 0.3, 4.7);
		for (int i = 0; i < 6; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the rise was given up at tick " + i);
			assertEquals(walking(0f, true, true), movement(body.applied()), "the rise released its keys at tick " + i);
		}
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "a failed rise did not dip again");
		// And it rises again where it dipped no deeper to find.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the retry never rose");
	}

	@Test
	void threeRisesThatGainNothingAtOneBankLeaveTheWalkerStuck() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		// Each try is six rise ticks - the start, then five before the sixth of
		// no gain fails it - and the failing tick dips again; the last try's
		// failure is SwimReach.EXIT_TRIES, and it ends the walk there.
		for (int rise = 1; rise < SwimReach.EXIT_TRIES; rise++) {
			for (int tick = 0; tick < 6; tick++) {
				assertEquals(WalkStatus.WALKING, step(walker), "try " + rise + " did not ride six ticks");
				assertEquals(walking(0f, true, true), movement(body.applied()), "try " + rise + " released its keys");
			}
			assertEquals(WalkStatus.WALKING, step(walker), "failed try " + rise + " did not dip again");
			assertEquals(walking(0f, false), movement(body.applied()), "failed try " + rise + " kept the rise keys");
		}
		for (int tick = 0; tick < 6; tick++) {
			assertEquals(WalkStatus.WALKING, step(walker), "try 3 did not ride six ticks");
			assertEquals(walking(0f, true, true), movement(body.applied()), "try 3 released its keys");
		}
		assertEquals(WalkStatus.STUCK, step(walker), "the rise that tried SwimReach.EXIT_TRIES did not end the walk");
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the rise keys");
	}

	@Test
	void anExitThatOutlastsItsTickBoundGivesTheWalkUpStuck() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		// A dip that never finds its depth, sinking a hair a tick above the
		// target: no rise ever starts and no try is ever counted - the bound on
		// the whole manoeuvre ends the walk by itself, on its last armed tick.
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		for (int i = 2; i <= 150; i++) {
			body.at(0.5, 0.9 - (i - 1) * 0.003, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the exit gave up its bound at tick " + i);
			assertEquals(walking(0f, false), movement(body.applied()), "the endless dip rose at tick " + i);
		}
		body.at(0.5, 0.447, 4.7);
		assertEquals(WalkStatus.STUCK, step(walker), "a dip that outlasted PathWalker.EXIT_TICKS never ended");
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the dip keys");
	}

	@Test
	void aSlowDipOutlastingTheStallWatchdogStillMakesTheRise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Forty-five more dip ticks at the default stuckTicks of 40: the body
		// walks away from its cursor the whole while, and the stall watchdog,
		// which would have called this stuck, sleeps for every armed tick.
		for (int i = 1; i <= 45; i++) {
			body.at(0.5, 0.9 - i * 0.01, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the stall watchdog cut the dip at tick " + i);
			assertEquals(walking(0f, false), movement(body.applied()), "the dip stopped driving at tick " + i);
		}
		// The depth, the rise, and the bank: the exit that stands hands back to
		// a walk whose watchdog starts fresh.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the long dip never rose");
		body.onGround = true;
		body.at(0.5, 2.0, 5.4);
		assertEquals(WalkStatus.WALKING, step(walker), "standing on the bank did not hand the walk back");
		assertEquals(walking(0f, false), movement(body.applied()), "the exit still drove a body on the bank");
	}

	@Test
	void aDryStandUnderTheBodyHandsTheWalkBackBeforeTheBankIsReached() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The kick overshot, but one cell short of the bank point: a body stood
		// where no water stands under it needs no exit - the drive takes the tick
		// back, and no rise burns tries against the ground it stands on.
		body.onGround = true;
		body.at(0.5, 2.0, 4.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()),
				"the exit rose on over a stand the water no longer covered");
	}

	@Test
	void aClimbOnTheBankFaceHandsTheWalkBackMidRise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise did not hold jump and sprint");
		// A vine in the column the body dips against: the walk would rather take
		// it than kick, the exit hands the tick back, and the climb's own drive
		// keeps its keys - the rise's sprint goes with the hand-back.
		climbable.add("0 0 4");
		climbFaces.put("0 0 4", BlockModel.SOUTH);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()),
				"the exit rode on over a climb the walk could take");
	}

	@Test
	void aBodyAtTheFaceOfAWallTheWaterCoversOverKeepsTheW0Hold() {
		// The pool against a deck sunk under the surface: its point stands on a
		// floor, the body touches its face, cursor and face rules pass - only
		// the water's own surface tells it from a bank, and it stands over the
		// deck. The swimmer keeps W0's held jump instead of dipping below it.
		solid.add("0 -1 3");
		solid.add("0 -1 4");
		solid.add("0 0 5");
		water.add("0 0 3");
		water.add("0 1 3");
		water.add("0 0 4");
		water.add("0 1 4");
		water.add("0 1 5");
		var walker = walker();
		walker.follow(path(0, 0, 3, 0, 0, 4, 0, 1, 5, 0, 1, 6));
		body.onGround = false;
		body.at(0.5, 0.2, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true), movement(body.applied()), "a point under the surface was dipped at");
	}

	@Test
	void aBodyGrazingOnlyTheCornerOfTheBankColumnKeepsTheW0Hold() {
		// The pool widened to x 1: a body at (1.3, ., 4.7) stands in water with
		// its box within the touch of the bank column on both axes, yet abreast
		// of neither face - it grazes the column's corner, where no wall kick
		// stands a body. Nothing dips.
		exitPool();
		solid.add("1 -1 4");
		water.add("1 0 4");
		water.add("1 1 4");
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(1.3, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The hold, not the dip: the dip releases the held jump, and nothing
		// else on this tick does (the yaw of the drive alone tells where this
		// offset body aims, which is not what's at stake).
		assertTrue(movement(body.applied()).contains("jump true"), "a body at the bank's corner dipped at nothing");
	}

	@Test
	void aSwimmerStillShortOfTheFaceKeepsTheW0Hold() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		// The bank is the next point but one and the box floats clear of its
		// face: nothing dips yet, the hold drives on as W0 wrote it.
		body.at(0.5, 0.9, 3.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true), movement(body.applied()), "a swimmer away from the face dipped");
	}

	@Test
	void aBodyStoodOnTheBankResumesItsWalk() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The kick's work, simulated: the body stands in the bank's own cell.
		body.onGround = true;
		body.at(0.5, 2.0, 5.4);
		assertEquals(WalkStatus.WALKING, step(walker), "standing on the bank ended the walk");
		assertEquals(walking(0f, false), movement(body.applied()), "the exit still drove a body on the bank");
	}

	// Story 7.17's Package W2: the surface float. Package M1c left a body bobbing
	// on
	// a source's cell with its feet 0.228 to 0.368 above the block's bottom: too
	// shallow for the swim rule at the top of that band, and it never lands, so the
	// gates that wait on a landing wait forever. The walker now reads such a float
	// as the ground there: the adoption and search windows over a gap let it, a
	// drop
	// point the water covers is reached and arrived on it, and the bank exit arms
	// at
	// every phase of the bob. The held jump stays the swim rule's: a wet floor too
	// shallow to float a body - a waterlogged slab's stand, thin flowing water -
	// changes nothing.

	/**
	 * The W2 pool: one cell of source water over a floor at z 4 - its surface
	 * stands at 8 / 9, too shallow for the swim rule at the bob's top - and the
	 * bank wall on z 5 whose standable top cell is y 2, the bank's ground going on
	 * to z 6.
	 */
	private void floatBank() {
		solid.add("0 -1 4");
		solid.add("0 0 5");
		solid.add("0 1 5");
		solid.add("0 1 6");
		water.add("0 0 4");
	}

	/** Out of the W2 pool's float and along the bank top. */
	private Path floatBankPath() {
		return path(0, 0, 4, 0, 2, 5, 0, 2, 6);
	}

	@Test
	void aBodyFloatingInAGapsWaterTakesThePathThatLandedThere() {
		// The gap of gapPath(2) lies over open water: the flight ends on the surface,
		// and the bob stands in for the landing the adoption window waits on.
		water.add("0 0 3");
		water.add("0 0 4");
		var gap = gapPath(2);
		var around = gapPath(1);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gap);
		body.at(0.5, 0, 2.9);
		step(walker);
		// A second search starts on the grounded take-off and lands mid-flight.
		walker.walkTo(new Location(world, 4.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "no search from the take-off");
		finder.searches.getLast().complete(around);
		// In dry air the flight is still a flight: the path waits, and no third
		// search starts over the gap.
		body.onGround = false;
		body.at(0.5, 1.1, 3.6);
		step(walker);
		assertSame(gap, walker.getPath(), "a path landed in the dry air over the gap was adopted");
		walker.walkTo(new Location(world, 8.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "searched in the dry air over the gap");
		// The body comes down into the water of the gap and floats at its surface.
		body.at(0.5, 0.3, 3.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(around, walker.getPath(), "the float did not take the path that landed on it");
		walker.walkTo(new Location(world, 8.5, 0, 9.5), finder, PathRule.ANY);
		assertEquals(3, finder.searches.size(), "no search starts on the float over the gap's water");
	}

	@Test
	void aDropIntoWaterArrivesOnTheFloatAndDryAirStillWaits() {
		body.at(0.5, 2, 0.5);
		water.add("0 0 5");
		var walker = paced(Pace.FASTEST, path(0, 2, 0, 0, 2, 1, 0, 2, 2, 0, 0, 5));
		body.at(0.5, 2, 2.9);
		walker.tick();
		// In the dry air over the landing the arrival still waits.
		body.onGround = false;
		body.at(0.5, 1.4, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker), "arrived in the dry air");
		// Down through the water's surface, the feet wet at the point's level: the
		// float is the landing (Story 7.17's Package W2).
		body.at(0.5, 0.3, 5.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the float on the water landing did not arrive");
	}

	@Test
	void aWaterDropMidThePathIsReachedOnTheFloatAndNotInDryAir() {
		// The W2 review's F3: the reached clause on its own. The drop point stands
		// mid-path, in the water, with the goal beside it on the dry: the body that
		// floats in its cell is on the point's level too, and takes it there. The
		// control is the same course beside the pool, where the air at the point's
		// level is dry: only the landing clause differs, and the headings show
		// which point the cursor holds.
		water.add("0 0 3");
		var down = path(0, 2, 0, 0, 2, 1, 0, 0, 3, 1, 0, 3);
		var dryDown = path(8, 2, 0, 8, 2, 1, 8, 0, 3, 9, 0, 3);
		body.at(0.5, 2, 1.5);
		var walker = walker();
		walker.follow(down);
		// In the drop cell at the float's stand, past the point's own centre.
		body.onGround = false;
		body.at(0.5, 0.3, 3.7);
		assertEquals(WalkStatus.WALKING, step(walker), "the walk died at the water drop");
		assertEquals(walking(yawToAim(1.5, 3.5), false), movement(body.applied()),
				"the float did not take the water drop: the walk still aims at it");
		body.at(8.5, 2, 1.5);
		var dry = walker();
		dry.follow(dryDown);
		body.onGround = false;
		body.at(8.5, 0.3, 3.7);
		assertEquals(WalkStatus.WALKING, step(dry));
		assertEquals(walking(yawToAim(8.5, 3.5), false), movement(body.applied()),
				"dry air over the drop point took it as a landing");
	}

	@Test
	void theBankExitArmsOnTheFloatAtEveryPhaseOfTheBob() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		// The bob's top: 0.521 of water over the feet, past the float's cut and
		// under the swim rule's, which missed this bank in the M1c rows.
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the float at the bank armed no rise");
		// Through the other phases of the bob the arm holds: no phase lands the body,
		// and none hands the tick back.
		for (double feet : new double[]{0.30, 0.345, 0.368}) {
			body.at(0.5, feet, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the arm broke at the bob's " + feet + " stand");
			assertEquals(walking(0f, true, true), movement(body.applied()),
					"the rise released its keys at the bob's " + feet + " stand");
		}
	}

	@Test
	void aFloatThatNeverStandsOnTheBankEndsTheWalkStuck() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The bob goes on under itself forever: no climb stands the body, so the
		// exit's own bounds end it STUCK rather than leave the walk floating on the
		// bank it cannot take - the W0b rule, holding for the float's arm too.
		var status = WalkStatus.WALKING;
		for (int i = 0; i < 60 && status == WalkStatus.WALKING; i++) {
			body.at(0.5, i % 2 == 0 ? 0.368 : 0.30, 4.7);
			status = step(walker);
			if (status == WalkStatus.WALKING) {
				assertTrue(movement(body.applied()).contains("forward true"), "the exit gave up the bank at tick " + i);
			}
		}
		assertEquals(WalkStatus.STUCK, status, "the bound never closed the doomed exit");
	}

	@Test
	void aWetFloorTooShallowToFloatArmsNothing() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		// A body pressed to the wall at a waterlogged slab's top: feet wet, 0.389 of
		// stand over them - shallower than the float's band, the M1c slab case.
		body.at(0.5, 0.5, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit armed at a floor no body floats on");
		// Level-6 flowing water against the same wall: 0.222 of stand at most.
		waterLevels.put("0 0 4", 6);
		var flowed = walker();
		flowed.follow(floatBankPath());
		body.at(0.5, 0.1, 4.7);
		assertEquals(WalkStatus.WALKING, step(flowed));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit armed in thin flowing water");
	}

	@Test
	void aShallowFloatWaitsForItsFirstPathWithoutHoldingJump() {
		// The wait's held jump is the swim rule's, not the float's: bobbing at the
		// surface of a single source cell keeps the neutral keys (Story 7.17's
		// Package W0 coverage, unchanged).
		floatBank();
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 5.5), finder, PathRule.ANY);
		body.onGround = false;
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(NEUTRAL, body.applied(), "the wait held a jump at a surface float");
	}

	/** Block data reporting {@code material}, and waterlogged when {@code wet}. */
	private static BlockData liveData(Material material, boolean wet) {
		var faces = wet ? new Class<?>[]{BlockData.class, Waterlogged.class} : new Class<?>[]{BlockData.class};
		return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), faces,
				(proxy, method, args) -> switch (method.getName()) {
					case "getMaterial" -> material;
					case "isWaterlogged" -> wet;
					case "toString" -> material + (wet ? " (waterlogged)" : "");
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/** Block data for flowing water of flow {@code level}. */
	private static BlockData liveWater(int level) {
		return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(),
				new Class<?>[]{BlockData.class, Levelled.class}, (proxy, method, args) -> switch (method.getName()) {
					case "getMaterial" -> Material.WATER;
					case "getLevel" -> level;
					case "toString" -> "WATER level " + level;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/**
	 * A live world whose {@link PathWalker.WORLD_CLEARANCE} reads come from
	 * {@code cells}.
	 */
	private static World liveWorld(Map<String, BlockData> cells) {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getMinHeight" -> -64;
					case "getMaxHeight" -> 320;
					case "isChunkLoaded" -> true;
					case "getBlockAt" -> Proxy.newProxyInstance(Block.class.getClassLoader(),
							new Class<?>[]{Block.class}, (p, m, a) -> switch (m.getName()) {
								case "getBlockData" -> cells.getOrDefault(args[0] + " " + args[1] + " " + args[2],
										liveData(Material.AIR, false));
								case "toString" -> "block";
								case "equals" -> p == a[0];
								case "hashCode" -> System.identityHashCode(p);
								default -> throw new UnsupportedOperationException(m.getName());
							});
					case "toString" -> "live";
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	@Test
	void theWorldWaterReadKnowsPlantsAndWaterloggingButNotLava() {
		// The live cell reads, pinned on their own: water and bubble columns,
		// the water plants and a waterlogged block are wet cells, flowing water
		// is wet and names its level; lava, dry blocks and air are not water,
		// and no other cell names a level. That a cell is wet says nothing of
		// its depth: the hold's cut is the walker's read of the column over the
		// feet, not this seam's.
		var cells = Map.ofEntries(Map.entry("0 0 0", liveData(Material.WATER, false)),
				Map.entry("0 0 1", liveData(Material.BUBBLE_COLUMN, false)),
				Map.entry("0 0 2", liveData(Material.SEAGRASS, false)),
				Map.entry("0 0 3", liveData(Material.TALL_SEAGRASS, false)),
				Map.entry("0 0 4", liveData(Material.KELP, false)),
				Map.entry("0 0 5", liveData(Material.KELP_PLANT, false)),
				Map.entry("0 0 6", liveData(Material.OAK_SLAB, true)),
				Map.entry("0 0 7", liveData(Material.LAVA, false)),
				Map.entry("0 0 8", liveData(Material.OAK_SLAB, false)),
				Map.entry("0 0 9", liveData(Material.STONE, false)), Map.entry("0 0 11", liveWater(6)));
		var live = liveWorld(cells);
		var seam = PathWalker.WORLD_CLEARANCE;
		assertTrue(seam.water(live, 0, 0, 0), "water read dry");
		assertTrue(seam.water(live, 0, 0, 1), "a bubble column read dry");
		assertTrue(seam.water(live, 0, 0, 2), "seagrass read dry");
		assertTrue(seam.water(live, 0, 0, 3), "tall seagrass read dry");
		assertTrue(seam.water(live, 0, 0, 4), "kelp read dry");
		assertTrue(seam.water(live, 0, 0, 5), "a kelp plant read dry");
		assertTrue(seam.water(live, 0, 0, 6), "a waterlogged slab read dry");
		assertTrue(seam.water(live, 0, 0, 11), "flowing water read dry");
		assertFalse(seam.water(live, 0, 0, 7), "lava read as water");
		assertFalse(seam.water(live, 0, 0, 8), "a dry slab read as water");
		assertFalse(seam.water(live, 0, 0, 9), "stone read as water");
		assertFalse(seam.water(live, 0, 0, 10), "air read as water");
		assertEquals(6, seam.waterLevel(live, 0, 0, 11), "a level-6 stand named another level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 0), "a source named a level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 6), "a waterlogged slab named a level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 7), "lava named a level");
	}

	// Story 7.17's Package W3: a body the walk no longer describes, and a
	// breath that runs out under the surface. A walker walking to a goal that
	// stands - or floats, since its bob is its ground - past
	// PathWalker.OFF_PATH_DISTANCE from the stretch of track it is driving
	// searches again from where it is, once per straying: meanwhile its old
	// path drives nothing and counts nothing toward the stuck delay, and a
	// search that brings nothing back ends the walk. A body whose eyes are
	// under the water with PathWalker.BREATH_GUARD ticks of air or less left
	// is driven for its head: jump held and sprint given up over the drive's
	// own keys, and a bank dip cut short into its rise. A body in the air is
	// never read as strayed, a body inside the distance keeps its walk, a
	// followed path has no finder to ask, and a body that reports no breath
	// at all keeps W0's hold and W0b's bounds alone. The review rows: a finder
	// that throws synchronously leaves no coast, an armed exit yields its tick
	// to a body flung past the distance, a body walking the chord of a line
	// over an octile zigzag stays on its track, and a driven parkour landing
	// past its cursor is not a stray.

	@Test
	void aBodyStrayedOffItsTrackSearchesAgainFromWhereItStands() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(1, finder.searches.size(), "a walk on its track searched again");
		body.applied();

		// Dropped ten blocks aside, standing on the ground: past the distance, with a
		// goal it owns a finder for.
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "the stray ended the walk");
		assertEquals(2, finder.searches.size(), "a body 10 blocks off its track did not re-search");
		assertEquals(10.5, finder.froms.getLast().getX(), 1e-9, "the stray was searched from elsewhere than the body");
		assertEquals(1.5, finder.froms.getLast().getZ(), 1e-9, "the stray was searched from elsewhere than the body");
		assertEquals(6.5, finder.goals.getLast().getZ(), 1e-9, "the stray searched for another goal");
		assertEquals(NEUTRAL, movement(body.applied()), "the tick that asked the search drove the track it left");
	}

	@Test
	void aStrayWaitsItsSearchOutWithoutCallingItselfStuck() {
		var walker = walker(3);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(2, finder.searches.size());
		// The stuck delay of 3 ticks is long gone with the search still running,
		// and the same straying is never asked twice: a distance watchdog would
		// report STUCK on the very fall this search was asked to answer.
		for (int i = 1; i <= 10; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the stray was given up at tick " + i);
			assertEquals(NEUTRAL, movement(body.applied()), "the wait drove its old track at tick " + i);
		}
		assertEquals(2, finder.searches.size(), "one straying searched twice");
	}

	@Test
	void aStrayedSwimmerWaitsWithItsHeadUp() {
		// The coasting tick of a body sunk in a two-deep pool: the neutral
		// write of the wait for a first path, W0's held jump and all - the keys
		// are given up, the head is not.
		for (int z = 1; z <= 2; z++) {
			water.add("10 0 " + z);
			water.add("10 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the wait for a stray's path lost the swim's hold");
	}

	@Test
	void thePathThatFindsAStrayedBodyReplacesTheOneItLeft() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var left = straight(6);
		finder.searches.getFirst().complete(left);
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(left, walker.getPath(), "the path the body left was dropped before its own came back");
		var found = path(10, 0, 1, 10, 0, 2, 10, 0, 3);
		finder.searches.getLast().complete(found);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(found, walker.getPath(), "the search that answered the stray was never adopted");
		assertEquals(walking(0f, false), movement(body.applied()), "the walk did not come back to its body");
		assertEquals(2, finder.searches.size(), "the adopted path strayed again at once");
	}

	@Test
	void aStrayNoPathComesBackForEndsTheWalkStuck() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		finder.searches.getLast().completeExceptionally(new IllegalStateException("rule bug"));
		assertEquals(WalkStatus.STUCK, step(walker), "a stray whose search failed kept walking the track it left");
		assertEquals(NEUTRAL, movement(body.applied()), "the stuck write kept the stray's keys");
	}

	@Test
	void aBodyInTheAirIsNeverTakenForAStray() {
		// The three-level drop of a driven path, and the arc a body flies off its edge,
		// wide of the chord the two points draw: the same answer a parkour flight, a
		// climbing column and a knockback's hop give. Where the walk reads itself is
		// where the body comes down, never in the flight.
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, -3, 2, 0, -3, 3));
		step(walker);
		body.onGround = false;
		body.at(6.5, -1.2, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body mid-flight was given up");
		assertEquals(1, finder.searches.size(), "a body mid-air was read as strayed");
	}

	@Test
	void aBodyHangingInAClimbIsNotTakenForAStray() {
		// The slide of Story 7.10: the body hangs six levels above the column its own
		// cursor sits on, further from the track than any distance, and the climb's
		// physics, not a search, is what brings it back to the walk.
		climbable.add("0 6 0");
		climbable.add("0 5 0");
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.onGround = false;
		body.at(0.5, 6.0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the climb ended the walk");
		assertEquals(1, finder.searches.size(), "a body hanging in a climbable column was read as strayed");
		// Down at the ladder's foot, on its own track: the walk goes on, searched for
		// nothing.
		body.onGround = true;
		body.at(0.5, 0.0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the slid body came back as a stray");
	}

	@Test
	void aBodyPushedALittleOffItsTrackKeepsItsWalk() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var path = straight(6);
		finder.searches.getFirst().complete(path);
		step(walker);
		// Two blocks aside: the knockback of the integration row, which the
		// walker takes back on its own line rather than by searching.
		body.at(2.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body 2 blocks off its track re-searched");
		// Three and a half: a sprint run settling wide of the seam it braked
		// for, and the bob of a body floating on its own surface.
		body.at(4.0, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body 3.5 blocks off its track re-searched");
		// Four blocks past the last point of a path the cursor has not caught
		// up with: a leap that carried the body further than its aim, on a walk
		// still to be walked.
		body.at(0.5, 0, 10.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body ahead of its cursor re-searched");
		assertSame(path, walker.getPath(), "a body inside the distance dropped its path");
	}

	@Test
	void aFollowedPathIsNotReSearchedForAStray() {
		// follow() leaves the walker no finder to ask, so the re-search is a
		// rule of goal mode only: a strayed body keeps the patience of the path
		// it was handed, and the stall watchdog the wait for a goal's own search
		// sleeps through ends this walk as it always did.
		var walker = walker(3);
		walker.follow(straight(6));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(WalkStatus.STUCK, walker.tick(), "a followed path did not end on its own delay");
	}

	@Test
	void aBodyRunningOutOfBreathHoldsJumpAndGivesUpItsSprint() {
		// A lane under two cells of source water, run at the sprint pace: W0's
		// hold and the pace's sprint both written on a whole breath, and only the
		// climb left when the guard fires.
		for (int z = 1; z <= 5; z++) {
			water.add("0 0 " + z);
			water.add("0 1 " + z);
		}
		var walker = walker();
		walker.setPace(Pace.SPRINT);
		walker.follow(straight(12));
		body.underWater = true;
		for (int z = 1; z <= 3; z++) {
			body.at(0.5, 0, z + 0.5);
			assertEquals(WalkStatus.WALKING, step(walker), "the wet lane stopped at z " + z);
			assertEquals(walking(0f, true, true), movement(body.applied()), "the wet sprint tick at z " + z);
		}
		// The three ticks above ran on Body's own default of a whole tank: a body that
		// reports no breath at all is never guarded, and the guard sits under that
		// answer.
		assertTrue(PathWalker.BREATH_GUARD < Body.FULL_AIR, "the guard would fire on a full tank");

		// One tick of air above the guard: the run goes on.
		body.remainingAir = PathWalker.BREATH_GUARD + 1;
		body.at(0.5, 0, 4.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"air above the guard stopped the run before its time");

		// The guard: the climb, with the walk's heading and forward key kept.
		body.remainingAir = PathWalker.BREATH_GUARD;
		body.at(0.5, 0, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()),
				"the guard did not turn the breathless tick to a climb");

		// Dry eyes: the meter is low, the head is out of the water, and the run is on -
		// the guard is the breath of a body under the surface, not the meter alone.
		body.underWater = false;
		body.remainingAir = 1;
		body.at(0.5, 0, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "a body breathing dry was guarded");
		body.at(0.5, 0, 4.5);
		body.underWater = true;
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()), "a body under the surface kept its run");
	}

	@Test
	void aGaspingSwimmerCutsItsDipAndTurnsItToARise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not release the held jump");
		body.underWater = true;
		// A dip nowhere near its depth, a floor a block under the feet, and no
		// more breath than the sink costs: nothing but the guard turns this tick,
		// and it turns it upward.
		body.remainingAir = PathWalker.BREATH_GUARD + 1;
		body.at(0.5, 0.7, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "air above the guard ended the dip");
		body.remainingAir = PathWalker.BREATH_GUARD;
		body.at(0.5, 0.7, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "a gasping dip did not rise at once");
		// The rise a gasping dip begins is a fresh one, not the failure of a try: it
		// rides its six ticks of stall before one could be counted.
		for (int i = 0; i < 5; i++) {
			body.at(0.5, 0.7, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the cut-short dip failed a rise at tick " + i);
			assertEquals(walking(0f, true, true), movement(body.applied()),
					"the rise the guard began released its keys at tick " + i);
		}
	}

	@Test
	void aFinderThatThrowsOnAStrayLeavesNoCoastBehind() {
		// The ask sets the flag only once the search has really started: what a
		// finder throwing synchronously leaves behind is this tick's throw, not a
		// coast over a search that never ran (review W3).
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		finder.thrown = new IllegalStateException("no pool for the finder to swim");
		assertThrows(IllegalStateException.class, walker::tick, "the stray's throw was swallowed");
		// The walk runs on: the next tick reads the straying afresh, and a finder
		// that answers it now opens the episode the coast waits out.
		finder.thrown = null;
		assertEquals(WalkStatus.WALKING, step(walker), "the throw gave the walk up");
		assertEquals(2, finder.searches.size(), "the throw left the straying unasked");
		assertEquals(NEUTRAL, movement(body.applied()), "the re-ask drove its old track");
	}

	@Test
	void aBankExitFlungPastItsTrackYieldsTheTickToTheStray() {
		// An armed exit suspends the drive for the bank it was armed at, not for a
		// water across the room: a body flung past the distance is no dip toward
		// that wall, and the exit disarms as the hand-back does so the straying
		// gets its re-search (review W3).
		exitPool();
		for (int z = 4; z <= 5; z++) {
			water.add("10 0 " + z);
			water.add("10 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit did not arm at the bank");
		// Ten blocks aside, floating in deep water with its bank far behind: no
		// exit drives on at the old wall and no STUCK ends the walk in the
		// pond - one re-search, coasted with its head up.
		body.at(10.5, 0.5, 4.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the armed exit drove a body across the room");
		assertEquals(2, finder.searches.size(), "a stray from an armed exit did not re-search");
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the yield of an exit lost the swim's hold");
		for (int i = 0; i < 3; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the coast an exit yielded was given up");
		}
		assertEquals(2, finder.searches.size(), "one straying from an exit asked twice");
		// The path that lands adopts over the disarmed exit, and the walk runs on.
		finder.searches.getLast().complete(straight(6));
		assertEquals(WalkStatus.WALKING, step(walker));
	}

	@Test
	void aBodyWalkingTheChordOfItsOwnLineStaysOnItsTrack() {
		// The corridor at its worst case (review W3): the tick a line is taken
		// carries the cursor a full LOOKAHEAD across an octile zigzag standing some
		// two blocks and a half off its own chord. Measured to the cursor's point
		// alone, every tick of the chord walk would read as a stray; measured to
		// the stretch it drives, none does.
		floor(-1, -1, 21, 12);
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 5.5, 0, 11.5), finder, PathRule.ANY);
		// Six diagonal points to (5, 5), then six straight ones to (5, 11).
		var xyz = new int[12 * 3];
		for (int i = 0; i < 12; i++) {
			xyz[i * 3] = Math.min(i, 5);
			xyz[i * 3 + 2] = i;
		}
		finder.searches.getFirst().complete(path(xyz));
		// The line: the heading aims at the zigzag's far end, eleven points of path
		// past the cursor the body stood on.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawTo(5, 11), yaw(movement(body.applied())), 1e-3, "no line was taken across the zigzag");
		// Down the chord, roughly a block and a half of its length a tick: the
		// points the cursor leapt over are still the track being driven.
		for (int i = 1; i <= 9; i++) {
			double t = i / 10.0;
			body.at(0.5 + 5 * t, 0, 0.5 + 11 * t);
			assertEquals(WalkStatus.WALKING, step(walker), "the chord walk was given up at tick " + i);
			assertEquals(1, finder.searches.size(), "a body on its line's chord re-searched at tick " + i);
		}
	}

	@Test
	void aBodyFlungOffTheChordOfItsLineReSearchesLikeAnyStray() {
		// The second row on the same twelve-point line: the push the corridor rule
		// exists to catch. Beside the chord of its line and every point the cursor
		// leapt, the body is as strayed as one dropped off a walked path.
		floor(-8, -1, 21, 12);
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 5.5, 0, 11.5), finder, PathRule.ANY);
		var xyz = new int[12 * 3];
		for (int i = 0; i < 12; i++) {
			xyz[i * 3] = Math.min(i, 5);
			xyz[i * 3 + 2] = i;
		}
		finder.searches.getFirst().complete(path(xyz));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the line took a search of its own");
		// Near the chord's midpoint, six blocks west of it and of the zigzag's
		// closest point.
		body.at(-6.5, 0, 6.0);
		assertEquals(WalkStatus.WALKING, step(walker), "the fling off the line ended the walk");
		assertEquals(2, finder.searches.size(), "a body past its line's chord did not re-search");
		assertEquals(-6.5, finder.froms.getLast().getX(), 1e-9, "the stray was asked from elsewhere than the body");
		assertEquals(6.0, finder.froms.getLast().getZ(), 1e-9, "the stray was asked from elsewhere than the body");
		assertEquals(NEUTRAL, movement(body.applied()), "the stray off the chord drove its line");
	}

	// Story 7.17's Package W3b: the water the path did not plan. A hop that falls
	// short lands its body in a pond cell the track only crossed above: stood or
	// floating within PathWalker.OFF_PATH_DISTANCE of its chord, in water no point
	// of the driven stretch names, it asks W3's one search from where it is -
	// coasting past its stuck delay with the swim's head held up, then walking the
	// path that finds it - instead of driving a stall-count down to STUCK in the
	// wet. Planned water asks nothing: a swim or a wade whose points stand wet, a
	// drop into its own pond, an armed bank exit through its dip, a body stood dry
	// while its box grazes the channel, water hung at the head over a dry stand,
	// and everything still in the air keep the walk they own.

	/**
	 * The Jardin's pond in miniature: a hop from a grass bank at (0, 1, 2) onto the
	 * top of an open trapdoor at (0, 2, 0), whose plate stands against its cell's
	 * north face, over a strip of kelp one cell deep at z 0 and 1 - the stone floor
	 * leaves the body a hair's stand under the plate. Every cell of the track reads
	 * dry: the water the fall found is on no point of it.
	 */
	private void jardinPond() {
		solid.add("0 -1 0");
		solid.add("0 -1 1");
		solid.add("0 0 2");
		water.add("0 0 0");
		water.add("0 0 1");
		leaf(0, 1, 0, BlockModel.NORTH);
	}

	@Test
	void aBodySunkInWaterItsHopMissedSearchesAgainInsideTheDistance() {
		jardinPond();
		var walker = walker(10);
		walker.setPace(Pace.SPRINT);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, -6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 1, 2, 0, 2, 0, 0, 2, -1));
		body.at(0.5, 1, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the take-off drove its hop into a search");
		// The flight into the pond is not read: where the body comes down is where it
		// reads itself, the distance rule's own air gate kept.
		body.onGround = false;
		body.at(0.5, 0.5, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the fall into the pond ended the walk");
		assertEquals(1, finder.searches.size(), "the air over the pond was read as strayed");
		// The jump fell short: the body stands in the kelp at the plate's south face,
		// a block and two under the leaf top the cursor still aims, one and six from
		// its chord - inside the distance, and on no wet point of the track.
		body.onGround = true;
		body.at(0.5, 0.07, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the water stray gave the walk up");
		assertEquals(2, finder.searches.size(), "a body sunk in unplanned water did not re-search");
		assertEquals(0.5, finder.froms.getLast().getX(), 1e-9, "the water stray searched from elsewhere than the body");
		assertEquals(0.07, finder.froms.getLast().getY(), 1e-9,
				"the water stray searched from elsewhere than the body");
		assertEquals(0.5, finder.froms.getLast().getZ(), 1e-9, "the water stray searched from elsewhere than the body");
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the water stray coasted without the swim's hold");
		// It coasts past its stuck delay on the neutral keys, and asks its one
		// search once.
		for (int i = 1; i <= 25; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the water stray was given up at tick " + i);
			assertEquals(2, finder.searches.size(), "one water straying searched twice at tick " + i);
		}
		// The path that finds it in the pond adopts, and is walked.
		var out = path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3);
		finder.searches.getLast().complete(out);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(out, walker.getPath(), "the search that answered the water stray was never adopted");
		assertEquals(2, finder.searches.size(), "the adopted path strayed again at once");
	}

	@Test
	void aPlannedSwimOnWetPointsAsksNoWaterStray() {
		for (int z = 0; z <= 3; z++) {
			solid.add("0 -1 " + z);
			water.add("0 0 " + z);
			water.add("0 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
		// Stood sunk in the lane its path swims: the cells under both ends of the
		// driven stretch read wet, and that is the plan.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the planned swim died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a planned swim asked a water stray");
	}

	@Test
	void aBodySunkInAPondItsPathDropsIntoAsksNoWaterStray() {
		solid.add("0 1 0");
		solid.add("0 -1 1");
		water.add("0 0 1");
		water.add("0 1 1");
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 1, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 2, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		// The drop's own landing stands in the pond and the body sits on its floor
		// under it: the wet point plans the column through it.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the planned drop died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a drop into its own pond asked a water stray");
	}

	@Test
	void aWadingBodyOnWetPointsAsksNoWaterStray() {
		for (int z = 0; z <= 3; z++) {
			solid.add("0 -1 " + z);
			water.add("0 0 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
		// A cell-deep lane: past the hold's cut, so the body wades in water the
		// path names point by point.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the wading walk died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a wading path asked a water stray");
	}

	@Test
	void anArmedBankExitIsNotTakenForAWaterStray() {
		exitPool();
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(exitPath());
		// The dip arms against the bank: unplanned-looking water inside the
		// distance, but the exit is the plan, and while it drives its ticks the
		// stray reads are never asked - the rule sits where W3's distance sits.
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not arm at the bank");
		assertEquals(1, finder.searches.size(), "the water at an armed exit asked a stray");
		body.at(0.5, 0.3, 4.7);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the armed exit broke at tick " + i);
			assertEquals(1, finder.searches.size(), "the bank's own water asked a stray at tick " + i);
		}
	}

	@Test
	void aDryStandBesideTheChannelAsksNoWaterStray() {
		for (int z = 0; z <= 2; z++) {
			water.add("2 0 " + z);
			water.add("2 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		// Beside the channel, stood dry: the box reaches into the water's column,
		// the feet cell, the swim's read and the float's all read the bank's own
		// cell - a walk beside water is not in it.
		body.at(1.85, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the dry walk beside water broke at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a body stood dry beside the water asked a water stray");
	}

	@Test
	void waterOverADryStandAsksNoWaterStray() {
		// The chain the swim's cut would start: a wet layer hangs at the head over
		// a dry lane, the body stands on the lane's own dry floor, and every
		// re-asked path starts on such a dry cell too - water above dry feet is
		// not a body in water, and the walk carries on unsearched.
		for (int z = 0; z <= 6; z++) {
			solid.add("0 -1 " + z);
		}
		for (int z = 0; z <= 2; z++) {
			water.add("0 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		body.at(0.5, 0, 1.5);
		// W0's held jump on a driving tick pins that the swim's cut does stand
		// here: the water reads deep from the feet up, carried by the head's cell
		// alone - the exact read the rule must not take for a body in water.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the row does not stand in the swim's water");
		for (int i = 1; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the walk under the head's water broke at tick " + i);
			assertEquals(1, finder.searches.size(), "water over a dry stand re-searched at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "water at the head over a dry stand asked a water stray");
	}
}
