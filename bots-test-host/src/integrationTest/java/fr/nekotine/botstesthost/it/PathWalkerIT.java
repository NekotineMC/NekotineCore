package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static fr.nekotine.botstesthost.it.InstantFinder.instantFinder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotLifecycleIT.LogCapture;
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
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.nekotine.core.navigation.physics.ParkourReach;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Scaffolding;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.type.Wall;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 5.3: the walker drives a real bot along A* and vanilla paths over
 * steps, a drop and a door, reports stuck and arrival, follows a moving goal,
 * and walks the same course the same way every time. Story 7.2: it follows
 * diagonal steps up and drops. Story 7.3: at the fastest pace it sprint-jumps
 * where it pays and lands before turns, drops and steps. Story 7.4: it clears
 * 1- to 3-block gaps and a 2-block gap up without falling, jumps a trench at
 * the fastest pace rather than going round, and stops on the take-off of a gap
 * it cannot sprint for. Story 7.12: it clears gaps onto landings 1 to 3 levels
 * down, and the widest gaps from a standing start and right after a turn. Story
 * 7.5: it crosses a room in a straight line at any angle, sprint-jumping along
 * it at the fastest pace, jumps a rise across the line, walks round a forbidden
 * box, and gets back to its path after a push. Story 7.8: it walks round end
 * rods, chains and a pane post, on and across trapdoor and slab floors, and up
 * a full-block step with no jump within its step height. Story 7.9: it sneaks
 * through sneak-height gaps under top slabs and over bottom slabs under full
 * blocks, on hinted and plain paths. Story 7.10: a bot spawned up a ladder or
 * vines slides down to its path's foot before it walks, with no fall damage.
 * Story 7.14: it climbs a 5-high ladder or vine column against a wall up to the
 * wall top, and slides its path's own descent back down to the floor, from the
 * floor beside the column or from where it stands in the column's own foot, at
 * the walking and fastest paces; it edges along a capped wall to the exit
 * around its corner, jumps up into a column whose lowest rung hangs over the
 * floor, slides back off that same rung onto the floor under it, leaps across
 * the corner into a column over a shaft, and leaves the rungs for a slab floor
 * a block and a half above them. Story 7.18: it walks past fence and wall posts
 * standing on a 1-wide ledge, aimed into the gap beside them and never touching
 * one. Story 7.15: it climbs a grounded scaffolding column up on the jump key
 * and sinks it back down on the sneak key, holds the column it starts in, walks
 * in and out of it from a ledge, sinks the column whose top it walks onto from
 * a ledge no fall reaches, and steps off its side onto the platform when the
 * search costs the fall as cheaper; its ladder and vine descents take that same
 * fall off the rungs, straight down or diagonally off a rung into the air
 * beside the column. Story 7.19: it walks off an edge 6 high where falls do no
 * damage, and goes round it where they do.
 */
class PathWalkerIT {

	private static final String NAME = "Bot_Walker";

	/** Feet level on the platform. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/** Longest walk a test waits for, in ticks. */
	private static final int TIMEOUT_TICKS = 600;

	private record Point(int x, int y, int z) {
		static Point of(Location location) {
			return new Point(location.getBlockX(), location.getBlockY(), location.getBlockZ());
		}
	}

	/** A plain {@link PathResult}: the same points, no hints. */
	private record Plain(List<Location> points, boolean reaches) implements PathResult {

		static Plain of(PathResult path) {
			return new Plain(path.getPoints(), path.canReachFinalPoint());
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
			return reaches;
		}
	}

	/**
	 * Ticks a walker from one bot's tick event, recording, per tick, what the bot
	 * had before the walker ran and the walker's status after, until the first
	 * {@link WalkStatus#ARRIVED} or {@link WalkStatus#STUCK}. Main thread only.
	 */
	public static final class Walk extends BotDriver {
		final Bot bot;
		final PathWalker walker;
		final List<WalkStatus> statuses = new ArrayList<>();
		final List<Location> locations = new ArrayList<>();
		final List<Boolean> forwardHeld = new ArrayList<>();
		final List<Boolean> hadPath = new ArrayList<>();
		final List<Point> feet = new ArrayList<>();
		/**
		 * Per tick, before the walker ran: whether the server had the bot sprinting.
		 */
		final List<Boolean> sprinting = new ArrayList<>();
		/**
		 * Per tick, before the walker ran: whether the bot held the jump key, as
		 * written at the previous tick (from the previous tick's location).
		 */
		final List<Boolean> jumpHeld = new ArrayList<>();
		/**
		 * Per tick, before the walker ran: whether the bot held the sneak key, same lag
		 * as {@link #jumpHeld}.
		 */
		final List<Boolean> sneakHeld = new ArrayList<>();
		/**
		 * Per tick, before the walker ran: whether the server had the bot on the
		 * ground.
		 */
		final List<Boolean> grounded = new ArrayList<>();
		volatile Consumer<Walk> before = w -> {
		};

		Walk(Bot bot, PathWalker walker) {
			this.bot = bot;
			this.walker = walker;
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked != bot || done()) {
				return;
			}
			before.accept(this);
			var location = bot.player().getLocation();
			locations.add(location);
			forwardHeld.add(bot.isForward());
			sprinting.add(bot.player().isSprinting());
			jumpHeld.add(bot.isJump());
			sneakHeld.add(bot.isSneak());
			grounded.add(bot.player().isOnGround());
			var point = Point.of(location);
			if (feet.isEmpty() || !feet.getLast().equals(point)) {
				feet.add(point);
			}
			statuses.add(walker.tick());
			hadPath.add(walker.getPath() != null);
		}

		boolean done() {
			return failed() || !statuses.isEmpty()
					&& (statuses.getLast() == WalkStatus.ARRIVED || statuses.getLast() == WalkStatus.STUCK);
		}

