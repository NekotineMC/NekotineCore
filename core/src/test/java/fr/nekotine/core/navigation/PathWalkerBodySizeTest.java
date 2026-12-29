package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.navigation.physics.BlockModel;
import java.time.Duration;
import java.util.List;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

/**
 * Story 8.8: a body of half the size, the gravity and the step height of a
 * normal player's, 0.3 wide and 0.9 high, and one that changes on its way.
 */
class PathWalkerBodySizeTest extends PathWalkerFixture {

	private void shrink() {
		body.scale = 0.5;
		body.gravity = 0.04;
		body.stepHeight = 0.55;
	}

	@Test
	void aSmallBodyFloatsInLessWater() {
		// It bobs with 0.15 to 0.37 of water over its feet, a normal one with 0.52
		water.add("0 0 3");
		for (boolean small : new boolean[]{false, true}) {
			if (small) {
				shrink();
			}
			body.onGround = true;
			body.at(0.5, 2, 1.5);
			var walker = walker();
			walker.follow(path(0, 2, 0, 0, 2, 1, 0, 0, 3, 1, 0, 3));
			body.onGround = false;
			body.at(0.5, 0.6, 3.7);
			step(walker);
			assertEquals(small ? yawToAim(1.5, 3.5) : yawToAim(0.5, 3.5), yaw(movement(body.applied())), 1e-3,
					"small: " + small);
		}
	}

	@Test
	void anAnswerABodyNeverComesDownToTakeIsTakenAfterTheStuckDelay() {
		int stuckTicks = 5;
		var walker = walker(stuckTicks);
		var finder = new ManualFinder();
		body.at(0.5, 2, 1.5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(path(0, 2, 0, 0, 2, 1, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6));
		step(walker);
		var first = walker.getPath();
		body.at(10.5, 2, 1.5);
		step(walker);
		assertEquals(2, finder.searches.size(), "not searched from where it strayed to");
		body.onGround = false;
		for (int i = 0; i < 3 * stuckTicks; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "given up before the answer, tick " + i);
		}
		var second = path(10, 2, 1, 9, 2, 1, 8, 2, 1);
		finder.searches.getLast().complete(second);
		step(walker);
		assertSame(first, walker.getPath(), "a path was adopted in the air at once");
		for (int i = 0; i < stuckTicks; i++) {
			step(walker);
		}
		assertSame(second, walker.getPath(), "the answer was never taken");
	}

	@Test
	void aSmallBodyIsAimedWhereItsOwnBoxStandsOnAPlate() {
		// The plate ends at x 1.1875, and a block holds the body off x 1
		solid.add("0 0 0");
		leaf(1, -1, 0, BlockModel.WEST);
		shrink();
		body.at(1.5, 0, 1.5);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		step(walker);
		assertEquals(yawToAim((1.15 + 1.2875) / 2, 0.5), yaw(movement(body.applied())), 1e-3);
	}

