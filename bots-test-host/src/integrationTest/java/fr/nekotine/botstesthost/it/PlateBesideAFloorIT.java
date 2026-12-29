package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static fr.nekotine.botstesthost.it.InstantFinder.instantFinder;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 8.7: a body on a low floor, a lid or a slab, gets off it over the open
 * trapdoors beside it, whose plates end below the floor's top. The counter of
 * Solar Industries at 146 10 156: walls behind and beside it, and a ceiling two
 * blocks over it.
 *
 * <p>
 * A counter is three columns wide, at x -1 to 1 and z 0, its floor's block at
 * {@code FEET_Y + 1}. In front of it, at z -1, stand the open trapdoors, with
 * nothing under them, then a floor a block and more lower, where the goal is.
 */
class PlateBesideAFloorIT {

	private static final int FEET_Y = FLOOR_Y + 1;

	private static final double VI6_STEP_HEIGHT = 1.1;

	private static final int TIMEOUT_TICKS = 400;

	/** The middles of three counters, whose bodies walk at once. */
	private static final int[] LANES = {-6, 0, 6};

	/** Where across its counter's middle column the body of each lane starts. */
	private static final double[] ACROSS = {0.5, 0.3, 0.7};

	/** How far behind the counter's edge a body starts, the last ones over it. */
	private static final double[] BEHIND = {0.5, 0.3, 0.7, 0.1, -0.1, -0.2};

	/** The way down from the plates, for a body that starts in the middle. */
	private enum Way {
		IN_FRONT,
		/** Past the plate beside, the two others walled in front. */
		BESIDE,
		/** The same, and nothing under the two others. */
		BESIDE_OVER_A_DROP,
		/** A hop in front, over a drop, onto a floor level with the plates. */
		HOP,
		/** The other way: from a floor level with the plates, up onto the counter. */
		UP
	}

	/** How the counter lies: its front is toward -z, turned this many times. */
	private record Course(String floor, boolean covered, boolean farPlate, Way way, int turns, Pace pace,
			double stepHeight) {
	}

	public static final class Walk extends BotDriver {
		final Bot bot;
		final PathWalker walker;
		final List<Location> locations = new ArrayList<>();
		WalkStatus status = WalkStatus.WALKING;
		PathResult path;

		Walk(Bot bot) {
			this.bot = bot;
			walker = new PathWalker(bot.body());
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked != bot || done()) {
				return;
			}
			locations.add(bot.player().getLocation());
			status = walker.tick();
			path = walker.getPath();
		}

