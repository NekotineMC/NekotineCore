package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The spots a body of half the size, the gravity and the step height fell at or
 * ended stuck, with a normal body where it takes the same way.
 */
class PathWalkerSmallBodySpotsTest extends PathWalkerFixture {

	private static final Reading STAIRS = new Reading(Kind.FLOOR, 0.5, 1, 0);

	private void setSize(boolean small) {
		if (small) {
			shrink();
			return;
		}
		body.scale = 1;
		body.gravity = Body.GRAVITY;
		body.stepHeight = 1.1;
	}

	/** @return the keys of a body that came from the first place to the second */
	private List<String> move(PathWalker walker, double x, double y, double z, double toX, double toY, double toZ) {
		body.at(x, y, z);
		step(walker);
		body.at(toX, toY, toZ);
		step(walker);
		return movement(body.applied());
	}

	/**
	 * A path past a fence at 2, along x or z, whose open side is the high or low
	 * one.
	 */
	private PathWalker pastFence(boolean alongX, boolean high, boolean ledge) {
		clearWorld();
		posts.clear();
		for (int at = 0; at <= 7; at++) {
			for (int across = high || ledge ? 0 : -1; across <= (high && !ledge ? 1 : 0); across++) {
				solid.add(alongX ? at + " -1 " + across : across + " -1 " + at);
			}
			// A wall on the other side leaves one way past
			int wall = high ? -1 : 1;
			solid.add(alongX ? at + " 0 " + wall : wall + " 0 " + at);
		}
		posts.put(alongX ? "2 0 0" : "0 0 2", FENCE);
		var xyz = new int[8 * 3];
		for (int at = 0; at <= 7; at++) {
			xyz[at * 3 + (alongX ? 0 : 2)] = at;
		}
		body.at(0.5, 0, 0.5);
		var walker = fastest(path(xyz));
		step(walker);
		return walker;
	}

	@Test
	void aBodySwervingPastPostsStaysOnTheirLedge() {
		for (var stepHeight : new double[]{0.55, 0.6, 1.1}) {
			boolean small = stepHeight == 0.55;
			// The room ends at 1.25 for a normal body, 1.1 for a small one
			double end = small ? 1.1 : 1.25;
			for (boolean alongX : new boolean[]{true, false}) {
				for (boolean high : new boolean[]{true, false}) {
					for (boolean ledge : new boolean[]{true, false}) {
						setSize(small);
						body.stepHeight = stepHeight;
						var walker = pastFence(alongX, high, ledge);
						double from = high ? end - 0.09 : 1 - end + 0.09;
						double to = high ? end - 0.01 : 1 - end + 0.01;
						var keys = alongX
								? move(walker, 1.2, 0, from, 1.4, 0, to)
								: move(walker, from, 0, 1.2, to, 0, 1.4);
						double heading = Math.toRadians(yaw(keys));
						double along = alongX ? -Math.sin(heading) : Math.cos(heading);
						double out = (alongX ? Math.cos(heading) : -Math.sin(heading)) * (high ? 1 : -1);
						var what = "step height " + stepHeight + ", along x " + alongX + ", high side " + high
								+ ", ledge " + ledge + ": " + keys;
						// Its step across keeps 0.044: rest on the aim needs a push back, not all of it
						assertEquals(ledge, out < -0.6, "steers back, " + what);
						assertTrue(along > 0.1, "goes on along the ledge, " + what);
						assertEquals(!ledge && !small, keys.contains("jump true"), "sprint-jumps, " + what);
					}
				}
			}
		}
	}

