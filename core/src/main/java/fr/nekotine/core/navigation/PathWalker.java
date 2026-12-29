package fr.nekotine.core.navigation;

import static fr.nekotine.core.util.MathUtil.pitch;
import static fr.nekotine.core.util.MathUtil.yaw;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import fr.nekotine.core.navigation.physics.ParkourReach;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Door;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Drives a {@link Body} along a path, like a vanilla mob follows its own, but
 * with a player's moves: straight lines across open ground, sprint-jumps, gap
 * jumps and parkour hops, ladders, vines and scaffolding, water, thin posts and
 * wooden doors. It holds keys, through {@link ControlPriority#WALKER}: the
 * body's own physics move it.
 *
 * <h2>Tick</h2>
 *
 * <p>
 * The walker has no listener or task of its own: its caller calls
 * {@link #tick()} once per body tick, from the body's tick event (for a bot,
 * {@code BotTickEvent}), so its writes apply that same tick. {@link #tick()}
 * says where the walk stands, then chooses one move, and each move is one
 * method: {@link #exitDrive} out of the water onto a bank, {@link #climb},
 * {@link #runUp}, {@link #leapOffRungs} and {@link #fly} for a leap,
 * {@link #walkLine}, {@link #dropOntoPlate} and {@link #walk}. Each tick spent
 * {@link WalkStatus#WALKING} writes the whole movement group, and a move also
 * looks at the next point and right-clicks a closed wooden door there. A walk
 * that ends writes neutral keys once, then nothing until it gets a new path or
 * goal.
 *
 * <h2>Pace</h2>
 *
 * <p>
 * {@link #setPace} picks the pace, {@link Pace#WALK} by default. It is kept
 * across walks, and a change applies from the next tick, also mid-walk.
 * <ul>
 * <li>{@link Pace#WALK}: sprint released, also for a gap that needs it.</li>
 * <li>{@link Pace#SPRINT}: sprint held, whatever {@link Body#canSprint()}: a
 * bot starts sprinting only when a vanilla client could.</li>
 * <li>{@link Pace#FASTEST}: sprint, and sprint-jumps where there is room; a
 * walk while {@link Body#canSprint()} is false.</li>
 * </ul>
 *
 * <h2>Paths</h2>
 *
 * <p>
 * Any {@link PathResult} works, a {@link PathFinder}'s or a vanilla mob's. It
 * is read once ({@link #readTrack}) and never changed, and
 * {@link PathResult#getNextPointIndex()} is ignored: the walker keeps its own
 * cursor, from the first point after the one nearest the body. Each move is
 * told from the points and the blocks, as {@link BlockModel} reads them, for
 * the point and the one before it:
 * <ul>
 * <li>on its level or a block up: a walk, or a step, jumped if it is higher
 * than {@link Body#getStepHeight()};</li>
 * <li>lower: a drop, walked off, reached once landed;</li>
 * <li>more than one block along one axis: a gap jump, reached once landed;</li>
 * <li>a level up or down the same column of climbable blocks: a climb;</li>
 * <li>with a floor at its head: sneaked under.</li>
 * </ul>
 * A {@link HintedPathResult} also names what these do not tell: a
 * {@link PathMove#PARKOUR} hop, off both axes, under a low ceiling, round a
 * wall pillar (a <em>neo</em>) or off a ladder, and any other
 * {@link PathMove#CLIMB} or {@link PathMove#SNEAK} point. It says of each hop
 * how far it flies, where it lands beside posts and what it goes round, a
 * {@link Hop}, which the walker does not look for in the blocks: a path with a
 * {@code PARKOUR} point and no {@code Hop} for it is refused.
 *
 * <p>
 * Points are aimed at their block centre, except past a post and on the plate
 * of an open trapdoor or iron door (a <em>leaf</em>), which are aimed at the
 * middle of the band a body fits in.
 *
 * <h2>The body</h2>
 *
 * <p>
 * The body's {@link Body#getScale() size}, {@link Body#getGravity() gravity}
 * and {@link Body#getStepHeight() step height} are read on each tick, and may
 * change in the middle of a walk. They set its box, where it aims beside a post
 * or on a plate, how it flies and where it floats. Which hops it is given is
 * the path's: a search reckons them for a normal player.
 *
 * <h2>Lines</h2>
 *
 * <p>
 * Rather than aim at each point in turn (45° zigzags), the walker heads in a
 * straight line for the furthest point it can reach, at most
 * {@value #LOOKAHEAD} past the current one, over walks and 1-block steps up
 * only. {@link PathLine} says when the blocks allow one. In {@link #walkTo},
 * the walker's rule applies as in a search: its {@link PathRule#passage}
 * overrides the blocks, {@link PathRule#allows} must hold for each column
 * swept, and {@link PathRule#cost} must be 0 there except at the points the
 * lines replace. On a path given to {@link #follow}, the rule is
 * {@link PathRule#ANY}.
 *
 * <h2>Status</h2>
 *
 * <p>
 * {@link WalkStatus#ARRIVED}: the body stands within {@value #ARRIVAL_RADIUS}
 * blocks horizontally of the final point's aim, at its level, and the path
 * reaches its goal. {@link WalkStatus#STUCK}:
 * <ul>
 * <li>at the end of a path whose {@link PathResult#canReachFinalPoint()} is
 * false;</li>
 * <li>for the stuck delay, the body reached no new point and got no
 * {@value #PROGRESS_STEP} block closer to the current one;</li>
 * <li>on the take-off of a leap the body cannot fly, for want of sprint
 * mostly;</li>
 * <li>walking to a goal, the same leap came down short {@value #LEAP_TRIES}
 * times;</li>
 * <li>a bank it could not climb out of the water onto;</li>
 * <li>a search the walk needs failed, or found no path in the stuck delay.</li>
 * </ul>
 *
 * <h2>Goal</h2>
 *
 * <p>
 * {@link #walkTo} walks to a goal through a {@link PathFinder}, asked for the
 * pace and the body's step height, or for {@link Pace#WALK} while the body
 * cannot sprint. Called again while walking, it only moves the goal: a new
 * search starts once the goal is {@value #RESEARCH_DISTANCE} block or more from
 * the last searched one, or the pace changes, with no search in flight and the
 * body not in the air over a gap or a drop. The body follows the old path until
 * the new one lands, and is not stopped in between; a search that fails keeps
 * the old path. A body that strays more than {@link #OFF_PATH_DISTANCE} blocks
 * from its path, or settles in water its path does not cross, is searched for
 * from where it is, and coasts until then. {@link #rewalkTo} starts a new walk,
 * under another rule say, without stopping the body.
 *
 * <p>
 * The same world and inputs give the same walk. Main thread only:
 * {@link #follow}, {@link #walkTo}, {@link #rewalkTo}, {@link #stop},
 * {@link #setPace} and {@link #tick} throw {@link IllegalStateException} off
 * it. Exceptions thrown while ticking (by the body or the finder) propagate to
 * the caller.
 */
public final class PathWalker {

	/** Default stuck delay, in ticks. */
	public static final int DEFAULT_STUCK_TICKS = 40;

	/** How close, horizontally, the body must stand to the final point. */
	public static final double ARRIVAL_RADIUS = 0.5;

	/** The gain toward the current point that counts as progress, in blocks. */
	public static final double PROGRESS_STEP = 0.1;

	/** How far, horizontally, from a step the body jumps, in blocks. */
	public static final double STEP_REACH = 1.2;

	/**
	 * How far from a stretch's line the body may stand to sprint-jump, in blocks:
	 * with half the body's width (0.3), its box stays inside the stretch's columns.
	 */
	public static final double LINE_TOLERANCE = 0.2;

	/**
	 * How far past the take-off block's centre, along the leap, the body jumps, in
	 * blocks. Its box leaves the block past 0.8, so a body moving up to 0.5 block a
	 * tick still jumps from the block. {@code ParkourReachIT} measured the reach of
	 * hops from this seam, which the search counts from too.
	 */
	public static final double GAP_TAKEOFF = ParkourReach.GAP_TAKEOFF;

	/**
	 * How far apart, centre to centre, the blocks of a gap may be for a walking
	 * body to make it, in blocks: the walking leap {@code ParkourReachIT} measured,
	 * 1.85 past the seam, and what {@link ParkourReach#charged} takes off that
	 * distance.
	 */
	public static final double PARKOUR_WALK_REACH = ParkourReach.WALK_REACH + 0.5 + BlockModel.BODY_HALF_WIDTH;

	/**
	 * How far off the line of a leap the body may be and leap still, in blocks. The
	 * flight keeps that offset, and a landing block holds the box with 0.2 to spare
	 * on each side.
	 */
	public static final double HOP_ALIGNMENT = 0.2;

	/**
	 * How far short of a neo's pillar the box may be and count as against it, in
	 * blocks: a run-up settles within a hair of the face.
	 */
	private static final double NEO_CONTACT = 0.05;

	/** {@link #NEO_CONTACT}, for a swimmer against the wall of a bank. */
	private static final double BANK_CONTACT = 0.05;

	/** {@link #NEO_CONTACT}, for a body stopped by a rise. */
	private static final double RISE_CONTACT = 0.05;

	/**
	 * How long a body may try to climb onto one bank, in ticks: half its breath.
	 */
	private static final int EXIT_TICKS = SwimReach.AIR_MAX / SwimReach.AIR_LOSS_PER_TICK / 2;

	/**
	 * What {@link #BREATH_GUARD} adds to the bare climb, in ticks: a tenth of
	 * {@link SwimReach#AIR_MAX}, two blocks of rise, for a body that first comes
	 * out of its dip. Provisional, until a drowning is measured.
	 */
	private static final int BREATH_GUARD_MARGIN = 15;

	/**
	 * The air, in ticks, at which a body under water swims up whatever its move:
	 * what the tallest rise a path plans costs, {@link SwimReach#MAX_RISE} levels
	 * at {@link SwimReach#RISE_WALK_SPEED} (115 ticks), and a margin. A
	 * {@link Body} that tracks no breath reports a dry one at
	 * {@link Body#FULL_AIR}, and is never guarded.
	 */
	public static final int BREATH_GUARD = (int) Math.ceil(SwimReach.MAX_RISE / SwimReach.RISE_WALK_SPEED)
			+ BREATH_GUARD_MARGIN;

	/**
	 * How many ticks without {@link #EXIT_RISE_GAIN} fail a rise along a bank. Six
	 * ticks of a real rise, measured at 0.13 block a tick, clear half a block; the
	 * surface's bob gains 0.03 a tick at most. Provisional, until failed rises are
	 * measured.
	 */
	private static final int EXIT_RISE_STALL = 6;

	/**
	 * What a tick of a rise along a bank must gain, in blocks: under the measured
	 * 0.13, over the bob's few hundredths. Provisional.
	 */
	private static final double EXIT_RISE_GAIN = 0.05;

	/**
	 * How far a hop onto a leaf's plate still goes once it brakes, in multiples of
	 * its last step. Losing a tenth of its speed and the key's own push each tick,
	 * a body covers about three times that step: 0.85 block from a sprint's 0.29 a
	 * tick, 0.45 from a walk's 0.15. A little more, for the fall after the brake.
	 */
	private static final double HOP_BRAKE = 3.1;

	/**
	 * How many times one walk to a goal may come down short of the same leap before
	 * it ends {@link WalkStatus#STUCK}: each miss before is answered by a new
	 * search, which offers the same leap again.
	 */
	public static final int LEAP_TRIES = 3;

	/**
	 * How far behind the take-off block's centre, on each axis of the leap, a body
	 * going back for its run-up aims, in blocks: past the centre it must reach, so
	 * its heading does not turn about as it comes level with it.
	 */
	private static final double RUN_UP_BACK = 0.1;

	/**
	 * The longest step that may have carried a body off its take-off, in blocks:
	 * twice what a sprint-jump's first tick covers. A longer one is a teleport.
	 */
	private static final double STEP_OFF = 1;

	/**
	 * The step along the leap, in blocks a tick, under which a body moves away from
	 * its landing: a hair below zero, so a body at rest leaps at once.
	 */
	private static final double BACKWARD_STEP = -1e-6;

	/**
	 * How much a body in flight may gain on its own, in blocks a tick along one
	 * axis: more was given to it, by a knockback or a teleport. The air's own input
	 * gains it 0.026 at a sprint, a knockback several tenths.
	 */
	private static final double FLIGHT_GAIN = 0.1;

	/** Ticks between two right-clicks on the same closed door. */
	public static final int DOOR_RETRY_TICKS = 10;

	/** How far the goal must move from the last searched goal to search again. */
	public static final double RESEARCH_DISTANCE = 1;

	/**
	 * How far from its path the body may settle before it is searched for again, in
	 * blocks. Wide on purpose: a false stray costs a search, a missed one the walk.
	 * A walked drop lands up to about two blocks wide of the line between its
	 * points, more with speed; a knockback or a leap that falls short stays inside
	 * four.
	 */
	public static final double OFF_PATH_DISTANCE = 4;

	/**
	 * How many path points past the current one the walker looks at for a straight
	 * line.
	 */
	public static final int LOOKAHEAD = 12;

	/** The most lines the walker checks against the blocks in one tick. */
	public static final int MAX_LINE_CHECKS = 4;

	/**
	 * What is added to the body's half-width (0.3) when a line is checked, and how
	 * far from its line the body may stray before it falls back to the path, in
	 * blocks.
	 */
	public static final double LINE_MARGIN = 0.2;

	/**
	 * How far before a rise on a line, along it, a walking body jumps, in blocks,
	 * from where its widened box first overlaps the higher column. Square on, its
	 * centre is then 0.9 to 1.1 block from the edge, and its jump, about 0.4 block
	 * of travel before it is a block up, clears it.
	 */
	public static final double RISE_REACH = 0.6;

	/**
	 * {@link #RISE_REACH} for a sprinting body, whose jump travels about 1 block
	 * before it is a block up, and 2.2 before it comes back down to it (measured on
	 * a bot in {@code PathWalkerIT}).
	 */
	public static final double SPRINT_RISE_REACH = 1.3;

	/** How much shorter than the path stretch it replaces a line must be. */
	private static final double LINE_GAIN = 1e-3;

	/** Tolerance on the body's height when telling its block level. */
	private static final double LEVEL_EPSILON = 1e-3;

	/** What a tick on ordinary ground leaves of a body's step: 0.6 of 0.91. */
	private static final double GROUND_KEPT = 0.546;

	/** What a walk's forward key adds to a body's step on ordinary ground. */
	private static final double GROUND_PUSH = 0.098;

	/** What a sprint's forward key adds to it. */
	private static final double SPRINT_GROUND_PUSH = 0.1274;

	/**
	 * What a body pressed into a climbable's face rises in a tick, before gravity.
	 */
	private static final double CLIMB_RISE = 0.2;

	/** A jump's first rise, and what a sprinting one adds to the body's step. */
	private static final double JUMP_RISE = 0.42;
	private static final double SPRINT_JUMP_PUSH = 0.2;

	/**
	 * The step along one axis, in a tick, under which a body counts as at rest.
	 */
	private static final double AT_REST = 0.02;

	/** What the forward or backward key adds to a body's step in the air. */
	private static final double AIR_PUSH = 0.0196;

	/** What the forward key adds to a sprinting body's step in the air. */
	private static final double SPRINT_AIR_PUSH = 0.0255;

	/** What a tick in the air leaves of a body's step. */
	private static final double AIR_KEPT = 0.91;

	/** What a tick leaves of a body's rise, once gravity took its part. */
	private static final double FALL_KEPT = 0.98;

	/**
	 * The least gravity a flight is reckoned with, vanilla's under slow falling: a
	 * body with none never comes down.
	 */
	private static final double LEAST_GRAVITY = 0.01;

	/**
	 * How far above the bottom of an edge's floor block a body still stands at the
	 * edge's level: between a carpet (0.0625), which a path reads as nothing, and
	 * the lowest floors (0.125, a repeater or two layers of snow).
	 */
	private static final double LOWEST_EDGE = 0.1;

	/**
	 * How far outside a band a body still stands in it: a body set down on its edge
	 * is not held out by rounding.
	 */
	private static final double BAND_EPSILON = 1e-6;

	/**
	 * How far above a body's feet the water's top is for the body to float, in
	 * blocks, for a body of size 1. Measured: 0.521 at least for a body bobbing on
	 * a source, 0.389 for one standing on a waterlogged slab.
	 */
	private static final double AFLOAT_DEPTH = 0.45;

	/** Reads closed wooden doors in the world; a seam for tests. */
	@FunctionalInterface
	interface Doors {

		/**
		 * @return the block at that position if it is a closed wooden door, otherwise
		 *         {@code null}
		 */
		Block closedDoor(World world, int x, int y, int z);
	}

	/** The live world's closed wooden doors. */
	static final Doors WORLD_DOORS = (world, x, y, z) -> {
		var block = world.getBlockAt(x, y, z);
		if (Tag.WOODEN_DOORS.isTagged(block.getType()) && block.getBlockData() instanceof Door door && !door.isOpen()) {
			return block;
		}
		return null;
	};

	/**
	 * Reads the blocks a sprint-jump needs clear and a line crosses, those a climb
	 * or a scaffolding ascent holds or slides on, and those that hold water; a seam
	 * for tests.
	 */
	interface Clearance {

		/** @return whether a body's head passes through the block at that position */
		boolean passable(World world, int x, int y, int z);

		/**
		 * @return whether the cell at that position holds water: a water block at any
		 *         flow level, a bubble column, a water plant (seagrass or kelp), or a
		 *         waterlogged block; not lava. Read from the live block:
		 *         {@link BlockModel} says what a body passes, not what carries it.
		 *         {@link #waterLevel} says how high the water stands
		 */
		default boolean water(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return the flow {@code level} of the water block at that position: 0 for a
		 *         source through 7 for the shallowest stand, 8 and above for falling
		 *         water; 0 for any other block, wet or dry, whose water (if it holds
		 *         any) stands like a source's
		 */
		default int waterLevel(World world, int x, int y, int z) {
			return 0;
		}

		/** @return whether the block at that position is a door, open or closed */
		boolean door(World world, int x, int y, int z);

		/**
		 * @return whether a body in the block at that position slides down it; not
		 *         scaffolding, which a body only descends while sneaking
		 */
		default boolean climbable(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return whether the block at that position is a scaffolding a body climbs by
		 *         holding jump or sneak; not a bottom block, which is a plain floor
		 */
		default boolean scaffolding(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return for a {@link #climbable} block, the {@link BlockModel#NORTH},
		 *         {@link BlockModel#EAST}, {@link BlockModel#SOUTH} or
		 *         {@link BlockModel#WEST} faces a body in it presses into to climb (a
		 *         ladder's wall side, a vine's attached faces); 0 by default
		 */
		default int climbFaces(World world, int x, int y, int z) {
			return 0;
		}

		/**
		 * @return what the block at that position is to the body, as A* reads it
		 *         ({@link BlockModel#read}), before any rule override;
		 *         {@link Kind#BLOCKED} where it is not known
		 */
		Reading read(World world, int x, int y, int z);

		/**
		 * @return the area of the block's collision boxes on the horizontal plane, in
		 *         block coordinates, as A* reads it
		 *         ({@link BlockModel#footprint(org.bukkit.block.data.BlockData, org.bukkit.World)});
		 *         the full block where it is not known or has no box
		 */
		default BlockModel.Footprint footprint(World world, int x, int y, int z) {
			return BlockModel.Footprint.FULL;
		}

		/** @return the world's blocks, as a rule reads them */
		BlockView view(World world);
	}

	/** The live world's blocks. */
	static final Clearance WORLD_CLEARANCE = new Clearance() {

		@Override
		public boolean passable(World world, int x, int y, int z) {
			return world.getBlockAt(x, y, z).isPassable();
		}

		@Override
		public boolean water(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			if (data == null) {
				return false;
			}
			// Not BlockModel: it says what a body passes, not what carries it, and leaves
			// out bubble columns and waterlogged blocks.
			var material = data.getMaterial();
			if (material == Material.WATER || material == Material.BUBBLE_COLUMN || material == Material.SEAGRASS
					|| material == Material.TALL_SEAGRASS || material == Material.KELP
					|| material == Material.KELP_PLANT) {
				return true;
			}
			return data instanceof Waterlogged logged && logged.isWaterlogged();
		}

		@Override
		public int waterLevel(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			if (data != null && data.getMaterial() == Material.WATER && data instanceof Levelled levelled) {
				return levelled.getLevel();
			}
			return 0;
		}

		@Override
		public boolean door(World world, int x, int y, int z) {
			return Tag.DOORS.isTagged(world.getBlockAt(x, y, z).getType());
		}

		@Override
		public boolean climbable(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			if (data == null) {
				return false;
			}
			// Tag.CLIMBABLE holds scaffolding, which a body does not slide down.
			var material = data.getMaterial();
			return material != Material.SCAFFOLDING && Tag.CLIMBABLE.isTagged(material);
		}

		@Override
		public boolean scaffolding(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			// BlockModel tells a bottom block, a plain floor, from the rest.
			return data != null && data.getMaterial() == Material.SCAFFOLDING
					&& BlockModel.read(data, world).kind() == Kind.SCAFFOLD;
		}

		@Override
		public int climbFaces(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			return data == null ? 0 : BlockModel.climbFaces(data, world);
		}

		@Override
		public Reading read(World world, int x, int y, int z) {
			return BlockModel.read(view(world), data -> BlockModel.read(data, world), x, y, z);
		}

		@Override
		public BlockModel.Footprint footprint(World world, int x, int y, int z) {
			// The very constant: a panel or scaffolding under a carpet, see BlockModel.
			if (read(world, x, y, z) == Reading.FULL_FLOOR) {
				return BlockModel.Footprint.FULL;
			}
			var footprint = BlockModel.footprint(data(world, x, y, z), world);
			return footprint == null ? BlockModel.Footprint.FULL : footprint;
		}

		@Override
		public BlockView view(World world) {
			return (x, y, z) -> data(world, x, y, z);
		}

		/**
		 * @return the block data, or {@code null} outside the world or a loaded chunk
		 */
		private static BlockData data(World world, int x, int y, int z) {
			if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) {
				return null;
			}
			return world.getBlockAt(x, y, z).getBlockData();
		}
	};

	/**
	 * What a tick did about a bank the body cannot climb (see {@link #exitDrive}).
	 */
	private enum Exit {

		/** Nothing: the tick drives the path. */
		NONE,

		/** It dipped or rose, and wrote its keys. */
		KEYS,

		/** It gave up. */
		STUCK
	}

	/** How the body climbs toward its cursor (see {@link #chooseClimb}). */
	private enum Climb {

		/** It does not climb. */
		NONE,

		/** Up its own column: into a face of its block. */
		PRESS,

		/** Up into the rungs over its head, from the floor under them. */
		ENTER,

		/** Across a corner into a column hung over a shaft. */
		JUMP_IN,

		/** Onto the floor beside and above the column. */
		EXIT,

		/** Onto a floor beside the column, higher than the climb brings the body. */
		RISE,

		/** Along the wall, to the next column on its level. */
		TRAVERSE,

		/** Down its own column. */
		SLIDE,

		/** Up a column of scaffolding. */
		SCAFFOLD_UP,

		/** Down a column of scaffolding. */
		SCAFFOLD_DOWN
	}

	/**
	 * A path as the walker follows it.
	 *
	 * @param feet
	 *            the points as the path gave them, once: a vanilla mob's path may
	 *            change later
	 * @param reaches
	 *            whether the path reaches its goal
	 * @param scale
	 *            the body's size it is read for: its bands and aims hang on it
	 */
	private record Track(PathResult source, World world, List<Location> feet, List<Point> points, boolean reaches,
			double scale) {

		int size() {
			return points.size();
		}

		Point at(int i) {
			return points.get(i);
		}
	}

	/**
	 * One point of a path: the block of the body's feet, and how the body gets
	 * there.
	 *
	 * @param aimX
	 *            where the body aims, with {@code aimZ}: the middle of its band, or
	 *            the centre of its block without one
	 * @param band
	 *            where the body's centre must be to reach it, past a post or on a
	 *            plate; {@code null} for anywhere in its block
	 * @param plate
	 *            the leaf's plate that is the only floor of its cell, or
	 *            {@code null}
	 * @param sneak
	 *            whether the body sneaks under it
	 * @param climb
	 *            whether it is on a climbable column
	 * @param drop
	 *            whether it is lower than the point before, and no climb
	 * @param hop
	 *            what the path says of its parkour hop, or {@code null}; also set
	 *            where the body does not leap, if the maker of the path names a hop
	 *            to the next block
	 * @param leap
	 *            how the body leaps to it, along one axis or off both, or
	 *            {@code null} if it does not
	 */
	private record Point(int x, int y, int z, double aimX, double aimZ, Hop.Band band, Plate plate, boolean sneak,
			boolean climb, boolean drop, Hop hop, Leap leap) {

		boolean aimsAtPlate() {
			return plate != null && plate.aimedAt();
		}

		/** Whether it is reached only once the body landed there. */
		boolean needsGround() {
			return !climb && (drop || leap != null);
		}

		/** Only for a point with a band. */
		boolean inBand(Location location) {
			double along = band.acrossX() ? location.getZ() : location.getX();
			double lateral = band.acrossX() ? location.getX() : location.getZ();
			return (int) Math.floor(along) == (band.acrossX() ? z : x) && lateral >= band.from() - BAND_EPSILON
					&& lateral <= band.to() + BAND_EPSILON;
		}

		double distanceTo(Location location) {
			double dx = aimX - location.getX();
			double dy = y - location.getY();
			double dz = aimZ - location.getZ();
			return Math.sqrt(dx * dx + dy * dy + dz * dz);
		}

		double horizontalDistanceTo(Location location) {
			double dx = aimX - location.getX();
			double dz = aimZ - location.getZ();
			return Math.sqrt(dx * dx + dz * dz);
		}
	}

	/**
	 * A leaf's plate, by where the body's centre may be to stand on it, from
	 * {@code low} to {@code high}: a little past the panel's own faces. What stands
	 * beside the plate narrows the point's band, and posts may move it; these ends
	 * stay.
	 *
	 * @param acrossX
	 *            whether {@code low} and {@code high} are along x, the plate's thin
	 *            axis, else along z
	 * @param aimedAt
	 *            whether the body aims at it: not where posts took over the aim
	 */
	private record Plate(boolean acrossX, double low, double high, boolean aimedAt) {
	}

	/**
	 * How the body leaps to a point from the one before it.
	 *
	 * @param diagonal
	 *            whether the leap is off both axes
	 * @param seam
	 *            how far past the take-off's centre the leap is pressed
	 * @param pillar
	 *            the pillar the body swings round; {@code null} also where the
	 *            leap's line passes clear of the hop's pillar, and for a landing
	 *            among posts in the pillar's open column
	 * @param room
	 *            the hop's band beside the posts it lands at, moved for the body's
	 *            width, or {@code null}
	 */
	private record Leap(boolean diagonal, double seam, Hop.Pillar pillar, Hop.Band room) {
	}

	private final Body body;

	private final BodyControls controls;

	private final int stuckTicks;

	private final BooleanSupplier mainThread;

	private final Doors doors;

	private final Clearance clearance;

	private WalkStatus status = WalkStatus.IDLE;

	private Track track;

	/** Index of the point the body walks to: the line's end while on a line. */
	private int cursor;

	/** The straight line the body follows, or {@code null}. */
	private PathLine line;

	/** The next point to check a line to, or -1 to start from the furthest. */
	private int scan = -1;

	/**
	 * The point before the one the body walked to when it left the path for its
	 * first line, kept while lines chain: the first point lines replace.
	 */
	private int lineStart;

	/** The highest cursor reached on the current path. */
	private int furthest;

	/** Lines checked against the blocks so far; read by tests. */
	long lineChecks;

	/** Ticks since the last progress. */
	private int stall;

	/** Closest distance to the current point since the last progress. */
	private double best;

	/**
	 * Where the body was on the last tick that drove it along this path, or
	 * {@code null}: its last step is read from it.
	 */
	private Location previous;

	/** Whether the body stood on the ground at {@link #previous}. */
	private boolean previousOnGround;

	/** Whether the body jumped out of the gap it came down in, until it lands. */
	private boolean outOfGap;

	/** Whether a hop onto a leaf's plate has lost its speed, and falls keyless. */
	private boolean gliding;

	/**
	 * Where the body was on the last tick of this walk, or {@code null}. A new path
	 * does not forget it, unlike {@link #previous}.
	 */
	private Location before;

	/** Whether the body goes back to its take-off's centre for a run-up. */
	private boolean backing;

	/** The leap it went back for, or -1: once per take-off. */
	private int backed = -1;

	/**
	 * The bank the body climbs out of the water onto, or -1 (see
	 * {@link #exitDrive}).
	 */
	private int exitBank = -1;

	/** Whether it rises along that bank, or still dips. */
	private boolean exitRising;

	private int exitTicks;

	/** Its failed rises. */
	private int exitTries;

	/** The highest the current rise brought its feet. */
	private double exitBest;

	/** Ticks in a row that rise gained nothing. */
	private int exitStall;

	private long ticks;

	private long lastDoorClick = Long.MIN_VALUE / 2;

	private Pace pace = Pace.WALK;

	// Goal mode.

	private Location goal;

	private PathFinder finder;

	private PathRule rule;

	/** Goal of the last search started. */
	private Location searchedGoal;

	/** Goal of the search the current path came from, null if not from a search. */
	private Location trackGoal;

	private boolean searching;

	/** Bumped to ignore the results of searches started before it. */
	private int generation;

	/** A search result not adopted yet. */
	private Landed pending;

	/**
	 * Whether the body strayed, and the search for it runs: until it lands, the
	 * track drives nothing and counts nothing toward the stuck delay.
	 */
	private boolean offPathPending;

	/**
	 * Whether the track is still the one of the walk before (see
	 * {@link #rewalkTo}).
	 */
	private boolean carrying;

	/**
	 * Whether the body has stood on the ground in this walk: until then, one up a
	 * ladder above its path slides down it.
	 */
	private boolean landed;

	/** A path that names a parkour hop and does not say how it goes. */
	private static final class UndescribedHop extends IllegalStateException {

		UndescribedHop(int point) {
			super("path point " + point + " is a PARKOUR hop with no description");
		}
	}

	private record Landed(PathResult path, Throwable error, Location goal) {
	}

	/** The feet blocks a leap leaves and lands in. */
	private record LeapEnds(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
	}

	/**
	 * The leap the body pressed jump for and has not come down from, or
	 * {@code null}; kept only while walking to a goal.
	 */
	private LeapEnds pressedLeap;

	/**
	 * Whether the body has left the ground since it pressed {@link #pressedLeap}.
	 */
	private boolean leapFlown;

	/** Whether something else than the body's own keys moved it in the leap. */
	private boolean leapPushed;

	/** The body's last step in the leap, along x and z. */
	private double leapStepX;

	private double leapStepZ;

	/** How often each leap came down short in this walk to a goal. */
	private final Map<LeapEnds, Integer> leapMisses = new HashMap<>();

	/**
	 * A walker with {@link #DEFAULT_STUCK_TICKS}.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code body} is {@code null}
	 */
	public PathWalker(Body body) {
		this(body, DEFAULT_STUCK_TICKS);
	}

	/**
	 * @param body
	 *            the body to drive
	 * @param stuckTicks
	 *            the stuck delay: ticks without progress before
	 *            {@link WalkStatus#STUCK}
	 * @throws IllegalArgumentException
	 *             if {@code body} is {@code null} or {@code stuckTicks} is below 1
	 */
	public PathWalker(Body body, int stuckTicks) {
		this(body, stuckTicks, Bukkit::isPrimaryThread, WORLD_DOORS, WORLD_CLEARANCE);
	}

	PathWalker(Body body, int stuckTicks, BooleanSupplier mainThread, Doors doors, Clearance clearance) {
		if (body == null) {
			throw new IllegalArgumentException("body is null");
		}
		if (stuckTicks < 1) {
			throw new IllegalArgumentException("stuckTicks must be at least 1, got " + stuckTicks);
		}
		this.body = body;
		this.stuckTicks = stuckTicks;
		this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
		this.doors = Objects.requireNonNull(doors, "doors");
		this.clearance = Objects.requireNonNull(clearance, "clearance");
		this.controls = body.controls(ControlPriority.WALKER);
	}

	/**
	 * Follows {@code path} from now on, instead of any path or goal it had, from
	 * the first point after the one nearest the body. Writes nothing until the next
	 * {@link #tick()}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread, or if a point of {@code path}
	 *             is a {@link PathMove#PARKOUR} hop with no {@link Hop}
	 * @throws IllegalArgumentException
	 *             if {@code path} is {@code null} or empty, or one of its points is
	 *             not in the body's world
	 */
	public void follow(PathResult path) {
		requireMainThread();
		if (path == null) {
			throw new IllegalArgumentException("path is null");
		}
		var read = readTrack(path, path.getPoints(), body.getLocation().getWorld(), PathRule.ANY);
		var starting = status != WalkStatus.WALKING;
		leaveGoalMode();
		adopt(read, null);
		stall = 0;
		if (starting) {
			landed = false;
			before = null;
		}
		status = WalkStatus.WALKING;
	}

	/**
	 * Walks to {@code goal}, searching paths with {@code finder} under
	 * {@code rule}. While {@link WalkStatus#WALKING}, it only moves the goal (and
	 * takes the finder and rule for the next search); otherwise it starts a new
	 * walk with a search now, with no path until that search lands.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread, or as the finder throws
	 * @throws IllegalArgumentException
	 *             if an argument is {@code null}, or {@code goal} is not in the
	 *             body's world
	 */
	public void walkTo(Location goal, PathFinder finder, PathRule rule) {
		requireMainThread();
		requireGoal(goal, finder, rule);
		if (status != WalkStatus.WALKING) {
			leaveGoalMode();
			awaitFirstPath();
			status = WalkStatus.WALKING;
		}
		this.goal = goal.clone();
		this.finder = finder;
		this.rule = rule;
		searchIfMoved();
	}

	/**
	 * Starts a new walk to {@code goal}, as {@link #stop()} then {@link #walkTo}
	 * do, but lets go of no key: a {@link WalkStatus#WALKING} body carries on along
	 * its present path until the new one lands. For a caller whose rule changes in
	 * the middle of a walk; each call starts the search over, so call it once per
	 * change.
	 *
	 * <p>
	 * Any older search is dropped, and the new one starts now, or at the landing of
	 * the gap or drop the body is in the air over. Until its path is adopted,
	 * {@link #getPath()} is {@code null}, as for a walk waiting for its first path:
	 * the old path is not the new walk's. It never ends the new walk either, even
	 * at the goal: at its end, or with no way on along it, the body waits with
	 * neutral keys, and a whole stuck delay starts there. A new search that fails
	 * ends the walk {@link WalkStatus#STUCK}. Without a path to carry on along (not
	 * walking, waiting for a first path, strayed off its path), this is a
	 * {@link #walkTo} from {@link WalkStatus#IDLE}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread, or as the finder throws
	 * @throws IllegalArgumentException
	 *             if an argument is {@code null}, or {@code goal} is not in the
	 *             body's world
	 */
	public void rewalkTo(Location goal, PathFinder finder, PathRule rule) {
		requireMainThread();
		requireGoal(goal, finder, rule);
		if (status != WalkStatus.WALKING || track == null || offPathPending || !track.world().equals(goal.getWorld())) {
			leaveGoalMode();
			awaitFirstPath();
			status = WalkStatus.WALKING;
		} else {
			// What the body is in the middle of goes on, the leap it flies included.
			forgetSearches();
			stall = 0;
			carrying = true;
		}
		this.goal = goal.clone();
		this.finder = finder;
		this.rule = rule;
		searchIfMoved();
	}

	/**
	 * Stops walking: writes neutral movement once if it was
	 * {@link WalkStatus#WALKING}, forgets its path and goal, and reports
	 * {@link WalkStatus#IDLE}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 */
	public void stop() {
		requireMainThread();
		if (status == WalkStatus.WALKING) {
			neutral();
		}
		leaveGoalMode();
		track = null;
		line = null;
		status = WalkStatus.IDLE;
	}

	/**
	 * Sets the pace, from the next tick's write; kept across walks.
	 * {@link Pace#WALK} by default.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code pace} is {@code null}
	 */
	public void setPace(Pace pace) {
		requireMainThread();
		if (pace == null) {
			throw new IllegalArgumentException("pace is null");
		}
		if (pace != this.pace && goal != null) {
			// The path was found for the old pace: search again at the next tick.
			searchedGoal = null;
		}
		this.pace = pace;
	}

	/** @return the pace */
	public Pace getPace() {
		return pace;
	}

	/** @return the status of the last {@link #tick()}, or after the last call */
	public WalkStatus getStatus() {
		return status;
	}

	/**
	 * @return the path being followed, or {@code null} with none (idle, or waiting
	 *         for the first path of a goal, also while the body carries on along
	 *         the path of the walk before: see {@link #rewalkTo}); after an arrival
	 *         or stuck, the last path followed
	 */
	public PathResult getPath() {
		return track == null || carrying ? null : track.source();
	}

	/**
	 * Drives the body for this tick; call it once per body tick, from the body's
	 * tick event.
	 *
	 * @return the walker's status after this tick
	 * @throws IllegalStateException
	 *             if not called on the main thread, or if a searched path has a
	 *             {@link PathMove#PARKOUR} hop with no {@link Hop}. A walk that
	 *             needs that path is then {@link WalkStatus#STUCK}; one that has a
	 *             path keeps it, and each new search that finds such a path throws
	 *             again
	 */
	public WalkStatus tick() {
		requireMainThread();
		ticks++;
		if (status != WalkStatus.WALKING) {
			return status;
		}
		var location = body.getLocation();
		try {
			boolean onGround = body.isOnGround();
			landed |= onGround;
			// Before a new path is adopted: the leap is read on the track it was flown on.
			if (leapMissedForGood(location, onGround)) {
				return endOfTrack(WalkStatus.STUCK, location);
			}

			// A NEW PATH, not in the air: its cursor would start past the landing
			if (pending != null && (!midFlight(location) || offPathPending && stall >= stuckTicks)) {
				var result = pending;
				pending = null;
				boolean needed = track == null || carrying || offPathPending;
				Track found = null;
				if (result.error() == null && result.path() != null) {
					try {
						found = readTrack(result.path(), result.path().getPoints(), location.getWorld(), rule);
					} catch (IllegalArgumentException e) {
						// An empty path, or the body changed world since the search.
					} catch (UndescribedHop e) {
						if (needed) {
							finish(WalkStatus.STUCK);
						}
						throw e;
					}
				}
				if (found != null) {
					adopt(found, result.goal());
				}
				if (needed) {
					if (found == null) {
						return finish(WalkStatus.STUCK);
					}
					stall = 0;
				}
			}
			if (track == null) {
				return coastToFirstPath(location);
			}
			if (!track.world().equals(location.getWorld())) {
				return finish(WalkStatus.STUCK);
			}

			if (track.scale() != body.getScale()) {
				track = readTrack(track.source(), track.feet(), track.world(), rule == null ? PathRule.ANY : rule);
			}

			// THE POINTS REACHED, one of which may be passed between two ticks
			int level = level(location, onGround);
			int last = track.size() - 1;
			int start = cursor;
			while (cursor < last) {
				if (reached(cursor, location, level, onGround)) {
					cursor++;
				} else if (reached(cursor + 1, location, level, onGround)) {
					cursor = Math.min(cursor + 2, last);
				} else {
					break;
				}
			}
			if (cursor != start) {
				gliding = false;
			}
			if (line != null && cursor != line.end()) {
				line = null;
			}

			// ARRIVED, unless a newer goal is being searched for
			boolean newerGoal = goal != null && (trackGoal == null || distance(goal, trackGoal) >= RESEARCH_DISTANCE);
			var end = track.at(last);
			boolean landedThere = onGround || !end.needsGround() || afloat(location) && wetPoint(end);
			if (cursor == last && level == end.y() && (end.band() == null || end.inBand(location)) && landedThere
					&& end.horizontalDistanceTo(location) <= ARRIVAL_RADIUS && (carrying || !newerGoal)) {
				return endOfTrack(track.reaches() ? WalkStatus.ARRIVED : WalkStatus.STUCK, location);
			}

			// A LEAP THE BODY CANNOT FLY ends the walk on the take-off: the search's own
			// law, with what the path says of this hop, or a gap's distance
			if (onTakeOff(location, level, onGround)) {
				var takeOff = track.at(cursor - 1);
				var landing = track.at(cursor);
				var hop = landing.hop();
				boolean flies;
				if (hop == null) {
					double apart = Math.hypot(landing.x() - takeOff.x(), landing.z() - takeOff.z());
					flies = canSprint() || ParkourReach.reaches(ParkourReach.WALK_REACH, ParkourReach.APEX, 0,
							ParkourReach.charged(apart, false));
				} else if (canSprint()) {
					flies = ParkourReach.reaches(ParkourReach.REACH, hop.apex(), 0, hop.charged());
				} else {
					// No walking body was measured clearing an arc a ceiling cuts.
					flies = hop.apex() >= ParkourReach.APEX - 1e-6
							&& ParkourReach.reaches(ParkourReach.WALK_REACH, hop.apex(), 0, hop.charged());
				}
				if (!flies) {
					return endOfTrack(WalkStatus.STUCK, location);
				}
			}

			followLine(location, level, onGround);
			var next = track.at(cursor);
			var climb = chooseClimb(location, level, onGround);

			// OUT OF THE WATER: with its own patience, since it moves away from the cursor
			boolean exiting = exitBank >= 0;
			var exit = exitDrive(location, onGround, climb);
			if (exit == Exit.STUCK) {
				return endOfTrack(WalkStatus.STUCK, location);
			}
			if (exit == Exit.KEYS) {
				previous = location;
				previousOnGround = onGround;
				searchIfMoved();
				return status;
			}

			// OFF ITS PATH, settled too far from it, or in water it does not cross: one
			// search from here. Until it lands the old path drives nothing and counts
			// nothing: the stuck delay would end the walk on the fall this answers. Not
			// asked by swimsUp, true of a dry stand under a waterfall: every search would
			// start there again
			if (!offPathPending && goal != null && !searching && pending == null && (onGround || afloat(location))) {
				boolean strayed = distanceToTrack(location) > OFF_PATH_DISTANCE;
				if (!strayed && (afloat(location) || clearance.water(track.world(), location.getBlockX(),
						location.getBlockY(), location.getBlockZ()))) {
					strayed = true;
					for (int i = Math.max(line == null ? cursor - 1 : lineStart, 0); i <= Math.min(cursor + 1,
							last); i++) {
						strayed &= !wetPoint(track.at(i));
					}
				}
				if (strayed) {
					search();
					// Only once the search has started: the finder may throw.
					offPathPending = true;
					stall = 0;
				}
			}
			if (offPathPending) {
				if (pending != null) {
					// Not taken in the air: a body that never comes down takes it all the same
					// after the stuck delay
					stall++;
				}
				coast(location);
				return status;
			}

			// STUCK: no new point, and no PROGRESS_STEP closer to the cursor, for too long
			boolean advanced = cursor > furthest;
			double distance = next.distanceTo(location);
			if (advanced) {
				furthest = cursor;
			} else if (cursor != start) {
				best = distance;
			}
			if (advanced || exiting || distance <= best - PROGRESS_STEP) {
				best = distance;
				stall = 0;
			} else if (++stall >= stuckTicks) {
				return endOfTrack(WalkStatus.STUCK, location);
			}

			// THE MOVE. On a ladder above its path, a new walk slides down to it first, as
			// down the path's own descents
			boolean pathBelow = false;
			for (int i = Math.max(cursor - 1, 0); i <= cursor; i++) {
				var point = track.at(i);
				pathBelow |= point.x() == location.getBlockX() && point.z() == location.getBlockZ()
						&& point.y() < level;
			}
			boolean slides = climb == Climb.SLIDE || !landed && pathBelow
					&& clearance.climbable(track.world(), location.getBlockX(), level, location.getBlockZ());
			if (slides) {
				neutral();
			} else if (climb != Climb.NONE) {
				climb(climb, location, level);
			} else if (sneaking(location, level)) {
				press(location, yawToCursor(location), true, false, false, false, true);
			} else if (next.climb() && next.y() <= level) {
				// Walk into a column's cell: a run or a jump carries the body past a vine,
				// which has no box to stop it.
				press(location, yawToCursor(location), true, false, false, false, false);
			} else if (onTakeOff(location, level, onGround)) {
				if (onGround) {
					runUp(location);
				} else {
					leapOffRungs(location);
				}
			} else if (next.leap() != null) {
				fly(location, onGround);
			} else if (line != null) {
				walkLine(location, level, onGround);
			} else if (next.aimsAtPlate() && next.drop() && level > next.y()
					&& (next.plate().acrossX()
							? track.at(cursor - 1).z() == next.z()
							: track.at(cursor - 1).x() == next.x())) {
				dropOntoPlate(location, onGround);
			} else {
				walk(location, level, onGround);
			}

			// A CLOSED WOODEN DOOR in the cursor's feet or head block
			if (!slides && ticks - lastDoorClick >= DOOR_RETRY_TICKS) {
				var door = doors.closedDoor(track.world(), next.x(), next.y(), next.z());
				if (door == null) {
					door = doors.closedDoor(track.world(), next.x(), next.y() + 1, next.z());
				}
				if (door != null) {
					double dx = location.getX() - (next.x() + 0.5);
					double dz = location.getZ() - (next.z() + 0.5);
					BlockFace face;
					if (Math.abs(dx) > Math.abs(dz)) {
						face = dx > 0 ? BlockFace.EAST : BlockFace.WEST;
					} else {
						face = dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
					}
					controls.useItemOn(door, face, EquipmentSlot.HAND);
					lastDoorClick = ticks;
				}
			}
			previous = location;
			previousOnGround = onGround;
			searchIfMoved();
			return status;
		} finally {
			before = location;
		}
	}

	/**
	 * Reads where the last leap came down, on the first tick the body stands or
	 * floats after it, and counts it if it fell short: below both its ends, near
	 * its line, and on no block its track goes on to. A body something pushed or
	 * teleported did not miss. A leap that lands forgets its misses.
	 *
	 * @return whether this is miss number {@link #LEAP_TRIES} of the same leap,
	 *         which ends the walk
	 */
	private boolean leapMissedForGood(Location location, boolean onGround) {
		if (pressedLeap == null) {
			return false;
		}
		if (before != null) {
			double stepX = location.getX() - before.getX();
			double stepZ = location.getZ() - before.getZ();
			// The first step holds the jump's own boost: it is only compared to.
			leapPushed |= leapFlown && (pushed(leapStepX, stepX) || pushed(leapStepZ, stepZ));
			leapStepX = stepX;
			leapStepZ = stepZ;
		}
		if (!onGround && !afloat(location)) {
			leapFlown = true;
			return false;
		}
		var flown = leapFlown ? pressedLeap : null;
		pressedLeap = null;
		if (flown == null || track == null || !track.world().equals(location.getWorld())) {
			return false;
		}
		int level = level(location, onGround);
		if (level == flown.toY() && holds(flown.toX(), location.getX()) && holds(flown.toZ(), location.getZ())) {
			leapMisses.remove(flown);
			return false;
		}
		if (leapPushed || level >= Math.min(flown.fromY(), flown.toY())) {
			return false;
		}
		double ux = flown.toX() - flown.fromX();
		double uz = flown.toZ() - flown.fromZ();
		double x = location.getX() - flown.fromX() - 0.5;
		double z = location.getZ() - flown.fromZ() - 0.5;
		double along = Math.clamp((x * ux + z * uz) / (ux * ux + uz * uz), 0, 1);
		if (Math.hypot(x - along * ux, z - along * uz) > OFF_PATH_DISTANCE) {
			return false;
		}
		for (int i = cursor; i < track.size(); i++) {
			var point = track.at(i);
			if (level == point.y() && holds(point.x(), location.getX()) && holds(point.z(), location.getZ())) {
				return false;
			}
		}
		return leapMisses.merge(flown, 1, Integer::sum) >= LEAP_TRIES;
	}

	/**
	 * Whether a flying body's step went past what it could do from its last one:
	 * keep it, lose it, or gain {@link #FLIGHT_GAIN}.
	 */
	private static boolean pushed(double last, double step) {
		return step > Math.max(last, 0) + FLIGHT_GAIN || step < Math.min(last, 0) - FLIGHT_GAIN;
	}

	/**
	 * Falls back to the path when the body left its line, or has another step
	 * height than the line's jumps were chosen for, then looks for a line to a
	 * later point, furthest first, {@link #MAX_LINE_CHECKS} a tick, and takes the
	 * first that is shorter than the path and that the blocks allow.
	 */
	private void followLine(Location location, int level, boolean onGround) {
		if (line != null && (line.offset(location.getX(), location.getZ()) > LINE_MARGIN
				|| line.stepHeight() != body.getStepHeight()
				|| onGround && (level < line.fromLevel() || level > line.toLevel()))) {
			line = null;
			scan = -1;
			cursor = afterNearest(location);
		}
		int last = track.size() - 1;
		if (!onGround || cursor == 0 || cursor >= last || sneaking(location, level)) {
			return;
		}
		if (line == null
				&& (!lineMayPass(cursor) || level != track.at(cursor - 1).y() && level != track.at(cursor).y())) {
			return;
		}
		int limit = cursor;
		while (limit < last && limit - cursor < LOOKAHEAD && lineMayPass(limit + 1)) {
			limit++;
		}
		if (limit == cursor) {
			scan = -1;
			return;
		}
		if (scan <= cursor || scan > limit) {
			scan = limit;
		}
		var blocks = new LineBlocks(track.world(), rule == null ? PathRule.ANY : rule);
		blocks.start = line == null ? cursor - 1 : lineStart;
		for (int checks = 0; checks < MAX_LINE_CHECKS && scan > cursor; checks++, scan--) {
			lineChecks++;
			double stretch = track.at(cursor).horizontalDistanceTo(location);
			for (int i = cursor + 1; i <= scan; i++) {
				stretch += Math.hypot(track.at(i).x() - track.at(i - 1).x(), track.at(i).z() - track.at(i - 1).z());
			}
			var next = track.at(scan);
			if (next.horizontalDistanceTo(location) >= stretch - LINE_GAIN) {
				continue;
			}
			blocks.end = scan;
			var found = PathLine.check(blocks, location.getX(), location.getZ(), level, scan, next.x(), next.y(),
					next.z(), body.getStepHeight());
			if (found != null) {
				lineStart = blocks.start;
				line = found;
				cursor = scan;
				scan = -1;
				return;
			}
		}
		if (scan <= cursor) {
			scan = -1;
		}
	}

	/**
	 * Whether a line may replace the move to point {@code i}: a walk or a 1-block
	 * step up to a neighbouring column, with no leap, sneak, climb, aim or door.
	 */
	private boolean lineMayPass(int i) {
		if (i == 0) {
			return false;
		}
		var behind = track.at(i - 1);
		var next = track.at(i);
		if (next.leap() != null || next.sneak() || next.climb() || next.band() != null || hasDoor(next)) {
			return false;
		}
		int dx = Math.abs(next.x() - behind.x());
		int dy = next.y() - behind.y();
		int dz = Math.abs(next.z() - behind.z());
		return dx <= 1 && dz <= 1 && dx + dz > 0 && (dy == 0 || dy == 1);
	}

	/** Whether that point is in a doorway, open or closed. */
	private boolean hasDoor(Point point) {
		return clearance.door(track.world(), point.x(), point.y(), point.z())
				|| clearance.door(track.world(), point.x(), point.y() + 1, point.z());
	}

	/**
	 * How the body climbs toward its cursor. Only a point the path calls a climb is
	 * entered, traversed to or slid down to: a cell a body can stand in is often
	 * climbable (a vine hangs in a walkable cell), and a walk past it stays a walk.
	 */
	private Climb chooseClimb(Location location, int level, boolean onGround) {
		var next = track.at(cursor);
		var world = track.world();
		int x = location.getBlockX();
		int z = location.getBlockZ();
		int dx = Math.abs(next.x() - x);
		int dy = next.y() - level;
		int dz = Math.abs(next.z() - z);
		boolean ownColumn = dx == 0 && dz == 0;
		boolean climbPoint = next.climb();
		if (ownColumn && climbPoint) {
			if (dy == 1 && clearance.scaffolding(world, x, level, z)) {
				return Climb.SCAFFOLD_UP;
			}
			if (dy == -1 && clearance.scaffolding(world, x, level - 1, z)) {
				return Climb.SCAFFOLD_DOWN;
			}
		}

		// INTO A COLUMN THE BODY IS NOT IN
		if (!clearance.climbable(world, x, level, z)) {
			if (ownColumn && climbPoint && dy == 1 && clearance.climbable(world, x, level + 1, z)) {
				return Climb.ENTER;
			}
			if (dx == 1 && dz == 1 && climbPoint && dy == 0 && clearance.climbable(world, next.x(), level, next.z())) {
				return Climb.JUMP_IN;
			}
			return Climb.NONE;
		}

		// IN ITS OWN COLUMN
		boolean hasFace = clearance.climbFaces(world, x, level, z) != 0;
		if (ownColumn) {
			if (dy < 0 && !onGround && climbPoint) {
				// Not driven: pressing a face is what makes a body rise.
				return Climb.SLIDE;
			}
			// Also from the ground: a column's foot often stands on a floor of its own.
			return dy > 0 && hasFace && (!onGround || climbPoint) ? Climb.PRESS : Climb.NONE;
		}

		// OUT OF IT, to a neighbouring cell. Further off, the body is leaving the
		// column: a leap out of a climbable cell drives itself
		if (dx > 1 || dz > 1) {
			return Climb.NONE;
		}
		if (dy > 1 && hasFace) {
			return Climb.RISE;
		}
		if (dy > 0 && !onGround) {
			return Climb.EXIT;
		}
		return dy == 0 && !onGround && climbPoint && hasFace ? Climb.TRAVERSE : Climb.NONE;
	}

	/**
	 * Climbs out of the water onto a bank that stands above its surface, which no
	 * held jump reaches: sinks {@link SwimReach#EXIT_DIP} under the bank's top,
	 * then rises along its face on the wall kick {@link SwimReach#STEP_KICK}
	 * describes. Once begun it goes on through both phases, the last one lifting
	 * the feet out of the water, until the body is on the bank, or off this wall.
	 */
	private Exit exitDrive(Location location, boolean onGround, Climb climb) {
		double x = location.getX();
		double feet = location.getY();
		double z = location.getZ();
		if (exitBank < 0) {
			// A BANK: the next point or the one after, plain, on a floor, above the
			// water's surface, with the box against one of its faces
			if (climb != Climb.NONE || track.at(cursor).leap() != null || !swimsUp(location) && !afloat(location)) {
				return Exit.NONE;
			}
			double surface = waterTop(location);
			double half = halfWidth() + BANK_CONTACT;
			for (int i = cursor; exitBank < 0 && i <= cursor + 1 && i < track.size(); i++) {
				var bank = track.at(i);
				if (bank.leap() != null || bank.band() != null || bank.climb() || bank.hop() != null || bank.sneak()
						|| bank.y() <= surface
						|| clearance.read(track.world(), bank.x(), bank.y() - 1, bank.z()).kind() != Kind.FLOOR) {
					continue;
				}
				boolean abreastX = x >= bank.x() && x <= bank.x() + 1;
				boolean abreastZ = z >= bank.z() && z <= bank.z() + 1;
				boolean touchesX = x + half >= bank.x() && x - half <= bank.x() + 1;
				boolean touchesZ = z + half >= bank.z() && z - half <= bank.z() + 1;
				if (abreastX && touchesZ || abreastZ && touchesX) {
					exitBank = i;
				}
			}
			if (exitBank < 0) {
				return Exit.NONE;
			}
			exitRising = false;
			exitTicks = 0;
			exitTries = 0;
		} else if (cursor > exitBank || climb != Climb.NONE || onGround && !swimsUp(location)
				|| distanceToTrack(location) > OFF_PATH_DISTANCE) {
			// On the bank, on a climb, out of the water, or flung away from this wall.
			exitBank = -1;
			return Exit.NONE;
		}
		if (++exitTicks > EXIT_TICKS) {
			exitBank = -1;
			return Exit.STUCK;
		}

		// DIP OR RISE
		var bank = track.at(exitBank);
		if (exitRising) {
			if (feet > exitBest + EXIT_RISE_GAIN) {
				exitBest = feet;
				exitStall = 0;
			} else if (++exitStall >= EXIT_RISE_STALL) {
				if (++exitTries >= SwimReach.EXIT_TRIES) {
					exitBank = -1;
					return Exit.STUCK;
				}
				exitRising = false;
			}
		} else if (breathless() || onGround || feet <= bank.y() - SwimReach.EXIT_DIP) {
			// Deep enough, on the floor under the wall, or out of breath, which is no
			// failed try.
			exitRising = true;
			exitBest = feet;
			exitStall = 0;
		}

		// THE KEYS: into the face, down or up it. The rise sprints whatever the pace:
		// no walked bot stood on any bank from the water (see
		// SwimReach.BANK_RISE_MAX)
		double dx = bank.x() + 0.5 - x;
		double dy = bank.y() - feet;
		double dz = bank.z() + 0.5 - z;
		float yaw = yaw(dx, dz);
		writeMovement(yaw, true, exitRising, exitRising && body.canSprint(), false, false);
		controls.setLook(yaw, pitch(dy, Math.hypot(dx, dz)));
		return Exit.KEYS;
	}

	/**
	 * Climbs, with no sprint, which throws the body past the exit, and no sneak,
	 * which stops it on the rungs. A ladder or a vine is climbed by holding forward
	 * into one of its faces, scaffolding by jump up and sneak down.
	 */
	private void climb(Climb how, Location location, int level) {
		var next = track.at(cursor);
		int x = location.getBlockX();
		int z = location.getBlockZ();
		double dx = next.aimX() - location.getX();
		double dz = next.aimZ() - location.getZ();
		float yaw = yawToCursor(location);
		boolean forward = true;
		boolean jump = false;
		boolean sneak = false;
		switch (how) {
			case PRESS -> yaw = pressYaw(clearance.climbFaces(track.world(), x, level, z));
			case ENTER -> {
				int faces = clearance.climbFaces(track.world(), x, level + 1, z);
				if (faces != 0) {
					yaw = pressYaw(faces);
					// A body less than a block high slides under the wall of the rungs, where it
					// cannot jump: with room for it there, it jumps from the middle of the cell
					int underX = x - (int) Math.round(Math.sin(Math.toRadians(yaw)));
					int underZ = z + (int) Math.round(Math.cos(Math.toRadians(yaw)));
					var under = clearance.read(track.world(), underX, level, underZ).kind();
					if (ParkourReach.BODY * body.getScale() < 1 && under != Kind.FLOOR && under != Kind.BLOCKED) {
						yaw = yawToCursor(location);
					}
				}
				jump = true;
			}
			case JUMP_IN -> jump = true;
			case TRAVERSE, RISE -> {
				// Half into the face, half toward the point: aimed at the point alone, the
				// body lets go of the wall and sinks out of the column (a vine has no box).
				// Straight at it when it is clean away from the face.
				float face = pressYaw(clearance.climbFaces(track.world(), x, level, z));
				double pressX = -Math.sin(Math.toRadians(face));
				double pressZ = Math.cos(Math.toRadians(face));
				double length = Math.sqrt(dx * dx + dz * dz);
				double towardX = pressX + dx / length;
				double towardZ = pressZ + dz / length;
				// Pressed all the way, a light body rises out of its cell before it is across:
				// how high it would coast after one more press
				double top = peak(location.getY() + (previous == null ? 0 : location.getY() - previous.getY()),
						nextRise(CLIMB_RISE, gravity()));
				if (length < 1e-6) {
					yaw = face;
				} else if (how == Climb.TRAVERSE && top >= level + 1) {
					yaw = yaw(dx, dz);
				} else if (towardX * pressX + towardZ * pressZ > 1e-6) {
					yaw = yaw(towardX, towardZ);
				}
				// The climb ends at the top of the cell, short of the higher floor
				jump = how == Climb.RISE;
			}
			case SCAFFOLD_UP, SCAFFOLD_DOWN -> {
				// To the cell's centre first: the block beside squeezes a box still over it
				// back out of the column. Going down, that walk is unsneaked: a sneaking body
				// gets no step, and the block it came off would hold it at the edge.
				double room = 0.5 - halfWidth();
				boolean inside = Math.abs(dx) <= room && Math.abs(dz) <= room;
				forward = !inside;
				jump = how == Climb.SCAFFOLD_UP;
				sneak = how == Climb.SCAFFOLD_DOWN && inside;
			}
			default -> {
				// EXIT: forward alone, into the floor's block, climbs the body onto it
			}
		}
		press(location, yaw, forward, false, jump, false, sneak);
	}

	/** @return the heading into the first of the faces a body climbs by */
	private static float pressYaw(int faces) {
		if ((faces & BlockModel.NORTH) != 0) {
			return 180f;
		}
		if ((faces & BlockModel.EAST) != 0) {
			return -90f;
		}
		if ((faces & BlockModel.SOUTH) != 0) {
			return 0f;
		}
		return 90f;
	}

	/**
	 * Runs up on the take-off block of a gap jump or a parkour hop, and presses
	 * jump on its seam: {@link Leap#seam} past the block's centre, on the line to
	 * the landing's aim. A body off the line goes to the seam first, one too fast
	 * across a leaf's plate waits, one that still moves away from the landing goes
	 * back for its run-up, and one that would come down short runs on over the
	 * block. One that leaves a higher floor, and would glide over the take-off,
	 * leaps from there. Round a neo, it leaps from the pillar's face.
	 */
	private void runUp(Location location) {
		gliding = false;
		outOfGap = false;
		double half = halfWidth();
		double bodyHeight = ParkourReach.BODY * body.getScale();
		var takeOff = track.at(cursor - 1);
		var landing = track.at(cursor);
		double x = location.getX() - (takeOff.x() + 0.5);
		double z = location.getZ() - (takeOff.z() + 0.5);
		var pillar = landing.leap().pillar();
		if (pillar != null && location.getBlockX() == pillar.openX() && location.getBlockZ() == pillar.openZ()
				&& Math.abs(pillar.inRow() ? z : x) >= 0.5 + half) {
			// Round the pillar already, down on the ground beside it: walk the rest.
			press(location, yawToCursor(location), true, false, swimsUp(location), holdsSprint(), false);
			return;
		}

		// WHERE THE BODY IS ALONG THE LINE, AND ITS LAST STEP
		boolean diagonal = landing.leap().diagonal();
		double seam = landing.leap().seam();
		var ground = clearance.read(track.world(), takeOff.x(), takeOff.y() - 1, takeOff.z());
		double takeOffTop = takeOff.y() - 1 + ground.high();
		if (ground.high() - ground.low() > LEVEL_EPSILON && location.getY() >= takeOffTop - LEVEL_EPSILON) {
			// On the upper half of stairs, which a narrow box leaves before the seam
			seam = Math.min(seam, half);
		}
		double dx = landing.aimX() - (takeOff.x() + 0.5);
		double dz = landing.aimZ() - (takeOff.z() + 0.5);
		double length = Math.hypot(dx, dz);
		double past = x * (dx / length) + z * (dz / length);
		double step = before == null
				? 0
				: past - ((before.getX() - (takeOff.x() + 0.5)) * (dx / length)
						+ (before.getZ() - (takeOff.z() + 0.5)) * (dz / length));

		// ON THE LINE
		boolean aligned = Math.abs(x * dz - z * dx) / length <= HOP_ALIGNMENT;
		if (!aligned && !diagonal) {
			// A straight gap leaves the body all its block's room, unless a block beside
			// the row would lift it off its course, stop it or cap its jump. Not beside
			// the landing: heading for its centre, the body is back in its row by then.
			aligned = true;
			int alongX = Integer.signum(landing.x() - takeOff.x());
			int alongZ = Integer.signum(landing.z() - takeOff.z());
			int besideX = alongX == 0 ? (int) Math.signum(x) : 0;
			int besideZ = alongZ == 0 ? (int) Math.signum(z) : 0;
			int columns = Math.abs(landing.x() - takeOff.x()) + Math.abs(landing.z() - takeOff.z());
			for (int i = 0; i < columns && takeOff.band() == null; i++) {
				for (int y = takeOff.y(); y < location.getY() + jumpHeight() + bodyHeight; y++) {
					if (stopsABody(takeOff.x() + i * alongX + besideX, y, takeOff.z() + i * alongZ + besideZ)) {
						aligned = false;
					}
				}
			}
		}

		// ONTO A LEAF'S PLATE, not faster across its thin axis than the brake in the
		// air can stop: until then the body steers back at the seam, which sheds that
		// step
		boolean tooFast = false;
		if (diagonal && landing.aimsAtPlate()) {
			boolean acrossX = landing.plate().acrossX();
			double toward = Math.signum(acrossX ? landing.x() - takeOff.x() : landing.z() - takeOff.z());
			double now = acrossX ? location.getX() : location.getZ();
			// The plate's own end, which NEAR_LAND_CARRY is measured from, not the band's
			double end = toward < 0 ? landing.plate().low() : landing.plate().high();
			// A path adopted since the last tick leaves no step to read: wait for one
			tooFast = previous == null || (now - (acrossX ? previous.getX() : previous.getZ())) * toward
					* HOP_BRAKE > (end - now) * toward + ParkourReach.NEAR_LAND_CARRY;
		}

		// THE NEXT STEP, forward held, and what a flight from here goes by
		double nextStep = step * stepKept() + groundPush();
		double gravity = gravity();
		double airPush = airPush();

		// OFF A HIGHER FLOOR, on its last tick with ground: a light body falls so
		// slowly that it would glide over the take-off
		boolean glidesOver = false;
		// How far along the leap its box is over the take-off, on either side
		double overTakeOff = (0.5 + half) * length / Math.max(Math.abs(dx), Math.abs(dz));
		if (ground.kind() == Kind.FLOOR && past > -overTakeOff && before != null
				&& location.getY() > takeOffTop + LOWEST_EDGE) {
			double feet = location.getY();
			double rise = nextRise(Math.min(0, feet - before.getY()), gravity);
			double flown = past;
			double flownStep = nextStep;
			double kept = GROUND_KEPT;
			// It lands where it is before the step of that tick: the fall comes first
			while (feet + rise > takeOffTop) {
				feet += rise;
				flown += flownStep;
				flownStep = flownStep * kept + airPush;
				kept = AIR_KEPT;
				rise = nextRise(rise, gravity);
			}
			glidesOver = flown > overTakeOff;
		}
		boolean due = (past >= seam || glidesOver) && aligned && !tooFast;

		// BACK FOR A RUN-UP: a leap on a step away from the landing falls short. Once
		// per take-off, so a body that something stops on the way leaps all the same
		boolean backs = false;
		boolean movesAway = step < BACKWARD_STEP;
		if (pillar == null && takeOff.plate() != null) {
			// No room to go back on a plate: wait there until the step is gone.
			backing = false;
			backs = due && movesAway;
		} else if (pillar == null) {
			if (backed != cursor) {
				backing = due && movesAway;
			} else if (past <= 0 || !movesAway) {
				backing = false;
			}
			if (backing) {
				backed = cursor;
			}
			backs = backing;
		}

		// RUNNING ON, while a leap from here would come down short and the next step
		// still ends on the block: slowed by a turn, or under a ceiling. Not on a
		// neo, whose flight swings off the line this follows
		boolean runsOn = due && !backs && !glidesOver && pillar == null
		// Not halfWidth(), a hair less: the box may end flush with the block
				&& past + nextStep <= Math.min(seam + 0.5, 0.5 + BlockModel.BODY_HALF_WIDTH * body.getScale());
		if (runsOn) {
			// Where the box meets the landing, on each axis the leap crosses: its block,
			// or its leaf's plate on that plate's thin axis
			double roomX = Math.abs(landing.x() - takeOff.x()) - 0.5 - half;
			double roomZ = Math.abs(landing.z() - takeOff.z()) - 0.5 - half;
			if (landing.aimsAtPlate()) {
				var plate = landing.plate();
				if (plate.acrossX() && roomX > 0) {
					roomX = Math.abs((dx > 0 ? plate.low() : plate.high()) - takeOff.x() - 0.5);
				} else if (!plate.acrossX() && roomZ > 0) {
					roomZ = Math.abs((dz > 0 ? plate.low() : plate.high()) - takeOff.z() - 0.5);
				}
			}
			double touches = Math.max(roomX > 0 ? roomX * length / Math.abs(dx) : 0,
					roomZ > 0 ? roomZ * length / Math.abs(dz) : 0);
			var floor = clearance.read(track.world(), landing.x(), landing.y() - 1, landing.z());
			// The highest top, as the search counts: stairs met from the side
			double landingTop = landing.y() - 1 + floor.high();

			// The flight from here, forward held
			double flownStep = nextStep + (canSprint() ? SPRINT_JUMP_PUSH : 0);
			double flown = past;
			double flownX = location.getX();
			double flownZ = location.getZ();
			double feet = location.getY();
			double rise = JUMP_RISE;
			double kept = GROUND_KEPT;
			while (true) {
				feet += rise;
				int head = (int) Math.floor(feet + bodyHeight);
				for (int cx = (int) Math.floor(flownX - half); rise > 0 && cx <= flownX + half; cx++) {
					for (int cz = (int) Math.floor(flownZ - half); cz <= flownZ + half; cz++) {
						double ceiling = head + clearance.read(track.world(), cx, head, cz).bottom() - bodyHeight;
						if (feet > ceiling && stopsABody(cx, head, cz)) {
							feet = ceiling;
							rise = 0;
						}
					}
				}
				if (rise <= 0 && feet <= landingTop) {
					break;
				}
				flown += flownStep;
				flownX += flownStep * dx / length;
				flownZ += flownStep * dz / length;
				flownStep = flownStep * kept + airPush;
				kept = AIR_KEPT;
				rise = nextRise(rise, gravity);
			}
			runsOn = flown < touches;
		}

		// THE PRESS
		boolean jump = due && !backs && !runsOn;
		if (pillar != null && aligned && past > 0) {
			// A neo's line runs into the pillar it swings round, which stops the body
			// short of the seam: it leaps from the pillar's face.
			double reach = half + NEO_CONTACT;
			jump |= location.getX() + reach >= pillar.x() && location.getX() - reach <= pillar.x() + 1
					&& location.getZ() + reach >= pillar.z() && location.getZ() - reach <= pillar.z() + 1;
		}
		if (jump) {
			startLeap();
		}

		// THE HEADING
		float yaw = yawToCursor(location);
		if (backing && backs) {
			yaw = yaw(takeOff.x() + 0.5 - RUN_UP_BACK * Integer.signum(landing.x() - takeOff.x()) - location.getX(),
					takeOff.z() + 0.5 - RUN_UP_BACK * Integer.signum(landing.z() - takeOff.z()) - location.getZ());
		} else if (!jump && !runsOn && (diagonal || !aligned)) {
			// To the seam, which is on the block: the body never leaves its floor.
			yaw = yaw(takeOff.x() + 0.5 + seam * (dx / length) - location.getX(),
					takeOff.z() + 0.5 + seam * (dz / length) - location.getZ());
		} else if (!jump && !diagonal && takeOff.aimsAtPlate()
				&& takeOff.plate().acrossX() == (landing.x() == takeOff.x())) {
			// Along a plate nailed beside the row: turning for the landing's centre would
			// slide the box off the panel before the seam.
			yaw = takeOff.plate().acrossX()
					? yaw(takeOff.aimX() - location.getX(), Integer.signum(landing.z() - takeOff.z()))
					: yaw(Integer.signum(landing.x() - takeOff.x()), takeOff.aimZ() - location.getZ());
		}
		press(location, yaw, true, false, jump || swimsUp(location), holdsSprint(), false);
	}

	/**
	 * Leaps off the rungs of a ladder or a vine: the body hangs there with no
	 * ground and no seam, and the press of jump is what takes it off. The heading
	 * to the landing is the one away from the wall.
	 */
	private void leapOffRungs(Location location) {
		gliding = false;
		outOfGap = false;
		startLeap();
		press(location, yawToCursor(location), true, false, true, holdsSprint(), false);
	}

	/** Keeps the leap the body presses jump for, to read where it comes down. */
	private void startLeap() {
		if (goal != null) {
			var takeOff = track.at(cursor - 1);
			var landing = track.at(cursor);
			pressedLeap = new LeapEnds(takeOff.x(), takeOff.y(), takeOff.z(), landing.x(), landing.y(), landing.z());
			leapFlown = false;
			leapPushed = false;
		}
	}

	/**
	 * Flies a leap, forward held to its landing, or walks on to it from wherever
	 * the flight came down, and jumps out of the gap there. A neo swings round its
	 * pillar. A hop brakes in the air for a leaf's plate, and for a landing it
	 * would slide off.
	 */
	private void fly(Location location, boolean onGround) {
		double half = halfWidth();
		var takeOff = track.at(cursor - 1);
		var landing = track.at(cursor);
		var pillar = landing.leap().pillar();
		boolean forward = true;
		boolean backward = false;
		if (onGround || !landing.aimsAtPlate()) {
			gliding = false;
		}
		if (!onGround && landing.aimsAtPlate() && !outOfGap) {
			// ONTO A LEAF'S PLATE: the arc is some three and a half blocks long, the
			// plate's band under one, and nothing catches the body behind it. Backward
			// while the step gains on the aim, no key once it stops gaining. That glide
			// is held to the landing: a falling body creeps on, and a brake armed again
			// on that creep would rock it between two keys.
			boolean acrossX = landing.plate().acrossX();
			double toward = Math.signum(acrossX ? landing.x() - takeOff.x() : landing.z() - takeOff.z());
			if (!gliding && previous != null && toward != 0) {
				double now = acrossX ? location.getX() : location.getZ();
				double gain = (now - (acrossX ? previous.getX() : previous.getZ())) * toward;
				double room = ((acrossX ? landing.aimX() : landing.aimZ()) - now) * toward;
				gliding = gain <= 0;
				backward = !gliding && room <= HOP_BRAKE * gain;
			}
			forward = !gliding && !backward;
		} else if (!onGround && pillar == null) {
			// ONTO A LANDING WITH NOTHING BEHIND IT: backward on each tick from which
			// forward, held to the touch-down, would leave the body to coast to rest
			// further than ARRIVAL_RADIUS past the aim, or, onto a landing beside posts, to
			// come down well past them. A shorter hop keeps every key, so the longest ones
			// lose nothing.
			var world = track.world();
			double ux = landing.aimX() - (takeOff.x() + 0.5);
			double uz = landing.aimZ() - (takeOff.z() + 0.5);
			double length = Math.hypot(ux, uz);
			ux /= length;
			uz /= length;
			var floor = clearance.read(world, landing.x(), landing.y() - 1, landing.z());
			double top = landing.y() - 1 + floor.high();
			boolean mayBrake = previous != null && (floor.kind() == Kind.FLOOR || floor.kind() == Kind.SCAFFOLD)
					&& location.getY() >= top;
			// What catches a body one block past the aim: a floor no lower than a step
			// down, or a wall
			for (int cx = (int) Math.floor(landing.aimX() + ux - half); mayBrake
					&& cx <= landing.aimX() + ux + half; cx++) {
				for (int cz = (int) Math.floor(landing.aimZ() + uz - half); cz <= landing.aimZ() + uz + half; cz++) {
					for (int cy = landing.y() - 2; cy <= landing.y() + 1
							&& (cx != landing.x() || cz != landing.z()); cy++) {
						var kind = clearance.read(world, cx, cy, cz).kind();
						if (kind == Kind.FLOOR || kind == Kind.SCAFFOLD || kind == Kind.POST) {
							mayBrake = false;
						}
					}
				}
			}
			if (mayBrake) {
				// The rest of the flight, forward held
				double past = (location.getX() - landing.aimX()) * ux + (location.getZ() - landing.aimZ()) * uz;
				double step = (location.getX() - previous.getX()) * ux + (location.getZ() - previous.getZ()) * uz;
				double push = airPush();
				var band = landing.leap().room();
				if (band != null) {
					// Posts stop the body across their band alone: its way there, past the band's
					// far end, counted as if it flew on through them
					double across = band.acrossX() ? ux : uz;
					double toward = Math.signum(across);
					double at = band.acrossX() ? location.getX() : location.getZ();
					past = (at - (toward > 0 ? band.to() : band.from())) * toward;
					step = (at - (band.acrossX() ? previous.getX() : previous.getZ())) * toward;
					push *= Math.abs(across);
				}
				double kept = stepKept();
				double gravity = gravity();
				double feet = location.getY();
				double rise = feet - previous.getY();
				while (feet > top) {
					rise = nextRise(rise, gravity);
					feet += rise;
					step = step * kept + push;
					past += step;
					kept = AIR_KEPT;
				}
				// The coast is ordinary ground's: on ice the body still slides off. Its first
				// tick after the touch-down still slides as in the air.
				// Posts stop it, but a body that would come down its own width past them meets
				// them high in the air, turns round for the aim and runs off the landing.
				backward = band == null ? past + step * AIR_KEPT / (1 - GROUND_KEPT) > ARRIVAL_RADIUS : past > 2 * half;
				forward = !backward;
			}
		}

		// DOWN IN THE GAP, in front of a landing no step lifts the body onto
		if (onGround) {
			outOfGap = false;
			if (landing.horizontalDistanceTo(location) <= STEP_REACH) {
				var floor = clearance.read(track.world(), landing.x(), landing.y() - 1, landing.z());
				double up = landing.y() - 1 + (floor.kind() == Kind.FLOOR ? floor.high() : 1) - location.getY();
				outOfGap = up > body.getStepHeight() + LEVEL_EPSILON && up < jumpHeight();
			}
		}

		// THE HEADING
		float yaw = yawOnLedge(location, onGround);
		if (pillar != null) {
			// Round the pillar, at the open column beside it, until the box is past its
			// face
			double pastFace = pillar.inRow()
					? (location.getZ() - Math.max(pillar.z(), pillar.openZ())) * (pillar.openZ() - pillar.z())
					: (location.getX() - Math.max(pillar.x(), pillar.openX())) * (pillar.openX() - pillar.x());
			if (pastFace <= half) {
				yaw = yaw(pillar.openX() + 0.5 - location.getX(), pillar.openZ() + 0.5 - location.getZ());
			}
		}
		if (!forward) {
			// Along the hop's line: aimed at the landing, the heading would turn about as
			// the body comes level with it, and backward would then drive it off the
			// edge.
			yaw = yaw(landing.aimX() - (takeOff.x() + 0.5), landing.aimZ() - (takeOff.z() + 0.5));
		}
		press(location, yaw, forward, backward, onGround && outOfGap || forward && swimsUp(location), holdsSprint(),
				false);
	}

	/**
	 * Walks a straight line, jumping the rises its step height does not lift it
	 * over, and sprint-jumping at {@link Pace#FASTEST} on a stretch of one level
	 * long enough to come down on, with headroom over every column swept there.
	 */
	private void walkLine(Location location, int level, boolean onGround) {
		double x = location.getX();
		double z = location.getZ();
		double along = line.along(x, z);
		boolean jump = onGround && line.jumpsBefore(level, along + (canSprint() ? SPRINT_RISE_REACH : RISE_REACH));
		for (int i = 0; onGround && !jump && i < line.columns(); i++) {
			jump = line.columnLevel(i) == level + 1 && stoppedByRise(location, level, line.columnX(i), line.columnZ(i));
		}
		if (!jump && pace == Pace.FASTEST && canSprint() && onGround && line.onLevel(level, along)
				&& line.offset(x, z) <= LINE_TOLERANCE) {
			double stop = line.stretchEnd(level);
			jump = stop - along >= sprintJumpStretch();
			for (int i = 0; jump && i < line.columns(); i++) {
				// A column past a walked rise stands higher than the body
				int head = Math.max(level, line.columnLevel(i)) + 2;
				jump = line.exit(i) <= along || line.enter(i) >= stop
						|| clearance.passable(track.world(), line.columnX(i), head, line.columnZ(i));
			}
		}
		press(location, yawToCursor(location), true, false, jump || swimsUp(location), holdsSprint(), false);
	}

	/**
	 * Drops off a ledge onto a leaf's plate, across its thin axis. At more than a
	 * walk's speed the body flies past a plate that holds its centre within a few
	 * hundredths of a block: it comes to the edge slowly, and brakes in the air.
	 * The measures are ordinary ground's: on ice the body still slides past.
	 */
	private void dropOntoPlate(Location location, boolean onGround) {
		var next = track.at(cursor);
		boolean acrossX = next.plate().acrossX();
		double toAim = acrossX ? next.aimX() - location.getX() : next.aimZ() - location.getZ();
		double room = Math.abs(toAim);
		boolean forward = true;
		boolean backward = false;
		if (previous != null) {
			double step = acrossX ? location.getX() - previous.getX() : location.getZ() - previous.getZ();
			double gain = step * Math.signum(toAim);
			if (!onGround) {
				backward = gain > 0 && room <= gain * gain / (2 * AIR_PUSH);
				forward = !backward;
			} else if (Math.abs(step) >= AT_REST) {
				// A body at rest always walks on: something beside the drop may hold it up
				// over the band.
				double slack = (next.band().to() - next.band().from()) / 2;
				double kept = gain * GROUND_KEPT;
				forward = kept + GROUND_PUSH <= room + slack;
				backward = !forward && kept > room;
			}
		}
		float yaw = yawToCursor(location);
		if (!forward) {
			// Straight across the plate. Not yaw(0, -1), which gives -180.
			float acrossZYaw = toAim < 0 ? 180f : 0f;
			yaw = acrossX ? yaw(Math.signum(toAim), 0) : acrossZYaw;
		}
		press(location, yaw, forward, backward, forward && swimsUp(location), false, false);
	}

	/**
	 * Walks to the cursor, jumping a step its step height does not lift it over,
	 * and sprint-jumping at {@link Pace#FASTEST} on a straight stretch of one level
	 * long enough to come down on, with headroom over it.
	 */
	private void walk(Location location, int level, boolean onGround) {
		var next = track.at(cursor);
		boolean jump = false;
		var plate = cursor == 0 ? null : track.at(cursor - 1).plate();
		boolean leavesPlate = false;
		if (plate != null && previous != null) {
			// There is no floor between a plate and the step, and a narrow box leaves the
			// plate further from it than STEP_REACH
			double at = plate.acrossX() ? location.getX() : location.getZ();
			double toNext = plate.acrossX() ? next.aimX() - at : next.aimZ() - at;
			double after = at + (at - (plate.acrossX() ? previous.getX() : previous.getZ())) * stepKept()
					+ groundPush() * toNext / Math.max(next.horizontalDistanceTo(location), 1e-6);
			leavesPlate = at >= plate.low() && at <= plate.high() && (after < plate.low() || after > plate.high());
		}
		if (onGround && (leavesPlate || next.horizontalDistanceTo(location) <= STEP_REACH) && next.y() >= level) {
			var floor = clearance.read(track.world(), next.x(), next.y() - 1, next.z());
			double low = floor.kind() == Kind.FLOOR ? floor.low() : 1;
			double high = floor.kind() == Kind.FLOOR ? floor.high() : 1;
			double step = body.getStepHeight() + LEVEL_EPSILON;
			jump = next.y() - 1 + low - location.getY() > step || high - low > step;
			// Down beside a leaf's plate, in its cell, with the plate in the way
			var beside = clearance.read(track.world(), location.getBlockX(), level, location.getBlockZ());
			int way = (next.x() > location.getBlockX() ? BlockModel.EAST : 0)
					| (next.x() < location.getBlockX() ? BlockModel.WEST : 0)
					| (next.z() > location.getBlockZ() ? BlockModel.SOUTH : 0)
					| (next.z() < location.getBlockZ() ? BlockModel.NORTH : 0);
			jump |= next.y() > level && beside.kind() == Kind.EDGE && (beside.faces() & way) != 0
					&& !clearance.climbable(track.world(), location.getBlockX(), level, location.getBlockZ())
					&& level + beside.high() - location.getY() > step;
			jump |= next.y() == level + 1 && stoppedByRise(location, level, next.x(), next.z());
		}

		// A SPRINT-JUMP, not on a tick that steers aside: its push would go there too
		float yaw = yawOnLedge(location, onGround);
		int first = Math.max(cursor - 1, 0);
		var behind = track.at(first);
		int dx = next.x() - behind.x();
		int dz = next.z() - behind.z();
		if (!jump && pace == Pace.FASTEST && canSprint() && onGround && yaw == yawToCursor(location)
				&& behind.y() == level && next.y() == level && Math.max(Math.abs(dx), Math.abs(dz)) == 1) {
			int end = cursor;
			while (end + 1 < track.size()) {
				var point = track.at(end);
				var after = track.at(end + 1);
				if (after.y() != level || after.x() - point.x() != dx || after.z() - point.z() != dz
						|| after.leap() != null) {
					break;
				}
				end++;
			}
			// Off the line from the last point's aim, which a post shifts off its centre
			double offset = Math.abs((location.getX() - behind.aimX()) * dz - (location.getZ() - behind.aimZ()) * dx)
					/ Math.hypot(dx, dz);
			jump = offset <= LINE_TOLERANCE && track.at(end).horizontalDistanceTo(location) >= sprintJumpStretch();
			for (int i = first; jump && i <= end; i++) {
				var point = track.at(i);
				if (point.sneak() || point.climb() || hasDoor(point)) {
					end = i - 1;
					jump = i > cursor && track.at(end).horizontalDistanceTo(location) >= sprintJumpStretch();
				}
			}
			var world = track.world();
			int head = level + 2;
			for (int i = first; jump && i <= end; i++) {
				var point = track.at(i);
				jump = clearance.passable(world, point.x(), head, point.z());
				if (jump && i < end && dx != 0 && dz != 0) {
					var after = track.at(i + 1);
					jump = clearance.passable(world, after.x(), head, point.z())
							&& clearance.passable(world, point.x(), head, after.z());
				}
			}
		}
		press(location, yaw, true, false, jump || swimsUp(location), holdsSprint(), false);
	}

	/**
	 * The heading to the cursor; past posts on a ledge, turned aside where the
	 * body's speed across it would carry the box off its edge.
	 */
	private float yawOnLedge(Location location, boolean onGround) {
		var next = track.at(cursor);
		if (!onGround || previous == null || next.band() == null || next.plate() != null
				|| level(location, true) != next.y()) {
			return yawToCursor(location);
		}
		boolean acrossX = next.band().acrossX();
		// Away from the posts, which are in the middle of the block
		double out = Math.signum((acrossX ? next.aimX() - next.x() : next.aimZ() - next.z()) - 0.5);
		if (out == 0) {
			return yawToCursor(location);
		}
		boolean ledge = false;
		// Beside the point, and beside where the body is on the way to it
		for (int at : new int[]{acrossX ? next.z() : next.x(), acrossX ? location.getBlockZ() : location.getBlockX()}) {
			var beyond = clearance.read(track.world(), acrossX ? next.x() + (int) out : at, next.y() - 1,
					acrossX ? at : next.z() + (int) out).kind();
			ledge |= beyond != Kind.FLOOR && beyond != Kind.SCAFFOLD;
		}
		if (!ledge) {
			return yawToCursor(location);
		}
		double dx = next.aimX() - location.getX();
		double dz = next.aimZ() - location.getZ();
		double toAim = (acrossX ? dx : dz) * out;
		double toEdge = ((out > 0 ? next.band().to() : next.band().from())
				- (acrossX ? location.getX() : location.getZ())) * out;
		double step = (acrossX ? location.getX() - previous.getX() : location.getZ() - previous.getZ()) * out;
		double kept = step * stepKept();
		double push = groundPush();
		double length = Math.hypot(dx, dz);
		double forward = kept + (length < 1e-6 ? 0 : push * toAim / length);
		// The next tick can still push back
		if (forward + Math.max(0, forward * GROUND_KEPT - push) <= toEdge) {
			return yawToCursor(location);
		}
		// The push across which lets the body coast to rest on its aim; the rest of it
		// goes along the ledge
		double across = Math.clamp((toAim * (1 - GROUND_KEPT) - kept) / push, -1, 1) * out;
		double along = Math.sqrt(1 - across * across) * Math.signum(acrossX ? dz : dx);
		return acrossX ? yaw(across, along) : yaw(along, across);
	}

	/**
	 * Writes the keys of a move, and a look at the cursor. A body out of breath
	 * under water (see {@link #BREATH_GUARD}) swims up whatever its move: jump
	 * held, and no sprint, whose key only carries it sideways.
	 */
	private void press(Location location, float yaw, boolean forward, boolean backward, boolean jump, boolean sprint,
			boolean sneak) {
		var next = track.at(cursor);
		boolean gasping = breathless();
		writeMovement(yaw, forward, jump || gasping, sprint && !gasping, sneak, backward);
		controls.setLook(yaw, pitch(next.y() - location.getY(), next.horizontalDistanceTo(location)));
	}

	private void writeMovement(Float heading, boolean forward, boolean jump, boolean sprint, boolean sneak,
			boolean backward) {
		controls.setMovement(new MovementKeys(heading, forward, backward, false, false, jump, sneak, sprint));
	}

	private void neutral() {
		writeMovement(null, false, false, false, false, false);
	}

	/** Releases the keys, but for the jump that keeps a swimmer's head up. */
	private void coast(Location location) {
		writeMovement(null, false, swimsUp(location), false, false, false);
	}

	private WalkStatus coastToFirstPath(Location location) {
		if (++stall >= stuckTicks) {
			return finish(WalkStatus.STUCK);
		}
		coast(location);
		return status;
	}

	/**
	 * Ends the walk where its track does - or, on the track of the walk before,
	 * drops that track and waits for this walk's own (see {@link #rewalkTo}), whose
	 * search starts here if the body was in the air until now.
	 */
	private WalkStatus endOfTrack(WalkStatus end, Location location) {
		if (!carrying) {
			return finish(end);
		}
		awaitFirstPath();
		var waited = coastToFirstPath(location);
		searchIfMoved();
		return waited;
	}

	private WalkStatus finish(WalkStatus end) {
		neutral();
		status = end;
		return end;
	}

	private float yawToCursor(Location location) {
		var next = track.at(cursor);
		return next.horizontalDistanceTo(location) > 1e-6
				? yaw(next.aimX() - location.getX(), next.aimZ() - location.getZ())
				: body.getLookYaw();
	}

	/** Whether the body can sprint, at a pace that does. */
	private boolean canSprint() {
		return pace != Pace.WALK && body.canSprint();
	}

	/** Whether the pace holds the sprint key, which a body out of food may do. */
	private boolean holdsSprint() {
		return pace == Pace.SPRINT || canSprint();
	}

	/**
	 * Whether the body sneaks: toward a sneak point, or with its box still under
	 * one of the two before.
	 */
	private boolean sneaking(Location location, int level) {
		if (track.at(cursor).sneak()) {
			return true;
		}
		double x = location.getX();
		double z = location.getZ();
		double half = halfWidth();
		for (int i = Math.max(0, cursor - 2); i < cursor; i++) {
			var point = track.at(i);
			if (point.sneak() && point.y() == level && x + half > point.x() && x - half < point.x() + 1
					&& z + half > point.z() && z - half < point.z() + 1) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the body may press jump for the leap to the cursor: it hangs on the
	 * rungs a climb jump leaves, or its box still meets the take-off block, at the
	 * level the leap leaves. Not which block its centre is in: a sprint's step
	 * carries the centre over the edge while the body still stands on it.
	 */
	private boolean onTakeOff(Location location, int level, boolean onGround) {
		var landing = track.at(cursor);
		if (landing.leap() == null) {
			return false;
		}
		var takeOff = track.at(cursor - 1);
		if (!onGround) {
			return landing.hop() != null && location.getBlockX() == takeOff.x() && location.getBlockZ() == takeOff.z()
					&& level == takeOff.y() && clearance.climbable(track.world(), takeOff.x(), level, takeOff.z());
		}
		// The axis the leap runs along, the further of the two for a hop off both
		boolean alongX = Math.abs(landing.x() - takeOff.x()) >= Math.abs(landing.z() - takeOff.z());
		if (level == takeOff.y()
				&& (alongX ? holds(takeOff.x(), location.getX()) : holds(takeOff.z(), location.getZ()))) {
			return true;
		}
		// At a straight gap, one tick more: the ground flag is what the body met
		// before its step moved it off the block, and a jump pressed on that tick
		// still takes
		if (before == null || landing.leap().diagonal()
				|| holds(landing.x(), location.getX()) && holds(landing.z(), location.getZ())
				|| Math.hypot(location.getX() - before.getX(), location.getZ() - before.getZ()) > STEP_OFF) {
			return false;
		}
		var stood = location.clone();
		stood.setX(before.getX());
		stood.setZ(before.getZ());
		return level(stood, true) == takeOff.y()
				&& (alongX ? holds(takeOff.x(), before.getX()) : holds(takeOff.z(), before.getZ()));
	}

	/**
	 * Whether the floor of that column, a block up, stopped the body, which can
	 * jump it and not step up it: stairs met from their high side.
	 */
	private boolean stoppedByRise(Location location, int level, int x, int z) {
		var floor = clearance.read(track.world(), x, level, z);
		double up = level + floor.high() - location.getY();
		if (previous == null || floor.kind() != Kind.FLOOR || up <= body.getStepHeight() + LEVEL_EPSILON
				|| up >= jumpHeight()) {
			return false;
		}
		double gapX = Math.abs(location.getX() - x - 0.5) - 0.5 - halfWidth();
		double gapZ = Math.abs(location.getZ() - z - 0.5) - 0.5 - halfWidth();
		return gapX >= 0 && gapX < RISE_CONTACT && gapZ < 0 && Math.abs(location.getX() - previous.getX()) < AT_REST
				|| gapZ >= 0 && gapZ < RISE_CONTACT && gapX < 0
						&& Math.abs(location.getZ() - previous.getZ()) < AT_REST;
	}

	/** Whether the body's box meets that block, along one axis. */
	private boolean holds(int block, double c) {
		return Math.floor(c - halfWidth()) <= block && block <= Math.floor(c + halfWidth());
	}

	/** Half the body's width, a hair less so a box flush with a block skips it. */
	private double halfWidth() {
		return BlockModel.BODY_HALF_WIDTH * body.getScale() - 1e-6;
	}

	private double gravity() {
		return Math.max(body.getGravity(), LEAST_GRAVITY);
	}

	/** What a body in the air rises the tick after it rose by {@code rise}. */
	private static double nextRise(double rise, double gravity) {
		return (rise - gravity) * FALL_KEPT;
	}

	/**
	 * How high the body's feet get from that height, first rising by {@code rise}.
	 */
	private double peak(double feet, double rise) {
		double gravity = gravity();
		for (; rise > 0; rise = nextRise(rise, gravity)) {
			feet += rise;
		}
		return feet;
	}

	/** How high a jump lifts the body's feet with nothing over it, in blocks. */
	private double jumpHeight() {
		return peak(0, JUMP_RISE);
	}

	/** What the body's next tick keeps of its last step. */
	private double stepKept() {
		return previousOnGround ? GROUND_KEPT : AIR_KEPT;
	}

	/** What the forward key adds to the body's step on ordinary ground. */
	private double groundPush() {
		return canSprint() ? SPRINT_GROUND_PUSH : GROUND_PUSH;
	}

	/** {@link #groundPush} in the air. */
	private double airPush() {
		return canSprint() ? SPRINT_AIR_PUSH : AIR_PUSH;
	}

	/**
	 * How much of a straight stretch has to be left for the body to sprint-jump
	 * along it: {@link ParkourReach#SPRINT_JUMP_STRETCH}, and what its gravity adds
	 * to the jump.
	 */
	private double sprintJumpStretch() {
		return ParkourReach.SPRINT_JUMP_STRETCH + (sprintJumpLength(gravity()) - sprintJumpLength(Body.GRAVITY));
	}

	/** How far a sprint-jump on the flat carries a body, in blocks. */
	private static double sprintJumpLength(double gravity) {
		double length = 0;
		double height = 0;
		double rise = JUMP_RISE;
		double step = SPRINT_GROUND_PUSH / (1 - GROUND_KEPT) + SPRINT_JUMP_PUSH;
		double kept = GROUND_KEPT;
		do {
			height += rise;
			length += step;
			rise = nextRise(rise, gravity);
			step = step * kept + SPRINT_AIR_PUSH;
			kept = AIR_KEPT;
		} while (height > 0);
		return length;
	}

	private boolean stopsABody(int x, int y, int z) {
		var kind = clearance.read(track.world(), x, y, z).kind();
		return kind == Kind.FLOOR || kind == Kind.POST || kind == Kind.BLOCKED
				|| kind == Kind.EDGE && !clearance.climbable(track.world(), x, y, z);
	}

	/**
	 * Whether the body is in the air over the gap or the drop to its cursor. A
	 * search would start in the pit from there, and a path adopted there past the
	 * landing.
	 */
	private boolean midFlight(Location location) {
		if (track == null) {
			return false;
		}
		var next = track.at(cursor);
		if (next.leap() == null && !next.drop()) {
			return false;
		}
		if (body.isOnGround()) {
			// On its first tick off an edge, a body still reports the ground its feet
			// left (ParkourReachIT): it falls once its centre is off the edge's block.
			var behind = track.at(cursor - 1);
			if (!next.drop() || location.getY() <= behind.y() - 1 + LOWEST_EDGE) {
				return false;
			}
			int x = location.getBlockX();
			int z = location.getBlockZ();
			return (x == behind.x() || x == next.x()) && (z == behind.z() || z == next.z())
					&& (x != behind.x() || z != behind.z());
		}
		return !afloat(location);
	}

	/**
	 * Whether the body is at point {@code i}: at its level in its block, or in its
	 * band beside a post or on a plate, and landed there after a drop or a leap, or
	 * where its next jump starts from a plate.
	 */
	private boolean reached(int i, Location location, int level, boolean onGround) {
		var point = track.at(i);
		boolean there = point.band() == null
				? location.getBlockX() == point.x() && location.getBlockZ() == point.z()
				: point.inBand(location);
		if (!there) {
			return false;
		}
		if (point.climb()) {
			return level == point.y();
		}
		if (level != point.y()) {
			// Passed over in a sprint-jump, on the flat
			return !onGround && level > point.y() && level <= point.y() + (int) jumpHeight() && i > 0
					&& track.at(i - 1).y() == point.y() && point.leap() == null && !track.at(i - 1).needsGround();
		}
		if (onGround || afloat(location) && wetPoint(point)) {
			return true;
		}
		if (point.needsGround()) {
			return false;
		}

		// OVER A PLATE THE BODY MAY HAVE TO LAND ON: when this flight ends under the
		// next step, the jump for it starts there
		if (previous == null || point.plate() == null || i + 1 >= track.size()) {
			return true;
		}
		var next = track.at(i + 1);
		if (next.y() <= level || next.climb() || next.leap() != null) {
			return true;
		}
		var floor = clearance.read(track.world(), next.x(), next.y() - 1, next.z());
		double top = next.y() - 1 + floor.low();
		double dx = next.aimX() - location.getX();
		double dz = next.aimZ() - location.getZ();
		double length = Math.hypot(dx, dz);
		double left = Math.max(Math.abs(dx), Math.abs(dz)) - 0.5 - halfWidth();
		double step = ((location.getX() - previous.getX()) * dx + (location.getZ() - previous.getZ()) * dz) / length;
		double feet = location.getY();
		double rise = feet - previous.getY();
		double gravity = gravity();
		double push = airPush();
		while (left > 0 && (rise > 0 || feet > top + LOWEST_EDGE)) {
			rise = nextRise(rise, gravity);
			feet += rise;
			step = step * AIR_KEPT + push;
			left -= step;
		}
		feet = peak(feet, rise);
		// A carpet there reads as nothing, and still stops the body
		boolean endsUnder = feet < top + LOWEST_EDGE;
		return !endsUnder || top - level <= body.getStepHeight() + LEVEL_EPSILON;
	}

	/**
	 * @return the block the body's feet are in, or the one above when it stands on
	 *         a partial floor
	 */
	private int level(Location location, boolean onGround) {
		double y = location.getY();
		int level = (int) Math.floor(y + LEVEL_EPSILON);
		if (!onGround || y - level <= LEVEL_EPSILON) {
			return level;
		}
		var world = track.world();
		double x = location.getX();
		double z = location.getZ();
		double half = halfWidth();
		int minX = (int) Math.floor(x - half);
		int maxX = (int) Math.floor(x + half);
		int minZ = (int) Math.floor(z - half);
		int maxZ = (int) Math.floor(z + half);
		for (int cx = minX; cx <= maxX; cx++) {
			for (int cz = minZ; cz <= maxZ; cz++) {
				var floor = clearance.read(world, cx, level, cz);
				if (floor.kind() == Kind.FLOOR && (Math.abs(floor.low() - (y - level)) <= LEVEL_EPSILON
						|| Math.abs(floor.high() - (y - level)) <= LEVEL_EPSILON)) {
					return level + 1;
				}
			}
		}
		return level;
	}

	/**
	 * How far the body stands, in the round, from the path still to walk: from the
	 * point before the cursor, or the first point the current lines replaced, to
	 * its end. Not to the cursor's own segment alone: a line just taken, or a
	 * leap's flight, puts the cursor far from the body.
	 */
	private double distanceToTrack(Location location) {
		int anchor = Math.max(line == null ? cursor - 1 : lineStart, 0);
		int last = track.size() - 1;
		double distance = Double.POSITIVE_INFINITY;
		for (int i = anchor; i == anchor || i < last; i++) {
			var start = track.at(i);
			var end = track.at(Math.min(i + 1, last));
			double x0 = start.aimX();
			double y0 = start.y();
			double z0 = start.aimZ();
			double ux = end.aimX() - x0;
			double uy = end.y() - y0;
			double uz = end.aimZ() - z0;
			double length = ux * ux + uy * uy + uz * uz;
			double along = length == 0
					? 0
					: Math.clamp(
							((location.getX() - x0) * ux + (location.getY() - y0) * uy + (location.getZ() - z0) * uz)
									/ length,
							0, 1);
			double dx = x0 + along * ux - location.getX();
			double dy = y0 + along * uy - location.getY();
			double dz = z0 + along * uz - location.getZ();
			distance = Math.min(distance, Math.sqrt(dx * dx + dy * dy + dz * dz));
		}
		return distance;
	}

	private static double distance(Location a, Location b) {
		double dx = a.getX() - b.getX();
		double dy = a.getY() - b.getY();
		double dz = a.getZ() - b.getZ();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/**
	 * Whether the water around the body is deep enough for a held jump to swim it
	 * up, past 0.4 of its eye height, the cut {@code BotPlayer.jump} makes. In
	 * less, the key only hops it over a wet floor.
	 */
	private boolean swimsUp(Location location) {
		var eye = body.getEyeLocation();
		if (location.getWorld() == null || eye.getWorld() == null) {
			return false;
		}
		return waterTop(location) - location.getY() > 0.4 * (eye.getY() - location.getY());
	}

	/**
	 * Whether the water carries the body, at the surface or under it. A floating
	 * body never lands: it counts as landed where a walk waits for the ground.
	 */
	private boolean afloat(Location location) {
		var world = location.getWorld();
		if (world == null || body.isOnGround()) {
			return false;
		}
		if (!clearance.water(world, location.getBlockX(), location.getBlockY(), location.getBlockZ())) {
			return false;
		}
		return waterTop(location) - location.getY() >= AFLOAT_DEPTH * body.getScale();
	}

	private boolean wetPoint(Point point) {
		return clearance.water(track.world(), point.x(), point.y(), point.z());
	}

	/**
	 * @return the height water stands to around the body, from its feet block up to
	 *         its eye block; the feet block's bottom if all are dry
	 */
	private double waterTop(Location location) {
		var world = location.getWorld();
		var eye = body.getEyeLocation();
		if (world == null || eye.getWorld() == null) {
			return Double.NaN;
		}
		int x = location.getBlockX();
		int z = location.getBlockZ();
		double top = location.getBlockY();
		for (int y = location.getBlockY(); y <= eye.getBlockY(); y++) {
			if (!clearance.water(world, x, y, z)) {
				continue;
			}
			// Vanilla's fluid height: a cell under a wet one and falling water (8 and
			// above) are full, flowing water of level 1 to 7 stands lower and lower
			int flow = clearance.waterLevel(world, x, y, z);
			boolean full = flow >= 8 || clearance.water(world, x, y + 1, z);
			top = Math.max(top, full ? y + 1.0 : y + (8 - flow) / 9.0);
		}
		return top;
	}

	private boolean breathless() {
		return body.isUnderWater() && body.getRemainingAir() <= BREATH_GUARD;
	}

	/** Starts a search to the current goal. */
	private void search() {
		var target = goal.clone();
		int searchGeneration = generation;
		searchedGoal = target;
		searching = true;
		CompletableFuture<PathResult> future;
		try {
			future = finder.find(body.getLocation(), target.clone(), rule, body.canSprint() ? pace : Pace.WALK,
					body.getStepHeight());
		} catch (RuntimeException e) {
			searching = false;
			throw e;
		}
		future.whenComplete((path, error) -> {
			if (searchGeneration != generation) {
				return;
			}
			searching = false;
			pending = new Landed(path, error, target);
		});
	}

	private void searchIfMoved() {
		if (goal == null || searching || status != WalkStatus.WALKING) {
			return;
		}
		var location = body.getLocation();
		if (midFlight(location)) {
			// It would start in the pit.
			return;
		}
		if (searchedGoal == null || distance(goal, searchedGoal) >= RESEARCH_DISTANCE) {
			search();
		}
	}

	/** Follows a track from the point after the one nearest the body. */
	private void adopt(Track adopted, Location fromGoal) {
		var location = body.getLocation();
		track = adopted;
		trackGoal = fromGoal;
		cursor = afterNearest(location);
		furthest = cursor;
		best = track.at(cursor).distanceTo(location);
		line = null;
		scan = -1;
		gliding = false;
		outOfGap = false;
		backing = false;
		backed = -1;
		exitBank = -1;
		carrying = false;
		offPathPending = false;
		previous = null;
	}

	/**
	 * @return the index of the point after the one nearest the body, or the last
	 */
	private int afterNearest(Location location) {
		int nearest = 0;
		double nearestDistance = Double.POSITIVE_INFINITY;
		for (int i = 0; i < track.size(); i++) {
			double d = track.at(i).distanceTo(location);
			if (d < nearestDistance) {
				nearest = i;
				nearestDistance = d;
			}
		}
		return Math.min(nearest + 1, track.size() - 1);
	}

	private void leaveGoalMode() {
		forgetSearches();
		goal = null;
		finder = null;
		rule = null;
		carrying = false;
		offPathPending = false;
		previous = null;
		pressedLeap = null;
	}

	/** Drops the searches, and what the walk to a goal counted. */
	private void forgetSearches() {
		generation++;
		searchedGoal = null;
		trackGoal = null;
		searching = false;
		pending = null;
		leapMisses.clear();
	}

	/** Leaves the walk with no path, waiting for its first from now on. */
	private void awaitFirstPath() {
		track = null;
		carrying = false;
		offPathPending = false;
		line = null;
		cursor = 0;
		stall = 0;
		best = Double.POSITIVE_INFINITY;
		landed = false;
		before = null;
	}

	/**
	 * Reads a path once, for the walk: its points, as feet blocks, how the body
	 * takes each, and where it aims. The blocks are read through {@code walkRule},
	 * as a search reads them.
	 */
	private Track readTrack(PathResult path, List<Location> points, World world, PathRule walkRule) {
		if (points == null || points.isEmpty()) {
			throw new IllegalArgumentException("path has no points");
		}
		int n = points.size();
		var xs = new int[n];
		var ys = new int[n];
		var zs = new int[n];
		for (int i = 0; i < n; i++) {
			var point = points.get(i);
			if (point == null || point.getWorld() == null || !point.getWorld().equals(world)) {
				throw new IllegalArgumentException(
						"path point " + i + " is in world " + (point == null ? null : worldName(point.getWorld()))
								+ ", not in the body's " + worldName(world));
			}
			xs[i] = point.getBlockX();
			ys[i] = point.getBlockY();
			zs[i] = point.getBlockZ();
		}

		// THE MOVES. A hinted path names them, and only this section asks it. A plain
		// path, like a vanilla mob's, is its points alone: its leaps, sneaks and climbs
		// are found from the points and the blocks, on a hinted path too. A parkour hop
		// is not: without a hint, a point off both axes is a diagonal walk
		var hinted = path instanceof HintedPathResult h ? h : null;
		var hops = new Hop[n];
		var leaps = new boolean[n];
		var sneaks = new boolean[n];
		var climbs = new boolean[n];
		for (int i = 0; i < n; i++) {
			int x = xs[i];
			int y = ys[i];
			int z = zs[i];
			var move = hinted == null ? null : hinted.getMove(i);
			// Only a sneaking body fits under a floor at its head.
			sneaks[i] = move == PathMove.SNEAK || clearance.read(world, x, y + 1, z).kind() == Kind.FLOOR;
			if (i == 0) {
				continue;
			}
			if (move == PathMove.PARKOUR) {
				hops[i] = hinted.getHop(i);
				if (hops[i] == null) {
					throw new UndescribedHop(i);
				}
			}
			int dx = Math.abs(x - xs[i - 1]);
			int dz = Math.abs(z - zs[i - 1]);
			leaps[i] = (dx == 0) != (dz == 0) && Math.max(dx, dz) > 1 || hops[i] != null && dx != 0 && dz != 0;
			int from = ys[i - 1];
			climbs[i] = move == PathMove.CLIMB || dx == 0 && dz == 0 && Math.abs(y - from) == 1
					&& (clearance.climbable(world, x, y, z) || clearance.climbable(world, x, from, z)
							|| clearance.scaffolding(world, x, y, z) || clearance.scaffolding(world, x, from, z)
							|| clearance.scaffolding(world, x, Math.min(y, from) - 1, z));
		}

		// POINTS ON A LEAF: the plate of an open trapdoor or iron door is the only
		// floor of its cell. The body aims at the middle of the band where its box
		// still overlaps that plate, across the plate's thin axis
		double scale = body.getScale();
		double half = BlockModel.BODY_HALF_WIDTH * scale;
		var blocks = new LineBlocks(world, walkRule);
		var plateBands = new Hop.Band[n];
		var bands = new Hop.Band[n];
		for (int i = 0; i < n; i++) {
			var floor = blocks.shape(xs[i], ys[i] - 1, zs[i]);
			if (floor.reading().kind() != Kind.EDGE || clearance.climbable(world, xs[i], ys[i] - 1, zs[i])) {
				continue;
			}
			var panel = floor.footprint();
			double spanX = panel.maxX() - panel.minX();
			double spanZ = panel.maxZ() - panel.minZ();
			if (spanX == spanZ) {
				continue;
			}
			boolean acrossX = spanX < spanZ;
			plateBands[i] = new Hop.Band(acrossX,
					(acrossX ? xs[i] + panel.minX() : zs[i] + panel.minZ()) - half + BlockModel.FLOOR_OVERLAP,
					(acrossX ? xs[i] + panel.maxX() : zs[i] + panel.maxZ()) + half - BlockModel.FLOOR_OVERLAP);

			// What stands beside the plate narrows the band: at the body's level, any
			// floor, however low (a carpet is none), since a body whose box is over it is
			// lifted off that level; and, above, the ledge a drop walks off with the floors
			// level with it, which hold the box up until it is clear of them
			boolean fromAbove = i > 0 && ys[i - 1] > ys[i] && !leaps[i];
			double lo = plateBands[i].from();
			double hi = plateBands[i].to();
			for (int side = -1; side <= 1; side += 2) {
				int x = acrossX ? xs[i] + side : xs[i];
				int z = acrossX ? zs[i] : zs[i] + side;
				for (int y = ys[i]; y < (fromAbove ? Math.max(ys[i] + 2, ys[i - 1]) : ys[i] + 2); y++) {
					var beside = blocks.shape(x, y, z);
					boolean narrows = switch (beside.reading().kind()) {
						case BLOCKED, POST, FLOOR, EDGE, DOOR -> true;
						default -> false;
					};
					var box = beside.footprint();
					if (narrows && side < 0) {
						lo = Math.max(lo, (acrossX ? x + box.maxX() : z + box.maxZ()) + half);
					} else if (narrows) {
						hi = Math.min(hi, (acrossX ? x + box.minX() : z + box.minZ()) - half);
					}
				}
			}
			// A stand no body holds, which the search offers all the same, keeps its band.
			bands[i] = hi > lo ? new Hop.Band(acrossX, lo, hi) : plateBands[i];
		}

		// POINTS PAST A POST: the body aims at the middle of the room beside it,
		// shared by the points one step before and after it. A path that turns there
		// is not aimed
		var bodyAt = body.getLocation();
		var aimTakenOver = new boolean[n];
		var landingRooms = new Hop.Band[n];
		for (int i = 0; i < n; i++) {
			boolean parkourLeap = hops[i] != null && leaps[i];
			var landingBand = parkourLeap ? hops[i].band() : null;
			if (parkourLeap && landingBand == null) {
				continue;
			}
			int in = stepAxis(xs, ys, zs, i, i - 1);
			int out = stepAxis(xs, ys, zs, i, i + 1);
			// For the point before, this one and the one after; null leaves its aim alone
			var rooms = new Hop.Band[3];
			if (landingBand != null) {
				// The path's, and the part of it that goes on beside the next point: nothing
				// there sends the body through the landing's posts
				boolean acrossX = landingBand.acrossX();
				int side = Integer.signum(acrossX ? xs[i - 1] - xs[i] : zs[i - 1] - zs[i]);
				double closer = side * (BlockModel.BODY_HALF_WIDTH - half);
				rooms[1] = new Hop.Band(acrossX, landingBand.from() - closer, landingBand.to() - closer);
				landingRooms[i] = rooms[1];
				if (out == (acrossX ? 0 : 1)) {
					rooms[2] = shared(rooms[1],
							besidePosts(blocks, xs[i + 1], ys[i + 1], zs[i + 1], acrossX, side, half));
				}
			} else {
				var feet = blocks.shape(xs[i], ys[i], zs[i]);
				var head = blocks.shape(xs[i], ys[i] + 1, zs[i]);
				boolean feetPost = feet.reading().kind() == Kind.POST;
				boolean headPost = head.reading().kind() == Kind.POST;
				if (!feetPost && !headPost || !feetPost && feet.reading().kind() != Kind.OPEN
						|| !headPost && head.reading().kind() != Kind.OPEN
						|| blocks.shape(xs[i], ys[i] - 1, zs[i]).reading().kind() != Kind.FLOOR) {
					continue;
				}
				if (in < 0 && out < 0 || in >= 0 && out >= 0 && in != out) {
					continue;
				}
				boolean acrossX = Math.max(in, out) == 0;
				// The +1 side first, or -1 for a body that stands there, with this move at it
				// or a step off: it cannot cross the posts. Further on, where it stands is
				// stale
				double postLo = Double.POSITIVE_INFINITY;
				for (var block : new Shape[]{feet, head}) {
					if (block.reading().kind() == Kind.POST) {
						postLo = Math.min(postLo, acrossX ? block.footprint().minX() : block.footprint().minZ());
					}
				}
				boolean onLowSide = acrossX
						? bodyAt.getX() < xs[i] + postLo && Math.abs(bodyAt.getZ() - zs[i]) <= 2.5
						: bodyAt.getZ() < zs[i] + postLo && Math.abs(bodyAt.getX() - xs[i]) <= 2.5;
				int first = onLowSide ? -1 : 1;
				int firstBeside = in < 0 ? i : i - 1;
				int lastBeside = out < 0 ? i : i + 1;
				Hop.Band room = null;
				boolean roomFits = false;
				for (int side : new int[]{first, -first}) {
					double lo = Double.NEGATIVE_INFINITY;
					double hi = Double.POSITIVE_INFINITY;
					boolean open = true;
					for (int e = firstBeside; open && e <= lastBeside; e++) {
						var beside = besidePosts(blocks, xs[e], ys[e], zs[e], acrossX, side, half);
						open &= beside != null;
						lo = beside == null ? lo : Math.max(lo, beside.from());
						hi = beside == null ? hi : Math.min(hi, beside.to());
					}
					if (!open || hi - lo < BlockModel.POST_SLACK) {
						continue;
					}
					// The side that meets the points aimed already is taken before one that would
					// move them: a walk along posts stays on its side
					var found = new Hop.Band(acrossX, lo, hi);
					boolean fits = true;
					for (int e = firstBeside; e <= lastBeside; e++) {
						fits &= bands[e] == null || bands[e].acrossX() != acrossX || shared(bands[e], found) != null;
					}
					if (room == null || !roomFits && fits) {
						room = found;
						roomFits = fits;
					}
				}
				rooms[0] = firstBeside < i ? room : null;
				rooms[1] = room;
				rooms[2] = lastBeside > i ? room : null;
			}
			for (int e = Math.max(i - 1, 0); e <= Math.min(i + 1, n - 1); e++) {
				var room = rooms[e - i + 1];
				if (room == null) {
					continue;
				}
				var both = shared(bands[e], room);
				if (both != null) {
					bands[e] = both;
					aimTakenOver[e] |= landingBand != null;
				} else if (landingBand != null || hops[e] == null || !leaps[e]) {
					// But never the aim of a landing, for the point after it.
					bands[e] = room;
					aimTakenOver[e] = true;
				}
			}
		}

		// THE START, on a low floor with a ceiling two blocks over it: a search leaves
		// it in the floor's own block, and the body stands on top, as level() counts it
		if (clearance.read(world, xs[0], ys[0], zs[0]).kind() == Kind.FLOOR) {
			ys[0]++;
		}

		// THE POINTS
		var read = new ArrayList<Point>(n);
		for (int i = 0; i < n; i++) {
			int x = xs[i];
			int y = ys[i];
			int z = zs[i];
			var behind = i == 0 ? null : read.get(i - 1);
			boolean drop = behind != null && y < behind.y() && !climbs[i];
			var plate = plateBands[i] == null
					? null
					: new Plate(plateBands[i].acrossX(), plateBands[i].from(), plateBands[i].to(), !aimTakenOver[i]);
			double aimX = x + 0.5;
			double aimZ = z + 0.5;
			if (bands[i] != null && bands[i].acrossX()) {
				aimX = (bands[i].from() + bands[i].to()) / 2;
			} else if (bands[i] != null) {
				aimZ = (bands[i].from() + bands[i].to()) / 2;
			}

			// A LEAP, on the line from the take-off block's centre to the landing's aim
			Leap leap = null;
			if (leaps[i]) {
				double dx = aimX - (behind.x() + 0.5);
				double dz = aimZ - (behind.z() + 0.5);
				double length = Math.hypot(dx, dz);

				// The seam: a plate nailed to the edge the body comes from ends a stride
				// before a full block does (ParkourReachIT.measureLeafTakeoffs: take-off
				// centres 0.38 to 0.49 in the cell, where a full block leaves at 1.3)
				double seam = GAP_TAKEOFF;
				var takeOffPlate = behind.plate();
				double acrossPlate = takeOffPlate == null ? 0 : takeOffPlate.acrossX() ? dx : dz;
				if (acrossPlate != 0) {
					int base = takeOffPlate.acrossX() ? behind.x() : behind.z();
					double min = takeOffPlate.low() - base + half - BlockModel.FLOOR_OVERLAP;
					double max = takeOffPlate.high() - base - half + BlockModel.FLOOR_OVERLAP;
					double end = acrossPlate > 0 ? max : 1 - min;
					seam = Math.min(GAP_TAKEOFF, (end + half - 0.5) * length / Math.abs(acrossPlate) - 0.5);
				}

				// Its pillar, where that line runs into it: the box reaches the pillar before
				// it leaves the pillar's row, or file. Not into a landing with posts, whose
				// centre is no aim
				var pillar = hops[i] == null ? null : hops[i].pillar();
				if (pillar != null) {
					double reach = 0.5 + halfWidth();
					double met = pillar.inRow()
							? (Math.abs(pillar.x() - behind.x()) - reach) / Math.abs(dx)
							: (Math.abs(pillar.z() - behind.z()) - reach) / Math.abs(dz);
					boolean meets = met < 1 && met * Math.abs(pillar.inRow() ? dz : dx) < reach;
					boolean intoPosts = hops[i].band() != null && pillar.openX() == x && pillar.openZ() == z;
					pillar = meets && !intoPosts ? pillar : null;
				}
				leap = new Leap(x != behind.x() && z != behind.z(), seam, pillar, landingRooms[i]);
			}
			read.add(new Point(x, y, z, aimX, aimZ, bands[i], plate, sneaks[i], climbs[i], drop, hops[i], leap));
		}
		return new Track(path, world, points, List.copyOf(read), path.canReachFinalPoint(), scale);
	}

	/**
	 * @return the part two bands have in common; {@code null} without one of them,
	 *         across different axes, or where less than
	 *         {@link BlockModel#POST_SLACK} is left
	 */
	private static Hop.Band shared(Hop.Band a, Hop.Band b) {
		if (a == null || b == null || a.acrossX() != b.acrossX()) {
			return null;
		}
		double from = Math.max(a.from(), b.from());
		double to = Math.min(a.to(), b.to());
		return to - from >= BlockModel.POST_SLACK ? new Hop.Band(a.acrossX(), from, to) : null;
	}

	/**
	 * @return where the body's centre passes the posts of a cell on one side of
	 *         them, across the walk; {@code null} if the column on that side is not
	 *         open, or holds a post one below, which pokes half a block up
	 */
	private static Hop.Band besidePosts(LineBlocks blocks, int x, int y, int z, boolean acrossX, int side,
			double half) {
		int sideX = acrossX ? x + side : x;
		int sideZ = acrossX ? z : z + side;
		if (blocks.shape(sideX, y, sideZ).reading().kind() != Kind.OPEN
				|| blocks.shape(sideX, y + 1, sideZ).reading().kind() != Kind.OPEN
				|| blocks.shape(sideX, y - 1, sideZ).reading().kind() == Kind.POST || !blocks.allows(sideX, y, sideZ)) {
			return null;
		}
		var feet = blocks.shape(x, y, z);
		var head = blocks.shape(x, y + 1, z);
		var room = BlockModel.postGap(feet.reading().kind() == Kind.POST ? feet.footprint() : null,
				head.reading().kind() == Kind.POST ? head.footprint() : null, blocks.shape(x, y - 1, z).footprint(),
				!acrossX, side, half);
		int across = acrossX ? x : z;
		return room == null ? null : new Hop.Band(acrossX, across + room[0], across + room[1]);
	}

	/**
	 * @return the axis a step between two points runs along: 1 for x, 0 for z, or
	 *         -1 when they are not one step apart on one level
	 */
	private static int stepAxis(int[] xs, int[] ys, int[] zs, int i, int j) {
		if (j < 0 || j >= xs.length || ys[j] != ys[i]) {
			return -1;
		}
		int dx = Math.abs(xs[i] - xs[j]);
		int dz = Math.abs(zs[i] - zs[j]);
		return dx + dz == 1 ? dx : -1;
	}

	/** A block as a walk's rule reads it: what it is, and the area it covers. */
	private record Shape(Reading reading, BlockModel.Footprint footprint) {
	}

	/**
	 * The blocks a line reads: the world through the clearance seam, with the
	 * rule's passage overrides where the view covers a block, and the rule.
	 */
	private final class LineBlocks implements PathLine.Blocks {

		private final World world;

		private final PathRule lineRule;

		private final BlockView view;

		/** The first path point the line replaces. */
		int start;

		/** The last path point the line replaces. */
		int end;

		LineBlocks(World world, PathRule lineRule) {
			this.world = world;
			this.lineRule = lineRule;
			this.view = clearance.view(world);
		}

		/**
		 * @return what the block at that position is to the body and the area of its
		 *         collision boxes: where the rule overrides the block, its reading and
		 *         the full block, as a search reads an overridden cell
		 */
		Shape shape(int x, int y, int z) {
			if (lineRule != PathRule.ANY && view.getBlockData(x, y, z) != null) {
				var passage = lineRule.passage(view, x, y, z);
				if (passage == null) {
					throw new IllegalStateException(
							"the path rule returned a null passage at " + x + " " + y + " " + z);
				}
				switch (passage) {
					case OPEN :
						return new Shape(Reading.OPEN, BlockModel.Footprint.FULL);
					case FLOOR :
						return new Shape(Reading.FULL_FLOOR, BlockModel.Footprint.FULL);
					case BLOCKED :
						return new Shape(Reading.BLOCKED, BlockModel.Footprint.FULL);
					case DEFAULT :
						break;
				}
			}
			return new Shape(clearance.read(world, x, y, z), clearance.footprint(world, x, y, z));
		}

		@Override
		public Reading read(int x, int y, int z) {
			return shape(x, y, z).reading();
		}

		@Override
		public boolean allows(int x, int y, int z) {
			return lineRule.allows(view, x, y, z);
		}

		@Override
		public double cost(int x, int y, int z) {
			return lineRule.cost(view, x, y, z);
		}

		@Override
		public boolean pathPoint(int x, int y, int z) {
			for (int i = start; i <= end; i++) {
				var point = track.at(i);
				if (point.x() == x && point.y() == y && point.z() == z) {
					return true;
				}
			}
			return false;
		}
	}

	private void requireMainThread() {
		if (!mainThread.getAsBoolean()) {
			throw new IllegalStateException("PathWalker must be used on the main thread");
		}
	}

	private void requireGoal(Location goal, PathFinder finder, PathRule rule) {
		if (goal == null || finder == null || rule == null) {
			throw new IllegalArgumentException("goal, finder and rule must not be null");
		}
		var world = body.getLocation().getWorld();
		if (goal.getWorld() == null || !goal.getWorld().equals(world)) {
			throw new IllegalArgumentException(
					"goal is in world " + worldName(goal.getWorld()) + ", not in the body's " + worldName(world));
		}
	}

	private static String worldName(World world) {
		return world == null ? null : world.getName();
	}
}
