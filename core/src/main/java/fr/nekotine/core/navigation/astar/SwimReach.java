package fr.nekotine.core.navigation.astar;

/**
 * What a body driven by the real {@link fr.nekotine.core.navigation.PathWalker}
 * does in water, measured before the search or the walker learn to swim (Story
 * 7.17, package M1, re-measured under the W0 walker in M1b and under the W0b
 * walker - the one that dips and rises out onto banks - in M1c). Every number
 * is what a {@code SwimReachIT} row measured: a live bot following a test-built
 * path of points under the shipped walker, over static source water on a test
 * platform (a 3-deep pool: water layers 200..202 over a stone floor, surface at
 * world y 203.0), three rounds each at
 * {@link fr.nekotine.core.navigation.Pace#WALK} and
 * {@link fr.nekotine.core.navigation.Pace#FASTEST}. Nothing drove the keys by
 * hand; the rows are what the walker on its own commands and the server's own
 * physics does, and every constant below is asserted in the test against its
 * row's own rounds.
 *
 * <p>
 * Feet levels are offsets above the bottom of the pool's top water block
 * (202.0), so the water's surface line stands at exactly {@code +1.0} and a
 * body on the pool floor at {@code -2.0}. Speeds and rates are blocks per tick
 * — game time, never wall time. Each number was read under a stated window
 * rule, given here and restated per constant; the rounds of a deterministic row
 * came out bit-identical, so the spread a tolerance must cover is
 * round-to-round zero, and the tolerances in the test are measurement
 * resolution, not noise. The exception is the bank-climb rows, whose outcome
 * depends on where in the water's idle bob the walker takes over: those three
 * rounds deliberately start at three different sink phases instead of repeating
 * one, and what each phase does is stated on {@link #BANK_RISE_MAX}.
 * </p>
 *
 * <p>
 * The headline since W0 (the walker holds the jump key in deep water) is that
 * <em>nothing sinks or crawls any more</em>: a walked bot taps jump at the
 * surface and glides head-dry ({@link #SURFACE_SPEED}), and from the pool floor
 * it holds jump and rises {@link #RISE_WALK_SPEED} a tick until it floats. A
 * sprinted bot presses jump once, rides the server's swim pose from the floor
 * ({@link #RISE_PER_TICK}), and at the surface cruises dry-headed
 * ({@link #SWIM_SPEED}). M1b's divider - no walked bot climbing any bank - is
 * what W0b (the walker's dip-and-rise exit) removed: every bank up to
 * {@link #BANK_RISE_MAX} now stands <em>and arrives</em> the walked bot, from
 * the floor, from a surface float, through a sealed tunnel and across the
 * shallow water of a whole pond ({@code POND_1}, the Vi6 Jardin geometry), in
 * one rise and inside {@link #EXIT_STAND_TICKS} ticks. The sprint climbs the
 * same banks from the pool floor the M1b way - momentum over the edge, the exit
 * arming against a full block's wall only in passing and against the slab not
 * at all. Since W2 the walker also arms the exit on a float
 * ({@code PathWalker.exitDrive}: {@code swimsUp || afloat}), so a sprinted
 * surface float arms at the face in every bob phase and climbs every bank up to
 * the rise maximum: the earliest phase still breaches on momentum with no try,
 * the later two rise once (after a dip at +1.0) as a walked body does. The
 * {@code +2.0} bank still defeats both paces, now the same way: the exit arms,
 * spends its whole budget of tries there and ends STUCK, the sprinted body
 * included. A fall into deep water from land swims across and arrives: a float
 * counts as landed on the drop point, so the walk takes it and swims on.
 * </p>
 *
 * <p>
 * The M1 numbers that W0 invalidated are <em>removed</em>, not re-pinned:
 * {@code SINK_PER_TICK} (a bot under walker control no longer sinks through
 * standing water anywhere — without a walker its body sinks 0.05 a tick to the
 * floor, but that is idle physics, not reachable walker behavior),
 * {@code CRAWL_SPEED} (the walked bot that used to crawl the pool floor at
 * 0.010 a tick now rises out of it), and {@code JUMP_HOP_IN_WATER} (the walk
 * key now holds instead of tapping in deep water, and holding is what
 * {@link #RISE_WALK_SPEED} measures). A constant a walker can never produce is
 * not a fact about the walker. One M1 measurement debt is <em>still
 * unmeasured</em> here: the de-pose transition — what a body in the swim pose
 * does when sprint releases mid-pool. No row lets go of the key underwater, so
 * no number in this class describes that case.
 * </p>
 *
 * <p>
 * See {@code SwimReachIT}'s reports ({@code swim-climbs.md} and, with
 * {@code -Pnekotine.measurePhysics}, {@code swim-reach.md}, written to
 * {@code bots-test-host/build/it-server/build/reports/}; the run behind these
 * numbers is kept as {@code build/swim-reach-m1c.md}) for the per-row tables,
 * per-tick traces and the removed-and-added constants note behind every number;
 * M1b's run is kept as {@code build/swim-reach-m1b.md}.
 * </p>
 */
