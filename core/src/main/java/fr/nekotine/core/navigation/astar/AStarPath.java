package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.PathMove;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * An immutable path of {@link AStarPathFinder}: every getter returns fresh
 * {@link Location} copies; the next point index is always 0. Also reports its
 * search's {@link SearchStats}.
 */
final class AStarPath implements HintedPathResult, SearchStats {

	private final List<Location> points;

	private final List<PathMove> moves;

	/**
	 * What each node's parkour hop charged and how high its arc rose, {@code 0}
	 * where the move is no parkour hop: {@code PathWalker} replays the law at its
	 * own pace with these (Story 7.16's review, W1).
	 */
	private final double[] hopCharged;

	private final double[] hopApex;

	/**
	 * Which side of its cell a hop's take-off leaf plate stood against, {@code 0}
	 * where the body left a full block: the walk seams the hop inside the plate's
	 * band with it (Story 7.16's review, W5).
	 */
	private final int[] hopPlate;

	private final boolean reached;

	private final int expanded;

	private final double cost;

	AStarPath(World world, AStarSearch.Result result) {
		var points = new ArrayList<Location>(result.size());
		for (int i = 0; i < result.size(); i++) {
			points.add(new Location(world, result.xs()[i], result.ys()[i], result.zs()[i]));
		}
		this.points = List.copyOf(points);
		this.moves = List.of(result.moves());
		this.hopCharged = result.hopCharged();
		this.hopApex = result.hopApex();
		this.hopPlate = result.hopPlate();
		this.reached = result.reached();
		this.expanded = result.expanded();
		this.cost = result.cost();
	}

	@Override
	public double parkourCharged(int index) {
		return hopCharged[index];
	}

	@Override
	public double parkourApex(int index) {
		return hopApex[index];
	}

	@Override
	public int parkourTakeOff(int index) {
		return hopPlate[index];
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
		return reached;
	}

	@Override
	public PathMove getMove(int index) {
		return moves.get(index);
	}

	@Override
	public int getExpandedNodes() {
		return expanded;
	}

	@Override
	public double getCost() {
		return cost;
	}

	@Override
	public String toString() {
		return "AStarPath[reached=" + reached + ", points=" + points.size() + ", expanded=" + expanded + ", cost="
				+ cost + "]";
	}
}
