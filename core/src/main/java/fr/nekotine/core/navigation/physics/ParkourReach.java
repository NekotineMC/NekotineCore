package fr.nekotine.core.navigation.physics;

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
 * obstacle's face, which costs the offset entire (see {@link #charged}). A leap
 * whose take-off is a climbable column is judged apart: no floor springs it,
 * and its own carry is {@link #CLIMB_EXIT_REACH} rather than {@link #REACH},
 * with what it falls past the rung credited back the way
 * {@link #climbExitCarry} reads it.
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
	 * How far a leap taken off a hung rung carries at the sprinting paces, in the
	 * same blocks from the take-off column's centre as {@link #REACH}: Story 7.16's
	 * CLM suite ({@code ParkourReachIT}'s {@code hang-*} rows) drove the climb jump
	 * the way {@code PathWalker} takes it — hanging on the rung, the jump pressed
	 * with no run at all behind it — and read the flight off the arc: 1.59 of these
	 * blocks on a ladder and 1.68 on a vine (a vine's bot hangs 0.2 proud of the
	 * centre, so it reads a hair past the ladder's), where the free jump the same
	 * suite measures carries {@link #REACH}. The clamp a climbable block puts on
	 * the speed before the press costs a hung leap about half of it, and the
	 * constant has no room elsewhere: those rows landed a gap of 1 (which charges
	 * {@link #charged}) at the rung's own height and lower, and their gap of 2
	 * landed only two blocks down — so the reach must exceed the 1.68 that 2.2
	 * needs of {@link #climbExitCarry}'s deepest credit, and stay under the 1.88
	 * that same 2.2 would have to stay under to refuse a fall of one. 1.75 sits
	 * mid-window, a touch past the vine's floor, which is the row that has to land.
	 */
	public static final double CLIMB_EXIT_REACH = 1.75;

	/**
	 * The same leap off a rung at a walking body's pace, in the blocks of
	 * {@link #WALK_REACH}: the {@code hang-*} rows' walked floors are 1.43 on the
	 * ladder and 1.46 on the vine, against the free walk jump's 1.85. The window is
	 * shut at the top here — the suite fell in on <em>every</em> walked row two
	 * columns out, two blocks down among them, so this reach stays under the 1.68
	 * its sprinted pair needs for that very credit — and open at the bottom the
	 * same way, above the 1.2 a gap of 1 charges, which walked bodies landed at the
	 * rung's own height. 1.55, a hand's width past the measured floors, keeps both
	 * readings: which is how the table's one landed two-column row stays
	 * {@link #CLIMB_EXIT_REACH}'s alone.
	 */
	public static final double CLIMB_EXIT_WALK_REACH = 1.55;

	/**
	 * How far below its rung a climb exit's fall is credited with lengthening the
	 * flight, in blocks: the deepest drop the {@code hang-*} rows measured, and the
	 * only one that carried a landing two columns out. Past it nothing is credited:
	 * the suite never leapt a fall that was longer, and its gap-3 rows fell in
	 * whatever the drop under them.
	 */
	public static final double CLIMB_EXIT_MAX_DROP = 2;

	/**
	 * How much of a straight stretch has to be left to sprint-jump along it, in
	 * blocks: one sprint-jump (about 3.7 to 4 blocks, measured on a bot in
	 * {@code PathWalkerIT}) plus a stride to settle.
	 * {@link fr.nekotine.core.navigation.PathWalker} jumps while this much is left,
	 * and the search costs a stretch as sprint-jumped from the same length on.
	 */
	public static final double SPRINT_JUMP_REACH = 5.0;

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
	 * What a hop leaves from, as {@link fr.nekotine.core.navigation.Hop#takeOff}
	 * says it: a block, or the plate of an open trapdoor or iron door by the edge
	 * of its cell it stands on.
	 */
	public static final int TAKE_OFF_BLOCK = 0;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_FAR_PLATE = 1;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_NEAR_PLATE = 2;

	/** @see #TAKE_OFF_BLOCK */
	public static final int TAKE_OFF_SIDE_PLATE = 3;

	/**
	 * How far past the centre of its take-off cell a walking body actually lets go
	 * of the ground, in blocks: the seam {@code PathWalker} presses jump at. The
	 * reach law charges a hop from the cell's centre, so the box already carries
	 * this much of the flight over the take-off's own ground before the arc begins,
	 * and a body flying a capped arc onto a raised lip cannot spend it twice.
	 */
	public static final double GAP_TAKEOFF = 0.3;

	/**
	 * How far past the far edge of its band the brake of a FASTEST hop onto a plate
	 * nailed near carries any tick of the flight and its settle, at most, in
	 * blocks: Story 7.23's M1 rows (the {@code near-*} suite of
	 * {@code ParkourReachIT}: diagonal and straight-gap hops onto a west-facing
	 * trapdoor panel whose band runs 0.5625..1.25 about its aim 0.90625, capped and
	 * open, off a full block and a moss carpet, the phases swept as far as this
	 * course drives the press, three rounds each). It is the deepest come-down
	 * measured with an aligned run-up at which the body still stood: 0.0471 past
	 * the band's far edge, rounded here — all four diagonal families reach the same
	 * tick, 0.5154, in their deepest phase, and there the body's box overlaps the
	 * panel's edge by 0.0029: the panel spans 0.8125..1 of the cell and the server
	 * holds a box that merely touches it, whatever {@code BlockModel}'s grip
	 * demands, and a thousandth further west it would stand on nothing. The line-up
	 * then walked it back east onto the plate. No tick of no flight rode past this
	 * bound, and none of the 420 hops fell: the brake, not the arc, ended every
	 * flight on the panel, never on the floor.
	 *
	 * <p>
	 * These rows ran their approach along the hop's own line, and the law holds of
	 * that alignment only: a body entering across the plate's thin axis carries
	 * further. Story 7.23's W1 hedge trace is that case: the body reaches the
	 * carpet moving west from its previous step (ticks 8-10 move (−0.238, −0.116),
	 * (−0.241, −0.126), (−0.230, −0.149) a tick, about 27° off west) while the
	 * hop's line to the aim (185.906, 102.5) runs about 59° off west, so it crosses
	 * the plate's thin axis at ~0.23 a tick, nearly twice an aligned run-up's. The
	 * brake presses backward along the line to the aim (yaw 149.3 at tick 11), so
	 * only about half of it works across the plate: x bleeds −0.123, −0.099,
	 * −0.077, and the body comes down 0.074 past the band.
	 */
	public static final double NEAR_LAND_CARRY = 0.05;

	/**
	 * How far short of its aim that hop can come down, in blocks: M1 measured
	 * 0.03375 (the open straight off a block, whose come-down rides the band's near
	 * side at up to 0.94), rounded here. Note what the rows say of a hedge roof
	 * like the capped ones: it clipped the arc — apex feet pinned at 0.95/1.0125 of
	 * room against the open rows' free 1.25 — and moved the come-down only a
	 * hundredth on the diagonal, up to 0.03 on the straight; no hop it capped fell
	 * off its plate either. A roof is not what drops a near hop.
	 */
	public static final double NEAR_LAND_SHORT = 0.05;

	/**
	 * What a hop off a floor is charged more to land on a leaf whose panel stands
	 * on the landing cell's far edge, in blocks. It is a fitted charge, not the
	 * extra way, which is {@code 1 - PLATE}: {@link #REACH} and {@link #WALK_REACH}
	 * are set below what a body flies, and this is what is left to charge. Every
	 * charged far row of {@code ParkourReachIT.measureFarPlateLandings} is
	 * separated by any charge above 0.534 and up to 0.65. A leap off a rung is
	 * charged {@link #CLIMB_FAR_LAND}.
	 */
	public static final double FAR_LAND = 0.6;

	/**
	 * The same for a leap off a rung, at every level, in blocks: the climb exit's
	 * reaches have no slack over what a hung body flies, and that suite's rung rows
	 * miss the panel by millimetres one level down at a sprint and two down at a
	 * walk. Each of those rows is one trajectory. They allow any charge above 0.849
	 * and up to 1.086, apart from the walked leap three levels down, which lands
	 * and is refused: {@link #climbExitCarry} credits {@link #CLIMB_EXIT_MAX_DROP}
	 * levels of fall at most.
	 */
	public static final double CLIMB_FAR_LAND = 0.9;

	private static final double EPSILON = 1e-6;

	private ParkourReach() {
	}

	/**
	 * @param travel
	 *            the hop's distance between the take-off's cell centre and the
	 *            point the body comes down at (the landing's centre, plus what
	 *            {@link #bandOffset} adds for a post band, or {@link #FAR_LAND} for
	 *            a leaf's far edge)
	 * @param rubs
	 *            whether the line rubs an obstacle's face, which is charged entire
	 * @return how far the body's box must fly for the hop to land
	 */
	public static double charged(double travel, boolean rubs) {
		return rubs ? travel : travel - TOUCH;
	}

	/**
	 * What a landing beside posts adds to the {@code travel} of {@link #charged}: a
	 * hop {@code n} blocks straight along x is charged
	 * {@code charged(n + bandOffset(band, dx), false)}.
	 *
	 * @param band
	 *            where the body's centre has room beside the posts, along the hop's
	 *            longer axis, from the low edge of the landing's cell: 0 is that
	 *            edge and 1 the high one, so
	 *            {@link fr.nekotine.core.navigation.Hop.Band}'s two ends less the
	 *            cell's coordinate
	 * @param d
	 *            the hop's direction on that axis: more than 0 towards the high
	 *            edge
	 * @return how far past the cell's near face the body's centre has to come, less
	 *         than 0 where it stops short of it, plus the half width
	 *         {@link #charged} takes back off
	 */
	public static double bandOffset(double[] band, int d) {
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
	public static double shelf(double apex, double lip, double floor) {
		return Math.min(apex, Math.max(0, lip - floor));
	}

	/**
	 * Whether a body flying past a ceiling that hangs over the landing only gets
	 * under it onto a higher floor (Story 8.4). The ceiling's side stops the body
	 * until a tick of its fall has the feet over the floor and the head under the
	 * ceiling. {@code SneakHopIT}: with 2 blocks of room a jump comes down onto a
	 * floor one block up, by its tick at 1.02, and past one half a block up, from
	 * 0.80 to 0.495. A hop short enough to get under on its way up is refused too.
	 *
	 * @param apex
	 *            how far above the floor it leaves the arc rises before the landing
	 * @param ceiling
	 *            how far above that floor the feet may be under the landing's
	 *            ceiling
	 * @param rise
	 *            how far above that floor the landing's top is
	 * @return whether a tick of the arc brings the body down onto the landing,
	 *         under its ceiling
	 */
	public static boolean comesDownUnder(double apex, double ceiling, double rise) {
		if (rise <= EPSILON || ceiling + EPSILON >= apex) {
			return true;
		}
		double height = 0;
		double step = 0.42;
		while (step > 0 || height >= rise) {
			height += step;
			if (step > 0 && capped(apex) && height >= apex) {
				height = apex;
				step = 0;
			}
			if (step <= 0 && height >= rise && height <= ceiling) {
				return true;
			}
			step = (step - 0.08) * 0.98;
		}
		return false;
	}

	/**
	 * How far a jump off a floor carries: a hop is within reach when it is
	 * {@link #charged} no more.
	 *
	 * @param paceReach
	 *            what it carries at its full {@link #APEX}, onto the level it left:
	 *            {@link #REACH} for a sprinting body, {@link #WALK_REACH} for a
	 *            walking one
	 * @param apex
	 *            how far above the floor the arc rises, in blocks: {@link #APEX},
	 *            or less under a ceiling, whose bottom the body's {@link #BODY}
	 *            stays under
	 * @param shelf
	 *            how far the landing's top is above the floor left, in blocks, from
	 *            0 to {@code apex}; 0 for one level with it or lower
	 * @return how far the body's box flies before it comes down, in blocks
	 */
	public static double carry(double paceReach, double apex, double shelf) {
		return paceReach * (Math.sqrt(apex) + Math.sqrt(apex - shelf)) / (2 * Math.sqrt(APEX));
	}

	/**
	 * How far a leap off a hung rung carries, in blocks. A
	 * {@link fr.nekotine.core.navigation.Hop} off a rung is judged like one off a
	 * floor, so it is charged the same share of {@link #carry} as the leap takes of
	 * this: {@code charged(travel, false) * carry(paceReach, apex, 0)
	 * / climbExitCarry(climbReach, apex, drop)}.
	 *
	 * <p>
	 * It is the climb exit's reach over a landing at its rung's own level,
	 * stretched by the flight its fall past that level adds. The law is the arc's
	 * ticks, the same {@link #carry} reads — a rise to the apex and a fall from it
	 * — with the landing's depth below the rung added to the fall the flight has to
	 * spend. That is what the {@code hang-*} rows show and the flat law cannot: a
	 * body dropped two blocks off its rung keeps flying while the reach is
	 * measured, and lands a column a level landing would fall short of, while a
	 * body one block down buys barely a sixth more flight — never the whole column
	 * a wider gap charges. That is the pair of rows {@code hang-ladder-2-down1}
	 * (fell in) and {@code hang-ladder-2-down2-fast} (landed), which the flat law
	 * reads as one and the same jump.
	 *
	 * @param climbReach
	 *            the pace's climb-exit carry: {@link #CLIMB_EXIT_REACH} or
	 *            {@link #CLIMB_EXIT_WALK_REACH}
	 * @param apex
	 *            how far above the rung's level the arc rises, which a ceiling caps
	 * @param drop
	 *            how far the landing's top stands below that level, in blocks, of
	 *            which {@link #CLIMB_EXIT_MAX_DROP} at most is credited
	 * @return how far the body's box flies before it comes down
	 */
	public static double climbExitCarry(double climbReach, double apex, double drop) {
		double fall = Math.min(Math.max(0, drop), CLIMB_EXIT_MAX_DROP);
		return climbReach * (Math.sqrt(apex) + Math.sqrt(apex + fall)) / (2 * Math.sqrt(APEX));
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
	 * @param apex
	 *            how far above the floor the arc rises, which a ceiling caps
	 * @return whether a ceiling cut the apex below the free {@link #APEX}, so the
	 *         flight lasts fewer ticks than the square-root reach law assumes and
	 *         the seam the body takes off from eats into it (see
	 *         {@link #seamCarry})
	 */
	static boolean capped(double apex) {
		return apex < APEX - 1e-6;
	}

	/**
	 * How far the seam leaves a capped arc to carry, in blocks. A body flying a
	 * full apex is in the air for the whole rise-and-fall of that arc; a ceiling
	 * that cuts the apex short leaves it a proportion of those ticks, and it spends
	 * {@link #GAP_TAKEOFF} of its horizontal run still on the take-off's ground
	 * before the jump key bites. The count of airborne ticks a capped arc gets,
	 * less that dead stretch, scales the pace's reach the same way the free arc's
	 * {@link #carry} does.
	 *
	 * <p>
	 * The rise and fall are square-root ticks off the measured jump: the body
	 * leaves the ground at 0.42 a block a tick and loses about 0.085 a tick to
	 * gravity, so {@link #riseTicks} is the ticks to the apex and
	 * {@link #fallTicks} the ticks to fall the rest; the landing's own tick is the
	 * catch. These reproduce {@code ParkourReachIT}'s per-tick traces: the
	 * 0.70-apex window rows reach their lip half a block up at the twelfth tick,
	 * and a landing 0.5 up on the (2,1) corner needs the whole arc to cross it.
	 *
	 * @param paceReach
	 *            how far a jump at the free apex carries: {@link #REACH} or
	 *            {@link #WALK_REACH}
	 * @param apex
	 *            the hop's capped apex, which a ceiling set below {@link #APEX}
	 * @param shelf
	 *            how far of the fall the landing takes off it, {@link #shelf}
	 * @return how far the body's box flies, seam included, before the capped arc
	 *         ends
	 */
	static double seamCarry(double paceReach, double apex, double shelf) {
		return paceReach * (riseTicks(apex) + fallTicks(apex - shelf) + 1) / SEAM_MAX;
	}

	/**
	 * Whether a capped arc, judged from the walker's press seam, still reaches the
	 * landing. A full apex is no head-hitter and needs no second word:
	 * {@link #reaches} already carries it. Below the free apex, the arc spends its
	 * ticks, and only {@link #seamCarry} of them are left to the flight once the
	 * body has run the seam out past its cell's centre.
	 *
	 * @param paceReach
	 *            the pace's carry at its full apex, {@link #REACH} or
	 *            {@link #WALK_REACH}
	 * @param apex
	 *            the hop's apex, which a ceiling caps
	 * @param shelf
	 *            how far the landing's rise takes off the arc's fall,
	 *            {@link #shelf}
	 * @param charged
	 *            the distance the body must fly, {@link #charged}
	 * @return whether the seam leaves the capped arc far enough to land
	 */
	public static boolean seamReaches(double paceReach, double apex, double shelf, double charged) {
		if (!capped(apex)) {
			return true;
		}
		return charged - GAP_TAKEOFF <= seamCarry(paceReach, apex, shelf) + EPSILON;
	}

	/**
	 * Whether a capped arc is still above a raised landing when its box reaches the
	 * landing's lip (Story 7.16's SEAM). A full apex or a landing at the floor it
	 * leaves has no lip to clear, so the seam's {@link #seamReaches} alone judges
	 * it; but a body whose arc a ceiling cut short meets a lip half a block over
	 * its take-off as it is already falling back, and the question is not how far
	 * the arc carries but how high it is at the moment the box touches the column.
	 *
	 * <p>
	 * The box leaves the ground at the press seam, {@link #GAP_TAKEOFF} past its
	 * cell's centre, and runs the rest of {@code charged} along the line at the
	 * pace's airborne rate (the free arc's {@code paceReach} over its
	 * {@link #SEAM_MAX} ticks). The arc returns to the landing's top
	 * {@link #riseTicks} ticks up and {@link #fallTicks} down from its capped apex.
	 * If the lip arrives after the arc has dropped below it, the body grazes the
	 * column's face and falls - the Secretariat's (2,-1) window corner, which the
	 * {@code win-25} rows measured missing its ledge by three hundredths of a
	 * block.
	 * </p>
	 *
	 * @param paceReach
	 *            how far a jump at the free apex carries: {@link #REACH} or
	 *            {@link #WALK_REACH}
	 * @param apex
	 *            the hop's capped apex, which a ceiling set below {@link #APEX}
	 * @param shelf
	 *            how far the landing's lip stands over the floor it leaves,
	 *            {@link #shelf}
	 * @param charged
	 *            the distance the body must fly to stand on the landing,
	 *            {@link #charged}
	 * @return whether the arc is still high enough at the lip to land on it
	 */
	public static boolean arcCoversLip(double paceReach, double apex, double shelf, double charged) {
		if (!capped(apex) || shelf <= EPSILON) {
			return true;
		}
		// The pace's airborne rate, and the ticks for the box to reach the lip past the
		// seam it left the ground at.
		double ticksToLip = (charged - GAP_TAKEOFF) * SEAM_MAX / paceReach;
		// The ticks the capped arc is still at or above the lip's top.
		double ticksAboveLip = riseTicks(apex) + fallTicks(apex - shelf);
		return ticksToLip <= ticksAboveLip + EPSILON;
	}

	/**
	 * The ticks a free apex spends in the air, less its seam: {@link #seamCarry}'s
	 * divisor.
	 */
	private static final double SEAM_MAX = riseTicks(APEX) + fallTicks(APEX) + 1;

	/**
	 * @param rise
	 *            how far the arc climbs, capped at the free apex where the ceiling
	 *            stops it
	 * @return how many ticks a body jumping to a {@code rise} of {@link #APEX}
	 *         spends climbing: the initial 0.42 a block a tick decaying about 0.085
	 *         a tick, solved for the height
	 */
	private static double riseTicks(double rise) {
		double under = 0.21390625 - 0.17 * Math.min(rise, APEX);
		return under <= 0 ? 5.0 : (0.4625 - Math.sqrt(under)) / 0.085;
	}

	/**
	 * @param drop
	 *            how far the arc falls back, the apex less the landing's rise
	 * @return how many ticks a body falling from rest covers {@code drop} blocks:
	 *         0.02 a tick squared, the same decay the climb reads
	 */
	private static double fallTicks(double drop) {
		return (Math.sqrt(1 + 100 * Math.max(0, drop)) - 1) / 2;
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
	public static boolean lands(double apex, double lip, double floor) {
		return lip <= floor + apex - LANDING_MARGIN + EPSILON;
	}
}
