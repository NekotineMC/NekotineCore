package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotTickEvent;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Slab;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Story 8.4: what sneaking in the air changes to a hop, with raw inputs. A hop
 * runs along x, by {@code a} blocks, and z, by {@code l}, from a take-off at
 * (0, 0), onto a landing three blocks long.
 */
class SneakHopIT {

	private static final int FEET_Y = FLOOR_Y + 1;
	private static final int RUN_UP = 4;
	private static final int STRIDES = 5;
	private static final double SPRINT_STRIDE = 0.2806;
	private static final double WALK_STRIDE = 0.2159;

	/** Vi6's bodies'. */
	private static final double STEP_HEIGHT = 1.1;

	/** The take-offs, one bot each: x, y and z. */
	private static final int[] COLUMNS = {-6, 5};
	private static final int[] LANES = {-10, -3, 4};
	private static final int STOREYS = 13;
	private static final int STOREY = 9;
	private static final int BOTS = COLUMNS.length * LANES.length * STOREYS;

	private static final int WATCH_TICKS = 90;

	/** Past a block's centre, where the walker presses jump. */
	private static final double EARLY_PRESS = 0.3;

	/** No ceiling. */
	private static final double OPEN = 9;

	private enum Sneak {
		NEVER,
		/** From three ticks before the press. */
		BEFORE,
		/** On the press. */
		PRESS,
		/** One tick after it. */
		NEXT,
		/** Four ticks after it, under the apex. */
		RISING,
		/** Seven ticks after it, past the apex. */
		FALLING;

		int delay() {
			return switch (this) {
				case NEVER -> Integer.MAX_VALUE;
				case BEFORE -> -3;
				case PRESS -> 0;
				case NEXT -> 1;
				case RISING -> 4;
				case FALLING -> 7;
			};
		}
	}

	/** Where the ceiling hangs, always {@code room} over the landing's top. */
	private enum Over {
		LANDING, ALL
	}

	private record Course(boolean sprint, int a, int l, double rise, double room, Over over) {
	}

	private record Run(Course course, Sneak sneak, boolean late, int stride) {
	}

	/** One tick: the body as the event finds it. */
	private record Tick(double x, double y, double z, boolean onGround, double height) {
	}

	public static final class Drivers implements Listener {
		private final Map<Bot, Drive> drives = new HashMap<>();

		Drivers(List<Drive> drives) {
			drives.forEach(drive -> this.drives.put(drive.bot, drive));
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			var drive = drives.get(event.getBot());
			if (drive != null && !drive.over) {
				drive.tick();
			}
		}
	}

	private static final class Drive {
		final Bot bot;
		final Run run;
		final Location origin;
		final List<Tick> ticks = new ArrayList<>();
		int pressed = -1;
		int touched = -1;
		boolean landed;
		boolean over;

		Drive(Bot bot, Run run, Location origin) {
			this.bot = bot;
			this.run = run;
			this.origin = origin;
		}

		void tick() {
			var course = run.course;
			var at = bot.player().getLocation().subtract(origin);
			int tick = ticks.size();
			ticks.add(new Tick(at.getX(), at.getY(), at.getZ(), bot.body().isOnGround(), bot.player().getHeight()));
			if (pressed >= 0 && tick > pressed + 1 && bot.body().isOnGround()) {
				touched = touched < 0 ? tick : touched;
				landed = Math.abs(at.getY() - course.rise) < 0.01 && at.getX() > course.a - 0.81
						&& at.getZ() > course.l - 0.81;
				over = true;
			}
			over |= at.getY() < Math.min(0, course.rise) - 1.2 || tick >= WATCH_TICKS;
			bot.setForward(!over);
			bot.setSprint(!over && course.sprint);
			bot.setJump(false);
			bot.setSneak(false);
			if (over) {
				return;
			}
			double length = Math.hypot(course.a, course.l);
			double past = (at.getX() * course.a + at.getZ() * course.l) / length;
			double step = tick == 0
					? 0
					: Math.hypot(at.getX() - ticks.get(tick - 1).x, at.getZ() - ticks.get(tick - 1).z);
			// The latest press still leaves from the block: the box meets it to 0.8 along
			// an axis
			double press = run.late ? 0.8 * length / Math.max(course.a, course.l) - step - 0.02 : EARLY_PRESS;
			if (pressed < 0 && past >= press) {
				pressed = tick;
				bot.setJump(true);
			}
			int since = pressed < 0 ? (int) Math.floor((past - press) / Math.max(step, 0.01)) : tick - pressed;
			bot.setSneak(since >= run.sneak.delay());
		}

