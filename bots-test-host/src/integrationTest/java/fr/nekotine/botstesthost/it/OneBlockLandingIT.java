package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.HopRunner.RUN_UP;

import fr.nekotine.botstesthost.it.HopRunner.Route;
import fr.nekotine.botstesthost.it.HopRunner.Size;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.WalkStatus;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Stairs;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Story 7.25: hops onto a landing one block long with air behind it, on the
 * search's own paths, from starts spread over a stride. A hop runs along x, by
 * {@code a} blocks, and z, by {@code l}, from a take-off at (0, 0).
 */
class OneBlockLandingIT {

	private static final int FEET_Y = FLOOR_Y + 1;

	/** The take-offs, one course each: their x, and their z. */
	private static final int TAKE_OFF_X = -5;
	private static final int[] LANES = {-9, -2, 5};

	/** Ticks a body is watched once its walk is over: it coasts on. */
	private static final int REST_TICKS = 30;

	/** How far the run-up stands over the take-off. */
	private enum RunUp {
		LEVEL, HALF_UP, ONE_UP
	}

	private enum After {
		/** Air: the path ends on the landing. */
		AIR,
		/** The same, the landing being stairs whose high half is the far one. */
		AIR_PAST_STAIRS_UP,
		/** The same, the high half being the near one. */
		AIR_PAST_STAIRS_DOWN,
		/** Air, then the same hop again, level, onto a floor. */
		HOP,
		/** Air, then a hop to the side over one block, onto a floor. */
		TURN,
		/** A floor, which the path runs along. */
		FLOOR,
		/** The same, one block lower. */
		LOWER_FLOOR
	}

	private record Course(Pace pace, int a, int l, double rise, RunUp runUp, After after) {
	}

	@ParameterizedTest
	@EnumSource
	void aSprintLandsStraightHops(Size size) throws Exception {
		var courses = new ArrayList<Course>();
		for (int a = 2; a <= 3; a++) {
			for (int rise = -1; rise <= 1; rise++) {
				for (var after : List.of(After.AIR, After.HOP)) {
					courses.add(new Course(Pace.SPRINT, a, 0, rise, RunUp.LEVEL, after));
					for (var runUp : RunUp.values()) {
						courses.add(new Course(Pace.FASTEST, a, 0, rise, runUp, after));
					}
				}
			}
		}
		assertLands(size, "one-block-straight", courses);
	}

	@ParameterizedTest
	@EnumSource
	void everyOtherHopLands(Size size) throws Exception {
		assertLands(size, "one-block-other",
				List.of(new Course(Pace.FASTEST, 4, 0, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 4, 0, -1, RunUp.LEVEL, After.AIR),
						// The body comes down on the take-off with little speed left (Story 7.30).
						new Course(Pace.FASTEST, 4, 0, 0, RunUp.ONE_UP, After.AIR),
						// The hop of 130 15 151, onto a slab, with air behind it.
						new Course(Pace.FASTEST, 3, 0, 0.5, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 2, 0, -1, RunUp.LEVEL, After.TURN),
						new Course(Pace.FASTEST, 3, 0, 0, RunUp.LEVEL, After.TURN),
						new Course(Pace.FASTEST, 1, 1, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 2, 1, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 1, 2, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 2, 2, 0, RunUp.LEVEL, After.HOP),
						new Course(Pace.FASTEST, 3, 1, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.FASTEST, 3, 2, 0, RunUp.LEVEL, After.AIR),
						new Course(Pace.WALK, 2, 0, 0, RunUp.LEVEL, After.HOP),
						new Course(Pace.WALK, 2, 0, -1, RunUp.ONE_UP, After.AIR),
						new Course(Pace.WALK, 2, 1, 0, RunUp.LEVEL, After.AIR)));
	}

	@ParameterizedTest
	@EnumSource
	void aHopLandsOnStairsFromEitherSide(Size size) throws Exception {
		var courses = new ArrayList<Course>();
		for (int a = 2; a <= 3; a++) {
			for (var after : List.of(After.AIR_PAST_STAIRS_UP, After.AIR_PAST_STAIRS_DOWN)) {
				courses.add(new Course(Pace.SPRINT, a, 0, 1, RunUp.LEVEL, after));
				courses.add(new Course(Pace.FASTEST, a, 0, 1, RunUp.LEVEL, after));
			}
		}
		assertLands(size, "one-block-stairs", courses);
	}

