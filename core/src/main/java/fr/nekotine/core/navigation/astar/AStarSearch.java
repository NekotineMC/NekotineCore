package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.Passage;
import java.util.Arrays;

/**
 * A grid A* for a player-sized body over a {@link CellGrid}, with no server and
 * no thread of its own: one instance runs one search.
 *
 * <h2>Walking model</h2>
 *
 * <p>
 * A body stands at a feet block with a {@link Cell#SOLID} floor below and
 * passable feet and head blocks ({@link Cell#OPEN}, {@link Cell#DOOR} or
 * {@link Cell#EDGE}). A floor has a low and a high top under the body (a slab
 * 0.5 and 0.5, stairs 0.5 and 1; 1 and 1 for a full block). From there it may
 * walk to any of the 8 neighbouring columns on the same level, step one level
 * up when the block above its head is passable, or walk off an edge and land up
 * to {@link #MAX_DROP} blocks lower. A walk or a step from level y to ny rises
 * {@code (ny - y) + low(target floor) - high(source floor)}: it is walked when
 * that rise and the target floor's {@code high - low} are within the search's
 * step height (walk cost, also for a step one level up), jumped when the rise
 * is at most {@link BlockModel#JUMP_RISE} and the block above the source head
 * is passable ({@link #STEP_UP_COST}; on the same level, also above the target
 * head), and no move otherwise. A straight move crosses no blocked face: the
 * source's feet and head blocks (and the block above the head on a step up or a
 * jumped walk) must not block the face it leaves by, nor the target's the face
 * it enters by, nor the face ahead of it, toward which the body heads in
 * ({@link CellGrid#faces}, for edge cells and doors: the body may turn in an
 * edge cell, but never heads into its leaf). A diagonal move, walk, step or
 * drop, never cuts a corner: both side columns must be {@link Cell#OPEN} (no
 * door, no edge cell) at every level the body passes through (feet and head on
 * a walk, y to y+2 on a step up, the landing feet to y+1 on a drop), and
 * neither end may be a door or an edge cell. So a diagonal step or drop only
 * takes an outside corner (a lone block, the corner of a ledge): onto a wide
 * step or off a straight ledge, the side is the step or the ledge itself, and
 * the path zigzags. A diagonal step also needs the block above the source head
 * {@link Cell#OPEN}, where a straight step only needs it passable. Along an
 * axis, it may also jump a gap ({@link PathMove#GAP_JUMP}): over 1 to
 * {@link #MAX_GAP} gap columns onto a standable landing on the same level, over
 * up to {@link #MAX_GAP_UP} onto one a level up, or over up to {@link #MAX_GAP}
 * onto one 1 to {@link #MAX_DROP} levels lower. The take-off is
 * {@link Cell#OPEN} from its feet y to y+2, every gap column from the lower of
 * y-1 and the landing feet up to y+2 (no floor, nothing in the arc), the
 * landing from its feet up to the higher of y and the landing feet, plus 2; no
 * door or edge cell anywhere. Landing on the same level or one up, the
 * landing's low top is at most the take-off's high top. Landing lower, no gap
 * column has a {@link Cell#SOLID} floor at the landing level: walking off the
 * edge drops there, and there is no gap. A search at {@link Pace#WALK} only
 * jumps 1-block gaps (walked, no sprint); at the other paces, every gap. Cells
 * are the grid's, except where the rule's {@link PathRule#passage} overrides a
 * block the view covers ({@link Passage#OPEN} reads as {@link Cell#OPEN} with
 * no blocked face, {@link Passage#FLOOR} as a full {@link Cell#SOLID} block,
 * {@link Passage#BLOCKED} as {@link Cell#BLOCKED}); each block is read once per
 * search. On top of that, the rule's {@link PathRule#allows} only removes
 * positions and its {@link PathRule#cost} adds cost; it is never asked about
 * the start, but is asked about every block the body's feet pass through: a
 * diagonal's two sides at every feet level passed (y and y+1 on a step up, the
 * landing to y on a drop), a drop's edge and the levels it falls through, a gap
 * jump's gap columns at every feet level from the lower of y and the landing
 * feet up to y+1, and the landing column's levels it falls through.
 *
 * <p>
 * A body may also sneak through a sneak cell: a {@link Cell#SOLID} floor below,
 * {@link Cell#OPEN} feet, and a {@link Cell#SOLID} head block whose lowest box
 * bottom ({@link CellGrid#bottom}) leaves at least
 * {@link BlockModel#SNEAK_ROOM} blocks over the floor's high top:
 * {@code 2 + bottom(head) - high(floor)} (a top slab over a full block, a full
 * block over a bottom slab). Any head block with a box counts, even one a
 * standing body would fit under. A sneak cell is entered and left only by
 * straight walks on the same level ({@link PathMove#SNEAK} into a sneak cell,
 * {@link PathMove#WALK} out of one): neither end's feet are a door, the target
 * is a standable or sneak cell, the rise onto it is walked and no lower than
 * minus the step height, the move crosses no blocked face at the feet and head
 * levels, and, as the body straddles both columns, the higher of the two
 * floors' high tops plus {@link BlockModel#SNEAK_ROOM} is at most the lower of
 * the ceilings ({@code 2 + bottom(head)}) of the ends that are sneak cells (so
 * a full floor next to a bottom-slab sneak cell under a full block is no move).
 * No diagonal, step one level up, drop, gap jump or door move enters or leaves
 * one (a sneaking body backs off edges, so it would never walk off one); a
 * start or goal in one is settled as any other. A start or goal whose feet
 * block is climbable (a ladder, which reads {@link Cell#EDGE}, or a vine, which
 * reads open) and has no {@link Cell#SOLID} floor below settles down the
 * climbable column to its foot (the first block with a solid floor below, or
 * where the column stops), then takes the usual drop of up to {@link #MAX_DROP}
 * blocks from there.
 *
 * <h2>Costs</h2>
 *
 * <p>
 * Costs are travel times at the search's {@link Pace}, in walk units (walking
 * one block costs 1, as {@link PathRule#cost} assumes): every move costs its
 * walking cost scaled by walking speed over the pace's speed
 * ({@link #WALK_SPEED} over {@link #SPRINT_SPEED} at {@link Pace#SPRINT} and
 * {@link Pace#FASTEST}), a gap jump its horizontal distance at sprint-jump
 * speed ({@link #WALK_SPEED} over {@link #SPRINT_JUMP_SPEED} per block; at
 * {@link Pace#WALK}, 1 per block), and a move into or out of a sneak cell its
 * walking cost at sneaking speed, at every pace ({@link #WALK_COST} over
 * {@link #SNEAK_SPEED}). The heuristic is the octile distance times the
 * cheapest per-block cost, so it never overestimates.
 *
 * <h2>Determinism</h2>
 *
 * <p>
 * Neighbours are visited in a fixed order and nodes get dense ids in discovery
 * order; the open set orders by f, then h, then id. The same grid, rule and
 * inputs give the same path.
 *
 * <h2>Layout</h2>
 *
 * <p>
 * Packed {@code long} coordinate keys map to dense {@code int} ids; per-node
 * data lives in primitive arrays; the open set is an indexed binary min-heap
 * with decrease-key. No boxed nodes.
 */