		/** How far the body flew along its line when its feet fell below a height. */
		double reach(double height) {
			var from = ticks.get(pressed);
			for (int i = pressed + 2; i < ticks.size(); i++) {
				var last = ticks.get(i - 1);
				var now = ticks.get(i);
				if (now.y < last.y && now.y <= height && last.y >= height) {
					double part = (last.y - height) / (last.y - now.y);
					return Math.hypot(last.x + part * (now.x - last.x) - from.x,
							last.z + part * (now.z - last.z) - from.z);
				}
			}
			return Double.NaN;
		}
	}

	/**
	 * The client moves with the box of the tick before, then takes the pose of the
	 * key: the box is short from the tick after the press, also in the air.
	 */
	@Test
	void theBoxIsShortFromTheTickAfterThePress() throws Exception {
		for (var drive : drive(List.of(new Course(true, 3, 0, 0, OPEN, Over.LANDING)), 1)) {
			if (drive.run.late) {
				continue;
			}
			int from = drive.run.sneak == Sneak.NEVER ? Integer.MAX_VALUE : drive.pressed + drive.run.sneak.delay();
			assertTrue(drive.pressed > 3, drive.run + " never jumped");
			for (int i = 0; i < drive.ticks.size(); i++) {
				if (drive.run.sneak == Sneak.BEFORE && Math.abs(i - from) <= 2) {
					// That one guesses the press ahead of it
					continue;
				}
				assertEquals(i > from ? 1.5 : 1.8, drive.ticks.get(i).height, 1e-6,
						drive.run + ", " + (i - drive.pressed) + " ticks after the press");
			}
		}
	}

	/** Paper drops one move of the first jump after a teleport. */
	@Test
	void theFirstJumpAfterATeleportLosesNoTick() throws Exception {
		for (var drive : drive(List.of(new Course(true, 4, 0, -1, OPEN, Over.LANDING)), 1)) {
			double height = 0;
			double rise = 0.42;
			for (int i = drive.pressed + 1; i < drive.ticks.size() - 1; i++) {
				height += rise;
				rise = (rise - 0.08) * 0.98;
				assertEquals(height, drive.ticks.get(i).y, 1e-4,
						drive.run + ", " + (i - drive.pressed) + " ticks after the press");
			}
		}
	}