	@ParameterizedTest
	@EnumSource
	void aHopOntoAFloorThatGoesOnIsNotBraked(Size size) throws Exception {
		var courses = new ArrayList<Course>();
		for (int rise = -1; rise <= 1; rise++) {
			courses.add(new Course(Pace.WALK, 2, 0, rise, RunUp.LEVEL, After.FLOOR));
			courses.add(new Course(Pace.SPRINT, 2, 0, rise, RunUp.LEVEL, After.FLOOR));
			courses.add(new Course(Pace.FASTEST, 2, 0, rise, RunUp.LEVEL, After.FLOOR));
			courses.add(new Course(Pace.FASTEST, 3, 0, rise, RunUp.LEVEL, After.FLOOR));
		}
		courses.add(new Course(Pace.FASTEST, 2, 2, 0, RunUp.LEVEL, After.FLOOR));
		courses.add(new Course(Pace.FASTEST, 2, 0, 0, RunUp.LEVEL, After.LOWER_FLOOR));
		courses.add(new Course(Pace.FASTEST, 3, 0, 0, RunUp.LEVEL, After.LOWER_FLOOR));
		assertLands(size, "floor-that-goes-on", courses);
	}

	/** Fails for a hop that is not offered, too: every one of these is. */
	private static void assertLands(Size size, String name, List<Course> courses) throws Exception {
		var failures = new ArrayList<String>();
		try (var runner = new HopRunner(size, TAKE_OFF_X, FEET_Y, -90, LANES)) {
			runner.spawnBodies();
			for (var course : courses) {
				run(runner, course, failures);
			}
		}
		HopRunner.assertOnlyKnownMisses(size, name, failures);
	}

	private static void run(HopRunner runner, Course course, List<String> failures) throws Exception {
		int a = course.a;
		int l = course.l;
		int landingY = (int) Math.ceil(course.rise);
		double startY = course.runUp == RunUp.ONE_UP ? 1 : course.runUp == RunUp.HALF_UP ? 0.5 : 0;
		var paths = runner.search(course.pace, lane -> {
			for (int back = -RUN_UP; back < 0; back++) {
				runner.put(lane, back, startY, 0);
			}
			runner.put(lane, 0, 0, 0);
			var landing = runner.put(lane, a, course.rise, l);
			boolean stairs = course.after == After.AIR_PAST_STAIRS_UP || course.after == After.AIR_PAST_STAIRS_DOWN;
			if (stairs) {
				var data = (Stairs) Material.STONE_STAIRS.createBlockData();
				data.setFacing(course.after == After.AIR_PAST_STAIRS_UP ? BlockFace.EAST : BlockFace.WEST);
				landing.setBlockData(data, false);
			}
			for (int on = 0; on < 3 && course.after != After.AIR && !stairs; on++) {
				switch (course.after) {
					case HOP -> runner.put(lane, 2 * a + on, course.rise, 2 * l);
					case TURN -> runner.put(lane, a, course.rise, l + 2 + on);
					case LOWER_FLOOR -> runner.put(lane, a + 1 + on, course.rise - 1, l);
					default -> runner.put(lane, a + 1 + on, course.rise, l);
				}
			}
			var goal = switch (course.after) {
				case AIR, AIR_PAST_STAIRS_UP, AIR_PAST_STAIRS_DOWN -> runner.at(lane, a, landingY, l);
				case HOP -> runner.at(lane, 2 * a + 1, landingY, 2 * l);
				case TURN -> runner.at(lane, a, landingY, l + 3);
				case FLOOR -> runner.at(lane, a + 3, landingY, l);
				case LOWER_FLOOR -> runner.at(lane, a + 3, landingY - 1, l);
			};
			return new Route(runner.at(lane, -RUN_UP, startY, 0), goal, PathRule.ANY);
		});
		double lowest = Math.min(0, course.rise) - 0.01 - (course.after == After.LOWER_FLOOR ? 1 : 0);
		for (var failure : runner.walk(paths, course.pace, REST_TICKS, (lane, back) -> runner.at(lane, back, startY, 0),
				drive -> drive.path.canReachFinalPoint() && drive.walker.getStatus() == WalkStatus.ARRIVED
						&& drive.lowest() >= lowest && (course.after.compareTo(After.FLOOR) < 0 || !drive.braked))) {
			failures.add(course + ", " + failure);
		}
	}
}
