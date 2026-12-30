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
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Story 7.30: hops whose run-up comes from the side, so the body turns on the
 * take-off block, on the search's own paths, from starts spread over a stride.
 * A hop runs along x, by {@code a} blocks, and z, by {@code l}, from a take-off
 * at (0, 0); its run-up comes along ({@code dx}, {@code dz}).
 */
class HopInATurnIT {

	private static final int FEET_Y = FLOOR_Y + 1;

	private static final int[] LANES = {-10, 0, 10};

	/**
	 * The first only under a low ceiling, the others at a sprint's limit or near.
	 */
	private static final int[][] SPRINTED = {{2, 0, 0}, {3, 0, 0}, {3, 0, 1}, {4, 0, 0}, {3, 1, 0}, {2, 2, 0}};

	private enum Place {
		OPEN,
		/** The run-up climbs to the take-off by half blocks. */
		STAIRS,
		/**
		 * A block a body can step onto beside the first column of the gap, on the side
		 * the run-up comes from: the azalea of 193 10 116.
		 */
		BESIDE,
		/** Three blocks over the take-off: it caps the jump at 1.2. */
		CEILING,
		/** Two blocks over the first column of the gap only. */
		LOW_CEILING
	}

	private record Course(Pace pace, int a, int l, int rise, int dx, int dz, Place place) {
	}

	@ParameterizedTest
	@EnumSource
	void aWalkLands(Size size) throws Exception {
		assertLands(size, "turn-walk", courses(Pace.WALK, new int[][]{{2, 0, 0}, {2, 0, 1}, {2, 1, 0}}));
	}

	@ParameterizedTest
	@EnumSource
	void aSprintLands(Size size) throws Exception {
		assertLands(size, "turn-sprint", courses(Pace.SPRINT, SPRINTED));
	}

	@ParameterizedTest
	@EnumSource
	void theFastestPaceLands(Size size) throws Exception {
		assertLands(size, "turn-fastest", courses(Pace.FASTEST, SPRINTED));
	}

	/** Each hop, {@code {a, l, rise}}, after each turn, in each place it fits. */
	private static List<Course> courses(Pace pace, int[][] hops) {
		var courses = new ArrayList<Course>();
		for (var hop : hops) {
			boolean straight = hop[1] == 0;
			for (var way : straight ? new int[][]{{1, 0}, {1, 1}, {0, 1}} : new int[][]{{1, 0}, {0, 1}}) {
				for (var place : Place.values()) {
					// Under that ceiling the search offers no hop that rises
					if ((place != Place.BESIDE || straight && way[1] != 0) && (place != Place.CEILING || hop[2] == 0)
							&& (place == Place.LOW_CEILING) == (hop == SPRINTED[0])) {
						courses.add(new Course(pace, hop[0], hop[1], hop[2], way[0], way[1], place));
					}
				}
			}
		}
		return courses;
	}

	private static void assertLands(Size size, String name, List<Course> courses) throws Exception {
		var failures = new ArrayList<String>();
		try (var runner = new HopRunner(size, 0, FEET_Y, 0, LANES)) {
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
		int startY = course.place == Place.STAIRS ? -1 : 0;
		var paths = runner.search(course.pace, lane -> {
			// No shorter hop from the run-up, nor over the block beside the gap
			PathRule ownRow = (view, x, y, z) -> l != 0 || x <= runner.structure.cx || z == runner.structure.cz + lane;
			for (int back = 0; back <= RUN_UP; back++) {
				double y = course.place == Place.STAIRS ? Math.max(-1, -back / 2.0) : 0;
				runner.put(lane, -back * course.dx, y, -back * course.dz);
				if (back > 0 && course.dx != 0 && course.dz != 0) {
					runner.put(lane, -back * course.dx, y, (-back - 1) * course.dz);
				}
			}
			if (course.place == Place.LOW_CEILING) {
				runner.put(lane, 1, 3, 0);
			}
			if (course.place == Place.CEILING) {
				for (int x = -1; x <= a + 3; x++) {
					for (int z = -1; z <= l + 1; z++) {
						runner.put(lane, x, 4, z);
					}
				}
			}
			if (course.place == Place.BESIDE) {
				runner.put(lane, 1, 1, -course.dz);
				var carpet = runner.at(lane, 1, 1, -course.dz).getBlock();
				carpet.setType(Material.MOSS_CARPET, false);
				runner.structure.placed.add(carpet);
			}
			for (int on = 0; on < 4; on++) {
				runner.put(lane, a + on, course.rise, l);
			}
			return new Route(runner.at(lane, -RUN_UP * course.dx, startY, -RUN_UP * course.dz),
					runner.at(lane, a + 3, course.rise, l), ownRow);
		});
		for (int i = 0; i < LANES.length; i++) {
			var takeOff = runner.at(LANES[i], 0, 0, 0).getBlock();
			var landing = runner.at(LANES[i], a, course.rise, l).getBlock();
			var points = paths.get(i).getPoints().stream().map(Location::getBlock).toList();
			if (!paths.get(i).canReachFinalPoint() || !points.contains(takeOff)
					|| points.indexOf(landing) != points.indexOf(takeOff) + 1) {
				failures.add(course + ": not offered, " + points);
				return;
			}
		}
		for (var failure : runner.walk(paths, course.pace, 0,
				(lane, back) -> runner.at(lane, back * course.dx, startY, back * course.dz),
				drive -> drive.walker.getStatus() == WalkStatus.ARRIVED
						&& drive.lowest() >= Math.min(startY, course.rise) - 0.01)) {
			failures.add(course + ", " + failure);
		}
	}
}
