package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

/**
 * Walks bodies over hops on the search's own paths, one body a lane, from
 * starts spread over a stride. A hop runs along x, by {@code a} blocks, and z,
 * by {@code l}, from a take-off at (0, 0).
 */
final class HopRunner implements AutoCloseable {

	static final int RUN_UP = 5;
	private static final int STRIDES = 9;
	private static final double SPRINT_STRIDE = 0.2806;

	/** Vi6's bodies': the search and the walk use it. */
	private static final double STEP_HEIGHT = 1.1;

	private static final int WATCH_TICKS = 200;

	private static final int MAX_STRANGE_BLOCKS = 10;

	/** The body that walks a course. */
	enum Size {
		NORMAL,
		/** Half the size, the gravity and the step height, as Vi6's minifier rune. */
		HALF
	}

	/** What the search is asked over a course. */
	record Route(Location from, Location to, PathRule rule) {
	}

	/** Where a body stands that starts {@code back} blocks along the run-up. */
	interface Start {
		Location at(int lane, double back);
	}

	/** One walk, from start {@code start} of the stride. */
	public static final class Drive extends BotDriver {
		final int start;
		final PathResult path;
		final PathWalker walker;
		final List<Location> locations = new ArrayList<>();
		boolean braked;

		private final Bot bot;
		private final Location origin;
		private final int restTicks;
		private int over;

		private Drive(int start, Bot bot, PathResult path, PathWalker walker, Location origin, int restTicks) {
			this.start = start;
			this.bot = bot;
			this.path = path;
			this.walker = walker;
			this.origin = origin;
			this.restTicks = restTicks;
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked != bot || finished()) {
				return;
			}
			locations.add(bot.player().getLocation());
			if (walker.tick() != WalkStatus.WALKING) {
				over++;
			}
			braked |= bot.isBackward();
		}

		private boolean finished() {
			return failed() || over > restTicks || locations.size() >= WATCH_TICKS;
		}

		/** @return the lowest the feet came, over the ground */
		double lowest() {
			return locations.stream().mapToDouble(Location::getY).min().orElse(0) - origin.getY();
		}

