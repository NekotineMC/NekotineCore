package fr.nekotine.core.navigation;

import fr.nekotine.core.navigation.physics.BlockModel;
import fr.nekotine.core.navigation.physics.BlockModel.Kind;
import fr.nekotine.core.navigation.physics.BlockModel.Reading;
import java.util.Arrays;

/**
 * A straight line a {@link PathWalker} may take from its body to a later path
 * point, checked against the blocks: the body's box, widened by
 * {@link PathWalker#LINE_MARGIN}, swept along it, stays over floor with open
 * feet and head, climbing one level at a time. Immutable; built by
 * {@link #check}.
 *
 * <p>
 * Positions along the line are distances from its start, in blocks,
 * horizontally. A column is swept from the first to the last such distance at
 * which the widened box overlaps it. Each swept column has one level: its floor
 * one block below, its feet and head blocks {@link Kind#OPEN} (a door or an
 * edge cell is not). The line's level starts at the body's and rises by one at
 * each rise: the first distance at which the box overlaps a column of a higher
 * level. At every distance the box overlaps a column of the line's level there
 * (the body stands on it), and over every column the body passes above its
 * level (after a rise, or within {@link #RISE_REACH} of one, where it may
 * jump), the blocks up to the body's head are open and the rule allows each
 * feet level it crosses.
 *
 * <p>
 * Floors may be partial ({@link Reading#low()}, {@link Reading#high()}): the
 * floors of one level's columns spread at most the body's step height (from the
 * lowest low top to the highest high top), and a rise lifts the body from the
 * lowest high top of a level to the highest low top of the next, plus one
 * block: walked within the step height, jumped up to
 * {@link BlockModel#JUMP_RISE}, refused above it.
 */
final class PathLine {

	/** Half the body's width plus a margin: the swept box's half-width. */
	static final double HALF_WIDTH = BlockModel.BODY_HALF_WIDTH + PathWalker.LINE_MARGIN;

	/**
	 * The furthest before a rise, along the line, the body may jump it, in blocks.
	 */
	static final double RISE_REACH = Math.max(PathWalker.RISE_REACH, PathWalker.SPRINT_RISE_REACH);

	/** Lines shorter than this are not worth taking, in blocks. */
	private static final double MIN_LENGTH = 0.5;

	private static final double EPSILON = 1e-6;

	/** What the line reads: blocks (overrides applied) and the caller's rule. */
	interface Blocks {

		/**
		 * @return what the block is to the body, with its floor tops (low and high) for
		 *         a {@link Kind#FLOOR}
		 */
		Reading read(int x, int y, int z);

		/** @return whether the body's feet may be in that block */
		boolean allows(int x, int y, int z);

		/** @return the rule's extra cost for the body's feet in that block */
		double cost(int x, int y, int z);

		/** @return whether that feet position is one of the path points replaced */
		boolean pathPoint(int x, int y, int z);
	}

	private final int end;

	private final double ax;

	private final double az;

	private final double ux;

	private final double uz;

	private final double length;

	private final int fromLevel;

	/**
	 * Distance of each rise: the line's level is {@code fromLevel + k + 1} past
	 * {@code rises[k]}.
	 */
	private final double[] rises;

	/** Whether the body jumps each rise, rather than walking up it. */
	private final boolean[] jumped;

	private final int[] columnXs;

	private final int[] columnZs;

	private final int[] columnLevels;

	private final double[] enters;

	private final double[] exits;

	private final double stepHeight;

	private PathLine(int end, double ax, double az, double ux, double uz, double length, int fromLevel, double[] rises,
			boolean[] jumped, int[] columnXs, int[] columnZs, int[] columnLevels, double[] enters, double[] exits,
			double stepHeight) {
		this.end = end;
		this.ax = ax;
		this.az = az;
		this.ux = ux;
		this.uz = uz;
		this.length = length;
		this.fromLevel = fromLevel;
		this.rises = rises;
		this.jumped = jumped;
		this.columnXs = columnXs;
		this.columnZs = columnZs;
		this.columnLevels = columnLevels;
		this.enters = enters;
		this.exits = exits;
		this.stepHeight = stepHeight;
	}