public final class SwimReach {

	/**
	 * How far a sprinting body carries forward a tick across pool water, in blocks,
	 * whichever pose it rides: the surface float measured 0.195 head-dry with the
	 * swim pose never engaged, and the from-floor rows ({@code RISE},
	 * {@code RISE_HALF}, {@code RISE_2} at {@code Pace.FASTEST}) the same 0.195 in
	 * pose — window: fastest sustained 20-tick run of forward distance over wet
	 * samples inside the pool, identical to three decimals in all three rounds of
	 * each row. A walking body moves {@link #SURFACE_SPEED} or
	 * {@link #RISE_WALK_SPEED} instead.
	 */
	public static final double SWIM_SPEED = 0.195;

	/**
	 * The same forward crossing at {@code Pace.WALK}, in blocks a tick: every
	 * walked wet row — the surface float and all three floor-rise rows alike —
	 * measured exactly 0.098 under the same 20-tick window. The walk pace moves at
	 * one speed in water and it is this one, sinking is gone: a walked bot holds or
	 * taps jump and drifts forward while it does.
	 */
	public static final double SURFACE_SPEED = 0.098;

	/**
	 * How far a walking body carries a tick through water one block deep over its
	 * own floor, in blocks: {@code WADE/WALK} measured 0.108 between wet ticks
	 * (same 20-tick window) with feet on the floor and the swim pose never engaging
	 * — a standing bot's head stays dry in 1-deep water. The same lane at
	 * {@code Pace.FASTEST} is {@link #WADE_FAST_SPEED}.
	 */
	public static final double WADE_SPEED = 0.108;

	/**
	 * The 1-deep lane at {@code Pace.FASTEST}, blocks a tick: {@code
	 * WADE/FASTEST} measured 0.217 skimming it — the land sprint-jump stride the
	 * walker already flies on land, slowed a little by touching water, feet between
	 * touches off the floor, head dry, pose never engaging. Not a swim speed;
	 * {@link #SWIM_SPEED} is the pose's number, and this beats it.
	 */
	public static final double WADE_FAST_SPEED = 0.217;

	/**
	 * How fast a sprinting body's feet rise through standing water, in blocks a
	 * tick: the three from-floor rows ({@code RISE}, {@code RISE_HALF}, {@code
	 * RISE_2}) all measured exactly 0.134 at {@code Pace.FASTEST} — window: fastest
	 * sustained 20-tick run of feet rise over wet samples. The row's jump key is
	 * one hold of 66–67 ticks from spawn; it, not the pose, is the common driver,
	 * since the walked rows never enter the pose and still rise
	 * {@link #RISE_WALK_SPEED}. A rise with the key <em>released</em> was measured
	 * by no row.
	 */
	public static final double RISE_PER_TICK = 0.134;

	/**
	 * The {@code Pace.WALK} rise, blocks a tick: 0.131, measured identically by all
	 * three floor rows while the walker holds jump (its longest dry-floor hold: 17
	 * ticks). Within a hundredth of a sprint's {@link #RISE_PER_TICK} — the held
	 * jump, not the pose, is what lifts a walked bot, and it lifts almost as well.
	 * What the walk pace loses is time, not reach: since W0b the walked rise
	 * carries through the water line onto a bank top ({@link #EXIT_STAND_TICKS}),
	 * and this 0.131 is only the deep-water leg — the exit's own climb gains 0.052
	 * to 0.34 a tick on its breach.
	 */
	public static final double RISE_WALK_SPEED = 0.131;