		/** @return each point of a path, from the take-off, its move and its hop */
		private List<String> steps(PathResult path) {
			var hinted = (HintedPathResult) path;
			var points = path.getPoints();
			var steps = new ArrayList<String>();
			for (int i = 0; i < points.size(); i++) {
				var hop = hinted.getHop(i);
				steps.add(points.get(i).subtract(origin.toBlockLocation()).toVector() + " " + hinted.getMove(i)
						+ (hop == null ? "" : " " + hop));
			}
			return steps;
		}
	}

	final Structure structure;
	private final Size size;
	private final BotRoster roster;
	private final int takeOffX;
	private final int groundY;
	private final float yaw;
	private final int[] lanes;
	private final List<Bot> bots = new ArrayList<>();
	private final AStarPathFinder finder = new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
	/** Of the last search, one a lane. */
	private final List<Route> routes = new ArrayList<>();

	/**
	 * @param takeOffX
	 *            the take-offs' x
	 * @param groundY
	 *            the height every y is counted from
	 * @param lanes
	 *            the take-offs' z, one course each
	 */
	HopRunner(Size size, int takeOffX, int groundY, float yaw, int... lanes) throws Exception {
		this.size = size;
		this.takeOffX = takeOffX;
		this.groundY = groundY;
		this.yaw = yaw;
		this.lanes = lanes;
		roster = roster();
		structure = structure();
	}

	void spawnBodies() throws Exception {
		PaperServer.onMain(() -> {
			for (int lane : lanes) {
				structure.fill(takeOffX, FLOOR_Y, lane, takeOffX, FLOOR_Y, lane);
				var bot = roster.spawn("Bot_Stone" + bots.size(), at(lane, 0, FLOOR_Y + 1 - groundY, 0));
				bot.player().setInvulnerable(true);
				bot.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(STEP_HEIGHT);
				if (size == Size.HALF) {
					for (var halved : List.of(Attribute.SCALE, Attribute.GRAVITY, Attribute.STEP_HEIGHT)) {
						var attribute = bot.player().getAttribute(halved);
						attribute.setBaseValue(attribute.getBaseValue() / 2);
					}
				}
				bots.add(bot);
			}
			return null;
		});
	}

	/**
	 * Clears the last course, has {@code lay} build the next one in each lane, and
	 * searches it.
	 *
	 * @return the path of each lane
	 */
	List<PathResult> search(Pace pace, IntFunction<Route> lay) throws Exception {
		var searches = new ArrayList<CompletableFuture<PathResult>>();
		PaperServer.onMain(() -> {
			structure.wipe();
			routes.clear();
			for (int lane : lanes) {
				var route = lay.apply(lane);
				routes.add(route);
				searches.add(
						finder.find(route.from, route.to, route.rule, pace, bots.getFirst().body().getStepHeight()));
			}
			return null;
		});
		var paths = new ArrayList<PathResult>();
		for (var search : searches) {
			paths.add(search.get(10, TimeUnit.SECONDS));
		}
		return paths;
	}

	/**
	 * Walks each lane's path, from every start of the stride.
	 *
	 * @param restTicks
	 *            how long a body is watched once its walk is over
	 * @param lands
	 *            whether a walk went as it should
	 * @return for each walk that did not, what is known of it
	 */
	List<String> walk(List<PathResult> paths, Pace pace, int restTicks, Start start, Predicate<Drive> lands)
			throws Exception {
		var failures = new ArrayList<String>();
		for (int first = 0; first < STRIDES; first += lanes.length) {
			var drives = new ArrayList<Drive>();
			int from = first;
			PaperServer.onMain(() -> {
				for (int i = 0; i < lanes.length; i++) {
					var player = bots.get(i).player();
					player.teleport(start.at(lanes[i], -RUN_UP + (from + i) * SPRINT_STRIDE / STRIDES));
					player.setVelocity(new Vector());
					player.setFoodLevel(20);
				}
				return null;
			});
			PaperServer.awaitTicks(10);
			PaperServer.onMain(() -> {
				for (int i = 0; i < lanes.length; i++) {
					var walker = new PathWalker(bots.get(i).body());
					walker.setPace(pace);
					walker.follow(paths.get(i));
					var drive = new Drive(from + i, bots.get(i), paths.get(i), walker, at(lanes[i], 0, 0, 0),
							restTicks);
					drives.add(drive);
					Bukkit.getPluginManager().registerEvents(drive, PaperServer.plugin());
				}
				return null;
			});
			try {
				PaperServer.awaitUntil(() -> drives.stream().allMatch(Drive::finished), WATCH_TICKS + 100);
			} finally {
				BotDriver.stop(drives);
			}
			for (int i = 0; i < lanes.length; i++) {
				var drive = drives.get(i);
				if (lands.test(drive)) {
					continue;
				}
				var route = routes.get(i);
				var steps = drive.steps(drive.path);
				var evidence = new StringBuilder();
				var search = PaperServer.onMain(() -> {
					var strange = structure.strangeBlocks();
					var player = drive.bot.player();
					evidence.append("; ").append(strange.size()).append(" blocks not as laid ")
							.append(strange.stream().limit(MAX_STRANGE_BLOCKS)
									.map(block -> block.getType() + " "
											+ block.getLocation().subtract(drive.origin.toBlockLocation()).toVector())
									.toList())
							.append("; body: food ").append(player.getFoodLevel()).append(", can sprint ")
							.append(drive.bot.body().canSprint()).append(", step height ")
							.append(player.getAttribute(Attribute.STEP_HEIGHT).getValue()).append(", effects ")
							.append(player.getActivePotionEffects());
					return finder.find(route.from, route.to, route.rule, pace, drive.bot.body().getStepHeight());
				});
				var second = search.orTimeout(10, TimeUnit.SECONDS)
						.handle((again, error) -> error != null
								? error.toString()
								: drive.steps(again).equals(steps)
										? "the same path"
										: "ANOTHER PATH, " + again + drive.steps(again))
						.get();
				failures.add("start " + drive.start + ", " + drive.walker.getStatus() + (drive.braked ? ", braked" : "")
						+ ": on " + drive.path + steps + "; searched again: " + second + evidence
						+ "; was in turn, over " + drive.locations.size() + " ticks, at "
						+ drive.locations.stream().map(at -> at.clone().subtract(drive.origin))
								.map(at -> String.format("%.2f %.2f %.2f", at.getX(), at.getY(), at.getZ())).distinct()
								.toList());
			}
		}
		return failures;
	}

	Location at(int lane, double a, double y, double l) {
		return new Location(structure.world, structure.cx + takeOffX + a + 0.5, groundY + y,
				structure.cz + lane + l + 0.5, yaw, 0);
	}

	/** Puts a floor under a body whose feet are at {@code y}. */
	Block put(int lane, int a, double y, int l) {
		var block = at(lane, a, Math.ceil(y) - 1, l).getBlock();
		block.setType(y == Math.rint(y) ? Material.STONE : Material.STONE_SLAB, false);
		structure.placed.add(block);
		return block;
	}

	/**
	 * Fails for any walk of a normal body that missed. A half-size one is flown
	 * over hops reckoned for a normal one: its misses must be those of
	 * {@code half-size/<name>.txt}, by course and start.
	 *
	 * @param failures
	 *            each a course, its start, a colon and what is known of it
	 */
	static void assertOnlyKnownMisses(Size size, String name, List<String> failures) throws Exception {
		if (size == Size.NORMAL) {
			assertEquals(List.of(), failures);
			return;
		}
		var known = new ArrayList<String>();
		try (var in = HopRunner.class.getResourceAsStream("/half-size/" + name + ".txt")) {
			if (in != null) {
				new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().forEach(known::add);
			}
		}
		UnaryOperator<String> courseAndStart = failure -> failure.substring(0, failure.indexOf(": "));
		var missed = failures.stream().map(courseAndStart).toList();
		var fresh = failures.stream().filter(failure -> !known.contains(courseAndStart.apply(failure))).toList();
		var gone = known.stream().filter(line -> !missed.contains(line)).toList();
		assertTrue(fresh.isEmpty() && gone.isEmpty(), () -> name + ", all misses:\n" + String.join("\n", missed)
				+ "\nnew:\n" + String.join("\n", fresh) + "\nnot seen any more:\n" + String.join("\n", gone));
	}

	@Override
	public void close() throws Exception {
		cleanUp(roster, structure);
	}
}
