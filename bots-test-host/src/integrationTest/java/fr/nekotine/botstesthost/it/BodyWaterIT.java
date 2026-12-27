package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.navigation.physics.SwimReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.Test;

/**
 * Story 7.17 package W1: the {@code Body}'s new water and air reads report the
 * live bot's own state. A bot standing dry reads dry and full air, and the port
 * really overrides {@code getMaximumAir()} (the player's maximum is changed
 * under it and the body follows). A bot teleported to the floor of a 3-deep
 * pool sealed by a stone ceiling right over the water (the state
 * {@code SwimReachIT}'s {@code BREATH} row proved the air meter runs under)
 * reads {@code isInWater} and {@code isUnderWater} true with its air falling by
 * {@link SwimReach#AIR_LOSS_PER_TICK} a tick; back on open dry ground its air
 * climbs by {@link SwimReach#AIR_GAIN_PER_TICK} a tick. A last stop in a 1-deep
 * cell (the state {@code SwimReachIT}'s {@code WADE} row walks) reads feet-wet
 * and head-dry, so the two flags are proven distinct — the state W3's breath
 * guard lives on.
 *
 * <p>
 * Every read goes through {@code bot.body()} — the {@code BotControlPort} the
 * walker will use from package W3 on — sampled once per bot tick inside
 * {@code BotTickEvent}, the body's own thread. Pool geometry matches
 * {@code SwimReachIT}: floor at {@code FLOOR_Y}, water layers
 * {@code FLOOR_Y + 1..FLOOR_Y + 3}, surface at world y {@code FLOOR_Y + 4.0},
 * standing feet at {@code FLOOR_Y + 1.0}. All waits and windows are counted in
 * ticks.
 * </p>
 */
class BodyWaterIT {

	private static final String NAME = "Bot_Water";

	/** The pool's bottom water layer: a standing bot's feet level. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/** The pool's top water layer; its top face is the surface line. */
	private static final int WATER_TOP = FLOOR_Y + 3;

	/** The stone crowning the pool: it holds the head under the surface. */
	private static final int CEILING_Y = FLOOR_Y + 4;

	/** The column of the 1-deep wade cell: feet wet, head dry. */
	private static final int WADE_DZ = -3;

	/** Dry samples (one per bot tick) demanded before the dip. */
	private static final int DRY_SAMPLES = 10;

	/** Consecutive 1-a-tick air-loss deltas demanded under the ceiling. */
	private static final int LOSS_SAMPLES = 80;

	/** Consecutive 4-a-tick air-gain deltas demanded back on dry ground. */
	private static final int GAIN_SAMPLES = 15;

	/** Consecutive feet-wet, head-dry samples demanded in the wade cell. */
	private static final int WADE_SAMPLES = 4;

	/** A maximum air to prove under: nothing the defaults report. */
	private static final int PROBE_MAX_AIR = 120;

	/** Ticks the flags may take to follow a teleport before the window ends. */
	private static final int FLIP_BUDGET = 20;

	/** One bot tick of the body's water and air reads. */
	private record Snapshot(boolean inWater, boolean underWater, int air, int maxAir) {
	}

	/** Records one snapshot of the bot's body per bot tick. */
	private static final class Snaps implements Listener {
		final Bot bot;
		final List<Snapshot> samples = Collections.synchronizedList(new ArrayList<>());

