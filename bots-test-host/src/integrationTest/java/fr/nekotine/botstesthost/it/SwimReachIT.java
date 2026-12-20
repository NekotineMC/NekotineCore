package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.MoveEvents;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.SwimReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.Test;

/**
 * Story 7.17 package M1: what a real bot driven by the real {@link PathWalker}
 * does in water, measured before any search or walker code learns to swim.
 *
 * <p>
 * Every row spawns a bot, hands the walker a test-built path over water
 * structures on the {@code BotMovementIT} platform ({@code FLOOR_Y} = 199), and
 * ticks the walker from {@code BotTickEvent} exactly as
 * {@link PathWalkerIT.Walk} does — the same listener, with a {@code before}
 * hook recording the water columns the story asks for. Nothing drives the bot's
 * keys by hand: no {@code bot.controls} write, no velocity and no teleport once
 * the row starts. The walker gets a long stuck delay and a test-built path, and
 * each row runs at {@link Pace#WALK} and {@link Pace#FASTEST} {@link #REPEATS}
 * times; the measured numbers go to {@code build/reports/swim-reach.md} and a
 * per-tick {@code swim-reach.csv}, and pin the {@code SwimReach} constants that
 * the M2 search and the walker package will both read.
 * </p>
 *
 * <p>
 * The pool geometry is shared: static source water fills layers
 * {@code FLOOR_Y + 1}..{@code FLOOR_Y + 3} (200..202) over the stone floor, so
 * the surface is the top face of the last water layer at world y 203.0, and a
 * body standing on the pool floor has its feet at 200.0. Surface paths are rows
 * of points standing in that top water layer; the feet level of a body floating
 * there is what the {@code FLOAT_LOW}/{@code FLOAT_HIGH} band measures, counted
 * from the water block's bottom (202.0).
 * </p>
 */
class SwimReachIT {

	private static final String NAME = "Bot_Swim";

	/** Rounds every row runs, for the report's spread and the determinism check. */
	private static final int REPEATS = 3;

	/** Feet level standing on the pool floor. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/** The top water layer of the 3-deep pool. */
	private static final int WATER_TOP = FLOOR_Y + 3;

	/** Pool length along +z: the water columns are dz 0..11, 3 deep and 12 long. */
	private static final int POOL_LEN = 12;

	/** Bank length along +z past the pool: columns 12..17. */
	private static final int BANK_LEN = 6;

	/** Ticks the bot settles after the spawn before the walker takes over. */
	private static final int SETTLE_TICKS = 10;

	/**
	 * The walker's stuck delay: long enough that no row gives up mid-measurement;
	 * rows that never arrive are ended by their own watch budget instead.
	 */
	private static final int STUCK_TICKS = 600;

	/** One measured sample: the tick's pre-walker state and the keys as held. */
	private record Sample(int tick, double x, double y, double z, boolean onGround, boolean inWater, boolean swimming,
			int air, double health, boolean forward, boolean jump, boolean sneak, boolean sprint, WalkStatus status) {
	}

	/** What one row/pace/round walk left behind. */
	private record Round(Row row, Pace pace, int round, List<Sample> samples, int fails, int wallZ) {

		String key() {
			return row + "/" + pace;
		}

		/** The last tick's walker status: arrived, stuck, or it ran out the watch. */
		String statusWord() {
			var last = samples.isEmpty() ? null : samples.getLast().status();
			return last == WalkStatus.ARRIVED ? "arrived" : last == WalkStatus.STUCK ? "stuck" : "watched";
		}

		String outcome() {
			return statusWord() + "-" + zone(samples.getLast().y());
		}
	}

	private static String zone(double y) {
		if (y < FEET_Y + 0.5) {
			return "floor";
		}
		if (y < WATER_TOP) {
			return "mid";
		}
		if (y < WATER_TOP + 1) {
			return "float";
		}
		return "bank";
	}

	/** The rows the story measures, run at WALK and FASTEST each. */
	private enum Row {
		SURFACE, SINK, RISE, BANK_1, BANK_HALF, BANK_2, WADE, BREATH, FALL_IN
	}

	/**
	 * A plain {@link PathResult} of the test's own points, as
	 * {@code PathWalkerIT}'s.
	 */
	private record SwimPath(List<Location> points, boolean reaches) implements PathResult {

		@Override
		public List<Location> getPoints() {
			return points.stream().map(Location::clone).toList();
		}

		@Override
		public int getNextPointIndex() {
			return 0;
		}

		@Override
		public Location getNextPoint() {
			return points.getFirst().clone();
		}

		@Override
		public Location getFinalPoint() {
			return points.getLast().clone();
		}

		@Override
		public boolean canReachFinalPoint() {
			return reaches;
		}
	}

