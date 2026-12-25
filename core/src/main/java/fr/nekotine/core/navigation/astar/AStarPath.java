package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Hop;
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

	private final Hop[] hops;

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
		this.hops = result.hops();
		this.reached = result.reached();
		this.expanded = result.expanded();
		this.cost = result.cost();
	}

	@Override
	public Hop getHop(int index) {
		return hops[index];
	}

	@Override
	public double parkourCharged(int index) {
		return hops[index] == null ? 0 : hops[index].charged();
	}

	@Override
	public double parkourApex(int index) {
		return hops[index] == null ? 0 : hops[index].apex();
	}

	@Override
	public int parkourTakeOff(int index) {
		return hops[index] == null ? 0 : hops[index].takeOff();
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
