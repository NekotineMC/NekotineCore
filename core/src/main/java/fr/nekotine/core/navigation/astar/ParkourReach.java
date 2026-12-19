package fr.nekotine.core.navigation.astar;

/**
 * How far a body's parkour hop carries, and where its arc may come down (Story
 * 7.16). One law, read twice: {@code AStarSearch} asks it of the landing it is
 * offered, and {@link fr.nekotine.core.navigation.PathWalker} asks it of the
 * same hop at the pace its body walks now, from what the search recorded of it.
 * The search and the walk are then the same question at two speeds, which is
 * what keeps a walker from flying a leap it was told to refuse, or refusing one
 * it was searched to make.
 *
 * <p>
 * A jump's arc is its rise to the apex and its fall from it to the landing's
 * lip, both of them square-root ticks, so the flight covers {@link #REACH}
 * scaled by {@code (√apex + √(apex - shelf)) / (2√APEX)}: a lower apex carries
 * less, and a landing raised over the floor the jump leaves takes its rise off
 * the fall (Story 7.16's "R" refit, measured by {@code ParkourReachIT}). A
 * body's box has its own half-width in the take-off's block and half a block of
 * the cell to cross before it lands, so the hop is charged {@link #TOUCH} less
 * than the distance between the two cells' centres — unless its line rubs an
 * obstacle's face, which costs the offset entire (see {@link #charged}).
 *
 * <p>
 * The numbers are measured on a real bot, not modelled: see Story 7.16's
 * {@code measure-7-16-move-times.md} and the {@code ParkourReachIT} rows that
 * re-measure them.
 */
public final class ParkourReach {

	/**
	 * How far above the floor it leaves a jump's apex rises, in blocks: measured at
	 * both paces by {@code ParkourReachIT}, and the same for a straight, diagonal
	 * or climb take-off.
	 */
	public static final double APEX = 1.25;

	/**
	 * How far a jump at that apex carries, in blocks, from the centre of the
	 * take-off's cell to the point a body's box meets the landing
	 * ({@code ParkourReachIT}: a sprinting jump lands 3 columns out, falls at 4). A
	 * capped apex or a landing raised over the floor shrinks it, as {@link #carry}
	 * reads.
	 */
	public static final double REACH = 3.34;

	/**
	 * The same reach of a walking body's jump, in blocks, shrunk the same way:
	 * {@code ParkourReachIT}'s walking runs leapt 1 column past the take-off's edge
	 * and fell in the next.
	 */
	public static final double WALK_REACH = 1.85;

	/**
	 * How far a capped apex brings the feet below the ceiling that caps it, in
	 * blocks: the body's own height, which is all a jump has to pass under a
	 * ceiling with ({@code ParkourReachIT}: a block 2 above the feet capped the
	 * apex at 0.20, a slab over a body standing on a bottom slab, 0.70: both are
	 * the ceiling's bottom minus exactly this).
	 */
	public static final double BODY = 1.8;

	/**
	 * How far below its apex a parkour landing's top stays, in blocks: a body lands
	 * going down, and a landing at the apex's own height is brushed, not cleared
	 * ({@code ParkourReachIT}: both landed head-hitters cleared their landing by
	 * exactly this much, and one a hair higher fell short of it).
	 */
	public static final double LANDING_MARGIN = 0.2;

	/**
	 * How far past a landing cell's near face a body's box must reach to stand on
	 * it, in blocks: its own half-width. A jump that gets that far has landed,
	 * however little of the floor holds it.
	 */
	public static final double EDGE = BlockModel.BODY_HALF_WIDTH;

	/**
	 * How far short of a hop's cell-centre distance its landing is, in blocks: half
	 * a block to the take-off's edge plus {@link #EDGE} for the body's box to stand
	 * on the landing's near face.
	 */
	public static final double TOUCH = 0.5 + EDGE;

	/**
	 * How thick the plate of an open trapdoor or iron door stands against its
	 * cell's face, in blocks: 3/16 of the cell ({@code BlockModel}'s
	 * {@link BlockModel.Kind#EDGE} footprint, confirmed by {@code ParkourReachIT}'s
	 * W5M collision reads).
	 */
	public static final double PLATE = 0.1875;

	/**
	 * How far a plate standing on the take-off cell's near edge pulls the body's
	 * leaving point back from where a full block leaves it, in blocks: a full block
	 * carries the box to {@link #EDGE} past its far face, a near-edge plate only to
	 * its panel's far side plus that margin, {@code 1 - PLATE} earlier
	 * ({@code ParkourReachIT}'s W5M runs: near take-off centres 0.38 to 0.49 in the
	 * cell, full blocks and far plates 1.23 to 1.3, the far plate's tenth inside
	 * the law's margin and so kept whole). A far or side plate therefore charge
	 * nothing more and shift the walker's seam no earlier (Story 7.16's review,
	 * W5).
	 */
	public static final double NEAR_TAKE_OFF_BACK = 1 - PLATE;

