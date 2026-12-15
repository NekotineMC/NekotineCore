package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;

import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.BotTickEvent;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.Test;

/**
 * Story 7.16: measures how far and how high a real bot's jump goes, so the
 * parkour search's reach constants come from a server rather than from guesses,
 * as Story 7.12 did for gap jumps.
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
 * Nothing here asserts a jump model. Every run's outcome — where it left the
 * ground, where it touched it again, the distance and the rise between the two
 * — goes to {@code build/reports/parkour-reach.md} and a per-tick
 * {@code parkour-reach.csv}, which Package A reads to set the head-hitter's
 * apex cap and margin, the diagonal and neo reach, and the climb jump's reach.
 * Only the runs Story 7.4 and 7.12 already pin down are asserted, so a harness
 * that cannot drive a jump cannot pass.
 * </p>
 */
class ParkourReachIT {

	private static final String NAME = "Bot_Reach";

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
	 * Ticks a run is watched: a jump has landed, or the bot is in the pit, well
	 * inside.
	 */
	private static final int WATCH_TICKS = 160;

	/** Ticks the jump key is held. */
	private static final int JUMP_TICKS = 5;

	/** Ticks of flight before a neo turns its heading for the landing. */
	private static final int TURN_TICKS = 3;

	/** Ticks on the ground, past the take-off, before the run counts as landed. */
	private static final int GROUNDED_TICKS = 3;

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

	/** What a run is measured against. */
	private record Case(String name, Shape shape, int dx, int dz, int rise, Integer headroom, boolean water,
			boolean slab, boolean blocked, boolean sprint) {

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
			return text + (sprint ? " @ FASTEST" : " @ WALK");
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
		 * A pillar on the side the run turns away from: the air turn onto the landing.
		 */
		NEO,
		/** Out of a ladder column: the landing {@code dz} cells from the column. */
		CLIMB
	}

	/** One flight of a run: the feet leaving the ground and meeting it again. */
	private record Flight(Location off, Location on, double rise, double distance) {
	}

	/** What one run left behind. */
	private record Result(Case run, String outcome, Flight flight, int ticks, List<String> trace) {
	}

	@Test
	void measureParkourReach() throws Exception {
		var roster = roster();
		var structure = structure();
		var results = new ArrayList<Result>();
		try {
			for (var aCase : cases()) {
				results.add(run(roster, structure, aCase));
			}
		} finally {
			cleanUp(roster);
			clear(structure);
			report(results);
		}
		var outcomes = new LinkedHashMap<String, String>();
		for (var r : results) {
			outcomes.put(r.run().name(), r.outcome());
		}
		// The controls Story 7.4 and 7.12 already pin down: the driving reaches what a
		// real bot reaches, and no further.
		assertEquals("landed", outcomes.get("gap-1"), outcomes.toString());
		assertEquals("landed", outcomes.get("gap-3"), outcomes.toString());
		assertEquals("fell", outcomes.get("gap-5"), outcomes.toString());
		assertEquals("landed", outcomes.get("rise-1-1"), outcomes.toString());
		assertEquals("fell", outcomes.get("rise-2-3"), outcomes.toString());
		assertEquals("landed", outcomes.get("drop-3"), outcomes.toString());
	}