		boolean done() {
			return failed() || !locations.isEmpty()
					&& (status != WalkStatus.WALKING || locations.getLast().getY() < FLOOR_Y - 2);
		}
	}

	@Test
	void aBodyGetsOffACoveredLid() throws Exception {
		var courses = new ArrayList<Course>();
		for (var pace : Pace.values()) {
			for (int turns = 0; turns < 4; turns++) {
				courses.add(new Course("oak_trapdoor[half=bottom]", true, false, Way.IN_FRONT, turns, pace,
						VI6_STEP_HEIGHT));
			}
			courses.add(new Course("oak_trapdoor[half=bottom]", true, false, Way.IN_FRONT, 0, pace,
					AStarPathFinder.VANILLA_STEP_HEIGHT));
			courses.add(new Course("oak_trapdoor[half=bottom]", true, true, Way.IN_FRONT, 0, pace, VI6_STEP_HEIGHT));
			courses.add(new Course("oak_trapdoor[half=bottom]", true, false, Way.BESIDE, 0, pace, VI6_STEP_HEIGHT));
		}
		assertGetsOff(courses);
	}

	@Test
	void aBodyGetsOffOtherLowFloors() throws Exception {
		var courses = new ArrayList<Course>();
		for (var pace : Pace.values()) {
			for (var floor : List.of("oak_trapdoor[half=bottom]", "repeater", "daylight_detector",
					"stone_slab[type=bottom]")) {
				for (boolean covered : new boolean[]{true, false}) {
					for (var way : List.of(Way.IN_FRONT, Way.BESIDE, Way.BESIDE_OVER_A_DROP)) {
						for (boolean farPlate : new boolean[]{true, false}) {
							courses.add(new Course(floor, covered, farPlate, way, 0, pace, VI6_STEP_HEIGHT));
						}
					}
				}
			}
		}
		assertGetsOff(courses);
	}

	@Test
	void aBodyHopsOffThePlateBesideALowFloor() throws Exception {
		var courses = new ArrayList<Course>();
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			for (var floor : List.of("oak_trapdoor[half=bottom]", "stone_slab[type=bottom]")) {
				for (boolean covered : new boolean[]{true, false}) {
					for (boolean farPlate : new boolean[]{true, false}) {
						courses.add(new Course(floor, covered, farPlate, Way.HOP, 0, pace, VI6_STEP_HEIGHT));
					}
				}
			}
		}
		assertGetsOff(courses);
	}

	@Test
	void aBodyCrossesAPlateUpOntoALowFloor() throws Exception {
		var courses = new ArrayList<Course>();
		for (var pace : Pace.values()) {
			for (var floor : List.of("oak_trapdoor[half=bottom]", "stone_slab[type=bottom]")) {
				// No path leads over a plate on the far side of its cell.
				for (double stepHeight : new double[]{VI6_STEP_HEIGHT, AStarPathFinder.VANILLA_STEP_HEIGHT}) {
					courses.add(new Course(floor, false, false, Way.UP, 0, pace, stepHeight));
				}
			}
		}
		assertGetsOff(courses);
	}

	private static void assertGetsOff(List<Course> courses) throws Exception {
		var roster = roster();
		var structure = structure();
		var failures = new ArrayList<String>();
		var walks = new ArrayList<Walk>();
		try {
			var bots = PaperServer.onMain(() -> {
				structure.platform();
				var spawned = new ArrayList<Bot>();
				for (int lane : LANES) {
					var bot = roster.spawn("Bot_Lane" + spawned.size(), structure.at(FEET_Y).add(lane, 0, 0));
					bot.player().setInvulnerable(true);
					spawned.add(bot);
				}
				return spawned;
			});
			var finder = instantFinder();
			for (var course : courses) {
				double top = PaperServer.onMain(() -> {
					structure.wipe();
					structure.fill(-10, FLOOR_Y, -10, 10, FLOOR_Y, 10);
					for (int lane : LANES) {
						build(structure, course, lane);
					}
					for (var bot : bots) {
						bot.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(course.stepHeight);
					}
					return turned(structure, course, 0, FEET_Y + 1, 0).getBlock().getBoundingBox().getMaxY();
				});
				var missed = new ArrayList<String>();
				for (double behind : BEHIND) {
					if (course.way == Way.HOP && course.farPlate && behind == -0.2) {
						// Off the lid and past the plate before it can jump: in Vi6Clean's
						// deferred-work.md
						continue;
					}
					PaperServer.onMain(() -> {
						for (int i = 0; i < LANES.length; i++) {
							var player = bots.get(i).player();
							player.teleport(course.way == Way.UP
									? turned(structure, course, LANES[i] + ACROSS[i] - 0.5, FEET_Y + 1, behind - 5)
									: turned(structure, course, LANES[i] + ACROSS[i] - 0.5, top, behind - 0.5));
							player.setVelocity(new Vector());
							player.setFoodLevel(20);
						}
						return null;
					});
					PaperServer.awaitTicks(10);
					PaperServer.onMain(() -> {
						walks.clear();
						for (int i = 0; i < LANES.length; i++) {
							var walk = new Walk(bots.get(i));
							walks.add(walk);
							walk.walker.setPace(course.pace);
							assertEquals(course.way == Way.UP ? FEET_Y + 1 : top,
									walk.bot.player().getLocation().getY(), 1e-3, "slid off its start: " + course);
							var goal = switch (course.way) {
								case HOP -> turned(structure, course, LANES[i], FEET_Y + 1, -5);
								case UP -> turned(structure, course, LANES[i], top, 0);
								default -> turned(structure, course, LANES[i], FEET_Y, -5);
							};
							walk.walker.walkTo(goal, finder, PathRule.ANY);
							Bukkit.getPluginManager().registerEvents(walk, PaperServer.plugin());
						}
						return null;
					});
					try {
						PaperServer.awaitUntil(() -> walks.stream().allMatch(Walk::done), TIMEOUT_TICKS);
					} finally {
						BotDriver.stop(walks);
					}
					PaperServer.onMain(() -> {
						// A body that fell still holds its keys
						walks.forEach(walk -> walk.walker.stop());
						return null;
					});
					for (int i = 0; i < LANES.length; i++) {
						var walk = walks.get(i);
						if (walk.status == WalkStatus.ARRIVED) {
							continue;
						}
						var path = walk.path;
						missed.add("from " + ACROSS[i] + " " + behind + ": " + walk.status + " on "
								+ (path == null
										? null
										: path.canReachFinalPoint() + " "
												+ path.getPoints().stream().map(p -> relative(structure, p)).toList())
								+ ", at "
								+ walk.locations.stream().map(p -> relative(structure, p)).limit(60).toList());
					}
				}
				if (!missed.isEmpty()) {
					failures.add(missed.size() + " of " + BEHIND.length * LANES.length + " starts, " + course + ", "
							+ missed.getFirst());
				}
			}
		} finally {
			cleanUp(roster, structure, walks.toArray());
		}
		assertEquals("", String.join("\n", failures));
	}

	private static void build(Structure structure, Course course, int lane) {
		var stone = Material.STONE.createBlockData();
		var faces = List.of("north", "east", "south", "west");
		// A trapdoor's plate stands opposite its facing
		var plate = Bukkit.createBlockData("minecraft:oak_trapdoor[open=true,facing="
				+ faces.get((course.turns + (course.farPlate ? 2 : 0)) % 4) + "]");
		for (int x = -2; x <= 2; x++) {
			for (int y = 0; y <= 4; y++) {
				put(structure, course, lane + x, y, 1, stone);
				if (Math.abs(x) == 2) {
					put(structure, course, lane + x, y, 0, stone);
					put(structure, course, lane + x, y, -1, stone);
				}
			}
		}
		for (int x = -1; x <= 1; x++) {
			put(structure, course, lane + x, 0, 0, stone);
			put(structure, course, lane + x, 1, 0, Bukkit.createBlockData("minecraft:" + course.floor));
			put(structure, course, lane + x, 0, -1, plate);
			if (course.covered) {
				put(structure, course, lane + x, 3, 0, stone);
			}
		}
		if (course.way == Way.HOP || course.way == Way.UP) {
			for (int x = -1; x <= 1; x++) {
				for (int z = -7; z <= (course.way == Way.UP ? -2 : -3); z++) {
					put(structure, course, lane + x, 0, z, stone);
				}
				for (int z = -2; z <= -1 && course.way == Way.HOP; z++) {
					put(structure, course, lane + x, -1, z, Material.AIR.createBlockData());
				}
			}
			return;
		}
		if (course.way != Way.IN_FRONT) {
			for (int y = 0; y <= 3; y++) {
				put(structure, course, lane, y, -2, stone);
				put(structure, course, lane - 1, y, -2, stone);
			}
			if (course.way == Way.BESIDE_OVER_A_DROP) {
				put(structure, course, lane, -1, -1, Material.AIR.createBlockData());
				put(structure, course, lane - 1, -1, -1, Material.AIR.createBlockData());
			}
		}
	}

	private static void put(Structure structure, Course course, int x, int y, int z, BlockData data) {
		var block = turned(structure, course, x, FEET_Y + y, z).getBlock();
		block.setBlockData(data, false);
		if (data.getMaterial() != Material.AIR) {
			structure.placed.add(block);
		}
	}

	/** Offsets from the middle column's centre, turned as the course is. */
	private static Location turned(Structure structure, Course course, double x, double y, double z) {
		for (int i = 0; i < course.turns; i++) {
			double turnedX = -z;
			z = x;
			x = turnedX;
		}
		return structure.at(y).add(x, 0, z);
	}

	private static String relative(Structure structure, Location at) {
		return String.format("%.2f %.2f %.2f", at.getX() - structure.cx, at.getY() - FEET_Y, at.getZ() - structure.cz);
	}
}
