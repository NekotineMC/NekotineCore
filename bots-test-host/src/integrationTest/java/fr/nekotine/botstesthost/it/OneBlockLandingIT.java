package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 7.25: hops onto a landing one block long with air behind it, on the
 * search's own paths, from starts spread over a stride. A hop runs along x, by
 * {@code a} blocks, and z, by {@code l}, from a take-off at (0, 0).
 */
class OneBlockLandingIT {

	private static final String NAME = "Bot_Stone";
	private static final int FEET_Y = FLOOR_Y + 1;
	private static final int RUN_UP = 5;
	private static final int STRIDES = 9;
	private static final double SPRINT_STRIDE = 0.2806;

	/** Vi6's bodies': the search and the walk use it. */
	private static final double STEP_HEIGHT = 1.1;

	/** The take-offs, one course each: their x, and their z. */
	private static final int TAKE_OFF_X = -5;
	private static final int[] LANES = {-9, -2, 5};

	private static final int WATCH_TICKS = 200;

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

	public static final class Drive implements Listener {
		final Bot bot;
		final PathWalker walker;
		final List<Location> locations = new ArrayList<>();
		boolean braked;
		int over;

		Drive(Bot bot, PathWalker walker) {
			this.bot = bot;
			this.walker = walker;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished()) {
				return;
			}
			locations.add(bot.player().getLocation());
			if (walker.tick() != WalkStatus.WALKING) {
				over++;
			}
			braked |= bot.isBackward();
		}