	@Test
	@EnabledIfSystemProperty(named = "nekotine.measureJumps", matches = "true", disabledReason = "run with -Pnekotine.measureJumps")
	void measureSneakingHops() throws Exception {
		var hops = new int[][]{{2, 0}, {3, 0}, {4, 0}, {1, 1}, {2, 1}, {2, 2}, {3, 1}, {3, 2}};
		var courses = new ArrayList<Course>();
		for (boolean sprint : new boolean[]{true, false}) {
			for (var hop : hops) {
				if (!sprint && hop[0] + hop[1] > 3) {
					continue;
				}
				for (double rise = -1; rise <= 1; rise += 0.5) {
					for (double room : new double[]{1.5, 1.8125, 2, 2.5, OPEN}) {
						if (room == 1.8125 && rise != Math.rint(rise)) {
							continue;
						}
						for (var over : Over.values()) {
							// The run-up stands
							if (room == OPEN ? over != Over.LANDING : over == Over.ALL && rise + room < 1.8) {
								continue;
							}
							courses.add(new Course(sprint, hop[0], hop[1], rise, room, over));
						}
					}
				}
			}
		}
		var landings = new LinkedHashMap<Course, Map<Sneak, int[]>>();
		var reaches = new LinkedHashMap<String, List<Double>>();
		for (var drive : drive(courses, STRIDES)) {
			var run = drive.run;
			var course = run.course;
			landings.computeIfAbsent(course, c -> new EnumMap<>(Sneak.class)).computeIfAbsent(run.sneak,
					s -> new int[2])[run.late ? 1 : 0] += drive.landed ? 1 : 0;
			if (course.room == OPEN && course.a == 4 && course.rise == -1 && drive.pressed >= 0) {
				for (double height = 1; height >= -1; height -= 0.5) {
					double reach = drive.reach(height);
					if (!Double.isNaN(reach)) {
						reaches.computeIfAbsent(
								(course.sprint ? "sprint" : "walk") + " | " + run.sneak + " | " + height,
								k -> new ArrayList<>()).add(reach);
					}
				}
			}
		}

		// What ParkourReach.comesDownUnder counts on
		var halfUp = landings.get(new Course(true, 3, 0, 0.5, 2, Over.LANDING));
		assertArrayEquals(new int[]{0, 0}, halfUp.get(Sneak.NEVER), "standing, half a block up");
		assertArrayEquals(new int[]{STRIDES, STRIDES}, halfUp.get(Sneak.RISING), "sneaking, half a block up");
		assertArrayEquals(new int[]{STRIDES, STRIDES},
				landings.get(new Course(true, 3, 0, 1, 2, Over.LANDING)).get(Sneak.NEVER), "standing, a block up");

		var table = new StringBuilder("# Hops landed of ").append(STRIDES)
				.append(" starts, jump pressed 0.3 past the centre / as late as the block allows\n\n")
				.append("| pace | hop | rise | room | ceiling over |");
		for (var sneak : Sneak.values()) {
			table.append(' ').append(sneak).append(" |");
		}
		table.append("\n|---|---|---|---|---|---|---|---|---|---|---|\n");
		landings.forEach((course, bySneak) -> {
			table.append(String.format(Locale.ROOT, "| %s | %d,%d | %.1f | %s | %s |",
					course.sprint ? "sprint" : "walk", course.a, course.l, course.rise,
					course.room == OPEN ? "open" : course.room, course.room == OPEN ? "-" : course.over));
			bySneak.values().forEach(n -> table.append(' ').append(n[0]).append('/').append(n[1]).append(" |"));
			table.append('\n');
		});
		table.append("\n# Blocks flown from the press, when the feet fall to a height\n\n")
				.append("| pace | sneak | height | least | most |\n|---|---|---|---|---|\n");
		reaches.forEach((key,
				blocks) -> table.append(String.format(Locale.ROOT, "| %s | %.2f | %.2f |%n", key,
						blocks.stream().mapToDouble(d -> d).min().orElseThrow(),
						blocks.stream().mapToDouble(d -> d).max().orElseThrow())));
		var reports = Path.of("build/reports");
		Files.createDirectories(reports);
		Files.writeString(reports.resolve("sneak-hops.md"), table);
	}