	/**
	 * The walker's ordinary wet step-up, in blocks: 0.300 was the fastest
	 * single-tick rise of any wet ungrounded body outside W0b's exit, read from
	 * {@code RISE_2/FASTEST}'s wall ride and the bank rows' climb ticks — window:
	 * single-tick feet deltas over wet, ungrounded samples only, so a dry sprint
	 * hop cannot read as water speed. W0b's breach beats it: a rise whose feet sat
	 * well under the bank while still in the water — off the pond floor, from a
	 * slab point's high gate, or after a failed climb's fall — gained 0.340 on the
	 * tick that left the water ({@code RISE_HALF}, {@code BANK_HALF},
	 * {@code RISE_2}, {@code BANK_2} and {@code POND_1} at {@code Pace.WALK}), so
	 * this constant is the step the search prices, not the fastest wet tick the
	 * walker can produce. This is how a bank's face is climbed: tick after tick of
	 * kick against the wall, jump key or no jump key. The kick is vanilla's
	 * {@code jumpOutOfFluid}, and it fires only when its step-up probe is free —
	 * feet at or above bank top minus 0.6, not minus this kick. M1c measured every
	 * working first kick under that gate: 0.99 below it at the {@code +1.0} banks,
	 * 0.64 below at the {@code +1.5} slabs, and 0.365 below in the pond, where the
	 * floor stops the sink short ({@link #EXIT_DIP}). M1c's sprinted float rounds
	 * that rode the wall parked just under the probe gate and never kicked; since
	 * W2 they arm the exit and kick like the walked rounds (from a dip at +1.0)
	 * ({@link #BANK_RISE_MAX}). Against a +2.0 bank even the kick chain fails: the
	 * walked tries peak 0.11–0.19 under the bank top and the exit ends STUCK
	 * ({@link #EXIT_TRIES}).
	 */
	public static final double STEP_KICK = 0.3;

	/**
	 * The bottom edge of the surface float band, feet offset above the top water
	 * block's bottom: {@code SURFACE/WALK} rode its lowest tick at exactly 0.221
	 * and never below it across the row's 113-tick run — window: min and max feet
	 * over a whole round. The walked float sits the body <em>at</em> this edge,
	 * tapping jump once per bob (13 taps in 113 ticks, no hold longer than two). It
	 * is the edge of a float left to itself: a walked bank round dips under it once
	 * the exit arms, to the depth {@link #EXIT_DIP} states.
	 */
	public static final double FLOAT_LOW = 0.221;

	/**
	 * The top edge of the same band: {@code SURFACE/FASTEST} rode to exactly 0.375
	 * and never above, and so did each {@code BANK_*} round M1c measured riding the
	 * wall unclimbed — those wall-rides read lower, depending on their sink phase,
	 * never higher. The band is the whole story of a dry-head float — feet between
	 * 0.221 and 0.375 of the top water block, head dry, air at {@link #AIR_MAX}
	 * forever, the swim pose never engaging — and from inside the band both paces
	 * now climb every bank up to the rise maximum, from every bob phase: the walked
	 * body with the exit's dip-and-rise, the sprinted body with the same manoeuvre
	 * or, at the earliest phase, on momentum ({@link #BANK_RISE_MAX}). Each pace
	 * rides one edge: walked at the bottom, sprinted at the top. The edges are
	 * bit-reproducible across rounds when the start phase is pinned (the gates
	 * below); un-pinned starts settle anywhere between them, so a search may count
	 * on the band, never on where in it.
	 */
	public static final double FLOAT_HIGH = 0.375;