		boolean finished() {
			return over > REST_TICKS || locations.size() >= WATCH_TICKS;
		}
	}

	@Test
	void aSprintLandsStraightHops() throws Exception {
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
		assertLands(courses);
	}

	@Test
	void everyOtherHopLands() throws Exception {
		assertLands(List.of(new Course(Pace.FASTEST, 4, 0, 0, RunUp.LEVEL, After.AIR),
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

	@Test
	void aHopLandsOnStairsFromEitherSide() throws Exception {
		var courses = new ArrayList<Course>();
		for (int a = 2; a <= 3; a++) {
			for (var after : List.of(After.AIR_PAST_STAIRS_UP, After.AIR_PAST_STAIRS_DOWN)) {
				courses.add(new Course(Pace.SPRINT, a, 0, 1, RunUp.LEVEL, after));
				courses.add(new Course(Pace.FASTEST, a, 0, 1, RunUp.LEVEL, after));
			}
		}
		assertLands(courses);
	}

	@Test
	void aHopOntoAFloorThatGoesOnIsNotBraked() throws Exception {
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
		assertLands(courses);
	}

	/** Fails for a hop that is not offered, too: every one of these is. */
	private static void assertLands(List<Course> courses) throws Exception {
		var roster = roster();
		var structure = structure();
		var failures = new ArrayList<String>();
		try {
			var bots = new ArrayList<Bot>();
			PaperServer.onMain(() -> {
				for (int lane : LANES) {
					structure.fill(TAKE_OFF_X, FLOOR_Y, lane, TAKE_OFF_X, FLOOR_Y, lane);
					var bot = roster.spawn(NAME + bots.size(), at(structure, lane, 0, 0, 0));
					bot.player().setInvulnerable(true);
					bot.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(STEP_HEIGHT);
					bots.add(bot);
				}
				return null;
			});
			for (var course : courses) {
				run(structure, bots, course, failures);
			}
		} finally {
			cleanUp(roster);
			clear(structure);
		}
		assertEquals(List.of(), failures);
	}

	private static void run(Structure structure, List<Bot> bots, Course course, List<String> failures)
			throws Exception {
		int a = course.a;
		int l = course.l;
		int landingY = (int) Math.ceil(course.rise);
		double startY = course.runUp == RunUp.ONE_UP ? 1 : course.runUp == RunUp.HALF_UP ? 0.5 : 0;
		var finder = new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
		var searches = new ArrayList<CompletableFuture<PathResult>>();
		PaperServer.onMain(() -> {
			structure.placed.forEach(b -> b.setType(Material.AIR, false));
			structure.placed.clear();
			for (int lane : LANES) {
				for (int back = -RUN_UP; back < 0; back++) {
					put(structure, lane, back, startY, 0);
				}
				put(structure, lane, 0, 0, 0);
				put(structure, lane, a, course.rise, l);
				boolean stairs = course.after == After.AIR_PAST_STAIRS_UP || course.after == After.AIR_PAST_STAIRS_DOWN;
				if (stairs) {
					var data = (Stairs) Material.STONE_STAIRS.createBlockData();
					data.setFacing(course.after == After.AIR_PAST_STAIRS_UP ? BlockFace.EAST : BlockFace.WEST);
					structure.placed.getLast().setBlockData(data, false);
				}
				for (int on = 0; on < 3 && course.after != After.AIR && !stairs; on++) {
					switch (course.after) {
						case HOP -> put(structure, lane, 2 * a + on, course.rise, 2 * l);
						case TURN -> put(structure, lane, a, course.rise, l + 2 + on);
						case LOWER_FLOOR -> put(structure, lane, a + 1 + on, course.rise - 1, l);
						default -> put(structure, lane, a + 1 + on, course.rise, l);
					}
				}
				searches.add(finder.find(at(structure, lane, -RUN_UP, startY, 0), switch (course.after) {
					case AIR, AIR_PAST_STAIRS_UP, AIR_PAST_STAIRS_DOWN -> at(structure, lane, a, landingY, l);
					case HOP -> at(structure, lane, 2 * a + 1, landingY, 2 * l);
					case TURN -> at(structure, lane, a, landingY, l + 3);
					case FLOOR -> at(structure, lane, a + 3, landingY, l);
					case LOWER_FLOOR -> at(structure, lane, a + 3, landingY - 1, l);
				}, PathRule.ANY, course.pace, STEP_HEIGHT));
			}
			return null;
		});
		var paths = new ArrayList<PathResult>();
		for (var search : searches) {
			paths.add(search.get(10, TimeUnit.SECONDS));
		}
		for (int first = 0; first < STRIDES; first += LANES.length) {
			var drives = new ArrayList<Drive>();
			int from = first;
			PaperServer.onMain(() -> {
				for (int i = 0; i < LANES.length; i++) {
					var player = bots.get(i).player();
					player.teleport(at(structure, LANES[i], -RUN_UP + (from + i) * SPRINT_STRIDE / STRIDES, startY, 0));
					player.setVelocity(new Vector());
					player.setFoodLevel(20);
				}
				return null;
			});
			PaperServer.awaitTicks(10);
			PaperServer.onMain(() -> {
				for (int i = 0; i < LANES.length; i++) {
					var walker = new PathWalker(bots.get(i).body());
					walker.setPace(course.pace);
					walker.follow(paths.get(i));
					var drive = new Drive(bots.get(i), walker);
					drives.add(drive);
					Bukkit.getPluginManager().registerEvents(drive, PaperServer.plugin());
				}
				return null;
			});
			try {
				PaperServer.awaitUntil(() -> drives.stream().allMatch(Drive::finished), WATCH_TICKS + 100);
			} finally {
				PaperServer.onMain(() -> {
					drives.forEach(HandlerList::unregisterAll);
					return null;
				});
			}
			PaperServer.onMain(() -> {
				for (int i = 0; i < LANES.length; i++) {
					var drive = drives.get(i);
					var origin = at(structure, LANES[i], 0, 0, 0);
					double lowest = drive.locations.stream().mapToDouble(Location::getY).min().orElse(0) - FEET_Y;
					if (!paths.get(i).canReachFinalPoint() || drive.walker.getStatus() != WalkStatus.ARRIVED
							|| lowest < Math.min(0, course.rise) - 0.01 - (course.after == After.LOWER_FLOOR ? 1 : 0)
							|| course.after.compareTo(After.FLOOR) >= 0 && drive.braked) {
						failures.add(course + ", start " + (from + i) + ": " + drive.walker.getStatus()
								+ (drive.braked ? ", braked, " : ", ")
								+ drive.locations.stream().map(at -> at.subtract(origin))
										.map(at -> String.format("%.2f %.2f %.2f", at.getX(), at.getY(), at.getZ()))
										.toList());
					}
				}
				return null;
			});
		}
	}

	private static Location at(Structure structure, int lane, double a, double y, double l) {
		return new Location(structure.world, structure.cx + TAKE_OFF_X + a + 0.5, FEET_Y + y,
				structure.cz + lane + l + 0.5, -90, 0);
	}

	/** Puts a floor under a body {@code y} above the take-off's feet level. */
	private static void put(Structure structure, int lane, int a, double y, int l) {
		var block = at(structure, lane, a, Math.ceil(y) - 1, l).getBlock();
		block.setType(y == Math.rint(y) ? Material.STONE : Material.STONE_SLAB, false);
		structure.placed.add(block);
	}
}