	/** @return every geometry whose reach the search needs, at both paces */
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
		// The same gaps over water, as the Jardin bank's pond is.
		for (int gap = 1; gap <= 2; gap++) {
			cases.add(new Case("water-1", Shape.STRAIGHT, 0, 2, 0, null, true, false, false, false));
			cases.add(new Case("water-2", Shape.STRAIGHT, 0, 3, 0, null, true, false, false, true));
		}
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
		cases.add(new Case("diag-rise-2-2", Shape.DIAGONAL, 2, 2, 1, null, false, false, false, true));
		cases.add(new Case("diag-2-1", Shape.SHALLOW, 2, 1, 0, null, false, false, false, true));
		cases.add(new Case("diag-3-1", Shape.SHALLOW, 3, 1, 0, null, false, false, false, true));
		cases.add(new Case("diag-3-2", Shape.SHALLOW, 3, 2, 0, null, false, false, false, true));
		// The neo: a 1-wide pillar between the take-off and the landing, then the same
		// with the far side blocked too.
		cases.add(new Case("neo-1-1", Shape.NEO, 1, 1, 0, null, false, false, false, true));
		cases.add(new Case("neo-1-2", Shape.NEO, 1, 2, 0, null, false, false, false, true));
		cases.add(new Case("neo-2-1", Shape.NEO, 2, 1, 0, null, false, false, false, true));
		cases.add(new Case("neo-blocked", Shape.NEO, 1, 1, 0, null, false, false, true, true));
		// The climb jump: out of a ladder column, at the exit level and one below it.
		for (int gap = 1; gap <= 3; gap++) {
			cases.add(new Case("climb-" + gap, Shape.CLIMB, 0, gap + 1, 0, null, false, false, false, false));
			cases.add(
					new Case("climb-" + gap + "-down", Shape.CLIMB, 0, gap + 1, -1, null, false, false, false, false));
			cases.add(new Case("climb-" + gap + "-fast", Shape.CLIMB, 0, gap + 1, 0, null, false, false, false, true));
		}
		return cases;
	}

	private static Result run(BotRoster roster, Structure structure, Case aCase) throws Exception {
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
			var drive = new Drive(bot, aCase, structure);
			watched = drive;
			register(drive);
			try {
				PaperServer.awaitUntil(drive::settled, WATCH_TICKS);
			} catch (AssertionError neverSettled) {
				// Wherever the bot got to is a result: only the controls are asserted.
			}
			var outcome = PaperServer.onMain(() -> outcome(structure, aCase, drive));
			var flight = drive.flight;
			System.out.println("REACH " + aCase + " -> " + outcome + ", "
					+ (flight == null
							? "no flight"
							: "off at " + where(flight.off()) + ", landed at " + where(flight.on()) + ", "
									+ fmt(flight.distance()) + " blocks over " + fmt(flight.rise()))
					+ ", " + drive.ticks + " ticks");
			return new Result(aCase, outcome, flight, drive.ticks, List.copyOf(drive.trace));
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
		/** Whether the body has been off the ground since the key went down. */
		boolean airborne;
		/** The jump the run measured: the first flight past the take-off cell. */
		Flight flight;
		int releaseAt = -1;
		volatile Location ended;

		Drive(Bot bot, Case aCase, Structure structure) {
			this.bot = bot;
			this.aCase = aCase;
			this.structure = structure;
			from = start(structure, aCase);
			to = landing(structure, aCase);
			var dx = to.getX() - from.getX();
			var dz = to.getZ() - from.getZ();
			length = Math.sqrt(dx * dx + dz * dz);
			ux = dx / length;
			uz = dz / length;
			yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
			// The take-off cell is the centre column; the key goes down at the walker's
			// seam past its centre.
			pressAt = (structure.cx + 0.5 - from.getX()) * ux + (structure.cz + 0.5 - from.getZ()) * uz + TAKE_OFF;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() != bot || ended != null) {
				return;
			}
			ticks++;
			var here = bot.player().getLocation();
			var onGround = bot.player().isOnGround();
			highest = Math.max(highest, here.getY());
			if (releaseAt < 0) {
				drive(here, onGround);
			}
			if (flight == null && airborne && off != null && onGround && !above(structure, here, PIT)) {
				// The body has touched down on a deck again: the jump is over, and so is
				// the run. Touching the pit first is a miss, not a landing.
				landed(here);
				releaseAt = ticks + SETTLE_TICKS;
				bot.setForward(false);
				bot.setJump(false);
				bot.setSprint(false);
			}
			if (ticks > WATCH_TICKS || (releaseAt > 0 && ticks >= releaseAt)) {
				ended = here;
			}
			trace.add("%s,%d,%.3f,%.3f,%.3f,%s,%s,%s,%s".formatted(aCase.name(), ticks, here.getX(), here.getY(),
					here.getZ(), onGround, bot.player().isSprinting(), fmt(highest - here.getY()),
					bot.player().getHealth()));
		}

		/** Every tick of the run, for the trajectory dump. */
		final List<String> trace = new ArrayList<>();

		/** Presses the keys of the run-up, the take-off and the air steering. */
		private void drive(Location here, boolean onGround) {
			var along = (here.getX() - from.getX()) * ux + (here.getZ() - from.getZ()) * uz;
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
					pressed = along;
					jumpAt = ticks + JUMP_TICKS;
					off = here.clone();
					bot.setJump(true);
				}
			} else {
				bot.setJump(ticks <= jumpAt);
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
					}
				}
			}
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
			// A climb jump is measured against its exit level, the rungs it leaves, not
			// the column's floor.
			var from = aCase.shape() == Shape.CLIMB ? takeOffFeet(aCase) : off.getY();
			flight = new Flight(off.clone(), here.clone(), Math.max(highest - from, 0), Math.sqrt(dx * dx + dz * dz));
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
				case STRAIGHT, CLIMB -> dz >= 1;
				case DIAGONAL, NEO -> dx >= 1 || dz >= 1;
				case SHALLOW -> dx >= 1;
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
		if (drive.flight == null && (Double.isNaN(drive.pressed) || drive.off == null)) {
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
			case STRAIGHT, CLIMB -> dz >= aCase.dz();
			case DIAGONAL, NEO -> dx >= aCase.dx() && dz >= aCase.dz();
			case SHALLOW -> dx >= aCase.dx();
		};
	}

	/** @return the feet level of the landing cell */
	private static int landingFeet(Case aCase) {
		return (aCase.shape() == Shape.CLIMB ? CLIMB_EXIT : FEET_Y) + aCase.rise();
	}

	/** @return the feet level the jump starts from */
	private static double takeOffFeet(Case aCase) {
		return aCase.shape() == Shape.CLIMB ? CLIMB_EXIT : FEET_Y + (aCase.slab() ? 0.5 : 0);
	}

	/**
	 * @return where the bot starts: at the far end of the runway facing the
	 *         landing, or in the ladder column's foot
	 */
	private static Location start(Structure structure, Case aCase) {
		var from = switch (aCase.shape()) {
			case STRAIGHT, NEO -> new double[]{0, -(RUNWAY + 1)};
			case DIAGONAL -> new double[]{-(RUNWAY + 1), -(RUNWAY + 1)};
			case SHALLOW -> new double[]{-(RUNWAY + 2), -2};
			case CLIMB -> new double[]{0, 0};
		};
		// On the deck at the start: the slab take-off is only the last cell of the
		// runway, so the body steps up onto it as it comes in.
		return new Location(structure.world, structure.cx + from[0] + 0.5, FEET_Y, structure.cz + from[1] + 0.5);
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
	 * The take-off strip along +z, the landing quadrant beyond the corner, a pillar
	 * standing between them on one side, and the pillar's mirror on the other side
	 * in the blocked case.
	 */
	private static void neo(Structure structure, Case aCase) {
		box(structure, -2, FLOOR_Y - 2, -10, 2, FLOOR_Y, 0, DECK);
		box(structure, aCase.dx(), FLOOR_Y - 2, aCase.dz(), 10, FLOOR_Y, 10, DECK);
		box(structure, aCase.dx(), FLOOR_Y, 0, aCase.dx(), FEET_Y + 1, aCase.dz() - 1, WALL);
		if (aCase.blocked()) {
			box(structure, 0, FLOOR_Y, 1, 0, FEET_Y + 1, aCase.dz(), WALL);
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

	private static String fmt(double value) {
		return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, "%.2f", value);
	}

	/** Writes the measured tables where Package A reads them. */
	private static void report(List<Result> results) throws IOException {
		var table = new StringBuilder("""
				# Parkour jump reach (measured by ParkourReachIT)

				One bot per case, driven with raw inputs, on a structure built at
				`FLOOR_Y`. The take-off cell is the centre column, the landing cell is
				`(dx, dz)` cells from it, so a straight 1-block gap is `dz = 2`. `landed`
				= the bot ended on the landing platform, `fell` = past its edge into the
				pit, `short` = it never left the take-off platform, `none` = it never
				left the ground. `dist` and `rise` are the jump itself: the planar
				distance and the height of the apex, both from the point the body left
				the ground to the point it touched it again.

				| structure | outcome | dist | rise | take-off | landing | ticks |
				|---|---|---|---|---|---|---|
				""");
		for (var r : results) {
			var flight = r.flight();
			table.append("| ").append(r.run()).append(" | ").append(r.outcome()).append(" | ")
					.append(flight == null ? "-" : fmt(flight.distance())).append(" | ")
					.append(flight == null ? "-" : fmt(flight.rise())).append(" | ")
					.append(flight == null ? "-" : where(flight.off())).append(" | ")
					.append(flight == null ? "-" : where(flight.on())).append(" | ").append(r.ticks()).append(" |\n");
		}
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("parkour-reach.md"), table);
		var trace = new StringBuilder("case,tick,x,y,z,onGround,sprinting,dropFromHigh,health\n");
		for (var r : results) {
			for (var line : r.trace()) {
				trace.append(line).append('\n');
			}
		}
		Files.writeString(reports.resolve("parkour-reach.csv"), trace);
		System.out.println("REACH wrote " + reports.resolve("parkour-reach.md").toAbsolutePath());
	}
}