final class AStarSearch {

	/** The highest drop a path may take, in blocks. */
	static final int MAX_DROP = 3;

	static final double WALK_COST = 1;

	static final double DIAGONAL_COST = Math.sqrt(2);

	static final double STEP_UP_COST = 2;

	static final double DOOR_COST = 2;

	/** A drop costs a walk plus this much per block of fall. */
	static final double DROP_COST_PER_BLOCK = 0.5;

	/** The widest gap a path may jump on the same level or lower, in blocks. */
	static final int MAX_GAP = 3;

	/** The widest gap a path may jump onto a block one level up, in blocks. */
	static final int MAX_GAP_UP = 2;

	/** A player's walking speed on flat ground, in blocks per tick. */
	static final double WALK_SPEED = 0.2158;

	/** A player's sprinting speed on flat ground, in blocks per tick. */
	static final double SPRINT_SPEED = 0.2806;

	/**
	 * A player's mean horizontal speed over a sprint-jump, in blocks per tick
	 * (about 3.85 blocks per 12-tick jump).
	 */
	static final double SPRINT_JUMP_SPEED = 0.32;

	/** A player's sneaking speed, as a fraction of its walking speed. */
	static final double SNEAK_SPEED = 0.3;

	private static final int NO_LANDING = Integer.MIN_VALUE;

