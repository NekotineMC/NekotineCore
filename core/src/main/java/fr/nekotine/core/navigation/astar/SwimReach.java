package fr.nekotine.core.navigation.astar;

/**
 * What a body driven by the real {@link fr.nekotine.core.navigation.PathWalker}
 * does in water, measured before the search or the walker learn to swim (Story
 * 7.17, package M1). Every number is what a {@code SwimReachIT} row measured: a
 * live bot following a test-built path of points under the shipped walker, over
 * static source water on the {@code BotMovementIT} platform (a 3-deep pool:
 * water layers 200..202 over a stone floor, surface at world y 203.0), three
 * rounds each at {@link fr.nekotine.core.navigation.Pace#WALK} and
 * {@link fr.nekotine.core.navigation.Pace#FASTEST}. Nothing drove the keys by
 * hand; the rows are what the walker on its own commands and the server's own
 * physics does, and every constant below is asserted in the test against its
 * row's own rounds.
 *
 * <p>
 * Feet levels are offsets above the bottom of the pool's top water block
 * (202.0), so the water's surface stands at exactly {@code +1.0} and a body on
 * the pool floor at {@code -2.0}. Speeds are blocks per tick. The measurements
 * run at the harness's free-running tick rate, which is the pace the numbers
 * are stated in: game time, not wall time.
 * </p>
 *
 * <p>
 * The headline is that the walker does not swim — the <em>body</em> swims, and
 * only when the walker holds sprint with its head under: a walking bot in a
 * deep pool sinks to the floor and crawls there ({@link #CRAWL_SPEED}) until it
 * drowns, while a sprinting bot rises through the water in the server's swim
 * pose and can climb out ({@link #RISE_PER_TICK}, {@link #BANK_RISE}). A bot
 * already floating with its head dry never enters the pose, glides the surface
 * without ever needing air, and never climbs a bank at all. The same walk speed
 * comes out of both poses ({@link #SWIM_SPEED}); which pose a body is in
 * decides what it can reach and whether it is drowning while it gets there. See
 * {@code SwimReachIT}'s report ({@code build/reports/swim-reach.md} by default)
 * for the per-row spreads and per-tick traces behind every number.
 * </p>
 */
public final class SwimReach {

	/**
	 * How far a sprinting body carries forward a tick across deep water, in blocks,
	 * whichever surface pose it is in: {@code RISE/FASTEST} crossed open water at
	 * 0.177 with the server in the swim pose and {@code SURFACE/FASTEST} (and
	 * {@code SINK/FASTEST}, the same walk) at 0.184 head-dry with the pose never
	 * engaged. A walking bot never gets to swim: it gets {@link #CRAWL_SPEED}.
	 */
	public static final double SWIM_SPEED = 0.18;

	/**
	 * How far a walking body carries a tick once it is in water deeper than one
	 * block, in blocks: {@code SURFACE/WALK} sank off the surface and then measured
	 * 0.010 along the pool floor, stuck bobbing a block in from the edge. The same
	 * body walked through water one block deep goes {@link #WADE_SPEED}; a search
	 * that lets a {@code Pace.WALK} path cross a deep pool is a search that strands
	 * the bot under it.
	 */
	public static final double CRAWL_SPEED = 0.01;

	/**
	 * How far a walking body carries a tick through water one block deep over its
	 * own floor, in blocks: {@code WADE/WALK} measured 0.100 along the lane, feet
	 * on the floor the whole way, the swim pose never engaging (a standing bot's
	 * head stays dry in 1-deep water). {@code WADE/FASTEST} is
	 * {@link #WADE_FAST_SPEED} instead.
	 */
	public static final double WADE_SPEED = 0.10;

	/**
	 * The same 1-deep lane at {@code Pace.FASTEST}, in blocks a tick:
	 * {@code WADE/FASTEST} measured 0.208 between its first and last wet tick — the
	 * sprint-jump stride the walker already flies on land carries on skimming the
	 * water's skin, feet off the floor between hops, head dry, the pose again never
	 * engaging. Not a swim speed: the land hop, slowed a little by touching water.
	 */
	public static final double WADE_FAST_SPEED = 0.21;

	/**
	 * How fast a walking body's feet sink through standing water, in blocks a tick:
	 * {@code SINK/WALK} fell from its surface spawn bob to the pool floor at 0.025,
	 * some 95 ticks to cross its own height. At {@code FASTEST} the same row never
	 * sank at all (zero floor touches, {@link #SWIM_SPEED} along the surface),
	 * which is why there is no sprint sink rate.
	 */
	public static final double SINK_PER_TICK = 0.025;

