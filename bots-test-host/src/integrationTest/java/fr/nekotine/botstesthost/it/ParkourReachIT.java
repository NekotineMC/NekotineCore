package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.MoveEvents;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathFinder;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.nekotine.core.navigation.astar.BlockModel;
import fr.nekotine.core.navigation.astar.ParkourReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Story 7.16: measures how far, how high and how long a real bot's jumps go, so
 * the parkour search's reach constants and the travel-time costs of Package P2
 * come from a server rather than from guesses, as Story 7.12 did for gap jumps.
 *
 * <p>
 * Each case builds one structure, spawns one bot and drives it with raw
 * {@link Bot} inputs only — no {@code PathWalker}: it runs a runway and presses
 * jump past the take-off cell's centre, as the walker does; a neo turns in the
 * air by changing its heading only; a climb jump holds forward and jump against
 * the rungs. The run ends when the bot is next on the ground past the take-off,
 * so the recorded flight is the jump itself. The take-off cell is always the
 * centre column and the landing cell is {@code (dx, dz)} cells from it, so a
 * straight 1-block gap is {@code dz = 2}.
 * </p>
 *
 * <p>
 * Every case is run {@link #REPEATS} times and the report gives the min, median
 * and max of the timings. Time is counted in server ticks, never wall clock. A
 * flight runs from the tick the jump key went down (for a run-off: the last
 * grounded tick past the seam) to the tick the body next reads itself on the
 * ground, so each move's travel time and its blocks per tick are known at every
 * pace that makes it. The ground-speed cases run a flat lane as each pace
 * drives it: {@code WALK} holds forward, {@code SPRINT} adds sprint,
 * {@code FASTEST} chains sprint-jumps, which is what
 * {@code PathWalker.movement}'s {@code SPRINT_JUMP} does on a flat stretch with
 * headroom (holding the key jumps on every grounded tick, as re-pressing it
 * does). For a single jump the walker drives {@code SPRINT} and {@code FASTEST}
 * with the same keys, so those rows cover both paces.
 * </p>
 *
 * <p>
 * The measurements go to {@code build/reports/parkour-reach.md} and a per-tick
 * {@code parkour-reach.csv}. The rows the search's constants rest on are
 * asserted, not just recorded (T20 of the 7.16 search triage): the free apex,
 * the sprint and walking jump reaches and their fall boundaries, the capped
 * apexes, the landing-margin rows, the diagonal, neo, climb and water rows, the
 * Secretariat window's diagonals (the slab take-off, raised floor and low
 * ceiling of the map's failing hop, measured at both whole-block and hanging
 * ceiling), and the controls Story 7.4 and 7.12 already pinned. A Paper physics
 * change that moves one of those numbers fails the run, and the reach model is
 * re-measured rather than silently kept. The walking neos (T7) are measured,
 * not asserted: whether the search keeps offering them is P2's decision, and
 * their outcome belongs to the spec's Implementation Notes.
 * </p>
 *
 * <p>
 * The third suite (CLM, the W12 follow-up) re-measures the climb jump the way
 * the walker takes it: a body <em>hanging</em> on the rung it leaves, off the
 * ground, jump pressed the way {@code PathWalker.climbTakeOff} presses it. The
 * {@code climb-*} rows above start their flight once the body is a block clear
 * of the column, so they credit a block of run the walker never gets; the
 * {@code hang-*} rows carry is measured from the column's centre and face over
 * the whole leap, and go to {@code build/reports/parkour-reach-hang.md}.
 * </p>
 *
 * <p>
 * The fourth suite (M1, Story 7.23) is not a raw drive: it hands the real
 * {@code PathWalker} a hand-built hinted path onto a near plate — the hedge's
 * landing shape, an open trapdoor panel nailed to the cell face the hop comes
 * from, air beyond it and a floor two below. It measures where the FASTEST
 * flight comes down along the plate's thin axis, past the band's far edge or
 * not, for the adjacent diagonal the map's hedge hops and the straight gap's
 * sibling, capped by a hedge roof and under open sky, off a full block and off
 * a carpet, at every approach phase. Its table and per-tick CSV go to
 * {@code build/reports/parkour-reach-near-plate.md}: the brake ends every hop
 * on its plate. No hop falls, but the deepest come-down rides 0.0471 past the
 * band's far edge onto the panel's lip, still standing on 0.0029 of raw overlap
 * where the grip rule would refuse it. A diagonal's press saturates near 0.45
 * because {@code lineUpYaw} pulls its aligned run-up onto the seam's line
 * before the stride's worth, so its phases sweep the press 0.30..0.45, a
 * straight's 0.31..0.56. The {@code NEAR_LAND_*} constants of
 * {@code ParkourReach} pin the worst come-down; a cross-axis entry carries
 * further yet — the spec's W1 hedge trace, 0.074 past, on the floor. The
 * table's status column carries a finding for W2 rather than an assertion: both
 * open-diagonal families at phase 16 stand inside the band but across the
 * panel's south edge, the walker does not count that as arriving, steps back to
 * the take-off and re-leaps (WALKING at sample end; trace in the CSV,
 * near-diag-open-*-phase16).
 * </p>
 *
 * <p>
 * The fifth suite (Story 7.22) drives the same walker onto landings held by one
 * panel on any face of the cell, far ones first: see
 * {@link #measureFarPlateLandings}. Its table goes to
 * {@code build/reports/parkour-reach-far-plate.md}.
 * </p>
 *
 * <p>
 * The sixth suite (Story 7.19) walks the same walker off edges 1 to 16 blocks
 * high: see {@link #measureWalkedDrops}, and {@link #measureDisturbedDrops} for
 * walks disturbed in the fall. Their tables go to
 * {@code build/reports/walked-drops.md} and {@code disturbed-drops.md}.
 * </p>
 */
@EnabledIfSystemProperty(named = "nekotine.measureJumps", matches = "true", disabledReason = "run with -Pnekotine.measureJumps")
class ParkourReachIT {

	private static final String NAME = "Bot_Reach";

	/** Rounds every case is timed, for the report's min / median / max. */
	private static final int REPEATS = 3;

	/** Feet level on the take-off platform. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/**
	 * Blocks of runway behind the take-off cell, enough to be at full speed on it.
	 */
	private static final int RUNWAY = 8;

	/**
	 * How far past the take-off cell's centre the jump key goes down, as
	 * {@link PathWalkerIT}'s.
	 */
	private static final double TAKE_OFF = 0.3;

	/**
	 * How far before the take-off cell's centre a step's jump key goes down: the
	 * {@code PathWalker} presses it when the next point is within
	 * {@code STEP_REACH} = 1.2 of the body, 0.2 before the centre of the cell it
	 * steps from.
	 */
	private static final double STEP_PRESS = -0.2;

	/** Length of the ground-speed lane, cells from the start to the release. */
	private static final double LANE = 18;

	/**
	 * Ticks a run is watched: a jump has landed, or the bot is in the pit, well
	 * inside.
	 */
	private static final int WATCH_TICKS = 160;

	/** Ticks the jump key is held. */
	private static final int JUMP_TICKS = 5;

	/**
	 * Ticks of flight after the press before a neo turns its heading for the
	 * landing.
	 */
	private static final int TURN_TICKS = 1;

	/**
	 * Ticks the keys are released before the landing is read: the body stops
	 * sliding.
	 */
	private static final int SETTLE_TICKS = 12;

	/** The floor a miss falls onto: survivable, and never a landing. */
	private static final Material PIT = Material.SANDSTONE;

	private static final int PIT_Y = FLOOR_Y - 5;

	/** The block of a ceiling or a pillar, so it is never taken for a landing. */
	private static final Material WALL = Material.QUARTZ_BLOCK;

	/** The block of the platforms. */
	private static final Material DECK = Material.STONE;

	/** The ladder a climb jump leaves. */
	private static final Material RUNG = Material.LADDER;

	/** The feet level of a climb jump's take-off: the rungs the body leaves. */
	private static final int CLIMB_EXIT = FEET_Y + 1;

	/**
	 * The feet level of a hang jump's take-off: the top rung of the three-rung
	 * column, where {@code PathWalkerIT.climbJumpOff} has the walker's body hang
	 * before it leaps (Story 7.16's review W12 follow-up).
	 */
	private static final int HANG_EXIT = FEET_Y + 2;

	/** The look that presses the climber into the wall the rungs stand on. */
	private static final float WALL_YAW = 180f;

	/** The walker's {@code level()} epsilon: the feet's block, not its past. */
	private static final double FEET_EPS = 1e-3;

	/** The body's height: the gap between its feet and its head. */
	private static final double BODY = 1.8;

	/** What a run is measured against. */
	private record Case(String name, Shape shape, int dx, int dz, int rise, Integer headroom, boolean water,
			boolean slab, boolean blocked, boolean sprint, boolean jump, double press, boolean bunny, double stopAt,
			boolean vine) {

		/** A jumping case: the key goes down at the walker's seam, on both paces. */
		Case(String name, Shape shape, int dx, int dz, int rise, Integer headroom, boolean water, boolean slab,
				boolean blocked, boolean sprint) {
			this(name, shape, dx, dz, rise, headroom, water, slab, blocked, sprint, true, TAKE_OFF, false, Double.NaN,
					false);
		}

		/**
		 * The pace label as the search knows it: the walker's jump keys at that pace.
		 */
		String pace() {
			if (shape != Shape.RUN) {
				return sprint ? "SPRINT/FASTEST" : "WALK";
			}
			return bunny ? "FASTEST" : sprint ? "SPRINT" : "WALK";
		}

		@Override
		public String toString() {
			var text = "%s %s (%d,%d)".formatted(name, shape, dx, dz);
			if (rise != 0) {
				text += " rise " + rise;
			}
			if (headroom != null) {
				text += " room " + headroom;
			}
			if (water) {
				text += " over water";
			}
			if (slab) {
				text += " from a slab";
			}
			if (blocked) {
				text += ", both sides blocked";
			}
			if (!jump) {
				text += shape == Shape.RUN ? " held" : ", no jump";
			}
			return text + " @ " + pace();
		}
	}

	/** The families of jump the story adds, with the plain gap for reference. */
	private enum Shape {
		/** A straight gap along +z: the landing {@code dz} cells past the take-off. */
		STRAIGHT,
		/**
		 * Two quadrants meeting at the take-off corner: a gap across it at 45 degrees.
		 */
		DIAGONAL,
		/** Two platforms facing each other across a void: a gap taken at an angle. */
		SHALLOW,
		/**
		 * A pillar beside the take-off's row: the air turn swings past its edge onto
		 * the landing.
		 */
		NEO,
		/** Out of a ladder column: the landing {@code dz} cells from the column. */
		CLIMB,
		/**
		 * Out of a rung of a ladder or vine column, from the hang: the body leaves from
		 * the top rung, off the ground, as {@code PathWalker.climbTakeOff} presses it,
		 * and the landing is {@code dz} cells from the column.
		 */
		HANG,
		/**
		 * The Secretariat window: a raised floor across a void corner, under a low
		 * ceiling, taken straight on or off both axes.
		 */
		WINDOW,
		/** A flat lane, no jump: a ground-speed run. */
		RUN
	}

	/**
	 * Which edge of the leaf's cell the open plate sits on, relative to the hop.
	 */
	private enum LeafSide {
		/** The leading edge: the plate is on the face the hop jumps off. */
		FAR,
		/** The trailing edge: the plate is on the face behind the body. */
		NEAR,
		/** The lateral edge: the plate runs along the side of the hop. */
		SIDE
	}

	/**
	 * One flight of a run: the feet leaving the ground and meeting it again.
	 */
	private record Flight(Location off, Location on, double rise, double distance, int airTicks) {
	}

	/** A lane run: its steady speed and the ramp that reached it. */
	private record Speed(double steady, int rampTicks, double blocks, int runTicks) {
	}

	/**
	 * What one run of one case left behind, and where the head first met the case's
	 * ceiling if it did: the tick of the run, and the blocks along the line past
	 * the press ({@code -1}/{@code NaN} when it never touched).
	 */
	private record Result(Case run, int round, String outcome, Flight flight, int ticks, Speed speed, int headTick,
			double headBlocks, List<String> trace, HangRow hang) {
	}

	/**
	 * One hang jump's carry: the press's z off the column centre (negative: the
	 * climber stands proud of the wall, inside the centre line), the level-crossing
	 * carry from the column's centre and from its face, the apex above the press's
	 * feet, the press-to-crossing ticks, and the first touchdown's ticks past the
	 * press and carry from the centre ({@code NaN} when the run ended before any).
	 */
	private record HangRow(double press, double carryCentre, double carryFace, double apex, double air, double touch,
			double touchCarry) {

		@Override
		public String toString() {
			return "press %s carry %s/%s apex %s air %s touch %s/%s".formatted(fmt(press), fmt(carryCentre),
					fmt(carryFace), fmt(apex), fmt(air), fmt(touch), fmt(touchCarry));
		}
	}

	@Test
	void measureParkourReach() throws Exception {
		var roster = roster();
		var structure = structure();
		var results = new ArrayList<Result>();
		try {
			for (int round = 1; round <= REPEATS; round++) {
				for (var aCase : cases()) {
					results.add(run(roster, structure, aCase, round));
				}
			}
		} finally {
			cleanUp(roster);
			clear(structure);
			report(results);
		}
		var rows = group(results);
		// The controls Story 7.4 and 7.12 already pin down: the driving reaches what a
		// real bot reaches, and no further.
		assertOutcome(rows, "gap-1", "landed");
		assertOutcome(rows, "gap-3", "landed");
		assertOutcome(rows, "gap-5", "fell");
		assertOutcome(rows, "rise-1-1", "landed");
		assertOutcome(rows, "rise-2-3", "fell");
		assertOutcome(rows, "drop-3", "landed");
		// PARKOUR_REACH 3.34: a sprinting jump lands 3 columns out and falls in at 4.
		assertFlight(rows, "gap-3", Flight::distance, 3.34, 0.05);
		assertTicks(rows, "gap-3", 9, 16);
		assertOutcome(rows, "gap-4", "fell");
		// WALK_PARKOUR_REACH 1.85: a walking jump carries that far, and the landing's
		// near edge catches the box a cell further; two cells past the take-off it
		// falls.
		assertFlight(rows, "gap-1-walk", Flight::distance, 1.85, 0.05);
		assertOutcome(rows, "gap-2-walk", "landed");
		assertOutcome(rows, "gap-3-walk", "fell");
		// PARKOUR_APEX 1.25, at both paces and the same vertical for a walked jump.
		assertFlight(rows, "gap-1", Flight::rise, 1.25, 0.05);
		assertFlight(rows, "gap-1-walk", Flight::rise, 1.25, 0.05);
		// PARKOUR_BODY 1.8: a block 2 above the feet caps the apex to its bottom
		// minus the body (0.20), and that arc carries 1.06 blocks; a block at feet
		// + 2 still caps the next gap column, and the body falls in it.
		assertOutcome(rows, "ceil-2-1", "landed");
		assertFlight(rows, "ceil-2-1", Flight::rise, 0.20, 0.05);
		assertFlight(rows, "ceil-2-1", Flight::distance, 1.06, 0.05);
		assertOutcome(rows, "ceil-2-2", "fell");
		assertOutcome(rows, "ceil-2-3", "fell");
		assertOutcome(rows, "ceil-2-1-walk", "fell");
		// The Secretariat slab window: the same rule caps the apex at 0.70, and that
		// arc reaches the next floor cell and no further; walking falls short of it.
		assertOutcome(rows, "secretariat", "landed");
		assertFlight(rows, "secretariat", Flight::rise, 0.70, 0.05);
		assertFlight(rows, "secretariat", Flight::distance, 1.06, 0.05);
		assertOutcome(rows, "secretariat-walk", "fell");
		// PARKOUR_LANDING_MARGIN 0.2: the window ledge's top, exactly that far below
		// the capped apex, is landed; a hair higher is not.
		assertOutcome(rows, "ceil-2-too-high", "fell");
		// The diagonals: sprinting carries the corner gaps to (3,3), walking lands the
		// (2,2) on the edge's catch, and the shallow lines over the corner land too.
		assertOutcome(rows, "diag-1-1", "landed");
		assertOutcome(rows, "diag-2-2", "landed");
		assertOutcome(rows, "diag-2-2-walk", "landed");
		assertOutcome(rows, "diag-3-3", "landed");
		assertFlight(rows, "diag-3-3", Flight::distance, 3.34, 0.05);
		assertOutcome(rows, "diag-2-1", "landed");
		assertOutcome(rows, "diag-3-1", "landed");
		assertOutcome(rows, "diag-3-2", "landed");
		// The neo: a swung pillar lands the (1,1) and (1,2) at 1.88 and 2.54 blocks,
		// the wider (2,1) swing drops off the pillar's edge, and a run shut in by two
		// pillars never even jumps: it pins against the wall before the seam.
		assertOutcome(rows, "neo-1-1", "landed");
		assertFlight(rows, "neo-1-1", Flight::distance, 1.88, 0.15);
		assertOutcome(rows, "neo-1-2", "landed");
		assertFlight(rows, "neo-1-2", Flight::distance, 2.54, 0.15);
		assertOutcome(rows, "neo-2-1", "fell");
		assertOutcome(rows, "neo-blocked", "none");
		// MAX_PARKOUR_GAP 2, from the climb rows: the leap out of the rungs carries 2
		// cells (1.74 walking, 3.41 with the sprint key) and falls short of 3 walked.
		assertOutcome(rows, "climb-1", "landed");
		assertOutcome(rows, "climb-2", "landed");
		assertFlight(rows, "climb-2", Flight::distance, 1.74, 0.15);
		assertOutcome(rows, "climb-1-down", "landed");
		assertFlight(rows, "climb-1-fast", Flight::distance, 3.41, 0.15);
		assertOutcome(rows, "climb-3-fast", "landed");
		assertOutcome(rows, "climb-3", "fell");
		assertOutcome(rows, "climb-3-down", "fell");
		// A gap column whose water sits below the take-off level is still jumped, at
		// both paces, on the same arcs as open ground.
		assertOutcome(rows, "water-1", "landed");
		assertFlight(rows, "water-1", Flight::distance, 1.85, 0.05);
		assertOutcome(rows, "water-2", "landed");
		assertFlight(rows, "water-2", Flight::distance, 3.34, 0.05);
		// The moves the search charges as ground time: a flat jump keeps its pace's
		// full reach, a stepped rise takes 8 flight ticks, and every block run off
		// without jumping keeps the body in the air about two ticks more.
		assertFlight(rows, "flat-jump", Flight::distance, 3.34, 0.05);
		assertFlight(rows, "flat-jump-walk", Flight::distance, 1.85, 0.05);
		assertOutcome(rows, "step-up", "landed");
		assertTicks(rows, "step-up", 6, 10);
		assertFlight(rows, "step-up-walk", Flight::distance, 1.31, 0.10);
		assertOutcome(rows, "run-off-1", "landed");
		assertTicks(rows, "run-off-1", 3, 5);
		assertOutcome(rows, "run-off-2-walk", "landed");
		assertOutcome(rows, "run-off-3", "landed");
		assertTicks(rows, "run-off-3", 7, 9);
		assertOutcome(rows, "run-off-3-walk", "landed");
		assertOutcome(rows, "drop-1", "landed");
		assertFlight(rows, "drop-4", Flight::distance, 3.01, 0.10);
		assertOutcome(rows, "rise-1-1-walk", "landed");
		assertOutcome(rows, "rise-1-2", "landed");
		assertFlight(rows, "rise-1-2", Flight::distance, 2.49, 0.05);
		assertOutcome(rows, "rise-1-2-walk", "fell");
		assertOutcome(rows, "rise-1-3", "fell");
		assertOutcome(rows, "rise-2-1", "fell");
		// The window's diagonals, the map's failing hop measured clean: under the
		// ceiling 2.5 over the slab top the apex caps at 0.70, which carries the
		// straight cell and the two shallow diagonals brushing onto the floor's edge
		// but drops the true (2,2) into the void; under the 3.0 ceiling of hanging
		// slabs the arc reaches 1.20 and every line lands. The head meets the ceiling
		// 0.77 blocks past the press even where the jump fell.
		assertOutcome(rows, "win-25-straight", "landed");
		assertFlight(rows, "win-25-straight", Flight::distance, 1.06, 0.05);
		assertCeiling(rows, "win-25-straight", 0.77, 0.15);
		assertOutcome(rows, "win-25-2-1", "landed");
		assertOutcome(rows, "win-25-1-2", "landed");
		assertOutcome(rows, "win-25-2-2", "fell");
		assertCeiling(rows, "win-25-2-2", 0.77, 0.15);
		assertOutcome(rows, "win-30-straight", "landed");
		assertOutcome(rows, "win-30-2-1", "landed");
		assertOutcome(rows, "win-30-1-2", "landed");
		assertOutcome(rows, "win-30-2-2", "landed");
		assertFlight(rows, "win-30-2-2", Flight::distance, 2.49, 0.10);
		assertFlight(rows, "win-30-2-2", Flight::rise, 1.20, 0.05);
		assertCeiling(rows, "win-30-2-2", 1.63, 0.15);
		// The ground paces the costs will rest on: walking measures the WALK_SPEED
		// constant (0.2158) and sprinting SPRINT_SPEED (0.2806), while the chained
		// sprint-jumps of FASTEST come out at 0.36 — above the single SPRINT_JUMP_SPEED
		// average of 0.32 — and take 15 ticks to reach it, not 7.
		assertSpeed(rows, "run-walk", 0.2158, 0.02);
		assertSpeed(rows, "run-sprint", 0.2806, 0.02);
		assertSpeed(rows, "run-fastest", 0.36, 0.02);
		// T7: the walking neos are measured. They land on this swing rig — whether the
		// search keeps offering the (1,1) neo at WALK is P2's call on these numbers.
		assertMeasuredNeos(rows, "neo-1-1-walk");
		assertMeasuredNeos(rows, "neo-1-2-walk");
	}

	/**
	 * W5M: measures the parkour jump taken off an open trapdoor leaf top, for a
	 * plate on the far, near and side edge, at walk and sprint pace, standing and
	 * with a run-up, for a straight hop and a (2,1) diagonal.
	 *
	 * <p>
	 * The body's box overhangs the plate by its half width (0.3), so the last
	 * standing centre (LSC) is read empirically: a forward walk-off with no jump
	 * records where the body leaves the plate; the jump is then pressed at that
	 * centre (the perfect walker). Nothing is built in the flight: over an open pit
	 * the reach is the along-distance where the arc returns to the take-off feet
	 * level, so a gap of {@code D} cells is made exactly when the reach reaches
	 * that face. The offsets relative to a full-block take-off (which leaves from
	 * the block's far face) fall out of the measured LSC.
	 * </p>
	 */
	@Test
	void measureLeafTakeoffs() throws Exception {
		var roster = roster();
		var structure = structure();
		var rows = new ArrayList<LeafRow>();
		try {
			dumpLeafStrips(structure);
			for (var diag : new boolean[]{false, true}) {
				for (var side : LeafSide.values()) {
					for (var sprint : new boolean[]{false, true}) {
						rows.add(leafMeasure(structure, roster, side, diag, sprint, false));
						// A run-up is measured for the straight hop; the diagonal's run-up
						// faces the same far-edge void gap and is left to the note.
						if (!diag) {
							rows.add(leafMeasure(structure, roster, side, diag, sprint, true));
						}
					}
				}
			}
		} finally {
			cleanUp(roster);
			clear(structure);
			leafReport(rows);
		}
		// The rows the search's take-off-band offset rests on, pinned per round set.
		// Far and side plates leave at the block's far face (offset ~0); the near
		// plate leaves 3/4 of a block short of it (offset ~-0.81).
		var lsc = rows.stream().filter(r -> !r.runup() && !r.diag() && r.pace().equals("WALK"))
				.collect(Collectors.toMap(LeafRow::side, LeafRow::lscWalk));
		assertTrue(Math.abs(lsc.get(LeafSide.FAR) - 1.3) <= 0.15, "far plate LSC off block origin: " + lsc);
		assertTrue(Math.abs(lsc.get(LeafSide.NEAR) - 0.4875) <= 0.15, "near plate LSC: " + lsc);
		assertTrue(Math.abs(lsc.get(LeafSide.SIDE) - 1.3) <= 0.15, "side plate LSC: " + lsc);
		// The far run-up is NOT blocked: a single step crosses the ~0.2 void gap
		// between the deck's far face and the plate and re-grounds (a one-tick
		// airborne blip), so the walker still reaches the plate and jumps off it.
		var farRun = leafRow(rows, LeafSide.FAR, false, "WALK", true);
		assertTrue(farRun.lscWalk() > 1.0, "far run-up should reach the plate: " + farRun);
		// Every row shares the same free apex and air time (peak ~201.25, air 12):
		// the leaf changes only where the body leaves, never the flight itself.
		for (var r : rows) {
			assertEquals(201.25, Math.round(r.peak() * 100) / 100.0, 0.02, "apex should be the free jump apex: " + r);
			assertEquals(12, r.airTicks(), "every leaf jump is 12 air ticks: " + r);
		}
		// A walking jump off the far plate carries a 2-block gap (face at z = 3).
		var farStandWalk = leafRow(rows, LeafSide.FAR, false, "WALK", false);
		assertTrue(farStandWalk.reach() >= 3.0, "far walk should make a 2-block gap: " + farStandWalk);
		assertTrue(farStandWalk.reach() < 4.0, "far walk should not make a 3-block gap: " + farStandWalk);
		// A sprinting jump off the far plate makes both the 2- and the 3-block gap.
		var farStandSprint = leafRow(rows, LeafSide.FAR, false, "SPRINT", false);
		assertTrue(farStandSprint.reach() >= 4.0, "far sprint should make a 3-block gap: " + farStandSprint);
		// The near plate costs a stride: a walking jump cannot clear a 2-block gap, and
		// a sprinting one makes a 2-block gap but not a 3-block one.
		var nearStandWalk = leafRow(rows, LeafSide.NEAR, false, "WALK", false);
		assertTrue(nearStandWalk.reach() < 3.0, "near walk should fall short of a 2-block gap: " + nearStandWalk);
		var nearStandSprint = leafRow(rows, LeafSide.NEAR, false, "SPRINT", false);
		assertTrue(nearStandSprint.reach() >= 3.0 && nearStandSprint.reach() < 4.0,
				"near sprint should make a 2-block gap only: " + nearStandSprint);
	}

	/**
	 * CLM (Story 7.16's W12 follow-up): the climb jump taken the way the walker
	 * takes it — from a body <em>hanging</em> on the rung it leaves. The
	 * {@code climb-*} rows measure the flight once the body is a block clear of the
	 * column, which credits a block of run the walker never gets; these rows climb
	 * the column the way the walker climbs — PathWalkerIT's rung-jump traces show
	 * both materials rising with forward pressed into the wall and the jump key not
	 * held, the vine's bot started at the flush rest those climbs end at and seated
	 * back whenever the sim wedges it in the wall behind the non-solid plate — and
	 * press the leap the tick the body hangs at the top rung off the ground,
	 * holding forward (and the sprint key as the pace asks) with the yaw aimed at
	 * the landing, the jump held exactly while the body is still inside the
	 * column's cell and cut the tick its feet leave it —
	 * {@code PathWalker.climbTakeOff}'s press. The fixture is
	 * {@code PathWalkerIT.climbJumpOff} in the +z convention: a three-rung ladder
	 * or vine column on a single pedestal against a wall stub, and a shelf over a
	 * void whose top is the top rung's own level, one below it or two below it. The
	 * flight is read from the press: the apex above the press's feet, the ticks to
	 * the arc's return to that level, and the carry from the column's centre and
	 * its face; the outcome records whether the gap of 1, 2 or 3 columns is made,
	 * on a settled footing — a tick of ground with the feet still above the shelf's
	 * top is the leap grazing its edge, as the walker's own leap does before it
	 * springs onto the shelf.
	 */
	@Test
	void measureHungRungTakeoffs() throws Exception {
		var roster = roster();
		var structure = structure();
		var results = new ArrayList<Result>();
		try {
			for (int round = 1; round <= REPEATS; round++) {
				for (var aCase : hangCases()) {
					results.add(run(roster, structure, aCase, round));
				}
			}
		} finally {
			cleanUp(roster);
			clear(structure);
			hangReport(results);
		}
		var rows = group(results);
		// The fixture hangs and leaps, every round, on the rows the search rests on.
		for (var key : List.of("hang-ladder-1", "hang-ladder-1-fast", "hang-vine-1", "hang-vine-1-fast")) {
			assertHung(rows, key);
		}
		// CLM's finding, pinned: the hang leap's flight carries ~1.4 blocks from the
		// column's centre walked and ~1.6-1.7 with the sprint key, both materials,
		// at the drops that clear the shelf's edge — 0.8 and 0.5 of the free jump's
		// 1.85 and 3.34. The vine's bot hangs 0.2 proud of the centre, flush at the
		// wall, so its centre-read carries run 0.03-0.09 past the ladder's.
		assertCarry(rows, "hang-ladder-1-down1", 1.43, 0.05);
		assertCarry(rows, "hang-ladder-1-down1-fast", 1.59, 0.05);
		assertCarry(rows, "hang-vine-1-down1", 1.46, 0.05);
		assertCarry(rows, "hang-vine-1-down1-fast", 1.68, 0.05);
		// The correction this suite exists for: a level landing one cell out is MADE,
		// both paces and materials, not refused as the first rig's readings said. The
		// leap grazes the shelf's edge a hair above its top and the body walks onto
		// it, exactly the sequence PathWalkerIT's rung-jump trace lands by; an early
		// classifier stopped the run at the graze and scored the lean as a fall.
		for (var key : List.of("hang-ladder-1", "hang-ladder-1-fast", "hang-vine-1", "hang-vine-1-fast")) {
			assertOutcomes(rows, key, "landed");
		}
		// A level landing two cells out is never made, and no gap-3 landing is, at
		// any drop the rows measured; gap 2 is made only at a two-block drop with
		// the sprint key (both rows of it land, pinned below with the gap-1 drops).
		for (var key : List.of("hang-ladder-2", "hang-ladder-2-fast", "hang-ladder-2-down1", "hang-ladder-2-down1-fast",
				"hang-ladder-2-down2", "hang-ladder-3", "hang-ladder-3-fast", "hang-ladder-3-down1",
				"hang-ladder-3-down1-fast", "hang-ladder-3-down2", "hang-ladder-3-down2-fast", "hang-vine-2",
				"hang-vine-2-fast", "hang-vine-2-down1", "hang-vine-2-down1-fast", "hang-vine-2-down2", "hang-vine-3",
				"hang-vine-3-fast", "hang-vine-3-down1", "hang-vine-3-down1-fast", "hang-vine-3-down2",
				"hang-vine-3-down2-fast")) {
			assertNeverLanded(rows, key);
		}
		// The leaps that do land: every gap-1 row, one or two down, either pace,
		// either material, and both gap-2 rows of sprint and two down.
		for (var key : List.of("hang-ladder-1-down1", "hang-ladder-1-down1-fast", "hang-ladder-1-down2",
				"hang-ladder-1-down2-fast", "hang-vine-1-down1", "hang-vine-1-down1-fast", "hang-vine-1-down2",
				"hang-vine-1-down2-fast", "hang-ladder-2-down2-fast", "hang-vine-2-down2-fast")) {
			assertHung(rows, key);
			assertOutcomes(rows, key, "landed");
		}
	}

	/** Pins that a row's bot left a hang on the rung, every round. */
	private static void assertHung(Map<String, List<Result>> rows, String key) {
		var runs = rows.get(key);
		assertNotNull(runs, "row " + key + " was never run: " + rows.keySet());
		for (var r : runs) {
			assertNotNull(r.hang(), "row " + key + " round " + r.round() + " never leapt from a rung");
			assertTrue(r.hang().apex() > 0.4, "row " + key + " round " + r.round() + " rose only " + r.hang().apex());
		}
	}

	/**
	 * Pins the hang jump's carry from the column's centre, every round, within a
	 * tolerance.
	 */
	private static void assertCarry(Map<String, List<Result>> rows, String key, double want, double tolerance) {
		for (var r : rows.get(key)) {
			assertNotNull(r.hang(), "row " + key + " round " + r.round() + " never leapt from a rung");
			assertTrue(Math.abs(r.hang().carryCentre() - want) <= tolerance, "row " + key + " round " + r.round()
					+ ": carry " + r.hang().carryCentre() + " not within " + tolerance + " of " + want);
		}
	}

	/** Pins every round of a row to one exact outcome. */
	private static void assertOutcomes(Map<String, List<Result>> rows, String key, String want) {
		for (var r : rows.get(key)) {
			assertTrue(want.equals(r.outcome()),
					"row " + key + " round " + r.round() + " ended " + r.outcome() + ", not " + want);
		}
	}

	/** Pins that no round of a row landed on its shelf. */
	private static void assertNeverLanded(Map<String, List<Result>> rows, String key) {
		for (var r : rows.get(key)) {
			assertTrue(!"landed".equals(r.outcome()), "row " + key + " round " + r.round() + " unexpectedly landed");
		}
	}

	/**
	 * @return the hang jumps: ladder and vine, gaps of 1 to 3 columns, landings
	 *         level, one lower and two lower, walked and with the sprint key
	 */
	private static List<Case> hangCases() {
		var cases = new ArrayList<Case>();
		for (var vine : new boolean[]{false, true}) {
			var family = vine ? "vine" : "ladder";
			for (int gap = 1; gap <= 3; gap++) {
				for (int rise : new int[]{0, -1, -2}) {
					cases.add(hang(family, gap, rise, false, vine));
					cases.add(hang(family, gap, rise, true, vine));
				}
			}
		}
		return cases;
	}

	/**
	 * A hang jump over {@code gap} columns: the landing cell stands {@code gap + 1}
	 * out.
	 */
	private static Case hang(String family, int gap, int rise, boolean sprint, boolean vine) {
		var name = "hang-" + family + "-" + gap + (rise == 0 ? "" : "-down" + -rise) + (sprint ? "-fast" : "");
		return new Case(name, Shape.HANG, 0, gap + 1, rise, null, false, false, false, sprint, true, TAKE_OFF, false,
				Double.NaN, vine);
	}

	/**
	 * @return the press-to-crossing carry of a hang run, or null when it never hung
	 */
	private static HangRow hangRow(Drive drive) {
		if (drive.hangPress < 0) {
			return null;
		}
		var y0 = drive.hangY;
		var centreZ = drive.structure.cz + 0.5;
		var faceZ = drive.structure.cz + 1.0;
		var samples = drive.samples;
		var pressZ = Double.NaN;
		var peak = y0;
		var crossZ = Double.NaN;
		var crossTick = Double.NaN;
		var rose = false;
		for (int i = 1; i < samples.size(); i++) {
			var c = samples.get(i);
			var p = samples.get(i - 1);
			if (c[0] == drive.hangPress) {
				pressZ = c[3];
			}
			if (c[0] < drive.hangPress) {
				continue;
			}
			peak = Math.max(peak, c[2]);
			if (c[2] >= y0 + 0.15) {
				rose = true;
			}
			if (rose && Double.isNaN(crossTick) && p[0] >= drive.hangPress && p[2] >= y0 - 0.02 && c[2] < y0 - 0.02) {
				// The descent crosses the press's feet level between these two ticks.
				var t = (p[2] - (y0 - 0.02)) / (p[2] - c[2]);
				crossZ = p[3] + (c[3] - p[3]) * t;
				crossTick = p[0] + t;
			}
		}
		if (Double.isNaN(crossTick) && !Double.isNaN(drive.touchCarryZ)) {
			// The body came down at its own level (a landing even with the press): the
			// crossing is the touchdown.
			crossZ = drive.touchCarryZ;
			crossTick = drive.touchTick;
		}
		var touch = drive.touchTick < 0 ? Double.NaN : drive.touchTick - drive.hangPress;
		var touchCarry = Double.isNaN(drive.touchCarryZ) ? Double.NaN : drive.touchCarryZ - centreZ;
		return new HangRow(pressZ - centreZ, crossZ - centreZ, crossZ - faceZ, peak - y0, crossTick - drive.hangPress,
				touch, touchCarry);
	}

	/**
	 * Writes the hang table beside the reach reports, and prints it for the log.
	 */
	private static void hangReport(List<Result> results) throws IOException {
		var rows = group(results);
		var table = new StringBuilder("""
				# Parkour hang-rung jumps (measured by ParkourReachIT, Story 7.16's CLM)

				One bot per case and round on the `PathWalkerIT.climbJumpOff` fixture in the
				+z convention: a three-rung ladder or vine column on a single pedestal
				against a wall stub, the landing shelf `dz` cells from the column's centre
				(gap = dz − 1 columns of void), its top at the top rung's level (`-down`
				rows: one or two lower). The bot climbs the way the walker's rung-jump
				traces show it climb — both materials with forward pressed into the wall,
				no jump key, the vine started flush at the wall where its good climbs
				rest and seated back if a round wedges past the plate — and leaps the
				tick its body hangs at the top rung off the
				ground: forward held, sprint as the pace asks, yaw aimed at the landing,
				jump pressed fresh and held while the body's feet are inside the column's
				cell, cut the tick they leave it (`PathWalker.climbTakeOff`). The run ends
				on a settled footing past the column: the leap can graze the shelf's edge,
				grounded a tick with its feet above the shelf's top, and spring onto it.

				`press` is the leap's z off the column's centre (negative: the climber
				stands proud of the wall, inside the centre line). `carry` is the z where
				the descent crosses the press's feet level, from the column's **centre**
				and from its **face** (+0.5 apart): the reach a climb take-off really
				gives, unlike the `climb-*` rows, which start a block past the column.
				`apex` is above the press's feet, `air` the press-to-crossing ticks,
				`touch` the press-to-ground ticks and its carry (the flight that ended
				by falling onto the shelf, the pit, or nothing in the watch window).
				Each case ran 3 rounds; min / median / max, ticks never wall clock.
				Outcomes as in `parkour-reach.md`: `landed` on the case's shelf, `fell`
				into the pit, `short` when the body never left the column, `none` when it
				never leapt from a hang.

				| case | pace | outcomes | press | carry centre | carry face | apex | air | touch | touch carry |
				|---|---|---|---|---|---|---|---|---|---|
				""");
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var hung = runs.stream().map(Result::hang).filter(Objects::nonNull).toList();
			table.append("| ").append(runs.getFirst().run()).append(" | ").append(runs.getFirst().run().pace())
					.append(" | ").append(runs.stream().map(Result::outcome).collect(Collectors.joining("/")))
					.append(" | ").append(triple(hung.stream().map(HangRow::press).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::carryCentre).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::carryFace).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::apex).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::air).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::touch).toList())).append(" | ")
					.append(triple(hung.stream().map(HangRow::touchCarry).toList())).append(" |\n");
		}
		// Runs that never leapt from a hang: their climb, if it went anywhere, is in
		// the trace (capped), so a stall can be read off the report itself.
		for (var r : results) {
			if (r.hang() == null) {
				table.append("\n`").append(r.run().name()).append("` round ").append(r.round())
						.append(" never pressed the leap; first 48 ticks:\n\n```\n");
				for (var line : r.trace().subList(0, Math.min(48, r.trace().size()))) {
					table.append(line).append('\n');
				}
				table.append("```\n");
			}
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach-hang.md"), table);
		System.out.println("HANG " + table);
		System.out.println("HANG wrote " + reports.resolve("parkour-reach-hang.md").toAbsolutePath());
	}

	/** One leaf measurement's outcome, for the table and the assertions. */
	private record LeafRow(LeafSide side, boolean diag, String pace, boolean runup, double lscWalk, double reach,
			double peak, int airTicks) {

		@Override
		public String toString() {
			return "%s %s %s %s: LSC %.3f reach %.3f peak %.2f air %d".formatted(side, diag ? "2-1" : "str", pace,
					runup ? "runup" : "stand", lscWalk, reach, peak, airTicks);
		}
	}

	private static LeafRow leafRow(List<LeafRow> rows, LeafSide side, boolean diag, String pace, boolean runup) {
		return rows.stream()
				.filter(r -> r.side() == side && r.diag() == diag && r.pace().equals(pace) && r.runup() == runup)
				.findFirst().orElseThrow(() -> new AssertionError("no leaf row " + side + " " + pace));
	}

	/**
	 * Walks one leaf geometry off its plate (no jump) to read the last standing
	 * centre, then jumps with the key pressed at that centre, and reports the reach
	 * over an open pit.
	 */
	private static LeafRow leafMeasure(Structure structure, BotRoster roster, LeafSide side, boolean diag,
			boolean sprint, boolean runup) throws Exception {
		var facing = leafFacing(side, diag);
		var ux = diag ? 2 / Math.sqrt(5) : 0;
		var uz = diag ? 1 / Math.sqrt(5) : 1;
		var s = leafStart(side, diag, runup);
		// The plate cell is a void with only the trapdoor top; a run-up stands a deck
		// of full blocks behind it along the approach.
		PaperServer.onMain(() -> {
			structure.clear();
			box(structure, -12, PIT_Y, -12, 12, PIT_Y, 12, PIT);
			if (runup) {
				leafRunup(structure, diag);
			}
			leafPlate(structure, facing);
			return null;
		});
		// Walk-off: read the last centre the body still stands at.
		var walk = driveLeaf(structure, roster, ux, uz, s[0], s[1], sprint, Double.NaN);
		var lsc = walk.lastStand;
		// Jump pressed at that centre; over the open pit, reach is the along-distance
		// where the arc returns to the take-off feet level.
		var jump = driveLeaf(structure, roster, ux, uz, s[0], s[1], sprint, lsc);
		return new LeafRow(side, diag, sprint ? "SPRINT" : "WALK", runup, lsc, jump.reach, jump.peak, jump.airTicks);
	}

	/**
	 * Drives a bot forward along {@code (ux,uz)} from the block-local start, either
	 * holding no key (a walk-off) or pressing jump when grounded past
	 * {@code press}; samples each tick and reads the trajectory back.
	 */
	private static LeafTrace driveLeaf(Structure structure, BotRoster roster, double ux, double uz, double startLx,
			double startLz, boolean sprint, double press) throws Exception {
		var yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
		var originX = structure.cx;
		var originZ = structure.cz;
		var bot = PaperServer.onMain(
				() -> roster.spawn(NAME, new Location(structure.world, originX + startLx, FEET_Y, originZ + startLz)));
		PaperServer.awaitTicks(6);
		var drive = new LeafDrive(bot, ux, uz, sprint, press, yaw, originX, originZ);
		try {
			register(drive);
			PaperServer.awaitUntil(drive::done, 70);
		} finally {
			PaperServer.onMain(() -> {
				HandlerList.unregisterAll(drive);
				roster.remove(bot);
				return null;
			});
		}
		return PaperServer.onMain(drive::trace);
	}

	/** What a driven leaf walk or jump produced. */
	private record LeafTrace(double lastStand, double reach, double peak, int airTicks) {
	}

	/** Forward-held drive; presses jump at the measured last-standing centre. */
	private static final class LeafDrive implements Listener {

		final Bot bot;
		final double ux;
		final double uz;
		final boolean sprint;
		final double press;
		final float yaw;
		final int originX;
		final int originZ;
		final List<double[]> samples = new ArrayList<>();
		int ticks;
		int jumpUntil = -1;
		int pressTick = -1;
		double lastStand = Double.NaN;
		double peak = -1e9;
		int landTick = -1;
		volatile boolean finished;

		LeafDrive(Bot bot, double ux, double uz, boolean sprint, double press, float yaw, int originX, int originZ) {
			this.bot = bot;
			this.ux = ux;
			this.uz = uz;
			this.sprint = sprint;
			this.press = press;
			this.yaw = yaw;
			this.originX = originX;
			this.originZ = originZ;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished) {
				return;
			}
			ticks++;
			bot.setForward(true);
			bot.setSprint(sprint);
			bot.setLook(yaw, 0f);
			bot.setHeading(yaw);
			var here = bot.player().getLocation();
			var lx = here.getX() - originX;
			var lz = here.getZ() - originZ;
			var y = here.getY();
			var onGround = bot.player().isOnGround();
			var along = lx * ux + lz * uz;
			var standing = onGround && y >= FEET_Y - 0.4;
			if (standing) {
				lastStand = Double.isNaN(lastStand) ? along : Math.max(lastStand, along);
			}
			if (!Double.isNaN(press) && pressTick < 0) {
				if (standing && along >= press) {
					// The perfect walker's last standing tick: press jump here.
					pressTick = ticks;
					jumpUntil = ticks + JUMP_TICKS;
					bot.setJump(true);
				}
			} else if (pressTick >= 0) {
				bot.setJump(ticks <= jumpUntil);
				if (ticks > jumpUntil) {
					// The arc has peaked: mark the first tick back at take-off level.
					if (y <= FEET_Y - 0.02 && landTick < 0) {
						landTick = ticks;
					}
				}
			}
			peak = Math.max(peak, y);
			samples.add(new double[]{ticks, lx, lz, y, onGround ? 1 : 0, along});
			if (ended()) {
				finished = true;
			}
		}

		private boolean ended() {
			if (ticks >= 60) {
				return true;
			}
			if (Double.isNaN(press)) {
				return ticks >= 8 && !Double.isNaN(lastStand) && samples.get(samples.size() - 1)[3] <= PIT_Y + 1.7;
			}
			return pressTick >= 0 && landTick > 0;
		}

		boolean done() {
			return finished;
		}

		LeafTrace trace() {
			// The reach is the along-distance where the descent returns to take-off
			// level, interpolated across the tick that crossed it.
			var reach = Double.NaN;
			var airTicks = -1;
			if (!Double.isNaN(press) && pressTick >= 0) {
				for (int i = 1; i < samples.size(); i++) {
					var p = samples.get(i - 1);
					var c = samples.get(i);
					if (c[0] > jumpUntil && p[3] >= FEET_Y - 0.02 && c[3] < FEET_Y - 0.02) {
						var t = (p[3] - (FEET_Y - 0.02)) / (p[3] - c[3]);
						reach = p[5] + (c[5] - p[5]) * t;
						airTicks = (int) (c[0] - pressTick);
						break;
					}
				}
				if (Double.isNaN(reach) && !samples.isEmpty()) {
					reach = samples.get(samples.size() - 1)[5];
					airTicks = ticks - pressTick;
				}
			}
			return new LeafTrace(lastStand, reach, peak, airTicks);
		}
	}

	/**
	 * Prints the open trapdoor's collision strip for each facing, to fix the map.
	 */
	private static void dumpLeafStrips(Structure structure) throws Exception {
		for (var face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
			PaperServer.onMain(() -> {
				structure.clear();
				leafPlate(structure, face);
				var b = structure.world.getBlockAt(structure.cx, FLOOR_Y, structure.cz);
				var sb = new StringBuilder("LEAFSTRIP " + face + ":");
				for (var bb : b.getCollisionShape().getBoundingBoxes()) {
					sb.append(String.format(Locale.ROOT, " x%.4f..%.4f z%.4f..%.4f y%.4f..%.4f;", bb.getMinX(),
							bb.getMaxX(), bb.getMinZ(), bb.getMaxZ(), bb.getMinY(), bb.getMaxY()));
				}
				System.out.println(sb);
				return null;
			});
		}
	}

	private static void leafPlate(Structure structure, BlockFace facing) {
		var d = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
		d.setFacing(facing);
		d.setHalf(TrapDoor.Half.TOP);
		d.setOpen(true);
		var b = structure.world.getBlockAt(structure.cx, FLOOR_Y, structure.cz);
		b.setBlockData(d, false);
		structure.placed.add(b);
	}

	/** A deck of full blocks behind the plate, along the approach for a run-up. */
	private static void leafRunup(Structure structure, boolean diag) {
		if (diag) {
			box(structure, -10, FLOOR_Y, -10, -1, FLOOR_Y, 10, DECK);
		} else {
			box(structure, -2, FLOOR_Y, -10, 2, FLOOR_Y, -1, DECK);
		}
	}

	/** Which open-trapdoor facing puts the plate on the given edge of the hop. */
	private static BlockFace leafFacing(LeafSide side, boolean diag) {
		// Open plate sits on the edge opposite its facing: NORTH = +z, SOUTH = -z,
		// WEST = +x, EAST = -x. For a straight +z hop far = +z, near = -z, side = +x;
		// for a (2,1) (dominant +x) far = +x, near = -x, side = +z.
		if (diag) {
			return switch (side) {
				case FAR -> BlockFace.WEST;
				case NEAR -> BlockFace.EAST;
				case SIDE -> BlockFace.NORTH;
			};
		}
		return switch (side) {
			case FAR -> BlockFace.NORTH;
			case NEAR -> BlockFace.SOUTH;
			case SIDE -> BlockFace.WEST;
		};
	}

	/**
	 * @return the block-local start centre, on or just behind the plate for a
	 *         stand, or far down a run-up deck
	 */
	private static double[] leafStart(LeafSide side, boolean diag, boolean runup) {
		if (runup) {
			// Straight only: start on the deck well behind the plate.
			return new double[]{side == LeafSide.SIDE ? 0.9 : 0.5, -7.0};
		}
		if (diag) {
			// Standing on the plate cell, the body centred where that strip supports.
			return switch (side) {
				case FAR -> new double[]{0.7, 0.3};
				case NEAR -> new double[]{0.1, 0.3};
				case SIDE -> new double[]{0.3, 0.9};
			};
		}
		return switch (side) {
			case FAR -> new double[]{0.5, 0.6};
			case NEAR -> new double[]{0.5, -0.05};
			case SIDE -> new double[]{0.9, 0.2};
		};
	}

	/** Writes the leaf table beside the reach report, and prints it for the log. */
	private static void leafReport(List<LeafRow> rows) throws IOException {
		var table = new StringBuilder("""
				# Parkour leaf take-offs (open trapdoor), measured by ParkourReachIT W5M

				The body's box overhangs the plate by 0.3, so the last standing centre
				(LSC) is read by a walk-off, then the jump is pressed there. `reach` is
				the along-distance (from the cell's far-face origin) where the arc returns
				to the take-off feet level over an open pit; a gap of D cells is made
				exactly when reach reaches face D (a 2-block gap is face z = 3, a 3-block
				gap face z = 4). A full-block take-off leaves at face + 0.3 = LSC 1.3, so
				each side's offset from it is LSC - 1.3. `runup` starts a deck of full
				blocks behind the plate. Every row peaks at the free apex and takes the
				same air ticks: the leaf moves the take-off point, not the flight.

				| side | hop | pace | start | LSC | offset vs full | reach | peak | air |
				|---|---|---|---|---|---|---|---|---|
				""");
		for (var r : rows) {
			table.append("| ").append(r.side()).append(" | ").append(r.diag() ? "2-1" : "straight").append(" | ")
					.append(r.pace()).append(" | ").append(r.runup() ? "runup" : "stand").append(" | ")
					.append(fmt(r.lscWalk())).append(" | ").append(fmt(r.lscWalk() - 1.3)).append(" | ")
					.append(fmt(r.reach())).append(" | ").append(fmt(r.peak())).append(" | ").append(r.airTicks())
					.append(" |\n");
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach-leaf.md"), table);
		System.out.println("LEAF " + table);
		System.out.println("LEAF wrote " + reports.resolve("parkour-reach-leaf.md").toAbsolutePath());
	}

	// Story 7.23's M1: a FASTEST hop onto a NEAR plate. The course is the Jardin
	// hedge's landing shape - an open spruce trapdoor nailed to the face of the
	// landing cell the hop comes from (its panel x 0.8125..1, the band it stands
	// its aim on 0.5625..1.25, aim 0.90625), air beyond the panel, and a floor two
	// below it: that floor is where a miss comes down. Unlike every other suite of
	// this class, the bot is driven by the real PathWalker, over a hand-built
	// hinted path (no search: S1 will change what the search offers, and these
	// rows must outlive that). The table and per-tick CSV go to
	// build/reports/parkour-reach-near-plate.md.
	//
	// What the flown hops measured, once the come-down is sampled at a rest height
	// (the first grounded tick standing at the plate's top or the floor's, not the
	// touchdown transient) and read physically: the brake ends every FASTEST
	// come-down on the panel - the deepest rides 0.0471 past the band's far edge
	// onto the lip, stood there on 0.0029 of raw overlap the grip rule refuses, and
	// none falls (NEAR_LAND_CARRY 0.05). The diagonals press 0.30..0.45 and no
	// finer: lineUpYaw pulls an aligned run-up onto the seam's line before the
	// stride's worth is spent, so the press saturates there; straights sweep
	// 0.31..0.56. W2's finding, recorded not asserted: both open-diagonal families
	// at phase 16 (6 runs) come down inside the band but across the cell's south
	// edge (z 0.02), the walker does not count that as arriving, steps back to the
	// take-off and re-leaps - status WALKING at sample end, visible in the table's
	// status column.

	/** The feet level of the course's platforms at the plate's top. */
	private static final int NEAR_PLATE_Y = FEET_Y + 2;

	/** The band of the near plate across x, and its aim: see the block above. */
	private static final double NEAR_BAND_LO = 0.5625;
	private static final double NEAR_BAND_HI = 1.25;
	private static final double NEAR_AIM = 0.90625;

	/**
	 * Diagonal approach phases: the spawn slides along the runway by 1/80 of a cell
	 * — a stride's worth would be 0.2456, but the measured press saturates at 0.46
	 * (the line-up holds the body on its line well before the seam), so these
	 * phases sweep the press 0.30..0.46 as far as this course lets; the cross-lane
	 * and across-runway slides were probed and barely moved it.
	 */
	private static final int NEAR_DIAG_PHASES = 24;

	/** Straight approach phases: the spawn slides ALONG the runway, a fortieth. */
	private static final int NEAR_STRAIGHT_PHASES = 11;

	/** How far the phase slides slide the spawn, along, or the lane across. */
	private static final double NEAR_PHASE_STEP = 0.025;

	/** Diagonal slide step: 1/80 of a cell, half a stride across the phases. */
	private static final double NEAR_DIAG_STEP = 0.0125;

	/** One FASTEST stride, in blocks a tick: the press window the phases sweep. */
	private static final double NEAR_STRIDE = 0.2456;

	/** The map's bot step height, as {@code PathWalkerIT}'s hedge rows give it. */
	private static final double NEAR_STEP_HEIGHT = 1.1;

	/**
	 * Ticks the bot stands on the runway before the walker takes it: the hedge's.
	 */
	private static final int NEAR_SETTLE = 10;

	/** Ticks sampled after the body comes down, to see what the brake left. */
	private static final int NEAR_AFTER_DOWN = 8;

	/** Ticks a run is watched at most: the hop is long over well inside. */
	private static final int NEAR_WATCH = 90;

	/**
	 * One measured hop: the landing is one cell off both axes (the hedge's adjacent
	 * diagonal) or two cells straight over one void column (the same plate met
	 * along an axis, the shape {@code leafLanding} is asked about on gaps); the arc
	 * is capped by a hedge roof or open; the take-off is a full block flush with
	 * the plate top or the same with a moss carpet on it, as the hedge has; and the
	 * run-up starts at {@code phase} steps along the runway — 1/80 of a cell for a
	 * diagonal, 1/40 for a straight.
	 */
	private record NearCase(String name, boolean diag, boolean capped, boolean carpet, int phase) {

		/** The take-off cell's x: the diagonal is adjacent, the gap one out. */
		int takeOffX() {
			return diag ? 1 : 2;
		}

		/** The run's row: the diagonal leaves the landing one cell of z. */
		int runZ() {
			return diag ? 1 : 0;
		}

		/** How far east of the grid's first cell the run-up starts: phases slide. */
		double offset() {
			return phase * (diag ? NEAR_DIAG_STEP : NEAR_PHASE_STEP);
		}
	}

	/**
	 * What one run left: the outcome at the come-down — the first tick back on the
	 * ground whose y the next tick keeps, the body standing at rest ({@code plate}
	 * on the panel, {@code floor} the two-below floor past the band, {@code short}
	 * the same floor short of it, {@code else} nowhere either) — the take-off's
	 * past at the press, the flight's and brake's ticks, where the centre came
	 * down, its distance past the band's far edge and past the aim (positive is
	 * beyond), the deepest past of any tick of the flight and settle, the
	 * come-down's own ticks: the westmost centre, lowest y, and the least overlap
	 * of the body's box with the panel's face, and the ticks it ran.
	 */
	private record NearRun(NearCase aCase, int round, String outcome, double pressPast, int airTicks, int brakeTicks,
			double downX, double downY, double downZ, double pastBand, double pastAim, double maxPastBand,
			double postMinX, double postMinY, double minOverlap, int ticks, String lastStatus, int fails,
			double healthBefore, double healthAfter, List<String> trace) {

		@Override
		public String toString() {
			return ("%s round %d -> %s at (%s, %s, %s), past band %s, aim %s, max %s, post %s/%s, overlap %s, "
					+ "press %s, air %d, brake %d").formatted(aCase.name(), round, outcome, fmt(downX), fmt(downY),
							fmt(downZ), fmt(pastBand), fmt(pastAim), fmt(maxPastBand), fmt(postMinX), fmt(postMinY),
							fmt(minOverlap), fmt(pressPast), airTicks, brakeTicks);
		}
	}

	/**
	 * A hand-built hinted path: {@code hopAt} is the one point of {@code move},
	 * else all walk.
	 */
	private record Hop(List<Location> points, PathMove move, int hopAt, double charged, double apex,
			int takeOff) implements HintedPathResult {

		@Override
		public PathMove getMove(int index) {
			if (index == 0) {
				return PathMove.START;
			}
			return index == hopAt ? move : PathMove.WALK;
		}

		@Override
		public double parkourCharged(int index) {
			return index == hopAt ? charged : 0;
		}

		@Override
		public double parkourApex(int index) {
			return index == hopAt ? apex : 0;
		}

		@Override
		public int parkourTakeOff(int index) {
			return index == hopAt ? takeOff : 0;
		}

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
			return true;
		}
	}

	/**
	 * M1: how far past a near plate's band a FASTEST hop comes down, measured with
	 * the real {@code PathWalker} following a hand-built hinted path.
	 *
	 * <p>
	 * Each row builds the course (take-off column, five-cell runway along -x, the
	 * landing cell with its east-nailed open trapdoor plate over its bottom-half
	 * twin, the floor two below, and for the capped rows a closed top-half trapdoor
	 * roof over the take-off's column, one cell either side - the hedge's roof at
	 * 186 13 102..104, underside 0.95 of apex room off the carpet), the hinted path
	 * (runway points, the take-off, then the landing as {@link PathMove#PARKOUR}
	 * with the charge and apex the search would record for that hop:
	 * {@link ParkourReach#charged} of the cell travel, and the ceiling's cap), and
	 * the bot settled 10 ticks on the runway at the row's phase, walked at
	 * {@link Pace#FASTEST} with the map's 1.1 step height. The sample ends 8 ticks
	 * after the body comes down. Every row runs {@link #REPEATS} rounds; the
	 * outcome, the come-down and its past are read off the first tick back on the
	 * ground, the past along the plate's thin axis from the band's far edge and the
	 * aim.
	 * </p>
	 */
	@Test
	void measureNearPlateLandingOvershoot() throws Exception {
		var roster = roster();
		var structure = structure();
		var runs = new ArrayList<NearRun>();
		try {
			for (int round = 1; round <= REPEATS; round++) {
				for (var aCase : nearCases()) {
					runs.add(nearRun(roster, structure, aCase, round));
				}
			}
		} finally {
			cleanUp(roster);
			clear(structure);
			nearReport(runs);
		}
		// Every row flew its hop from the seam and came down where the course reads:
		// never refused, never failed a move, never hurt.
		for (var r : runs) {
			assertTrue(r.pressPast() >= ParkourReach.GAP_TAKEOFF - 0.001, "row " + r.aCase().name() + " round "
					+ r.round() + " left at past " + fmt(r.pressPast()) + ", before the seam");
			assertTrue(r.airTicks() > 0, "row " + r.aCase().name() + " round " + r.round() + " never flew: " + r);
			assertTrue(!"else".equals(r.outcome()) && !"none".equals(r.outcome()),
					"row " + r.aCase().name() + " round " + r.round() + " came down elsewhere: " + r);
			assertEquals(0, r.fails(), "row " + r.aCase().name() + " round " + r.round() + " failed a move");
			assertEquals(r.healthBefore(), r.healthAfter(), 1e-3,
					"row " + r.aCase().name() + " round " + r.round() + " lost health");
		}
		// The run-up's press keeps its seam: no later than one stride past it and a
		// small margin, and every row-family's phases sweep that window.
		for (var r : runs) {
			assertTrue(r.pressPast() <= ParkourReach.GAP_TAKEOFF + NEAR_STRIDE + 0.05,
					"row " + r.aCase().name() + " round " + r.round() + " pressed " + fmt(r.pressPast())
							+ " past the take-off: over the seam plus a stride and margin");
		}
		var byFamily = runs.stream().collect(Collectors.groupingBy(
				r -> r.aCase().name().replaceFirst("-phase\\d+$", ""), LinkedHashMap::new, Collectors.toList()));
		for (var family : byFamily.entrySet()) {
			var presses = family.getValue().stream().mapToDouble(NearRun::pressPast).summaryStatistics();
			// The diagonals press 0.30..0.46 no finer: lineUpYaw pulls an aligned
			// run-up onto the seam's line well before it, so the press saturates near
			// one tick past the stride's start. Straights, with no line-up to cross,
			// sweep the stride itself.
			var bar = family.getKey().contains("-diag-") ? 0.15 : 0.22;
			assertTrue(presses.getMax() - presses.getMin() >= bar, "family " + family.getKey() + " presses span "
					+ fmt(presses.getMax() - presses.getMin()) + ", under " + bar + ": the phases do not sweep it");
		}
		// M1's finding, pinned as the NEAR_LAND_* laws: the real walker's brake
		// brings every one of these aligned-run-up hops down on its plate; no tick of
		// the flight and its settle carries past the band by more than the law; the
		// come-down never rides further than NEAR_LAND_SHORT of the aim; and the
		// settled ticks never leave the panel's reach or its height.
		for (var r : runs) {
			assertEquals("plate", r.outcome(),
					"row " + r.aCase().name() + " round " + r.round() + " came down off the plate: " + r);
			assertTrue(r.maxPastBand() <= ParkourReach.NEAR_LAND_CARRY,
					"row " + r.aCase().name() + " round " + r.round() + " carried " + fmt(r.maxPastBand())
							+ " past the band's far edge, past law " + ParkourReach.NEAR_LAND_CARRY);
			assertTrue(r.pastAim() >= -ParkourReach.NEAR_LAND_SHORT,
					"row " + r.aCase().name() + " round " + r.round() + " came down " + fmt(-r.pastAim())
							+ " short of the aim, over law " + ParkourReach.NEAR_LAND_SHORT);
			assertTrue(r.postMinX() >= 0.8125 - BlockModel.BODY_HALF_WIDTH,
					"row " + r.aCase().name() + " round " + r.round() + " slid west of the panel's standable face "
							+ "after the come-down: centre " + fmt(r.postMinX()));
			assertTrue(r.postMinY() >= r.downY() - 0.05,
					"row " + r.aCase().name() + " round " + r.round()
							+ " dropped off its come-down height after touchdown: y " + fmt(r.postMinY()) + " vs "
							+ fmt(r.downY()));
		}
	}

	/**
	 * @return the eight hop shapes — diagonal and straight gap, capped and open,
	 *         block and carpet — diagonals at {@link #NEAR_DIAG_PHASES} crosswise
	 *         phases, straights at {@link #NEAR_STRAIGHT_PHASES} longitudinal ones
	 */
	private static List<NearCase> nearCases() {
		var cases = new ArrayList<NearCase>();
		for (var diag : new boolean[]{true, false}) {
			for (var capped : new boolean[]{true, false}) {
				for (var carpet : new boolean[]{false, true}) {
					for (int phase = 0; phase < (diag ? NEAR_DIAG_PHASES : NEAR_STRAIGHT_PHASES); phase++) {
						var name = "near-%s-%s-%s-phase%d".formatted(diag ? "diag" : "straight",
								capped ? "capped" : "open", carpet ? "carpet" : "block", phase);
						cases.add(new NearCase(name, diag, capped, carpet, phase));
					}
				}
			}
		}
		return cases;
	}

	/**
	 * One run: build the course, hand the walker its path, settle, drive, and read
	 * the hop off the tick-by-tick sample.
	 */
	private static NearRun nearRun(BotRoster roster, Structure structure, NearCase aCase, int round) throws Exception {
		var z = aCase.runZ();
		var takeOff = aCase.takeOffX();
		var events = new MoveEvents(NAME);
		Bot bot = null;
		NearDrive drive = null;
		try {
			var from = PaperServer.onMain(() -> {
				structure.clear();
				nearPlateCourse(structure, aCase);
				return new Location(structure.world, structure.cx + takeOff + 4.5 + aCase.offset(),
						aCase.carpet() ? NEAR_PLATE_Y + 0.0625 : NEAR_PLATE_Y, structure.cz + z + 0.5);
			});
			register(events);
			bot = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, from);
				spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(NEAR_STEP_HEIGHT);
				return spawned;
			});
			PaperServer.awaitTicks(NEAR_SETTLE);
			var walked = bot;
			var started = PaperServer.onMain(() -> {
				var walker = new PathWalker(walked.body());
				walker.setPace(Pace.FASTEST);
				walker.follow(nearPath(structure, aCase));
				var d = new NearDrive(walked, walker, aCase, round, structure);
				Bukkit.getPluginManager().registerEvents(d, PaperServer.plugin());
				return d;
			});
			drive = started;
			PaperServer.awaitUntil(started::done, NEAR_WATCH + 40);
			var watchedBot = bot;
			var done = PaperServer.onMain(() -> started.result(watchedBot, events.fails.size()));
			System.out.println("NEARPLATE " + done + ", status " + done.lastStatus() + ", ticks " + done.ticks());
			return done;
		} finally {
			var runner = bot;
			var listener = drive;
			PaperServer.onMain(() -> {
				HandlerList.unregisterAll(events);
				if (listener != null) {
					HandlerList.unregisterAll(listener);
				}
				if (runner != null) {
					roster.remove(runner);
				}
				return null;
			});
		}
	}

	/**
	 * The course: a floor two below the whole box (a miss falls onto it), the
	 * take-off column and its runway with their tops at the plate's own level, the
	 * landing's east-nailed open trapdoor over its bottom-half twin, and the roof
	 * over the take-off's column where the row is capped. The centre column is the
	 * landing cell.
	 */
	private static void nearPlateCourse(Structure structure, NearCase aCase) {
		var z = aCase.runZ();
		var takeOff = aCase.takeOffX();
		box(structure, -10, FLOOR_Y, -10, 10, FLOOR_Y, 10, DECK);
		box(structure, takeOff, FEET_Y, z, takeOff + 5, FEET_Y + 1, z, DECK);
		if (aCase.carpet()) {
			box(structure, takeOff, NEAR_PLATE_Y, z, takeOff + 5, NEAR_PLATE_Y, z, Material.MOSS_CARPET);
		}
		plate(structure, 0, NEAR_PLATE_Y - 1, TrapDoor.Half.TOP);
		plate(structure, 0, NEAR_PLATE_Y - 2, TrapDoor.Half.BOTTOM);
		if (aCase.capped()) {
			// The roof must reach where the arc tops out: the take-off's column for the
			// adjacent diagonal (the hedge's own roof at 186 13 102..104), and the void
			// column too for the 2-cell gap, whose apex passes there.
			for (int dx = aCase.diag() ? takeOff : 1; dx <= takeOff; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					plate(structure, dx, FEET_Y + 4, dz, TrapDoor.Half.TOP, BlockFace.NORTH, false);
				}
			}
		}
	}

	/**
	 * One west-facing open spruce plate at the cell's east face, the twin shape.
	 */
	private static void plate(Structure structure, int dx, int y, TrapDoor.Half half) {
		plate(structure, dx, y, 0, half, BlockFace.WEST, true);
	}

	/**
	 * One spruce trapdoor: facing puts its open panel on the opposite face, the
	 * half its level within the cell; closed (the roof) it stands flat.
	 */
	private static void plate(Structure structure, int dx, int y, int dz, TrapDoor.Half half, BlockFace facing,
			boolean open) {
		var d = (TrapDoor) Material.SPRUCE_TRAPDOOR.createBlockData();
		d.setFacing(facing);
		d.setHalf(half);
		d.setOpen(open);
		placeData(structure, dx, y, dz, d);
	}

	/**
	 * The hinted path: the runway's five cells walked, the landing as a parkour hop
	 * charged and capped as {@code AStarSearch} would record it for this shape (the
	 * take-off is a full block or its carpet, never a plate, so no back-off).
	 */
	private static Hop nearPath(Structure structure, NearCase aCase) {
		var z = aCase.runZ();
		var takeOff = aCase.takeOffX();
		var points = new ArrayList<Location>();
		for (int dx = takeOff + 4; dx >= takeOff; dx--) {
			points.add(new Location(structure.world, structure.cx + dx + 0.5, NEAR_PLATE_Y, structure.cz + z + 0.5));
		}
		points.add(new Location(structure.world, structure.cx + 0.5, NEAR_PLATE_Y, structure.cz + 0.5));
		var feet = aCase.carpet() ? NEAR_PLATE_Y + 0.0625 : NEAR_PLATE_Y;
		var apex = aCase.capped()
				? Math.min(ParkourReach.APEX, FEET_Y + 4 + 0.8125 - feet - ParkourReach.BODY)
				: ParkourReach.APEX;
		return new Hop(points, PathMove.PARKOUR, points.size() - 1, ParkourReach.charged(Math.hypot(takeOff, z), false),
				apex, ParkourReach.TAKE_OFF_BLOCK);
	}

	/**
	 * Ticks the walker from one bot's event, as {@code PathWalkerIT}'s drive does,
	 * and keeps the flight: the first tick off the ground past the take-off's
	 * centre, the first tick back on it, the first grounded tick standing at a rest
	 * height (the plate's top or the floor's), and the keys the walk held between.
	 */
	private static final class NearDrive implements Listener {

		final Bot bot;
		final PathWalker walker;
		final NearCase aCase;
		final int round;
		final double originX;
		final double originZ;
		final double centreX;
		final double centreZ;
		final double ux;
		final double uz;
		/** Per tick: {x, y, z, past, jump, backward, forward, grounded}. */
		final List<double[]> samples = new ArrayList<>();
		final List<String> trace = new ArrayList<>();
		int ticks;
		int off = -1;
		int down = -1;
		int rest = -1;
		String lastStatus = "-";
		double healthBefore;
		volatile boolean finished;

		NearDrive(Bot bot, PathWalker walker, NearCase aCase, int round, Structure structure) {
			this.bot = bot;
			this.walker = walker;
			this.aCase = aCase;
			this.round = round;
			this.originX = structure.cx;
			this.originZ = structure.cz;
			this.healthBefore = bot.player().getHealth();
			this.centreX = aCase.takeOffX() + 0.5;
			this.centreZ = aCase.runZ() + 0.5;
			var dx = NEAR_AIM - centreX;
			var dz = 0.5 - centreZ;
			var n = Math.hypot(dx, dz);
			this.ux = dx / n;
			this.uz = dz / n;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished) {
				return;
			}
			ticks++;
			var here = bot.player().getLocation();
			var grounded = bot.player().isOnGround();
			var x = here.getX() - originX;
			var z = here.getZ() - originZ;
			var past = (x - centreX) * ux + (z - centreZ) * uz;
			var jump = bot.isJump();
			var back = bot.isBackward();
			var forward = bot.isForward();
			if (off < 0 && !grounded && past > 0.05) {
				// The hop's flight: the body left the ground past the take-off's centre.
				off = ticks;
			} else if (off > 0 && down < 0 && grounded) {
				down = ticks;
			} else if (off < 0 && down < 0 && grounded && x < 1.0 && here.getY() >= NEAR_PLATE_Y - 0.05) {
				// No flight recorded before the body stands on the plate's cell: the
				// stride came down there (a walk-over, never a hop's fall).
				down = ticks;
			}
			var status = walker.tick();
			lastStatus = status.name();
			samples.add(new double[]{x, here.getY(), z, past, jump ? 1 : 0, back ? 1 : 0, forward ? 1 : 0,
					grounded ? 1 : 0});
			trace.add("%s,%d,%d,%.4f,%.4f,%.4f,%s,%s,%s,%s,%.4f,%s".formatted(aCase.name(), round, ticks, x,
					here.getY(), z, grounded, jump, forward, back, past, lastStatus));
			if (off > 0 && rest < 0 && grounded && ticks > off) {
				// The come-down proper: the first grounded tick standing at a rest
				// height - the plate's top or the floor's - not the touchdown's
				// sinking transient, and not a later escape onto other ground.
				if (Math.abs(here.getY() - NEAR_PLATE_Y) < 0.002 || Math.abs(here.getY() - (FLOOR_Y + 1)) < 0.002) {
					rest = ticks;
				}
			}
			if (rest > 0 && ticks >= rest + NEAR_AFTER_DOWN || ticks >= NEAR_WATCH) {
				finished = true;
			}
		}

		boolean done() {
			return finished;
		}

		/**
		 * Reads the run: where it left the ground and where it came down to rest, what
		 * the brake held, the past along the plate's thin axis at the come-down and at
		 * the deepest tick of the whole flight-and-settle, and what the ticks after the
		 * come-down left: the deepest centre west and the lowest y.
		 */
		NearRun result(Bot runner, int fails) {
			var pressPast = off > 1 ? samples.get(off - 2)[3] : Double.NaN;
			var air = off > 0 && down > 0 ? down - off : 0;
			var brake = 0;
			var maxPast = -Double.MAX_VALUE;
			var postMinX = Double.MAX_VALUE;
			var postMinY = Double.MAX_VALUE;
			if (off > 0 && down > 0) {
				for (int t = off; t <= down; t++) {
					if (samples.get(t - 1)[5] > 0.5) {
						brake++;
					}
				}
				for (int t = off; t <= ticks; t++) {
					var s = samples.get(t - 1);
					maxPast = Math.max(maxPast, NEAR_BAND_LO - s[0]);
					if (rest > 0 && t >= rest) {
						postMinX = Math.min(postMinX, s[0]);
						postMinY = Math.min(postMinY, s[1]);
					}
				}
			}
			var comeDown = rest > 0 ? rest : down;
			var at = comeDown > 0 ? samples.get(comeDown - 1) : samples.getLast();
			var downX = at[0];
			var outcome = comeDown <= 0 ? "none" : classify(at, postMinY);
			return new NearRun(aCase, round, outcome, pressPast, air, brake, downX, at[1], at[2], NEAR_BAND_LO - downX,
					NEAR_AIM - downX, maxPast == -Double.MAX_VALUE ? Double.NaN : maxPast,
					postMinX == Double.MAX_VALUE ? Double.NaN : postMinX,
					postMinY == Double.MAX_VALUE ? Double.NaN : postMinY,
					postMinX == Double.MAX_VALUE ? Double.NaN : postMinX + BlockModel.BODY_HALF_WIDTH - 0.8125, ticks,
					lastStatus, fails, healthBefore, runner.player().getHealth(), List.copyOf(trace));
		}

		/**
		 * The come-down's verdict, read physically: {@code plate} when the body reaches
		 * the plate's rest height and no settled tick drops below it — the server holds
		 * a body whose box merely overlaps the panel, whatever {@code BlockModel}'s
		 * grip demands — its centre kept within the cell's reach (x 0.5125..1.25,
		 * across z) so an escape east onto the take-off's own ground is not called a
		 * landing. A drop below rest height is the floor miss: {@code floor} past the
		 * band's far edge, {@code short} this side of it, {@code else} anywhere else.
		 */
		private String classify(double[] at, double postMinY) {
			var y = at[1];
			var x = at[0];
			var z = at[2];
			if (y >= NEAR_PLATE_Y - 0.05 && (postMinY == Double.MAX_VALUE || postMinY >= y - 0.05) && x >= 0.5125 - 1e-9
					&& x <= NEAR_BAND_HI && z >= -BlockModel.BODY_HALF_WIDTH && z <= 1 + BlockModel.BODY_HALF_WIDTH) {
				return "plate";
			}
			if (y <= FEET_Y + 0.25 || postMinY <= FEET_Y + 0.25) {
				return x < NEAR_BAND_LO ? "floor" : "short";
			}
			return "else";
		}
	}

	/**
	 * Writes the near-plate table and its per-tick CSV beside the reach reports.
	 */
	private static void nearReport(List<NearRun> runs) throws IOException {
		var table = new StringBuilder(
				"""
						# FASTEST hops onto a near plate (measured by ParkourReachIT M1, Story 7.23)

						The real `PathWalker` over a hand-built hinted path, not a raw drive. The
						centre column is the landing cell: an open spruce trapdoor panel nailed to
						its east face (x 0.8125..1, the band it stands 0.5625..1.25, aim 0.90625)
						over its bottom-half twin, air beyond, and the course floor at feet `FEET_Y`
						two below the plate top (`NEAR_PLATE_Y`): that floor is where a miss comes
						down. `diag` rows hop the adjacent diagonal (1,1), the Jardin hedge's own
						shape; `straight` rows the 2-cell gap over one void column. `capped` rows
						stand a closed top-half trapdoor roof over the take-off's column (underside
						`FEET_Y`+4.8125: 0.95 of apex room off the carpet, 1.0125 off the block -
						the hedge's 186 13 102..104); `open` rows none. The take-off is a full
						block (flush with the plate top), or the same topped by a moss
						carpet (+0.0625, as on the hedge). Twenty-four diagonal phases and
						eleven straight ones slide the spawn along the runway by 1/80 and 1/40
						of a cell; the diagonal press saturates at 0.46 (the line-up holds the
						body on its line early), so diagonals sweep the press 0.30..0.46 this
						course allows, straights the fuller 0.31..0.56. The
						hop carries the charge and apex the search would record; the bot settles 10
						ticks, walked at FASTEST at the map's 1.1 step height, sampled 8 ticks past
						the come-down.

						`press` is the past at the take-off's last grounded tick; `air`/`brake` the
						flight's ticks and those the backward key was held; `down` the first
						grounded tick standing at a rest height - the plate's top or the
						floor's; `past
						band` and `past aim` are the centre's distance beyond the band's far edge
						(0.5625) and the aim (0.90625) along the plate's thin axis, positive past
						it; `max past` the deepest past of any tick of the flight and settle;
						`post x`/`post y` the westmost centre and lowest y from the come-down on;
						`overlap` the box's reach past the panel's face (post x + 0.3 − 0.8125)
						at that westmost post tick. Each row ran 3 rounds (min / median / max,
						ticks never wall clock); coordinates are relative to the landing cell.
						`plate` = the body stands at the plate's rest height and no settled tick
						drops below it — the server holds a box that merely overlaps the panel,
						whatever `BlockModel`'s grip demands; a drop below rest height is the
						miss: `floor` past the band's far edge, `short` this side of it, `else`
						anywhere else. Per tick: parkour-reach-near-plate.csv.

						| row | outcomes | status | on panel (rounds) | press | air | brake | down x | down y | past band | past aim | max past | post x | post y | overlap | ticks |
						|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
						""");
		for (var aCase : nearCases()) {
			var group = runs.stream().filter(r -> r.aCase().equals(aCase)).toList();
			var plate = group.stream().filter(r -> "plate".equals(r.outcome())).count();
			var elsec = group.stream().filter(r -> "else".equals(r.outcome()) || "none".equals(r.outcome())).count();
			table.append("| ").append(aCase.name()).append(" | ")
					.append(group.stream().map(NearRun::outcome).collect(Collectors.joining("/"))).append(" | ")
					.append(group.stream().map(NearRun::lastStatus).distinct().collect(Collectors.joining("/")))
					.append(" | ").append(elsec > 0 ? "ELSEWHERE" : plate + " of " + group.size()).append(" | ")
					.append(triple(group.stream().map(NearRun::pressPast).toList())).append(" | ")
					.append(tripleI(group.stream().map(NearRun::airTicks).toList())).append(" | ")
					.append(tripleI(group.stream().map(NearRun::brakeTicks).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::downX).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::downY).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::pastBand).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::pastAim).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::maxPastBand).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::postMinX).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::postMinY).toList())).append(" | ")
					.append(triple(group.stream().map(NearRun::minOverlap).toList())).append(" | ")
					.append(tripleI(group.stream().map(NearRun::ticks).toList())).append(" |\n");
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach-near-plate.md"), table);
		var trace = new StringBuilder("row,round,tick,x,y,z,onGround,jump,forward,backward,past,status\n");
		for (var r : runs) {
			for (var line : r.trace()) {
				trace.append(line).append('\n');
			}
		}
		Files.writeString(reports.resolve("parkour-reach-near-plate.csv"), trace);
		System.out.println("NEARPLATE wrote " + reports.resolve("parkour-reach-near-plate.md").toAbsolutePath());
	}

	// Story 7.22's M1: hops onto a landing held by one open trapdoor panel alone,
	// over an open shaft, with the floor just beyond the panel at its top that
	// AStarSearch.caught asks for. Driven, like the near-plate suite, by the real
	// PathWalker over a hand-built hinted path. Courses are written in the frame
	// of the hop: `a` runs along its dominant axis, `l` across it, the take-off
	// cell is (0, 0). Report: build/reports/parkour-reach-far-plate.md.

	/** The feet level of the take-off of a far-plate course. */
	private static final int FAR_TAKE_OFF_Y = FEET_Y + 2;

	/** Approach phases of a far-plate case, one lane each, all flown at once. */
	private static final int FAR_PHASES = 8;

	/** Rounds every far-plate case runs, to prove it repeats. */
	private static final int FAR_ROUNDS = 2;

	/**
	 * A stride at each pace, in blocks a tick on flat ground: what the phases of a
	 * case are spread across.
	 */
	private static final double FAR_WALK_STRIDE = 0.2158;
	private static final double FAR_SPRINT_STRIDE = 0.2806;

	/** Where a run-up starts, from the take-off's centre: 2 to 3 blocks back. */
	private static final double FAR_RUN_UP = -2.75;

	/** Where a standing start stands, from the take-off's centre. */
	private static final double FAR_STANDING = -0.15;

	/** The step height a player's body has without the map's attribute. */
	private static final double DEFAULT_STEP_HEIGHT = 0.6;

	/** Runway cells behind the take-off cell, and floor cells past the panel. */
	private static final int FAR_RUNWAY = 3;
	private static final int FAR_BEYOND = 2;

	/** The take-off cells of the lanes, in the course's frame: {a, l}. */
	private static final int[][] FAR_LANES = {{-8, -10}, {-8, -5}, {-8, 0}, {-8, 5}, {3, -8}, {3, -3}, {3, 2}, {3, 7}};

	/** Ticks a hop is watched at most, and once down on its landing or below it. */
	private static final int FAR_WATCH = 200;
	private static final int FAR_AFTER_DOWN = 8;
	private static final int FAR_AFTER_DOWN_MAX = 40;
	private static final int FAR_AFTER_LOW = 60;

	/** What the search charges a far panel over any other landing. */
	private static final double FAR_CHARGE = ParkourReach.FAR_LAND;

	/** The same for a leap off a rung. */
	private static final double FAR_RUNG_CHARGE = ParkourReach.CLIMB_FAR_LAND;

	/** What a hop leaves: a full block, a panel on the edge behind, a ladder. */
	private enum FarFrom {
		BLOCK, NEAR_PANEL, RUNG
	}

	/** The ground a hop came down on. */
	private enum FarOutcome {
		/** On the panel, or the floor beyond it, at the landing level, to the end. */
		STANDS,
		/** Below the landing level first, on the lower floor, then up. */
		STEPPED,
		/** Past the landing level before the box met the panel. */
		SHORT,
		/** Short, onto the floor one step below, and never up from it. */
		BELOW,
		/** The walker would not press: its own law refuses the hint's charge. */
		REFUSED,
		/** Any other end: beside or past the landing, slid off it, no end in time. */
		FELL;

		boolean reached() {
			return this == STANDS || this == STEPPED;
		}
	}

	/**
	 * One hop shape at one pace: {@code (a, l)} cells to the landing, {@code rise}
	 * levels over the take-off, the panel on the face {@code (panelA, panelL)} of
	 * its cell, the floor that catches an overshoot past the cell along {@code a},
	 * or along {@code l} when {@code across}, and a floor one step below the
	 * panel's top or an open shaft.
	 */
	private record FarCase(String shape, int a, int l, int rise, int panelA, int panelL, boolean across, FarFrom from,
			boolean floor, double stepHeight, boolean runup, Pace pace) {

		/** A level diagonal off a block, over a shaft, with a run-up. */
		static FarCase diagonal(String shape, int a, int l, int panelA, int panelL, boolean across, Pace pace) {
			return new FarCase(shape, a, l, 0, panelA, panelL, across, FarFrom.BLOCK, false, NEAR_STEP_HEIGHT, true,
					pace);
		}

		FarCase withFloor(double stepHeight) {
			return new FarCase(shape, a, l, rise, panelA, panelL, across, from, true, stepHeight, runup, pace);
		}

		FarCase leaving(String shape, FarFrom from) {
			return new FarCase(shape, a, l, rise, panelA, panelL, across, from, floor, stepHeight, from != FarFrom.RUNG,
					pace);
		}

		FarCase standing() {
			return new FarCase(shape, a, l, rise, panelA, panelL, across, from, floor, stepHeight, false, pace);
		}

		/** What the assertions name the row by. */
		String key() {
			return "%s %+d %s %s %s".formatted(shape, rise, under(), start(), pace);
		}

		String under() {
			return (floor ? "floor" : "shaft") + ", step " + stepHeight;
		}

		String start() {
			return runup ? "run-up" : "standing";
		}

		int landingY() {
			return FAR_TAKE_OFF_Y + rise;
		}

		/** Whether the panel is on a far face, as {@code leafLanding} reads it. */
		boolean far() {
			return a >= l && panelA > 0 || l >= a && panelL > 0;
		}

		double stride() {
			return pace == Pace.WALK ? FAR_WALK_STRIDE : FAR_SPRINT_STRIDE;
		}

		/** The panel's near face in its cell, along a and along l. */
		double panelFrom(int side) {
			return side > 0 ? 1 - ParkourReach.PLATE : 0;
		}

		/** The walker's own aim on the panel, in the course's frame. */
		double aim(int cell, int side) {
			return cell + (side == 0 ? 0.5 : side > 0 ? 1 - ParkourReach.PLATE / 2 : ParkourReach.PLATE / 2);
		}

		double charge() {
			return ParkourReach.charged(Math.hypot(a, l) + ParkourReach.takeOffBack(
					from == FarFrom.NEAR_PANEL ? ParkourReach.TAKE_OFF_NEAR_PLATE : ParkourReach.TAKE_OFF_BLOCK),
					false);
		}

		/**
		 * The search's charge ({@code AStarSearch.farLand}): a far panel level with the
		 * take-off or higher adds {@link #FAR_CHARGE}, and for a leap off a rung
		 * {@link #FAR_RUNG_CHARGE} at every level, unless the body can step up from a
		 * floor below it.
		 */
		double ruleCharge() {
			boolean rung = from == FarFrom.RUNG;
			if (!far() || rise < 0 && !rung || floor && stepHeight >= 1) {
				return charge();
			}
			return charge() + (rung ? FAR_RUNG_CHARGE : FAR_CHARGE);
		}

		/**
		 * What the hint holds: {@link #charge} without the far panel's share, so that
		 * the walker flies hops the search refuses, and nothing for a plain gap jump.
		 */
		double recorded() {
			return switch (from) {
				case BLOCK -> charge();
				case NEAR_PANEL -> 0;
				case RUNG -> charge() * floorReach() / carry();
			};
		}

		double floorReach() {
			return pace == Pace.WALK ? ParkourReach.WALK_REACH : ParkourReach.REACH;
		}

		boolean offered(double charge) {
			return charge <= carry() + 1e-6;
		}

		/** The offer without the share: a plain gap is asked no reach at all. */
		boolean offeredPlain() {
			return l == 0 && from != FarFrom.RUNG && a - 1 <= (pace == Pace.WALK ? 1 : 3) || offered(charge());
		}

		/** {@code ParkourReach}'s carry at the free apex, which is not public. */
		double carry() {
			double reach = floorReach();
			double fall = ParkourReach.APEX - Math.max(0, rise);
			if (from == FarFrom.RUNG) {
				reach = pace == Pace.WALK ? ParkourReach.CLIMB_EXIT_WALK_REACH : ParkourReach.CLIMB_EXIT_REACH;
				fall += Math.min(-rise, ParkourReach.CLIMB_EXIT_MAX_DROP);
			}
			return reach * (Math.sqrt(ParkourReach.APEX) + Math.sqrt(fall)) / (2 * Math.sqrt(ParkourReach.APEX));
		}
	}

	/**
	 * One flown hop: where the jump was pressed past the take-off's centre and the
	 * body's step there, how far its box had come past the edge it must reach (the
	 * panel's face for a far panel, the cell's near face else) as the feet came
	 * down through the landing level, and whether the panel alone held it first.
	 */
	private record FarRun(FarCase aCase, int phase, int round, FarOutcome outcome, double press, double speed,
			double crossA, double crossL, double margin, String held, int ticks, String status, int fails) {
	}

	/**
	 * M1 of Story 7.22: which hops onto a landing held by an open trapdoor alone
	 * the real walker lands, by the face of the cell its panel hangs on. The report
	 * sets each row beside the search's rule, see {@link FarCase#ruleCharge}, and
	 * beside the same search with no charge for a far panel. The rule may refuse a
	 * hop that lands, never offer a far one that falls at any phase.
	 *
	 * <p>
	 * Which faces are far is read as {@code AStarSearch.leafLanding}'s callers ask
	 * it. A straight hop asks its own direction: far is the face opposite the
	 * take-off, and the two others are sides. {@code diagonalHop} asks the dominant
	 * axis alone, so a panel on either face of the shorter one is a side. An equal
	 * diagonal asks both axes: its two leading faces are both far
	 * ({@code far-across}: the one beside the run-up), and the floor that catches
	 * an overshoot may lie past either ({@code far-other-floor}: not past the
	 * panel).
	 *
	 * <p>
	 * The hop's hint holds the charge without the far panel's share, so a hop too
	 * long for the body's pace even then is {@link FarOutcome#REFUSED} on the
	 * take-off and never measured. SPRINT and FASTEST press the same keys here: one
	 * FASTEST row stands for the rest. The {@code near-1} hop one level up falls at
	 * SPRINT for presses 0.49 or later past the take-off's centre, a known walker
	 * fault.
	 */
	@Test
	void measureFarPlateLandings() throws Exception {
		var roster = roster();
		var structure = structure();
		var runs = new ArrayList<FarRun>();
		var bots = new ArrayList<Bot>();
		var events = new ArrayList<MoveEvents>();
		try {
			spawnLanes(roster, structure, bots, events, true);
			for (int round = 1; round <= FAR_ROUNDS; round++) {
				for (var aCase : farCases()) {
					runs.addAll(farRuns(bots, events, structure, aCase, round));
				}
			}
		} finally {
			cleanUp(roster, events.toArray());
			clear(structure);
			farReport(runs);
		}
		var rows = runs.stream().collect(Collectors.groupingBy(r -> r.aCase().key()));
		// The far panel one level up: a walk falls short of it at some phases, a sprint
		// does not.
		for (var start : List.of("run-up", "standing")) {
			assertFar(rows, "far-1 +1 shaft, step 1.1 " + start + " SPRINT", o -> o == FarOutcome.STANDS);
			assertFar(rows, "far-1 +1 floor, step 1.1 " + start + " WALK", FarOutcome::reached);
			assertFar(rows, "far-1 +0 shaft, step 1.1 " + start + " WALK", o -> o == FarOutcome.STANDS);
		}
		assertFar(rows, "far-1 +1 shaft, step 1.1 run-up FASTEST", o -> o == FarOutcome.STANDS);
		// Every phase, since the body runs on over its take-off (Story 7.30).
		assertFar(rows, "far-(2,1) +0 shaft, step 1.1 run-up WALK", o -> o == FarOutcome.STANDS);
		// No charge below the take-off's level: the longer fall lands them all.
		for (int drop = 1; drop <= 3; drop++) {
			for (var hop : List.of("far-1 -%d shaft, step 1.1 run-up WALK", "far-1 -%d shaft, step 1.1 run-up SPRINT",
					"far-2 -%d shaft, step 1.1 run-up SPRINT", "far-3 -%d shaft, step 1.1 run-up SPRINT")) {
				assertFar(rows, hop.formatted(drop), o -> o == FarOutcome.STANDS);
			}
		}
		// A step up from the lower floor saves what falls short over the shaft.
		assertFar(rows, "far-2 +1 floor, step 1.1 run-up SPRINT", FarOutcome::reached);
		assertFar(rows, "far-3 +0 floor, step 1.1 run-up SPRINT", FarOutcome::reached);
		// The take-off's own share: a panel behind it, a rung.
		assertFar(rows, "near-panel-far-1 +0 shaft, step 1.1 run-up WALK", o -> !o.reached());
		assertFar(rows, "near-panel-far-1 +0 shaft, step 1.1 run-up SPRINT", o -> o == FarOutcome.STANDS);
		for (var pace : List.of("WALK", "SPRINT")) {
			assertFar(rows, "rung-far-1 +0 shaft, step 1.1 standing " + pace, o -> o == FarOutcome.SHORT);
			assertFar(rows, "side-ahead-(2,1) +0 shaft, step 1.1 run-up " + pace, o -> o == FarOutcome.STANDS);
			assertFar(rows, "side-behind-(2,1) +0 shaft, step 1.1 run-up " + pace, o -> o == FarOutcome.STANDS);
			assertFar(rows, "far-other-floor-(1,1) +0 shaft, step 1.1 run-up " + pace, o -> o == FarOutcome.STANDS);
		}
		assertFar(rows, "far-other-floor-(2,2) +0 shaft, step 1.1 run-up SPRINT", o -> o == FarOutcome.STANDS);
		// Off a rung, the panel is reached from two levels down sprinting, three
		// walking.
		for (var hop : List.of("-1 shaft, step 1.1 standing WALK", "-2 shaft, step 1.1 standing WALK",
				"-1 shaft, step 1.1 standing SPRINT")) {
			assertFar(rows, "rung-far-1 " + hop, o -> o == FarOutcome.SHORT);
		}
		for (var hop : List.of("-3 shaft, step 1.1 standing WALK", "-2 shaft, step 1.1 standing SPRINT",
				"-3 shaft, step 1.1 standing SPRINT")) {
			assertFar(rows, "rung-far-1 " + hop, o -> o == FarOutcome.STANDS);
		}
		// The longest hops miss at some phases only: a body that runs on over its
		// take-off (Story 7.30) lands the others.
		for (var hop : List.of("far-1 +1 shaft, step 1.1 run-up WALK", "far-1 +1 shaft, step 1.1 standing WALK",
				"far-2 +1 shaft, step 1.1 run-up SPRINT", "far-3 +0 shaft, step 1.1 run-up SPRINT",
				"far-(3,2) +0 shaft, step 1.1 run-up SPRINT", "far-(2,3) +0 shaft, step 1.1 run-up SPRINT")) {
			assertFar(rows, hop, o -> o == FarOutcome.STANDS || o == FarOutcome.SHORT);
			assertTrue(rows.get(hop).stream().anyMatch(r -> !r.outcome().reached()), "none fell: " + hop);
		}
		for (var r : runs) {
			var c = r.aCase();
			if (c.far() && r.outcome() != FarOutcome.REFUSED && !r.outcome().reached()) {
				assertFalse(c.offered(c.ruleCharge()), "the search offers a hop that falls: " + r);
			}
		}
	}

	/**
	 * Spawns one bot per lane, kept from case to case, and listens to its moves.
	 */
	private static void spawnLanes(BotRoster roster, Structure structure, List<Bot> bots, List<MoveEvents> events,
			boolean invulnerable) throws Exception {
		PaperServer.onMain(() -> {
			for (int phase = 0; phase < FAR_PHASES; phase++) {
				var moves = new MoveEvents(NAME + phase);
				Bukkit.getPluginManager().registerEvents(moves, PaperServer.plugin());
				events.add(moves);
				var bot = roster.spawn(NAME + phase, new Location(structure.world,
						structure.cx + 0.5 + 2 * phase - FAR_PHASES, FAR_TAKE_OFF_Y, structure.cz + 0.5));
				bot.player().setInvulnerable(invulnerable);
				bots.add(bot);
			}
			return null;
		});
	}

	/** Takes the last case's blocks away, and keeps its chunks. */
	private static void wipe(Structure structure) {
		// The blocks only: Structure.clear() also lets go of the chunks.
		structure.placed.forEach(b -> b.setType(Material.AIR, false));
		structure.placed.clear();
	}

	/** Sets a lane's bot down at rest for its next run. */
	private static void setDown(Bot bot, MoveEvents events, Location at, double stepHeight) {
		var player = bot.player();
		player.teleport(at);
		player.setVelocity(new Vector());
		player.setFoodLevel(20);
		player.getAttribute(Attribute.STEP_HEIGHT).setBaseValue(stepHeight);
		events.fails.clear();
	}

	/** Asserts one row flew, and every hop of it ended as wanted. */
	private static void assertFar(Map<String, List<FarRun>> rows, String key, Predicate<FarOutcome> wanted) {
		var row = rows.get(key);
		assertNotNull(row, "row " + key + " was never flown: " + rows.keySet());
		assertEquals(FAR_PHASES * FAR_ROUNDS, row.size(), "hops of row " + key);
		row.forEach(r -> assertTrue(wanted.test(r.outcome()), r.toString()));
	}

	private static List<FarCase> farCases() {
		var cases = new ArrayList<FarCase>();
		for (var pace : List.of(Pace.WALK, Pace.SPRINT)) {
			for (int n = 1; n <= 3; n++) {
				for (int rise = n <= 2 ? 1 : 0; rise >= -3; rise--) {
					withStanding(cases, straight("far-" + n, n, rise, 1, 0, pace));
				}
			}
			for (int rise = 1; rise >= 0; rise--) {
				for (int n = 1; n <= 2; n++) {
					withStanding(cases, straight("side-right-" + n, n, rise, 0, 1, pace));
					withStanding(cases, straight("side-left-" + n, n, rise, 0, -1, pace));
				}
				withStanding(cases, straight("near-1", 1, rise, -1, 0, pace));
				withStanding(cases, straight("far-1", 1, rise, 1, 0, pace).withFloor(NEAR_STEP_HEIGHT));
			}
			var corner = FarCase.diagonal("far-(2,1)", 2, 1, 1, 0, false, pace);
			cases.add(FarCase.diagonal("far-(1,1)", 1, 1, 1, 0, false, pace));
			cases.add(FarCase.diagonal("far-across-(1,1)", 1, 1, 0, 1, true, pace));
			cases.add(FarCase.diagonal("far-other-floor-(1,1)", 1, 1, 1, 0, true, pace));
			cases.add(corner);
			cases.add(corner.withFloor(NEAR_STEP_HEIGHT));
			cases.add(FarCase.diagonal("side-ahead-(2,1)", 2, 1, 0, 1, false, pace));
			cases.add(FarCase.diagonal("side-behind-(2,1)", 2, 1, 0, -1, false, pace));
			cases.add(FarCase.diagonal("far-(2,2)", 2, 2, 1, 0, false, pace));
			cases.add(FarCase.diagonal("far-across-(2,2)", 2, 2, 0, 1, true, pace));
			cases.add(FarCase.diagonal("far-(3,1)", 3, 1, 1, 0, false, pace));
			var level = straight("far-1", 1, 0, 1, 0, pace);
			cases.add(level.leaving("near-panel-far-1", FarFrom.NEAR_PANEL));
			for (int rise = 0; rise >= -3; rise--) {
				cases.add(straight("far-1", 1, rise, 1, 0, pace).leaving("rung-far-1", FarFrom.RUNG));
			}
			if (pace == Pace.WALK) {
				// Sprinting, these never touch the lower floor: no step height matters.
				withStanding(cases, straight("far-1", 1, 1, 1, 0, pace).withFloor(DEFAULT_STEP_HEIGHT));
				withStanding(cases, level.withFloor(DEFAULT_STEP_HEIGHT));
				cases.add(corner.withFloor(DEFAULT_STEP_HEIGHT));
			} else {
				for (var step : new double[]{NEAR_STEP_HEIGHT, DEFAULT_STEP_HEIGHT}) {
					cases.add(straight("far-2", 2, 1, 1, 0, pace).withFloor(step));
					cases.add(straight("far-3", 3, 0, 1, 0, pace).withFloor(step));
				}
				cases.add(FarCase.diagonal("far-other-floor-(2,2)", 2, 2, 1, 0, true, pace));
				cases.add(FarCase.diagonal("far-(3,2)", 3, 2, 1, 0, false, pace));
				// Its run-up is along the shorter axis.
				cases.add(FarCase.diagonal("far-(2,3)", 2, 3, 0, 1, true, pace));
			}
		}
		cases.add(straight("far-1", 1, 1, 1, 0, Pace.FASTEST));
		return cases;
	}

	/** A straight hop over n gaps, off a block, over a shaft, with a run-up. */
	private static FarCase straight(String shape, int n, int rise, int panelA, int panelL, Pace pace) {
		return new FarCase(shape, n + 1, 0, rise, panelA, panelL, false, FarFrom.BLOCK, false, NEAR_STEP_HEIGHT, true,
				pace);
	}

	/** Adds a straight case and, over one gap, its standing start. */
	private static void withStanding(List<FarCase> cases, FarCase aCase) {
		cases.add(aCase);
		if (aCase.a() == 2) {
			cases.add(aCase.standing());
		}
	}

	/** One lane of a course: its take-off cell's place in the world. */
	private record FarLane(Structure structure, int a0, int l0) {

		Location at(double a, double y, double l) {
			return new Location(structure.world, structure.cx + a0 + a, y, structure.cz + l0 + l);
		}

		double a(Location at) {
			return at.getX() - structure.cx - a0;
		}

		double l(Location at) {
			return at.getZ() - structure.cz - l0;
		}
	}

	/**
	 * Flies one round of a case, every phase at once, each by its own bot in a lane
	 * of its own. The bots are kept from case to case and set down anew: a bot's
	 * exit costs the server far more time than its hop.
	 */
	private static List<FarRun> farRuns(List<Bot> bots, List<MoveEvents> events, Structure structure, FarCase aCase,
			int round) throws Exception {
		var drives = new ArrayList<FarDrive>();
		PaperServer.onMain(() -> {
			wipe(structure);
			for (int phase = 0; phase < FAR_PHASES; phase++) {
				var lane = new FarLane(structure, FAR_LANES[phase][0], FAR_LANES[phase][1]);
				farCourse(lane, aCase);
				// On a ladder's foot, clear of the rungs' own plate.
				double from = aCase.runup() ? FAR_RUN_UP : aCase.from() == FarFrom.RUNG ? 0 : FAR_STANDING;
				var start = 0.5 + from + phase * aCase.stride() / FAR_PHASES;
				setDown(bots.get(phase), events.get(phase), lane.at(start, farStartY(aCase), 0.5), aCase.stepHeight());
			}
			return null;
		});
		PaperServer.awaitTicks(NEAR_SETTLE);
		try {
			PaperServer.onMain(() -> {
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					var lane = new FarLane(structure, FAR_LANES[phase][0], FAR_LANES[phase][1]);
					var walker = new PathWalker(bots.get(phase).body());
					walker.setPace(aCase.pace());
					walker.follow(farPath(lane, aCase));
					var drive = new FarDrive(bots.get(phase), walker, aCase, lane);
					Bukkit.getPluginManager().registerEvents(drive, PaperServer.plugin());
					drives.add(drive);
				}
				return null;
			});
			PaperServer.awaitUntil(() -> drives.stream().allMatch(d -> d.finished), FAR_WATCH + 40);
			return PaperServer.onMain(() -> {
				var runs = new ArrayList<FarRun>();
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					runs.add(drives.get(phase).result(phase, round, events.get(phase).fails.size()));
				}
				return runs;
			});
		} finally {
			PaperServer.onMain(() -> {
				drives.forEach(HandlerList::unregisterAll);
				return null;
			});
		}
	}

	/** The feet level a body starts on: the foot of the rungs, or the take-off. */
	private static int farStartY(FarCase aCase) {
		return FAR_TAKE_OFF_Y - (aCase.from() == FarFrom.RUNG ? 2 : 0);
	}

	/**
	 * The course: the take-off cell and its runway, one block thick over nothing,
	 * or a column of three rungs against its wall; the panel; the floor at its top
	 * past it, on the side the search asks one of; and the floor one step below its
	 * top, under the panel's own cell alone.
	 */
	private static void farCourse(FarLane lane, FarCase aCase) {
		var structure = lane.structure();
		int a0 = lane.a0();
		int l0 = lane.l0();
		int top = FAR_TAKE_OFF_Y;
		if (aCase.from() == FarFrom.RUNG) {
			box(structure, a0 - 1, top - 3, l0, a0 - 1, top, l0, DECK);
			block(structure, a0, top - 3, l0, DECK);
			var rung = rungFacing(BlockFace.EAST);
			for (int y = top - 2; y <= top; y++) {
				placeData(structure, a0, y, l0, rung);
			}
		} else {
			box(structure, a0 - (aCase.runup() ? FAR_RUNWAY : 0), top - 1, l0, a0, top - 1, l0, DECK);
			if (aCase.from() == FarFrom.NEAR_PANEL) {
				plate(structure, a0, top - 1, l0, TrapDoor.Half.BOTTOM, BlockFace.EAST, true);
			}
		}
		int a = a0 + aCase.a();
		int l = l0 + aCase.l();
		int y = aCase.landingY() - 1;
		// An open panel stands on the face opposite its facing.
		var facing = aCase.panelA() != 0
				? aCase.panelA() > 0 ? BlockFace.WEST : BlockFace.EAST
				: aCase.panelL() > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
		plate(structure, a, y, l, TrapDoor.Half.BOTTOM, facing, true);
		if (aCase.across()) {
			// No nearer the next lane, whose own hop starts five cells across.
			box(structure, a, y, l + 1, a, y, Math.min(l + FAR_BEYOND, l0 + 4), DECK);
		} else {
			box(structure, a + 1, y, l, a + FAR_BEYOND, y, l, DECK);
		}
		if (aCase.floor()) {
			block(structure, a, y - 1, l, DECK);
		}
	}

	/** The way to the take-off, then the hop, see {@link FarCase#recorded}. */
	private static Hop farPath(FarLane lane, FarCase aCase) {
		var points = new ArrayList<Location>();
		for (int y = farStartY(aCase); y < FAR_TAKE_OFF_Y; y++) {
			points.add(lane.at(0.5, y, 0.5));
		}
		for (int a = aCase.runup() ? -FAR_RUNWAY : 0; a <= 0; a++) {
			points.add(lane.at(a + 0.5, FAR_TAKE_OFF_Y, 0.5));
		}
		points.add(lane.at(aCase.a() + 0.5, aCase.landingY(), aCase.l() + 0.5));
		return new Hop(points, PathMove.PARKOUR, points.size() - 1, aCase.recorded(), ParkourReach.APEX,
				ParkourReach.TAKE_OFF_BLOCK);
	}

	/** Ticks one lane's walker and reads its hop off the body's own contacts. */
	private static final class FarDrive implements Listener {

		final Bot bot;
		final PathWalker walker;
		final FarCase aCase;
		final FarLane lane;
		final double lineA;
		final double lineL;
		Location last;
		/** The body's step on the tick before, and whether it stood on the take-off. */
		double lastStep;
		boolean lastOnTakeOff;
		int ticks;
		boolean flying;
		double press = Double.NaN;
		double speed = Double.NaN;
		double crossA = Double.NaN;
		double crossL = Double.NaN;
		int landed = -1;
		int low = -1;
		boolean below;
		String held = "-";
		FarOutcome outcome;
		String status = "-";
		volatile boolean finished;

		FarDrive(Bot bot, PathWalker walker, FarCase aCase, FarLane lane) {
			this.bot = bot;
			this.walker = walker;
			this.aCase = aCase;
			this.lane = lane;
			var da = aCase.aim(aCase.a(), aCase.panelA()) - 0.5;
			var dl = aCase.aim(aCase.l(), aCase.panelL()) - 0.5;
			this.lineA = da / Math.hypot(da, dl);
			this.lineL = dl / Math.hypot(da, dl);
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished) {
				return;
			}
			ticks++;
			var here = bot.player().getLocation();
			var grounded = bot.player().isOnGround();
			var a = lane.a(here);
			var l = lane.l(here);
			var top = aCase.landingY();
			// Whether the box still meets the take-off's own column, or hangs in it.
			var onTakeOff = aCase.from() == FarFrom.RUNG
					? !grounded && here.getY() >= FAR_TAKE_OFF_Y - FEET_EPS && a < 1
					: grounded && at(here, FAR_TAKE_OFF_Y) && a < 1 + BlockModel.BODY_HALF_WIDTH
							&& l < 1 + BlockModel.BODY_HALF_WIDTH;
			// The keys a tick writes reach the bot after its event: held now, the jump
			// was pressed where the body stood on the tick before.
			// Off a rung the key is held all the way out: the first tick is the press.
			var pressed = lastOnTakeOff && bot.isJump() && landed < 0 && low < 0;
			if (pressed && !(flying && aCase.from() == FarFrom.RUNG)) {
				flying = true;
				press = (lane.a(last) - 0.5) * lineA + (lane.l(last) - 0.5) * lineL;
				speed = lastStep;
				crossA = Double.NaN;
				crossL = Double.NaN;
			} else if (onTakeOff && !pressed) {
				flying = false;
			}
			if (flying && !onTakeOff) {
				if (last.getY() > top + 1e-9 && here.getY() <= top + 1e-9 && Double.isNaN(crossA)) {
					var f = (last.getY() - top) / (last.getY() - here.getY());
					crossA = lane.a(last) + f * (a - lane.a(last));
					crossL = lane.l(last) + f * (l - lane.l(last));
				}
				// Short even if it steps up on the very tick it comes down on the floor.
				below |= landed < 0 && !Double.isNaN(crossA) && here.getY() < top - 0.002;
				if (grounded && landed < 0 && at(here, top)) {
					landed = ticks;
					held = onPanelAlone(a, l) ? "panel" : "beyond";
				} else if (grounded && landed < 0 && low < 0 && aCase.floor() && at(here, top - 1)) {
					low = ticks;
				}
			}
			status = walker.tick().name();
			var walking = "WALKING".equals(status);
			lastStep = last == null ? 0 : (a - lane.a(last)) * lineA + (l - lane.l(last)) * lineL;
			lastOnTakeOff = onTakeOff;
			last = here;
			if (here.getY() < Math.min(FAR_TAKE_OFF_Y, top) - 2.5) {
				// A body a hair past the face has not been held by it.
				end(landed < 0 && margin() <= 0.02 ? FarOutcome.SHORT : FarOutcome.FELL);
			} else if (landed > 0 && ticks >= landed + FAR_AFTER_DOWN
					&& (!walking || ticks >= landed + FAR_AFTER_DOWN_MAX) && here.getY() >= top - 0.002) {
				end(below ? FarOutcome.STEPPED : FarOutcome.STANDS);
			} else if (landed < 0 && low > 0 && (!walking || ticks >= low + FAR_AFTER_LOW)) {
				end(FarOutcome.BELOW);
			} else if (Double.isNaN(press) && !walking && grounded) {
				end(FarOutcome.REFUSED);
			} else if (ticks >= FAR_WATCH) {
				end(FarOutcome.FELL);
			}
		}

		private static boolean at(Location here, int y) {
			return Math.abs(here.getY() - y) < 0.002;
		}

		private void end(FarOutcome how) {
			outcome = how;
			// Lets go of the keys.
			walker.stop();
			finished = true;
		}

		/** Whether the body's box is clear of the floor beyond the panel's cell. */
		private boolean onPanelAlone(double a, double l) {
			return (aCase.across() ? l - aCase.l() : a - aCase.a()) + BlockModel.BODY_HALF_WIDTH <= 1;
		}

		/** How far the box is past the edge it must reach: see FarRun. */
		private double margin() {
			double byA = crossA - aCase.a() + BlockModel.BODY_HALF_WIDTH - aCase.panelFrom(aCase.panelA());
			double byL = crossL - aCase.l() + BlockModel.BODY_HALF_WIDTH - aCase.panelFrom(aCase.panelL());
			// Across a hop with no lateral travel, or off a side panel, l is no reach.
			return aCase.l() == 0 ? byA : Math.min(byA, byL);
		}

		FarRun result(int phase, int round, int fails) {
			return new FarRun(aCase, phase, round, outcome, press, speed, crossA, crossL, margin(), held, ticks, status,
					fails);
		}
	}

	/** Writes the far-plate table and one CSV line per hop. */
	private static void farReport(List<FarRun> runs) throws IOException {
		var table = new StringBuilder(
				"""
						# Hops onto a landing held by one leaf panel (measured by ParkourReachIT, Story 7.22)

						The real `PathWalker` over a hand-built hinted path, %d phases across one
						stride and %d rounds a row, over an open shaft, with a real floor just past
						the landing's cell at the panel's top. `far-n` is a straight hop over n gaps
						onto a panel on the face opposite the take-off; `far-(a,b)` a diagonal onto
						the face ahead on its longer axis, the run-up along a. An equal diagonal has
						two far faces: `far-across` the one beside the run-up, `far-other-floor` the
						one ahead with the floor past the other. `side-*` panels hang on a face the
						hop does not ask for, the floor still ahead; `near-1` is the control.
						`near-panel-far-1` leaves a panel on the take-off's edge away from the hop,
						`rung-far-1` the top rung of a ladder. `under` is what the panel's cell holds
						one step below its top, and the body's step height. A run-up starts 2.5 to
						2.75 blocks behind the take-off's centre, a standing start 0.15 behind to 0.13
						past it; the ladder draws every phase of a rung row to one and the same hop.

						STANDS = on the panel or the floor beyond, to the end (`held by`: what it
						first touched); STEPPED = below the panel's top on the lower floor, then up;
						SHORT = through the landing level before the box met the panel's face (a near
						or side panel's cell); BELOW = short, on the lower floor for good; REFUSED =
						the walker's replay of `charge` would not press; FELL = any other end.

						`press` is past the take-off's centre along the hop's line, `speed` the body's
						step there in blocks a tick, `margin` how far the box was past the panel's
						face (far) or the cell's near face (near, side) as the feet came down through
						the landing level; min / median / max. `charge` is the hop's without a far
						panel's share, which the hint holds; `rule` is the search's: %.1f more for a
						far panel level with the take-off or higher, %.1f more at every level for a
						leap off a rung, unless the body can step up from a floor one step below it.
						`plain offers` is the offer without that share, for any straight gap in range
						without asking its reach. `measured` offers a row all of
						whose hops reached the landing. `rounds` counts the phases both rounds ended
						alike.

						| row | level | under | start | pace | outcomes | held by | press | speed | margin | charge | rule | carry | plain offers | rule offers | measured | rule agrees | rounds |
						|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
						"""
						.formatted(FAR_PHASES, FAR_ROUNDS, FAR_CHARGE, FAR_RUNG_CHARGE));
		var wrong = new StringBuilder();
		for (var c : farCases()) {
			var group = runs.stream().filter(r -> r.aCase().equals(c)).toList();
			if (group.isEmpty()) {
				continue;
			}
			var refused = group.stream().anyMatch(r -> r.outcome() == FarOutcome.REFUSED);
			var lands = group.stream().allMatch(r -> r.outcome().reached());
			var candidate = c.offered(c.ruleCharge());
			var alike = group.stream().filter(r -> r.round() == 1)
					.filter(r -> group.stream()
							.anyMatch(o -> o.round() == 2 && o.phase() == r.phase() && o.outcome() == r.outcome()))
					.count();
			var agrees = refused ? "not driven" : candidate == lands ? "yes" : "NO";
			var line = "| %s | %+d | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %d/%d |\n"
					.formatted(c.shape(), c.rise(), c.under(), c.start(), c.pace(),
							tally(group.stream().map(r -> r.outcome().name()).toList()),
							tally(group.stream().map(FarRun::held).filter(h -> !"-".equals(h)).toList()),
							triple(numbers(group, FarRun::press)), triple(numbers(group, FarRun::speed)),
							triple(numbers(group, FarRun::margin)), fmt(c.charge()), fmt(c.ruleCharge()),
							fmt(c.carry()), c.offeredPlain() ? "offer" : "refuse", candidate ? "offer" : "refuse",
							refused ? "-" : lands ? "offer" : "refuse", agrees, alike, FAR_PHASES);
			table.append(line);
			if ("NO".equals(agrees)) {
				wrong.append(line);
			}
		}
		table.append("\n## Where the rule and the measurement disagree\n\n")
				.append(wrong.isEmpty() ? "Nowhere.\n" : "Columns as above.\n\n" + wrong);
		var csv = new StringBuilder("row,level,floor,stepHeight,start,pace,phase,round,outcome,heldBy,press,speed,"
				+ "crossAlong,crossAcross,margin,ticks,status,failedMoves\n");
		for (var r : runs) {
			var c = r.aCase();
			csv.append(String.format(Locale.ROOT,
					"\"%s\",%d,%s,%.1f,%s,%s,%d,%d,%s,%s,%.4f,%.4f,%.4f,%.4f,%.4f,%d,%s,%d\n", c.shape(), c.rise(),
					c.floor(), c.stepHeight(), c.start(), c.pace(), r.phase(), r.round(), r.outcome(), r.held(),
					r.press(), r.speed(), r.crossA(), r.crossL(), r.margin(), r.ticks(), r.status(), r.fails()));
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach-far-plate.md"), table);
		Files.writeString(reports.resolve("parkour-reach-far-plate.csv"), csv);
		System.out.println("FARPLATE wrote " + reports.resolve("parkour-reach-far-plate.md").toAbsolutePath());
	}

	private static List<Double> numbers(List<FarRun> runs, ToDoubleFunction<FarRun> pick) {
		return runs.stream().map(pick::applyAsDouble).filter(v -> !Double.isNaN(v)).toList();
	}

	/** @return how often each word came, in the words' order: {@code A 3, B 5} */
	private static String tally(List<String> words) {
		var counts = new TreeMap<String, Integer>();
		words.forEach(w -> counts.merge(w, 1, Integer::sum));
		return counts.isEmpty()
				? "-"
				: counts.entrySet().stream().map(e -> e.getKey() + " " + e.getValue())
						.collect(Collectors.joining(", "));
	}

	// Story 7.19: walked drops, off an edge without a jump, in the lanes and frame
	// of the far-plate suite. Every landing is at FEET_Y, the edge above it.

	/**
	 * Ticks a walked drop of 1 to 16 blocks falls, from the last ground tick to the
	 * landing tick. The search prices each 8 more: its 13, 15 and 17 for 1 to 3
	 * blocks stood in no table of this class when they were written, whose jumped
	 * {@code drop-n} rows read 13, 14, 16 and whose {@code run-off-n} rows 4, 6, 8.
	 */
	private static final int[] DROP_FALLS = {5, 7, 9, 10, 12, 13, 14, 15, 16, 17, 18, 18, 19, 20, 21, 22};

	/** Lanes for a run-up on the diagonal: parallel lines, two blocks apart. */
	private static final int[][] DIAGONAL_LANES = {{6, -6}, {4, -5}, {3, -3}, {1, -2}, {0, 0}, {-2, 1}, {-3, 3},
			{-5, 4}};

	/**
	 * The path from the edge cell (0, 0): the landing, then the cells walked on.
	 */
	private enum DropWay {
		STRAIGHT(0, new int[][]{{1, 0}, {2, 0}, {3, 0}, {4, 0}}),
		/** Straight up to the edge, off it at 45 degrees, straight on. */
		CORNER(0, new int[][]{{1, 1}, {2, 1}, {3, 1}, {4, 1}}),
		/** On the diagonal all the way. */
		DIAGONAL(1, new int[][]{{1, 1}, {2, 2}, {3, 3}, {4, 4}}),
		/** Turns 90 degrees at the landing. */
		TURN(0, new int[][]{{1, 0}, {1, 1}, {1, 2}, {1, 3}}),
		/** Turns back under the edge. */
		BACK(0, new int[][]{{1, 0}, {0, 0}, {-1, 0}, {-2, 0}});

		final int runL;
		final int[][] cells;

		DropWay(int runL, int[][] cells) {
			this.runL = runL;
			this.cells = cells;
		}
	}

	/** What the body falls through, and onto. */
	private enum DropOnto {
		FLOOR,
		/** Through a 1x1 hole in a roof one block thick, into an open room. */
		HATCH, SLAB, CARPET,
		/** The far panel of an open trapdoor over the void, the floor beyond. */
		PANEL,
		/** The surface of water 3 deep, swum on. */
		WATER
	}

	private record DropCase(DropWay way, DropOnto onto, int depth, boolean runup, Pace pace) {

		String key() {
			return "%s %s %d%s %s".formatted(way, onto, depth, runup ? "" : " standing", pace);
		}

		int[][] lanes() {
			return way == DropWay.DIAGONAL ? DIAGONAL_LANES : FAR_LANES;
		}
	}

	/**
	 * One hop, in ticks: {@code fall} from the last ground tick on the edge's level
	 * to the landing, {@code left} from the centre leaving the edge's cell to the
	 * landing, {@code next} from the landing into the next point's cell,
	 * {@code cells} from the edge cell's centre to the next point's: two cells of
	 * path.
	 */
	private record DropRun(DropCase aCase, int phase, int round, String status, double speed, int fall, int left,
			int next, int cells, double offA, double offL, int retouches, int searches, int fails, double health,
			List<String> trace) {

		boolean inCell() {
			return Math.abs(offA) <= 0.5 && Math.abs(offL) <= 0.5;
		}

		/** What the walker did besides landing in the cell and going on, or "". */
		String odd() {
			var odd = new ArrayList<String>();
			if (!"ARRIVED".equals(status)) {
				odd.add(status);
			}
			if (fall < 0) {
				odd.add("no landing");
			} else if (!inCell()) {
				odd.add("outside the cell");
			}
			if (retouches > 0) {
				odd.add("back on the edge's level");
			}
			if (searches > 1) {
				odd.add("searched again");
			}
			if (fails > 0) {
				odd.add("refused move");
			}
			return String.join(" + ", odd);
		}
	}

	/**
	 * Story 7.19: how long a walked drop of 1 to 16 blocks takes, and what the real
	 * walker does with it, with the {@code FALL_DAMAGE} rule off. The walker is
	 * given a goal and a finder that answers the hand-built path once and counts
	 * the rest: a second search is a stray, and is answered nothing.
	 */
	@Test
	void measureWalkedDrops() throws Exception {
		var roster = roster();
		var structure = structure();
		var runs = new ArrayList<DropRun>();
		var bots = new ArrayList<Bot>();
		var events = new ArrayList<MoveEvents>();
		var rules = PaperServer.onMain(() -> dropRules(structure));
		try {
			PaperServer.onMain(() -> setDropRules(structure, List.of(false, false)));
			spawnLanes(roster, structure, bots, events, false);
			for (int round = 1; round <= FAR_ROUNDS; round++) {
				for (var aCase : dropCases()) {
					runs.addAll(dropRuns(bots, events, structure, aCase, round));
				}
			}
		} finally {
			try {
				dropReport(runs);
				cleanUp(roster, events.toArray());
				clear(structure);
			} finally {
				PaperServer.onMain(() -> setDropRules(structure, rules));
			}
		}
		assertEquals(dropCases().size() * FAR_PHASES * FAR_ROUNDS, runs.size(), "hops");
		for (var r : runs) {
			assertEquals("ARRIVED", r.status(), "did not land and go on: " + r);
			assertEquals(1, r.searches(), "searched again: " + r);
			assertEquals(0, r.fails(), "refused a move: " + r);
			assertEquals(20, r.health(), 1e-3, "lost health: " + r);
			// Water takes the body in a little over its floor, some hops a tick sooner.
			int ticks = DROP_FALLS[r.aCase().depth() - 1];
			assertTrue(r.fall() == ticks || r.aCase().onto() == DropOnto.WATER && r.fall() == ticks - 1,
					"ticks of the fall, not " + ticks + ": " + r);
		}
	}

	/**
	 * @return whether falls hurt, and whether mobs spawn: the roofed rooms are dark
	 */
	private static List<Boolean> dropRules(Structure structure) {
		return List.of(structure.world.getGameRuleValue(GameRules.FALL_DAMAGE),
				structure.world.getGameRuleValue(GameRules.SPAWN_MOBS));
	}

	private static boolean setDropRules(Structure structure, List<Boolean> rules) {
		return structure.world.setGameRule(GameRules.FALL_DAMAGE, rules.get(0))
				& structure.world.setGameRule(GameRules.SPAWN_MOBS, rules.get(1));
	}

	private static List<DropCase> dropCases() {
		var cases = new ArrayList<DropCase>();
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			for (int depth = 1; depth <= 16; depth++) {
				cases.add(new DropCase(DropWay.STRAIGHT, DropOnto.FLOOR, depth, true, pace));
			}
			for (var way : List.of(DropWay.CORNER, DropWay.DIAGONAL)) {
				for (int depth : new int[]{1, 3, 6, 10, 16}) {
					cases.add(new DropCase(way, DropOnto.FLOOR, depth, true, pace));
				}
			}
			for (int depth : new int[]{6, 16}) {
				for (var way : List.of(DropWay.STRAIGHT, DropWay.CORNER, DropWay.DIAGONAL)) {
					cases.add(new DropCase(way, DropOnto.HATCH, depth, true, pace));
				}
			}
			cases.add(new DropCase(DropWay.TURN, DropOnto.FLOOR, 6, true, pace));
			cases.add(new DropCase(DropWay.BACK, DropOnto.FLOOR, 6, true, pace));
			for (var onto : List.of(DropOnto.SLAB, DropOnto.CARPET, DropOnto.PANEL, DropOnto.WATER)) {
				cases.add(new DropCase(DropWay.STRAIGHT, onto, 6, true, pace));
				if (onto == DropOnto.PANEL || onto == DropOnto.WATER) {
					cases.add(new DropCase(DropWay.STRAIGHT, onto, 10, true, pace));
				}
			}
			cases.add(new DropCase(DropWay.STRAIGHT, DropOnto.FLOOR, 6, false, pace));
		}
		return cases;
	}

	/** One round of a case, every phase at once, as {@link #farRuns} flies it. */
	private static List<DropRun> dropRuns(List<Bot> bots, List<MoveEvents> events, Structure structure, DropCase aCase,
			int round) throws Exception {
		var drives = new ArrayList<DropDrive>();
		PaperServer.onMain(() -> {
			wipe(structure);
			dropCourse(structure, aCase);
			var stride = (aCase.pace() == Pace.WALK ? FAR_WALK_STRIDE : FAR_SPRINT_STRIDE)
					/ Math.hypot(1, aCase.way().runL);
			for (int phase = 0; phase < FAR_PHASES; phase++) {
				var lane = new FarLane(structure, aCase.lanes()[phase][0], aCase.lanes()[phase][1]);
				var from = (aCase.runup() ? FAR_RUN_UP : FAR_STANDING) + phase * stride / FAR_PHASES;
				setDown(bots.get(phase), events.get(phase),
						lane.at(0.5 + from, FEET_Y + aCase.depth(), 0.5 + from * aCase.way().runL), NEAR_STEP_HEIGHT);
				bots.get(phase).player().setHealth(20);
			}
			return null;
		});
		PaperServer.awaitTicks(NEAR_SETTLE);
		try {
			PaperServer.onMain(() -> {
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					var lane = new FarLane(structure, aCase.lanes()[phase][0], aCase.lanes()[phase][1]);
					var drive = new DropDrive(bots.get(phase), aCase, lane);
					Bukkit.getPluginManager().registerEvents(drive, PaperServer.plugin());
					drives.add(drive);
				}
				return null;
			});
			PaperServer.awaitUntil(() -> drives.stream().allMatch(d -> d.finished), FAR_WATCH + 40);
			return PaperServer.onMain(() -> {
				var runs = new ArrayList<DropRun>();
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					runs.add(drives.get(phase).result(phase, round, events.get(phase).fails.size()));
				}
				return runs;
			});
		} finally {
			PaperServer.onMain(() -> {
				drives.forEach(HandlerList::unregisterAll);
				return null;
			});
		}
	}

	/** One floor under every lane, and each lane's edge and landing. */
	private static void dropCourse(Structure structure, DropCase aCase) {
		int top = FEET_Y + aCase.depth() - 1;
		box(structure, -11, FLOOR_Y, -11, 11, FLOOR_Y, 11, DECK);
		if (aCase.onto() == DropOnto.HATCH) {
			box(structure, -11, top, -11, 11, top, 11, DECK);
		}
		for (var at : aCase.lanes()) {
			for (int i = aCase.runup() ? -FAR_RUNWAY : 0; i <= 0; i++) {
				block(structure, at[0] + i, top, at[1] + i * aCase.way().runL, DECK);
			}
			int a = at[0] + aCase.way().cells[0][0];
			int l = at[1] + aCase.way().cells[0][1];
			switch (aCase.onto()) {
				case FLOOR -> {
				}
				case HATCH -> block(structure, a, top, l, Material.AIR);
				case SLAB -> block(structure, a, FLOOR_Y, l, Material.SMOOTH_STONE_SLAB);
				case CARPET -> block(structure, a, FEET_Y, l, Material.MOSS_CARPET);
				case PANEL -> plate(structure, a, FLOOR_Y, l, TrapDoor.Half.BOTTOM, BlockFace.WEST, true);
				case WATER -> {
					box(structure, a - 1, FEET_Y - 3, l - 1, a + 4, FEET_Y, l + 1, DECK);
					box(structure, a, FEET_Y - 2, l, a + 3, FEET_Y, l, Material.WATER);
				}
			}
		}
	}

	/** Ticks one lane's walker down its drop, and times it. */
	private static final class DropDrive implements Listener {

		final Bot bot;
		final PathWalker walker;
		final DropCase aCase;
		final FarLane lane;
		final List<String> trace = new ArrayList<>();
		Location last;
		int ticks;
		int searches;
		int ground;
		int left = -1;
		int centre = -1;
		int landed = -1;
		int next = -1;
		int passed = -1;
		int retouches;
		boolean air;
		double speed;
		double offA = Double.NaN;
		double offL = Double.NaN;
		double health = Double.MAX_VALUE;
		String status = "-";
		volatile boolean finished;

		DropDrive(Bot bot, DropCase aCase, FarLane lane) {
			this.bot = bot;
			this.aCase = aCase;
			this.lane = lane;
			this.last = bot.player().getLocation();
			var points = new ArrayList<Location>();
			for (int i = aCase.runup() ? -FAR_RUNWAY : 0; i <= 0; i++) {
				points.add(lane.at(i + 0.5, FEET_Y + aCase.depth(), i * aCase.way().runL + 0.5));
			}
			int drop = points.size();
			for (var cell : aCase.way().cells) {
				points.add(lane.at(cell[0] + 0.5, FEET_Y, cell[1] + 0.5));
			}
			var path = new Hop(points, PathMove.DROP, drop, 0, 0, ParkourReach.TAKE_OFF_BLOCK);
			PathFinder finder = (from, to, rule) -> CompletableFuture.completedFuture(searches++ == 0 ? path : null);
			this.walker = new PathWalker(bot.body());
			walker.setPace(aCase.pace());
			walker.walkTo(path.getFinalPoint(), finder, PathRule.ANY);
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished) {
				return;
			}
			ticks++;
			var player = bot.player();
			var here = player.getLocation();
			var a = lane.a(here);
			var l = lane.l(here);
			var grounded = player.isOnGround();
			var first = aCase.way().cells[0];
			var second = aCase.way().cells[1];
			health = Math.min(health, player.getHealth());
			if (centre < 0 && (a - 0.5) * first[0] + (l - 0.5) * first[1] >= 0) {
				centre = ticks;
			}
			if (left < 0 && centre > 0 && (a >= 1 || l >= 1)) {
				left = ticks;
			}
			if (landed < 0) {
				if (grounded && here.getY() > FEET_Y + aCase.depth() - 0.6) {
					retouches += air ? 1 : 0;
					air = false;
					ground = ticks;
					speed = Math.hypot(here.getX() - last.getX(), here.getZ() - last.getZ());
				} else if (grounded || aCase.onto() == DropOnto.WATER && player.isInWater()) {
					landed = ticks;
					offA = a - first[0] - 0.5;
					offL = l - first[1] - 0.5;
				} else {
					air = true;
				}
			} else {
				if (next < 0 && Math.floor(a) == second[0] && Math.floor(l) == second[1]) {
					next = ticks;
				}
				if (passed < 0 && (a - second[0] - 0.5) * (second[0] - first[0])
						+ (l - second[1] - 0.5) * (second[1] - first[1]) >= 0) {
					passed = ticks;
				}
			}
			var held = (bot.isForward() ? "F" : "") + (bot.isBackward() ? "B" : "") + (bot.isJump() ? "J" : "")
					+ (player.isSprinting() ? "S" : "");
			status = walker.tick().name();
			trace.add("%3d  a %7.3f  y %7.3f  l %7.3f  %s  %-3s yaw %4.0f  %s%s".formatted(ticks, a,
					here.getY() - FEET_Y, l, grounded ? "ground" : "air   ", held, here.getYaw(), status,
					searches > 1 ? " searches " + searches : ""));
			last = here;
			if (here.getY() < FEET_Y - 4) {
				status = "FELL";
			}
			if (!"WALKING".equals(status) || ticks >= FAR_WATCH) {
				walker.stop();
				finished = true;
			}
		}

		DropRun result(int phase, int round, int fails) {
			return new DropRun(aCase, phase, round, status, speed, since(ground, landed), since(left, landed),
					since(landed, next), since(centre, passed), offA, offL, retouches, searches, fails, health, trace);
		}

		private static int since(int from, int to) {
			return from < 0 || to < 0 ? -1 : to - from;
		}
	}

	/** Writes the walked-drop table, the odd hops' traces and one line per hop. */
	private static void dropReport(List<DropRun> runs) throws IOException {
		var table = new StringBuilder(
				"""
						# Walked drops (measured by ParkourReachIT, Story 7.19)

						The real `PathWalker` over a hand-built path, 8 phases x 2 rounds a row, fall
						damage off. Ticks as min / median / max: `fall` from the last ground tick on the
						edge's level to the landing tick (water: the first tick in it), `left` from the
						centre leaving the edge's cell to the landing, `next` from the landing into the
						next point's cell, `2 cells` from the edge cell's centre to the next point's.
						`along` / `across` is the centre at the landing tick, from the planned cell's.
						`speed` is the step of the last ground tick. `alike`: phases both rounds drove
						alike, tick by tick.

						| row | arrived | fall | left | next | 2 cells | speed | along | across | in cell | odd | refused | alike |
						|---|---|---|---|---|---|---|---|---|---|---|---|---|
						""");
		var traces = new StringBuilder();
		var csv = new StringBuilder("row,phase,round,status,speed,fall,left,next,twoCells,along,across,retouches,"
				+ "searches,failedMoves,minHealth\n");
		for (var rows : runs.stream()
				.collect(Collectors.groupingBy(DropRun::aCase, LinkedHashMap::new, Collectors.toList())).entrySet()) {
			var key = rows.getKey().key();
			var row = rows.getValue();
			var odd = row.stream().filter(r -> !r.odd().isEmpty()).toList();
			table.append("| %s | %d/%d | %s | %s | %s | %s | %s | %s | %s | %d | %s | %d | %d/%d |\n".formatted(key,
					row.stream().filter(r -> "ARRIVED".equals(r.status())).count(), row.size(),
					dropTicks(row, DropRun::fall), dropTicks(row, DropRun::left), dropTicks(row, DropRun::next),
					dropTicks(row, DropRun::cells), dropNumbers(row, DropRun::speed), dropNumbers(row, DropRun::offA),
					dropNumbers(row, DropRun::offL), row.stream().filter(DropRun::inCell).count(),
					tally(odd.stream().map(DropRun::odd).toList()), row.stream().mapToInt(DropRun::fails).sum(),
					row.stream()
							.filter(r -> r.round() == 1 && row.stream()
									.anyMatch(o -> o.round() == 2 && o.phase() == r.phase()
											&& o.trace().size() == r.trace().size()
											&& o.trace().subList(1, o.trace().size())
													.equals(r.trace().subList(1, r.trace().size()))))
							.count(),
					FAR_PHASES));
			if (!odd.isEmpty()) {
				var r = odd.getFirst();
				traces.append("\n### %s, phase %d, round %d: %s\n\n```\n%s\n```\n".formatted(key, r.phase(), r.round(),
						r.odd(), String.join("\n", r.trace())));
			}
			for (var r : row) {
				csv.append(String.format(Locale.ROOT, "%s,%d,%d,%s,%.4f,%d,%d,%d,%d,%.4f,%.4f,%d,%d,%d,%.1f\n", key,
						r.phase(), r.round(), r.status(), r.speed(), r.fall(), r.left(), r.next(), r.cells(), r.offA(),
						r.offL(), r.retouches(), r.searches(), r.fails(), r.health()));
			}
		}
		table.append("""

				## Ticks by depth, straight onto a floor

				`fall` and `2 cells` as above, `fall` at both paces. The search prices a drop
				`fall + 8`, which is what it charged 1 to 3 blocks before Story 7.19.

				| depth | fall | fall + 8 | 2 cells WALK | 2 cells FASTEST |
				|---|---|---|---|---|
				""");
		for (int depth = 1; depth <= 16; depth++) {
			int d = depth;
			var falls = runs.stream().filter(r -> r.aCase().way() == DropWay.STRAIGHT
					&& r.aCase().onto() == DropOnto.FLOOR && r.aCase().runup() && r.aCase().depth() == d).toList();
			table.append("| %d | %s | %s | %s | %s |\n".formatted(d, dropTicks(falls, DropRun::fall),
					dropTicks(falls, r -> r.fall() + 8),
					dropTicks(falls.stream().filter(r -> r.aCase().pace() == Pace.WALK).toList(), DropRun::cells),
					dropTicks(falls.stream().filter(r -> r.aCase().pace() != Pace.WALK).toList(), DropRun::cells)));
		}
		table.append("\n## First odd hop of each row\n").append(traces);
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("walked-drops.md"), table);
		Files.writeString(reports.resolve("walked-drops.csv"), csv);
	}

	private static String dropTicks(List<DropRun> runs, ToIntFunction<DropRun> pick) {
		return tripleI(runs.stream().map(pick::applyAsInt).filter(t -> t >= 0).toList());
	}

	private static String dropNumbers(List<DropRun> runs, ToDoubleFunction<DropRun> pick) {
		return triple(runs.stream().map(pick::applyAsDouble).filter(v -> !Double.isNaN(v)).toList());
	}

	// Story 7.19: deep drops the walk is disturbed in, or that an undisturbed walk
	// reaches in a harder way, with the real finder and walker, side by side in
	// lanes of their own. Levels are over the landing floor's feet, FEET_Y.

	/** The lanes of {@link #measureDisturbedDrops}, and how far they reach. */
	private static final int[][] UPSET_LANES = {{-14, -21}, {-14, -7}, {-14, 7}, {-14, 21}, {14, -21}, {14, -7},
			{14, 7}, {14, 21}};
	private static final int UPSET_REACH = 28;

	private static final int UPSET_WATCH = 300;

	/**
	 * The moment, in place of an air tick, when the body's centre is past the edge
	 * of a walk along a and the body still stands on it.
	 */
	private static final int PAST_EDGE = 0;

	/** What comes before the walkTo that gives a walk its new rule. */
	private enum Restart {
		NONE, STOP,
		/** Nothing: {@link PathWalker#rewalkTo} instead. */
		REWALK
	}

	/** What is done to a walk before a tick of the walker, once. */
	@FunctionalInterface
	private interface Upset {

		/** Leaves the walk alone. */
		Upset NONE = drive -> false;

		/** @return whether it struck on this tick */
		boolean strike(UpsetDrive drive);
	}

	/**
	 * One walk: {@code start} is {a, level, l}, its phases a stride along
	 * {@code (runA, runL)}; {@code delay} is how many ticks every search after the
	 * first takes.
	 */
	private record UpsetCase(String row, Pace pace, String land, Consumer<FarLane> course, double[] start, int runA,
			int runL, int[] goal, int delay, Upset upset) {

		String key() {
			return row + " " + pace;
		}

		UpsetCase to(int a) {
			return new UpsetCase(row, pace, land, course, start, runA, runL, new int[]{a, 0, 0}, delay, upset);
		}

		UpsetCase upset(String what, int delay, Upset upset) {
			return new UpsetCase(row + ", " + what, pace, land, course, start, runA, runL, goal, delay, upset);
		}
	}

	/**
	 * One walk's end: where the body first came down, the first path's fall, and
	 * the second search's start and answer.
	 */
	private record UpsetRun(UpsetCase aCase, int phase, int round, String status, int ticks, int fall, String landed,
			String plan, int searches, String second, boolean airborne, boolean searched, boolean ruled, int fails,
			double health, List<String> trace) {

		boolean clean() {
			return "ARRIVED".equals(status) && fails == 0;
		}
	}

	/**
	 * Story 7.19: what the real finder and walker make of a deep drop when the walk
	 * is started anew, sent elsewhere, sped up or pushed in mid-fall, and of the
	 * landings and edges the map has. The finder is {@code AStarPathFinder} with
	 * its search run at once and its answer held back a set number of ticks, so
	 * that a walk does not depend on how fast the machine searches.
	 */
	@Test
	void measureDisturbedDrops() throws Exception {
		var roster = roster();
		var structure = structure();
		var world = structure.world;
		var runs = new ArrayList<UpsetRun>();
		var bots = new ArrayList<Bot>();
		var events = new ArrayList<MoveEvents>();
		var rules = PaperServer.onMain(() -> dropRules(structure));
		try {
			PaperServer.onMain(() -> {
				setDropRules(structure, List.of(false, false));
				upsetChunks(structure).forEach(c -> world.addPluginChunkTicket(c[0], c[1], PaperServer.plugin()));
				return null;
			});
			PaperServer.awaitUntil(
					() -> upsetChunks(structure).stream()
							.allMatch(c -> world.isChunkLoaded(c[0], c[1])
									&& world.getChunkAt(c[0], c[1]).getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING),
					10_000);
			spawnLanes(roster, structure, bots, events, false);
			var built = "";
			for (int round = 1; round <= FAR_ROUNDS; round++) {
				for (var aCase : upsetCases()) {
					runs.addAll(upsetRuns(bots, events, structure, aCase, round, !aCase.land().equals(built)));
					built = aCase.land();
				}
			}
		} finally {
			try {
				upsetReport(runs);
				cleanUp(roster, events.toArray());
				clear(structure);
			} finally {
				PaperServer.onMain(() -> {
					upsetChunks(structure)
							.forEach(c -> world.removePluginChunkTicket(c[0], c[1], PaperServer.plugin()));
					return setDropRules(structure, rules);
				});
			}
		}
		assertEquals(upsetCases().size() * FAR_PHASES * FAR_ROUNDS, runs.size(), "walks");
		for (var r : runs) {
			assertEquals(20, r.health(), 1e-3, "lost health: " + r);
			assertEquals(0, r.fails(), "refused a move: " + r);
			// Some walks stopped on their way to a landing one block wide, with a gap
			// after it, miss it: the table counts them.
			var stopped = r.aCase().row().contains("stop and walkTo");
			if (!stopped || !r.aCase().row().contains("then a gap")) {
				assertEquals("ARRIVED", r.status(), "did not arrive: " + r);
			}
			assertTrue(stopped || !r.airborne(), "took a path in the fall: " + r);
			assertTrue(stopped || !r.searched(), "searched in the fall: " + r);
		}
	}

	private static List<int[]> upsetChunks(Structure structure) {
		var chunks = new ArrayList<int[]>();
		for (int x = structure.cx - UPSET_REACH >> 4; x <= structure.cx + UPSET_REACH >> 4; x++) {
			for (int z = structure.cz - UPSET_REACH >> 4; z <= structure.cz + UPSET_REACH >> 4; z++) {
				chunks.add(new int[]{x, z});
			}
		}
		return chunks;
	}

	private static List<UpsetCase> upsetCases() {
		var cases = new ArrayList<UpsetCase>();
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			for (int depth : new int[]{5, 6, 16}) {
				var hatch = upset("hatch " + depth, pace, lane -> hatch(lane, depth), depth, FAR_RUN_UP, 0.5);
				cases.add(hatch);
				int[] moments = {1, DROP_FALLS[depth - 1] / 2, DROP_FALLS[depth - 1] - 1};
				for (int delay : new int[]{0, 5, 20}) {
					cases.add(hatch.upset("rewalkTo past the edge, answer after " + delay, delay,
							drive -> drive.restart(PAST_EDGE, Restart.REWALK)));
				}
				for (int moment : moments) {
					for (int delay : new int[]{0, 5, 20}) {
						cases.add(hatch.upset("stop and walkTo at air tick " + moment + ", answer after " + delay,
								delay, drive -> drive.restart(moment, Restart.STOP)));
						cases.add(hatch.upset("rewalkTo at air tick " + moment + ", answer after " + delay, delay,
								drive -> drive.restart(moment, Restart.REWALK)));
					}
					if (depth != 5) {
						cases.add(hatch.upset("walkTo alone at air tick " + moment, 0,
								drive -> drive.restart(moment, Restart.NONE)));
					}
				}
			}
			for (int depth : new int[]{6, 16}) {
				int half = DROP_FALLS[depth - 1] / 2;
				for (int gap = 0; gap <= 2; gap++) {
					if (gap == 2 && pace == Pace.WALK) {
						// No walking body jumps it.
						continue;
					}
					int g = gap;
					var walk = upset(
							gap == 0 ? "edge " + depth + " then a walk" : "edge " + depth + " then a gap of " + gap,
							pace, lane -> edge(lane, depth, g), depth, FAR_RUN_UP, 0.5).to(5);
					cases.add(walk);
					if (gap > 0) {
						for (int delay : new int[]{0, 5}) {
							cases.add(walk.upset("rewalkTo past the edge, answer after " + delay, delay,
									drive -> drive.restart(PAST_EDGE, Restart.REWALK)));
						}
						for (int moment : new int[]{1, half}) {
							for (int delay : new int[]{0, 5}) {
								cases.add(
										walk.upset("stop and walkTo at air tick " + moment + ", answer after " + delay,
												delay, drive -> drive.restart(moment, Restart.STOP)));
								cases.add(walk.upset("rewalkTo at air tick " + moment + ", answer after " + delay,
										delay, drive -> drive.restart(moment, Restart.REWALK)));
							}
						}
					}
					for (int moment : new int[]{PAST_EDGE, half}) {
						var when = moment == half ? " at half, answer after " : " past the edge, answer after ";
						for (int delay : new int[]{0, 5, 20}) {
							cases.add(walk.upset("goal 3 further" + when + delay, delay,
									drive -> drive.due(moment) && drive.walkTo(drive.lane.at(8.5, FEET_Y, 0.5))));
							if (pace == Pace.WALK) {
								cases.add(walk.upset("pace FASTEST" + when + delay, delay, drive -> {
									boolean due = drive.due(moment);
									if (due) {
										drive.walker.setPace(Pace.FASTEST);
									}
									return due;
								}));
							}
						}
					}
				}
			}
			var sides = Map.of("west", new int[]{-1, 0}, "east", new int[]{1, 0}, "north", new int[]{0, -1}, "south",
					new int[]{0, 1});
			for (var from : new TreeMap<>(sides).entrySet()) {
				for (var to : new TreeMap<>(sides).entrySet()) {
					int[] out = from.getValue();
					cases.add(new UpsetCase("Prototype from the " + from.getKey() + " to the " + to.getKey(), pace,
							"Prototype", ParkourReachIT::prototypeHatch,
							new double[]{0.5 + 4.25 * out[0], 6, 0.5 + 4.25 * out[1]}, -out[0], -out[1],
							new int[]{4 * to.getValue()[0], 0, 4 * to.getValue()[1]}, 0, Upset.NONE));
				}
			}
			for (var facing : List.of(BlockFace.WEST, BlockFace.EAST, BlockFace.SOUTH, BlockFace.NORTH)) {
				var side = switch (facing) {
					case WEST -> "far";
					case EAST -> "near";
					case SOUTH -> "left";
					default -> "right";
				};
				cases.add(upset("hatch 6 onto a " + side + " panel", pace, lane -> {
					hatch(lane, 6);
					lay(lane, 1, -2, 0, 1, -2, 0, DECK);
					plate(lane.structure(), lane.a0() + 1, FLOOR_Y, lane.l0(), TrapDoor.Half.BOTTOM, facing, true);
				}, 6, FAR_RUN_UP, 0.5));
			}
			for (double across : new double[]{0.3, 0.7}) {
				for (double from : new double[]{FAR_RUN_UP, FAR_STANDING, 0.5}) {
					cases.add(upset(
							"hatch 6 from " + across + " across, "
									+ (from == FAR_RUN_UP ? "run-up" : from == 0.5 ? "on the lip" : "standing"),
							pace, "hatch 6", lane -> hatch(lane, 6), 6, from, across));
				}
			}
			cases.add(upset("edge 10 past a ledge", pace, lane -> {
				edge(lane, 10, 0);
				lay(lane, 1, 7, 1, 1, 7, 1, DECK);
			}, 10, FAR_RUN_UP, 0.5).upset("pushed onto it", 0, drive -> {
				if (drive.air == 1) {
					drive.bot.player().setVelocity(drive.bot.player().getVelocity().setZ(0.3));
				}
				return drive.air == 1;
			}));
		}
		for (int depth : new int[]{6, 16}) {
			cases.add(upset("hatch " + depth + " from a runway of 12", Pace.FASTEST, "hatch " + depth,
					lane -> hatch(lane, depth), depth, -12.25, 0.5));
			cases.add(upset("edge " + depth + " from a runway of 12", Pace.FASTEST, lane -> edge(lane, depth, 0), depth,
					-12.25, 0.5));
		}
		return cases;
	}

	/**
	 * An undisturbed walk along a, over the edge of the cell (0, 0), 7 cells on.
	 */
	private static UpsetCase upset(String row, Pace pace, String land, Consumer<FarLane> course, int depth, double from,
			double across) {
		return new UpsetCase(row, pace, land, course, new double[]{0.5 + from, depth, across}, 1, 0, new int[]{7, 0, 0},
				0, Upset.NONE);
	}

	private static UpsetCase upset(String row, Pace pace, Consumer<FarLane> course, int depth, double from,
			double across) {
		return upset(row, pace, row, course, depth, from, across);
	}

	/** Fills a box of a lane, bounds inclusive, levels over the landing's feet. */
	private static void lay(FarLane lane, int a1, int y1, int l1, int a2, int y2, int l2, Material material) {
		box(lane.structure(), lane.a0() + a1, FEET_Y + y1, lane.l0() + l1, lane.a0() + a2, FEET_Y + y2, lane.l0() + l2,
				material);
	}

	/** A floor and a roof over all of it, with one hole at (1, 0). */
	private static void hatch(FarLane lane, int depth) {
		lay(lane, -13, -1, -5, 12, -1, 5, DECK);
		lay(lane, -13, depth - 1, -5, 12, depth - 1, 5, DECK);
		lay(lane, 1, depth - 1, 0, 1, depth - 1, 0, Material.AIR);
	}

	/**
	 * A runway one block wide to its edge at (0, 0), over a floor; or, with a gap,
	 * over the landing's one block and a strip that begins past the gap.
	 */
	private static void edge(FarLane lane, int depth, int gap) {
		lay(lane, -12, depth - 1, 0, 0, depth - 1, 0, DECK);
		if (gap == 0) {
			lay(lane, -13, -1, -5, 12, -1, 5, DECK);
		} else {
			lay(lane, 1, -1, 0, 1, -1, 0, DECK);
			lay(lane, 2 + gap, -1, 0, 12, -1, 0, DECK);
		}
	}

	/**
	 * Solar Industries' hatch over the Prototype room, its middle column 172 158 at
	 * (0, 0), x along a: rim at 15, floor at 9.
	 */
	private static void prototypeHatch(FarLane lane) {
		lay(lane, -13, -1, -5, 12, -1, 5, DECK);
		lay(lane, -13, 5, -5, 12, 5, 5, DECK);
		lay(lane, -1, 5, 0, 1, 5, 0, Material.AIR);
		lay(lane, 0, 5, -1, 0, 5, 1, Material.AIR);
		lay(lane, 0, 0, 0, 0, 0, 0, Material.WHITE_CARPET);
		plate(lane.structure(), lane.a0() - 1, FEET_Y, lane.l0(), TrapDoor.Half.TOP, BlockFace.EAST, true);
		var oak = (TrapDoor) Material.DARK_OAK_TRAPDOOR.createBlockData();
		oak.setFacing(BlockFace.NORTH);
		oak.setHalf(TrapDoor.Half.BOTTOM);
		oak.setOpen(true);
		placeData(lane.structure(), lane.a0() - 1, FEET_Y, lane.l0() + 1, oak);
	}

	/** One round of a case, every phase at once, as {@link #farRuns} flies it. */
	private static List<UpsetRun> upsetRuns(List<Bot> bots, List<MoveEvents> events, Structure structure,
			UpsetCase aCase, int round, boolean build) throws Exception {
		var drives = new ArrayList<UpsetDrive>();
		PaperServer.onMain(() -> {
			if (build) {
				wipe(structure);
			}
			var stride = aCase.pace() == Pace.WALK ? FAR_WALK_STRIDE : FAR_SPRINT_STRIDE;
			for (int phase = 0; phase < FAR_PHASES; phase++) {
				var lane = new FarLane(structure, UPSET_LANES[phase][0], UPSET_LANES[phase][1]);
				if (build) {
					aCase.course().accept(lane);
				}
				var on = phase * stride / FAR_PHASES;
				var start = aCase.start();
				setDown(bots.get(phase), events.get(phase),
						lane.at(start[0] + on * aCase.runA(), FEET_Y + start[1], start[2] + on * aCase.runL()),
						NEAR_STEP_HEIGHT);
				bots.get(phase).player().setHealth(20);
			}
			return null;
		});
		PaperServer.awaitTicks(NEAR_SETTLE);
		try {
			PaperServer.onMain(() -> {
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					var lane = new FarLane(structure, UPSET_LANES[phase][0], UPSET_LANES[phase][1]);
					var drive = new UpsetDrive(bots.get(phase), aCase, lane);
					Bukkit.getPluginManager().registerEvents(drive, PaperServer.plugin());
					drives.add(drive);
				}
				return null;
			});
			PaperServer.awaitUntil(() -> drives.stream().allMatch(d -> d.finished), UPSET_WATCH + 40);
			return PaperServer.onMain(() -> {
				var runs = new ArrayList<UpsetRun>();
				for (int phase = 0; phase < FAR_PHASES; phase++) {
					runs.add(drives.get(phase).result(phase, round, events.get(phase).fails.size()));
				}
				return runs;
			});
		} finally {
			PaperServer.onMain(() -> {
				drives.forEach(HandlerList::unregisterAll);
				return null;
			});
		}
	}

	/**
	 * The real finder, its search run at once on the main thread: the plugin it is
	 * given schedules nothing.
	 */
	private static PathFinder instantFinder() {
		var plugin = PaperServer.plugin();
		var scheduler = instead(BukkitScheduler.class, plugin.getServer().getScheduler(), "runTask", args -> {
			((Runnable) args[1]).run();
			return null;
		});
		var server = instead(Server.class, plugin.getServer(), "getScheduler", args -> scheduler);
		return new AStarPathFinder(instead(Plugin.class, plugin, "getServer", args -> server));
	}

	/** @return {@code real}, but for the methods whose name begins as given */
	private static <T> T instead(Class<T> type, T real, String method, Function<Object[], Object> answer) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, called,
				args) -> called.getName().startsWith(method) ? answer.apply(args) : called.invoke(real, args)));
	}

	/** Ticks one lane's walk, strikes it once, and holds its searches back. */
	private static final class UpsetDrive implements Listener, PathFinder {

		final Bot bot;
		final PathWalker walker;
		final UpsetCase aCase;
		final FarLane lane;
		final Location goal;
		final PathFinder real = instantFinder();
		final TreeMap<Integer, Runnable> answers = new TreeMap<>();
		final List<String> trace = new ArrayList<>();
		int ticks;
		int ground;
		/** Ticks since the last one on the ground of the edge's level, till landed. */
		int air;
		int landed = -1;
		int fall = -1;
		String landing = "-";
		String plan = "-";
		String second = "-";
		int searches;
		PathResult path;
		boolean struck;
		/** Past the edge and not landed, whatever the body reports of the ground. */
		boolean falling;
		/** Took a later path in the fall. */
		boolean airborne;
		/** Searched again in the fall. */
		boolean searched;
		boolean ruled;
		double health = Double.MAX_VALUE;
		String status = "-";
		volatile boolean finished;

		UpsetDrive(Bot bot, UpsetCase aCase, FarLane lane) {
			this.bot = bot;
			this.aCase = aCase;
			this.lane = lane;
			this.goal = lane.at(aCase.goal()[0] + 0.5, FEET_Y + aCase.goal()[1], aCase.goal()[2] + 0.5);
			this.walker = new PathWalker(bot.body());
			walker.setPace(aCase.pace());
			walker.walkTo(goal, this, PathRule.ANY);
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule) {
			throw new UnsupportedOperationException("the walker gives its pace and step height");
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace,
				double stepHeight) {
			var found = real.find(from, to, rule, pace, stepHeight).join();
			var fell = "no fall";
			if (found instanceof HintedPathResult hinted) {
				for (int i = found.getPoints().size() - 1; i > 0; i--) {
					if (hinted.getMove(i) == PathMove.DROP) {
						fell = cell(found.getPoints().get(i - 1)) + " to " + cell(found.getPoints().get(i));
					}
				}
			}
			if (++searches == 1) {
				plan = fell;
				return CompletableFuture.completedFuture(found);
			}
			searched |= falling;
			if (searches == 2) {
				second = "%s, %s".formatted(
						found.canReachFinalPoint() ? "reaches" : "PARTIAL to " + cell(found.getFinalPoint()), fell);
			}
			trace.add("     search " + searches + " from " + cell(from) + " at " + pace + ": "
					+ found.getPoints().stream().map(this::cell).collect(Collectors.joining(" "))
					+ (found.canReachFinalPoint() ? "" : " PARTIAL"));
			var future = new CompletableFuture<PathResult>();
			if (aCase.delay() == 0) {
				future.complete(found);
			} else {
				answers.put(ticks + aCase.delay(), () -> future.complete(found));
			}
			return future;
		}

		/** @return a cell as {@code a,level,l} */
		private String cell(Location at) {
			return "%d,%d,%d".formatted((int) Math.floor(lane.a(at)), at.getBlockY() - FEET_Y,
					(int) Math.floor(lane.l(at)));
		}

		/** @return whether this tick is that air tick, or {@link #PAST_EDGE} */
		boolean due(int moment) {
			return moment == PAST_EDGE ? falling && air == 0 : air == moment;
		}

		boolean restart(int moment, Restart how) {
			if (!due(moment)) {
				return false;
			}
			PathRule rule = (view, x, y, z) -> ruled = true;
			if (how == Restart.REWALK) {
				walker.rewalkTo(goal, this, rule);
				return true;
			}
			if (how == Restart.STOP) {
				walker.stop();
			}
			walker.walkTo(goal, this, rule);
			return true;
		}

		boolean walkTo(Location to) {
			walker.walkTo(to, this, PathRule.ANY);
			return true;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || finished) {
				return;
			}
			ticks++;
			var player = bot.player();
			var here = player.getLocation();
			var level = here.getY() - FEET_Y;
			var grounded = player.isOnGround();
			health = Math.min(health, player.getHealth());
			if (landed < 0) {
				if (grounded && level > aCase.start()[1] - 0.6) {
					ground = ticks;
					air = 0;
				} else if (grounded) {
					landed = ticks;
					fall = ticks - ground;
					air = 0;
				} else {
					air = ticks - ground;
				}
			} else if (ticks == landed + 1) {
				// A bot's place is a tick behind its contacts.
				landing = "%s at %.2f".formatted(cell(here), level);
			}
			falling = landed < 0 && (level < aCase.start()[1] - 0.6 || aCase.runA() == 1 && lane.a(here) >= 1);
			var due = answers.remove(ticks);
			if (due != null) {
				due.run();
			}
			var now = !struck && aCase.upset().strike(this);
			struck |= now;
			status = walker.tick().name();
			var adopted = walker.getPath() != null && walker.getPath() != path;
			airborne |= adopted && falling && searches > 1;
			path = walker.getPath();
			trace.add("%3d  a %7.3f  y %7.3f  l %7.3f  %s  %-3s look %4.0f  %s%s%s".formatted(ticks, lane.a(here),
					level, lane.l(here), grounded ? "ground" : "air   ",
					(bot.isForward() ? "F" : "") + (bot.isBackward() ? "B" : "") + (bot.isJump() ? "J" : ""),
					bot.getLookYaw(), status, now ? " STRUCK" : "", adopted ? " adopts a path" : ""));
			if (level < -4) {
				status = "FELL";
			}
			if (!"WALKING".equals(status) || ticks >= UPSET_WATCH) {
				walker.stop();
				finished = true;
			}
		}

		UpsetRun result(int phase, int round, int fails) {
			return new UpsetRun(aCase, phase, round, status, ticks, fall, landing, plan, searches, second, airborne,
					searched, ruled, fails, health, trace);
		}
	}

	/** Writes the disturbed-drop table, a trace of each row's first failure. */
	private static void upsetReport(List<UpsetRun> runs) throws IOException {
		var table = new StringBuilder(
				"""
						# Disturbed deep drops (measured by ParkourReachIT, Story 7.19)

						The real finder and `PathWalker`, step height 1.1, fall damage off, 8 phases x 2
						rounds a row. Cells are `a,level,l` from the edge's cell, levels over the
						landing floor; for the Prototype hatch from its middle column, x along a, z
						along l. `plan` is the first path's first fall, `lands` where the body first
						came down below the edge, `second search` whether it reaches the goal and its
						first fall. `in air`: hops that took a later path between the edge and the
						landing, by the body's place; `sought`: hops that searched again there. `rule`:
						hops whose new rule was asked anything. `alike`: phases both rounds drove alike.

						| row | arrived | outcomes | plan | lands | fall | searches | second search | in air | sought | rule | refused | ticks | alike |
						|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
						""");
		var traces = new StringBuilder("\n## First failure of each row\n");
		var all = new StringBuilder();
		var csv = new StringBuilder(
				"row;phase;round;status;ticks;fall;lands;plan;searches;second;inAir;sought;ruled;failedMoves;minHealth\n");
		for (var rows : runs.stream()
				.collect(Collectors.groupingBy(r -> r.aCase().key(), LinkedHashMap::new, Collectors.toList()))
				.entrySet()) {
			var row = rows.getValue();
			table.append("| %s | %d/%d | %s | %s | %s | %s | %s | %s | %d | %d | %d | %d | %s | %d/%d |\n".formatted(
					rows.getKey(), row.stream().filter(UpsetRun::clean).count(), row.size(),
					tally(row.stream().map(UpsetRun::status).toList()),
					tally(row.stream().map(UpsetRun::plan).toList()),
					tally(row.stream().map(UpsetRun::landed).toList()),
					tripleI(row.stream().map(UpsetRun::fall).toList()),
					tripleI(row.stream().map(UpsetRun::searches).toList()),
					tally(row.stream().map(UpsetRun::second).toList()), row.stream().filter(UpsetRun::airborne).count(),
					row.stream().filter(UpsetRun::searched).count(), row.stream().filter(UpsetRun::ruled).count(),
					row.stream().mapToInt(UpsetRun::fails).sum(), tripleI(row.stream().map(UpsetRun::ticks).toList()),
					row.stream()
							.filter(r -> r.round() == 1 && row.stream()
									.anyMatch(o -> o.round() == 2 && o.phase() == r.phase()
											&& o.trace().subList(1, o.trace().size())
													.equals(r.trace().subList(1, r.trace().size()))))
							.count(),
					FAR_PHASES));
			row.stream().filter(r -> !r.clean()).findFirst()
					.ifPresent(r -> traces.append("\n### %s, phase %d, round %d: %s\n\n```\n%s\n```\n"
							.formatted(rows.getKey(), r.phase(), r.round(), r.status(), String.join("\n", r.trace()))));
			for (var r : row) {
				if (r.round() == 1) {
					all.append("\n### %s, phase %d: %s\n%s\n".formatted(rows.getKey(), r.phase(), r.status(),
							String.join("\n", r.trace())));
				}
				csv.append(String.format(Locale.ROOT, "%s;%d;%d;%s;%d;%d;%s;%s;%d;%s;%s;%s;%s;%d;%.1f\n", rows.getKey(),
						r.phase(), r.round(), r.status(), r.ticks(), r.fall(), r.landed(), r.plan(), r.searches(),
						r.second(), r.airborne(), r.searched(), r.ruled(), r.fails(), r.health()));
			}
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("disturbed-drops.md"), table.append(traces));
		Files.writeString(reports.resolve("disturbed-drops.csv"), csv);
		Files.writeString(reports.resolve("disturbed-drops-traces.txt"), all);
	}

	/**
	 * @return a row's outcomes over the rounds, for an assertion's failure message
	 */
	private static String outcomes(Map<String, List<Result>> rows, String key) {
		var runs = rows.get(key);
		assertNotNull(runs, "row " + key + " was never run: " + rows.keySet());
		return runs.stream().map(Result::outcome).collect(Collectors.joining("/"));
	}

	/** Pins a row's outcome, the same in every round. */
	private static void assertOutcome(Map<String, List<Result>> rows, String key, String outcome) {
		var runs = rows.get(key);
		assertNotNull(runs, "row " + key + " was never run: " + rows.keySet());
		for (var r : runs) {
			assertEquals(outcome, r.outcome(),
					() -> "row " + key + " round " + r.round() + ", every round: " + outcomes(rows, key));
		}
	}

	/**
	 * Pins that a row jumped and landed or fell, so the row was measured at all.
	 */
	private static void assertMeasuredNeos(Map<String, List<Result>> rows, String key) {
		var runs = rows.get(key);
		assertNotNull(runs, "row " + key + " was never run: " + rows.keySet());
		for (var r : runs) {
			assertTrue(r.outcome().equals("landed") || r.outcome().equals("fell"),
					"walking neo " + key + " round " + r.round() + " did not land or fall: " + r.outcome());
		}
	}

	/**
	 * Pins a measured number of the landed flight, every round, within a tolerance.
	 */
	private static void assertFlight(Map<String, List<Result>> rows, String key, ToDoubleFunction<Flight> got,
			double want, double tolerance) {
		for (var r : rows.get(key)) {
			assertNotNull(r.flight(), "row " + key + " round " + r.round() + " never flew");
			var value = got.applyAsDouble(r.flight());
			assertTrue(Math.abs(value - want) <= tolerance,
					"row " + key + " round " + r.round() + ": " + value + " not within " + tolerance + " of " + want);
		}
	}

	/** Pins the airtime of a landed flight, every round, within a tick range. */
	private static void assertTicks(Map<String, List<Result>> rows, String key, int min, int max) {
		for (var r : rows.get(key)) {
			assertNotNull(r.flight(), "row " + key + " round " + r.round() + " never flew");
			var ticks = r.flight().airTicks();
			assertTrue(ticks >= min && ticks <= max,
					"row " + key + " round " + r.round() + ": " + ticks + " flight ticks not in " + min + ".." + max);
		}
	}

	/**
	 * Pins a lane run's steady blocks per tick, every round, within a tolerance.
	 */
	private static void assertSpeed(Map<String, List<Result>> rows, String key, double want, double tolerance) {
		for (var r : rows.get(key)) {
			assertNotNull(r.speed(), "row " + key + " round " + r.round() + " never reached a steady pace");
			var value = r.speed().steady();
			assertTrue(Math.abs(value - want) <= tolerance, "row " + key + " round " + r.round() + ": " + value
					+ " b/t not within " + tolerance + " of " + want);
		}
	}

	/**
	 * Pins where the head first met the ceiling, every round: it must have touched,
	 * within a tolerance of the blocks past the press.
	 */
	private static void assertCeiling(Map<String, List<Result>> rows, String key, double want, double tolerance) {
		for (var r : rows.get(key)) {
			assertTrue(r.headTick() >= 0, "row " + key + " round " + r.round() + " never touched the ceiling");
			assertTrue(Math.abs(r.headBlocks() - want) <= tolerance, "row " + key + " round " + r.round() + ": head at "
					+ r.headBlocks() + " blocks past the press, not within " + tolerance + " of " + want);
		}
	}

	/**
	 * @return every geometry whose reach and travel time the search needs, per pace
	 */
	private static List<Case> cases() {
		var cases = new ArrayList<Case>();
		// The plain gap, open sky: the jump's horizontal reach, its rise and its drop.
		for (int gap = 1; gap <= 5; gap++) {
			cases.add(new Case("gap-" + gap, Shape.STRAIGHT, 0, gap + 1, 0, null, false, false, false, true));
		}
		for (int gap = 1; gap <= 3; gap++) {
			cases.add(
					new Case("gap-" + gap + "-walk", Shape.STRAIGHT, 0, gap + 1, 0, null, false, false, false, false));
		}
		for (int gap = 1; gap <= 3; gap++) {
			cases.add(new Case("rise-1-" + gap, Shape.STRAIGHT, 0, gap + 1, 1, null, false, false, false, true));
			cases.add(new Case("rise-1-" + gap + "-walk", Shape.STRAIGHT, 0, gap + 1, 1, null, false, false, false,
					false));
			cases.add(new Case("rise-2-" + gap, Shape.STRAIGHT, 0, gap + 1, 2, null, false, false, false, true));
		}
		for (int drop = 1; drop <= 4; drop++) {
			cases.add(new Case("drop-" + drop, Shape.STRAIGHT, 0, 2, -drop, null, false, false, false, false));
		}
		// The moves A* charges as time on the ground: a jumped walk on a flat floor,
		// a jumped step up one block, and a plain run-off of 1 to 3 blocks, measured
		// cell to cell at both paces.
		cases.add(new Case("flat-jump", Shape.STRAIGHT, 0, 1, 0, null, false, false, false, true));
		cases.add(new Case("flat-jump-walk", Shape.STRAIGHT, 0, 1, 0, null, false, false, false, false));
		cases.add(step("step-up", true));
		cases.add(step("step-up-walk", false));
		for (int drop = 1; drop <= 3; drop++) {
			cases.add(fall("run-off-" + drop, drop, true));
			cases.add(fall("run-off-" + drop + "-walk", drop, false));
		}
		// The same gaps over water, as the Jardin bank's pond is.
		cases.add(new Case("water-1", Shape.STRAIGHT, 0, 2, 0, null, true, false, false, false));
		cases.add(new Case("water-2", Shape.STRAIGHT, 0, 3, 0, null, true, false, false, true));
		// Head-hitters: a ceiling 2 levels above the take-off feet over a flat gap,
		// then the Secretariat window jump (a bottom slab, 2.5 of room, the landing
		// half a block higher 2 cells on), then a landing the capped apex cannot reach.
		for (int gap = 1; gap <= 3; gap++) {
			cases.add(new Case("ceil-2-" + gap, Shape.STRAIGHT, 0, gap + 1, 0, 2, false, false, false, true));
			cases.add(
					new Case("ceil-2-" + gap + "-walk", Shape.STRAIGHT, 0, gap + 1, 0, 2, false, false, false, false));
		}
		cases.add(new Case("secretariat", Shape.STRAIGHT, 0, 2, 1, 3, false, true, false, true));
		cases.add(new Case("secretariat-walk", Shape.STRAIGHT, 0, 2, 1, 3, false, true, false, false));
		// The Secretariat window's diagonals, which the search offers but the real map
		// says the bot falls short of: slab take-off, floor half a block over its top,
		// void between, ceiling over the whole run. The window as built leaves 2.5 of
		// headroom; the next half level, 3.0, hangs slabs between the block faces.
		// At the sprint key, which covers the SPRINT and FASTEST single jumps alike.
		cases.add(window("win-25-straight", 0, 2, 5));
		cases.add(window("win-25-2-1", 2, 1, 5));
		cases.add(window("win-25-1-2", 1, 2, 5));
		cases.add(window("win-25-2-2", 2, 2, 5));
		cases.add(window("win-30-straight", 0, 2, 6));
		cases.add(window("win-30-2-1", 2, 1, 6));
		cases.add(window("win-30-1-2", 1, 2, 6));
		cases.add(window("win-30-2-2", 2, 2, 6));
		// The same 2.5 of room over wider gaps: how far a capped apex still carries.
		cases.add(new Case("ceil-25-2", Shape.STRAIGHT, 0, 3, 1, 3, false, true, false, true));
		cases.add(new Case("ceil-25-2-walk", Shape.STRAIGHT, 0, 3, 1, 3, false, true, false, false));
		cases.add(new Case("ceil-25-3", Shape.STRAIGHT, 0, 4, 1, 3, false, true, false, true));
		cases.add(new Case("ceil-2-too-high", Shape.STRAIGHT, 0, 2, 1, 2, false, false, false, true));
		// Diagonal gaps over empty columns: across a corner, and at an angle.
		cases.add(new Case("diag-1-1", Shape.DIAGONAL, 1, 1, 0, null, false, false, false, true));
		cases.add(new Case("diag-2-2", Shape.DIAGONAL, 2, 2, 0, null, false, false, false, true));
		cases.add(new Case("diag-2-2-walk", Shape.DIAGONAL, 2, 2, 0, null, false, false, false, false));
		cases.add(new Case("diag-3-3", Shape.DIAGONAL, 3, 3, 0, null, false, false, false, true));
		cases.add(new Case("diag-2-1", Shape.SHALLOW, 2, 1, 0, null, false, false, false, true));
		cases.add(new Case("diag-3-1", Shape.SHALLOW, 3, 1, 0, null, false, false, false, true));
		cases.add(new Case("diag-3-2", Shape.SHALLOW, 3, 2, 0, null, false, false, false, true));
		// The neo: the jump swings the box past a pillar standing beside the
		// take-off's row, then the same with a second pillar in the run's file (the
		// pair of walls the search refuses), then the same swings walked (T7: whether
		// the search may keep the (1,1) neo at WALK rests on these two).
		cases.add(neo("neo-1-1", 1, 1, false, true));
		cases.add(neo("neo-1-2", 1, 2, false, true));
		cases.add(neo("neo-2-1", 2, 1, false, true));
		cases.add(neo("neo-blocked", 1, 1, true, true));
		cases.add(neo("neo-1-1-walk", 1, 1, false, false));
		cases.add(neo("neo-1-2-walk", 1, 2, false, false));
		// The climb jump: out of a ladder column, at the exit level and one below it.
		for (int gap = 1; gap <= 3; gap++) {
			cases.add(new Case("climb-" + gap, Shape.CLIMB, 0, gap + 1, 0, null, false, false, false, false));
			cases.add(
					new Case("climb-" + gap + "-down", Shape.CLIMB, 0, gap + 1, -1, null, false, false, false, false));
			cases.add(new Case("climb-" + gap + "-fast", Shape.CLIMB, 0, gap + 1, 0, null, false, false, false, true));
		}
		// The ground speeds themselves, per pace as the walker drives it.
		cases.add(ground("run-walk", false, false));
		cases.add(ground("run-sprint", true, false));
		cases.add(ground("run-fastest", true, true));
		return cases;
	}

	/**
	 * A one-block step up, jumped when the next point is within the walker's step
	 * reach.
	 */
	private static Case step(String name, boolean sprint) {
		return new Case(name, Shape.STRAIGHT, 0, 1, 1, null, false, false, false, sprint, true, STEP_PRESS, false,
				Double.NaN, false);
	}

	/**
	 * A neo: the body runs its file and turns in the air for the landing beyond the
	 * pillar's edge, swinging the box past the corner it runs at.
	 */
	private static Case neo(String name, int dx, int dz, boolean blocked, boolean sprint) {
		return new Case(name, Shape.NEO, dx, dz, 0, null, false, false, blocked, sprint);
	}

	/**
	 * One Secretariat window hop: the landing is {@code (dx, dz)} cells away, half
	 * a block over the slab top the run starts on, under a ceiling whose first
	 * blocked face is {@code room / 2} above that slab top (5: whole blocks; 6:
	 * hanging slabs).
	 */
	private static Case window(String name, int dx, int dz, int room) {
		return new Case(name, Shape.WINDOW, dx, dz, 1, room, false, true, false, true);
	}

	/** A one- to three-block step down, walked or run off without jumping. */
	private static Case fall(String name, int drop, boolean sprint) {
		return new Case(name, Shape.STRAIGHT, 0, 1, -drop, null, false, false, false, sprint, false, TAKE_OFF, false,
				Double.NaN, false);
	}

	/** A flat lane, held at one pace: {@code bunny} jumps every grounded tick. */
	private static Case ground(String name, boolean sprint, boolean bunny) {
		return new Case(name, Shape.RUN, 0, 1, 0, null, false, false, false, sprint, false, TAKE_OFF, bunny, LANE,
				false);
	}

	private static Result run(BotRoster roster, Structure structure, Case aCase, int round) throws Exception {
		Bot bot = null;
		Drive watched = null;
		try {
			PaperServer.onMain(() -> {
				structure.clear();
				build(structure, aCase);
				return null;
			});
			bot = PaperServer.onMain(() -> roster.spawn(NAME, start(structure, aCase)));
			PaperServer.awaitTicks(10);
			var drive = new Drive(bot, aCase, structure, round);
			watched = drive;
			register(drive);
			try {
				PaperServer.awaitUntil(drive::settled, WATCH_TICKS);
			} catch (AssertionError neverSettled) {
				// Wherever the bot got to is a result: only the asserted rows decide.
			}
			var outcome = aCase.shape() == Shape.RUN
					? "ran"
					: PaperServer.onMain(() -> outcome(structure, aCase, drive));
			var flight = drive.flight;
			var speed = aCase.shape() == Shape.RUN ? speed(drive) : null;
			// Where the head first met the ceiling: run tick, and blocks along the line
			// past the press, kept even on rows that fell and so never got a flight.
			var headTick = drive.headTick;
			var headBlocks = headTick < 0 || Double.isNaN(drive.headAlong) || Double.isNaN(drive.pressed)
					? Double.NaN
					: drive.headAlong - drive.pressed;
			System.out.println("REACH " + aCase + " round " + round + " -> " + outcome + ", "
					+ (flight == null
							? "no flight"
							: "off at " + where(flight.off()) + ", landed at " + where(flight.on()) + ", "
									+ fmt(flight.distance()) + " blocks over " + fmt(flight.rise()) + " in "
									+ flight.airTicks() + " ticks")
					+ (headTick < 0
							? ""
							: ", head touched ceiling at tick " + headTick + ", " + fmt(headBlocks)
									+ " blocks past the press")
					+ (speed == null ? "" : ", " + fmt(speed.steady()) + " b/t after " + speed.rampTicks() + " ticks")
					+ ", " + drive.ticks + " ticks");
			return new Result(aCase, round, outcome, flight, drive.ticks, speed, headTick, headBlocks,
					List.copyOf(drive.trace), aCase.shape() == Shape.HANG ? hangRow(drive) : null);
		} finally {
			var runner = bot;
			var listener = watched;
			PaperServer.onMain(() -> {
				if (listener != null) {
					HandlerList.unregisterAll(listener);
				}
				if (runner != null) {
					roster.remove(runner);
				}
				return null;
			});
		}
	}

	/**
	 * Ground-speed stats of a lane run: the mean blocks/tick over the 10 ticks
	 * before the release, and the ticks from the first moving tick until the 5-tick
	 * mean last reached 95 % of it.
	 */
	private static Speed speed(Drive drive) {
		var samples = drive.samples;
		int stop = drive.stopTick;
		if (stop < 12 || samples.size() < stop) {
			return null;
		}
		// Sample of tick t sits at index t - 1: the list starts at tick 1.
		var steady = (samples.get(stop - 1)[5] - samples.get(stop - 11)[5]) / 10;
		if (steady <= 0) {
			return null;
		}
		int moved = 0;
		while (moved < samples.size() && samples.get(moved)[5] < 0.02) {
			moved++;
		}
		int ramp = -1;
		for (int i = Math.min(moved + 5, samples.size() - 1); i < stop; i++) {
			if ((samples.get(i)[5] - samples.get(i - 5)[5]) / 5 >= steady * 0.95) {
				ramp = (int) (samples.get(i)[0] - samples.get(moved)[0]);
				break;
			}
		}
		return new Speed(steady, ramp, samples.get(stop - 1)[5], stop);
	}

	/**
	 * Holds the raw keys for one run and records its trajectory, from the bot's
	 * tick event so every key takes effect the tick it is set. Main thread only.
	 */
	private static final class Drive implements Listener {

		final Bot bot;
		final Case aCase;
		final Structure structure;
		final Location from;
		final Location to;
		final double ux;
		final double uz;
		/** The heading of the run to the landing. */
		final float yaw;
		/** The distance along that line at which the jump key goes down. */
		final double pressAt;
		double highest;
		double length;
		double pressed = Double.NaN;
		double jumpAt;
		int ticks;
		/** The feet position the body left the ground at, once it is airborne. */
		Location off;
		/** The tick of that take-off, the start of the flight's clock. */
		int offTick;
		/** Whether the body has been off the ground since the key went down. */
		boolean airborne;
		/** The tick a hang run pressed jump at the rung, -1 while it still climbs. */
		int hangPress = -1;
		/** The feet the hang's leap started from. */
		double hangY = Double.NaN;
		/** The first tick past the press with the body on a floor again, and its z. */
		int touchTick = -1;
		double touchCarryZ = Double.NaN;
		/** The jump the run measured: the first flight past the take-off cell. */
		Flight flight;
		int releaseAt = -1;
		/** The tick a lane run released its keys, for the speed stats. */
		int stopTick = -1;
		/** One entry per tick: {tick, x, y, z, onGround, along}. */
		final List<double[]> samples = new ArrayList<>();
		volatile Location ended;
		/** The first blocked level of the case's ceiling, NaN when it has none. */
		final double ceilBottom;
		/** The tick the head first touched that ceiling, and how far along it was. */
		int headTick = -1;
		double headAlong = Double.NaN;

		/** The round this run belongs to, for the trace dump. */
		final int round;

		Drive(Bot bot, Case aCase, Structure structure, int round) {
			this.bot = bot;
			this.aCase = aCase;
			this.structure = structure;
			this.round = round;
			from = start(structure, aCase);
			to = landing(structure, aCase);
			var dx = to.getX() - from.getX();
			var dz = to.getZ() - from.getZ();
			length = Math.sqrt(dx * dx + dz * dz);
			// A neo runs straight at the void and swings round the pillar in the air:
			// its line is the +z axis, and the landing only aims the air turn.
			ux = aCase.shape() == Shape.NEO ? 0 : dx / length;
			uz = aCase.shape() == Shape.NEO ? 1 : dz / length;
			yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
			// The take-off cell is the centre column; the key goes down at the walker's
			// seam past its centre (a step presses before it).
			pressAt = (structure.cx + 0.5 - from.getX()) * ux + (structure.cz + 0.5 - from.getZ()) * uz + aCase.press();
			// The ceiling's first blocked face: whole blocks sit on levels, and the
			// window measures its headroom in half-blocks to reach the 3.0 that sits
			// between two block faces.
			ceilBottom = aCase.headroom() == null
					? Double.NaN
					: aCase.shape() == Shape.WINDOW
							? takeOffFeet(aCase) + aCase.headroom() * 0.5
							: Math.floor(takeOffFeet(aCase)) + aCase.headroom();
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || ended != null) {
				return;
			}
			ticks++;
			var here = bot.player().getLocation();
			var onGround = bot.player().isOnGround();
			var along = (here.getX() - from.getX()) * ux + (here.getZ() - from.getZ()) * uz;
			samples.add(new double[]{ticks, here.getX(), here.getY(), here.getZ(), onGround ? 1 : 0, along});
			highest = Math.max(highest, here.getY());
			if (releaseAt < 0 && headTick < 0 && !Double.isNaN(ceilBottom) && here.getY() + BODY >= ceilBottom - 0.02) {
				// The head meets the window's ceiling here for the first time: the solver
				// parks the body flush under the face, to within its collision skin.
				headTick = ticks;
				headAlong = along;
			}
			if (releaseAt < 0) {
				drive(here, onGround, along);
			}
			if (flight == null && airborne && off != null && onGround && !above(structure, here, PIT)
					&& (aCase.shape() != Shape.HANG || hangSettled(here))) {
				// The body has touched down on a deck again: the jump is over, and so is
				// the run. Touching the pit first is a miss, not a landing. A hang run
				// waits for a settled footing: its leap grazes the shelf's edge, grounded
				// for a tick with its feet still above the shelf's top (PathWalkerIT's
				// trace), and the flight is not over there.
				landed(here);
				releaseAt = ticks + SETTLE_TICKS;
				bot.setForward(false);
				bot.setJump(false);
				bot.setSprint(false);
			}
			if (ticks > WATCH_TICKS || (releaseAt > 0 && ticks >= releaseAt)) {
				ended = here;
			}
			trace.add("%s,%d,%d,%.3f,%.3f,%.3f,%s,%s,%s,%s".formatted(aCase.name(), round, ticks, here.getX(),
					here.getY(), here.getZ(), onGround, bot.player().isSprinting(), fmt(highest - here.getY()),
					bot.player().getHealth()));
		}

		/** Every tick of the run, for the trajectory dump. */
		final List<String> trace = new ArrayList<>();

		/** Presses the keys of the run-up, the take-off and the air steering. */
		private void drive(Location here, boolean onGround, double along) {
			if (aCase.shape() == Shape.RUN) {
				// A ground-speed lane: the pace's keys held until the release mark.
				bot.setForward(true);
				bot.setSprint(aCase.sprint());
				bot.setJump(aCase.bunny());
				bot.setLook(yaw, 0f);
				bot.setHeading(yaw);
				if (along >= aCase.stopAt()) {
					stopTick = ticks;
					releaseAt = ticks + SETTLE_TICKS;
					bot.setForward(false);
					bot.setSprint(false);
					bot.setJump(false);
				}
				return;
			}
			if (aCase.shape() == Shape.HANG) {
				driveHang(here, onGround);
				return;
			}
			if (aCase.shape() == Shape.CLIMB) {
				// No runway: press into the rungs and jump until the body is off the column.
				bot.setForward(true);
				bot.setJump(true);
				bot.setSprint(aCase.sprint());
				bot.setLook(0f, 0f);
				bot.setHeading(0f);
				if (off == null && here.getBlockZ() - structure.cz >= 1) {
					// The body has left the column: that is the take-off of the climb jump.
					off = here.clone();
					offTick = ticks;
					airborne = true;
				}
				return;
			}
			bot.setForward(true);
			bot.setSprint(aCase.sprint());
			if (Double.isNaN(pressed)) {
				bot.setLook(yaw, 0f);
				bot.setHeading(yaw);
				if (onGround && along >= pressAt) {
					// The seam: a jump presses the key here, a run-off just marks where it
					// last stood, so its flight starts when the body is off the deck.
					pressed = along;
					jumpAt = ticks + JUMP_TICKS;
					off = aCase.jump() ? here.clone() : null;
					offTick = aCase.jump() ? ticks : -1;
					bot.setJump(aCase.jump());
				}
			} else {
				bot.setJump(aCase.jump() && ticks <= jumpAt);
				// A neo swings round the pillar's edge: straight out first, then the landing.
				var aimed = aCase.shape() == Shape.NEO && ticks >= jumpAt - JUMP_TICKS + TURN_TICKS
						? yawTo(here, to)
						: yaw;
				bot.setLook(aimed, 0f);
				bot.setHeading(aimed);
				if (!onGround) {
					airborne = true;
					if (off == null) {
						off = here.clone();
						offTick = ticks;
					}
				}
			}
		}

		/**
		 * The hang run, one bot per tick, on the main thread: while the body stands on
		 * the pedestal it climbs the way the walker's traces show it climb — forward
		 * pressed into the wall, the jump key not held, for a ladder and a vine alike.
		 * A vine starts at the flush rest its good climbs end at, and a round that
		 * wedges in the wall behind the plate is seated back. The leap is pressed the
		 * tick the feet reach the top rung's level and the body hangs there, off the
		 * ground (or has climbed past it): forward held, the sprint key as the pace
		 * asks, the yaw aimed straight at the landing, and the jump key — fresh that
		 * tick — held exactly while the body is inside the column's cell and cut the
		 * tick its feet leave it: {@code PathWalker}'s rung press. Then nothing changes
		 * until the feet find a settled footing at or below the landing's top: a leap
		 * that grazes the shelf's edge and springs off it is still flying.
		 */
		private void driveHang(Location here, boolean onGround) {
			var dz = here.getBlockZ() - structure.cz;
			if (off == null) {
				bot.setLook(WALL_YAW, 0f);
				bot.setHeading(WALL_YAW);
				bot.setSneak(false);
				// PathWalkerIT's rung-jump traces show both materials climbing with forward
				// into the wall and no jump key: a vine rests against the wall proud of the
				// column's centre, and the leap is measured from where it actually hangs.
				// The one liberty is repair: on a rare round the sim slides the flush box
				// past the plate into the solid cell behind, where it wedges grounded and
				// no key frees it, so that round's bot is seated back on the flush rest
				// to climb again. Nothing about the press or the flight changes.
				bot.setForward(true);
				bot.setSprint(false);
				bot.setJump(false);
				if (aCase.vine() && dz < 0) {
					bot.player()
							.teleport(new Location(structure.world, structure.cx + 0.5, FEET_Y, structure.cz + 0.3));
				}
				if (here.getY() >= HANG_EXIT - FEET_EPS && !onGround || here.getY() >= HANG_EXIT + 0.2) {
					// The hang: feet at the top rung, the body off the ground in its cell.
					off = here.clone();
					offTick = ticks;
					pressed = along(here);
					hangPress = ticks;
					hangY = here.getY();
					airborne = true;
					bot.setJump(true);
					bot.setSprint(aCase.sprint());
					bot.setLook(yaw, 0f);
					bot.setHeading(yaw);
				}
				return;
			}
			bot.setForward(true);
			bot.setSprint(aCase.sprint());
			bot.setJump(dz == 0);
			bot.setLook(yaw, 0f);
			bot.setHeading(yaw);
			if (dz >= 1 && onGround && hangSettled(here) && touchTick < 0) {
				// The first settled footing past the column's face: the leap's end,
				// wherever it landed (the shelf for a made gap, the pit floor for a
				// missed one). A tick of ground with the feet still above the landing's
				// level is the leap grazing the shelf's edge, not a landing.
				touchTick = ticks;
				touchCarryZ = here.getZ();
				ended = here.clone();
			}
		}

		/**
		 * @return whether this grounded tick ends a hang leap: the feet stand on or
		 *         below the landing's top face. The leap can graze the shelf's edge —
		 *         grounded a tick with its feet still above it, as PathWalkerIT's own
		 *         trace shows, with the body leaning on the corner — and that is not
		 *         the end of the flight: it walks, or falls, from there.
		 */
		private boolean hangSettled(Location here) {
			return here.getY() <= landingFeet(aCase);
		}

		/** The run's distance along the leap line, from the spawn. */
		private double along(Location here) {
			return (here.getX() - from.getX()) * ux + (here.getZ() - from.getZ()) * uz;
		}

		/**
		 * Ends the measurement with the flight that just finished, if it left the
		 * take-off cell.
		 */
		private void landed(Location here) {
			if (!past(here)) {
				return;
			}
			var dx = here.getX() - off.getX();
			var dz = here.getZ() - off.getZ();
			// The rise is the arc above where the body left the ground: for a climb
			// jump, above its exit from the rungs, wherever along the column that was.
			flight = new Flight(off.clone(), here.clone(), Math.max(highest - off.getY(), 0),
					Math.sqrt(dx * dx + dz * dz), ticks - offTick);
		}

		private boolean past(Location here) {
			return past(here.getBlockX() - structure.cx, here.getBlockZ() - structure.cz);
		}

		/**
		 * @return whether the body is past the take-off cell, so a flight there is the
		 *         jump
		 */
		private boolean past(int dx, int dz) {
			return switch (aCase.shape()) {
				case STRAIGHT, CLIMB, HANG -> dz >= 1;
				case DIAGONAL, NEO, WINDOW -> dx >= 1 || dz >= 1;
				case SHALLOW -> dx >= 1;
				case RUN -> false;
			};
		}

		boolean settled() {
			return ended != null;
		}
	}

	/**
	 * @return the yaw that aims the body at the landing's centre from where it
	 *         stands
	 */
	private static float yawTo(Location here, Location to) {
		return (float) Math.toDegrees(Math.atan2(-(to.getX() - here.getX()), to.getZ() - here.getZ()));
	}

	private static String where(Location at) {
		return "%s,%s,%s".formatted(at.getBlockX(), at.getBlockY(), at.getBlockZ());
	}

	/**
	 * @return whether one of the two cells under the body's feet is of this
	 *         material
	 */
	private static boolean above(Structure structure, Location here, Material material) {
		var feet = (int) Math.floor(here.getY());
		return structure.world.getBlockAt(here.getBlockX(), feet - 1, here.getBlockZ()).getType() == material
				|| structure.world.getBlockAt(here.getBlockX(), feet - 2, here.getBlockZ()).getType() == material;
	}

	/**
	 * @return "landed" on the case's landing platform, "fell" past its edge,
	 *         "short" when the bot never left the take-off platform, "none" when it
	 *         never jumped
	 */
	private static String outcome(Structure structure, Case aCase, Drive drive) {
		var here = drive.ended != null ? drive.ended : drive.bot.player().getLocation();
		var dx = here.getBlockX() - structure.cx;
		var dz = here.getBlockZ() - structure.cz;
		var feet = (int) Math.floor(here.getY());
		var under = structure.world.getBlockAt(here.getBlockX(), feet - 1, here.getBlockZ()).getType();
		if (drive.flight == null && drive.off == null) {
			return "none";
		}
		if (under == PIT) {
			return "fell";
		}
		if (under == DECK && feet == landingFeet(aCase) && onLanding(aCase, dx, dz)) {
			return "landed";
		}
		return drive.past(dx, dz) ? "fell" : "short";
	}

	/** @return whether the bot ended past the landing's near faces */
	private static boolean onLanding(Case aCase, int dx, int dz) {
		return switch (aCase.shape()) {
			case STRAIGHT, CLIMB, HANG -> dz >= aCase.dz();
			case DIAGONAL, NEO, WINDOW -> dx >= aCase.dx() && dz >= aCase.dz();
			case SHALLOW -> dx >= aCase.dx();
			case RUN -> true;
		};
	}

	/** @return the feet level of the landing cell */
	private static int landingFeet(Case aCase) {
		var base = switch (aCase.shape()) {
			case CLIMB -> CLIMB_EXIT;
			case HANG -> HANG_EXIT;
			default -> FEET_Y;
		};
		return base + aCase.rise();
	}

	/** @return the feet level the jump starts from */
	private static double takeOffFeet(Case aCase) {
		return switch (aCase.shape()) {
			case CLIMB -> CLIMB_EXIT;
			case HANG -> HANG_EXIT;
			default -> FEET_Y + (aCase.slab() ? 0.5 : 0);
		};
	}

	/**
	 * @return where the bot starts: at the far end of the runway facing the
	 *         landing, or on the ladder column's foot
	 */
	private static Location start(Structure structure, Case aCase) {
		var from = switch (aCase.shape()) {
			case STRAIGHT, NEO, RUN -> new double[]{0, -(RUNWAY + 1)};
			case DIAGONAL -> new double[]{-(RUNWAY + 1), -(RUNWAY + 1)};
			case SHALLOW -> new double[]{-(RUNWAY + 2), -2};
			case CLIMB -> new double[]{0, 0};
			case HANG -> aCase.vine()
					// A vine's block carries no collision: from the column's centre the
					// walk to the wall's plate is a knife's edge the fake client's sim
					// crosses badly on some rounds, sliding the box into the solid cell
					// behind the plate, where it wedges grounded and no key frees it.
					// The bot starts at the flush rest the good climbs end at instead,
					// and the drive below seats it back if a round wedges anyway. A
					// ladder's plate does stop the body: it starts in the column's
					// centre, as the walker does.
					? new double[]{0, -0.2}
					: new double[]{0, 0};
			case WINDOW -> {
				// The run comes in on the window's line, nine cells back from its corner.
				var n = Math.hypot(aCase.dx(), aCase.dz());
				yield new double[]{-9 * aCase.dx() / n, -9 * aCase.dz() / n};
			}
		};
		// On the deck at the start; the window's whole quadrant is sheeted in slabs,
		// so its run begins on the slab top and steps nowhere.
		return new Location(structure.world, structure.cx + from[0] + 0.5,
				aCase.shape() == Shape.WINDOW ? takeOffFeet(aCase) : FEET_Y, structure.cz + from[1] + 0.5);
	}

	/** @return the centre of the landing cell the run aims at */
	private static Location landing(Structure structure, Case aCase) {
		return new Location(structure.world, structure.cx + aCase.dx() + 0.5, landingFeet(aCase),
				structure.cz + aCase.dz() + 0.5);
	}

	/**
	 * Builds one case's void, platforms, pillar and ceiling around the centre
	 * column.
	 */
	private static void build(Structure structure, Case aCase) {
		// The pit under everything: a miss is survivable and never a landing.
		box(structure, -10, PIT_Y, -10, 10, PIT_Y, 10, PIT);
		switch (aCase.shape()) {
			case STRAIGHT -> straight(structure, aCase);
			case DIAGONAL -> quadrant(structure, aCase);
			case SHALLOW -> faces(structure, aCase);
			case NEO -> neo(structure, aCase);
			case CLIMB -> climb(structure, aCase);
			case HANG -> hangRung(structure, aCase);
			case WINDOW -> window(structure, aCase);
			case RUN -> lane(structure);
		}
	}

	/**
	 * The Secretariat window: the take-off quadrant's deck carries a bottom slab,
	 * the raised landing quadrant stands half a block over its top across a void
	 * corner, and a ceiling closes over the run and the flight. Its first blocked
	 * face sits {@code headroom / 2} above the slab top: whole blocks at the whole
	 * levels, a row of hanging slabs at the half level between them.
	 */
	private static void window(Structure structure, Case aCase) {
		box(structure, -10, FLOOR_Y - 2, -10, 0, FLOOR_Y, 0, DECK);
		box(structure, -10, FLOOR_Y + 1, -10, 0, FLOOR_Y + 1, 0, Material.STONE_SLAB);
		box(structure, aCase.dx(), FLOOR_Y - 1, aCase.dz(), 10, FLOOR_Y + 1, 10, DECK);
		var bottom = takeOffFeet(aCase) + aCase.headroom() * 0.5;
		var cell = (int) Math.floor(bottom);
		if (cell == bottom) {
			box(structure, -6, cell, -6, aCase.dx() + 2, cell, aCase.dz() + 2, WALL);
			return;
		}
		for (int dx = -6; dx <= aCase.dx() + 2; dx++) {
			for (int dz = -6; dz <= aCase.dz() + 2; dz++) {
				var slab = block(structure, dx, cell, dz, Material.STONE_SLAB);
				var data = (Slab) slab.getBlockData();
				data.setType(Slab.Type.TOP);
				slab.setBlockData(data, false);
			}
		}
	}

	/**
	 * A 5-wide lane along +z: the take-off platform to dz 0, nothing over the gap,
	 * the landing platform from dz {@code aCase.dz()}.
	 */
	private static void straight(Structure structure, Case aCase) {
		var level = FLOOR_Y + aCase.rise();
		box(structure, -2, FLOOR_Y - 2, -10, 2, FLOOR_Y, 0, DECK);
		box(structure, -2, level - 2, aCase.dz(), 2, level, 10, DECK);
		if (aCase.slab()) {
			box(structure, -2, FLOOR_Y + 1, -2, 2, FLOOR_Y + 1, 0, Material.STONE_SLAB);
		}
		if (aCase.water()) {
			box(structure, -2, FLOOR_Y, 1, 2, FLOOR_Y, aCase.dz() - 1, Material.WATER);
		}
		if (aCase.headroom() != null) {
			// The first blocked level above the take-off feet, over the flight and the
			// landing's near cells.
			var top = (int) Math.floor(takeOffFeet(aCase)) + aCase.headroom();
			box(structure, -2, top, -2, 2, top, aCase.dz() + 1, WALL);
		}
	}

	/** Two quadrant platforms meeting at the take-off corner: the 45-degree gap. */
	private static void quadrant(Structure structure, Case aCase) {
		box(structure, -10, FLOOR_Y - 2, -10, 0, FLOOR_Y, 0, DECK);
		box(structure, aCase.dx(), FLOOR_Y - 2, aCase.dz(), 10, FLOOR_Y, 10, DECK);
	}

	/** Two platforms facing each other across a void: the gap taken at an angle. */
	private static void faces(Structure structure, Case aCase) {
		box(structure, -10, FLOOR_Y - 2, -10, 0, FLOOR_Y, 10, DECK);
		box(structure, aCase.dx(), FLOOR_Y - 2, -10, 10, FLOOR_Y, 10, DECK);
	}

	/**
	 * The take-off strip along +z, the landing quadrant beyond the corner, and the
	 * pillar beside the take-off's own row — the {@code j == 0} column of the
	 * search's scan, whose edge the air turn swings round. Its top is the one block
	 * over nothing a jump's apex cannot clear. The blocked case stands a second
	 * pillar in the run's own file, the pair of walls the search refuses.
	 */
	private static void neo(Structure structure, Case aCase) {
		box(structure, -2, FLOOR_Y - 2, -10, 2, FLOOR_Y, 0, DECK);
		box(structure, aCase.dx(), FLOOR_Y - 2, aCase.dz(), 10, FLOOR_Y, 10, DECK);
		box(structure, aCase.dx(), FEET_Y, 0, aCase.dx(), FEET_Y, 0, WALL);
		if (aCase.blocked()) {
			box(structure, 0, FEET_Y, 1, 0, FEET_Y, 1, WALL);
		}
	}

	/**
	 * A ladder on a wall, the bot in its column, the landing platform across the
	 * void from the column at the exit level.
	 */
	private static void climb(Structure structure, Case aCase) {
		// The wall behind the rungs and the column's sides: the body leaves forward.
		box(structure, -2, FLOOR_Y - 2, -2, 2, CLIMB_EXIT + 3, -1, DECK);
		box(structure, -2, FLOOR_Y, 0, -2, CLIMB_EXIT + 3, 10, DECK);
		box(structure, 2, FLOOR_Y, 0, 2, CLIMB_EXIT + 3, 10, DECK);
		// The column's floor: the foot the climb starts from, and the rungs up to it.
		box(structure, 0, FLOOR_Y, 0, 0, FLOOR_Y, 0, DECK);
		for (int y = FEET_Y; y <= CLIMB_EXIT + 1; y++) {
			block(structure, 0, y, 0, RUNG);
		}
		var level = landingFeet(aCase) - 1;
		box(structure, -1, level, aCase.dz(), 1, level, 10, DECK);
	}

	/** A flat 5-wide lane along +z, no void: the ground-speed run. */
	private static void lane(Structure structure) {
		box(structure, -2, FLOOR_Y - 2, -12, 2, FLOOR_Y, 12, DECK);
	}

	/**
	 * The hang jump's column, as {@code PathWalkerIT.climbJumpOff} stands it: a
	 * three-rung ladder (or a vine fastened to the wall) on a single pedestal
	 * against a wall stub, the body's leap line boxed in by walls at the sides, and
	 * the landing shelf over the void from cell {@code dz} — its top at the top
	 * rung's level for a level landing, one or two below for the lower ones.
	 * Nothing but the leap reaches the shelf: the column's foot stands alone over
	 * the pit, so the bot climbs to the hang and leaves from it.
	 */
	private static void hangRung(Structure structure, Case aCase) {
		// The wall behind the rungs and the column's sides: the body leaves forward.
		box(structure, -2, FLOOR_Y - 2, -2, 2, HANG_EXIT + 3, -1, DECK);
		box(structure, -2, FLOOR_Y, 0, -2, HANG_EXIT + 3, 10, DECK);
		box(structure, 2, FLOOR_Y, 0, 2, HANG_EXIT + 3, 10, DECK);
		// The column's foot, and the rungs up to the hang.
		box(structure, 0, FLOOR_Y, 0, 0, FLOOR_Y, 0, DECK);
		var rung = aCase.vine()
				? Material.VINE.createBlockData(data -> ((MultipleFacing) data).setFace(BlockFace.NORTH, true))
				: rungFacing(BlockFace.SOUTH);
		for (int y = FEET_Y; y <= HANG_EXIT; y++) {
			placeData(structure, 0, y, 0, rung);
		}
		var level = landingFeet(aCase) - 1;
		box(structure, -1, level, aCase.dz(), 1, level, 10, DECK);
	}

	/**
	 * @return a ladder facing away from the wall behind it, as the walk's climb
	 *         needs it: that wall is the rungs' support, and its face is where the
	 *         climber's box meets the plate
	 */
	private static BlockData rungFacing(BlockFace facing) {
		var data = (Ladder) Material.LADDER.createBlockData();
		data.setFacing(facing);
		return data;
	}

	/**
	 * Fills a box of one material, bounds inclusive, relative to the centre column.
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

	/**
	 * Places one block, relative to the centre column, tracked for the clean-up.
	 */
	private static Block block(Structure structure, int dx, int y, int dz, Material material) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setType(material, false);
		structure.placed.add(block);
		return block;
	}

	/** Places one block state, relative to the centre column, tracked likewise. */
	private static Block placeData(Structure structure, int dx, int y, int dz, BlockData data) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setBlockData(data, false);
		structure.placed.add(block);
		return block;
	}

	private static String fmt(double value) {
		return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, "%.2f", value);
	}

	/** @return the results by case name, in the order the cases ran */
	private static Map<String, List<Result>> group(List<Result> results) {
		var rows = new LinkedHashMap<String, List<Result>>();
		for (var r : results) {
			rows.computeIfAbsent(r.run().name(), k -> new ArrayList<>()).add(r);
		}
		return rows;
	}

	private static double medianD(List<Double> values) {
		var sorted = new ArrayList<>(values);
		Collections.sort(sorted);
		int n = sorted.size();
		return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
	}

	private static int medianI(List<Integer> values) {
		return (int) medianD(values.stream().map(Double::valueOf).toList());
	}

	/**
	 * @return the values of one flight field over the rounds that flew, as doubles
	 */
	private static List<Double> flights(List<Result> runs, ToDoubleFunction<Flight> pick) {
		return runs.stream().filter(r -> r.flight() != null).map(r -> pick.applyAsDouble(r.flight())).toList();
	}

	private static String triple(List<Double> values) {
		if (values.isEmpty()) {
			return "-";
		}
		return "%s / %s / %s".formatted(fmt(Collections.min(values)), fmt(medianD(values)),
				fmt(Collections.max(values)));
	}

	private static String tripleI(List<Integer> values) {
		if (values.isEmpty()) {
			return "-";
		}
		return "%d / %d / %d".formatted(Collections.min(values), medianI(values), Collections.max(values));
	}

	/**
	 * Writes the measured tables where the reach model and P2's costs read them.
	 */
	private static void report(List<Result> results) throws IOException {
		var rows = group(results);
		var table = new StringBuilder("""
				# Parkour jump reach and timings (measured by ParkourReachIT)

				One bot per case and round, driven with raw inputs, on a structure built at
				`FLOOR_Y`. The take-off cell is the centre column, the landing cell is
				`(dx, dz)` cells from it, so a straight 1-block gap is `dz = 2`. `landed`
				= the bot ended on the landing platform, `fell` = past its edge into the
				pit, `short` = it never left the take-off platform, `none` = it never
				left the ground, `ran` = a ground-speed lane. `dist` and `rise` are the
				jump itself: the planar distance and the height of the apex, both from
				the point the body left the ground to the point it touched it again;
				`air` counts the ticks between the two. `head` marks where the head
				first touched the structure's ceiling, when it has one: the tick of the
				run, and the blocks along the line past the press — noted on rows that
				fell too, where no flight was recorded. Each case ran 3 rounds; the
				timings are min / median / max over the rounds that flew, in ticks, never
				wall clock. For a single jump the walker drives `SPRINT` and `FASTEST`
				with the same keys, so those rows are both paces.

				## Reach

				| structure | outcomes | dist | rise | take-off | landing | air ticks | head | run ticks |
				|---|---|---|---|---|---|---|---|---|
				""");
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			var first = runs.getFirst();
			var flight = runs.stream().filter(r -> r.flight() != null).map(Result::flight).findFirst().orElse(null);
			var air = flights(runs, Flight::airTicks);
			table.append("| ").append(first.run()).append(" | ")
					.append(runs.stream().map(Result::outcome).collect(Collectors.joining("/"))).append(" | ")
					.append(triple(flights(runs, Flight::distance))).append(" | ")
					.append(triple(flights(runs, Flight::rise))).append(" | ")
					.append(flight == null ? "-" : where(flight.off())).append(" | ")
					.append(flight == null ? "-" : where(flight.on())).append(" | ")
					.append(tripleI(air.stream().map(Double::intValue).toList())).append(" | ")
					.append(first.headTick() < 0 ? "-" : first.headTick() + "t / " + fmt(first.headBlocks()))
					.append(" | ").append(triple(runs.stream().mapToDouble(Result::ticks).boxed().toList()))
					.append(" |\n");
		}
		table.append("""

				## Timings: ticks from take-off to landing, per move

				`blocks/tick` is the median flight's blocks over its median ticks.

				| move | pace | ticks (min/med/max) | horizontal blocks (min/med/max) | blocks/tick | landed |
				|---|---|---|---|---|---|
				""");
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			if (runs.getFirst().run().shape() == Shape.RUN) {
				continue;
			}
			var air = flights(runs, Flight::airTicks);
			var dist = flights(runs, Flight::distance);
			var perTick = air.isEmpty() || dist.isEmpty() || medianD(air) == 0
					? Double.NaN
					: medianD(dist) / medianD(air);
			table.append("| ").append(runs.getFirst().run().name()).append(" | ").append(runs.getFirst().run().pace())
					.append(" | ").append(tripleI(air.stream().map(Double::intValue).toList())).append(" | ")
					.append(triple(dist)).append(" | ").append(fmt(perTick)).append(" | ")
					.append(runs.stream().map(Result::outcome).distinct().collect(Collectors.joining("+")))
					.append(" |\n");
		}
		table.append("""

				## Ground speeds: flat straight lane, 18 blocks, 3 rounds

				`steady` is the mean blocks/tick over the 10 ticks before the release;
				`ramp` the ticks from the first moving tick until the 5-tick mean last
				reached 95 % of it. `WALK` holds forward, `SPRINT` holds forward and
				sprint, `FASTEST` holds forward, sprint and jump, so it chains
				sprint-jumps as the walker does on a flat stretch with headroom.

				| move | pace | steady blocks/tick (min/med/max) | ramp ticks (min/med/max) | blocks run | ticks |
				|---|---|---|---|---|---|
				""");
		for (var entry : rows.entrySet()) {
			var runs = entry.getValue();
			if (runs.getFirst().run().shape() != Shape.RUN) {
				continue;
			}
			var steady = runs.stream().filter(r -> r.speed() != null).map(r -> r.speed().steady()).toList();
			var ramp = runs.stream().filter(r -> r.speed() != null).map(r -> r.speed().rampTicks()).toList();
			var blocks = runs.stream().filter(r -> r.speed() != null).map(r -> r.speed().blocks()).toList();
			var ticks = runs.stream().filter(r -> r.speed() != null).map(r -> r.speed().runTicks()).toList();
			table.append("| ").append(runs.getFirst().run().name()).append(" | ").append(runs.getFirst().run().pace())
					.append(" | ").append(triple(steady)).append(" | ").append(tripleI(ramp)).append(" | ")
					.append(triple(blocks)).append(" | ").append(tripleI(ticks)).append(" |\n");
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach.md"), table);
		var trace = new StringBuilder("case,round,tick,x,y,z,onGround,sprinting,dropFromHigh,health\n");
		for (var r : results) {
			for (var line : r.trace()) {
				trace.append(line).append('\n');
			}
		}
		Files.writeString(reports.resolve("parkour-reach.csv"), trace);
		System.out.println("REACH wrote " + reports.resolve("parkour-reach.md").toAbsolutePath());
	}
}