	private static final double OCTILE = Math.sqrt(2) - 1;

	/** Straight neighbours first, then diagonals: the fixed visiting order. */
	private static final int[] DX = {0, 1, 0, -1, 1, 1, -1, -1};

	private static final int[] DZ = {-1, 0, 1, 0, -1, 1, 1, -1};

	/** The face a straight move along each of the first 4 directions leaves by. */
	private static final int[] FACES = {BlockModel.NORTH, BlockModel.EAST, BlockModel.SOUTH, BlockModel.WEST};

	private static final int NO_MOVE = 0;

	private static final int WALKED = 1;

	private static final int JUMPED = 2;

	private static final double EPSILON = 1e-6;

	private static final byte CLOSED = 1;

	private static final byte RULE_KNOWN = 2;

	private static final byte RULE_ALLOWED = 4;

	private static final PathMove[] MOVES = PathMove.values();

	/**
	 * The outcome of a search: feet block positions, the start first, with the move
	 * that reaches each one; how many nodes the search expanded and the cost of the
	 * returned path (see {@link SearchStats}).
	 */
	record Result(int[] xs, int[] ys, int[] zs, PathMove[] moves, boolean reached, int expanded, double cost) {

		int size() {
			return xs.length;
		}
	}

	private final PassageGrid grid;

	/** How high the body walks up without jumping, in blocks. */
	private final double step;

	private final BlockView view;

	private final PathRule rule;

	/** Walking speed over the pace's speed: the factor of every walking cost. */
	private final double scale;

	/** The cost of each block a gap jump covers. */
	private final double gapCostPerBlock;

	/** The widest gap this search jumps. */
	private final int maxGap;

	/** The cheapest cost of a block of horizontal travel, for the heuristic. */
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

	private int[] heapIndex = new int[256];

	private int[] heap = new int[256];

	private int heapSize;

	private int gx;

	private int gy;

	private int gz;

	private AStarSearch(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight) {
		this.grid = new PassageGrid(grid, view, rule);
		this.view = view;
		this.rule = rule;
		this.step = stepHeight;
		if (pace == Pace.WALK) {
			scale = 1;
			gapCostPerBlock = 1;
			maxGap = 1;
		} else {
			scale = WALK_SPEED / SPRINT_SPEED;
			gapCostPerBlock = WALK_SPEED / SPRINT_JUMP_SPEED;
			maxGap = MAX_GAP;
		}
		cheapest = Math.min(scale, gapCostPerBlock);
	}