	/**
	 * @param ax
	 *            the body's x
	 * @param az
	 *            the body's z
	 * @param fromLevel
	 *            the body's feet level, on the ground
	 * @param end
	 *            the index of the path point the line goes to
	 * @param stepHeight
	 *            how high the body walks up without jumping, in blocks
	 * @return the line from the body to the centre of feet block
	 *         ({@code px, py, pz}), or {@code null} if the blocks or the rule
	 *         refuse it
	 */
	static PathLine check(Blocks blocks, double ax, double az, int fromLevel, int end, int px, int py, int pz,
			double stepHeight) {
		double bx = px + 0.5;
		double bz = pz + 0.5;
		double length = Math.hypot(bx - ax, bz - az);
		if (length < MIN_LENGTH || py < fromLevel) {
			return null;
		}
		double ux = (bx - ax) / length;
		double uz = (bz - az) / length;
		int minX = (int) Math.floor(Math.min(ax, bx) - HALF_WIDTH);
		int maxX = (int) Math.floor(Math.max(ax, bx) + HALF_WIDTH);
		int minZ = (int) Math.floor(Math.min(az, bz) - HALF_WIDTH);
		int maxZ = (int) Math.floor(Math.max(az, bz) + HALF_WIDTH);
		int capacity = (maxX - minX + 1) * (maxZ - minZ + 1);
		var xs = new int[capacity];
		var zs = new int[capacity];
		var levels = new int[capacity];
		var lows = new double[capacity];
		var highs = new double[capacity];
		var enters = new double[capacity];
		var exits = new double[capacity];
		int count = 0;
		for (int x = minX; x <= maxX; x++) {
			double[] alongX = sweep(x, ax, ux);
			if (alongX == null) {
				continue;
			}
			for (int z = minZ; z <= maxZ; z++) {
				double[] alongZ = sweep(z, az, uz);
				if (alongZ == null) {
					continue;
				}
				double enter = Math.max(0, Math.max(alongX[0], alongZ[0]));
				double exit = Math.min(length, Math.min(alongX[1], alongZ[1]));
				if (exit - enter <= EPSILON) {
					continue;
				}
				int level = level(blocks, x, z, fromLevel, py);
				if (level == Integer.MIN_VALUE || !blocks.allows(x, level, z)) {
					return null;
				}
				double cost = blocks.cost(x, level, z);
				if (!(cost == 0) && !blocks.pathPoint(x, level, z)) {
					return null;
				}
				var floor = blocks.read(x, level - 1, z);
				xs[count] = x;
				zs[count] = z;
				levels[count] = level;
				lows[count] = floor.low();
				highs[count] = floor.high();
				enters[count] = enter;
				exits[count] = exit;
				count++;
			}
		}
		// Rises: where the box first overlaps a column of each higher level.
		var rises = new double[py - fromLevel];
		Arrays.fill(rises, Double.POSITIVE_INFINITY);
		for (int i = 0; i < count; i++) {
			for (int k = 0; k < levels[i] - fromLevel; k++) {
				rises[k] = Math.min(rises[k], enters[i]);
			}
		}
		for (int k = 0; k < rises.length; k++) {
			// One level at a time: a level with no column is a 2-block rise.
			if (rises[k] == Double.POSITIVE_INFINITY || (k > 0 && rises[k] <= rises[k - 1] + EPSILON)) {
				return null;
			}
		}
		var jumped = riseKinds(levels, lows, highs, count, fromLevel, rises.length, stepHeight);
		if (jumped == null) {
			return null;
		}
		// Support: at every distance, a column of the line's level under the box.
		for (int k = 0; k <= rises.length; k++) {
			double from = k == 0 ? 0 : rises[k - 1];
			double to = k == rises.length ? length : rises[k];
			if (!covered(levels, enters, exits, count, fromLevel + k, from, to)) {
				return null;
			}
		}
		var line = new PathLine(end, ax, az, ux, uz, length, fromLevel, rises, jumped, Arrays.copyOf(xs, count),
				Arrays.copyOf(zs, count), Arrays.copyOf(levels, count), Arrays.copyOf(enters, count),
				Arrays.copyOf(exits, count), stepHeight);
		// Headroom over the columns the body passes above their level, and the rule
		// at each feet level it crosses there.
		for (int i = 0; i < count; i++) {
			int highest = line.levelAt(Math.min(exits[i] + RISE_REACH, length));
			for (int y = levels[i] + 1; y <= highest; y++) {
				if (blocks.read(xs[i], y + 1, zs[i]).kind() != Kind.OPEN || !blocks.allows(xs[i], y, zs[i])) {
					return null;
				}
			}
		}
		return line;
	}

	/**
	 * @return whether the body jumps each rise, or {@code null} when a level's
	 *         floors spread more than the step height or a rise is higher than a
	 *         jump
	 */
	private static boolean[] riseKinds(int[] levels, double[] lows, double[] highs, int count, int fromLevel,
			int riseCount, double stepHeight) {
		var jumped = new boolean[riseCount];
		double lowestHigh = 0;
		for (int k = 0; k <= riseCount; k++) {
			int level = fromLevel + k;
			double minLow = Double.POSITIVE_INFINITY;
			double maxLow = Double.NEGATIVE_INFINITY;
			double minHigh = Double.POSITIVE_INFINITY;
			double maxHigh = Double.NEGATIVE_INFINITY;
			for (int i = 0; i < count; i++) {
				if (levels[i] == level) {
					minLow = Math.min(minLow, lows[i]);
					maxLow = Math.max(maxLow, lows[i]);
					minHigh = Math.min(minHigh, highs[i]);
					maxHigh = Math.max(maxHigh, highs[i]);
				}
			}
			if (maxHigh - minLow > stepHeight + EPSILON) {
				return null;
			}
			if (k > 0) {
				double rise = 1 + maxLow - lowestHigh;
				if (rise > BlockModel.JUMP_RISE + EPSILON) {
					return null;
				}
				jumped[k - 1] = rise > stepHeight + EPSILON;
			}
			lowestHigh = minHigh;
		}
		return jumped;
	}

