package fr.nekotine.core.navigation;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;

/**
 * Finds a path a player-sized body can walk, under a caller's {@link PathRule}.
 * Callers depend on this port only, so the algorithm behind it can change
 * without touching them.
 *
 * <h2>Threads</h2>
 *
 * <p>
 * {@link #find} is called on the main thread. An implementation may search off
 * the main thread: it then reads the world only through a snapshot taken on the
 * main thread inside {@code find}, calls the rule only off the main thread and
 * only with that snapshot's {@link BlockView}, and completes the future on the
 * main thread. A synchronous implementation completes it before returning. A
 * search that fails (e.g. the rule throws) completes the future exceptionally.
 * If the implementation's owning plugin is disabled before completion, the
 * future may never complete.
 *
 * <h2>Result</h2>
 *
 * <p>
 * The points are feet block positions (integer coordinates, like Paper's mob
 * paths), in {@code from}'s world, the start first. When the goal cannot be
 * reached, the path leads to the reached point closest to the goal and
 * {@link PathResult#canReachFinalPoint()} is {@code false}. Results are
 * immutable; {@link PathResult#getNextPointIndex()} is 0, since the follower
 * keeps its own cursor. An implementation may return a
 * {@link HintedPathResult}. A path may lead through blocks only a sneaking body
 * fits under (hinted {@link PathMove#SNEAK}); its moves into and out of them
 * are straight walks on one level.
 *
 * <p>
 * The same inputs on the same world give the same path.
 */
public interface PathFinder {

	/**
	 * Finds a path between two places, both read before this returns: the caller
	 * may change its locations afterwards.
	 *
	 * @param from
	 *            where the body stands
	 * @param to
	 *            where it should go, in the same world
	 * @param rule
	 *            the passability and cost rule of this search
	 * @return a future of the path, completed on the main thread
	 * @throws IllegalStateException
	 *             if not called on the main thread, or if the implementation cannot
	 *             search (e.g. its owning plugin is disabled)
	 * @throws IllegalArgumentException
	 *             if an argument or a location's world is {@code null}, or the
	 *             locations are in different worlds
	 */
	CompletableFuture<PathResult> find(Location from, Location to, PathRule rule);

	/**
	 * Finds a path for a body moving at {@code pace}: an implementation may offer
	 * only moves usable at that pace and cost each move by its travel time at it,
	 * so the path is the fastest rather than the shortest. By default, the pace is
	 * ignored and this calls {@link #find(Location, Location, PathRule)}.
	 *
	 * @param pace
	 *            how fast the body will follow the path
	 * @return a future of the path, completed on the main thread
	 * @throws IllegalStateException
	 *             as {@link #find(Location, Location, PathRule)}
	 * @throws IllegalArgumentException
	 *             as {@link #find(Location, Location, PathRule)}, or if
	 *             {@code pace} is {@code null}
	 * @see #find(Location, Location, PathRule)
	 */
	default CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace) {
		if (pace == null) {
			throw new IllegalArgumentException("pace is null");
		}
		return find(from, to, rule);
	}

	/**
	 * Finds a path for a body moving at {@code pace} that walks up rises of up to
	 * {@code stepHeight} blocks without jumping (a player's
	 * {@link org.bukkit.attribute.Attribute#STEP_HEIGHT}): an implementation may
	 * offer such rises as walks and cost them as walks. By default, the step height
	 * is ignored and this calls {@link #find(Location, Location, PathRule, Pace)}.
	 *
	 * @param stepHeight
	 *            how high the body walks up without jumping, in blocks
	 * @return a future of the path, completed on the main thread
	 * @throws IllegalStateException
	 *             as {@link #find(Location, Location, PathRule)}
	 * @throws IllegalArgumentException
	 *             as {@link #find(Location, Location, PathRule, Pace)}, or if
	 *             {@code stepHeight} is negative or not finite
	 * @see #find(Location, Location, PathRule, Pace)
	 */
	default CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace,
			double stepHeight) {
		if (!(stepHeight >= 0) || Double.isInfinite(stepHeight)) {
			throw new IllegalArgumentException("step height must be finite and >= 0, got " + stepHeight);
		}
		return find(from, to, rule, pace);
	}
}