	/**
	 * {@link #search(CellGrid, BlockView, PathRule, Pace, double, int, int, int, int, int, int, int)}
	 * at {@link Pace#WALK} and {@link AStarPathFinder#VANILLA_STEP_HEIGHT}.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, int sx, int sy, int sz, int gx, int gy, int gz,
			int budget) {
		return search(grid, view, rule, Pace.WALK, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * {@link #search(CellGrid, BlockView, PathRule, Pace, double, int, int, int, int, int, int, int)}
	 * at {@link AStarPathFinder#VANILLA_STEP_HEIGHT}.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, int sx, int sy, int sz, int gx,
			int gy, int gz, int budget) {
		return search(grid, view, rule, pace, AStarPathFinder.VANILLA_STEP_HEIGHT, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * Searches a path from the start to the goal feet block. A start or goal inside
	 * a non-passable block whose two blocks above are passable (e.g. standing on a
	 * slab or a dirt path) moves up one block first; one with no solid floor below
	 * (e.g. mid-jump) moves down to the first standable block within
	 * {@link #MAX_DROP} blocks, if any. One whose feet block is climbable (a ladder
	 * or vine) settles down its column first, then drops as before.
	 *
	 * @param pace
	 *            the pace the path is for: which gap jumps it may take, and the
	 *            speed its costs are travel times at
	 * @param stepHeight
	 *            how high the body walks up without jumping, in blocks
	 * @param budget
	 *            how many nodes the search may expand; running out counts as
	 *            unreachable
	 * @return the path to the goal, or, if the goal is not reached, to the expanded
	 *         node closest to it (Euclidean, ties to the lowest cost)
	 * @throws IllegalStateException
	 *             if the rule returns a negative or non-finite cost, or a
	 *             {@code null} passage
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, int sx, int sy,
			int sz, int gx, int gy, int gz, int budget) {
		if (budget < 1) {
			throw new IllegalArgumentException("node budget must be at least 1, got " + budget);
		}
		if (pace == null) {
			throw new IllegalArgumentException("pace is null");
		}
		if (!(stepHeight >= 0) || Double.isInfinite(stepHeight)) {
			throw new IllegalArgumentException("step height must be finite and >= 0, got " + stepHeight);
		}
		var search = new AStarSearch(grid, view, rule, pace, stepHeight);
		var cells = search.grid;
		return search.run(sx, settle(cells, sx, sy, sz), sz, gx, settle(cells, gx, gy, gz), gz, budget);
	}

	/** @return the feet y a body at that block stands at, see {@link #search}. */
	private static int settle(CellGrid grid, int x, int y, int z) {
		// A body in a climbable block with no floor below (a ladder or vine) slides
		// to the foot of the column before the usual checks drop it further.
		while (grid.climbable(x, y, z) && grid.cell(x, y, z).passable() && grid.cell(x, y - 1, z) != Cell.SOLID) {
			y--;
		}
		if (!grid.cell(x, y, z).passable()) {
			return grid.cell(x, y + 1, z).passable() && grid.cell(x, y + 2, z).passable() ? y + 1 : y;
		}
		if (grid.cell(x, y - 1, z) != Cell.SOLID) {
			for (int drop = 1; drop <= MAX_DROP; drop++) {
				if (!grid.cell(x, y - drop, z).passable()) {
					break;
				}
				if (grid.cell(x, y - drop - 1, z) == Cell.SOLID) {
					return y - drop;
				}
			}
		}
		return y;
	}

