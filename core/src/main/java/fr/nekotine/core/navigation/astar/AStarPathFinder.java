package fr.nekotine.core.navigation.astar;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathFinder;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.SwimReach;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

/**
 * A grid A* {@link PathFinder} for a player-sized body, searching off the main
 * thread.
 *
 * <p>
 * {@link #find} snapshots, on the main thread, the loaded chunks over the box
 * of {@code from} and {@code to} widened by a margin on every side, and always
 * by at least one block more than the deepest drop below (4 blocks, 17 where
 * the world does no fall damage) and 2 above so floors and heads near both ends
 * are covered (clamped to the world height); it never loads a chunk, and blocks
 * outside the box or in an unloaded chunk are impassable. The search then runs
 * on a Bukkit async task, calling the rule there with the snapshot's view only,
 * and the future completes on the main thread in a later tick. A failed search
 * is logged once at WARNING through the plugin's logger, then completes the
 * future exceptionally. If the plugin is disabled before completion, Bukkit
 * cancels the pending tasks and the future may never complete.
 *
 * <p>
 * Walking model: blocks are read by their collision shape ({@link BlockModel},
 * each distinct block state once per search): a floor below, whose tops under
 * the body may be partial (slabs, stairs, closed trapdoors, snow layers), feet
 * and head in blocks with no collision, a carpet, a wooden door, or an edge
 * cell (an open trapdoor, a ladder, an iron door) crossed only through its free
 * faces; lanterns are floors the body cannot be in, and fences, walls, glass
 * panes, bars, end rods, lightning rods and chains are posts passed beside (no
 * body stands on one). 8-way walks, steps one level up and drops of up to 3
 * blocks, straight or diagonal (a diagonal only when both sides are clear at
 * every level the body passes through, and never into or out of a door or an
 * edge cell); where the world's {@link GameRules#FALL_DAMAGE} rule is off when
 * the search is asked for, drops go down to 16 blocks, jumps landing no lower
 * than elsewhere; a rise within the body's step height (the search's, see
 * {@link #find(Location, Location, PathRule, Pace, double)}, otherwise
 * {@link #VANILLA_STEP_HEIGHT}) is walked and costs a walk, a higher one up to
 * {@link BlockModel#JUMP_RISE} is jumped, and axis-aligned jumps over gaps of 1
 * to 3 blocks with no floor and a clear arc (up to 2 onto a block one level up,
 * up to 3 onto one up to 3 levels lower; hinted
 * {@link fr.nekotine.core.navigation.PathMove#GAP_JUMP}). So diagonal steps and
 * drops only take outside corners (a lone block, a ledge's corner); onto a wide
 * step or off a straight ledge the path zigzags. A diagonal step also needs the
 * block above the start head free of any door, where a straight step only needs
 * it passable. Under a block that leaves {@link BlockModel#SNEAK_ROOM} blocks
 * or more but no room to stand (a top slab over a full floor, a full block over
 * a bottom slab), the body sneaks: such sneak cells are entered and left only
 * by straight walks on one level within the step height, cost at sneaking speed
 * at every pace, and hinted {@link fr.nekotine.core.navigation.PathMove#SNEAK}
 * into them. Water may be swum at its surface: a liquid feet cell with plain
 * air above, over water or a floor, is entered, crossed straight or diagonally
 * and left at the swim or wade speed {@link SwimReach} measured for the pace,
 * hinted {@link fr.nekotine.core.navigation.PathMove#SWIM}; a body walks down
 * off a bank into the surface under it (a
 * {@link fr.nekotine.core.navigation.PathMove#DROP} at the dry fall's price)
 * and climbs it out onto a bank whose floor stands up to
 * {@link SwimReach#BANK_RISE_MAX} above the water, the walker's dip-and-rise of
 * {@link SwimReach#EXIT_STAND_TICKS} ticks hinted
 * {@link fr.nekotine.core.navigation.PathMove#STEP_UP}; no floating body jumps.
 * Ladders, vines and scaffolding are climbed up and down
 * ({@link fr.nekotine.core.navigation.PathMove#CLIMB}). Leaps no straight gap
 * describes are taken as far as {@link ParkourReach} measured
 * ({@link fr.nekotine.core.navigation.PathMove#PARKOUR}): over a gap off both
 * axes, past a wall in the way (a neo), off a ladder or a vine, and under a low
 * ceiling. Lava, bubble columns, the other blocked liquids and hazards block —
 * water alone is crossed, swum at its surface. A start or goal inside a
 * non-passable block (a slab, a dirt path) counts from the block above; one in
 * the air, from the first floor below, a start no deeper than a drop (or from
 * the water it falls into, where falls do no damage), a goal within 3 blocks in
 * any world; one standing in the gap beside a post, from the column its box
 * reaches beside it; one whose feet block is climbable (a ladder or vine)
 * settles down its column to the first block with a floor below, then drops as
 * in the air. The snapshot reaches only {@link Math#max(int, int) max}(margin,
 * 4) blocks below the lower end, or max(margin, 17) where falls do no damage,
 * so a ladder taller than that leaves the path partial. The rule's
 * {@link PathRule#passage} overrides are honoured inside the snapshot (outside
 * it, blocks stay impassable and the rule is not asked). Results are
 * {@link HintedPathResult}s and {@link SearchStats} (the nodes the search
 * expanded and the cost of the returned path). Each search is for a
 * {@link Pace} ({@link Pace#WALK} for
 * {@link #find(Location, Location, PathRule)}): at {@link Pace#WALK} it only
 * jumps 1-block gaps, which need no sprint, and at the other paces every gap;
 * move costs are travel times at that pace (walking one block costs 1), so the
 * path is the fastest at it. A search expands at most its node budget of
 * positions; running out counts as unreachable. Where falls do no damage, a
 * goal not reached is searched again, with a budget of its own, with drops of
 * up to 3 blocks only, and that path is the result: a partial path leads no
 * body down a hole it may not get out of. No caching: each call snapshots and
 * searches anew.
 */