	@Test
	void aSmallBodyPassesAPostCloserToIt() {
		// Off a fence that ends at 0.625, and over a floor that ends at 1
		posts.put("2 0 0", FENCE);
		floor(0, 0, 4, 1);
		shrink();
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0));
		step(walker);
		assertEquals(yawToAim(1.5, (0.775 + 1.1) / 2), yaw(movement(body.applied())), 1e-3);
	}

	@Test
	void aSmallBodyHopsCloserToThePostsOfItsLanding() {
		// The hop's band is a normal player's: -0.25 to 0.1375 in the pane's cell
		floor(0, 0, 0, 0);
		floor(3, 0, 3, 2);
		for (int z = 0; z <= 1; z++) {
			posts.put("3 0 " + z, PANE_NS);
			posts.put("3 1 " + z, PANE_NS);
		}
		var path = searched(Pace.FASTEST, 0, 0, 0, 3, 0, 1);
		assertNotNull(path.getHop(1).band(), "no hop beside the pane: " + path.getPoints());
		shrink();
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(path);
		step(walker);
		body.onGround = false;
		body.at(1.5, 1, 0.4);
		step(walker);
		double aim = 3 + (-0.1 + 0.2875) / 2;
		assertEquals(yawToAim(aim, path.getPoints().get(1).getBlockZ() + 0.5), yaw(movement(body.applied())), 1e-3);
	}

	@Test
	void aSmallBodyPassesAPointTwoBlocksOverItInAJump() {
		for (boolean small : new boolean[]{false, true}) {
			if (small) {
				shrink();
			}
			body.onGround = true;
			body.at(0.5, 0, 0.5);
			var walker = fastest(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3, 2, 0, 4));
			step(walker);
			body.onGround = false;
			body.at(0.5, 2.1, 2.3);
			step(walker);
			assertEquals(small ? yawTo(1, 3) : -180, yaw(movement(body.applied())), 1e-3, "small: " + small);
		}
	}

	@Test
	void aSmallBodySprintJumpsOnlyWhereItsLongerJumpFits() {
		for (var left : new double[]{6, 7.5, 8}) {
			body.scale = 1;
			body.gravity = Body.GRAVITY;
			for (boolean small : new boolean[]{false, true}) {
				if (small) {
					shrink();
				}
				body.at(0.5, 0, 12.5 - left);
				var walker = fastest(straight(12));
				step(walker);
				assertEquals(walking(0f, !small || left == 8, true), movement(body.applied()),
						left + " blocks left, small: " + small);
			}
		}
	}

	@Test
	void aBodyDownInAGapJumpsOutOfItWhereItCannotStepOut() {
		floor(0, 0, 0, 2);
		floor(0, 4, 0, 5);
		for (double down : new double[]{1, 2, 3}) {
			for (var stepHeight : new double[]{0.55, 1.1}) {
				shrink();
				body.stepHeight = stepHeight;
				body.at(0.5, 0, 2.5);
				var walker = walker();
				walker.follow(gapPath(1));
				step(walker);
				body.at(0.5, -down, 3.5);
				step(walker);
				assertEquals(walking(0f, down == 1 && stepHeight < 1 || down == 2, false), movement(body.applied()),
						down + " down, step height " + stepHeight);
			}
		}
	}

	@Test
	void aSmallBodyThatJumpsOutOntoAPlateHoldsForwardToTheTop() {
		// Its box is against the plate, which takes its step away
		floor(0, 0, 0, 2);
		leaf(0, -1, 4, BlockModel.NORTH);
		shrink();
		body.at(0.5, 0, 2.5);
		var walker = fastest(gapPath(1));
		step(walker);
		body.at(0.5, -1, 3.85);
		step(walker);
		assertTrue(movement(body.applied()).containsAll(List.of("forward true", "jump true")));
		body.onGround = false;
		for (double up = 0.42; up < 1.5; up += 0.35) {
			body.at(0.5, -1 + up, 3.85);
			step(walker);
			assertTrue(movement(body.applied()).containsAll(List.of("forward true", "backward false")),
					"lets go " + up + " up");
		}
	}

	@Test
	void aSmallBodyBrakesBesidePostsByItsOwnWidth() {
		// The posts stop it at z 3.2875, and it may come down 0.3 past them
		floor(0, 0, 0, 0);
		floor(0, 3, 0, 3);
		posts.put("0 0 3", new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0));
		posts.put("0 1 3", new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0));
		var path = searched(Pace.FASTEST, 0, 0, 0, 0, 0, 3);
		assertNotNull(path.getHop(1).band());
		shrink();
		for (double past : new double[]{0.25, 0.35}) {
			body.onGround = true;
			body.at(0.5, 0, 0.5);
			var walker = walker();
			walker.setPace(Pace.FASTEST);
			walker.follow(path);
			step(walker);
			body.onGround = false;
			// One tick over the floor: it falls 0.1, and goes on by its step and the key
			double at = 3.2875 + past - 0.1 * 0.91 - 0.0255;
			body.at(0.5, 0.11, at - 0.1);
			step(walker);
			body.at(0.5, 0.05, at);
			step(walker);
			assertEquals(past > 0.3, movement(body.applied()).contains("backward true"), past + " past the posts");
		}
	}

	@Test
	void aSmallBodyLeapsBeforeItsOwnBoxLeavesTheTakeOff() {
		// Too slow for the hop, it would run on over a normal body's 0.8
		floor(0, 0, 0, 0);
		floor(0, 5, 0, 5);
		body.scale = 0.5;
		body.at(0.5, 0, 0.98);
		var walker = fastest(path(0, 0, 0, 0, 0, 5));
		step(walker);
		body.at(0.5, 0, 1.03);
		step(walker);
		assertTrue(movement(body.applied()).contains("jump true"), "runs off its take-off");
	}

	@Test
	void aLightBodyBrakesForALandingItWouldOvershoot() {
		// A normal body comes down short of it, and holds forward all the way
		floor(0, 0, 0, 0);
		floor(0, 5, 0, 5);
		for (boolean small : new boolean[]{false, true}) {
			if (small) {
				shrink();
			}
			body.onGround = true;
			body.at(0.5, 0, 1.2);
			var walker = fastest(path(0, 0, 0, 0, 0, 5));
			step(walker);
			body.onGround = false;
			double brakesAt = 0;
			double at = 1.2;
			double stride = 0.48;
			double y = 0;
			for (double rise = 0.42; y + rise > 0 && brakesAt == 0; rise = (rise - body.gravity) * 0.98) {
				at += stride;
				y += rise;
				body.at(0.5, y, at);
				step(walker);
				if (movement(body.applied()).contains("backward true")) {
					brakesAt = y;
				}
				stride = stride * (rise == 0.42 ? 0.546 : 0.91) + 0.0255;
			}
			assertEquals(small, brakesAt > 0, "small: " + small);
			assertTrue(brakesAt < 1, "brakes only once " + brakesAt + " up, too late");
		}
	}

	@Test
	void aBodyThatShrinksOnItsWayIsAimedAnew() {
		solid.add("0 0 0");
		leaf(1, -1, 0, BlockModel.WEST);
		body.at(1.5, 0, 1.5);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		step(walker);
		assertEquals(yawToAim((1.3 + 1.4375) / 2, 0.5), yaw(movement(body.applied())), 1e-3);
		shrink();
		step(walker);
		assertEquals(yawToAim((1.15 + 1.2875) / 2, 0.5), yaw(movement(body.applied())), 1e-3);
	}

	@Test
	void aBodyThatNoLongerStepsUpTheRiseOfItsLineJumpsIt() {
		room();
		for (int x = 6; x <= 13; x++) {
			for (int z = -1; z <= 6; z++) {
				solid.add(x + " 0 " + z);
			}
		}
		var xyz = new int[13 * 3];
		for (int i = 0; i <= 12; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 1] = i >= 6 ? 1 : 0;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		body.stepHeight = 1.1;
		var walker = walker();
		walker.follow(path(xyz));
		step(walker);
		body.at(5.3, 0, 2.5);
		step(walker);
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()), "not on a line that steps up");
		body.stepHeight = 0.55;
		step(walker);
		assertTrue(movement(body.applied()).contains("jump true"), "walks into the rise");
	}

	@Test
	void aSmallBodyIsInAScaffoldingColumnSooner() {
		scaffolding.add("0 0 0");
		scaffolding.add("0 1 0");
		shrink();
		body.at(0.8, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 1, 0));
		step(walker);
		assertTrue(movement(body.applied()).containsAll(List.of("forward false", "jump true")));
	}

	@Test
	void aBodyWithNoGravityIsStillDriven() {
		floor(0, 0, 0, 12);
		for (double gravity : new double[]{0, -0.08}) {
			body.gravity = gravity;
			assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
				body.onGround = true;
				body.at(0.5, 0, 0.5);
				assertEquals(WalkStatus.WALKING, step(fastest(straight(12))));
				body.at(0.5, 0, 2.85);
				var walker = fastest(gapPath(2));
				assertEquals(WalkStatus.WALKING, step(walker));
				body.onGround = false;
				body.at(0.5, 0.42, 3.2);
				assertEquals(WalkStatus.WALKING, step(walker));
				body.at(0.5, 0.84, 3.6);
				assertEquals(WalkStatus.WALKING, step(walker));
			});
		}
	}
}
