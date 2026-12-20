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
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.DoublePredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.Test;

/**
 * Story 7.17 package M1b: what a body driven by the real {@link PathWalker}
 * does in water now that the walker holds jump in deep water (package W0),
 * measured before any search code learns to swim. The rows re-run the M1
 * structures with the current walker and pin the {@code SwimReach} constants
 * rewritten from this trace alone; {@code build/m1-swim-reach.md} keeps M1's
 * numbers for contrast.
 *
 * <p>
 * Every row spawns a bot on a structure on the {@code BotMovementIT} platform
 * ({@code FLOOR_Y} = 199), and the walker takes the body over from
 * {@code BotTickEvent} exactly as {@link PathWalkerIT.Walk} does — the same
 * listener, with a {@code before} hook recording the water columns the story
 * asks for. Nothing drives the bot's keys by hand: no {@code bot.controls}
 * write, no velocity and no teleport once the row starts. Each row runs at
 * {@link Pace#WALK} and {@link Pace#FASTEST} {@link #REPEATS} times; the
 * numbers go to {@code build/reports/swim-reach.md} and a per-tick
 * {@code swim-reach.csv} inside the server folder, and every row is
 * bit-deterministic across its rounds.
 * </p>
 *
 * <p>
 * <b>Start protocol.</b> M1 settled the body for ten ticks after the spawn
 * before handing it to the walker, and the hand-over landed one or two bot
 * ticks apart across rounds: a floating body has no rest state (a keyless body
 * in this pool sinks at 0.05 a tick and drowns), so the walk then started at
 * whatever phase of the sink-each-round-it-had-reached, and a one-tick phase
 * difference flips the outcome of a marginal bank climb. Here the listener
 * registers with the spawn instead, and the walker takes over on a
 * <em>gate</em>: a body spawned standing (every pool-floor, lane and bank
 * spawn) is already at rest, so the walker takes over {@link #SETTLE_TICKS}
 * ticks after the spawn; a body spawned floating takes over at the first tick
 * whose feet are at or under {@link #GATE_Y}, a level the monotone sink from
 * the spawn passes exactly once, which pins the start state for every round.
 * The three {@code BANK_*} rows run their rounds at three different gates
 * ({@link #PHASE_GATES}) instead: whether a floating body climbs a bank is
 * exactly the phase question, and one number per round answers it per phase.
 * Row ticks are counted from the take-over, sample 1 being the walker's first
 * driven tick.
 * </p>
 *
 * <p>
 * The pool geometry is shared: static source water fills layers
 * {@code FLOOR_Y + 1}..{@code FLOOR_Y + 3} (200..202) over the stone floor, so
 * the surface is the top face of the last water layer at world y 203.0, and a
 * body standing on the pool floor has its feet at 200.0. Feet levels are
 * offsets above the top water block's bottom (202.0); the water's surface line
 * is the offset {@code +1.0}, and a bank whose stand top is bank-block-high
 * reads as its offset.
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

	/**
	 * The water's surface line in world y, and the eyes' height of a standing body.
	 */
	private static final double SURFACE_Y = WATER_TOP + 1.0;

	private static final double EYE = 1.62;

	/** Pool length along +z: the water columns are dz 0..11, 3 deep and 12 long. */
	private static final int POOL_LEN = 12;

	/** Bank length along +z past the pool: columns 12..17. */
	private static final int BANK_LEN = 6;

	/** Bot ticks the walker waits after a standing spawn before taking over. */
	private static final int SETTLE_TICKS = 2;

	/** The feet level a floating spawn is handed to the walker at. */
	private static final double GATE_Y = 202.3;

	/**
	 * The gates the bank rows' three rounds start at: the sink from a floating
	 * spawn passes each in turn, so the rounds sample the wall-approach phase the
	 * bank climb hangs on instead of hiding it.
	 */
	private static final double[] PHASE_GATES = {202.345, GATE_Y, 202.255};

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
	private record Round(Row row, Pace pace, int round, List<Sample> samples, int fails, double wallZ, double attachY) {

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

	/**
	 * The rows the story measures, run at WALK and FASTEST each. The {@code BANK_*}
	 * rows approach the bank from the surface float, the {@code RISE_*} rows from
	 * the pool floor; the suffix is the bank's stand-top offset over the top water
	 * block's bottom.
	 */
	private enum Row {
		SURFACE, RISE, RISE_HALF, RISE_2, BANK_1, BANK_HALF, BANK_2, WADE, BREATH, FALL_IN;

		/** The bank this row walks into, or 0 for none: its top over 202.0. */
		double bankTop() {
			return switch (this) {
				case RISE, BANK_1, BREATH -> 1.0;
				case RISE_HALF, BANK_HALF -> 1.5;
				case RISE_2, BANK_2 -> 2.0;
				default -> 0.0;
			};
		}

		/** Whether the row starts floating in the pool's top water block. */
		boolean floatingSpawn() {
			return this == SURFACE || this == BANK_1 || this == BANK_HALF || this == BANK_2;
		}

		/** Whether the rounds sample gates instead of repeating one start. */
		boolean phaseSwept() {
			return this == BANK_1 || this == BANK_HALF || this == BANK_2;
		}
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
		// tick count and the same keys and measured numbers, to the bit. The
		// phase-swept bank rows vary by round on purpose (their three rounds are
		// three different starts); the test-run repeats pin them instead.
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var first = runs.getFirst();
			if (!first.row().phaseSwept()) {
				for (var r : runs) {
					assertEqualsRow(entry.getKey(), first, r);
				}
			}
			assertPinned(entry.getKey(), runs);
		}
		assertGlobalBounds(results);
	}

	private static void assertEqualsRow(String key, Round a, Round b) {
		assertEquals(a.outcome(), b.outcome(), () -> key + ": round " + b.round() + " outcome differs");
		assertClose((double) a.samples().size(), (double) b.samples().size(), 0.0,
				() -> key + ": round " + b.round() + " tick count differs");
		var ma = metrics(a);
		var mb = metrics(b);
		for (var entry : ma.entrySet()) {
			assertClose(entry.getValue(), mb.get(entry.getKey()), 0.0,
					() -> key + ": round " + b.round() + " metric " + entry.getKey() + " differs");
		}
	}

	/**
	 * The {@code SwimReach} constants, each asserted inside its own row, plus the
	 * findings the data carries. Deterministic rows are asserted bit-exact across
	 * their rounds by {@link #assertEqualsRow}; here the median is pinned to the
	 * constant and the row's story to its facts.
	 */
	private static void assertPinned(String key, List<Round> runs) {
		var pace = runs.getFirst().pace();
		var m = runs.stream().map(SwimReachIT::metrics).toList();
		var bankTop = runs.getFirst().row().bankTop();
		for (var mm : m) {
			assertEquals(20.0, mm.get("health-min"), 0.0, key + ": the bot took damage inside its watch");
			assertEquals(0.0, mm.get("fails"), 0.0, key + ": the server rejected a walker move");
			assertTrue(mm.get("air-max") <= SwimReach.AIR_MAX, key + ": air went over the cap");
			assertTrue(mm.get("air-min") > 0.0, key + ": a row ran its head out of air");
			assertTrue(mm.get("max-step") <= SwimReach.STEP_KICK + 0.0005,
					key + ": a wet ungrounded tick rose more than the step kick");
		}
		switch (runs.getFirst().row()) {
			case SURFACE -> {
				assertMetric(pace == Pace.WALK ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED, m, "swim-speed", 0.001,
						key);
				// The float band: a dry-head walker never leaves it, and each pace
				// rides one edge — the walked pace the bottom of the band, the
				// sprinted pace the top of it.
				for (var mm : m) {
					assertTrue(mm.get("float-low") >= SwimReach.FLOAT_LOW - 0.001,
							key + ": the float sank under its band");
					assertTrue(mm.get("float-high") <= SwimReach.FLOAT_HIGH + 0.001,
							key + ": the float rose over its band");
				}
				if (pace == Pace.WALK) {
					assertMetric(SwimReach.FLOAT_LOW, m, "float-low", 0.001, key);
					assertEquals(1.0, metric(m, "hold-max"), 0.0, key + ": the surface walker held jump, not tapped");
					assertTrue(metric(m, "presses") >= 10.0, key + ": the surface walker stopped tapping jump");
				} else {
					assertMetric(SwimReach.FLOAT_HIGH, m, "float-high", 0.001, key);
					assertTrue(metric(m, "jump-ticks") <= 1.0, key + ": the sprint float pressed jump repeatedly");
				}
				assertEquals(300.0, metric(m, "air-min"), 0.0, key + ": the surface float lost air");
				assertEquals(0.0, metric(m, "swim-ticks"), 0.0, key + ": the swim pose engaged at the surface");
				assertTrue(outcomeWord(runs).equals("arrived-float"),
						key + ": the surface walk changed: " + outcomeWord(runs));
			}
			case RISE, RISE_HALF, RISE_2 -> {
				assertMetric(pace == Pace.WALK ? SwimReach.RISE_WALK_SPEED : SwimReach.RISE_PER_TICK, m, "rise-rate",
						0.001, key);
				assertMetric(SwimReach.AIR_GAIN_PER_TICK, m, "air-gain", 0.001, key);
				assertTrue(metric(m, "hold-max") >= 10.0, key + ": the deep-water rise did not hold jump");
				if (pace == Pace.WALK) {
					// The walked rise tops out in the float band, under any bank top.
					assertTrue(Double.isNaN(metric(m, "stand-tick")), key + ": the walking rise stood on a bank");
					assertTrue(metric(m, "peak-y") < bankTop, key + ": the walking rise climbed a bank");
				} else if (bankTop <= SwimReach.BANK_RISE_MAX) {
					// The posed rise stands on every bank up to the rise maximum.
					assertTrue(metric(m, "stand-tick") > 0.0, key + ": the sprinted rise never stood");
					assertMetric(bankTop, m, "stand-y", 0.001, key);
				} else {
					// Over the maximum it pins against the wall under the top and
					// never stands: this is the bank nothing got out of.
					assertTrue(Double.isNaN(metric(m, "stand-tick")), key + ": a bank over the max was climbed");
					assertTrue(metric(m, "peak-y") > SwimReach.BANK_RISE_MAX && metric(m, "peak-y") < bankTop,
							key + ": the pinned rise did not ride the wall under the top");
				}
			}
			case BANK_1, BANK_HALF, BANK_2 -> {
				for (int i = 0; i < m.size(); i++) {
					var mm = m.get(i);
					assertTrue(mm.get("touch-tick") > 0.0, key + ": the float never reached the bank wall");
					var stood = !Double.isNaN(mm.get("stand-tick"));
					if (pace == Pace.FASTEST && i == 0 && bankTop <= SwimReach.BANK_RISE_MAX) {
						// Round 1 takes the walker over one tick earlier in the sink
						// than the others, and that is the difference between a
						// float whose feet sit inside a step of the bank's stand top
						// and one that does not: only round 1 climbs, and only the
						// banks up to the rise maximum. Its wall samples are the
						// breach arc over the top, so no pin bound reads from it.
						assertTrue(stood, key + ": round 1 stopped climbing the bank");
						assertEquals(bankTop, mm.get("stand-y"), 0.001, key + ": round 1 stood elsewhere");
					} else {
						assertTrue(!stood, key + ": round " + (i + 1) + " stood where it never climbs");
						assertTrue(mm.get("pinned-y") < bankTop,
								key + ": an unclimbed round rode the wall over the bank top");
						assertTrue(mm.get("peak-y") < bankTop, key + ": an unstood climb got to bank top anyway");
					}
				}
				assertEquals(0.0, metric(m, "swim-ticks"), 0.0, key + ": the swim pose engaged at the surface");
				assertEquals(300.0, metric(m, "air-min"), 0.0, key + ": the surface approach lost air");
			}
			case WADE -> {
				assertMetric(pace == Pace.WALK ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED, m, "wade-speed",
						0.001, key);
				assertEquals("arrived-floor", outcomeWord(runs), key + ": the wade crossing changed");
				assertTrue(metric(m, "swim-ticks") == 0.0, key + ": the swim pose engaged in 1-deep water");
				// The wading walker hops: the jump key holds several ticks at a
				// time between touches on the wet floor.
				assertTrue(metric(m, "hold-max") >= 3.0, key + ": the wading walker never held jump");
			}
			case BREATH -> {
				assertMetric(SwimReach.AIR_LOSS_PER_TICK, m, "air-loss", 0.001, key);
				assertMetric(SwimReach.AIR_GAIN_PER_TICK, m, "air-gain", 0.001, key);
				assertTrue(metric(m, "under-ticks") > 50.0, key + ": the head never stayed under the ceiling");
				assertTrue(metric(m, "surf-tick") > 0.0, key + ": the head never got clear");
				assertTrue(metric(m, "hold-max") >= 10.0, key + ": the tunnel did not hold jump");
				// The tunnel is short: the head is clear long before the air runs out.
				assertTrue(metric(m, "under-ticks") * SwimReach.AIR_LOSS_PER_TICK < SwimReach.AIR_MAX,
						key + ": the tunnel outlasted the breath");
				if (pace == Pace.FASTEST) {
					assertTrue(metric(m, "stand-tick") > 0.0, key + ": the tunnel runner never stood on the bank");
					assertMetric(1.0, m, "stand-y", 0.001, key);
				} else {
					assertTrue(Double.isNaN(metric(m, "stand-tick")), key + ": the walking tunnel runner stood");
					assertTrue(metric(m, "peak-y") < 1.0, key + ": the walking tunnel runner climbed the bank");
				}
			}
			case FALL_IN -> {
				// The body dips, the held jump brings it back up, and the walker
				// then never takes the drop point: a drop point only counts as
				// reached once the body lands on it, and a floating body never
				// lands in the pool. The row watches out at the water's edge,
				// forward held, the far bank unwalked — see the report's trace.
				assertEquals("watched-float", outcomeWord(runs),
						key + ": the fall-in walk changed: " + outcomeWord(runs));
				assertEquals(1.0, metric(m, "resurfaced"), 0.0, key + ": the body never came back up after its dip");
				assertTrue(metric(m, "post-speed") < 0.01, key + ": the pinned bot still crossed the pool");
				assertTrue(metric(m, "dip-low") > -1.5, key + ": the dip reached the pool floor");
				assertEquals(300.0, metric(m, "air-min"), 0.0, key + ": the dip put the head under");
				assertTrue(Double.isNaN(metric(m, "stand-tick")), key + ": the fallen bot stood in the pool");
			}
		}
	}

	/**
	 * Bounds that read over every round at once: the step kick and the bank rise
	 * are maxima, so some round must ride each one and no round may break through
	 * (the per-row pass already asserts the ceiling side).
	 */
	private static void assertGlobalBounds(List<Round> results) {
		var m = results.stream().map(SwimReachIT::metrics).toList();
		var kick = m.stream().mapToDouble(x -> x.get("max-step")).max().orElse(0.0);
		assertEquals(SwimReach.STEP_KICK, kick, 0.0005, "no wet tick rode the step kick");
		var climb = m.stream().map(x -> x.get("climbed-bank")).filter(x -> !Double.isNaN(x))
				.mapToDouble(Double::doubleValue).max().orElse(0.0);
		assertEquals(SwimReach.BANK_RISE_MAX, climb, 0.001, "the highest bank any round stood on is not the constant");
	}

	/**
	 * The median of one metric over the row's rounds; NaN if no round measured it
	 * (rows read NaN into their report columns, and assertions name what they
	 * actually require).
	 */
	private static double metric(List<Map<String, Double>> per, String name) {
		return medianD(per.stream().map(x -> x.get(name)).filter(x -> !Double.isNaN(x)).toList());
	}

	private static void assertMetric(double pinned, List<Map<String, Double>> per, String name, double tol,
			String key) {
		for (var mm : per) {
			assertClose(pinned, mm.get(name), tol, () -> key + ": " + name + " moved off its SwimReach constant");
		}
	}

	private static void assertMetric(double pinned, Map<String, Double> mm, String name, double tol, String key) {
		assertClose(pinned, mm.get(name), tol, () -> key + ": " + name + " moved off its SwimReach constant");
	}

	private static void assertClose(double expected, Double actual, double tol, Supplier<String> msg) {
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
	 * Runs one row: builds its structure, spawns the bot with the walk listener
	 * already registered, and lets the walker take over at the row's gate — a
	 * standing spawn {@link #SETTLE_TICKS} bot ticks after the spawn, a floating
	 * spawn at the first tick whose feet reach the gate level. Every sample from
	 * the take-over on to the row's watch budget is recorded, and nothing but the
	 * walker writes a key or a direction in between.
	 */
	private static Round run(Row row, Pace pace, int round) throws Exception {
		var botRoster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var setup = setup(row, structure, round);
		var live = new ArrayList<Live>();
		Bot bot = null;
		PathWalkerIT.Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				setup.build().accept(structure);
				return null;
			});
			var spawned = PaperServer.onMain(() -> botRoster.spawn(NAME, setup.spawn()));
			bot = spawned;
			register(events);
			var path = new SwimPath(setup.points(), true);
			walk = PaperServer.onMain(() -> {
				var w = new PathWalkerIT.Walk(spawned, new PathWalker(spawned.body(), STUCK_TICKS));
				var started = new boolean[1];
				w.before = x -> {
					var p = spawned.player();
					live.add(new Live(p.isInWater(), p.isSwimming(), p.getRemainingAir(), p.getHealth()));
					if (!started[0] && live.size() > SETTLE_TICKS && setup.gate().test(p.getLocation().getY())) {
						started[0] = true;
						w.walker.setPace(pace);
						w.walker.follow(path);
					}
				};
				Bukkit.getPluginManager().registerEvents(w, PaperServer.plugin());
				return w;
			});
			try {
				PaperServer.awaitUntil(walk::done, setup.watch() + 60);
			} catch (AssertionError notDone) {
				// Wherever the body got to when the watch ran out is the row's result.
			}
			var w = walk;
			var result = PaperServer.onMain(() -> {
				var from = firstIndex(w.statuses, x -> x != WalkStatus.IDLE);
				assertTrue(from >= 0, row + " never took the path over: the walker ticked IDLE the whole watch");
				// Rows that outlive their watch end when the await loop notices, which
				// is one or two walker ticks late and not the same tick every round;
				// the budget itself is the row's end. Every sample up to it is, and
				// must be, identical across the rounds.
				var samples = new ArrayList<Sample>();
				var ticks = Math.min(w.locations.size(), from + setup.watch());
				for (int i = from; i < ticks; i++) {
					var l = w.locations.get(i);
					var state = live.get(i);
					samples.add(new Sample(i - from + 1, l.getX(), l.getY(), l.getZ(), w.grounded.get(i),
							state.inWater(), state.swimming(), state.air(), state.health(), w.forwardHeld.get(i),
							w.jumpHeld.get(i), w.sneakHeld.get(i), w.sprinting.get(i), w.statuses.get(i)));
				}
				return new Round(row, pace, round, List.copyOf(samples), events.fails.size(),
						structure.cz + setup.wallDz(), w.locations.get(from).getY());
			});
			System.out.println("SWIM " + row + " @ " + pace + " round " + round + " -> " + result.outcome() + " in "
					+ result.samples().size() + " ticks off feet " + fmt(result.attachY()) + ", attach t"
					+ (from(walk) + 1) + ", keys f/j/sk/sp " + countKeys(result) + ", swim "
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

	private static int from(PathWalkerIT.Walk w) {
		return firstIndex(w.statuses, x -> x != WalkStatus.IDLE);
	}

	/** The water columns the {@code Walk} listener does not carry, one per tick. */
	private record Live(boolean inWater, boolean swimming, int air, double health) {
	}

	/**
	 * One row's world: what to build, where to spawn, the path, the watch, the wall
	 * column the bank stands in and the tick gate the walker takes over at.
	 */
	private record Setup(Consumer<Structure> build, Location spawn, List<Location> points, int watch, int wallDz,
			DoublePredicate gate) {
	}

	private static Setup setup(Row row, Structure structure, int round) {
		// Standing spawns start the walker two ticks in; a floating spawn waits for
		// its feet to sink through the gate, which is the same physics state every
		// round however many ticks the spawn pipeline took to get going.
		DoublePredicate gate = y -> true;
		if (row.floatingSpawn()) {
			var level = row.phaseSwept() ? PHASE_GATES[round - 1] : GATE_Y;
			gate = y -> y <= level;
		}
		// Pool: 3-deep water over the stone floor, columns dz 0..POOL_LEN - 1.
		Consumer<Structure> pool = s -> {
			box(s, -1, FLOOR_Y, -2, 1, FLOOR_Y, POOL_LEN + BANK_LEN, Material.STONE);
			box(s, -1, FEET_Y, 0, 1, WATER_TOP, POOL_LEN - 1, Material.WATER);
		};
		// Bank: stone from dz POOL_LEN, its stand top one above the water block top.
		Consumer<Structure> bank1 = s -> box(s, -1, WATER_TOP, POOL_LEN, 1, WATER_TOP, POOL_LEN + BANK_LEN - 1,
				Material.STONE);
		Consumer<Structure> bankHalf = s -> box(s, -1, WATER_TOP + 1, POOL_LEN, 1, WATER_TOP + 1,
				POOL_LEN + BANK_LEN - 1, Material.STONE_SLAB);
		Consumer<Structure> bank2 = s -> box(s, -1, WATER_TOP + 1, POOL_LEN, 1, WATER_TOP + 1, POOL_LEN + BANK_LEN - 1,
				Material.STONE);
		// The bank course from whichever start: surface points across the pool,
		// then the bank top.
		var surfaceLine = line(structure, 1, POOL_LEN - 1, WATER_TOP);
		var bankLine = line(structure, POOL_LEN, POOL_LEN + BANK_LEN - 1, WATER_TOP + (int) Math.floor(row.bankTop()));
		switch (row) {
			case SURFACE -> {
				return new Setup(pool, surface(structure), surfaceLine, 160, POOL_LEN, gate);
			}
			case RISE, RISE_HALF, RISE_2 -> {
				var points = new ArrayList<>(surfaceLine);
				points.addAll(bankLine);
				var build = pool.andThen(bank1)
						.andThen(row == Row.RISE_HALF ? bankHalf : row == Row.RISE_2 ? bank2 : s -> {
						});
				return new Setup(build, floor(structure), points, 260, POOL_LEN, gate);
			}
			case BANK_1, BANK_HALF, BANK_2 -> {
				var points = new ArrayList<>(surfaceLine);
				points.addAll(bankLine);
				var build = pool.andThen(bank1)
						.andThen(row == Row.BANK_HALF ? bankHalf : row == Row.BANK_2 ? bank2 : s -> {
						});
				return new Setup(build, surface(structure), points, 200, POOL_LEN, gate);
			}
			case WADE -> {
				// Water 1 deep over the floor for 8 blocks, a dry lane before and after.
				Consumer<Structure> wade = s -> {
					box(s, -1, FLOOR_Y, -6, 1, FLOOR_Y, 14, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, FEET_Y, 7, Material.WATER);
				};
				return new Setup(wade, floor(structure, -3), line(structure, -2, 13, FEET_Y), 200, 8, gate);
			}
			case BREATH -> {
				// A sealed tunnel: water 2 deep for 14 columns with a stone ceiling
				// right over the first 10, open water (3 deep, surface 203.0) for
				// columns 10..13, then a +1.0 bank. The ceiling forces the head
				// under; the open water is where it comes back clear and the air
				// meter runs again, well before the bank.
				Consumer<Structure> breath = s -> {
					box(s, -1, FLOOR_Y, -2, 1, FLOOR_Y, 19, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, FEET_Y + 1, 13, Material.WATER);
					box(s, -1, WATER_TOP, 0, 1, WATER_TOP, 9, Material.STONE);
					box(s, -1, WATER_TOP, 10, 1, WATER_TOP, 13, Material.WATER);
					box(s, -1, WATER_TOP, 14, 1, WATER_TOP, 19, Material.STONE);
				};
				var points = new ArrayList<>(line(structure, 1, 9, FEET_Y));
				points.addAll(line(structure, 10, 13, WATER_TOP));
				points.addAll(line(structure, 14, 17, WATER_TOP + 1));
				return new Setup(breath, floor(structure), points, 280, 14, gate);
			}
			case FALL_IN -> {
				// A bank whose top stands 1 block over the surface; the path walks off
				// it and stays at the surface level across the pool.
				Consumer<Structure> fall = s -> {
					box(s, -1, FLOOR_Y, -8, 1, FLOOR_Y, POOL_LEN - 1, Material.STONE);
					box(s, -1, FEET_Y, -8, 1, WATER_TOP + 1, -1, Material.STONE);
					box(s, -1, FEET_Y, 0, 1, WATER_TOP, POOL_LEN - 1, Material.WATER);
				};
				var points = new ArrayList<>(line(structure, -7, -1, WATER_TOP + 2));
				points.addAll(line(structure, 0, POOL_LEN - 1, WATER_TOP));
				return new Setup(fall, feet(structure, -8, WATER_TOP + 2.0), points, 240, POOL_LEN, gate);
			}
			default -> throw new IllegalArgumentException(row.name());
		}
	}

	/**
	 * The round's measured numbers: levels are feet offsets over the top water
	 * block's bottom (202.0), speeds are blocks per tick, ticks are the sample's
	 * row tick. A metric no sample triggers reads {@code NaN}.
	 */
	private static Map<String, Double> metrics(Round r) {
		var s = r.samples();
		var m = new LinkedHashMap<String, Double>();
		m.put("ticks", (double) s.size());
		m.put("fails", (double) r.fails());
		m.put("air-min", (double) s.stream().mapToInt(Sample::air).min().orElse(300));
		m.put("air-max", (double) s.stream().mapToInt(Sample::air).max().orElse(300));
		m.put("health-min", s.stream().mapToDouble(Sample::health).min().orElse(20.0));
		m.put("swim-ticks", (double) count(r, Sample::swimming));
		m.put("jump-ticks", (double) count(r, Sample::jump));
		m.put("presses", (double) rising(s, Sample::jump));
		m.put("hold-max", (double) longest(s, Sample::jump));
		m.put("float-low", offset(s.stream().mapToDouble(Sample::y).min().orElse(Double.NaN)));
		m.put("float-high", offset(s.stream().mapToDouble(Sample::y).max().orElse(Double.NaN)));
		m.put("peak-y", offset(s.stream().mapToDouble(Sample::y).max().orElse(Double.NaN)));
		// The bank-climb kick: the fastest rise of a tick on a wet, ungrounded
		// sample (a body pressed up a wall face), and the dry sprint-jump's bigger
		// hop, measured separately so the step-kick constant says what it measures.
		m.put("max-step", maxWetRise(s));
		m.put("max-hop", maxDelta(s, Sample::y, true));
		// Speeds and rates, each over the samples the row's water actually fills:
		// pool cruise (forward), the rise (vertical), and the wade's wet stretch.
		m.put("swim-speed", runSpeed(s, 20, r.wallZ(), true));
		m.put("rise-rate", runSpeed(s, 20, r.wallZ(), false));
		m.put("wade-speed", runSpeed(s, 20, r.wallZ(), true));
		// The bank: where the body reached the wall column, how high it got pinned
		// against it, and whether it ever STOOD on the bank top — stood means five
		// grounded ticks in the bank column, not one arc overshoot on the climb.
		var touch = firstIndex(s, x -> x.z() >= r.wallZ() - 0.5);
		m.put("touch-tick", touch < 0 ? Double.NaN : (double) s.get(touch).tick());
		var stand = sustainedStand(s, r.wallZ());
		// Pinned is the level a body that never stood rode the wall at: the
		// highest ungrounded bank-column sample before the first stood tick.
		// (A round that did climb reads its breach arc here, not a pin.)
		double pin = Double.NaN;
		for (int i = 0; i < s.size() && (stand < 0 || i < stand); i++) {
			var x = s.get(i);
			if (x.z() >= r.wallZ() - 0.5 && !x.onGround()) {
				pin = Double.isNaN(pin) ? offset(x.y()) : Math.max(pin, offset(x.y()));
			}
		}
		m.put("pinned-y", pin);
		m.put("stand-tick", stand < 0 ? Double.NaN : (double) s.get(stand).tick());
		// The stood level is the settled one: the climb arc can enter the run a
		// few tenths high and sink on the next ticks, so the run's lowest feet
		// is the top the body stands on.
		var standY = stand < 0
				? Double.NaN
				: s.subList(stand, stand + 5).stream().mapToDouble(Sample::y).min().orElse(Double.NaN);
		m.put("stand-y", offset(standY));
		m.put("climbed-bank", stand < 0 ? 0.0 : offset(standY));
		// The breath tunnel: the head-under stretch and the air meter inside it.
		m.put("under-ticks", (double) count(r, x -> x.air() < 300));
		m.put("surf-tick", Double.NaN);
		for (int i = 1; i < s.size(); i++) {
			if (s.get(i).air() == 300 && s.get(i - 1).air() < 300) {
				m.put("surf-tick", (double) s.get(i).tick());
				break;
			}
		}
		m.put("air-loss", -minDelta(s, Sample::air));
		m.put("air-gain", maxDelta(s, Sample::air, true));
		// The fall in: the dip and what the walker does after it.
		var low = s.stream().mapToDouble(Sample::y).min().orElse(Double.NaN);
		var dipAt = firstIndex(s, x -> x.y() <= low + 0.0005);
		m.put("dip-low", offset(low));
		m.put("resurfaced", dipAt < 0
				? 0.0
				: (double) (s.subList(dipAt, s.size()).stream().anyMatch(x -> x.y() > WATER_TOP + 0.25) ? 1 : 0));
		var after = dipAt < 0 ? s : s.subList(dipAt, s.size());
		m.put("post-speed", maxSustained(after, 20, (a, b) -> b.z() - a.z()));
		m.put("attach-y", offset(s.getFirst().y()));
		return m;
	}

	/**
	 * The fastest {@code span}-tick feet rise of a wet, ungrounded sample, blocks
	 * per tick: the wall-kick rate the climb runs on.
	 */
	private static double maxWetRise(List<Sample> s) {
		double best = 0.0;
		for (int i = 1; i < s.size(); i++) {
			if (s.get(i).inWater() && !s.get(i).onGround()) {
				best = Math.max(best, s.get(i).y() - s.get(i - 1).y());
			}
		}
		return best;
	}

	/**
	 * The fastest {@code span}-tick rate inside one stretch of wet pool samples:
	 * forward for {@code forward} (blocks a tick), vertical otherwise (a tick's
	 * rise). Windows never straddle dry or bank ticks, so a row's land run-up
	 * cannot read as water speed.
	 */
	private static double runSpeed(List<Sample> s, int span, double wallZ, boolean forward) {
		double best = Double.NaN;
		for (int i = 0; i + span < s.size(); i++) {
			var wet = true;
			for (int j = i; j <= i + span; j++) {
				wet &= s.get(j).inWater() && s.get(j).z() < wallZ - 0.4;
			}
			if (!wet) {
				continue;
			}
			var a = s.get(i);
			var b = s.get(i + span);
			var rate = (forward ? b.z() - a.z() : b.y() - a.y()) / span;
			if (Double.isNaN(best) || rate > best) {
				best = rate;
			}
		}
		return best;
	}

	/**
	 * The index of the first tick that starts five grounded samples inside the bank
	 * column: a body that merely arcs over the top does not count as stood.
	 */
	private static int sustainedStand(List<Sample> s, double wallZ) {
		for (int i = 0; i + 5 <= s.size(); i++) {
			var run = true;
			for (int j = i; j < i + 5; j++) {
				run &= s.get(j).onGround() && s.get(j).z() >= wallZ - 0.5;
			}
			if (run) {
				return i;
			}
		}
		return -1;
	}

	/** The feet level over the top water block's bottom, NaN kept as NaN. */
	private static double offset(double y) {
		return Double.isNaN(y) ? y : y - WATER_TOP;
	}

	private static int count(Round r, Predicate<Sample> p) {
		return (int) r.samples().stream().filter(p).count();
	}

	/** @return where {@code p} first holds, -1 for never */
	private static <T> int firstIndex(List<T> xs, Predicate<T> p) {
		for (int i = 0; i < xs.size(); i++) {
			if (p.test(xs.get(i))) {
				return i;
			}
		}
		return -1;
	}

	/** @return how often the key goes from released to held */
	private static int rising(List<Sample> s, Predicate<Sample> key) {
		int n = 0;
		for (int i = 1; i < s.size(); i++) {
			if (key.test(s.get(i)) && !key.test(s.get(i - 1))) {
				n++;
			}
		}
		return key.test(s.getFirst()) ? n + 1 : n;
	}

	/** @return the length of the longest stretch the key stays held */
	private static int longest(List<Sample> s, Predicate<Sample> key) {
		int best = 0;
		int run = 0;
		for (var x : s) {
			run = key.test(x) ? run + 1 : 0;
			best = Math.max(best, run);
		}
		return best;
	}

	private static double minDelta(List<Sample> s, ToDoubleFunction<Sample> what) {
		double best = 0.0;
		for (int i = 1; i < s.size(); i++) {
			best = Math.min(best, what.applyAsDouble(s.get(i)) - what.applyAsDouble(s.get(i - 1)));
		}
		return best;
	}

	private static double maxDelta(List<Sample> s, ToDoubleFunction<Sample> what, boolean positive) {
		double best = positive ? 0.0 : Double.NEGATIVE_INFINITY;
		for (int i = 1; i < s.size(); i++) {
			best = Math.max(best, what.applyAsDouble(s.get(i)) - what.applyAsDouble(s.get(i - 1)));
		}
		return best;
	}

	/**
	 * The fastest {@code span}-tick average of {@code what}, in per-tick units: a
	 * sustained rate, not one lucky tick. NaN if the round is too short to have a
	 * window, so a metric only means anything on rows long enough to measure it.
	 */
	private static double maxSustained(List<Sample> s, int span, BiFunction<Sample, Sample, Double> what) {
		double best = Double.NaN;
		for (int i = 0; i + span < s.size(); i++) {
			var rate = what.apply(s.get(i), s.get(i + span)) / span;
			if (Double.isNaN(best) || rate > best) {
				best = rate;
			}
		}
		return best;
	}

	private static double medianD(List<Double> xs) {
		var held = new ArrayList<>(xs);
		Collections.sort(held);
		int n = held.size();
		return n == 0 ? Double.NaN : (n % 2 == 1 ? held.get(n / 2) : (held.get(n / 2 - 1) + held.get(n / 2)) / 2.0);
	}

	private static String fmt(double x) {
		return Double.isNaN(x) ? "-" : String.format(Locale.ROOT, "%.3f", x);
	}

	private static String countKeys(Round r) {
		return count(r, Sample::forward) + "/" + count(r, Sample::jump) + "/" + count(r, Sample::sneak) + "/"
				+ count(r, Sample::sprint);
	}

	/**
	 * Writes the row table, the jump-episode table and the traces to
	 * {@code build/reports/swim-reach.md}, and every tick of every round to
	 * {@code build/reports/swim-reach.csv}.
	 */
	private static void report(List<Round> results) throws IOException {
		var dir = Path.of("build", "reports");
		Files.createDirectories(dir);
		var md = new StringBuilder();
		md.append("# Story 7.17 M1b — what the W0 walker does in water\n\n");
		md.append("Pool: source water layers ").append(FEET_Y).append("..").append(WATER_TOP).append(" over the ")
				.append(FLOOR_Y).append(" floor; the surface line is y ").append(fmt(SURFACE_Y))
				.append(". Levels below are feet offsets over ").append(WATER_TOP)
				.append(". A row ends arrived, stuck, or watched out; each row runs ").append(REPEATS)
				.append(" rounds on gates that pin its start state.\n\n");
		var rows = group(results);
		md.append("| row/pace | outcome | ticks | press | max hold | swim-speed | rise-rate | float-low |"
				+ " float-high | peak-y | touch t | pinned-y | stand t | stand-y | air-min | max step |\n");
		md.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var m = runs.stream().map(SwimReachIT::metrics).toList();
			md.append("| ").append(entry.getKey()).append(" | ").append(outcomeWord(runs)).append(" | ")
					.append(fmt(metric(m, "ticks"))).append(" | ").append(fmt(metric(m, "presses"))).append(" | ")
					.append(fmt(metric(m, "hold-max"))).append(" | ").append(fmt(metric(m, "swim-speed"))).append(" | ")
					.append(fmt(metric(m, "rise-rate"))).append(" | ").append(fmt(metric(m, "float-low"))).append(" | ")
					.append(fmt(metric(m, "float-high"))).append(" | ").append(fmt(metric(m, "peak-y"))).append(" | ")
					.append(fmt(metric(m, "touch-tick"))).append(" | ").append(fmt(metric(m, "pinned-y"))).append(" | ")
					.append(fmt(metric(m, "stand-tick"))).append(" | ").append(fmt(metric(m, "stand-y"))).append(" | ")
					.append(fmt(metric(m, "air-min"))).append(" | ").append(fmt(metric(m, "max-step"))).append(" |\n");
		}
		md.append("\n## Constants changed since M1\n\n");
		md.append(
				"Removed, because the W0 walker (which holds jump in deep water) can never produce the state they measured:\n\n");
		md.append("- `SINK_PER_TICK` — no walker-controlled row sinks through standing water any more. "
				+ "(An un-walked idle body sinks 0.05 a tick to the floor, but that is idle physics, "
				+ "not walker behavior, and this class only states walker facts.)\n");
		md.append("- `CRAWL_SPEED` — the walked bot that used to crawl the pool floor at 0.010 a tick "
				+ "now rises out of it instead; the floor-crawl state is unreachable.\n");
		md.append("- `JUMP_HOP_IN_WATER` — the walker holds the jump key in deep water instead of "
				+ "tapping it, so the 1-tick hop it described no longer occurs; the hold is what "
				+ "`RISE_WALK_SPEED` measures.\n\n");
		md.append("Added or re-pinned from this run:\n\n");
		md.append("- `SURFACE_SPEED` 0.098 (new) and `RISE_WALK_SPEED` 0.131 (new) — the walked pace "
				+ "now has its own numbers; M1 pinned only sprinted behavior.\n");
		md.append("- `BANK_RISE` renamed `BANK_RISE_MAX`, 1.0 to 1.5 — from the floor, the +1.5 slab is "
				+ "stood on in every round; the name says measured ceiling, not mechanic.\n");
		md.append("- `FLOAT_LOW` 0.0 to 0.228 and `FLOAT_HIGH` 0.25 to 0.368 — the old pair was "
				+ "posed-versus-dry; both edges are now one dry-head band, each pace riding one edge.\n");
		md.append("- `SWIM_SPEED` 0.18 to 0.195, `RISE_PER_TICK` 0.12 to 0.134, `WADE_SPEED` 0.10 to "
				+ "0.108, `WADE_FAST_SPEED` 0.21 to 0.217 — same behavior, re-measured under the "
				+ "declared 20-tick sustained windows instead of hand-picked spans.\n");
		md.append("- `STEP_KICK` 0.3, `AIR_MAX` 300, `AIR_LOSS_PER_TICK` 1, `AIR_GAIN_PER_TICK` 4 — "
				+ "unchanged values, now asserted on every row every round rather than one row each.\n");
		md.append("\n## Jump episodes\n\n");
		md.append("| row/pace | round | gates | presses | held-ticks | max hold | holds >= 5 ticks | swim pose"
				+ " | air-min | outcome |\n");
		md.append("|---|---|---|---|---|---|---|---|---|---|\n");
		for (var r : results) {
			var mm = metrics(r);
			var longHolds = new StringBuilder();
			var s = r.samples();
			for (int i = 0; i < s.size(); i++) {
				if (i + 5 <= s.size() && s.get(i).jump() && (i == 0 || !s.get(i - 1).jump())) {
					int j = i;
					while (j < s.size() && s.get(j).jump()) {
						j++;
					}
					if (j - i >= 5) {
						longHolds.append("t").append(s.get(i).tick()).append("-").append(s.get(j - 1).tick())
								.append(" ");
					}
					i = j - 1;
				}
			}
			md.append("| ").append(r.key()).append(" | ").append(r.round()).append(" | ")
					.append(r.row().phaseSwept()
							? fmt(PHASE_GATES[r.round() - 1])
							: r.row().floatingSpawn() ? fmt(GATE_Y) : "standing")
					.append(" | ").append(fmt(mm.get("presses"))).append(" | ").append(fmt(mm.get("jump-ticks")))
					.append(" | ").append(fmt(mm.get("hold-max"))).append(" | ")
					.append(longHolds.toString().isBlank() ? "-" : longHolds.toString().trim()).append(" | ")
					.append(fmt(mm.get("swim-ticks"))).append(" | ").append(fmt(mm.get("air-min"))).append(" | ")
					.append(r.outcome()).append(" |\n");
		}
		md.append("\n## Traces\n\n");
		md.append(trace(rows, "FALL_IN", "the drop into the pool: the dip, the resurfacing and the stuck hold"));
		md.append(trace(rows, "BANK_1", "the bank that a posed body climbs, and the ones it does not"));
		md.append(trace(rows, "SURFACE", "the gated start and the surface tap rhythm"));
		Files.writeString(dir.resolve("swim-reach.md"), md.toString());
		var csv = new StringBuilder("row,pace,round,tick,x,y,z,onGround,inWater,swimming,air,health,forward,jump,"
				+ "sneak,sprint,status\n");
		for (var r : results) {
			for (var x : r.samples()) {
				csv.append(r.row()).append(',').append(r.pace()).append(',').append(r.round()).append(',')
						.append(x.tick()).append(String.format(Locale.ROOT, ",%.3f,%.3f,%.3f", x.x(), x.y(), x.z()))
						.append(',').append(x.onGround()).append(',').append(x.inWater()).append(',')
						.append(x.swimming()).append(',').append(x.air()).append(',').append(fmt(x.health()))
						.append(',').append(x.forward()).append(',').append(x.jump()).append(',').append(x.sneak())
						.append(',').append(x.sprint()).append(',').append(x.status()).append('\n');
			}
		}
		Files.writeString(dir.resolve("swim-reach.csv"), csv.toString());
		System.out.println("SWIM report: " + dir.resolve("swim-reach.md").toAbsolutePath());
	}

	/** A window of one round's ticks per pace, for the report's traces. */
	private static String trace(Map<String, List<Round>> rows, String row, String what) {
		var md = new StringBuilder();
		for (var entry : rows.entrySet()) {
			if (!entry.getKey().startsWith(row + "/")) {
				continue;
			}
			var r = entry.getValue().getFirst();
			md.append("**").append(entry.getKey()).append(" round 1** — ").append(what).append(":\n\n```\n");
			for (var x : r.samples()) {
				if (x.tick() <= 40 || x.tick() % 10 == 0) {
					md.append(String.format(Locale.ROOT, "t%-4d y=%.3f z=%.3f g=%-5s j=%-5s f=%-5s sp=%-5s air=%d %s%n",
							x.tick(), x.y(), x.z(), x.onGround(), x.jump(), x.forward(), x.sprint(), x.air(),
							x.status()));
				}
			}
			md.append("```\n\n");
		}
		return md.toString();
	}

	/**
	 * The one outcome word of a row's rounds, or the words joined if they differ.
	 */
	private static String outcomeWord(List<Round> runs) {
		return String.join("+", runs.stream().map(Round::outcome).distinct().toList());
	}

	// The structures, as BotMovementIT builds them: boxes relative to the
	// centre column, tracked on the structure for the clean-up. Water goes in
	// with no physics, exactly as the platform's stone does.

	/** Fills a box of one material, bounds inclusive, relative to the centre. */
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

	private static void block(Structure structure, int dx, int y, int dz, Material material) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setType(material, false);
		structure.placed.add(block);
	}

	/**
	 * Path points down the centre column, one per block of {@code dz}, at
	 * {@code y}.
	 */
	private static List<Location> line(Structure structure, int from, int to, int y) {
		var points = new ArrayList<Location>();
		for (int dz = from; dz <= to; dz++) {
			points.add(new Location(structure.world, structure.cx + 0.5, y, structure.cz + dz + 0.5, 0, 0));
		}
		return points;
	}

	/** A spawn floating at the surface in column dz 0. */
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
}