public final class AStarPathFinder implements PathFinder {

	/** Default margin around the from/to box, in blocks. */
	public static final int DEFAULT_MARGIN = 16;

	/**
	 * A vanilla player's step height, in blocks: what a search with no step height
	 * walks up.
	 */
	public static final double VANILLA_STEP_HEIGHT = 0.6;

	/** Default node budget per search. */
	public static final int DEFAULT_NODE_BUDGET = 100_000;

	private final Plugin plugin;

	private final int margin;

	private final int nodeBudget;

	/** A finder with {@link #DEFAULT_MARGIN} and {@link #DEFAULT_NODE_BUDGET}. */
	public AStarPathFinder(Plugin plugin) {
		this(plugin, DEFAULT_MARGIN, DEFAULT_NODE_BUDGET);
	}

	/**
	 * @param plugin
	 *            owner of the search tasks
	 * @param margin
	 *            how far, in blocks, a path may leave the box of its two ends
	 * @param nodeBudget
	 *            how many positions a search may expand
	 * @throws IllegalArgumentException
	 *             if the plugin is null, the margin negative or the budget below 1
	 */
	public AStarPathFinder(Plugin plugin, int margin, int nodeBudget) {
		if (plugin == null) {
			throw new IllegalArgumentException("plugin is null");
		}
		if (margin < 0) {
			throw new IllegalArgumentException("margin must be >= 0, got " + margin);
		}
		if (nodeBudget < 1) {
			throw new IllegalArgumentException("node budget must be at least 1, got " + nodeBudget);
		}
		this.plugin = plugin;
		this.margin = margin;
		this.nodeBudget = nodeBudget;
	}

