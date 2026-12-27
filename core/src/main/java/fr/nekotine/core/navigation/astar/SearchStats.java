package fr.nekotine.core.navigation.astar;

/**
 * Read-only diagnostics of one {@link AStarPathFinder} search, implemented by
 * the paths it returns: cast a result of {@link AStarPathFinder#find} to read
 * them. They describe the search that produced the path and change nothing in
 * it. Where the world does no fall damage, a goal the search does not reach is
 * searched again with drops of up to 3 blocks only: the path and its cost are
 * then that second search's, and the expanded nodes those of both.
 */
public interface SearchStats {

	/**
	 * @return how many positions the search expanded (took out of its open set),
	 *         the goal included when reached; equals the node budget when the
	 *         search ran out of it, and is below it when the goal is unreachable
	 *         and every position the search can reach was expanded first; the sum
	 *         of both searches, each with the whole budget, when the goal was
	 *         searched again
	 */
	int getExpandedNodes();

	/**
	 * @return the A* cost of the returned path, in walk units at the search's pace
	 *         (travel time plus the rule's extra costs): to the goal when reached,
	 *         to the returned closest position otherwise; 0 for a path of only the
	 *         start
	 */
	double getCost();
}