	/** Runs each course with every way to sneak and to press, by one bot. */
	private static List<Drive> drive(List<Course> courses, int strides) throws Exception {
		var roster = roster();
		var structure = structure();
		var done = new ArrayList<Drive>();
		try {
			var bots = new ArrayList<Bot>();
			PaperServer.onMain(() -> {
				for (int i = 0; i < Math.min(BOTS, courses.size()); i++) {
					var at = origin(structure, i);
					put(structure, at, 0, 0, 0);
					var bot = roster.spawn("Sneak_" + i, at);
					bot.player().setInvulnerable(true);
					bot.player().setCollidable(false);
					bot.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(STEP_HEIGHT);
					// Bots that track each other cost more than all they do
					for (var other : bots) {
						bot.player().hidePlayer(PaperServer.plugin(), other.player());
						other.player().hidePlayer(PaperServer.plugin(), bot.player());
					}
					bots.add(bot);
				}
				return null;
			});
			for (int first = 0; first < courses.size(); first += bots.size()) {
				var batch = courses.subList(first, Math.min(courses.size(), first + bots.size()));
				PaperServer.onMain(() -> {
					structure.placed.forEach(b -> b.setType(Material.AIR, false));
					structure.placed.clear();
					for (int i = 0; i < batch.size(); i++) {
						build(structure, origin(structure, i), batch.get(i));
					}
					return null;
				});
				for (var sneak : Sneak.values()) {
					for (int n = 0; n < 2 * strides; n++) {
						boolean late = n % 2 == 1;
						int stride = n / 2;
						var drives = new ArrayList<Drive>();
						PaperServer.onMain(() -> {
							for (int i = 0; i < batch.size(); i++) {
								var course = batch.get(i);
								var origin = origin(structure, i);
								var way = new Vector(course.a, 0, course.l).normalize();
								double back = -RUN_UP
										+ stride * (course.sprint ? SPRINT_STRIDE : WALK_STRIDE) / STRIDES;
								var player = bots.get(i).player();
								player.teleport(origin.clone().add(way.clone().multiply(back)).setDirection(way));
								player.setVelocity(new Vector());
								player.setFoodLevel(20);
								bots.get(i).setLook(player.getLocation().getYaw(), 0);
								drives.add(new Drive(bots.get(i), new Run(course, sneak, late, stride), origin));
							}
							return null;
						});
						PaperServer.awaitTicks(8);
						var drivers = new Drivers(drives);
						PaperServer.onMain(() -> {
							Bukkit.getPluginManager().registerEvents(drivers, PaperServer.plugin());
							return null;
						});
						try {
							PaperServer.awaitUntil(() -> drives.stream().allMatch(d -> d.over), WATCH_TICKS + 100);
						} finally {
							PaperServer.onMain(() -> {
								HandlerList.unregisterAll(drivers);
								return null;
							});
						}
						done.addAll(drives);
					}
				}
			}
		} finally {
			cleanUp(roster);
			clear(structure);
		}
		return done;
	}

	private static Location origin(Structure structure, int bot) {
		int lane = bot % LANES.length;
		int column = bot / LANES.length % COLUMNS.length;
		int storey = bot / LANES.length / COLUMNS.length;
		return new Location(structure.world, structure.cx + COLUMNS[column] + 0.5, FEET_Y + storey * STOREY,
				structure.cz + LANES[lane] + 0.5);
	}

	private static void build(Structure structure, Location origin, Course course) {
		double length = Math.hypot(course.a, course.l);
		for (int x = -RUN_UP; x <= 0; x++) {
			for (int z = -RUN_UP; z <= 0; z++) {
				// The blocks the run-up's box passes over
				boolean onLine = Math.abs(x * course.l - z * course.a) / length < 1;
				if (onLine) {
					put(structure, origin, x, 0, z);
				}
				if (onLine && course.over == Over.ALL) {
					ceiling(structure, origin, x, course, z);
				}
			}
		}
		for (int x = 0; x <= course.a + 2; x++) {
			for (int z = 0; z <= course.l + (course.l > 0 ? 2 : 0); z++) {
				if (x >= course.a && z >= course.l) {
					put(structure, origin, x, course.rise, z);
					ceiling(structure, origin, x, course, z);
				} else if ((x > 0 || z > 0) && course.over != Over.LANDING) {
					ceiling(structure, origin, x, course, z);
				}
			}
		}
	}

	private static void put(Structure structure, Location origin, int x, double y, int z) {
		var block = origin.clone().add(x, Math.ceil(y) - 1, z).getBlock();
		block.setType(y == Math.rint(y) ? Material.STONE : Material.STONE_SLAB, false);
		structure.placed.add(block);
	}

	private static void ceiling(Structure structure, Location origin, int x, Course course, int z) {
		if (course.room == OPEN) {
			return;
		}
		double bottom = course.rise + course.room;
		var block = origin.clone().add(x, Math.floor(bottom), z).getBlock();
		if (bottom == Math.rint(bottom)) {
			block.setType(Material.STONE, false);
		} else if (bottom - Math.floor(bottom) == 0.5) {
			var slab = (Slab) Material.STONE_SLAB.createBlockData();
			slab.setType(Slab.Type.TOP);
			block.setBlockData(slab, false);
		} else {
			var hatch = (org.bukkit.block.data.type.TrapDoor) Material.IRON_TRAPDOOR.createBlockData();
			hatch.setHalf(Bisected.Half.TOP);
			block.setBlockData(hatch, false);
		}
		structure.placed.add(block);
	}
}