	@Test
	void aSlowBodyBesidePostsHeadsForItsAim() {
		posts.put("2 0 0", FENCE);
		floor(0, 0, 4, 0);
		setSize(true);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0));
		step(walker);
		var keys = move(walker, 1.2, 0, 0.6, 1.3, 0, 0.62);
		assertEquals(yawToAim(1.5, (0.775 + 1.1) / 2), yaw(keys), 1e-3);
	}

	@Test
	void aLightBodyCrossingToTheNextVineStaysUnderTheTopOfItsCell() {
		for (int z = 0; z <= 1; z++) {
			climbable.add("0 1 " + z);
			climbFaces.put("0 1 " + z, BlockModel.WEST);
		}
		var path = new Hinted(path(0, 0, 0, 0, 1, 0, 0, 1, 1), Set.of(), Set.of(1, 2));
		body.onGround = false;
		for (boolean small : new boolean[]{false, true}) {
			setSize(small);
			double climbed = (0.2 - body.gravity) * 0.98;
			for (double at : new double[]{1.3, 1.6}) {
				var walker = walker();
				body.at(0.3, at - climbed, 0.5);
				walker.follow(path);
				step(walker);
				body.at(0.3, at, 0.55);
				step(walker);
				double straight = yawToAim(0.5, 1.5);
				double heading = yaw(movement(body.applied()));
				assertEquals(small && at == 1.6, Math.abs(heading - straight) < 1e-3,
						"small: " + small + ", " + at + " up, heading " + heading);
			}
		}
	}

	@Test
	void aSmallBodyJumpsIntoRungsFromTheMiddleWhereItCouldSlideUnderTheirWall() {
		floor(-1, -1, 1, 1);
		climbable.add("0 1 0");
		climbFaces.put("0 1 0", BlockModel.EAST);
		solid.add("1 1 0");
		var path = new Hinted(path(0, 0, 0, 0, 1, 0, 1, 2, 0), Set.of(), Set.of(1, 2));
		for (boolean small : new boolean[]{false, true}) {
			for (boolean wallBelow : new boolean[]{false, true}) {
				posts.remove("1 0 0");
				solid.remove("1 0 0");
				if (wallBelow) {
					solid.add("1 0 0");
				} else {
					posts.put("1 0 0", FENCE);
				}
				setSize(small);
				body.at(0.7, 0, 0.6);
				var walker = walker();
				walker.follow(path);
				step(walker);
				var keys = movement(body.applied());
				assertTrue(keys.contains("jump true"));
				assertEquals(small && !wallBelow ? yawToAim(0.5, 0.5) : -90, yaw(keys), 1e-3,
						"small: " + small + ", wall below: " + wallBelow);
			}
		}
	}

	@Test
	void aNarrowBodyLeapsOffStairsBeforeItsBoxLeavesTheirTop() {
		partial("0 -1 0", STAIRS);
		solid.add("0 -1 3");
		for (boolean small : new boolean[]{false, true}) {
			for (double y : new double[]{0, -0.5}) {
				setSize(small);
				body.at(0.5, y, 0.5);
				var walker = fastest(path(0, 0, 0, 0, 0, 3));
				var keys = move(walker, 0.5, y, 0.5, 0.5, y, 0.7);
				assertEquals(small && y == 0, keys.contains("jump true"), "small: " + small + ", at " + y);
			}
		}
	}

	@Test
	void aLightBodyThatWouldGlideOverItsTakeOffLeapsOffTheFloorAboveIt() {
		for (int z = -4; z <= -1; z++) {
			partial("0 0 " + z, SLAB);
		}
		solid.add("0 -1 0");
		solid.add("0 -1 2");
		for (boolean small : new boolean[]{false, true}) {
			for (double off : new double[]{0.2, 0.4}) {
				setSize(small);
				// Off the slab, with the ground still under it for this tick
				body.at(0.5, 0.5, -1.5);
				var walker = fastest(path(0, 1, -4, 0, 1, -3, 0, 1, -2, 0, 1, -1, 0, 0, 0, 0, 0, 2));
				step(walker);
				var keys = move(walker, 0.5, 0.5, off - 0.28, 0.5, 0.5, off);
				assertEquals(small && off == 0.4, keys.contains("jump true"), "small: " + small + ", " + off);
			}
		}
	}

	@Test
	void aBodyDownBesideThePlateOfItsCellJumpsOverIt() {
		// The stairs behind it, met from their low side, are no higher than its step
		floor(-1, 0, 0, 0);
		partial("1 0 0", STAIRS);
		solid.add("2 0 0");
		for (var stepHeight : new double[]{0.55, 0.6, 1.1}) {
			for (int face : new int[]{BlockModel.EAST, BlockModel.WEST}) {
				leaf(0, 0, 0, face);
				setSize(stepHeight == 0.55);
				body.stepHeight = stepHeight;
				body.at(0.5, 0, 0.5);
				var walker = walker();
				walker.follow(path(0, 1, 0, 1, 1, 0, 2, 1, 0));
				step(walker);
				assertEquals(stepHeight < 1 && face == BlockModel.EAST, movement(body.applied()).contains("jump true"),
						"step height " + stepHeight + ", plate at " + face);
			}
		}
	}

	@Test
	void aBodyStoppedByTheHighSideOfStairsJumpsThem() {
		floor(0, 0, 3, 0);
		partial("3 0 0", STAIRS);
		for (var stepHeight : new double[]{0.55, 0.6, 1.1}) {
			boolean small = stepHeight == 0.55;
			setSize(small);
			body.stepHeight = stepHeight;
			body.at(2.2, 0, 0.5);
			var walker = walker();
			walker.follow(path(2, 0, 0, 3, 1, 0));
			step(walker);
			double against = 3 - (small ? 0.15 : 0.3);
			var coming = move(walker, against - 0.2, 0, 0.5, against, 0, 0.5);
			assertTrue(coming.contains("jump false"), "jumps before anything stops it, " + stepHeight);
			step(walker);
			assertEquals(stepHeight < 1, movement(body.applied()).contains("jump true"), "step height " + stepHeight);
		}
	}

	@Test
	void aBodyStoppedByStairsOnALineJumpsThem() {
		room();
		for (int x = 6; x <= 13; x++) {
			for (int z = -1; z <= 6; z++) {
				partial(x + " 0 " + z, x == 6 ? STAIRS : SLAB);
			}
		}
		var xyz = new int[13 * 3];
		for (int i = 0; i <= 12; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 1] = i >= 6 ? 1 : 0;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		setSize(true);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(xyz));
		step(walker);
		body.at(5.85, 0, 2.5);
		step(walker);
		var coming = movement(body.applied());
		assertEquals(walking(yawTo(12, 5), false), coming, "not on a line that steps up");
		step(walker);
		assertEquals(walking(yawTo(12, 5), true), movement(body.applied()), "stays against the stairs");
	}

	@Test
	void aSmallBodyLeavingAPlateJumpsTheStepBeyondFromFurther() {
		// Its box leaves the plate, across x, 1.2 blocks from the step's middle
		leaf(0, -1, 0, BlockModel.EAST);
		solid.add("-1 0 0");
		setSize(true);
		body.at(0.95, 0, 0.9);
		var walker = walker();
		walker.follow(path(0, 0, 0, -1, 1, 0));
		var keys = move(walker, 0.95, 0, 0.9, 0.85, 0, 0.9);
		assertTrue(-0.5 + PathWalker.STEP_REACH < 0.85, "within the reach of a step");
		assertTrue(keys.contains("jump true"), "walks off the plate");
	}

	@Test
	void aSmallBodyLandsOnThePlateItsNextJumpStartsFrom() {
		leaf(0, -1, 0, BlockModel.SOUTH);
		floor(1, 0, 1, 0);
		solid.add("0 0 -1");
		setSize(true);
		// Rising by 0.35 it clears the step, by 0.05 it does not
		for (double rise : new double[]{0.05, 0.35}) {
			body.onGround = false;
			body.at(1.1, 0.6 - rise, 0.9);
			var walker = walker();
			walker.follow(path(1, 0, 0, 0, 0, 0, 0, 1, -1));
			step(walker);
			body.at(0.95, 0.6, 0.85);
			step(walker);
			double plate = (13 / 16.0 - 0.15 + 0.05 + 1 + 0.15 - 0.05) / 2;
			assertEquals(rise == 0.35 ? yawToAim(0.5, -0.5) : yawToAim(0.5, plate), yaw(movement(body.applied())), 1e-3,
					"rising by " + rise);
		}
	}
}