	/**
	 * {@inheritDoc}
	 *
	 * @throws IllegalStateException
	 *             also if the owning plugin is disabled
	 */
	@Override
	public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule) {
		return find(from, to, rule, Pace.WALK);
	}

	/**
	 * {@inheritDoc}
	 *
	 * @throws IllegalStateException
	 *             also if the owning plugin is disabled
	 */
	@Override
	public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace) {
		return find(from, to, rule, pace, VANILLA_STEP_HEIGHT);
	}

	/**
	 * {@inheritDoc}
	 *
	 * @throws IllegalStateException
	 *             also if the owning plugin is disabled
	 */
	@Override
	public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace, double stepHeight) {
		if (!Bukkit.isPrimaryThread()) {
			throw new IllegalStateException("PathFinder.find must be called on the main thread");
		}
		if (from == null || to == null || rule == null || pace == null) {
			throw new IllegalArgumentException("from, to, rule and pace must not be null");
		}
		if (!(stepHeight >= 0) || Double.isInfinite(stepHeight)) {
			throw new IllegalArgumentException("step height must be finite and >= 0, got " + stepHeight);
		}
		var world = from.getWorld();
		var toWorld = to.getWorld();
		if (world == null || toWorld == null) {
			throw new IllegalArgumentException("from and to must have a world");
		}
		if (!world.equals(toWorld)) {
			throw new IllegalArgumentException(
					"from and to are in different worlds: " + world.getName() + ", " + toWorld.getName());
		}
		if (!plugin.isEnabled()) {
			throw new IllegalStateException("the pathfinder's plugin " + plugin.getName() + " is disabled");
		}
		int fx = from.getBlockX();
		int fy = from.getBlockY();
		int fz = from.getBlockZ();
		int tx = to.getBlockX();
		int ty = to.getBlockY();
		int tz = to.getBlockZ();
		// An unset rule is on, as vanilla's is.
		int maxDrop = Boolean.FALSE.equals(world.getGameRuleValue(GameRules.FALL_DAMAGE))
				? AStarSearch.MAX_HARMLESS_DROP
				: AStarSearch.MAX_DROP;
		var view = SnapshotView.take(world, Math.min(fx, tx) - margin, Math.min(fy, ty) - Math.max(margin, maxDrop + 1),
				Math.min(fz, tz) - margin, Math.max(fx, tx) + margin, Math.max(fy, ty) + Math.max(margin, 2),
				Math.max(fz, tz) + margin);
		// The caller may change its locations before the task runs
		var start = from.toVector();
		var goal = to.toVector();
		var future = new CompletableFuture<PathResult>();
		var scheduler = plugin.getServer().getScheduler();
		Runnable search = () -> {
			PathResult result = null;
			Throwable error = null;
			try {
				result = new AStarPath(world, AStarSearch.search(view, view, rule, pace, stepHeight, maxDrop,
						AStarSearch.WEIGHT, start, goal, nodeBudget));
			} catch (Throwable t) {
				error = t;
				plugin.getLogger().log(Level.WARNING, "path search from " + fx + " " + fy + " " + fz + " to " + tx + " "
						+ ty + " " + tz + " in " + world.getName() + " failed", t);
			}
			var path = result;
			var failure = error;
			try {
				scheduler.runTask(plugin, () -> complete(future, path, failure));
			} catch (IllegalPluginAccessException e) {
				if (failure != null) {
					e.addSuppressed(failure);
				}
				future.completeExceptionally(e);
			}
		};
		try {
			scheduler.runTaskAsynchronously(plugin, search);
		} catch (IllegalPluginAccessException e) {
			throw new IllegalStateException("the pathfinder's plugin " + plugin.getName() + " is disabled", e);
		}
		return future;
	}

	private static void complete(CompletableFuture<PathResult> future, PathResult path, Throwable failure) {
		if (failure != null) {
			future.completeExceptionally(failure);
		} else {
			future.complete(path);
		}
	}
}
