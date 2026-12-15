package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.botstesthost.it.BotMovementIT.MoveEvents;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Scaffolding;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.Test;

/**
 * Story 7.15: what the server does with a body that holds no key inside a
 * column of each block of {@code #minecraft:climbable}. A bot is left, mid-air,
 * in a 4-high column of one of them and its feet height read every tick: a
 * block it slides on carries it down at the climbing speed and sets it on the
 * floor unhurt, a block that stands it (scaffolding, which the tag counts as
 * climbable and the walker does not) holds the body where it was put. The same
 * body is then asked of the library: a path searched from its spawn cell
 * settles to the column's foot exactly when the server slid it there, and
 * leaves it in the cell it started in exactly when the server held it. {@code
 * fr.nekotine.core.navigation.astar.BlockModel}'s {@code climbable}, the
 * search's settle and the walker's descent all follow this one rule, so the
 * answer is pinned here, per block, on the server that runs them.
 */
class ClimbableSlideIT {

	private static final String NAME = "Bot_Slide";

	/** Feet level on the platform. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/**
	 * Ticks a bot is left in the column: near nine times what the 2 blocks of its
	 * slide take at {@link #SLIDE_PER_TICK} a tick.
	 */
	private static final int SLIDE_TICKS = 120;

	/**
	 * The most height a sliding body loses in one tick: the server caps a body in a
	 * climbable block at its climbing speed, 0.15 blocks per tick.
	 */
	private static final double SLIDE_PER_TICK = 0.15;

	/**
	 * The blocks of the tag a body with no input slides down, all but scaffolding.
	 */
	private static final List<Material> SLIDES = List.of(Material.LADDER, Material.VINE, Material.CAVE_VINES,
			Material.CAVE_VINES_PLANT, Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT, Material.TWISTING_VINES,
			Material.TWISTING_VINES_PLANT);

	/**
	 * One case: what the server did with the body, and the answer the library has
	 * to match.
	 */
	private record Slide(Material material, List<Double> heights, double lost, double fastest, boolean onFloor) {

		/**
		 * Whether the body came down at all: a cell and a half of the column or more.
		 */
		boolean slid() {
			return lost > 1.5;
		}

		@Override
		public String toString() {
			return material + ": " + (slid() ? "slid " : "held ") + Math.round(lost * 100) / 100d + " blocks in "
					+ heights.size() + " ticks, fastest " + Math.round(fastest * 1000) / 1000d + "/tick, "
					+ (onFloor ? "floor" : "mid-air");
		}
	}

	/**
	 * A bot's feet height every tick, read from its tick event while nothing drives
	 * it. Matched by name, so it is registered before the bot exists and misses no
	 * tick of its first slide. Main thread only.
	 */
	private static final class Recorder implements Listener {
		final String name;
		final List<Double> heights;

		Recorder(String name, List<Double> heights) {
			this.name = name;
			this.heights = heights;
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			var bot = event.getBot();
			if (bot.name().equals(name)) {
				heights.add(bot.body().getLocation().getY());
			}
		}
	}

	/**
	 * @return a location in the middle of the block {@code dx, y, dz} of the
	 *         structure.
	 */
	private static Location at(Structure structure, int dx, int y, int dz) {
		return new Location(structure.world, structure.cx + dx + 0.5, y, structure.cz + dz + 0.5, 0, 0);
	}

