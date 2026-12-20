package fr.nekotine.core.navigation.astar;

/**
 * What a body driven by the real {@link fr.nekotine.core.navigation.PathWalker}
 * does in water, measured before the search or the walker learn to swim (Story
 * 7.17, package M1, re-measured under the W0 walker in M1b). Every number is
 * what a {@code SwimReachIT} row measured: a live bot following a test-built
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
 * ({@link #SWIM_SPEED}). Banks are the divider: <em>no</em> walked bot climbed
 * <em>any</em> bank, and a sprinted bot climbs only up to
 * {@link #BANK_RISE_MAX} — and, from a surface float, only from the earliest of
 * the three bob phases measured. A fall into deep water from land now pins the
 * walker at the pool edge forever instead of swimming across: a drop point
 * counts as reached only when the body lands on it, and a held-jump body in a
 * pool never lands.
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
 * See {@code SwimReachIT}'s report (written to
 * {@code bots-test-host/build/it-server/build/reports/swim-reach.md}, kept as
 * {@code build/swim-reach-m1b.md}) for the per-row tables, per-tick traces and
 * the removed-and-added constants note behind every number.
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
	 * jump, not the pose, is what lifts a walked bot, and it lifts almost as well;
	 * what the walk pace loses is the breach: a walked rise tops out in the float
	 * band ({@link #FLOAT_LOW}) and never reaches a bank top.
	 */
	public static final double RISE_WALK_SPEED = 0.131;

	/**
	 * The fastest one tick any wet ungrounded body rose anywhere in any row, in
	 * blocks: 0.300 exactly, read from {@code RISE_2/FASTEST}'s wall ride and the
	 * bank rows' climb ticks — window: single-tick feet deltas over wet, ungrounded
	 * samples only, so a dry sprint hop cannot read as water speed. This is how a
	 * bank's face is climbed: tick after tick of kick against the wall, jump key or
	 * no jump key. The kick is vanilla's {@code jumpOutOfFluid}, and it fires only
	 * when its step-up probe is free — feet at or above bank top minus 0.6, not
	 * minus this kick. The measured gate straddles exactly: the bank round riding
	 * the wall at 0.418 climbed, the rounds at 0.368 and 0.318 rode their whole
	 * watches without ever kicking ({@link #BANK_RISE_MAX}). Against a +2.0 bank
	 * even the kick chain fails: the round that rode it kicked every 12 ticks and
	 * never climbed.
	 */
	public static final double STEP_KICK = 0.3;

	/**
	 * The bottom edge of the surface float band, feet offset above the top water
	 * block's bottom: {@code SURFACE/WALK} (and the twin surface rows {@code
	 * BANK_*}/WALK) rode their lowest tick at exactly 0.228 and never below it
	 * across {@code SURFACE/WALK}'s 113-tick run and the bank rows' 200-tick
	 * watches — window: min and max feet over a whole round. The walked float sits
	 * the body <em>at</em> this edge, tapping jump once per bob (14 taps in 113
	 * ticks, no hold longer than a tick).
	 */
	public static final double FLOAT_LOW = 0.228;

	/**
	 * The top edge of the same band: {@code SURFACE/FASTEST} rode to exactly 0.368
	 * and never above, and so did each never-climbed {@code BANK_*} round — those
	 * wall-rides read 0.368 or 0.318 depending on their sink phase, never higher.
	 * The band is the whole story of a dry-head float — feet between 0.228 and
	 * 0.368 of the top water block, head dry, air at {@link #AIR_MAX} forever, the
	 * swim pose never engaging, and from inside the band <em>no bank is climbable
	 * except at the earliest bob phase</em> ({@link #BANK_RISE_MAX}). Each pace
	 * rides one edge: walked at the bottom, sprinted at the top. The edges are
	 * bit-reproducible across rounds when the start phase is pinned (the gates
	 * below); un-pinned starts settle anywhere between them, so a search may count
	 * on the band, never on where in it.
	 */
	public static final double FLOAT_HIGH = 0.368;

	/**
	 * The highest bank top, in feet offsets above the top water block's bottom,
	 * anything stood on — stood exactly as the test computes it: five consecutive
	 * grounded samples in the row's wall column, {@code z} within half a block of
	 * its wall (one arc overshoot on the climb does not count; the same rule prints
	 * the wade rows' pool-floor stands at −2.0, which are not bank stands). From
	 * the pool floor, a sprinted rise stood on the +1.0 and +1.5 banks in
	 * <em>every</em> round and pinned at 1.719 under the +2.0 bank and never got
	 * out. From the surface float the answer splits by bob phase: at the
	 * top-of-sink start the sprinted float climbed +1.0 and +1.5 and stood, from
	 * one tick later in the sink it <em>never</em> climbed any bank — the wall ride
	 * sits under the probe gate described on {@link #STEP_KICK} — and no phase, and
	 * no pace, and no approach ever climbed +2.0. Nothing at {@code Pace.WALK}
	 * stood on any bank from anywhere. The climbable ceiling is therefore 1.5, and
	 * the search must treat even 1.0 and 1.5 as phase-luck from a float: guaranteed
	 * only when it can start the rise from the floor.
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
	 * How far below a bank's top the walker dips its feet before it rides the wall
	 * kick up (Story 7.17's Package W0b): deep enough that the kick's gate
	 * ({@link #STEP_KICK}'s probe at bank top minus 0.6) opens with room under it,
	 * short enough that a dip still breathes. <em>Provisional</em>: this is the
	 * package's first guess at the depth, not an M1b measurement — package M1c
	 * re-measures it against the bank rows with W0b in the walker.
	 */
	public static final double EXIT_DIP = 1.6;

	/**
	 * How many dip-and-rise attempts the walker makes at one bank before it gives
	 * up STUCK (Story 7.17's Package W0b): three rounds of kick, which is what the
	 * M1b bank rows watched before a never-climbed round was clearly bobbed out.
	 * <em>Provisional</em>: M1b counted outcomes per round, not per attempts —
	 * package M1c measures how many tries a climbable bank really needs.
	 */
	public static final int EXIT_TRIES = 3;

	private SwimReach() {
	}
}