	/**
	 * How fast a sprinting body rises from the pool floor to its cruise band, in
	 * blocks a tick: {@code RISE/FASTEST} took its longest unbroken climb at 0.120,
	 * from the floor to just under the surface line — with <em>no jump press at
	 * all</em>, the swim drive alone lifts the body. A walked bot pressing jump
	 * ({@code RISE/WALK}) rises {@link #JUMP_HOP_IN_WATER} and no more.
	 */
	public static final double RISE_PER_TICK = 0.12;

	/**
	 * How far above the pool floor a held jump key lifts a bot standing in 3-deep
	 * water, in blocks: {@code RISE/WALK}'s jump presses (23 of them, one every ~11
	 * ticks) arced at most 0.077 — a bob, not a jump. In deep water the walker's
	 * jump key buys a walking bot nothing, and a sprinting bot never presses it:
	 * {@code RISE/FASTEST} crossed the whole pool and climbed its bank on the
	 * forward and sprint keys alone.
	 */
	public static final double JUMP_HOP_IN_WATER = 0.08;

	/**
	 * The vertical kick a swimming body gets a tick when its box is pressed against
	 * a wall face in water: {@code RISE/FASTEST}'s breach ticks rose exactly 0.300,
	 * twice in a row, at the third decimal, and no in-water tick of any row rose
	 * more. This is how a bank's face is climbed — tick after tick of kick against
	 * the wall, no jump key involved — and a body pinned below bank top minus two
	 * kicks never gets the chain started: the {@code BANK_*} rows spawned on the
	 * surface stuck at their float band forever instead.
	 */
	public static final double STEP_KICK = 0.3;

	/**
	 * The feet level, off the top water block's bottom, a body <em>in the swim
	 * pose</em> cruises at: {@code RISE/FASTEST} held 0.00 to 0.04 through the open
	 * pool. The pose sits the body one block lower than a head-dry float
	 * ({@link #FLOAT_HIGH}), which is what puts its head under and starts the air
	 * meter on {@link #AIR_LOSS_PER_TICK} — a surface crossing that reaches a bank
	 * is a race against {@link #AIR_MAX} from there.
	 */
	public static final double FLOAT_LOW = 0.0;

	/**
	 * The middle of the band a head-dry float bobs in, same reference: every
	 * unposed {@code SURFACE}-style row rode its feet between {@code +0.1} and
	 * {@code +0.4} of the top water block's bottom — the level is not
	 * round-reproducible (one round settles near 0.12, its twin near 0.24 and stays
	 * there), so the constant states the middle of the band, not a line. A search
	 * may count on the body staying inside the band and breathing (air stays at
	 * {@link #AIR_MAX}), never on where in the band it sits: the pose never engages
	 * there, so such a body neither rises to a bank nor sinks away from it. The two
	 * floats are the two poses, a quarter-block apart at their middles, and which
	 * of them a body got into decides the whole row: the {@code BREATH/FASTEST} bot
	 * pinned to a wall <em>in pose</em> drowns at this same height.
	 */
	public static final double FLOAT_HIGH = 0.25;

	/**
	 * The highest bank, in blocks above the top water block's bottom, anything got
	 * out of: {@code RISE/FASTEST} climbed — through, from below, in pose — the
	 * bank whose stand top is exactly {@code +1.0}, the water's own surface line,
	 * and stood at 203.0. Neither the {@code +1.5} slab nor the {@code +2.0} block
	 * was stood on by any row, and no bank of any height was ever climbed from the
	 * {@link #FLOAT_HIGH} float: two {@link #STEP_KICK}s from there miss the
	 * {@code +1.0} top, which is why every {@code BANK_*} row stuck at the wall
	 * while the row that came at it from under the water arrived.
	 */
	public static final double BANK_RISE = 1.0;

	/**
	 * The bot's whole breath, in ticks of air: no row ever read
	 * {@code getRemainingAir()} above 300, and a head-dry row never left it (max
	 * 300 exactly, {@code SURFACE/FASTEST}).
	 */
	public static final int AIR_MAX = 300;

	/**
	 * What the air meter loses a tick with the head under: the {@code BREATH} rows
	 * counted 1.00 a tick down, exactly, at both paces — and at both the meter
	 * simply walks to zero at that rate while the body sits in its cruise band,
	 * {@code BREATH/WALK} down to the middle 20s inside its watch. Health never
	 * moved: no row drowned to damage inside its watch budget, so the air number is
	 * the clock, not the hazard.
	 */
	public static final int AIR_LOSS_PER_TICK = 1;

	/**
	 * What the air meter climbs back a tick once the head is clear:
	 * {@code RISE/FASTEST} refilled from its breach in steps of exactly 4 a tick,
	 * integer-steady until the cap rounds its last step (the whole run-rate
	 * measures 3.9–4.0 a tick). Three times the drain, and the only way any row
	 * ever got air back.
	 */
	public static final int AIR_GAIN_PER_TICK = 4;

	private SwimReach() {
	}
}