	/**
	 * A hop's take-off floor, as {@code AStarSearch} reads the plate of a leaf and
	 * records it in the hint for {@code PathWalker} (Story 7.16's review, W5).
	 */
	public static final int TAKE_OFF_BLOCK = 0;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_FAR_PLATE = 1;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_NEAR_PLATE = 2;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_SIDE_PLATE = 3;

	private static final double EPSILON = 1e-6;

	private ParkourReach() {
	}

	/**
	 * @param travel
	 *            the hop's distance between the take-off's cell centre and the
	 *            point the body comes down at (the landing's centre, plus what
	 *            {@link #bandOffset} adds for a post band)
	 * @param rubs
	 *            whether the line rubs an obstacle's face, which is charged entire
	 * @return how far the body's box must fly for the hop to land
	 */
	public static double charged(double travel, boolean rubs) {
		return rubs ? travel : travel - TOUCH;
	}

	/**
	 * @param band
	 *            a post landing's band along the axis the hop travels
	 * @param d
	 *            the hop's direction on that axis
	 * @return what to add to a hop's cell offset to measure its reach to the band
	 *         instead of the cell's centre: how far past the cell's near face the
	 *         body's centre has to come, plus the half width this class takes back
	 *         off
	 */
	static double bandOffset(double[] band, int d) {
		return (d > 0 ? band[0] : 1 - band[1]) + EDGE;
	}

	/**
	 * @param takeOff
	 *            the hop's take-off floor, one of {@link #TAKE_OFF_BLOCK},
	 *            {@link #TAKE_OFF_FAR_PLATE}, {@link #TAKE_OFF_NEAR_PLATE} or
	 *            {@link #TAKE_OFF_SIDE_PLATE}
	 * @return how much more the flight must carry, and so how much earlier the
	 *         walker must leave, because the body stood on a leaf's plate: the near
	 *         plate's {@link #NEAR_TAKE_OFF_BACK}, nothing for the others (Story
	 *         7.16's review, W5)
	 */
	public static double takeOffBack(int takeOff) {
		return takeOff == TAKE_OFF_NEAR_PLATE ? NEAR_TAKE_OFF_BACK : 0;
	}

	/**
	 * @param lip
	 *            the world y of the top of the landing's floor
	 * @param floor
	 *            the world y of the top of the floor the jump leaves
	 * @return how far of its fall to the apex the landing takes back off the
	 *         flight: a landing raised over the floor is reached before the arc is
	 *         done falling, and one below it, or an apex a ceiling cut shorter than
	 *         the rise, has nothing to take off
	 */
	static double shelf(double apex, double lip, double floor) {
		return Math.min(apex, Math.max(0, lip - floor));
	}

	/**
	 * @param paceReach
	 *            how far a jump at that apex carries: {@link #REACH} or
	 *            {@link #WALK_REACH}
	 * @param apex
	 *            how far above the floor the arc rises, which a ceiling caps
	 * @param shelf
	 *            how far of the fall the landing takes off it, {@link #shelf}
	 * @return how far the body's box flies before it comes down
	 */
	static double carry(double paceReach, double apex, double shelf) {
		return paceReach * (Math.sqrt(apex) + Math.sqrt(apex - shelf)) / (2 * Math.sqrt(APEX));
	}

	/**
	 * Whether a jump of this arc covers a hop's charged offset.
	 *
	 * @param paceReach
	 *            the pace's carry at its full apex, {@link #REACH} or
	 *            {@link #WALK_REACH}
	 * @param apex
	 *            the hop's apex, which a ceiling caps
	 * @param shelf
	 *            how far the landing's rise takes off the arc's fall, {@code 0} for
	 *            the walk's replay, whose body reads no lip: the search measured
	 *            the landing it offered, and a hop it reached at this pace's carry
	 *            is one this pace makes
	 * @param charged
	 *            the distance the body must fly, {@link #charged}
	 * @return whether the arc reaches that far
	 */
	public static boolean reaches(double paceReach, double apex, double shelf, double charged) {
		return charged <= carry(paceReach, apex, shelf) + EPSILON;
	}

	/**
	 * Whether the arc lets the body stand on the landing rather than brush its
	 * edge: a landing at the apex's own height is hit on the way up, not landed on.
	 *
	 * @param apex
	 *            the hop's apex over the floor it leaves
	 * @param lip
	 *            the world y of the top of the landing's floor
	 * @param floor
	 *            the world y of the top of the floor the jump leaves
	 * @return whether the landing's top stays {@link #LANDING_MARGIN} below the
	 *         apex
	 */
	static boolean lands(double apex, double lip, double floor) {
		return lip <= floor + apex - LANDING_MARGIN + EPSILON;
	}
}
