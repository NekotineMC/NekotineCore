package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.astar.BlockModel;
import fr.nekotine.core.navigation.astar.BlockModel.Kind;
import fr.nekotine.core.navigation.astar.BlockModel.Reading;
import fr.nekotine.core.navigation.astar.ParkourReach;
import fr.nekotine.core.navigation.astar.SwimReach;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

/**
 * Story 5.3: the walker against a fake body whose writes go through a real
 * {@link ControlArbiter}, on hand-built paths, with no server. Story 7.4: gap
 * jumps and the pace passed to searches.
 */
class PathWalkerTest {

	/** Records every control call it gets, in order. */
	private static final class Recorder implements BodyControls {
		final List<String> calls = new ArrayList<>();

		@Override
		public void setForward(boolean forward) {
			calls.add("forward " + forward);
		}

		@Override
		public void setBackward(boolean backward) {
			calls.add("backward " + backward);
		}

		@Override
		public void setLeft(boolean left) {
			calls.add("left " + left);
		}

		@Override
		public void setRight(boolean right) {
			calls.add("right " + right);
		}

		@Override
		public void setJump(boolean jump) {
			calls.add("jump " + jump);
		}

		@Override
		public void setSneak(boolean sneak) {
			calls.add("sneak " + sneak);
		}

		@Override
		public void setSprint(boolean sprint) {
			calls.add("sprint " + sprint);
		}

		@Override
		public void setHeading(Float yaw) {
			calls.add("heading " + yaw);
		}

		@Override
		public void setLook(float yaw, float pitch) {
			calls.add("look " + yaw + " " + pitch);
		}

		@Override
		public void setSlot(int slot) {
			calls.add("slot " + slot);
		}

		@Override
		public void useItem(EquipmentSlot hand) {
			calls.add("useItem " + hand);
		}

		@Override
		public void useItemOn(Block block, BlockFace face, EquipmentSlot hand) {
			calls.add("useItemOn " + block + " " + face + " " + hand);
		}

		@Override
		public void leftClick() {
			calls.add("leftClick");
		}

		@Override
		public void startBreaking(Block block, BlockFace face) {
			calls.add("startBreaking");
		}

		@Override
		public void attack(Entity target) {
			calls.add("attack");
		}

		@Override
		public void interact(Entity target, EquipmentSlot hand) {
			calls.add("interact");
		}

		@Override
		public void swapHands() {
			calls.add("swapHands");
		}
	}

	/** A body that stands where the test puts it. */
	private static final class FakeBody implements Body {
		World world;
		final ControlArbiter arbiter;
		double x;
		double y;
		double z;
		boolean onGround = true;
		boolean canSprint = true;
		double stepHeight = 0.6;

		/**
		 * The wet and breath reads of Story 7.17's Package W3, which a test sets the
		 * way the world would: {@code false}, {@code false} and a whole tank, what
		 * {@link Body}'s own defaults answer, by default.
		 */
		boolean inWater;
		boolean underWater;
		int remainingAir = FULL_AIR;

		FakeBody(World world) {
			this.world = world;
			this.arbiter = new ControlArbiter("fake", () -> {
			}, () -> this.world, () -> true);
		}

		FakeBody at(double x, double y, double z) {
			this.x = x;
			this.y = y;
			this.z = z;
			return this;
		}

		/** @return the writes that won since the last call, in replay order */
		List<String> applied() {
			var recorder = new Recorder();
			arbiter.applyTo(recorder);
			return recorder.calls;
		}

		@Override
		public Location getLocation() {
			return new Location(world, x, y, z);
		}

		@Override
		public org.bukkit.util.Vector getVelocity() {
			return new org.bukkit.util.Vector();
		}

		@Override
		public boolean isOnGround() {
			return onGround;
		}

		@Override
		public float getLookYaw() {
			return 0;
		}

		@Override
		public float getLookPitch() {
			return 0;
		}

		@Override
		public Location getEyeLocation() {
			return new Location(world, x, y + 1.62, z);
		}

		@Override
		public double getEntityReach() {
			return 3;
		}

		@Override
		public float getAttackCooldown() {
			return 1;
		}

		@Override
		public boolean hasLineOfSight(Entity entity) {
			return true;
		}

		@Override
		public boolean canSprint() {
			return canSprint;
		}

		@Override
		public double getStepHeight() {
			return stepHeight;
		}

		@Override
		public boolean isInWater() {
			return inWater;
		}

		@Override
		public boolean isUnderWater() {
			return underWater;
		}

		@Override
		public int getRemainingAir() {
			return remainingAir;
		}

		@Override
		public BodyControls controls(ControlPriority priority) {
			return arbiter.writer(priority);
		}
	}

	/** A plain path, no hints. */
	private record Path(List<Location> points, boolean reaches) implements PathResult {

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

	/** A finder whose searches the test completes by hand. */
	private static final class ManualFinder implements PathFinder {
		final List<CompletableFuture<PathResult>> searches = new ArrayList<>();
		final List<Location> froms = new ArrayList<>();
		final List<Location> goals = new ArrayList<>();
		final List<Pace> paces = new ArrayList<>();
		final List<Double> stepHeights = new ArrayList<>();

		/** When set, {@code find} throws this instead of recording a search. */
		RuntimeException thrown;

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule) {
			if (thrown != null) {
				throw thrown;
			}
			var future = new CompletableFuture<PathResult>();
			searches.add(future);
			froms.add(from.clone());
			goals.add(to);
			return future;
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace) {
			paces.add(pace);
			return find(from, to, rule);
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace,
				double stepHeight) {
			stepHeights.add(stepHeight);
			return find(from, to, rule, pace);
		}
	}

	private static final List<String> NEUTRAL = List.of("heading null", "forward false", "backward false", "left false",
			"right false", "jump false", "sneak false", "sprint false");

	private final World world = world("w");

	private final FakeBody body = new FakeBody(world).at(0.5, 0, 0.5);

	/** Closed doors of the fake world, by "x y z". */
	private final Set<String> closedDoors = new HashSet<>();

	private boolean onMain = true;

	/** Blocks of the fake world a head does not pass, by "x y z". */
	private final Set<String> solid = new HashSet<>();

	/**
	 * Water cells of the fake world, as {@link PathWalker.Clearance#water} reads
	 * them, by "x y z" (Story 7.17's Package W0).
	 */
	private final Set<String> water = new HashSet<>();

	/**
	 * Flow levels of the {@link #water} cells, as
	 * {@link PathWalker.Clearance#waterLevel} reads them, by "x y z"; a cell with
	 * no entry stands like a source (Story 7.17's Package W0).
	 */
	private final Map<String, Integer> waterLevels = new HashMap<>();

	/** Doors of the fake world, open or closed, by "x y z". */
	private final Set<String> anyDoors = new HashSet<>();

	/**
	 * Blocks of the fake world a body slides down, as a ladder or vine, by "x y z".
	 */
	private final Set<String> climbable = new HashSet<>();

	/** The faces a body in {@link #climbable} blocks presses into, by "x y z". */
	private final Map<String, Integer> climbFaces = new HashMap<>();

	/** Blocks of the fake world a body climbs with jump or sneak, by "x y z". */
	private final Set<String> scaffolding = new HashSet<>();

	/**
	 * Blocks of the fake world that are neither floors nor passable, by "x y z".
	 */
	private final Set<String> blocked = new HashSet<>();

	/**
	 * Posts of the fake world, as a fence or a wall, by "x y z", with the footprint
	 * their boxes cover in the block.
	 */
	private final Map<String, BlockModel.Footprint> posts = new HashMap<>();

	/** Partial floors of the fake world among {@link #solid}, by "x y z". */
	private final Map<String, Reading> floors = new HashMap<>();

	/**
	 * Open trapdoor plates of the fake world, by "x y z", with the face their leaf
	 * stands against ({@link BlockModel#NORTH} and so on), or 0 for a plate as thin
	 * along one axis as along the other: a full box.
	 */
	private final Map<String, Integer> leaves = new HashMap<>();

	/** World reads of the line checks: kind and view reads. */
	private int lineReads;

	/** Block data the fake world's view returns everywhere. */
	private static final BlockData ANY_DATA = (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(),
			new Class<?>[]{BlockData.class}, (proxy, method, args) -> switch (method.getName()) {
				case "toString" -> "data";
				case "equals" -> proxy == args[0];
				case "hashCode" -> 0;
				default -> throw new UnsupportedOperationException(method.getName());
			});

	/**
	 * The fake world: {@link #solid} blocks are floors, {@link #anyDoors} doors,
	 * {@link #blocked} blocked, {@link #posts} posts, the rest open (so with no
	 * floor, no line holds).
	 */
	private final PathWalker.Clearance clearance = new PathWalker.Clearance() {

		@Override
		public boolean passable(World w, int x, int y, int z) {
			return !solid.contains(x + " " + y + " " + z);
		}

		@Override
		public boolean water(World w, int x, int y, int z) {
			return water.contains(x + " " + y + " " + z);
		}

		@Override
		public int waterLevel(World w, int x, int y, int z) {
			return waterLevels.getOrDefault(x + " " + y + " " + z, 0);
		}

		@Override
		public boolean door(World w, int x, int y, int z) {
			return anyDoors.contains(x + " " + y + " " + z);
		}

		@Override
		public boolean climbable(World w, int x, int y, int z) {
			return climbable.contains(x + " " + y + " " + z);
		}

		@Override
		public int climbFaces(World w, int x, int y, int z) {
			return climbFaces.getOrDefault(x + " " + y + " " + z, 0);
		}

		@Override
		public boolean scaffolding(World w, int x, int y, int z) {
			return scaffolding.contains(x + " " + y + " " + z);
		}

		@Override
		public Reading read(World w, int x, int y, int z) {
			lineReads++;
			var key = x + " " + y + " " + z;
			if (posts.containsKey(key)) {
				return new Reading(Kind.POST, 1, 1, 0);
			}
			var leaf = leaves.get(key);
			if (leaf != null) {
				return new Reading(Kind.EDGE, 1, 1, leaf);
			}
			if (solid.contains(key)) {
				return floors.getOrDefault(key, Reading.FULL_FLOOR);
			}
			if (anyDoors.contains(key)) {
				return new Reading(Kind.DOOR, 1, 1, 0);
			}
			return blocked.contains(key) ? Reading.BLOCKED : Reading.OPEN;
		}

		@Override
		public BlockModel.Footprint footprint(World w, int x, int y, int z) {
			var leaf = leaves.get(x + " " + y + " " + z);
			if (leaf != null) {
				return plate(leaf);
			}
			var post = posts.get(x + " " + y + " " + z);
			return post == null ? BlockModel.Footprint.FULL : post;
		}

		@Override
		public BlockView view(World w) {
			return (x, y, z) -> {
				lineReads++;
				return ANY_DATA;
			};
		}
	};

	private final PathWalker.Doors doors = (w, x, y,
			z) -> closedDoors.contains(x + " " + y + " " + z) ? block(x + " " + y + " " + z) : null;

	private PathWalker walker(int stuckTicks) {
		return new PathWalker(body, stuckTicks, () -> onMain, doors, clearance);
	}

	private PathWalker walker() {
		return walker(PathWalker.DEFAULT_STUCK_TICKS);
	}

