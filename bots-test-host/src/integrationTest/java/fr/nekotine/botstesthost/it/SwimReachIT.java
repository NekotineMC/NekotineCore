package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.MoveEvents;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.physics.SwimReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Story 7.17 package M1c: what a body driven by the real {@link PathWalker}
 * does in water now that the walker both holds jump in deep water (package W0)
 * and dips-and-rises out of it onto a bank (package W0b), measured before any
 * search code learns to swim. The rows re-run the M1b structures with the
 * current walker, add the W0b exit's own per-round metrics and a row for the
 * real map's geometry ({@code POND_1}, the Vi6 Jardin pond: water one layer
 * deep under a +1.0 bank), and pin the {@code SwimReach} constants rewritten
 * from this trace alone; {@code build/swim-reach-m1b.md} keeps M1b's numbers
 * and {@code build/m1-swim-reach.md} M1's for contrast.
 *
 * <p>
 * <b>The stall budget.</b> Every row that walks into a bank - the
 * {@code RISE_*} rows, the {@code BANK_*} rows, {@code BREATH} and
 * {@code POND_1} - is built on {@link PathWalker#DEFAULT_STUCK_TICKS}, the
 * shipped budget, so the run proves the dip-and-rise completes on a production
 * walker and not on the 600-tick one M1b used to keep a never-arriving body
 * alive through its watch. That works because the armed exit suspends the
 * walker's own stall watchdog: the slowest walked climb spends 58 ticks at the
 * face and would otherwise be a forty-tick stall. The two rows that watch a
 * floating body <em>on purpose</em> ({@code SURFACE}, {@code FALL_IN}) keep the
 * long budget for the same reason: their result is where the body got to when
 * the watch ran out, and a production watchdog would end the measurement
 * instead. The lane row {@code WADE} walks on the shipped budget as well.
 *
 * <p>
 * <b>What the exit drives.</b> The dip-and-rise is a walked-pace manoeuvre.
 * Every {@code Pace.WALK} bank row arms the exit at the face, and every row
 * whose bank stands within {@link SwimReach#BANK_RISE_MAX} - the +1.0 banks,
 * the +1.5 slab from both starts, the tunnel and the pond - is stood on and
 * then ARRIVED by one held rise inside 12 to 58 ticks: the plain +1.0 bank
 * costs the dip to the point's gate, 54 to 58 arm-to-stand ticks ({@code RISE}
 * 57, {@code BANK_1} 54 to 58, {@code BREATH} 58), while the slab's point
 * stands a level higher and opens that gate as the body arrives, so its climb
 * runs 12 to 14 ticks with no dip phase at all, and the pond floor shortening
 * the dip a block still climbs in 28. These are the numbers since W2, whose
 * float arms the exit a little earlier than M1c's swim-only arm did (M1c read
 * 53 to 58, 13 to 15 and 26). A sprinted round from the pool floor reaches its
 * bank riding the rise its approach held instead: the full +1.0 wall
 * ({@code RISE}) passes through the arm state at the face without the exit
 * making one try before the body is over, and the slab breach, the tunnel and
 * the pond never arm at all, so M1b's sprint climbs from the floor stay
 * momentum, not exit.
 * </p>
 *
 * <p>
 * <b>Since Story 7.17's Package W2</b> the walker arms the exit on a float as
 * well as on a swim ({@code PathWalker.exitDrive}: {@code swimsUp || afloat}),
 * and {@link #exitMetrics} reads the arm the same way (Package W4a re-pinned
 * the rows that moved). The phase luck of M1c is gone: a sprinted surface float
 * arms at the face in every phase, and every round of the +1.0 and +1.5 float
 * rows arrives - the earliest phase still breaching on momentum with no try,
 * the other two rising (after a dip at +1.0) as a walked body does, the +1.0
 * ones in 60 and 62 arm-to-stand ticks. The unreachable {@code +2.0} bank still
 * defeats both paces, now the same way: the exit spends exactly three rises at
 * the face and ends STUCK at the end of the third, the sprinted body included,
 * where at M1c it never armed and the shipped stall budget ended its walk. And
 * the {@code FALL_IN} body, whose float now counts as landed on the drop point,
 * swims on across the pool and arrives.
 * </p>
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
 * {@code swim-reach.csv} inside the server folder ({@code swim-climbs} for the
 * {@link #CLIMBS} rows), and every row is bit-deterministic across its rounds.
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

	/**
	 * The {@code POND_1} row's water length: the Vi6 Jardin pond is a basin about
	 * eight blocks across, and its water is one layer deep, so the row's pond runs
	 * dz 0..7 with the bank wall standing in column 8.
	 */
	private static final int POND_LEN = 8;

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
	 * The stuck delay of the rows that watch a floating body on purpose
	 * ({@code SURFACE}, {@code FALL_IN}): long enough that no such row gives up
	 * mid-measurement, since their result is the state the body reached when the
	 * row's own watch budget ran out. Every other row - bank rows and the
	 * {@code WADE} lane - uses {@link PathWalker#DEFAULT_STUCK_TICKS} instead - see
	 * this class' note on the stall budget.
	 */
	private static final int STUCK_TICKS = 600;

	/**
	 * The height the walker's own water read settles at in these pools: a source
	 * layer's fluid stands eight ninths of the way up its cell (see
	 * {@code PathWalker.waterTop}), so the top water block of a pool whose surface
	 * cell is dry reads as {@code WATER_TOP + 8/9}, not as its own top face. The
	 * rows' water layers all crown at {@code WATER_TOP}, the pool's and the pond's
	 * alike.
	 */
	private static final double FLUID_TOP = WATER_TOP + 8.0 / 9.0;

	/**
	 * The feet level W0's depth test turns on at in a standing pose: {@code
	 * PathWalker.swimsUp} holds the jump key while the water above the feet stands
	 * past four tenths of the feet-to-eye distance, so with the eyes 1.62 over the
	 * feet the feet must sit at or under this level. It is also the level under
	 * which the W0b exit arms on a swim, because arming asks the same question;
	 * since Story 7.17's Package W2 a float ({@link #afloat}) arms it too, and
	 * {@link #exitMetrics} reads both. The rows read the test per sample with the
	 * sample's own eye height, since a swim or sneak pose carries the eyes lower
	 * and moves the level with it.
	 */
	private static final double SWIM_DEPTH_Y = FLUID_TOP - 0.4 * EYE;

	/**
	 * How far short of a bank's face the walker still counts the body as pressed
	 * against it: the body's half-width (0.3) plus
	 * {@code PathWalker.BANK_CONTACT}'s give (0.05). The exit cannot arm outside
	 * that, so it is where the arm window opens. A body stopped by a wall settles
	 * at the face less its own half-width - the M1b traces read {@code z} 11.700
	 * against the pool's wall at 12.0.
	 */
	private static final double FACE_CONTACT = 0.35;

	/**
	 * How many consecutive held ticks make one rise of the dip-and-rise, and the
	 * level the wall kick's step-up probe opens at - feet at or above bank top
	 * minus this, as {@link SwimReach#STEP_KICK} states it. The first kick of a
	 * round is measured against that gate, and a rise shorter than this is a tap,
	 * not a try.
	 */
	private static final int RISE_TICKS = 2;

	private static final double KICK_GATE = 0.6;

	/** One measured sample: the tick's pre-walker state and the keys as held. */
	private record Sample(int tick, double x, double y, double eye, double z, boolean onGround, boolean inWater,
			boolean swimming, int air, double health, boolean forward, boolean jump, boolean sneak, boolean sprint,
			WalkStatus status) {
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
			return statusWord() + "-" + zone(row, samples.getLast().y());
		}
	}

	private static String zone(Row row, double y) {
		if (y < row.floorFeetY() + 0.5) {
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
	 * block's bottom. {@code POND_1} is the real map's shape: the Vi6 Jardin pond,
	 * water one layer deep, with the same +1.0 bank the pool's {@code RISE} row
	 * climbs.
	 */
	private enum Row {
		SURFACE, RISE, RISE_HALF, RISE_2, BANK_1, BANK_HALF, BANK_2, POND_1, WADE, BREATH, FALL_IN;

		/** The bank this row walks into, or 0 for none: its top over 202.0. */
		double bankTop() {
			return switch (this) {
				case RISE, BANK_1, BREATH, POND_1 -> 1.0;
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

		/**
		 * Whether the row walks at a bank at all: its walker runs on the shipped
		 * {@link PathWalker#DEFAULT_STUCK_TICKS}, so the run proves the W0b exit
		 * completes on a production walker. The rows here are exactly the ones that may
		 * arm the dip-and-rise; the float watchers {@code SURFACE} and {@code FALL_IN}
		 * and the lane row {@code WADE} are not, and keep the long budget.
		 */
		boolean bankRow() {
			return bankTop() > 0.0;
		}

		/**
		 * The feet level this row's body starts standing at, for {@link #zone}: the
		 * pool floor for every row but the pond, whose water is one layer deep and
		 * whose floor therefore stands one block higher.
		 */
		double floorFeetY() {
			return this == POND_1 ? WATER_TOP : FEET_Y;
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

	/**
	 * The rows that test the shipped walker's way out of the water, on every run.
	 */
	private static final Set<Row> CLIMBS = EnumSet.of(Row.RISE, Row.RISE_HALF, Row.RISE_2, Row.BANK_1, Row.BANK_HALF,
			Row.BANK_2);

	@Test
	void theWalkerClimbsOutOfTheWater() throws Exception {
		assertGlobalBounds(measure(CLIMBS, "swim-climbs"));
	}

	@Test
	@EnabledIfSystemProperty(named = "nekotine.measurePhysics", matches = "true", disabledReason = "run with -Pnekotine.measurePhysics")
	void measureSwimReach() throws Exception {
		for (var round : measure(EnumSet.complementOf(EnumSet.copyOf(CLIMBS)), "swim-reach")) {
			var m = metrics(round);
			assertTrue(m.get("max-step") <= 0.3405, round.key() + ": a wet tick outgained the exit's breach");
			assertTrue(Double.isNaN(m.get("climbed-bank")) || m.get("climbed-bank") <= SwimReach.BANK_RISE_MAX + 0.001,
					round.key() + ": stood on a bank above the constant");
		}
	}

	/** Runs the rows, writes their report and checks each row's own numbers. */
	private static List<Round> measure(Set<Row> measured, String reportName) throws Exception {
		var results = new ArrayList<Round>();
		try {
			for (var row : measured) {
				for (var pace : new Pace[]{Pace.WALK, Pace.FASTEST}) {
					for (int round = 1; round <= REPEATS; round++) {
						results.add(run(row, pace, round));
					}
				}
			}
		} finally {
			report(results, reportName);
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
		return results;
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
	 * What a dip-and-rise climb is made of, asserted on every walked round that
	 * stands on a bank: it armed at the face, stood on the bank's own top, inside
	 * the exit's budget of ticks and with a try to spare, off a first kick taken
	 * under the wall kick's probe gate and no deeper than the dip's own floor, and
	 * still breathing full. See {@link #exitMetrics} for the window these read
	 * from. A sprinted round that stands is not this manoeuvre: see each row's own
	 * branch.
	 */
	private static void assertClimbed(String key, List<Map<String, Double>> m, double bankTop) {
		for (var mm : m) {
			assertTrue(mm.get("armed") > 0.0, key + " round: the body never armed the exit at the bank's face");
			assertTrue(!Double.isNaN(mm.get("stand-tick")), key + " round: the bank was never stood on");
			assertClose(bankTop, mm.get("stand-y"), 0.001, () -> key + " round: stood elsewhere than the bank's top");
			assertTrue(mm.get("exit-ticks") <= SwimReach.EXIT_STAND_TICKS,
					key + " round: the climb outlasted the exit's arm-to-stand budget");
			assertTrue(mm.get("rises") <= SwimReach.EXIT_TRIES - 1,
					key + " round: the climb needed the exit's whole budget of tries");
			assertTrue(mm.get("rises") >= 1.0, key + " round: a bank stood on without a rise");
			assertTrue(mm.get("kick-margin") < 0.0, key + " round: the first rise started over the wall kick's gate");
			// The rise starts where the point's dip gate opens - the bank point's
			// level minus EXIT_DIP, or the floor under it - and the tick that
			// crosses the gate is measured just under it, so no first kick can
			// come from below the gate line plus one sink tick. Measured: -0.591
			// at the +1.0 points (gate -0.6), +0.25 at the slab points (gate +0.4,
			// which the arrival feet are already under - no dip phase at all).
			assertTrue(mm.get("kick-y") >= Math.ceil(bankTop) - SwimReach.EXIT_DIP - 0.2,
					key + " round: the first rise started deeper than any dip reaches");
			assertEquals(SwimReach.AIR_MAX, mm.get("exit-air"), 0.0,
					key + " round: the climb did not breathe through its own window");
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
			// The wet step kick is 0.3 of itself; W0b adds the breach tick, where the
			// held rise leaves the water with 0.04 more to the pace's rise than the
			// search-side probe of a step-up admits (measured on every banked row).
			assertTrue(mm.get("max-step") <= SwimReach.STEP_KICK + 0.05,
					key + ": a wet ungrounded tick rose more than the exit's breach");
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
					assertTrue(metric(m, "hold-max") <= 2.0, key + ": the surface walker held jump, not tapped");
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
				if (bankTop <= SwimReach.BANK_RISE_MAX && pace == Pace.WALK) {
					// W0b's headline since M1b: the walked rise climbs, and M1c can say how:
					// the exit arms at the face, dips to its target - or finds the gate
					// already open at a slab's higher point - and one held rise stands
					// the body on the bank, after which the walk finishes ARRIVED.
					assertClimbed(key, m, bankTop);
					assertEquals(bankTop, metric(m, "stand-y"), 0.001,
							key + ": the walked rise did not stand on the bank");
					assertEquals("arrived-bank", outcomeWord(runs),
							key + ": the climbed walk changed: " + outcomeWord(runs));
				} else if (bankTop <= SwimReach.BANK_RISE_MAX) {
					// Sprinted, the bank is not climbed by the exit's manoeuvre: the body rides
					// its held approach rise into the wall and goes over the edge. Against the
					// full +1.0 block it passes through the arm state at the face - the exit
					// armed but idle, no dip, no rise of its own; against the slab the point
					// stands a full level over the water, and the faster breach reaches the
					// face with its feet already above the arm level, so no window opens at
					// all. Either way every round stands, none with a try: M1b's sprint climb
					// is momentum, and the W0b dip-and-rise is a walked-pace story.
					boolean fullBlock = bankTop == Math.floor(bankTop);
					for (var mm : m) {
						assertTrue(!Double.isNaN(mm.get("stand-tick")), key + ": the sprinted rise never stood");
						assertEquals(bankTop, mm.get("stand-y"), 0.001, key + ": the sprinted rise stood elsewhere");
						if (fullBlock) {
							assertTrue(mm.get("armed") > 0.0,
									key + ": the sprinted rise never reached the state the exit arms in");
							assertEquals(0.0, mm.get("rises"), 0.0,
									key + ": a sprinted round climbed with a dip-and-rise");
						} else {
							assertEquals(0.0, mm.get("armed"), 0.0, key + ": the sprinted slab breach armed the exit");
						}
						assertTrue(mm.get("pinned-y") > SwimReach.BANK_RISE_MAX,
								key + ": the breach did not ride the wall over the climbable ceiling");
					}
					assertEquals("arrived-bank", outcomeWord(runs),
							key + ": the sprinted climb changed: " + outcomeWord(runs));
				} else if (pace == Pace.WALK) {
					// The +2.0 bank is the one W0b tries and fails: the exit arms, spends its
					// whole budget of tries against the face, and ends the walk STUCK there.
					for (var mm : m) {
						assertTrue(mm.get("armed") > 0.0, key + ": the walk never armed at the +2.0 face");
						assertTrue(Double.isNaN(mm.get("stand-tick")), key + ": a +2.0 bank was climbed");
						assertTrue(mm.get("rises") >= SwimReach.EXIT_TRIES,
								key + ": the exit gave up before spending its tries");
						// Measured, not assumed: the failed rise falls back through the
						// dip gate while the stall ticks still hold the key, so what
						// separates two tries is the single release tick under the
						// fall - too short for this window's dip rule.
						assertEquals(0.0, mm.get("dips"), 0.0,
								key + ": a failed rise dipped again instead of re-pressing");
						assertTrue(mm.get("peak-y") < bankTop, key + ": a +2.0 rise reached the bank top");
						// The whole failure costs less than a fifth of a breath: the
						// exit's dips never take the head under for long at this bank
						// (W4a: measured exit-air 300 at RISE_2/WALK, 293 at M1c; 293 to
						// 300 at BANK_2/WALK, 300 at M1c).
						assertTrue(mm.get("exit-air") > SwimReach.AIR_MAX - 60.0,
								key + ": the failed climb spent the walk's breath margin");
					}
					// Whether the third try ends in the float band or under it is the bob's phase.
					assertTrue(Set.of("stuck-float", "stuck-mid").contains(outcomeWord(runs)),
							key + ": the walked +2.0 failure changed: " + outcomeWord(runs));
				} else {
					// Sprinted at the +2.0 face the body arrives riding its surface bob, with its
					// feet over the level W0's swim test needs, but afloat: since Story 7.17's
					// Package W2 the float arms the exit too, so the sprinted body spends the
					// exit's tries against the face as the walked one does and ends STUCK on
					// them. W4a re-pin: at M1c the exit never armed here (armed 0) and the
					// shipped stall budget ended the walk riding the wall (stuck-bank); now it
					// arms (t78), dips once, makes three rises and ends stuck-mid.
					for (var mm : m) {
						assertTrue(mm.get("armed") > 0.0, key + ": the sprinted rise never armed at the +2.0 face");
						assertTrue(Double.isNaN(mm.get("stand-tick")), key + ": a +2.0 bank was sprinted");
						assertTrue(mm.get("rises") >= SwimReach.EXIT_TRIES,
								key + ": the exit gave up before spending its tries");
						assertTrue(mm.get("pinned-y") > SwimReach.BANK_RISE_MAX,
								key + ": the sprinted rise did not ride the wall over the climbable ceiling");
						assertTrue(mm.get("pinned-y") < bankTop, key + ": the sprinted rise reached the +2.0 top");
						assertTrue(mm.get("peak-y") < bankTop, key + ": a +2.0 rise reached the bank top");
						assertTrue(mm.get("air-min") > 250.0, key + ": the wall ride nearly went under");
						assertTrue(mm.get("exit-air") > SwimReach.AIR_MAX - 60.0,
								key + ": the failed climb spent the walk's breath margin");
					}
					assertEquals("stuck-mid", outcomeWord(runs), key
							+ ": the sprinted +2.0 walk did not end stuck on the exit's tries: " + outcomeWord(runs));
				}
			}
			case BANK_1, BANK_HALF, BANK_2 -> {
				for (int i = 0; i < m.size(); i++) {
					var mm = m.get(i);
					var run = runs.get(i);
					var round = key + " round " + (i + 1);
					assertTrue(mm.get("touch-tick") > 0.0, round + ": the float never reached the bank wall");
					var stood = !Double.isNaN(mm.get("stand-tick"));
					// Story 7.17's Package W2 arms the exit on a float as well as on a swim
					// (PathWalker.exitDrive: swimsUp || afloat), so every round of every phase
					// now arms at the face, at both paces (W4a re-pin: the sprinted rounds read
					// armed 0 at M1c).
					assertTrue(mm.get("armed") > 0.0, round + ": the float never armed the exit at the bank's face");
					if (stood && (pace == Pace.WALK || mm.get("rises") >= 1.0)) {
						// The exit armed, dipped to its gate (or found it open, at the slab's
						// higher point), and one rise stood the body on the bank. The walk then
						// finishes. W4a re-pin: the sprinted BANK_1 and BANK_HALF rounds 2 and 3
						// were STUCK riding the wall unarmed at M1c (outcome stuck-float); W2's
						// afloat arm climbs them now.
						// Measured (W4a): the sprinted BANK_1 rounds 2 and 3 took 62 and 60
						// arm-to-stand ticks, the slowest climbs measured, which set
						// SwimReach.EXIT_STAND_TICKS at 64 (W4c). Their kick, gate, dip and low match
						// the walked rounds'; the extra ticks come before the dip, after an earlier
						// arm (t67, against the walked t119). Hypothesis only: the sprinted body
						// reaches the face sooner and floats there longer before the dip starts.
						assertClimbed(round, List.of(mm), bankTop);
						assertEquals("arrived", run.statusWord(),
								round + ": a climbed bank walk did not end ARRIVED: " + run.statusWord());
					} else if (stood) {
						// A sprinted stand at the earliest phase is the same wall-ride breach the
						// RISE rows show: speed takes the body over the edge, the exit does not.
						// It passes through the arm state at the face without the exit making a
						// try (W4a re-pin: armed 0 at M1c, armed with 0 rises since W2). Walked
						// rounds never come here: every walked stand is the exit's climb above.
						assertEquals(Pace.FASTEST, pace, round + ": a walked stand skipped the exit's climb");
						assertEquals(bankTop, mm.get("stand-y"), 0.001, round + ": stood elsewhere");
						assertEquals(0.0, mm.get("rises"), 0.0, round + ": a breached float climb made an exit try");
						assertEquals("arrived", run.statusWord(),
								round + ": a breached bank walk did not end ARRIVED: " + run.statusWord());
					} else if (bankTop > SwimReach.BANK_RISE_MAX) {
						// The +2.0 bank from a float: the exit arms and spends its whole budget
						// of tries against the face, as the RISE_2 walk does, and STUCKs there.
						// W4a re-pin: at FASTEST these rounds rode the wall unarmed at M1c and the
						// stall budget ended them (stuck-bank / stuck-float); since W2 they arm
						// and end on the exit's tries like the walked ones (stuck-mid).
						// A sprinted float may bob at the face until the walker's time for one bank
						// is nearly over (Story 8.4): one try is all it has then.
						assertTrue(mm.get("rises") >= (pace == Pace.WALK ? SwimReach.EXIT_TRIES : 1),
								round + ": the exit gave up early");
						assertTrue(mm.get("peak-y") < bankTop, round + ": a +2.0 rise reached the bank top");
						assertTrue(mm.get("exit-air") > SwimReach.AIR_MAX - 60.0,
								round + ": the failed climb spent the walk's breath margin");
						assertEquals("stuck", run.statusWord(),
								round + ": the +2.0 exit did not end STUCK: " + run.statusWord());
					} else {
						// M1c's unarmed wall-ride rounds (the sprinted BANK_1 and BANK_HALF phases
						// 2 and 3) no longer exist since W2: every float arms at the face.
						org.junit.jupiter.api.Assertions.fail(round + ": a float round under the climbable ceiling "
								+ "neither stood nor failed on the exit's tries: " + run.outcome());
					}
				}
				if (bankTop <= SwimReach.BANK_RISE_MAX) {
					assertEquals(0.0, metric(m, "swim-ticks"), 0.0, key + ": the swim pose engaged at the surface");
				} else {
					// W4a re-pin: 0 at M1c. The +2.0 tries take the eyes under with sprint held
					// on the rise, so the swim pose engages for a few ticks: measured 7 and 8
					// at WALK phases 1 and 2 (0 at phase 3), 8 in every FASTEST round, since W2.
					for (var mm : m) {
						if (pace == Pace.WALK) {
							assertTrue(mm.get("swim-ticks") <= 8.0, key + ": the +2.0 tries swam longer than measured");
						} else {
							assertTrue(mm.get("swim-ticks") <= 8.0, key + ": the sprinted +2.0 swim pose moved");
						}
					}
				}
				// W4a re-pins (old -> new, W2's afloat arm): WALK +2.0 stuck-float ->
				// stuck-mid+stuck-float (phases 1 and 2 now end their third try under the
				// float band); FASTEST +1.0/+1.5 arrived-bank+stuck-float -> arrived-bank
				// (every phase climbs); FASTEST +2.0 stuck-bank+stuck-float -> stuck-mid.
				// Where a stuck body ends at the +2.0 bank is the bob's phase (Story 8.4).
				if (bankTop <= SwimReach.BANK_RISE_MAX) {
					assertEquals("arrived-bank", outcomeWord(runs),
							key + ": the bank-float outcome changed: " + outcomeWord(runs));
				}
			}
			case POND_1 -> {
				if (pace == Pace.WALK) {
					// The Vi6 Jardin pond: one water layer over the pond floor, which covers a
					// standing body's feet to 0.889 - past the 0.648 the walker's depth test
					// needs - so the exit arms at the bank's face even in this shallowest of
					// geometries, and the dip-and-rise stands the walk on the bank. Its dip has
					// no room: the pond floor sits above the dip target and stops it a full
					// 0.6 short, so the first kick leaves from the pond's own floor.
					assertClimbed(key, m, bankTop);
					assertTrue(metric(m, "kick-margin") >= -0.5,
							key + ": the pond's first kick did not start where its floor stopped the dip");
					assertTrue(metric(m, "dip-y") >= -0.05, key + ": the pond dip sank under its own floor");
				} else {
					// Sprinted, the pond's shallow hop never lets the body hang deep at the
					// face: the exit never arms and each round bounds over the bank on its own
					// momentum. The pond is crossed either pace; only the walk is an exit climb.
					for (var mm : m) {
						assertTrue(!Double.isNaN(mm.get("stand-tick")), key + ": the sprinted pond never stood");
						assertEquals(bankTop, mm.get("stand-y"), 0.001, key + ": the sprinted pond stood elsewhere");
						assertEquals(0.0, mm.get("armed"), 0.0, key + ": the sprinted pond armed the exit");
					}
				}
				assertEquals("arrived-bank", outcomeWord(runs), key + ": the pond crossing changed");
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
				// Both paces come out of the tunnel onto its +1.0 bank, and the climbed bank
				// is the end of the walk, not a wall ride; what the row measures is the
				// breath the sealed stretch costs before the climb. The walked pace climbs
				// with the exit's dip-and-rise; the sprinted pace, like the other fast rows,
				// arrives riding its rise and goes over without one.
				if (pace == Pace.WALK) {
					assertClimbed(key, m, 1.0);
				} else {
					for (var mm : m) {
						assertTrue(!Double.isNaN(mm.get("stand-tick")), key + ": the sprinted tunnel never stood");
						assertEquals(1.0, mm.get("stand-y"), 0.001, key + ": the sprinted tunnel stood elsewhere");
						assertEquals(0.0, mm.get("armed"), 0.0, key + ": the sprinted tunnel armed the exit");
					}
				}
				assertTrue(metric(m, "air-min") > 0.0, key + ": the tunnel came out of the water drowning");
				assertEquals("arrived-bank", outcomeWord(runs),
						key + ": the tunnel bank outcome changed: " + outcomeWord(runs));
			}
			case FALL_IN -> {
				// The body dips, the held jump brings it back up, and since Story
				// 7.17's Package W2 the float counts as landed on the drop point
				// (PathWalker.afloat in reached and arrived), so the walk swims on
				// across the pool at the pace's surface speed and ARRIVES floating
				// at its last point - see the report's trace. W4a re-pins: the
				// outcome was watched-float at M1c (the body never landed, so the
				// drop point was never taken and the row watched out at the water's
				// edge), and post-speed was under 0.01; it now measures
				// SURFACE_SPEED walked and SWIM_SPEED sprinted.
				assertEquals("arrived-float", outcomeWord(runs),
						key + ": the fall-in walk changed: " + outcomeWord(runs));
				assertEquals(1.0, metric(m, "resurfaced"), 0.0, key + ": the body never came back up after its dip");
				assertMetric(pace == Pace.WALK ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED, m, "post-speed", 0.001,
						key);
				assertTrue(metric(m, "dip-low") > -1.5, key + ": the dip reached the pool floor");
				assertEquals(300.0, metric(m, "air-min"), 0.0, key + ": the dip put the head under");
				assertTrue(Double.isNaN(metric(m, "stand-tick")), key + ": the fallen bot stood in the pool");
			}
		}
		if (runs.getFirst().row().bankRow()) {
			// Bank rows walk on PathWalker's shipped stall budget, so each one must end on
			// the walker's own decision - arrived or stuck - and never on the row's watch.
			// That is what makes the climb numbers above facts about a production walk.
			for (var r : runs) {
				assertTrue(!"watched".equals(r.statusWord()),
						key + " round " + r.round() + ": the walk ran out its own watch, not the walker's patience");
			}
		}
	}

	/**
	 * Bounds that read over every climbing round at once: the bank rise is a
	 * maximum a round must ride, and the wet step is a maximum the exit's own
	 * breach outgains the search probe by (the per-row pass already asserts the
	 * ceiling side).
	 */
	private static void assertGlobalBounds(List<Round> results) {
		var m = results.stream().map(SwimReachIT::metrics).toList();
		var kick = m.stream().mapToDouble(x -> x.get("max-step")).max().orElse(0.0);
		// The search-side step probe is 0.3; the fastest single wet tick measured is
		// the W0b breach - a held rise leaving the water at the bank face - which
		// outgains that probe by 0.04. The breach, not the probe, rides the top of
		// the fastest wet climb, and nothing beats it.
		assertTrue(kick > SwimReach.STEP_KICK, "the exit breach did not outgain the step probe");
		assertEquals(0.34, kick, 0.0005, "no wet tick rode the exit's breach");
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
		PathWalkerIT.Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				setup.build().accept(structure);
				return null;
			});
			var path = new SwimPath(setup.points(), true);
			// In the task that spawns the body: one that stands under water loses air on
			// every tick before the listener counts them.
			walk = PaperServer.onMain(() -> {
				var spawned = botRoster.spawn(NAME, setup.spawn());
				Bukkit.getPluginManager().registerEvents(events, PaperServer.plugin());
				// A bank row walks on the shipped stall budget: the run then proves the
				// dip-and-rise completes on a production walker, not only on the long
				// watch M1b needed to see a never-arriving body float. Only the two rows
				// that watch a floating body on purpose - and thus report where the body
				// got to when the watch ran out - keep the 600-tick budget a production
				// watchdog would never give them.
				var budget = row == Row.SURFACE || row == Row.FALL_IN ? STUCK_TICKS : PathWalker.DEFAULT_STUCK_TICKS;
				var w = new PathWalkerIT.Walk(spawned, new PathWalker(spawned.body(), budget));
				var started = new boolean[1];
				w.before = x -> {
					var p = spawned.player();
					var eye = p.getEyeLocation();
					live.add(new Live(p.isInWater(), p.isSwimming(), p.getRemainingAir(), p.getHealth(), eye.getY()));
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
					samples.add(new Sample(i - from + 1, l.getX(), l.getY(), state.eye(), l.getZ(), w.grounded.get(i),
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
			var driven = walk;
			PaperServer.onMain(() -> {
				HandlerList.unregisterAll(events);
				if (driven != null) {
					botRoster.remove(driven.bot);
				}
				return null;
			});
			clear(structure);
			if (walk != null) {
				BotDriver.stop(List.of(walk));
			}
		}
	}

	private static int from(PathWalkerIT.Walk w) {
		return firstIndex(w.statuses, x -> x != WalkStatus.IDLE);
	}

	/**
	 * The water columns the {@code Walk} listener does not carry, one per tick.
	 * {@code eye} is the tick's eye height in world y, which the walker's own depth
	 * test reads and which the pose changes: a standing body carries its eyes 1.62
	 * above its feet, a swimming or sneaking one lower, so the level the W0b exit
	 * arms at moves with the pose and has to be sampled, not assumed.
	 */
	private record Live(boolean inWater, boolean swimming, int air, double health, double eye) {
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
		// then the bank top. The bank points stand at the level the walker READS for
		// a body on the bank's top - a full block's face is its own level, and a
		// slab's top, half a block over the cell it fills, reads as the cell above
		// (PathWalker.level's partial-floor rule, which is the convention a search-
		// built track follows through Clearance.read). M1c first put the slab points
		// at the block's own level (203) and reported the stuck-after-stand as a
		// walker finding; the review showed it was this line's artifact.
		var surfaceLine = line(structure, 1, POOL_LEN - 1, WATER_TOP);
		var bankLine = line(structure, POOL_LEN, POOL_LEN + BANK_LEN - 1, (int) Math.ceil(WATER_TOP + row.bankTop()));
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
				return new Setup(build, surface(structure), points, 300, POOL_LEN, gate);
			}
			case POND_1 -> {
				// The Vi6 Jardin pond: water one layer deep over its floor for 8 columns,
				// its bank standing one over the water block's bottom - the map's own
				// shape, where grass at feet level 9 borders water and seagrass at 8 over
				// stone at 7. The pond floor is a block higher than the pool's, so a body
				// standing on it is at WATER_TOP: 0.889 of water over its feet, head dry,
				// which is past W0's depth test, so it swims up.
				Consumer<Structure> pond = s -> {
					box(s, -1, WATER_TOP - 1, -2, 1, WATER_TOP - 1, POND_LEN + BANK_LEN - 1, Material.STONE);
					box(s, -1, WATER_TOP, 0, 1, WATER_TOP, POND_LEN - 1, Material.WATER);
					box(s, -1, WATER_TOP, POND_LEN, 1, WATER_TOP, POND_LEN + BANK_LEN - 1, Material.STONE);
				};
				var points = new ArrayList<>(line(structure, 1, POND_LEN - 1, WATER_TOP));
				points.addAll(line(structure, POND_LEN, POND_LEN + BANK_LEN - 1, WATER_TOP + 1));
				return new Setup(pond, feet(structure, 1, WATER_TOP), points, 260, POND_LEN, gate);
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
		// The W0b dip-and-rise itself, once the body stands at the bank's face: what
		// the exit spent getting there and what it cost the body in water.
		exitMetrics(r, m, stand);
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
	 * One rise of the dip-and-rise: the samples it runs over ({@code from}
	 * inclusive, {@code to} exclusive) and the best single-tick feet gain inside
	 * it.
	 */
	private record Rise(int from, int to, double gain) {
	}

	/**
	 * The per-round numbers of the W0b dip-and-rise, written into {@code m}. The
	 * window opens on the first tick the body stands against the bank's face
	 * ({@link #FACE_CONTACT}) either deep enough for the walker's own water test to
	 * hold ({@link #swimsUp}) or floating ({@link #afloat}, Story 7.17's Package
	 * W2): that is the state {@code PathWalker.exitDrive} arms the exit in, and a
	 * round that never reaches it is a round the exit never armed. The walker keeps
	 * its exit flags to itself, so this is a reading back of that state from the
	 * trace, not a number the walker reports. Inside the window the walker is the
	 * only writer of the jump key, and it holds that key on a rise and releases it
	 * on the dip before it (see {@code PathWalker.exitDrive}), so the manoeuvre's
	 * own rhythm is readable from the keys:
	 *
	 * <ul>
	 * <li>{@code arm-tick}, {@code stand-tick} and {@code exit-ticks}: what one
	 * bank's climb costs, and {@code armed-ticks} for a round that never
	 * stood;</li>
	 * <li>{@code rises} - runs of at least {@link #RISE_TICKS} held ticks - and
	 * {@code dips}, the releases the exit drove before one of its rises: the
	 * window's opening sink and every one between two tries. A release after the
	 * last rise is the exit handing the tick back, not a dip;</li>
	 * <li>{@code kick-y}, the feet the first rise left, and {@code kick-margin},
	 * that level under the wall kick's gate of {@link #KICK_GATE}, which is what
	 * {@link SwimReach#EXIT_DIP} is meant to be deep enough to open;</li>
	 * <li>{@code dip-y} and {@code dip-deep}: the lowest feet before that first
	 * kick and how far under the bank's top they got, the depth the dip actually
	 * reached when its own target or a floor stopped it;</li>
	 * <li>{@code exit-low} and {@code exit-eye}: the window's lowest feet and
	 * lowest eyes as offsets over the water's surface line (negative is under it),
	 * with {@code exit-under}, the window's ticks with the eyes under that line,
	 * and {@code
	 * exit-air}, its lowest air;</li>
	 * <li>{@code rise-stall} and {@code rise-gain}: the longest rise that did
	 * <em>not</em> end in the stand, in ticks, and the best per-tick gain any
	 * failed rise managed - the two numbers {@code PathWalker}'s private {@code
	 * EXIT_RISE_STALL} and {@code EXIT_RISE_GAIN} are judged against.</li>
	 * </ul>
	 */
	private static void exitMetrics(Round r, Map<String, Double> m, int stand) {
		var s = r.samples();
		var face = r.wallZ() - FACE_CONTACT;
		int arm = -1;
		for (int i = 1; i < s.size() && arm < 0; i++) {
			if (s.get(i).z() >= face && (swimsUp(s.get(i)) || afloat(s.get(i)))) {
				arm = i;
			}
		}
		for (var name : new String[]{"arm-tick", "exit-ticks", "armed-ticks", "rises", "dips", "kick-y", "kick-margin",
				"dip-y", "dip-deep", "exit-low", "exit-eye", "exit-under", "exit-air", "rise-stall", "rise-gain"}) {
			m.put(name, Double.NaN);
		}
		m.put("armed", arm < 0 ? 0.0 : 1.0);
		if (arm < 0) {
			return;
		}
		var end = stand < 0 ? s.size() - 1 : stand;
		m.put("arm-tick", (double) s.get(arm).tick());
		m.put("armed-ticks", (double) s.get(end).tick() - s.get(arm).tick());
		if (stand >= 0) {
			m.put("exit-ticks", (double) s.get(stand).tick() - s.get(arm).tick());
		}
		var rises = new ArrayList<Rise>();
		int from = -1;
		double best = 0.0;
		for (int i = arm; i <= end; i++) {
			if (s.get(i).jump()) {
				if (from < 0) {
					from = i;
					best = 0.0;
				} else if (i > from) {
					best = Math.max(best, s.get(i).y() - s.get(i - 1).y());
				}
			} else if (from >= 0) {
				if (i - from >= RISE_TICKS) {
					rises.add(new Rise(from, i, best));
				}
				from = -1;
			}
		}
		if (from >= 0 && end + 1 - from >= RISE_TICKS) {
			rises.add(new Rise(from, end + 1, best));
		}
		m.put("rises", (double) rises.size());
		int dips = 0;
		int prev = arm;
		for (var rise : rises) {
			double low = s.get(prev).y();
			for (int i = prev; i < rise.from(); i++) {
				low = Math.min(low, s.get(i).y());
			}
			if (rise.from() - prev >= 2 && s.get(prev).y() - low >= 0.15) {
				dips++;
			}
			prev = rise.to();
		}
		m.put("dips", (double) dips);
		double stall = Double.NaN;
		double gain = Double.NaN;
		for (int i = 0; i < rises.size(); i++) {
			var rise = rises.get(i);
			if (stand >= 0 && i == rises.size() - 1) {
				// The last rise of a round that stood is the climb itself, not a failure.
				continue;
			}
			stall = Double.isNaN(stall) ? rise.to() - rise.from() : Math.max(stall, rise.to() - rise.from());
			gain = Double.isNaN(gain) ? rise.gain() : Math.max(gain, rise.gain());
		}
		m.put("rise-stall", stall);
		m.put("rise-gain", gain);
		if (!rises.isEmpty()) {
			var first = rises.getFirst();
			var kick = offset(s.get(first.from()).y());
			m.put("kick-y", kick);
			m.put("kick-margin", kick - (r.row().bankTop() - KICK_GATE));
			double dip = Double.NaN;
			for (int i = arm; i < first.from(); i++) {
				dip = Double.isNaN(dip) ? s.get(i).y() : Math.min(dip, s.get(i).y());
			}
			m.put("dip-y", offset(dip));
			m.put("dip-deep", Double.isNaN(dip) ? Double.NaN : r.row().bankTop() - offset(dip));
		}
		double low = s.get(arm).y();
		double eyeLow = s.get(arm).eye();
		double air = s.get(arm).air();
		int under = 0;
		for (int i = arm; i <= end; i++) {
			var x = s.get(i);
			low = Math.min(low, x.y());
			eyeLow = Math.min(eyeLow, x.eye());
			air = Math.min(air, (double) x.air());
			if (x.eye() < SURFACE_Y) {
				under++;
			}
		}
		m.put("exit-low", offset(low) - 1.0);
		m.put("exit-eye", eyeLow - SURFACE_Y);
		m.put("exit-under", (double) under);
		m.put("exit-air", air);
	}

	/**
	 * Whether the walker's water test holds on this sample: the water above the
	 * feet standing past four tenths of the feet-to-eye distance, exactly as {@code
	 * PathWalker.swimsUp} reads it, with the row's known water top
	 * ({@link #FLUID_TOP}) and the sample's measured eye. Nothing else lets the W0b
	 * exit arm, which is why the window above opens on it.
	 */
	private static boolean swimsUp(Sample x) {
		return FLUID_TOP - x.y() > 0.4 * (x.eye() - x.y());
	}

	/**
	 * The float depth of {@code PathWalker.afloat}: the water's top this far or
	 * more above the feet. A copy, because {@code PathWalker.AFLOAT_DEPTH} is
	 * private; keep it in step with that constant (Story 7.17's Package W2).
	 */
	private static final double AFLOAT_DEPTH = 0.45;

	/**
	 * Whether the walker's float test holds on this sample, as {@code
	 * PathWalker.afloat} reads it (Story 7.17's Package W2): off the ground, the
	 * feet cell wet, and the water's top ({@link #FLUID_TOP}) {@link #AFLOAT_DEPTH}
	 * or more above the feet. The wet cell needs no read of its own here: at the
	 * bank's face of every row the depth test puts the feet in the top water block
	 * or lower, and every such cell in front of a bank is water. Since W2
	 * {@code PathWalker.exitDrive} arms on {@code swimsUp || afloat}, and so does
	 * {@link #exitMetrics}' window.
	 */
	private static boolean afloat(Sample x) {
		return !x.onGround() && FLUID_TOP - x.y() >= AFLOAT_DEPTH;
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
	 * {@code build/reports/<name>.md}, and every tick of every round to
	 * {@code build/reports/<name>.csv}.
	 */
	private static void report(List<Round> results, String name) throws IOException {
		var dir = Path.of("build", "reports");
		Files.createDirectories(dir);
		var md = new StringBuilder();
		md.append("# Story 7.17 M1c — what the W0b walker does in water\n\n");
		md.append("This report holds the rows ")
				.append(String.join(", ", results.stream().map(r -> r.row().name()).distinct().toList()))
				.append(" only. The notes below speak of every row: the others are in the other report of "
						+ "`SwimReachIT` (`swim-climbs.md` or `swim-reach.md`).\n\n");
		md.append("Pool: source water layers ").append(FEET_Y).append("..").append(WATER_TOP).append(" over the ")
				.append(FLOOR_Y).append(" floor; the surface line is y ").append(fmt(SURFACE_Y))
				.append(". Levels below are feet offsets over ").append(WATER_TOP)
				.append(". A row ends arrived, stuck, or watched out; each row runs ").append(REPEATS)
				.append(" rounds on gates that pin its start state. The bank rows walk on ")
				.append(PathWalker.DEFAULT_STUCK_TICKS).append(" ticks of stall (").append(STUCK_TICKS)
				.append(" for the two float watches only), and ")
				.append("POND_1 is the Vi6 Jardin pond: water one layer deep over its floor for ").append(POND_LEN)
				.append(" columns under a +1.0 bank. Bank points stand where the track convention puts ")
				.append("them for a search-built course: at the level the walker reads for a body on the ")
				.append("bank's top, so the +1.5 slab row's points sit at ").append((int) Math.ceil(WATER_TOP + 1.5))
				.append(" rather than ").append((int) Math.floor(WATER_TOP + 1.5))
				.append(" - the correction the review of this package asked for, and the reason the slab "
						+ "rows arrive here and stuck in the first M1c run.\n\n");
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
		md.append("\n## The bank exit, round by round\n\n");
		md.append("`armed` is whether the body ever sat at the bank's face with its feet deep enough for the "
				+ "walker's own water test to hold, or floating there (off the ground with the water's top "
				+ AFLOAT_DEPTH + " or more over its feet, Package W2's afloat) - the state the dip-and-rise arms in, "
				+ "read back from the trace because the walker keeps its exit flags to itself (the standing-pose "
				+ "level is " + fmt(SWIM_DEPTH_Y)
				+ ", and the rows score the test per tick with the tick's own eye). Inside that window the exit is "
				+ "the only writer of the jump key and it holds the key on a rise, so `rises` are its tries; a "
				+ "`dip` is an unheld gap of at least 2 ticks that sinks the feet by 0.15 or more before a rise - "
				+ "the failed +2.0 tries show 0 because their fall happens inside the rise's still-held stall "
				+ "ticks, leaving a single release tick before the re-press, shorter than the gap this rule "
				+ "counts. The rise's own start line is the bank point's level minus `EXIT_DIP` " + "("
				+ fmt(WATER_TOP + 1 - SwimReach.EXIT_DIP) + " at the +1.0 points, "
				+ fmt(WATER_TOP + 2 - SwimReach.EXIT_DIP) + " at the slab's 204), which is why the slab "
				+ "walks show a rise with no dip: their arrival feet are already under it. `kick` "
				+ "is the feet the first rise left and `gate` how far under the wall kick's gate of bank top minus "
				+ KICK_GATE + " that was; `dip` is how far under the bank's top that sink got; `low` and `eye` are "
				+ "the window's lowest feet and eyes over the surface line, `under` its ticks with the eyes under "
				+ "it; `stall` and `gain` are the longest rise that did not stand, in ticks, and its best single-"
				+ "tick gain - the two numbers `PathWalker`'s private `EXIT_RISE_STALL` (6) and `EXIT_RISE_GAIN` "
				+ "(0.05) are judged against.\n\n");
		md.append("| row/pace | round | armed | arm t | stand t | exit t | rises | dips | kick | gate | dip | low"
				+ " | eye | under | air | stall | gain |\n");
		md.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
		for (var r : results) {
			if (!r.row().bankRow()) {
				continue;
			}
			var mm = metrics(r);
			md.append("| ").append(r.key()).append(" | ").append(r.round()).append(" | ")
					.append(mm.get("armed") > 0.0 ? "yes" : "**no**").append(" | ").append(fmt(mm.get("arm-tick")))
					.append(" | ").append(fmt(mm.get("stand-tick"))).append(" | ").append(fmt(mm.get("exit-ticks")))
					.append(" | ").append(fmt(mm.get("rises"))).append(" | ").append(fmt(mm.get("dips"))).append(" | ")
					.append(fmt(mm.get("kick-y"))).append(" | ").append(fmt(mm.get("kick-margin"))).append(" | ")
					.append(fmt(mm.get("dip-deep"))).append(" | ").append(fmt(mm.get("exit-low"))).append(" | ")
					.append(fmt(mm.get("exit-eye"))).append(" | ").append(fmt(mm.get("exit-under"))).append(" | ")
					.append(fmt(mm.get("exit-air"))).append(" | ").append(fmt(mm.get("rise-stall"))).append(" | ")
					.append(fmt(mm.get("rise-gain"))).append(" |\n");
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
		md.append("- `FLOAT_LOW` 0.0 to 0.221 and `FLOAT_HIGH` 0.25 to 0.375 — the old pair was "
				+ "posed-versus-dry; both edges are now one dry-head band, each pace riding one edge.\n");
		md.append("- `SWIM_SPEED` 0.18 to 0.195, `RISE_PER_TICK` 0.12 to 0.134, `WADE_SPEED` 0.10 to "
				+ "0.108, `WADE_FAST_SPEED` 0.21 to 0.217 — same behavior, re-measured under the "
				+ "declared 20-tick sustained windows instead of hand-picked spans.\n");
		md.append("- `STEP_KICK` 0.3, `AIR_MAX` 300, `AIR_LOSS_PER_TICK` 1, `AIR_GAIN_PER_TICK` 4 — "
				+ "unchanged values, now asserted on every row every round rather than one row each.\n");
		md.append("\n## Constants changed since M1b\n\n");
		md.append("Added by W0b, now pinned on the numbers this run measured (shipped stall budget, exit "
				+ "read per round from the key rhythm):\n\n");
		md.append("- `EXIT_STAND_TICKS` 64 — the slowest climb measured plus two ticks (W4c raised it from "
				+ "60): the sprinted `BANK_1` float rounds 2 and 3 climb on one rise each in 62 and 60 "
				+ "arm-to-stand ticks; the slowest climbed walked bank took 58 (`BREATH`, and `BANK_1` phase "
				+ "1), `BANK_1` 54-58, `RISE` 57, the pond 28 and the slab 12-14 (its higher point opens the "
				+ "dip gate on arrival, so it skips the dip) (numbers since W2's float arm, see the W4a "
				+ "section). The sprinted floor rounds stand without an exit try.\n");
		md.append("- `EXIT_TRIES` 3 — kept, provisional gone: every climbed bank row stood on its first "
				+ "rise (a margin of two tries), and the walked `+2.0` rounds spent exactly three rises and "
				+ "ended STUCK at the end of the third, which is the walker's own count. Between failed "
				+ "rises there is no fresh dip: the rise falls back through the point's gate while its "
				+ "stall ticks still hold the key, so a try separates from the next by one release tick.\n");
		md.append("- `EXIT_DIP` 1.6 — kept, and now stating what it gates: `PathWalker.exitDrive` ends the "
				+ "dip at the bank POINT's level minus this, not the bank's face top. At the +1.0 points "
				+ "the two agree (203 = the top) and the walked dip measures 1.606 under it, kicking 0.99 "
				+ "under the wall kick's own gate; at the slab the point stands at 204 and its gate "
				+ "(+0.4) opens the moment the body arrives, so those climbs show no dip phase and kick "
				+ "0.64 under the wall gate; in the pond the floor stops the sink 0.365 under, and the "
				+ "climb still works - the gate's `|| onGround` arm of the same test. A search pricing a "
				+ "climb from the top alone overpays a slab by half a block of sink it never makes.\n");
		md.append("- `BANK_RISE_MAX` 1.5 — value unchanged, statement re-pinned for the dip-and-rise: the "
				+ "walked rise stands +1.0 and +1.5 and never +2.0 (peaks 1.806-1.886 after three tries); "
				+ "the sprinted rise breaches +1.0 and +1.5 on momentum (riding the wall to 1.719-2.752 "
				+ "en route) and the +2.0 ride peaks 1.719 (at M1c without ever arming; "
				+ "since W2 it arms and ends STUCK). Nothing stood over 1.5. "
				+ "And with the review's point-level fix the +1.5 bank is CROSSED, not just stood: stood "
				+ "on and ARRIVED from the floor at both paces (all six rounds) and from the surface float "
				+ "walked (all three); from a sprinted float it was phase-luck at M1c (the earliest of the "
				+ "three phases crossed, the other two rode the wall and ended STUCK); since W2's afloat "
				+ "arm every phase crosses (W4a).\n");
		md.append("- `EXIT_RISE_STALL` (6) and `EXIT_RISE_GAIN` (0.05) are `PathWalker`'s own privates, "
				+ "outside this package's reach: measured against them, a working rise gains 0.052 to 0.34 "
				+ "a tick across its held ticks, and each failed `+2.0` rise peaks ~0.3 under the top, "
				+ "falls back through the dip gate inside its trailing held ticks (`stall`/`gain` "
				+ "columns), and re-presses from there after one release tick.\n");
		md.append("- `STEP_KICK` 0.3 — value unchanged, scope now stated: it is the search-side step probe, "
				+ "and a rise whose feet start well under the bank top beats it on the breach tick "
				+ "(0.34 on the `RISE_HALF`, `BANK_HALF`, `RISE_2`, `BANK_2` and `POND_1` walks; the "
				+ "deeply-dipped `RISE` and `BREATH` rows peak wet at 0.175); every first kick of a "
				+ "climbed round starts under the probe gate, by 0.365 to 0.99.\n");
		md.append("- `SWIM_DEPTH_Y` and the arm window are the test's own reading of `PathWalker.exitDrive`, "
				+ "not a walker fact: the exit flags the walker keeps to itself, so the arm is reconstructed "
				+ "from the state it arms in.\n");
		md.append("- Retracted with the review: the first M1c run said the `+1.5` slab was a place to "
				+ "stand and never a way to walk, and that twelve slab rounds stood. Both were the "
				+ "test's own fault at two points: its bank points stood at 203 while the walker reads a "
				+ "body on the slab at 204 (`PathWalker.level`'s partial-floor rule, which "
				+ "`reached`/`arrived` then never matched), and only ten rounds of the twelve ever stood "
				+ "- the sprinted `BANK_HALF` phase-2 and phase-3 rounds did not. With the points at "
				+ "204 the slab rows arrive: the walks from both starts and the sprint from the floor, "
				+ "and one sprint round from the float. Nothing here supports distrusting a `+1.5` "
				+ "crossing; what survives is the older, smaller truth that a sprinted surface float is "
				+ "phase-luck against it (`BANK_RISE_MAX`), which the walked pace removes - and since W2's afloat "
				+ "arm, the sprinted float crosses at every phase too (W4a).\n\n");
		md.append("Unchanged from M1b, and asserted on the shipped stall budget instead of the 600-tick "
				+ "watch: `SWIM_SPEED`, `SURFACE_SPEED`, `WADE_SPEED`, `WADE_FAST_SPEED`, `RISE_PER_TICK`, "
				+ "`RISE_WALK_SPEED`, `FLOAT_LOW`, `FLOAT_HIGH`.\n");
		md.append("\n## Re-pinned since W2 (Story 7.17 W4a)\n\n");
		md.append("W2 arms the bank exit on `swimsUp || afloat` and counts a float as landed in `reached` and "
				+ "`arrived`; the arm window above reads the same rule. What moved against M1c, all improvements "
				+ "or reclassifications (no row lost a stand, an arrival or health):\n\n");
		md.append("- `FALL_IN` watched-float to arrived-float at both paces: the float takes the drop point and "
				+ "the walk swims on (post-dip speed 0.098 walked, 0.195 sprinted, was under 0.01).\n");
		md.append("- `BANK_1`/`BANK_HALF` FASTEST arrived-bank+stuck-float to arrived-bank: every phase arms; "
				+ "phase 1 still breaches with no try, phases 2 and 3 rise once (after a dip at +1.0; `BANK_1` 62 and 60 "
				+ "arm-to-stand ticks, which W4c's `EXIT_STAND_TICKS` 64 now bounds).\n");
		md.append("- `RISE_2`/`BANK_2` FASTEST stuck-bank(+stuck-float) to stuck-mid: the sprinted +2.0 rounds "
				+ "arm and end on the exit's three tries instead of the stall budget.\n");
		md.append("- `RISE_2` WALK stuck-mid to stuck-float and `BANK_2` WALK stuck-float to "
				+ "stuck-mid+stuck-float: same three failed tries, ending at another depth; `BANK_2` phases 1 "
				+ "and 2 take the eyes under for 11 ticks (air 295 and 293, swim pose 7 and 8 ticks).\n");
		md.append("- The breath guard (W3) never fires here: no row's air drops to `BREATH_GUARD`. The goal "
				+ "re-searches (W3, W3b) never fire either: the rows `follow()` a path, with no goal.\n");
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
		md.append(trace(rows, "RISE", "the W0b dip-and-rise on a +1.0 bank: the sink, the kicks, the stand"));
		md.append(trace(rows, "RISE_2", "the bank nothing climbs: the tries the exit spends before it gives up"));
		md.append(trace(rows, "POND_1", "the Jardin pond: one water layer over its floor, the bank at its end"));
		md.append(trace(rows, "BANK_1", "the bank that a posed body climbs, and the ones it does not"));
		md.append(trace(rows, "SURFACE", "the gated start and the surface tap rhythm"));
		Files.writeString(dir.resolve(name + ".md"), md.toString());
		var csv = new StringBuilder("row,pace,round,tick,x,y,eye,z,onGround,inWater,swimming,air,health,forward,jump,"
				+ "sneak,sprint,status\n");
		for (var r : results) {
			for (var x : r.samples()) {
				csv.append(r.row()).append(',').append(r.pace()).append(',').append(r.round()).append(',')
						.append(x.tick())
						.append(String.format(Locale.ROOT, ",%.3f,%.3f,%.3f,%.3f", x.x(), x.y(), x.eye(), x.z()))
						.append(',').append(x.onGround()).append(',').append(x.inWater()).append(',')
						.append(x.swimming()).append(',').append(x.air()).append(',').append(fmt(x.health()))
						.append(',').append(x.forward()).append(',').append(x.jump()).append(',').append(x.sneak())
						.append(',').append(x.sprint()).append(',').append(x.status()).append('\n');
			}
		}
		Files.writeString(dir.resolve(name + ".csv"), csv.toString());
		System.out.println("SWIM report: " + dir.resolve(name + ".md").toAbsolutePath());
	}

	/** A window of one round's ticks per pace, for the report's traces. */
	private static String trace(Map<String, List<Round>> rows, String row, String what) {
		var md = new StringBuilder();
		for (var entry : rows.entrySet()) {
			if (!entry.getKey().startsWith(row + "/")) {
				continue;
			}
			var r = entry.getValue().getFirst();
			var mm = metrics(r);
			md.append("**").append(entry.getKey()).append(" round 1** — ").append(what).append(":\n\n```\n");
			for (var x : r.samples()) {
				if (x.tick() <= 40 || x.tick() % 10 == 0 || inExit(mm, x.tick())) {
					md.append(String.format(Locale.ROOT,
							"t%-4d y=%.3f eye=%.3f z=%.3f g=%-5s j=%-5s f=%-5s sp=%-5s air=%d %s%n", x.tick(), x.y(),
							x.eye(), x.z(), x.onGround(), x.jump(), x.forward(), x.sprint(), x.air(), x.status()));
				}
			}
			md.append("```\n\n");
		}
		return md.toString();
	}

	/**
	 * Whether a tick belongs to the dip-and-rise: from three ticks before the arm
	 * to three after the body stands (or to the end of the round, for a bank it
	 * never climbed). The trace prints the whole manoeuvre, not a tenth of it.
	 */
	private static boolean inExit(Map<String, Double> mm, int tick) {
		var arm = mm.get("arm-tick");
		if (Double.isNaN(arm)) {
			return false;
		}
		var stand = mm.get("stand-tick");
		return tick >= arm - 3 && (Double.isNaN(stand) || tick <= stand + 3);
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
