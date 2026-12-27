package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Hop;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import java.util.Arrays;

/**
 * A grid A* for a player-sized body over a {@link CellGrid}, with no server and
 * no thread of its own: one instance runs one search.
 *
 * <p>
 * {@link #expand} reads what holds the body and what stands around it, and
 * picks the moves to try; each move is judged in the method of its name, and
 * offered by {@link #relax}. Positions are feet blocks; {@code top} is the top
 * of the floor under the body, in blocks above that floor block's bottom.
 *
 * <h2>Where a body can be</h2>
 * <ul>
 * <li>{@link #standable}: on a floor, or on the top edge of an open trapdoor's
 * or iron door's plate (a "panel", or "leaf"), 3/16 of a block wide.
 * <li>{@link #sneakable}: under a low ceiling. Entered and left by
 * {@link #sneak} alone: a sneaking body backs off edges, so it never walks off
 * one.
 * <li>{@link #postCell}: beside a fence, a wall or a pane. Entered by
 * {@link #passPost} or a hop, left by {@link #passPost} alone, along the gap it
 * was threaded through.
 * <li>{@link #swimCell}: at the surface of water. A floating body has no floor
 * to push from: it takes no jump and no drop.
 * <li>{@link #climbCell}: on a ladder or a vine. A scaffolding cell is no climb
 * cell: a body stands on the one below it, walks through a column of them as
 * over floors, and does not slide down.
 * </ul>
 *
 * <h2>The rule</h2>
 *
 * <p>
 * {@link PathRule#passage} overrides a block's reading ({@link PassageGrid}).
 * {@link PathRule#allows} is asked about the end of every move, never about the
 * start, and about what the feet pass on the way: the sides of a diagonal, the
 * columns of a gap, the levels of a fall. Not about the body's own column when
 * it rises to a bank or off rungs, nor the cell over a rung it climbs down to.
 *
 * <h2>Costs</h2>
 *
 * <p>
 * Costs are travel times at the search's {@link Pace}, in walk units: walking
 * one block costs 1, as {@link PathRule#cost} assumes, and one tick costs
 * {@link #TICK}. A jump costs its flight, the same at every pace. So do
 * sneaking and climbing, whose speed is clamped whatever keys the body holds.
 *
 * <h2>Determinism</h2>
 *
 * <p>
 * The same grid, rule and inputs give the same path: nodes get ids in the order
 * they are first asked about, the open set orders by f, then h, then id, and
 * with equal costs the first move offered wins. So the order in which moves are
 * offered, and in which the rule is asked, is part of the answer.
 */
final class AStarSearch {

	/**
	 * The highest drop a path may take where falls do damage, in blocks: the height
	 * that costs no health. A jump lands no lower in any world.
	 */
	static final int MAX_DROP = 3;

	/**
	 * The highest drop a path may walk off where the world does no fall damage, in
	 * blocks: {@link AStarPathFinder#DEFAULT_MARGIN}, the depth the snapshot surely
	 * holds under both ends of a path, the landing's floor one level under it
	 * included. {@link #DROP_TICKS} prices no deeper one.
	 */
	static final int MAX_HARMLESS_DROP = 16;

	/**
	 * The most levels a start or a goal in water may rise to its surface: what a
	 * body has the breath for, and what the snapshot shows (see
	 * {@link SwimReach#MAX_RISE}).
	 */
	static final int MAX_RISE = SwimReach.MAX_RISE;

	static final double WALK_COST = 1;

	static final double DIAGONAL_COST = Math.sqrt(2);

	static final double DOOR_COST = 2;

	/** A player's walking speed on flat ground, in blocks per tick. */
	static final double WALK_SPEED = 0.2158;

	/** A player's sprinting speed on flat ground, in blocks per tick. */
	static final double SPRINT_SPEED = 0.2806;

	/**
	 * A player's speed on flat ground once its sprint-jumps chain, in blocks per
	 * tick: measured over an 18-block lane by {@code ParkourReachIT}'s
	 * {@code run-fastest} row. The chain needs 15 ticks to build up, where
	 * sprinting alone needs 7.
	 */
	static final double CHAIN_SPEED = 0.36;

	/**
	 * How much the open set inflates the heuristic: it orders by
	 * {@code g + weight · h}, which expands far fewer nodes on maps full of holes.
	 * A path costs at most {@code weight} times the cheapest, but where a flight
	 * under a ceiling costs less than {@link #heuristic} says.
	 */
	static final double WEIGHT = 1.2;

	/** A player's sneaking speed, as a fraction of its walking speed. */
	static final double SNEAK_SPEED = 0.3;

	/**
	 * A player's speed climbing up a ladder, vine or scaffolding, in blocks per
	 * tick.
	 */
	static final double CLIMB_UP_SPEED = 0.1176;

	/** A player's speed sliding down a ladder or vine, in blocks per tick. */
	static final double CLIMB_DOWN_SPEED = 0.15;

	/** The cost of one tick of travel. */
	static final double TICK = WALK_COST * WALK_SPEED;

	/**
	 * Ticks a jump's flight lasts when it comes down where it left the ground: the
	 * gap, flat, water, diagonal and neo rows of {@code ParkourReachIT} are all 11,
	 * walking or sprinting, however far the arc carries the body.
	 */
	static final double HOP_TICKS = 11;

	/**
	 * Ticks a flight lasts that comes down one block above the floor it left: the
	 * {@code step-up}, {@code rise-1-1}, {@code rise-1-2} and room-3 window rows of
	 * {@code ParkourReachIT}, at both paces.
	 */
	static final double RISE_TICKS = 8;

	/** The block a jumped step crosses is inside its flight. */
	static final double STEP_UP_COST = RISE_TICKS * TICK;

	/**
	 * Ticks the flight of a hop landing 1, 2 or 3 blocks below its take-off lasts:
	 * {@code ParkourReachIT}'s {@code drop-1} to {@code drop-3} rows.
	 */
	static final double[] FALL_TICKS = {13, 14, 16};

	/**
	 * Ticks a drop of 1 to {@link #MAX_HARMLESS_DROP} blocks without a jump is
	 * priced at: the fall {@code ParkourReachIT.measureWalkedDrops} measured, from
	 * the last ground tick to the landing tick (5 for 1 block, 22 for 16, at every
	 * pace), plus 8, which is not measured: it keeps drops of 1 to 3 blocks at the
	 * price they had before deeper ones were allowed. The true price is estimated 2
	 * to 6 ticks lower.
	 */
	static final double[] DROP_TICKS = {13, 15, 17, 18, 20, 21, 22, 23, 24, 25, 26, 26, 27, 28, 29, 30};

	/**
	 * Ticks a hop whose apex a ceiling caps lasts: the head meets the ceiling on
	 * the way up and the body comes down straight off it ({@code ParkourReachIT}'s
	 * {@code ceil-2-1}, {@code secretariat} and {@code win-25} rows, all 3).
	 */
	static final double CAPPED_TICKS = 3;

	/**
	 * How many more ticks a leap off a ladder or a vine costs: the clamp on a body
	 * inside the block leaves the jump with no run, and {@code ParkourReachIT}'s
	 * {@code climb-1} to {@code climb-3-fast} rows flew 13 where the same leap off
	 * the ground flies 11.
	 */
	static final double CLIMB_RUN_UP_TICKS = 2;

	/** The widest gap a path may jump on the same level or lower, in blocks. */
	static final int MAX_GAP = 3;

	/** The widest gap a path may jump onto a block one level up, in blocks. */
	static final int MAX_GAP_UP = 2;

	/**
	 * The widest gap a straight parkour jump clears, in columns:
	 * {@code ParkourReachIT} landed every 1 and 2 column gap it drove and fell in
	 * the pit at 3, whether the landing was a level up or the body's own.
	 */
	static final int MAX_PARKOUR_GAP = 2;

	static final double CLIMB_UP_COST = TICK / CLIMB_UP_SPEED;

	static final double CLIMB_DOWN_COST = TICK / CLIMB_DOWN_SPEED;

	/**
	 * How far the box of a body centred on a panel's top hangs over the next
	 * column, in blocks.
	 */
	private static final double OVERHANG = BlockModel.BODY_HALF_WIDTH - ParkourReach.PLATE / 2;

	private static final int NO_LANDING = Integer.MIN_VALUE;

	/** Straight neighbours first, then diagonals: the fixed visiting order. */
	private static final int[] DX = {0, 1, 0, -1, 1, 1, -1, -1};

	private static final int[] DZ = {-1, 0, 1, 0, -1, 1, 1, -1};

	/** The face a straight move along each of the first 4 directions leaves by. */
	private static final int[] FACES = {BlockModel.NORTH, BlockModel.EAST, BlockModel.SOUTH, BlockModel.WEST};

	private static final int NO_MOVE = 0;

	private static final int WALKED = 1;

	private static final int JUMPED = 2;

	private static final double EPSILON = 1e-6;

	/** How far from a floor's top a body's feet still stand on it, in blocks. */
	private static final double FLOOR_TOP_TOLERANCE = 0.01;

	private static final byte RULE_KNOWN = 1;

	private static final byte RULE_ALLOWED = 2;

	private static final PathMove[] MOVES = PathMove.values();

	/**
	 * The outcome of a search: feet block positions, the start first, with the move
	 * that reaches each one; how many nodes the search expanded and the cost of the
	 * returned path (see {@link SearchStats}). {@code hops} holds {@code null}
	 * where the move is no {@link PathMove#PARKOUR} hop.
	 */
	record Result(int[] xs, int[] ys, int[] zs, PathMove[] moves, Hop[] hops, boolean reached, int expanded,
			double cost) {

		int size() {
			return xs.length;
		}
	}

	private final PassageGrid grid;

	/** How high the body walks up without jumping, in blocks. */
	private final double step;

	/**
	 * The highest drop this search walks off, or settles a start by: jumps and the
	 * goal keep {@link #MAX_DROP}.
	 */
	private final int maxDrop;

	private final BlockView view;

	private final PathRule rule;

	/** The cost of a block of ground travel. */
	private final double scale;

	/** Whether this pace chain-jumps a straight stretch, see {@link #chained}. */
	private final boolean chains;

	/** The cost of a block of a chain-jumped stretch. */
	private final double chainScale;

	/** The cost of a block of water with more water under it. */
	private final double swimScale;

	/** The cost of a block of water with a floor under it. */
	private final double wadeScale;

	/** The widest gap this search jumps. */
	private final int maxGap;

	/** See {@link #WEIGHT}; per search, since searches run on several threads. */
	private final double weight;

	/** How far this pace's jump carries at its full apex. */
	private final double parkourReach;

	/** How far its leap off a ladder or a vine carries at its full apex. */
	private final double climbExitReach;

	/**
	 * Whether this pace's body clears a jump a ceiling caps: {@code ParkourReachIT}
	 * landed every one it drove at a sprint and fell in all of them walking.
	 */
	private final boolean jumpsUnderACeiling;

	/** The heuristic's cost of a block, see {@link #heuristic}. */
	private final double cheapest;

	private final IdTable table = new IdTable();

	private int count;

	private int[] xs = new int[256];

	private int[] ys = new int[256];

	private int[] zs = new int[256];

	private double[] g = new double[256];

	private double[] f = new double[256];

	private double[] h = new double[256];

	private double[] extra = new double[256];

	private int[] parent = new int[256];

	private byte[] move = new byte[256];

	private byte[] flags = new byte[256];

	/** See {@link #recordHop}. */
	private double[] hopCharged = new double[256];

	private double[] hopApex = new double[256];

