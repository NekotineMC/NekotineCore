package fr.nekotine.core.navigation;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;

/**
 * A {@link PathResult} that also tells how each point is reached. Walkers may
 * use the hints but must work without them, on any {@link PathResult}.
 */
public interface HintedPathResult extends PathResult {

	/**
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return how the body reaches that point from the one before it;
	 *         {@link PathMove#START} for index 0
	 * @throws IndexOutOfBoundsException
	 *             if there is no point at that index
	 */
	PathMove getMove(int index);

	/**
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return the hop that reaches that point, or {@code null} where the point is
	 *         not reached by a parkour hop. A path that names a
	 *         {@link PathMove#PARKOUR} hop describes it: {@link PathWalker} refuses
	 *         one that does not. A path that wraps another one must forward this
	 *         method, or its hops are refused. Build each {@link Hop} when the path
	 *         is made, not in here: an {@link IllegalArgumentException} of its
	 *         constructor, thrown while the walker reads the path, is taken for no
	 *         path, and nothing is logged
	 */
	default Hop getHop(int index) {
		return null;
	}
}
