package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.astar.SearchedPath;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.EquipmentSlot;

/**
 * The fake world and body the walker is tested against, and the paths several
 * subjects walk.
 */
abstract class PathWalkerFixture {

	/** Holds the movement keys as a bot does, and records every other call. */
	static final class Recorder implements BodyControls {
		final Map<String, Object> keys = new LinkedHashMap<>();
		final List<String> calls = new ArrayList<>();
		boolean keysWritten;

		Recorder() {
			keys.put("heading", null);
			for (var key : List.of("forward", "backward", "left", "right", "jump", "sneak", "sprint")) {
				keys.put(key, false);
			}
		}

		private void hold(String key, Object value) {
			keys.put(key, value);
			keysWritten = true;
		}

		@Override
		public void setForward(boolean forward) {
			hold("forward", forward);
		}

		@Override
		public void setBackward(boolean backward) {
			hold("backward", backward);
		}

		@Override
		public void setLeft(boolean left) {
			hold("left", left);
		}

		@Override
		public void setRight(boolean right) {
			hold("right", right);
		}

		@Override
		public void setJump(boolean jump) {
			hold("jump", jump);
		}

		@Override
		public void setSneak(boolean sneak) {
			hold("sneak", sneak);
		}

		@Override
		public void setSprint(boolean sprint) {
			hold("sprint", sprint);
		}