		Snaps(Bot bot) {
			this.bot = bot;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() == bot) {
				var body = bot.body();
				samples.add(new Snapshot(body.isInWater(), body.isUnderWater(), body.getRemainingAir(),
						body.getMaximumAir()));
			}
		}
	}

	@Test
	void bodyReportsWaterAndAir() throws Exception {
		var roster = roster();
		var structure = structure();
		try {
			PaperServer.onMain(() -> {
				build(structure);
				return null;
			});
			var bot = PaperServer.onMain(() -> roster.spawn(NAME, feet(structure, -5, FEET_Y)));
			var snaps = new Snaps(bot);
			try {
				register(snaps);

				// Standing dry: wet nowhere, breath full and staying full.
				PaperServer.awaitUntil(() -> snaps.samples.size() >= DRY_SAMPLES, 600);
				var dry = List.copyOf(snaps.samples).subList(0, DRY_SAMPLES);
				for (var x : dry) {
					assertTrue(!x.inWater() && !x.underWater(), "a bot on dry ground read wet");
					assertEquals(SwimReach.AIR_MAX, x.air(), "a dry bot's air is not full");
					assertEquals(SwimReach.AIR_MAX, x.maxAir(), "the body's maximum air is not AIR_MAX");
				}

				// Into the sealed pool: the flags follow the teleport within a few
				// ticks and the meter drains 1 a tick from the first wet one.
				var base = snaps.samples.size();
				PaperServer.onMain(() -> {
					assertTrue(bot.player().teleport(feet(structure, 2, FEET_Y)),
							"the teleport into the pool was refused");
					return null;
				});
				PaperServer.awaitUntil(() -> snaps.samples.size() >= base + FLIP_BUDGET + LOSS_SAMPLES, 1_200);
				var list = List.copyOf(snaps.samples);
				var wet = -1;
				for (int i = base; i < list.size(); i++) {
					if (list.get(i).inWater() && list.get(i).underWater()) {
						wet = i;
						break;
					}
				}
				assertTrue(wet >= 0, "the body never read wet and under inside the pool");
				assertTrue(wet - base < FLIP_BUDGET,
						"the body took " + (wet - base) + " ticks to read wet after the teleport");
				for (int i = wet + 1; i <= wet + LOSS_SAMPLES; i++) {
					var x = list.get(i);
					assertTrue(x.inWater() && x.underWater(),
							"tick " + i + ": the ceiling did not hold the body under");
					assertEquals(SwimReach.AIR_LOSS_PER_TICK, list.get(i - 1).air() - x.air(),
							"tick " + i + ": the air did not fall by " + SwimReach.AIR_LOSS_PER_TICK);
				}
				var low = list.get(wet + LOSS_SAMPLES).air();

				// Out onto open dry ground. The exit is bounded from the history at
				// its own issue, like the entry: the loss window's end in the
				// history predates the teleport by the wait above's poll budget, so
				// only this anchor measures the body's own flip delay, and the
				// await leaves room for a full FLIP_BUDGET flip and the gain window
				// after it — a slow flip fails with a message, never an index.
				var exitBase = snaps.samples.size();
				PaperServer.onMain(() -> {
					assertTrue(bot.player().teleport(feet(structure, 8, FEET_Y)), "the teleport out was refused");
					return null;
				});
				PaperServer.awaitUntil(() -> snaps.samples.size() >= exitBase + 2 * FLIP_BUDGET + GAIN_SAMPLES, 1_200);
				list = List.copyOf(snaps.samples);
				var dryAgain = -1;
				for (int i = exitBase; i < list.size(); i++) {
					if (!list.get(i).inWater() && !list.get(i).underWater()) {
						dryAgain = i;
						break;
					}
				}
				assertTrue(dryAgain >= 0, "the body never read dry again after the exit");
				assertTrue(dryAgain - exitBase < FLIP_BUDGET,
						"the body took " + (dryAgain - exitBase) + " ticks to read dry after the exit teleport");
				var up = -1;
				for (int i = dryAgain + 1; i < list.size(); i++) {
					if (list.get(i).air() - list.get(i - 1).air() == SwimReach.AIR_GAIN_PER_TICK) {
						up = i;
						break;
					}
				}
				assertTrue(up >= 0, "the air never climbed back on dry ground");
				assertTrue(up - dryAgain < FLIP_BUDGET,
						"the air took " + (up - dryAgain) + " ticks to climb after the flags cleared");
				assertTrue(list.get(up).air() < SwimReach.AIR_MAX, "the gain window opened on a meter already at full");
				for (int i = up; i < up + GAIN_SAMPLES; i++) {
					var x = list.get(i + 1);
					assertTrue(!x.inWater() && !x.underWater(), "tick " + i + ": the body read wet on open dry ground");
					assertEquals(SwimReach.AIR_GAIN_PER_TICK, x.air() - list.get(i).air(),
							"tick " + i + ": the air did not climb by " + SwimReach.AIR_GAIN_PER_TICK);
				}

				// Prove getMaximumAir is overridden, not defaulted: the dry windows
				// alone cannot, since AIR_MAX is both the Body default and a vanilla
				// player's maximum. The probe clips the meter too (vanilla caps
				// remaining at maximum); the bot is on dry ground, so it refills.
				PaperServer.onMain(() -> {
					bot.player().setMaximumAir(PROBE_MAX_AIR);
					assertEquals(PROBE_MAX_AIR, bot.body().getMaximumAir(),
							"the body still read the old maximum air: BotControlPort does not override getMaximumAir");
					bot.player().setMaximumAir(SwimReach.AIR_MAX);
					return null;
				});

				// Feet wet, head dry (the WADE state): an implementation that
				// aliases isUnderWater to isInWater fails here.
				var wadeBase = snaps.samples.size();
				PaperServer.onMain(() -> {
					assertTrue(bot.player().teleport(feet(structure, WADE_DZ, FEET_Y)),
							"the teleport into the wade cell was refused");
					return null;
				});
				PaperServer.awaitUntil(() -> snaps.samples.size() >= wadeBase + FLIP_BUDGET + WADE_SAMPLES, 1_200);
				list = List.copyOf(snaps.samples);
				var wade = -1;
				for (int i = wadeBase; i < list.size(); i++) {
					if (list.get(i).inWater() && !list.get(i).underWater()) {
						wade = i;
						break;
					}
				}
				assertTrue(wade >= 0, "the body never read feet-wet and head-dry in the 1-deep cell");
				assertTrue(wade - wadeBase < FLIP_BUDGET,
						"the wade state took " + (wade - wadeBase) + " ticks to read after the teleport");
				for (int i = wade + 1; i < wade + WADE_SAMPLES; i++) {
					var x = list.get(i);
					assertTrue(x.inWater() && !x.underWater(),
							"tick " + i + ": the 1-deep cell did not hold the state");
				}

				System.out.println("BODYWATER dry " + DRY_SAMPLES + " ticks at air " + SwimReach.AIR_MAX
						+ ", maximum air probe " + PROBE_MAX_AIR + " seen, lost " + (SwimReach.AIR_MAX - low)
						+ " air over the " + LOSS_SAMPLES + " drain deltas to air " + low + ", dry again after "
						+ (dryAgain - exitBase) + " ticks, first climb " + (up - dryAgain) + " ticks later, "
						+ GAIN_SAMPLES + " gain deltas to air " + list.get(up + GAIN_SAMPLES).air() + ", wade read "
						+ (wade - wadeBase) + " ticks after the teleport");
			} finally {
				cleanUp(roster, snaps);
			}
		} finally {
			clear(structure);
		}
	}

	/** The platform, the sealed pool, and the 1-deep wade cell. */
	private static void build(Structure structure) {
		box(structure, -4, FLOOR_Y, -8, 4, FLOOR_Y, 10, Material.STONE);
		box(structure, -1, FEET_Y, 0, 1, WATER_TOP, 5, Material.WATER);
		box(structure, -1, CEILING_Y, 0, 1, CEILING_Y, 5, Material.STONE);
		box(structure, -1, FEET_Y, WADE_DZ, 1, FEET_Y, WADE_DZ, Material.WATER);
	}

	/** Fills a box of one material, bounds inclusive, relative to the centre. */
	private static void box(Structure structure, int dx1, int y1, int dz1, int dx2, int y2, int dz2,
			Material material) {
		for (int dx = Math.min(dx1, dx2); dx <= Math.max(dx1, dx2); dx++) {
			for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
				for (int dz = Math.min(dz1, dz2); dz <= Math.max(dz1, dz2); dz++) {
					var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
					block.setType(material, false);
					structure.placed.add(block);
				}
			}
		}
	}

	/** A location with its feet at {@code y} in the centre of column dz. */
	private static Location feet(Structure structure, int dz, double y) {
		return new Location(structure.world, structure.cx + 0.5, y, structure.cz + dz + 0.5, 0, 0);
	}
}