		/** @return the statuses without consecutive repeats */
		List<WalkStatus> phases() {
			var phases = new ArrayList<WalkStatus>();
			for (var status : statuses) {
				if (phases.isEmpty() || phases.getLast() != status) {
					phases.add(status);
				}
			}
			return phases;
		}
	}

	/**
	 * @return a location in the middle of the block, relative to the centre column.
	 */
	private static Location at(Structure structure, int dx, int y, int dz) {
		return new Location(structure.world, structure.cx + dx + 0.5, y, structure.cz + dz + 0.5, 0, 0);
	}

	/** Spawns the bot at a feet position and lets it settle. */
	private static Bot spawn(BotRoster roster, Structure structure, int dx, int dz) throws Exception {
		var bot = PaperServer.onMain(() -> roster.spawn(NAME, at(structure, dx, FEET_Y, dz)));
		PaperServer.awaitTicks(10);
		return bot;
	}

	private static PathResult find(Bot bot, Location to) throws Exception {
		return find(bot, to, PathRule.ANY);
	}

	private static PathResult find(Bot bot, Location to, PathRule rule) throws Exception {
		return PaperServer.onMain(() -> instantFinder().find(bot.body().getLocation(), to, rule).join());
	}

	/**
	 * Searches from a feet location rather than a bot's body, so the start of the
	 * path cannot depend on how long the search takes to run; {@code pace} is what
	 * the walk will start at.
	 */
	private static PathResult find(Location from, Location to, Pace pace) throws Exception {
		return find(from, to, pace, PathRule.ANY);
	}

	/** The same search under the caller's {@code rule}. */
	private static PathResult find(Location from, Location to, Pace pace, PathRule rule) throws Exception {
		return PaperServer.onMain(() -> instantFinder().find(from, to, rule, pace).join());
	}

	/**
	 * The same search for a body that walks up rises of up to {@code stepHeight}
	 * without jumping, which is what its {@link Attribute#STEP_HEIGHT} will let it
	 * do when it is walked.
	 */
	private static PathResult find(Location from, Location to, Pace pace, PathRule rule, double stepHeight)
			throws Exception {
		return PaperServer.onMain(() -> instantFinder().find(from, to, rule, pace, stepHeight).join());
	}

	/**
	 * Builds a walker on the bot, gives it its first order and starts ticking it,
	 * running {@code before} at each tick before the walker.
	 */
	private static Walk start(Bot bot, Consumer<PathWalker> order, Consumer<Walk> before) throws Exception {
		return PaperServer.onMain(() -> {
			var walk = new Walk(bot, new PathWalker(bot.body()));
			walk.before = before;
			order.accept(walk.walker);
			Bukkit.getPluginManager().registerEvents(walk, PaperServer.plugin());
			return walk;
		});
	}

	private static Walk start(Bot bot, Consumer<PathWalker> order) throws Exception {
		return start(bot, order, w -> {
		});
	}

	private static void awaitDone(Walk walk) throws Exception {
		try {
			PaperServer.awaitUntil(walk::done, TIMEOUT_TICKS);
		} finally {
			BotDriver.stop(List.of(walk));
		}
	}

	private static double horizontalDistance(Location location, Location target) {
		return Math.hypot(location.getX() - target.getX(), location.getZ() - target.getZ());
	}

	private record Run(List<Point> feet, List<WalkStatus> phases) {
	}

	/**
	 * Walks the 5.2 course (two steps, a 2-block drop, a closed oak door) from dz
	 * -9 to 8 along an A* path, plain or hinted.
	 */
	private static Run walkCourse(boolean plain) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				PathFinderIT.course(structure);
				return null;
			});
			var bot = spawn(roster, structure, 0, -9);
			register(events);
			var goal = at(structure, 0, FEET_Y, 8);
			var path = find(bot, goal);
			assertTrue(path.canReachFinalPoint(), "the course has no path");
			assertTrue(path instanceof HintedPathResult, "the A* path has no hints");
			PathResult followed = plain ? Plain.of(path) : path;
			assertEquals(plain, !(followed instanceof HintedPathResult));
			walk = start(bot, w -> w.follow(followed));
			awaitDone(walk);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(WalkStatus.ARRIVED, run.phases().getLast(), "not arrived: " + run);
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					"arrived away from the goal");
			assertTrue(PaperServer.onMain(() -> structure.world.getBlockAt(structure.cx, FEET_Y, structure.cz + 4)
					.getBlockData() instanceof Door door && door.isOpen()), "the door is not open");
			assertTrue(run.feet().contains(new Point(structure.cx, FEET_Y + 2, structure.cz - 1)),
					"not over both steps: " + run.feet());
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotSlidesDownALadderItStartsOn() throws Exception {
		ladderSlideWalk("minecraft:ladder[facing=west]");
	}

	@Test
	void theBotSlidesDownVinesItStartsOn() throws Exception {
		ladderSlideWalk("minecraft:vine[east=true]");
	}

	/**
	 * A 1-wide shaft against a stone wall with a 6-high climbable column (the given
	 * block) at dx 0, dz 0, from {@code FEET_Y} up: the path along the floor to (0,
	 * {@code FEET_Y}, 6) is searched from the column's top block, then the bot is
	 * spawned there and starts walking it at the fastest pace in the same
	 * main-thread step, so the walk always starts with the body still up the
	 * column. Asserts the path starts at the column's foot, the forward key was
	 * released down to the foot-level block, and the bot arrives on the floor with
	 * no stuck, no {@code PlayerFailMoveEvent} and its health unchanged (it slid,
	 * so it took no fall damage).
	 */
	private static void ladderSlideWalk(String climbableBlock) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		// Per walk tick, before the walker ran: whether the bot was on the ground.
		var grounded = new ArrayList<Boolean>();
		Walk walk = null;
		try {
			var data = Bukkit.createBlockData(climbableBlock);
			PaperServer.onMain(() -> {
				structure.platform();
				// The wall the column hangs on, from dz 0 to 6.
				structure.fill(1, FEET_Y, 0, 1, FEET_Y + 5, 6);
				for (int dy = 0; dy <= 5; dy++) {
					place(structure, 0, FEET_Y + dy, 0, data);
				}
				return null;
			});
			var goal = at(structure, 0, FEET_Y, 6);
			// Searched from the spawn location, before the bot exists: a body already
			// sliding down the column would make the path, and where the walk starts,
			// depend on how long the search takes.
			var top = at(structure, 0, FEET_Y + 5, 0);
			var path = find(top, goal, Pace.FASTEST);
			assertTrue(path.canReachFinalPoint(), "the goal is not reached from the column: " + path.getPoints());
			assertEquals(new Point(structure.cx, FEET_Y, structure.cz), Point.of(path.getPoints().getFirst()),
					"the path does not start at the foot: " + path.getPoints());
			register(events);
			// Spawned, its health read and its walk ordered in one main-thread step, so
			// no tick slides the body down before the walker takes it over.
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, top);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(Pace.FASTEST);
					w.follow(path);
				}, w -> grounded.add(w.bot.player().isOnGround()));
			});
			var bot = walk.bot;
			awaitDone(walk);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			var forward = PaperServer.onMain(() -> List.copyOf(w.forwardHeld));
			var landed = PaperServer.onMain(() -> List.copyOf(grounded));
			var at = PaperServer.onMain(() -> List.copyOf(w.locations));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					"not a clean slide and walk: " + run.phases());
			// The walk must have started up the column: the walker then released the
			// keys while the body slid down the ladder cells above the path's level, and
			// drove only from the foot-level cell (where the matrix's "Not above" row puts
			// it back on the ground's drive) until it landed. Without the descent rule the
			// forward key is held from the first tick, high in the column.
			assertTrue(run.feet().getFirst().y() > FEET_Y + 1, "the walk did not start up the column: " + run.feet());
			int foot = -1;
			for (int i = 0; i < at.size(); i++) {
				if (at.get(i).getBlockY() <= FEET_Y) {
					foot = i;
					break;
				}
			}
			assertTrue(foot > 0, "the bot never slid to the foot level: " + at);
			assertFalse(forward.subList(0, foot).contains(true), "held forward while sliding above the foot: feet "
					+ run.feet() + ", forward " + forward + ", landed " + landed);
			assertTrue(landed.indexOf(true) >= foot, "the bot stood on the ground above the foot level: " + landed);
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					"arrived away from the goal");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					"took fall damage sliding down the column");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theCourseIsWalkedTheSameWayThreeTimes() throws Exception {
		var first = walkCourse(false);
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), first.phases());
		assertEquals(first, walkCourse(false), "the second walk differs");
		assertEquals(first, walkCourse(false), "the third walk differs");
	}

	/**
	 * Walks the 7.2 diagonal course (three diagonal steps up a pillar staircase, a
	 * diagonal 3-block drop) from (0,0) to (5,5) along an A* path.
	 */
	private static Run walkDiagonalCourse() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				PathFinderIT.diagonalCourse(structure);
				return null;
			});
			var bot = spawn(roster, structure, 0, 0);
			register(events);
			var goal = at(structure, 5, FEET_Y, 5);
			var path = find(bot, goal, PathFinderIT.OVER_THE_COURSE);
			assertTrue(path.canReachFinalPoint(), "the diagonal course has no path");
			var top = new Point(structure.cx + 3, FEET_Y + 3, structure.cz + 3);
			assertTrue(path.getPoints().stream().map(Point::of).toList().contains(top),
					"the path does not go over the course: " + path.getPoints());
			walk = start(bot, w -> w.follow(path));
			awaitDone(walk);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					"arrived away from the goal");
			assertTrue(run.feet().contains(top), "not over the top pillar: " + run.feet());
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theDiagonalCourseIsWalkedTheSameWayThreeTimes() throws Exception {
		var first = walkDiagonalCourse();
		assertEquals(first, walkDiagonalCourse(), "the second walk differs");
		assertEquals(first, walkDiagonalCourse(), "the third walk differs");
	}

	@Test
	void aPlainPathIsWalkedWithoutHints() throws Exception {
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), walkCourse(true).phases());
	}

	@Test
	void aVanillaZombiePathIsWalked() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		Zombie zombie = null;
		try {
			var goal = at(structure, 0, FEET_Y + 1, 4);
			PaperServer.onMain(() -> {
				structure.platform();
				PathFinderIT.wallWithGaps(4).accept(structure);
				// A 1-block step up to the goal's side.
				return structure.fill(-10, FEET_Y, 2, 10, FEET_Y, 10);
			});
			// The bot first, so a player keeps the zombie's chunk ticking.
			var bot = spawn(roster, structure, 0, -3);
			var mob = PaperServer.onMain(() -> structure.world.spawn(at(structure, 0, FEET_Y, -4), Zombie.class, z -> {
				z.setAdult();
				// No goals, so it does not go for the bot; physics still apply.
				z.setAware(false);
				z.setShouldBurnInDay(false);
				z.setSilent(true);
			}));
			zombie = mob;
			// A mob plans paths only from the ground.
			PaperServer.awaitUntil(mob::isOnGround, 40);
			var path = PaperServer.onMain(() -> {
				var found = mob.getPathfinder().findPath(goal);
				mob.remove();
				return found;
			});
			assertNotNull(path, "the zombie found no path");
			assertTrue(path.canReachFinalPoint(),
					"the zombie's path does not reach the goal: " + path.getPoints().stream().map(Point::of).toList());
			assertFalse(path instanceof HintedPathResult);
			register(events);
			walk = start(bot, w -> w.follow(path));
			awaitDone(walk);
			var w = walk;
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), PaperServer.onMain(w::phases));
			var end = PaperServer.onMain(() -> bot.player().getLocation());
			assertTrue(horizontalDistance(end, goal) <= 0.5, "arrived away from the goal: " + end);
			assertEquals(FEET_Y + 1, end.getBlockY(), "not up the step: " + end);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
		} finally {
			var spawned = zombie;
			if (spawned != null) {
				PaperServer.onMain(() -> {
					if (spawned.isValid()) {
						spawned.remove();
					}
					return null;
				});
			}
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void aWallPlacedAfterPlanningIsStuckAndTheBotStops() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var bot = spawn(roster, structure, 0, -5);
			register(events);
			var path = find(bot, at(structure, 0, FEET_Y, 5));
			assertTrue(path.canReachFinalPoint());
			walk = start(bot, w -> {
				structure.fill(-10, FEET_Y, 0, 10, FEET_Y + 2, 0);
				w.follow(path);
			});
			awaitDone(walk);
			var w = walk;
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), PaperServer.onMain(w::phases));
			var locations = PaperServer.onMain(() -> List.copyOf(w.locations));
			// The first tick from which the bot no longer moves.
			var last = locations.getLast();
			int blocked = locations.size() - 1;
			while (blocked > 0 && locations.get(blocked - 1).distance(last) < 0.01) {
				blocked--;
			}
			int stuckAfter = locations.size() - 1 - blocked;
			assertTrue(stuckAfter <= PathWalker.DEFAULT_STUCK_TICKS + 10,
					"stuck " + stuckAfter + " ticks after being blocked");
			assertTrue(last.getZ() < structure.cz, "went through the wall: " + last);
			PaperServer.onMain(() -> {
				assertFalse(bot.isForward(), "forward still held");
				assertFalse(bot.isJump(), "jump still held");
				assertNull(bot.getHeading(), "heading not released");
				return null;
			});
			var stopped = PaperServer.onMain(() -> bot.player().getLocation());
			PaperServer.awaitTicks(20);
			var later = PaperServer.onMain(() -> bot.player().getLocation());
			assertTrue(stopped.distance(later) < 0.01, "the bot moved after stuck: " + stopped + " -> " + later);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theEndOfAnUnreachablePathIsStuck() throws Exception {
		var roster = roster();
		var structure = structure();
		Walk walk = null;
		try {
			PaperServer.onMain(() -> structure.platform().fill(-1, FEET_Y, 4, 1, FEET_Y + 2, 4)
					.fill(-1, FEET_Y, 6, 1, FEET_Y + 2, 6).fill(-1, FEET_Y, 5, -1, FEET_Y + 2, 5)
					.fill(1, FEET_Y, 5, 1, FEET_Y + 2, 5));
			var bot = spawn(roster, structure, 0, -5);
			var path = find(bot, at(structure, 0, FEET_Y, 5));
			assertFalse(path.canReachFinalPoint(), "the enclosed goal was reached");
			walk = start(bot, w -> w.follow(path));
			awaitDone(walk);
			var w = walk;
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), PaperServer.onMain(w::phases));
			var end = PaperServer.onMain(() -> bot.player().getLocation());
			assertTrue(horizontalDistance(end, at(structure, 0, FEET_Y, 3)) <= 0.5,
					"stuck before the path's end: " + end);
		} finally {
			cleanUp(roster, structure, walk);
		}
	}

	@Test
	void aMovedGoalIsFollowedWithoutStopping() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var bot = spawn(roster, structure, 0, -8);
			register(events);
			// Answers a few ticks late: the bot walks on along its old path meanwhile
			PathFinder finder = (from, to, rule) -> {
				var answer = new CompletableFuture<PathResult>();
				var path = instantFinder().find(from, to, rule).join();
				Bukkit.getScheduler().runTaskLater(PaperServer.plugin(), () -> answer.complete(path), 5);
				return answer;
			};
			var a = at(structure, -6, FEET_Y, 8);
			var b = at(structure, 8, FEET_Y, 8);
			walk = start(bot, w -> w.walkTo(a, finder, PathRule.ANY), w -> {
				if (w.statuses.size() == 20) {
					w.walker.walkTo(b, finder, PathRule.ANY);
				}
			});
			awaitDone(walk);
			var w = walk;
			var statuses = PaperServer.onMain(() -> List.copyOf(w.statuses));
			assertTrue(statuses.size() > 20, "arrived before the goal moved");
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), PaperServer.onMain(w::phases));
			var end = PaperServer.onMain(() -> bot.player().getLocation());
			assertTrue(horizontalDistance(end, b) <= 0.5, "not at the moved goal: " + end);
			assertEquals(Point.of(b), Point.of(PaperServer.onMain(() -> w.walker.getPath().getFinalPoint())));
			var forward = PaperServer.onMain(() -> List.copyOf(w.forwardHeld));
			var hadPath = PaperServer.onMain(() -> List.copyOf(w.hadPath));
			int firstPath = hadPath.indexOf(true);
			assertTrue(firstPath > 0 && firstPath < 20, "the first path landed at " + firstPath);
			for (int i = firstPath + 1; i < statuses.size(); i++) {
				assertTrue(forward.get(i), "forward released at tick " + i + " before arrival");
			}
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	/** Start and end of the straight runway walk, along +Z. */
	private static final int RUNWAY_FROM = -8;

	private static final int RUNWAY_TO = 16;

	/**
	 * @param highestFeet
	 *            the highest the bot's feet went above the runway's feet level, in
	 *            blocks
	 * @param jumps
	 *            each jump's take-off and landing, as distances along the runway to
	 *            its end's block centre
	 * @param jumpedFrom
	 *            the locations from which the walker held the jump key
	 */
	private record PacedRun(int ticks, List<Boolean> sprinting, List<WalkStatus> phases, boolean sprintAfter,
			double highestFeet, List<double[]> jumps, List<Location> jumpedFrom) {

		/** @return the distance left to the runway's end after the last landing */
		double lastLandingToEnd() {
			return jumps.isEmpty() ? Double.POSITIVE_INFINITY : jumps.getLast()[1];
		}

		String describeJumps() {
			return jumps.stream().map(j -> String.format("%.2f->%.2f", j[0], j[1])).toList().toString();
		}
	}

	/** @return the locations from which the walker held the jump key */
	private static List<Location> jumpedFrom(Walk walk) {
		var from = new ArrayList<Location>();
		for (int i = 1; i < walk.jumpHeld.size(); i++) {
			if (walk.jumpHeld.get(i)) {
				from.add(walk.locations.get(i - 1));
			}
		}
		return from;
	}

	/** Covers the runway with stone at feet + 2. */
	private static void ceiling(Structure structure) {
		structure.fill(-2, FEET_Y + 2, RUNWAY_FROM - 2, 2, FEET_Y + 2, RUNWAY_TO + 2);
	}

	/**
	 * @return each jump of {@code locations} (feet above {@code feetY} by more than
	 *         {@link #JUMPED}) as its take-off and landing distances to
	 *         {@code endZ}
	 */
	private static List<double[]> jumps(List<Location> locations, int feetY, double endZ) {
		var jumps = new ArrayList<double[]>();
		double takeOff = Double.NaN;
		for (int i = 1; i < locations.size(); i++) {
			boolean up = locations.get(i).getY() - feetY > JUMPED;
			boolean wasUp = locations.get(i - 1).getY() - feetY > JUMPED;
			if (up && !wasUp) {
				takeOff = endZ - locations.get(i - 1).getZ();
			} else if (!up && wasUp && !Double.isNaN(takeOff)) {
				jumps.add(new double[]{takeOff, endZ - locations.get(i).getZ()});
			}
		}
		return jumps;
	}

	private static PacedRun runway(Pace pace, Consumer<Walk> before) throws Exception {
		return runway(pace, before, s -> {
		}, false);
	}

	/**
	 * Spawns a bot at the runway's start and follows a straight flat path of
	 * {@code RUNWAY_TO - RUNWAY_FROM} blocks to its end, starting at {@code pace};
	 * {@code before} runs at each tick before the walker. {@code build} adds to the
	 * runway (a ceiling, a door); {@code hungry} empties the bot's food before it
	 * starts and keeps it empty on every tick, since the bundle's peaceful server
	 * refills the bar a body can sprint on again within a few seconds.
	 */
	private static PacedRun runway(Pace pace, Consumer<Walk> before, Consumer<Structure> build, boolean hungry)
			throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.fill(-2, FLOOR_Y, RUNWAY_FROM - 2, 2, FLOOR_Y, RUNWAY_TO + 2);
				build.accept(structure);
				return null;
			});
			var bot = spawn(roster, structure, 0, RUNWAY_FROM);
			if (hungry) {
				PaperServer.onMain(() -> {
					bot.player().setFoodLevel(0);
					bot.player().setSaturation(0);
					return null;
				});
			}
			register(events);
			var points = new ArrayList<Location>();
			for (int dz = RUNWAY_FROM; dz <= RUNWAY_TO; dz++) {
				points.add(new Location(structure.world, structure.cx, FEET_Y, structure.cz + dz));
			}
			var path = new Plain(points, true);
			// The peaceful bar fills back up: a body hungry on the first tick is able to
			// sprint again a few seconds into the run, so a hungry run is kept hungry.
			Consumer<Walk> starve = w -> {
				if (hungry) {
					bot.player().setFoodLevel(0);
					bot.player().setSaturation(0);
				}
				before.accept(w);
			};
			walk = start(bot, w -> {
				w.setPace(pace);
				w.follow(path);
			}, starve);
			awaitDone(walk);
			PaperServer.awaitTicks(5);
			var w = walk;
			var run = PaperServer.onMain(() -> new PacedRun(w.statuses.size(), List.copyOf(w.sprinting), w.phases(),
					bot.isSprint() || bot.player().isSprinting(),
					w.locations.stream().mapToDouble(l -> l.getY() - FEET_Y).max().orElse(0),
					jumps(w.locations, FEET_Y, structure.cz + RUNWAY_TO + 0.5), jumpedFrom(w)));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
			var end = PaperServer.onMain(() -> bot.player().getLocation());
			assertTrue(horizontalDistance(end, at(structure, 0, FEET_Y, RUNWAY_TO)) <= 1,
					"stopped away from the runway's end: " + end);
			assertFalse(run.sprintAfter(), "still sprinting after arriving");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void aSprintPaceCoversAStraightPathFasterAndStopsSprintingOnArrival() throws Exception {
		var walking = runway(Pace.WALK, w -> {
		});
		assertFalse(walking.sprinting().contains(true), "sprinted at walking pace");
		var sprinting = runway(Pace.SPRINT, w -> {
		});
		long sprintTicks = sprinting.sprinting().stream().filter(b -> b).count();
		assertTrue(sprintTicks >= sprinting.ticks() / 2,
				"the server did not keep the bot sprinting: " + sprinting.sprinting());
		assertTrue(sprinting.ticks() < walking.ticks() * 0.85,
				"sprinting took " + sprinting.ticks() + " ticks, walking " + walking.ticks());
	}

	@Test
	void aPaceChangedMidWalkMakesTheBotSprint() throws Exception {
		final int switchAt = 20;
		var run = runway(Pace.WALK, w -> {
			if (w.statuses.size() == switchAt) {
				w.walker.setPace(Pace.SPRINT);
			}
		});
		assertTrue(run.ticks() > switchAt + 10, "arrived too soon: " + run.ticks());
		assertFalse(run.sprinting().subList(0, switchAt + 1).contains(true), "sprinted before the switch");
		assertTrue(run.sprinting().subList(switchAt + 1, run.ticks()).contains(true),
				"the server never had the bot sprinting after the switch: " + run.sprinting());
	}

	// Story 7.3: the fastest pace.

	/** Feet height above the floor that counts as a jump, in blocks. */
	private static final double JUMPED = 0.2;

	@Test
	void theFastestPaceSprintJumpsAnOpenRunwayFasterThanSprinting() throws Exception {
		var sprinting = runway(Pace.SPRINT, w -> {
		});
		var fastest = runway(Pace.FASTEST, w -> {
		});
		assertTrue(fastest.ticks() < sprinting.ticks(),
				"the fastest pace took " + fastest.ticks() + " ticks, sprinting " + sprinting.ticks());
		assertTrue(fastest.highestFeet() > 1, "the fastest pace never jumped: " + fastest.highestFeet());
		// The last jump lands a stride before the end, and none starts within reach.
		assertTrue(fastest.lastLandingToEnd() >= 1, "landed within a stride of the end: " + fastest.describeJumps());
		for (var jump : fastest.jumps()) {
			assertTrue(jump[0] >= ParkourReach.SPRINT_JUMP_STRETCH - 0.5,
					"jumped within reach of the end: " + fastest.describeJumps());
		}
		assertTrue(fastest.sprinting().contains(true), "the server never had the bot sprinting");
	}

	@Test
	void theFastestPaceNeverJumpsUnderACeilingAtFeetPlusTwo() throws Exception {
		var sprinting = runway(Pace.SPRINT, w -> {
		}, PathWalkerIT::ceiling, false);
		var fastest = runway(Pace.FASTEST, w -> {
		}, PathWalkerIT::ceiling, false);
		assertEquals(List.of(), fastest.jumpedFrom(), "held jump under the ceiling");
		assertEquals(List.of(), sprinting.jumpedFrom(), "the sprint pace held jump");
		assertTrue(fastest.highestFeet() < JUMPED, "jumped under the ceiling: " + fastest.highestFeet());
		assertTrue(sprinting.highestFeet() < JUMPED, "the sprint pace jumped: " + sprinting.highestFeet());
		assertTrue(fastest.sprinting().contains(true), "the server never had the bot sprinting");
	}

	@Test
	void aHungryBotAtTheFastestPaceWalksWithoutJumping() throws Exception {
		var run = runway(Pace.FASTEST, w -> {
		}, s -> {
		}, true);
		assertFalse(run.sprinting().contains(true), "a hungry bot sprinted: " + run.sprinting());
		assertTrue(run.highestFeet() < JUMPED, "a hungry bot jumped on the flat: " + run.highestFeet());
	}

	/** Where the door of the door runway stands, along it. */
	private static final int DOOR_AT = RUNWAY_TO - 4;

	@Test
	void theFastestPaceStopsJumpingBeforeAnOpenDoor() throws Exception {
		var run = runway(Pace.FASTEST, w -> {
		}, structure -> {
			var lower = structure.world.getBlockAt(structure.cx, FEET_Y, structure.cz + DOOR_AT);
			var upper = lower.getRelative(0, 1, 0);
			var door = (Door) Material.OAK_DOOR.createBlockData();
			door.setOpen(true);
			door.setHalf(Bisected.Half.BOTTOM);
			lower.setBlockData(door, false);
			door.setHalf(Bisected.Half.TOP);
			upper.setBlockData(door, false);
			structure.placed.add(lower);
			structure.placed.add(upper);
		}, false);
		assertFalse(run.jumpedFrom().isEmpty(), "never sprint-jumped before the door");
		var structure = structure();
		double doorZ = structure.cz + DOOR_AT + 0.5;
		for (var from : run.jumpedFrom()) {
			assertTrue(doorZ - from.getZ() >= ParkourReach.SPRINT_JUMP_STRETCH,
					"held jump " + (doorZ - from.getZ()) + " blocks from the door: " + from);
		}
	}

	/**
	 * Walks, at the fastest pace, a hand-built path: 12 blocks along +Z on a raised
	 * strip, a turn to +X, a 1-block drop to the platform, then a step up.
	 */
	private static Run walkTurnDropStep() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			int high = FEET_Y + 1;
			PaperServer.onMain(
					() -> structure.platform().fill(-1, FEET_Y, -10, 1, FEET_Y, 4).fill(6, FEET_Y, 1, 9, FEET_Y, 5));
			var bot = PaperServer.onMain(() -> roster.spawn(NAME, at(structure, 0, high, -9)));
			PaperServer.awaitTicks(10);
			register(events);
			var points = new ArrayList<Location>();
			for (int dz = -9; dz <= 3; dz++) {
				points.add(new Location(structure.world, structure.cx, high, structure.cz + dz));
			}
			points.add(new Location(structure.world, structure.cx + 1, high, structure.cz + 3));
			for (int dx = 2; dx <= 5; dx++) {
				points.add(new Location(structure.world, structure.cx + dx, FEET_Y, structure.cz + 3));
			}
			for (int dx = 6; dx <= 8; dx++) {
				points.add(new Location(structure.world, structure.cx + dx, high, structure.cz + 3));
			}
			var path = new Plain(points, true);
			walk = start(bot, w -> {
				w.setPace(Pace.FASTEST);
				w.follow(path);
			});
			awaitDone(walk);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
			var goal = at(structure, 8, high, 3);
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					"arrived away from the goal");
			double highest = PaperServer
					.onMain(() -> w.locations.stream().mapToDouble(l -> l.getY() - high).max().orElse(0));
			assertTrue(highest > 1, "never sprint-jumped along the straight: " + highest);
			// No overshoot at the turn: at the high level, never into the strip's far end.
			var overshoot = PaperServer.onMain(() -> w.locations.stream()
					.filter(l -> l.getY() >= high - 0.01 && l.getZ() >= structure.cz + 4).toList());
			assertEquals(List.of(), overshoot, "overshot the turn on the raised strip");
			assertTrue(run.feet().contains(new Point(structure.cx + 3, FEET_Y, structure.cz + 3)),
					"not down the drop: " + run.feet());
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theFastestPaceLandsBeforeATurnADropAndAStep() throws Exception {
		var first = walkTurnDropStep();
		assertEquals(first, walkTurnDropStep(), "the second walk differs");
		assertEquals(first, walkTurnDropStep(), "the third walk differs");
	}

	@Test
	void badCallsAreRejected() throws Exception {
		var roster = roster();
		var structure = structure();
		try {
			PaperServer.onMain(() -> structure.platform());
			var bot = spawn(roster, structure, 0, 0);
			var walker = PaperServer.onMain(() -> new PathWalker(bot.body()));
			assertThrows(IllegalStateException.class, walker::tick);
			assertThrows(IllegalStateException.class, walker::stop);
			var here = at(structure, 0, FEET_Y, 0);
			assertThrows(IllegalStateException.class, () -> walker.follow(new Plain(List.of(here), true)));
			PaperServer.onMain(() -> {
				assertThrows(IllegalArgumentException.class, () -> walker.follow(null));
				assertThrows(IllegalArgumentException.class, () -> walker.follow(new Plain(List.of(), true)));
				var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(structure.world)).findFirst();
				assertTrue(other.isPresent(), "the test server has a single world: " + Bukkit.getWorlds());
				var elsewhere = new Location(other.get(), 0, 64, 0);
				assertThrows(IllegalArgumentException.class, () -> walker.follow(new Plain(List.of(elsewhere), true)));
				assertThrows(IllegalArgumentException.class,
						() -> walker.walkTo(elsewhere, instantFinder(), PathRule.ANY));
				assertEquals(WalkStatus.IDLE, walker.tick());
				walker.follow(new Plain(List.of(here), true));
				assertEquals(WalkStatus.ARRIVED, walker.tick());
				return null;
			});
		} finally {
			cleanUp(roster, structure);
		}
	}

	// Story 7.4: gap jumps.

	private static PathResult find(Bot bot, Location to, Pace pace) throws Exception {
		return PaperServer.onMain(() -> instantFinder().find(bot.body().getLocation(), to, PathRule.ANY, pace).join());
	}

	/**
	 * @param lowestFeet
	 *            the lowest the bot's feet went during the walk and a few ticks
	 *            after it, relative to the take-off feet level
	 * @param end
	 *            where the bot stood a few ticks after the walk
	 * @param endDz
	 *            the block z where the bot stood then, relative to the centre
	 *            column
	 * @param toGoal
	 *            the horizontal distance from there to the goal
	 */
	private record GapRun(List<WalkStatus> phases, double lowestFeet, Location end, int endDz, double toGoal,
			List<PathMove> moves) {
	}

	private static GapRun gapWalk(Consumer<Structure> build, int startDz, int goalY, int goalDz, Pace searchPace,
			Pace walkPace, boolean hungry) throws Exception {
		return gapWalk(build, 0, startDz, goalY, goalDz, searchPace, walkPace, hungry);
	}

	/**
	 * Builds {@code build} (no platform), spawns the bot at ({@code startDx},
	 * FEET_Y, {@code startDz}), finds a path to (0, goalY, goalDz) at
	 * {@code searchPace} and follows it at {@code walkPace}; {@code hungry} empties
	 * the bot's food first. Asserts no {@code PlayerFailMoveEvent}.
	 */
	private static GapRun gapWalk(Consumer<Structure> build, int startDx, int startDz, int goalY, int goalDz,
			Pace searchPace, Pace walkPace, boolean hungry) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				build.accept(structure);
				return null;
			});
			var bot = spawn(roster, structure, startDx, startDz);
			if (hungry) {
				PaperServer.onMain(() -> {
					bot.player().setFoodLevel(0);
					bot.player().setSaturation(0);
					return null;
				});
			}
			register(events);
			var goal = at(structure, 0, goalY, goalDz);
			var path = find(bot, goal, searchPace);
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < path.getPoints().size(); i++) {
				moves.add(hinted.getMove(i));
			}
			walk = start(bot, w -> {
				w.setPace(walkPace);
				w.follow(path);
			});
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> {
				var end = bot.player().getLocation();
				double lowest = Math.min(end.getY(), w.locations.stream().mapToDouble(Location::getY).min().orElse(0));
				return new GapRun(w.phases(), lowest - FEET_Y, end, end.getBlockZ() - structure.cz,
						horizontalDistance(end, goal), moves);
			});
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotClearsFlatGapsOfOneToThreeBlocksAndATwoBlockGapUp() throws Exception {
		for (int gap = 1; gap <= 3; gap++) {
			int width = gap;
			var run = gapWalk(s -> PathFinderIT.gapLane(s, width, false), -8, FEET_Y, 8, Pace.FASTEST, Pace.FASTEST,
					false);
			assertGapCleared(run, gap + "-block gap", FEET_Y);
		}
		var up = gapWalk(s -> PathFinderIT.gapLane(s, 2, true), -8, FEET_Y + 1, 8, Pace.FASTEST, Pace.FASTEST, false);
		assertGapCleared(up, "2-block gap up", FEET_Y + 1);
		var walked = gapWalk(s -> PathFinderIT.gapLane(s, 1, false), -8, FEET_Y, 8, Pace.WALK, Pace.WALK, false);
		assertGapCleared(walked, "1-block gap at walking pace", FEET_Y);
	}

	/**
	 * Asserts the bot jumped, arrived on the goal's level near it, and its feet
	 * never went below the lower of the take-off's and the goal's levels.
	 */
	private static void assertGapCleared(GapRun run, String what, int goalY) {
		// Story 7.16's P2: every flight costs its measured 11 ticks whatever its
		// length, so a narrow gap may be crossed on the corner-cutting diagonal
		// that also saves steps: GAP_JUMP or PARKOUR, the lane is hopped.
		assertTrue(run.moves().stream().anyMatch(m -> m == PathMove.GAP_JUMP || m == PathMove.PARKOUR),
				what + ": the path does not jump: " + run.moves());
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), what + ": not arrived: " + run);
		int lowest = Math.min(FEET_Y, goalY) - FEET_Y;
		assertTrue(run.lowestFeet() >= lowest - 0.01, what + ": fell " + (run.lowestFeet() - lowest)
				+ " below the lowest allowed level (the lower of the take-off's and the landing's), " + run);
		assertTrue(run.toGoal() <= 1, what + ": ended at " + run.end());
		assertEquals(goalY, run.end().getBlockY(), what + ": ended at " + run.end());
	}

	// Story 7.12: lower landings, standing starts and turns onto the take-off.

	@Test
	void theBotClearsGapsOntoLowerLandings() throws Exception {
		for (int gap = 1; gap <= 3; gap++) {
			for (int drop = 1; drop <= 3; drop++) {
				int width = gap;
				int rise = -drop;
				var run = gapWalk(s -> PathFinderIT.gapLane(s, width, rise), -8, FEET_Y - drop, 8, Pace.FASTEST,
						Pace.FASTEST, false);
				assertGapCleared(run, gap + "-block gap " + drop + " down", FEET_Y - drop);
			}
		}
		var walked = gapWalk(s -> PathFinderIT.gapLane(s, 1, -1), -8, FEET_Y - 1, 8, Pace.WALK, Pace.WALK, false);
		assertGapCleared(walked, "1-block gap 1 down at walking pace", FEET_Y - 1);
	}

	@Test
	void theBotClearsTheWidestGapsFromAStandingStartOnTheTakeOff() throws Exception {
		var flat = gapWalk(s -> PathFinderIT.gapLane(s, 3, false), -1, FEET_Y, 8, Pace.FASTEST, Pace.FASTEST, false);
		assertGapCleared(flat, "3-block gap from a standing start", FEET_Y);
		var up = gapWalk(s -> PathFinderIT.gapLane(s, 2, true), -1, FEET_Y + 1, 8, Pace.FASTEST, Pace.FASTEST, false);
		assertGapCleared(up, "2-block gap up from a standing start", FEET_Y + 1);
	}

	@Test
	void theBotClearsTheWidestGapsRightAfterATurnOntoTheTakeOff() throws Exception {
		var flat = gapWalk(s -> PathFinderIT.turnLane(s, 3, false), -8, -1, FEET_Y, 8, Pace.FASTEST, Pace.FASTEST,
				false);
		assertGapCleared(flat, "3-block gap after a turn", FEET_Y);
		var up = gapWalk(s -> PathFinderIT.turnLane(s, 2, true), -8, -1, FEET_Y + 1, 8, Pace.FASTEST, Pace.FASTEST,
				false);
		assertGapCleared(up, "2-block gap up after a turn", FEET_Y + 1);
	}

	@Test
	void theFastestPaceJumpsATrenchRatherThanGoRound() throws Exception {
		var run = gapWalk(PathFinderIT::trench, -5, FEET_Y, 5, Pace.FASTEST, Pace.FASTEST, false);
		assertEquals(PathMove.GAP_JUMP, run.moves().get(5), "the path does not jump the trench: " + run.moves());
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertTrue(run.lowestFeet() >= -0.01, "fell " + run.lowestFeet() + " into the trench");
	}

	@Test
	void aBotThatCannotSprintForAGapStopsOnTheTakeOff() throws Exception {
		// Hungry at the fastest pace, then fed at walking pace on a path searched
		// at the fastest pace.
		var hungry = gapWalk(s -> PathFinderIT.gapLane(s, 2, false), -8, FEET_Y, 8, Pace.FASTEST, Pace.FASTEST, true);
		var walking = gapWalk(s -> PathFinderIT.gapLane(s, 2, false), -8, FEET_Y, 8, Pace.FASTEST, Pace.WALK, false);
		for (var run : List.of(hungry, walking)) {
			assertTrue(run.moves().contains(PathMove.GAP_JUMP), "the path does not jump: " + run.moves());
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), run.phases(), "not stuck: " + run);
			assertTrue(run.lowestFeet() >= -0.01, "fell " + run.lowestFeet() + " below the take-off level");
			assertEquals(FEET_Y, run.end().getBlockY(), "not on the take-off: " + run.end());
			assertEquals(-1, run.endDz(), "not stopped on the take-off: " + run.end());
		}
	}

	// Story 7.5: any-angle lines.

	/** Room corners, relative to the centre column: a 12 x 5 diagonal. */
	private static final int ROOM_FROM_DX = -6;

	private static final int ROOM_FROM_DZ = -3;

	private static final int ROOM_TO_DX = 6;

	private static final int ROOM_TO_DZ = 2;

	/**
	 * @param offsets
	 *            per tick, the bot's horizontal distance to the straight line from
	 *            the start to the goal
	 * @param walked
	 *            the horizontal distance the bot covered
	 * @param highestFeet
	 *            the highest the bot's feet went above the start's feet level
	 */
	private record RoomRun(List<WalkStatus> phases, List<Point> feet, List<Double> offsets, double walked,
			double highestFeet, boolean sprinted, Location end, double toGoal) {

		double maxOffset() {
			return offsets.stream().mapToDouble(Double::doubleValue).max().orElse(0);
		}
	}

	/** @return the horizontal distance from {@code p} to the segment from a to b */
	private static double offset(Location p, Location a, Location b) {
		double dx = b.getX() - a.getX();
		double dz = b.getZ() - a.getZ();
		double t = Math.clamp(((p.getX() - a.getX()) * dx + (p.getZ() - a.getZ()) * dz) / (dx * dx + dz * dz), 0, 1);
		return Math.hypot(p.getX() - (a.getX() + t * dx), p.getZ() - (a.getZ() + t * dz));
	}

	/**
	 * Builds the platform and {@code build}, spawns the bot at the room's first
	 * corner and walks it to the other, at feet level {@code goalY}, with
	 * {@code walkTo} under {@code rule} at {@code pace}; {@code before} runs at
	 * each tick before the walker. Asserts no {@code PlayerFailMoveEvent}.
	 */
	private static RoomRun roomWalk(Consumer<Structure> build, int goalY, Pace pace, PathRule rule,
			Consumer<Walk> before) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				build.accept(structure);
				return null;
			});
			var bot = spawn(roster, structure, ROOM_FROM_DX, ROOM_FROM_DZ);
			register(events);
			var start = at(structure, ROOM_FROM_DX, FEET_Y, ROOM_FROM_DZ);
			var goal = at(structure, ROOM_TO_DX, goalY, ROOM_TO_DZ);
			var finder = instantFinder();
			walk = start(bot, w -> {
				w.setPace(pace);
				w.walkTo(goal, finder, rule);
			}, before);
			awaitDone(walk);
			var w = walk;
			var run = PaperServer.onMain(() -> {
				var offsets = new ArrayList<Double>();
				double walked = 0;
				for (int i = 0; i < w.locations.size(); i++) {
					var location = w.locations.get(i);
					offsets.add(offset(location, start, goal));
					if (i > 0) {
						walked += horizontalDistance(location, w.locations.get(i - 1));
					}
				}
				var end = bot.player().getLocation();
				return new RoomRun(w.phases(), List.copyOf(w.feet), offsets, walked,
						w.locations.stream().mapToDouble(l -> l.getY() - FEET_Y).max().orElse(0),
						w.sprinting.contains(true), end, horizontalDistance(end, goal));
			});
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	private static final double EUCLIDEAN = Math.hypot(ROOM_TO_DX - ROOM_FROM_DX, ROOM_TO_DZ - ROOM_FROM_DZ);

	private static void assertStraight(RoomRun run, String what) {
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), what + ": not arrived: " + run);
		assertTrue(run.toGoal() <= 0.5, what + ": arrived away from the goal: " + run.end());
		assertTrue(run.maxOffset() <= 0.5, what + ": strayed " + run.maxOffset() + " from the line: " + run.feet());
		assertTrue(run.walked() <= EUCLIDEAN * 1.05,
				what + ": walked " + run.walked() + " blocks for " + EUCLIDEAN + " straight");
	}

	@Test
	void anOpenRoomIsCrossedInAStraightLine() throws Exception {
		var walked = roomWalk(s -> {
		}, FEET_Y, Pace.WALK, PathRule.ANY, w -> {
		});
		assertStraight(walked, "walking");
		assertTrue(walked.highestFeet() < JUMPED, "jumped while walking: " + walked.highestFeet());
		var fastest = roomWalk(s -> {
		}, FEET_Y, Pace.FASTEST, PathRule.ANY, w -> {
		});
		assertStraight(fastest, "fastest");
		assertTrue(fastest.highestFeet() > 1, "never sprint-jumped along the line: " + fastest.highestFeet());
		assertTrue(fastest.sprinted(), "the server never had the bot sprinting");
	}

	@Test
	void aRiseAcrossTheLineIsJumpedOnTheLine() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			// One level up from dx 1 on.
			var run = roomWalk(s -> s.fill(1, FEET_Y, -10, 10, FEET_Y, 10), FEET_Y + 1, pace, PathRule.ANY, w -> {
			});
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), pace + ": not arrived: " + run);
			assertTrue(run.toGoal() <= 0.5, pace + ": arrived away from the goal: " + run.end());
			assertEquals(FEET_Y + 1, run.end().getBlockY(), pace + ": not up the rise: " + run.end());
			assertTrue(run.maxOffset() <= 0.5, pace + ": strayed " + run.maxOffset() + " from the line: " + run.feet());
		}
	}

	@Test
	void aForbiddenBoxBetweenTheCornersIsWalkedRound() throws Exception {
		var structure = structure();
		RoomRun run;
		int minX = structure.cx - 2;
		int maxX = structure.cx + 2;
		int minZ = structure.cz - 4;
		int maxZ = structure.cz + 3;
		try {
			PathRule rule = (view, x, y, z) -> x < minX || x > maxX || z < minZ || z > maxZ;
			run = roomWalk(s -> {
			}, FEET_Y, Pace.WALK, rule, w -> {
			});
		} finally {
			clear(structure);
		}
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertTrue(run.toGoal() <= 0.5, "arrived away from the goal: " + run.end());
		var inside = run.feet().stream().filter(p -> p.x() >= minX && p.x() <= maxX && p.z() >= minZ && p.z() <= maxZ)
				.toList();
		assertEquals(List.of(), inside, "entered the forbidden box: " + run.feet());
	}

	@Test
	void carpetsOverTripwireBetweenTheCornersAreWalkedRound() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var run = roomWalk(s -> {
				for (int dz = -3; dz <= 2; dz++) {
					place(s, 0, FEET_Y, dz, Material.TRIPWIRE.createBlockData());
					place(s, 0, FEET_Y + 1, dz, Material.WHITE_CARPET.createBlockData());
				}
			}, FEET_Y, pace, PathRule.ANY, w -> {
			});
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
			var structure = structure();
			try {
				assertEquals(List.of(), run.feet().stream()
						.filter(p -> p.x() == structure.cx && Math.abs(2 * (p.z() - structure.cz) + 1) <= 5).toList(),
						pace + " went under the carpets: " + run.feet());
			} finally {
				clear(structure);
			}
		}
	}

	@Test
	void aBotKnockedOffItsLineGetsBackToItsPath() throws Exception {
		// Sideways to the line, 15 ticks into the walk.
		var push = new Vector(-ROOM_TO_DZ + ROOM_FROM_DZ, 0, ROOM_TO_DX - ROOM_FROM_DX).normalize().multiply(0.8);
		var walking = new int[1];
		var run = roomWalk(s -> {
		}, FEET_Y, Pace.WALK, PathRule.ANY, w -> {
			if (!w.hadPath.isEmpty() && w.hadPath.getLast() && ++walking[0] == 15) {
				w.bot.player().setVelocity(push);
			}
		});
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertTrue(run.toGoal() <= 0.5, "arrived away from the goal: " + run.end());
		assertTrue(walking[0] >= 15, "the push tick was never reached: " + walking[0]);
		assertTrue(run.maxOffset() > PathWalker.LINE_MARGIN, "the push did not move the bot off its line: " + run);
	}

	@Test
	void theBotHopsTheHoleBesideTheLineAndWalksRoundAPillarOnIt() throws Exception {
		// The straight line runs through (0, 0) and passes 0.7 block from the hole at
		// (-3, -1); the 3-high pillar on the line forces the way round. Story 7.16's P2
		// prices every move by its measured travel time and lets the faster win: the
		// (2,1) diagonal that flies the lone hole costs its 11-tick flight plus a cut
		// corner — 1.236 cells of demand, inside the 1.85 a walking jump reaches — and
		// beats the walked L (14.03 against 14.07). The server made that hop: the body
		// crosses only the pit's corner, so its feet never drop below the deck. The
		// hole is hopped, not walked round; what must never happen is falling into it.
		var run = roomWalk(s -> {
			s.world.getBlockAt(s.cx - 3, FLOOR_Y, s.cz - 1).setType(Material.AIR, false);
			s.fill(0, FEET_Y, 0, 0, FEET_Y + 2, 0);
		}, FEET_Y, Pace.WALK, PathRule.ANY, w -> {
		});
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertTrue(run.toGoal() <= 0.5, "arrived away from the goal: " + run.end());
		// Hopping across is allowed; a tick whose feet block sits in the hole below the
		// deck is the bot falling in. roomWalk has already failed on any
		// PlayerFailMoveEvent.
		var structure = structure();
		try {
			var fellIn = run.feet().stream()
					.filter(p -> p.x() == structure.cx - 3 && p.z() == structure.cz - 1 && p.y() < FEET_Y).toList();
			assertEquals(List.of(), fellIn, "fell into the hole it should hop: " + run.feet());
		} finally {
			clear(structure);
		}
	}

	// Story 7.8: blocks read by their collision shape, and the body's step height.

	/** A walk along the corridor: what the walker reported and the server saw. */
	private record CorridorRun(List<WalkStatus> phases, List<Point> feet, List<Location> locations, int jumps,
			Location end) {

		double lowestFeet() {
			return locations.stream().mapToDouble(Location::getY).min().orElse(Double.NaN);
		}
	}

	/** Sets a block relative to the centre column, cleared with the structure. */
	private static void place(Structure structure, int dx, int y, int dz, BlockData data) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setBlockData(data, false);
		structure.placed.add(block);
	}

	/**
	 * Builds the platform, a 3-wide corridor along z between 3-high walls at dx -2
	 * and 2, and {@code build}; spawns the bot at dz -8 with {@code stepHeight} and
	 * walks it at walking pace to each goal in turn (dz, feet y pairs). Asserts no
	 * {@code PlayerFailMoveEvent} and that every walk arrives.
	 */
	private static List<CorridorRun> corridorWalk(Consumer<Structure> build, double stepHeight, int... goals)
			throws Exception {
		var roster = roster();
		var structure = structure();
		var runs = new ArrayList<CorridorRun>();
		Bot bot = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-2, FEET_Y, -9, -2, FEET_Y + 2, 9);
				structure.fill(2, FEET_Y, -9, 2, FEET_Y + 2, 9);
				build.accept(structure);
				return null;
			});
			bot = spawn(roster, structure, 0, -8);
			var b = bot;
			PaperServer.onMain(() -> {
				b.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(stepHeight);
				return null;
			});
			for (int i = 0; i < goals.length; i += 2) {
				var events = new MoveEvents(NAME);
				Walk walk = null;
				try {
					register(events);
					var goal = at(structure, 0, goals[i + 1], goals[i]);
					var finder = instantFinder();
					walk = start(bot, w -> w.walkTo(goal, finder, PathRule.ANY));
					awaitDone(walk);
					var w = walk;
					var run = PaperServer.onMain(() -> new CorridorRun(w.phases(), List.copyOf(w.feet),
							List.copyOf(w.locations), events.jumps.size(), b.player().getLocation()));
					assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired: " + run.feet());
					assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
							"not arrived at dz " + goals[i] + ": " + run.feet());
					assertTrue(horizontalDistance(run.end(), goal) <= 0.5, "arrived away from the goal: " + run.end());
					runs.add(run);
				} finally {
					PaperServer.onMain(() -> {
						HandlerList.unregisterAll(events);
						return null;
					});
					if (walk != null) {
						BotDriver.stop(List.of(walk));
					}
				}
			}
			return runs;
		} finally {
			if (bot != null) {
				var b = bot;
				PaperServer.onMain(() -> {
					var attribute = b.player().getAttribute(Attribute.STEP_HEIGHT);
					attribute.setBaseValue(attribute.getDefaultValue());
					return null;
				});
			}
			cleanUp(roster, structure);
		}
	}

	@Test
	void thinBlocksInACorridorAreWalkedRound() throws Exception {
		// Two-high end rods at dz -3, a two-high chain at dz 0, a pane post at dz 3,
		// all in the corridor's middle column.
		var runs = corridorWalk(s -> {
			for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
				place(s, 0, y, -3, Material.END_ROD.createBlockData());
				place(s, 0, y, 0, Material.IRON_CHAIN.createBlockData());
			}
			place(s, 0, FEET_Y, 3, Material.GLASS_PANE.createBlockData());
		}, AStarPathFinder.VANILLA_STEP_HEIGHT, 7, FEET_Y);
		var structure = structure();
		try {
			// The rods, the chain and the pane are posts (Story 7.16 and Posts 2): the
			// body may pass them beside, so only its box is checked against their
			// collision boxes.
			var thin = PaperServer.onMain(() -> {
				var boxes = new ArrayList<BoundingBox>();
				for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
					boxes.addAll(collisionBoxes(structure, 0, y, -3));
					boxes.addAll(collisionBoxes(structure, 0, y, 0));
				}
				boxes.addAll(collisionBoxes(structure, 0, FEET_Y, 3));
				return boxes;
			});
			for (var location : runs.getFirst().locations()) {
				var body = bodyBox(location);
				assertTrue(thin.stream().noneMatch(body::overlaps), "the body met a post at " + location);
			}
		} finally {
			clear(structure);
		}
	}

	@Test
	void aTrapdoorFloorIsWalkedOnAndAcross() throws Exception {
		// Closed bottom trapdoors instead of the floor, over the void, from dz -1 to 1.
		var runs = corridorWalk(s -> {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					place(s, dx, FLOOR_Y, dz, Material.OAK_TRAPDOOR.createBlockData());
				}
			}
		}, AStarPathFinder.VANILLA_STEP_HEIGHT, 0, FEET_Y, 7, FEET_Y);
		assertEquals(FLOOR_Y + 0.1875, runs.getFirst().end().getY(), 1e-3, "not on the trapdoors");
		assertTrue(runs.get(1).lowestFeet() >= FLOOR_Y + 0.18, "fell through: " + runs.get(1).lowestFeet());
	}

	@Test
	void aSlabFloorIsWalkedUpWithNoJump() throws Exception {
		// Bottom slabs on the floor from dz -1 to 1.
		var runs = corridorWalk(s -> {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					place(s, dx, FEET_Y, dz, Material.STONE_SLAB.createBlockData());
				}
			}
		}, AStarPathFinder.VANILLA_STEP_HEIGHT, 0, FEET_Y + 1, 7, FEET_Y);
		assertEquals(FEET_Y + 0.5, runs.getFirst().end().getY(), 1e-3, "not on the slabs");
		assertEquals(0, runs.getFirst().jumps(), "jumped onto a slab");
		assertEquals(0, runs.get(1).jumps(), "jumped across the slabs");
	}

	@Test
	void aFullBlockStepIsWalkedUpWithinTheStepHeightAndJumpedAbove() throws Exception {
		// The corridor's floor one block up from dz 0 on.
		Consumer<Structure> step = s -> s.fill(-1, FEET_Y, 0, 1, FEET_Y, 9);
		var tall = corridorWalk(step, 1.1, 6, FEET_Y + 1).getFirst();
		assertEquals(0, tall.jumps(), "jumped a step within the step height");
		var vanilla = corridorWalk(step, AStarPathFinder.VANILLA_STEP_HEIGHT, 6, FEET_Y + 1).getFirst();
		assertTrue(vanilla.jumps() >= 1, "walked up a full block at the vanilla step height");
	}

	/** The corridor narrowed to {@code block} at dz 0, a level up from dz 1 on. */
	private static Consumer<Structure> stepOver(BlockData block, boolean carpeted) {
		return s -> {
			s.fill(-1, FEET_Y, 0, -1, FEET_Y + 2, 0).fill(1, FEET_Y, 0, 1, FEET_Y + 2, 0).fill(-1, FEET_Y, 1, 1, FEET_Y,
					9);
			place(s, 0, FEET_Y, 0, block);
			if (carpeted) {
				place(s, 0, FEET_Y + 1, 0, Material.WHITE_CARPET.createBlockData());
			}
		};
	}

	@Test
	void aPanelsTopIsClimbedWhereTheFloorUnderItIsOpenToo() throws Exception {
		for (var facing : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
			var trapdoor = (TrapDoor) Material.OAK_TRAPDOOR.createBlockData();
			trapdoor.setFacing(facing);
			trapdoor.setOpen(true);
			var tall = corridorWalk(stepOver(trapdoor, false), 1.1, 6, FEET_Y + 1).getFirst();
			assertEquals(0, tall.jumps(), "jumped onto a trapdoor facing " + facing);
			var vanilla = corridorWalk(stepOver(trapdoor, false), AStarPathFinder.VANILLA_STEP_HEIGHT, 6, FEET_Y + 1)
					.getFirst();
			assertEquals(1, vanilla.jumps(), "not jumped onto a trapdoor facing " + facing);
		}
	}

	@Test
	void aCarpetOnScaffoldingIsWalkedOver() throws Exception {
		var scaffolding = (Scaffolding) Material.SCAFFOLDING.createBlockData();
		scaffolding.setBottom(false);
		for (double step : new double[]{1.1, AStarPathFinder.VANILLA_STEP_HEIGHT}) {
			corridorWalk(stepOver(scaffolding, true), step, 6, FEET_Y + 1);
		}
	}

	// Story 7.9: sneak-height gaps.

	/**
	 * A walk through the slab corridor: the path's moves and points (relative to
	 * the centre column), the walker's phases, the sneak toggles the server saw,
	 * and where the bot stood a few ticks after it.
	 */
	private record SneakRun(List<WalkStatus> phases, List<PathMove> moves, List<Point> points, List<Point> feet,
			List<Boolean> toggles, boolean sneakingAtEnd, double toGoal) {
	}

	/**
	 * Builds the platform, a 1-wide corridor along z between 3-high walls at dx -1
	 * and 1, closed at dz -9 and 9 (no way round), and top slabs in its head blocks
	 * from dz -1 to 1, or, when {@code slabFloor}, a bottom-slab floor along it
	 * with full blocks one level up from dz -1 to 1; spawns the bot at dz -8, finds
	 * a path to dz 8 (on the slabs when {@code slabFloor}) at {@code pace} and
	 * follows it at that pace, without its hints when {@code plain}. Asserts no
	 * {@code PlayerFailMoveEvent}.
	 */
	private static SneakRun sneakWalk(Pace pace, boolean plain, boolean slabFloor) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-1, FEET_Y, -9, -1, FEET_Y + 2, 9);
				structure.fill(1, FEET_Y, -9, 1, FEET_Y + 2, 9);
				structure.fill(0, FEET_Y, -9, 0, FEET_Y + 2, -9);
				structure.fill(0, FEET_Y, 9, 0, FEET_Y + 2, 9);
				if (slabFloor) {
					for (int dz = -8; dz <= 8; dz++) {
						place(structure, 0, FEET_Y, dz, Material.STONE_SLAB.createBlockData());
					}
					structure.fill(0, FEET_Y + 2, -1, 0, FEET_Y + 2, 1);
				} else {
					for (int dz = -1; dz <= 1; dz++) {
						place(structure, 0, FEET_Y + 1, dz, Bukkit.createBlockData("minecraft:stone_slab[type=top]"));
					}
				}
				return null;
			});
			int level = slabFloor ? FEET_Y + 1 : FEET_Y;
			var bot = PaperServer.onMain(() -> roster.spawn(NAME, at(structure, 0, level, -8)));
			PaperServer.awaitTicks(10);
			register(events);
			var goal = at(structure, 0, level, 8);
			var path = find(bot, goal, pace);
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var moves = new ArrayList<PathMove>();
			var points = new ArrayList<Point>();
			for (int i = 0; i < path.getPoints().size(); i++) {
				moves.add(hinted.getMove(i));
				var point = Point.of(path.getPoints().get(i));
				points.add(new Point(point.x() - structure.cx, point.y(), point.z() - structure.cz));
			}
			walk = start(bot, w -> {
				w.setPace(pace);
				w.follow(plain ? Plain.of(path) : path);
			});
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> {
				var feet = w.feet.stream().map(p -> new Point(p.x() - structure.cx, p.y(), p.z() - structure.cz))
						.toList();
				return new SneakRun(w.phases(), moves, points, feet, List.copyOf(events.sneaks),
						bot.player().isSneaking(), horizontalDistance(bot.player().getLocation(), goal));
			});
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired: " + run.feet());
			return run;
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotSneaksUnderASlabCeiling() throws Exception {
		for (boolean plain : new boolean[]{false, true}) {
			assertSneakedThrough(sneakWalk(Pace.FASTEST, plain, false), plain ? "plain path" : "hinted path", FEET_Y);
		}
	}

	@Test
	void theBotSneaksOverASlabFloorUnderFullBlocks() throws Exception {
		for (boolean plain : new boolean[]{false, true}) {
			assertSneakedThrough(sneakWalk(Pace.FASTEST, plain, true), plain ? "plain path" : "hinted path",
					FEET_Y + 1);
		}
	}

	/**
	 * Asserts the path sneaks through dz -1 to 1 at feet level {@code pointY}, and
	 * the bot went through them, arrived with no stuck, sneaked, and stood at the
	 * goal.
	 */
	private static void assertSneakedThrough(SneakRun run, String what, int pointY) {
		for (int dz = -1; dz <= 1; dz++) {
			int i = run.points().indexOf(new Point(0, pointY, dz));
			assertTrue(i > 0, what + ": not through the gap at dz " + dz + ": " + run.points());
			assertEquals(PathMove.SNEAK, run.moves().get(i), what + ": " + run.moves());
			assertTrue(run.feet().contains(new Point(0, FEET_Y, dz)),
					what + ": not through dz " + dz + ": " + run.feet());
		}
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), what + ": not arrived: " + run);
		assertTrue(run.toggles().contains(true), what + ": never sneaked: " + run.toggles());
		assertFalse(run.sneakingAtEnd(), what + ": still sneaking at the goal: " + run.toggles());
		assertTrue(run.toGoal() <= 1, what + ": ended " + run.toGoal() + " from the goal");
	}

	// Story 7.18: thin posts.

	/** Ledge feet level: 4 above the platform. */
	private static final int LEDGE_Y = FEET_Y + 4;

	/**
	 * The ledges of the post walk, relative to the centre column: start, posts,
	 * end.
	 */
	private static final int LEDGE_FROM = -6;

	private static final int LEDGE_TO = 6;

	private static final int[] POST_DX = {-3, 0, 2, 4};

	/**
	 * A 1-wide stone ledge {@code LEDGE_TO - LEDGE_FROM + 1} blocks long, feet 4
	 * above the platform, its floor at {@code LEDGE_Y - 1}: a stone wall along it
	 * one block north, from the ledge's feet to 2 above, air south. A cobblestone
	 * wall {@code [up=true,north=low]} 2 high 3 in from the start, a cobblestone
	 * wall {@code [up=true]} 2 high 6 in, oak fences (no connections) 2 high 8 and
	 * 10 in, all placed without physics so their states stay. Searches a path along
	 * the ledge from its start to its end at {@code pace}, spawns the bot on the
	 * start and follows it at that pace. Asserts the path passes the post cells,
	 * the walk arrives with no stuck and no {@code PlayerFailMoveEvent}, the bot
	 * never fell below the ledge and its health is unchanged, and on no recorded
	 * tick does the body box (centre ±0.3, feet to feet + 1.8) intersect a post
	 * block's collision box.
	 */
	private static void postLedgeWalk(Pace pace) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var posts = new ArrayList<Block>();
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				// A Camion post: up, and a low arm to the north, the building's side.
				var armed = (Wall) Bukkit.createBlockData(Material.COBBLESTONE_WALL);
				armed.setHeight(BlockFace.NORTH, Wall.Height.LOW);
				// A lone post: up, no arm.
				var tall = Bukkit.createBlockData(Material.COBBLESTONE_WALL);
				// A fence: no connections, its post column only.
				var fence = Bukkit.createBlockData(Material.OAK_FENCE);
				structure.platform();
				structure.fill(LEDGE_FROM, LEDGE_Y - 1, 0, LEDGE_TO, LEDGE_Y - 1, 0);
				structure.fill(LEDGE_FROM, LEDGE_Y, -1, LEDGE_TO, LEDGE_Y + 2, -1);
				for (int dx : POST_DX) {
					var data = dx == POST_DX[0] ? armed : dx == POST_DX[1] ? tall : fence;
					for (int dy = 0; dy <= 1; dy++) {
						place(structure, dx, LEDGE_Y + dy, 0, data);
						posts.add(structure.world.getBlockAt(structure.cx + dx, LEDGE_Y + dy, structure.cz));
					}
				}
				return null;
			});
			var start = at(structure, LEDGE_FROM, LEDGE_Y, 0);
			var goal = at(structure, LEDGE_TO, LEDGE_Y, 0);
			// Searched before the bot exists, so the path cannot depend on how long the
			// search takes to run.
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), pace + ": no path past the posts: " + path.getPoints());
			var points = path.getPoints().stream().map(Point::of).toList();
			for (int dx : POST_DX) {
				assertTrue(points.contains(new Point(structure.cx + dx, LEDGE_Y, structure.cz)),
						pace + ": the path does not pass the post at dx " + dx + ": " + points);
			}
			register(events);
			// Spawned, its health read and its walk ordered in one main-thread step.
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					pace + ": not a clean walk: " + run.phases() + ", feet " + run.feet());
			var locations = PaperServer.onMain(() -> List.copyOf(w.locations));
			assertTrue(locations.stream().mapToDouble(Location::getY).min().orElseThrow() >= LEDGE_Y - 0.01,
					pace + ": fell off the ledge: " + locations);
			assertEquals(List.of(), List.copyOf(events.fails), pace + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					pace + ": health changed");
			var touched = PaperServer.onMain(() -> {
				var boxes = posts.stream().map(Block::getBoundingBox).toList();
				return locations.stream().filter(l -> {
					var body = new BoundingBox(l.getX() - 0.3, l.getY(), l.getZ() - 0.3, l.getX() + 0.3, l.getY() + 1.8,
							l.getZ() + 0.3);
					return boxes.stream().anyMatch(body::overlaps);
				}).toList();
			});
			assertEquals(List.of(), touched, pace + ": body box intersected a post block");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotWalksPastThinPostsOnALedge() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			postLedgeWalk(pace);
		}
	}

	/** A connected north-south glass pane: its north and south faces set. */
	private static BlockData paneData() {
		return Material.WHITE_STAINED_GLASS_PANE.createBlockData(d -> {
			var panes = (MultipleFacing) d;
			panes.setFace(BlockFace.NORTH, true);
			panes.setFace(BlockFace.SOUTH, true);
		});
	}

	/**
	 * The collision boxes of the block at {@code (dx, y, dz)} relative to the
	 * centre column, in world coordinates. Read on the main thread.
	 */
	private static List<BoundingBox> collisionBoxes(Structure structure, int dx, int y, int dz) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		var shape = block.getBlockData().getCollisionShape(new Location(structure.world, 0, 0, 0));
		return shape.getBoundingBoxes().stream().map(box -> box.clone().shift(block.getX(), block.getY(), block.getZ()))
				.toList();
	}

	/**
	 * The box a bot's body fills at a feet location, as {@link #postLedgeWalk}
	 * checks it.
	 */
	private static BoundingBox bodyBox(Location feet) {
		return new BoundingBox(feet.getX() - 0.3, feet.getY(), feet.getZ() - 0.3, feet.getX() + 0.3, feet.getY() + 1.8,
				feet.getZ() + 0.3);
	}

	/**
	 * A 1-wide stone ledge along z at dx 0, feet {@code LEDGE_Y} above the
	 * platform, a stone wall 3 high along its west side and air to the east.
	 * Connected glass panes, 2 high, stand on the ledge from dz -3 to 2: the bot
	 * walks the strip along z, leaning east past the panes, and never on them.
	 * Searches a path along the ledge at {@code pace}, spawns the bot on its start
	 * and follows it. Asserts the path runs through the strip, the walk arrives
	 * clean with no fall, no {@code PlayerFailMoveEvent} and no health change, and
	 * on no recorded tick does the body box intersect a pane's collision box.
	 */
	private static void paneStripWalk(Pace pace) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(0, LEDGE_Y - 1, LEDGE_FROM, 0, LEDGE_Y - 1, LEDGE_TO);
				structure.fill(-1, LEDGE_Y, LEDGE_FROM, -1, LEDGE_Y + 2, LEDGE_TO);
				for (int dz = -3; dz <= 2; dz++) {
					for (int dy = 0; dy <= 1; dy++) {
						place(structure, 0, LEDGE_Y + dy, dz, paneData());
					}
				}
				return null;
			});
			var start = at(structure, 0, LEDGE_Y, LEDGE_FROM);
			var goal = at(structure, 0, LEDGE_Y, LEDGE_TO);
			// Searched before the bot exists, so the path cannot depend on how long the
			// search takes to run.
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), pace + ": no path along the panes: " + path.getPoints());
			var points = path.getPoints().stream().map(Point::of).toList();
			for (int dz = -3; dz <= 2; dz++) {
				assertTrue(points.contains(new Point(structure.cx, LEDGE_Y, structure.cz + dz)),
						pace + ": the path does not pass the pane at dz " + dz + ": " + points);
			}
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					pace + ": not a clean walk: " + run.phases() + ", feet " + run.feet());
			var locations = PaperServer.onMain(() -> List.copyOf(w.locations));
			assertTrue(locations.stream().mapToDouble(Location::getY).min().orElseThrow() >= LEDGE_Y - 0.01,
					pace + ": fell off the ledge: " + locations);
			assertEquals(List.of(), List.copyOf(events.fails), pace + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					pace + ": health changed");
			var panes = PaperServer.onMain(() -> {
				var boxes = new ArrayList<BoundingBox>();
				for (int dz = -3; dz <= 2; dz++) {
					for (int dy = 0; dy <= 1; dy++) {
						boxes.addAll(collisionBoxes(structure, 0, LEDGE_Y + dy, dz));
					}
				}
				return boxes;
			});
			var touched = locations.stream().filter(l -> {
				var body = bodyBox(l);
				return panes.stream().anyMatch(body::overlaps);
			}).toList();
			assertEquals(List.of(), touched, pace + ": body box intersected a pane");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotWalksAlongAGlassPaneStrip() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			paneStripWalk(pace);
		}
	}

	// Story 7.14: climbing. A bot walks into a column of ladders or vines against a
	// wall, presses into it up to the wall top, and back down its path's own
	// descent, sliding without a jump or a fall. A bot standing at the foot of a
	// column, feet inside the climb, starts its climb from the ground the same way.

	/**
	 * A 5-high stone wall along dz 0 (x -3 to 3, {@code FEET_Y} to
	 * {@code FEET_Y + 4}) with a 5-cell column of the given climbable block against
	 * it at (0, {@code FEET_Y..+4}, -1): up, a bot spawned on the floor at dz -5 is
	 * walked to the wall top at (0, {@code FEET_Y + 5}, 0) over a path entered at
	 * the column's foot; down, a bot spawned on the wall top is walked back to the
	 * floor at dz -5, taking the column's top cells and, since Story 7.15, dropping
	 * the rest of the way. With {@code atFoot} (an ascent) the bot is instead
	 * spawned <em>in</em> the column's foot cell, standing on the floor under it
	 * with its feet in the climb, and climbed from there. Both along the A* path of
	 * {@code pace}. Asserts a clean walk (phases {@code WALKING, ARRIVED}), that
	 * the bot's feet passed every column level on the way, that it arrived at the
	 * goal, and that it took no {@code PlayerFailMoveEvent} and no damage (it
	 * climbed, stepped off and landed, and never fell further than the search
	 * allows).
	 * <p>
	 * A press is steered, so an ascent's feet must be <em>in</em> the column. A
	 * descent releases every key, and a body that stepped into the column still
	 * moving off the wall carries on past it to the far side, then finds the climb
	 * again as it nears the floor. Driving a descent instead, pressing into the
	 * wall to hold the bot in the column, only makes it climb back up: a ladder's
	 * bot bounces between two levels until the walk gives it up as stuck. A descent
	 * is therefore required to pass each level only within a column of the climb.
	 */
	private static void climbWalk(String climbableBlock, boolean up, boolean atFoot, Pace pace) throws Exception {
		var where = climbableBlock + (atFoot ? " from the foot" : up ? " up" : " down") + " at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var data = Bukkit.createBlockData(climbableBlock);
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-3, FEET_Y, 0, 3, FEET_Y + 4, 0);
				for (int dy = 0; dy <= 4; dy++) {
					place(structure, 0, FEET_Y + dy, -1, data);
				}
				return null;
			});
			var start = atFoot
					? at(structure, 0, FEET_Y, -1)
					: up ? at(structure, 0, FEET_Y, -5) : at(structure, 0, FEET_Y + 5, 0);
			var goal = up ? at(structure, 0, FEET_Y + 5, 0) : at(structure, 0, FEET_Y, -5);
			// Searched from the spawn location before the bot exists, so the path cannot
			// depend on how long the search takes to run.
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the column is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			if (up) {
				for (int dy = 0; dy <= 4; dy++) {
					assertTrue(points.contains(new Point(structure.cx, FEET_Y + dy, structure.cz - 1)),
							where + ": the path misses column level " + dy + ": " + points);
				}
			} else {
				// Story 7.15's decision: two climbs cost more than the fall they save, so the
				// way down takes the rungs only off the wall top and leaves the column 3 levels
				// above the floor. The drop, not the slide, is what brings the body to the
				// ground, and the walker has to step off the rung and land.
				assertTrue(points.contains(new Point(structure.cx, FEET_Y + 4, structure.cz - 1)),
						where + ": the descent does not take the column: " + points);
				assertFalse(points.contains(new Point(structure.cx, FEET_Y, structure.cz - 1)),
						where + ": the descent still slides the whole column: " + points);
				assertTrue(moves.subList(1, moves.size()).contains(PathMove.DROP),
						where + ": the descent is not dropped: " + points + " " + moves);
			}
			register(events);
			// Spawned, its health read and its walk ordered in one main-thread step, so
			// physics cannot start before the walker. A foot start is the exception: the
			// bot is left to stand in the column's foot cell, with nothing driving it,
			// and only then ordered to climb.
			var health = new double[1];
			if (atFoot) {
				var spawned = PaperServer.onMain(() -> roster.spawn(NAME, start));
				PaperServer.awaitTicks(20);
				assertEquals(new Point(structure.cx, FEET_Y, structure.cz - 1),
						PaperServer.onMain(() -> Point.of(spawned.body().getLocation())), where + ": did not stand");
				health[0] = PaperServer.onMain(() -> spawned.player().getHealth());
				walk = start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			} else {
				walk = PaperServer.onMain(() -> {
					var spawned = roster.spawn(NAME, start);
					health[0] = spawned.player().getHealth();
					return start(spawned, w -> {
						w.setPace(pace);
						w.follow(path);
					});
				});
			}
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			int columnZ = structure.cz - 1;
			// A press is steered, a slide lets the body drift off the wall.
			int slack = up ? 0 : 1;
			for (int dy = 0; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream().anyMatch(
								p -> p.x() == structure.cx && p.y() == feetY && Math.abs(p.z() - columnZ) <= slack),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotClimbsALadderUpAndBackDown() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			climbWalk("minecraft:ladder[facing=north]", true, false, pace);
			climbWalk("minecraft:ladder[facing=north]", false, false, pace);
		}
	}

	@Test
	void theBotClimbsVinesUpAndBackDown() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			climbWalk("minecraft:vine[south=true]", true, false, pace);
			climbWalk("minecraft:vine[south=true]", false, false, pace);
		}
	}

	@Test
	void theBotClimbsFromWhereItStandsAtTheColumnFoot() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			climbWalk("minecraft:ladder[facing=north]", true, true, pace);
			climbWalk("minecraft:vine[south=true]", true, true, pace);
		}
	}

	/**
	 * A vine column on a wall whose top is capped by slabs leaving a body only 1.5
	 * blocks, and the wall's one exit around the corner: up the column, one cell
	 * sideways along the wall, a step up onto its top. The Camion's climb. A body
	 * aimed straight at the sideways cell lets go of the wall it was pressing, and
	 * a vine has no box of its own to hold it: it sinks out of the column and
	 * falls. Asserts the path turns the corner, the walk arrives with no stuck and
	 * no failed move, every column level and the sideways cell were stood in, and
	 * the bot took no fall damage.
	 */
	private static void cornerClimbWalk(Pace pace) throws Exception {
		var where = "corner climb at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var vine = Bukkit.createBlockData("minecraft:vine[west=true]");
			var slab = Bukkit.createBlockData("minecraft:stone_slab[type=top]");
			PaperServer.onMain(() -> {
				structure.platform();
				// The wall, dx -2, its top surface at FEET_Y + 5.
				structure.fill(-2, FEET_Y, 0, -2, FEET_Y + 4, 1);
				for (int dy = 0; dy <= 4; dy++) {
					place(structure, -1, FEET_Y + dy, 0, vine);
				}
				// The sideways vine at the wall's top level, dz 1, and the slabs closing
				// every other way out: over the climb column and over the wall's top.
				place(structure, -1, FEET_Y + 4, 1, vine);
				place(structure, -1, FEET_Y + 6, 0, slab);
				place(structure, -2, FEET_Y + 6, 0, slab);
				return null;
			});
			var start = at(structure, -1, FEET_Y, 0);
			var goal = at(structure, -2, FEET_Y + 5, 1);
			// Searched before the bot exists, as in climbWalk.
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the goal is not reachable: " + path.getPoints());
			assertTrue(
					path.getPoints().stream()
							.anyMatch(p -> p.getBlockX() == structure.cx - 1 && p.getBlockY() == FEET_Y + 4
									&& p.getBlockZ() == structure.cz + 1),
					where + ": the path does not turn the corner: " + path.getPoints());
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			for (int dy = 1; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx - 1 && p.y() == feetY && p.z() == structure.cz),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(
					run.feet().stream().anyMatch(
							p -> p.x() == structure.cx - 1 && p.y() == FEET_Y + 4 && p.z() == structure.cz + 1),
					where + ": the feet never reached the sideways vine: " + run.feet());
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": fell off the wall on the way");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotEdgesAlongTheWallToItsTopExit() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			cornerClimbWalk(pace);
		}
	}

	/**
	 * A wall along dz 0 whose top surface is {@code FEET_Y + 5} with a ladder
	 * column against it at (0, {@code FEET_Y + 1..+4}, -1) whose <em>lowest rung is
	 * a block over the floor</em>: the foot cell is the head block of a body
	 * standing on the floor beside it, so no walk reaches the column. The bot walks
	 * under the rung, jumps at it held into the wall, climbs the column and steps
	 * onto the wall top. Asserts the path takes the column at a CLIMB point, that
	 * the feet passed every column level, and a clean walk (phases
	 * {@code WALKING, ARRIVED}, no {@code PlayerFailMoveEvent}, no damage). The
	 * Hangar's ladder over its shaft and the Camion's under its roof both start
	 * this way.
	 */
	private static void rungOverFloorWalk(Pace pace) throws Exception {
		var where = "rung over the floor at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var ladder = Bukkit.createBlockData("minecraft:ladder[facing=north]");
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-3, FEET_Y, 0, 3, FEET_Y + 4, 0);
				for (int dy = 1; dy <= 4; dy++) {
					place(structure, 0, FEET_Y + dy, -1, ladder);
				}
				return null;
			});
			var start = at(structure, 0, FEET_Y, -5);
			var goal = at(structure, 0, FEET_Y + 5, 0);
			// Searched before the bot exists, as in climbWalk.
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the column is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			int foot = points.indexOf(new Point(structure.cx, FEET_Y + 1, structure.cz - 1));
			assertTrue(foot > 0, where + ": the path does not jump into the column: " + points);
			assertEquals(PathMove.CLIMB, hinted.getMove(foot), where + ": the entry is not a climb: " + points);
			assertEquals(new Point(structure.cx, FEET_Y, structure.cz - 1), points.get(foot - 1),
					where + ": the body does not jump from under the rung: " + points);
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			for (int dy = 1; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx && p.y() == feetY && p.z() == structure.cz - 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotJumpsUpIntoARungOverItsHead() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			rungOverFloorWalk(pace);
		}
	}

	/**
	 * The same column the other way, which is how the Camion's ladder hands a body
	 * back to the floor: the rungs hang a block over it, so no cell of the column
	 * is left to walk out of. Story 7.15's decision has the search fall off a rung
	 * instead, cheaper than sliding it, so the walk is ordered under a rule denying
	 * the body the levels of its own fall outside the column: that is the route
	 * which keeps the slide, and the walker still has to bring it down the rungs.
	 * Asserts the path leaves the lowest rung with a {@link PathMove#CLIMB} into
	 * the floor under it and never a {@link PathMove#DROP} below that rung, that
	 * the feet stood in every rung cell and on that floor, and a clean walk with no
	 * {@code PlayerFailMoveEvent} and no damage.
	 */
	private static void rungToFloorSlideWalk(Pace pace) throws Exception {
		var where = "rung slid down to the floor at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var ladder = Bukkit.createBlockData("minecraft:ladder[facing=north]");
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-3, FEET_Y, 0, 3, FEET_Y + 4, 0);
				for (int dy = 1; dy <= 4; dy++) {
					place(structure, 0, FEET_Y + dy, -1, ladder);
				}
				return null;
			});
			var start = at(structure, 0, FEET_Y + 5, 0);
			var goal = at(structure, 0, FEET_Y, -5);
			// Feet may stand on the platform, on the wall top, or in the column: nowhere
			// beside the column above the platform, which is where a fall off a rung takes
			// the body.
			PathRule noFall = (view, x, y, z) -> y <= FEET_Y || y >= FEET_Y + 5
					|| (x == structure.cx && z == structure.cz - 1);
			var path = find(start, goal, pace, noFall);
			assertTrue(path.canReachFinalPoint(), where + ": the floor is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			int floor = points.indexOf(new Point(structure.cx, FEET_Y, structure.cz - 1));
			assertTrue(floor > 0, where + ": the path does not leave the rungs: " + points);
			assertEquals(PathMove.CLIMB, hinted.getMove(floor),
					where + ": the last rung is not slid off by a climb: " + points);
			assertEquals(new Point(structure.cx, FEET_Y + 1, structure.cz - 1), points.get(floor - 1),
					where + ": the slide does not start at the lowest rung: " + points);
			int foot = floor - 1;
			for (int i = foot; i < points.size(); i++) {
				assertFalse(hinted.getMove(i) == PathMove.DROP,
						where + ": the column was fallen off rather than slid: " + points);
			}
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean descent: " + run.phases() + ", feet " + run.feet());
			for (int dy = 1; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx && p.y() == feetY && p.z() == structure.cz - 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(
					run.feet().stream()
							.anyMatch(p -> p.x() == structure.cx && p.y() == FEET_Y && p.z() == structure.cz - 1),
					where + ": the feet never stood on the floor under the rungs: " + run.feet());
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotSlidesOffARungOverTheFloorOntoTheGround() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			rungToFloorSlideWalk(pace);
		}
	}

	/**
	 * The Hangar's second ladder: a 2-cell column at (-1, {@code FEET_Y + 3..+4},
	 * 1) nailed to a wall stub at dx -2, its foot hung over a shaft (nothing to
	 * stand on under it), the top of the wall the bot climbs first one corner away
	 * at (0, {@code FEET_Y + 3}, 0). No cell straight beside the foot is in
	 * standing reach: the stub holds one side, the leaf the other and the shaft
	 * every other way, so the column is entered only by a leap across the corner.
	 * Asserts the path enters it with a CLIMB move from that corner, that the feet
	 * stood in both rung cells and on the stub, and a clean walk with no
	 * {@code PlayerFailMoveEvent} and no damage (it took the column, never the
	 * shaft).
	 */
	private static void columnOverShaftWalk(Pace pace) throws Exception {
		var where = "column over a shaft at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var stone = Bukkit.createBlockData("minecraft:stone");
			var ladder = Bukkit.createBlockData("minecraft:ladder[facing=east]");
			PaperServer.onMain(() -> {
				structure.platform();
				// The wall the bot stands on, its top a body's height above the floor: the
				// Hangar's ladder 1, climbed by its own column (not walked here).
				structure.fill(0, FEET_Y, 0, 3, FEET_Y + 2, 0);
				// The wall stub holding the ladder, nailed to its west side.
				structure.fill(-2, FEET_Y + 3, 1, -2, FEET_Y + 4, 1);
				// The shaft's floor, three levels under the ladder's foot: a body that
				// misses the leap lands unhurt, but nothing above it is standable.
				place(structure, -1, FEET_Y, 1, stone);
				for (int dy = 3; dy <= 4; dy++) {
					place(structure, -1, FEET_Y + dy, 1, ladder);
				}
				return null;
			});
			var start = at(structure, 0, FEET_Y + 3, 0);
			var goal = at(structure, -2, FEET_Y + 5, 1);
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the column is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			int foot = points.indexOf(new Point(structure.cx - 1, FEET_Y + 3, structure.cz + 1));
			assertTrue(foot > 0, where + ": the path does not leap into the column: " + points);
			assertEquals(PathMove.CLIMB, hinted.getMove(foot), where + ": the entry is not a climb: " + points);
			assertEquals(new Point(structure.cx, FEET_Y + 3, structure.cz), points.get(foot - 1),
					where + ": the leap does not start at the corner: " + points);
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			for (int dy = 3; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream().anyMatch(
								p -> p.x() == structure.cx - 1 && p.y() == feetY && p.z() == structure.cz + 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotLeapsAcrossTheCornerIntoAColumnOverAShaft() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			columnOverShaftWalk(pace);
		}
	}

	/**
	 * The Camion's roof: a wall along dz 0, four courses to {@code FEET_Y + 4}, its
	 * top laid with bottom slabs whose surface stands half a block above the last
	 * rung of the ladder column against it at (0, {@code FEET_Y..+3}, -1). Nothing
	 * is standable beside the column at the body's own level, and the climb leaves
	 * its feet at the top of the rung, so the exit is a block and a half over the
	 * body: the bot has to keep pressing the wall and leap for the slabs. Asserts
	 * the path ends on the slab top, that the feet passed every column level, and a
	 * clean walk with no {@code PlayerFailMoveEvent} and no damage.
	 */
	private static void lowFloorAboveColumnWalk(Pace pace) throws Exception {
		var where = "low floor above the column at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var ladder = Bukkit.createBlockData("minecraft:ladder[facing=north]");
			var slab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-3, FEET_Y, 0, 3, FEET_Y + 3, 0);
				for (int dx = -3; dx <= 3; dx++) {
					place(structure, dx, FEET_Y + 4, 0, slab);
				}
				for (int dy = 0; dy <= 3; dy++) {
					place(structure, 0, FEET_Y + dy, -1, ladder);
				}
				return null;
			});
			var start = at(structure, 0, FEET_Y, -5);
			var goal = at(structure, 0, FEET_Y + 5, 0);
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the roof is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			assertEquals(new Point(structure.cx, FEET_Y + 5, structure.cz), points.get(points.size() - 1),
					where + ": the path does not end on the slab roof: " + points);
			assertEquals(PathMove.CLIMB, hinted.getMove(points.size() - 1), where + ": the exit is not a climb");
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			for (int dy = 0; dy <= 3; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx && p.y() == feetY && p.z() == structure.cz - 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotLeapsFromTheRungsOntoALowFloorAboveThem() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			lowFloorAboveColumnWalk(pace);
		}
	}

	// Story 7.15: scaffolding. A grounded scaffold column (bottom=false all the way
	// up) is a floor a body stands inside: the search walks into its foot and
	// climbs
	// it one level at a time, the walker up on the jump key and down on the sneak
	// key. Back to the platform the body rather steps off the side and falls 3 than
	// sink the column, so the route which keeps the descent on the scaffolds is the
	// one whose rule denies the body the levels of its own fall.

	/**
	 * {@code height} grounded scaffolding blocks ({@code bottom=false}) at (0,
	 * {@code FEET_Y..}, -1), the column to climb.
	 */
	private static void scaffoldColumn(Structure structure, int height) {
		var scaffold = Material.SCAFFOLDING.createBlockData(data -> ((Scaffolding) data).setBottom(false));
		for (int dy = 0; dy < height; dy++) {
			place(structure, 0, FEET_Y + dy, -1, scaffold);
		}
	}

	/**
	 * A rule giving the body the platform level and the column at (0, -1), and
	 * nothing between them: a way down from the column's top has to come the
	 * column's own length, the fall it would rather take is refused.
	 */
	private static PathRule noFallOutsideColumn(Structure structure) {
		return (view, x, y, z) -> y <= FEET_Y || (x == structure.cx && z == structure.cz - 1);
	}

	/**
	 * One tick on which the body changed level inside the column, with the keys
	 * held there: read the tick after the walker wrote them, the same lag as
	 * {@link Walk#jumpHeld}. {@code offCentre} says the body's box still crossed
	 * the block's own edge there, which is the one case a scaffolding climb walks
	 * in.
	 */
	private record ClimbTick(int from, boolean forward, boolean jump, boolean sneak, boolean sprint,
			boolean offCentre) {
	}

	/**
	 * Whether a location's feet are in the scaffold column at (0,
	 * {@code FEET_Y..+3}, -1).
	 */
	private static boolean hangingIn(Structure structure, Location location) {
		return hangingIn(structure, location, 4);
	}

	/**
	 * Whether a location's feet are in the scaffold column of {@code height} blocks
	 * at (0, {@code FEET_Y..}, -1).
	 */
	private static boolean hangingIn(Structure structure, Location location, int height) {
		int dy = location.getBlockY() - FEET_Y;
		return location.getBlockX() == structure.cx && location.getBlockZ() == structure.cz - 1 && dy >= 0
				&& dy < height;
	}

	/**
	 * The ticks on which the body's feet changed level inside the column's
	 * scaffolds with the keys the walker held there. A body in no scaffold block
	 * falls, so a level change inside one is the walker's own climb every time.
	 */
	private static List<ClimbTick> scaffoldClimbs(Walk walk, Structure structure) throws Exception {
		return scaffoldClimbs(walk, structure, 4);
	}

	/**
	 * The same for a column {@code height} blocks tall, reading the body's offset
	 * from its cell's centre off the recorded location.
	 */
	private static List<ClimbTick> scaffoldClimbs(Walk walk, Structure structure, int height) throws Exception {
		return PaperServer.onMain(() -> {
			var climbs = new ArrayList<ClimbTick>();
			for (int i = 1; i < walk.locations.size(); i++) {
				var from = walk.locations.get(i - 1);
				var to = walk.locations.get(i);
				if (!hangingIn(structure, from, height) || !hangingIn(structure, to, height)
						|| from.getBlockY() == to.getBlockY()) {
					continue;
				}
				// The body's box is 0.6 wide: a centre more than 0.2 off the cell's centre
				// has it over the neighbour's block.
				var offCentre = Math.abs(from.getX() - (structure.cx + 0.5)) > 0.2
						|| Math.abs(from.getZ() - (structure.cz - 1 + 0.5)) > 0.2;
				climbs.add(new ClimbTick(from.getBlockY() - FEET_Y, walk.forwardHeld.get(i), walk.jumpHeld.get(i),
						walk.sneakHeld.get(i), walk.sprinting.get(i), offCentre));
			}
			return climbs;
		});
	}

	/**
	 * A 4-high grounded scaffold column on the platform: up, a bot on the floor at
	 * dz -5 walks into the column's foot and climbs to the cell over its top; down,
	 * a bot standing on that top cell comes back to the floor under
	 * {@link #noFallOutsideColumn(Structure)}, which is what keeps the descent on
	 * the scaffolds. Asserts the foot is walked into and every level above it
	 * climbed (never stepped, never fallen), that inside the column the body is
	 * driven by its climb key (jump up, sneak down, never sprint or the other key,
	 * never forward once its box stands inside the block), that its feet stood in
	 * every cell of the column, and a clean walk with no {@code
	 * PlayerFailMoveEvent} and no damage.
	 */
	private static void scaffoldWalk(boolean up, Pace pace) throws Exception {
		var where = "scaffolding " + (up ? "up" : "down") + " at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				scaffoldColumn(structure, 4);
				return null;
			});
			var start = up ? at(structure, 0, FEET_Y, -5) : at(structure, 0, FEET_Y + 4, -1);
			var goal = up ? at(structure, 0, FEET_Y + 4, -1) : at(structure, 0, FEET_Y, -5);
			var path = up ? find(start, goal, pace) : find(start, goal, pace, noFallOutsideColumn(structure));
			assertTrue(path.canReachFinalPoint(), where + ": the column is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			// Up, the foot cell is walked into from the platform and every level over it is
			// a
			// climb; down, the body starts over the top and the whole column is climbed.
			var climbed = up ? List.of(1, 2, 3, 4) : List.of(3, 2, 1, 0);
			assertFalse(moves.contains(PathMove.STEP_UP), where + ": a scaffolding rise was stepped: " + points);
			if (up) {
				assertFalse(moves.contains(PathMove.DROP), where + ": the ascent fell: " + points);
				// Up, the foot cell is walked into from the platform and every level over it
				// is a climb.
				var foot = points.indexOf(new Point(structure.cx, FEET_Y, structure.cz - 1));
				assertTrue(foot > 0, where + ": the foot of the column is not walked into: " + points);
				assertEquals(PathMove.WALK, hinted.getMove(foot), where + ": the column is not a floor: " + points);
			}
			for (int dy : climbed) {
				int index = points.indexOf(new Point(structure.cx, FEET_Y + dy, structure.cz - 1));
				assertTrue(index > 0, where + ": the path misses column level " + dy + ": " + points);
				assertEquals(PathMove.CLIMB, hinted.getMove(index),
						where + ": column level " + dy + " is not a climb: " + points + " " + moves);
			}
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean climb: " + run.phases() + ", feet " + run.feet());
			for (int dy = 0; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx && p.y() == feetY && p.z() == structure.cz - 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			var climbs = scaffoldClimbs(w, structure);
			assertFalse(climbs.isEmpty(), where + ": the body never changed level inside the column");
			for (var climb : climbs) {
				assertEquals(up, climb.jump(), () -> where + ": scaffold level " + climb.from() + " keys " + climb);
				assertEquals(!up, climb.sneak(), () -> where + ": scaffold level " + climb.from() + " keys " + climb);
				assertFalse(climb.forward() && !climb.offCentre(),
						() -> where + ": walked out of the centred column at " + climb.from());
				assertFalse(climb.sprint(), () -> where + ": sprinted inside the column at " + climb.from());
			}
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotClimbsAScaffoldingColumnUpAndDown() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			scaffoldWalk(true, pace);
			scaffoldWalk(false, pace);
		}
	}

	/**
	 * The same column and the same way down with nothing keeping it: the Drop off
	 * row. The body sinks one scaffold, steps off the side and falls 3 to the
	 * platform, which is what the search costs out as cheaper than the column's
	 * length. Asserts the path drops and never holds the column's foot, and that
	 * the walk lands clean: phases {@code WALKING, ARRIVED}, no
	 * {@code PlayerFailMoveEvent}, no damage.
	 */
	private static void scaffoldDropWalk(Pace pace) throws Exception {
		var where = "scaffolding dropped off at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				scaffoldColumn(structure, 4);
				return null;
			});
			var start = at(structure, 0, FEET_Y + 4, -1);
			var goal = at(structure, 0, FEET_Y, -5);
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the floor is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			assertTrue(moves.contains(PathMove.DROP), where + ": the body was sunk down the column: " + points);
			for (int dy = 0; dy <= 2; dy++) {
				assertFalse(points.contains(new Point(structure.cx, FEET_Y + dy, structure.cz - 1)),
						where + ": the path holds the column's foot: " + points);
			}
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean step off: " + run.phases() + ", feet " + run.feet());
			assertTrue(PaperServer.onMain(() -> Point.of(bot.body().getLocation()).y() == FEET_Y),
					where + ": did not land on the platform");
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotStepsOffAScaffoldingColumnOntoThePlatform() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			scaffoldDropWalk(pace);
		}
	}

	/**
	 * The Start inside row: a bot left alone in the column's 3rd cell stands there,
	 * the scaffold under its feet a floor and scaffolding sliding nothing, then
	 * walks its path out to the platform. Asserts the 30 ticks of being left alone
	 * move it nowhere, and a clean walk with no {@code PlayerFailMoveEvent} and no
	 * damage.
	 */
	private static void scaffoldInsideWalk(Pace pace) throws Exception {
		var where = "starting inside a scaffold column at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				scaffoldColumn(structure, 4);
				return null;
			});
			register(events);
			var spawned = PaperServer.onMain(() -> roster.spawn(NAME, at(structure, 0, FEET_Y + 2, -1)));
			PaperServer.awaitTicks(30);
			var stood = PaperServer.onMain(() -> Point.of(spawned.body().getLocation()));
			assertEquals(new Point(structure.cx, FEET_Y + 2, structure.cz - 1), stood,
					where + ": the body did not hold the column: " + stood);
			var health = PaperServer.onMain(() -> spawned.player().getHealth()).doubleValue();
			var goal = at(structure, 0, FEET_Y, -5);
			var from = PaperServer.onMain(() -> spawned.body().getLocation());
			var path = find(from, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the floor is not reached: " + path.getPoints());
			walk = start(spawned, w -> {
				w.setPace(pace);
				w.follow(path);
			});
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean walk: " + run.phases() + ", feet " + run.feet());
			assertTrue(PaperServer.onMain(() -> horizontalDistance(spawned.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health, PaperServer.onMain(() -> spawned.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotStartsInsideAScaffoldingColumn() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			scaffoldInsideWalk(pace);
		}
	}

	/**
	 * The Mid side entry/exit row: a 1-wide ledge at the column's 3rd level, its
	 * floor at {@code FEET_Y + 1} from dz -5 to -2. Up, a bot on the ledge walks
	 * into the column at that level and climbs the rest; down, under a rule denying
	 * the body the levels of a fall outside the column and above the ledge, it
	 * sinks to the ledge's level and walks out. Asserts the side cell is entered
	 * and left by a {@link PathMove#WALK} and the column's own levels by climbs,
	 * and a clean walk with no {@code
	 * PlayerFailMoveEvent} and no damage.
	 */
	private static void scaffoldLedgeWalk(boolean up, Pace pace) throws Exception {
		var where = "scaffolding " + (up ? "entered from" : "exited to") + " a ledge at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				scaffoldColumn(structure, 4);
				structure.fill(0, FEET_Y + 1, -5, 0, FEET_Y + 1, -2);
				return null;
			});
			var start = up ? at(structure, 0, FEET_Y + 2, -5) : at(structure, 0, FEET_Y + 4, -1);
			var goal = up ? at(structure, 0, FEET_Y + 4, -1) : at(structure, 0, FEET_Y + 2, -5);
			// The column at any height, and everything from its own row north at the
			// ledge's
			// level or below. The body stands a block over the column's top, 4 over the
			// platform: a fall that far is past a drop, and the way down it would rather
			// take crosses a cell above the ledge outside the column, which the rule
			// refuses.
			PathRule rule = (view, x, y, z) -> (x == structure.cx && z == structure.cz - 1)
					|| (z <= structure.cz - 1 && y <= FEET_Y + 2);
			var path = up ? find(start, goal, pace) : find(start, goal, pace, rule);
			assertTrue(path.canReachFinalPoint(), where + ": the route is not reachable: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			var side = points.indexOf(new Point(structure.cx, FEET_Y + 2, structure.cz - 1));
			assertTrue(side > 0, where + ": the column's ledge cell is not taken: " + points);
			if (up) {
				assertEquals(PathMove.WALK, hinted.getMove(side), where + ": the ledge was not walked into: " + points);
				assertTrue(moves.subList(side + 1, moves.size()).contains(PathMove.CLIMB),
						where + ": the column above the ledge was not climbed: " + points + " " + moves);
			} else {
				assertEquals(PathMove.CLIMB, hinted.getMove(side),
						where + ": the column was not sunk to the ledge: " + points);
				var out = points.indexOf(new Point(structure.cx, FEET_Y + 2, structure.cz - 2));
				assertTrue(out > side, where + ": the column was not walked out to the ledge: " + points);
				assertEquals(PathMove.WALK, hinted.getMove(out),
						where + ": the ledge was not walked out of the column: " + points);
			}
			assertFalse(moves.contains(PathMove.DROP), where + ": the ledge route fell: " + points);
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean walk: " + run.phases() + ", feet " + run.feet());
			assertTrue(
					run.feet().stream()
							.anyMatch(p -> p.x() == structure.cx && p.y() == FEET_Y + 2 && p.z() == structure.cz - 1),
					where + ": the feet never stood in the ledge cell: " + run.feet());
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotWalksIntoAndOutOfAScaffoldingColumnFromALedge() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			scaffoldLedgeWalk(true, pace);
			scaffoldLedgeWalk(false, pace);
		}
	}

	/** Sets a block of the structure to air, to be put back when it is cleared. */
	private static void dig(Structure structure, int dx, int y, int dz) {
		var block = structure.world.getBlockAt(structure.cx + dx, y, structure.cz + dz);
		block.setType(Material.AIR, false);
		structure.placed.add(block);
	}

	/**
	 * The shelf-onto-top row, coming back down (review pass 1, #3): a 5-high column
	 * with the floor dug out beside its foot and a 1-wide shelf at its top level.
	 * The foot is the only cell with nothing to land in around it, so the goal in
	 * it is reached by walking the shelf into the column's top and sinking its own
	 * length, 4 levels, past what any drop reaches. The body enters that top cell
	 * edge-first, its box over the shelf, and the scaffold's cube pushes it back
	 * out: the walk has to climb it from the cell's centre. Asserts the top is
	 * entered by a {@link PathMove#WALK} and every level under it is a
	 * {@link PathMove#CLIMB} with no drop at all, that from the moment its feet are
	 * in the column the body never stands outside it, that the sink is held on
	 * sneak and walked only while the body is off its cell's centre, and a clean
	 * walk with no {@code PlayerFailMoveEvent} and no damage.
	 */
	private static void scaffoldLedgeSinkWalk(Pace pace) throws Exception {
		var where = "scaffolding sunk from a shelf at its top at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				structure.platform();
				scaffoldColumn(structure, 5);
				structure.fill(0, FEET_Y + 3, -3, 0, FEET_Y + 3, -2);
				dig(structure, -1, FLOOR_Y, -1);
				dig(structure, 1, FLOOR_Y, -1);
				dig(structure, 0, FLOOR_Y, -2);
				dig(structure, 0, FLOOR_Y, 0);
				return null;
			});
			var start = at(structure, 0, FEET_Y + 4, -3);
			var goal = at(structure, 0, FEET_Y, -1);
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the column's foot is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			assertFalse(moves.contains(PathMove.DROP), where + ": the way down fell: " + points);
			assertFalse(moves.contains(PathMove.STEP_UP), where + ": a scaffolding rise was stepped: " + points);
			var top = points.indexOf(new Point(structure.cx, FEET_Y + 4, structure.cz - 1));
			assertTrue(top > 0, where + ": the column's top is not walked onto: " + points);
			assertEquals(PathMove.WALK, hinted.getMove(top), where + ": the top cell was not walked into: " + points);
			for (int dy = 3; dy >= 0; dy--) {
				int index = points.indexOf(new Point(structure.cx, FEET_Y + dy, structure.cz - 1));
				assertTrue(index > top, where + ": the path does not sink level " + dy + ": " + points);
				assertEquals(PathMove.CLIMB, hinted.getMove(index),
						where + ": column level " + dy + " is not a climb: " + points + " " + moves);
			}
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean sink: " + run.phases() + ", feet " + run.feet());
			var positions = PaperServer.onMain(() -> List.copyOf(w.locations));
			var entered = 0;
			while (entered < positions.size() && !hangingIn(structure, positions.get(entered), 5)) {
				entered++;
			}
			assertTrue(entered < positions.size(), where + ": the body never stood in the column: " + positions);
			for (int i = entered; i < positions.size(); i++) {
				assertTrue(hangingIn(structure, positions.get(i), 5),
						where + ": the column gave the body up at " + positions.get(i));
			}
			for (int dy = 0; dy <= 4; dy++) {
				int feetY = FEET_Y + dy;
				assertTrue(
						run.feet().stream()
								.anyMatch(p -> p.x() == structure.cx && p.y() == feetY && p.z() == structure.cz - 1),
						where + ": the feet missed column level " + dy + ": " + run.feet());
			}
			var climbs = scaffoldClimbs(w, structure, 5);
			assertFalse(climbs.isEmpty(), where + ": the body never changed level inside the column");
			for (var climb : climbs) {
				assertFalse(climb.jump(), where + ": leapt down the scaffolding: " + climb);
				assertTrue(climb.sneak(), where + ": sank on no sneak at " + climb.from());
				assertFalse(climb.forward() && !climb.offCentre(),
						where + ": walked out of the centred column at " + climb.from());
				assertFalse(climb.sprint(), where + ": sprinted inside the column at " + climb.from());
			}
			assertTrue(
					PaperServer.onMain(() -> Point.of(bot.body().getLocation()).z() == structure.cz - 1
							&& bot.body().getLocation().getBlockY() == FEET_Y),
					where + ": did not end in the column's foot");
			assertTrue(PaperServer.onMain(() -> horizontalDistance(bot.player().getLocation(), goal)) <= 0.5,
					where + ": arrived away from the goal");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotWalksOntoScaffoldingFromAShelfAndSinksItBackDown() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			scaffoldLedgeSinkWalk(pace);
		}
	}

	/**
	 * The Drop off a rung, taken diagonally (review pass 1, #2): a wall two wide
	 * and five high along dz 0, with two vine rungs on its south face at (0,
	 * {@code FEET_Y+3..+4}, -1). The platform is dug out for five cells under the
	 * rungs and at (0, {@code FEET_Y}, -2), so the column has no floor to drop
	 * onto, and the only landing left near it is one block at (1, {@code FEET_Y},
	 * -2): the cell diagonally beside the column, two levels under its lowest rung.
	 * The goal stands on that block, so the path walks off the wall's top into the
	 * rung column and comes off the rungs by a DROP with both its axes changed.
	 * Asserts that drop starts on a climb rung two or more levels above its
	 * landing, and that the walk falls it: phases {@code WALKING, ARRIVED}, the
	 * body at rest in the drop's own cell, no {@code PlayerFailMoveEvent} and no
	 * damage.
	 */
	private static void rungDiagonalDropWalk(Pace pace) throws Exception {
		var where = "diagonal drop off a vine rung at " + pace;
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			var vine = Material.VINE.createBlockData(data -> ((MultipleFacing) data).setFace(BlockFace.SOUTH, true));
			PaperServer.onMain(() -> {
				structure.platform();
				structure.fill(-1, FEET_Y, 0, 0, FEET_Y + 4, 0);
				place(structure, 0, FEET_Y + 3, -1, vine);
				place(structure, 0, FEET_Y + 4, -1, vine);
				place(structure, 1, FEET_Y, -2, Bukkit.createBlockData("minecraft:stone"));
				for (int dx = -2; dx <= 2; dx++) {
					dig(structure, dx, FLOOR_Y, -1);
				}
				dig(structure, 0, FLOOR_Y, -2);
				return null;
			});
			var start = at(structure, 0, FEET_Y + 5, 0);
			var goal = at(structure, 1, FEET_Y + 1, -2);
			var path = find(start, goal, pace);
			assertTrue(path.canReachFinalPoint(), where + ": the goal is not reached: " + path.getPoints());
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var points = path.getPoints().stream().map(Point::of).toList();
			var moves = new ArrayList<PathMove>();
			for (int i = 0; i < points.size(); i++) {
				moves.add(hinted.getMove(i));
			}
			int drop = -1;
			for (int i = 1; i < moves.size() && drop < 0; i++) {
				if (moves.get(i) == PathMove.DROP && points.get(i).x() != points.get(i - 1).x()
						&& points.get(i).z() != points.get(i - 1).z()) {
					drop = i;
				}
			}
			assertTrue(drop > 0, where + ": the rungs were not left by a drop: " + points + " " + moves);
			var rung = points.get(drop - 1);
			var off = points.get(drop);
			assertTrue(rung.x() == structure.cx && rung.z() == structure.cz - 1 && rung.y() > FEET_Y + 2,
					where + ": the drop does not start on a vine rung: " + points);
			assertEquals(PathMove.CLIMB, hinted.getMove(drop - 1),
					where + ": the rung it dropped off is no climb point: " + points + " " + moves);
			assertTrue(rung.y() - off.y() >= 2, where + ": the drop off the rung is no fall: " + points);
			register(events);
			var health = new double[1];
			walk = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, start);
				health[0] = spawned.player().getHealth();
				return start(spawned, w -> {
					w.setPace(pace);
					w.follow(path);
				});
			});
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			var run = PaperServer.onMain(() -> new Run(List.copyOf(w.feet), w.phases()));
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
					where + ": not a clean drop off: " + run.phases() + ", feet " + run.feet());
			assertTrue(run.feet().stream().anyMatch(p -> p.x() == rung.x() && p.z() == rung.z() && p.y() == rung.y()),
					where + ": the body never stood on the rung it dropped from: " + run.feet());
			// The drop's cell is the goal's: pin the whole cell rather than the
			// radius the walker releases its keys inside.
			assertEquals(off, PaperServer.onMain(() -> Point.of(bot.body().getLocation())),
					where + ": not at rest in the cell the drop fell to");
			assertEquals(List.of(), List.copyOf(events.fails), where + ": PlayerFailMoveEvent fired");
			assertEquals(health[0], PaperServer.onMain(() -> bot.player().getHealth()).doubleValue(), 1e-3,
					where + ": health changed");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	@Test
	void theBotDropsDiagonallyOffAClimbingRung() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			rungDiagonalDropWalk(pace);
		}
	}

	// Story 7.16: parkour jumps. A real walk per kind at the fastest pace, the leaf
	// edge and the gap over water at walking pace, and the STUCK rows: a jump the
	// walking pace cannot make leaves the bot on its take-off, never fallen.

	/**
	 * A parkour walk: the walker's phases, the moves of the searched path with the
	 * take-off code its hint records beside each hop
	 * ({@link HintedPathResult#getHop}, Story 7.16's review, W5), its points and
	 * the bot's health before and after, relative to the centre column ({@code x}
	 * and {@code z}), with the lowest feet level reached, the number of
	 * {@code PlayerFailMoveEvent}s, the bot's location on every tick it was driven,
	 * the jump key it held, whether the server had it on the ground, and what the
	 * walker answered on that same tick, and the tick-by-tick trace of the walk.
	 * {@code end} is the block the body rests in 10 ticks after the walk is done;
	 * {@code arrival} is the block it was in on the tick the walker answered
	 * {@link WalkStatus#ARRIVED} (the location {@link Walk} reads before the
	 * walker's tick, which is the one the walker judged arrival from), or
	 * {@code null} if it never did.
	 */
	private record Parkour(List<WalkStatus> phases, List<PathMove> moves, List<Integer> takeOffs, List<Point> points,
			double lowestFeet, Point end, Point arrival, double healthBefore, double healthAfter, int fails,
			List<Location> locations, List<Boolean> jumpHeld, List<Boolean> grounded, List<WalkStatus> statuses,
			String trace) {
	}

	/**
	 * Builds {@code build}, searches a path from {@code start} to {@code goal} at
	 * {@code searchPace} (both relative to the centre column, the y absolute), then
	 * spawns the bot on {@code start} and follows the path at {@code walkPace}.
	 * Waits for the walk to end and 10 ticks more.
	 */
	private static Parkour parkourWalk(Consumer<Structure> build, Point start, Point goal, Pace searchPace,
			Pace walkPace) throws Exception {
		return parkourWalk(build, start, goal, searchPace, walkPace, AStarPathFinder.VANILLA_STEP_HEIGHT, 0);
	}

	/**
	 * The same for a body that walks up higher rises than vanilla's, and for one
	 * that stands where it starts before it is driven: it searches at
	 * {@code stepHeight} and is given the same {@link Attribute#STEP_HEIGHT} before
	 * the walker starts, so the step-up the search priced is the one its collision
	 * resolves; {@code settle} ticks of idling go between the spawn and the first
	 * drive, which is what a bot already on its feet on the ground does before it
	 * is given a path - the stride it is on when the first step-up comes is then
	 * the one the map's bot was on.
	 */
	private static Parkour parkourWalk(Consumer<Structure> build, Point start, Point goal, Pace searchPace,
			Pace walkPace, double stepHeight, int settle) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				build.accept(structure);
				return null;
			});
			var from = at(structure, start.x(), start.y(), start.z());
			var to = at(structure, goal.x(), goal.y(), goal.z());
			// Searched before the bot exists, so the path cannot depend on how long the
			// search takes to run.
			var path = find(from, to, searchPace, PathRule.ANY, stepHeight);
			var hinted = assertInstanceOf(HintedPathResult.class, path);
			var moves = new ArrayList<PathMove>();
			var takeOffs = new ArrayList<Integer>();
			for (int i = 0; i < path.getPoints().size(); i++) {
				moves.add(hinted.getMove(i));
				takeOffs.add(hinted.getHop(i) == null ? ParkourReach.TAKE_OFF_BLOCK : hinted.getHop(i).takeOff());
			}
			register(events);
			var health = new double[1];
			Consumer<PathWalker> order = w -> {
				w.setPace(walkPace);
				w.follow(path);
			};
			if (settle > 0) {
				var settled = PaperServer.onMain(() -> {
					var spawned = roster.spawn(NAME, from);
					spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(stepHeight);
					health[0] = spawned.player().getHealth();
					return spawned;
				});
				PaperServer.awaitTicks(settle);
				walk = PaperServer.onMain(() -> start(settled, order));
			} else {
				walk = PaperServer.onMain(() -> {
					var spawned = roster.spawn(NAME, from);
					spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(stepHeight);
					health[0] = spawned.player().getHealth();
					return start(spawned, order);
				});
			}
			var bot = walk.bot;
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			return PaperServer.onMain(() -> {
				var end = bot.player().getLocation();
				double lowest = w.locations.stream().mapToDouble(Location::getY).min().orElse(end.getY());
				var points = path.getPoints().stream().map(Point::of)
						.map(p -> new Point(p.x() - structure.cx, p.y(), p.z() - structure.cz)).toList();
				var trace = new StringBuilder();
				for (int i = 0; i < w.locations.size(); i++) {
					var l = w.locations.get(i);
					trace.append(
							String.format("%n  tick %d %s at (%.2f, %.2f, %.2f) yaw %.0f sprint %b jump %b ground %b",
									i, w.statuses.get(i), l.getX(), l.getY(), l.getZ(), l.getYaw(), w.sprinting.get(i),
									w.jumpHeld.get(i), w.grounded.get(i)));
				}
				var arrivedAt = w.statuses.indexOf(WalkStatus.ARRIVED);
				Point arrival = null;
				if (arrivedAt >= 0) {
					var a = w.locations.get(arrivedAt);
					arrival = new Point(a.getBlockX() - structure.cx, a.getBlockY(), a.getBlockZ() - structure.cz);
				}
				return new Parkour(w.phases(), moves, takeOffs, points, Math.min(lowest, end.getY()),
						new Point(end.getBlockX() - structure.cx, end.getBlockY(), end.getBlockZ() - structure.cz),
						arrival, health[0], bot.player().getHealth(), events.fails.size(), List.copyOf(w.locations),
						List.copyOf(w.jumpHeld), List.copyOf(w.grounded), List.copyOf(w.statuses), trace.toString());
			});
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	/**
	 * A clean parkour walk: phases {@code WALKING, ARRIVED}, the bot ended on the
	 * landing block, never went below the feet level {@code FEET_Y}, took no damage
	 * and no {@code PlayerFailMoveEvent}, and (if {@code parkour}) its path has a
	 * {@link PathMove#PARKOUR} stride.
	 */
	private static void assertParkourWalk(Parkour run, String what, Point landing, boolean parkour) {
		assertCleanParkourWalk(run, what, parkour);
		assertEquals(landing, run.end(), what + ": ended away from the landing: " + run);
	}

	/**
	 * Everything {@link #assertParkourWalk} checks but where the body ends: the
	 * phases, the PARKOUR stride if {@code parkour}, the lowest feet over the walk
	 * and where the body rests after it, the health and the failed moves.
	 */
	private static void assertCleanParkourWalk(Parkour run, String what, boolean parkour) {
		if (parkour) {
			assertTrue(run.moves().contains(PathMove.PARKOUR), what + ": no PARKOUR move: " + run);
		}
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), what + ": not arrived: " + run);
		assertTrue(run.lowestFeet() >= FEET_Y - 0.01, what + ": fell to " + run.lowestFeet() + ": " + run);
		assertEquals(run.healthBefore(), run.healthAfter(), 1e-3, what + ": health changed: " + run);
		assertEquals(0, run.fails(), what + ": PlayerFailMoveEvent fired: " + run);
	}

	/**
	 * A jump the walking pace cannot make: phases {@code WALKING, STUCK}, the bot
	 * stopped on its take-off, never fallen, and the path it was given had a
	 * {@link PathMove#PARKOUR} stride.
	 */
	private static void assertStuckOnTheTakeOff(Parkour run, String what, Point takeOff) {
		assertTrue(run.moves().contains(PathMove.PARKOUR), what + ": no PARKOUR move: " + run);
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), run.phases(), what + ": not stuck: " + run);
		assertEquals(takeOff, run.end(), what + ": not stopped on the take-off: " + run);
		assertTrue(run.lowestFeet() >= FEET_Y - 0.01, what + ": fell to " + run.lowestFeet() + ": " + run);
		assertEquals(0, run.fails(), what + ": PlayerFailMoveEvent fired: " + run);
	}

	/**
	 * A floor of {@code lx} by {@code lz} blocks from the take-off at the origin,
	 * with the void rectangle between them (every column the hop sweeps) dug out
	 * and the landing corner left as floor. The rest of the platform stays, so a
	 * way round exists.
	 */
	private static void diagonalGap(Structure structure, int lx, int lz) {
		structure.platform();
		for (int dx = 1; dx <= lx; dx++) {
			for (int dz = 1; dz <= lz; dz++) {
				if (dx != lx || dz != lz) {
					dig(structure, dx, FLOOR_Y, dz);
				}
			}
		}
	}

	@Test
	void theBotLandsADiagonalGapAtFastestPace() throws Exception {
		var landing = new Point(2, FEET_Y, 2);
		var run = parkourWalk(s -> diagonalGap(s, landing.x(), landing.z()), new Point(0, FEET_Y, 0), landing,
				Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "diagonal gap to " + landing + " at FASTEST", landing, true);
		// Story 7.16's P2: the (3,1) stride's flight costs the same 11 ticks as a
		// walk of two blocks and a step, and its landing stands beside the
		// take-off's own row, so the bot is walked into it rather than flown.
		var near = new Point(3, FEET_Y, 1);
		var walked = parkourWalk(s -> diagonalGap(s, near.x(), near.z()), new Point(0, FEET_Y, 0), near, Pace.FASTEST,
				Pace.FASTEST);
		assertParkourWalk(walked, "diagonal gap beside the take-off's row", near, false);
		assertFalse(walked.moves().contains(PathMove.PARKOUR), "the cheap corner was flown: " + walked.moves());
		assertEquals(List.of(new Point(0, FEET_Y, 0), new Point(1, FEET_Y, 0), new Point(2, FEET_Y, 0), near),
				walked.points(), "the corner was not walked on the line: " + walked);
	}

	/**
	 * B3's neo with a run-up: the take-off is the end of a one-block lane over the
	 * void, the pillar on its row, the side column and the landing beyond, and
	 * nothing past the take-off on that file - so a swing counted as taken without
	 * the feet leaving the block is a stride off the lane's end into the void
	 * (Story 7.16's review W2).
	 */
	private static void runUpNeo(Structure structure) {
		structure.fill(0, FLOOR_Y, -4, 0, FLOOR_Y, 0);
		var stone = Bukkit.createBlockData("minecraft:stone");
		place(structure, 1, FLOOR_Y, 0, stone);
		place(structure, 1, FEET_Y, 0, stone);
		place(structure, 1, FEET_Y + 1, 0, stone);
		structure.fill(1, FLOOR_Y, 1, 2, FLOOR_Y, 1);
	}

	@Test
	void theBotRunsUpTheTakeOffsFileIntoANeoAndSwingsItAtFastestPace() throws Exception {
		// Review W2: every neo and diagonal row so far spawned the bot on its take-off,
		// so none of them ran up to a seam at a sprint's step - the step that carries
		// the centre into the next cell while the feet still hold the block. A hop
		// counted as taken on the centre's cell is never jumped there: the bot is
		// handed the landing's heading and walks it off the end of the lane.
		var landing = new Point(2, FEET_Y, 1);
		var run = parkourWalk(PathWalkerIT::runUpNeo, new Point(0, FEET_Y, -3), landing, Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "neo run up the lane at FASTEST", landing, true);
		int leap = run.jumpHeld().indexOf(true);
		// Three cells of lane behind it: the bot was driven onto the take-off, not set
		// down on it, and the leap left the ground - it was not a fall the swing came
		// out of.
		assertTrue(leap >= 3, "the bot never ran up to the take-off: " + run);
		assertTrue(run.grounded().get(leap - 1), "the leap did not leave the ground: " + run);
	}

	/**
	 * A stone pillar two high on the take-off's row with the whole walking ring
	 * beside it dug — the PathFinderIT's neo shape: the flight passes the pillar's
	 * face and comes down beyond the void (Story 7.4's gap-lane hops prove the body
	 * lands such arcs), while every walk round is a long loop over the floor
	 * beyond. Story 7.16's P2 costs a flight its 11 ticks at every pace, and a bare
	 * three-step detour (1.80 at the chained pace) beats any lone-pillar swing
	 * outright — the right answer — so the fixture must close that walk.
	 */
	private static void neoPillar(Structure structure) {
		structure.platform();
		var stone = Bukkit.createBlockData("minecraft:stone");
		place(structure, 1, FEET_Y, 0, stone);
		place(structure, 1, FEET_Y + 1, 0, stone);
		dig(structure, 2, FLOOR_Y, 0);
		dig(structure, 0, FLOOR_Y, 1);
		dig(structure, 1, FLOOR_Y, 1);
	}

	@Test
	void theBotSwingsRoundAPillarOnItsTakeOffsRowAtFastestPace() throws Exception {
		var landing = new Point(2, FEET_Y, 1);
		var run = parkourWalk(PathWalkerIT::neoPillar, new Point(0, FEET_Y, 0), landing, Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "neo at FASTEST", landing, true);
	}

	/**
	 * A climbable column at dx 2 nailed to a wall stub at dx 3, standing on a
	 * single floor block, its rungs at that block's level and two higher. The
	 * landing is a shelf whose top stands {@code drop} below the upper rung's own
	 * level, starting at column {@code dx} with a void between it and the column,
	 * and the shaft's floor below that. Nothing walks onto the shelf: the shaft is
	 * past the longest fall, and the foot's own leap is the hang's law, not the
	 * floor-bound one - it reaches level or lower only, {@code CLIMB_EXIT_REACH}
	 * blocks at the sprinting paces and {@code CLIMB_EXIT_WALK_REACH} walked, the
	 * fall below the rung credited back to {@code CLIMB_EXIT_MAX_DROP} - so the
	 * path climbs the column and leaves it from the hang. {@code dx} is 0 for the
	 * 1-block gap, which lands level at every pace, and -1 for the 2-block one,
	 * which lands level nowhere and, at {@code drop} 2, off the top rung's hang at
	 * a sprint only.
	 */
	private static void climbJumpOff(Structure structure, BlockData climbable, int dx, int drop) {
		structure.fill(2, FLOOR_Y, 0, 2, FLOOR_Y, 0);
		structure.fill(3, FEET_Y, 0, 3, FEET_Y + 2, 0);
		for (int dy = 0; dy <= 2; dy++) {
			place(structure, 2, FEET_Y + dy, 0, climbable);
		}
		structure.fill(-3, FEET_Y + 1 - drop, 0, dx, FEET_Y + 1 - drop, 0);
		structure.fill(-3, SHAFT_Y, 0, 1, SHAFT_Y, 0);
	}

	@Test
	void theBotLeavesALadderOrAVineForAJumpAcrossAGapAtFastestPace() throws Exception {
		var ladder = Bukkit.createBlockData("minecraft:ladder[facing=west]");
		var vine = Material.VINE.createBlockData(data -> ((MultipleFacing) data).setFace(BlockFace.EAST, true));
		for (var climbable : List.of(ladder, vine)) {
			var what = climbable.getAsString();
			var foot = new Point(2, FEET_Y, 0);
			var rung = new Point(2, FEET_Y + 2, 0);
			var landing = new Point(0, FEET_Y + 2, 0);
			var run = parkourWalk(s -> climbJumpOff(s, climbable, landing.x(), 0), foot, landing, Pace.FASTEST,
					Pace.FASTEST);
			assertParkourWalk(run, what + " jump at FASTEST", landing, true);
			// The leap leaves a rung, not a floor: the shelf stands 2 above the only
			// block to stand on and out past the void, so the path climbs the column to
			// its top rung and jumps from the hang, and on the tick the jump key went
			// down there the server had the bot off the ground at that height. The old
			// fixture checked none of it: the bot stood on the floor and strode a gap.
			assertTrue(run.points().contains(foot) && run.points().contains(rung),
					what + ": the path does not climb the column before it leaps: " + run);
			int leap = aRungJump(run);
			assertTrue(leap >= 0, what + ": the walker never jumped from the rungs: " + run);
			assertFalse(run.grounded().get(leap), what + ": the leap left the ground, not the hang: " + run);
			// One column wider is a leap the hang's own law never makes: Story 7.16's CLM
			// charges the level two-column gap 2.2 blocks against a sprinted
			// CLIMB_EXIT_REACH of 1.75, so no pace - not even the search's FASTEST - is
			// offered a PARKOUR onto it. What the walk is handed is the climb alone: it
			// ends stuck at the top of the rungs and never drops into the gap.
			var gap = new Point(-1, FEET_Y + 2, 0);
			var level = parkourWalk(s -> climbJumpOff(s, climbable, gap.x(), 0), foot, gap, Pace.FASTEST, Pace.WALK);
			assertFalse(leapsTo(level, gap), what + ": the search leapt the level 2-gap: " + level);
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), level.phases(),
					what + ": the level 2-gap was entered: " + level);
			assertTrue(level.lowestFeet() >= FEET_Y - 0.01, what + ": fell to " + level.lowestFeet() + ": " + level);
			assertEquals(0, level.fails(), what + ": PlayerFailMoveEvent fired: " + level);
			// The same gap opens two blocks down, and the fall buys back the column the
			// hang lacks: searched at FASTEST the leap onto that shelf is offered off the
			// top rung's hang. Walked at WALK it is again a jump the pace cannot make:
			// the refusal stops the bot on the rungs it climbed to, hanging above the
			// column's own foot, and it never drops into the gap. The keys let go, it
			// slides back down the rungs it came off, and stays in the column: the gap it
			// had no pace for is one it never enters.
			var low = new Point(-1, FEET_Y, 0);
			var stuck = parkourWalk(s -> climbJumpOff(s, climbable, low.x(), 2), foot, low, Pace.FASTEST, Pace.WALK);
			assertTrue(stuck.moves().contains(PathMove.PARKOUR), what + ": no PARKOUR move: " + stuck);
			assertTrue(leapsTo(stuck, low), what + ": the leap does not land on the low shelf: " + stuck);
			assertTrue(stuck.points().contains(foot) && stuck.points().contains(rung),
					what + ": the path does not climb the column before it leaps: " + stuck);
			assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), stuck.phases(),
					what + ": the walking leap was not refused: " + stuck);
			assertTrue(stuck.lowestFeet() >= FEET_Y - 0.01, what + ": fell to " + stuck.lowestFeet() + ": " + stuck);
			assertEquals(0, stuck.fails(), what + ": PlayerFailMoveEvent fired: " + stuck);
			int refused = stuck.statuses().indexOf(WalkStatus.STUCK);
			assertTrue(refused > 0, what + ": the walk never stalled: " + stuck);
			assertFalse(stuck.grounded().get(refused), what + ": the refusal stood the bot on a floor: " + stuck);
			assertTrue(stuck.locations().get(refused).getY() >= FEET_Y + 1.5,
					what + ": the refusal came below the rungs it leaps from: " + stuck);
			assertEquals(foot.x(), stuck.end().x(), what + ": the bot left the column it hangs in: " + stuck);
			assertEquals(foot.z(), stuck.end().z(), what + ": the bot left the column it hangs in: " + stuck);
			assertTrue(stuck.end().y() >= FEET_Y, what + ": the bot fell off the column's foot: " + stuck);
		}
	}

	/**
	 * @return whether the path carries a {@link PathMove#PARKOUR} point landing on
	 *         {@code goal}
	 */
	private static boolean leapsTo(Parkour run, Point goal) {
		for (int i = 0; i < run.moves().size(); i++) {
			if (run.moves().get(i) == PathMove.PARKOUR && run.points().get(i).equals(goal)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @return the first tick whose location stands on the upper rungs with the jump
	 *         key held, which is the tick a climb jump leaves the column on, or -1
	 *         for none
	 */
	private static int aRungJump(Parkour run) {
		for (int i = 0; i < run.locations().size(); i++) {
			if (run.jumpHeld().get(i) && run.locations().get(i).getY() >= FEET_Y + 1.5) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * A 3-wide floor lane with a 1-block gap at dz 0 under a stone ceiling at feet
	 * + 2 over the take-off and the gap, the landing open.
	 */
	private static void lowCeilingGap(Structure structure) {
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, -1);
		structure.fill(-1, FLOOR_Y, 1, 1, FLOOR_Y, 10);
		structure.fill(-1, FLOOR_Y - 1, 0, 1, FLOOR_Y - 1, 0);
		structure.fill(-1, FEET_Y + 2, -10, 1, FEET_Y + 2, 0);
	}

	@Test
	void theBotClearsAGapUnderALowCeilingAtFastestPace() throws Exception {
		var landing = new Point(0, FEET_Y, 3);
		var run = parkourWalk(PathWalkerIT::lowCeilingGap, new Point(0, FEET_Y, -4), landing, Pace.FASTEST,
				Pace.FASTEST);
		assertParkourWalk(run, "gap under a low ceiling at FASTEST", landing, true);
	}

	/**
	 * The Secretariat window: a bottom slab take-off at feet + 0.5 on the lane's
	 * end (dz 0), a 1-block void at dz 1 with stone far below it, a stone ledge
	 * from dz 2 whose top is 0.5 above the take-off's feet, and a stone ceiling
	 * whose bottom is 2.5 above the take-off's floor (the slab's top) over the
	 * take-off and the gap, the ledge open above: an apex of 0.7 over the slab,
	 * landing top 0.2 under it.
	 */
	private static void windowRise(Structure structure) {
		var bottomSlab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, 0);
		for (int dx = -1; dx <= 1; dx++) {
			place(structure, dx, FEET_Y, 0, bottomSlab);
		}
		structure.fill(-1, FLOOR_Y - 1, 1, 1, FLOOR_Y - 1, 1);
		structure.fill(-1, FLOOR_Y, 2, 1, FEET_Y, 10);
		structure.fill(-1, FEET_Y + 3, 0, 1, FEET_Y + 3, 1);
	}

	@Test
	void theBotRisesThroughTheSecretariatWindowAtFastestPace() throws Exception {
		var landing = new Point(0, FEET_Y + 1, 2);
		var run = parkourWalk(PathWalkerIT::windowRise, new Point(0, FEET_Y, -4), landing, Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "Secretariat window at FASTEST", landing, true);
	}

	/**
	 * An open trapdoor row along dz -2 to 2 at feet level, facing east (each leaf
	 * on its west face, so the row is a continuous edge), stone walls two high on
	 * both sides of it, and the floor beyond its south end at dz 3. The bot stands
	 * on the edge.
	 */
	private static void leafRow(Structure structure) {
		structure.platform();
		var leaf = Bukkit.createBlockData("minecraft:oak_trapdoor[facing=east,open=true]");
		var stone = Bukkit.createBlockData("minecraft:stone");
		for (int dz = -2; dz <= 2; dz++) {
			place(structure, 0, FEET_Y, dz, leaf);
			for (int dy = 0; dy <= 1; dy++) {
				place(structure, -1, FEET_Y + dy, dz, stone);
				place(structure, 1, FEET_Y + dy, dz, stone);
			}
		}
	}

	@Test
	void theBotWalksAlongALeafsTopEdgeAndDropsOffAtWalkingPace() throws Exception {
		var landing = new Point(0, FEET_Y, 3);
		var run = parkourWalk(PathWalkerIT::leafRow, new Point(0, FEET_Y + 1, -2), landing, Pace.WALK, Pace.WALK);
		assertParkourWalk(run, "leaf edge at WALK", landing, false);
		assertTrue(run.points().contains(new Point(0, FEET_Y + 1, 0)), "not walked along the edge: " + run.points());
	}

	/**
	 * A ledge at dz -2, one block hanging three above the top edges of a row of
	 * open trapdoor leaves, whose plates stand against the ledge's side of their
	 * cells, and a floor level with those edges on the row's other side (the map's
	 * 123 13 104 over 124 9 104). Posts beside the ledge leave the straight drop as
	 * the only way down.
	 *
	 * @param side
	 *            where the ledge stands along x, seen from the leaves: -1 or 1
	 */
	private static void ledgeOverLeaves(Structure structure, int side) {
		structure.platform();
		var leaf = Bukkit
				.createBlockData("minecraft:oak_trapdoor[facing=" + (side < 0 ? "east" : "west") + ",open=true]");
		var stone = Bukkit.createBlockData("minecraft:stone");
		place(structure, side, FEET_Y + 3, -2, stone);
		for (int dy = 4; dy <= 5; dy++) {
			place(structure, side, FEET_Y + dy, -3, stone);
			place(structure, side, FEET_Y + dy, -1, stone);
		}
		for (int dz = -2; dz <= 2; dz++) {
			place(structure, 0, FEET_Y, dz, leaf);
			place(structure, -side, FEET_Y, dz, stone);
		}
	}

	private static void ledgeDropWalk(int side, Pace pace) throws Exception {
		var landing = new Point(0, FEET_Y, 4);
		var run = parkourWalk(s -> ledgeOverLeaves(s, side), new Point(side, FEET_Y + 4, -2), landing, pace, pace);
		var what = "ledge on side " + side + " at " + pace;
		assertTrue(run.points().contains(new Point(0, FEET_Y + 1, -2)), what + ": no drop onto the leaf: " + run);
		assertParkourWalk(run, what, landing, false);
	}

	@Test
	void theBotDropsOffALedgeOntoALeafsPlateBelowItsEdgeAtWalkingPace() throws Exception {
		ledgeDropWalk(-1, Pace.WALK);
		ledgeDropWalk(1, Pace.WALK);
	}

	@Test
	void theBotDropsOffALedgeOntoALeafsPlateBelowItsEdgeAtFastestPace() throws Exception {
		ledgeDropWalk(-1, Pace.FASTEST);
		ledgeDropWalk(1, Pace.FASTEST);
	}

	@Test
	void theBotStepsDownFromASlabOntoALeafsPlateAgainstItsSide() throws Exception {
		var landing = new Point(0, FEET_Y, 4);
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var run = parkourWalk(s -> {
				ledgeOverLeaves(s, -1);
				for (int dz = -3; dz <= -1; dz++) {
					for (int dy = 3; dy <= 5; dy++) {
						dig(s, -1, FEET_Y + dy, dz);
					}
				}
				place(s, -1, FEET_Y + 1, -2, Bukkit.createBlockData("minecraft:stone_slab[type=bottom]"));
				// Walled on its other sides: the straight step is the only way down.
				for (int dy = 1; dy <= 3; dy++) {
					place(s, -2, FEET_Y + dy, -2, Bukkit.createBlockData("minecraft:stone"));
					place(s, -1, FEET_Y + dy, -3, Bukkit.createBlockData("minecraft:stone"));
					place(s, -1, FEET_Y + dy, -1, Bukkit.createBlockData("minecraft:stone"));
				}
			}, new Point(-1, FEET_Y + 2, -2), landing, pace, pace);
			var what = "slab step at " + pace;
			assertTrue(run.points().contains(new Point(0, FEET_Y + 1, -2)), what + ": not onto the leaf: " + run);
			assertParkourWalk(run, what, landing, false);
		}
	}

	/**
	 * The ledge's drop from many run-ups, with nothing beside the plate to catch
	 * the body: it leaves the ledge at another point of its stride each time, and
	 * the plate holds its centre over less than a fifth of a block. A body that
	 * misses it falls into the leaf's cell, a block below.
	 */
	@Test
	void theBotLandsOnThePlateWhereverItsStrideLeavesTheLedge() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		var missed = new ArrayList<String>();
		try {
			PaperServer.onMain(() -> {
				ledgeOverLeaves(structure, -1);
				for (int dx = -6; dx <= -2; dx++) {
					place(structure, dx, FEET_Y + 3, -2, Bukkit.createBlockData("minecraft:stone"));
				}
				for (int dz = -2; dz <= 2; dz++) {
					dig(structure, 1, FEET_Y, dz);
				}
				return null;
			});
			var to = at(structure, 0, FEET_Y, 4);
			for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
				for (int i = 0; i < 12; i++) {
					var from = at(structure, i % 2 == 0 ? -1 : -4, FEET_Y + 4, -2).add(i * 0.06 - 0.36, 0, 0);
					var path = find(from, to, pace);
					var bot = PaperServer.onMain(() -> roster.spawn(NAME, from));
					PaperServer.awaitTicks(5);
					walk = start(bot, w -> {
						w.setPace(pace);
						w.follow(path);
					});
					awaitDone(walk);
					var what = pace + " from x " + (from.getX() - structure.cx);
					assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), walk.phases(), what);
					// Along the row, before the walk drops off its south end.
					double lowest = walk.locations.stream().filter(l -> l.getZ() < structure.cz + 2.5)
							.mapToDouble(Location::getY).min().orElseThrow();
					if (lowest < FEET_Y + 1 - 0.01) {
						missed.add(what + " fell to " + (lowest - FEET_Y));
					}
					PaperServer.onMain(() -> {
						roster.remove(bot);
						return null;
					});
					walk = null;
				}
			}
			assertEquals(List.of(), missed, "drops past the plate");
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	/**
	 * A 3-wide lane whose 1-block water gap at dz 1 (water at the floor level) lies
	 * between a bank at dz 0 and a far bank from dz 2, with an open trapdoor leaf
	 * at feet level on the far bank's first block: its top edge is the landing, a
	 * block up. The bank goes on past the leaf and one level higher from dz 3, so
	 * the body that overshoots the leaf stands on real floor as high as the leaf's
	 * own top: under Story 7.16's Package A5 that is what makes a leaf the body
	 * does not come from a landing, the reading the map's Jardin bank gives. The
	 * plate stands opposite its facing, so {@code facing=east} nails it to the west
	 * edge, a side edge for a hop that runs south.
	 */
	private static void pondWithLeaf(Structure structure) {
		var water = Bukkit.createBlockData("minecraft:water");
		var leaf = Bukkit.createBlockData("minecraft:oak_trapdoor[facing=east,open=true]");
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, 0);
		structure.fill(-1, FLOOR_Y, 2, 1, FLOOR_Y, 10);
		structure.fill(-1, FEET_Y, 3, 1, FEET_Y, 10);
		for (int dx = -1; dx <= 1; dx++) {
			place(structure, dx, FLOOR_Y, 1, water);
		}
		place(structure, 0, FEET_Y, 2, leaf);
	}

	@Test
	void theBotJumpsTheGapOverWaterOntoALeafsEdgeAtWalkingPace() throws Exception {
		var landing = new Point(0, FEET_Y + 1, 2);
		var run = parkourWalk(PathWalkerIT::pondWithLeaf, new Point(0, FEET_Y, -3), landing, Pace.WALK, Pace.WALK);
		assertTrue(run.moves().contains(PathMove.GAP_JUMP) || run.moves().contains(PathMove.PARKOUR),
				"not jumped: " + run);
		assertParkourWalk(run, "gap over water at WALK", landing, false);
	}

	@Test
	void aDiagonalTheWalkingPaceCannotMakeStopsTheBotOnTheTakeOff() throws Exception {
		var takeOff = new Point(0, FEET_Y, 0);
		var run = parkourWalk(s -> diagonalGap(s, 2, 2), takeOff, new Point(2, FEET_Y, 2), Pace.FASTEST, Pace.WALK);
		assertStuckOnTheTakeOff(run, "diagonal gap searched at FASTEST, walked at WALK", takeOff);
	}

	@Test
	void aNeoTheWalkingPaceCannotMakeStopsTheBotOnTheTakeOff() throws Exception {
		var takeOff = new Point(0, FEET_Y, 0);
		var run = parkourWalk(PathWalkerIT::neoPillar, takeOff, new Point(2, FEET_Y, 1), Pace.FASTEST, Pace.WALK);
		assertStuckOnTheTakeOff(run, "neo searched at FASTEST, walked at WALK", takeOff);
	}

	@Test
	void aHeadHitterTheWalkingPaceCannotMakeStopsTheBotOnTheTakeOff() throws Exception {
		var takeOff = new Point(0, FEET_Y, -1);
		var run = parkourWalk(PathWalkerIT::lowCeilingGap, new Point(0, FEET_Y, -4), new Point(0, FEET_Y, 3),
				Pace.FASTEST, Pace.WALK);
		assertStuckOnTheTakeOff(run, "gap under a low ceiling searched at FASTEST, walked at WALK", takeOff);
	}

	@Test
	void theSecretariatWindowIsStuckOnItsSlabAtWalkingPace() throws Exception {
		var takeOff = new Point(0, FEET_Y, 0);
		var run = parkourWalk(PathWalkerIT::windowRise, new Point(0, FEET_Y, -4), new Point(0, FEET_Y + 1, 2),
				Pace.FASTEST, Pace.WALK);
		assertStuckOnTheTakeOff(run, "Secretariat window searched at FASTEST, walked at WALK", takeOff);
	}

	/**
	 * A glass pane connected east and west: its east and west faces set, so a strip
	 * of them runs along x.
	 */
	private static BlockData paneDataEW() {
		return Material.WHITE_STAINED_GLASS_PANE.createBlockData(d -> {
			var panes = (MultipleFacing) d;
			panes.setFace(BlockFace.EAST, true);
			panes.setFace(BlockFace.WEST, true);
		});
	}

	/**
	 * {@link #windowRise}'s window with a 2-high strip of {@link #paneDataEW()}
	 * panes standing on the ledge along dx 0 to 2 at dz 2, where the hop lands. The
	 * ledge goes on clear to dx 3, and the lane's floor ends at dz 0 with the
	 * take-off row's bottom slabs at feet level over it. {@code jamb} leaves an oak
	 * fence standing on the slab east of the lane's, so the only way onto the strip
	 * is the hop straight along dz from the lane's own slab; without it the bot may
	 * take the diagonal hop onto the pane's own cell. The lintel stands one block
	 * over {@link #windowRise}'s: a diagonal hop flies longer than the straight
	 * one, and its fuller sprint-jump apex - the rise's whole block and then some -
	 * would clip a reveal 2.5 high and come down on the ledge's face. The panes'
	 * collision boxes, read on the main thread as they are placed, come out through
	 * {@code panes}.
	 */
	private static void windowPane(Structure structure, boolean jamb, List<BoundingBox> panes) {
		var bottomSlab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
		var fence = Bukkit.createBlockData("minecraft:oak_fence");
		var pane = paneDataEW();
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, 0);
		for (int dx = -1; dx <= 1; dx++) {
			if (dx == 1 && jamb) {
				place(structure, dx, FEET_Y, 0, fence);
			} else {
				place(structure, dx, FEET_Y, 0, bottomSlab);
			}
		}
		structure.fill(-1, FLOOR_Y - 1, 1, 1, FLOOR_Y - 1, 1);
		structure.fill(-1, FLOOR_Y, 2, 3, FEET_Y, 10);
		structure.fill(-1, FEET_Y + 4, 0, 1, FEET_Y + 4, 1);
		for (int dx = 0; dx <= 2; dx++) {
			for (int dy = 0; dy <= 1; dy++) {
				place(structure, dx, FEET_Y + 1 + dy, 2, pane);
				panes.addAll(collisionBoxes(structure, dx, FEET_Y + 1 + dy, 2));
			}
		}
	}

	/**
	 * The bot never rode a pane: on no tick of {@code run} does its body box
	 * intersect one of the {@code panes}' collision boxes.
	 */
	private static void assertNeverTouchedPanes(Parkour run, List<BoundingBox> panes, String what) {
		var touched = new ArrayList<String>();
		for (int i = 0; i < run.locations().size(); i++) {
			var body = bodyBox(run.locations().get(i));
			if (panes.stream().anyMatch(body::overlaps)) {
				touched.add("tick " + i + " " + run.locations().get(i));
			}
		}
		assertEquals(List.of(), touched, what + ": the body touched a pane's collision box");
	}

	@Test
	void theBotHopsThroughTheWindowOntoThePanesTakeOffSideAndWalksTheStrip() throws Exception {
		// Story 7.16 B6a: the jamb's fence leaves the lane's slab the only take-off,
		// so the hop flies straight along dz onto the pane's cell and lands in the
		// band beside the panes, on the take-off's side, and the walk along the strip
		// stays in it to the clear ledge past their end.
		var panes = new ArrayList<BoundingBox>();
		var goal = new Point(3, FEET_Y + 1, 2);
		var run = parkourWalk(s -> windowPane(s, true, panes), new Point(0, FEET_Y, -4), goal, Pace.FASTEST,
				Pace.FASTEST);
		assertParkourWalk(run, "window panes straight at FASTEST", new Point(3, FEET_Y + 1, 1), true);
		assertTrue(run.points().contains(new Point(0, FEET_Y + 1, 2)), "not hopped onto the pane's cell: " + run);
		assertNeverTouchedPanes(run, panes, "window panes straight at FASTEST");
	}

	@Test
	void theBotMakesTheWindowSTwoByDiagonalOntoThePanesTakeOffSide() throws Exception {
		// The same window with the jamb gone: the bot takes the diagonal hop onto a
		// pane's own cell, and even flying across x it lands beside the panes on the
		// take-off's side, since the flight runs further along dz than x.
		var panes = new ArrayList<BoundingBox>();
		var goal = new Point(1, FEET_Y + 1, 2);
		var run = parkourWalk(s -> windowPane(s, false, panes), new Point(0, FEET_Y, -4), goal, Pace.FASTEST,
				Pace.FASTEST);
		assertCleanParkourWalk(run, "window panes diagonal at FASTEST", true);
		assertEquals(goal, run.arrival(), "not on the pane's cell: " + run);
		// It flies across x, and rests along the strip past the block it reached.
		assertEquals(FEET_Y + 1, run.end().y(), "off the ledge: " + run);
		assertEquals(1, run.end().z(), "not beside the panes, on the take-off's side: " + run);
		// The name is a two-by diagonal, not just a walk onto the pane's cell: a
		// straight hop from the dx 1 slab lands the same cell (the sibling test's own
		// move), and P2's time-based costs could flip that tie silently. Pin that the
		// PARKOUR stride which lands on the pane's cell changed both axes off its
		// take-off, the way the straight sibling pins its landing with
		// points().contains.
		int hop = -1;
		for (int i = 1; i < run.moves().size(); i++) {
			if (run.moves().get(i) == PathMove.PARKOUR && run.points().get(i).equals(goal)) {
				hop = i;
				break;
			}
		}
		assertTrue(hop >= 0, "no PARKOUR hop onto the pane's cell " + goal + ": " + run);
		var takeOff = run.points().get(hop - 1);
		var landing = run.points().get(hop);
		assertTrue(takeOff.x() != landing.x() && takeOff.z() != landing.z(),
				"the hop onto the pane's cell was not diagonal: " + takeOff + " -> " + landing + " " + run);
		assertNeverTouchedPanes(run, panes, "window panes diagonal at FASTEST");
	}

	// Story 7.16 B6b: a landing whose only floor is a leaf's
	// plate, on real blocks. The arc of a hop flies further
	// than that plate is wide, so the flight brakes in the air
	// - PathWalkerTest pins the keys it writes - and these
	// rows are what the brake is for: the bot comes down on
	// the plate and stands there once the walker lets go of its
	// keys, over a shaft that holds nothing else.

	/**
	 * Stone at the shaft's bottom: four below the floor, so a missed landing hurts.
	 */
	private static final int SHAFT_Y = FLOOR_Y - 4;

	/**
	 * A lane three wide along dz -10 to -1, the whole plane past it dug out to a
	 * shaft four blocks deep, and one cell {@code (dx, dz)} of that shaft holding
	 * nothing but an open trapdoor leaf against its north edge. The lane's end is
	 * the only take-off and the plate the only floor of the landing: a body that
	 * overshoots the leaf, or is stopped short of it past the lane, has nothing
	 * under it and falls.
	 */
	private static void leafPlate(Structure structure, int dx, int dz) {
		var leaf = Bukkit.createBlockData("minecraft:oak_trapdoor[facing=south,open=true]");
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, -1);
		structure.fill(-1, SHAFT_Y, 0, 10, SHAFT_Y, 10);
		for (int x = -1; x <= 10; x++) {
			for (int z = 0; z <= 10; z++) {
				dig(structure, x, FLOOR_Y, z);
			}
		}
		place(structure, dx, FLOOR_Y, dz, leaf);
	}

	/**
	 * A hop onto a plate, walked clean: arrived on the leaf's cell at the feet
	 * level the plate's top carries, with no {@code PlayerFailMoveEvent} and no
	 * damage, and never below that level - which is the brake's whole point, since
	 * the shaft under the landing takes a body that comes down past the plate. The
	 * ten settled ticks after the arrival, with its keys let go, are where the
	 * brake left it.
	 */
	private static void assertHoppedOnThePlate(Parkour run, String what, int dx, int dz, PathMove stride) {
		assertTrue(run.moves().contains(stride), what + ": not hopped onto the plate: " + run);
		assertParkourWalk(run, what, new Point(dx, FEET_Y, dz), stride == PathMove.PARKOUR);
	}

	/**
	 * A plate the search gives no hop to: its path is all walking moves, and the
	 * bot driven at that pace stops on the lane's floor at the shaft's edge - never
	 * flown, never fallen, and no {@code PlayerFailMoveEvent}.
	 */
	private static void assertNoHopOffered(Parkour run, String what) {
		assertTrue(run.moves().stream().noneMatch(m -> m == PathMove.PARKOUR || m == PathMove.GAP_JUMP),
				what + ": a hop was offered to a plate no arc reaches: " + run);
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), run.phases(), what + ": not stuck: " + run);
		assertTrue(run.lowestFeet() >= FEET_Y - 0.01, what + ": fell to " + run.lowestFeet() + ": " + run);
		assertEquals(run.healthBefore(), run.healthAfter(), 1e-3, what + ": health changed: " + run);
		assertEquals(0, run.fails(), what + ": PlayerFailMoveEvent fired: " + run);
	}

	@Test
	void theBotBrakesATwoBlockGapOntoALeafsPlateAtSprintPace() throws Exception {
		// Two void cells between the lane and the leaf, flown
		// from the lane's end: the search reads the stride as a
		// gap jump.
		var run = parkourWalk(s -> leafPlate(s, 0, 2), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 2), Pace.FASTEST,
				Pace.FASTEST);
		assertHoppedOnThePlate(run, "leaf plate across a 2-block gap at FASTEST", 0, 2, PathMove.GAP_JUMP);
	}

	@Test
	void theBotBrakesAThreeBlockGapOntoALeafsPlateAtSprintPace() throws Exception {
		// Three void cells: the sprint's arc reaches past the
		// plate by a block and more, so the brake alone is what
		// keeps the body on the leaf.
		var run = parkourWalk(s -> leafPlate(s, 0, 3), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 3), Pace.FASTEST,
				Pace.FASTEST);
		assertHoppedOnThePlate(run, "leaf plate across a 3-block gap at FASTEST", 0, 3, PathMove.GAP_JUMP);
	}

	@Test
	void theBotBrakesAOneBlockGapOntoALeafsPlateAtWalkingPace() throws Exception {
		// The one gap a walking body makes at all: a plate one
		// cell past the lane, leapt without sprinting, and
		// braked the same way.
		var run = parkourWalk(s -> leafPlate(s, 0, 1), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 1), Pace.WALK,
				Pace.WALK);
		assertHoppedOnThePlate(run, "leaf plate across a 1-block gap at WALK", 0, 1, PathMove.GAP_JUMP);
	}

	@Test
	void theBotBrakesDiagonalGapsOntoALeafsPlateAtSprintPace() throws Exception {
		// The landing one cell off the lane, at the two reaches
		// the sprint makes: the brake holds the flight on its
		// line, where the heading it aimed at would turn about
		// as the body came level with the plate.
		for (int dz : new int[]{1, 2}) {
			var run = parkourWalk(s -> leafPlate(s, 1, dz), new Point(0, FEET_Y, -5), new Point(1, FEET_Y, dz),
					Pace.FASTEST, Pace.FASTEST);
			assertHoppedOnThePlate(run, "leaf plate diagonal at dz " + dz + " at FASTEST", 1, dz, PathMove.PARKOUR);
		}
	}

	@Test
	void aPlateAcrossAFourBlockGapIsNoHopTheSprintMakes() throws Exception {
		// Measured, not forced: four void cells is further than
		// the arc carries, so the search offers no hop at all -
		// only a walk, which stops the bot on the lane's floor
		// at the shaft's edge.
		var run = parkourWalk(s -> leafPlate(s, 0, 4), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 4), Pace.FASTEST,
				Pace.FASTEST);
		assertNoHopOffered(run, "leaf plate across a 4-block gap at FASTEST");
	}

	@Test
	void aPlateAcrossATwoBlockGapIsNoHopTheWalkingPaceMakes() throws Exception {
		// The same refusal at the walking pace: its leap reaches
		// a plate one cell past the lane, not two, and the
		// search says so before the bot ever moves.
		var run = parkourWalk(s -> leafPlate(s, 0, 2), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 2), Pace.WALK,
				Pace.WALK);
		assertNoHopOffered(run, "leaf plate across a 2-block gap at WALK");
	}

	// Story 7.16's review W5 (IT): the leaf a hop takes off from. The search
	// charges
	// a take-off standing on an open trapdoor's plate by the side the panel is
	// nailed
	// to - the edge the body comes from loses the floor
	// ParkourReach.NEAR_TAKE_OFF_BACK
	// blocks early, a far or side one leaves the flight where a full block's is -
	// and
	// records that side in the hint beside the hop (0 block, 1 far, 2 near, 3 side)
	// for the walker to seam the hop inside the plate's band. These rows put the
	// plate
	// at the take-off of a water crossing, where the stride is a PARKOUR one rather
	// than B6b's plain gap jump, and read the code off the path that was walked.
	// Paper
	// nails an open trapdoor's panel to the edge opposite its facing (the readings
	// BlockModelTest's shapes and the collision shapes read on the server fix), so
	// for
	// the hop running +z from the lane: facing south is the near, entry edge,
	// facing
	// north the far one, and facing west a side.

	/**
	 * A lane three wide along dz -10 to -2 ending at a take-off row of stone at dx
	 * ±1 with an open oak trapdoor leaf (bottom half, the given facing) at dx 0, a
	 * 2-cell water crossing at dz 0 to 1 in a basin sealed with stone below and
	 * beside, and a landing bank of stone from dz 2: searched at FASTEST from (0,
	 * {@code FEET_Y}, -5) to (0, {@code FEET_Y}, 2), the leaf is the only take-off
	 * and the hop over the water the only crossing - the water cells keep a plain
	 * gap jump from being offered, so the stride carries the hint's take-off code.
	 */
	private static void leafTakeOff(Structure structure, BlockFace facing) {
		var leaf = (TrapDoor) Bukkit.createBlockData("minecraft:oak_trapdoor");
		leaf.setFacing(facing);
		leaf.setOpen(true);
		var water = Bukkit.createBlockData("minecraft:water");
		structure.fill(-1, FLOOR_Y, -10, 1, FLOOR_Y, -2);
		structure.fill(-1, FLOOR_Y, -1, 1, FLOOR_Y, 1);
		structure.fill(-1, FLOOR_Y - 1, -1, 1, FLOOR_Y - 1, 1);
		structure.fill(-1, FLOOR_Y, 2, 1, FLOOR_Y, 10);
		place(structure, 0, FLOOR_Y, 0, water);
		place(structure, 0, FLOOR_Y, 1, water);
		place(structure, 0, FLOOR_Y, -1, leaf);
	}

	/**
	 * The take-off the search recorded beside the run's one PARKOUR stride: the
	 * hint's {@link HintedPathResult#getHop} at the hop's index, one of
	 * {@link ParkourReach#TAKE_OFF_BLOCK} and its plate codes.
	 */
	private static void assertRecordedTakeOff(Parkour run, int code, String what) {
		int hop = -1;
		for (int i = 1; i < run.moves().size(); i++) {
			if (run.moves().get(i) == PathMove.PARKOUR) {
				assertEquals(-1, hop, what + ": two PARKOUR strides: " + run);
				hop = i;
			}
		}
		assertTrue(hop >= 0, what + ": no PARKOUR stride: " + run);
		assertEquals(code, run.takeOffs().get(hop), what + ": the hop recorded another take-off: " + run);
	}

	@Test
	void theBotHopsOffANearLeafPlateAcrossTheWaterAtFastestPace() throws Exception {
		// The panel nailed to the edge the body steps onto the leaf from: the search
		// charges the stride the plate's back-off and records the near code, and the
		// walker seams the hop inside the band - the key goes down on a tick the
		// server still had the bot on the ground, not after the fall had begun. That
		// early leaving carries the arc a stride: over a plain bank with no leaf band
		// to brake in, the bot comes down arrived a cell past the goal block, the
		// crossing made and nothing under it missed.
		var run = parkourWalk(s -> leafTakeOff(s, BlockFace.SOUTH), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 2),
				Pace.FASTEST, Pace.FASTEST);
		assertRecordedTakeOff(run, ParkourReach.TAKE_OFF_NEAR_PLATE, "near leaf take-off across water at FASTEST");
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(),
				"near leaf take-off across water at FASTEST: not arrived: " + run);
		assertEquals(0, run.end().x(), "the landing left the bank's column: " + run);
		assertTrue(run.end().z() >= 2, "never crossed the water: " + run);
		assertTrue(run.lowestFeet() >= FEET_Y - 0.01, "fell to " + run.lowestFeet() + ": " + run);
		assertEquals(run.healthBefore(), run.healthAfter(), 1e-3, "health changed: " + run);
		assertEquals(0, run.fails(), "PlayerFailMoveEvent fired: " + run);
		int leap = run.jumpHeld().indexOf(true);
		assertTrue(leap > 0, "no jump was pressed for the hop: " + run);
		assertTrue(run.grounded().get(leap - 1), "the jump did not leave the ground: " + run);
	}

	@Test
	void theBotHopsOffAFarLeafPlateAcrossTheWaterAtFastestPace() throws Exception {
		// The panel across the edge the body leaps over: it charges nothing a full
		// block does not, records the far code, and leaves the walker's seam at the
		// plain GAP_TAKEOFF - a clean hop onto the bank.
		var run = parkourWalk(s -> leafTakeOff(s, BlockFace.NORTH), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 2),
				Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "far leaf take-off across water at FASTEST", new Point(0, FEET_Y, 2), true);
		assertRecordedTakeOff(run, ParkourReach.TAKE_OFF_FAR_PLATE, "far leaf take-off across water at FASTEST");
	}

	@Test
	void theBotHopsOffASideLeafPlateAcrossTheWaterAtFastestPace() throws Exception {
		// The panel along the lane's side (nailed east, facing west): neither edge of
		// the hop's line, the side code, and the straight flight holds the plate's
		// band to the plain seam and lands on the bank.
		var run = parkourWalk(s -> leafTakeOff(s, BlockFace.WEST), new Point(0, FEET_Y, -5), new Point(0, FEET_Y, 2),
				Pace.FASTEST, Pace.FASTEST);
		assertParkourWalk(run, "side leaf take-off across water at FASTEST", new Point(0, FEET_Y, 2), true);
		assertRecordedTakeOff(run, ParkourReach.TAKE_OFF_SIDE_PLATE, "side leaf take-off across water at FASTEST");
	}

	// Story 7.17 (package W4b): the swim walked to a goal, search and walker
	// together on real blocks. Every pool sits in a sealed stone basin, so no
	// water flows out of it and a body in it stands or floats on stone: a pool
	// crossed, a body teleported into a deep pool far off its walk, and a body
	// put into a shallow pond beside the hop its path made over it.

	/**
	 * A goal walk through water: the walker's statuses, the bot's end and goal, its
	 * health before, lowest and after, the lowest air it had and whether it ever
	 * lost any (eyes under the surface), whether its feet ever stood in a water
	 * cell, the {@code PlayerFailMoveEvent} count, the moves of the first path the
	 * walker adopted, the tick of the drop ({@code -1} with none) and whether its
	 * teleport was accepted ({@code null} with none), the moves of the path it
	 * drove when it was dropped, where it was dropped ({@code null} unless the
	 * teleport was made), the first point of the first path adopted after the drop,
	 * and a tick-by-tick trace.
	 */
	private record SwimRun(List<WalkStatus> statuses, List<WalkStatus> phases, Location end, Location goal,
			double healthBefore, double lowestHealth, double healthAfter, int lowestAir, boolean wentUnder,
			boolean wetFeet, int fails, List<PathMove> firstMoves, int dropTick, Boolean teleported,
			List<PathMove> movesAtDrop, Location drop, Location adoptedStart, String trace) {

		@Override
		public String toString() {
			return "SwimRun[phases=" + phases + ", end=" + end + ", goal=" + goal + ", health=" + healthBefore + "/"
					+ lowestHealth + "/" + healthAfter + ", lowestAir=" + lowestAir + ", wentUnder=" + wentUnder
					+ ", wetFeet=" + wetFeet + ", fails=" + fails + ", firstMoves=" + firstMoves + ", dropTick="
					+ dropTick + ", teleported=" + teleported + ", movesAtDrop=" + movesAtDrop + ", drop=" + drop
					+ ", adoptedStart=" + adoptedStart + ", trace=" + trace + "]";
		}

		/** Asserts the drop was made, once, and its teleport accepted. */
		void assertDropped(String what) {
			assertTrue(dropTick >= 0, what + ": never dropped: " + this);
			assertEquals(Boolean.TRUE, teleported, what + ": the drop teleport was refused: " + this);
		}
	}

	/** @return the moves of {@code path}, empty if it carries no hints */
	private static List<PathMove> movesOf(PathResult path) {
		var moves = new ArrayList<PathMove>();
		if (path instanceof HintedPathResult hinted) {
			for (int i = 0; i < path.getPoints().size(); i++) {
				moves.add(hinted.getMove(i));
			}
		}
		return moves;
	}

	/**
	 * Builds {@code build}, spawns the bot at ({@code startDx}, {@code FEET_Y},
	 * {@code startDz}) and walks it to the goal at {@code pace} with the real
	 * finder. If {@code dropAt} is set, on the first tick the walker drives a path
	 * with the bot's z at least {@code dropFromDz} from the centre column, the bot
	 * is teleported to the middle of that block (relative to the centre column, the
	 * y absolute, its look kept), once; the test asserts what the teleport answered
	 * once the walk is over. Waits for the walk to end and 10 ticks more.
	 */
	private static SwimRun swimWalk(Consumer<Structure> build, int startDx, int startDz, Point goalAt, Pace pace,
			Point dropAt, double dropFromDz) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				build.accept(structure);
				return null;
			});
			var bot = spawn(roster, structure, startDx, startDz);
			register(events);
			var goal = at(structure, goalAt.x(), goalAt.y(), goalAt.z());
			var dropTarget = dropAt == null ? null : at(structure, dropAt.x(), dropAt.y(), dropAt.z());
			var finder = instantFinder();
			var health = new double[]{PaperServer.onMain(() -> bot.player().getHealth()), Double.POSITIVE_INFINITY};
			var air = new int[]{Integer.MAX_VALUE};
			var flags = new boolean[2];
			var dropTick = new int[]{-1};
			var teleported = new Boolean[1];
			var paths = new ArrayList<PathResult>();
			var firstPath = new PathResult[1];
			var firstMoves = new ArrayList<PathMove>();
			var movesAtDrop = new ArrayList<PathMove>();
			var airs = new ArrayList<Integer>();
			walk = start(bot, w -> {
				w.setPace(pace);
				w.walkTo(goal, finder, PathRule.ANY);
			}, w -> {
				var player = w.bot.player();
				var location = player.getLocation();
				health[1] = Math.min(health[1], player.getHealth());
				air[0] = Math.min(air[0], player.getRemainingAir());
				airs.add(player.getRemainingAir());
				flags[0] |= player.getRemainingAir() < player.getMaximumAir();
				flags[1] |= location.getBlock().getType() == Material.WATER;
				var path = w.walker.getPath();
				paths.add(path);
				if (path != null && firstPath[0] == null) {
					firstPath[0] = path;
					firstMoves.addAll(movesOf(path));
				}
				if (dropTarget != null && dropTick[0] < 0 && path != null
						&& location.getZ() - structure.cz >= dropFromDz) {
					movesAtDrop.addAll(movesOf(path));
					var to = dropTarget.clone();
					to.setYaw(location.getYaw());
					to.setPitch(location.getPitch());
					dropTick[0] = paths.size() - 1;
					teleported[0] = player.teleport(to);
				}
			});
			awaitDone(walk);
			PaperServer.awaitTicks(10);
			var w = walk;
			return PaperServer.onMain(() -> {
				Location adoptedStart = null;
				if (dropTick[0] >= 0) {
					var atDrop = paths.get(dropTick[0]);
					var after = new ArrayList<>(paths.subList(dropTick[0] + 1, paths.size()));
					after.add(w.walker.getPath());
					for (var path : after) {
						if (path != null && path != atDrop) {
							adoptedStart = path.getPoints().getFirst();
							break;
						}
					}
				}
				var trace = new StringBuilder();
				for (int i = 0; i < w.locations.size(); i++) {
					var l = w.locations.get(i);
					trace.append(String.format("%n  tick %d %s at (%.2f, %.2f, %.2f) air %d jump %b ground %b", i,
							w.statuses.get(i), l.getX() - structure.cx, l.getY(), l.getZ() - structure.cz, airs.get(i),
							w.jumpHeld.get(i), w.grounded.get(i)));
				}
				return new SwimRun(List.copyOf(w.statuses), w.phases(), bot.player().getLocation(), goal, health[0],
						Math.min(health[1], bot.player().getHealth()), bot.player().getHealth(), air[0], flags[0],
						flags[1], events.fails.size(), List.copyOf(firstMoves), dropTick[0], teleported[0],
						List.copyOf(movesAtDrop), dropTick[0] >= 0 ? dropTarget : null, adoptedStart, trace.toString());
			});
		} finally {
			cleanUp(roster, structure, events, walk);
		}
	}

	/**
	 * What every swim row asks: arrived at the goal with no STUCK on any tick, no
	 * {@code PlayerFailMoveEvent}, health never changed, and air never below
	 * {@link PathWalker#BREATH_GUARD}. That last bound is a floor, not a test of
	 * the guard: no row keeps the head under long enough (170 ticks from full air)
	 * for the guard to act, and each row asserts whether the eyes went under at all
	 * on its own.
	 */
	private static void assertSwamClean(SwimRun run, String what) {
		assertFalse(run.statuses().contains(WalkStatus.STUCK), what + ": STUCK: " + run);
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), what + ": not arrived: " + run);
		assertTrue(horizontalDistance(run.end(), run.goal()) <= PathWalker.ARRIVAL_RADIUS,
				what + ": arrived away from the goal: " + run);
		assertEquals(0, run.fails(), what + ": PlayerFailMoveEvent fired: " + run);
		assertEquals(run.healthBefore(), run.lowestHealth(), 1e-3, what + ": health dropped: " + run);
		assertEquals(run.healthBefore(), run.healthAfter(), 1e-3, what + ": health changed: " + run);
		assertTrue(run.lowestAir() >= PathWalker.BREATH_GUARD,
				what + ": air fell to " + run.lowestAir() + " under " + PathWalker.BREATH_GUARD + ": " + run);
	}

	/**
	 * The walker searched again from the water: the first path it adopted after the
	 * drop starts within 2 blocks of the drop point.
	 */
	private static void assertSearchedFromTheDrop(SwimRun run, String what) {
		assertNotNull(run.adoptedStart(), what + ": no path adopted after the drop: " + run);
		assertTrue(run.adoptedStart().distance(run.drop()) <= 2, what + ": the re-searched path starts "
				+ run.adoptedStart().distance(run.drop()) + " blocks from the drop: " + run);
	}

	/**
	 * A 3-wide lane along dz -10 to 10 walled three high at dx ±2, with a pool 3
	 * wide, 4 long and 2 deep sunk in its floor at dz 0 to 3 (water at
	 * {@code FLOOR_Y - 1} and {@code FLOOR_Y}) in a stone basin: the water is the
	 * only road from one end to the other, and 4 cells across it is wider than
	 * {@code AStarSearch.MAX_GAP} (3 at every pace but WALK), so no gap jump spans
	 * it.
	 */
	private static void poolAcross(Structure structure) {
		var water = Material.WATER.createBlockData();
		structure.fill(-2, FLOOR_Y, -10, 2, FLOOR_Y, 10);
		structure.fill(-2, FEET_Y, -10, -2, FEET_Y + 2, 10).fill(2, FEET_Y, -10, 2, FEET_Y + 2, 10);
		structure.fill(-2, FLOOR_Y - 2, -1, 2, FLOOR_Y - 1, 4);
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = 0; dz <= 3; dz++) {
				place(structure, dx, FLOOR_Y - 1, dz, water);
				place(structure, dx, FLOOR_Y, dz, water);
			}
		}
	}

	@Test
	void theBotSwimsAcrossAPoolToItsGoalOnTheFarFloor() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var what = "pool crossed at " + pace;
			var run = swimWalk(PathWalkerIT::poolAcross, 0, -7, new Point(0, FEET_Y, 8), pace, null, 0);
			assertSwamClean(run, what);
			assertTrue(run.wetFeet(), what + ": never entered the water: " + run);
			assertTrue(run.firstMoves().contains(PathMove.SWIM), what + ": the first path swims nothing: " + run);
			assertFalse(run.firstMoves().contains(PathMove.GAP_JUMP) || run.firstMoves().contains(PathMove.PARKOUR),
					what + ": the first path jumps the pool: " + run);
			// The body swims the pool at its surface, held up on the jump key, and
			// climbs out by the bank exit with its eyes above the water: measured at
			// both paces, no air is ever lost.
			assertFalse(run.wentUnder(), what + ": the eyes went under crossing the pool: " + run);
		}
	}

	/**
	 * The highest bank the search lets a body climb out of the water onto,
	 * {@code SwimReach.BANK_RISE_MAX} over it: the walker rides it out.
	 */
	@Test
	void theBotClimbsOutOfTheWaterOntoTheHighestBank() throws Exception {
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var run = swimWalk(s -> PathFinderIT.bankLane(s, 2), 0, 0, new Point(0, FEET_Y + 1, 3), pace, null, 0);
			assertSwamClean(run, "the +1.5 bank at " + pace);
		}
	}

	/**
	 * The full platform with a pool 3 by 3 and 3 deep sunk in it at dx 4 to 6, dz
	 * -1 to 1 (water at {@code FLOOR_Y - 2} to {@code FLOOR_Y}) in a stone basin,
	 * its surface level with the floor around it.
	 */
	private static void deepPoolBeside(Structure structure) {
		var water = Material.WATER.createBlockData();
		structure.platform();
		structure.fill(3, FLOOR_Y - 3, -2, 7, FLOOR_Y - 1, 2);
		for (int dx = 4; dx <= 6; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				for (int y = FLOOR_Y - 2; y <= FLOOR_Y; y++) {
					place(structure, dx, y, dz, water);
				}
			}
		}
	}

	@Test
	void aBotDroppedIntoADeepPoolSearchesAgainFromTheWaterAndArrives() throws Exception {
		// Walking along dx -5 from dz -8 to dz 8; at dz -4 the body is put in the
		// pool's middle, 10 blocks from the path, its feet at the pool's middle
		// level so its eyes are under the surface.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var what = "dropped into a deep pool at " + pace;
			var run = swimWalk(PathWalkerIT::deepPoolBeside, -5, -8, new Point(-5, FEET_Y, 8), pace,
					new Point(5, FLOOR_Y - 1, 0), -4);
			run.assertDropped(what);
			assertSwamClean(run, what);
			assertTrue(run.wentUnder(), what + ": the eyes never went under: " + run);
			assertSearchedFromTheDrop(run, what);
		}
	}

	/**
	 * A 3-wide lane along dz -10 to 10 walled three high at dx ±2, with a 1-deep
	 * pond across it at dz 0 (water at {@code FLOOR_Y}) over a stone basin: the
	 * only dry road over it is a hop from dz -1 to dz 1.
	 */
	private static void shallowPond(Structure structure) {
		var water = Material.WATER.createBlockData();
		structure.fill(-2, FLOOR_Y, -10, 2, FLOOR_Y, 10);
		structure.fill(-2, FEET_Y, -10, -2, FEET_Y + 2, 10).fill(2, FEET_Y, -10, 2, FEET_Y + 2, 10);
		structure.fill(-2, FLOOR_Y - 1, -1, 2, FLOOR_Y - 1, 1);
		for (int dx = -1; dx <= 1; dx++) {
			place(structure, dx, FLOOR_Y, 0, water);
		}
	}

	@Test
	void aBotFallenShortIntoAShallowPondSearchesAgainAndArrives() throws Exception {
		// The Jardin case: the path hops the pond from dz -1 to dz 1. The drop is a
		// staged stand-in for falling short mid-hop: as the body enters the
		// take-off block it is put on the pond's floor at dx -1, a block beside the
		// hop's chord, inside the distance that would read it strayed.
		for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
			var what = "fallen short into a shallow pond at " + pace;
			var run = swimWalk(PathWalkerIT::shallowPond, 0, -7, new Point(0, FEET_Y, 7), pace,
					new Point(-1, FLOOR_Y, 0), -1);
			run.assertDropped(what);
			assertTrue(run.movesAtDrop().contains(PathMove.GAP_JUMP) || run.movesAtDrop().contains(PathMove.PARKOUR),
					what + ": the path did not hop the pond: " + run);
			assertSwamClean(run, what);
			// A 1-deep pond leaves the eyes above its surface: no air is ever lost.
			assertFalse(run.wentUnder(), what + ": the eyes went under in a 1-deep pond: " + run);
			assertSearchedFromTheDrop(run, what);
		}
	}

	// Story 7.23 (package I1): the Jardin's west hedge, the map's blocks
	// rebuilt block for block and walked by the real walker. Before the fix
	// the walker aimed the first plate's point at the middle of its band, the
	// full leaves block beside it stopped the body's box, and vanilla's
	// step-up lifted the body onto the carpet over them (R1): it circled the
	// aim up there until it was STUCK about 40 ticks in, with no failed move.
	// Package W1 clips the band against the neighbour, so the body stands in
	// the room that is really there, and package W2 lines the fastest pace's
	// run-up up before it hops onto the far plate.

	/**
	 * The map's column this course's centre stands for: the plates run along x 187.
	 */
	private static final int HEDGE_X = 187;

	/**
	 * The map's row this course's centre stands for: the hedge runs along z 104.
	 */
	private static final int HEDGE_Z = 104;

	/** The map's feet level, the one this course's {@link #FEET_Y} stands for. */
	private static final int HEDGE_Y = 9;

	/**
	 * The step height the bot that leaves the Jardin walks with: Vi6 gives a player
	 * in the map +0.5 over the vanilla 0.6, and it is that 1.1 which lifts the body
	 * onto the hedge's carpet instead of stopping it at the leaves (R1).
	 */
	private static final double HEDGE_STEP_HEIGHT = 1.1;

	/** The bot's cell on the bank, the map's 187 9 104. */
	private static final Point HEDGE_START = new Point(0, FEET_Y, 0);

	/** The goal's cell past the hedge, the map's 184 9 102. */
	private static final Point HEDGE_GOAL = new Point(-3, FEET_Y, -2);

	/** The plate over the pond, the map's 187 10 103. */
	private static final Point HEDGE_PLATE = new Point(0, FEET_Y + 1, -1);

	/** The hedge's carpet top, the map's 186 11 103. */
	private static final Point HEDGE_CARPET = new Point(-1, FEET_Y + 2, -1);

	/** The far plate one cell west and one north, the map's 185 11 102. */
	private static final Point HEDGE_FAR_PLATE = new Point(-2, FEET_Y + 2, -2);

	/** How many ticks of the trace a hedge row's failure message gives. */
	private static final int HEDGE_TRACE_TICKS = 12;

	/**
	 * The Jardin's west hedge at the Solar Industries side, as the map builds it,
	 * placed block for block at an offset: the bot's cell 187 9 104 is this
	 * course's centre column at {@link #FEET_Y}, so a block stands at
	 * {@code dx = x - 187}, {@code dz = z - 104} and {@code FEET_Y + y - 9} (the
	 * map's y 9 is the feet level, its y 8 the floor). The floor is concrete at x
	 * 182..184, andesite at x 185, grass under the bot and the lane's north end at
	 * 186..187 8 101 and 186..187 8 104..105, and stone at 186 8 102..103. The
	 * hedge is one column thick at x 186 - azalea leaves and flowering azalea
	 * leaves at y 9 and 10 with a moss carpet row along their top at 186 11
	 * 102..105 - and its west face carries spruce trapdoors: the east-facing bottom
	 * halves open as plates over the pond at 187 9 103 and 187 9 102, the
	 * west-facing ones at 185 9 102..104, and a top half standing a block above the
	 * pond's far side at 185 10 102 (with its twin at 185 10 101 and the 185 11..12
	 * 101 pair stacked over it), which is the step the crossing walks. The map
	 * roofs the crossing: closed top-half trapdoors over the hedge's top at 186 13
	 * 102..104, an open one at 185 13 101, jungle leaves at y 14 and bamboo at 187
	 * 13..14 101. That roof is what makes the fastest search hop onto 185,11,102:
	 * it caps the arc, and a capped flight costs 3 ticks against the walked
	 * diagonal's 1.09, while the walking pace is offered no hop under a ceiling at
	 * all. Everything else in the box is air, so the void past its floor, the pond
	 * under the plates and the hedge's own thickness leave the carpet's top as the
	 * only way across: searched at the map's step height the path is the map's own,
	 * 187,9,104 STEP_UP 187,10,103 STEP_UP 186,11,103 then 185,11,102 walked at the
	 * walking pace and hopped as a PARKOUR stride at the fastest one, DROP
	 * 184,9,102. Three things stand in for the map: the pond at 187 8 103 and 187 8
	 * 102 is a plain water source where the map holds seagrass in its water, and is
	 * sealed with stone below and at 188 8 102..103 so its source stays in those
	 * two cells instead of flowing over the course; the bamboo at 187 13..14 101 is
	 * placed on air, as the map has it up the wall, and stands because nothing
	 * updates the block under it; and the hedge's walls along z 100 are left out,
	 * the void past the course's floor doing their work. Story 7.23.
	 */
	private static void jardinHedge(Structure structure) {
		var concrete = Bukkit.createBlockData("minecraft:gray_concrete");
		var andesite = Bukkit.createBlockData("minecraft:andesite");
		var grass = Bukkit.createBlockData("minecraft:grass_block");
		var water = Bukkit.createBlockData("minecraft:water");
		var leaf = Bukkit.createBlockData("minecraft:azalea_leaves[persistent=true]");
		var flower = Bukkit.createBlockData("minecraft:flowering_azalea_leaves[persistent=true]");
		var azalea = Bukkit.createBlockData("minecraft:azalea");
		var carpet = Bukkit.createBlockData("minecraft:moss_carpet");
		var plate = Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=east,half=bottom,open=true]");
		var near = Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=west,half=bottom,open=true]");
		var far = Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=west,half=top,open=true]");
		// The map's floor: x 182..184, then 185, along z 101..105.
		for (int dz = -3; dz <= 1; dz++) {
			for (int dx = -5; dx <= -3; dx++) {
				place(structure, dx, FLOOR_Y, dz, concrete);
			}
			place(structure, -2, FLOOR_Y, dz, andesite);
		}
		// The bank the bot starts on, the grass at the lane's north end (186 8 101 and
		// 187 8 101) and the stone under the hedge's foot (186 8 102..103).
		for (int dz = 0; dz <= 1; dz++) {
			for (int dx = -1; dx <= 0; dx++) {
				place(structure, dx, FLOOR_Y, dz, grass);
			}
		}
		place(structure, -1, FLOOR_Y, -3, grass);
		place(structure, 0, FLOOR_Y, -3, grass);
		structure.fill(-1, FLOOR_Y, -2, -1, FLOOR_Y, -1);
		// The pond: a plain source where the map has seagrass in its water, sealed
		// below and at 188 8 102..103 so it stays in its two cells, and the plates over
		// it.
		structure.fill(0, FLOOR_Y - 1, -2, 1, FLOOR_Y - 1, -1).fill(1, FLOOR_Y, -2, 1, FLOOR_Y, -1);
		for (int dz = -2; dz <= -1; dz++) {
			place(structure, 0, FLOOR_Y, dz, water);
			place(structure, 0, FEET_Y, dz, plate);
		}
		// The hedge's feet level: leaves over the pond's far side, azalea on the
		// bank's side, and the west-facing bottom halves at 185 9 102..104.
		for (int dz = -2; dz <= -1; dz++) {
			place(structure, -1, FEET_Y, dz, leaf);
		}
		for (int dz = 0; dz <= 1; dz++) {
			place(structure, -1, FEET_Y, dz, azalea);
		}
		for (int dz = -2; dz <= 0; dz++) {
			place(structure, -2, FEET_Y, dz, near);
		}
		// The hedge's tops at 186 10 102..105, azalea leaves and flowering azalea
		// leaves alternating, and the far plate at 185 10 102 with its twin north of
		// it, then the carpet row along the hedge's top at 186 11 102..105.
		place(structure, -1, FEET_Y + 1, -2, leaf);
		place(structure, -1, FEET_Y + 1, -1, flower);
		place(structure, -1, FEET_Y + 1, 0, leaf);
		place(structure, -1, FEET_Y + 1, 1, flower);
		place(structure, -2, FEET_Y + 1, -2, far);
		place(structure, -2, FEET_Y + 1, -3, far);
		for (int dz = -2; dz <= 1; dz++) {
			place(structure, -1, FEET_Y + 2, dz, carpet);
		}
		place(structure, -2, FEET_Y + 2, -3, near);
		place(structure, -2, FEET_Y + 3, -3, far);
		// The map's roof over the crossing: closed top-half spruce trapdoors along
		// 186 13 102..104, an open west-facing top half at 185 13 101, jungle leaves at
		// y 14, and bamboo up at 187 13..14 101. That roof is what makes the fastest
		// search hop the stride to 185,11,102 instead of walking it: it caps the arc,
		// and a capped flight costs 3 ticks against the walked diagonal's 1.09 walk
		// units, while the walking pace is offered no hop under a ceiling at all.
		var roof = Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=north,half=top,open=false]");
		var canopy = Bukkit.createBlockData("minecraft:jungle_leaves[persistent=true]");
		var cane = Bukkit.createBlockData("minecraft:bamboo");
		for (int dz = -2; dz <= 0; dz++) {
			place(structure, -1, FEET_Y + 4, dz, roof);
		}
		place(structure, -2, FEET_Y + 4, -3, far);
		place(structure, 0, FEET_Y + 4, -3, cane);
		place(structure, -2, FEET_Y + 5, -3, canopy);
		place(structure, 0, FEET_Y + 5, -3, cane);
		place(structure, -1, FEET_Y + 5, -2, canopy);
		place(structure, 0, FEET_Y + 5, -2, canopy);
		place(structure, 0, FEET_Y + 5, -1, canopy);
		place(structure, -3, FEET_Y + 5, 0, canopy);
		place(structure, -2, FEET_Y + 5, 0, canopy);
	}

	/**
	 * The hedge crossed at {@code pace}: searched and walked at the map's step
	 * height, from the bank's cell to the goal's past the hedge, with the bot
	 * standing settled on the bank for 10 ticks before the walker takes it - as the
	 * map's bot stood, and far enough into its stride for the step-up onto the
	 * plate to come on the tick it came on there. Driven from a cold spawn the
	 * first stride is a tick shorter, and that one tick is what carries the body
	 * into the carpet's cell beside the leaves instead of leaving it on the plate's
	 * column: the course is then crossed today and the walk shows nothing.
	 */
	private static Parkour hedgeWalk(Pace pace) throws Exception {
		return parkourWalk(PathWalkerIT::jardinHedge, HEDGE_START, HEDGE_GOAL, pace, pace, HEDGE_STEP_HEIGHT, 10);
	}

	/**
	 * The crossing the story asks for: the path is the map's, passing the plate at
	 * 187 10 103, the carpet at 186 11 103 and the far plate at 185 11 102 - the
	 * fastest pace hopped onto that last cell as {@link PathMove#PARKOUR} does, the
	 * walking one walks it - and the walker arrives on 184 9 102 having never
	 * reported STUCK, never failed a move, never left the feet level and never lost
	 * health. Before Story 7.23 the body was lifted onto the carpet beside the
	 * leaves and circled the plate's aim until it was STUCK about 40 ticks in, with
	 * no failed move (R1).
	 * <p>
	 * Where the body is is read on the tick the walker reports ARRIVED, not after
	 * the 10 settle ticks: on arrival the walker releases its keys and a body that
	 * landed off the 2-block drop at sprint speed coasts on, about 0.4 of a block
	 * at FASTEST, out of the goal cell. That coast is deferred work, not this
	 * crossing: the body only has to rest on the goal's floor, a cell away at most.
	 */
	private static void assertCrossedTheHedge(Parkour run, String what, boolean parkour) {
		assertFalse(run.statuses().isEmpty(), what + ": the walker never ticked: " + hedgeReport(run));
		for (var cell : List.of(HEDGE_PLATE, HEDGE_CARPET, HEDGE_FAR_PLATE)) {
			assertTrue(run.points().contains(cell),
					what + ": the path misses " + hedgeCell(cell) + ": " + hedgeReport(run));
		}
		var stride = run.moves().get(run.points().indexOf(HEDGE_FAR_PLATE));
		if (parkour) {
			assertEquals(PathMove.PARKOUR, stride, what + ": the stride to " + hedgeCell(HEDGE_FAR_PLATE) + " is not "
					+ PathMove.PARKOUR + ": " + hedgeReport(run));
		} else {
			assertNotEquals(PathMove.PARKOUR, stride, what + ": the stride to " + hedgeCell(HEDGE_FAR_PLATE) + " is "
					+ PathMove.PARKOUR + " at the walking pace: " + hedgeReport(run));
		}
		var stuck = run.statuses().indexOf(WalkStatus.STUCK);
		assertEquals(-1, stuck, what + ": STUCK on tick " + stuck + ": " + hedgeReport(run));
		assertEquals(WalkStatus.ARRIVED, run.statuses().getLast(), what + ": not arrived: " + hedgeReport(run));
		assertCleanParkourWalk(run, what, parkour);
		assertEquals(HEDGE_GOAL, run.arrival(), what + ": arrived away from the goal: " + hedgeReport(run));
		assertTrue(run.grounded().get(run.statuses().indexOf(WalkStatus.ARRIVED)),
				what + ": arrived in the air: " + hedgeReport(run));
		var rest = run.end();
		assertTrue(
				rest.y() == HEDGE_GOAL.y() && Math.abs(rest.x() - HEDGE_GOAL.x()) <= 1
						&& Math.abs(rest.z() - HEDGE_GOAL.z()) <= 1,
				what + ": came to rest away from the goal: " + hedgeReport(run));
	}

	/** The map's cell a course-relative point stands for. */
	private static Point hedgeCell(Point relative) {
		return new Point(HEDGE_X + relative.x(), HEDGE_Y + relative.y() - FEET_Y, HEDGE_Z + relative.z());
	}

	/**
	 * A hedge row's failure report: the searched path with the move of every point
	 * and the cells it had to pass, where the walk ended and where the body rested
	 * after it in the map's own coordinates, and the last ticks of the trace -
	 * position, keys and whether the server had it on the ground.
	 */
	private static String hedgeReport(Parkour run) {
		var report = new StringBuilder("\n  path:");
		for (int i = 0; i < run.points().size(); i++) {
			report.append(' ').append(run.moves().get(i)).append(' ').append(hedgeCell(run.points().get(i)));
		}
		report.append("\n  must pass ")
				.append(List.of(hedgeCell(HEDGE_PLATE), hedgeCell(HEDGE_CARPET), hedgeCell(HEDGE_FAR_PLATE)));
		report.append("\n  statuses ").append(run.statuses());
		report.append("\n  health ").append(run.healthBefore()).append(" -> ").append(run.healthAfter());
		report.append(", fails ").append(run.fails()).append(", rested in the cell ").append(hedgeCell(run.end()));
		if (!run.locations().isEmpty()) {
			var start = run.locations().getFirst();
			var end = run.locations().getLast();
			report.append(", the walk's last tick at the map's (").append(end.getX() - start.getX() + HEDGE_X + 0.5)
					.append(", ").append(end.getY() - start.getY() + HEDGE_Y).append(", ")
					.append(end.getZ() - start.getZ() + HEDGE_Z + 0.5).append(')');
		}
		var trace = run.trace().lines().toList();
		return report.append("\n  the last ticks:")
				.append(String.join("\n", trace.subList(Math.max(0, trace.size() - HEDGE_TRACE_TICKS), trace.size())))
				.toString();
	}

	@Test
	void theBotCrossesTheJardinHedgeOverItsTrapdoorPlatesAtWalkingPace() throws Exception {
		assertCrossedTheHedge(hedgeWalk(Pace.WALK), "the Jardin hedge at WALK", false);
	}

	@Test
	void theBotCrossesTheJardinHedgeOverItsTrapdoorPlatesAtFastestPace() throws Exception {
		assertCrossedTheHedge(hedgeWalk(Pace.FASTEST), "the Jardin hedge at FASTEST", true);
	}

	// Story 7.24: a hop taken from the landing's side of its take-off, and a hop
	// missed again and again. The course is the ladder top of Solar Industries'
	// 129 13 149: a body climbs a ladder nailed to a slab-topped wall, on the side
	// the next landing is, so it enters the take-off slab past the seam and moving
	// away from the landing.

	/** The feet level on the slabs over the ladder's wall. */
	private static final int LADDER_LEDGE_Y = FEET_Y + 6;

	/**
	 * A wall four high at dx -3 to 0, dz -3 to -1, slabs on its top, a ladder up
	 * its south face at dx 0, and a landing slab {@code a} aside and {@code b} out
	 * from the slab the ladder leads to. The body's feet stand at
	 * {@code FEET_Y + 5.5} on the {@code bottom} slabs of the wall, half a block
	 * under the landing's, or at the landing's own level when they are not.
	 */
	private static void ladderLedge(Structure structure, int a, int b, boolean bottom) {
		structure.platform();
		structure.fill(-3, FEET_Y, -3, 0, FEET_Y + 4, -1);
		var ladder = Bukkit.createBlockData("minecraft:ladder[facing=south]");
		for (int dy = 1; dy <= 4; dy++) {
			place(structure, 0, FEET_Y + dy, 0, ladder);
		}
		var slab = Bukkit.createBlockData("minecraft:smooth_quartz_slab[type=" + (bottom ? "bottom" : "top") + "]");
		for (int dx = -3; dx <= 0; dx++) {
			for (int dz = -3; dz <= -1; dz++) {
				place(structure, dx, FEET_Y + 5, dz, slab);
			}
		}
		place(structure, a, FEET_Y + 5, -1 + b, Bukkit.createBlockData("minecraft:andesite_slab[type=top]"));
	}

	private static void ladderLedgeHop(int a, int b, boolean bottom) throws Exception {
		var what = "ladder ledge to " + a + " aside, " + b + " out, " + (bottom ? "half a block up" : "level");
		var landing = new Point(a, LADDER_LEDGE_Y, -1 + b);
		// The map's bot: 1.1 of step height, standing before it is driven.
		var run = parkourWalk(s -> ladderLedge(s, a, b, bottom), new Point(1, FEET_Y, 9), landing, Pace.FASTEST,
				Pace.FASTEST, 1.1, 5);
		assertEquals(landing, run.points().getLast(), what + ": the search does not offer the landing: " + run);
		assertTrue(run.moves().getLast() == PathMove.PARKOUR || run.moves().getLast() == PathMove.GAP_JUMP,
				what + ": the landing is not hopped to: " + run);
		assertCleanParkourWalk(run, what, false);
		// A sprint coasts on over the slab after the arrival, its centre past the edge:
		// the body still stands on it.
		assertEquals(landing, run.arrival(), what + ": arrived away from the landing: " + run);
		assertEquals(LADDER_LEDGE_Y, run.end().y(), what + ": slid off the landing: " + run);
	}

	@Test
	void theBotLeapsOffALedgeItClimbedToFromTheLandingsSide() throws Exception {
		// The map's own hop, 129 15 148 to 130 15 151.
		ladderLedgeHop(1, 3, true);
	}

	@Test
	void theBotLeapsOffThatLedgeStraightAndToTheOtherSide() throws Exception {
		ladderLedgeHop(0, 3, true);
		ladderLedgeHop(-1, 3, true);
	}

	@Test
	void theBotLeapsAThreeBlockGapOffThatLedge() throws Exception {
		ladderLedgeHop(0, 4, false);
	}

	@Test
	void theBotLeapsFromAStandingStartPastTheSeam() throws Exception {
		// A body already past GAP_TAKEOFF when its path starts presses at once, with
		// no run-up at all: the widest gap a search offers is still landed.
		for (int gap = 1; gap <= 3; gap++) {
			var what = "standing 0.35 past the centre, " + gap + "-block gap";
			var roster = roster();
			var structure = structure();
			var events = new MoveEvents(NAME);
			int far = gap + 1;
			Walk walk = null;
			try {
				PaperServer.onMain(
						() -> structure.fill(0, FLOOR_Y, 0, 0, FLOOR_Y, 0).fill(0, FLOOR_Y, far, 0, FLOOR_Y, far + 2));
				var goal = at(structure, 0, FEET_Y, far + 1);
				var path = find(at(structure, 0, FEET_Y, 0), goal, Pace.FASTEST);
				assertTrue(path.canReachFinalPoint(), what + ": no path: " + path.getPoints());
				register(events);
				walk = PaperServer.onMain(() -> {
					var from = at(structure, 0, FEET_Y, 0);
					from.setZ(from.getZ() + PathWalker.GAP_TAKEOFF + 0.05);
					return start(roster.spawn(NAME, from), w -> {
						w.setPace(Pace.FASTEST);
						w.follow(path);
					});
				});
				awaitDone(walk);
				var w = walk;
				var feet = PaperServer.onMain(() -> w.locations.stream().map(Location::toVector).toList());
				assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), PaperServer.onMain(w::phases),
						what + ": not arrived: " + feet);
				assertTrue(feet.stream().allMatch(l -> l.getY() >= FEET_Y - 0.01), what + ": fell: " + feet);
				assertEquals(List.of(), List.copyOf(events.fails), what + ": PlayerFailMoveEvent fired");
			} finally {
				cleanUp(roster, structure, events, walk);
			}
		}
	}

	/** Longest goal walk with several searches in it, in ticks. */
	private static final int RETRY_TIMEOUT_TICKS = 4000;

	/**
	 * A walk to a goal with something going wrong on the way: the walker's phases,
	 * the searches it asked, how often {@code trouble} struck, the block the bot
	 * ended in relative to the centre column, and where it was on each tick.
	 */
	private record Retry(List<WalkStatus> phases, int searches, int troubles, Point end, String trace) {
	}

	/** What goes wrong on a tick, before the walker runs. */
	@FunctionalInterface
	private interface Trouble {

		/** @return whether it struck on this tick */
		boolean strike(Structure structure, Walk walk);
	}

	/**
	 * Walks a bot that takes no damage, at the fastest pace and the map's step
	 * height, from {@code start} to {@code goal} with the real finder and walker,
	 * {@code trouble} running before every tick.
	 */
	private static Retry retryWalk(Consumer<Structure> build, Point start, Point goal, Trouble trouble)
			throws Exception {
		var roster = roster();
		var structure = structure();
		var searches = new int[1];
		var troubles = new int[1];
		Walk walk = null;
		try {
			PaperServer.onMain(() -> {
				build.accept(structure);
				return null;
			});
			var bot = PaperServer.onMain(() -> {
				var spawned = roster.spawn(NAME, at(structure, start.x(), start.y(), start.z()));
				spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(1.1);
				spawned.player().setInvulnerable(true);
				return spawned;
			});
			PaperServer.awaitTicks(10);
			var to = at(structure, goal.x(), goal.y(), goal.z());
			var real = instantFinder();
			var counting = new PathFinder() {
				@Override
				public CompletableFuture<PathResult> find(Location from, Location target, PathRule rule) {
					searches[0]++;
					return real.find(from, target, rule);
				}

				@Override
				public CompletableFuture<PathResult> find(Location from, Location target, PathRule rule, Pace pace,
						double stepHeight) {
					searches[0]++;
					return real.find(from, target, rule, pace, stepHeight);
				}
			};
			walk = start(bot, w -> {
				w.setPace(Pace.FASTEST);
				w.walkTo(to, counting, PathRule.ANY);
			}, w -> {
				if (trouble.strike(structure, w)) {
					troubles[0]++;
				}
			});
			var w = walk;
			boolean[] ended = {true};
			try {
				PaperServer.awaitUntil(w::done, RETRY_TIMEOUT_TICKS);
			} catch (Throwable late) {
				// Reported as the walk's own phases, with no end in them.
				ended[0] = false;
			}
			return PaperServer.onMain(() -> {
				var end = bot.player().getLocation();
				var trace = new StringBuilder(ended[0] ? "" : "never ended; ");
				for (int i = Math.max(0, w.locations.size() - 250); i < w.locations.size(); i++) {
					var l = w.locations.get(i);
					trace.append(String.format("%n  tick %d %s at (%.2f, %.2f, %.2f) jump %b ground %b", i,
							w.statuses.get(i), l.getX() - structure.cx, l.getY(), l.getZ() - structure.cz,
							w.jumpHeld.get(i), w.grounded.get(i)));
				}
				return new Retry(w.phases(), searches[0], troubles[0],
						new Point(end.getBlockX() - structure.cx, end.getBlockY(), end.getBlockZ() - structure.cz),
						trace.toString());
			});
		} finally {
			cleanUp(roster, structure, walk);
		}
	}

	/**
	 * Takes the ledge's landing at (1, 2) away under a body flying to it, the first
	 * {@code times} it does, and puts it back before the walker reads the fallen
	 * body: every search sees the landing, and the hop to it comes down short.
	 */
	private static Trouble landingGoneInFlight(int times) {
		var data = Bukkit.createBlockData("minecraft:andesite_slab[type=top]");
		var gone = new boolean[1];
		var struck = new int[1];
		return (structure, walk) -> {
			var player = walk.bot.player();
			var location = player.getLocation();
			// Past the ladder's column at the ledge's height: only the hop goes there.
			boolean flying = !player.isOnGround() && location.getY() > FEET_Y + 5
					&& location.getZ() - structure.cz >= 1;
			if (!gone[0] && flying && struck[0] < times) {
				dig(structure, 1, FEET_Y + 5, 2);
				gone[0] = true;
				struck[0]++;
				return true;
			}
			if (gone[0] && player.isOnGround() && location.getY() < FEET_Y + 1) {
				place(structure, 1, FEET_Y + 5, 2, data);
				gone[0] = false;
			}
			return false;
		};
	}

	@Test
	void aLeapMissedThreeTimesEndsTheWalkStuck() throws Exception {
		var run = retryWalk(s -> ladderLedge(s, 1, 3, true), new Point(1, FEET_Y, 9), new Point(1, LADDER_LEDGE_Y, 2),
				landingGoneInFlight(Integer.MAX_VALUE));
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.STUCK), run.phases(), "the retry did not end: " + run);
		assertEquals(3, run.troubles(), "not given up on the third miss: " + run);
		assertEquals(3, run.searches(), "the first two misses were not each searched again: " + run);
		assertEquals(FEET_Y, run.end().y(), "not stopped where the third miss came down: " + run);
	}

	@Test
	void aLeapMissedTwiceThenLandedArrives() throws Exception {
		var landing = new Point(1, LADDER_LEDGE_Y, 2);
		var run = retryWalk(s -> ladderLedge(s, 1, 3, true), new Point(1, FEET_Y, 9), landing, landingGoneInFlight(2));
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertEquals(2, run.troubles(), "not missed twice: " + run);
		assertEquals(3, run.searches(), "the two misses were not each searched again: " + run);
		assertEquals(LADDER_LEDGE_Y, run.end().y(), "ended off the landing: " + run);
	}

	@Test
	void aBotTeleportedOffItsWalkThreeTimesStillArrives() throws Exception {
		var driven = new PathResult[1];
		var from = new Location[1];
		var struck = new int[1];
		var goal = new Point(-5, FEET_Y, 8);
		var run = retryWalk(Structure::platform, new Point(-5, FEET_Y, -8), goal, (structure, walk) -> {
			var path = walk.walker.getPath();
			var location = walk.bot.player().getLocation();
			if (path == null || struck[0] >= 3) {
				return false;
			}
			if (path != driven[0]) {
				// The first tick on this path.
				driven[0] = path;
				from[0] = location;
				return false;
			}
			if (from[0] == null || horizontalDistance(location, from[0]) < 3 || !walk.bot.player().isOnGround()) {
				return false;
			}
			from[0] = null;
			struck[0]++;
			return walk.bot.player()
					.teleport(struck[0] % 2 == 1 ? at(structure, 5, FEET_Y, -4) : at(structure, -5, FEET_Y, -8));
		});
		assertEquals(List.of(WalkStatus.WALKING, WalkStatus.ARRIVED), run.phases(), "not arrived: " + run);
		assertEquals(3, run.troubles(), "not teleported three times: " + run);
		assertEquals(4, run.searches(), "each teleport was not searched once: " + run);
		assertEquals(goal, run.end(), "ended away from the goal: " + run);
	}

	// Story 7.22: the leaps a run-up lost at some strides, or at all of them.

	/** Starts of a run-up, spread over one stride. */
	private static final int STRIDES = 12;

	/** A sprint's stride, in blocks a tick; a walk's is shorter. */
	private static final double SPRINT_STRIDE = 0.2806;

	/** The run-up's cells before the take-off, at dz 0. */
	private static final int RUN_UP = 5;

	/**
	 * Walks a run-up along z, a take-off at dz 0 and a leap over {@code gap} blocks
	 * onto a 4-block floor {@code landingY} high, from {@link #STRIDES} starts, and
	 * asserts each pressed jump once past the run-up, and never came down short.
	 */
	private static void assertLeapsAtEveryStride(String what, Consumer<Structure> build, double startY, int gap,
			int landingY, Pace pace) throws Exception {
		var roster = roster();
		var structure = structure();
		var failures = new ArrayList<String>();
		try {
			PaperServer.onMain(() -> {
				build.accept(structure);
				structure.fill(0, landingY - 1, gap + 1, 0, landingY - 1, gap + 4);
				// Catches a body that misses, too low to step up from.
				structure.fill(-3, FLOOR_Y - 5, -RUN_UP, 3, FLOOR_Y - 5, gap + 8);
				return null;
			});
			var points = new ArrayList<Location>();
			for (int dz = -RUN_UP; dz < 0; dz++) {
				points.add(at(structure, 0, (int) Math.ceil(startY), dz));
			}
			points.add(at(structure, 0, FEET_Y, 0));
			for (int dz = gap + 1; dz <= gap + 3; dz++) {
				points.add(at(structure, 0, landingY, dz));
			}
			var bot = PaperServer.onMain(() -> {
				var from = at(structure, 0, 0, -RUN_UP);
				from.setY(startY);
				var spawned = roster.spawn(NAME, from);
				spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(1.1);
				spawned.player().setInvulnerable(true);
				return spawned;
			});
			for (int stride = 0; stride < STRIDES; stride++) {
				double shift = stride * SPRINT_STRIDE / STRIDES;
				PaperServer.onMain(() -> {
					var from = at(structure, 0, 0, -RUN_UP).add(0, 0, shift);
					from.setY(startY);
					bot.player().teleport(from);
					bot.player().setVelocity(new Vector());
					return null;
				});
				PaperServer.awaitTicks(10);
				var walk = start(bot, w -> {
					w.setPace(pace);
					w.follow(new Plain(points, true));
				});
				awaitDone(walk);
				PaperServer.onMain(() -> {
					double low = Math.min(FEET_Y, landingY) - 0.01;
					double lowest = walk.locations.stream().mapToDouble(Location::getY).min().orElse(0);
					// Held on a tick, jump was pressed where the body was on the one before. A
					// sprint-jump on the run-up is no leap.
					int presses = 0;
					for (int i = 1; i < walk.locations.size(); i++) {
						double z = walk.locations.get(i - 1).getZ() - structure.cz;
						presses += walk.jumpHeld.get(i) && z >= 0 && z < gap + 1 ? 1 : 0;
					}
					if (presses != 1 || lowest < low || walk.statuses.getLast() != WalkStatus.ARRIVED) {
						failures.add("start " + shift + ": " + walk.statuses.getLast() + ", " + presses
								+ " presses, lowest " + (lowest - FEET_Y) + ", z " + walk.locations.stream()
										.map(l -> String.format("%.2f", l.getZ() - structure.cz)).toList());
					}
					return null;
				});
			}
		} finally {
			cleanUp(roster, structure);
		}
		assertEquals(List.of(), failures, what + " at " + pace);
	}

	@Test
	void theBotLeapsRightAfterAHalfBlockStepDownAtEveryStride() throws Exception {
		// The map's 103 16 146: a slab, then the take-off half a block lower.
		var slab = Bukkit.createBlockData("minecraft:stone_slab[type=bottom]");
		assertLeapsAtEveryStride("a leap after a half step down", s -> {
			for (int dz = -RUN_UP; dz < 0; dz++) {
				place(s, 0, FEET_Y, dz, slab);
			}
			s.fill(0, FLOOR_Y, 0, 0, FLOOR_Y, 0);
		}, FEET_Y + 0.5, 3, FEET_Y, Pace.FASTEST);
	}

	@Test
	void theBotLeapsOffANearTrapdoorPlateBehindIronBarsAtEveryStride() throws Exception {
		// The map's 188 10 101: an open trapdoor on the side the body comes from, bars
		// at head height beside the point before it.
		var plate = Bukkit.createBlockData("minecraft:spruce_trapdoor[facing=south,half=bottom,open=true]");
		var bars = Bukkit.createBlockData("minecraft:iron_bars[west=true]");
		Consumer<Structure> build = s -> {
			s.fill(0, FLOOR_Y, -RUN_UP, 0, FLOOR_Y, -1);
			place(s, 0, FLOOR_Y, 0, plate);
			place(s, 0, FEET_Y + 1, -1, bars);
		};
		assertLeapsAtEveryStride("a leap off a near plate", build, FEET_Y, 2, FEET_Y - 1, Pace.FASTEST);
		assertLeapsAtEveryStride("a leap off a near plate", build, FEET_Y, 1, FEET_Y, Pace.WALK);
	}

	@Test
	void theBotDropsOffADeepEdgeOrGoesRoundItByTheFallDamageRule() throws Exception {
		var was = PathFinderIT.fallDamage(true);
		try {
			for (var hurts : List.of(true, false)) {
				PathFinderIT.fallDamage(hurts);
				for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
					var run = swimWalk(PathFinderIT::deepEdge, 0, -1, new Point(0, FEET_Y - 6, 3), pace, null, 0);
					var what = "falls hurt " + hurts + ", at " + pace;
					assertSwamClean(run, what);
					assertEquals(20, run.healthAfter(), 1e-3, what);
					// One drop of 6, or the two of 3 of the way round.
					assertEquals(hurts ? 2 : 1, run.firstMoves().stream().filter(m -> m == PathMove.DROP).count(),
							what + ": " + run);
				}
			}
		} finally {
			PathFinderIT.fallDamage(was);
		}
	}

	/** How a walk dropping off the deep edge is sent on, once. */
	private enum SentOn {
		/** By {@link PathWalker#rewalkTo}, as the body's centre passes the edge. */
		REWALK_PAST_THE_EDGE,
		/** By {@link PathWalker#rewalkTo}, half way down. */
		REWALK_HALF_WAY,
		/** By a new {@link PathWalker#walkTo}, half way down. */
		WALK_TO_HALF_WAY
	}

	/** Half the 13 ticks a body takes to fall 6 blocks. */
	private static final int HALF_A_DEEP_FALL = 6;

	/**
	 * Walks off {@link PathFinderIT#deepEdge}, sends the walk on once, and answers
	 * every search after the first {@code delay} ticks late.
	 */
	private static final class SentOnDrop extends BotDriver implements PathFinder {
		final Bot bot;
		final Structure structure;
		final Location goal;
		final SentOn how;
		final int delay;
		final PathWalker walker;
		final PathFinder real = instantFinder();
		final Map<Integer, Runnable> answers = new HashMap<>();
		int ticks;
		int ground;
		int air;
		int searches;
		boolean landed;
		/** Past the edge and not landed, whatever the body says of the ground. */
		boolean dropping;
		boolean sent;
		boolean searchedInTheDrop;
		boolean tookAPathInTheDrop;
		PathResult path;
		volatile WalkStatus status = WalkStatus.WALKING;
		volatile boolean finished;

		SentOnDrop(Bot bot, Structure structure, Location goal, Pace pace, SentOn how, int delay) {
			this.bot = bot;
			this.structure = structure;
			this.goal = goal;
			this.how = how;
			this.delay = delay;
			walker = new PathWalker(bot.body());
			walker.setPace(pace);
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
			if (++searches == 1) {
				return CompletableFuture.completedFuture(found);
			}
			searchedInTheDrop |= dropping;
			if (delay == 0) {
				return CompletableFuture.completedFuture(found);
			}
			var answer = new CompletableFuture<PathResult>();
			answers.put(ticks + delay, () -> answer.complete(found));
			return answer;
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked != bot || finished) {
				return;
			}
			ticks++;
			var here = bot.player().getLocation();
			double level = here.getY() - FEET_Y;
			boolean grounded = bot.player().isOnGround();
			if (!landed && grounded && level > -0.6) {
				ground = ticks;
				air = 0;
			} else if (!landed && grounded) {
				landed = true;
			} else if (!landed) {
				air = ticks - ground;
			}
			dropping = !landed && (level < -0.6 || here.getZ() - structure.cz >= 1);
			var answer = answers.remove(ticks);
			if (answer != null) {
				answer.run();
			}
			if (!sent && (how == SentOn.REWALK_PAST_THE_EDGE ? dropping && air == 0 : air == HALF_A_DEEP_FALL)) {
				sent = true;
				if (how == SentOn.WALK_TO_HALF_WAY) {
					walker.walkTo(goal, this, PathRule.ANY);
				} else {
					walker.rewalkTo(goal, this, PathRule.ANY);
				}
			}
			status = walker.tick();
			tookAPathInTheDrop |= walker.getPath() != null && walker.getPath() != path && dropping && searches > 1;
			path = walker.getPath();
			if (status != WalkStatus.WALKING || ticks >= TIMEOUT_TICKS) {
				walker.stop();
				finished = true;
			}
		}
	}

	/**
	 * Story 7.19: a walk sent on while its body drops 6 blocks, by
	 * {@link PathWalker#rewalkTo} or a new {@link PathWalker#walkTo}, takes no new
	 * path and starts no search before it lands, then arrives; also when the
	 * searches answer late, as on a slow machine.
	 */
	@Test
	void aWalkSentOnInMidDropTakesNoPathBeforeItLands() throws Exception {
		var roster = roster();
		var structure = structure();
		var was = PathFinderIT.fallDamage(false);
		try {
			PaperServer.onMain(() -> {
				PathFinderIT.deepEdge(structure);
				return null;
			});
			var bot = spawn(roster, structure, 0, -1);
			var goal = at(structure, 0, FEET_Y - 6, 3);
			for (var pace : List.of(Pace.WALK, Pace.FASTEST)) {
				for (var how : SentOn.values()) {
					for (int delay : new int[]{0, 5}) {
						PaperServer.onMain(() -> {
							bot.player().teleport(at(structure, 0, FEET_Y, -1));
							bot.player().setVelocity(new Vector());
							return null;
						});
						PaperServer.awaitTicks(10);
						int late = delay;
						var drop = PaperServer.onMain(() -> {
							var sentOn = new SentOnDrop(bot, structure, goal, pace, how, late);
							Bukkit.getPluginManager().registerEvents(sentOn, PaperServer.plugin());
							return sentOn;
						});
						try {
							PaperServer.awaitUntil(() -> drop.failed() || drop.finished, TIMEOUT_TICKS + 100);
						} finally {
							BotDriver.stop(List.of(drop));
						}
						var what = how + " at " + pace + ", answers " + delay + " ticks late";
						assertTrue(drop.sent, what + ": never sent on");
						assertEquals(WalkStatus.ARRIVED, drop.status, what);
						assertFalse(drop.searchedInTheDrop, what + ": searched in the drop");
						assertFalse(drop.tookAPathInTheDrop, what + ": took a path in the drop");
					}
				}
			}
		} finally {
			PathFinderIT.fallDamage(was);
			cleanUp(roster, structure);
		}
	}

	/** A one-step path that names a parkour hop and does not describe it. */
	private record Undescribed(List<Location> points) implements HintedPathResult {

		@Override
		public PathMove getMove(int index) {
			return index == 0 ? PathMove.START : PathMove.PARKOUR;
		}

		@Override
		public List<Location> getPoints() {
			return points;
		}

		@Override
		public int getNextPointIndex() {
			return 0;
		}

		@Override
		public Location getNextPoint() {
			return points.getFirst();
		}

		@Override
		public Location getFinalPoint() {
			return points.getLast();
		}

		@Override
		public boolean canReachFinalPoint() {
			return true;
		}
	}

	@Test
	void aSearchedHopWithNoDescriptionIsToldInTheServerLog() throws Exception {
		var roster = roster();
		var structure = structure();
		var listener = new Listener() {
			PathWalker walker;

			@EventHandler
			public void onTick(BotTickEvent event) {
				walker.tick();
			}
		};
		try (var logs = new LogCapture()) {
			PaperServer.onMain(() -> {
				structure.fill(-1, FLOOR_Y, -1, 1, FLOOR_Y, 1);
				return null;
			});
			var bot = spawn(roster, structure, 0, 0);
			var path = new Undescribed(List.of(at(structure, 0, FEET_Y, 0), at(structure, 2, FEET_Y, 2)));
			PathFinder finder = (from, to, rule) -> CompletableFuture.completedFuture(path);
			PaperServer.onMain(() -> {
				listener.walker = new PathWalker(bot.body());
				listener.walker.walkTo(path.getFinalPoint(), finder, PathRule.ANY);
				Bukkit.getPluginManager().registerEvents(listener, PaperServer.plugin());
				return null;
			});
			PaperServer.awaitTicks(3);
			assertEquals(WalkStatus.STUCK, PaperServer.onMain(() -> listener.walker.getStatus()));
			assertTrue(logs.lines.stream().anyMatch(l -> l.contains("PARKOUR hop with no description")),
					"nothing in the log: " + logs.lines);
		} finally {
			PaperServer.onMain(() -> {
				HandlerList.unregisterAll(listener);
				return null;
			});
			cleanUp(roster, structure);
		}
	}
}
