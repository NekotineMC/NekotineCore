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
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 7.30: hops whose run-up comes from the side, so the body turns on the
 * take-off block, on the search's own paths, from starts spread over a stride.
 * A hop runs along x, by {@code a} blocks, and z, by {@code l}, from a take-off
 * at (0, 0); its run-up comes along ({@code dx}, {@code dz}).
 */
class HopInATurnIT {

	private static final String NAME = "Bot_Stone";
	private static final int FEET_Y = FLOOR_Y + 1;
	private static final int RUN_UP = 5;
	private static final int STRIDES = 9;
	private static final double SPRINT_STRIDE = 0.2806;

	/** Vi6's bodies': the search and the walk use it. */
	private static final double STEP_HEIGHT = 1.1;

	private static final int[] LANES = {-10, 0, 10};
	private static final int WATCH_TICKS = 200;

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

	public static final class Drive implements Listener {
		final Bot bot;
		final PathWalker walker;
		final List<Location> locations = new ArrayList<>();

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
			walker.tick();
		}

		boolean finished() {
			return walker.getStatus() != WalkStatus.WALKING || locations.size() >= WATCH_TICKS;
		}
	}

	@Test
	void aWalkLands() throws Exception {
		assertLands(courses(Pace.WALK, new int[][]{{2, 0, 0}, {2, 0, 1}, {2, 1, 0}}));
	}

	@Test
	void aSprintLands() throws Exception {
		assertLands(courses(Pace.SPRINT, SPRINTED));
	}

	@Test
	void theFastestPaceLands() throws Exception {
		assertLands(courses(Pace.FASTEST, SPRINTED));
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

	private static void assertLands(List<Course> courses) throws Exception {
		var roster = roster();
		var structure = structure();
		var failures = new ArrayList<String>();
		try {
			var bots = new ArrayList<Bot>();
			PaperServer.onMain(() -> {
				for (int lane : LANES) {
					structure.fill(0, FLOOR_Y, lane, 0, FLOOR_Y, lane);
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
		int startY = course.place == Place.STAIRS ? -1 : 0;
		var finder = new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
		var searches = new ArrayList<CompletableFuture<PathResult>>();
		PaperServer.onMain(() -> {
			structure.placed.forEach(b -> b.setType(Material.AIR, false));
			structure.placed.clear();
			for (int lane : LANES) {
				// No shorter hop from the run-up, nor over the block beside the gap
				PathRule ownRow = (view, x, y, z) -> l != 0 || x <= structure.cx || z == structure.cz + lane;
				for (int back = 0; back <= RUN_UP; back++) {
					double y = course.place == Place.STAIRS ? Math.max(-1, -back / 2.0) : 0;
					put(structure, lane, -back * course.dx, y, -back * course.dz);
					if (back > 0 && course.dx != 0 && course.dz != 0) {
						put(structure, lane, -back * course.dx, y, (-back - 1) * course.dz);
					}
				}
				if (course.place == Place.LOW_CEILING) {
					put(structure, lane, 1, 3, 0);
				}
				if (course.place == Place.CEILING) {
					for (int x = -1; x <= a + 3; x++) {
						for (int z = -1; z <= l + 1; z++) {
							put(structure, lane, x, 4, z);
						}
					}
				}
				if (course.place == Place.BESIDE) {
					put(structure, lane, 1, 1, -course.dz);
					at(structure, lane, 1, 1, -course.dz).getBlock().setType(Material.MOSS_CARPET, false);
					structure.placed.add(at(structure, lane, 1, 1, -course.dz).getBlock());
				}
				for (int on = 0; on < 4; on++) {
					put(structure, lane, a + on, course.rise, l);
				}
				searches.add(finder.find(at(structure, lane, -RUN_UP * course.dx, startY, -RUN_UP * course.dz),
						at(structure, lane, a + 3, course.rise, l), ownRow, course.pace, STEP_HEIGHT));
			}
			return null;
		});
		var paths = new ArrayList<PathResult>();
		for (var search : searches) {
			paths.add(search.get(10, TimeUnit.SECONDS));
		}
		for (int i = 0; i < LANES.length; i++) {
			var takeOff = at(structure, LANES[i], 0, 0, 0).getBlock();
			var landing = at(structure, LANES[i], a, course.rise, l).getBlock();
			var points = paths.get(i).getPoints().stream().map(Location::getBlock).toList();
			if (!paths.get(i).canReachFinalPoint() || !points.contains(takeOff)
					|| points.indexOf(landing) != points.indexOf(takeOff) + 1) {
				failures.add(course + ": not offered, " + points);
				return;
			}
		}
		for (int first = 0; first < STRIDES; first += LANES.length) {
			var drives = new ArrayList<Drive>();
			int from = first;
			PaperServer.onMain(() -> {
				for (int i = 0; i < LANES.length; i++) {
					var player = bots.get(i).player();
					double back = -RUN_UP + (from + i) * SPRINT_STRIDE / STRIDES;
					player.teleport(at(structure, LANES[i], back * course.dx, startY, back * course.dz));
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
			for (int i = 0; i < LANES.length; i++) {
				var drive = drives.get(i);
				var origin = at(structure, LANES[i], 0, 0, 0);
				double lowest = drive.locations.stream().mapToDouble(Location::getY).min().orElse(0) - FEET_Y;
				if (drive.walker.getStatus() != WalkStatus.ARRIVED || lowest < Math.min(startY, course.rise) - 0.01) {
					failures.add(course + ", start " + (from + i) + ": " + drive.walker.getStatus()
							+ drive.locations.stream().map(at -> at.subtract(origin))
									.map(at -> String.format("%.2f %.2f %.2f", at.getX(), at.getY(), at.getZ()))
									.toList());
				}
			}
		}
	}

	private static Location at(Structure structure, int lane, double a, double y, double l) {
		return new Location(structure.world, structure.cx + a + 0.5, FEET_Y + y, structure.cz + lane + l + 0.5, 0, 0);
	}

	/** Puts a floor under a body {@code y} above the take-off's feet level. */
	private static void put(Structure structure, int lane, int a, double y, int l) {
		var block = at(structure, lane, a, Math.ceil(y) - 1, l).getBlock();
		block.setType(y == Math.rint(y) ? Material.STONE : Material.STONE_SLAB, false);
		structure.placed.add(block);
	}
}