	/**
	 * The highest bank top, in feet offsets above the top water block's bottom,
	 * anything stood on — stood exactly as the test computes it: five consecutive
	 * grounded samples in the row's wall column, {@code z} within half a block of
	 * its wall (one arc overshoot on the climb does not count; the same rule prints
	 * the wade rows' pool-floor stands at −2.0, which are not bank stands). M1c
	 * re-pins this for W0b's walker, and the certainty changed direction: the
	 * walked dip-and-rise stands the {@code +1.0} bank ({@code RISE},
	 * {@code BANK_1}, {@code BREATH}, {@code POND_1}) and the {@code +1.5} slab
	 * ({@code RISE_HALF}, {@code BANK_HALF}) from every spawn and every round, and
	 * those walks then finish ARRIVED - all three bob phases of the float rows
	 * alike - and never climbs the {@code +2.0} bank, whose rounds peak at 1.806
	 * and 1.886 and end STUCK after all {@link #EXIT_TRIES} tries. The sprinted
	 * body uses no manoeuvre from the pool floor: the floor-start rise rides its
	 * approach over {@code +1.0} and {@code +1.5} in every round, passing through
	 * the arm state mid-breach at the full block and never arming at the slab. From
	 * the surface float M1c's sprint stood, and so crossed, only from the earliest
	 * measured phase; since W2's float arm every phase crosses - the earliest still
	 * breaching with no try, the other two on one exit rise - and nothing at any
	 * phase or pace ever stood over 1.5: the sprinted {@code +2.0} rounds now arm
	 * and end STUCK on the exit's tries like the walked ones. That the slab is
	 * crossed at all is itself a review correction: the first M1c run put its bank
	 * points at the block's own level, where {@code PathWalker.reached} could never
	 * match the level the standing body read, and reported a stand-but-never-arrive
	 * walker finding that was the test's. The climbable ceiling is therefore still
	 * 1.5, and below it a crossing is guaranteed at both paces, from the floor or
	 * from a float.
	 */
	public static final double BANK_RISE_MAX = 1.5;

	/**
	 * The bot's whole breath, in ticks of air: no row ever read
	 * {@code getRemainingAir()} above 300, and every head-dry row sat at exactly
	 * 300 for its whole watch.
	 */
	public static final int AIR_MAX = 300;

	/**
	 * What the air meter loses a tick with the head under: every deep row's drain
	 * measured exactly 1.00 a tick, integer-steady at both paces — window: largest
	 * single-tick air drop over a round. No row ran out inside its watch, but the
	 * arithmetic stands: a head pinned under for {@link #AIR_MAX} ticks drowns, and
	 * {@code BREATH/WALK}'s 121-tick hold at a ceiling is half that clock spent.
	 */
	public static final int AIR_LOSS_PER_TICK = 1;

	/**
	 * What the air meter climbs back a tick once the head clears: every refill step
	 * measured exactly 4 a tick at both paces, integer-steady until the cap rounds
	 * the last step. Four times the drain — a body that surfaces at all refills
	 * faster than it emptied, and that is why no measured row can be forced to
	 * drown by travel time alone, only by being pinned under.
	 */
	public static final int AIR_GAIN_PER_TICK = 4;

	/**
	 * The most levels a body standing in water may rise to reach its column's
	 * surface, and the climb a walk measures its breath against: the tighter of two
	 * bounds. Package S3's water settle rule of the search leaves a column deeper
	 * than it to the dry rules, so no path crosses it; package W3's breath guard
	 * ({@code PathWalker.BREATH_GUARD}) counts the tallest climb a path can plan
	 * with it.
	 *
	 * <p>
	 * Half a breath of swim: a walked body holds jump and rises
	 * {@link #RISE_WALK_SPEED} blocks a tick, and a head under loses
	 * {@link #AIR_LOSS_PER_TICK} of its {@link #AIR_MAX} ticks of air a tick, so
	 * one breath carries it {@code RISE_WALK_SPEED · AIR_MAX / AIR_LOSS_PER_TICK} =
	 * 39 blocks. Half of that is kept, which is the margin a bank exit keeps for
	 * the swim out: {@code PathWalker}'s exit bound is
	 * {@code AIR_MAX / AIR_LOSS_PER_TICK / 2} = 150 ticks, and 150 of this rise is
	 * 19 blocks — a body that spent half its breath reaching the surface keeps the
	 * other half to breathe on.
	 *
	 * <p>
	 * And the reach of the world the search reads: a default finder sees only
	 * {@link AStarPathFinder#DEFAULT_MARGIN} (16) blocks above the higher of the
	 * start and goal (see {@link AStarPathFinder#find}), and a surface cell's head
	 * stands one block above its feet, so a rise of more than 15 levels could never
	 * see its surface: the cap below is that, the tighter of the two. It assumes
	 * the default finder; one built with a smaller {@code margin} reads less of the
	 * world, so the surface it can reach shrinks to match — a rise that would land
	 * above that finder's shorter snapshot sees its cells as blocked (never a
	 * surface) and is left unreachable, never routed to a half-read pool.
	 */
	public static final int MAX_RISE = Math.min((int) (RISE_WALK_SPEED * AIR_MAX / AIR_LOSS_PER_TICK / 2),
			AStarPathFinder.DEFAULT_MARGIN - 1);