	private byte[] hopPlate = new byte[256];

	/** How many columns from its take-off a hop's pillar stands, 0 without one. */
	private byte[] hopPillar = new byte[256];

	/** Whether a hop comes down in the {@link #postBand} of its landing. */
	private boolean[] hopBesidePost = new boolean[256];

	private int[] heapIndex = new int[256];

	private int[] heap = new int[256];

	private int heapSize;

	private int gx;

	private int gy;

	private int gz;

	/**
	 * Which of the 4×4 columns {@link #diagonalHop} may sweep in the direction
	 * being tried have air or water in the row under the body, as bits
	 * {@code a * 4 + b}; -1 until they are read.
	 */
	private int voidColumns = -1;

	private AStarSearch(PassageGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int maxDrop) {
		this.weight = weight;
		this.maxDrop = maxDrop;
		this.grid = grid;
		this.view = view;
		this.rule = rule;
		this.step = stepHeight;
		boolean walking = pace == Pace.WALK;
		chains = pace == Pace.FASTEST;
		maxGap = walking ? 1 : MAX_GAP;
		parkourReach = walking ? ParkourReach.WALK_REACH : ParkourReach.REACH;
		climbExitReach = walking ? ParkourReach.CLIMB_EXIT_WALK_REACH : ParkourReach.CLIMB_EXIT_REACH;
		jumpsUnderACeiling = !walking;
		double ground = walking ? WALK_SPEED : SPRINT_SPEED;
		double swimSpeed = walking ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED;
		double wadeSpeed = walking ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED;
		scale = TICK / ground;
		chainScale = TICK / CHAIN_SPEED;
		swimScale = TICK / swimSpeed;
		wadeScale = TICK / wadeSpeed;
		// The widest gap jump covers its gap and the block it lands on. Drops and
		// bank climbs cost more a block than a walk. Water is slower too, and
		// counts here only so that the bound survives new measures of it
		double hop = (maxGap + 1) / HOP_TICKS;
		cheapest = TICK / Math.max(Math.max(chains ? CHAIN_SPEED : ground, hop), Math.max(swimSpeed, wadeSpeed));
	}