	@Test
	void measureSwimReach() throws Exception {
		var results = new ArrayList<Round>();
		try {
			for (var row : Row.values()) {
				for (var pace : new Pace[]{Pace.WALK, Pace.FASTEST}) {
					for (int round = 1; round <= REPEATS; round++) {
						results.add(run(row, pace, round));
					}
				}
			}
		} finally {
			report(results);
		}
		var rows = group(results);
		// Every row is tick-deterministic across its rounds: same outcome, same
		// capped tick count, and the same keys and measured numbers within the
		// one-tick bob phase a surface spawn can start the walk in.
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var first = runs.getFirst();
			for (var r : runs) {
				assertEqualsRow(entry.getKey(), first, r);
			}
			assertPinned(entry.getKey(), runs);
		}
	}

	private static void assertEqualsRow(String key, Round a, Round b) {
		assertEquals(a.outcome(), b.outcome(), () -> key + ": round " + b.round() + " outcome differs");
		assertClose((double) a.samples().size(), (double) b.samples().size(), 0.0,
				() -> key + ": round " + b.round() + " tick count differs");
		var ma = metrics(a);
		var mb = metrics(b);
		for (var entry : ma.entrySet()) {
			assertClose(entry.getValue(), mb.get(entry.getKey()), metricTolerance(entry.getKey()),
					() -> key + ": round " + b.round() + " metric " + entry.getKey() + " differs");
		}
	}

	/**
	 * Counts shift at most with the one-tick bob phase a surface spawn starts in.
	 */
	private static double metricTolerance(String metric) {
		return switch (metric) {
			case "ticks" -> 0.0;
			case "air-loss", "sink-rate", "rise-rate", "step-kick", "swim-speed", "sink-glide", "wade-speed",
					"wade-fast-speed" ->
				0.01;
			default -> 5.0;
		};
	}

	/**
	 * The {@code SwimReach} constants, each asserted inside its own row's spread:
	 * the constant must sit within tolerance of every round's measured value, and
	 * the findings the data carries must hold the way the rows recorded them.
	 */
	private static void assertPinned(String key, List<Round> runs) {
		var pace = runs.getFirst().pace();
		var m = runs.stream().map(SwimReachIT::metrics).toList();
		switch (runs.getFirst().row()) {
			case SURFACE -> {
				if (pace == Pace.FASTEST) {
					assertMetric(SwimReach.SWIM_SPEED, m, "swim-speed", 0.01, key);
					assertMetric(SwimReach.FLOAT_HIGH, m, "float-low", 0.15, key);
					assertMetric(SwimReach.FLOAT_HIGH, m, "float-high", 0.15, key);
					assertMetric(SwimReach.AIR_MAX, m, "air-max", 0.0, key);
				} else {
					assertMetric(SwimReach.CRAWL_SPEED, m, "swim-speed", 0.005, key);
					assertTrue(metric(m, "low-band") < -1.5, key + ": a walking bot stayed off the pool floor");
				}
			}
			case SINK -> {
				if (pace == Pace.WALK) {
					assertMetric(SwimReach.SINK_PER_TICK, m, "sink-rate", 0.002, key);
					assertTrue(metric(m, "floor-touches") > 0.0, key + ": the sinking bot never touched the floor");
				} else {
					assertMetric(SwimReach.FLOAT_HIGH, m, "low-y", 0.15, key);
					assertEquals(0.0, metric(m, "floor-touches"), 0.0, key + ": a sprinting bot sank to the floor");
					assertMetric(SwimReach.SWIM_SPEED, m, "sink-glide", 0.01, key);
				}
			}
			case RISE -> {
				if (pace == Pace.FASTEST) {
					assertMetric(SwimReach.RISE_PER_TICK, m, "rise-rate", 0.01, key);
					assertMetric(SwimReach.STEP_KICK, m, "step-kick", 0.001, key);
					assertMetric(SwimReach.BANK_RISE, m, "stand-y", 0.01, key);
					assertMetric(SwimReach.AIR_GAIN_PER_TICK, m, "air-gain", 0.5, key);
					assertMetric(SwimReach.FLOAT_LOW, m, "cruise-low", 0.05, key);
					assertTrue(metric(m, "cruise-high") < 0.1, key + ": the swim pose floated clear of its band");
					assertEquals(0.0, metric(m, "jump-press-ticks"), 0.0,
							key + ": the walker pressed jump in water at FASTEST");
				} else {
					assertMetric(SwimReach.JUMP_HOP_IN_WATER, m, "hop-y", 0.01, key);
					assertTrue(metric(m, "jump-presses") > 5.0, key + ": the walker never pressed jump");
					assertTrue(metric(m, "peak-y") < -1.5, key + ": a walked bot rose off the pool floor");
				}
			}
			case BANK_1, BANK_HALF, BANK_2 -> {
				assertMetric(Double.NaN, m, "stand-tick", 0.0, key);
				assertTrue(metric(m, "peak-y") < SwimReach.BANK_RISE - 0.5, key + ": a surface bot rose to bank top");
				if (pace == Pace.FASTEST) {
					assertMetric(SwimReach.FLOAT_HIGH, m, "pinned-y", 0.15, key);
					assertTrue(metric(m, "touch-tick") > 0.0, key + ": the bot never reached the bank wall");
				}
			}
			case WADE -> {
				assertMetric(pace == Pace.WALK ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED, m,
						pace == Pace.WALK ? "wade-speed" : "wade-fast-speed", 0.01, key);
				assertEquals(0.0, metric(m, "swimming-ticks"), 0.0, key + ": the swim pose engaged in 1-deep water");
			}
			case BREATH -> {
				assertMetric(SwimReach.AIR_LOSS_PER_TICK, m, "air-loss", 0.01, key);
				assertTrue(metric(m, "under-ticks") > 50.0, key + ": the head never stayed under");
				if (pace == Pace.FASTEST) {
					assertMetric(SwimReach.FLOAT_HIGH, m, "surface-y", 0.1, key);
				}
			}
			case FALL_IN -> {
				assertEquals(1.0, metric(m, "resurfaced"), 0.0, key + ": the body never came back up");
				if (pace == Pace.FASTEST) {
					assertTrue(metric(m, "dip-low") > -1.5, key + ": a sprinting bot sank to the pool floor");
					assertTrue(metric(m, "jump-press-ticks") <= 2.0, key + ": the sprint row pressed jump");
				} else {
					assertEquals(-2.0, metric(m, "dip-low"), 0.01, key + ": the walking bot did not reach the floor");
				}
			}
		}
		for (var mm : m) {
			assertEquals(20.0, mm.get("health-min"), 0.0, key + ": the bot took damage inside its watch");
			assertEquals(0.0, mm.get("fails"), 0.0, key + ": the server rejected a walker move");
			assertTrue(mm.get("air-max") <= SwimReach.AIR_MAX, key + ": air went over the cap");
		}
		for (var r : runs) {
			if (r.pace() == Pace.WALK) {
				assertEquals(0, count(r, Sample::swimming), key + ": a walking bot reached the swim pose");
			}
		}
	}

	/**
	 * The median of one metric over the row's rounds, refusing an all-NaN column.
	 */
	private static double metric(List<Map<String, Double>> per, String name) {
		var held = per.stream().map(x -> x.get(name)).filter(x -> !Double.isNaN(x)).toList();
		assertTrue(!held.isEmpty(), name + " was never measured");
		return medianD(held);
	}

	private static void assertMetric(double pinned, List<Map<String, Double>> per, String name, double tol,
			String key) {
		for (var mm : per) {
			assertClose(pinned, mm.get(name), tol, () -> key + ": " + name + " moved off its SwimReach constant");
		}
	}

	private static void assertClose(double expected, Double actual, double tol,
			java.util.function.Supplier<String> msg) {
		org.junit.jupiter.api.Assertions.assertNotNull(actual, msg);
		if (Double.isNaN(expected)) {
			assertTrue(Double.isNaN(actual), msg);
			return;
		}
		org.junit.jupiter.api.Assertions.assertEquals(expected, actual, tol, msg);
	}

	/** @return the results by row/pace key, in the order the rows ran */
	private static Map<String, List<Round>> group(List<Round> results) {
		var rows = new LinkedHashMap<String, List<Round>>();
		for (var r : results) {
			rows.computeIfAbsent(r.key(), k -> new ArrayList<>()).add(r);
		}
		return rows;
	}

	/**
	 * Runs one row: builds its structure, spawns the bot, starts the walker on the
	 * test-built path and records every tick until the walk ends or the row's watch
	 * budget is spent. A fresh structure per round keeps the chunk tickets the
	 * {@code structure()} helper holds alive the way every other host IT does.
	 */
	private static Round run(Row row, Pace pace, int round) throws Exception {
		var botRoster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var setup = setup(row, structure);
		var live = new ArrayList<Live>();
		Bot bot = null;
		PathWalkerIT.Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				setup.build().accept(structure);
				return null;
			});
			bot = PaperServer.onMain(() -> botRoster.spawn(NAME, setup.spawn()));
			PaperServer.awaitTicks(SETTLE_TICKS);
			register(events);
			var path = new SwimPath(setup.points(), true);
			var spawned = bot;
			walk = PaperServer.onMain(() -> {
				var w = new PathWalkerIT.Walk(spawned, new PathWalker(spawned.body(), STUCK_TICKS));
				w.before = x -> {
					var p = spawned.player();
					live.add(new Live(p.isInWater(), p.isSwimming(), p.getRemainingAir(), p.getHealth()));
				};
				w.walker.setPace(pace);
				w.walker.follow(path);
				Bukkit.getPluginManager().registerEvents(w, PaperServer.plugin());
				return w;
			});
			try {
				PaperServer.awaitUntil(walk::done, setup.watch());
			} catch (AssertionError notDone) {
				// Wherever the body got to when the watch ran out is the row's result.
			}
			var w = walk;
			var result = PaperServer.onMain(() -> {
				// Rows that outlive their watch end when the await loop notices, which
				// is one or two walker ticks late and not the same tick every round;
				// the budget itself is the row's end. Every sample up to it is, and
				// must be, identical across the rounds.
				var samples = new ArrayList<Sample>();
				var ticks = Math.min(w.locations.size(), setup.watch());
				for (int i = 0; i < ticks; i++) {
					var l = w.locations.get(i);
					var state = live.get(i);
					samples.add(new Sample(i + 1, l.getX(), l.getY(), l.getZ(), w.grounded.get(i), state.inWater(),
							state.swimming(), state.air(), state.health(), w.forwardHeld.get(i), w.jumpHeld.get(i),
							w.sneakHeld.get(i), w.sprinting.get(i), w.statuses.get(i)));
				}
				return new Round(row, pace, round, List.copyOf(samples), events.fails.size(), structure.cz + POOL_LEN);
			});
			System.out.println("SWIM " + row + " @ " + pace + " round " + round + " -> " + result.outcome() + " in "
					+ result.samples().size() + " ticks, keys f/j/sk/sp " + countKeys(result) + ", swim "
					+ count(result, Sample::swimming) + "t, fails " + result.fails());
			return result;
		} finally {
			var runner = bot;
			var listener = walk;
			PaperServer.onMain(() -> {
				if (listener != null) {
					HandlerList.unregisterAll(listener);
				}
				HandlerList.unregisterAll(events);
				if (runner != null) {
					botRoster.remove(runner);
				}
				return null;
			});
			clear(structure);
		}
	}

	/** The water columns the {@code Walk} listener does not carry, one per tick. */
	private record Live(boolean inWater, boolean swimming, int air, double health) {
	}

	/** One row's world: what to build, where to spawn, the path and the watch. */
	private record Setup(Consumer<Structure> build, Location spawn, List<Location> points, int watch) {
	}

	private static Setup setup(Row row, Structure structure) {
		// Pool: 3-deep water over the stone floor, columns dz 0..POOL_LEN - 1.
		Consumer<Structure> pool = s -> {
			box(s, -1, FLOOR_Y, -2, 1, FLOOR_Y, POOL_LEN + BANK_LEN, Material.STONE);
			box(s, -1, FEET_Y, 0, 1, WATER_TOP, POOL_LEN - 1, Material.WATER);
		};
		// Bank: stone from dz POOL_LEN, its stand top one above the water block top.
		Consumer<Structure> bank1 = s -> box(s, -1, WATER_TOP, POOL_LEN, 1, WATER_TOP, POOL_LEN + BANK_LEN - 1,
				Material.STONE);
		switch (row) {
			case SURFACE :
			case SINK :
				return new Setup(pool, surface(structure), line(structure, 1, POOL_LEN - 1, WATER_TOP),
						row == Row.SURFACE ? 160 : 220);
			case RISE :
			case BANK_1 : {
				var points = new ArrayList<>(line(structure, 1, POOL_LEN - 1, WATER_TOP));
				points.addAll(line(structure, POOL_LEN, POOL_LEN + BANK_LEN - 1, WATER_TOP + 1));
				return new Setup(pool.andThen(bank1), row == Row.RISE ? floor(structure) : surface(structure), points,
						row == Row.RISE ? 260 : 200);
			}
			case BANK_HALF : {
				// A bottom slab on the bank course: stand top 0.5 higher again.
				Consumer<Structure> slab = s -> box(s, -1, WATER_TOP + 1, POOL_LEN, 1, WATER_TOP + 1,
						POOL_LEN + BANK_LEN - 1, Material.STONE_SLAB);
				var points = new ArrayList<>(line(structure, 1, POOL_LEN - 1, WATER_TOP));
				points.addAll(line(structure, POOL_LEN, POOL_LEN + BANK_LEN - 1, WATER_TOP + 1));
				return new Setup(pool.andThen(bank1).andThen(slab), surface(structure), points, 200);
			}
			case BANK_2 : {
				Consumer<Structure> high = s -> box(s, -1, WATER_TOP + 1, POOL_LEN, 1, WATER_TOP + 1,
						POOL_LEN + BANK_LEN - 1, Material.STONE);
				var points = new ArrayList<>(line(structure, 1, POOL_LEN - 1, WATER_TOP));
				points.addAll(line(structure, POOL_LEN, POOL_LEN + BANK_LEN - 1, WATER_TOP + 2));
				return new Setup(pool.andThen(bank1).andThen(high), surface(structure), points, 200);
			}
			case WADE : {
				// Water 1 deep over the floor for 8 blocks, a dry lane before and after.
				Consumer<Structure> wade = s -> {
					box(s, -1, FLOOR_Y, -6, 1, FLOOR_Y, 14, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, FEET_Y, 7, Material.WATER);
				};
				return new Setup(wade, floor(structure, -3), line(structure, -2, 13, FEET_Y), 200);
			}
			case BREATH : {
				// A 14-column 3-deep run along the bottom, then two water steps and a
				// dry bank top: the climb out is what carries the body back to the air.
				Consumer<Structure> breath = s -> {
					box(s, -1, FLOOR_Y, -2, 1, FLOOR_Y, 19, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, WATER_TOP, 13, Material.WATER);
					box(s, -1, FEET_Y, 14, 1, FEET_Y, 14, Material.STONE);
					box(s, -1, FEET_Y + 1, 14, 1, WATER_TOP, 14, Material.WATER);
					box(s, -1, FEET_Y, 15, 1, FEET_Y + 1, 15, Material.STONE);
					block(s, -1, FEET_Y + 2, 15, Material.WATER);
					block(s, 0, FEET_Y + 2, 15, Material.WATER);
					block(s, 1, FEET_Y + 2, 15, Material.WATER);
					box(s, -1, FEET_Y, 16, 1, WATER_TOP, 18, Material.STONE);
				};
				var points = new ArrayList<>(line(structure, 1, 13, FEET_Y));
				points.addAll(line(structure, 14, 14, FEET_Y + 1));
				points.addAll(line(structure, 15, 15, FEET_Y + 2));
				points.addAll(line(structure, 16, 18, WATER_TOP + 1));
				return new Setup(breath, floor(structure), points, 260);
			}
			case FALL_IN : {
				// A bank whose top stands 1 block over the surface; the path walks off
				// it and stays at the surface level across the pool.
				Consumer<Structure> fall = s -> {
					box(s, -1, FLOOR_Y, -8, 1, FLOOR_Y, POOL_LEN - 1, Material.STONE);
					box(s, -1, FEET_Y, -8, 1, WATER_TOP + 1, -1, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, WATER_TOP, POOL_LEN - 1, Material.WATER);
				};
				var points = new ArrayList<>(line(structure, -7, -1, WATER_TOP + 2));
				points.addAll(line(structure, 0, POOL_LEN - 1, WATER_TOP));
				return new Setup(fall, feet(structure, -8, WATER_TOP + 2.0), points, 240);
			}
			default :
				throw new IllegalArgumentException(row.name());
		}
	}

	/**
	 * @return the path points in the centre column, dz {@code from}..{@code to}, as
	 *         block-corner locations: the walker reads only the point's block,
	 *         which it aims at the cell's centre, as {@code PathWalkerIT}'s runway
	 *         does
	 */
	private static List<Location> line(Structure structure, int from, int to, int y) {
		var points = new ArrayList<Location>();
		for (int dz = from; dz <= to; dz++) {
			points.add(new Location(structure.world, structure.cx, y, structure.cz + dz));
		}
		return points;
	}

	/** A spawn with the body's feet in the top water layer of column dz 0. */
	private static Location surface(Structure structure) {
		return new Location(structure.world, structure.cx + 0.5, WATER_TOP + 0.5, structure.cz + 0.5, 0, 0);
	}

	/** A spawn standing on the pool floor at column dz 0. */
	private static Location floor(Structure structure) {
		return floor(structure, 0);
	}

	private static Location floor(Structure structure, int dz) {
		return new Location(structure.world, structure.cx + 0.5, FEET_Y, structure.cz + dz + 0.5, 0, 0);
	}

	/** A spawn standing with its feet at {@code y} in the centre of column dz. */
	private static Location feet(Structure structure, int dz, double y) {
		return new Location(structure.world, structure.cx + 0.5, y, structure.cz + dz + 0.5, 0, 0);
	}

	/**
	 * Fills a box of one material, bounds inclusive, relative to the centre column,
	 * tracked on the structure for the clean-up. Water is placed with no physics,
	 * as every host IT places it: it stays a static source.
	 */
	private static void box(Structure structure, int dx1, int y1, int dz1, int dx2, int y2, int dz2,
			Material material) {
		for (int dx = Math.min(dx1, dx2); dx <= Math.max(dx1, dx2); dx++) {
			for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
				for (int dz = Math.min(dz1, dz2); dz <= Math.max(dz1, dz2); dz++) {
					block(structure, dx, y, dz, material);
				}
			}
		}
	}

	/** Places one block, relative to the centre column, tracked likewise. */
	private static void block(Structure structure, int dx, int y, int dz, Material material) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setType(material, false);
		structure.placed.add(block);
	}

	// What each row measures, as named numbers over one round's samples.

	/**
	 * @return the round's measured numbers: speeds in blocks/tick, feet levels off
	 *         the top water block's bottom, breath rates per tick, and the key
	 *         evidence of the walk
	 */
	private static Map<String, Double> metrics(Round r) {
		var m = new LinkedHashMap<String, Double>();
		var s = r.samples();
		m.put("ticks", (double) s.size());
		m.put("forward-ticks", (double) count(r, Sample::forward));
		m.put("jump-press-ticks", (double) count(r, Sample::jump));
		m.put("sneak-ticks", (double) count(r, Sample::sneak));
		m.put("sprint-ticks", (double) count(r, Sample::sprint));
		m.put("swimming-ticks", (double) count(r, Sample::swimming));
		m.put("in-water-ticks", (double) count(r, Sample::inWater));
		m.put("grounded-ticks", (double) count(r, Sample::onGround));
		m.put("fails", (double) r.fails());
		m.put("health-min", s.stream().mapToDouble(Sample::health).min().orElse(Double.NaN));
		m.put("air-min", s.stream().mapToDouble(Sample::air).min().orElse(Double.NaN));
		m.put("air-max", s.stream().mapToDouble(Sample::air).max().orElse(Double.NaN));
		var lastWater = last(s, Sample::inWater);
		var lastSample = s.getLast();
		switch (r.row()) {
			case SURFACE -> {
				m.put("swim-speed", slope(s, first(s, x -> x.tick() >= 11), lastWater, Sample::z));
				m.put("float-low", band(s).mapToDouble(x -> x.y() - WATER_TOP).min().orElse(Double.NaN));
				m.put("float-high", band(s).mapToDouble(x -> x.y() - WATER_TOP).max().orElse(Double.NaN));
				m.put("low-band", s.stream().mapToDouble(x -> x.y() - WATER_TOP).min().orElse(Double.NaN));
			}
			case SINK -> {
				var trend = longest(s, Sample::y, -1, x -> x.inWater() && !x.jump());
				m.put("sink-rate", trend == null ? Double.NaN : trend.rate());
				m.put("sink-from", trend == null ? Double.NaN : (double) trend.from().tick());
				m.put("sink-to", trend == null ? Double.NaN : (double) trend.to().tick());
				m.put("low-y", s.stream().mapToDouble(x -> x.y() - WATER_TOP).min().orElse(Double.NaN));
				m.put("floor-touches", (double) count(r, x -> x.onGround() && x.y() < FEET_Y + 0.5));
				m.put("sink-glide", slope(s, first(s, x -> x.tick() >= 11), lastWater, Sample::z));
			}
			case RISE -> {
				var trend = longest(s, Sample::y, 1, Sample::inWater);
				m.put("rise-rate", trend == null ? Double.NaN : trend.rate());
				m.put("rise-from", trend == null ? Double.NaN : (double) trend.from().tick());
				m.put("rise-to", trend == null ? Double.NaN : (double) trend.to().tick());
				m.put("peak-y", s.stream().mapToDouble(x -> x.y() - WATER_TOP).max().orElse(Double.NaN));
				m.put("hop-y", s.stream().mapToDouble(x -> x.y() - FEET_Y).max().orElse(Double.NaN));
				m.put("jump-presses", (double) episodes(s, Sample::jump));
				m.put("step-kick", maxStep(s, Sample::inWater));
				m.put("stand-y", lastSample.y() - WATER_TOP);
				// The pose's open-water cruise band: past the rise's top, before the
				// wall crawl of the breach starts.
				var cruise = s.stream().filter(x -> x.inWater() && x.tick() >= 40 && x.tick() <= 60)
						.map(x -> x.y() - WATER_TOP).toList();
				m.put("cruise-low", cruise.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN));
				m.put("cruise-high", cruise.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN));
				var gain = longest(s, Sample::air, 1, x -> true);
				m.put("air-gain", gain == null ? Double.NaN : gain.rate());
			}
			case BANK_1, BANK_HALF, BANK_2 -> {
				// The wall's face is the plane dz = POOL_LEN (r.wallZ()); the body's
				// half width is 0.3, so contact reads as the centre closing to within
				// 0.45 of the plane, and standing on the bank as ground past it.
				var touch = first(s, x -> x.z() >= r.wallZ() - 0.45);
				var stand = first(s, x -> x.onGround() && x.z() >= r.wallZ() + 0.4);
				m.put("touch-tick", touch == null ? Double.NaN : (double) touch.tick());
				m.put("stand-tick", stand == null ? Double.NaN : (double) stand.tick());
				m.put("climb-ticks", touch == null || stand == null ? Double.NaN : stand.tick() - touch.tick());
				m.put("peak-y", s.stream().mapToDouble(x -> x.y() - WATER_TOP).max().orElse(Double.NaN));
				m.put("jump-presses", (double) episodes(s, Sample::jump));
				m.put("pinned-y", lastSample.y() - WATER_TOP);
			}
			case WADE -> {
				Predicate<Sample> wading = x -> x.inWater() && x.onGround();
				m.put("wade-speed", slope(s, first(s, wading), last(s, wading), Sample::z));
				m.put("wade-from", first(s, wading) == null ? Double.NaN : (double) first(s, wading).tick());
				m.put("wade-to", last(s, wading) == null ? Double.NaN : (double) last(s, wading).tick());
				m.put("wade-fast-speed", slope(s, first(s, Sample::inWater), lastWater, Sample::z));
				m.put("wade-air", s.stream().filter(x -> x.y() >= FEET_Y + 0.5 && x.y() < FEET_Y + 1.2) //
						.mapToDouble(x -> x.y() - FEET_Y).max().orElse(Double.NaN));
			}
			case BREATH -> {
				var loss = longest(s, Sample::air, -1, x -> true);
				var gain = longest(s, Sample::air, 1, x -> true);
				m.put("air-loss", loss == null ? Double.NaN : loss.rate());
				m.put("air-loss-from", loss == null ? Double.NaN : (double) loss.from().tick());
				m.put("air-loss-to", loss == null ? Double.NaN : (double) loss.to().tick());
				m.put("air-gain", gain == null ? Double.NaN : gain.rate());
				m.put("air-gain-from", gain == null ? Double.NaN : (double) gain.from().tick());
				m.put("air-gain-to", gain == null ? Double.NaN : (double) gain.to().tick());
				m.put("under-ticks", (double) count(r, x -> x.y() + 1.62 < WATER_TOP + 1));
				m.put("surface-y", lastWater == null ? Double.NaN : lastWater.y() - WATER_TOP);
			}
			case FALL_IN -> {
				var entry = firstIndex(s, x -> x.inWater() && x.tick() > SETTLE_TICKS);
				var dip = entry < 0 ? List.<Sample>of() : s.subList(entry, s.size());
				m.put("dip-low", dip.stream().mapToDouble(x -> x.y() - WATER_TOP).min().orElse(Double.NaN));
				m.put("resurfaced", dip.stream().anyMatch(x -> x.y() >= WATER_TOP) ? 1.0 : 0.0);
				m.put("carried-past", lastSample.z() - r.wallZ());
				m.put("jump-presses", (double) episodes(s, Sample::jump));
			}
			default -> {
			}
		}
		return m;
	}

	/**
	 * @return the largest one-tick rise between consecutive samples passing the
	 *         gate
	 */
	private static double maxStep(List<Sample> s, Predicate<Sample> gate) {
		double best = Double.NaN;
		for (int i = 1; i < s.size(); i++) {
			if (gate.test(s.get(i)) && gate.test(s.get(i - 1))) {
				var step = s.get(i).y() - s.get(i - 1).y();
				if (Double.isNaN(best) || step > best) {
					best = step;
				}
			}
		}
		return best;
	}

	/** The surface-row band: water ticks off the spawn settle. */
	private static java.util.stream.Stream<Sample> band(List<Sample> s) {
		return s.stream().filter(x -> x.inWater() && !x.onGround() && x.tick() >= 6);
	}

	/** Count of samples passing the gate. */
	private static int count(Round r, Predicate<Sample> gate) {
		return (int) r.samples().stream().filter(gate).count();
	}

	private static String countKeys(Round r) {
		return "%d/%d/%d/%d".formatted(count(r, Sample::forward), count(r, Sample::jump), count(r, Sample::sneak),
				count(r, Sample::sprint));
	}

	/** First sample passing the gate, or {@code null}. */
	private static Sample first(List<Sample> s, Predicate<Sample> gate) {
		return s.stream().filter(gate).findFirst().orElse(null);
	}

	private static int firstIndex(List<Sample> s, Predicate<Sample> gate) {
		for (int i = 0; i < s.size(); i++) {
			if (gate.test(s.get(i))) {
				return i;
			}
		}
		return -1;
	}

	/** Last sample passing the gate, or {@code null}. */
	private static Sample last(List<Sample> s, Predicate<Sample> gate) {
		return s.stream().filter(gate).reduce((a, b) -> b).orElse(null);
	}

	/** Blocks/tick between two samples along one coordinate; NaN when absent. */
	private static double slope(List<Sample> s, Sample from, Sample to, ToDoubleFunction<Sample> v) {
		if (from == null || to == null || to.tick() <= from.tick()) {
			return Double.NaN;
		}
		return (v.applyAsDouble(to) - v.applyAsDouble(from)) / (to.tick() - from.tick());
	}

	/**
	 * One monotone stretch: from the first sample of the run to its last, with the
	 * net change per tick as a positive rate in its own direction.
	 */
	private record Stretch(Sample from, Sample to, double rate) {
	}

	/**
	 * The longest run of consecutive samples, all passing {@code gate}, along which
	 * {@code v} moves strictly in direction {@code dir} every tick.
	 *
	 * @return the stretch, or {@code null} when no two samples move like that
	 */
	private static Stretch longest(List<Sample> s, ToDoubleFunction<Sample> v, int dir, Predicate<Sample> gate) {
		Stretch best = null;
		int i = 0;
		while (i < s.size() - 1) {
			if (!gate.test(s.get(i)) || dir * (v.applyAsDouble(s.get(i + 1)) - v.applyAsDouble(s.get(i))) <= 0.0) {
				i++;
				continue;
			}
			int j = i;
			while (j + 1 < s.size() && gate.test(s.get(j + 1))
					&& dir * (v.applyAsDouble(s.get(j + 1)) - v.applyAsDouble(s.get(j))) > 0.0) {
				j++;
			}
			if (best == null || j - i > best.to().tick() - best.from().tick()) {
				best = new Stretch(s.get(i), s.get(j),
						(v.applyAsDouble(s.get(j)) - v.applyAsDouble(s.get(i))) / (j - i) * dir);
			}
			i = j + 1;
		}
		return best;
	}

	/** @return runs of consecutive samples holding the key true */
	private static int episodes(List<Sample> s, Predicate<Sample> key) {
		int hits = 0;
		boolean was = false;
		for (var x : s) {
			boolean now = key.test(x);
			if (now && !was) {
				hits++;
			}
			was = now;
		}
		return hits;
	}

	/**
	 * Writes the row tables and the key-evidence list to
	 * {@code build/reports/swim-reach.md} (relative to the server folder), with
	 * every tick of every round in {@code swim-reach.csv}.
	 */
	private static void report(List<Round> results) throws IOException {
		var rows = group(results);
		var table = new StringBuilder(
				"""
						# Swim reach and water physics (measured by SwimReachIT)

						Real `PathWalker` rows on structures at `FLOOR_Y` = 199: a 3-deep pool
						(static water layers 200..202, surface at world y 203.0) 12 columns along
						+z, a bank past it, a 1-deep wade lane and a stepped breath exit. The
						walker is ticked from `BotTickEvent` as `PathWalkerIT.Walk` does, following
						a test-built path of points; nothing drives the bot's keys by hand, and the
						walker gets a %d-tick stuck delay so no row gives up mid-measurement. Feet
						levels are measured off the top water block's bottom (202.0). Each row ran
						%d rounds at WALK and at FASTEST; `keys` counts the ticks each key was held
						as the walker wrote it (f=forward j=jump sk=sneak sp=sprint), `swim` the
						ticks the server had the body in the swimming pose, `fails` the
						`PlayerFailMoveEvent` count. Time is counted in server ticks.

						## Rows

						| row | pace | outcomes | ticks | keys f/j/sk/sp | swim | water | ground | air-min | health-min | fails | measured |
						|---|---|---|---|---|---|---|---|---|---|---|---|
						"""
						.formatted(STUCK_TICKS, REPEATS));
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var first = runs.getFirst();
			var per = runs.stream().map(SwimReachIT::metrics).toList();
			table.append("| ").append(first.row()).append(" | ").append(first.pace()).append(" | ")
					.append(runs.stream().map(Round::outcome).distinct().collect(Collectors.joining("/"))).append(" | ")
					.append(triple(per.stream().map(x -> x.get("ticks")).toList())).append(" | ")
					.append(runs.stream().map(SwimReachIT::countKeys).distinct().collect(Collectors.joining("/")))
					.append(" | ").append(distinct(per, "swimming-ticks")).append(" | ")
					.append(distinct(per, "in-water-ticks")).append(" | ").append(distinct(per, "grounded-ticks"))
					.append(" | ").append(distinct(per, "air-min")).append(" | ").append(distinct(per, "health-min"))
					.append(" | ").append(distinct(per, "fails")).append(" | ").append(rowNumbers(first.row(), per))
					.append(" |\n");
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("swim-reach.md"), table);
		var trace = new StringBuilder("""
				row,pace,round,tick,x,y,z,onGround,inWater,swimming,air,health,forward,jump,sneak,sprint,status
				""");
		for (var r : results) {
			for (var x : r.samples()) {
				trace.append("%s,%s,%d,%d,%.3f,%.3f,%.3f,%s,%s,%s,%d,%.1f,%s,%s,%s,%s,%s%n".formatted(r.row(), r.pace(),
						r.round(), x.tick(), x.x(), x.y(), x.z(), x.onGround(), x.inWater(), x.swimming(), x.air(),
						x.health(), x.forward(), x.jump(), x.sneak(), x.sprint(), x.status()));
			}
		}
		Files.writeString(reports.resolve("swim-reach.csv"), trace);
		System.out.println("SWIM wrote " + reports.resolve("swim-reach.md").toAbsolutePath());
	}

	/** The row's own measured numbers, min / median / max over its rounds. */
	private static String rowNumbers(Row row, List<Map<String, Double>> per) {
		var named = switch (row) {
			case SURFACE -> List.of("swim-speed", "float-low", "float-high", "low-band");
			case SINK -> List.of("sink-rate", "sink-from", "sink-to", "low-y", "floor-touches", "sink-glide");
			case RISE -> List.of("rise-rate", "step-kick", "stand-y", "hop-y", "cruise-low", "cruise-high", "air-gain",
					"peak-y", "jump-presses");
			case BANK_1, BANK_HALF, BANK_2 ->
				List.of("touch-tick", "stand-tick", "climb-ticks", "peak-y", "pinned-y", "jump-presses");
			case WADE -> List.of("wade-speed", "wade-fast-speed", "wade-from", "wade-to", "wade-air");
			case BREATH -> List.of("air-loss", "air-loss-from", "air-loss-to", "air-gain", "surface-y", "under-ticks");
			case FALL_IN -> List.of("dip-low", "resurfaced", "carried-past", "jump-presses");
		};
		var parts = new ArrayList<String>();
		for (var name : named) {
			parts.add(name + " " + triple(per.stream().map(x -> x.get(name)).toList()));
		}
		return String.join("; ", parts);
	}

	/** The distinct values one metric took over the rounds, for a shared column. */
	private static String distinct(List<Map<String, Double>> per, String name) {
		return per.stream().map(x -> x.get(name)).distinct().map(SwimReachIT::fmt).collect(Collectors.joining("/"));
	}

	private static String triple(List<Double> values) {
		if (values.isEmpty() || values.stream().allMatch(x -> Double.isNaN(x))) {
			return "-";
		}
		var held = values.stream().filter(x -> !Double.isNaN(x)).toList();
		return "%s / %s / %s".formatted(fmt(Collections.min(held)), fmt(medianD(held)), fmt(Collections.max(held)));
	}

	private static double medianD(List<Double> values) {
		var sorted = new ArrayList<>(values);
		Collections.sort(sorted);
		int n = sorted.size();
		return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
	}

	private static String fmt(double value) {
		return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, "%.2f", value);
	}
}