	/**
	 * How far below a bank's track point the walker dips its feet before it rides
	 * the wall kick up (Story 7.17's Package W0b), measured by package M1c on the
	 * walked bank rows: {@code PathWalker.exitDrive} ends the sink at the bank
	 * POINT's level minus this, or on the floor under it if the floor stops the
	 * sink sooner, so it is depth under the bank's top exactly where the point
	 * stands at the top. The {@code +1.0} rows (point 203 = the top) run the dip at
	 * 0.025 a tick to 1.606-1.607 under it ({@code RISE}, {@code BANK_1},
	 * {@code BREATH} - each one's first kick read at -0.585 to -0.592), leaving
	 * {@link #STEP_KICK}'s probe gate at bank top minus 0.6 about 0.99 under. The
	 * {@code +1.5} slab's point stands at 204, half a block over its top: its gate
	 * (+0.4) opens the moment the arrival feet touch the face, so those climbs skip
	 * the sink entirely and kick 0.64 under the wall gate ({@link #BANK_RISE_MAX}).
	 * The pond floor sits over the gate, stops the dip a full 0.6 short, and the
	 * rise opens on the floor arm 0.365 under ({@code POND_1}). A search may count
	 * on the dip breathing throughout: no climbed exit round lost a point of air
	 * ({@code exit-air} 300).
	 */
	public static final double EXIT_DIP = 1.6;

	/**
	 * How many dip-and-rise attempts the walker makes at one bank before it gives
	 * up STUCK (Story 7.17's Package W0b), confirmed by package M1c's counts on the
	 * walker that runs it: no climbed bank needed more than one rise - every walked
	 * climbable round ({@code RISE}, {@code RISE_HALF}, {@code BANK_1},
	 * {@code BANK_HALF}, {@code POND_1}, {@code BREATH} at {@code Pace.WALK}) stood
	 * on its first - and the unreachable {@code +2.0} bank's walked rounds spent
	 * exactly three rises and ended STUCK on the tick the third died
	 * ({@code RISE_2}/WALK at tick 30 of its arm, {@code BANK_2}/WALK inside its
	 * third 21-tick rise). The value stays 3: one try climbs, two to spare cover a
	 * climb that takes a re-press. A failed try is not a full dip: the rise falls
	 * back through the dip gate while its stall ticks still hold the key, so the
	 * dip between tries is the single release tick under that fall and the failed
	 * rounds show rises with no counted dips between them.
	 */
	public static final int EXIT_TRIES = 3;

	/**
	 * How long a bank's dip-and-rise takes to stand the body (Story 7.17's Package
	 * W0b), in ticks from the arm to the feet standing on the bank's top, as
	 * package W4a re-measured it after W2's float arm: 62 from a sprinted surface
	 * float onto {@code +1.0} ({@code BANK_1} at {@code Pace.FASTEST}, its second
	 * bob phase - the slowest climb measured; the third phase took 60), walked
	 * climbs onto {@code +1.0} 54-58 ({@code BANK_1} 54-58, {@code RISE} 57,
	 * {@code BREATH} through the sealed tunnel 58), 28 across the pond whose floor
	 * shortens the dip ({@code POND_1}), and only 12-14 onto the {@code +1.5} slab,
	 * whose higher point opens the dip gate on arrival ({@link #EXIT_DIP}). M1c,
	 * before the float arm, read 53-58, 26 and 13-15. 64 is the slowest measured
	 * climb with two ticks to spare; a walk that fails at a bank ends on
	 * {@link #EXIT_TRIES}, never on this bound, and the sprinted breach passes
	 * through the arm state at a full block's face for 21 ticks without making a
	 * try at all. The search prices a bank climb with this: no climbable bank costs
	 * a crossing more, at either pace.
	 */
	public static final int EXIT_STAND_TICKS = 64;

	private SwimReach() {
	}
}