	private Result run(int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		this.gx = gx;
		this.gy = gy;
		this.gz = gz;
		int start = idOf(sx, sy, sz);
		g[start] = 0;
		f[start] = h[start];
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
			flags[current] |= CLOSED;
			expanded++;
			double distance = distanceSquared(current);
			if (distance < bestDistance || (distance == bestDistance && g[current] < g[best])) {
				best = current;
				bestDistance = distance;
			}
			if (xs[current] == gx && ys[current] == gy && zs[current] == gz) {
				best = current;
				reached = true;
				break;
			}
			expand(current);
		}
		return path(best, reached, expanded);
	}

	private void expand(int current) {
		int x = xs[current];
		int y = ys[current];
		int z = zs[current];
		// The top of the floor the body stands on.
		double top = grid.high(x, y - 1, z);
		if (sneakable(x, y, z)) {
			// Out of a sneak cell: only straight walks on the same level.
			for (int i = 0; i < 4; i++) {
				sneakMove(current, x, y, z, i, top);
			}
			return;
		}
		for (int i = 0; i < 4; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			int exit = FACES[i];
			int entry = FACES[(i + 2) & 3];
			if (standable(nx, y, nz)) {
				int how = rise(grid.low(nx, y - 1, nz) - top, inner(nx, y - 1, nz));
				if (how == WALKED
						? crosses(x, z, nx, nz, exit, entry, y, y + 1)
						: how == JUMPED && grid.cell(x, y + 2, z).passable() && grid.cell(nx, y + 2, nz).passable()
								&& crosses(x, z, nx, nz, exit, entry, y, y + 2)) {
					boolean door = grid.cell(nx, y, nz) == Cell.DOOR;
					double cost = (door ? DOOR_COST : WALK_COST) + (how == JUMPED ? STEP_UP_COST - WALK_COST : 0);
					relax(current, nx, y, nz, door ? PathMove.DOOR : PathMove.WALK, cost * scale);
				}
			} else if (sneakable(nx, y, nz)) {
				sneakMove(current, x, y, z, i, top);
			} else if (standable(nx, y + 1, nz)) {
				int how = rise(1 + grid.low(nx, y, nz) - top, inner(nx, y, nz));
				if (how != NO_MOVE && grid.cell(x, y + 2, z).passable()
						&& crosses(x, z, nx, nz, exit, entry, y, y + 2)) {
					relax(current, nx, y + 1, nz, PathMove.STEP_UP, (how == WALKED ? WALK_COST : STEP_UP_COST) * scale);
				}
			} else if (grid.cell(nx, y, nz).passable() && grid.cell(nx, y + 1, nz).passable()
					&& crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
				for (int drop = 1; drop <= MAX_DROP; drop++) {
					if (!grid.cell(nx, y - drop, nz).passable()) {
						break;
					}
					if (grid.cell(nx, y - drop - 1, nz) == Cell.SOLID) {
						if (fallAllowed(nx, y, nz, drop)) {
							relax(current, nx, y - drop, nz, PathMove.DROP,
									(WALK_COST + drop * DROP_COST_PER_BLOCK) * scale);
						}
						break;
					}
				}
			}
			gapJumps(current, x, y, z, DX[i], DZ[i]);
		}
		if (grid.cell(x, y, z) != Cell.OPEN || grid.cell(x, y + 1, z).faced()) {
			// No diagonal out of a door or an edge cell.
			return;
		}
		for (int i = 4; i < 8; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			if (standable(nx, y, nz)) {
				if (clear(nx, y, nz) && clear(nx, y, z) && clear(x, y, nz) && allowed(nx, y, z) && allowed(x, y, nz)) {
					int how = rise(grid.low(nx, y - 1, nz) - top, inner(nx, y - 1, nz));
					if (how == WALKED) {
						relax(current, nx, y, nz, PathMove.WALK, DIAGONAL_COST * scale);
					} else if (how == JUMPED && grid.cell(x, y + 2, z) == Cell.OPEN
							&& grid.cell(nx, y + 2, nz) == Cell.OPEN && sidesOpen(x, z, nx, nz, y + 2, y + 2)) {
						relax(current, nx, y, nz, PathMove.WALK, (DIAGONAL_COST + (STEP_UP_COST - WALK_COST)) * scale);
					}
				}
			} else if (standable(nx, y + 1, nz)) {
				diagonalStepUp(current, x, y, z, nx, nz, top);
			} else {
				diagonalDrop(current, x, y, z, nx, nz);
			}
		}
	}

	/**
	 * A straight walk on the same level into or out of a sneak cell, along
	 * direction {@code i}: neither end has a door in its feet, the target is
	 * standable or a sneak cell, the rise onto it walked and no lower than minus
	 * the step height, no blocked face crossed at the feet and head levels, and a
	 * sneaking body on the higher of the two floors fits under the lower of their
	 * sneak ceilings (it straddles both).
	 */
	private void sneakMove(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		boolean sneak = sneakable(nx, y, nz);
		if (!sneak && !standable(nx, y, nz) || grid.cell(nx, y, nz) == Cell.DOOR || grid.cell(x, y, z) == Cell.DOOR) {
			return;
		}
		double rise = grid.low(nx, y - 1, nz) - top;
		if (rise < -step - EPSILON || rise(rise, inner(nx, y - 1, nz)) != WALKED
				|| !crosses(x, z, nx, nz, FACES[i], FACES[(i + 2) & 3], y, y + 1)) {
			return;
		}
		// Floors and ceilings in blocks above the bottom of the floor blocks (y-1).
		double ceiling = Double.POSITIVE_INFINITY;
		if (sneakable(x, y, z)) {
			ceiling = 2 + grid.bottom(x, y + 1, z);
		}
		if (sneak) {
			ceiling = Math.min(ceiling, 2 + grid.bottom(nx, y + 1, nz));
		}
		if (Math.max(top, grid.high(nx, y - 1, nz)) + BlockModel.SNEAK_ROOM > ceiling + EPSILON) {
			return;
		}
		relax(current, nx, y, nz, sneak ? PathMove.SNEAK : PathMove.WALK, WALK_COST / SNEAK_SPEED);
	}

	/**
	 * Whether a sneaking body fits there: a {@link Cell#SOLID} floor,
	 * {@link Cell#OPEN} feet, and a {@link Cell#SOLID} head block leaving at least
	 * {@link BlockModel#SNEAK_ROOM} blocks over the floor's high top.
	 */
	private boolean sneakable(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.SOLID && grid.cell(x, y, z) == Cell.OPEN
				&& grid.cell(x, y + 1, z) == Cell.SOLID
				&& 2 + grid.bottom(x, y + 1, z) - grid.high(x, y - 1, z) >= BlockModel.SNEAK_ROOM - EPSILON;
	}

	/**
	 * How the body takes a rise onto a floor: {@link #WALKED} when the rise and the
	 * floor's own height difference are within its step height, else
	 * {@link #JUMPED} up to {@link BlockModel#JUMP_RISE}, else {@link #NO_MOVE}.
	 *
	 * @param rise
	 *            from the top of the floor the body stands on to the lowest top of
	 *            the target floor, in blocks
	 * @param inner
	 *            the target floor's highest top minus its lowest
	 */
	private int rise(double rise, double inner) {
		if (rise <= step + EPSILON && inner <= step + EPSILON) {
			return WALKED;
		}
		return rise <= BlockModel.JUMP_RISE + EPSILON ? JUMPED : NO_MOVE;
	}

	/** @return the floor's highest top minus its lowest */
	private double inner(int x, int y, int z) {
		return grid.high(x, y, z) - grid.low(x, y, z);
	}

	/**
	 * @return whether a straight move from column (x, z) to the neighbouring column
	 *         (nx, nz) crosses free faces at every level from {@code from} to
	 *         {@code to}: the source's {@code exit} face, and the target's
	 *         {@code entry} face and the face ahead of the body ({@code exit}): a
	 *         body heading into an edge cell may turn there, but its momentum never
	 *         carries it into a leaf (which a tall step height would climb)
	 */
	private boolean crosses(int x, int z, int nx, int nz, int exit, int entry, int from, int to) {
		for (int level = from; level <= to; level++) {
			if ((grid.faces(x, level, z) & exit) != 0 || (grid.faces(nx, level, nz) & (entry | exit)) != 0) {
				return false;
			}
		}
		return true;
	}

	/**
	 * A diagonal step one level up: the feet rise from y to y+1 and the head
	 * reaches y+2, so both sides must be open (no door) from y to y+2, as must the
	 * block above the source head and the target feet and head; the rule is asked
	 * about the sides at y and y+1. Walked when the rise is within the step height,
	 * otherwise jumped.
	 */
	private void diagonalStepUp(int current, int x, int y, int z, int nx, int nz, double top) {
		int how = rise(1 + grid.low(nx, y, nz) - top, inner(nx, y, nz));
		if (how == NO_MOVE || grid.cell(x, y + 2, z) != Cell.OPEN || !clear(nx, y + 1, nz)
				|| !sidesOpen(x, z, nx, nz, y, y + 2) || !sidesAllowed(x, z, nx, nz, y, y + 1)) {
			return;
		}
		relax(current, nx, y + 1, nz, PathMove.STEP_UP,
				(how == WALKED ? DIAGONAL_COST : DIAGONAL_COST + (STEP_UP_COST - WALK_COST)) * scale);
	}

	/**
	 * A diagonal walk off an edge, landing up to {@link #MAX_DROP} blocks lower:
	 * the target column must be open (no door) from the landing feet up to y+1, and
	 * both sides open from the landing feet up to y+1; the rule is asked about the
	 * sides from the landing feet up to y, the edge and the levels fallen through.
	 */
	private void diagonalDrop(int current, int x, int y, int z, int nx, int nz) {
		if (!clear(nx, y, nz)) {
			return;
		}
		for (int drop = 1; drop <= MAX_DROP; drop++) {
			if (grid.cell(nx, y - drop, nz) != Cell.OPEN) {
				return;
			}
			if (grid.cell(nx, y - drop - 1, nz) == Cell.SOLID) {
				if (sidesOpen(x, z, nx, nz, y - drop, y + 1) && sidesAllowed(x, z, nx, nz, y - drop, y)
						&& fallAllowed(nx, y, nz, drop)) {
					relax(current, nx, y - drop, nz, PathMove.DROP,
							(DIAGONAL_COST + drop * DROP_COST_PER_BLOCK) * scale);
				}
				return;
			}
		}
	}

	/**
	 * The gap jumps from (x, y, z) along (dx, dz): over n gap columns, 1 to the
	 * search's widest gap, onto the first column after them. See the class Javadoc
	 * for what each column must hold.
	 */
	private void gapJumps(int current, int x, int y, int z, int dx, int dz) {
		if (!columnOpen(x, z, y, y + 2)) {
			return;
		}
		for (int n = 1; n <= maxGap; n++) {
			if (!columnOpen(x + n * dx, z + n * dz, y - 1, y + 2)) {
				return;
			}
			int lx = x + (n + 1) * dx;
			int lz = z + (n + 1) * dz;
			int ly = landing(lx, y, lz);
			if (ly == NO_LANDING || (ly > y && n > MAX_GAP_UP) || !columnOpen(lx, lz, ly, Math.max(y, ly) + 2)) {
				continue;
			}
			if (ly >= y && grid.low(lx, ly - 1, lz) > grid.high(x, y - 1, z) + EPSILON) {
				// The landing is higher, against the take-off floor, than the jump allows.
				continue;
			}
			if (ly < y && (!gapsOpen(x, z, dx, dz, n, ly, y - 2) || gapHasFloor(x, z, dx, dz, n, ly - 1))) {
				continue;
			}
			if (!gapsAllowed(x, z, dx, dz, n, Math.min(y, ly), y + 1) || !fallAllowed(lx, y, lz, y - ly)) {
				continue;
			}
			relax(current, lx, ly, lz, PathMove.GAP_JUMP, (n + 1) * gapCostPerBlock);
		}
	}

	/**
	 * @return the feet y of the only possible gap landing in the column (one level
	 *         up onto a solid block at y, or on the first solid floor below y
	 *         within {@link #MAX_DROP} blocks), or {@link #NO_LANDING}; whether the
	 *         column is open above it is left to the caller
	 */
	private int landing(int x, int y, int z) {
		if (grid.cell(x, y, z) == Cell.SOLID) {
			return y + 1;
		}
		for (int level = y - 1; level >= y - 1 - MAX_DROP; level--) {
			var cell = grid.cell(x, level, z);
			if (cell == Cell.SOLID) {
				return level + 1;
			}
			if (cell != Cell.OPEN) {
				return NO_LANDING;
			}
		}
		return NO_LANDING;
	}

	/**
	 * @return whether the column is {@link Cell#OPEN} at every level from
	 *         {@code from} to {@code to}
	 */
	private boolean columnOpen(int x, int z, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (grid.cell(x, level, z) != Cell.OPEN) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether the n gap columns after (x, z) along (dx, dz) are
	 *         {@link Cell#OPEN} at every level from {@code from} to {@code to}
	 */
	private boolean gapsOpen(int x, int z, int dx, int dz, int n, int from, int to) {
		for (int k = 1; k <= n; k++) {
			if (!columnOpen(x + k * dx, z + k * dz, from, to)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether one of the n gap columns after (x, z) along (dx, dz) has a
	 *         {@link Cell#SOLID} floor at {@code level}: a body could stand in it
	 *         at the landing level, so walking off the edge drops there and there
	 *         is no gap to jump
	 */
	private boolean gapHasFloor(int x, int z, int dx, int dz, int n, int level) {
		for (int k = 1; k <= n; k++) {
			if (grid.cell(x + k * dx, level, z + k * dz) == Cell.SOLID) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @return whether the rule allows the n gap columns after (x, z) along (dx, dz)
	 *         at every feet level from {@code from} to {@code to}
	 */
	private boolean gapsAllowed(int x, int z, int dx, int dz, int n, int from, int to) {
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
	 * @return whether both side columns of the diagonal from (x, z) to (nx, nz) are
	 *         {@link Cell#OPEN} at every level from {@code from} to {@code to}
	 */
	private boolean sidesOpen(int x, int z, int nx, int nz, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (grid.cell(nx, level, z) != Cell.OPEN || grid.cell(x, level, nz) != Cell.OPEN) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether the rule allows both side columns of the diagonal from (x, z)
	 *         to (nx, nz) at every feet level from {@code from} to {@code to}
	 */
	private boolean sidesAllowed(int x, int z, int nx, int nz, int from, int to) {
		for (int level = from; level <= to; level++) {
			if (!allowed(nx, level, z) || !allowed(x, level, nz)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether the rule allows the edge column and every level a drop falls
	 *         through, above its landing (the landing is checked by relax)
	 */
	private boolean fallAllowed(int x, int y, int z, int drop) {
		for (int level = 0; level < drop; level++) {
			if (!allowed(x, y - level, z)) {
				return false;
			}
		}
		return true;
	}

	/** @return whether a body fits there, feet and head, with no door. */
	private boolean clear(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.OPEN && grid.cell(x, y + 1, z) == Cell.OPEN;
	}

	private boolean standable(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.SOLID && grid.cell(x, y, z).passable()
				&& grid.cell(x, y + 1, z).passable();
	}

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

	private void relax(int current, int x, int y, int z, PathMove how, double cost) {
		int id = idOf(x, y, z);
		if ((flags[id] & CLOSED) != 0 || !allowed(id)) {
			return;
		}
		double candidate = g[current] + cost + extra[id];
		if (candidate < g[id]) {
			g[id] = candidate;
			f[id] = candidate + h[id];
			parent[id] = current;
			move[id] = (byte) how.ordinal();
			if (heapIndex[id] < 0) {
				push(id);
			} else {
				siftUp(heapIndex[id]);
			}
		}
	}

	private double distanceSquared(int id) {
		double dx = xs[id] - gx;
		double dy = ys[id] - gy;
		double dz = zs[id] - gz;
		return dx * dx + dy * dy + dz * dz;
	}

	/**
	 * Octile distance on the horizontal plane, at the cheapest cost per block: no
	 * move costs less.
	 */
	private double heuristic(int x, int z) {
		int dx = Math.abs(x - gx);
		int dz = Math.abs(z - gz);
		return (Math.max(dx, dz) + OCTILE * Math.min(dx, dz)) * cheapest;
	}

	private Result path(int last, boolean reached, int expanded) {
		int length = 0;
		for (int id = last; id >= 0; id = parent[id]) {
			length++;
		}
		var px = new int[length];
		var py = new int[length];
		var pz = new int[length];
		var moves = new PathMove[length];
		int i = length;
		for (int id = last; id >= 0; id = parent[id]) {
			i--;
			px[i] = xs[id];
			py[i] = ys[id];
			pz[i] = zs[id];
			moves[i] = MOVES[move[id]];
		}
		return new Result(px, py, pz, moves, reached, expanded, g[last]);
	}

	// Nodes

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
		if (heapSize > 0) {
			heap[0] = heap[heapSize];
			heapIndex[heap[0]] = 0;
			siftDown(0);
		}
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

	private void siftDown(int index) {
		int id = heap[index];
		while (true) {
			int child = 2 * index + 1;
			if (child >= heapSize) {
				break;
			}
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
	}

	/**
	 * The grid as the rule's {@link PathRule#passage} overrides it, every block
	 * read once and cached for the search, so a pure rule is asked at most once per
	 * block. A cell is cached packed: its ordinal, its faces, and its floor's low
	 * and high tops and lowest bottom in 1/64 of a block. {@link Passage#OPEN}
	 * reads as an open cell with no face, {@link Passage#FLOOR} as a full block
	 * (bottom 0).
	 */
	private static final class PassageGrid implements CellGrid {

		private static final Cell[] CELLS = Cell.values();

		private static final int FULL = pack(Cell.SOLID, 0, 1, 1, 0);

		private static final int OPEN = pack(Cell.OPEN, 0, 1, 1, 0);

		private static final int BLOCKED = pack(Cell.BLOCKED, 0, 1, 1, 0);

		/** The packed cell's climbable flag: a block the body slides down. */
		private static final int CLIMBABLE = 1 << 28;

		private final CellGrid grid;

		private final BlockView view;

		private final PathRule rule;

		private final IdTable cache = new IdTable();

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
				case SOLID -> pack(cell, 0, grid.low(x, y, z), grid.high(x, y, z), grid.bottom(x, y, z));
				case DOOR, EDGE -> pack(cell, grid.faces(x, y, z), 1, 1, 0);
				default -> pack(cell, 0, 1, 1, 0);
			};
			// Climbable only where the rule leaves the block's own reading standing; an
			// override (OPEN, FLOOR, BLOCKED) returned above is never a ladder.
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
