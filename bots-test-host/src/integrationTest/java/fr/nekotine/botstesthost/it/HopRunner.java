package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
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
import java.util.function.IntFunction;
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

		/** @return the path, and where the body was on each tick, from the take-off */
		String track() {
			return " on " + path + fromTakeOff(path.getPoints()) + ", was at " + fromTakeOff(locations);
		}

		private List<String> fromTakeOff(List<Location> places) {
			return places.stream().map(at -> at.clone().subtract(origin))
					.map(at -> String.format("%.2f %.2f %.2f", at.getX(), at.getY(), at.getZ())).toList();
		}
	}

	final Structure structure;
	private final BotRoster roster;
	private final int takeOffX;
	private final int groundY;
	private final float yaw;
	private final int[] lanes;
	private final List<Bot> bots = new ArrayList<>();

	/**
	 * @param takeOffX
	 *            the take-offs' x
	 * @param groundY
	 *            the height every y is counted from
	 * @param lanes
	 *            the take-offs' z, one course each
	 */
	HopRunner(int takeOffX, int groundY, float yaw, int... lanes) throws Exception {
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
		var finder = new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
		var searches = new ArrayList<CompletableFuture<PathResult>>();
		PaperServer.onMain(() -> {
			structure.placed.forEach(b -> b.setType(Material.AIR, false));
			structure.placed.clear();
			for (int lane : lanes) {
				var route = lay.apply(lane);
				searches.add(finder.find(route.from, route.to, route.rule, pace, STEP_HEIGHT));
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
	 */
	List<Drive> walk(List<PathResult> paths, Pace pace, int restTicks, Start start) throws Exception {
		var walks = new ArrayList<Drive>();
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
			walks.addAll(drives);
		}
		return walks;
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

	@Override
	public void close() throws Exception {
		cleanUp(roster, structure);
	}
}