	/**
	 * @return the distances along a line from {@code a} in direction {@code u} over
	 *         which the box overlaps cell {@code cell} on that axis, {@code null}
	 *         for none
	 */
	private static double[] sweep(int cell, double a, double u) {
		double centre = cell + 0.5;
		double reach = 0.5 + HALF_WIDTH;
		if (Math.abs(u) < 1e-12) {
			return Math.abs(a - centre) < reach - EPSILON
					? new double[]{Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}
					: null;
		}
		double t1 = (centre - reach - a) / u;
		double t2 = (centre + reach - a) / u;
		return new double[]{Math.min(t1, t2), Math.max(t1, t2)};
	}

	/**
	 * @return the column's level: the one in {@code [from, to]} with a floor below
	 *         and its feet and head blocks open, or {@link Integer#MIN_VALUE}
	 */
	private static int level(Blocks blocks, int x, int z, int from, int to) {
		var below = blocks.read(x, from - 1, z).kind();
		var feet = blocks.read(x, from, z).kind();
		for (int y = from; y <= to; y++) {
			var head = blocks.read(x, y + 1, z).kind();
			if (below == Kind.FLOOR && feet == Kind.OPEN && head == Kind.OPEN) {
				return y;
			}
			below = feet;
			feet = head;
		}
		return Integer.MIN_VALUE;
	}

	/** Whether columns of {@code level} cover {@code [from, to]}. */
	private static boolean covered(int[] levels, double[] enters, double[] exits, int count, int level, double from,
			double to) {
		var spans = new double[count][];
		int n = 0;
		for (int i = 0; i < count; i++) {
			if (levels[i] == level && exits[i] > from && enters[i] < to) {
				spans[n++] = new double[]{enters[i], exits[i]};
			}
		}
		Arrays.sort(spans, 0, n, (a, b) -> Double.compare(a[0], b[0]));
		double reached = from;
		for (int i = 0; i < n && reached < to - EPSILON; i++) {
			if (spans[i][0] > reached + EPSILON) {
				return false;
			}
			reached = Math.max(reached, spans[i][1]);
		}
		return reached >= to - EPSILON;
	}

	/** @return the index of the path point the line goes to */
	int end() {
		return end;
	}

	/** @return the line's level at its start */
	int fromLevel() {
		return fromLevel;
	}

	/** @return the line's level at its end */
	int toLevel() {
		return fromLevel + rises.length;
	}

	/** @return the step height its jumps were chosen for */
	double stepHeight() {
		return stepHeight;
	}

	/** @return the line's length, horizontally */
	double length() {
		return length;
	}

	/** @return how far along the line the position projects, unclamped */
	double along(double x, double z) {
		return (x - ax) * ux + (z - az) * uz;
	}

	/** @return the horizontal distance from the position to the segment */
	double offset(double x, double z) {
		double s = Math.clamp(along(x, z), 0, length);
		return Math.hypot(x - (ax + ux * s), z - (az + uz * s));
	}

	/** @return the line's level at distance {@code s}: past every rise before it */
	int levelAt(double s) {
		int level = fromLevel;
		for (double rise : rises) {
			if (rise < s) {
				level++;
			}
		}
		return level;
	}

	/**
	 * @return whether a body on the ground at {@code level}, at distance {@code s},
	 *         is on the line's level there: that level, or the one below while it
	 *         walks up a rise it does not jump
	 */
	boolean onLevel(int level, double s) {
		int at = levelAt(s);
		if (level == at) {
			return true;
		}
		int k = level - fromLevel;
		return level == at - 1 && k >= 0 && k < rises.length && !jumped[k];
	}

	/**
	 * @return whether a rise the body jumps, at or above {@code level}, starts
	 *         before distance {@code s}
	 */
	boolean jumpsBefore(int level, double s) {
		for (int k = Math.max(0, level - fromLevel); k < rises.length; k++) {
			if (jumped[k] && rises[k] < s) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @return whether rise {@code k}, from level {@code fromLevel + k}, is jumped
	 *         rather than walked
	 */
	boolean jumped(int k) {
		return jumped[k];
	}

	/**
	 * @return the distance of the first rise the body jumps after the start of
	 *         {@code level}'s stretch, or the line's length: walked rises do not
	 *         end a stretch
	 */
	double stretchEnd(int level) {
		for (int k = Math.max(0, level - fromLevel); k < rises.length; k++) {
			if (jumped[k]) {
				return rises[k];
			}
		}
		return length;
	}

	/** @return the number of swept columns */
	int columns() {
		return columnXs.length;
	}

	int columnX(int i) {
		return columnXs[i];
	}

	int columnZ(int i) {
		return columnZs[i];
	}

	/** @return the level of column {@code i} */
	int columnLevel(int i) {
		return columnLevels[i];
	}

	/** @return where the box starts overlapping column {@code i} */
	double enter(int i) {
		return enters[i];
	}

	/** @return where the box stops overlapping column {@code i} */
	double exit(int i) {
		return exits[i];
	}
}