	/** At {@link Pace#WALK} and {@link AStarPathFinder#VANILLA_STEP_HEIGHT}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, int sx, int sy, int sz, int gx, int gy, int gz,
			int budget) {
		return search(grid, view, rule, Pace.WALK, sx, sy, sz, gx, gy, gz, budget);
	}

	/** At {@link AStarPathFinder#VANILLA_STEP_HEIGHT}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, int sx, int sy, int sz, int gx,
			int gy, int gz, int budget) {
		return search(grid, view, rule, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, sx, sy, sz, gx, gy, gz, budget);
	}

	/** At {@link #WEIGHT}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, int sx, int sy,
			int sz, int gx, int gy, int gz, int budget) {
		return search(grid, view, rule, pace, stepHeight, WEIGHT, sx, sy, sz, gx, gy, gz, budget);
	}

	/** With drops of up to {@link #MAX_DROP}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		return search(grid, view, rule, pace, stepHeight, weight, MAX_DROP, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * Searches a path from the start to the goal feet block, both settled first
	 * (see {@link #settle}).
	 *
	 * @param pace
	 *            the pace the path is for: which jumps it may take, and the speed
	 *            its costs are travel times at
	 * @param stepHeight
	 *            how high the body walks up without jumping, in blocks
	 * @param weight
	 *            see {@link #WEIGHT}; 1 gives the cheapest path
	 * @param maxDrop
	 *            the highest drop to walk off: {@link #MAX_DROP}, or
	 *            {@link #MAX_HARMLESS_DROP} where the world does no fall damage
	 * @param budget
	 *            how many nodes the search may expand; running out counts as
	 *            unreachable
	 * @return the path to the goal, or, if the goal is not reached, to the expanded
	 *         node closest to it (Euclidean, ties to the lowest cost)
	 * @throws IllegalStateException
	 *             if the rule returns a negative or non-finite cost, or a
	 *             {@code null} passage
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int maxDrop, int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		check(budget, pace, stepHeight);
		return new AStarSearch(new PassageGrid(grid, view, rule), view, rule, pace, stepHeight, weight, maxDrop)
				.answer(pace, sx, sy, sz, gx, gy, gz, budget);
	}

	/** At {@link Pace#WALK} and {@link AStarPathFinder#VANILLA_STEP_HEIGHT}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, double sx, double sy, double sz, double gx,
			double gy, double gz, int budget) {
		return search(grid, view, rule, Pace.WALK, AStarPathFinder.VANILLA_STEP_HEIGHT, sx, sy, sz, gx, gy, gz, budget);
	}

	/** With drops of up to {@link #MAX_DROP}. */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double sx,
			double sy, double sz, double gx, double gy, double gz, int budget) {
		return search(grid, view, rule, pace, stepHeight, MAX_DROP, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * The same from and to exact positions. One with no floor under its feet block
	 * counts from the floor its box stands on beside it (see {@link #besideOn}): a
	 * body leaning in the gap beside a post starts and ends on the ledge it leans
	 * back to, not over the void.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, int maxDrop,
			double sx, double sy, double sz, double gx, double gy, double gz, int budget) {
		check(budget, pace, stepHeight);
		var search = new AStarSearch(new PassageGrid(grid, view, rule), view, rule, pace, stepHeight, WEIGHT, maxDrop);
		int[] start = search.stoodOn(sx, sy, sz);
		int[] goal = search.stoodOn(gx, gy, gz);
		var result = search.answer(pace, start[0], start[1], start[2], goal[0], goal[1], goal[2], budget);
		// Deeper drops are searched twice when the goal is not reached (see answer)
		int searches = maxDrop == MAX_DROP ? 1 : 2;
		if (result.reached() || result.expanded() > searches) {
			return result;
		}
		// No move leaves the start: a body whose centre came to rest in the cell of
		// a pane stands on the floor beside it
		int[] beside = search.besideOn(sx, sy, sz);
		if (Arrays.equals(beside, start)) {
			return result;
		}
		return new AStarSearch(new PassageGrid(grid, view, rule), view, rule, pace, stepHeight, WEIGHT, maxDrop)
				.answer(pace, beside[0], beside[1], beside[2], goal[0], goal[1], goal[2], budget);
	}

	private static void check(int budget, Pace pace, double stepHeight) {
		if (budget < 1) {
			throw new IllegalArgumentException("node budget must be at least 1, got " + budget);
		}
		if (pace == null) {
			throw new IllegalArgumentException("pace is null");
		}
		if (!(stepHeight >= 0) || Double.isInfinite(stepHeight)) {
			throw new IllegalArgumentException("step height must be finite and >= 0, got " + stepHeight);
		}
	}

	/**
	 * Settles both ends and runs the search. A goal keeps {@link #MAX_DROP}: a
	 * player jumping over a shaft is not at its bottom. A search with deeper drops
	 * that does not reach the goal is run again at {@link #MAX_DROP}, with a budget
	 * of its own, and that answer is given: the position nearest an unreachable
	 * goal may be the bottom of a pit with no way out.
	 */
	private Result answer(Pace pace, int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		int startY = settle(maxDrop, sx, sy, sz);
		int goalY = settle(MAX_DROP, gx, gy, gz);
		var result = run(sx, startY, sz, gx, goalY, gz, budget, 0);
		return result.reached() || maxDrop == MAX_DROP
				? result
				: new AStarSearch(grid, view, rule, pace, step, weight, MAX_DROP).run(sx, startY, sz, gx, goalY, gz,
						budget, result.expanded());
	}

	/**
	 * @return the feet block of a body at that exact position: the block holding
	 *         it, or, when no floor is under that one, {@link #besideOn}
	 */
	private int[] stoodOn(double x, double y, double z) {
		int fx = (int) Math.floor(x);
		int fy = (int) Math.floor(y);
		int fz = (int) Math.floor(z);
		return holds(fx, fy - 1, fz) ? new int[]{fx, fy, fz} : besideOn(x, y, z);
	}

	/**
	 * @return the neighbouring column on its feet level whose floor a body at that
	 *         exact position stands on, the one its box overlaps the most, x before
	 *         z on a tie; or its own feet block when it stands on none
	 */
	private int[] besideOn(double x, double y, double z) {
		int fx = (int) Math.floor(x);
		int fy = (int) Math.floor(y);
		int fz = (int) Math.floor(z);
		double half = BlockModel.BODY_HALF_WIDTH;
		double west = half - (x - fx);
		double east = (x - fx) - (1 - half);
		double north = half - (z - fz);
		double south = (z - fz) - (1 - half);
		int bx = fx;
		int bz = fz;
		double best = 0;
		for (int s = 0; s < 4; s++) {
			double overlap = s == 0 ? west : s == 1 ? east : s == 2 ? north : south;
			int nx = s == 0 ? fx - 1 : s == 1 ? fx + 1 : fx;
			int nz = s < 2 ? fz : s == 2 ? fz - 1 : fz + 1;
			if (overlap > best && (standable(nx, fy, nz) || postCell(nx, fy, nz))
					&& Math.abs(y - (fy - 1 + grid.high(nx, fy - 1, nz))) <= FLOOR_TOP_TOLERANCE) {
				best = overlap;
				bx = nx;
				bz = nz;
			}
		}
		return new int[]{bx, fy, bz};
	}

	/**
	 * @param deepest
	 *            how far a body in the air may fall to a floor, in blocks
	 * @return the feet y a start or a goal in that block counts from; the rise or
	 *         the fall to it is no move of the path
	 */
	private int settle(int deepest, int x, int y, int z) {
		// PASSING A POST
		if (grid.cell(x, y, z) == Cell.POST && holds(x, y - 1, z)) {
			return y;
		}

		// ON A LADDER OR A VINE: down to the foot of the column, then on as below
		while (grid.climbable(x, y, z) && grid.cell(x, y, z).passable() && !holds(x, y - 1, z)) {
			y--;
		}

		// IN WATER: up to the surface, which the walker reaches by holding jump
		for (int rise = 0; rise <= MAX_RISE && grid.cell(x, y + rise, z) == Cell.LIQUID; rise++) {
			if (swimCell(x, y + rise, z)) {
				return y + rise;
			}
		}

		// IN A BLOCK: a body on a slab or a dirt path has its feet in that block
		if (!grid.cell(x, y, z).passable()) {
			return grid.cell(x, y + 1, z).passable() && grid.cell(x, y + 2, z).passable() ? y + 1 : y;
		}

		// IN THE AIR
		if (holds(x, y - 1, z)) {
			return y;
		}
		for (int drop = 1; drop <= deepest; drop++) {
			if (deepest > MAX_DROP && swimCell(x, y - drop, z)) {
				return y - drop;
			}
			if (!grid.cell(x, y - drop, z).passable()) {
				return y;
			}
			if (holds(x, y - drop - 1, z)) {
				return y - drop;
			}
		}
		return y;
	}

	/**
	 * @param before
	 *            how many nodes an earlier search for the same goal expanded: added
	 *            to the result's count, not taken from the budget
	 */
	private Result run(int sx, int sy, int sz, int gx, int gy, int gz, int budget, int before) {
		this.gx = gx;
		this.gy = gy;
		this.gz = gz;
		int start = idOf(sx, sy, sz);
		g[start] = 0;
		f[start] = weight * h[start];
		move[start] = (byte) PathMove.START.ordinal();
		// The body is already there: the rule never removes the start.
		flags[start] |= RULE_KNOWN | RULE_ALLOWED;
		push(start);
		int best = start;
		double bestDistance = Double.POSITIVE_INFINITY;
		int expanded = 0;
		boolean reached = false;
		while (heapSize > 0 && expanded < budget) {
			int current = pop();
			expanded++;
			double dx = xs[current] - gx;
			double dy = ys[current] - gy;
			double dz = zs[current] - gz;
			double distance = dx * dx + dy * dy + dz * dz;
			if (distance < bestDistance || (distance == bestDistance && g[current] < g[best])) {
				best = current;
				bestDistance = distance;
			}
			if (distance == 0) {
				reached = true;
				break;
			}
			expand(current);
		}

		// THE PATH, from its end back
		int length = 0;
		for (int id = best; id >= 0; id = parent[id]) {
			length++;
		}
		var px = new int[length];
		var py = new int[length];
		var pz = new int[length];
		var moves = new PathMove[length];
		var hops = new Hop[length];
		int i = length;
		for (int id = best; id >= 0; id = parent[id]) {
			i--;
			px[i] = xs[id];
			py[i] = ys[id];
			pz[i] = zs[id];
			moves[i] = MOVES[move[id]];
			if (moves[i] == PathMove.PARKOUR) {
				int from = parent[id];
				int dx = Integer.signum(xs[id] - xs[from]);
				int dz = Integer.signum(zs[id] - zs[from]);
				Hop.Band band = null;
				if (hopBesidePost[id]) {
					// Across the longer axis of the hop, x on a tie, as it was judged
					int apartX = Math.abs(xs[id] - xs[from]);
					int apartZ = Math.abs(zs[id] - zs[from]);
					var room = postBand(xs[id], ys[id], zs[id], apartX >= apartZ ? dx : 0, apartZ >= apartX ? dz : 0);
					int corner = apartX >= apartZ ? xs[id] : zs[id];
					band = new Hop.Band(apartX >= apartZ, corner + room[0], corner + room[1]);
				}
				int pillarX = xs[from] + hopPillar[id] * dx;
				var pillar = hopPillar[id] == 0 ? null : new Hop.Pillar(pillarX, zs[from], pillarX, zs[from] + dz);
				hops[i] = new Hop(hopCharged[id], hopApex[id], hopPlate[id], band, pillar);
			}
		}
		return new Result(px, py, pz, moves, hops, reached, before + expanded, g[best]);
	}

	/**
	 * Offers every move out of a node, in a fixed order (see the class Javadoc).
	 */
	private void expand(int current) {
		int x = xs[current];
		int y = ys[current];
		int z = zs[current];
		double top = grid.high(x, y - 1, z);

		// CELLS WITH MOVES OF THEIR OWN
		if (sneakable(x, y, z)) {
			for (int i = 0; i < 4; i++) {
				sneak(current, x, y, z, i, top);
			}
			return;
		}
		if (postCell(x, y, z)) {
			for (int i = 0; i < 4; i++) {
				passPost(current, x, y, z, i, top);
			}
			return;
		}
		if (swimCell(x, y, z)) {
			for (int i = 0; i < 4; i++) {
				swim(current, x, y, z, i);
				climbBank(current, x, y, z, i);
			}
			for (int i = 4; i < 8; i++) {
				swimDiagonally(current, x, y, z, i);
			}
			return;
		}

		// UP AND DOWN
		boolean climbing = climbCell(x, y, z);
		climbInPlace(current, x, y, z, climbing);

		// STRAIGHT
		for (int i = 0; i < 4; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			if (standable(nx, y, nz) && !(climbing && grid.low(nx, y - 1, nz) - top > EPSILON)) {
				walk(current, x, y, z, i, top);
				if (!climbing && grid.cell(nx, y, nz) == Cell.EDGE && standable(nx, y + 1, nz)) {
					// The body can walk at the panel's foot, and go up on the panel too
					stepUp(current, x, y, z, i, top);
				}
			} else if (sneakable(nx, y, nz)) {
				sneak(current, x, y, z, i, top);
			} else if (postCell(nx, y, nz)) {
				passPost(current, x, y, z, i, top);
			} else if (standable(x, y, z) && swimCell(nx, y, nz)
					&& crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
				swim(current, x, y, z, i);
			} else if (!climbOntoRungs(current, x, y, z, i) && !(climbing && climbOffRungs(current, x, y, z, i))) {
				if (standable(nx, y + 1, nz)) {
					stepUp(current, x, y, z, i, top);
				} else {
					drop(current, x, y, z, i);
				}
			}
			climbDownAside(current, x, y, z, i);
			if (!climbing) {
				// Rungs clamp a body's speed: off them it takes the measured leaps alone
				gapJumps(current, x, y, z, i, top);
			}
			// After the gap jumps: a plain gap is offered by both at the same cost, and
			// the first keeps it
			parkourJumps(current, x, y, z, i, top, climbing);
		}

		// DIAGONAL
		if (grid.cell(x, y, z) == Cell.SCAFFOLD || grid.cell(x, y + 1, z).faced()) {
			// A block one wide holds the body
			return;
		}
		// Squeezed against a door, a panel or a ladder the body has no room to
		// turn, but it may still fall off
		boolean dropsOnly = climbing || grid.cell(x, y, z) != Cell.OPEN;
		for (int i = 4; i < 8; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			if (dropsOnly) {
				dropDiagonally(current, x, y, z, i);
			} else if (climbCell(nx, y, nz)) {
				jumpIntoRungs(current, x, y, z, i);
			} else if (climbCell(nx, y + 1, nz)) {
				// No diagonal goes under rungs that hang at the head's height
				continue;
			} else if (standable(nx, y, nz)) {
				walkDiagonally(current, x, y, z, i, top);
			} else if (standable(nx, y + 1, nz)) {
				stepUpDiagonally(current, x, y, z, i, top);
			} else {
				dropDiagonally(current, x, y, z, i);
			}
		}
		if (!dropsOnly) {
			diagonalHops(current, x, y, z, top);
		}
	}

	// Moves

	/** A straight walk on the same level, or a hop onto a floor a little higher. */
	private void walk(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		int how = howToRise(grid.low(nx, y - 1, nz) - top, nx, y - 1, nz);
		if (how == NO_MOVE
				|| how == JUMPED && !(grid.cell(x, y + 2, z).passable() && grid.cell(nx, y + 2, nz).passable())
				|| !crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, how == JUMPED ? y + 2 : y + 1)) {
			return;
		}
		if (grid.cell(nx, y, nz) == Cell.DOOR) {
			relax(current, nx, y, nz, PathMove.DOOR, DOOR_COST * scale);
		} else {
			relax(current, nx, y, nz, PathMove.WALK,
					how == JUMPED ? STEP_UP_COST : chained(x, y, z, DX[i], DZ[i]) ? chainScale : scale);
		}
	}

	/** A diagonal walk on the same level, both sides open: it cuts no corner. */
	private void walkDiagonally(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (leavesOrMeetsAFarPanel(x, y, z, nx, y, nz, i) || !clear(nx, y, nz) || !sidesOpen(x, z, nx, nz, y, y + 1)
				|| !sidesAllowed(x, z, nx, nz, y, y)) {
			return;
		}
		int how = howToRise(grid.low(nx, y - 1, nz) - top, nx, y - 1, nz);
		if (how == WALKED) {
			relax(current, nx, y, nz, PathMove.WALK,
					DIAGONAL_COST * (chained(x, y, z, DX[i], DZ[i]) ? chainScale : scale));
		} else if (how == JUMPED && grid.cell(x, y + 2, z) == Cell.OPEN && grid.cell(nx, y + 2, nz) == Cell.OPEN
				&& sidesOpen(x, z, nx, nz, y + 2, y + 2)) {
			relax(current, nx, y, nz, PathMove.WALK, STEP_UP_COST);
		}
	}

	/** A straight step one level up, onto a floor or a panel's top. */
	private void stepUp(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		int how = howToRise(1 + grid.low(nx, y, nz) - top, nx, y, nz);
		// Off a panel behind it the body falls before it meets the step, and only a
		// body on the ground is lifted by its step height
		if (how == NO_MOVE || how == WALKED && takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_NEAR_PLATE
				|| !grid.cell(x, y + 2, z).passable()) {
			return;
		}
		// A body that can walk at a panel's foot goes up it on whichever face it
		// stands
		int from = standable(nx, y, nz) ? y + 1 : y;
		if ((grid.faces(x, y, z) & FACES[i]) != 0 || !crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], from, y + 2)) {
			return;
		}
		relax(current, nx, y + 1, nz, PathMove.STEP_UP, how == WALKED ? scale : STEP_UP_COST);
	}

	/** A diagonal step one level up, both sides open up to the raised head. */
	private void stepUpDiagonally(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		int how = howToRise(1 + grid.low(nx, y, nz) - top, nx, y, nz);
		if (how == NO_MOVE || leavesOrMeetsAFarPanel(x, y, z, nx, y + 1, nz, i) || grid.cell(x, y + 2, z) != Cell.OPEN
				|| !clear(nx, y + 1, nz) || !sidesOpen(x, z, nx, nz, y, y + 2)
				|| !sidesAllowed(x, z, nx, nz, y, y + 1)) {
			return;
		}
		relax(current, nx, y + 1, nz, PathMove.STEP_UP, how == WALKED ? DIAGONAL_COST * scale : STEP_UP_COST);
	}

	/** A straight walk off an edge, down onto a floor or into water. */
	private void drop(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (holds(nx, y - 1, nz) || !grid.cell(nx, y, nz).passable() || !grid.cell(nx, y + 1, nz).passable()
				|| !crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
			return;
		}
		for (int drop = 1; drop <= maxDrop; drop++) {
			boolean water = swimCell(nx, y - drop, nz);
			if (!water && (!grid.cell(nx, y - drop, nz).passable() || climbCell(nx, y - drop, nz))) {
				return;
			}
			if (water || holds(nx, y - drop - 1, nz)) {
				if ((water || standable(nx, y - drop, nz)) && fallAllowed(nx, y, nz, drop)) {
					relax(current, nx, y - drop, nz, PathMove.DROP, DROP_TICKS[drop - 1] * TICK);
				}
				return;
			}
		}
	}

	/** A diagonal walk off an edge, down onto a floor, both sides open. */
	private void dropDiagonally(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (grid.cell(x, y, z).faced() && leavesThroughABlockedFace(x, y, z, DX[i], DZ[i]) || !clear(nx, y, nz)) {
			return;
		}
		for (int drop = 1; drop <= maxDrop; drop++) {
			// A vine leaves its cell open and still holds a body
			if (grid.cell(nx, y - drop, nz) != Cell.OPEN || climbCell(nx, y - drop, nz)) {
				return;
			}
			if (holds(nx, y - drop - 1, nz)) {
				if (sidesOpen(x, z, nx, nz, y - drop, y + 1) && sidesAllowed(x, z, nx, nz, y - drop, y)
						&& fallAllowed(nx, y, nz, drop)) {
					relax(current, nx, y - drop, nz, PathMove.DROP,
							DROP_TICKS[drop - 1] * TICK + (DIAGONAL_COST - 1) * scale);
				}
				return;
			}
		}
	}

	/** Up and down the ladder, vine or scaffolding the body is in, on or under. */
	private void climbInPlace(int current, int x, int y, int z, boolean climbing) {
		if (climbing) {
			if (climbCell(x, y + 1, z)) {
				relax(current, x, y + 1, z, PathMove.CLIMB, CLIMB_UP_COST);
			}
			if (climbCell(x, y - 1, z) || standable(x, y - 1, z)) {
				relax(current, x, y - 1, z, PathMove.CLIMB, CLIMB_DOWN_COST);
			}
		} else if (climbCell(x, y + 1, z) && standable(x, y, z)) {
			// The lowest rung is at the body's head: it jumps, and the rungs take it
			relax(current, x, y + 1, z, PathMove.CLIMB, STEP_UP_COST);
		}
		if (grid.cell(x, y, z) == Cell.SCAFFOLD && standable(x, y + 1, z)) {
			relax(current, x, y + 1, z, PathMove.CLIMB, CLIMB_UP_COST);
		}
		if (grid.cell(x, y - 1, z) == Cell.SCAFFOLD && standable(x, y - 1, z)) {
			relax(current, x, y - 1, z, PathMove.CLIMB, CLIMB_DOWN_COST);
		}
	}

	/**
	 * Straight onto the rungs beside the body.
	 *
	 * @return whether the move was offered: if not, another may go to that side
	 */
	private boolean climbOntoRungs(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (standable(nx, y, nz) || !climbCell(nx, y, nz)
				|| !crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
			return false;
		}
		// Off a panel on the ladder's own face, the ladder pushes the body off its
		// top
		if (takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_SIDE_PLATE
				&& grid.faces(x, y - 1, z) == grid.faces(nx, y, nz)) {
			return false;
		}
		relax(current, nx, y, nz, PathMove.CLIMB, WALK_COST);
		return true;
	}

	/**
	 * Off the body's rungs onto a floor beside it that is higher than its feet.
	 *
	 * @return whether there is such a floor, reached or not: if so, no step up and
	 *         no drop goes to that side
	 */
	private boolean climbOffRungs(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		int exit = FACES[i];
		int entry = FACES[i + 2 & 3];
		boolean headroom = grid.cell(x, y + 2, z).passable();

		// ONTO A FLOOR AT THE BODY'S LEVEL (expand walks onto one no higher than
		// its feet)
		if (standable(nx, y, nz)) {
			if (headroom && crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
				relax(current, nx, y, nz, PathMove.CLIMB, CLIMB_UP_COST);
			}
			return true;
		}

		// ONTO A FLOOR ONE LEVEL UP: the body is past its own rung by then. Never
		// onto a panel's top: the climb ends in the cell's centre, over the void
		// beside it
		if (standable(nx, y + 1, nz)) {
			if (grid.cell(nx, y, nz).floor() && headroom && crosses(x, z, nx, nz, exit, entry, y + 1, y + 2)) {
				relax(current, nx, y + 1, nz, PathMove.CLIMB, CLIMB_UP_COST);
			}
			return true;
		}

		// ONTO A LOW FLOOR OVER A WALL'S TOP, no higher than the body's step:
		// nothing to stand in at its own level
		if (standable(nx, y + 2, nz) && grid.high(nx, y + 1, nz) <= step + EPSILON && headroom
				&& grid.cell(x, y + 3, z).passable() && crosses(x, z, nx, nz, exit, entry, y + 1, y + 3)) {
			relax(current, nx, y + 2, nz, PathMove.CLIMB, CLIMB_UP_COST + WALK_COST);
			return true;
		}
		return false;
	}

	/** Off a floor onto the top rung of a ladder or a vine that hangs beside it. */
	private void climbDownAside(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (standable(x, y, z) && climbCell(nx, y - 1, nz) && grid.cell(nx, y + 1, nz).passable()
				&& crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
			relax(current, nx, y - 1, nz, PathMove.CLIMB, WALK_COST + CLIMB_DOWN_COST);
		}
	}

	/**
	 * A jump across a corner onto the lowest rung of a ladder or a vine over a
	 * shaft, the one diagonal that enters rungs: elsewhere the body walks under
	 * them and climbs.
	 */
	private void jumpIntoRungs(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (climbCell(nx, y - 1, nz) || grid.cell(nx, y - 1, nz).floor() || standable(nx, y - 1, nz)
				|| !standable(x, y, z) || !grid.cell(x, y + 2, z).passable() || !sidesOpen(x, z, nx, nz, y, y + 2)
				|| !sidesAllowed(x, z, nx, nz, y, y + 1)) {
			return;
		}
		int entry = BlockModel.face(-DX[i], 0) | BlockModel.face(0, -DZ[i]);
		if (((grid.faces(nx, y, nz) | grid.faces(nx, y + 1, nz)) & entry) == 0) {
			relax(current, nx, y, nz, PathMove.CLIMB, STEP_UP_COST);
		}
	}

	/** A straight walk on the same level, one end at least under a low ceiling. */
	private void sneak(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		boolean into = sneakable(nx, y, nz);
		if (!into && !standable(nx, y, nz) || grid.cell(nx, y, nz) == Cell.DOOR || grid.cell(x, y, z) == Cell.DOOR) {
			return;
		}
		double rise = grid.low(nx, y - 1, nz) - top;
		if (rise < -step - EPSILON || howToRise(rise, nx, y - 1, nz) != WALKED
				|| !crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
			return;
		}
		// The body straddles both cells: on the higher floor, under the lower
		// ceiling, both in blocks above the bottom of the floor blocks
		double ceiling = Double.POSITIVE_INFINITY;
		if (sneakable(x, y, z)) {
			ceiling = 2 + grid.bottom(x, y + 1, z);
		}
		if (into) {
			ceiling = Math.min(ceiling, 2 + grid.bottom(nx, y + 1, nz));
		}
		if (Math.max(top, grid.high(nx, y - 1, nz)) + BlockModel.SNEAK_ROOM > ceiling + EPSILON) {
			return;
		}
		relax(current, nx, y, nz, into ? PathMove.SNEAK : PathMove.WALK, WALK_COST / SNEAK_SPEED);
	}

	/**
	 * A straight walk on the same level past the posts of one end or both. The gaps
	 * beside them must line up on one side of the line, the one before a post cell
	 * the body leaves included: {@link PathWalker} aims all three at once, so a
	 * path never turns nor switches sides inside a post cell.
	 */
	private void passPost(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (!openOrPost(x, y, z) || !openOrPost(nx, y, nz) || !standable(nx, y, nz) && !postCell(nx, y, nz)) {
			return;
		}
		double rise = grid.low(nx, y - 1, nz) - top;
		if (rise < -step - EPSILON || howToRise(rise, nx, y - 1, nz) != WALKED) {
			return;
		}
		boolean alongX = DX[i] != 0;
		boolean leaving = postCell(x, y, z);
		int from = parent[current];
		if (leaving && from >= 0 && ys[from] == y && Math.abs(xs[from] - x) + Math.abs(zs[from] - z) == 1
				&& alongX != (xs[from] != x)) {
			return;
		}
		int previous = leaving ? parentStraightBehind(current, i) : -1;

		// THE SIDE A HOP INTO THESE POST CELLS LANDED ON: its take-off's (see
		// postBand), and the body cannot cross the strip they make
		int landing = current;
		for (int p = previous; p >= 0 && postCell(xs[p], y, zs[p]); p = parentStraightBehind(p, i)) {
			landing = p;
		}
		int landedSide = 0;
		int takeOff = parent[landing];
		if (leaving && takeOff >= 0 && parentStraightBehind(landing, i) < 0) {
			int hopX = xs[landing] - xs[takeOff];
			int hopZ = zs[landing] - zs[takeOff];
			if (Math.abs(hopX) >= Math.abs(hopZ) != alongX) {
				landedSide = -Integer.signum(alongX ? hopZ : hopX);
			}
		}

		// ONE GAP PAST ALL THE ENDS
		int ends = previous >= 0 ? 3 : 2;
		for (int side = 1; side >= -1; side -= 2) {
			if (landedSide != 0 && side != landedSide) {
				continue;
			}
			int ox = alongX ? 0 : side;
			int oz = alongX ? side : 0;
			double lo = Double.NEGATIVE_INFINITY;
			double hi = Double.POSITIVE_INFINITY;
			for (int e = 0; e < ends; e++) {
				int ex = e == 0 ? x : e == 1 ? nx : xs[previous];
				int ez = e == 0 ? z : e == 1 ? nz : zs[previous];
				// A fence one level lower pokes half a block up beside the feet
				var gap = clear(ex + ox, y, ez + oz) && grid.cell(ex + ox, y - 1, ez + oz) != Cell.POST
						&& allowed(ex + ox, y, ez + oz) ? postGap(ex, y, ez, alongX, side) : null;
				if (gap == null) {
					hi = Double.NEGATIVE_INFINITY;
					break;
				}
				lo = Math.max(lo, gap[0]);
				hi = Math.min(hi, gap[1]);
			}
			if (hi - lo >= BlockModel.POST_SLACK) {
				relax(current, nx, y, nz, PathMove.WALK, scale);
				return;
			}
		}
	}

	/** Straight into, over or out of the water, on its surface's level. */
	private void swim(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (!crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, y + 1)) {
			return;
		}
		if (swimCell(nx, y, nz)) {
			double here = swimCell(x, y, z) ? waterCost(x, y, z) : 0;
			relax(current, nx, y, nz, PathMove.SWIM, Math.max(here, waterCost(nx, y, nz)));
		} else if (standable(nx, y, nz)) {
			relax(current, nx, y, nz, PathMove.WALK, waterCost(x, y, z));
		}
	}

	/** Across a corner of the surface, its two sides water or air. */
	private void swimDiagonally(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		int outX = BlockModel.face(DX[i], 0);
		int inX = BlockModel.face(-DX[i], 0);
		int outZ = BlockModel.face(0, DZ[i]);
		int inZ = BlockModel.face(0, -DZ[i]);
		if (!swimCell(nx, y, nz) || (grid.faces(x, y + 1, z) & (outX | outZ)) != 0
				|| (grid.faces(nx, y + 1, nz) & (inX | inZ)) != 0 || !swimsPast(nx, y, z, inX | outZ)
				|| !swimsPast(x, y, nz, outX | inZ)) {
			return;
		}
		relax(current, nx, y, nz, PathMove.SWIM, DIAGONAL_COST * Math.max(waterCost(x, y, z), waterCost(nx, y, nz)));
	}

	/**
	 * Out of the water onto a bank one or two levels up. The walker sinks, then
	 * holds forward, jump and sprint into the bank until the server's wall kick
	 * lifts it: {@code SwimReachIT} stood on floors up to
	 * {@link SwimReach#BANK_RISE_MAX} above the bottom of the top water block, at
	 * both paces, and never on 2.0. {@link PathWalker} does so for a solid floor
	 * alone, not for scaffolding or a panel's top.
	 */
	private void climbBank(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		for (int ny = y + 1; ny <= y + 2; ny++) {
			if (!grid.cell(x, ny, z).passable()) {
				return;
			}
			double rise = ny - 1 + grid.high(nx, ny - 1, nz) - y;
			if (rise > EPSILON && rise <= SwimReach.BANK_RISE_MAX + EPSILON && grid.cell(nx, ny - 1, nz) == Cell.SOLID
					&& standable(nx, ny, nz) && grid.cell(x, ny + 1, z).passable()
					&& crosses(x, z, nx, nz, FACES[i], FACES[i + 2 & 3], y, ny + 1)) {
				relax(current, nx, ny, nz, PathMove.STEP_UP, SwimReach.EXIT_STAND_TICKS * TICK);
			}
		}
	}

	/**
	 * The jumps over 1 to {@link #maxGap} columns of air, from air to air, onto the
	 * same level, one up or up to {@link #MAX_DROP} lower.
	 */
	private void gapJumps(int current, int x, int y, int z, int i, double top) {
		int dx = DX[i];
		int dz = DZ[i];
		if (!columnOpen(x, z, y, y + 2)) {
			return;
		}
		double floor = y - 1 + top;
		for (int n = 1; n <= maxGap; n++) {
			if (!columnOpen(x + n * dx, z + n * dz, y - 1, y + 2)) {
				return;
			}
			int lx = x + (n + 1) * dx;
			int lz = z + (n + 1) * dz;
			int ly = landing(lx, y, lz);
			if (ly == NO_LANDING || ly > y && n > MAX_GAP_UP || !columnOpen(lx, lz, ly, Math.max(y, ly) + 2)
					|| !leafLanding(dx, dz, lx, ly, lz) || meetsBesideAPanel(x, y, z, dx, dz, n, y, y + 2)
					|| meetsBesideAPanel(lx, ly, lz, -dx, -dz, n, Math.min(y, ly), y + 2)) {
				continue;
			}
			if (ly >= y && grid.low(lx, ly - 1, lz) > top + EPSILON
					|| ly > y && !ParkourReach.lands(ParkourReach.APEX, ly - 1 + grid.high(lx, ly - 1, lz), floor)
					|| ly < y && !gapLeadsDown(x, y, z, dx, dz, n, ly, false)) {
				continue;
			}
			double added = farLand(dx, dz, y, lx, ly, lz, false)
					+ ParkourReach.takeOffBack(takeOffPlate(x, y, z, dx, dz));
			if (added > 0 && !hopReaches(lx, ly, lz, floor, ParkourReach.APEX, n + 1 + added, false)) {
				continue;
			}
			if (gapAllowed(x, z, dx, dz, n, Math.min(y, ly), y + 1) && fallAllowed(lx, y, lz, y - ly)) {
				relax(current, lx, ly, lz, PathMove.GAP_JUMP, hopCost(ly - y, ParkourReach.APEX));
			}
		}
	}

	/**
	 * The straight jumps {@link #gapJumps} does not describe: off a ladder or a
	 * vine, over water, under a ceiling, or onto a cell with a panel or a post in
	 * it. Plain gaps pass here too.
	 */
	private void parkourJumps(int current, int x, int y, int z, int i, double top, boolean climbing) {
		int dx = DX[i];
		int dz = DZ[i];
		int exit = FACES[i];
		int entry = FACES[i + 2 & 3];
		double floor = y - 1 + top;
		double rise = takeOffRise(x, y, z, floor);
		if (rise <= 0) {
			return;
		}
		int plate = takeOffPlate(x, y, z, dx, dz);
		for (int n = 1; n <= MAX_PARKOUR_GAP; n++) {
			// OVER THE GAP
			int gapX = x + n * dx;
			int gapZ = z + n * dz;
			if (!entersFree(gapX - dx, gapZ - dz, gapX, gapZ, exit, entry, y, y + 2) || !fliesOver(gapX, y, gapZ)) {
				return;
			}
			rise = Math.min(rise, ceilingRise(gapX, y, gapZ, floor));
			if (rise <= 0) {
				return;
			}

			// WHAT HOLDS THE BODY AT THE END. Off a rung there is no floor to spring
			// from: the leap goes level or lower
			int lx = gapX + dx;
			int lz = gapZ + dz;
			int ly = landing(lx, y, lz);
			if (ly == NO_LANDING || ly > y && (n > MAX_GAP_UP || climbing) || !leafLanding(dx, dz, lx, ly, lz)) {
				continue;
			}
			double added = farLand(dx, dz, y, lx, ly, lz, climbing);
			boolean besidePost = !hopStand(lx, ly, lz);
			if (besidePost) {
				var band = postBand(lx, ly, lz, dx, dz);
				if (band == null) {
					continue;
				}
				added = ParkourReach.bandOffset(band, dx != 0 ? dx : dz);
			}

			// THE WAY DOWN: until its feet reach a lower landing, the head is at the
			// take-off's height
			if (ly < y && (!gapLeadsDown(x, y, z, dx, dz, n, ly, true) || !columnOpen(lx, lz, ly + 2, y + 1))
					|| !entersFree(gapX, gapZ, lx, lz, exit, entry, Math.min(y, ly), Math.max(y, ly) + 1)) {
				continue;
			}

			// THE ARC, under the ceilings of the landing's column too
			double ceiling = ceilingRise(lx, ly, lz, floor);
			if (ly < y) {
				ceiling = Math.min(ceiling, ceilingRise(lx, y, lz, floor));
			}
			double apex = Math.min(rise, ceiling);
			double raised = ly - 1 + grid.high(lx, ly - 1, lz) - floor;
			if (!ParkourReach.comesDownUnder(rise, ceiling, raised) || apex <= 0) {
				continue;
			}
			// A slab at the landing's head level leaves the jump 0.70 to rise, too little
			// for three blocks out and up. Measured, from 1/16 to 1/4 up: no start landed
			// where the walker brakes in the air, since no floor, wall or post behind the
			// landing catches the body, nor any at 1/4. Where one does, 22 of 27 straight
			// starts landed up to 3/16
			if (n == 2 && raised > EPSILON && rise <= 0.7 + EPSILON) {
				boolean caught = false;
				for (int level = ly - 2; level <= ly + 1; level++) {
					var behind = grid.cell(lx + dx, level, lz + dz);
					caught |= behind == Cell.SOLID || behind == Cell.SCAFFOLD || behind == Cell.POST;
				}
				if (!caught || raised > 3 / 16.0 + EPSILON) {
					continue;
				}
			}
			int highest = rise < ParkourReach.APEX - EPSILON ? y + 1 : y + 2;
			if (meetsBesideAPanel(x, y, z, dx, dz, n, y, highest)
					|| meetsBesideAPanel(lx, ly, lz, -dx, -dz, n, Math.min(y, ly), highest)) {
				continue;
			}

			// ITS REACH
			double travel = n + 1 + added + ParkourReach.takeOffBack(plate);
			double charged = ParkourReach.charged(travel, false);
			if (climbing) {
				double lip = ly - 1 + grid.low(lx, ly - 1, lz);
				if (!ParkourReach.lands(apex, lip, floor)) {
					continue;
				}
				double carry = ParkourReach.climbExitCarry(climbExitReach, apex, floor - lip);
				if (charged > carry + EPSILON) {
					continue;
				}
				// PathWalker knows nothing of the rung: the same share of a plain jump's
				// reach
				charged = charged * ParkourReach.carry(parkourReach, apex, 0) / carry;
			} else if (!hopReaches(lx, ly, lz, floor, apex, travel, false)) {
				continue;
			}

			if (allowed(lx, ly, lz) && gapAllowed(x, z, dx, dz, n, Math.min(y, ly), y + 1)
					&& fallAllowed(lx, y, lz, y - ly)) {
				relax(current, lx, ly, lz, PathMove.PARKOUR,
						hopCost(ly - y, apex) + (climbing ? CLIMB_RUN_UP_TICKS * TICK : 0));
				recordHop(current, lx, ly, lz, charged, apex, plate, 0, besidePost);
			}
		}
	}

	/** Every {@link #diagonalHop} out of a cell. */
	private void diagonalHops(int current, int x, int y, int z, double top) {
		double floor = y - 1 + top;
		double rise = takeOffRise(x, y, z, floor);
		if (rise <= 0) {
			return;
		}
		for (int i = 4; i < 8; i++) {
			if (leavesThroughABlockedFace(x, y, z, DX[i], DZ[i])) {
				continue;
			}
			voidColumns = -1;
			int plate = takeOffPlate(x, y, z, DX[i], DZ[i]);
			for (int a = 1; a <= 3; a++) {
				for (int b = 1; b <= 3; b++) {
					if (a <= 2 || b <= 2) {
						diagonalHop(current, x, y, z, DX[i], DZ[i], a, b, floor, rise, plate);
					}
				}
			}
		}
	}

	/**
	 * A jump off both axes onto the same level, {@code a} cells along x and
	 * {@code b} along z, over the columns of the rectangle between its ends: one at
	 * least a void, the others voids or level ground, and at most one the pillar of
	 * a neo, which the body swings past. The checks go from the cheapest to the
	 * dearest: most rectangles are open floor.
	 */
	private void diagonalHop(int current, int x, int y, int z, int dx, int dz, int a, int b, double floor,
			double takeOffRise, int plate) {
		double offset = Math.hypot(a, b) + ParkourReach.takeOffBack(plate);
		if (ParkourReach.charged(offset, false) > parkourReach) {
			return;
		}
		int lx = x + a * dx;
		int lz = z + b * dz;
		// The hop's dominant axis, both on an equal diagonal
		int hx = a >= b ? dx : 0;
		int hz = b >= a ? dz : 0;
		if (landing(lx, y, lz) != y || !leafLanding(hx, hz, lx, y, lz)) {
			return;
		}

		// IS THERE A GAP AT ALL
		if (voidColumns < 0) {
			voidColumns = 0;
			for (int bit = 0; bit < 16; bit++) {
				var under = grid.cell(x + (bit >> 2) * dx, y - 1, z + (bit & 3) * dz);
				if (under == Cell.OPEN || under == Cell.LIQUID) {
					voidColumns |= 1 << bit;
				}
			}
		}
		int between = 0;
		for (int column = 0; column <= a; column++) {
			between |= (1 << b + 1) - 1 << column * 4;
		}
		between &= ~(1 | 1 << a * 4 + b);
		if ((voidColumns & between) == 0) {
			return;
		}

		// WHAT HOLDS THE BODY AT THE END
		double far = farLand(hx, hz, y, lx, y, lz, false);
		double added = far;
		boolean besidePost = !hopStand(lx, y, lz);
		if (besidePost) {
			var band = postBand(lx, y, lz, hx, hz);
			if (band == null) {
				return;
			}
			added = ParkourReach.bandOffset(band, hx != 0 ? hx : hz);
		} else if (!clear(lx, y, lz)) {
			// Off both axes the body comes down through a panel in the landing's cell
			return;
		}
		if (!allowed(lx, y, lz)) {
			return;
		}

		// THE COLUMNS BETWEEN
		double rise = takeOffRise;
		int pillar = 0;
		boolean ground = false;
		int voids = 0;
		int flown = 0;
		for (int bits = between; bits != 0; bits &= bits - 1) {
			int bit = Integer.numberOfTrailingZeros(bits);
			int cx = x + (bit >> 2) * dx;
			int cz = z + (bit & 3) * dz;
			if (fliesOver(cx, y, cz)) {
				if (climbCell(cx, y, cz)) {
					return;
				}
				voids++;
			} else if (clear(cx, y, cz) && holds(cx, y - 1, cz) && y - 1 + grid.low(cx, y - 1, cz) <= floor + EPSILON) {
				ground = true;
			} else if (besidePost && (hx != 0 ? cx == lx : cz == lz) && postBand(cx, y, cz, hx, hz) != null) {
				// The strip of posts the body lands in: it flies along the gap it walks on
				ground = true;
			} else if (pillar == 0 && (bit & 3) == 0 && fullCube(cx, y, cz) && fullCube(cx, y + 1, cz)
					&& allowed(cx, y, cz)) {
				// On the take-off's row alone: ParkourReachIT's bodies jumped onto a pillar
				// in the file they ran down, and swung round none
				pillar = bit >> 2;
				continue;
			} else {
				return;
			}
			double column = ceilingRise(cx, y, cz, floor);
			if (column <= 0) {
				return;
			}
			rise = Math.min(rise, column);
			flown |= 1 << bit;
		}
		if (voids == 0) {
			// The body walks this diagonal, and the price of a jump may be lower
			return;
		}

		// THE REACH
		double apex = Math.min(rise, ceilingRise(lx, y, lz, floor));
		if (apex <= 0 || !hopReaches(lx, y, lz, floor, apex, offset + added, true)) {
			return;
		}
		// Past a pillar, or beside ground over a wide gap or onto a landing that
		// hangs over it, the box rubs on a face and the hop costs its whole offset:
		// only a sprinting body reaches that far. Such lines onto a far panel are
		// not measured; charging the way to it on top errs on refusing
		boolean rubs = pillar != 0 || ground
				&& (voids > 2 || airOrWater(lx + dx, lz, y - 1, y + 1) || airOrWater(lx, lz + dz, y - 1, y + 1));
		if (rubs && !ParkourReach.reaches(parkourReach, apex, 0, offset + far)) {
			return;
		}

		for (int bits = flown; bits != 0; bits &= bits - 1) {
			int bit = Integer.numberOfTrailingZeros(bits);
			int cx = x + (bit >> 2) * dx;
			int cz = z + (bit & 3) * dz;
			if (!allowed(cx, y, cz) || !allowed(cx, y + 1, cz)) {
				return;
			}
		}
		relax(current, lx, y, lz, PathMove.PARKOUR, hopCost(0, apex));
		recordHop(current, lx, y, lz, rubs ? offset + far : ParkourReach.charged(offset + added, false), apex, plate,
				pillar, besidePost);
	}

	// Where a body can be

	/**
	 * Whether a body stands there: its feet and head pass, and something
	 * {@link #holds} it. No other panel may stand on the panel that does, on the
	 * same face, where the body would be.
	 */
	private boolean standable(int x, int y, int z) {
		if (!holds(x, y - 1, z) || !grid.cell(x, y, z).passable() || !grid.cell(x, y + 1, z).passable()) {
			return false;
		}
		return grid.cell(x, y - 1, z).floor()
				|| (grid.faces(x, y - 1, z) & ~(grid.faces(x, y, z) | grid.faces(x, y + 1, z))) != 0;
	}

	/**
	 * Whether the block holds a body up: a floor, or a panel by its top edge. A
	 * ladder has the box of a panel, but a body hangs in it.
	 */
	private boolean holds(int x, int y, int z) {
		var cell = grid.cell(x, y, z);
		return cell.floor() || cell == Cell.EDGE && !grid.climbable(x, y, z);
	}

	/** Whether a sneaking body fits there. In scaffolding it would sink. */
	private boolean sneakable(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.SOLID && grid.cell(x, y, z) == Cell.OPEN
				&& grid.cell(x, y + 1, z) == Cell.SOLID
				&& 2 + grid.bottom(x, y + 1, z) - grid.high(x, y - 1, z) >= BlockModel.SNEAK_ROOM - EPSILON;
	}

	/**
	 * Whether a body there passes a post, over a solid floor: {@link PathWalker}
	 * threads a post over no other.
	 */
	private boolean postCell(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.SOLID && openOrPost(x, y, z)
				&& (grid.cell(x, y, z) == Cell.POST || grid.cell(x, y + 1, z) == Cell.POST);
	}

	private boolean openOrPost(int x, int y, int z) {
		var feet = grid.cell(x, y, z);
		var head = grid.cell(x, y + 1, z);
		return (feet == Cell.OPEN || feet == Cell.POST) && (head == Cell.OPEN || head == Cell.POST);
	}

	/** Whether a body floats or wades there, its head dry. */
	private boolean swimCell(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.LIQUID && dryHead(x, y + 1, z)
				&& (grid.cell(x, y - 1, z) == Cell.LIQUID || holds(x, y - 1, z));
	}

	/**
	 * Whether a floating body's head passes there, out of the water. Not a door:
	 * none stands over water in a real world.
	 */
	private boolean dryHead(int x, int y, int z) {
		var head = grid.cell(x, y, z);
		return head.passable() && head != Cell.DOOR;
	}

	/** Whether a body there climbs: a vine with no block behind it holds none. */
	private boolean climbCell(int x, int y, int z) {
		return grid.climbable(x, y, z) && grid.cell(x, y, z).passable() && grid.cell(x, y + 1, z).passable()
				&& grid.climbFaces(x, y, z) != 0;
	}

	// Floors

	/**
	 * How the body takes a rise onto the floor (x, y, z): {@link #WALKED} when the
	 * rise and the floor's own height difference are within its step height, else
	 * {@link #JUMPED} up to {@link BlockModel#JUMP_RISE}, else {@link #NO_MOVE}.
	 *
	 * @param rise
	 *            from the top of the floor the body stands on to the lowest top of
	 *            that floor, in blocks
	 */
	private int howToRise(double rise, int x, int y, int z) {
		if (rise <= step + EPSILON && grid.high(x, y, z) - grid.low(x, y, z) <= step + EPSILON) {
			return WALKED;
		}
		return rise <= BlockModel.JUMP_RISE + EPSILON ? JUMPED : NO_MOVE;
	}

	/**
	 * Which side of its cell the panel under a body moving along ({@code dx},
	 * {@code dz}) stands on, one of {@link ParkourReach}'s {@code TAKE_OFF_} codes:
	 * near is behind the body, far ahead of it.
	 */
	private int takeOffPlate(int x, int y, int z, int dx, int dz) {
		if (grid.cell(x, y - 1, z) != Cell.EDGE || grid.climbable(x, y - 1, z)) {
			return ParkourReach.TAKE_OFF_BLOCK;
		}
		int faces = grid.faces(x, y - 1, z);
		if ((faces & facesToward(-dx, -dz)) != 0) {
			return ParkourReach.TAKE_OFF_NEAR_PLATE;
		}
		return (faces & facesToward(dx, dz)) != 0 ? ParkourReach.TAKE_OFF_FAR_PLATE : ParkourReach.TAKE_OFF_SIDE_PLATE;
	}

	/** The face of each axis moved on. */
	private static int facesToward(int dx, int dz) {
		return (dx == 0 ? 0 : BlockModel.face(dx, 0)) | (dz == 0 ? 0 : BlockModel.face(0, dz));
	}

	/**
	 * Whether a diagonal walk or step leaves a panel on the edge behind the body,
	 * or ends on one on the far edge of its cell: between the two there is nothing
	 * under it.
	 */
	private boolean leavesOrMeetsAFarPanel(int x, int y, int z, int nx, int ny, int nz, int i) {
		return takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_NEAR_PLATE
				|| takeOffPlate(nx, ny, nz, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_FAR_PLATE;
	}

	// Ways through

	/**
	 * Whether a straight move crosses free faces from column (x, z) to (nx, nz) at
	 * every level: the two it passes, and the one ahead of the body, whose momentum
	 * would carry it into that panel. Not ahead over rungs: a climbing body presses
	 * into them.
	 */
	private boolean crosses(int x, int z, int nx, int nz, int exit, int entry, int from, int to) {
		for (int level = from; level <= to; level++) {
			int ahead = grid.climbable(nx, level, nz) ? entry : entry | exit;
			if ((grid.faces(x, level, z) & exit) != 0 || (grid.faces(nx, level, nz) & ahead) != 0) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether a straight jump crosses free faces into the next column: not the one
	 * ahead, since the body stops where it lands. One level up, a panel on the near
	 * edge is in the way of its own landing, though {@link #leafLanding} takes it;
	 * no map needs that hop.
	 */
	private boolean entersFree(int x, int z, int nx, int nz, int exit, int entry, int from, int to) {
		for (int level = from; level <= to; level++) {
			if ((grid.faces(x, level, z) & exit) != 0 || (grid.faces(nx, level, nz) & entry) != 0) {
				return false;
			}
		}
		return true;
	}

	private boolean leavesThroughABlockedFace(int x, int y, int z, int dx, int dz) {
		return ((grid.faces(x, y, z) | grid.faces(x, y + 1, z)) & facesToward(dx, dz)) != 0;
	}

	/** Whether a body fits there in plain air, feet and head. */
	private boolean clear(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.OPEN && grid.cell(x, y + 1, z) == Cell.OPEN;
	}

	private boolean columnOpen(int x, int z, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (grid.cell(x, level, z) != Cell.OPEN) {
				return false;
			}
		}
		return true;
	}

	private boolean airOrWater(int x, int z, int from, int to) {
		for (int level = from; level <= to; level++) {
			var cell = grid.cell(x, level, z);
			if (cell != Cell.OPEN && cell != Cell.LIQUID) {
				return false;
			}
		}
		return true;
	}

	/** Whether both side columns of a diagonal are open at every level. */
	private boolean sidesOpen(int x, int z, int nx, int nz, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (grid.cell(nx, level, z) != Cell.OPEN || grid.cell(x, level, nz) != Cell.OPEN) {
				return false;
			}
		}
		return true;
	}

	/** Whether the rule allows both side columns at every feet level. */
	private boolean sidesAllowed(int x, int z, int nx, int nz, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (!allowed(nx, level, z) || !allowed(x, level, nz)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @param faces
	 *            the two faces of that column a diagonal swim sweeps past
	 * @return whether it swims past it: water or air at the feet, a dry head
	 */
	private boolean swimsPast(int x, int y, int z, int faces) {
		var feet = grid.cell(x, y, z);
		return (feet == Cell.LIQUID || feet == Cell.OPEN) && dryHead(x, y + 1, z)
				&& (grid.faces(x, y + 1, z) & faces) == 0 && allowed(x, y, z);
	}

	/** Whether the rule allows the edge and every level fallen through. */
	private boolean fallAllowed(int x, int y, int z, int drop) {
		for (int level = 0; level < drop; level++) {
			if (!allowed(x, y - level, z)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return the node this one was reached from, when that is one step straight
	 *         behind it along direction {@code i} on the same level, else -1
	 */
	private int parentStraightBehind(int id, int i) {
		int p = parent[id];
		return p >= 0 && ys[p] == ys[id] && xs[p] == xs[id] - DX[i] && zs[p] == zs[id] - DZ[i] ? p : -1;
	}

	/** See {@link BlockModel#postGap}. */
	private double[] postGap(int x, int y, int z, boolean alongX, int side) {
		return BlockModel.postGap(grid.cell(x, y, z) == Cell.POST ? grid.footprint(x, y, z) : null,
				grid.cell(x, y + 1, z) == Cell.POST ? grid.footprint(x, y + 1, z) : null, grid.footprint(x, y - 1, z),
				alongX, side);
	}

	// Hops

	/**
	 * @return the feet y of the only floor a hop may land on in the column, from
	 *         one level up to {@link #MAX_DROP} below, or {@link #NO_LANDING};
	 *         whether there is room over it is left to the caller
	 */
	private int landing(int x, int y, int z) {
		if (holds(x, y, z)) {
			return y + 1;
		}
		for (int level = y - 1; level >= y - 1 - MAX_DROP; level--) {
			if (holds(x, level, z)) {
				return level + 1;
			}
			if (grid.cell(x, level, z) != Cell.OPEN) {
				return NO_LANDING;
			}
		}
		return NO_LANDING;
	}

	/** Whether a hop may end there: not in rungs, nor in a doorway. */
	private boolean hopStand(int x, int y, int z) {
		return standable(x, y, z) && !climbCell(x, y, z) && grid.cell(x, y, z) != Cell.DOOR
				&& grid.cell(x, y + 1, z) != Cell.DOOR;
	}

	/**
	 * Whether a hop along ({@code dx}, {@code dz}), both on an equal diagonal,
	 * lands on what holds its landing up: a floor, a panel on the near edge, or
	 * another panel with ground as high as the feet beyond it, which stops a body
	 * that flies too far. For one that falls short, see {@link #farLand}.
	 */
	private boolean leafLanding(int dx, int dz, int lx, int ly, int lz) {
		return grid.cell(lx, ly - 1, lz).floor() || (grid.faces(lx, ly - 1, lz) & facesToward(-dx, -dz)) != 0
				|| dx != 0 && floored(lx + dx, ly, lz) || dz != 0 && floored(lx, ly, lz + dz);
	}

	/** Whether a real floor's top is level with the feet block's bottom. */
	private boolean floored(int x, int y, int z) {
		return grid.cell(x, y - 1, z).floor() && y - 1 + grid.high(x, y - 1, z) + EPSILON >= y;
	}

	/**
	 * What a landing adds to a hop's travel because its support starts past the
	 * cell's near face: the way to a block narrower than its cell (a flower pot),
	 * or to a panel on the far edge. A panel adds nothing when the hop lands below
	 * a floor it left, nor when the body can step back up onto it from a floor in
	 * the landing's cell.
	 *
	 * @param y
	 *            the take-off's feet level
	 */
	private double farLand(int dx, int dz, int y, int lx, int ly, int lz, boolean climbing) {
		if (grid.cell(lx, ly - 1, lz) == Cell.SOLID) {
			var box = grid.footprint(lx, ly - 1, lz);
			return Math.max(dx > 0 ? box.minX() : dx < 0 ? 1 - box.maxX() : 0,
					dz > 0 ? box.minZ() : dz < 0 ? 1 - box.maxZ() : 0);
		}
		if (ly < y && !climbing || takeOffPlate(lx, ly, lz, dx, dz) != ParkourReach.TAKE_OFF_FAR_PLATE
				|| step + EPSILON >= 1 && floored(lx, ly - 1, lz)) {
			return 0;
		}
		return climbing ? ParkourReach.CLIMB_FAR_LAND : ParkourReach.FAR_LAND;
	}

	/**
	 * @return the band beside a post cell's posts, on the take-off's side, that a
	 *         hop along ({@code dx}, {@code dz}) stops in, or {@code null} when
	 *         there is none
	 */
	private double[] postBand(int x, int y, int z, int dx, int dz) {
		// postGap answers across the axis it is given
		return postCell(x, y, z) ? postGap(x, y, z, dx == 0, (dx != 0 ? dx : dz) > 0 ? -1 : 1) : null;
	}

	/**
	 * Whether a straight hop off or onto a panel beside its line runs into a block
	 * beside the gap: a body stands centred on the panel's top, so its box hangs
	 * {@link #OVERHANG} blocks over the next column, unless a wall beside the panel
	 * holds it off.
	 *
	 * @param dx
	 *            the way from the panel, at ({@code x}, {@code z}), to the hop's
	 *            other end along x
	 * @param dz
	 *            the same along z
	 * @param from
	 *            the lowest level the body passes the gap at
	 * @param to
	 *            the highest one
	 */
	private boolean meetsBesideAPanel(int x, int y, int z, int dx, int dz, int n, int from, int to) {
		if (takeOffPlate(x, y, z, dx, dz) != ParkourReach.TAKE_OFF_SIDE_PLATE) {
			return false;
		}
		int side = (grid.faces(x, y - 1, z) & (BlockModel.EAST | BlockModel.SOUTH)) != 0 ? 1 : -1;
		int ox = dx == 0 ? side : 0;
		int oz = dz == 0 ? side : 0;
		if (reachesTheOverhang(x + ox, y, z + oz, ox, oz) || reachesTheOverhang(x + ox, y + 1, z + oz, ox, oz)) {
			return false;
		}
		for (int k = 1; k <= n; k++) {
			for (int level = from; level <= to; level++) {
				if (reachesTheOverhang(x + k * dx + ox, level, z + k * dz + oz, ox, oz)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * @return whether the block stops a body that hangs over its cell from the side
	 *         ({@code ox}, {@code oz}) points away from
	 */
	private boolean reachesTheOverhang(int x, int y, int z, int ox, int oz) {
		return switch (grid.cell(x, y, z)) {
			case OPEN, LIQUID, SCAFFOLD -> false;
			default -> {
				var box = grid.footprint(x, y, z);
				yield ox < 0
						? box.maxX() > 1 - OVERHANG
						: ox > 0 ? box.minX() < OVERHANG : oz < 0 ? box.maxZ() > 1 - OVERHANG : box.minZ() < OVERHANG;
			}
		};
	}

	/**
	 * Whether the {@code n} gap columns let a hop down to feet level {@code ly}:
	 * nothing in them, and no floor at that level, where walking off the edge drops
	 * the body instead.
	 */
	private boolean gapLeadsDown(int x, int y, int z, int dx, int dz, int n, int ly, boolean overWater) {
		for (int k = 1; k <= n; k++) {
			int gapX = x + k * dx;
			int gapZ = z + k * dz;
			if (holds(gapX, ly - 1, gapZ)
					|| !(overWater ? airOrWater(gapX, gapZ, ly, y - 2) : columnOpen(gapX, gapZ, ly, y - 2))) {
				return false;
			}
		}
		return true;
	}

	/** Whether the rule allows the {@code n} gap columns at every feet level. */
	private boolean gapAllowed(int x, int z, int dx, int dz, int n, int from, int to) {
		for (int k = 1; k <= n; k++) {
			for (int level = from; level <= to; level++) {
				if (!allowed(x + k * dx, level, z + k * dz)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Whether a hop flies over the column: air at the body's feet and head, over
	 * air or water. A body in water swims, and one over a floor walks.
	 */
	private boolean fliesOver(int x, int y, int z) {
		return clear(x, y, z) && airOrWater(x, z, y - 1, y - 1);
	}

	/**
	 * @return how high a parkour jump out of that cell may rise (see
	 *         {@link #ceilingRise}), negative when none leaves it: the body springs
	 *         from air, water or a rung, not from a door or a panel's cell
	 */
	private double takeOffRise(int x, int y, int z, double floor) {
		for (int level = y; level <= y + 1; level++) {
			var cell = grid.cell(x, level, z);
			if (cell != Cell.OPEN && cell != Cell.LIQUID && !(cell.passable() && grid.climbable(x, level, z))) {
				return -1;
			}
		}
		return ceilingRise(x, y, z, floor);
	}

	/**
	 * @param floor
	 *            the world y of the top of the floor the jump leaves
	 * @return how high above that floor the jump rises through this column, its
	 *         feet in the block at y: up to the ceiling over the head; negative
	 *         when what is there stops it, or caps it at a walk. Water over the
	 *         head stops it too: a hop crosses water below its own level alone
	 */
	private double ceilingRise(int x, int y, int z, double floor) {
		var ceiling = grid.cell(x, y + 2, z);
		if (ceiling == Cell.OPEN || ceiling == Cell.EDGE && grid.climbable(x, y + 2, z)) {
			return ParkourReach.APEX;
		}
		if (ceiling == Cell.BLOCKED || ceiling == Cell.POST || ceiling == Cell.LIQUID) {
			return -1;
		}
		double cap = y + 2 + grid.bottom(x, y + 2, z) - floor - ParkourReach.BODY;
		if (cap >= ParkourReach.APEX - EPSILON) {
			return ParkourReach.APEX;
		}
		return jumpsUnderACeiling ? cap : -1;
	}

	/**
	 * Whether the block fills its cell: the pillar of a neo is made of two. Never a
	 * {@link Cell#BLOCKED} one: that is a cobweb, fire, lava, a cactus or no data.
	 */
	private boolean fullCube(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.SOLID && grid.low(x, y, z) >= 1 - EPSILON && grid.bottom(x, y, z) <= EPSILON;
	}

	/**
	 * Whether the arc reaches the landing and stands the body on it, by the law of
	 * {@link ParkourReach}.
	 *
	 * @param travel
	 *            the landing's distance from the take-off, planar, in cells, plus
	 *            what a panel or a post adds at either end
	 * @param diagonal
	 *            a capped arc onto a raised landing off both axes is judged by its
	 *            ticks too: the walker lets go at the seam it presses at, not at
	 *            the cell's centre ({@link ParkourReach#seamReaches}), and the box
	 *            rides the landing's edge ({@link ParkourReach#arcCoversLip}, which
	 *            alone refuses a window corner missed by 0.03). A straight one
	 *            lands where the plain law says, as {@code ParkourReachIT} measured
	 */
	private boolean hopReaches(int x, int y, int z, double floor, double apex, double travel, boolean diagonal) {
		// A body that meets stairs from the side has to clear their high half
		double lip = y - 1 + grid.high(x, y - 1, z);
		double shelf = ParkourReach.shelf(apex, lip, floor);
		double charged = ParkourReach.charged(travel, false);
		return ParkourReach.lands(apex, lip, floor) && ParkourReach.reaches(parkourReach, apex, shelf, charged)
				&& (!diagonal || ParkourReach.seamReaches(parkourReach, apex, shelf, charged)
						&& ParkourReach.arcCoversLip(parkourReach, apex, shelf, charged));
	}

	/**
	 * Keeps what {@link PathWalker} asks {@link ParkourReach#reaches} again at its
	 * own pace. Call it right after the {@link #relax} that offers the hop: it
	 * records only a hop that relax adopted.
	 *
	 * @param charged
	 *            how far the box must fly, as the walker should ask it: what
	 *            {@link ParkourReach#charged} says, the whole offset on a line that
	 *            rubs, or off rungs the same share of a plain jump's reach
	 * @param apex
	 *            how high above the floor the arc rises
	 * @param plate
	 *            see {@link #takeOffPlate}
	 * @param pillar
	 *            see {@link #hopPillar}
	 */
	private void recordHop(int current, int x, int y, int z, double charged, double apex, int plate, int pillar,
			boolean besidePost) {
		int id = idOf(x, y, z);
		if (parent[id] == current && move[id] == PathMove.PARKOUR.ordinal()) {
			hopCharged[id] = charged;
			hopApex[id] = apex;
			hopPlate[id] = (byte) plate;
			hopPillar[id] = (byte) pillar;
			hopBesidePost[id] = besidePost;
		}
	}

	// Costs

	/**
	 * @param dy
	 *            how far above the take-off the landing's feet are
	 */
	private double hopCost(int dy, double apex) {
		double ticks = dy < 0
				? FALL_TICKS[Math.min(-dy, FALL_TICKS.length) - 1]
				: apex < ParkourReach.APEX - EPSILON ? CAPPED_TICKS : dy == 0 ? HOP_TICKS : RISE_TICKS;
		return ticks * TICK;
	}

	private double waterCost(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.LIQUID ? swimScale : wadeScale;
	}

	/**
	 * Whether {@link PathWalker} would chain sprint-jumps along (dx, dz) from
	 * there: open, level ground for {@link PathWalker#SPRINT_JUMP_REACH} blocks,
	 * the sides of a diagonal included. Read from the ground, not from the route
	 * that led there.
	 */
	private boolean chained(int x, int y, int z, int dx, int dz) {
		if (!chains) {
			return false;
		}
		int steps = (int) Math.ceil(PathWalker.SPRINT_JUMP_REACH);
		for (int s = 0; s < steps; s++) {
			int nx = x + dx * s;
			int nz = z + dz * s;
			if (!roomToChain(nx, y, nz)
					|| dx != 0 && dz != 0 && (!roomToChain(nx + dx, y, nz) || !roomToChain(nx, y, nz + dz))) {
				return false;
			}
		}
		return true;
	}

	private boolean roomToChain(int x, int y, int z) {
		return columnOpen(x, z, y, y + 2) && holds(x, y - 1, z);
	}

	/**
	 * The octile distance at the pace's cheapest cost per block. No way to the goal
	 * costs less, but for a flight a ceiling caps, which is short (see
	 * {@link #relax}).
	 */
	private double heuristic(int x, int z) {
		double dx = Math.abs(x - gx);
		double dz = Math.abs(z - gz);
		return (Math.max(dx, dz) + (DIAGONAL_COST - 1) * Math.min(dx, dz)) * cheapest;
	}

	// Nodes

	private boolean allowed(int x, int y, int z) {
		return allowed(idOf(x, y, z));
	}

	private boolean allowed(int id) {
		if ((flags[id] & RULE_KNOWN) == 0) {
			flags[id] |= RULE_KNOWN;
			if (rule.allows(view, xs[id], ys[id], zs[id])) {
				double cost = rule.cost(view, xs[id], ys[id], zs[id]);
				if (!(cost >= 0) || Double.isInfinite(cost)) {
					throw new IllegalStateException("the path rule returned the cost " + cost + " at " + xs[id] + " "
							+ ys[id] + " " + zs[id] + "; it must be finite and >= 0");
				}
				extra[id] = cost;
				flags[id] |= RULE_ALLOWED;
			}
		}
		return (flags[id] & RULE_ALLOWED) != 0;
	}

	/** Offers a move to the node there: kept if allowed and the cheapest so far. */
	private void relax(int current, int x, int y, int z, PathMove how, double cost) {
		int id = idOf(x, y, z);
		if (!allowed(id)) {
			return;
		}
		double candidate = g[current] + cost + extra[id];
		if (candidate < g[id]) {
			// A node already expanded is opened again: a flight under a ceiling costs
			// less than the heuristic says, so the first way found may be the dearer
			// one
			g[id] = candidate;
			f[id] = candidate + weight * h[id];
			parent[id] = current;
			move[id] = (byte) how.ordinal();
			if (heapIndex[id] < 0) {
				push(id);
			} else {
				siftUp(heapIndex[id]);
			}
		}
	}

	private int idOf(int x, int y, int z) {
		long key = key(x, y, z);
		int id = table.get(key);
		if (id >= 0) {
			return id;
		}
		id = count++;
		if (id == xs.length) {
			grow();
		}
		table.put(key, id);
		xs[id] = x;
		ys[id] = y;
		zs[id] = z;
		g[id] = Double.POSITIVE_INFINITY;
		f[id] = Double.POSITIVE_INFINITY;
		h[id] = heuristic(x, z);
		parent[id] = -1;
		hopCharged[id] = 0;
		hopApex[id] = 0;
		hopPlate[id] = 0;
		hopPillar[id] = 0;
		hopBesidePost[id] = false;
		heapIndex[id] = -1;
		return id;
	}

	private void grow() {
		int size = xs.length * 2;
		xs = Arrays.copyOf(xs, size);
		ys = Arrays.copyOf(ys, size);
		zs = Arrays.copyOf(zs, size);
		g = Arrays.copyOf(g, size);
		f = Arrays.copyOf(f, size);
		h = Arrays.copyOf(h, size);
		extra = Arrays.copyOf(extra, size);
		parent = Arrays.copyOf(parent, size);
		move = Arrays.copyOf(move, size);
		flags = Arrays.copyOf(flags, size);
		hopCharged = Arrays.copyOf(hopCharged, size);
		hopApex = Arrays.copyOf(hopApex, size);
		hopPlate = Arrays.copyOf(hopPlate, size);
		hopPillar = Arrays.copyOf(hopPillar, size);
		hopBesidePost = Arrays.copyOf(hopBesidePost, size);
		heapIndex = Arrays.copyOf(heapIndex, size);
	}

	/** Packs a block position: 26 bits of x, 26 bits of z, 12 bits of y. */
	static long key(int x, int y, int z) {
		return ((long) x << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
	}

	// Indexed min-heap

	private boolean before(int a, int b) {
		if (f[a] != f[b]) {
			return f[a] < f[b];
		}
		if (h[a] != h[b]) {
			return h[a] < h[b];
		}
		return a < b;
	}

	private void push(int id) {
		if (heapSize == heap.length) {
			heap = Arrays.copyOf(heap, heapSize * 2);
		}
		heap[heapSize] = id;
		heapIndex[id] = heapSize;
		heapSize++;
		siftUp(heapSize - 1);
	}

	private int pop() {
		int top = heap[0];
		heapIndex[top] = -1;
		heapSize--;
		if (heapSize == 0) {
			return top;
		}
		int id = heap[heapSize];
		int index = 0;
		for (int child = 1; child < heapSize; child = 2 * index + 1) {
			if (child + 1 < heapSize && before(heap[child + 1], heap[child])) {
				child++;
			}
			int other = heap[child];
			if (!before(other, id)) {
				break;
			}
			heap[index] = other;
			heapIndex[other] = index;
			index = child;
		}
		heap[index] = id;
		heapIndex[id] = index;
		return top;
	}

	private void siftUp(int index) {
		int id = heap[index];
		while (index > 0) {
			int up = (index - 1) >>> 1;
			int other = heap[up];
			if (!before(id, other)) {
				break;
			}
			heap[index] = other;
			heapIndex[other] = index;
			index = up;
		}
		heap[index] = id;
		heapIndex[id] = index;
	}

	/**
	 * The grid as the rule's {@link PathRule#passage} overrides it, every block
	 * read once and cached for the search. A cell is cached packed: its ordinal in
	 * 3 bits, its faces in 4, and its floor's low and high tops and lowest bottom
	 * in 7 each, in 1/64 of a block. An overridden block reads as a full
	 * {@link BlockModel.Footprint}, never climbable: its own shape is not seen.
	 */
	private static final class PassageGrid implements CellGrid {

		private static final Cell[] CELLS = Cell.values();

		/** The packed cell's flag of a block the rule overrides. */
		private static final int OVERRIDDEN = 1 << 29;

		private static final int FULL = pack(Cell.SOLID, 0, 1, 1, 0) | OVERRIDDEN;

		private static final int OPEN = pack(Cell.OPEN, 0, 1, 1, 0) | OVERRIDDEN;

		private static final int BLOCKED = pack(Cell.BLOCKED, 0, 1, 1, 0) | OVERRIDDEN;

		/** The packed cell's flag of a {@link CellGrid#climbable} block. */
		private static final int CLIMBABLE = 1 << 28;

		private final CellGrid grid;

		private final BlockView view;

		private final PathRule rule;

		private final IdTable cache = new IdTable();

		/**
		 * The climb faces of climbable blocks: the packed cell has no room for them.
		 */
		private final IdTable presses = new IdTable();

		PassageGrid(CellGrid grid, BlockView view, PathRule rule) {
			this.grid = grid;
			this.view = view;
			this.rule = rule;
		}

		@Override
		public Cell cell(int x, int y, int z) {
			return CELLS[packed(x, y, z) & 7];
		}

		@Override
		public int faces(int x, int y, int z) {
			return (packed(x, y, z) >> 3) & 15;
		}

		@Override
		public double low(int x, int y, int z) {
			return ((packed(x, y, z) >> 7) & 127) / 64.0;
		}

		@Override
		public double high(int x, int y, int z) {
			return ((packed(x, y, z) >> 14) & 127) / 64.0;
		}

		@Override
		public double bottom(int x, int y, int z) {
			return ((packed(x, y, z) >> 21) & 127) / 64.0;
		}

		@Override
		public boolean climbable(int x, int y, int z) {
			return (packed(x, y, z) & CLIMBABLE) != 0;
		}

		@Override
		public int climbFaces(int x, int y, int z) {
			if ((packed(x, y, z) & CLIMBABLE) == 0) {
				return 0;
			}
			long key = key(x, y, z);
			int known = presses.get(key);
			if (known >= 0) {
				return known;
			}
			int faces = grid.climbFaces(x, y, z) & 15;
			presses.put(key, faces);
			return faces;
		}

		@Override
		public BlockModel.Footprint footprint(int x, int y, int z) {
			return (packed(x, y, z) & OVERRIDDEN) != 0 ? BlockModel.Footprint.FULL : grid.footprint(x, y, z);
		}

		private int packed(int x, int y, int z) {
			long key = key(x, y, z);
			int known = cache.get(key);
			if (known >= 0) {
				return known;
			}
			int packed = read(x, y, z);
			cache.put(key, packed);
			return packed;
		}

		private static int pack(Cell cell, int faces, double low, double high, double bottom) {
			return cell.ordinal() | (faces & 15) << 3 | sixtyFourths(low) << 7 | sixtyFourths(high) << 14
					| sixtyFourths(bottom) << 21;
		}

		private static int sixtyFourths(double top) {
			return (int) Math.round(Math.clamp(top, 0, 1) * 64);
		}

		private int read(int x, int y, int z) {
			if (view.getBlockData(x, y, z) != null) {
				var passage = rule.passage(view, x, y, z);
				if (passage == null) {
					throw new IllegalStateException(
							"the path rule returned a null passage at " + x + " " + y + " " + z);
				}
				switch (passage) {
					case OPEN :
						return OPEN;
					case FLOOR :
						return FULL;
					case BLOCKED :
						return BLOCKED;
					case DEFAULT :
						break;
				}
			}
			var cell = grid.cell(x, y, z);
			int packed = switch (cell) {
				case SOLID, SCAFFOLD -> pack(cell, 0, grid.low(x, y, z), grid.high(x, y, z), grid.bottom(x, y, z));
				case DOOR, EDGE -> pack(cell, grid.faces(x, y, z), 1, 1, 0);
				default -> pack(cell, 0, 1, 1, 0);
			};
			return grid.climbable(x, y, z) ? packed | CLIMBABLE : packed;
		}
	}

	/** An open-addressing {@code long -> int} map, ids only (never removes). */
	private static final class IdTable {
		private long[] keys = new long[512];
		private int[] values = filled(512);
		private int size;

		private static int[] filled(int length) {
			var values = new int[length];
			Arrays.fill(values, -1);
			return values;
		}

		private static int slot(long key, int mask) {
			long hash = key * 0x9E3779B97F4A7C15L;
			return (int) (hash ^ (hash >>> 32)) & mask;
		}

		int get(long key) {
			int mask = keys.length - 1;
			for (int i = slot(key, mask);; i = (i + 1) & mask) {
				int value = values[i];
				if (value < 0 || keys[i] == key) {
					return value;
				}
			}
		}

		void put(long key, int value) {
			if (2 * (size + 1) > keys.length) {
				rehash();
			}
			int mask = keys.length - 1;
			int i = slot(key, mask);
			while (values[i] >= 0) {
				i = (i + 1) & mask;
			}
			keys[i] = key;
			values[i] = value;
			size++;
		}

		private void rehash() {
			var oldKeys = keys;
			var oldValues = values;
			keys = new long[oldKeys.length * 2];
			values = filled(oldKeys.length * 2);
			int mask = keys.length - 1;
			for (int j = 0; j < oldKeys.length; j++) {
				if (oldValues[j] >= 0) {
					int i = slot(oldKeys[j], mask);
					while (values[i] >= 0) {
						i = (i + 1) & mask;
					}
					keys[i] = oldKeys[j];
					values[i] = oldValues[j];
				}
			}
		}
	}
}
