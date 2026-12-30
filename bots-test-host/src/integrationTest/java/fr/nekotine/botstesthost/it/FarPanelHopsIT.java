package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.HopRunner.RUN_UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.botstesthost.it.HopRunner.Route;
import fr.nekotine.botstesthost.it.HopRunner.Size;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.WalkStatus;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.TrapDoor;
import org.junit.jupiter.api.Test;

/**
 * Story 7.22: hops onto a landing held by an open trapdoor alone, its panel on
 * the cell's far face, over a shaft or over a floor one step below the panel's
 * top, with the floor going on past it. The search may refuse such a hop; every
 * one it offers lands, from every start of a stride. A hop runs along x, by
 * {@code a} blocks, and z, by {@code l}, from a take-off at (0, 0).
 */
class FarPanelHopsIT {

	private static final int FEET_Y = FLOOR_Y + 1;

	private static final int[] LANES = {-10, 0, 10};

	private record Course(Pace pace, int a, int l, int rise, boolean floor) {
	}

	@Test
	void everyHopOfferedOntoAFarPanelLands() throws Exception {
		var courses = new ArrayList<Course>();
		for (var pace : List.of(Pace.WALK, Pace.SPRINT)) {
			for (int a = 2; a <= 4; a++) {
				for (int rise = a <= 3 ? 1 : 0; rise >= -2; rise--) {
					courses.add(new Course(pace, a, 0, rise, false));
				}
			}
			courses.add(new Course(pace, 2, 0, 1, true));
			courses.add(new Course(pace, 2, 1, 0, false));
			courses.add(new Course(pace, 3, 1, 0, false));
			courses.add(new Course(pace, 2, 2, 0, false));
		}
		var failures = new ArrayList<String>();
		var onPanel = new ArrayList<Course>();
		try (var runner = new HopRunner(Size.NORMAL, 0, FEET_Y, 0, LANES)) {
			runner.spawnBodies();
			for (var course : courses) {
				var paths = runner.search(course.pace, lane -> {
					// No way round: nothing beside the run-up's row
					PathRule ownRow = (view, x, y, z) -> course.l != 0 || x <= runner.structure.cx
							|| z == runner.structure.cz + lane;
					for (int back = 0; back <= RUN_UP; back++) {
						runner.put(lane, -back, 0, 0);
					}
					// An open trapdoor's panel stands on the face opposite its facing
					var panel = (TrapDoor) Material.SPRUCE_TRAPDOOR.createBlockData();
					panel.setFacing(BlockFace.WEST);
					panel.setHalf(TrapDoor.Half.BOTTOM);
					panel.setOpen(true);
					var cell = runner.at(lane, course.a, course.rise - 1, course.l).getBlock();
					cell.setBlockData(panel, false);
					runner.structure.placed.add(cell);
					if (course.floor) {
						runner.put(lane, course.a, course.rise - 1, course.l);
					}
					for (int on = 1; on <= 3; on++) {
						runner.put(lane, course.a + on, course.rise, course.l);
					}
					return new Route(runner.at(lane, -RUN_UP, 0, 0),
							runner.at(lane, course.a + 3, course.rise, course.l), ownRow);
				});
				if (paths.stream().noneMatch(path -> path.canReachFinalPoint())) {
					continue;
				}
				var offered = new ArrayList<Boolean>();
				for (int i = 0; i < LANES.length; i++) {
					var takeOff = runner.at(LANES[i], 0, 0, 0).getBlock();
					var landing = runner.at(LANES[i], course.a, course.rise, course.l).getBlock();
					var points = paths.get(i).getPoints().stream().map(Location::getBlock).toList();
					offered.add(paths.get(i).canReachFinalPoint() && points.contains(takeOff)
							&& points.indexOf(landing) == points.indexOf(takeOff) + 1);
				}
				if (offered.stream().distinct().count() > 1
						|| paths.stream().anyMatch(path -> !path.canReachFinalPoint())) {
					failures.add(course + ": the lanes are searched apart, " + offered);
					continue;
				}
				if (offered.getFirst()) {
					onPanel.add(course);
				}
				// A body short of the panel over a floor steps up onto it
				double lowest = Math.min(0, course.rise) - (course.floor ? 1 : 0) - 0.01;
				for (var failure : runner.walk(paths, course.pace, 0, (lane, back) -> runner.at(lane, back, 0, 0),
						drive -> drive.walker.getStatus() == WalkStatus.ARRIVED && drive.lowest() >= lowest)) {
					failures.add(course + ", " + failure);
				}
			}
		}
		assertEquals(List.of(), failures);
		// Below the take-off's level a far panel costs the hop nothing more
		for (var pace : List.of(Pace.WALK, Pace.SPRINT)) {
			var down = new Course(pace, 2, 0, -1, false);
			assertTrue(onPanel.contains(down), down + " is not offered onto its panel: " + onPanel);
		}
	}
}