		@Override
		public void setHeading(Float yaw) {
			hold("heading", yaw);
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
	static final class FakeBody implements Body {
		World world;
		final ControlArbiter arbiter;
		final Recorder recorder = new Recorder();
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

		/**
		 * Replays the writes that won since the last call.
		 *
		 * @return every movement key as it is held now, if one was written, then the
		 *         other calls in replay order
		 */
		List<String> applied() {
			recorder.keysWritten = false;
			recorder.calls.clear();
			arbiter.applyTo(recorder);
			var applied = new ArrayList<String>();
			if (recorder.keysWritten) {
				recorder.keys.forEach((key, value) -> applied.add(key + " " + value));
			}
			applied.addAll(recorder.calls);
			return applied;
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
	record Path(List<Location> points, boolean reaches) implements PathResult {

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
	static final class ManualFinder implements PathFinder {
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

	static final List<String> NEUTRAL = List.of("heading null", "forward false", "backward false", "left false",
			"right false", "jump false", "sneak false", "sprint false");

	final World world = world("w");

	final FakeBody body = new FakeBody(world).at(0.5, 0, 0.5);

	/** Closed doors of the fake world, by "x y z". */
	final Set<String> closedDoors = new HashSet<>();

	boolean onMain = true;

	/** Blocks of the fake world a head does not pass, by "x y z". */
	final Set<String> solid = new HashSet<>();

	/**
	 * Water cells of the fake world, as {@link PathWalker.Clearance#water} reads
	 * them, by "x y z" (Story 7.17's Package W0).
	 */
	final Set<String> water = new HashSet<>();

	/**
	 * Flow levels of the {@link #water} cells, as
	 * {@link PathWalker.Clearance#waterLevel} reads them, by "x y z"; a cell with
	 * no entry stands like a source (Story 7.17's Package W0).
	 */
	final Map<String, Integer> waterLevels = new HashMap<>();

	/** Doors of the fake world, open or closed, by "x y z". */
	final Set<String> anyDoors = new HashSet<>();

	/**
	 * Blocks of the fake world a body slides down, as a ladder or vine, by "x y z".
	 */
	final Set<String> climbable = new HashSet<>();

	/** The faces a body in {@link #climbable} blocks presses into, by "x y z". */
	final Map<String, Integer> climbFaces = new HashMap<>();

	/** Blocks of the fake world a body climbs with jump or sneak, by "x y z". */
	final Set<String> scaffolding = new HashSet<>();

	/**
	 * Blocks of the fake world that are neither floors nor passable, by "x y z".
	 */
	final Set<String> blocked = new HashSet<>();

	/**
	 * Posts of the fake world, as a fence or a wall, by "x y z", with the footprint
	 * their boxes cover in the block.
	 */
	final Map<String, BlockModel.Footprint> posts = new HashMap<>();

	/** Partial floors of the fake world among {@link #solid}, by "x y z". */
	final Map<String, Reading> floors = new HashMap<>();

	/**
	 * Open trapdoor plates of the fake world, by "x y z", with the face their leaf
	 * stands against ({@link BlockModel#NORTH} and so on), or 0 for a plate as thin
	 * along one axis as along the other: a full box.
	 */
	final Map<String, Integer> leaves = new HashMap<>();

	/** World reads of the line checks: kind and view reads. */
	int lineReads;

	/** Blocks a test must not have read, by "x y z". */
	final Set<String> unread = new HashSet<>();

	/** Block data the fake world's view returns everywhere. */
	static final BlockData ANY_DATA = (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(),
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
	final PathWalker.Clearance clearance = new PathWalker.Clearance() {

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
			assertFalse(unread.contains(key), "read the block at " + key);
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
			assertFalse(unread.contains(x + " " + y + " " + z), "read the shape at " + x + " " + y + " " + z);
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

	final PathWalker.Doors doors = (w, x, y,
			z) -> closedDoors.contains(x + " " + y + " " + z) ? block(x + " " + y + " " + z) : null;

	PathWalker walker(int stuckTicks) {
		return new PathWalker(body, stuckTicks, () -> onMain, doors, clearance);
	}

	PathWalker walker() {
		return walker(PathWalker.DEFAULT_STUCK_TICKS);
	}

	static World world(String name) {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getName", "toString" -> name;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	Block block(String name) {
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
	Path path(boolean reaches, int... xyz) {
		var points = new ArrayList<Location>();
		for (int i = 0; i < xyz.length; i += 3) {
			points.add(new Location(world, xyz[i], xyz[i + 1], xyz[i + 2]));
		}
		return new Path(points, reaches);
	}

	Path path(int... xyz) {
		return path(true, xyz);
	}

	/** The search's own path over the fake world, which it reads without water. */
	HintedPathResult searched(Pace pace, int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
		return searched(PathRule.ANY, pace, fromX, fromY, fromZ, toX, toY, toZ);
	}

	HintedPathResult searched(PathRule rule, Pace pace, int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
		return SearchedPath.find(new SearchedPath.Blocks() {
			@Override
			public Reading read(int x, int y, int z) {
				return clearance.read(world, x, y, z);
			}

			@Override
			public BlockModel.Footprint footprint(int x, int y, int z) {
				return clearance.footprint(world, x, y, z);
			}

			@Override
			public boolean climbable(int x, int y, int z) {
				return clearance.climbable(world, x, y, z);
			}

			@Override
			public int climbFaces(int x, int y, int z) {
				return clearance.climbFaces(world, x, y, z);
			}
		}, rule, pace, new Location(world, fromX, fromY, fromZ), new Location(world, toX, toY, toZ));
	}

	/** The keys held after a walking tick heading at {@code yaw}. */
	static List<String> walking(float yaw, boolean jump) {
		return walking(yaw, jump, false);
	}

	/** The keys held after a walking tick heading at {@code yaw}, at a pace. */
	static List<String> walking(float yaw, boolean jump, boolean sprint) {
		return List.of("heading " + yaw, "forward true", "backward false", "left false", "right false", "jump " + jump,
				"sneak false", "sprint " + sprint);
	}

	static List<String> movement(List<String> applied) {
		return applied.stream().filter(c -> !c.startsWith("look") && !c.startsWith("useItemOn")).toList();
	}

	/** A straight flat path along +Z, from z 0 to {@code to}, at x 0 and y 0. */
	Path straight(int to) {
		var xyz = new int[(to + 1) * 3];
		for (int z = 0; z <= to; z++) {
			xyz[z * 3 + 2] = z;
		}
		return path(xyz);
	}

	PathWalker fastest(Path path) {
		var walker = walker();
		walker.setPace(Pace.FASTEST);
		walker.follow(path);
		return walker;
	}

	/**
	 * A flat path along +Z at x 0, y 0, from z 0 to the take-off at z 2, then over
	 * a gap of {@code gap} blocks to the landing and one point further.
	 */
	Path gapPath(int gap) {
		int landing = 3 + gap;
		return path(0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, landing, 0, 0, landing + 1);
	}

	PathWalker paced(Pace pace, Path path) {
		var walker = walker();
		walker.setPace(pace);
		walker.follow(path);
		return walker;
	}

	static float yaw(List<String> movement) {
		return Float.parseFloat(movement.getFirst().substring("heading ".length()));
	}

	/** Floors the fake world under feet level 0 over a box of columns. */
	void floor(int x1, int z1, int x2, int z2) {
		for (int x = x1; x <= x2; x++) {
			for (int z = z1; z <= z2; z++) {
				solid.add(x + " -1 " + z);
			}
		}
	}

	/** The open room: a floor from (-1, -1) to (13, 6). */
	void room() {
		floor(-1, -1, 13, 6);
	}

	/**
	 * The A* path across the room from (0, 0) to (12, 5) at feet level 0: diagonal
	 * to (5, 5), then along +X. Point {@code i} is (i, i) up to 5, then (i, 5).
	 */
	Path roomPath() {
		var xyz = new int[13 * 3];
		for (int i = 0; i <= 12; i++) {
			xyz[i * 3] = i;
			xyz[i * 3 + 2] = Math.min(i, 5);
		}
		return path(xyz);
	}

	/** The walker's yaw from the body toward the centre of block column (x, z). */
	float yawTo(int x, int z) {
		return (float) Math.toDegrees(Math.atan2(-(x + 0.5 - body.x), z + 0.5 - body.z)) + 0f;
	}

	/** Ticks the walker and @return the heading it wrote. */
	float headingAfterTick(PathWalker walker) {
		walker.tick();
		return yaw(movement(body.applied()));
	}

	/** Walks to {@code path}'s last point with {@code rule}, on {@code path}. */
	PathWalker walkWith(PathRule rule, Path path) {
		var walker = walker();
		var finder = new ManualFinder();
		var last = path.getFinalPoint();
		walker.walkTo(new Location(world, last.getX() + 0.5, last.getY(), last.getZ() + 0.5), finder, rule);
		finder.searches.getLast().complete(path);
		return walker;
	}

	static final Reading SLAB = new Reading(Kind.FLOOR, 0.5, 0.5, 0);

	/** Makes the fake world's block at "x y z" a partial floor. */
	void partial(String key, Reading reading) {
		solid.add(key);
		floors.put(key, reading);
	}

	/**
	 * A path with hints: {@link PathMove#SNEAK} and {@link PathMove#CLIMB} at the
	 * given indices, else walks.
	 */
	record Hinted(Path path, Set<Integer> sneaks, Set<Integer> climbs) implements HintedPathResult {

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

	/** The keys held after a sneaking tick heading at {@code yaw}. */
	static List<String> sneaking(float yaw) {
		return List.of("heading " + yaw, "forward true", "backward false", "left false", "right false", "jump false",
				"sneak true", "sprint false");
	}

	/** A fence post's footprint: its 4/16-wide column, centred in the block. */
	static final BlockModel.Footprint FENCE = new BlockModel.Footprint(0.375, 0.625, 0.375, 0.625);

	/**
	 * The middle of the gap beside a {@link #FENCE} post, in the block to its +Z
	 * side: {@code BlockModel.postGap} gives {0.925, 1.25} for it, walked past
	 * along +X, passing the post to the high end of Z.
	 */
	static final double FENCE_GAP = 1.0875;

	/** The walker's yaw from the body toward an aim off the block centres. */
	float yawToAim(double x, double z) {
		return (float) Math.toDegrees(Math.atan2(-(x - body.x), z - body.z)) + 0f;
	}

	/** A north-south pane's footprint: 2/16 wide across x, full depth in z. */
	static final BlockModel.Footprint PANE_NS = new BlockModel.Footprint(7 / 16.0, 9 / 16.0, 0, 1);

	/**
	 * The middle of the gap beside a {@link #PANE_NS} post, on its -X side:
	 * {@code BlockModel.postGap} gives {-0.25, 0.1375} for it.
	 */
	static final double PANE_GAP_MINUS = -0.05625;

	/** The plate of an open trapdoor leaf against {@code face}, in its block. */
	static BlockModel.Footprint plate(int face) {
		return switch (face) {
			case BlockModel.NORTH -> new BlockModel.Footprint(0, 1, 0, 3 / 16.0);
			case BlockModel.SOUTH -> new BlockModel.Footprint(0, 1, 13 / 16.0, 1);
			case BlockModel.WEST -> new BlockModel.Footprint(0, 3 / 16.0, 0, 1);
			case BlockModel.EAST -> new BlockModel.Footprint(13 / 16.0, 1, 0, 1);
			default -> BlockModel.Footprint.FULL;
		};
	}

	/** A leaf plate at (x, y, z), its leaf against {@code face}. */
	void leaf(int x, int y, int z, int face) {
		leaves.put(x + " " + y + " " + z, face);
	}

	/**
	 * Asserts a walking tick: the heading, forward held, the jump and sprint given.
	 */
	static void assertKeys(double yaw, boolean jump, boolean sprint, List<String> movement) {
		// A zero x or z offset is written as -180 or 180: the same heading.
		double heading = Math.abs(yaw) == 180 ? Math.abs(yaw(movement)) : yaw(movement);
		assertEquals(yaw, heading, 0.01, "heading: " + movement);
		assertTrue(movement.containsAll(List.of("forward true", "jump " + jump, "sprint " + sprint, "sneak false")),
				"keys: " + movement);
	}

	/**
	 * The moss carpet the hedge's leaves wear at 186 11 103: {@code BlockModel}
	 * reads it passable, with no floor of its own, so it never bounds a band.
	 */
	static final Reading WEAR = Reading.OPEN;

	/** Ticks the walker once, after dropping the writes of earlier ticks. */
	WalkStatus step(PathWalker walker) {
		body.applied();
		return walker.tick();
	}

	/** Clears the fake world's blocks and the body's ground for the next case. */
	void clearWorld() {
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

	/** Puts the body on {@link #gapPath}'s seam and in the air over the gap. */
	void leapTheGap(PathWalker walker) {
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

	ManualFinder walkOverTheGap(PathWalker walker) {
		var finder = new ManualFinder();
		walker.setPace(Pace.FASTEST);
		body.at(0.5, 0, 0.5);
		walker.walkTo(new Location(world, 0.5, 0, 6.5), finder, PathRule.ANY);
		finder.searches.getLast().complete(gapPath(2));
		return finder;
	}
}