	private static void place(Structure structure, int dx, int y, int dz, BlockData data) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setBlockData(data, false);
		structure.placed.add(block);
	}

	/**
	 * The block data stacked 4 high: scaffolding of a grounded column ({@code
	 * bottom=false}, the shape the maps build and the only block whose reading
	 * depends on the property), a vine reaching the wall behind it, every other
	 * block its default state.
	 */
	private static BlockData columnData(Material material) {
		var data = material.createBlockData();
		if (data instanceof Scaffolding scaffolding) {
			scaffolding.setBottom(false);
		}
		if (data instanceof MultipleFacing facing) {
			facing.setFace(BlockFace.SOUTH, true);
		}
		return data;
	}

	/**
	 * The one case: the platform, a stone wall along dz 0, a stone ceiling over (0,
	 * {@code FEET_Y..+3}, -1) to hang vines from and the floor to root weeping
	 * vines on, that column of {@code material}, then a bot in its 3rd cell with no
	 * key held and nothing driving it for {@link #SLIDE_TICKS}. Asserts the body
	 * was never hurt and moved by no failed move, and, for the blocks the library
	 * reads as sliding, that it did come down to the floor no faster than
	 * {@link #SLIDE_PER_TICK} a tick; for scaffolding, that it did not move.
	 */
	private static Slide slideCase(Material material) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var heights = new ArrayList<Double>();
		var recorder = new Recorder(NAME, heights);
		try {
			var data = columnData(material);
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-1, FEET_Y, 0, 1, FEET_Y + 4, 0);
				place(structure, 0, FEET_Y + 4, -1, Material.STONE.createBlockData());
				for (int dy = 0; dy <= 3; dy++) {
					place(structure, 0, FEET_Y + dy, -1, data);
				}
				return null;
			});
			// Both listeners go on in the spawn's own step, ahead of it: a tick between
			// the spawn and the registration is a tick of the slide nobody recorded, and
			// the first ticks are the ones that tell a slide from a stand.
			var bot = PaperServer.onMain(() -> {
				var manager = Bukkit.getPluginManager();
				manager.registerEvents(recorder, PaperServer.plugin());
				manager.registerEvents(events, PaperServer.plugin());
				return roster.spawn(NAME, at(structure, 0, FEET_Y + 2, -1));
			});
			var health = PaperServer.onMain(() -> bot.player().getHealth()).doubleValue();
			PaperServer.awaitTicks(SLIDE_TICKS);
			var read = PaperServer.onMain(() -> List.copyOf(heights));
			var end = PaperServer.onMain(() -> bot.body().getLocation().getY()).doubleValue();
			var fastest = 0d;
			for (int i = 1; i < read.size(); i++) {
				fastest = Math.max(fastest, read.get(i - 1) - read.get(i));
			}
			var lost = read.getFirst() - read.getLast();
			var onFloor = end <= FEET_Y + 0.01;
			assertEquals(health, PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					material + ": the body was hurt standing in the column: " + read);
			assertEquals(List.of(), List.copyOf(events.fails), material + ": PlayerFailMoveEvent fired: " + read);
			var slide = new Slide(material, read, lost, fastest, onFloor);
			if (material == Material.SCAFFOLDING) {
				assertFalse(slide.slid(), "scaffolding slid the body: " + slide);
				assertTrue(Math.abs(end - (FEET_Y + 2)) < 0.01, "scaffolding did not hold the body: " + slide);
			} else if (SLIDES.contains(material)) {
				assertTrue(slide.slid(), material + ": a body with no input did not slide: " + slide);
				assertTrue(onFloor, material + ": the slide never reached the floor: " + slide);
				assertTrue(fastest <= SLIDE_PER_TICK + 0.001,
						material + ": slid " + fastest + " blocks in one tick: " + slide);
			}
			// What the library makes of the same body in the same column: A* settles the
			// start of a path down a climbable block that holds nothing, and leaves a
			// block that stands the body exactly where it was put (review pass 1, #9).
			var start = settledStart(structure);
			assertTrue(start.getBlockX() == structure.cx && start.getBlockZ() == structure.cz - 1,
					material + ": the settled start left the column: " + start);
			assertEquals(onFloor ? FEET_Y : FEET_Y + 2, start.getBlockY(),
					material + ": the search's settle and the server disagree: " + slide);
			System.out.println("ClimbableSlideIT " + slide);
			return slide;
		} finally {
			cleanUp(roster, events, recorder);
			clear(structure);
		}
	}

	/**
	 * The first point of a path asked from the case's spawn cell, mid-column, to
	 * the platform beside it: what {@code AStarSearch} settles a body standing
	 * there to.
	 */
	private static Location settledStart(Structure structure) throws Exception {
		var path = PaperServer
				.onMain(() -> new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"))
						.find(at(structure, 0, FEET_Y + 2, -1), at(structure, 0, FEET_Y, -5), PathRule.ANY))
				.get(10, TimeUnit.SECONDS);
		assertTrue(path.canReachFinalPoint(), "the floor beside the column is not reached: " + path.getPoints());
		return path.getPoints().getFirst();
	}

	@Test
	void aBodyWithNoInputSlidesEveryClimbableButScaffolding() throws Exception {
		var climbable = new ArrayList<Material>();
		for (var material : Tag.CLIMBABLE.getValues()) {
			if (material.isBlock()) {
				climbable.add(material);
			}
		}
		climbable.sort(null);
		// The package record lists the tag's contents: the sweep is only as wide as it
		// is.
		System.out.println("ClimbableSlideIT #minecraft:climbable blocks: " + climbable);
		assertTrue(climbable.contains(Material.LADDER), "the tag holds no ladder: " + climbable);
		assertTrue(climbable.contains(Material.SCAFFOLDING), "scaffolding is not climbable: " + climbable);
		assertFalse(climbable.contains(Material.GLOW_LICHEN), "glow lichen joined the tag: " + climbable);
		assertFalse(climbable.contains(Material.BAMBOO), "bamboo joined the tag: " + climbable);
		var recorded = new ArrayList<Slide>();
		for (var material : climbable) {
			recorded.add(slideCase(material));
		}
		for (var slide : SLIDES) {
			assertTrue(climbable.contains(slide), "the tag lost " + slide + ": " + climbable);
		}
		assertEquals(SLIDES.size() + 1, recorded.size(), "the tag holds a block no case ran: " + recorded);
		System.out.println("ClimbableSlideIT recorded: " + recorded);
	}
}