	private static World world(String name) {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getName", "toString" -> name;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	private Block block(String name) {
		return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getWorld" -> world;
					case "toString" -> "door(" + name + ")";
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/** A path through feet block positions given as x, y, z triples. */
	private Path path(boolean reaches, int... xyz) {
		var points = new ArrayList<Location>();
		for (int i = 0; i < xyz.length; i += 3) {
			points.add(new Location(world, xyz[i], xyz[i + 1], xyz[i + 2]));
		}
		return new Path(points, reaches);
	}

	private Path path(int... xyz) {
		return path(true, xyz);
	}

	/** The movement writes of a walking tick heading at {@code yaw}. */
	private static List<String> walking(float yaw, boolean jump) {
		return walking(yaw, jump, false);
	}

	/** The movement writes of a walking tick heading at {@code yaw}, at a pace. */
	private static List<String> walking(float yaw, boolean jump, boolean sprint) {
		return List.of("heading " + yaw, "forward true", "backward false", "left false", "right false", "jump " + jump,
				"sneak false", "sprint " + sprint);
	}

	private static List<String> movement(List<String> applied) {
		return applied.stream().filter(c -> !c.startsWith("look") && !c.startsWith("useItemOn")).toList();
	}

	@Test
	void cursorAdvancesAndTheBodyArrives() {
		var walker = walker();
		assertEquals(WalkStatus.IDLE, walker.tick());
		assertEquals(List.of(), body.applied(), "an idle walker wrote");
		var path = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3);
		walker.follow(path);
		assertSame(path, walker.getPath());
		assertEquals(WalkStatus.WALKING, walker.tick());
		var applied = body.applied();
		assertEquals(walking(0f, false), movement(applied), "not toward +Z");
		assertEquals("look 0.0 0.0", applied.getLast());
		// In the second point's block: the cursor moves to the third.
		body.at(0.5, 0, 1.2);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()));
		// In the third point's block: heading for the last one, diagonally.
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-45f, false), movement(body.applied()), "not toward +X+Z");
		// Within 0.5 of the last point's centre, at its level.
		body.at(1.3, 0, 3.3);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		assertEquals(NEUTRAL, body.applied(), "neutral movement not written once");
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		assertEquals(List.of(), body.applied(), "an arrived walker wrote again");
		assertEquals(WalkStatus.ARRIVED, walker.getStatus());
	}

	@Test
	void notAtTheFinalLevelIsNotArrived() {
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 1, 1));
		body.at(0.5, 0, 1.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
	}

	@Test
	void aStepIsJumpedFromTheGroundWithinReach() {
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		// At the start: walking to the second point, level.
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()));
		// In the second point's block, 1 block from the step: jump.
		body.at(0.5, 0, 1.5);
		walker.tick();
		var applied = body.applied();
		assertEquals(walking(0f, true), movement(applied));
		assertTrue(applied.getLast().startsWith("look 0.0 -"), "not looking up at the step: " + applied.getLast());
		// In the air: no jump.
		body.onGround = false;
		body.at(0.5, 0.4, 1.6);
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()));
		// On the step: the next point is level, no jump.
		body.onGround = true;
		body.at(0.5, 1, 2.5);
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()));
	}

	@Test
	void aStepTooFarIsNotJumped() {
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 1, 2));
		body.at(0.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()), "jumped 2 blocks from the step");
	}

	@Test
	void aDropIsReachedOnlyOnceLanded() {
		var walker = walker();
		walker.follow(path(0, 2, 0, 0, 2, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4));
		body.at(0.5, 2, 1.5);
		walker.tick();
		body.applied();
		// Falling through the drop point's block: still heading for it.
		body.onGround = false;
		body.at(0.8, 0.5, 2.5);
		walker.tick();
		assertEquals(walking(90f, false), movement(body.applied()), "the drop point was reached in the air");
		// Landed in it: on to the next.
		body.onGround = true;
		body.at(0.8, 0, 2.5);
		walker.tick();
		var movement = movement(body.applied());
		float yaw = Float.parseFloat(movement.getFirst().substring("heading ".length()));
		assertTrue(yaw > 0 && yaw < 45, "not heading for the point after the drop: " + movement);
	}

	@Test
	void aFinalDropPointIsArrivedAtOnlyOnceLanded() {
		var walker = walker();
		walker.follow(path(0, 2, 0, 0, 2, 1, 0, 0, 2));
		body.at(0.5, 2, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// Falling through the final point's level.
		body.onGround = false;
		body.at(0.5, 0.5, 2.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "arrived in the air");
		body.onGround = true;
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aPassedPointIsSkipped() {
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3));
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()));
		// From before point 1 straight into point 2's block in one tick.
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-45f, false), movement(body.applied()), "not heading for point 3");
	}

	@Test
	void aSearchThatNeverLandsIsStuck() {
		var walker = walker(5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), new ManualFinder(), PathRule.ANY);
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck early at tick " + i);
			assertEquals(NEUTRAL, body.applied(), "not released keys without a look at tick " + i);
		}
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied());
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(List.of(), body.applied(), "a stuck walker wrote again");
	}

	@Test
	void aPathSwapKeepsTheStuckTimerRunning() {
		var walker = walker(5);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 2.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		for (int i = 0; i < 3; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick());
		}
		walker.walkTo(new Location(world, 2.5, 0, 2.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size());
		var second = path(0, 0, 0, 1, 0, 1, 2, 0, 2);
		finder.searches.getLast().complete(second);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(second, walker.getPath());
		assertEquals(WalkStatus.STUCK, walker.tick(), "the swap restarted the stuck timer");
	}

	@Test
	void aBodyInAnotherWorldIsStuck() {
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.applied();
		body.world = world("other");
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void noProgressForTheStuckDelayIsStuck() {
		var walker = walker(5);
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck early at tick " + i);
			assertEquals(walking(0f, false), movement(body.applied()));
		}
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied(), "neutral movement not written once");
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(List.of(), body.applied(), "a stuck walker wrote again");
	}

	@Test
	void progressResetsTheStuckDelay() {
		var walker = walker(5);
		walker.follow(straight(5));
		// 0.11 closer every 3 ticks: never 5 ticks without a 0.1 gain.
		for (int i = 0; i < 30; i++) {
			if (i % 3 == 2) {
				body.at(0.5, 0, body.z + 0.11);
			}
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck at tick " + i);
		}
		// Gains under 0.1 do not count.
		for (int i = 0; i < 5; i++) {
			body.at(0.5, 0, body.z + 0.01);
			walker.tick();
		}
		assertEquals(WalkStatus.STUCK, walker.getStatus());
	}

	@Test
	void theEndOfAnUnreachablePathIsStuck() {
		var walker = walker();
		walker.follow(path(false, 0, 0, 0, 0, 0, 1, 0, 0, 2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.applied();
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aSinglePointPathUnderTheBodyArrivesAtOnce() {
		var walker = walker();
		walker.follow(path(0, 0, 0));
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void stopWritesNeutralOnceAndIdles() {
		var walker = walker();
		walker.follow(straight(3));
		walker.tick();
		body.applied();
		walker.stop();
		assertEquals(WalkStatus.IDLE, walker.getStatus());
		assertNull(walker.getPath());
		assertEquals(NEUTRAL, body.applied());
		assertEquals(WalkStatus.IDLE, walker.tick());
		walker.stop();
		assertEquals(List.of(), body.applied(), "an idle walker wrote");
	}

	@Test
	void theCursorStartsAfterThePointNearestTheBody() {
		var walker = walker();
		// Nearest the third point: heading for the fourth, diagonally.
		body.at(0.5, 0, 2.4);
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3));
		walker.tick();
		var movement = movement(body.applied());
		float yaw = Float.parseFloat(movement.getFirst().substring("heading ".length()));
		assertTrue(yaw < 0, "not heading for the fourth point: " + movement);
	}

	@Test
	void aClosedDoorInTheNextPointIsRightClickedEveryTenTicks() {
		var walker = walker(100);
		closedDoors.add("0 1 2");
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
		// Walking to the second point: the door is not in it.
		walker.tick();
		assertTrue(body.applied().stream().noneMatch(c -> c.startsWith("useItemOn")), "clicked too early");
		body.at(0.5, 0, 1.5);
		walker.tick();
		var applied = body.applied();
		assertEquals(List.of("useItemOn door(0 1 2) NORTH HAND"),
				applied.stream().filter(c -> c.startsWith("useItemOn")).toList(), "head half not clicked");
		assertEquals(walking(0f, false), movement(applied), "movement stopped for the door");
		for (int i = 1; i < 10; i++) {
			walker.tick();
			assertTrue(body.applied().stream().noneMatch(c -> c.startsWith("useItemOn")), "clicked again at " + i);
		}
		walker.tick();
		assertTrue(body.applied().contains("useItemOn door(0 1 2) NORTH HAND"), "not clicked again after 10 ticks");
		// Open: no more clicks.
		closedDoors.clear();
		for (int i = 0; i < 12; i++) {
			walker.tick();
			assertTrue(body.applied().stream().noneMatch(c -> c.startsWith("useItemOn")), "clicked an open door");
		}
	}

	@Test
	void aBrainAimWinsWhileTheWalkerMovementStillApplies() {
		var walker = walker();
		walker.follow(straight(3));
		body.controls(ControlPriority.BRAIN).setLook(90f, 10f);
		walker.tick();
		var applied = body.applied();
		assertEquals(walking(0f, false), movement(applied), "the walker's movement was dropped");
		assertEquals(List.of("look 90.0 10.0"), applied.stream().filter(c -> c.startsWith("look")).toList());
	}

	@Test
	void aMovedGoalSwapsPathsAtTheNextTickWithoutANeutralTick() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(1, finder.searches.size());
		assertNull(walker.getPath());
		assertEquals(WalkStatus.WALKING, walker.tick(), "not walking while the first search runs");
		body.applied();
		var first = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6);
		finder.searches.getFirst().complete(first);
		assertNull(walker.getPath(), "the path was adopted in the callback");
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(first, walker.getPath());
		assertEquals(walking(0f, false), movement(body.applied()));
		body.at(0.5, 0, 1.5);
		walker.tick();
		body.at(0.5, 0, 2.5);
		walker.tick();
		body.applied();

		// Less than a block: no new search.
		walker.walkTo(new Location(world, 0.9, 0, 6.9), finder, PathRule.ANY);
		assertEquals(1, finder.searches.size(), "searched for a goal moved under 1 block");
		// A block or more: a new search, while the old path is still followed.
		walker.walkTo(new Location(world, 4.5, 0, 2.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size());
		assertEquals(4.5, finder.goals.getLast().getX());
		// In flight: moving the goal again starts no search.
		walker.walkTo(new Location(world, 6.5, 0, 2.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "searched while a search was in flight");
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(first, walker.getPath());
		assertEquals(walking(0f, false), movement(body.applied()), "the old path was not followed meanwhile");

		var second = path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 2, 2, 0, 2, 3, 0, 2, 4, 0, 2);
		finder.searches.getLast().complete(second);
		assertSame(first, walker.getPath());
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(second, walker.getPath());
		// Resumed after the point nearest the body (0 0 2): heading for 1 0 2 (-X
		// yaw is 90, +X is -90).
		assertEquals(walking(-90f, false), movement(body.applied()), "no seamless swap");
		// The goal moved again while searching: a search for it starts now.
		assertEquals(3, finder.searches.size(), "the goal moved during the search was not searched");
		assertEquals(6.5, finder.goals.getLast().getX());
		// The end of the second path is not an arrival: a newer goal is searched.
		for (double x = 1.5; x <= 4.5; x++) {
			body.at(x, 0, 2.5);
			assertEquals(WalkStatus.WALKING, walker.tick(), "arrived at a stale goal");
		}
		finder.searches.getLast().complete(path(4, 0, 2, 5, 0, 2, 6, 0, 2));
		walker.tick();
		body.at(6.5, 0, 2.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aFailedFirstSearchIsStuckAndALaterOneKeepsThePath() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().completeExceptionally(new IllegalStateException("rule bug"));
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied());

		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var first = path(0, 0, 0, 0, 0, 1, 0, 0, 2);
		finder.searches.getLast().complete(first);
		walker.tick();
		walker.walkTo(new Location(world, 5.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().completeExceptionally(new IllegalStateException("rule bug"));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertSame(first, walker.getPath());
	}

	@Test
	void followDropsAPendingSearch() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var plain = path(0, 0, 0, 0, 0, 1);
		walker.follow(plain);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 6));
		walker.tick();
		assertSame(plain, walker.getPath());
	}

	@Test
	void badCallsAreRejected() {
		var walker = walker();
		assertThrows(IllegalArgumentException.class, () -> new PathWalker(null));
		assertThrows(IllegalArgumentException.class, () -> new PathWalker(body, 0));
		assertThrows(IllegalArgumentException.class, () -> walker.follow(null));
		assertThrows(IllegalArgumentException.class, () -> walker.follow(new Path(List.of(), true)));
		var elsewhere = world("other");
		assertThrows(IllegalArgumentException.class,
				() -> walker.follow(new Path(List.of(new Location(elsewhere, 0, 0, 0)), true)));
		assertThrows(IllegalArgumentException.class,
				() -> walker.follow(new Path(List.of(new Location(null, 0, 0, 0)), true)));
		var finder = new ManualFinder();
		var goal = new Location(world, 0, 0, 5);
		assertThrows(IllegalArgumentException.class, () -> walker.walkTo(null, finder, PathRule.ANY));
		assertThrows(IllegalArgumentException.class, () -> walker.walkTo(goal, null, PathRule.ANY));
		assertThrows(IllegalArgumentException.class, () -> walker.walkTo(goal, finder, null));
		assertThrows(IllegalArgumentException.class,
				() -> walker.walkTo(new Location(elsewhere, 0, 0, 5), finder, PathRule.ANY));
		assertEquals(WalkStatus.IDLE, walker.getStatus(), "a rejected call changed the status");
		assertEquals(List.of(), finder.searches);

		onMain = false;
		var path = path(0, 0, 0, 0, 0, 1);
		assertThrows(IllegalStateException.class, () -> walker.follow(path));
		assertThrows(IllegalStateException.class, () -> walker.walkTo(goal, finder, PathRule.ANY));
		assertThrows(IllegalStateException.class, walker::stop);
		assertThrows(IllegalStateException.class, walker::tick);
		onMain = true;
		assertEquals(List.of(), body.applied());
	}

	@Test
	void theSameInputsGiveTheSameWrites() {
		var runs = new ArrayList<List<String>>();
		for (int run = 0; run < 3; run++) {
			body.at(0.5, 0, 0.5);
			body.applied();
			var walker = walker(10);
			walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 1, 1, 3, 1, 0, 4));
			var writes = new ArrayList<String>();
			double[][] positions = {{0.5, 0, 0.8}, {0.5, 0, 1.5}, {0.5, 1, 2.5}, {1.5, 1, 3.5}, {1.5, 0, 4.5}};
			for (var p : positions) {
				body.at(p[0], p[1], p[2]);
				writes.add(walker.tick().name());
				writes.addAll(body.applied());
			}
			runs.add(writes);
		}
		assertEquals(runs.getFirst(), runs.get(1));
		assertEquals(runs.getFirst(), runs.get(2));
		assertEquals("ARRIVED", runs.getFirst().get(runs.getFirst().size() - NEUTRAL.size() - 1));
	}

	// Story 7.1: pace.

	@Test
	void thePaceIsWalkByDefaultAndNullOrOffMainIsRejected() {
		var walker = walker();
		assertEquals(Pace.WALK, walker.getPace());
		assertThrows(IllegalArgumentException.class, () -> walker.setPace(null));
		onMain = false;
		assertThrows(IllegalStateException.class, () -> walker.setPace(Pace.SPRINT));
		onMain = true;
		assertEquals(Pace.WALK, walker.getPace(), "a rejected call changed the pace");
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()), "the default pace sprinted");
	}

	@Test
	void aSprintPaceHoldsSprintWhileDrivingAndReleasesItWhenStopping() {
		var walker = walker();
		walker.setPace(Pace.SPRINT);
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, true), movement(body.applied()));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, true), movement(body.applied()));
		// Arrived: neutral, sprint released.
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()));
		assertEquals(Pace.SPRINT, walker.getPace(), "the pace was not kept after arriving");

		// Stopped: neutral.
		body.at(0.5, 0, 0.5);
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
		walker.stop();
		assertEquals(NEUTRAL, movement(body.applied()));

		// Stuck: neutral.
		var stuck = walker(2);
		stuck.setPace(Pace.SPRINT);
		stuck.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2));
		stuck.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
		assertEquals(WalkStatus.STUCK, stuck.tick());
		assertEquals(NEUTRAL, movement(body.applied()));

		// Waiting for the first path of a goal: sprint released.
		walker.walkTo(new Location(world, 0.5, 0, 6.5), new ManualFinder(), PathRule.ANY);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()));
	}

	@Test
	void aPaceChangedMidWalkAppliesAtTheNextTickKeepingThePathAndStuckDelay() {
		var walker = walker(3);
		var path = path(0, 0, 0, 0, 0, 1, 0, 0, 2);
		walker.follow(path);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, false), movement(body.applied()));
		walker.setPace(Pace.SPRINT);
		assertEquals(List.of(), body.applied(), "setPace wrote before the next tick");
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, true), movement(body.applied()), "not sprinting, or a neutral tick");
		assertSame(path, walker.getPath());
		// No progress since follow: the third tick is the stuck delay's last.
		assertEquals(WalkStatus.STUCK, walker.tick(), "the pace change restarted the stuck delay");
		assertEquals(NEUTRAL, movement(body.applied()));

		var back = walker();
		back.setPace(Pace.SPRINT);
		back.follow(path);
		back.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
		back.setPace(Pace.WALK);
		back.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()));
	}

	// Story 7.3: fastest pace.

	/** A straight flat path along +Z, from z 0 to {@code to}, at x 0 and y 0. */
	private Path straight(int to) {
		var xyz = new int[(to + 1) * 3];
		for (int z = 0; z <= to; z++) {
			xyz[z * 3 + 2] = z;
		}
		return path(xyz);
	}

	private PathWalker fastest(Path path) {
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(path);
		return walker;
	}

	@Test
	void aLongOpenStretchIsSprintJumpedAndTheJumpPressedAgainOnLanding() {
		var walker = fastest(straight(12));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true, true), movement(body.applied()), "no sprint-jump on a long open stretch");
		// In the air: sprint held, jump released.
		body.onGround = false;
		body.at(0.5, 1.1, 2.5);
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
		// Landed, still far from the end: jump again.
		body.onGround = true;
		body.at(0.5, 0, 4.5);
		walker.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "no jump again on landing");
	}

	@Test
	void noSprintJumpWithinReachOfTheStretchEnd() {
		body.at(0.5, 0, 12.5 - PathWalker.SPRINT_JUMP_REACH + 0.1);
		var walker = fastest(straight(12));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped within reach of the end");
		// A short stretch: sprints, no jump.
		body.at(0.5, 0, 0.5);
		var shortWalker = fastest(straight(4));
		shortWalker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped on a short stretch");
	}

	@Test
	void noSprintJumpUnderACeilingAtFeetPlusTwo() {
		solid.add("0 2 7");
		var walker = fastest(straight(12));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped under a ceiling at y+2");
		// A ceiling at y+3 is fine.
		solid.clear();
		solid.add("0 3 7");
		walker.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "a ceiling at y+3 stopped the jump");
	}

	@Test
	void aTurnStepDropOrDoorEndsTheStretch() {
		// A turn 3 blocks ahead.
		var turn = fastest(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 1, 0, 3, 2, 0, 3, 3, 0, 3, 4, 0, 3, 5, 0, 3, 6, 0,
				3, 7, 0, 3, 8, 0, 3));
		turn.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a turn");
		// A step 4 blocks ahead.
		var step = fastest(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 1, 4, 0, 1, 5, 0, 1, 6, 0, 1, 7, 0, 1, 8, 0, 1,
				9, 0, 1, 10));
		step.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a step");
		// A drop 4 blocks ahead.
		body.at(0.5, 1, 0.5);
		var drop = fastest(path(0, 1, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6, 0, 0, 7, 0, 0, 8, 0, 0,
				9, 0, 0, 10));
		drop.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a drop");
		// An open door (head half) 4 blocks ahead.
		body.at(0.5, 0, 0.5);
		anyDoors.add("0 1 4");
		var door = fastest(straight(12));
		door.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a door");
		// A door far enough ahead leaves room to jump.
		anyDoors.clear();
		anyDoors.add("0 0 10");
		var far = fastest(straight(12));
		far.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "a far door stopped the jump");
	}

	@Test
	void aDiagonalStretchIsSprintJumpedOnlyWithBothSidesOpenAtFeetPlusTwo() {
		var xyz = new int[9 * 3];
		for (int i = 0; i <= 8; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 2] = i;
		}
		var walker = fastest(path(xyz));
		walker.tick();
		assertEquals(walking(-45f, true, true), movement(body.applied()), "no sprint-jump along a diagonal");
		solid.add("4 2 3");
		walker.tick();
		assertEquals(walking(-45f, false, true), movement(body.applied()), "jumped beside a blocked side");
		solid.clear();
		solid.add("3 2 4");
		walker.tick();
		assertEquals(walking(-45f, false, true), movement(body.applied()), "jumped beside the other blocked side");
	}

	@Test
	void noSprintJumpAwayFromTheStretchLine() {
		body.at(0.9, 0, 0.5);
		var walker = fastest(straight(12));
		walker.tick();
		var movement = movement(body.applied());
		assertEquals("jump false", movement.get(5), "jumped 0.4 block off the line: " + movement);
		assertEquals("sprint true", movement.get(7));
	}

	@Test
	void aBodyThatCannotSprintWalksAtTheFastestPaceButStillClimbsSteps() {
		body.canSprint = false;
		var walker = fastest(straight(12));
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()), "sprinted or jumped while hungry");
		var step = fastest(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		body.at(0.5, 0, 1.5);
		step.tick();
		assertEquals(walking(0f, true, false), movement(body.applied()), "did not climb the step while hungry");
		// Food back: sprint-jumps again.
		body.canSprint = true;
		body.at(0.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()));
	}

	@Test
	void theSprintPaceHoldsTheKeyWhateverTheBody() {
		body.canSprint = false;
		var walker = walker();
		walker.setPace(Pace.SPRINT);
		walker.follow(straight(12));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
	}

	@Test
	void aFlatPointPassedInTheAirIsReached() {
		var walker = fastest(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3, 2, 0, 4));
		walker.tick();
		body.applied();
		// In the air over the third point, a block above its level.
		body.onGround = false;
		body.at(0.5, 1.2, 2.3);
		walker.tick();
		var movement = movement(body.applied());
		float yaw = Float.parseFloat(movement.getFirst().substring("heading ".length()));
		assertTrue(yaw < 0, "still heading for the point passed in the air: " + movement);
	}

	@Test
	void aFlatPointAfterADropIsNotReachedInTheAir() {
		body.at(0.5, 2, 1.5);
		var walker = fastest(path(0, 2, 0, 0, 2, 1, 0, 0, 2, 0, 0, 3, 1, 0, 4));
		walker.tick();
		body.applied();
		// Past the drop point, over the next one, a block above it.
		body.onGround = false;
		body.at(0.5, 1.2, 3.3);
		walker.tick();
		var movement = movement(body.applied());
		float yaw = Float.parseFloat(movement.getFirst().substring("heading ".length()));
		assertEquals(180f, Math.abs(yaw), "skipped the drop point in the air: " + movement);
	}

	// Story 7.4: gap jumps.

	/**
	 * A flat path along +Z at x 0, y 0, from z 0 to the take-off at z 2, then over
	 * a gap of {@code gap} blocks to the landing and one point further.
	 */
	private Path gapPath(int gap) {
		int landing = 3 + gap;
		return path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, landing, 0, 0, landing + 1);
	}

	private PathWalker paced(Pace pace, Path path) {
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	@Test
	void aGapIsJumpedOnlyFromTheTakeOffEdgeWithSprintHeldOnTheRunUpAndInTheAir() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		// The run-up, toward the take-off.
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, true), movement(body.applied()), "no sprint on the run-up");
		// On the take-off, before the edge: no jump yet.
		body.at(0.5, 0, 2.5 + PathWalker.GAP_TAKEOFF - 0.05);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped before the take-off edge");
		// Past the edge, on the ground: jump.
		body.at(0.5, 0, 2.5 + PathWalker.GAP_TAKEOFF + 0.05);
		walker.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "no jump at the take-off edge");
		// In the air over the gap: forward and sprint held, jump released.
		body.onGround = false;
		body.at(0.5, 1.1, 3.6);
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "forward or sprint not held in the air");
		// Over the landing, still in the air: not reached yet, still heading for it.
		body.at(0.5, 0.2, 5.2);
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "the landing was reached in the air");
		// Landed: on to the next point.
		body.onGround = true;
		body.at(0.5, 0, 5.4);
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()));
		body.at(0.5, 0, 6.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aGapIsJumpedOnlyOnTheGroundAtTheTakeOffLevel() {
		var walker = paced(Pace.SPRINT, gapPath(2));
		body.at(0.5, 0, 2.5);
		walker.tick();
		body.applied();
		// Past the edge but in the air (still rising from a jump): no jump pressed.
		body.onGround = false;
		body.at(0.5, 0.3, 2.9);
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jump pressed in the air");
	}

	@Test
	void aGapAlongMinusXIsJumpedPastItsOwnEdge() {
		body.at(-0.5, 0, 0.5);
		var walker = paced(Pace.FASTEST, path(-1, 0, 0, -2, 0, 0, -5, 0, 0, -6, 0, 0));
		body.at(-1.5 + 0.2, 0, 0.5);
		walker.tick();
		assertEquals(walking(90f, false, true), movement(body.applied()), "jumped behind the take-off centre");
		body.at(-1.5 - PathWalker.GAP_TAKEOFF - 0.05, 0, 0.5);
		walker.tick();
		assertEquals(walking(90f, true, true), movement(body.applied()), "no jump past the -X edge");
	}

	@Test
	void aOneBlockGapIsJumpedWithoutSprintAtWalkingPace() {
		var walker = paced(Pace.WALK, gapPath(1));
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()));
		body.at(0.5, 0, 2.9);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true, false), movement(body.applied()), "a 1-block gap not jumped, or sprinted");
		body.onGround = false;
		body.at(0.5, 0.8, 3.5);
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()));
	}

	@Test
	void aGapThatNeedsSprintIsStuckOnTheTakeOffAtWalkingPace() {
		var walker = paced(Pace.WALK, gapPath(2));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, false), movement(body.applied()), "sprinted on the run-up at walking pace");
		body.at(0.5, 0, 2.3);
		assertEquals(WalkStatus.STUCK, walker.tick(), "a 2-block gap tried at walking pace");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aBodyThatCannotSprintIsStuckOnTheTakeOffOfAGapThatNeedsIt() {
		for (var pace : List.of(Pace.FASTEST, Pace.SPRINT)) {
			body.canSprint = false;
			body.onGround = true;
			body.at(0.5, 0, 0.5);
			var walker = paced(pace, gapPath(3));
			body.at(0.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			body.applied();
			body.at(0.5, 0, 2.2);
			assertEquals(WalkStatus.STUCK, walker.tick(), "a hungry body tried a 3-block gap at " + pace);
			assertEquals(NEUTRAL, body.applied());
		}
		// A 1-block gap needs no sprint: walked and jumped.
		body.at(0.5, 0, 0.5);
		var walker = paced(Pace.FASTEST, gapPath(1));
		body.at(0.5, 0, 2.9);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true, false), movement(body.applied()), "a hungry body did not jump a 1-block gap");
	}

	@Test
	void aLowerGapLandingIsReachedOnlyOnceLandedAndTheFinalOneArrivedAtOnTheGround() {
		body.at(0.5, 2, 0.5);
		var walker = paced(Pace.FASTEST, path(0, 2, 0, 0, 2, 1, 0, 2, 2, 0, 0, 5));
		body.at(0.5, 2, 2.9);
		walker.tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "no jump toward a lower landing");
		body.onGround = false;
		body.at(0.5, 0.4, 5.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "arrived in the air");
		body.onGround = true;
		body.at(0.5, 0, 5.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		// A same-level final landing too.
		body.at(0.5, 0, 0.5);
		var flat = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4));
		body.at(0.5, 0, 2.9);
		assertEquals(WalkStatus.WALKING, flat.tick());
		body.onGround = false;
		body.at(0.5, 0.2, 4.5);
		assertEquals(WalkStatus.WALKING, flat.tick(), "arrived at a gap landing in the air");
		body.onGround = true;
		body.at(0.5, 0, 4.5);
		assertEquals(WalkStatus.ARRIVED, flat.tick());
	}

	@Test
	void theWalkerSearchesAtItsPace() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(List.of(Pace.WALK), finder.paces);
		walker.setPace(Pace.FASTEST);
		finder.searches.getLast().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6));
		walker.tick();
		walker.walkTo(new Location(world, 4.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(List.of(Pace.WALK, Pace.FASTEST), finder.paces);
		// A finder that ignores the pace still works: the default forwards to find.
		var plain = new PathFinder() {
			int calls;

			@Override
			public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule) {
				calls++;
				return new CompletableFuture<>();
			}
		};
		var other = walker();
		other.setPace(Pace.SPRINT);
		other.walkTo(new Location(world, 0.5, 0, 6.5), plain, PathRule.ANY);
		assertEquals(1, plain.calls);
		assertThrows(IllegalArgumentException.class,
				() -> plain.find(body.getLocation(), body.getLocation(), PathRule.ANY, null));
	}

	private static float yaw(List<String> movement) {
		return Float.parseFloat(movement.getFirst().substring("heading ".length()));
	}

	@Test
	void aGapLandingIsNotPassedInTheAirBeforeATurn() {
		var walker = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5, 1, 0, 5));
		body.at(0.5, 0, 2.9);
		walker.tick();
		body.applied();
		// In the air one level above the landing: still heading for it.
		body.onGround = false;
		body.at(0.5, 1.1, 5.4);
		walker.tick();
		var airborne = movement(body.applied());
		assertEquals(0f, yaw(airborne), 1f, "the landing was passed in the air: " + airborne);
		// In the air one level above the point after it: still heading for the landing.
		body.at(1.3, 1.1, 5.4);
		walker.tick();
		var past = movement(body.applied());
		assertTrue(yaw(past) > 0, "the point after the landing was passed in the air: " + past);
		// On the ground in the landing: turns toward (1, 0, 5).
		body.onGround = true;
		body.at(0.5, 0, 5.4);
		walker.tick();
		var landed = movement(body.applied());
		assertTrue(yaw(landed) < -45, "not turning after the landing: " + landed);
	}

	@Test
	void aBodyThatCannotSprintSearchesAtWalkingPace() {
		body.canSprint = false;
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(List.of(Pace.WALK), finder.paces);
	}

	@Test
	void aPaceChangedWhileWalkingToAGoalSearchesAgainKeepingTheOldPath() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var first = straight(6);
		finder.searches.getLast().complete(first);
		walker.tick();
		walker.setPace(Pace.WALK);
		walker.tick();
		assertEquals(1, finder.searches.size(), "searched again for the same pace");
		walker.setPace(Pace.FASTEST);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(List.of(Pace.WALK, Pace.FASTEST), finder.paces, "no new search at the new pace");
		assertSame(first, walker.getPath(), "the old path was dropped before the new one landed");
		var second = straight(6);
		finder.searches.getLast().complete(second);
		walker.tick();
		assertSame(second, walker.getPath());
	}

	@Test
	void noSearchStartsInTheAirOverAGap() {
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gapPath(2));
		body.at(0.5, 0, 2.9);
		walker.tick();
		body.onGround = false;
		body.at(0.5, 1.1, 3.6);
		walker.walkTo(new Location(world, 4.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(1, finder.searches.size(), "searched in the air over the gap");
		walker.tick();
		assertEquals(1, finder.searches.size(), "searched in the air over the gap");
		body.onGround = true;
		body.at(0.5, 0, 5.4);
		walker.tick();
		assertEquals(2, finder.searches.size(), "no search once landed");
	}

	// Story 7.5: any-angle lines.

	/** Floors the fake world under feet level 0 over a box of columns. */
	private void floor(int x1, int z1, int x2, int z2) {
		for (int x = x1; x <= x2; x++) {
			for (int z = z1; z <= z2; z++) {
				solid.add(x + " -1 " + z);
			}
		}
	}

	/** The open room: a floor from (-1, -1) to (13, 6). */
	private void room() {
		floor(-1, -1, 13, 6);
	}

	/**
	 * The A* path across the room from (0, 0) to (12, 5) at feet level 0: diagonal
	 * to (5, 5), then along +X. Point {@code i} is (i, i) up to 5, then (i, 5).
	 */
	private Path roomPath() {
		var xyz = new int[13 * 3];
		for (int i = 0; i <= 12; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		return path(xyz);
	}

	/** The walker's yaw from the body toward the centre of block column (x, z). */
	private float yawTo(int x, int z) {
		return (float) Math.toDegrees(Math.atan2(-(x + 0.5 - body.x), z + 0.5 - body.z)) + 0f;
	}

	/** Ticks the walker and @return the heading it wrote. */
	private float headingAfterTick(PathWalker walker) {
		walker.tick();
		return yaw(movement(body.applied()));
	}

	@Test
	void aLineIsTakenAcrossAnOpenRoomToTheFurthestPoint() {
		room();
		var walker = walker();
		var path = roomPath();
		walker.follow(path);
		assertEquals(yawTo(12, 5), headingAfterTick(walker), 1e-3, "not heading straight for the last point");
		assertSame(path, walker.getPath());
		// Along the line, still heading for the last point.
		body.at(0.5 + 6 * 12 / 13.0, 0, 0.5 + 6 * 5 / 13.0);
		assertEquals(yawTo(12, 5), headingAfterTick(walker), 1e-3);
		body.at(12.4, 0, 5.4);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void noLineWithoutFloorAndAStraightPathIsNoShorterAsALine() {
		// No floor at all: the path points are followed.
		var walker = walker();
		walker.follow(roomPath());
		assertEquals(-45f, headingAfterTick(walker), 1e-3);
		// A straight path on a floor: a line is no shorter, none is taken.
		floor(-1, -1, 1, 13);
		var straight = walker();
		straight.follow(straight(12));
		for (int i = 0; i < 4; i++) {
			assertEquals(0f, headingAfterTick(straight), 1e-3);
		}
	}

	/**
	 * Follows the room path with {@code obstacle} at column (6, 3), off the path,
	 * and checks lines are refused across it: the first tick's four checks (points
	 * 12 to 9) fail, the second takes the line to (6, 5), the first that clears it.
	 */
	private void assertNoLineAcrossColumnSixThree(PathWalker walker, PathResult path) {
		if (path != null) {
			walker.follow(path);
		}
		long checks = walker.lineChecks;
		assertEquals(-45f, headingAfterTick(walker), 1e-3, "took a line across (6, 3), or none on the path");
		assertEquals(PathWalker.MAX_LINE_CHECKS, walker.lineChecks - checks, "not the tick's whole budget");
		checks = walker.lineChecks;
		assertEquals(yawTo(6, 5), headingAfterTick(walker), 1e-3, "not the line to (6, 5)");
		assertTrue(walker.lineChecks - checks <= PathWalker.MAX_LINE_CHECKS);
	}

	@Test
	void noLineOverAHole() {
		room();
		solid.remove("6 -1 3");
		assertNoLineAcrossColumnSixThree(walker(), roomPath());
	}

	@Test
	void aLongerLineFoundOnALineReplacesIt() {
		room();
		solid.remove("6 -1 3");
		var walker = walker();
		assertNoLineAcrossColumnSixThree(walker, roomPath());
		// 7 blocks along the line to (6, 5): the line to (12, 5) clears the hole.
		double length = Math.hypot(6, 5);
		body.at(0.5 + 7 * 6 / length, 0, 0.5 + 7 * 5 / length);
		long checks = walker.lineChecks;
		assertEquals(yawTo(12, 5), headingAfterTick(walker), 1e-3, "the longer line did not replace the shorter");
		assertTrue(walker.lineChecks - checks <= PathWalker.MAX_LINE_CHECKS);
	}

	@Test
	void theFirstLineEndsLookaheadPointsPastTheCursor() {
		floor(-1, -1, 21, 6);
		// Diagonal to (5, 5), then along +X to (20, 5): 21 points.
		var xyz = new int[21 * 3];
		for (int i = 0; i <= 20; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		var walker = walker();
		walker.follow(path(xyz));
		// The cursor starts at 1: the line goes to point 1 + LOOKAHEAD.
		int end = 1 + PathWalker.LOOKAHEAD;
		assertEquals(yawTo(end, 5), headingAfterTick(walker), 1e-3, "the first line does not end at the lookahead");
	}

	@Test
	void aBodyHeldStillOnALineIsStuck() {
		room();
		var walker = walker(5);
		walker.follow(roomPath());
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawTo(12, 5), yaw(movement(body.applied())), 1e-3, "no line taken");
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck early at tick " + i);
		}
		assertEquals(WalkStatus.STUCK, walker.tick(), "held still on a line, not stuck");
	}

	@Test
	void aBodySwingingOnAndOffItsLineIsStillStuck() {
		room();
		var walker = walker(5);
		walker.follow(roomPath());
		walker.tick();
		assertEquals(yawTo(12, 5), yaw(movement(body.applied())), 1e-3, "no line taken");
		// Half a block off the line and back, each tick: lines left and taken again.
		var statuses = new ArrayList<WalkStatus>();
		for (int i = 0; i < 12 && walker.getStatus() == WalkStatus.WALKING; i++) {
			alongRoomLine(1, 0);
			if (i % 2 == 0) {
				body.at(body.x - 5 / 13.0 * 0.5, 0, body.z + 12 / 13.0 * 0.5);
			}
			statuses.add(walker.tick());
		}
		assertEquals(WalkStatus.STUCK, walker.getStatus(), "never stuck while swinging: " + statuses);
		assertTrue(statuses.size() <= 6, "stuck only after " + statuses.size() + " ticks: " + statuses);
	}

	@Test
	void theRuleIsAskedAtTheLevelsTheBodyCrossesAboveAColumn() {
		var path = riseRoom();
		// Column (5, 2), level 0, is still under the box after the rise: the body's
		// feet cross level 1 there.
		PathRule above = (view, x, y, z) -> !(x == 5 && y == 1 && z == 2);
		assertTrue(Math.abs(headingAfterTick(walkWith(above, path)) - yawTo(12, 5)) > 0.1,
				"a line across a forbidden level above a column");
		// The same block at the column's own level is never crossed: the line holds.
		body.at(0.5, 0, 0.5);
		PathRule below = (view, x, y, z) -> !(x == 5 && y == 2 && z == 2);
		assertEquals(yawTo(12, 5), headingAfterTick(walkWith(below, path)), 1e-3);
	}

	@Test
	void noLineThroughAPillarOrABlockedBlock() {
		room();
		solid.add("6 1 3");
		assertNoLineAcrossColumnSixThree(walker(), roomPath());
		solid.remove("6 1 3");
		body.at(0.5, 0, 0.5);
		blocked.add("6 0 3");
		assertNoLineAcrossColumnSixThree(walker(), roomPath());
		blocked.clear();
		body.at(0.5, 0, 0.5);
		anyDoors.add("6 0 3");
		assertNoLineAcrossColumnSixThree(walker(), roomPath());
	}

	/** Walks to the room's last point with {@code rule}, on the room path. */
	private PathWalker walkRoomWith(PathRule rule) {
		return walkWith(rule, roomPath());
	}

	/** Walks to {@code path}'s last point with {@code rule}, on {@code path}. */
	private PathWalker walkWith(PathRule rule, Path path) {
		var walker = walker();
		var finder = new ManualFinder();
		var last = path.getFinalPoint();
		walker.walkTo(new Location(world, last.getX() + 0.5, last.getY(), last.getZ() + 0.5), finder, rule);
		finder.searches.getLast().complete(path);
		return walker;
	}

	@Test
	void noLineAcrossAForbiddenOrCostedColumnButFollowIgnoresTheRule() {
		room();
		PathRule forbidden = (view, x, y, z) -> !(x == 6 && z == 3);
		assertNoLineAcrossColumnSixThree(walkRoomWith(forbidden), null);
		body.at(0.5, 0, 0.5);
		var costed = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public double cost(BlockView view, int x, int y, int z) {
				return x == 6 && z == 3 ? 1 : 0;
			}
		};
		assertNoLineAcrossColumnSixThree(walkRoomWith(costed), null);
		// A cost on a path point does not refuse a line over it.
		body.at(0.5, 0, 0.5);
		var onThePath = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public double cost(BlockView view, int x, int y, int z) {
				return x == 12 && z == 5 ? 3 : 0;
			}
		};
		var walker = walkRoomWith(onThePath);
		assertEquals(yawTo(12, 5), headingAfterTick(walker), 1e-3, "a cost on the last point refused the line");
		// follow uses PathRule.ANY: the forbidden column no longer matters.
		body.at(0.5, 0, 0.5);
		var followed = walkRoomWith(forbidden);
		followed.follow(roomPath());
		assertEquals(yawTo(12, 5), headingAfterTick(followed), 1e-3, "follow applied the old rule");
	}

	@Test
	void theRulesPassageOverridesTheBlocks() {
		room();
		solid.remove("6 -1 3");
		var bridge = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return x == 6 && y == -1 && z == 3 ? Passage.FLOOR : Passage.DEFAULT;
			}
		};
		assertEquals(yawTo(12, 5), headingAfterTick(walkRoomWith(bridge)), 1e-3, "the bridge was not crossed");
		solid.add("6 -1 3");
		body.at(0.5, 0, 0.5);
		var wall = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return x == 6 && y == 1 && z == 3 ? Passage.BLOCKED : Passage.DEFAULT;
			}
		};
		assertNoLineAcrossColumnSixThree(walkRoomWith(wall), null);
		var nullPassage = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return null;
			}
		};
		body.at(0.5, 0, 0.5);
		var broken = walkRoomWith(nullPassage);
		assertThrows(IllegalStateException.class, broken::tick);
	}

	/**
	 * A path from (0, 0) diagonally to (5, 5), then along +X to {@code (8, 5)},
	 * then {@code after} (x, y, z triples).
	 */
	private Path roomPathThen(int... after) {
		var xyz = new int[9 * 3 + after.length];
		for (int i = 0; i <= 8; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		System.arraycopy(after, 0, xyz, 27, after.length);
		return path(xyz);
	}

	@Test
	void aDropAGapOrADoorEndsTheLineBeforeIt() {
		room();
		// A drop after (8, 5).
		var drop = walker();
		drop.follow(roomPathThen(9, -1, 5, 10, -1, 5, 11, -1, 5));
		assertEquals(yawTo(8, 5), headingAfterTick(drop), 1e-3, "the line did not end before the drop");
		// A gap after (8, 5).
		body.at(0.5, 0, 0.5);
		var gap = walker();
		gap.follow(roomPathThen(10, 0, 5, 11, 0, 5, 12, 0, 5));
		assertEquals(yawTo(8, 5), headingAfterTick(gap), 1e-3, "the line did not end before the gap");
		// A door in (8, 5)'s head block: the line ends at (7, 5).
		body.at(0.5, 0, 0.5);
		anyDoors.add("8 1 5");
		var door = walker();
		door.follow(roomPathThen(9, 0, 5, 10, 0, 5));
		assertEquals(yawTo(7, 5), headingAfterTick(door), 1e-3, "the line did not end before the door");
	}

	/**
	 * The room with a one-block rise across it from x 6: feet level 1 there. The
	 * path from (0, 0) diagonally to (5, 5), steps up to (6, 5), then on to (12,
	 * 5).
	 */
	private Path riseRoom() {
		room();
		for (int x = 6; x <= 13; x++) {
			for (int z = -1; z <= 6; z++) {
				solid.add(x + " 0 " + z);
			}
		}
		var xyz = new int[13 * 3];
		for (int i = 0; i <= 12; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 1] = i >= 6 ? 1 : 0;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		return path(xyz);
	}

	/**
	 * Puts the body {@code s} blocks along the line from (0.5, 0.5) to (12.5, 5.5).
	 */
	private void alongRoomLine(double s, double y) {
		body.at(0.5 + s * 12 / 13, y, 0.5 + s * 5 / 13);
	}

	@Test
	void aRiseOnALineIsJumpedOnTheGroundWithinReachOfItsEdge() {
		var walker = walker();
		walker.follow(riseRoom());
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()), "no line over the rise");
		// The widened box reaches the rise's columns 5 * 13 / 12 blocks along.
		double rise = 5 * 13 / 12.0;
		alongRoomLine(rise - PathWalker.RISE_REACH - 0.05, 0);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()), "jumped too far from the rise");
		alongRoomLine(rise - PathWalker.RISE_REACH + 0.05, 0);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), true), movement(body.applied()), "no jump at the rise");
		// In the air: no jump.
		body.onGround = false;
		alongRoomLine(rise, 0.8);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()));
		// Up: no jump.
		body.onGround = true;
		alongRoomLine(rise + 1, 1);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()));
		body.at(12.5, 1, 5.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aRiseWithNoHeadroomBeforeItIsNoLine() {
		var path = riseRoom();
		// A ceiling at feet + 2 over a column before the rise, swept after it.
		solid.add("5 2 2");
		var walker = walker();
		walker.follow(path);
		float heading = headingAfterTick(walker);
		assertTrue(Math.abs(heading - yawTo(12, 5)) > 0.1, "a line under a low ceiling at the rise: " + heading);
	}

	@Test
	void aLineIsSprintJumpedAtTheFastestPaceAndNotNearItsEndOrARise() {
		room();
		var walker = fastest(roomPath());
		walker.tick();
		assertEquals(walking(yawTo(12, 5), true, true), movement(body.applied()), "no sprint-jump on the line");
		// Within reach of the line's end: sprint, no jump.
		alongRoomLine(13 - PathWalker.SPRINT_JUMP_REACH + 0.1, 0);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()), "jumped near the line's end");
		// A ceiling at feet + 2 over a swept column: no jump.
		alongRoomLine(1, 0);
		solid.add("6 2 3");
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()), "jumped under a ceiling");
		solid.remove("6 2 3");

		// A rise 5.4 blocks along: a jump from the start, none a block further.
		body.at(0.5, 0, 0.5);
		var rise = fastest(riseRoom());
		rise.tick();
		assertEquals(walking(yawTo(12, 5), true, true), movement(body.applied()));
		alongRoomLine(1, 0);
		rise.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()), "jumped toward the rise");
		// Sprinting, the rise is jumped from further away than walking.
		double edge = 5 * 13 / 12.0;
		alongRoomLine(edge - PathWalker.SPRINT_RISE_REACH - 0.05, 0);
		rise.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()), "jumped too far from the rise");
		alongRoomLine(edge - PathWalker.SPRINT_RISE_REACH + 0.05, 0);
		rise.tick();
		assertEquals(walking(yawTo(12, 5), true, true), movement(body.applied()), "no sprinting jump at the rise");
	}

	@Test
	void aBodyKnockedOffItsLineFallsBackToThePath() {
		room();
		var walker = walker();
		walker.follow(roomPath());
		walker.tick();
		body.applied();
		// No line holds any more; the line taken is kept while the body is on it.
		solid.clear();
		alongRoomLine(3, 0);
		body.at(body.x - 5 / 13.0 * 0.1, 0, body.z + 12 / 13.0 * 0.1);
		assertEquals(yawTo(12, 5), headingAfterTick(walker), 1e-3, "left a line 0.1 block off it");
		// Pushed 0.5 block off: back to the point after the nearest one, (3, 3).
		alongRoomLine(3, 0);
		body.at(body.x - 5 / 13.0 * 0.5, 0, body.z + 12 / 13.0 * 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawTo(3, 3), yaw(movement(body.applied())), 1e-3, "not back on the path");
		// It walks on along the path from there.
		body.at(3.5, 0, 3.5);
		assertEquals(yawTo(4, 4), headingAfterTick(walker), 1e-3);
	}

	@Test
	void lineChecksStayWithinTheBudgetEveryTick() {
		room();
		// Holes off the path, so most lines fail.
		for (int x = 2; x <= 11; x++) {
			solid.remove(x + " -1 " + (x <= 5 ? x - 2 : 3));
		}
		var walker = walker(1000);
		walker.follow(roomPath());
		for (int i = 0; i < 20; i++) {
			long checks = walker.lineChecks;
			int reads = lineReads;
			walker.tick();
			assertTrue(walker.lineChecks - checks <= PathWalker.MAX_LINE_CHECKS, "too many checks at tick " + i);
			// Per check: at most 16 x 9 columns, 3 blocks each.
			assertTrue(lineReads - reads <= PathWalker.MAX_LINE_CHECKS * 16 * 9 * 3, "too many reads at tick " + i);
		}
	}

	@Test
	void theSameRoomGivesTheSameWrites() {
		room();
		solid.remove("6 -1 3");
		var runs = new ArrayList<List<String>>();
		for (int run = 0; run < 3; run++) {
			body.at(0.5, 0, 0.5);
			body.applied();
			var walker = walker();
			walker.setPace(Pace.FASTEST);
			walker.follow(roomPath());
			var writes = new ArrayList<String>();
			double[][] positions = {{0.5, 0.5}, {1.2, 1.1}, {2.5, 2.4}, {4.1, 4.3}, {6.5, 5.5}, {9.5, 5.5}};
			for (var p : positions) {
				body.at(p[0], 0, p[1]);
				writes.add(walker.tick().name());
				writes.addAll(body.applied());
			}
			runs.add(writes);
		}
		assertEquals(runs.getFirst(), runs.get(1));
		assertEquals(runs.getFirst(), runs.get(2));
	}

	// Story 7.8: partial floors and the body's step height.

	private static final Reading SLAB = new Reading(Kind.FLOOR, 0.5, 0.5, 0);

	private static final Reading TRAPDOOR = new Reading(Kind.FLOOR, 0.1875, 0.1875, 0);

	/** Makes the fake world's block at "x y z" a partial floor. */
	private void partial(String key, Reading reading) {
		solid.add(key);
		floors.put(key, reading);
	}

	@Test
	void aStepWithinTheStepHeightIsWalkedWithNoJump() {
		body.stepHeight = 1.1;
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		walker.tick();
		body.applied();
		// In the second point's block, 1 block from the step: no jump.
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()), "jumped a step within the step height");
	}

	@Test
	void aSlabIsWalkedUpAndTheBodyOnItIsAtTheLevelAboveIt() {
		solid.add("0 -1 0");
		solid.add("0 -1 1");
		partial("0 0 2", SLAB);
		partial("0 0 3", SLAB);
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		walker.tick();
		body.applied();
		// 1 block from the slab: a 0.5 rise, walked.
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(0f, false), movement(body.applied()), "jumped onto a slab");
		// On the slab: at its point, heading for the last one.
		body.at(0.5, 0.5, 2.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()));
		body.at(0.5, 0.5, 3.4);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not arrived on a slab");
	}

	@Test
	void aTrapdoorFloorIsArrivedOnAndTheRiseOffItJumpedAboveTheStepHeight() {
		solid.add("0 -1 0");
		partial("0 -1 1", TRAPDOOR);
		partial("0 -1 2", TRAPDOOR);
		solid.add("0 -1 3");
		var onTrapdoors = walker();
		onTrapdoors.follow(path(0, 0, 0, 0, 0, 1));
		body.at(0.5, -0.8125, 1.4);
		assertEquals(WalkStatus.ARRIVED, onTrapdoors.tick(), "not arrived on a trapdoor");

		for (double step : new double[]{0.6, 1.1}) {
			body.stepHeight = step;
			body.at(0.5, 0, 0.5);
			var walker = walker();
			walker.follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
			walker.tick();
			body.applied();
			// On the second trapdoor, 1 block from the full block: a 0.8125 rise.
			body.at(0.5, -0.8125, 2.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			assertEquals(walking(0f, step < 0.8), movement(body.applied()), "at step height " + step);
		}
	}

	@Test
	void aWalkedRiseOnALineIsNotJumpedAndDoesNotEndTheSprintJumpStretch() {
		body.stepHeight = 1.1;
		var fastest = fastest(riseRoom());
		fastest.tick();
		assertEquals(walking(yawTo(12, 5), true, true), movement(body.applied()), "no line over a walked rise");
		// A block along: the rise 4.4 blocks ahead does not stop the sprint-jumps.
		alongRoomLine(1, 0);
		fastest.tick();
		assertEquals(walking(yawTo(12, 5), true, true), movement(body.applied()), "a walked rise ended the stretch");

		// At walking pace, the rise is walked up with no jump.
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(riseRoom());
		walker.tick();
		body.applied();
		double edge = 5 * 13 / 12.0;
		alongRoomLine(edge - PathWalker.RISE_REACH + 0.05, 0);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()), "jumped a walked rise");
		alongRoomLine(edge + 1, 1);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawTo(12, 5), false), movement(body.applied()));
	}

	@Test
	void theWalkerSearchesWithTheBodysStepHeight() {
		body.stepHeight = 1.1;
		var finder = new ManualFinder();
		walker().walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(List.of(1.1), finder.stepHeights);
	}

	@Test
	void noSprintJumpUnderACeilingPastAWalkedRise() {
		body.stepHeight = 1.1;
		var path = riseRoom();
		// Feet level 1 past the rise: a ceiling at 1 + 2 over (7, 3), on the line.
		solid.add("7 3 3");
		var walker = fastest(path);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()),
				"sprint-jumped toward a ceiling past the rise");
		alongRoomLine(1, 0);
		walker.tick();
		assertEquals(walking(yawTo(12, 5), false, true), movement(body.applied()));
	}

	@Test
	void aBodyOnACarpetBesideAnEndRodIsAtTheCarpetsLevel() {
		solid.add("0 -1 0");
		solid.add("0 -1 1");
		// An end rod in the next column, which the body's box overlaps.
		solid.add("1 0 1");
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1));
		body.at(0.75, 0.0625, 1.4);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the end rod lifted the body's level");
	}

	@Test
	void noLineOverFloorsSpreadMoreThanTheStepHeight() {
		room();
		// A closed bottom trapdoor among full blocks: floors spread 0.8125.
		partial("6 -1 3", TRAPDOOR);
		assertNoLineAcrossColumnSixThree(walker(), roomPath());
	}

	@Test
	void noLineOverARiseAboveTheJumpRise() {
		body.stepHeight = 1.1;
		var path = riseRoom();
		// Bottom slabs before the rise: from their top to the rise's, 1.5 blocks.
		for (int z = -1; z <= 6; z++) {
			partial("5 -1 " + z, SLAB);
		}
		var walker = walker();
		walker.follow(path);
		float heading = headingAfterTick(walker);
		assertTrue(Math.abs(heading - yawTo(12, 5)) > 0.1, "a line over a 1.5-block rise: " + heading);
	}

	// Story 7.9: sneak points.

	/** A top slab: a floor whose boxes leave half a block under them. */
	private static final Reading TOP_SLAB = new Reading(Kind.FLOOR, 1, 1, 0, 0.5);

	/**
	 * A path with hints: {@link PathMove#SNEAK} and {@link PathMove#CLIMB} at the
	 * given indices, else walks.
	 */
	private record Hinted(Path path, Set<Integer> sneaks, Set<Integer> climbs) implements HintedPathResult {

		Hinted(Path path, Set<Integer> sneaks) {
			this(path, sneaks, Set.of());
		}

		@Override
		public List<Location> getPoints() {
			return path.getPoints();
		}

		@Override
		public int getNextPointIndex() {
			return 0;
		}

		@Override
		public Location getNextPoint() {
			return path.getNextPoint();
		}

		@Override
		public Location getFinalPoint() {
			return path.getFinalPoint();
		}

		@Override
		public boolean canReachFinalPoint() {
			return path.canReachFinalPoint();
		}

		@Override
		public PathMove getMove(int index) {
			if (index < 0 || index >= path.points().size()) {
				throw new IndexOutOfBoundsException(index);
			}
			return index == 0
					? PathMove.START
					: sneaks.contains(index) ? PathMove.SNEAK : climbs.contains(index) ? PathMove.CLIMB : PathMove.WALK;
		}
	}

	/** The movement writes of a sneaking tick heading at {@code yaw}. */
	private static List<String> sneaking(float yaw) {
		return List.of("heading " + yaw, "forward true", "backward false", "left false", "right false", "jump false",
				"sneak true", "sprint false");
	}

	/**
	 * Walks {@code walker} along {@link #straight(int) straight(12)} whose points 5
	 * to 7 are sneak points: sneak is held from when the cursor reaches point 5
	 * until the body's box leaves point 7's column, sprint and jump released
	 * meanwhile, and it arrives standing.
	 */
	private void assertSneaksThroughFiveToSeven(PathWalker walker, boolean sprint) {
		for (int z = 0; z <= 3; z++) {
			body.at(0.5, 0, z + 0.5);
			walker.tick();
			assertEquals(walking(0f, false, sprint), movement(body.applied()),
					"sneaking, or jumping, before the gap at z " + z);
		}
		// Reached point 4: the cursor is the first sneak point.
		for (int z = 4; z <= 7; z++) {
			body.at(0.5, 0, z + 0.5);
			walker.tick();
			assertEquals(sneaking(0f), movement(body.applied()), "not sneaking at z " + z);
		}
		// Past the last sneak point, the box still in its column.
		body.at(0.5, 0, 8.25);
		walker.tick();
		assertEquals(sneaking(0f), movement(body.applied()), "stood up with the box under the ceiling");
		// Out of it.
		for (int z = 8; z <= 11; z++) {
			body.at(0.5, 0, z + 0.5 - (z == 8 ? 0.15 : 0));
			walker.tick();
			assertEquals(walking(0f, false, sprint), movement(body.applied()), "still sneaking at z " + z);
		}
		body.at(0.5, 0, 12.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "not standing at the goal");
	}

	@Test
	void aHintedPathIsSneakedThroughAtTheFastestPaceWithNoSprintOrJump() {
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(12), Set.of(5, 6, 7)));
		assertSneaksThroughFiveToSeven(walker, true);
	}

	@Test
	void aPlainPathIsSneakedThroughWhereTheHeadBlockIsAFloor() {
		for (int z = 5; z <= 7; z++) {
			partial("0 1 " + z, TOP_SLAB);
		}
		assertSneaksThroughFiveToSeven(fastest(straight(12)), true);
		body.at(0.5, 0, 0.5);
		var walking = walker();
		walking.follow(straight(12));
		assertSneaksThroughFiveToSeven(walking, false);
	}

	@Test
	void aSneakPointEndsTheSprintJumpStretch() {
		// Far enough from the end, but 5 blocks from a sneak point: no jump.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(5)));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a sneak point");
		// Without it, the same stretch is jumped.
		fastest(straight(16)).tick();
		assertEquals(walking(0f, true, true), movement(body.applied()));
	}

	@Test
	void noLineTowardOrPastASneakPoint() {
		room();
		var walker = walker();
		walker.follow(new Hinted(roomPath(), Set.of(8)));
		assertEquals(yawTo(7, 5), headingAfterTick(walker), 1e-3, "not the line to the point before the sneak point");
		// Sneaking from point 8 on: no line while the box is in its column.
		body.at(8.5, 0, 5.5);
		walker.follow(new Hinted(roomPath(), Set.of(8)));
		walker.tick();
		var applied = movement(body.applied());
		assertEquals(sneaking(yawTo(9, 5)), applied, "took a line out of the sneak point");
	}

	// Story 7.10: the walker releases its keys while a body slides down a ladder
	// its walk starts on, until it first lands, then drives: on the ground, and in
	// the air through a ladder of a walk that has already landed.

	@Test
	void aBodySlidingDownALadderReleasesItsKeys() {
		// The path starts at a ladder's foot at level 1; the body begins off the
		// ground two blocks up that ladder's column, with no key pressed.
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down the ladder");
		// Once landed on the ground at the foot, it walks the path.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "did not walk once landed");
	}

	@Test
	void aBodySlidingDownToTheOnlyPointOfAPathReleasesItsKeys() {
		// A one-point path leaves the cursor at 0: the slide rule fires for the
		// cursor itself, two blocks above the point in its column.
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		walker.follow(path(0, 1, 0));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove past its only point instead of sliding to it");
	}

	@Test
	void aBodySlidingDownALadderAboveTheCursorReleasesItsKeys() {
		// The cursor is the point the ladder hangs over: never landed yet, the
		// body slides down onto it, not only toward the point before the cursor.
		climbable.add("0 3 1");
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down onto the cursor's point");
	}

	@Test
	void aBodySlidingDownALadderBelowTheAdvancedCursorReleasesItsKeys() {
		// The cursor advanced past the ladder's point: the body still hangs above
		// the point before it, in its column, so it slides.
		climbable.add("0 3 1");
		var walker = walker();
		body.at(0.5, 3.0, 1.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down to the point before the cursor");
	}

	@Test
	void aBodyOnALadderAtTheCursorLevelStillDrives() {
		// Feet in the ladder at the same level as the point before the cursor: not
		// above its path, so it drives as before.
		climbable.add("0 1 1");
		var walker = walker();
		body.at(0.5, 1.4, 1.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys on a ladder at its path's level");
	}

	@Test
	void aBodyOnALadderOffThePathColumnStillDrives() {
		// Two blocks above a ladder hanging beside the path, out of the columns of
		// the cursor and the point before it: it drives.
		climbable.add("0 3 -3");
		var walker = walker();
		body.at(0.5, 3.0, -2.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys on a ladder beside the path");
	}

	@Test
	void aBodyThatLandedStillDrivesUpThroughALadder() {
		// The walk landed first: a jump rising off the ground into a ladder block
		// above its cursor's point keeps driving, it does not release the keys.
		climbable.add("0 3 1");
		var walker = walker();
		body.at(0.5, 1.0, 0.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking to the ladder to jump");
		// Airborne two blocks up that point's column: forward and jump stay as the
		// walker drives them, never neutral.
		body.onGround = false;
		body.at(0.5, 3.0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "released keys mid-jump through a ladder");
	}

	@Test
	void aBodyInAirNotOnALadderStillDrives() {
		// Off the ground, feet block not climbable: the walker keeps steering, not
		// releasing its keys, so the body is not left hanging.
		var walker = walker();
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "held keys in the air off a ladder");
	}

	@Test
	void aReusedWalkerSlidesDownTheLadderItsNewWalkStartsOn() {
		// A reused walker that landed on its first walk starts a new one while
		// airborne up a ladder: starting the walk re-arms the descent rule, so it
		// slides again. Without the reset, its landed flag would stay true and it
		// would drive (as RoamingBrain's leave-walk after a landed roam would).
		climbable.add("0 2 0");
		climbable.add("0 3 0");
		var walker = walker();
		// First walk: a grounded tick lands it, then the walker is stopped.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking before it landed");
		walker.stop();
		body.applied();
		// New walk on the same path, the body again two blocks up the ladder column.
		walker.follow(path(0, 1, 0, 0, 1, 1, 0, 1, 2));
		body.onGround = false;
		body.at(0.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "the reused walker drove instead of sliding");
	}

	// Story 7.14: climbing. A body whose feet are in a climbable block presses into
	// one face of the column it climbs, in the air and on the ground at its foot
	// alike, aims the exit above and beside it, or releases its keys down the
	// path's own descent, forward held and the other keys up; a climb point is
	// reached at its level without ground, ends the lines and sprint-jump stretches
	// before it, and a hinted one needs no block read to count; the column straight
	// ahead is entered on foot, never at a run, and the wall a climb runs along is
	// still pressed on the way to the cell beside it.

	@Test
	void aClimbingBodyHoldsForwardIntoTheFirstPressFace() {
		// A ladder column against its wall's east face: pressing east (yaw -90) keeps
		// the body climbing, forward held, jump, sneak and sprint released.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.EAST | BlockModel.SOUTH);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "not pressing east, the first of the faces");
	}

	@Test
	void aBodyPressesNorthBeforeTheOtherFaces() {
		// The same climb, faces north and west: north wins the order.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.NORTH | BlockModel.WEST);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not pressing north, the first of the faces");
	}

	@Test
	void aClimbableBlockWithNoFaceToPressClimbsNothing() {
		// A vine hanging with no attached face (or a block the read names none for):
		// nothing to press into, so the ordinary drive steers, aiming up the column.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "pressed on a block with no face to press into");
	}

	@Test
	void aBodyEdgingAlongTheWallKeepsPressingIntoIt() {
		// The next cell of the climb is beside the body on its own level. Aiming it
		// straight would take the body off the wall, and a vine has no box of its own
		// to hold it: it sinks out of the column. The face and the point, half half.
		climbable.add("2 1 0");
		climbable.add("2 1 1");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 1, 1, 2, 1, 2), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(45f, false), movement(body.applied()),
				"turned its back on the wall to reach the cell beside it");
		// The same path with no climb on that point: the ordinary aim, straight at it,
		// off the wall. Only the climb the path names beside the body is kept against.
		var plain = walker();
		plain.follow(path(2, 1, 0, 2, 1, 1, 2, 1, 2));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, plain.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "pressed a wall for no climb point");
	}

	@Test
	void aClimbCellAwayFromThePressedWallIsAimedStraight() {
		// The cell beside the body is on the far side of the wall it presses: half and
		// half of the two leaves no press at all, so the point is aimed plain.
		climbable.add("2 1 0");
		climbable.add("3 1 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 0, 4, 1, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "pressed west away from the point east");
	}

	@Test
	void aBodyAtATopExitHoldsForwardTowardTheFloor() {
		// The cursor is the floor beside and above the column's top: pressing into its
		// block climbs the body until it steps onto it, with no jump off the column
		// and no sprint past the exit.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 3, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not up the column first");
		// Rung 2's block has no press face: the exit aims itself.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "not toward the exit east of the column's top");
	}

	@Test
	void thePathsOwnDescentSlidesAfterTheWalkHasLanded() {
		// A path down a ladder column, the walk already landed: the 7.10 descent rule
		// is done, but the cursor is the path's own climb point below in the column,
		// so the keys stay released all the way down.
		climbable.add("2 2 0");
		climbable.add("2 1 0");
		var walker = walker();
		walker.follow(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0));
		body.onGround = true;
		body.at(2.5, 3.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.applied();
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding down the path's descent");
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove instead of sliding on to the last rung");
	}

	@Test
	void aBodyOnTheGroundAtTheColumnFootPressesUp() {
		// A vine foot the body stands in on a floor of its own (the Camion's): the
		// cursor is the climb point above it, and only pressing a face takes it off
		// the floor it stands on, so the press rules from the ground too, forward held
		// and jump, sprint and sneak released.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 3, 0), Set.of(), Set.of(0, 1, 2)));
		body.onGround = true;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "not pressing west from the column's foot");
		// A point two levels above, which no hint and no inference calls a climb, and
		// the same walk with nothing climbable under the body: identical writes. The
		// foot press is only ever a climb point's.
		var plain = walker();
		plain.follow(path(2, 1, 0, 2, 3, 0));
		body.onGround = true;
		body.at(2.2, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, plain.tick());
		var pressed = List.copyOf(body.applied());
		climbable.remove("2 1 0");
		var ordinary = walker();
		ordinary.follow(path(2, 1, 0, 2, 3, 0));
		body.onGround = true;
		body.at(2.2, 1.5, 0.5);
		ordinary.tick();
		assertEquals(pressed, List.copyOf(body.applied()), "a body at no climb point pressed a face");
	}

	@Test
	void aBodyWalksIntoTheColumnInFrontOfIt() {
		// The cursor is a climb point on the body's own level, the pace the fastest:
		// it walks in, with neither a run's speed nor a jump, and finds the climb. A
		// body that arrives sprinting (or leaping) passes the column by: a vine has no
		// box to stop it, and the ladder's foot is no wall to hit.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(1)));
		walker.tick();
		assertEquals(walking(0f, false, false), movement(body.applied()), "ran at the column's foot");
		// The very same floor with no climb on it is run and leapt along, as any
		// other flat line is.
		fastest(straight(16)).tick();
		assertEquals(walking(0f, true, true), movement(body.applied()), "crept into plain floor");
	}

	@Test
	void aHintedClimbNeedsNoBlockAndNoGround() {
		// A move two levels down a column: the hintless inference sees no climb (the
		// levels are not one apart) and no block is climbable, yet the CLIMB hint
		// makes the point reached in the air, without landing.
		var walker = walker();
		walker.follow(new Hinted(path(0, 2, 0, 0, 0, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(0.5, 0.4, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
		// The same path with no hint: a drop, reached only once landed.
		var plain = walker();
		plain.follow(path(0, 2, 0, 0, 0, 0));
		assertEquals(WalkStatus.WALKING, plain.tick(), "the drop point was reached in the air with no hint");
	}

	@Test
	void aClimbPointEndsTheSprintJumpStretch() {
		// Far enough from the end, but 5 blocks from a climb point: no jump.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(5)));
		walker.tick();
		assertEquals(walking(0f, false, true), movement(body.applied()), "jumped toward a climb point");
		// Without it, the same stretch is jumped.
		fastest(straight(16)).tick();
		assertEquals(walking(0f, true, true), movement(body.applied()));
	}

	@Test
	void noLineRunsPastAClimbPoint() {
		room();
		var walker = walker();
		walker.follow(new Hinted(roomPath(), Set.of(), Set.of(8)));
		assertEquals(yawTo(7, 5), headingAfterTick(walker), 1e-3, "the line ran to or past the climb point");
	}

	// Story 7.18: thin posts. The walker aims the points around a post into the gap
	// beside it, reaches them only from that gap, and keeps its movement level
	// there.

	/** A fence post's footprint: its 4/16-wide column, centred in the block. */
	private static final BlockModel.Footprint FENCE = new BlockModel.Footprint(0.375, 0.625, 0.375, 0.625);

	/** A Camion wall's footprint: its column and low arm, over z 0 to 0.75. */
	private static final BlockModel.Footprint WALL = new BlockModel.Footprint(0, 1, 0, 0.75);

	/**
	 * The middle of the gap beside a {@link #FENCE} post, in the block to its +Z
	 * side: {@code BlockModel.postGap} gives {0.925, 1.25} for it, walked past
	 * along +X, passing the post to the high end of Z.
	 */
	private static final double FENCE_GAP = 1.0875;

	/**
	 * The middle of the gap beside a {@link #FENCE} post, in the block to its -Z
	 * side: {@code BlockModel.postGap} gives {-0.25, 0.075} for it.
	 */
	private static final double FENCE_GAP_MINUS = -0.0875;

	/**
	 * The middle of the gap beside a {@link #WALL} post, in the block to its +Z
	 * side: {@code BlockModel.postGap} gives {1.05, 1.25} for it.
	 */
	private static final double WALL_GAP = 1.15;

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (9,
	 * 0), with the posts already in {@link #posts} standing in its columns.
	 *
	 * @return the A* path straight along the run
	 */
	private Path postsRun() {
		floor(-1, -1, 10, 2);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3] = i;
		}
		return path(xyz);
	}

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (9,
	 * 0), with a {@link #FENCE} post in point {@code p}'s column and air on its +Z
	 * side.
	 *
	 * @param p
	 *            the index of the point standing in the post's column
	 * @return the A* path straight along the run
	 */
	private Path postRun(int p) {
		posts.put(p + " 0 0", FENCE);
		return postsRun();
	}

	/**
	 * Floors the fake world along a 1-wide run at feet level 0, from (0, 0) to (0,
	 * 9), with a {@link #FENCE} post in point {@code p}'s column and air on its +X
	 * side.
	 *
	 * @param p
	 *            the index of the point standing in the post's column
	 * @return the A* path straight along the run
	 */
	private Path postRunZ(int p) {
		floor(-1, -1, 2, 10);
		posts.put("0 0 " + p, FENCE);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3 + 2] = i;
		}
		return path(xyz);
	}

	/** The walker's yaw from the body toward an aim off the block centres. */
	private float yawToAim(double x, double z) {
		return (float) Math.toDegrees(Math.atan2(-(x - body.x), z - body.z)) + 0f;
	}

	@Test
	void thePointsAroundAPostAreAimedIntoItsGap() {
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawTo(1, 0), false), movement(body.applied()), "the first point was not a centre");
		// Point 2 is a centre: the aimed run starts with the point before the post.
		body.at(1.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(yawTo(2, 0), false), movement(body.applied()), "aimed before the post run");
		// The point before the post, the post's own, and the one after it: the gap.
		body.at(2.5, 0, 0.5);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()),
				"the point before the post was not aimed into its gap");
		body.at(3.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), false), movement(body.applied()),
				"the post's own point was not aimed into its gap");
		body.at(4.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(5.5, FENCE_GAP), false), movement(body.applied()),
				"the point after the post was not aimed into its gap");
		// Past the run: centres again, and the line to the last point is taken.
		body.at(5.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawTo(9, 0), false), movement(body.applied()), "the run past the post never ended");
	}

	@Test
	void anAimedPointIsReachedOnlyFromInsideItsGap() {
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()), "not aimed from the start");
		// In the aimed point's block, but on the post's side of the gap: the cursor
		// stays on it, still driving into the gap.
		body.at(3.2, 0, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), false), movement(body.applied()),
				"an aimed point on the post's side was passed");
		// Inside the gap: reached, and the cursor moves to the post's own point.
		body.at(3.5, 0, FENCE_GAP);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), false), movement(body.applied()),
				"an aimed point inside its gap was not reached");
	}

	@Test
	void theKeptMovementLevelSprintsAndJumpsThroughAPostGap() {
		// Past a post the movement is the pace's own: the aimed run changes where the
		// body aims, never how it moves, so the fastest pace still sprints and
		// sprint-jumps into the gap.
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.at(2.5, 0, 0.5);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP), true, true), movement(body.applied()),
				"not sprint-jumping into the gap past a post");
		body.at(3.5, 0, FENCE_GAP);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(yawToAim(4.5, FENCE_GAP), true, true), movement(body.applied()),
				"not sprint-jumping in the gap past a post");
	}

	@Test
	void aPostIsAimedOnItsMinusOneSideWhenTheOtherIsBlocked() {
		// The +Z column of the post is blocked: the only side the body passes is -1.
		var walker = walker();
		body.at(2.5, 0, 0.5);
		blocked.add("4 0 1");
		blocked.add("4 1 1");
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the point before the post was not aimed on the open side");
		body.at(3.5, 0, FENCE_GAP_MINUS);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the post's own point was not aimed on the open side");
	}

	@Test
	void aPostIsAimedOnTheSideItsNeighbourPointLeavesOpen() {
		// A wall stands beside the point before the post, on +1: A* passes on -1, so
		// the walker aims the whole run, that point included, on -1.
		var walker = walker();
		body.at(2.5, 0, 0.5);
		posts.put("3 0 1", WALL);
		walker.follow(postRun(4));
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"the run was aimed into the wall beside the point before the post");
	}

	@Test
	void aRuleRefusingThePlusOneSideAimsThePostOnTheOther() {
		// The walk's rule, not only the blocks, picks the side.
		var path = postRun(4);
		body.at(2.5, 0, 0.5);
		PathRule refusesPlusOne = (view, x, y, z) -> z != 1;
		var walker = walkWith(refusesPlusOne, path);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"a column the rule refuses was aimed through");
	}

	@Test
	void aRuleBlockingThePlusOneSideAimsThePostOnTheOther() {
		// The same run, blocked by the rule's passage rather than its allows: only the
		// override differs from the test above, and it picks the side the same way.
		var path = postRun(4);
		body.at(2.5, 0, 0.5);
		PathRule blocksPlusOne = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return z == 1 ? Passage.BLOCKED : Passage.DEFAULT;
			}
		};
		var walker = walkWith(blocksPlusOne, path);
		walker.tick();
		assertEquals(walking(yawToAim(3.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"a column the rule blocks was aimed through");
	}

	@Test
	void aPathTurningAtAPostLeavesItUnaimed() {
		// The same fence as the straight run's, but the path turns in its column: A*
		// never turns at a post, so no move has an axis to aim, and the body walks the
		// block centres. A wall along the corner keeps it from lining past them.
		floor(-1, -1, 10, 5);
		posts.put("4 0 0", FENCE);
		solid.add("3 0 1");
		solid.add("3 0 2");
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(path(2, 0, 0, 3, 0, 0, 4, 0, 0, 4, 0, 1, 4, 0, 2, 4, 0, 3));
		walker.tick();
		assertEquals(walking(yawTo(3, 0), false), movement(body.applied()), "a post the path turns at was aimed aside");
	}

	@Test
	void aRunAlongZAimsThePointsAroundAPostAside() {
		// The move runs along z: the band is the x gap, and the aim keeps the centre on
		// z.
		var walker = walker();
		body.at(0.5, 0, 2.5);
		walker.follow(postRunZ(4));
		walker.tick();
		assertEquals(walking(yawToAim(FENCE_GAP, 3.5), false), movement(body.applied()),
				"the point before the post was not aimed across the z run");
		body.at(0.95, 0, 3.5);
		walker.tick();
		assertEquals(walking(yawToAim(FENCE_GAP, 4.5), false), movement(body.applied()),
				"the post's own point was not aimed across the z run");
	}

	@Test
	void twoPostsOneApartShareTheMiddlePointsBand() {
		// A wall at 4 and a fence at 6 both aim point 5: its band is their overlap, the
		// wall's narrower one, and the centres come back after the run.
		posts.put("4 0 0", WALL);
		posts.put("6 0 0", FENCE);
		var walker = walker();
		body.at(4.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(5.5, WALL_GAP), false), movement(body.applied()),
				"the point between two posts did not keep their overlap");
		body.at(5.5, 0, WALL_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(6.5, FENCE_GAP), false), movement(body.applied()),
				"the fence was not aimed in its own gap");
		body.at(6.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(7.5, FENCE_GAP), false), movement(body.applied()),
				"the point after the fence was not aimed");
		body.at(7.5, 0, FENCE_GAP);
		walker.tick();
		assertEquals(walking(yawTo(9, 0), false), movement(body.applied()),
				"the centres did not come back after the run");
	}

	@Test
	void aBandOnAnotherAxisIsReplacedByTheLaterPost() {
		// A fence at (4, 0, 2) aims the run along x into the z gap, then the path turns
		// south at (5, 0, 2) past a fence at (5, 0, 1): the point both posts aim takes
		// the later one's band and axis.
		floor(-1, -1, 10, 5);
		posts.put("4 0 2", FENCE);
		posts.put("5 0 1", FENCE);
		var walker = walker();
		body.at(4.5, 0, 2.5);
		walker.follow(path(0, 0, 2, 1, 0, 2, 2, 0, 2, 3, 0, 2, 4, 0, 2, 5, 0, 2, 5, 0, 1, 5, 0, 0));
		walker.tick();
		assertEquals(walking(yawToAim(5 + FENCE_GAP, 2.5), false), movement(body.applied()),
				"a point aimed on another axis kept the first post's band");
	}

	@Test
	void aBandTooNarrowToPassIsReplacedByTheLaterPost() {
		// A wall beside (6, 0, 1) sends the second post's run to its -1 side, across
		// the first post's +1 band: no room to stand in both, so point 5 takes the
		// later post's band.
		posts.put("4 0 0", FENCE);
		posts.put("6 0 0", FENCE);
		blocked.add("6 0 1");
		var walker = walker();
		body.at(4.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(5.5, FENCE_GAP_MINUS), false), movement(body.applied()),
				"bands with no room to pass were intersected anyway");
	}

	@Test
	void noLineEndsAtOrCrossesAnAimedPoint() {
		room();
		posts.put("9 0 5", FENCE);
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(roomPath());
		assertEquals(yawTo(7, 5), headingAfterTick(walker), 1e-3, "the line ran to or past the aimed points");
		// On the point before the post: no line, the body walks into the gap.
		body.at(7.5, 0, 5.5);
		walker.tick();
		assertEquals(walking(yawToAim(8.5, 5 + FENCE_GAP), false), movement(body.applied()),
				"a line was taken from an aimed point");
	}

	// Story 7.16 side job: glass panes and end rods are posts too. A north-south
	// pane is 2/16 wide across x, so a run along z past it is aimed across x.

	/** A north-south pane's footprint: 2/16 wide across x, full depth in z. */
	private static final BlockModel.Footprint PANE_NS = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 0, 1);

	/** An east-west pane's footprint: full width in x, 2/16 wide across z. */
	private static final BlockModel.Footprint PANE_EW = new BlockModel.Footprint(0, 1, 7 / 16.0, 9 / 16.0);

	/** An east-facing end rod's footprint: full width in x, 4/16 across z. */
	private static final BlockModel.Footprint ROD_EAST = new BlockModel.Footprint(0, 1, 6 / 16.0, 10 / 16.0);

	/**
	 * The middle of the gap beside a {@link #PANE_NS} post, on its +X side:
	 * {@code BlockModel.postGap} gives {0.8625, 1.25} for it.
	 */
	private static final double PANE_GAP = 1.05625;

	/**
	 * The middle of the gap beside a {@link #PANE_NS} post, on its -X side:
	 * {@code BlockModel.postGap} gives {-0.25, 0.1375} for it.
	 */
	private static final double PANE_GAP_MINUS = -0.05625;

	/**
	 * The middle of the gap beside an east-facing {@link #ROD_EAST} post, in the
	 * block to its +Z side: {@code BlockModel.postGap} gives {0.925, 1.25} for it,
	 * the same band as {@link #FENCE_GAP}'s.
	 */
	private static final double ROD_GAP = 1.0875;

	/**
	 * Floors the fake world along a 1-wide run at x 0 from z 0 to z 9, with the
	 * posts already in {@link #posts} standing in its column.
	 *
	 * @return the A* path straight along the run
	 */
	private Path zRun() {
		floor(-1, -1, 2, 10);
		var xyz = new int[10 * 3];
		for (int i = 0; i < 10; i++) {
			xyz[i * 3 + 2] = i;
		}
		return path(xyz);
	}

	/**
	 * Asserts the {@link #movement} of a walking tick aimed at {@code yaw}, the
	 * heading compared within {@code 1e-3}: a body sitting on the aim line, heading
	 * straight along z, sees the yaw written as a float rounding artefact near 0
	 * where the aim is right; the rest of the movement is compared against
	 * {@link #walking} strictly.
	 */
	private void assertAimedWalking(float yaw, boolean jump, String message) {
		var applied = movement(body.applied());
		assertEquals(yaw, yaw(applied), 1e-3, message);
		var expected = walking(yaw, jump);
		assertEquals(expected.subList(1, expected.size()), applied.subList(1, applied.size()), message);
	}

	@Test
	void aPaneStripAlongZIsAimedIntoItsGap() {
		// Posts at points 3 to 6 of a run along z: every point beside the strip, the
		// strip's own included, aims into the gap on +X.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		var walker = walker();
		body.at(0.5, 0, 0.5);
		walker.follow(zRun());
		walker.tick();
		assertEquals(walking(yawTo(0, 1), false), movement(body.applied()), "the first point was not a centre");
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 2.5), false), movement(body.applied()),
				"the point before the strip was not aimed into its gap");
		body.at(PANE_GAP, 0, 2.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 3.5), false), movement(body.applied()),
				"the strip's first point was not aimed into its gap");
		body.at(PANE_GAP, 0, 3.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 4.5), false), movement(body.applied()),
				"a strip point was not aimed into its gap");
		body.at(PANE_GAP, 0, 4.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 5.5), false), movement(body.applied()),
				"a strip point was not aimed into its gap");
		body.at(PANE_GAP, 0, 5.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 6.5), false), movement(body.applied()),
				"the strip's last point was not aimed into its gap");
		body.at(PANE_GAP, 0, 6.5);
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP, 7.5), false), movement(body.applied()),
				"the point after the strip was not aimed into its gap");
	}

	@Test
	void aPaneStripAlongZIsAimedOnItsMinusXSideWhenThePlusXIsBlocked() {
		// The +X column beside the strip is blocked: the strip is passed on -X.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		for (int z = 2; z <= 7; z++) {
			blocked.add("1 0 " + z);
			blocked.add("1 1 " + z);
		}
		var walker = walker();
		body.at(0.5, 0, 1.5);
		walker.follow(zRun());
		walker.tick();
		assertEquals(walking(yawToAim(PANE_GAP_MINUS, 2.5), false), movement(body.applied()),
				"the point before the strip was not aimed on the open side");
		body.at(PANE_GAP_MINUS, 0, 2.5);
		walker.tick();
		// The body is on the aim line: the yaw is a float artefact near 0, so the
		// heading holds within a tolerance, the rest of the movement is exact.
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 3.5), false,
				"the strip's first point was not aimed on the open side");
	}

	@Test
	void aStripIsAimedOnTheSideTheBodyAlreadyStandsOn() {
		// Story 7.16's B7, the Secretariat's window seen from its landing: the hop
		// onto the window aimed the body onto the panes' -X band, and the path walked
		// from there runs along the strip. A fresh copy of that path finds both sides
		// free, and would turn the body to the +X band across the panes, which it
		// cannot cross: driven there, it wedges flush on their west face. The strip is
		// aimed on the side the body stands on.
		for (int z = 3; z <= 6; z++) {
			posts.put("0 0 " + z, PANE_NS);
		}
		var walker = walker();
		body.at(PANE_GAP_MINUS, 0, 2.5);
		walker.follow(zRun());
		walker.tick();
		// The body sits on the aim line: the yaw reads as a float artefact near 0.
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 3.5), false,
				"the strip's first point was not aimed on the side the body stands on");
		body.at(PANE_GAP_MINUS, 0, 3.5);
		walker.tick();
		assertAimedWalking(yawToAim(PANE_GAP_MINUS, 4.5), false, "a strip point was aimed across the panes");
	}

	@Test
	void anEastRodAlongItsAxisIsAimedIntoItsGap() {
		// A run along x past an east-facing rod: its band is across z, as a fence's is.
		posts.put("4 0 0", ROD_EAST);
		var walker = walker();
		body.at(2.5, 0, 0.5);
		walker.follow(postsRun());
		walker.tick();
		assertEquals(walking(yawToAim(3.5, ROD_GAP), false), movement(body.applied()),
				"the point before the rod was not aimed into its gap");
		body.at(3.5, 0, ROD_GAP);
		walker.tick();
		assertEquals(walking(yawToAim(4.5, ROD_GAP), false), movement(body.applied()),
				"the rod's own point was not aimed into its gap");
	}

	// Story 7.14 Package D: the entries into a column that no move of Packages A to
	// C reaches. The lowest rung of a ladder nailed above the floor is jumped into
	// from the ground, held into its wall; the foot of a column hung over a shaft
	// is leapt at across the corner, aimed plain (the body holds no wall yet); and
	// the floor above a column's top, standing higher than the climb leaves the
	// body, is aimed at and jumped with the wall kept pressed. A column the body
	// walks into stays a walk.

	@Test
	void aRungOverTheFloorIsEnteredByAJumpFromBelow() {
		// The Camion's ladder: nailed to a wall, its lowest rung a block over the
		// floor. The body under it has the rung in its head block and no cell of the
		// column to step into, so it jumps, held into the wall the rungs are nailed to.
		// The path calls that rung a climb, and that flag is what the leap asks for.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.WEST);
		climbFaces.put("2 2 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0), Set.of(), Set.of(1, 2)));
		body.onGround = true;
		body.at(2.5, 0.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, true), movement(body.applied()),
				"walked under a rung only a jump reaches, or turned its back on the wall");
		// The jump takes the body into the rung: from there the climb is the ordinary
		// press, and a jump held inside a column is a body thrown off it.
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "jumped inside the column");
	}

	@Test
	void noLeapIntoAColumnTheBodyWalksInto() {
		// A column's foot standing on a floor is entered at the body's own level, on
		// foot and straight (Story 7.14 Package A): the leap belongs to a column with
		// nothing to stand on, and to a rung over the body's head, not beside it.
		climbable.add("3 1 0");
		climbFaces.put("3 1 0", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 0, 3, 2, 0), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "leapt into a column it walks into");
	}

	@Test
	void aColumnOverAShaftIsEnteredByADiagonalLeap() {
		// The Hangar's second ladder: its foot hangs over a shaft, so no cell beside
		// the column is standable and the wall top stands one corner away. The body
		// aims that corner plain: it is in no column yet, with no wall of its own to
		// press. The path names that corner a climb, and that is all a leap needs.
		climbable.add("3 1 1");
		climbFaces.put("3 1 1", BlockModel.WEST);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 3, 1, 1, 3, 2, 1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-45f, true), movement(body.applied()),
				"walked off the edge to a foot no floor lets a body walk in on");
		// The rungs take the body: the press of its own block drives the climb from
		// there, and the keys come back off the jump.
		body.at(3.5, 1.5, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(90f, false), movement(body.applied()), "jumped inside the column");
	}

	@Test
	void noLeapIntoAColumnThePathDoesNotClimb() {
		// The flag is what makes a leap: a cell a body can stand in is climbable, and a
		// vine the route only walks past is one of them, so without the hint the body
		// would leap off the edge it stands on into leaves it never meant to take.
		climbable.add("3 1 1");
		climbFaces.put("3 1 1", BlockModel.WEST);
		var walker = walker();
		walker.follow(path(2, 1, 0, 3, 1, 1, 3, 1, 2));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "leapt into a column the path never calls a climb");
	}

	@Test
	void aBodyOnTheBottomRungSlidesToTheFloorBelowIt() {
		// The Camion's ladder coming down: the last move of the column is the floor
		// under its lowest rung, a cell of no climb of its own. A body cannot be driven
		// off a rung, pressing a face climbs it back up, so the descent releases every
		// key and the floor takes the body.
		climbable.add("0 2 0");
		var walker = walker();
		walker.follow(new Hinted(path(0, 2, 0, 0, 1, 0, 0, 1, 1), Set.of(), Set.of(1)));
		body.onGround = false;
		body.at(0.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(NEUTRAL, movement(body.applied()), "drove off the bottom rung instead of sliding to its floor");
		// Landed on that floor, the walk goes on.
		body.onGround = true;
		body.at(0.5, 1.0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "not walking once landed off the column");
	}

	@Test
	void aTopExitWalksAndNeverLeapsAtTheFastestPace() {
		// The floor beside a column's top is a climb, not a step up, and a climb takes
		// no sprint and no jump: at the fastest pace the body still walks the exit, or
		// its own speed carries it past the floor and off the column.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 3, 3, 0), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "not up the column first");
		// Rung 2's block has no press face, and a climb takes neither sprint
		// nor jump: the exit aims itself.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()),
				"sprinted or leapt off the top of a column instead of taking its exit");
	}

	@Test
	void aFloorAboveTheColumnIsLeaptForFromTheRungs() {
		// The Camion's roof: a slab over the wall's top course, its face half a block
		// above the rung the climb ends at. Nothing stands beside the column at the
		// body's own level, so the exit is two up, and the body is on no ground to step
		// from: the only rise left in it is a held jump.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbFaces.put("2 1 0", BlockModel.NORTH);
		climbFaces.put("2 2 0", BlockModel.NORTH);
		var walker = walker();
		walker.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 4, -1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, false), movement(body.applied()), "left the column before its top");
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(180f, true), movement(body.applied()),
				"climbed to the top of a column whose exit stands above the climb");
		// The exit is on the wall's side: held into it while the body leaps, the way an
		// along-the-wall climb is.
		var side = walker();
		side.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 3, 4, 0), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, side.tick());
		assertEquals(walking(-135f, true), movement(body.applied()), "let go of the wall to leap off it");
		// A vine hanging with no face to press climbs nothing, least of all with a jump
		// that would throw the body off it: the exit is aimed plain and never leapt.
		climbFaces.clear();
		var vine = walker();
		vine.follow(new Hinted(path(2, 1, 0, 2, 2, 0, 2, 4, -1), Set.of(), Set.of(1, 2)));
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, vine.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "leapt out of a column with nothing to press");
	}

	// Story 7.15: scaffolding. A body in or on a scaffold column climbs it with the
	// one key
	// vanilla answers with: jump up, sneak down, never forward, never sprint.
	// Scaffolding is
	// not climbable: it holds nothing to press and slides nothing, and a
	// same-column step one
	// level up or down whose scaffold is under either end is a climb point even
	// with no hint.

	@Test
	void aBodyClimbsUpScaffoldingWithJumpOnly() {
		// A column of scaffolding on the floor: the cursor is the climb point straight
		// above, in the body's own column, and its feet block is a scaffold. At the
		// fastest pace the climb still writes nothing but jump: forward would walk the
		// body out of the cell, sprint throws it past the next level, sneak stops it.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		walker.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0, 3, 2, 0), Set.of(), Set.of(1, 2)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(List.of("heading 0.0", "forward false", "backward false", "left false", "right false", "jump true",
				"sneak false", "sprint false"), movement(body.applied()), "not jump alone up the scaffolding");
		// The jump takes the body into cell 1: the next point is still above, jump
		// held.
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("jump true"), "released jump below its climb point");
		// Into the top cell the cursor is no longer in the column above: the jump comes
		// off, and the body walks the exit on foot.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var exit = movement(body.applied());
		assertTrue(exit.contains("forward true"), "would not walk off the column's top: " + exit);
		assertFalse(exit.contains("jump true"), "jumped past the top of the column: " + exit);
		assertFalse(exit.contains("sneak true"), "snuck on the way out: " + exit);
	}

	@Test
	void aBodySinksDownScaffoldingWithSneakOnly() {
		// The same column coming down: the cursor is the climb point straight below and
		// a scaffold is under the body's feet, so sneak alone sinks it into the cell.
		// It
		// is no slide, the 7.10 release would hang the body in a block that stands it:
		// even off the ground the keys are written, sneak held and forward up.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = false;
		body.at(2.5, 3.5, 0.5);
		walker.follow(new Hinted(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0, 3, 0, 0), Set.of(), Set.of(1, 2, 3)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(
				List.of("heading 0.0", "forward false", "backward false", "left false", "right false", "jump false",
						"sneak true", "sprint false"),
				movement(body.applied()), "not sneak alone down the scaffolding");
		// Sunk into cell 2, the cursor is cell 1 below: sneak stays held all the way.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("sneak true"), "released sneak above its climb point");
		// The last climb reached at the column's foot, the cursor steps out beside it:
		// the sneak comes off and the body walks.
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var exit = movement(body.applied());
		assertTrue(exit.contains("forward true"), "sank past the column's foot: " + exit);
		assertFalse(exit.contains("sneak true"), "still sneaking off the last scaffold: " + exit);
		assertFalse(exit.contains("jump true"), "leapt off the column's foot: " + exit);
	}

	@Test
	void scaffoldingStepsAreClimbsWithoutHints() {
		// A path with no hint at all up a scaffold column: its one-level column steps
		// are climb points from the blocks alone, and the body jumps them.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		var walker = walker();
		body.onGround = true;
		body.at(2.5, 0.5, 0.5);
		walker.follow(path(2, 0, 0, 2, 1, 0, 2, 2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var up = movement(body.applied());
		assertTrue(up.contains("jump true"), "did not infer the scaffolding climb: " + up);
		assertFalse(up.contains("forward true"), "steered up an inferred climb: " + up);
	}

	@Test
	void aStepOntoScaffoldingFromAboveIsInferredByItsFloor() {
		// A point one down from the body, not scaffold itself but standing on a
		// scaffold: the move down to it is an inferred climb too, reached in the air
		// with no landing. A scaffold under the lower end is what it stands on.
		scaffolding.add("2 0 0");
		body.onGround = false;
		body.at(2.5, 1.2, 0.5);
		var walker = walker();
		walker.follow(path(2, 2, 0, 2, 1, 0));
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the step down onto the scaffold wanted a landing");
		// The same path with no scaffold under the point: a plain drop, landed in.
		scaffolding.clear();
		var plain = walker();
		plain.follow(path(2, 2, 0, 2, 1, 0));
		assertEquals(WalkStatus.WALKING, plain.tick(), "reached a bare drop in the air");
	}

	@Test
	void aBodyStoodInScaffoldingIsDrivenNotSlid() {
		// Scaffolding is not climbable: the body inside the column, cursor beside it on
		// its own level, walks it as an ordinary floor. Off the ground it drives on,
		// the
		// slide rule does not release its keys on a scaffold.
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		body.onGround = false;
		body.at(2.5, 2.5, 0.5);
		walker.follow(path(2, 2, 0, 3, 2, 0, 4, 2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "released or jumped on a scaffold");
	}

	@Test
	void aBodyEnteredEdgeFirstInScaffoldingWalksToItsCentre() {
		// Review pass 1, #3: a body walked onto a column's top from a ledge reaches its
		// climb point with its box still over the neighbour it came from, and the
		// scaffold's own cube squeezes it back out of the column. Off the cell's centre
		// it climbs and walks the way it is aimed, into that centre; once its box is
		// inside the block the climb is one key again. Going down it walks the edge
		// unsneaked, since a sneaking body gets no step and the ledge catches it there.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		body.onGround = false;
		body.at(2.2, 3.5, 0.5);
		walker.follow(new Hinted(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0), Set.of(), Set.of(1, 2, 3)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var edge = movement(body.applied());
		assertFalse(edge.contains("sneak true"), "sank against the ledge it came off: " + edge);
		assertTrue(edge.contains("forward true"), "released forward with its box over the neighbour: " + edge);
		assertTrue(edge.contains("heading -90.0"), "did not walk into the cell's centre: " + edge);
		assertFalse(edge.contains("jump true"), "leapt down the scaffolding: " + edge);
		assertFalse(edge.contains("sprint true"), "sprinted inside the column: " + edge);
		// A hair inside the block, the walk comes off and the sneak alone sinks it.
		body.at(2.4, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		var centre = movement(body.applied());
		assertTrue(centre.contains("sneak true"), "released sneak inside the cell: " + centre);
		assertFalse(centre.contains("forward true"), "walked on with its box inside the block: " + centre);
		// Going up, the same: a body whose box crosses the wall it entered through
		// jumps
		// and walks to the centre, never out of the column.
		scaffolding.add("2 3 0");
		body.onGround = true;
		body.at(2.2, 0.5, 0.5);
		var up = walker();
		up.setPace(Pace.FASTEST);
		up.follow(new Hinted(path(2, 0, 0, 2, 1, 0, 2, 2, 0), Set.of(), Set.of(1, 2)));
		assertEquals(WalkStatus.WALKING, up.tick());
		var rising = movement(body.applied());
		assertTrue(rising.contains("jump true"), "did not climb from the cell's edge: " + rising);
		assertTrue(rising.contains("forward true"), "released forward with its box over the neighbour: " + rising);
		assertTrue(rising.contains("heading -90.0"), "did not walk into the cell's centre: " + rising);
		assertFalse(rising.contains("sprint true"), "sprinted inside the column: " + rising);
	}

	@Test
	void aScaffoldingDescentIsInferredWithoutHints() {
		// The column coming down with no hint at all: the step one level down whose
		// scaffold is under the body's feet is an inferred climb like the step up, and
		// the body sinks it on sneak, never asking for a landing.
		scaffolding.add("2 0 0");
		scaffolding.add("2 1 0");
		scaffolding.add("2 2 0");
		var walker = walker();
		body.onGround = true;
		body.at(2.5, 3.5, 0.5);
		walker.follow(path(2, 3, 0, 2, 2, 0, 2, 1, 0, 2, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		var down = movement(body.applied());
		assertTrue(down.contains("sneak true"), "did not infer the scaffolding descent: " + down);
		assertFalse(down.contains("forward true"), "steered down an inferred descent: " + down);
		assertFalse(down.contains("jump true"), "leapt down the scaffolding: " + down);
		// Held level after level, to the column's foot.
		body.at(2.5, 2.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("sneak true"), "released sneak above its climb point");
	}

	// Story 7.16 B1: an open trapdoor's leaf edge is a floor. The walker stands on
	// the plate, walks along and drops off it, aims into its band like a post gap,
	// jumps a gap onto it, and steps up onto it.

	/** The plate of an open trapdoor leaf against {@code face}, in its block. */
	private static BlockModel.Footprint plate(int face) {
		return switch (face) {
			case BlockModel.NORTH -> new BlockModel.Footprint(0, 1, 0, 3 / 16.0);
			case BlockModel.SOUTH -> new BlockModel.Footprint(0, 1, 13 / 16.0, 1);
			case BlockModel.WEST -> new BlockModel.Footprint(0, 3 / 16.0, 0, 1);
			case BlockModel.EAST -> new BlockModel.Footprint(13 / 16.0, 1, 0, 1);
			default -> BlockModel.Footprint.FULL;
		};
	}

	/** A leaf plate at (x, y, z), its leaf against {@code face}. */
	private void leaf(int x, int y, int z, int face) {
		leaves.put(x + " " + y + " " + z, face);
	}

	/**
	 * Asserts a walking tick: the heading, forward held, the jump and sprint given.
	 */
	private static void assertKeys(double yaw, boolean jump, boolean sprint, List<String> movement) {
		// A zero x or z offset is written as -180 or 180: the same heading.
		double heading = Math.abs(yaw) == 180 ? Math.abs(yaw(movement)) : yaw(movement);
		assertEquals(yaw, heading, 0.01, "heading: " + movement);
		assertTrue(movement.containsAll(List.of("forward true", "jump " + jump, "sprint " + sprint, "sneak false")),
				"keys: " + movement);
	}

	@Test
	void aLeafEdgeIsStoodOnAndItsBandIsHeld() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, BlockModel.NORTH);
		leaf(2, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0));
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// Aimed at the middle of the plate's band, z 0.09375, not the cell's centre.
		assertKeys(yawToAim(1.5, 0.09375), false, false, movement(body.applied()));
		// Off the band: the centre holds nothing, so the cursor stays on the first
		// point.
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "reached outside the band");
		// Inside the band: reached, and the cursor moves to the second leaf point.
		body.at(1.5, 0, 0.09);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(2.5, 0.09375), yaw(movement(body.applied())), 0.01, "not on to the second point");
	}

	@Test
	void aRowOfLeafEdgesIsWalkedPointToPoint() {
		solid.add("0 -1 0");
		for (int x = 1; x <= 5; x++) {
			leaf(x, -1, 0, BlockModel.NORTH);
		}
		body.at(1.5, 0, 0.09375);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0));
		body.at(2.5, 0, 0.09375);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "not walking +X along the row");
		// The cursor is on the third point, not past it: the centre of its cell is not
		// its band, so the heading stays on the band's line.
		body.at(3.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "the cursor passed the third point");
	}

	@Test
	void aLeafEdgeAcrossAGapIsJumpedAndLandedOnAtWalkingPace() {
		solid.add("0 -1 0");
		leaf(2, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 0, 0, 2, 0, 0));
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(yawToAim(2.5, 0.09375), false, false, movement(body.applied()));
		// From the take-off edge, 0.3 past the centre: jumped, and not sprinted at
		// WALK.
		body.at(0.6, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertFalse(movement(body.applied()).contains("jump true"), "jumped before the take-off edge");
		body.at(0.85, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(yawToAim(2.5, 0.09375), true, false, movement(body.applied()));
		// In the air over the gap, then landed off the band: not reached.
		body.onGround = false;
		body.at(1.5, 0.8, 0.5);
		walker.tick();
		body.onGround = true;
		body.at(2.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "reached off the plate's band");
		// Landed in the band: reached, and the path's last point arrived at.
		body.at(2.5, 0, 0.09);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aBodyDropsOffALeafEdgeOnceLandedOnTheNextPoint() {
		leaf(0, -1, 0, BlockModel.NORTH);
		leaf(1, -1, 0, BlockModel.NORTH);
		solid.add("1 -3 0");
		body.at(0.5, 0, 0.09375);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0, 1, -2, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.09375), yaw(movement(body.applied())), 0.01, "not aimed at the leaf");
		// Inside the band of the first leaf point: the cursor moves to the drop.
		body.at(1.5, 0, 0.09375);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(0, yaw(movement(body.applied())), 0.01, "not turned toward the drop's centre");
		// In the air over the drop, level with it: not reached until it lands.
		body.onGround = false;
		body.at(1.5, -2, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// Landed on the drop's floor: reached and arrived at.
		body.onGround = true;
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aLeafEdgeInAGapOverWaterIsJumpedOntoAtTheCentre() {
		solid.add("0 -1 3");
		solid.add("0 -1 1");
		solid.add("0 -1 0");
		leaf(0, 0, 1, BlockModel.NORTH);
		body.at(0.5, 0, 3.5);
		var walker = walker();
		walker.follow(path(0, 0, 3, 0, 0, 1, 0, 0, 0));
		// No aim onto the landing: its floor is a full block, so the centre.
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "aimed the landing");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped before the take-off edge");
		body.at(0.5, 0, 3.1);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(180, true, false, movement(body.applied()));
		// Over the water, then landed at the centre of the leaf's cell.
		body.onGround = false;
		body.at(0.5, 1, 2.5);
		walker.tick();
		body.onGround = true;
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick());
	}

	@Test
	void aBodyStepsUpOntoALeafEdgeAlongItsNormal() {
		solid.add("0 -1 0");
		leaf(0, 0, 0, BlockModel.NORTH);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 1, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(180, true, false, movement(body.applied()));
		// Reached in the plate's band, not at the centre of its cell.
		body.onGround = true;
		body.at(0.5, 1, 0.09);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached in the band on the ledge");
		// Off the band, at the cell's centre: not reached.
		body.at(0.5, 0, 0.5);
		var centre = walker();
		centre.follow(path(0, 0, 0, 0, 1, 0));
		body.at(0.5, 1, 0.5);
		assertEquals(WalkStatus.WALKING, centre.tick(), "reached at the cell's centre, off the band");
	}

	@Test
	void aClimbableEdgeIsNotAimedAtItsPlate() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, BlockModel.NORTH);
		climbable.add("1 -1 0");
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "aimed at a climbable edge's plate");
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached at the block centre");
	}

	@Test
	void aPlateAsThinAlongOneAxisAsTheOtherIsNotAimed() {
		solid.add("0 -1 0");
		leaf(1, -1, 0, 0);
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.follow(path(0, 0, 0, 1, 0, 0));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "aimed at a full-box plate");
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "not reached at the block centre");
	}

	// Story 7.23 W1: the block beside a leaf's plate clips its band, the way a
	// post's column narrows the band {@code readTrack} reads, so the body is aimed
	// into the room the plate really has. R1's hedge, in the fake world's units
	// with the map's cell 187 as the fake cell 1: the east-facing trapdoor's plate
	// at 187 9 103 leaves the band 186.75..187.4375 across x; the flowering azalea
	// filling 186 10 103 holds the body's box {@code BlockModel.BODY_HALF_WIDTH}
	// off its face at x 187, so the aim is the 187.36875 R1's body stood on at
	// ticks 3 and 4, not the 187.09 it circled until it was STUCK.

	/**
	 * The moss carpet the hedge's leaves wear at 186 11 103: {@code BlockModel}
	 * reads it passable, with no floor of its own, so it never bounds a band.
	 */
	private static final Reading WEAR = Reading.OPEN;

	/**
	 * The hedge's plate: an east-facing leaf against the cell's west face, the bank
	 * one step south of it, and the leaves one cell west, a full height at the
	 * point's own level, under their carpet. The band the plate leaves is x
	 * 0.75..1.4375; the leaves' face at x 1 keeps the centre 0.3 off it, so the
	 * walker aims the middle of 1.3..1.4375 - the map's 187.3..187.4375 - and the
	 * carpet wears them, reading passable, bounds nothing further.
	 */
	@Test
	void aLeafPlateBesideABlockALevelHigherIsAimedInsideTheRoomItLeaves() {
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 0 0");
		partial("0 1 0", WEAR);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3,
				"the band ran into the block beside the plate");
		// On the plate with its box against the leaves: the map's tick 5, where the
		// body was lifted a level and never counted the point. The walk drives it
		// back into the room that is there.
		body.at(1.2, 0, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "a body inside the leaves counted as reached");
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3, "given up on the clipped band");
		// Inside the clipped band, at the point's level: the point is the body's.
		body.at(1.35, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the clipped band does not hold the point");
	}

	@Test
	void aDropOntoALeafPlateIsAimedClearOfTheLedge() {
		// The map's 123 13 104 to 124 10 104: the plate hangs against the side of the
		// ledge, and at its middle, 1.09375, the box still stands on the ledge.
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertKeys(-90, false, false, movement(body.applied()));
		// Past the plate's middle and still on the ledge: on, not back.
		body.at(1.15, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(-90, yaw(movement(body.applied())), 0.01, "turned back on the ledge");
		body.at(1.36, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the plate does not hold the point");
	}

	@Test
	void aDropOntoALeafPlateAlongZIsAimedClearOfTheLedge() {
		// The ledge on the high side of z, below zero: the plate's south face.
		solid.add("0 2 -3");
		leaf(0, -1, -4, BlockModel.SOUTH);
		var walker = walker();
		walker.follow(path(0, 3, -3, 0, 0, -4));
		body.at(0.4, 3, -2.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		// The band from -3.4375 to -3.3, clear of the ledge's face at -3.
		assertEquals(Math.toDegrees(Math.atan2(-0.1, -3.36875 + 2.5)), yaw(movement(body.applied())), 0.01);
	}

	@Test
	void aDropOntoALeafPlateIsAimedClearOfAFloorLevelWithTheLedge() {
		// The ledge is left along x, but the plate hangs under a floor north of it.
		solid.add("0 2 0");
		solid.add("1 2 -1");
		leaf(1, -1, 0, BlockModel.NORTH);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.36875), yaw(movement(body.applied())), 0.01, "aimed under the floor");
	}

	@Test
	void aBodyDroppingOntoALeafPlateLeavesTheLedgeSlowlyAndBrakesInTheAir() {
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.6, 3, 0.5);
		walker.tick();
		body.applied();
		body.at(0.8, 3, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertTrue(movement(body.applied()).contains("forward true"), "slowed down far from the edge");
		body.at(1.05, 3, 0.5);
		walker.tick();
		body.applied();
		body.at(1.28, 3, 0.5);
		walker.tick();
		var edge = movement(body.applied());
		assertTrue(edge.contains("forward false"), "ran off the ledge: " + edge);
		// At rest over the edge, it steps on.
		walker.tick();
		assertTrue(movement(body.applied()).contains("forward true"), "stopped on the ledge");
		body.onGround = false;
		body.at(1.34, 2.9, 0.5);
		walker.tick();
		var falling = movement(body.applied());
		assertTrue(falling.containsAll(List.of("forward false", "backward true")), "no brake in the air: " + falling);
	}

	@Test
	void aStepDownFromASlabOntoALeafPlateIsAimedClearOfTheSlab() {
		// Half a block up: the slab leaves the plate's level free to stand at, and
		// still holds the box of the body that has to come down off it.
		partial("0 0 0", SLAB);
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 1, 0, 1, 0, 0));
		body.at(0.5, 0.5, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawTo(0.5, 0.4, 1.36875, 0.5), yaw(movement(body.applied())), 0.01, "aimed on the slab");
	}

	@Test
	void aBodyAtRestOverThePlatesBandStillWalksToItsAim() {
		// Held up there by a floor level with the ledge, beside the drop.
		solid.add("0 2 0");
		solid.add("1 2 1");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(1.36, 3, 0.85);
		walker.tick();
		body.applied();
		walker.tick();
		var keys = movement(body.applied());
		assertTrue(keys.contains("forward true"), "stopped beside the drop: " + keys);
		assertEquals(yawTo(1.36, 0.85, 1.36875, 0.5), yaw(keys), 0.01);
	}

	/** The heading from one spot to another. */
	private static double yawTo(double x, double z, double toX, double toZ) {
		return Math.toDegrees(Math.atan2(-(toX - x), toZ - z));
	}

	@Test
	void aDropOntoALeafPlateOnTheFarSideKeepsItsBand() {
		// Clear of the ledge as it is: 1.90625, the middle of a plate on the far face.
		solid.add("0 2 0");
		leaf(1, -1, 0, BlockModel.EAST);
		var walker = walker();
		walker.follow(path(0, 3, 0, 1, 0, 0));
		body.at(0.5, 3, 0.4);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(Math.toDegrees(Math.atan2(-(1.90625 - 0.5), 0.1)), yaw(movement(body.applied())), 0.01);
	}

	@Test
	void aLeafPlateBesideAirKeepsItsBand() {
		// The same plate with nothing beside it: no column bounds the band, and its
		// middle is the plate's own 1.09375 (the map's 187.09).
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.09375, 0.5), yaw(movement(body.applied())), 1e-3, "an empty column clipped the band");
		// The spot the hedge row refused is the point here, band and all.
		body.at(1.05, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the plate's own band does not hold the point");
	}

	@Test
	void aLeafPlateBesideARiseThatKeepsThePointLevelKeepsItsBand() {
		// A half slab in the column beside the plate: a body standing on it reads at
		// the point's level still, its top short of the cell's head, so the rise takes
		// nothing off the band and its middle holds the point.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		partial("0 0 0", SLAB);
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.09375, 0.5), yaw(movement(body.applied())), 1e-3,
				"a rise that leaves the point's level clipped the band");
		body.at(1.05, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the slab narrowed the stand the body holds");
	}

	@Test
	void theFarLeafPlateBesideTheCarpetColumnKeepsItsBand() {
		// The map's 185,11,102: a west-facing leaf against the cell's east face, over
		// its bottom-half twin, with the hedge's carpet one cell east at the point's
		// level. Its band is x 0.5625..1.25 (the map's 185.5625..186.25), the seam of
		// the hop the fastest pace flies off it reads that band, and the carpet leaves
		// it as the plate gives it.
		solid.add("0 -1 1");
		leaf(0, -1, 0, BlockModel.EAST);
		partial("1 0 0", WEAR);
		var walker = walker();
		walker.follow(path(0, 0, 1, 0, 0, 0));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(0.90625, 0.5), yaw(movement(body.applied())), 1e-3,
				"the carpet column clipped the plate's band");
		body.at(1.15, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the band past the plate's face does not hold the point");
	}

	@Test
	void aLeafPlateThinAlongZIsClippedAlongZ() {
		// A leaf against the cell's north face is thin along z: the band z
		// -0.25..0.4375 runs across z, into the cell south of the point's. A full
		// block standing there holds the centre 0.3 off its face at z 0, the same
		// clip the hedge's leaves give the plate nailed west, and the middle of the
		// room left, 0.36875, is the aim.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.NORTH);
		solid.add("1 0 -1");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, 0.36875), yaw(movement(body.applied())), 1e-3,
				"the band ran past the block beside the plate");
		body.at(1.5, 0, 0.25);
		assertEquals(WalkStatus.WALKING, walker.tick(), "a body against the block counted as reached");
		body.at(1.5, 0, 0.35);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the clipped band does not hold the point");
	}

	@Test
	void aLeafPlateBesideABlockOnTheFarSideOfItsBandIsClippedThere() {
		// The plate against the cell's east face: its band x 1.5625..2.25 reaches
		// into the cell east of the point's, where the body's box grazes the block
		// standing there. That neighbour is the clip's high side: the centre is kept
		// under its west face less the box's half width, x 1.7, and the band's middle
		// becomes 1.63125.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.EAST);
		solid.add("2 0 0");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.63125, 0.5), yaw(movement(body.applied())), 1e-3,
				"the band reached into the block beside the plate");
		body.at(1.65, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the band clipped at the block's face does not hold the point");
	}

	@Test
	void aLeafPlateBesideAWallOrAPostIsClippedByIt() {
		// Two neighbours that hold no body at all, in the column west of the hedge's
		// plate: a blocked cell is a wall the box meets at its face on the shared
		// cell line, the clip's x 1.3, and a fence post holds the centre 0.3 off its
		// own east end at x 0.625.
		double[] aims = {1.36875, 1.18125};
		for (int side = 0; side <= 1; side++) {
			clearWorld();
			solid.add("1 -1 1");
			leaf(1, -1, 0, BlockModel.WEST);
			if (side == 0) {
				blocked.add("0 0 0");
			} else {
				posts.put("0 0 0", FENCE);
			}
			var walker = walker();
			walker.follow(path(1, 0, 1, 1, 0, 0));
			body.at(1.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			assertEquals(yawToAim(aims[side], 0.5), yaw(movement(body.applied())), 1e-3,
					"a neighbour beside the plate left the band free: case " + side);
			// The arrival's own writes are the next case's starting point.
			body.applied();
		}
	}

	@Test
	void aLeafPlateBesideABlockAtItsHeadLevelOnlyIsClippedToo() {
		// The column west of the hedge's plate again, its feet cell open and a full
		// block only at the head: the body standing west of x 1.3 pushes its head
		// into that block whatever holds its feet, and the clip reads both cells the
		// body fills.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 1 0");
		var walker = walker();
		walker.follow(path(1, 0, 1, 1, 0, 0));
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.36875, 0.5), yaw(movement(body.applied())), 1e-3,
				"a block at the head level alone left the band free");
		body.at(1.35, 0, 0.5);
		assertEquals(WalkStatus.ARRIVED, walker.tick(), "the head-level clip does not hold the point");
	}

	@Test
	void aLeafPlateBesideAPlateOnTheSharedFaceIsClippedByIt() {
		// An open trapdoor in the column west of the hedge's plate: nailed to the
		// face the two cells share, its panel is a wall the body meets there and the
		// band clips at x 1.3 like the leaves'; nailed to the far face, the panel
		// stands where no body aimed at this plate ever reaches, and the footprint's
		// own face 3/16 into the cell leaves the band the plate gave it.
		double[] aims = {1.36875, 1.09375};
		for (int side = 0; side <= 1; side++) {
			clearWorld();
			solid.add("1 -1 1");
			leaf(1, -1, 0, BlockModel.WEST);
			leaf(0, 0, 0, side == 0 ? BlockModel.EAST : BlockModel.WEST);
			var walker = walker();
			walker.follow(path(1, 0, 1, 1, 0, 0));
			body.at(1.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, walker.tick());
			assertEquals(yawToAim(aims[side], 0.5), yaw(movement(body.applied())), 1e-3,
					"a panel beside the plate clipped the band wrong: case " + side);
			body.applied();
		}
	}

	@Test
	void aHopOffAClippedLeafPlateSeamsFromThePlateStill() {
		// A leap straight off the panel's far end: the plate against the cell's south
		// face holds the body until z 1, so the seam is the plain 0.3, where a full
		// block leaves too. A block at the head of the cell south of the point's clips
		// the band to z 0.7 - and must not move that seam, which reads where the panel
		// ends, not where the body may stand: a body at z 0.75 is short of the seam and
		// holds its run, one on the seam leaps.
		leaf(0, -1, 0, BlockModel.SOUTH);
		floor(0, 3, 0, 3);
		solid.add("0 1 1");
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
		body.onGround = true;
		body.applied();
		body.at(0.5, 0, 0.75);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the clipped band moved the plate's seam");
		body.at(0.5, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the plate's own seam did not jump");
	}

	@Test
	void aPostAimsALeafPointAcrossTheOtherAxisAndReplacesItsBand() {
		// A run along +X: the leaf's plate is against WEST, so its band runs along X,
		// and the post at point 2 aims point 1 across Z. One band per point: the post's
		// replaces the leaf's.
		body.at(0.5, 0, 0.5);
		leaf(1, -1, 0, BlockModel.WEST);
		var walker = walker();
		walker.follow(postRun(2));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(yawToAim(1.5, FENCE_GAP), yaw(movement(body.applied())), 0.01,
				"the leaf's band was kept over the post's");
	}

	// Story 7.16 B2: a parkour hop off both axes, or a straight leap a ceiling
	// caps,
	// is driven as a gap jump is, lined up on its own line, sprinted when its
	// blocks
	// are too far apart for a walking body or a ceiling caps its arc, and refused
	// on
	// the take-off (STUCK) when the body cannot sprint for it.

	/**
	 * A path whose points at {@code hops} are {@link PathMove#PARKOUR} hops, with
	 * what the search charged each one and the apex it flew to where the row gives
	 * the arrays (Story 7.16's review, W1): shorter than the points, the rest
	 * record nothing, and the walker falls back on the cell geometry.
	 */
	private record Parkour(Path path, Set<Integer> hops, double[] charged, double[] apex) implements HintedPathResult {

		Parkour(Path path, Set<Integer> hops) {
			this(path, hops, new double[0], new double[0]);
		}

		@Override
		public double parkourCharged(int index) {
			return index < charged.length ? charged[index] : 0;
		}

		@Override
		public double parkourApex(int index) {
			return index < apex.length ? apex[index] : 0;
		}

		@Override
		public List<Location> getPoints() {
			return path.getPoints();
		}

		@Override
		public int getNextPointIndex() {
			return 0;
		}

		@Override
		public Location getNextPoint() {
			return path.getNextPoint();
		}

		@Override
		public Location getFinalPoint() {
			return path.getFinalPoint();
		}

		@Override
		public boolean canReachFinalPoint() {
			return path.canReachFinalPoint();
		}

		@Override
		public PathMove getMove(int index) {
			if (index < 0 || index >= path.points().size()) {
				throw new IndexOutOfBoundsException(index);
			}
			return index == 0 ? PathMove.START : hops.contains(index) ? PathMove.PARKOUR : PathMove.WALK;
		}
	}

	/** The heading the walker writes from (fromX, fromZ) toward (toX, toZ). */
	private static float headingFrom(double fromX, double fromZ, double toX, double toZ) {
		return (float) Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ)) + 0f;
	}

	/**
	 * The point {@code along} blocks past the centre of the take-off block (fromX,
	 * fromZ), along the hop toward (toX, toZ), as {x, z}.
	 */
	private static double[] seam(int fromX, int fromZ, int toX, int toZ, double along) {
		double length = Math.hypot(toX - fromX, toZ - fromZ);
		return new double[]{fromX + 0.5 + along * (toX - fromX) / length, fromZ + 0.5 + along * (toZ - fromZ) / length};
	}

	/**
	 * A grounded or airborne tick's keys: forward, jump and sprint as asked, no
	 * strafe or backward.
	 */
	private static void assertHopKeys(double yaw, boolean jump, boolean sprint, List<String> movement) {
		assertKeys(yaw, jump, sprint, movement);
		assertFalse(
				movement.contains("backward true") || movement.contains("left true") || movement.contains("right true"),
				"other keys held: " + movement);
	}

	/** A walker following {@code path} from the start block, at {@code pace}. */
	private PathWalker hopWalker(Pace pace, PathResult path) {
		body.at(0.5, 0, 0.5);
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	/** Ticks the walker once, after dropping the writes of earlier ticks. */
	private WalkStatus step(PathWalker walker) {
		body.applied();
		return walker.tick();
	}

	@Test
	void aTwoOneHopIsWalkedAtWalkingPaceWithItsKeysAndYawPerPhase() {
		// Case 1: (0,0,2) to (2,0,3), PARKOUR at 3, walked at WALK.
		double hop = headingFrom(0.5, 2.5, 2.5, 3.5);
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, false, movement(body.applied()));
		// On the seam, 0.35 block past the take-off centre along the hop: the jump.
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, true, false, movement(body.applied()));
		// In the air over the gap: forward held, jump released, heading on the landing.
		body.onGround = false;
		body.at(1.5, 0.5, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, false, movement(body.applied()));
		body.at(2.5, 0.2, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "reached the landing in the air");
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aTwoOneHopWithNoHintIsAStrideNotALeap() {
		// Case 2: the same points with no hint: a diagonal stride, never a jump.
		var walker = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		assertHopKeys(headingFrom(0.5, 2.5, 2.5, 3.5), false, true, movement(body.applied()));
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aTwoTwoAndAThreeOneHopIsStuckOnTheTakeOffAtWalkingPace() {
		// Case 3: a landing of (2,2) or (3,1) needs sprint, so a walking body stops on
		// the take-off and writes nothing.
		for (var landing : List.of(new int[]{2, 4}, new int[]{3, 3})) {
			var walker = hopWalker(Pace.WALK,
					new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, landing[0], 0, landing[1]), Set.of(3)));
			body.at(0.5, 0, 1.5);
			assertEquals(WalkStatus.WALKING, step(walker));
			body.applied();
			body.at(0.5, 0, 2.5);
			assertEquals(WalkStatus.STUCK, step(walker), "a hop to " + landing[0] + "," + landing[1] + " walked");
			assertEquals(NEUTRAL, body.applied());
		}
	}

	@Test
	void aTwoTwoAndAThreeOneHopIsSprintJumpedFromTheSeamAtFastest() {
		// Case 3: at FASTEST the body sprints the run-up and jumps on the seam, its
		// heading the landing's (-45 and -71.56505 degrees).
		for (var landing : List.of(new int[]{2, 4}, new int[]{3, 3})) {
			var walker = hopWalker(Pace.FASTEST,
					new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, landing[0], 0, landing[1]), Set.of(3)));
			body.at(0.5, 0, 1.5);
			step(walker);
			body.at(0.5, 0, 2.5);
			step(walker);
			assertHopKeys(headingFrom(0.5, 2.5, landing[0] + 0.5, landing[1] + 0.5), false, true,
					movement(body.applied()));
			var on = seam(0, 2, landing[0], landing[1], 0.35);
			body.at(on[0], 0, on[1]);
			assertEquals(WalkStatus.WALKING, step(walker));
			assertHopKeys(headingFrom(on[0], on[1], landing[0] + 0.5, landing[1] + 0.5), true, true,
					movement(body.applied()));
		}
	}

	@Test
	void aHopThatNeedsSprintIsStuckForABodyThatCannotSprintAndAWalkableOneIsNot() {
		for (var pace : List.of(Pace.FASTEST, Pace.SPRINT)) {
			body.canSprint = false;
			var walker = hopWalker(pace, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 4), Set.of(3)));
			body.at(0.5, 0, 1.5);
			step(walker);
			body.at(0.5, 0, 2.5);
			assertEquals(WalkStatus.STUCK, step(walker), "a hungry body tried a (2,2) hop at " + pace);
			assertEquals(NEUTRAL, body.applied());
		}
		// The (2,1) hop needs no sprint: the hungry body walks and jumps it on the
		// seam.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, false, movement(body.applied()));
	}

	@Test
	void aCappedHopIsStuckOnTheTakeOffAtWalkingPaceWhateverItsDistance() {
		// A (1,1) hop and a straight 2-block leap (both within the walk's reach), with
		// a ceiling at head height over each column of the rectangle they sweep.
		for (var landing : List.of(new int[]{1, 3}, new int[]{0, 4})) {
			for (int x = 0; x <= landing[0]; x++) {
				for (int z = 2; z <= landing[1]; z++) {
					blocked.clear();
					blocked.add(x + " 2 " + z);
					var walker = hopWalker(Pace.WALK,
							new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, landing[0], 0, landing[1]), Set.of(3)));
					body.at(0.5, 0, 1.5);
					step(walker);
					body.at(0.5, 0, 2.5);
					assertEquals(WalkStatus.STUCK, step(walker),
							"a hop to " + landing[0] + "," + landing[1] + " under a ceiling at " + x + ",2," + z);
					assertEquals(NEUTRAL, body.applied());
				}
			}
		}
		blocked.clear();
	}

	@Test
	void aSecretariatShapedCappedStraightHopIsStuckAtWalkingPaceAndSprintJumpedFromItsSeam() {
		// A flat 2-block straight leap under a ceiling over its middle column. Walking
		// clears the 2 blocks' distance, so only the ceiling refuses it.
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4), Set.of(3));
		blocked.add("0 2 3");
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped leap walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var fastest = hopWalker(Pace.FASTEST, hop);
		body.at(0.5, 0, 1.5);
		step(fastest);
		body.at(0.5, 0, 2.5);
		step(fastest);
		body.at(0.5, 0, 2.85);
		step(fastest);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 3.15);
		assertEquals(WalkStatus.WALKING, step(fastest));
		assertHopKeys(0, true, true, movement(body.applied()));
		// Control: no ceiling, a walking body jumps the same leap without sprint.
		blocked.clear();
		var control = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(control);
		body.at(0.5, 0, 2.5);
		step(control);
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(control));
		assertHopKeys(0, true, false, movement(body.applied()));
	}

	@Test
	void aCappedRiseHopIsStuckAtWalkingPaceAndSprintJumpedFromItsSeam() {
		// A rise of one block over a straight 2-block leap, under a ceiling over its
		// middle column: the integer-level stand-in for the Secretariat window jump.
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 1, 4), Set.of(3));
		blocked.add("0 2 3");
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped rise walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var fastest = hopWalker(Pace.FASTEST, hop);
		body.at(0.5, 0, 1.5);
		step(fastest);
		body.at(0.5, 0, 2.5);
		step(fastest);
		body.at(0.5, 0, 2.85);
		step(fastest);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 3.15);
		assertEquals(WalkStatus.WALKING, step(fastest));
		assertHopKeys(0, true, true, movement(body.applied()));
		blocked.clear();
		var control = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(control);
		body.at(0.5, 0, 2.5);
		step(control);
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(control));
		assertHopKeys(0, true, false, movement(body.applied()));
	}

	@Test
	void aClimbableEdgeAtTheCeilingLevelCapsNoHop() {
		// The Secretariat leap with its middle column a climbable edge (a rung): no
		// ceiling, so the walking body is not stopped and jumps.
		solid.add("0 2 3");
		floors.put("0 2 3", new Reading(Kind.EDGE, 1, 1, 0));
		climbable.add("0 2 3");
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a rung at the ceiling level stopped the walk");
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(0, true, false, movement(body.applied()));
	}

	@Test
	void aHopIsNotLeapedUntilTheBodyStandsOnItsLine() {
		// Case 6: past the seam but 0.22 block off the line, the body is lined up on
		// the seam and does not jump; on the line it jumps.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		body.applied();
		// 0.32 past the centre along the line, 0.22 to its side.
		body.at(0.688, 0, 2.84);
		assertEquals(WalkStatus.WALKING, step(walker));
		var seam = seam(0, 2, 2, 3, 0.3);
		assertHopKeys(headingFrom(0.688, 2.84, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aRunUpToAHopNeverLinesOntoItsLanding() {
		// Case 7: a line from the run-up must stop at the take-off, never carry over
		// the (1,1) hop to its landing: the body is aimed at the take-off, then the
		// seam.
		floor(0, 0, 1, 3);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3), Set.of(3)));
		body.at(0.5, 0, 0.5);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 1.5);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		// 0.1 block short of the take-off centre: aimed at the seam, not the landing.
		body.at(0.5, 0, 2.4);
		step(walker);
		var seam = seam(0, 2, 1, 3, 0.3);
		assertHopKeys(headingFrom(0.5, 2.4, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 2, 1, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aSprintJumpStopsAtTheTakeOffOfADiagonalLeap() {
		// Case 7: a diagonal run whose next point is a (1,1) hop. From (2.5,2.5) the
		// run's last walked point (5,5) is 4.24 blocks off, under the 5-block reach, so
		// the body does not sprint-jump over the take-off into the hop.
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(path(0, 0, 0, 1, 0, 1, 2, 0, 2, 3, 0, 3, 4, 0, 4, 5, 0, 5, 6, 0, 6), Set.of(6)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(1.5, 0, 1.5);
		step(walker);
		body.at(2.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(2.5, 2.5, 3.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aLineStopsAtTheTakeOffOfAStraightRunIntoAHop() {
		// Case 7: a straight run of walked points then a (1,1) hop. A line from the run
		// stops at the take-off: its heading stays on the run, not the landing's.
		floor(0, 0, 1, 9);
		var walker = hopWalker(Pace.FASTEST,
				new Parkour(
						path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0, 5, 0, 0, 6, 0, 0, 7, 0, 0, 8, 1, 0, 9),
						Set.of(9)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5, 0, 4.0);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 8.5);
		step(walker);
		var seam = seam(0, 8, 1, 9, 0.3);
		assertHopKeys(headingFrom(0.5, 8.5, seam[0], seam[1]), false, true, movement(body.applied()));
		var on = seam(0, 8, 1, 9, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 9.5), true, true, movement(body.applied()));
	}

	@Test
	void aHopCostsItsCapReadsAndAnUnhintedPathNone() {
		// Read budget: a hinted hop reads its swept rectangle once for its cap (6 cells
		// for (2,1), 3 for a straight 2-block leap). Story 7.16 B3's neo scan reads the
		// crossed candidates of a diagonal hop's rectangle once more: the (2,1) hop's
		// row and file cells (1,2), (2,2) and (0,3), all of them open here, so 6 + 3.
		// The same path with no hint reads none.
		var hinted = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3));
		lineReads = 0;
		walker().follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3));
		int plain = lineReads;
		lineReads = 0;
		walker().follow(hinted);
		assertEquals(9, lineReads - plain, "the (2,1) hop's swept reads: cap 6 + neo scan 3");
		var straight = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4), Set.of(3));
		lineReads = 0;
		walker().follow(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 4));
		int plainStraight = lineReads;
		lineReads = 0;
		walker().follow(straight);
		assertEquals(3, lineReads - plainStraight, "the straight capped leap's swept reads");
	}

	// Story 7.16 B3: a parkour hop off both axes whose line runs into one full
	// pillar
	// on the take-off's own row or file, with the column beside the pillar open, is
	// a
	// neo. In the air its heading swings to that side column until the body's box
	// has
	// cleared the pillar's face, then aims at the landing again. The hint names no
	// neo: the walker reads the wall from its blocks, so only what it sees swings.

	/** Clears the fake world's blocks and the body's ground for the next case. */
	private void clearWorld() {
		solid.clear();
		water.clear();
		waterLevels.clear();
		floors.clear();
		leaves.clear();
		posts.clear();
		anyDoors.clear();
		blocked.clear();
		body.onGround = true;
	}

	/**
	 * Walks the hop from (0,2) to ({@code lx}, {@code lz}) up to its seam, at its
	 * take-off, and returns the writes of the tick that jumps it.
	 */
	private List<String> jumpSeamOfHop(PathWalker walker, int lx, int lz) {
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		var on = seam(0, 2, lx, lz, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		return movement(body.applied());
	}

	@Test
	void aNeoOnTheTakeOffsRowSwingsPastThePillar() {
		// Case 1: (0,2) to (2,3), PARKOUR at 3, walked at WALK past the pillar (1,0,2),
		// its side column (1,0,3) open and the corner (2,0,2) open too.
		solid.add("1 0 2");
		double hop = headingFrom(0.5, 2.5, 2.5, 3.5);
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(hop, false, false, movement(body.applied()));
		// On the seam: the jump, with the landing's heading (B2's jump tick).
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, false, movement(body.applied()));
		// In the air, the box still over the pillar's face: aimed at the side column's
		// centre (1.5, 3.5), not the landing. Forward held, jump released, walking
		// pace.
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(walker));
		var side = movement(body.applied());
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, false, side);
		assertEquals(-26.565, yaw(side), 0.01, "the side column's heading");
		// Past the pillar's face (centre z over 3.3): aimed at the landing again.
		body.at(1.80, 0.5, 3.40);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.80, 3.40, 2.5, 3.5), false, false, movement(body.applied()));
		body.at(2.5, 0.2, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "reached the landing in the air");
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aNeoOnTheTakeOffsFileSwingsTheSame() {
		// Case 2: (0,2) to (1,4), PARKOUR at 3, past the pillar (0,0,3); its side
		// column (1,0,3) is open. The swing is along x here.
		solid.add("0 0 3");
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 4), Set.of(3)));
		var jump = jumpSeamOfHop(walker, 1, 4);
		var on = seam(0, 2, 1, 4, 0.35);
		assertHopKeys(headingFrom(on[0], on[1], 1.5, 4.5), true, false, jump);
		body.onGround = false;
		body.at(0.85, 0.5, 3.10);
		assertEquals(WalkStatus.WALKING, step(walker));
		var side = movement(body.applied());
		assertHopKeys(headingFrom(0.85, 3.10, 1.5, 3.5), false, false, side);
		assertEquals(-58.40, yaw(side), 0.01, "the side column's heading");
		// Past the pillar's face (centre x over 1.3): aimed at the landing again.
		body.at(1.45, 0.5, 3.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.45, 3.6, 1.5, 4.5), false, false, movement(body.applied()));
	}

	@Test
	void aNeoTooFarForWalkingIsStuckOnTheTakeOffAndFliesAtSprint() {
		// Case 3: (0,2) to (3,3) is 3.16 blocks off, past the walk's reach: a walking
		// body is stuck on the take-off, and a sprinting one flies the neo.
		solid.add("1 0 2");
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 3, 0, 3), Set.of(3));
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a neo walked at WALK");
		assertEquals(NEUTRAL, body.applied());
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(0.5, 2.5, 3.5, 3.5), false, true, movement(body.applied()));
		var on = seam(0, 2, 3, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(on[0], on[1], 3.5, 3.5), true, true, movement(body.applied()));
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, true, movement(body.applied()));
	}

	// Story 7.16's review, W1: the walk replays the search's own reach law with the
	// charge and apex the search recorded for each hinted hop, so it refuses what
	// the
	// search would not have flown at its pace - and keeps the run-up its leap's
	// geometry asks for at a walking pace too.

	/** The hop of case 1, with the record the search keeps for it. */
	private Parkour recordedHop(double charged, double apex) {
		return new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3), new double[]{0, 0, 0, charged},
				new double[]{0, 0, 0, apex});
	}

	@Test
	void aHopChargedPastWalkingReachIsStuckOnTheTakeOffAndFlownByASprinter() {
		// The (2,1) hop off the pillar's face rubs it, so its search charged the flight
		// the whole 2.236 block, with no seam credit, and a walking search never offers
		// it. The blocks' centres sit inside the 2.65 block the planar measure used to
		// give a walking body, which flew a hop the law refuses: the charge is what
		// stops the walk on the take-off now, and a sprinting body flies the same one.
		solid.add("1 0 2");
		var hop = recordedHop(Math.hypot(2, 1), ParkourReach.APEX);
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a hop past the walking carry flew at WALK");
		assertEquals(NEUTRAL, body.applied());
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint), "a sprinting body was stopped by the charge");
		var on = seam(0, 2, 2, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(sprint));
		assertTrue(movement(body.applied()).contains("jump true"), "the recorded hop did not jump on the face");
	}

	@Test
	void aHopChargedInsideWalkingReachFliesAtWalkPaceWhereItsCentresWouldNot() {
		// The same hop banded instead of rubbed: the search charged it 1.95 block -
		// past
		// the walking carry, so a walking search leaves it out, and the record keeps
		// the
		// walk to that word - while a charge of 1.60 is a walking leap, whatever the
		// cells' centres say.
		solid.add("1 0 2");
		var far = hopWalker(Pace.WALK, recordedHop(1.95, ParkourReach.APEX));
		body.at(0.5, 0, 1.5);
		step(far);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(far), "a charge past the walking carry flew at WALK");
		var near = hopWalker(Pace.WALK, recordedHop(1.6, ParkourReach.APEX));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(near));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(near), "a charge inside the walking carry was refused at WALK");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
	}

	@Test
	void aHopRecordedUnderACappedApexIsStuckAtWalkAndFlownAtSprint() {
		// The apex in the record carries the ceiling's word: no walking body was
		// measured clearing a capped arc, at any charge, and a sprinting body flies it
		// with the carry its apex leaves. The charge here is inside the walking reach,
		// so only the apex can stop it.
		var hop = recordedHop(1.6, 0.9);
		var walker = hopWalker(Pace.WALK, hop);
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a capped arc walked at WALK");
		var sprint = hopWalker(Pace.SPRINT, hop);
		body.at(0.5, 0, 1.5);
		step(sprint);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(sprint), "a capped arc stopped a sprinting body");
	}

	@Test
	void aWalkingNeoIsJumpedOffItsPillarsFaceAndNotFromClearOfIt() {
		// Review W1: bounding the run-up by the pillar the hop swings round is the
		// leap's
		// geometry, not a sprinting pace's privilege - a walking body clears this (2,1)
		// hop (Story 7.16 measured it), and used to jump it from the seam, with the
		// wall
		// still a hair ahead. It runs into the face and jumps there, as a sprinted one
		// does (review W2).
		var walker = neoHopWalker(Pace.WALK);
		runUpNeoHop(walker);
		var on = seam(0, 2, 2, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, false, movement(body.applied()));
		// A hair back, clear of the face by the contact it is read with: the run-up
		// holds
		// and aims the seam.
		var off = seam(0, 2, 2, 3, 0.1118);
		body.at(off[0], 0, off[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lines = movement(body.applied());
		assertFalse(lines.contains("jump true"), "jumped clear of the pillar's face");
		var seamPoint = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(off[0], off[1], seamPoint[0], seamPoint[1]), false, false, lines);
	}

	@Test
	void twoCrossedPillarsAreNotASwingableNeo() {
		// Case 4: case 1 plus a full block at (2,0,2): the (2,2) cell is crossed too,
		// so
		// the wall is two blocks thick and the hop is flown plain.
		solid.add("1 0 2");
		solid.add("2 0 2");
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		jumpSeamOfHop(walker, 2, 3);
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.20, 2.90, 2.5, 3.5), false, false, movement(body.applied()));
	}

	@Test
	void anUnopenSideColumnIsNoNeo() {
		// Case 5: case 1 with the side column (1,0,3), or its head (1,1,3), blocked:
		// the body has no room to swing, so the hop is flown plain.
		for (var blockedKey : List.of("1 0 3", "1 1 3")) {
			clearWorld();
			solid.add("1 0 2");
			blocked.add(blockedKey);
			var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
			jumpSeamOfHop(walker, 2, 3);
			body.onGround = false;
			body.at(1.20, 0.5, 2.90);
			assertEquals(WalkStatus.WALKING, step(walker));
			assertHopKeys(headingFrom(1.20, 2.90, 2.5, 3.5), false, false, movement(body.applied()));
		}
	}

	@Test
	void aLeafDoorPostOrSlabIsNotAPillar() {
		// Case 6: the pillar cell (1,0,2) is a leaf, a post, a half-height slab or a
		// door, not a full wall: the hop is flown plain.
		var pillars = new ArrayList<Runnable>();
		pillars.add(() -> leaf(1, 0, 2, BlockModel.NORTH));
		pillars.add(() -> posts.put("1 0 2", FENCE));
		pillars.add(() -> partial("1 0 2", SLAB));
		pillars.add(() -> anyDoors.add("1 0 2"));
		for (var pillar : pillars) {
			clearWorld();
			pillar.run();
			var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
			jumpSeamOfHop(walker, 2, 3);
			body.onGround = false;
			body.at(1.20, 0.5, 2.90);
			assertEquals(WalkStatus.WALKING, step(walker));
			assertHopKeys(headingFrom(1.20, 2.90, 2.5, 3.5), false, false, movement(body.applied()));
		}
	}

	@Test
	void aRuleOpenedWallIsNoNeo() {
		// Case 7: the path rule passes the pillar (1,0,2) as open, so the walker's own
		// reads see no wall there and the hop is flown plain.
		solid.add("1 0 2");
		var open = new PathRule() {
			@Override
			public boolean allows(BlockView view, int x, int y, int z) {
				return true;
			}

			@Override
			public Passage passage(BlockView view, int x, int y, int z) {
				return x == 1 && y == 0 && z == 2 ? Passage.OPEN : Passage.DEFAULT;
			}
		};
		var walker = walker();
		walker.setPace(Pace.WALK);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, open);
		finder.searches.getLast().complete(new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		jumpSeamOfHop(walker, 2, 3);
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.20, 2.90, 2.5, 3.5), false, false, movement(body.applied()));
	}

	@Test
	void aStraightOrUnhintedHopIsNeverASwing() {
		// Case 8: a straight 2-block leap over a full block has no side to swing to,
		// and
		// a diagonal with no hint is never scanned for a neo: both aim at the landing.
		solid.add("1 0 2");
		var straight = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 2), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(straight);
		body.at(0.5, 0, 2.5);
		step(straight);
		body.onGround = false;
		body.at(1.20, 0.5, 2.50);
		assertEquals(WalkStatus.WALKING, step(straight));
		assertKeys(-90, false, false, movement(body.applied()));
		var unhinted = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3));
		body.at(0.5, 0, 1.5);
		step(unhinted);
		body.at(0.5, 0, 2.5);
		step(unhinted);
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		assertEquals(WalkStatus.WALKING, step(unhinted));
		assertEquals(headingFrom(1.20, 2.90, 2.5, 3.5), yaw(movement(body.applied())), 0.01,
				"an unhinted diagonal swung");
	}

	@Test
	void aNeoBesideATallPillarIsWalkedNotCapped() {
		// W8 (ADV-6, EDG-W6): a (1,1) neo whose pillar stands three blocks high. The
		// ceiling scan must skip the pillar the hop swings round - it reads the block
		// two above the body over a column the search's diagonalHop continues past and
		// the body never flies over. Left unskipped, the 3-high wall caps the arc, the
		// hop is marked as needing sprint, and a walking body (which the search offers
		// this (1,1) neo to) is stopped STUCK on the take-off.
		solid.add("1 0 2"); // the pillar, on the take-off's row
		solid.add("1 1 2");
		solid.add("1 2 2"); // three high: this is the y + 2 cell the ceiling check must skip
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 1, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// On the take-off, the cursor on the hop: not capped (the pillar is skipped),
		// so
		// a walking body lines up and walks the hop instead of stopping on the
		// take-off.
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a walking body was refused a (1,1) neo beside a 3-high pillar");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
	}

	@Test
	void aNeoIsReadAlongTheAimLineNotTheCellCentre() {
		// W10 (OC-4): a (1,2) hop onto a leaf-band landing. A full wall stands on the
		// take-off's file, in the cell just beside the landing. The line to the
		// landing's CELL CENTRE meets that wall, so a centre-line neo scan turns it
		// into
		// a phantom pillar whose side column is the landing, and the air swing aims the
		// cell centre - back inside the leaf the band stepped clear of. The line to the
		// landing's AIM (the band's middle the body actually flies, written before the
		// scan) clears the wall, so it is no pillar and the heading flies the band.
		solid.add("0 0 2"); // the far file wall, beside the landing at (1, 2)
		solid.add("0 1 2");
		leaf(1, -1, 2, BlockModel.EAST); // an east-edge plate: bands the landing across x
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, -1, 0, 0, 0, 1, 0, 2), Set.of(2)));
		// Airborne over the gap, the box not yet past the phantom pillar's plane (x 1.0
		// < 1.3): a neo read here would swing the heading to the side column's centre.
		body.onGround = false;
		body.at(1.0, 0.4, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// No phantom: the heading aims the landing's band (x 1.90625), not the cell
		// centre (x 1.5) a phantom swing would have aimed.
		assertEquals(headingFrom(1.0, 1.5, 1.90625, 2.5), yaw(movement(body.applied())), 0.01,
				"the air heading swung into a phantom side column instead of the band");
	}

	// Story 7.16 B4: a body hanging in a climbable column (its feet in the take-off
	// cell, off the ground) takes off the rungs: a climb jump's PARKOUR press is
	// immediate and aimed at the landing, the held keys are forward (sprint as the
	// pace asks), and a hop the body cannot clear from the rungs is STUCK on the
	// take-off, never falling. The take-off cell is (0,1,0), its face NORTH.

	/** A body hanging at (0.5, 1.4, 0.5) in the column, following {@code path}. */
	private PathWalker hangingWalker(Pace pace, PathResult path) {
		body.at(0.5, 1.4, 0.5);
		body.onGround = false;
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	/**
	 * Puts the column (0,1,0) on the fake world: a climbable take-off facing north.
	 */
	private void climbColumn() {
		climbable.add("0 1 0");
		climbFaces.put("0 1 0", BlockModel.NORTH);
	}

	@Test
	void aClimbJumpFliesAtWalkingPaceTwoOutWithItsKeysPerPhase() {
		// Case 1: (0,1,0) to (0,1,2), PARKOUR at 1, walked at WALK from the rungs.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 2), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(0, true, false, movement(body.applied()));
		// In the air, the gap between: forward held, jump released, not reached.
		body.at(0.5, 2.3, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(0, false, false, movement(body.applied()));
		// Grounded on the landing: arrived.
		body.onGround = true;
		body.at(0.5, 1.0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aClimbJumpThreeOutIsSprintJumpedAtSprintAndFastestPace() {
		// Case 2: (0,1,0) to (0,1,3), a sprint pace holds sprint with the jump.
		for (var pace : List.of(Pace.SPRINT, Pace.FASTEST)) {
			climbColumn();
			var walker = hangingWalker(pace, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
			assertEquals(WalkStatus.WALKING, step(walker), pace.toString());
			assertHopKeys(0, true, true, movement(body.applied()));
		}
	}

	@Test
	void aClimbJumpThreeOutIsStuckHangingAtWalkingPace() {
		// Case 3: out of reach at WALK, the body hangs: STUCK on the rungs, keys
		// neutral.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.STUCK, step(walker));
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aClimbJumpThatNeedsSprintIsStuckHangingForABodyThatCannotSprint() {
		// Case 3: a body that cannot sprint refuses a three-out climb jump at FASTEST.
		climbColumn();
		body.canSprint = false;
		var walker = hangingWalker(Pace.FASTEST, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.STUCK, step(walker));
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aCappedClimbJumpIsStuckHangingAtWalkingPace() {
		// Case 3: a ceiling at (0,3,1) caps the two-out leap's arc, hanging at WALK.
		climbColumn();
		blocked.add("0 3 1");
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 2), Set.of(1)));
		try {
			assertEquals(WalkStatus.STUCK, step(walker));
			assertEquals(NEUTRAL, body.applied());
		} finally {
			blocked.clear();
		}
	}

	@Test
	void aClimbJumpLandingOneLevelLowerIsPressedAndArrivedOnTheGround() {
		// Case 4: (0,1,0) to (0,0,2): the press is immediate, not repeated in the air,
		// and the landing is reached only once grounded.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 0, 2), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "not pressed off the rungs");
		body.at(0.5, 0.9, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "re-pressed in the air");
		body.onGround = true;
		body.at(0.5, 0.0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	@Test
	void aHangingBodyPressesNoClimbJumpWhenNotAClimbJumpOrNotOnTheRungs() {
		// Case 5: three negatives, all walked, no jump pressed and no refusal.
		// (a) An unhinted three-out path while hanging is walked, not leaped.
		climbColumn();
		var plain = hangingWalker(Pace.WALK, path(0, 1, 0, 0, 1, 3));
		assertEquals(WalkStatus.WALKING, step(plain));
		assertFalse(movement(body.applied()).contains("jump true"), "an unhinted path jumped");
		// (b) The hinted path, but no column: the body is not on climbable rungs.
		climbable.clear();
		var noColumn = hangingWalker(Pace.WALK, new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(noColumn));
		assertFalse(movement(body.applied()).contains("jump true"), "a climb jump off no column");
		// (c) Feet one level below the take-off cell: the body is not in the column.
		climbColumn();
		body.at(0.5, 0.4, 0.5);
		var below = walker();
		below.setPace(Pace.WALK);
		below.follow(new Parkour(path(0, 1, 0, 0, 1, 3), Set.of(1)));
		assertEquals(WalkStatus.WALKING, step(below));
		assertFalse(movement(body.applied()).contains("jump true"), "a climb jump from one level below");
	}

	@Test
	void aHangingBodyOnAPlainClimbStillPressesNorthAndDoesNotJump() {
		// Case 6, the climb regression: hanging, a plain path straight up the column
		// is climbed as before, forward held into the north face, no jump.
		climbColumn();
		var walker = hangingWalker(Pace.WALK, path(0, 1, 0, 0, 2, 0));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(180, Math.abs(yaw(movement(body.applied()))), 0.01, "not pressing north");
		assertFalse(movement(body.applied()).contains("jump true"), "a plain climb jumped");
	}

	// Story 7.16 B6a: a parkour hop onto a post cell lands in the band beside the
	// post, on the take-off's side (Package A6 banded the search's landings the
	// same way): its run-up seam, jump tick and air heading aim the band's middle,
	// the landing is only reached and arrived at with the body in the band, and
	// the strip walk handed on from it stays on that side. A walking body still
	// stops, STUCK, on the take-off of a hop it cannot make.

	/**
	 * The middle of the {@link #PANE_NS} band facing the take-off, in cell 3: A6's
	 * side.
	 */
	private static final double PANE_BAND = 3 + PANE_GAP_MINUS;

	/**
	 * The Secretariat's window, flat and aimed: a pane strip of two cells along z
	 * at x 3 (feet and head), the floor under x 0 to 4, and a path that hops the
	 * 2-block straight leap onto the strip's first cell, then walks along it to the
	 * open end. Both sides of the panes are free, so only the hop's band rule can
	 * aim the landing on the take-off's.
	 */
	private void windowStrip() {
		floor(0, -1, 4, 2);
		for (int z = 0; z <= 1; z++) {
			posts.put("3 0 " + z, PANE_NS);
			posts.put("3 1 " + z, PANE_NS);
		}
	}

	@Test
	void aStraightHopOntoAPostCellIsAimedIntoTheBandFacingItsTakeOff() {
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		// On the take-off: lined up on the seam, which the band's aim still runs
		// straight along x.
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(-90f, yaw(movement(body.applied())), 1e-3, "not lined on the hop's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		// On the seam: the jump.
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(-90f, true, true, movement(body.applied()));
		// In the air: the heading flies to the band's middle, not the cell's centre
		// (which the walk's +1 side would have aimed at instead).
		body.onGround = false;
		body.at(2.2, 0.3, 0.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// Landed in the band: reached, and the strip's own point keeps the body along
		// the panes' take-off side, never past them.
		body.onGround = true;
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a landing in its band was not reached");
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3,
				"the walk handed on from the landing crossed the panes");
		// Past the last pane's end: the hole aims too, and the body walks into it.
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 2.5), yaw(movement(body.applied())), 1e-3,
				"the strip's far end was not aimed on the hop's side");
	}

	@Test
	void aHopLandingIsOnlyReachedAndArrivedAtInsideItsBand() {
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = true;
		// On the landing cell but past the pane, on its +X side (x 3.9 clears the
		// pane's box at 3.4375..3.5625, unlike x 3.5 which sits inside it - an
		// unreachable state): east of the band, so not in it, not reached. The heading
		// pulls the body back across the pane into the band.
		body.at(3.9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane reached the landing");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3,
				"a body past the pane was not pulled back into the band");
		// In the band it is reached, and the strip carries the body along it.
		body.at(PANE_BAND, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a landing in its band was not reached");
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the strip's second cell in its band was not reached");
		// The last point: standing in its cell east of the pane's box is not arrival.
		body.at(3.9, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the band arrived");
		// And in the band it is.
		body.at(PANE_BAND, 0, 2.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	@Test
	void aDiagonalHopOntoAPostCellLinesAndFliesIntoTheBandFacingItsTakeOff() {
		// The (2,1) hop onto the strip's second cell: the band runs across the flight's
		// x, so the seam and the air heading aim the band's middle at (2.94375, 1.5),
		// not the cell's centre at (3.5, 1.5).
		floor(0, -1, 4, 3);
		posts.put("3 0 1", PANE_NS);
		posts.put("3 1 1", PANE_NS);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 1), Set.of(2)));
		double vx = PANE_BAND - 1.5;
		double vz = 1.5 - 0.5;
		double vl = Math.hypot(vx, vz);
		var seam = new double[]{1.5 + PathWalker.GAP_TAKEOFF * vx / vl, 0.5 + PathWalker.GAP_TAKEOFF * vz / vl};
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(headingFrom(1.5, 0.5, seam[0], seam[1]), yaw(movement(body.applied())), 1e-3,
				"the run-up missed the seam on the band's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the band's seam");
		// The cell centre's old seam is not on this line: the body there is still
		// lining up, short of the new seam.
		double cl = Math.hypot(2, 1);
		body.at(1.5 + PathWalker.GAP_TAKEOFF * 2 / cl, 0, 0.5 + PathWalker.GAP_TAKEOFF * 1 / cl);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped off the cell centre's seam");
		body.at(seam[0], 0, seam[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the band's seam did not jump");
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.4, 0.4, 1.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// The landing is the path's last point: stood in the cell but past the pane, it
		// does not arrive; in the band it does.
		body.onGround = true;
		body.at(3.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane arrived");
		body.at(PANE_BAND, 0, 1.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	@Test
	void aHopOntoAPostCellTooWideForItsPaceIsStuckOnTheTakeOffAtWalkingPace() {
		// The refusal of B4 reads the hop, not its landing: a (2,2) diagonal onto a
		// pane cell needs sprint, and a walking body stops, neutral, on its take-off.
		floor(0, -1, 4, 3);
		posts.put("3 0 2", PANE_NS);
		posts.put("3 1 2", PANE_NS);
		var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a walking body took a wide hop onto a post cell");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aDiagonalHopOntoAZsPostCellBandsAcrossZWhereTheFlightDominates() {
		// The window's diagonal as the IT builds it: 2 cells along z, 1 along x, onto
		// a {@link #PANE_EW} strip thin across z. A6 asks the band on the flight's
		// dominant axis, so the landing flies to z 2.94375 (the band's middle, on the
		// take-off's side) with x at the cell's centre - a band across x would be the
		// lesser axis, which is not what the search banded.
		floor(0, -1, 3, 4);
		posts.put("2 0 3", PANE_EW);
		posts.put("2 1 3", PANE_EW);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 1, 2, 0, 3), Set.of(2)));
		double band = 3 + PANE_GAP_MINUS;
		double vx = 2.5 - 1.5;
		double vz = band - 1.5;
		double vl = Math.hypot(vx, vz);
		var seam = new double[]{1.5 + PathWalker.GAP_TAKEOFF * vx / vl, 1.5 + PathWalker.GAP_TAKEOFF * vz / vl};
		body.at(1.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(headingFrom(1.5, 1.5, seam[0], seam[1]), yaw(movement(body.applied())), 1e-3,
				"the run-up missed the seam on the z band's line");
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the band's seam");
		body.at(seam[0], 0, seam[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the band's seam did not jump");
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.0, 0.4, 2.4);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(2.5, band), yaw(movement(body.applied())), 1e-3, "the air heading missed the band");
		// In the cell but past the pane (z 3.5): not arrived. In the band: arrived.
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the pane arrived");
		body.at(2.5, 0, band);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the landing's band did not arrive");
	}

	// Story 7.16 W6 (review triage): a search started on the take-off can land
	// while the body flies the hop. Adopting it there resumes the new path at the
	// point nearest the body, which past the hop's midpoint lies beyond its
	// landing: the landing is never asked for, and the neo swing and the band or
	// leaf aim it flies are dropped with it. The waited result is adopted on the
	// first grounded tick, the window noSearchStartsInTheAirOverAGap pins for a
	// search to start in.

	@Test
	void aSearchThatLandsInTheAirOverAHopWaitsForTheLanding() {
		// B3's case 1: the neo (0,0,2) to (2,0,3) round the pillar (1,0,2), its
		// side column (1,0,3) open.
		solid.add("1 0 2");
		var hop = new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3));
		// What the search finds for a goal moved north of the landing: round the
		// wall through the side column, which mid-flight reads nearer than the
		// landing, and which carries no hop of its own to swing.
		var around = path(0, 0, 2, 0, 0, 3, 1, 0, 3, 2, 0, 3, 2, 0, 4);
		var finder = new ManualFinder();
		var walker = walker();
		walker.setPace(Pace.WALK);
		body.at(0.5, 0, 1.5);
		walker.walkTo(new Location(world, 2.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(hop);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Grounded on the take-off: a goal 2 blocks away searches again.
		walker.walkTo(new Location(world, 2.5, 0, 5.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "no search from the take-off");
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam pressed no jump");
		// In the air, past the hop's midpoint: the search that landed waits, and the
		// heading still swings for the side column.
		body.onGround = false;
		body.at(1.20, 0.5, 2.90);
		finder.searches.getLast().complete(around);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(hop, walker.getPath(), "a path landed in the air over the hop was adopted");
		var side = movement(body.applied());
		assertHopKeys(headingFrom(1.20, 2.90, 1.5, 3.5), false, false, side);
		assertEquals(-26.565, yaw(side), 0.01, "the neo swing was dropped mid-flight");
		// Past the pillar's face: the same hop, aimed at its landing again.
		body.at(1.80, 0.5, 3.40);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(hop, walker.getPath(), "a path landed in the air over the hop was adopted");
		assertHopKeys(headingFrom(1.80, 3.40, 2.5, 3.5), false, false, movement(body.applied()));
		// Landed on the landing: the waited path is adopted there, and resumed
		// after the point nearest the body, (2,0,3).
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(around, walker.getPath(), "the waited path was not adopted on landing");
		assertEquals(0f, yaw(movement(body.applied())), 0.01, "the new path did not resume on (2,0,4)");
		body.at(2.5, 0, 4.5);
		assertEquals(WalkStatus.ARRIVED, step(walker));
	}

	// Story 7.16 Package C (review W4): a parkour hop's landing is banded on the
	// take-off's side, judged on the landing alone. A block beside the strip's
	// next cell must neither flip the landing to the posts' far side (which would
	// fly the body through them) nor leave it unaimed; and where the landing
	// itself has no take-off-side band, the hop is refused STUCK on the take-off.

	@Test
	void aHopLandingKeepsItsBandWhenTheNextStripsSideCellIsBlocked() {
		// Review W4: {@code (2 0 1)} is the side cell of the walk that follows the
		// hop ({@code (3 0 1)}), not of the landing. A6 measured the landing's band
		// off the landing's own cells, so blocking that neighbour must leave the
		// landing aimed on its take-off's side; the old fold-both-ends rule would
		// instead drop the near band (the neighbour failed it) and aim the landing
		// past the panes.
		windowStrip();
		blocked.add("2 0 1");
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		body.at(1.5 + PathWalker.GAP_TAKEOFF, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "no jump on the band's seam");
		body.onGround = false;
		body.at(2.2, 0.3, 0.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(movement(body.applied())), 1e-3,
				"a block beside the next strip cell flipped the landing past the panes");
	}

	@Test
	void aHopOntoAPostCellUnbandableOnItsTakeOffSideIsRefusedStuck() {
		// Review W4: {@code (2 0 0)} is the landing's own take-off-side cell, so no
		// band fits on the side the hop came from - an aim would stand the body
		// inside the pane. The walker marks the hop unflyable and stops, neutral, on
		// the take-off rather than falling back to the posts' far side and flying
		// through them.
		windowStrip();
		blocked.add("2 0 0");
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.STUCK, step(walker), "a body flew a hop onto a post cell it could not band beside");
		assertEquals(NEUTRAL, body.applied());
	}

	// Story 7.16 B6b: the arc of a hop onto a leaf's plate flies further
	// than the plate is wide, and the shaft behind the leaf catches
	// nothing, so the flight brakes itself. The room left to the plate's
	// aim is read against the body's own step of the last tick: the
	// forward key gives way to the backward one, and to neither once the
	// body stops gaining. A braking hop keeps the heading of its line,
	// which is the direction it flew. The brake belongs to a plate
	// landing alone: a landing the ground holds, or a leaf nailed along
	// the flight instead of across it, is flown whole; and the band still
	// decides the arrival, so a body carried past the plate is walked
	// back into it.

	/**
	 * The aim of the plate of a leaf in the cell at {@code z}, for a hop running
	 * across z: the middle of the band of centres whose box still overlaps that
	 * plate.
	 */
	private static double plateAim(int z) {
		return z + 3 / 32.0;
	}

	@Test
	void aHopOntoStairsBrakesForTheirHighestTopAsTheSearchCounts() {
		for (double low : new double[]{1, 0.5}) {
			floor(0, 0, 0, 0);
			solid.add("0 -1 3");
			floors.put("0 -1 3", new Reading(Kind.FLOOR, low, 1, 0));
			var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
			body.onGround = true;
			body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
			step(walker);
			body.onGround = false;
			body.at(0.5, 0.2522, 2.42);
			step(walker);
			body.at(0.5, 0.1768, 2.7);
			step(walker);
			var flying = movement(body.applied());
			assertTrue(flying.contains("forward true"),
					"braked over a floor " + low + " high at its lowest: " + flying);
		}
	}

	/**
	 * A hop from (0, 0, 0) over two void cells onto the plate of the leaf at (0,
	 * -1, 3), at {@code pace}.
	 */
	private PathWalker plateHopWalker(Pace pace) {
		floor(0, 0, 0, 0);
		leaf(0, -1, 3, BlockModel.NORTH);
		return hopWalker(pace, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
	}

	@Test
	void aHopOntoALeafPlateBrakesItsArcIntoTheBand() {
		var walker = plateHopWalker(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The take-off aims the plate's band, not its cell's centre, and holds forward.
		assertHopKeys(yawToAim(0.5, plateAim(3)), false, true, movement(body.applied()));
		// The seam: the jump, the forward key still held.
		body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, plateAim(3)), true, true, movement(body.applied()));
		// The flight's first ticks: the plate is further off than a
		// braking arc covers at the body's own speed, so the hop
		// flies whole.
		body.onGround = false;
		body.at(0.5, 0.4, 1.1);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, plateAim(3)), false, true, movement(body.applied()));
		// A step of 0.29 against a room of 0.79: three of them are
		// left to the aim, which is a braking arc, so the air gives
		// the forward key for the backward one.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertTrue(braking.contains("backward true"), "the arc did not brake: " + braking);
		assertFalse(braking.contains("jump true"), "a braking hop jumped again: " + braking);
		assertTrue(braking.contains("sprint true"), "the brake took the sprint off: " + braking);
		// The step no longer gains on the plate: both keys give way
		// and the body falls the rest of the way onto it, with
		// nothing left to slide it off the far edge.
		body.at(0.5, 1.2, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var gliding = movement(body.applied());
		assertFalse(gliding.contains("forward true"), "a gliding hop held forward: " + gliding);
		assertFalse(gliding.contains("backward true"), "the brake did not give way: " + gliding);
		// A gliding body creeps forward as it falls; the brake
		// stays given up rather than rocking the flight between
		// the two keys.
		body.at(0.5, 0.9, 2.34);
		assertEquals(WalkStatus.WALKING, step(walker));
		var creeping = movement(body.applied());
		assertFalse(creeping.contains("forward true"), "the creep steered the body forward: " + creeping);
		assertFalse(creeping.contains("backward true"), "the creep re-armed the brake: " + creeping);
		// Landed past the plate's far edge - the band ends at
		// 3.4375 - the body has overshot the leaf: the walk is not
		// arrived, the ground holds no brake, and the heading
		// pulls it back across the plate.
		body.onGround = true;
		body.at(0.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body past the plate arrived");
		var pulled = movement(body.applied());
		assertFalse(pulled.contains("backward true"), "a grounded walk held the brake: " + pulled);
		assertEquals(180, Math.abs(yaw(pulled)), 0.01, "overshooting the plate did not pull back: " + pulled);
		// In the band, and only there, the hop is arrived at - and its keys given up.
		body.at(0.5, 0, plateAim(3) + 0.06);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the plate's band did not arrive");
		assertEquals(NEUTRAL, body.applied());
	}

	@Test
	void aBrakingHopKeepsTheHeadingOfItsLine() {
		// The (1, 2) diagonal onto the plate of the leaf at (1, -1,
		// 2): the body is off its line, as a braking flight is, so
		// the aim's heading would turn across the plate - and the
		// backward key, held along that heading, would drive the
		// body forward, past its far edge. The brake answers with
		// the line it flew instead.
		floor(0, 0, 0, 0);
		leaf(1, -1, 2, BlockModel.NORTH);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 2), Set.of(1)));
		// The line from the take-off's centre to the aim, which a tick of the sprint's
		// flight travels 0.287 of, 0.243 along z.
		double line = headingFrom(0.5, 0.5, 1.5, plateAim(2));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.67, 0, 0.77);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the diagonal's seam did not jump");
		body.onGround = false;
		body.at(0.82, 0.4, 1.01);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(1.5, plateAim(2)), false, true, movement(body.applied()));
		body.at(1.08, 0.8, 1.25);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(1.5, plateAim(2)), false, true, movement(body.applied()));
		// A step of 0.24 left, 0.60 of them to the aim: braking,
		// and along the line rather than the aim, which would turn
		// the body about as it came level with it.
		body.at(1.25, 1.0, 1.49);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertTrue(braking.contains("backward true"), "the diagonal did not brake: " + braking);
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertEquals(line, yaw(braking), 0.01, "the brake left the hop's line: " + braking);
		assertNotEquals(yawToAim(1.5, plateAim(2)), yaw(braking), 0.01, "the brake kept the aim's turning heading");
	}

	@Test
	void aRunUpAcrossThePlateWaitsForItsLineUp() {
		// Story 7.23's hedge, unit-sized: the plate of the leaf at (0, -1, 1) is
		// nailed to the east, its band ending at x 0.5625, and the body crosses the
		// take-off's seam running west at 0.284 a tick. Times HOP_BRAKE that is 0.88,
		// over the 0.55 left to the band's edge plus the carry's 0.05: the jump waits
		// and the body steers back at its seam.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double ux = (ax - 1.5) / l, uz = (az - 0.5) / l, qx = -uz, qz = ux;
		body.at(1.5, 0, 0.5);
		step(walker);
		// 0.28 past the centre, 0.05 off the line: short of the seam, no press.
		body.at(1.5 + 0.28 * ux - 0.05 * qx, 0, 0.5 + 0.28 * uz - 0.05 * qz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped short of itself");
		// Past the seam and close enough to the line to press, but crossing west at
		// 0.284: the jump waits, forward held, the heading back at the seam the body
		// has just overrun.
		double px = 1.5 + 0.55 * ux + 0.12 * qx, pz = 0.5 + 0.55 * uz + 0.12 * qz;
		body.at(px, 0, pz);
		assertEquals(WalkStatus.WALKING, step(walker));
		var waiting = movement(body.applied());
		assertFalse(waiting.contains("jump true"), "a run-up across the plate pressed its seam");
		assertTrue(waiting.contains("forward true"), "the waiting run-up gave up its keys: " + waiting);
		assertEquals(headingFrom(px, pz, 1.5 + 0.3 * ux, 0.5 + 0.3 * uz), yaw(waiting), 0.01,
				"the wait did not line up on the seam: " + waiting);
	}

	@Test
	void anAlignedRunUpPressesThePlateSeamUnchanged() {
		// The course of aRunUpAcrossThePlateWaitsForItsLineUp, run along the hop's
		// line: the step crosses the plate at 0.12 only, which its brake stops well
		// inside the band, and the jump comes on the seam, aimed at the landing.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double ux = (ax - 1.5) / l, uz = (az - 0.5) / l;
		body.at(1.5, 0, 0.5);
		step(walker);
		body.at(1.5 + 0.27 * ux, 0, 0.5 + 0.27 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "an aligned run-up jumped short of the seam");
		body.at(1.5 + 0.51 * ux, 0, 0.5 + 0.51 * uz);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "an aligned run-up waited at the seam: " + pressing);
		assertEquals(yawToAim(ax, az), yaw(pressing), 0.01, "the press left the landing's aim: " + pressing);
	}

	@Test
	void aRunUpAcrossThePlateJumpsOnceItsStepIsShed() {
		// The course of aRunUpAcrossThePlateWaitsForItsLineUp, mirrored onto z and
		// run toward the higher side: the plate of the leaf at (1, -1, 1) is nailed
		// to the north, its band ending at z 1.4375.
		floor(0, 0, 0, 0);
		leaf(1, -1, 1, BlockModel.NORTH);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 1), Set.of(1)));
		double ax = 1.5, az = plateAim(1);
		double l = Math.hypot(ax - 0.5, az - 0.5);
		double ux = (ax - 0.5) / l, uz = (az - 0.5) / l, qx = -uz, qz = ux;
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5 + 0.28 * ux - 0.05 * qx, 0, 0.5 + 0.28 * uz - 0.05 * qz);
		assertEquals(WalkStatus.WALKING, step(walker));
		double px = 0.5 + 0.55 * ux + 0.12 * qx, pz = 0.5 + 0.55 * uz + 0.12 * qz;
		body.at(px, 0, pz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "a run-up across the plate pressed its seam");
		// Steered back, the body now crosses at 0.02 a tick: the jump comes.
		body.at(px, 0, pz + 0.02);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "the seam stayed held once the step was shed: " + pressing);
		assertEquals(headingFrom(px, pz + 0.02, ax, az), yaw(pressing), 0.01,
				"the press left the landing's aim: " + pressing);
	}

	@Test
	void aPathAdoptedPastThePlateSeamWaitsForAStepToRead() {
		// A path adopted with the body already on the seam: no step of it is known
		// yet, so the jump waits the one tick that reads it.
		floor(1, 0, 1, 0);
		leaf(0, -1, 1, BlockModel.EAST);
		double ax = 0.90625, az = 1.5;
		double l = Math.hypot(ax - 1.5, az - 0.5);
		double sx = 1.5 + 0.4 * (ax - 1.5) / l, sz = 0.5 + 0.4 * (az - 0.5) / l;
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(1, 0, 0, 0, 0, 1), Set.of(1)));
		body.at(sx, 0, sz);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped on a step it never read");
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam stayed held once the step was read");
	}

	@Test
	void aClippedPlateGatesOnItsOwnEdge() {
		// W1's clipped plate: the block beside it holds the aim at 1.36875 off the
		// panel's face at 1.0, but the panel stays where it was - the band's far
		// edge is still plateLo's 0.75. A seam tick crossing at 0.355 bleeds 1.10
		// over the brake's room, inside the 1.31 the plate's edge and the band's
		// carry leave: pressed. Deriving the edge from the clipped aim instead
		// finds 0.975, reads the flight as out of reach, and would hold the seam
		// onto a plate the body is meant to land on.
		solid.add("1 -1 1");
		leaf(1, -1, 0, BlockModel.WEST);
		solid.add("0 0 0");
		partial("0 1 0", WEAR);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(2, 0, 1, 1, 0, 0), Set.of(1)));
		body.at(2.5, 0, 1.5);
		step(walker);
		// Short of the seam.
		body.at(2.365, 0, 1.327);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the seam jumped short of itself");
		// Past the seam on the line, crossing west at 0.355: a burst-sized step,
		// bled 3.1 times, still short of the plate's edge and its carry.
		body.at(2.01, 0, 1.067);
		assertEquals(WalkStatus.WALKING, step(walker));
		var pressing = movement(body.applied());
		assertTrue(pressing.contains("jump true"), "the gate answered the clipped aim, not the plate: " + pressing);
		assertEquals(yawToAim(1.36875, 0.5), yaw(pressing), 0.01, "the press left the landing's aim: " + pressing);
	}

	@Test
	void aLeafNailedAlongTheFlightIsFlownWhole() {
		// Story 7.16's pond: the leaf stands against the side of the
		// cell the body walks onto, so its plate is thin along x
		// while the hop runs across z. Flying at it overshoots
		// nothing of the aim, and the flight keeps its keys.
		floor(0, 0, 0, 0);
		leaf(0, -1, 2, BlockModel.WEST);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 2), Set.of(1)));
		body.at(0.5, 0, 0.5);
		step(walker);
		// The plate's own aim, x 0.09375, is what the line runs to:
		// the seam sits on it.
		body.at(0.436, 0, 0.814);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		// The body is on the plate's band and within a braking room
		// of it, along an axis the flight does not travel: the hop
		// holds its arc.
		body.at(0.2, 0.9, 2.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.09375, 2.5), false, true, movement(body.applied()));
		body.at(0.12, 0.5, 2.35);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.09375, 2.5), false, true, movement(body.applied()));
	}

	@Test
	void aHopTheGroundHoldsIsFlownWhole() {
		// A landing the floor holds on its own is no plate: its arc
		// is the one Story 7.4 measured, and nothing about it is
		// braked for width. The floor goes on past it: since Story
		// 7.25 a landing with air behind it is braked for.
		floor(0, 0, 0, 0);
		floor(0, 3, 0, 4);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
		body.at(0.5, 0, 0.5);
		step(walker);
		body.at(0.5, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		body.at(0.5, 0.9, 2.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), false, true, movement(body.applied()));
		body.at(0.5, 0.4, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aBodyTooSlowForItsLeapRunsOnOverItsTakeOff() {
		// Story 7.30: it turned on its take-off. The leap from its seam would come
		// down 0.2 short, the one a tick later lands.
		floor(0, 0, 0, 0);
		floor(0, 4, 0, 5);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 0.78);
		step(walker);
		body.at(0.5, 0, 0.81);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
		body.at(0.5, 0, 0.954);
		step(walker);
		assertHopKeys(0, true, true, movement(body.applied()));
	}

	@Test
	void aSlowBodyRunsOnForTheHighestTopOfStairs() {
		floor(0, 0, 0, 0);
		solid.add("0 -1 4");
		floors.put("0 -1 4", new Reading(Kind.FLOOR, 0.5, 1, 0));
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 0.78);
		step(walker);
		body.at(0.5, 0, 0.81);
		step(walker);
		assertHopKeys(0, false, true, movement(body.applied()));
	}

	@Test
	void aBodyWithNoFloorLeftToRunOnLeaps() {
		floor(0, 0, 0, 0);
		floor(0, 4, 0, 5);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 4), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 1.17);
		step(walker);
		body.at(0.5, 0, 1.18);
		step(walker);
		assertHopKeys(0, true, true, movement(body.applied()));
	}

	@Test
	void aBodyOffItsRowLinesUpWhereABlockStandsBesideTheGap() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 3);
		for (boolean blocked : List.of(false, true)) {
			if (blocked) {
				solid.add("1 0 1");
			}
			var walker = hopWalker(Pace.WALK, new Parkour(path(0, 0, 0, 0, 0, 2), Set.of()));
			body.onGround = true;
			body.at(0.8, 0, 0.6);
			step(walker);
			body.at(0.8, 0, 0.81);
			step(walker);
			assertHopKeys(blocked ? headingFrom(0.8, 0.81, 0.5, 0.8) : headingFrom(0.8, 0.81, 0.5, 2.5), !blocked,
					false, movement(body.applied()));
		}
	}

	/** Flies a sprint's leap from its press, 0.7 past the take-off, at z 0.5. */
	private boolean brakesOnALandingAt(int z) {
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, z), Set.of(1)));
		body.onGround = true;
		body.at(0.5, 0, 1.2);
		step(walker);
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		boolean brakes = false;
		double at = 1.2;
		double stride = 0.48;
		double y = 0;
		for (double rise = 0.42; y + rise > 0; rise = (rise - 0.08) * 0.98) {
			at += stride;
			y += rise;
			body.at(0.5, y, at);
			step(walker);
			var keys = movement(body.applied());
			boolean back = keys.contains("backward true");
			assertNotEquals(back, keys.contains("forward true"), "neither or both keys: " + keys);
			assertTrue(!back || keys.contains("heading 0.0"), "brakes off the hop's line: " + keys);
			brakes |= back;
			stride = stride * (rise == 0.42 ? 0.546 : 0.91)
					+ (back ? -0.0196 : keys.contains("heading 0.0") ? 0.0255 : -0.0255);
		}
		// Where it coasts to, from the landing's centre: its box leaves the block at
		// 0.8.
		assertTrue(!brakes || Math.abs(at + stride * 2 - z - 0.5) < 0.8, "braked to " + at + ", step " + stride);
		return brakes;
	}

	@Test
	void aSprintOntoOneBlockWithAirBehindItBrakes() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 2);
		assertTrue(brakesOnALandingAt(2));
	}

	@Test
	void aHopIsNotBrakedWhereSomethingPastTheLandingCatchesTheBody() {
		floor(0, 0, 0, 0);
		floor(0, 2, 0, 3);
		assertFalse(brakesOnALandingAt(2), "a floor");
		solid.remove("0 -1 3");
		solid.add("0 -2 3");
		assertFalse(brakesOnALandingAt(2), "a floor one step down");
		solid.remove("0 -2 3");
		solid.add("0 1 3");
		assertFalse(brakesOnALandingAt(2), "a wall");
		solid.remove("0 1 3");
		solid.add("0 -3 3");
		assertTrue(brakesOnALandingAt(2), "a floor too low to step back from");
	}

	@Test
	void aHopThatComesDownShortOfTheLandingsCentreIsNotBraked() {
		floor(0, 0, 0, 0);
		floor(0, 5, 0, 5);
		assertFalse(brakesOnALandingAt(5));
	}

	// Story 7.16's review W5: the plate a hop leaves from. A panel nailed to the
	// edge the body came in at loses the floor {@code
	// ParkourReach.NEAR_TAKE_OFF_BACK}
	// before the block's far edge does, so the seam is drawn inside the plate's
	// band - {@code ParkourReachIT}'s W5M runs press the jump at 0.38 to 0.49 of
	// the cell where a block leaves at its 0.8 - and a panel nailed along the line
	// a straight hop runs holds the seam but narrows the band across it, so the
	// heading keeps the band to the seam instead of turning for the landing.

	@Test
	void aHopOffANearLeafPlateJumpsInsideThePlate() {
		// The plate stands against the edge the body entered the cell from: its
		// far edge, 0.1875 into the cell, is where the block's floor ends. The
		// seam sits back by a stride of that last centre still on the panel, so
		// a body at the cell's own centre is past it and leaps; the plain seam
		// would have it walk on 0.3 further, onto the box's last overlap.
		leaf(0, -1, 0, BlockModel.NORTH);
		floor(0, 3, 0, 3);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
		body.onGround = true;
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(yawToAim(0.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aStraightHopOffASideLeafPlateHoldsItsBandToTheSeam() {
		// The panel runs along the hop: the seam stays the block's, but the band
		// across the line is the plate's own. A body off its middle turns for the
		// landing's centre, and that turn slides the box off the panel before the
		// seam is met; the heading holds the band straight instead, and the jump
		// comes on the plain seam.
		leaf(0, -1, 0, BlockModel.WEST);
		floor(0, 3, 0, 3);
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 3), Set.of(1)));
		body.onGround = true;
		body.applied();
		body.at(0.42, 0, 0.4);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lined = movement(body.applied());
		assertFalse(lined.contains("jump true"), "a side plate jumped off its seam: " + lined);
		assertEquals(yawToAim(plateAim(0), 1.4), yaw(lined), 1e-3,
				"the side plate turned for the landing off its band: " + lined);
		body.at(0.42, 0, 0.8);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the side plate's seam did not jump");
	}

	// Story 7.16 W2 and W3 (review triage): the take-off predicates. A hop counts
	// as
	// taken only where its swing came down - the neo's own side column, with the
	// body's
	// box clear of the take-off block - and a grounded body stands on the block it
	// leaps
	// from only while its box still meets it, so a run-up that skips the seam's
	// window
	// jumps, and a body carried onto its landing walks instead of jumping again.

	/**
	 * The neo of B3's case 1 walked at a sprinting pace: the (2,1) hop (0,0,2) to
	 * (2,0,3) round the pillar (1,0,2), whose side column (1,0,3) is open.
	 */
	private PathWalker neoHopWalker(Pace pace) {
		solid.add("1 0 2");
		return hopWalker(pace, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
	}

	/**
	 * Walks {@code walker} up to the take-off of the (0,0,2) to (2,0,3) hop, the
	 * cursor on its landing.
	 */
	private void runUpNeoHop(PathWalker walker) {
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped off the take-off's centre");
	}

	@Test
	void aSprintStepPastTheTakeOffsEdgeStillJumpsTheHop() {
		// Review W2: a sprint's step is 0.28 block a tick, so the centre can leave the
		// take-off's cell - here 0.54 block along the leap's line, a whole cell over on
		// the
		// run axis - while the body's box still rests on the take-off's edge. It has
		// taken
		// no hop: the cell past a plain diagonal hop's take-off is the void it leaps,
		// and
		// the seam it stands on jumps it.
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		// 0.05 block into the next cell on the run axis, 0.1 on the hop's: the box
		// spans
		// x 0.75 to 1.35, still on the take-off block.
		body.at(1.05, 0, 2.6);
		assertEquals(WalkStatus.WALKING, step(walker), "past the take-off's edge refused the hop");
		assertHopKeys(headingFrom(1.05, 2.6, 2.5, 3.5), true, true, movement(body.applied()));
	}

	@Test
	void aBodySetBackIntoTheRunUpCellLinesUpAgainInsteadOfCommitting() {
		// Review W2: the centre's cell is no measure of a hop taken. A body set back
		// (or
		// re-planned) into the cell the run-up came through stands on the take-off's
		// level in a cell that is neither its side column nor the void: it is lined on
		// the seam again, not handed the landing's heading to walk off the edge with.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var on = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(0.5, 1.5, on[0], on[1]), false, true, movement(body.applied()));
	}

	@Test
	void aNeoSwingIsCommittedOnlyWhereTheSwingEnds() {
		// Story 7.16 B3b, the commit W2 narrows: the hop is taken only where its swing
		// comes down - the side column's own ground with the body's box past the plane
		// the
		// pillar stands on. A centre that has crossed into the column while the swing
		// is
		// short of that is still on the run-up: the seam it cannot reach is aimed at,
		// and
		// the landing's heading is not handed it to walk off the take-off with. Once
		// the
		// swing ends there is no seam left: the landing is aimed at and walked, no
		// jump.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		// The centre 0.1 into the side column's cell along the run, 0.2 into it along
		// the
		// swing: 0.7 past the take-off's centre where the swing ends at 0.8, its box
		// from x
		// 0.8 to 1.4 still against the pillar. The line-up holds it there.
		body.at(1.1, 0, 3.2);
		assertEquals(WalkStatus.WALKING, step(walker), "the hop was committed inside the pillar");
		var on = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(1.1, 3.2, on[0], on[1]), false, true, movement(body.applied()));
		// The swing's end: the column's centre, the box clear of the pillar's plane,
		// and
		// the landing ahead is walked.
		body.at(1.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(1.5, 3.5, 2.5, 3.5), false, true, movement(body.applied()));
	}

	@Test
	void aNeoRunUpAgainstItsPillarJumpsFromTheFaceAndNotFromClearOfIt() {
		// Review W2's pin of the neo run-up: a walking seam is unreachable inside the
		// pillar, so the sprinted neo jumps off the wall's face itself (B3b). Short of
		// the face the body is still lining up, and the jump stays unpressed.
		var walker = neoHopWalker(Pace.FASTEST);
		runUpNeoHop(walker);
		// A quarter block along the hop's line, from the take-off's centre: the body's
		// box
		// reaches x 1.02, past the pillar's west face, so the face it met bounds the
		// run-up and the sprinted neo is jumped from there.
		var on = seam(0, 2, 2, 3, 0.25);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertHopKeys(headingFrom(on[0], on[1], 2.5, 3.5), true, true, movement(body.applied()));
		// The same line a hair back: the box reaches x 0.9, clear of the face by the
		// contact it is read with. Nothing has been met, the run-up holds and aims the
		// seam the walking pace would leap from.
		var off = seam(0, 2, 2, 3, 0.1118);
		body.at(off[0], 0, off[1]);
		assertEquals(WalkStatus.WALKING, step(walker));
		var lines = movement(body.applied());
		assertFalse(lines.contains("jump true"), "jumped clear of the pillar's face");
		var seamPoint = seam(0, 2, 2, 3, PathWalker.GAP_TAKEOFF);
		assertHopKeys(headingFrom(off[0], off[1], seamPoint[0], seamPoint[1]), false, true, lines);
	}

	@Test
	void aBodyGroundedOnItsLandingWalksIntoItsBandAndNeverJumpsAgain() {
		// Review W3: for a straight leap, standing on the take-off's level was the
		// whole
		// test, and the flight's own landing passes it - the leap is 2 blocks, the seam
		// 0.3. A body set down east of the panes (x 3.9 clears their box at 3.4375 to
		// 3.5625), or short of the band's near edge on the floor of the leap, walks
		// into
		// the band instead of sprint-jumping back toward the void column.
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped short of the seam");
		body.onGround = true;
		body.at(3.9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var east = movement(body.applied());
		assertFalse(east.contains("jump true"), "the landing pressed the jump again");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(east), 1e-3,
				"the body east of the panes was not pulled into the band");
		// West of the band's near edge (x 2.75), on the floor of the leap: still the
		// landing's own ground, the take-off's box 1.3 behind it.
		body.at(2.7, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		var west = movement(body.applied());
		assertFalse(west.contains("jump true"), "short of the band jumped off the landing");
		assertEquals(yawToAim(PANE_BAND, 0.5), yaw(west), 1e-3, "a body short of the band was not aimed into it");
	}

	@Test
	void aBodyOnTheBandsFarEdgeIsInsideIt() {
		// Review W3: the pane's band ends exactly where the body's box meets the pane,
		// and
		// a body stood on that edge is in it - the landing is reached, and the strip's
		// next
		// point is flown, rather than the body held out of its own landing by rounding.
		windowStrip();
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 0, 3, 0, 1, 3, 0, 2), Set.of(2)));
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.onGround = true;
		// The band's far edge, post.minX less half the body's width, and a hair past
		// it.
		body.at(3 + 7 / 16.0 - BlockModel.BODY_HALF_WIDTH + 1e-9, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawToAim(PANE_BAND, 1.5), yaw(movement(body.applied())), 1e-3,
				"a body on the band's edge did not reach the landing");
	}

	@Test
	void aHungryBodyCarriedOntoALandingItCannotBandWalksIntoItNotStuck() {
		// Review W3: the refusal of a hop the pace cannot make asked only that the body
		// be
		// on the ground, so a hungry body the flight (or a re-plan) set down on the
		// landing
		// outside its band ended STUCK standing on the cell it was aimed at. The
		// take-off
		// it never reached holds no body: it walks back into the band.
		floor(0, -1, 4, 3);
		posts.put("3 0 2", PANE_NS);
		posts.put("3 1 2", PANE_NS);
		var hop = new Parkour(path(0, 0, 0, 1, 0, 0, 3, 0, 2), Set.of(2));
		body.canSprint = false;
		var walker = hopWalker(Pace.FASTEST, hop);
		// Airborne over the take-off: the cursor moves onto the hop out of the body's
		// reach, and the refusal waits for feet on a block.
		body.onGround = false;
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a hungry body was stuck off the take-off");
		// Down on the landing, east of the pane (x 3.9 clears its box) and out of the
		// band: not on the block it leaped from, so walked, not refused.
		body.onGround = true;
		body.at(3.9, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a hungry body was stuck on its landing");
		assertEquals(yawToAim(PANE_BAND, 2.5), yaw(movement(body.applied())), 1e-3,
				"the landing was not aimed into its band");
		// The same body, standing on the take-off's block, is stopped there.
		var onTakeOff = hopWalker(Pace.FASTEST, hop);
		body.at(1.5, 0, 0.5);
		assertEquals(WalkStatus.STUCK, step(onTakeOff), "a hungry body leaped off the take-off");
		assertEquals(NEUTRAL, body.applied());
	}

	// Story 7.17's Package W0: while water stands at the body deeper than the
	// swim threshold (four tenths of the feet-to-eye distance, the cut
	// BotPlayer.jump draws), the walker holds jump, so a bot's held jump
	// (jumpInLiquid) swims the head up instead of tapping it; shallower water,
	// where the key would only bunny-hop the body over a wet floor, holds
	// nothing. The input alone: no pace, cursor, arrival or hint rule reads
	// water yet, a climb, a sneak point, the walk into a climb cell and a hop
	// braking or gliding for a leaf's plate keep their own keys, and a dry body
	// writes exactly what it wrote before.

	@Test
	void aBodyWithItsFeetInWaterHoldsJumpAlongTheWalk() {
		// One-deep source water over the floor: its top stands 8/9 of the cell
		// over feet at 0, past the 0.648 of a 1.62 eye.
		water.add("0 0 0");
		water.add("0 0 1");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "a walking tick in water held no jump");
		// The next driving tick, feet still in water deep enough: held as well.
		body.at(0.5, 0, 1.2);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "the hold lapsed on the next tick");
	}

	@Test
	void aBodyStandingOnAWaterloggedSlabHoldsNothing() {
		// The review finding 1 case: feet sunk into a waterlogged bottom slab,
		// at its cell's 0.5 top, the slab's water standing at 8/9 of the cell.
		// Its 0.389 over the feet is under the 0.648 threshold: a held jump
		// there would be a ground jump every 10 ticks, so nothing is held.
		water.add("0 0 0");
		var walker = walker();
		walker.follow(straight(3));
		body.at(0.5, 0.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a waterlogged slab's cell held jump");
		body.at(0.5, 0.5, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "the hold came back on the next slab tick");
	}

	@Test
	void aBodyInThinFlowingWaterHoldsNothing() {
		// A level-6 stand: its surface at (8 - 6) / 9 = 0.222 of the cell, well
		// under the threshold. Ankle-deep water is walked through dry-footed.
		water.add("0 0 0");
		waterLevels.put("0 0 0", 6);
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "thin flowing water held jump");
	}

	@Test
	void aBodyInWaterTwoCellsDeepHoldsJump() {
		// The feet cell of a two-deep pool: its own water stands full under the
		// cell above it, and the column's top is a 1.889 - past the threshold.
		water.add("0 0 0");
		water.add("0 1 0");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "deep water held no jump");
	}

	@Test
	void aBodyInWaterHoldsJumpThroughAStepAndItsAir() {
		// The walk up the step of aStepIsJumpedFromTheGroundWithinReach, the
		// body's cells wet and the water over its feet two cells deep: the
		// branch's single-tick tap joins a hold that outlives the tap, through
		// the air and onto the step.
		water.add("0 0 0");
		water.add("0 0 1");
		water.add("0 1 1");
		water.add("0 1 2");
		var walker = walker();
		walker.follow(path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3));
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "no jump held on a level tick in water");
		body.at(0.5, 0, 1.5);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "the step's tap was not held");
		// In the air: the branch released its tap, the water keeps the hold.
		body.onGround = false;
		body.at(0.5, 0.4, 1.6);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "the hold lapsed in the air over the step");
		// On the step, its feet cell wet: still held.
		body.onGround = true;
		body.at(0.5, 1, 2.5);
		walker.tick();
		assertEquals(walking(0f, true), movement(body.applied()), "no jump held on the step in water");
	}

	@Test
	void aBodyWithOnlyItsEyeInWaterHoldsJumpToo() {
		// Feet on a block under water that comes up past the eye: the feet cell
		// is dry, the eye cell wet, and its column tops at 1 + 8/9 over the
		// feet, past the threshold. (Feet in air over a water surface is no
		// case: their eye is dry too, above the same surface.)
		floor(0, 0, 0, 0);
		water.add("0 1 0");
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, true), movement(body.applied()), "the eye alone in water held no jump");
	}

	@Test
	void aBodyInWaterHoldsJumpWhileWaitingForTheFirstPath() {
		// Waiting for the first path of a goal writes neutral keys, but a body
		// sunk past the swim threshold keeps its jump up while the search
		// runs. Given up, the stuck finish writes its plain neutral, wet or
		// not.
		water.add("0 0 0");
		var walker = walker(5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), new ManualFinder(), PathRule.ANY);
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck early at tick " + i);
			assertEquals(
					List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
							"sneak false", "sprint false"),
					body.applied(), "the wait held no jump in water, or more than it, at tick " + i);
		}
		assertEquals(WalkStatus.STUCK, walker.tick());
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the hold");
	}

	@Test
	void aBodyOutOfWaterWritesTheKeysItWroteBefore() {
		// The straight walk of cursorAdvancesAndTheBodyArrives, re-asserted: dry
		// cells, the usual keys, nothing held.
		var walker = walker();
		walker.follow(straight(3));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a dry tick held jump");
		body.at(0.5, 0, 1.2);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false), movement(body.applied()), "a dry tick held jump");
	}

	@Test
	void aClimbingBodyInWaterKeepsItsOwnKeys() {
		// The first press of aClimbingBodyHoldsForwardIntoTheFirstPressFace, the
		// column flooded: a climb steers the rungs, and the water forces nothing
		// on top of its keys.
		climbable.add("2 1 0");
		climbable.add("2 2 0");
		climbable.add("2 3 0");
		climbFaces.put("2 1 0", BlockModel.EAST | BlockModel.SOUTH);
		water.add("2 1 0");
		water.add("2 2 0");
		water.add("2 3 0");
		var walker = walker();
		walker.follow(path(2, 1, 0, 2, 2, 0, 2, 3, 0));
		body.onGround = false;
		body.at(2.5, 1.5, 0.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(-90f, false), movement(body.applied()), "the water forced a jump on the rungs");
	}

	@Test
	void aHopBrakingForAPlateInWaterKeepsItsBrake() {
		// The braking flight of aHopOntoALeafPlateBrakesItsArcIntoTheBand, the
		// body sunk in two cells of water on the braking ticks: the brake and
		// the glide it settles into keep their own keys, jump not forced over
		// either.
		water.add("0 0 2");
		water.add("0 1 2");
		var walker = plateHopWalker(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the run-up jumped");
		body.at(0.5, 0, 0.5 + PathWalker.GAP_TAKEOFF);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the seam did not jump");
		body.onGround = false;
		body.at(0.5, 0.4, 1.1);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "the flight jumped again");
		// The braking tick, sunk in water: the arc brakes with its keys alone.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var braking = movement(body.applied());
		assertTrue(braking.contains("backward true"), "the arc did not brake: " + braking);
		assertFalse(braking.contains("forward true"), "a braking hop still held forward: " + braking);
		assertFalse(braking.contains("jump true"), "the water forced a jump into the brake: " + braking);
		// The glide that follows, no longer gaining on the aim, in the same
		// water: no key of its own and no held jump.
		body.at(0.5, 0.9, 2.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		var gliding = movement(body.applied());
		assertFalse(gliding.contains("backward true"), "a gliding hop still braked: " + gliding);
		assertFalse(gliding.contains("forward true"), "a gliding hop held forward: " + gliding);
		assertFalse(gliding.contains("jump true"), "the water forced a jump into the glide: " + gliding);
	}

	@Test
	void aSneakingBodyInWaterKeepsItsOwnKeys() {
		// The run of aHintedPathIsSneakedThroughAtTheFastestPaceWithNoSprintOrJump
		// over a flooded sneak point: the first sneak tick stands in two cells
		// of water, and the sneak point keeps its released jump.
		var walker = walker();
		walker.follow(new Hinted(straight(12), Set.of(5, 6, 7)));
		for (int z = 0; z <= 3; z++) {
			body.at(0.5, 0, z + 0.5);
			walker.tick();
			assertFalse(movement(body.applied()).contains("jump true"), "jumped before the sneak point");
		}
		water.add("0 0 4");
		water.add("0 1 4");
		body.at(0.5, 0, 4.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(sneaking(0f), movement(body.applied()), "the water forced a jump through the sneak point");
	}

	@Test
	void aBodyWalkingIntoAFloodedClimbCellKeepsItsOwnKeys() {
		// The run-in of aBodyWalksIntoTheColumnInFrontOfIt, the body's own cell
		// under two cells of water: the walk into a climb column's cell is that
		// climb's approach, and keeps its quiet keys: no run's speed, no jump.
		water.add("0 0 0");
		water.add("0 1 0");
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(new Hinted(straight(16), Set.of(), Set.of(1)));
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(walking(0f, false, false), movement(body.applied()), "the flooded column's foot was leapt at");
	}

	// Story 7.17's Package W0b: the dip-and-rise bank exit. A swimmer whose feet
	// stand under the surface, against a bank wall the walk cannot climb, dips -
	// it releases the held jump and keeps forward until its feet reach
	// SwimReach.EXIT_DIP under the bank's top, or the floor under the wall stops
	// them - then rises: forward, jump and the sprint the body can give, held
	// against the face until the wall kick stands it on the bank. A rise that fails
	// to sustain its climb is retried; SwimReach.EXIT_TRIES failed rises, or an
	// exit that outlasts the walker's own EXIT_TICKS bound, leave the walk STUCK.
	// While the exit is armed it suspends the walker's stall watchdog, and it hands
	// the drive back the moment the body stands dry under itself or finds a climb.
	// A point the water covers, a corner that is no face, a body that still floats
	// away from the face, and everything dry keep the W0 keys.

	/**
	 * The W0b pool: two cells of source water over a floor at z 3 and 4 - the
	 * surface stands at 1 and 8/9 - and a bank wall on z 5 whose standable top cell
	 * is y 2, above the water and two blocks over the pool floor: a rise no jump
	 * reaches, so the walk finds no climb in it. The bank's ground goes on past the
	 * wall to z 6.
	 */
	private void exitPool() {
		solid.add("0 -1 3");
		solid.add("0 -1 4");
		solid.add("0 0 5");
		solid.add("0 1 5");
		solid.add("0 1 6");
		water.add("0 0 3");
		water.add("0 1 3");
		water.add("0 0 4");
		water.add("0 1 4");
	}

	/** Out of the pool and along the bank top. */
	private Path exitPath() {
		return path(0, 0, 3, 0, 0, 4, 0, 2, 5, 0, 2, 6);
	}

	@Test
	void aSwimmerAgainstABankItCannotClimbDipsBeforeItRises() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not release the held jump");
		// Sunk past a SwimReach.EXIT_DIP of wall under the bank's top: the rise
		// starts, and at the walk pace too it holds jump and sprint, since that
		// burst is what stood a sprinted body on the M1b banks.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise did not hold jump and sprint");
	}

	@Test
	void theRiseHoldsJumpAndTheSprintTheBodyCanGiveAtEveryPace() {
		exitPool();
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(exitPath());
		body.onGround = false;
		// A bank whose dip depth already stands under the feet: the arm tick
		// falls straight through to the rise.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise at the fastest pace did not sprint");
		// The rise of a body with no food: the jump alone, the sprint no body
		// can give.
		var tired = walker();
		tired.setPace(Pace.FASTEST);
		tired.follow(exitPath());
		body.at(0.5, 0.3, 4.7);
		step(tired);
		body.canSprint = false;
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(tired));
		assertEquals(walking(0f, true, false), movement(body.applied()), "a rise the body cannot sprint held sprint");
	}

	@Test
	void aDipAlreadyPastItsTargetRisesOnTheArmingTick() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		// Feet already a SwimReach.EXIT_DIP under the bank's top when the exit
		// arms: the depth condition alone starts the rise on the arming tick.
		body.onGround = false;
		body.at(0.5, 0.0, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"feet past the dip target did not start the rise on the arm tick");
	}

	@Test
	void aDipStoppedByTheFloorAboveItsTargetRisesFromTheStand() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		// A shelf under the wall, its stand a hair above where the dip aims: the
		// feet never reach the target, and it is the stand alone that ends the
		// dip - the rise starts on the tick the floor stops the body on it.
		body.onGround = true;
		body.at(0.5, 0.6, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"the floor above the dip target did not turn the dip to a rise");
	}

	@Test
	void aRiseThatGainsNothingIsTriedAgainWithAFreshDip() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		step(walker);
		// The rise, held against a bob the body never out-grows: the first six
		// ticks of it ride (the arm's own start tick, then five of stall), and
		// the seventh is called a failure - the same tick goes back to dipping.
		body.at(0.5, 0.3, 4.7);
		for (int i = 0; i < 6; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the rise was given up at tick " + i);
			assertEquals(walking(0f, true, true), movement(body.applied()), "the rise released its keys at tick " + i);
		}
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "a failed rise did not dip again");
		// And it rises again where it dipped no deeper to find.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the retry never rose");
	}

	@Test
	void threeRisesThatGainNothingAtOneBankLeaveTheWalkerStuck() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		// Each try is six rise ticks - the start, then five before the sixth of
		// no gain fails it - and the failing tick dips again; the last try's
		// failure is SwimReach.EXIT_TRIES, and it ends the walk there.
		for (int rise = 1; rise < SwimReach.EXIT_TRIES; rise++) {
			for (int tick = 0; tick < 6; tick++) {
				assertEquals(WalkStatus.WALKING, step(walker), "try " + rise + " did not ride six ticks");
				assertEquals(walking(0f, true, true), movement(body.applied()), "try " + rise + " released its keys");
			}
			assertEquals(WalkStatus.WALKING, step(walker), "failed try " + rise + " did not dip again");
			assertEquals(walking(0f, false), movement(body.applied()), "failed try " + rise + " kept the rise keys");
		}
		for (int tick = 0; tick < 6; tick++) {
			assertEquals(WalkStatus.WALKING, step(walker), "try 3 did not ride six ticks");
			assertEquals(walking(0f, true, true), movement(body.applied()), "try 3 released its keys");
		}
		assertEquals(WalkStatus.STUCK, step(walker), "the rise that tried SwimReach.EXIT_TRIES did not end the walk");
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the rise keys");
	}

	@Test
	void anExitThatOutlastsItsTickBoundGivesTheWalkUpStuck() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		// A dip that never finds its depth, sinking a hair a tick above the
		// target: no rise ever starts and no try is ever counted - the bound on
		// the whole manoeuvre ends the walk by itself, on its last armed tick.
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		for (int i = 2; i <= 150; i++) {
			body.at(0.5, 0.9 - (i - 1) * 0.003, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the exit gave up its bound at tick " + i);
			assertEquals(walking(0f, false), movement(body.applied()), "the endless dip rose at tick " + i);
		}
		body.at(0.5, 0.447, 4.7);
		assertEquals(WalkStatus.STUCK, step(walker), "a dip that outlasted PathWalker.EXIT_TICKS never ended");
		assertEquals(NEUTRAL, body.applied(), "the stuck write kept the dip keys");
	}

	@Test
	void aSlowDipOutlastingTheStallWatchdogStillMakesTheRise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Forty-five more dip ticks at the default stuckTicks of 40: the body
		// walks away from its cursor the whole while, and the stall watchdog,
		// which would have called this stuck, sleeps for every armed tick.
		for (int i = 1; i <= 45; i++) {
			body.at(0.5, 0.9 - i * 0.01, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the stall watchdog cut the dip at tick " + i);
			assertEquals(walking(0f, false), movement(body.applied()), "the dip stopped driving at tick " + i);
		}
		// The depth, the rise, and the bank: the exit that stands hands back to
		// a walk whose watchdog starts fresh.
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the long dip never rose");
		body.onGround = true;
		body.at(0.5, 2.0, 5.4);
		assertEquals(WalkStatus.WALKING, step(walker), "standing on the bank did not hand the walk back");
		assertEquals(walking(0f, false), movement(body.applied()), "the exit still drove a body on the bank");
	}

	@Test
	void aDryStandUnderTheBodyHandsTheWalkBackBeforeTheBankIsReached() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The kick overshot, but one cell short of the bank point: a body stood
		// where no water stands under it needs no exit - the drive takes the tick
		// back, and no rise burns tries against the ground it stands on.
		body.onGround = true;
		body.at(0.5, 2.0, 4.0);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()),
				"the exit rose on over a stand the water no longer covered");
	}

	@Test
	void aClimbOnTheBankFaceHandsTheWalkBackMidRise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the rise did not hold jump and sprint");
		// A vine in the column the body dips against: the walk would rather take
		// it than kick, the exit hands the tick back, and the climb's own drive
		// keeps its keys - the rise's sprint goes with the hand-back.
		climbable.add("0 0 4");
		climbFaces.put("0 0 4", BlockModel.SOUTH);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()),
				"the exit rode on over a climb the walk could take");
	}

	@Test
	void aBodyAtTheFaceOfAWallTheWaterCoversOverKeepsTheW0Hold() {
		// The pool against a deck sunk under the surface: its point stands on a
		// floor, the body touches its face, cursor and face rules pass - only
		// the water's own surface tells it from a bank, and it stands over the
		// deck. The swimmer keeps W0's held jump instead of dipping below it.
		solid.add("0 -1 3");
		solid.add("0 -1 4");
		solid.add("0 0 5");
		water.add("0 0 3");
		water.add("0 1 3");
		water.add("0 0 4");
		water.add("0 1 4");
		water.add("0 1 5");
		var walker = walker();
		walker.follow(path(0, 0, 3, 0, 0, 4, 0, 1, 5, 0, 1, 6));
		body.onGround = false;
		body.at(0.5, 0.2, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true), movement(body.applied()), "a point under the surface was dipped at");
	}

	@Test
	void aBodyGrazingOnlyTheCornerOfTheBankColumnKeepsTheW0Hold() {
		// The pool widened to x 1: a body at (1.3, ., 4.7) stands in water with
		// its box within the touch of the bank column on both axes, yet abreast
		// of neither face - it grazes the column's corner, where no wall kick
		// stands a body. Nothing dips.
		exitPool();
		solid.add("1 -1 4");
		water.add("1 0 4");
		water.add("1 1 4");
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(1.3, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The hold, not the dip: the dip releases the held jump, and nothing
		// else on this tick does (the yaw of the drive alone tells where this
		// offset body aims, which is not what's at stake).
		assertTrue(movement(body.applied()).contains("jump true"), "a body at the bank's corner dipped at nothing");
	}

	@Test
	void aSwimmerStillShortOfTheFaceKeepsTheW0Hold() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		// The bank is the next point but one and the box floats clear of its
		// face: nothing dips yet, the hold drives on as W0 wrote it.
		body.at(0.5, 0.9, 3.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true), movement(body.applied()), "a swimmer away from the face dipped");
	}

	@Test
	void aBodyStoodOnTheBankResumesItsWalk() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		body.at(0.5, 0.3, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The kick's work, simulated: the body stands in the bank's own cell.
		body.onGround = true;
		body.at(0.5, 2.0, 5.4);
		assertEquals(WalkStatus.WALKING, step(walker), "standing on the bank ended the walk");
		assertEquals(walking(0f, false), movement(body.applied()), "the exit still drove a body on the bank");
	}

	// Story 7.17's Package W2: the surface float. Package M1c left a body bobbing
	// on
	// a source's cell with its feet 0.228 to 0.368 above the block's bottom: too
	// shallow for the swim rule at the top of that band, and it never lands, so the
	// gates that wait on a landing wait forever. The walker now reads such a float
	// as the ground there: the adoption and search windows over a gap let it, a
	// drop
	// point the water covers is reached and arrived on it, and the bank exit arms
	// at
	// every phase of the bob. The held jump stays the swim rule's: a wet floor too
	// shallow to float a body - a waterlogged slab's stand, thin flowing water -
	// changes nothing.

	/**
	 * The W2 pool: one cell of source water over a floor at z 4 - its surface
	 * stands at 8 / 9, too shallow for the swim rule at the bob's top - and the
	 * bank wall on z 5 whose standable top cell is y 2, the bank's ground going on
	 * to z 6.
	 */
	private void floatBank() {
		solid.add("0 -1 4");
		solid.add("0 0 5");
		solid.add("0 1 5");
		solid.add("0 1 6");
		water.add("0 0 4");
	}

	/** Out of the W2 pool's float and along the bank top. */
	private Path floatBankPath() {
		return path(0, 0, 4, 0, 2, 5, 0, 2, 6);
	}

	@Test
	void aBodyFloatingInAGapsWaterTakesThePathThatLandedThere() {
		// The gap of gapPath(2) lies over open water: the flight ends on the surface,
		// and the bob stands in for the landing the adoption window waits on.
		water.add("0 0 3");
		water.add("0 0 4");
		var gap = gapPath(2);
		var around = gapPath(1);
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gap);
		body.at(0.5, 0, 2.9);
		step(walker);
		// A second search starts on the grounded take-off and lands mid-flight.
		walker.walkTo(new Location(world, 4.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "no search from the take-off");
		finder.searches.getLast().complete(around);
		// In dry air the flight is still a flight: the path waits, and no third
		// search starts over the gap.
		body.onGround = false;
		body.at(0.5, 1.1, 3.6);
		step(walker);
		assertSame(gap, walker.getPath(), "a path landed in the dry air over the gap was adopted");
		walker.walkTo(new Location(world, 8.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "searched in the dry air over the gap");
		// The body comes down into the water of the gap and floats at its surface.
		body.at(0.5, 0.3, 3.3);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(around, walker.getPath(), "the float did not take the path that landed on it");
		walker.walkTo(new Location(world, 8.5, 0, 9.5), finder, PathRule.ANY);
		assertEquals(3, finder.searches.size(), "no search starts on the float over the gap's water");
	}

	@Test
	void aDropIntoWaterArrivesOnTheFloatAndDryAirStillWaits() {
		body.at(0.5, 2, 0.5);
		water.add("0 0 5");
		var walker = paced(Pace.FASTEST, path(0, 2, 0, 0, 2, 1, 0, 2, 2, 0, 0, 5));
		body.at(0.5, 2, 2.9);
		walker.tick();
		// In the dry air over the landing the arrival still waits.
		body.onGround = false;
		body.at(0.5, 1.4, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker), "arrived in the dry air");
		// Down through the water's surface, the feet wet at the point's level: the
		// float is the landing (Story 7.17's Package W2).
		body.at(0.5, 0.3, 5.5);
		assertEquals(WalkStatus.ARRIVED, step(walker), "the float on the water landing did not arrive");
	}

	@Test
	void aWaterDropMidThePathIsReachedOnTheFloatAndNotInDryAir() {
		// The W2 review's F3: the reached clause on its own. The drop point stands
		// mid-path, in the water, with the goal beside it on the dry: the body that
		// floats in its cell is on the point's level too, and takes it there. The
		// control is the same course beside the pool, where the air at the point's
		// level is dry: only the landing clause differs, and the headings show
		// which point the cursor holds.
		water.add("0 0 3");
		var down = path(0, 2, 0, 0, 2, 1, 0, 0, 3, 1, 0, 3);
		var dryDown = path(8, 2, 0, 8, 2, 1, 8, 0, 3, 9, 0, 3);
		body.at(0.5, 2, 1.5);
		var walker = walker();
		walker.follow(down);
		// In the drop cell at the float's stand, past the point's own centre.
		body.onGround = false;
		body.at(0.5, 0.3, 3.7);
		assertEquals(WalkStatus.WALKING, step(walker), "the walk died at the water drop");
		assertEquals(walking(yawToAim(1.5, 3.5), false), movement(body.applied()),
				"the float did not take the water drop: the walk still aims at it");
		body.at(8.5, 2, 1.5);
		var dry = walker();
		dry.follow(dryDown);
		body.onGround = false;
		body.at(8.5, 0.3, 3.7);
		assertEquals(WalkStatus.WALKING, step(dry));
		assertEquals(walking(yawToAim(8.5, 3.5), false), movement(body.applied()),
				"dry air over the drop point took it as a landing");
	}

	@Test
	void theBankExitArmsOnTheFloatAtEveryPhaseOfTheBob() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		// The bob's top: 0.521 of water over the feet, past the float's cut and
		// under the swim rule's, which missed this bank in the M1c rows.
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the float at the bank armed no rise");
		// Through the other phases of the bob the arm holds: no phase lands the body,
		// and none hands the tick back.
		for (double feet : new double[]{0.30, 0.345, 0.368}) {
			body.at(0.5, feet, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the arm broke at the bob's " + feet + " stand");
			assertEquals(walking(0f, true, true), movement(body.applied()),
					"the rise released its keys at the bob's " + feet + " stand");
		}
	}

	@Test
	void aFloatThatNeverStandsOnTheBankEndsTheWalkStuck() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		// The bob goes on under itself forever: no climb stands the body, so the
		// exit's own bounds end it STUCK rather than leave the walk floating on the
		// bank it cannot take - the W0b rule, holding for the float's arm too.
		var status = WalkStatus.WALKING;
		for (int i = 0; i < 60 && status == WalkStatus.WALKING; i++) {
			body.at(0.5, i % 2 == 0 ? 0.368 : 0.30, 4.7);
			status = step(walker);
			if (status == WalkStatus.WALKING) {
				assertTrue(movement(body.applied()).contains("forward true"), "the exit gave up the bank at tick " + i);
			}
		}
		assertEquals(WalkStatus.STUCK, status, "the bound never closed the doomed exit");
	}

	@Test
	void aWetFloorTooShallowToFloatArmsNothing() {
		floatBank();
		var walker = walker();
		walker.follow(floatBankPath());
		body.onGround = false;
		// A body pressed to the wall at a waterlogged slab's top: feet wet, 0.389 of
		// stand over them - shallower than the float's band, the M1c slab case.
		body.at(0.5, 0.5, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit armed at a floor no body floats on");
		// Level-6 flowing water against the same wall: 0.222 of stand at most.
		waterLevels.put("0 0 4", 6);
		var flowed = walker();
		flowed.follow(floatBankPath());
		body.at(0.5, 0.1, 4.7);
		assertEquals(WalkStatus.WALKING, step(flowed));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit armed in thin flowing water");
	}

	@Test
	void aShallowFloatWaitsForItsFirstPathWithoutHoldingJump() {
		// The wait's held jump is the swim rule's, not the float's: bobbing at the
		// surface of a single source cell keeps the neutral keys (Story 7.17's
		// Package W0 coverage, unchanged).
		floatBank();
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 5.5), finder, PathRule.ANY);
		body.onGround = false;
		body.at(0.5, 0.368, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(NEUTRAL, body.applied(), "the wait held a jump at a surface float");
	}

	/** Block data reporting {@code material}, and waterlogged when {@code wet}. */
	private static BlockData liveData(Material material, boolean wet) {
		var faces = wet ? new Class<?>[]{BlockData.class, Waterlogged.class} : new Class<?>[]{BlockData.class};
		return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), faces,
				(proxy, method, args) -> switch (method.getName()) {
					case "getMaterial" -> material;
					case "isWaterlogged" -> wet;
					case "toString" -> material + (wet ? " (waterlogged)" : "");
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/** Block data for flowing water of flow {@code level}. */
	private static BlockData liveWater(int level) {
		return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(),
				new Class<?>[]{BlockData.class, Levelled.class}, (proxy, method, args) -> switch (method.getName()) {
					case "getMaterial" -> Material.WATER;
					case "getLevel" -> level;
					case "toString" -> "WATER level " + level;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/**
	 * A live world whose {@link PathWalker.WORLD_CLEARANCE} reads come from
	 * {@code cells}.
	 */
	private static World liveWorld(Map<String, BlockData> cells) {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getMinHeight" -> -64;
					case "getMaxHeight" -> 320;
					case "isChunkLoaded" -> true;
					case "getBlockAt" -> Proxy.newProxyInstance(Block.class.getClassLoader(),
							new Class<?>[]{Block.class}, (p, m, a) -> switch (m.getName()) {
								case "getBlockData" -> cells.getOrDefault(args[0] + " " + args[1] + " " + args[2],
										liveData(Material.AIR, false));
								case "toString" -> "block";
								case "equals" -> p == a[0];
								case "hashCode" -> System.identityHashCode(p);
								default -> throw new UnsupportedOperationException(m.getName());
							});
					case "toString" -> "live";
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	@Test
	void theWorldWaterReadKnowsPlantsAndWaterloggingButNotLava() {
		// The live cell reads, pinned on their own: water and bubble columns,
		// the water plants and a waterlogged block are wet cells, flowing water
		// is wet and names its level; lava, dry blocks and air are not water,
		// and no other cell names a level. That a cell is wet says nothing of
		// its depth: the hold's cut is the walker's read of the column over the
		// feet, not this seam's.
		var cells = Map.ofEntries(Map.entry("0 0 0", liveData(Material.WATER, false)),
				Map.entry("0 0 1", liveData(Material.BUBBLE_COLUMN, false)),
				Map.entry("0 0 2", liveData(Material.SEAGRASS, false)),
				Map.entry("0 0 3", liveData(Material.TALL_SEAGRASS, false)),
				Map.entry("0 0 4", liveData(Material.KELP, false)),
				Map.entry("0 0 5", liveData(Material.KELP_PLANT, false)),
				Map.entry("0 0 6", liveData(Material.OAK_SLAB, true)),
				Map.entry("0 0 7", liveData(Material.LAVA, false)),
				Map.entry("0 0 8", liveData(Material.OAK_SLAB, false)),
				Map.entry("0 0 9", liveData(Material.STONE, false)), Map.entry("0 0 11", liveWater(6)));
		var live = liveWorld(cells);
		var seam = PathWalker.WORLD_CLEARANCE;
		assertTrue(seam.water(live, 0, 0, 0), "water read dry");
		assertTrue(seam.water(live, 0, 0, 1), "a bubble column read dry");
		assertTrue(seam.water(live, 0, 0, 2), "seagrass read dry");
		assertTrue(seam.water(live, 0, 0, 3), "tall seagrass read dry");
		assertTrue(seam.water(live, 0, 0, 4), "kelp read dry");
		assertTrue(seam.water(live, 0, 0, 5), "a kelp plant read dry");
		assertTrue(seam.water(live, 0, 0, 6), "a waterlogged slab read dry");
		assertTrue(seam.water(live, 0, 0, 11), "flowing water read dry");
		assertFalse(seam.water(live, 0, 0, 7), "lava read as water");
		assertFalse(seam.water(live, 0, 0, 8), "a dry slab read as water");
		assertFalse(seam.water(live, 0, 0, 9), "stone read as water");
		assertFalse(seam.water(live, 0, 0, 10), "air read as water");
		assertEquals(6, seam.waterLevel(live, 0, 0, 11), "a level-6 stand named another level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 0), "a source named a level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 6), "a waterlogged slab named a level");
		assertEquals(0, seam.waterLevel(live, 0, 0, 7), "lava named a level");
	}

	// Story 7.17's Package W3: a body the walk no longer describes, and a
	// breath that runs out under the surface. A walker walking to a goal that
	// stands - or floats, since its bob is its ground - past
	// PathWalker.OFF_PATH_DISTANCE from the stretch of track it is driving
	// searches again from where it is, once per straying: meanwhile its old
	// path drives nothing and counts nothing toward the stuck delay, and a
	// search that brings nothing back ends the walk. A body whose eyes are
	// under the water with PathWalker.BREATH_GUARD ticks of air or less left
	// is driven for its head: jump held and sprint given up over the drive's
	// own keys, and a bank dip cut short into its rise. A body in the air is
	// never read as strayed, a body inside the distance keeps its walk, a
	// followed path has no finder to ask, and a body that reports no breath
	// at all keeps W0's hold and W0b's bounds alone. The review rows: a finder
	// that throws synchronously leaves no coast, an armed exit yields its tick
	// to a body flung past the distance, a body walking the chord of a line
	// over an octile zigzag stays on its track, and a driven parkour landing
	// past its cursor is not a stray.

	@Test
	void aBodyStrayedOffItsTrackSearchesAgainFromWhereItStands() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(1, finder.searches.size(), "a walk on its track searched again");
		body.applied();

		// Dropped ten blocks aside, standing on the ground: past the distance, with a
		// goal it owns a finder for.
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick(), "the stray ended the walk");
		assertEquals(2, finder.searches.size(), "a body 10 blocks off its track did not re-search");
		assertEquals(10.5, finder.froms.getLast().getX(), 1e-9, "the stray was searched from elsewhere than the body");
		assertEquals(1.5, finder.froms.getLast().getZ(), 1e-9, "the stray was searched from elsewhere than the body");
		assertEquals(6.5, finder.goals.getLast().getZ(), 1e-9, "the stray searched for another goal");
		assertEquals(NEUTRAL, movement(body.applied()), "the tick that asked the search drove the track it left");
	}

	@Test
	void aStrayWaitsItsSearchOutWithoutCallingItselfStuck() {
		var walker = walker(3);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(2, finder.searches.size());
		// The stuck delay of 3 ticks is long gone with the search still running,
		// and the same straying is never asked twice: a distance watchdog would
		// report STUCK on the very fall this search was asked to answer.
		for (int i = 1; i <= 10; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the stray was given up at tick " + i);
			assertEquals(NEUTRAL, movement(body.applied()), "the wait drove its old track at tick " + i);
		}
		assertEquals(2, finder.searches.size(), "one straying searched twice");
	}

	@Test
	void aStrayedSwimmerWaitsWithItsHeadUp() {
		// The coasting tick of a body sunk in a two-deep pool: the neutral
		// write of the wait for a first path, W0's held jump and all - the keys
		// are given up, the head is not.
		for (int z = 1; z <= 2; z++) {
			water.add("10 0 " + z);
			water.add("10 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the wait for a stray's path lost the swim's hold");
	}

	@Test
	void thePathThatFindsAStrayedBodyReplacesTheOneItLeft() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var left = straight(6);
		finder.searches.getFirst().complete(left);
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(left, walker.getPath(), "the path the body left was dropped before its own came back");
		var found = path(10, 0, 1, 10, 0, 2, 10, 0, 3);
		finder.searches.getLast().complete(found);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(found, walker.getPath(), "the search that answered the stray was never adopted");
		assertEquals(walking(0f, false), movement(body.applied()), "the walk did not come back to its body");
		assertEquals(2, finder.searches.size(), "the adopted path strayed again at once");
	}

	@Test
	void aStrayNoPathComesBackForEndsTheWalkStuck() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		finder.searches.getLast().completeExceptionally(new IllegalStateException("rule bug"));
		assertEquals(WalkStatus.STUCK, step(walker), "a stray whose search failed kept walking the track it left");
		assertEquals(NEUTRAL, movement(body.applied()), "the stuck write kept the stray's keys");
	}

	@Test
	void aBodyInTheAirIsNeverTakenForAStray() {
		// The three-level drop of a driven path, and the arc a body flies off its edge,
		// wide of the chord the two points draw: the same answer a parkour flight, a
		// climbing column and a knockback's hop give. Where the walk reads itself is
		// where the body comes down, never in the flight.
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, -3, 2, 0, -3, 3));
		step(walker);
		body.onGround = false;
		body.at(6.5, -1.2, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "a body mid-flight was given up");
		assertEquals(1, finder.searches.size(), "a body mid-air was read as strayed");
	}

	@Test
	void aBodyHangingInAClimbIsNotTakenForAStray() {
		// The slide of Story 7.10: the body hangs six levels above the column its own
		// cursor sits on, further from the track than any distance, and the climb's
		// physics, not a search, is what brings it back to the walk.
		climbable.add("0 6 0");
		climbable.add("0 5 0");
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.onGround = false;
		body.at(0.5, 6.0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the climb ended the walk");
		assertEquals(1, finder.searches.size(), "a body hanging in a climbable column was read as strayed");
		// Down at the ladder's foot, on its own track: the walk goes on, searched for
		// nothing.
		body.onGround = true;
		body.at(0.5, 0.0, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the slid body came back as a stray");
	}

	@Test
	void aBodyPushedALittleOffItsTrackKeepsItsWalk() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		var path = straight(6);
		finder.searches.getFirst().complete(path);
		step(walker);
		// Two blocks aside: the knockback of the integration row, which the
		// walker takes back on its own line rather than by searching.
		body.at(2.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body 2 blocks off its track re-searched");
		// Three and a half: a sprint run settling wide of the seam it braked
		// for, and the bob of a body floating on its own surface.
		body.at(4.0, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body 3.5 blocks off its track re-searched");
		// Four blocks past the last point of a path the cursor has not caught
		// up with: a leap that carried the body further than its aim, on a walk
		// still to be walked.
		body.at(0.5, 0, 10.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "a body ahead of its cursor re-searched");
		assertSame(path, walker.getPath(), "a body inside the distance dropped its path");
	}

	@Test
	void aFollowedPathIsNotReSearchedForAStray() {
		// follow() leaves the walker no finder to ask, so the re-search is a
		// rule of goal mode only: a strayed body keeps the patience of the path
		// it was handed, and the stall watchdog the wait for a goal's own search
		// sleeps through ends this walk as it always did.
		var walker = walker(3);
		walker.follow(straight(6));
		assertEquals(WalkStatus.WALKING, walker.tick());
		body.at(10.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, walker.tick());
		assertEquals(WalkStatus.STUCK, walker.tick(), "a followed path did not end on its own delay");
	}

	@Test
	void aBodyRunningOutOfBreathHoldsJumpAndGivesUpItsSprint() {
		// A lane under two cells of source water, run at the sprint pace: W0's
		// hold and the pace's sprint both written on a whole breath, and only the
		// climb left when the guard fires.
		for (int z = 1; z <= 5; z++) {
			water.add("0 0 " + z);
			water.add("0 1 " + z);
		}
		var walker = walker();
		walker.setPace(Pace.SPRINT);
		walker.follow(straight(12));
		body.underWater = true;
		for (int z = 1; z <= 3; z++) {
			body.at(0.5, 0, z + 0.5);
			assertEquals(WalkStatus.WALKING, step(walker), "the wet lane stopped at z " + z);
			assertEquals(walking(0f, true, true), movement(body.applied()), "the wet sprint tick at z " + z);
		}
		// The three ticks above ran on Body's own default of a whole tank: a body that
		// reports no breath at all is never guarded, and the guard sits under that
		// answer.
		assertTrue(PathWalker.BREATH_GUARD < Body.FULL_AIR, "the guard would fire on a full tank");

		// One tick of air above the guard: the run goes on.
		body.remainingAir = PathWalker.BREATH_GUARD + 1;
		body.at(0.5, 0, 4.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()),
				"air above the guard stopped the run before its time");

		// The guard: the climb, with the walk's heading and forward key kept.
		body.remainingAir = PathWalker.BREATH_GUARD;
		body.at(0.5, 0, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()),
				"the guard did not turn the breathless tick to a climb");

		// Dry eyes: the meter is low, the head is out of the water, and the run is on -
		// the guard is the breath of a body under the surface, not the meter alone.
		body.underWater = false;
		body.remainingAir = 1;
		body.at(0.5, 0, 5.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "a body breathing dry was guarded");
		body.at(0.5, 0, 4.5);
		body.underWater = true;
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, false), movement(body.applied()), "a body under the surface kept its run");
	}

	@Test
	void aGaspingSwimmerCutsItsDipAndTurnsItToARise() {
		exitPool();
		var walker = walker();
		walker.follow(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not release the held jump");
		body.underWater = true;
		// A dip nowhere near its depth, a floor a block under the feet, and no
		// more breath than the sink costs: nothing but the guard turns this tick,
		// and it turns it upward.
		body.remainingAir = PathWalker.BREATH_GUARD + 1;
		body.at(0.5, 0.7, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "air above the guard ended the dip");
		body.remainingAir = PathWalker.BREATH_GUARD;
		body.at(0.5, 0.7, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "a gasping dip did not rise at once");
		// The rise a gasping dip begins is a fresh one, not the failure of a try: it
		// rides its six ticks of stall before one could be counted.
		for (int i = 0; i < 5; i++) {
			body.at(0.5, 0.7, 4.7);
			assertEquals(WalkStatus.WALKING, step(walker), "the cut-short dip failed a rise at tick " + i);
			assertEquals(walking(0f, true, true), movement(body.applied()),
					"the rise the guard began released its keys at tick " + i);
		}
	}

	@Test
	void aFinderThatThrowsOnAStrayLeavesNoCoastBehind() {
		// The ask sets the flag only once the search has really started: what a
		// finder throwing synchronously leaves behind is this tick's throw, not a
		// coast over a search that never ran (review W3).
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		body.at(10.5, 0, 1.5);
		finder.thrown = new IllegalStateException("no pool for the finder to swim");
		assertThrows(IllegalStateException.class, walker::tick, "the stray's throw was swallowed");
		// The walk runs on: the next tick reads the straying afresh, and a finder
		// that answers it now opens the episode the coast waits out.
		finder.thrown = null;
		assertEquals(WalkStatus.WALKING, step(walker), "the throw gave the walk up");
		assertEquals(2, finder.searches.size(), "the throw left the straying unasked");
		assertEquals(NEUTRAL, movement(body.applied()), "the re-ask drove its old track");
	}

	@Test
	void aBankExitFlungPastItsTrackYieldsTheTickToTheStray() {
		// An armed exit suspends the drive for the bank it was armed at, not for a
		// water across the room: a body flung past the distance is no dip toward
		// that wall, and the exit disarms as the hand-back does so the straying
		// gets its re-search (review W3).
		exitPool();
		for (int z = 4; z <= 5; z++) {
			water.add("10 0 " + z);
			water.add("10 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(exitPath());
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the exit did not arm at the bank");
		// Ten blocks aside, floating in deep water with its bank far behind: no
		// exit drives on at the old wall and no STUCK ends the walk in the
		// pond - one re-search, coasted with its head up.
		body.at(10.5, 0.5, 4.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the armed exit drove a body across the room");
		assertEquals(2, finder.searches.size(), "a stray from an armed exit did not re-search");
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the yield of an exit lost the swim's hold");
		for (int i = 0; i < 3; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the coast an exit yielded was given up");
		}
		assertEquals(2, finder.searches.size(), "one straying from an exit asked twice");
		// The path that lands adopts over the disarmed exit, and the walk runs on.
		finder.searches.getLast().complete(straight(6));
		assertEquals(WalkStatus.WALKING, step(walker));
	}

	@Test
	void aBodyWalkingTheChordOfItsOwnLineStaysOnItsTrack() {
		// The corridor at its worst case (review W3): the tick a line is taken
		// carries the cursor a full LOOKAHEAD across an octile zigzag standing some
		// two blocks and a half off its own chord. Measured to the cursor's point
		// alone, every tick of the chord walk would read as a stray; measured to
		// the stretch it drives, none does.
		floor(-1, -1, 21, 12);
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 5.5, 0, 11.5), finder, PathRule.ANY);
		// Six diagonal points to (5, 5), then six straight ones to (5, 11).
		var xyz = new int[12 * 3];
		for (int i = 0; i < 12; i++) {
			xyz[i * 3] = Math.min(i, 5);
			xyz[i * 3 + 2] = i;
		}
		finder.searches.getFirst().complete(path(xyz));
		// The line: the heading aims at the zigzag's far end, eleven points of path
		// past the cursor the body stood on.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(yawTo(5, 11), yaw(movement(body.applied())), 1e-3, "no line was taken across the zigzag");
		// Down the chord, roughly a block and a half of its length a tick: the
		// points the cursor leapt over are still the track being driven.
		for (int i = 1; i <= 9; i++) {
			double t = i / 10.0;
			body.at(0.5 + 5 * t, 0, 0.5 + 11 * t);
			assertEquals(WalkStatus.WALKING, step(walker), "the chord walk was given up at tick " + i);
			assertEquals(1, finder.searches.size(), "a body on its line's chord re-searched at tick " + i);
		}
	}

	@Test
	void aBodyFlungOffTheChordOfItsLineReSearchesLikeAnyStray() {
		// The second row on the same twelve-point line: the push the corridor rule
		// exists to catch. Beside the chord of its line and every point the cursor
		// leapt, the body is as strayed as one dropped off a walked path.
		floor(-8, -1, 21, 12);
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 5.5, 0, 11.5), finder, PathRule.ANY);
		var xyz = new int[12 * 3];
		for (int i = 0; i < 12; i++) {
			xyz[i * 3] = Math.min(i, 5);
			xyz[i * 3 + 2] = i;
		}
		finder.searches.getFirst().complete(path(xyz));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the line took a search of its own");
		// Near the chord's midpoint, six blocks west of it and of the zigzag's
		// closest point.
		body.at(-6.5, 0, 6.0);
		assertEquals(WalkStatus.WALKING, step(walker), "the fling off the line ended the walk");
		assertEquals(2, finder.searches.size(), "a body past its line's chord did not re-search");
		assertEquals(-6.5, finder.froms.getLast().getX(), 1e-9, "the stray was asked from elsewhere than the body");
		assertEquals(6.0, finder.froms.getLast().getZ(), 1e-9, "the stray was asked from elsewhere than the body");
		assertEquals(NEUTRAL, movement(body.applied()), "the stray off the chord drove its line");
	}

	@Test
	void aParkourLandingPastTheCursorIsNotTakenForAStray() {
		// The flight of Story 7.9 driven rather than placed (review W3): a walk to
		// a goal presses its seam, flies the hop, and comes down stood past the
		// cursor it leapt from. The corridor the straying reads covers the flight,
		// so the finder is not asked for the landing it drove.
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 2.5, 0, 4.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3, 2, 0, 4), Set.of(3)));
		body.at(0.5, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the run to the seam was given up");
		assertEquals(1, finder.searches.size(), "the body on the take-off's row read as a stray");
		var on = seam(0, 2, 2, 3, 0.35);
		body.at(on[0], 0, on[1]);
		assertEquals(WalkStatus.WALKING, step(walker), "the seam tick was given up");
		body.onGround = false;
		body.at(1.5, 0.5, 3.0);
		assertEquals(WalkStatus.WALKING, step(walker), "the flight was given up");
		assertEquals(1, finder.searches.size(), "a hop's flight read as a stray");
		// Stood on the landing, past every point its cursor had reached.
		body.onGround = true;
		body.at(2.5, 0, 3.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the landing was given up");
		assertEquals(1, finder.searches.size(), "a parkour landing past the cursor re-searched");
	}

	// Story 7.17's Package W3b: the water the path did not plan. A hop that falls
	// short lands its body in a pond cell the track only crossed above: stood or
	// floating within PathWalker.OFF_PATH_DISTANCE of its chord, in water no point
	// of the driven stretch names, it asks W3's one search from where it is -
	// coasting past its stuck delay with the swim's head held up, then walking the
	// path that finds it - instead of driving a stall-count down to STUCK in the
	// wet. Planned water asks nothing: a swim or a wade whose points stand wet, a
	// drop into its own pond, an armed bank exit through its dip, a body stood dry
	// while its box grazes the channel, water hung at the head over a dry stand,
	// and everything still in the air keep the walk they own.

	/**
	 * The Jardin's pond in miniature: a hop from a grass bank at (0, 1, 2) onto the
	 * top of an open trapdoor at (0, 2, 0), whose plate stands against its cell's
	 * north face, over a strip of kelp one cell deep at z 0 and 1 - the stone floor
	 * leaves the body a hair's stand under the plate. Every cell of the track reads
	 * dry: the water the fall found is on no point of it.
	 */
	private void jardinPond() {
		solid.add("0 -1 0");
		solid.add("0 -1 1");
		solid.add("0 0 2");
		water.add("0 0 0");
		water.add("0 0 1");
		leaf(0, 1, 0, BlockModel.NORTH);
	}

	@Test
	void aBodySunkInWaterItsHopMissedSearchesAgainInsideTheDistance() {
		jardinPond();
		var walker = walker(10);
		walker.setPace(Pace.SPRINT);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, -6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 1, 2, 0, 2, 0, 0, 2, -1));
		body.at(0.5, 1, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(1, finder.searches.size(), "the take-off drove its hop into a search");
		// The flight into the pond is not read: where the body comes down is where it
		// reads itself, the distance rule's own air gate kept.
		body.onGround = false;
		body.at(0.5, 0.5, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the fall into the pond ended the walk");
		assertEquals(1, finder.searches.size(), "the air over the pond was read as strayed");
		// The jump fell short: the body stands in the kelp at the plate's south face,
		// a block and two under the leaf top the cursor still aims, one and six from
		// its chord - inside the distance, and on no wet point of the track.
		body.onGround = true;
		body.at(0.5, 0.07, 0.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the water stray gave the walk up");
		assertEquals(2, finder.searches.size(), "a body sunk in unplanned water did not re-search");
		assertEquals(0.5, finder.froms.getLast().getX(), 1e-9, "the water stray searched from elsewhere than the body");
		assertEquals(0.07, finder.froms.getLast().getY(), 1e-9,
				"the water stray searched from elsewhere than the body");
		assertEquals(0.5, finder.froms.getLast().getZ(), 1e-9, "the water stray searched from elsewhere than the body");
		assertEquals(
				List.of("heading null", "forward false", "backward false", "left false", "right false", "jump true",
						"sneak false", "sprint false"),
				movement(body.applied()), "the water stray coasted without the swim's hold");
		// It coasts past its stuck delay on the neutral keys, and asks its one
		// search once.
		for (int i = 1; i <= 25; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the water stray was given up at tick " + i);
			assertEquals(2, finder.searches.size(), "one water straying searched twice at tick " + i);
		}
		// The path that finds it in the pond adopts, and is walked.
		var out = path(0, 0, 0, 0, 0, 1, 0, 1, 2, 0, 1, 3);
		finder.searches.getLast().complete(out);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(out, walker.getPath(), "the search that answered the water stray was never adopted");
		assertEquals(2, finder.searches.size(), "the adopted path strayed again at once");
	}

	@Test
	void aPlannedSwimOnWetPointsAsksNoWaterStray() {
		for (int z = 0; z <= 3; z++) {
			solid.add("0 -1 " + z);
			water.add("0 0 " + z);
			water.add("0 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
		// Stood sunk in the lane its path swims: the cells under both ends of the
		// driven stretch read wet, and that is the plan.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the planned swim died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a planned swim asked a water stray");
	}

	@Test
	void aBodySunkInAPondItsPathDropsIntoAsksNoWaterStray() {
		solid.add("0 1 0");
		solid.add("0 -1 1");
		water.add("0 0 1");
		water.add("0 1 1");
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 1, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 2, 0, 0, 1, 1, 0, 1, 2, 0, 1, 3));
		// The drop's own landing stands in the pond and the body sits on its floor
		// under it: the wet point plans the column through it.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the planned drop died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a drop into its own pond asked a water stray");
	}

	@Test
	void aWadingBodyOnWetPointsAsksNoWaterStray() {
		for (int z = 0; z <= 3; z++) {
			solid.add("0 -1 " + z);
			water.add("0 0 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3));
		// A cell-deep lane: past the hold's cut, so the body wades in water the
		// path names point by point.
		body.at(0.5, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the wading walk died at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a wading path asked a water stray");
	}

	@Test
	void anArmedBankExitIsNotTakenForAWaterStray() {
		exitPool();
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 2, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(exitPath());
		// The dip arms against the bank: unplanned-looking water inside the
		// distance, but the exit is the plan, and while it drives its ticks the
		// stray reads are never asked - the rule sits where W3's distance sits.
		body.onGround = false;
		body.at(0.5, 0.9, 4.7);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false), movement(body.applied()), "the dip did not arm at the bank");
		assertEquals(1, finder.searches.size(), "the water at an armed exit asked a stray");
		body.at(0.5, 0.3, 4.7);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the armed exit broke at tick " + i);
			assertEquals(1, finder.searches.size(), "the bank's own water asked a stray at tick " + i);
		}
	}

	@Test
	void aDryStandBesideTheChannelAsksNoWaterStray() {
		for (int z = 0; z <= 2; z++) {
			water.add("2 0 " + z);
			water.add("2 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		// Beside the channel, stood dry: the box reaches into the water's column,
		// the feet cell, the swim's read and the float's all read the bank's own
		// cell - a walk beside water is not in it.
		body.at(1.85, 0, 1.5);
		for (int i = 0; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the dry walk beside water broke at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "a body stood dry beside the water asked a water stray");
	}

	@Test
	void waterOverADryStandAsksNoWaterStray() {
		// The chain the swim's cut would start: a wet layer hangs at the head over
		// a dry lane, the body stands on the lane's own dry floor, and every
		// re-asked path starts on such a dry cell too - water above dry feet is
		// not a body in water, and the walk carries on unsearched.
		for (int z = 0; z <= 6; z++) {
			solid.add("0 -1 " + z);
		}
		for (int z = 0; z <= 2; z++) {
			water.add("0 1 " + z);
		}
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getFirst().complete(straight(6));
		body.at(0.5, 0, 1.5);
		// W0's held jump on a driving tick pins that the swim's cut does stand
		// here: the water reads deep from the feet up, carried by the head's cell
		// alone - the exact read the rule must not take for a body in water.
		assertEquals(WalkStatus.WALKING, step(walker));
		assertTrue(movement(body.applied()).contains("jump true"), "the row does not stand in the swim's water");
		for (int i = 1; i < 8; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "the walk under the head's water broke at tick " + i);
			assertEquals(1, finder.searches.size(), "water over a dry stand re-searched at tick " + i);
		}
		assertEquals(1, finder.searches.size(), "water at the head over a dry stand asked a water stray");
	}

	// Story 7.24: a body that comes onto a take-off from the landing's side stands
	// past the seam while it still moves away from the landing. It goes back to
	// the block's centre and runs up, once, before it leaps; and a leap that comes
	// down short three times in one walk to a goal ends it.

	@Test
	void aBodyMovingAwayFromItsLandingGoesBackToTheCentreAndRunsUp() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		// In from over the gap, up a ladder there: it comes down past the seam.
		body.onGround = false;
		body.at(0.5, 0.3, 3.05);
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "leapt while moving away");
		// Short of the seam, short of the centre: still going back.
		body.at(0.5, 0, 2.6);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "turned before the centre");
		// Level with the centre: the run-up, then the press where every run-up's is.
		body.at(0.5, 0, 2.48);
		step(walker);
		assertEquals(walking(0f, false, true), movement(body.applied()), "did not run up from the centre");
		body.at(0.5, 0, 2.5 + PathWalker.GAP_TAKEOFF - 0.05);
		step(walker);
		assertEquals(walking(0f, false, true), movement(body.applied()), "leapt short of the seam");
		// Knocked back a hair past the seam: it went back once already, and leaps.
		body.at(0.5, 0, 2.95);
		body.onGround = false;
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.9);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "went back twice on one take-off");
	}

	/** A heading straight back reads -180 or 180: both are written as 180. */
	private static List<String> headingBack(List<String> movement) {
		return movement.stream().map(c -> c.equals("heading -180.0") ? "heading 180.0" : c).toList();
	}

	@Test
	void aBodyAtRestPastTheSeamLeapsAtOnce() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		body.at(0.5, 0, 2.9);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "a new path held the press");
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "a body at rest held the press");
	}

	@Test
	void aBodyMovingBackOnALeafPlateHoldsItsPressAndStaysThere() {
		// The plate stands on the take-off's far edge: behind it the cell has no floor
		// to go back on.
		leaf(0, -1, 0, BlockModel.SOUTH);
		var walker = hopWalker(Pace.FASTEST, path(0, 0, 0, 0, 0, 3));
		body.at(0.5, 0, 1.0);
		step(walker);
		body.at(0.5, 0, 0.95);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, false, true), movement(body.applied()), "not held in place while moving back");
		body.at(0.5, 0, 0.96);
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "held once it moved back no longer");
	}

	/** Puts the body on {@link #gapPath}'s seam and in the air over the gap. */
	private void leapTheGap(PathWalker walker) {
		body.onGround = true;
		body.at(0.5, 0, 2.5);
		assertEquals(WalkStatus.WALKING, step(walker), "the run-up ended the walk");
		body.at(0.5, 0, 2.85);
		assertEquals(WalkStatus.WALKING, step(walker), "the press ended the walk");
		assertTrue(movement(body.applied()).contains("jump true"), "no leap to miss");
		body.onGround = false;
		body.at(0.5, 0.8, 4.1);
		assertEquals(WalkStatus.WALKING, step(walker), "the flight ended the walk");
	}

	/** Leaps the gap and comes down six blocks under it. */
	private WalkStatus missTheGap(PathWalker walker) {
		leapTheGap(walker);
		body.onGround = true;
		body.at(0.5, -6, 4.2);
		return step(walker);
	}

	private ManualFinder walkOverTheGap(PathWalker walker) {
		var finder = new ManualFinder();
		walker.setPace(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gapPath(2));
		return finder;
	}

	@Test
	void theThirdMissOfOneLeapEndsTheWalkStuck() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss < PathWalker.LEAP_TRIES; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker), "given up on miss " + miss);
			assertEquals(miss + 1, finder.searches.size(), "miss " + miss + " was not searched again");
			finder.searches.getLast().complete(gapPath(2));
		}
		assertEquals(WalkStatus.STUCK, missTheGap(walker), "missed three times and still walking");
		assertEquals(NEUTRAL, movement(body.applied()), "keys left held");
		assertEquals(PathWalker.LEAP_TRIES, finder.searches.size(), "the last miss was searched again");
	}

	@Test
	void aMissCountsWhenANewPathLandsWithTheBody() {
		// The goal moves on every try, and its answer lands in the flight: a path that
		// goes on over the very block the body falls to. Read against that path the
		// body would be on its way, not down short.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		int far = 7;
		for (int miss = 1; miss <= PathWalker.LEAP_TRIES; miss++) {
			body.onGround = true;
			body.at(0.5, 0, 2.4);
			step(walker);
			walker.walkTo(new Location(world, 0.5, 0, 0.5 + (far += 2)), finder, PathRule.ANY);
			leapTheGap(walker);
			finder.searches.getLast().complete(path(0, -6, 4, 0, -6, 3, 0, -6, 2));
			body.onGround = true;
			body.at(0.5, -6, 4.2);
			assertEquals(miss < PathWalker.LEAP_TRIES ? WalkStatus.WALKING : WalkStatus.STUCK, step(walker),
					"miss " + miss + " under a moving goal");
			if (miss < PathWalker.LEAP_TRIES) {
				walker.walkTo(new Location(world, 0.5, 0, 0.5 + (far += 2)), finder, PathRule.ANY);
				finder.searches.getLast().complete(gapPath(2));
			}
		}
	}

	@Test
	void aLandedLeapForgetsItsMisses() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss <= 2; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker));
			finder.searches.getLast().complete(gapPath(2));
		}
		leapTheGap(walker);
		body.onGround = true;
		body.at(0.5, 0, 5.3);
		assertEquals(WalkStatus.WALKING, step(walker), "the landing ended the walk");
		// Back over the same gap for a goal that moved: a third miss, the first since.
		walker.walkTo(new Location(world, 0.5, 0, 9.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gapPath(2));
		assertEquals(WalkStatus.WALKING, missTheGap(walker), "a landed leap kept its misses");
	}

	@Test
	void aNewWalkForgetsTheMissesOfTheLast() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int miss = 1; miss <= 2; miss++) {
			assertEquals(WalkStatus.WALKING, missTheGap(walker));
			finder.searches.getLast().complete(gapPath(2));
		}
		walker.stop();
		walkOverTheGap(walker);
		assertEquals(WalkStatus.WALKING, missTheGap(walker), "a new walk kept the last one's misses");
	}

	@Test
	void aBodyCarriedOffItsLeapHasNotMissedIt() {
		// Teleported out of the flight, ten blocks aside: a stray, searched for again,
		// however often it happens.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
			leapTheGap(walker);
			body.onGround = true;
			body.at(10.5, -6, 4.2);
			assertEquals(WalkStatus.WALKING, step(walker), "teleport " + i + " was counted as a miss");
			assertEquals(i + 1, finder.searches.size(), "teleport " + i + " was not searched again");
			finder.searches.getLast().complete(gapPath(2));
		}
	}

	@Test
	void aBodyDownOnItsPathPastTheLandingHasNotMissedIt() {
		// The path drops on past the landing: a leap too long for it comes down where
		// the walk goes anyway.
		var walker = walker();
		var finder = walkOverTheGap(walker);
		walker.stop();
		walker.walkTo(new Location(world, 0.5, -3, 7.5), finder, PathRule.ANY);
		for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
			finder.searches.getLast().complete(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5, 0, -3, 6, 0, -3, 7));
			leapTheGap(walker);
			body.at(0.5, 0.2, 5.3);
			step(walker);
			body.onGround = true;
			body.at(0.5, -3, 6.5);
			assertEquals(WalkStatus.WALKING, step(walker), "coming down on the path " + i + " times ended the walk");
			// Round again for a goal that moved.
			walker.walkTo(new Location(world, 0.5, -3, 7.5 + 2 * i), finder, PathRule.ANY);
		}
	}

	@Test
	void aPathAdoptedWhileTheBodyMovesAwayDoesNotReleaseTheLeap() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		// The goal moves while the body stands: a search starts, and is still running.
		walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "the moved goal was not searched");
		body.onGround = false;
		body.at(0.5, 0.3, 3.1);
		step(walker);
		// Its answer is adopted on the very tick the body is due to leap, still moving
		// away.
		body.at(0.5, 0.1, 3.05);
		step(walker);
		finder.searches.getLast().complete(gapPath(2));
		body.onGround = true;
		body.at(0.5, 0, 2.95);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())),
				"a new path forgot the body moved away");
	}

	@Test
	void aBodyStoppedOnItsWayBackLeapsFromThere() {
		var walker = paced(Pace.FASTEST, gapPath(2));
		body.onGround = false;
		body.at(0.5, 0.3, 3.05);
		step(walker);
		body.onGround = true;
		body.at(0.5, 0, 2.95);
		step(walker);
		assertEquals(walking(180f, false, true), headingBack(movement(body.applied())), "did not go back");
		// Someone stands on the centre: the body gets no further.
		step(walker);
		assertEquals(walking(0f, true, true), movement(body.applied()), "pushed on against what stops it");
	}

	@Test
	void aBodyPushedInItsLeapHasNotMissedIt() {
		// A hit in flight throws the body back, and a short teleport puts it a block
		// aside: it comes down under the gap, near its leap, and neither is a miss.
		for (boolean hit : new boolean[]{true, false}) {
			var walker = walker();
			body.onGround = true;
			var finder = walkOverTheGap(walker);
			for (int i = 1; i <= PathWalker.LEAP_TRIES + 1; i++) {
				leapTheGap(walker);
				if (hit) {
					body.at(0.5, 0.6, 3.8);
					step(walker);
				}
				body.onGround = true;
				body.at(hit ? 0.5 : 2.5, -6, hit ? 3.5 : 4.2);
				assertEquals(WalkStatus.WALKING, step(walker), (hit ? "hit " : "teleport ") + i + " was a miss");
				assertEquals(i + 1, finder.searches.size(), "not searched again");
				finder.searches.getLast().complete(gapPath(2));
			}
		}
	}

	// Story 7.19: a walk goes on through a drop, and through a new rule.

	private static final PathRule ANOTHER_RULE = (view, x, y, z) -> true;

	/** A ledge six levels up, a drop off it onto one block, a gap of 1 past it. */
	private Path dropThenGap() {
		return path(0, 6, 0, 0, 6, 1, 0, 6, 2, 0, 0, 3, 0, 0, 5, 0, 0, 6);
	}

	/** Walks {@link #dropThenGap} to the ledge's edge. */
	private ManualFinder walkToTheLedge(PathWalker walker) {
		var finder = new ManualFinder();
		body.at(0.5, 6, 0.5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(dropThenGap());
		step(walker);
		body.at(0.5, 6, 2.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		return finder;
	}

	/** Moves the body to the ground or the air there, for one tick. */
	private WalkStatus stepAt(PathWalker walker, boolean onGround, double y, double z) {
		body.applied();
		body.onGround = onGround;
		body.at(0.5, y, z);
		return step(walker);
	}

	@Test
	void aSearchThatLandsInMidDropWaitsForTheLanding() {
		var walker = walker();
		var finder = walkToTheLedge(walker);
		var first = walker.getPath();
		walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size());
		stepAt(walker, false, 5, 3.2);
		var second = dropThenGap();
		finder.searches.getLast().complete(second);
		stepAt(walker, false, 2, 3.5);
		assertSame(first, walker.getPath(), "a path was adopted in the fall");
		stepAt(walker, true, 0, 3.85);
		assertSame(second, walker.getPath(), "the landing did not adopt the path");
		assertEquals(walking(0f, true), movement(body.applied()), "the gap after the landing was not jumped");
	}

	@Test
	void aGoalMovedOrAPaceChangedInMidDropSearchesFromTheGround() {
		for (boolean moved : new boolean[]{true, false}) {
			var walker = walker();
			body.onGround = true;
			var finder = walkToTheLedge(walker);
			stepAt(walker, false, 5, 3.2);
			if (moved) {
				walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
			} else {
				walker.setPace(Pace.FASTEST);
			}
			stepAt(walker, false, 2, 3.4);
			assertEquals(1, finder.searches.size(), "searched in the fall, moved goal " + moved);
			stepAt(walker, true, 0, 3.6);
			assertEquals(2, finder.searches.size(), "no search once landed, moved goal " + moved);
			assertEquals(0, finder.froms.getLast().getY(), 1e-9);
		}
	}

	@Test
	void aBodyOverTheEdgeIsInItsDropThoughItStillReportsTheGround() {
		// On its first tick off the ledge a body still reports the ground its feet
		// left: a search from there would start on the floor below.
		for (boolean rewalk : new boolean[]{true, false}) {
			var walker = walker();
			body.onGround = true;
			var finder = walkToTheLedge(walker);
			body.at(0.5, 6, 3.4);
			if (rewalk) {
				walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
			} else {
				walker.setPace(Pace.FASTEST);
			}
			step(walker);
			assertEquals(1, finder.searches.size(), "searched off the edge, rewalk " + rewalk);
			stepAt(walker, false, 3, 3.5);
			stepAt(walker, true, 0, 3.6);
			assertEquals(2, finder.searches.size(), "no search once landed, rewalk " + rewalk);
		}
		var walker = walker();
		body.onGround = true;
		var finder = walkToTheLedge(walker);
		var first = walker.getPath();
		walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(dropThenGap());
		stepAt(walker, true, 6, 3.4);
		assertSame(first, walker.getPath(), "a path was adopted off the edge");
	}

	@Test
	void aBodyHeldInMidDropWithAnAnswerWaitingEndsStuck() {
		var walker = walker(5);
		var finder = walkToTheLedge(walker);
		walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(dropThenGap());
		for (int i = 0; i < 5; i++) {
			assertEquals(WalkStatus.WALKING, stepAt(walker, false, 3, 3.5), "given up at tick " + i);
		}
		assertEquals(WalkStatus.STUCK, stepAt(walker, false, 3, 3.5));
	}

	@Test
	void aRewalkOnTheRunUpStillJumpsTheGap() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		body.applied();
		walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
		assertEquals(List.of(), body.applied(), "the keys were let go");
		assertEquals(2, finder.searches.size(), "no search under the new rule");
		assertNull(walker.getPath(), "the old path passes for the new walk's");
		assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 2.85));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the due jump was not pressed");
		assertNull(walker.getPath(), "the old path passes for the new walk's");
		// The answer lands in the flight, and is adopted on the landing.
		var second = gapPath(2);
		finder.searches.getLast().complete(second);
		stepAt(walker, false, 0.8, 4.1);
		assertEquals(walking(0f, false, true), movement(body.applied()));
		assertNull(walker.getPath());
		stepAt(walker, true, 0, 5.3);
		assertSame(second, walker.getPath());
	}

	@Test
	void aRewalkInMidJumpKeepsTheKeysAndSearchesFromTheLanding() {
		var walker = walker();
		var finder = walkOverTheGap(walker);
		leapTheGap(walker);
		body.applied();
		walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
		assertEquals(List.of(), body.applied(), "the keys were let go");
		stepAt(walker, false, 0.6, 4.6);
		assertEquals(walking(0f, false, true), movement(body.applied()), "forward or sprint not held in the air");
		assertEquals(1, finder.searches.size(), "searched in the air over the gap");
		stepAt(walker, true, 0, 5.3);
		assertEquals(2, finder.searches.size(), "no search once landed");
		assertEquals(5.3, finder.froms.getLast().getZ(), 1e-9);
		assertNull(walker.getPath());
		var second = path(0, 0, 5, 0, 0, 6);
		finder.searches.getLast().complete(second);
		stepAt(walker, true, 0, 5.5);
		assertSame(second, walker.getPath());
		assertEquals(WalkStatus.ARRIVED, stepAt(walker, true, 0, 6.5));
	}

	@Test
	void aRewalkWaitsAtTheEndOfTheOldPath() {
		// The old path ends on the goal: the new walk still waits for its own path,
		// and its stuck delay counts from there.
		var walker = walker(5);
		var finder = new ManualFinder();
		var goal = new Location(world, 0.5, 0, 2.5);
		walker.walkTo(goal, finder, PathRule.ANY);
		finder.searches.getLast().complete(straight(2));
		step(walker);
		walker.rewalkTo(goal, finder, ANOTHER_RULE);
		for (int i = 0; i < 3; i++) {
			assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 0.5));
		}
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 2.5), "ended the wait at tick " + i);
			assertEquals(NEUTRAL, movement(body.applied()), "keys held in the wait");
			assertNull(walker.getPath());
		}
		assertEquals(2, finder.searches.size());
		var second = path(0, 0, 2, 0, 0, 3, 0, 0, 4);
		finder.searches.getLast().complete(second);
		assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 2.5));
		assertSame(second, walker.getPath());
		assertEquals(walking(0f, false), movement(body.applied()), "did not go on");
	}

	@Test
	void aRewalkNeverAnsweredIsStuckAtTheEndOfTheOldPath() {
		var walker = walker(5);
		var finder = new ManualFinder();
		var goal = new Location(world, 0.5, 0, 2.5);
		walker.walkTo(goal, finder, PathRule.ANY);
		finder.searches.getLast().complete(straight(2));
		step(walker);
		walker.rewalkTo(goal, finder, ANOTHER_RULE);
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 2.5));
		}
		assertEquals(WalkStatus.STUCK, stepAt(walker, true, 0, 2.5));
		assertNull(walker.getPath(), "stuck on a path the new walk never had");
	}

	@Test
	void aRewalkWithNoWayOnAlongTheOldPathWaits() {
		// A gap the new pace cannot jump, then a body that something holds back.
		for (boolean gap : new boolean[]{true, false}) {
			var walker = walker(5);
			body.onGround = true;
			var finder = walkOverTheGap(walker);
			stepAt(walker, true, 0, gap ? 2.5 : 1.5);
			if (gap) {
				walker.setPace(Pace.WALK);
			}
			walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
			for (int i = 0; i < (gap ? 4 : 8); i++) {
				assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, gap ? 2.5 : 1.5),
						"gave up at tick " + i + ", gap " + gap);
			}
			assertEquals(NEUTRAL, movement(body.applied()), "keys held in the wait, gap " + gap);
			var second = gapPath(1);
			finder.searches.getLast().complete(second);
			assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, gap ? 2.5 : 1.5));
			assertSame(second, walker.getPath());
		}
	}

	@Test
	void aRewalkLandingOnTheEndOfItsOldPathSearchesThere() {
		var walker = walker();
		var finder = new ManualFinder();
		body.at(0.5, 6, 2.5);
		walker.walkTo(new Location(world, 0.5, 0, 3.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(path(0, 6, 2, 0, 0, 3));
		step(walker);
		stepAt(walker, false, 5, 3.2);
		walker.rewalkTo(new Location(world, 0.5, 0, 3.5), finder, ANOTHER_RULE);
		stepAt(walker, false, 2, 3.4);
		assertEquals(1, finder.searches.size(), "searched in the fall");
		assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 3.5));
		assertEquals(2, finder.searches.size(), "no search from the old path's end");
		finder.searches.getLast().complete(path(0, 0, 3));
		assertEquals(WalkStatus.ARRIVED, stepAt(walker, true, 0, 3.5));
	}

	@Test
	void aRewalkWhoseSearchFailsEndsStuck() {
		var walker = walker();
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(straight(6));
		step(walker);
		walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
		assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 1.5));
		assertEquals(walking(0f, false), movement(body.applied()), "did not carry on along the old path");
		finder.searches.getLast().completeExceptionally(new IllegalStateException("rule bug"));
		assertEquals(WalkStatus.STUCK, stepAt(walker, true, 0, 1.7));
		assertEquals(NEUTRAL, movement(body.applied()));
	}

	@Test
	void aRewalkIgnoresTheAnswersOfOlderSearches() {
		for (boolean waiting : new boolean[]{true, false}) {
			var walker = walker();
			var finder = new ManualFinder();
			body.at(0.5, 0, 0.5);
			walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
			finder.searches.getLast().complete(straight(6));
			step(walker);
			walker.walkTo(new Location(world, 0.5, 0, 8.5), finder, PathRule.ANY);
			assertEquals(2, finder.searches.size());
			if (waiting) {
				finder.searches.get(1).complete(straight(8));
			}
			walker.rewalkTo(new Location(world, 0.5, 0, 8.5), finder, ANOTHER_RULE);
			assertEquals(3, finder.searches.size(), "the new walk did not search");
			finder.searches.get(1).complete(straight(8));
			assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 1.5));
			assertEquals(walking(0f, false), movement(body.applied()), "did not carry on along the old path");
			assertNull(walker.getPath(), "an older search was adopted, its answer waiting: " + waiting);
			var last = straight(8);
			finder.searches.getLast().complete(last);
			stepAt(walker, true, 0, 1.7);
			assertSame(last, walker.getPath());
		}
	}

	@Test
	void aRewalkWithNoPathToCarryOnAlongIsAWalkTo() {
		var goal = new Location(world, 0.5, 0, 6.5);
		var walker = walker();
		var finder = new ManualFinder();
		// Idle.
		walker.rewalkTo(goal, finder, PathRule.ANY);
		assertEquals(1, finder.searches.size());
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(NEUTRAL, movement(body.applied()));
		// Waiting for its first path.
		walker.rewalkTo(goal, finder, ANOTHER_RULE);
		assertEquals(2, finder.searches.size());
		finder.searches.getFirst().complete(straight(6));
		step(walker);
		assertNull(walker.getPath(), "the first search was adopted");
		finder.searches.getLast().complete(straight(6));
		stepAt(walker, true, 0, 0.5);
		assertEquals(walking(0f, false), movement(body.applied()));
		// Off its path, waiting for the way back.
		body.at(10.5, 0, 1.5);
		step(walker);
		assertEquals(3, finder.searches.size());
		walker.rewalkTo(goal, finder, PathRule.ANY);
		assertEquals(4, finder.searches.size());
		assertNull(walker.getPath());
		finder.searches.getLast().complete(path(10, 0, 1, 10, 0, 2));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertThrows(IllegalArgumentException.class, () -> walker.rewalkTo(null, finder, PathRule.ANY));
	}

	@Test
	void aFirstPathOnTheLastTickOfTheWaitIsWalked() {
		var walker = walker(5);
		var finder = new ManualFinder();
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick());
		}
		finder.searches.getLast().complete(straight(6));
		for (int i = 0; i < 4; i++) {
			assertEquals(WalkStatus.WALKING, walker.tick(), "stuck on the path's tick " + i);
		}
	}

	@Test
	void aBodyLandedOnACarpetIsNotInMidDrop() {
		// A path reads a carpet as nothing: the drop's point is the block it lies in,
		// and the body stands 0.0625 over that point.
		var walker = walker();
		var finder = new ManualFinder();
		body.at(0.5, 1, 0.5);
		walker.walkTo(new Location(world, 0.5, 0, 1.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(path(0, 1, 0, 0, 0, 1));
		step(walker);
		stepAt(walker, false, 0.4, 1.3);
		body.onGround = true;
		body.at(0.5, 0.0625, 1.4);
		walker.walkTo(new Location(world, 0.5, 0, 4.5), finder, PathRule.ANY);
		assertEquals(2, finder.searches.size(), "no search from the carpet");
		var second = path(0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4);
		finder.searches.getLast().complete(second);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(second, walker.getPath(), "the path was not adopted on the carpet");
	}

	@Test
	void aBodyOffTheLowestEdgeIsInItsDrop() {
		// Off a repeater or two layers of snow, an eighth of a block high.
		var walker = walker();
		var finder = new ManualFinder();
		body.at(0.5, 0.125, 0.5);
		walker.walkTo(new Location(world, 0.5, -3, 1.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(path(0, 1, 0, 0, -3, 1));
		step(walker);
		stepAt(walker, true, 0.125, 1.35);
		walker.walkTo(new Location(world, 0.5, -3, 4.5), finder, PathRule.ANY);
		assertEquals(1, finder.searches.size(), "searched off the edge");
	}

	@Test
	void aBodyOffTheEdgeOfADiagonalDropIsInItInAnyOfItsColumns() {
		for (double[] at : new double[][]{{1.35, 0.7}, {0.7, 1.35}, {1.2, 1.2}, {0.9, 0.9}}) {
			var walker = walker();
			var finder = new ManualFinder();
			body.onGround = true;
			body.at(0.5, 6, 0.5);
			walker.walkTo(new Location(world, 1.5, 0, 1.5), finder, PathRule.ANY);
			finder.searches.getLast().complete(path(0, 6, 0, 1, 0, 1));
			step(walker);
			body.at(at[0], 6, at[1]);
			walker.walkTo(new Location(world, 4.5, 0, 1.5), finder, PathRule.ANY);
			assertEquals(at[0] < 1 && at[1] < 1 ? 2 : 1, finder.searches.size(), "at " + at[0] + " " + at[1]);
		}
	}

	/** A walk along six points, begun again on its first with a search running. */
	private ManualFinder carryOn(PathWalker walker) {
		var finder = new ManualFinder();
		var goal = new Location(world, 0.5, 0, 6.5);
		walker.walkTo(goal, finder, PathRule.ANY);
		finder.searches.getLast().complete(straight(6));
		step(walker);
		walker.rewalkTo(goal, finder, ANOTHER_RULE);
		assertEquals(2, finder.searches.size());
		stepAt(walker, true, 0, 1.5);
		assertNull(walker.getPath());
		return finder;
	}

	@Test
	void aGoalMovedInARewalkIsSearchedOnceItsPathLanded() {
		var walker = walker();
		var finder = carryOn(walker);
		walker.walkTo(new Location(world, 0.5, 0, 9.5), finder, ANOTHER_RULE);
		assertEquals(WalkStatus.WALKING, stepAt(walker, true, 0, 1.7));
		assertEquals(walking(0f, false), movement(body.applied()), "let the old path go");
		assertEquals(2, finder.searches.size(), "two searches at once");
		assertNull(walker.getPath());
		var second = straight(6);
		finder.searches.getLast().complete(second);
		stepAt(walker, true, 0, 1.9);
		assertSame(second, walker.getPath());
		assertEquals(3, finder.searches.size(), "the moved goal was not searched");
		assertEquals(9.5, finder.goals.getLast().getZ(), 1e-9);
	}

	@Test
	void stopAndFollowEndARewalk() {
		for (boolean follow : new boolean[]{true, false}) {
			var walker = walker();
			body.at(0.5, 0, 0.5);
			var finder = carryOn(walker);
			body.applied();
			var followed = straight(4);
			if (follow) {
				walker.follow(followed);
			} else {
				walker.stop();
				assertEquals(NEUTRAL, movement(body.applied()));
			}
			finder.searches.getLast().complete(straight(6));
			assertEquals(follow ? WalkStatus.WALKING : WalkStatus.IDLE, stepAt(walker, true, 0, 1.7));
			assertSame(follow ? followed : null, walker.getPath(), "follow " + follow);
			if (follow) {
				stepAt(walker, true, 0, 2.5);
				stepAt(walker, true, 0, 3.5);
				assertEquals(WalkStatus.ARRIVED, stepAt(walker, true, 0, 4.5), "waits for a search still");
			}
		}
	}

	@Test
	void aPaceChangedInARewalkAppliesAtOnceAndIsSearchedNext() {
		var walker = walker();
		var finder = carryOn(walker);
		walker.setPace(Pace.SPRINT);
		stepAt(walker, true, 0, 1.7);
		assertEquals(walking(0f, false, true), movement(body.applied()), "not at the new pace");
		assertEquals(2, finder.searches.size());
		assertNull(walker.getPath());
		var second = straight(6);
		finder.searches.getLast().complete(second);
		stepAt(walker, true, 0, 1.9);
		assertSame(second, walker.getPath());
		assertEquals(List.of(Pace.WALK, Pace.WALK, Pace.SPRINT), finder.paces);
	}

	@Test
	void aBodyStrayedInARewalkIsSearchedFromWhereItStands() {
		// Begun again in mid-jump, its search waits for the landing, which is ten
		// blocks aside.
		var walker = walker(5);
		var finder = walkOverTheGap(walker);
		leapTheGap(walker);
		walker.rewalkTo(new Location(world, 0.5, 0, 6.5), finder, ANOTHER_RULE);
		body.onGround = true;
		body.at(10.5, 0, 4.5);
		body.applied();
		for (int i = 0; i < 10; i++) {
			assertEquals(WalkStatus.WALKING, step(walker), "gave the stray up at tick " + i);
			assertEquals(NEUTRAL, movement(body.applied()), "drove the path it left");
		}
		assertEquals(2, finder.searches.size(), "not searched once");
		assertEquals(10.5, finder.froms.getLast().getX(), 1e-9);
		assertNull(walker.getPath());
		var second = path(10, 0, 4, 10, 0, 5, 10, 0, 6);
		finder.searches.getLast().complete(second);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertSame(second, walker.getPath());
	}

	@Test
	void aRewalkInAnotherWorldLeavesTheOldPath() {
		// The body changes world while it carries on.
		var walker = walker();
		carryOn(walker);
		var other = world("other");
		body.world = other;
		assertEquals(WalkStatus.STUCK, step(walker));
		assertNull(walker.getPath());
		// And before the new walk is asked for.
		body.world = world;
		var second = walker();
		body.at(0.5, 0, 0.5);
		var finder = carryOn(second);
		body.applied();
		body.world = other;
		second.rewalkTo(new Location(other, 0.5, 0, 6.5), finder, PathRule.ANY);
		assertEquals(3, finder.searches.size());
		assertEquals(WalkStatus.WALKING, step(second));
		assertEquals(NEUTRAL, movement(body.applied()), "drove a path of the world it left");
		finder.searches.getLast().complete(new Path(
				List.of(new Location(other, 0, 0, 0), new Location(other, 0, 0, 1), new Location(other, 0, 0, 2)),
				true));
		assertEquals(WalkStatus.WALKING, step(second));
		assertEquals(walking(0f, false), movement(body.applied()));
	}

	// Story 7.22: the last tick a leap may be pressed on, and the seam of a plate
	// whose aim a post took over.

	/** The walker on the run-up of {@link #gapPath}, falling to its take-off. */
	private PathWalker fallingToTheTakeOff(int gap, double z) {
		var walker = paced(Pace.FASTEST, gapPath(gap));
		body.at(0.5, 0, 2.5);
		walker.tick();
		body.onGround = false;
		body.at(0.5, 0.04, z);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped in the air");
		body.onGround = true;
		return walker;
	}

	@Test
	void aBodyWhoseLastStepLeftTheTakeOffStillJumpsTheGap() {
		// The map's 103 16 146: down half a block onto the take-off at a run, the box
		// is off the block on the only tick with the ground flag set.
		var walker = fallingToTheTakeOff(3, 3.166);
		body.at(0.5, 0, 3.361);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(0f, true, true), movement(body.applied()), "the last tick to jump on was not used");
		// One tick later the block is gone from under the step before too.
		body.at(0.5, 0, 3.6);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped a step past the block");
	}

	@Test
	void aBodyOverTheLandingDoesNotJumpFromTheBlockItsStepLeft() {
		var walker = fallingToTheTakeOff(1, 3.25);
		body.at(0.5, 0, 3.75);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped with the box over the landing");
	}

	@Test
	void aBodyTeleportedOffTheTakeOffDoesNotJump() {
		var walker = fallingToTheTakeOff(3, 2.7);
		body.at(0.5, 0, 3.9);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped where a teleport put it down");
	}

	@Test
	void aBodyThatStartsPastTheTakeOffDoesNotJump() {
		body.at(0.5, 0, 3.4);
		var walker = paced(Pace.FASTEST, gapPath(3));
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "jumped with no step before");
	}

	@Test
	void aBodyWhoseLastStepLeftTheTakeOffOfADiagonalHopDoesNotJump() {
		var walker = hopWalker(Pace.FASTEST, new Parkour(path(0, 0, 0, 0, 0, 1, 0, 0, 2, 2, 0, 3), Set.of(3)));
		body.at(0.5, 0, 1.5);
		step(walker);
		body.at(0.5, 0, 2.5);
		step(walker);
		body.onGround = false;
		body.at(1.15, 0.04, 2.825);
		step(walker);
		body.onGround = true;
		// On the hop's line and past its seam, the box off the block along x.
		body.at(1.4, 0, 2.95);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertFalse(movement(body.applied()).contains("jump true"), "a diagonal hop left from past its block");
	}

	@Test
	void aNearLeafPlateAPostAimsAsideIsStillJumpedFromInsideThePlate() {
		// The map's 188 10 101: a post by the point before the plate aims both beside
		// it, across the walk. The panel still ends 0.1875 into its cell.
		floor(0, 0, 0, 1);
		posts.put("0 0 1", FENCE);
		leaf(0, -1, 2, BlockModel.NORTH);
		floor(0, 5, 0, 5);
		var walker = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5));
		body.at(FENCE_GAP, 0, 1.5);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(yawToAim(FENCE_GAP, 2.5), false, true), movement(body.applied()),
				"the post does not aim the plate");
		body.at(FENCE_GAP, 0, 2.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		assertEquals(walking(yawToAim(0.5, 5.5), true, true), movement(body.applied()),
				"the plate was left for a full block's seam");
	}

	@Test
	void aBodyMovingBackOnAPlateAPostAimsAsideHoldsItsPressAndStaysThere() {
		floor(0, 0, 0, 1);
		posts.put("0 0 1", FENCE);
		leaf(0, -1, 2, BlockModel.NORTH);
		floor(0, 5, 0, 5);
		var walker = paced(Pace.FASTEST, path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 5));
		body.at(FENCE_GAP, 0, 1.5);
		step(walker);
		body.onGround = false;
		body.at(FENCE_GAP, 0.1, 2.3);
		step(walker);
		body.onGround = true;
		body.at(FENCE_GAP, 0, 2.2);
		assertEquals(WalkStatus.WALKING, step(walker));
		// Toward the landing, not back to the cell's centre, which is over nothing.
		assertEquals(walking(yawToAim(0.5, 5.5), false, true), movement(body.applied()));
	}
}
