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
 * A body stands at a feet block with a floor below ({@link Cell#SOLID} or
 * {@link Cell#SCAFFOLD}) and passable feet and head blocks ({@link Cell#OPEN},
 * {@link Cell#DOOR}, {@link Cell#EDGE} or {@link Cell#SCAFFOLD}). A floor has a
 * low and a high top under the body (a slab 0.5 and 0.5, stairs 0.5 and 1; 1
 * and 1 for a full block). From there it may walk to any of the 8 neighbouring
 * columns on the same level, step one level up when the block above its head is
 * passable, or walk off an edge and land up to {@link #MAX_DROP} blocks lower,
 * {@link #MAX_HARMLESS_DROP} where the world does no fall damage (Story 7.19).
 * The plate of an open trapdoor or iron door is {@link Cell#EDGE}, passable,
 * and holds a body up on its top edge all the same (Story 7.16's decision): it
 * walks along a row of leaves, steps up onto one and drops onto one, never
 * through the face its plate is on. Its top is narrow, 3/16 of a block (Story
 * 7.29): no body stands on it under another plate on the same face; a diagonal
 * crosses its cell only on the plate's own side; a step is walked off it only
 * where the plate is not behind the body, which would leave it before the step;
 * and a hop beside it needs the room the body hangs over
 * ({@link #meetsBesideAPanel}). Where the plate stands on a floor a body can
 * walk too, both levels are offered. The rung of a ladder is the very box and
 * none of this: a body hangs in it, it does not stand on it (see
 * {@link #holds}). A walk or a step from level y to ny rises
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
 * a walk, y to y+2 on a step up, the landing feet to y+1 on a drop), and a
 * diagonal walk or step has neither end a door nor an edge cell: a body
 * squeezed against a block there turns straight, though it may still fall off
 * one diagonally. So a diagonal step or drop only takes an outside corner (a
 * lone block, the corner of a ledge): onto a wide step or off a straight ledge,
 * the side is the step or the ledge itself, and the path zigzags. A diagonal
 * step also needs the block above the source head {@link Cell#OPEN}, where a
 * straight step only needs it passable. Along an axis, it may also jump a gap
 * ({@link PathMove#GAP_JUMP}): over 1 to {@link #MAX_GAP} gap columns onto a
 * standable landing on the same level, over up to {@link #MAX_GAP_UP} onto one
 * a level up, or over up to {@link #MAX_GAP} onto one 1 to {@link #MAX_DROP}
 * levels lower. The take-off is {@link Cell#OPEN} from its feet y to y+2, every
 * gap column from the lower of y-1 and the landing feet up to y+2 (no floor,
 * nothing in the arc), the landing from its feet up to the higher of y and the
 * landing feet, plus 2; no door or edge cell anywhere. Landing on the same
 * level or one up, the landing's low top is at most the take-off's high top;
 * one up, its high top is within the jump of it. Landing lower, no gap column
 * has a floor at the landing level: walking off the edge drops there, and there
 * is no gap. A search at {@link Pace#WALK} only jumps 1-block gaps (walked, no
 * sprint); at the other paces, every gap. Cells are the grid's, except where
 * the rule's {@link PathRule#passage} overrides a block the view covers
 * ({@link Passage#OPEN} reads as {@link Cell#OPEN} with no blocked face,
 * {@link Passage#FLOOR} as a full {@link Cell#SOLID} block,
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
 * Story 7.16 adds the parkour jumps, all hinted {@link PathMove#PARKOUR} and
 * all measured by {@code ParkourReachIT}: the leap a player takes that no
 * straight gap describes. Their reach is one model, the flight a body actually
 * makes, and it is {@link ParkourReach}: the apex rises
 * {@link ParkourReach#APEX} blocks over the floor it leaves, a ceiling over the
 * take-off or a swept column caps it to that ceiling's bottom minus the body's
 * height ({@link ParkourReach#BODY}), and the horizontal reach,
 * {@link ParkourReach#REACH} at a walking body's
 * {@link ParkourReach#WALK_REACH}, shrinks with the square root of the apex
 * (flight time does), and a landing raised over the floor takes its rise off
 * the flight too (Story 7.16's "R" refit, measured by {@code ParkourReachIT}'s
 * ledge rows). A landing must sit below the apex by
 * {@link ParkourReach#LANDING_MARGIN} and be reached with the body's box past
 * its near face. A hop the search keeps is recorded in its path with the
 * distance it charged and the apex it flew to, which is what {@code PathWalker}
 * asks again at the pace its body walks: the two read the same law, never their
 * own. Four kinds use it. A <em>diagonal gap</em> lands off both axes, 1 to 3
 * cells on one and 1 to 2 on the other, over columns that are air at the body's
 * feet and head, water at most in the row under them, and hold no floor at its
 * level: the gap it flies. A <em>neo</em> is the same landing with one of those
 * columns a full block, on the take-off's own row: the wall the body swings
 * past, which the grid reads {@link Cell#SOLID} over the whole height the body
 * passes (Story 7.16's review T13: {@link Cell#BLOCKED} is a hazard or no data,
 * nothing to swing past). A pillar in the run's own file the body lands on top
 * of rather than swings round, so it is no wall (Story 7.16's "R" refit). Both
 * land on the take-off's level, and neither leaves a door, an edge cell or a
 * column. A <em>climb jump</em> is a straight gap out of a climbable cell, to
 * the same level or lower, over {@link #MAX_PARKOUR_GAP} columns rather than
 * {@link #MAX_GAP}: the clamp on its speed costs it the widest gap, and the run
 * it never had costs its reach too, which is
 * {@link ParkourReach#CLIMB_EXIT_REACH} and not {@link ParkourReach#REACH}
 * (Story 7.16's CLM rows, {@code hang-*}). A <em>head-hitter</em> is any of
 * these under a ceiling: the block above the body's head needs no longer be air
 * (a slab or a closed trapdoor leaves room for the body alone, and a plate that
 * fills its cell, an open leaf or a door, caps it the same way, while a rung or
 * a vine caps nothing and a wall, post or no data stops the arc), and the
 * capped apex decides how far and how high the jump lands, so a low ceiling
 * leaves a 1-block hop at {@link Pace#FASTEST} and nothing at all at
 * {@link Pace#WALK}: no walking body cleared a capped jump. A gap column,
 * straight or swept, may hold water in the row under the body: it flies over it
 * and lands on the far side, or not at all (it never lands in water, water at
 * its own feet or head or in the sky above them stops the arc, Story 7.16's
 * review T6, and lava is no gap column). Faces are asked for as the body
 * crosses them ({@link #entersFree}), never ahead of a landing it stops at,
 * which is what lets it land under an open trapdoor leaf (a diagonal's landing
 * asks its own two cells for plain air, as the walked diagonal does, Story
 * 7.16's review T2); and the rule allows every swept cell at the feet levels
 * the arc takes it through. A landing with nothing but a leaf under its feet is
 * a landing by that leaf's edge alone: the edge facing the take-off along the
 * hop's dominant axis, unless the ground beyond the landing is as high as its
 * own feet and catches the overshoot ({@link #leafLanding}, Story 7.16's
 * Package A5); the leaf's far edge is then charged the way to it
 * ({@link #farLand}).
 *
 * <p>
 * A body may also sneak through a sneak cell: a {@link Cell#SOLID} floor below,
 * {@link Cell#OPEN} feet, and a {@link Cell#SOLID} head block whose lowest box
 * bottom ({@link CellGrid#bottom}) leaves at least
 * {@link BlockModel#SNEAK_ROOM} blocks over the floor's high top:
 * {@code 2 + bottom(head) - high(floor)} (a top slab over a full block, a full
 * block over a bottom slab). Any head block with a box counts, even one a
 * standing body would fit under, and the floor is a solid block: one sneaking
 * on a scaffolding top sinks through it. A sneak cell is entered and left only
 * by straight walks on the same level ({@link PathMove#SNEAK} into a sneak
 * cell, {@link PathMove#WALK} out of one): neither end's feet are a door, the
 * target is a standable or sneak cell, the rise onto it is walked and no lower
 * than minus the step height, the move crosses no blocked face at the feet and
 * head levels, and, as the body straddles both columns, the higher of the two
 * floors' high tops plus {@link BlockModel#SNEAK_ROOM} is at most the lower of
 * the ceilings ({@code 2 + bottom(head)}) of the ends that are sneak cells (so
 * a full floor next to a bottom-slab sneak cell under a full block is no move).
 * No diagonal, step one level up, drop, gap jump or door move enters or leaves
 * one (a sneaking body backs off edges, so it would never walk off one); a
 * start or goal in one is settled as any other. A start or goal whose feet
 * block is climbable (a ladder, which reads {@link Cell#EDGE}, or a vine, which
 * reads open) and has no floor below settles down the climbable column to its
 * foot (the first block with a floor below, or where the column stops), then
 * takes the usual drop from there: a start as deep as a walked one, a goal
 * {@link #MAX_DROP} blocks at most. Given an exact position, one with no floor
 * below its feet moves to the neighbouring column its box overlaps and stands
 * on first (see {@link #search}): a body leaning in the gap beside a post
 * starts and ends on the ledge it leans back to, not over the void.
 *
 * <p>
 * A body may also pass a post cell: a {@link Cell#SOLID} floor below with feet
 * and head each {@link Cell#OPEN} or {@link Cell#POST} (a fence, a wall, a
 * glass pane, bars, an end rod, a lightning rod or a chain, see
 * {@link BlockModel}), one of them a post. Post cells are entered and left only
 * by straight post moves on the same level, costed a walk at the pace
 * ({@link #postCost()}): the target is a standable or post cell, both ends hold
 * the body with only open or post blocks, the rise onto it is walked, and on
 * one side (tried {@code +1} first) both ends' side columns are
 * {@link Cell#OPEN} at the feet and head, no post one below the feet, and
 * allowed at their feet, and the gap {@link BlockModel#postGap} leaves past
 * both ends' posts is at least {@link BlockModel#POST_SLACK} wide. Leaving a
 * post cell the body came to on a step, the cell before it is a third end of
 * that window (the one the walker aims, p-1, p and p+1), so its side must hold
 * there too and a path never switches sides inside a post cell; after a hop
 * into the cell, that side is the take-off's (Story 7.30). A move out of a post
 * cell keeps the axis the body came on: no path turns at a post cell. No
 * diagonal, step up, drop, gap jump or door move enters or leaves one (a body
 * between posts leaves only along the window it was threaded through: the
 * search models no fall past a post), and no body stands on top of a post (a
 * post is never a floor).
 *
 * <p>
 * A body may also climb a column: a {@link CellGrid#climbable climbable} feet
 * block with a passable head and at least one {@link CellGrid#climbFaces face}
 * to press into (a vine hanging with none is not climbed). Along it up and
 * down, into it from a neighbour at the body's own level, from the floor
 * straight under its foot, and out of it at either end onto a floor, are
 * straight moves hinted {@link PathMove#CLIMB}. A climb cell holding a floor is
 * standable, so a plain walk enters and leaves it and drops out of it; every
 * rise out of one is a climb, never a step up or a walked rise. Out of a
 * column's top onto a floor one level above the body (a bottom slab over a
 * wall's top course, too low to stand in but high enough to stand on), the
 * climb goes one block further, to the feet above that floor. No diagonal walk,
 * step or jump leaves a column, and one enters a column diagonally only as a
 * jump from a standable cell into a foot over a shaft: the cell under it is no
 * place to walk from, neither a block the body stands on nor a cell a floor
 * holds up (the leaf of an open trapdoor under the foot holds the body at the
 * foot's own level, where the leap lands, and leaves no cell under it to walk
 * to). And a body with no floor under it leaves the column by climbing or by a
 * drop, never by a gap jump: a player steps off a rung the moment the fall
 * beats sliding (Story 7.15's decision), while the clamp that keeps its
 * horizontal speed down in a climbable block would cripple the leap. That clamp
 * is why Story 7.16 measures the leap off a rung apart: a body does leave a
 * column by a straight <em>climb jump</em>, hinted {@link PathMove#PARKOUR},
 * onto the same level or a lower one within {@link #MAX_PARKOUR_GAP} columns
 * (see its own paragraph above). A column is entered through the side its press
 * faces look out of: crossing into a ladder's own leaf stays refused, while the
 * wall the leaf is against is free to press into (see {@link #crosses}).
 *
 * <p>
 * A scaffolding block that stands on something (vanilla's {@code bottom=false})
 * reads {@link Cell#SCAFFOLD}: the body hangs inside it (its feet and head
 * blocks pass it) and stands on the block below, since a scaffolding block is
 * the floor of the cell above it. One with nothing under it, held up sideways
 * over air ({@code bottom=true}), is a full floor the body stands on top of. A
 * column of them is thus a place to walk: every cell but that foot stands on
 * the one below, so the body enters, leaves and crosses it with the ordinary
 * walks, steps and drops of a floor, and a body dropped onto a column lands on
 * its top, never inside it. Its two vertical moves are its own, both hinted
 * {@link PathMove#CLIMB}: one level up out of a scaffolding feet block, which
 * the body takes holding jump, and one level down into the scaffolding under
 * its feet, which it sinks into holding sneak. As out of a climbed column, that
 * rise up the blocks is a climb, never a step up, and no diagonal enters or
 * leaves a scaffolding cell: the body hangs in a block one wide, so it falls
 * off the column straight down its side. A body standing on the column's top is
 * on a full block's top, and leaves that cell as it leaves any floor: rises to
 * a neighbouring floor are walked or stepped as anywhere else, diagonals and
 * drops included. A scaffolding cell with no floor under it holds nothing: the
 * usual drop settles a body out of it. Unlike a ladder or a vine, a body
 * standing in scaffolding with no input slides down none: it is never
 * {@link CellGrid#climbable}, and {@link BlockModel#climbFaces} gives it no
 * face to press into (it descends while sneaking, climbs while jumping).
 *
 * <p>
 * A body may also swim the surface of water (Story 7.17's packages S2a, S2b and
 * S3): a {@link Cell#LIQUID} feet cell, a head a standing body fits (any
 * {@link Cell#passable() passable} cell over it — plain {@link Cell#OPEN} air,
 * a {@link Cell#SCAFFOLD} column, or an open trapdoor's {@link Cell#EDGE}
 * plate, so the Jardin's pond with an open trapdoor over its water is a surface
 * cell), and under its feet either more water, which it {@link #swimCell
 * swims}, or a floor it {@link #swimCell wades} on. A {@link Cell#SOLID},
 * {@link Cell#BLOCKED} or {@link Cell#POST} head, a {@link Cell#LIQUID} one
 * (the head under water) and a {@link Cell#DOOR} one are not: a wooden door's
 * lower half needs a solid block beneath it, so a DOOR can never stand over a
 * liquid cell and its head is refused. On the water's own level surface cells
 * are entered and left by straight moves, and crossed diagonally: a
 * {@link PathMove#SWIM} from a standable floor beside the water at its own
 * level, straight or diagonal to the next surface cell, and a
 * {@link PathMove#WALK} out onto a standable floor at the water's level again.
 * Every such move is asked of the faces at both the feet and the head (see
 * {@link #crosses}): a move into or out of a cell through its head plate's face
 * is refused, and — as on dry land, where no move may finish with a plate
 * behind it (the momentum rule {@link #crosses} applies to the cell entered) —
 * a plate on a water cell's far side refuses entry from that side too; a
 * diagonal's two side columns hold water or air at the feet and a floatable
 * head with no plate in the corner it sweeps, the rule asked of every cell
 * crossed. Package S2b joins the two other ends of a pool to that model. A body
 * walks off a bank <em>down into</em> the water under it: the straight drop
 * ends on a column's surface cell as it ends on a floor, costed the dry fall of
 * the same height and asked of the rule at every cell it crosses; a surface
 * cell stops the fall there, no deeper under the bank than a floor may be
 * ({@link #maxDrop}), a liquid cell that is no surface cell still stops the
 * loop, and the diagonal drop stays dry. And it climbs <em>up out of</em> the
 * water onto a bank higher than the water's own level (see {@link #bankExit}):
 * the target is standable one or two levels up, over a plain {@link Cell#SOLID}
 * floor whose top stands above the bottom of the top water block by more than 0
 * — the same-level exit is the {@link PathMove#WALK} above — and at most
 * {@link SwimReach#BANK_RISE_MAX}, the body's own column is passable up to its
 * new head, the move crosses no blocked face at any level it rises through, and
 * the rule allows the target: the walker's dip-and-rise, hinted
 * {@link PathMove#STEP_UP} and costed {@link SwimReach#EXIT_STAND_TICKS}. A
 * floating body has no floor to push from, so it takes no jump off the water
 * and no hop into it, and neither move leaves or enters it diagonally. But a
 * start or a goal standing in water settles to the surface cell of its column
 * (package S3, see {@link #settle}): it rises through water to the first
 * surface cell within {@link #MAX_RISE} levels, keeps its x and z, and that
 * cell is the path's first point — the rise is not a move, the walker reaches
 * it by holding jump (package W0), and a column with no surface within reach is
 * left unreachable. Water runs slower than land at every pace, so each crossed
 * cell costs its block at the speed {@link SwimReach} measured for it at the
 * pace, and a move over two cells of different kinds pays the dearer: straight
 * that cost, diagonal it times {@link #DIAGONAL_COST}.
 *
 * <h2>Costs</h2>
 *
 * <p>
 * Costs are travel times at the search's {@link Pace}, in walk units (walking
 * one block costs 1, as {@link PathRule#cost} assumes): every move costs the
 * ticks it takes, multiplied by {@link #TICK}. A walked move covers its planar
 * distance at the pace's ground speed ({@link #WALK_SPEED},
 * {@link #SPRINT_SPEED} or {@link #CHAIN_SPEED}), a move over the water's
 * surface at the slower speed {@link SwimReach} measured for it at this pace,
 * and a bank climbed out of the water the {@link SwimReach#EXIT_STAND_TICKS}
 * ticks of the walker's dip-and-rise; a jump costs its flight, measured by
 * {@code
 * ParkourReachIT} at {@link #HOP_TICKS} ticks level, {@link #RISE_TICKS} one
 * block up, {@link #CAPPED_TICKS} under a ceiling that caps the apex, and
 * longer the further it drops, whatever the pace — the arc, not the run, is
 * what a jump spends. A leap out of a climbable column pays the
 * {@link #CLIMB_RUN_UP_TICKS} its clamp costs it. Sneaking and climbing run at
 * their own speed, the same at every pace: a body in a column is clamped,
 * whatever keys it holds. The heuristic is the straight-line distance to the
 * goal at the cheapest cost per block any of these moves reaches, so it never
 * overestimates; the open set weights it by a stated factor (default
 * {@link #WEIGHT}, a bounded weighted A*), which settles a node sooner at the
 * price of a path provably no dearer than that factor times the cheapest (Story
 * 7.16's PF-3).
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

	/**
	 * The highest drop a path may take where falls do damage, in blocks: the height
	 * that costs no health. A jump lands no lower in any world.
	 */
	static final int MAX_DROP = 3;

	/**
	 * The highest drop a path may walk off where the world does no fall damage, in
	 * blocks (Story 7.19): {@link AStarPathFinder#DEFAULT_MARGIN}, the depth the
	 * snapshot surely holds under both ends of a path, the landing's floor one
	 * level under it included. {@link #DROP_TICKS} prices no deeper one.
	 */
	static final int MAX_HARMLESS_DROP = 16;

	/**
	 * The most levels a start or a goal standing in water may rise to reach its
	 * column's surface cell (Story 7.17's package S3, see {@link #settle}):
	 * {@link SwimReach#MAX_RISE}, the tighter of the two bounds derived there —
	 * half a breath of the rise a walked body swims, and what a finder built with
	 * {@link AStarPathFinder#DEFAULT_MARGIN} can see of the world. A column deeper
	 * than it finds no surface within reach and is left to the dry {@link #settle}
	 * rules, so no path crosses it.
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
	 * A player's speed on flat ground with headroom once its sprint-jumps chain, in
	 * blocks per tick: what {@link fr.nekotine.core.navigation.Pace#FASTEST} runs
	 * at, measured over an 18-block lane by {@code ParkourReachIT}'s
	 * {@code run-fastest} row. The chain needs 15 ticks to build up, where
	 * sprinting alone needs 7.
	 */
	static final double CHAIN_SPEED = 0.36;

	/**
	 * How far a chain-jumped stretch must run, in blocks, for a walked block to be
	 * costed at {@link #CHAIN_SPEED}: the headroom a sprint-jump needs to chain,
	 * which is {@link fr.nekotine.core.navigation.PathWalker}'s own reach of the
	 * same name. The search mirrors the walker's drive condition — a straight, flat
	 * run with headroom this far — rather than a body's path history (Story 7.16's
	 * PF-2).
	 */
	static final double CHAIN_REACH = 5.0;

	/**
	 * The default how far the priority is inflated: the open set orders by
	 * {@code g +
	 * weight · h}, a bounded weighted A* (Story 7.16's PF-3). {@link #heuristic}
	 * itself stays the unweighted, admissible octile bound — only the ordering is
	 * weighted — so the search trades a little path cost for far fewer expansions
	 * on hole-heavy maps where the admissible heuristic alone over-explores the
	 * ellipse the cheap flights buy. Because {@code h} is admissible and consistent
	 * off a capped arc and the goal is settled when it is popped, every path
	 * returned is at most {@code weight} times the cheapest: the classic
	 * suboptimality bound of weighted A*. Re-opening a cheaper node (PF-4a) is kept
	 * and can only tighten that, never widen it: it drives a returned cost down
	 * toward the true optimum where a ceiling-capped arc had made the first route
	 * dearer, so the bound still holds with the weight on. This constant is the
	 * weight a plain {@code search} uses; each {@link AStarSearch} carries its own
	 * {@link #weight}, so a caller that wants another (a test computing an exact
	 * reference path at 1) passes it to the weighted overload rather than mutating
	 * shared state — searches run on several threads and a mutable static would
	 * race.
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

	/**
	 * The cost of one tick of travel, in walk units: what a body walks in a tick at
	 * {@link #WALK_SPEED}. Every move is costed as the ticks it takes, so its cost
	 * is its time multiplied by this.
	 */
	static final double TICK = WALK_COST * WALK_SPEED;

	/**
	 * Ticks a jump's flight lasts when it comes down where it left the ground: the
	 * gap, flat, water, diagonal and neo rows of {@code ParkourReachIT} are all 11,
	 * walking or sprinting, however far the arc carries the body.
	 */
	static final double HOP_TICKS = 11;

	/**
	 * Ticks a flight lasts that comes down one block above the floor it left: the
	 * {@code step-up}, {@code rise-1-1}, {@code rise-1-2} and room-3 window rows,
	 * at both paces.
	 */
	static final double RISE_TICKS = 8;

	/**
	 * The cost of a step up one level: a jump's whole flight is {@link #RISE_TICKS}
	 * ticks, and the block it crossed is inside that flight, measured at both paces
	 * by {@code ParkourReachIT}'s {@code step-up} and {@code rise-1-*} rows.
	 */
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
	 * pace), plus 8, so that 1 to 3 blocks cost what they did before Story 7.19.
	 * The true price is estimated 2 to 6 ticks lower.
	 */
	static final double[] DROP_TICKS = {13, 15, 17, 18, 20, 21, 22, 23, 24, 25, 26, 26, 27, 28, 29, 30};

	/**
	 * Ticks a hop whose apex a ceiling caps lasts: the head meets the ceiling on
	 * the way up and the body comes down straight off it ({@code ParkourReachIT}'s
	 * {@code ceil-2-1}, {@code secretariat} and {@code win-25} rows, all 3).
	 */
	static final double CAPPED_TICKS = 3;

	/**
	 * How far past its flight's ticks the leap out of a climbable column costs, in
	 * ticks: the clamp on a body inside the block leaves the jump with no run, and
	 * {@code ParkourReachIT}'s {@code climb-1} to {@code climb-3-fast} rows flew 13
	 * where the same leap off the ground flies 11.
	 */
	static final double CLIMB_RUN_UP_TICKS = 2;

	/** The widest gap a path may jump on the same level or lower, in blocks. */
	static final int MAX_GAP = 3;

	/** The widest gap a path may jump onto a block one level up, in blocks. */
	static final int MAX_GAP_UP = 2;

	/**
	 * The widest gap a parkour jump clears, in columns: Story 7.16's
	 * {@code ParkourReachIT} landed every 1 and 2 column gap it drove and fell in
	 * the pit at 3, whether the landing was a level up or the body's own.
	 */
	static final int MAX_PARKOUR_GAP = 2;

	/**
	 * One block climbed up is a flight of {@code 1 / CLIMB_UP_SPEED} ticks at this
	 * speed, at every pace: a body in a column is clamped, whatever keys it holds.
	 */
	static final double CLIMB_UP_COST = TICK / CLIMB_UP_SPEED;

	/**
	 * One block slid or climbed down, in walk units, at {@link #CLIMB_DOWN_SPEED}
	 * blocks per tick.
	 */
	static final double CLIMB_DOWN_COST = TICK / CLIMB_DOWN_SPEED;

	/**
	 * How far the box of a body centred on an open trapdoor's panel hangs over the
	 * next column, in blocks.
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

	/**
	 * How close to a neighbouring column's floor top a start or goal must be to
	 * move to that column, in blocks (a body standing in the gap beside a post).
	 */
	private static final double FLOOR_TOP_TOLERANCE = 0.01;

	private static final byte CLOSED = 1;

	private static final byte RULE_KNOWN = 2;

	private static final byte RULE_ALLOWED = 4;

	private static final PathMove[] MOVES = PathMove.values();

	/**
	 * The outcome of a search: feet block positions, the start first, with the move
	 * that reaches each one; how many nodes the search expanded and the cost of the
	 * returned path (see {@link SearchStats}). For each node reached by a parkour
	 * hop, {@link #hopCharged} carries what {@link ParkourReach} charged the flight
	 * and {@link #hopApex} how high it rose, {@code 0} where the node has no such
	 * hop: {@code PathWalker} asks the same law at the pace its body walks (Story
	 * 7.16's review, W1). {@link #hopPlate} says what the hop left from, a full
	 * block or the side of a leaf's plate it stood on (Story 7.16's review, W5).
	 */
	record Result(int[] xs, int[] ys, int[] zs, PathMove[] moves, double[] hopCharged, double[] hopApex, int[] hopPlate,
			boolean reached, int expanded, double cost) {

		int size() {
			return xs.length;
		}
	}

	private final PassageGrid grid;

	/** How high the body walks up without jumping, in blocks. */
	private final double step;

	/**
	 * The highest drop this search walks off, or settles a start by, in blocks:
	 * {@link #MAX_DROP}, or {@link #MAX_HARMLESS_DROP} where the world does no fall
	 * damage. Jumps and the goal keep {@link #MAX_DROP}.
	 */
	private final int maxDrop;

	private final BlockView view;

	private final PathRule rule;

	/**
	 * The pace's speed along the ground, in blocks per tick: what a walked move
	 * covers the body's planar distance at. For {@link Pace#FASTEST} this is the
	 * plain sprint: only a block the body chain-jumps (see {@link #chainScale})
	 * runs faster, and those are priced separately.
	 */
	private final double ground;

	/** Walking speed over {@link #ground}: the cost of a block of ground travel. */
	private final double scale;

	/**
	 * Whether this pace chain-jumps a straight stretch at {@link #CHAIN_SPEED}:
	 * {@code true} only for {@link Pace#FASTEST}. A walked block costs
	 * {@link #chainScale} where the stretch runs and {@link #scale} elsewhere.
	 */
	private final boolean chains;

	/**
	 * The cost of a block walked on a chain-jumped stretch: walking speed over
	 * {@link #CHAIN_SPEED}. Equal to {@link #scale} at the paces that never chain.
	 */
	private final double chainScale;

	/**
	 * The cost of one block swum at this pace: walking speed over the forward speed
	 * {@link SwimReach} measured for a surface cell with water under its feet
	 * ({@link SwimReach#SURFACE_SPEED}, or {@link SwimReach#SWIM_SPEED} at the
	 * sprinting paces). Story 7.17's package S2a.
	 */
	private final double swimScale;

	/**
	 * The cost of one block waded at this pace: the same over a surface cell's
	 * standing speed ({@link SwimReach#WADE_SPEED} or
	 * {@link SwimReach#WADE_FAST_SPEED}) — knee-deep water, feet on the floor under
	 * it.
	 */
	private final double wadeScale;

	/**
	 * This pace's cheapest flight speed in octile-blocks per tick: its widest gap
	 * jump, {@link #maxGap} columns plus the landing, over one
	 * {@link #HOP_TICKS}-tick flight. The farthest move the pace offers, and the
	 * floor of the heuristic.
	 */
	private final double hop;

	/** The widest gap this search jumps. */
	private final int maxGap;

	/**
	 * The heuristic weight {@link #run} and {@link #relax} order the open set by:
	 * {@code g + weight · h}. Fixed per search (a final field, never shared state)
	 * so concurrent searches cannot affect one another; {@link #WEIGHT} is the
	 * value a plain {@code search} passes, and the weighted overload passes another
	 * (a test's exact reference path at 1).
	 */
	private final double weight;

	/**
	 * How far this pace's jump carries at its full apex, before a ceiling caps it:
	 * {@link ParkourReach#REACH} or {@link ParkourReach#WALK_REACH}.
	 */
	private final double parkourReach;

	/**
	 * How far this pace's leap out of a climbable column carries at its full apex,
	 * before a ceiling caps it: {@link ParkourReach#CLIMB_EXIT_REACH} or
	 * {@link ParkourReach#CLIMB_EXIT_WALK_REACH}, measured with the same pace as
	 * {@link #parkourReach} is (Story 7.16's CLM).
	 */
	private final double climbExitReach;

	/**
	 * Whether this pace's body clears a jump a ceiling caps: {@code ParkourReachIT}
	 * landed every head-hitter it drove at a sprint and fell in none of them
	 * walking.
	 */
	private final boolean jumpsUnderACeiling;

	/**
	 * The cost of a block of octile travel at the fastest per-block speed any of
	 * this pace's moves reaches — its chained sprint-jump or its farthest flight,
	 * whichever runs faster: the factor of the octile heuristic, which is therefore
	 * never more than the time the way to the goal takes on an uncapped route. A
	 * ceiling-capped flight is cheaper still and does break the bound there; the
	 * search re-opens such nodes to keep the path optimal (Story 7.16's PF-4a).
	 */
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

	/**
	 * What the {@link PathMove#PARKOUR} hop into each node charged its arc
	 * ({@link ParkourReach#charged}) and with what apex it flew: recorded beside
	 * the relax that adopts the hop, so {@code PathWalker} replays the same hop at
	 * its own pace (Story 7.16's review, W1). {@code 0} marks a node no parkour hop
	 * was ever offered to.
	 */
	private double[] hopCharged = new double[256];

	/** The apex of that same hop, in blocks over the floor it left. */
	private double[] hopApex = new double[256];

	/**
	 * The take-off floor of that same hop, one of
	 * {@link ParkourReach#TAKE_OFF_BLOCK} or its plate codes: a hop off a leaf's
	 * plate leaves from the plate's band, and the walk seams it there (Story 7.16's
	 * review, W5).
	 */
	private byte[] hopPlate = new byte[256];

	private int[] heapIndex = new int[256];

	private int[] heap = new int[256];

	private int heapSize;

	private int gx;

	private int gy;

	private int gz;

	/**
	 * Story 7.16's review T8: the 4×4 columns of the {@link #diagonalParkour}
	 * direction being read, as bits {@code a * 4 + b}, of those whose row under the
	 * body is air or water, which are all a diagonal hop can call void. -1 before
	 * the direction has been read.
	 */
	private int sweptVoids = -1;

	private AStarSearch(PassageGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int maxDrop) {
		this.weight = weight;
		this.maxDrop = maxDrop;
		this.grid = grid;
		this.view = view;
		this.rule = rule;
		this.step = stepHeight;
		if (pace == Pace.WALK) {
			ground = WALK_SPEED;
			chains = false;
			maxGap = 1;
			parkourReach = ParkourReach.WALK_REACH;
			climbExitReach = ParkourReach.CLIMB_EXIT_WALK_REACH;
			jumpsUnderACeiling = false;
		} else {
			// Story 7.16's PF-2: FASTEST runs a walked block at the chained
			// sprint-jump speed only where {@link fr.nekotine.core.navigation.PathWalker}
			// would chain a jump across it — a straight, flat stretch with headroom
			// (see {@link #chained}). Off such a stretch it costs plain sprinting, and
			// SPRINT never chains, so this pace's ground speed is the sprint for both.
			// The run-up a hop needs is the same 7 ticks at every pace, ParkourReachIT.
			ground = SPRINT_SPEED;
			chains = pace == Pace.FASTEST;
			maxGap = MAX_GAP;
			parkourReach = ParkourReach.REACH;
			climbExitReach = ParkourReach.CLIMB_EXIT_REACH;
			jumpsUnderACeiling = true;
		}
		scale = WALK_COST * WALK_SPEED / ground;
		chainScale = WALK_COST * WALK_SPEED / CHAIN_SPEED;
		// The surface water of Story 7.17's package S2a: SwimReach measured each
		// pace's crossing speed, walked and sprinted. The paces share the two
		// numbers: a walked body glides head-dry or skims a wade, a sprinted one
		// swims or keeps its land stride a little wet, and no pace's water speed
		// reaches that pace's own dry ground speed.
		double swimSpeed = pace == Pace.WALK ? SwimReach.SURFACE_SPEED : SwimReach.SWIM_SPEED;
		double wadeSpeed = pace == Pace.WALK ? SwimReach.WADE_SPEED : SwimReach.WADE_FAST_SPEED;
		swimScale = WALK_COST * WALK_SPEED / swimSpeed;
		wadeScale = WALK_COST * WALK_SPEED / wadeSpeed;
		// The farthest full flight is the widest gap jump: {@code maxGap} columns of
		// void crossed onto the block past them, so {@code maxGap + 1} blocks of
		// octile ground over {@link #HOP_TICKS} ticks — the pace's cheapest per-block
		// move, which is faster still than any walked block. The swim and the wade
		// are the slowest moves this pace has, not the fastest (Story 7.17's package
		// S2a), and enter the bound only to keep it one if a re-measure changes that.
		// Story 7.17's package S2b adds two dearer moves still, so neither sets the
		// bound and the octile heuristic stays a lower bound across them: a drop, dry
		// or into water, costs {@link #DROP_TICKS}'s 13 ticks at least for its one
		// block, more the deeper it falls (2.8 walk units and up, where no pace's
		// cheapest block costs more than the 1 a walked one does; the heuristic counts
		// no height, so a deep fall brings it no nearer), and the bank climb out of it
		// {@link SwimReach#EXIT_STAND_TICKS}'s 64 (14).
		hop = (maxGap + 1) / HOP_TICKS;
		cheapest = WALK_COST * WALK_SPEED
				/ Math.max(Math.max(chains ? CHAIN_SPEED : ground, hop), Math.max(swimSpeed, wadeSpeed));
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
	 * slab or a dirt path) moves up one block first; one with no floor below (e.g.
	 * mid-jump) moves down to the first standable block within {@link #maxDrop}
	 * blocks for a start, {@link #MAX_DROP} for a goal, if any; one whose feet
	 * block is climbable (a ladder or vine) settles down its column first, then
	 * drops as before. One standing in a scaffolding block keeps its level (the
	 * block below holds it) unless it is a column's foot over a void, and then
	 * drops as any other. One whose feet or head block is a post over a floor
	 * (passing a post) keeps its level.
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
		return search(grid, view, rule, pace, stepHeight, WEIGHT, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * {@link #search(CellGrid, BlockView, PathRule, Pace, double, int, int, int, int, int, int, int)}
	 * at a chosen heuristic {@code weight} rather than the default {@link #WEIGHT}:
	 * the open set orders by {@code g + weight · h}, so every path is within
	 * {@code weight} of the cheapest. Package-private for a caller that wants an
	 * exact reference path (weight 1) alongside the weighted one; the weight is
	 * carried per search, never written to shared state.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		return search(grid, view, rule, pace, stepHeight, weight, MAX_DROP, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * The same, walking off drops of up to {@code maxDrop} blocks (see
	 * {@link #answer}).
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double weight,
			int maxDrop, int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		check(budget, pace, stepHeight);
		return new AStarSearch(new PassageGrid(grid, view, rule), view, rule, pace, stepHeight, weight, maxDrop)
				.answer(pace, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * {@link #search(CellGrid, BlockView, PathRule, Pace, double, int, int, int, int, int, int, int)}
	 * from and to exact positions, whose feet block is the one holding them. A
	 * start or goal with no floor below its feet block, and which is not falling
	 * (its feet are within {@link #FLOOR_TOP_TOLERANCE} of a neighbouring column's
	 * floor top), moves to that column first: the one the body's box,
	 * {@link BlockModel#BODY_HALF_WIDTH} blocks wide on each side of its centre,
	 * overlaps, that it may enter (standable or a post cell), the largest overlap,
	 * x before z on a tie. A body leaning in the gap beside a post therefore starts
	 * and ends on the ledge it leans back to, not over the void, and a path planned
	 * from there agrees with the one it came on. A start with a floor of its own
	 * moves there too when no move at all leaves its cell; a goal does not.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, Pace pace, double stepHeight, double sx,
			double sy, double sz, double gx, double gy, double gz, int budget) {
		return search(grid, view, rule, pace, stepHeight, MAX_DROP, sx, sy, sz, gx, gy, gz, budget);
	}

	/**
	 * The same, walking off drops of up to {@code maxDrop} blocks:
	 * {@link #MAX_DROP}, or {@link #MAX_HARMLESS_DROP} where the world does no fall
	 * damage (see {@link #answer}).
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
		// No move leaves the start: a body whose centre came to rest in the cell of a
		// pane stands on the floor beside it
		int[] beside = search.besideOn(sx, sy, sz);
		if (Arrays.equals(beside, start)) {
			return result;
		}
		return new AStarSearch(new PassageGrid(grid, view, rule), view, rule, pace, stepHeight, WEIGHT, maxDrop)
				.answer(pace, beside[0], beside[1], beside[2], goal[0], goal[1], goal[2], budget);
	}

	/**
	 * Settles both ends and runs the search. A goal keeps {@link #MAX_DROP}: a
	 * player jumping over a shaft is not at its bottom. A search with deeper drops
	 * that does not reach the goal is run again at {@link #MAX_DROP}, from the same
	 * settled start and with a budget of its own, and that answer is given: the
	 * position nearest an unreachable goal may be the bottom of a pit with no way
	 * out (Story 7.19). Its node count is that of both searches.
	 */
	private Result answer(Pace pace, int sx, int sy, int sz, int gx, int gy, int gz, int budget) {
		int startY = settle(grid, maxDrop, sx, sy, sz);
		int goalY = settle(grid, MAX_DROP, gx, gy, gz);
		var result = run(sx, startY, sz, gx, goalY, gz, budget, 0);
		return result.reached() || maxDrop == MAX_DROP
				? result
				: new AStarSearch(grid, view, rule, pace, step, weight, MAX_DROP).run(sx, startY, sz, gx, goalY, gz,
						budget, result.expanded());
	}

	/**
	 * {@link #search(CellGrid, BlockView, PathRule, Pace, double, double, double, double, double, double, int)}
	 * at {@link Pace#WALK} and {@link AStarPathFinder#VANILLA_STEP_HEIGHT}.
	 */
	static Result search(CellGrid grid, BlockView view, PathRule rule, double sx, double sy, double sz, double gx,
			double gy, double gz, int budget) {
		return search(grid, view, rule, Pace.WALK, AStarPathFinder.VANILLA_STEP_HEIGHT, sx, sy, sz, gx, gy, gz, budget);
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
	 * @return the block a body at that exact position stands on, for
	 *         {@link #settle}: its feet block when a floor holds it, else the
	 *         neighbouring column on its feet level it stands on (see
	 *         {@link #search}), or its own feet block when it stands on none of
	 *         them, and falls as it does
	 */
	private int[] stoodOn(double x, double y, double z) {
		int fx = (int) Math.floor(x);
		int fy = (int) Math.floor(y);
		int fz = (int) Math.floor(z);
		return holds(fx, fy - 1, fz) ? new int[]{fx, fy, fz} : besideOn(x, y, z);
	}

	/**
	 * @return the neighbouring column on its feet level that a body at that exact
	 *         position stands on, or its own feet block when it stands on none
	 */
	private int[] besideOn(double x, double y, double z) {
		int fx = (int) Math.floor(x);
		int fy = (int) Math.floor(y);
		int fz = (int) Math.floor(z);
		double half = BlockModel.BODY_HALF_WIDTH;
		// The body's box reaches half a block past its centre, so it overlaps a
		// neighbour column when it stands within that of the face between them.
		double west = half - (x - fx);
		double east = (x - fx) - (1 - half);
		double north = half - (z - fz);
		double south = (z - fz) - (1 - half);
		int bx = fx;
		int bz = fz;
		double best = 0;
		// The overlaps are tried x before z, and a larger one alone replaces the best:
		// x wins a tie, and at most one column per axis overlaps the box.
		for (int s = 0; s < 4; s++) {
			double overlap = s == 0 ? west : s == 1 ? east : s == 2 ? north : south;
			if (overlap <= best) {
				continue;
			}
			int nx = s == 0 ? fx - 1 : s == 1 ? fx + 1 : fx;
			int nz = s < 2 ? fz : s == 2 ? fz - 1 : fz + 1;
			if (standsOn(y, fy, nx, nz, overlap) > 0) {
				best = overlap;
				bx = nx;
				bz = nz;
			}
		}
		return new int[]{bx, fy, bz};
	}

	/**
	 * @param overlap
	 *            how far the body's box reaches into the column (nx, nz) on its
	 *            feet level
	 * @return that overlap when the body stands on that column, 0 when it does not
	 */
	private double standsOn(double y, int ny, int nx, int nz, double overlap) {
		if (standable(nx, ny, nz) || postCell(nx, ny, nz)) {
			// The floor's top in world coordinates, which the body's feet are on.
			double top = ny - 1 + grid.high(nx, ny - 1, nz);
			return Math.abs(y - top) <= FLOOR_TOP_TOLERANCE ? overlap : 0;
		}
		return 0;
	}

	/**
	 * @return the feet y a body at that block stands at, see {@link #search}.
	 *
	 *         <p>
	 *         A body whose feet cell is water settles to the surface cell of its
	 *         own column (Story 7.17's package S3): it rises through
	 *         {@link Cell#LIQUID} cells to the first {@link #swimCell surface cell}
	 *         within {@link #MAX_RISE} levels and stands there, keeping its x and
	 *         z. A body already floating at the surface stays on that cell, not on
	 *         the air lifted one above the water. The rise is <em>not a move</em>:
	 *         the start node is the surface cell and the path's first point is that
	 *         cell, so no path step is spent climbing to it — the walker gets there
	 *         by holding jump (package W0), the same way it exits a pool. A column
	 *         with no surface within {@link #MAX_RISE} (water up to a solid
	 *         ceiling, or deeper than {@link #MAX_RISE}) is left to the dry rules
	 *         below, so the search finds no way out of it. The same settling reads
	 *         a goal in water. A waterlogged block is not {@link Cell#LIQUID} (it
	 *         reads {@link Cell#BLOCKED} or as its own shape), so nothing changes
	 *         for one.
	 *
	 *         <p>
	 *         A body in the air falls to the first floor within {@code maxDrop}
	 *         blocks, or, where that is deeper than {@link #MAX_DROP}, to the
	 *         surface cell its fall ends on (Story 7.19).
	 */
	private static int settle(CellGrid grid, int maxDrop, int x, int y, int z) {
		// A body whose feet or head is in a post cell over a floor (in the gap by a
		// post) keeps that cell: a post move enters and leaves it.
		if (holds(grid, x, y - 1, z) && (grid.cell(x, y, z) == Cell.POST || grid.cell(x, y + 1, z) == Cell.POST)) {
			return y;
		}
		// A body in a climbable block with no floor below (a ladder or vine) slides
		// to the foot of the column before the usual checks drop it further.
		while (grid.climbable(x, y, z) && grid.cell(x, y, z).passable() && !holds(grid, x, y - 1, z)) {
			y--;
		}
		// A body in water rises to its column's surface cell within MAX_RISE (Story
		// 7.17's package S3): the top water block whose head a standing body fits. The
		// rise is not a move — the node simply stands at the surface, not one below.
		for (int rise = 0; rise <= MAX_RISE && grid.cell(x, y + rise, z) == Cell.LIQUID; rise++) {
			if (swimCell(grid, x, y + rise, z)) {
				return y + rise;
			}
		}
		if (!grid.cell(x, y, z).passable()) {
			return grid.cell(x, y + 1, z).passable() && grid.cell(x, y + 2, z).passable() ? y + 1 : y;
		}
		if (!holds(grid, x, y - 1, z)) {
			for (int drop = 1; drop <= maxDrop; drop++) {
				if (maxDrop > MAX_DROP && swimCell(grid, x, y - drop, z)) {
					return y - drop;
				}
				if (!grid.cell(x, y - drop, z).passable()) {
					break;
				}
				if (holds(grid, x, y - drop - 1, z)) {
					return y - drop;
				}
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
		return path(best, reached, before + expanded);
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
		if (postCell(x, y, z)) {
			// Out of a post cell: only straight post moves on the same level.
			for (int i = 0; i < 4; i++) {
				postMove(current, x, y, z, i, top);
			}
			return;
		}
		if (swimCell(x, y, z)) {
			// Out of a surface cell (Story 7.17's packages S2a and S2b): the swim moves
			// on the water's own level, and the bank climbs out of it. A floating body
			// has no floor to push from: it jumps off none and drops into none, and what
			// rises out of one is the walker's dip-and-rise, never a plain step up (see
			// {@link #bankExit}).
			for (int i = 0; i < 4; i++) {
				swimMove(current, x, y, z, i);
				bankExit(current, x, y, z, i);
			}
			swimDiagonals(current, x, y, z);
			return;
		}
		// Out of a climb cell: up and down its column, onto the floor beside it, off
		// its last rung onto the floor below, or off it into a fall, the way off any
		// other block (Story 7.15's decision: a player takes the drop when it is
		// quicker than sliding). Vanilla clamps a body's horizontal speed while its
		// feet stand in a climbable block, so no climb cell takes a gap jump: it
		// would leap crippled and fall short. Story 7.16 lets it take a parkour jump
		// instead, measured off a ladder and shorter than a plain one by that clamp:
		// 2 columns, not 3.
		boolean climbing = climbCell(x, y, z);
		boolean scaffolding = grid.cell(x, y, z) == Cell.SCAFFOLD;
		if (climbing) {
			if (climbCell(x, y + 1, z)) {
				relax(current, x, y + 1, z, PathMove.CLIMB, CLIMB_UP_COST);
			}
			if (climbCell(x, y - 1, z)) {
				relax(current, x, y - 1, z, PathMove.CLIMB, CLIMB_DOWN_COST);
			} else if (standable(x, y - 1, z)) {
				// Off the bottom rung onto the floor under it: the column of a ladder
				// hung over the floor (the Camion's) has no cell of its own to walk into,
				// so a body climbing down its rungs leaves it by sliding off the last one.
				relax(current, x, y - 1, z, PathMove.CLIMB, CLIMB_DOWN_COST);
			}
		} else if (climbCell(x, y + 1, z) && standable(x, y, z)) {
			// Up into a column whose foot is the body's own head block: a ladder whose
			// lowest rung is above the floor. The body jumps, held toward the leaf, and
			// the rungs take it. Costed a jumped walk, never a walked climb.
			relax(current, x, y + 1, z, PathMove.CLIMB, STEP_UP_COST);
		}
		// Out of or into a scaffolding column: one level up out of a scaffolding feet
		// block (the body holds jump), one level down into the scaffolding under its
		// feet (it holds sneak). A column needs no other move to be entered or left:
		// every cell of it stands on the one below, so the body walks in, out and off
		// its top as it would on a floor. Its foot over a void holds nothing, and no
		// body climbs into it from below: the block jumps it onto its own top.
		if (scaffolding && standable(x, y + 1, z)) {
			relax(current, x, y + 1, z, PathMove.CLIMB, CLIMB_UP_COST);
		}
		if (grid.cell(x, y - 1, z) == Cell.SCAFFOLD && standable(x, y - 1, z)) {
			relax(current, x, y - 1, z, PathMove.CLIMB, CLIMB_DOWN_COST);
		}
		for (int i = 0; i < 4; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			int exit = FACES[i];
			int entry = FACES[(i + 2) & 3];
			// The body leaves such a panel before it meets the next cell, and only a body
			// on the ground is lifted by its step height (Story 7.29).
			boolean offANearPanel = !climbing
					&& takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_NEAR_PLATE;
			if (standable(nx, y, nz)) {
				double rise = grid.low(nx, y - 1, nz) - top;
				int how = rise(rise, inner(nx, y - 1, nz));
				if (climbing && rise > EPSILON) {
					// Onto a floor beside the column, above the body's feet: a climb,
					// never a walked rise.
					if (grid.cell(x, y + 2, z).passable() && crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
						relax(current, nx, y, nz, PathMove.CLIMB, CLIMB_UP_COST);
					}
				} else if (how == WALKED
						? crosses(x, z, nx, nz, exit, entry, y, y + 1)
						: how == JUMPED && grid.cell(x, y + 2, z).passable() && grid.cell(nx, y + 2, nz).passable()
								&& crosses(x, z, nx, nz, exit, entry, y, y + 2)) {
					boolean door = grid.cell(nx, y, nz) == Cell.DOOR;
					double cost = door
							? DOOR_COST * scale
							: how == JUMPED
									? STEP_UP_COST
									: WALK_COST * (chained(x, y, z, nx - x, nz - z) ? chainScale : scale);
					relax(current, nx, y, nz, door ? PathMove.DOOR : PathMove.WALK, cost);
				}
			} else if (sneakable(nx, y, nz)) {
				sneakMove(current, x, y, z, i, top);
			} else if (postCell(nx, y, nz)) {
				postMove(current, x, y, z, i, top);
			} else if (climbCell(nx, y, nz) && crosses(x, z, nx, nz, exit, entry, y, y + 1)
					&& !(takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_SIDE_PLATE
							&& grid.faces(x, y - 1, z) == grid.faces(nx, y, nz))) {
				// Into the column at the body's own level (a cell with a floor is
				// standable: a plain walk enters it), but not off a panel on the ladder's
				// own face: the ladder pushes the body off its top (Story 7.29).
				relax(current, nx, y, nz, PathMove.CLIMB, WALK_COST);
			} else if (standable(x, y, z) && swimCell(nx, y, nz) && crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
				// Into the water at the body's own level (Story 7.17's package S2a):
				// where a bank's floor ends the surface begins, and the body pays the
				// water's cost for the block it crosses into. Water one level lower is
				// the fall the branch below ends on a surface cell (package S2b).
				relax(current, nx, y, nz, PathMove.SWIM, waterCost(nx, y, nz));
			} else if (standable(nx, y + 1, nz)) {
				if (climbing) {
					// The top exit: up and off the column, never a step up. By then the
					// body stands past its leaf: only the levels above it are crossed.
					// And it steps onto a floor block, never onto a plate's edge: a leaf
					// is a floor a body walks along, drops onto and leaps into the rungs
					// above, but a top exit drives the body off its rung into the cell's
					// centre, where the air the plate stands at the edge of holds nothing.
					if (grid.cell(nx, y, nz).floor() && grid.cell(x, y + 2, z).passable()
							&& crosses(x, z, nx, nz, exit, entry, y + 1, y + 2)) {
						relax(current, nx, y + 1, nz, PathMove.CLIMB, CLIMB_UP_COST);
					}
				} else {
					int how = rise(1 + grid.low(nx, y, nz) - top, inner(nx, y, nz));
					if (how != NO_MOVE && !(how == WALKED && offANearPanel) && grid.cell(x, y + 2, z).passable()
							&& crosses(x, z, nx, nz, exit, entry, y, y + 2)) {
						relax(current, nx, y + 1, nz, PathMove.STEP_UP,
								how == WALKED ? WALK_COST * scale : STEP_UP_COST);
					}
				}
			} else if (climbing && standable(nx, y + 2, nz) && grid.high(nx, y + 1, nz) <= step + EPSILON
					&& grid.cell(x, y + 2, z).passable() && grid.cell(x, y + 3, z).passable()
					&& crosses(x, z, nx, nz, exit, entry, y + 1, y + 3)) {
				// The raised top exit: the floor beside the column's top is one level
				// above the body and no higher than its step (a bottom slab over a wall's
				// top course): nothing to stand in at the body's own level, so it climbs
				// to the top of its cell and steps onto the low floor. A taller floor is
				// standable and the branch above leaves the column onto it.
				relax(current, nx, y + 2, nz, PathMove.CLIMB, CLIMB_UP_COST + WALK_COST);
			} else if (!holds(nx, y - 1, nz) && grid.cell(nx, y, nz).passable() && grid.cell(nx, y + 1, nz).passable()
					&& crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
				for (int drop = 1; drop <= maxDrop; drop++) {
					if (swimCell(nx, y - drop, nz)) {
						// Down off the bank and into the water (Story 7.17's package S2b): the
						// column's surface cell catches the body at its own level — it floats,
						// so it sinks no further — and the fall costs the dry one of the same
						// height, whatever the water.
						if (fallAllowed(nx, y, nz, drop)) {
							relax(current, nx, y - drop, nz, PathMove.DROP, DROP_TICKS[drop - 1] * TICK);
						}
						break;
					}
					if (!grid.cell(nx, y - drop, nz).passable() || climbCell(nx, y - drop, nz)) {
						// A column stops the fall: the search never drops a body down or
						// through one, it only ever hands it to a climb move of that column. A
						// liquid cell that is no surface cell does the same: water with no
						// head a body floats in is nothing to fall into.
						break;
					}
					if (holds(nx, y - drop - 1, nz)) {
						if (standable(nx, y - drop, nz) && fallAllowed(nx, y, nz, drop)) {
							relax(current, nx, y - drop, nz, PathMove.DROP, DROP_TICKS[drop - 1] * TICK);
						}
						break;
					}
				}
			}
			// Up onto a panel's top where the floor it stands on can be walked too (Story
			// 7.29): the body walks against the panel, on whichever face, and up it.
			if (!climbing && grid.cell(nx, y, nz) == Cell.EDGE && standable(nx, y, nz) && standable(nx, y + 1, nz)
					&& grid.cell(x, y + 2, z).passable() && (grid.faces(x, y, z) & exit) == 0
					&& crosses(x, z, nx, nz, exit, entry, y + 1, y + 2)) {
				int how = rise(2 - top, 0);
				if (how != NO_MOVE && !(how == WALKED && offANearPanel)) {
					relax(current, nx, y + 1, nz, PathMove.STEP_UP, how == WALKED ? WALK_COST * scale : STEP_UP_COST);
				}
			}
			// Down into the top of a column beside the floor the body stands on: its
			// head block is the level it leaves, and the one above still has to be free.
			if (standable(x, y, z) && climbCell(nx, y - 1, nz) && grid.cell(nx, y + 1, nz).passable()
					&& crosses(x, z, nx, nz, exit, entry, y, y + 1)) {
				relax(current, nx, y - 1, nz, PathMove.CLIMB, WALK_COST + CLIMB_DOWN_COST);
			}
			if (climbing) {
				// Out of a column, only a parkour jump: the plain one is refused above.
				parkourJumps(current, x, y, z, DX[i], DZ[i], exit, entry, top, climbing);
			} else {
				gapJumps(current, x, y, z, DX[i], DZ[i]);
				// And the head-hitter and the gap over water, which no plain gap allows.
				parkourJumps(current, x, y, z, DX[i], DZ[i], exit, entry, top, climbing);
			}
		}
		if (scaffolding || grid.cell(x, y + 1, z).faced()) {
			// No diagonal at all enters or leaves a scaffolding cell, nor does a body
			// with a door or a leaf in its head block move one: what holds the body
			// there is one block wide, and a diagonal is not read through it.
			return;
		}
		// Out of a door, an edge cell or a climb cell, the only diagonal is the drop:
		// the body is squeezed against a block, so it walks out straight or climbs,
		// while a fall off the edge needs no room to turn in.
		boolean dropsOnly = climbing || grid.cell(x, y, z) != Cell.OPEN;
		for (int i = 4; i < 8; i++) {
			int nx = x + DX[i];
			int nz = z + DZ[i];
			if (dropsOnly) {
				diagonalDrop(current, x, y, z, nx, nz);
				continue;
			}
			if (climbCell(nx, y, nz) && !climbCell(nx, y - 1, nz) && hangsOverAShaft(nx, y - 1, nz)
					&& jumpsIn(x, y, z, nx, nz, DX[i], DZ[i])) {
				// Into a column's foot across a corner: the shaft under it leaves no cell
				// to stand on, so the walk into it is never straight. A jumped diagonal
				// into the rungs, and the only diagonal a column ever takes. The leaf the
				// foot stands on (Story 7.16's open trapdoor) is a floor to it and no place
				// to walk from, so the leap stays the way in.
				relax(current, nx, y, nz, PathMove.CLIMB, STEP_UP_COST);
				continue;
			}
			if (climbCell(nx, y, nz) || climbCell(nx, y + 1, nz)) {
				// Nor into one.
				continue;
			}
			// Between two panels' tops a diagonal has nothing under it but on the sides it
			// crosses (Story 7.29).
			boolean offAPanel = takeOffPlate(x, y, z, DX[i], DZ[i]) == ParkourReach.TAKE_OFF_NEAR_PLATE;
			if (standable(nx, y, nz)) {
				if (!offAPanel && !farPlate(DX[i], DZ[i], nx, y, nz) && clear(nx, y, nz) && clear(nx, y, z)
						&& clear(x, y, nz) && allowed(nx, y, z) && allowed(x, y, nz)) {
					int how = rise(grid.low(nx, y - 1, nz) - top, inner(nx, y - 1, nz));
					if (how == WALKED) {
						relax(current, nx, y, nz, PathMove.WALK,
								DIAGONAL_COST * (chained(x, y, z, nx - x, nz - z) ? chainScale : scale));
					} else if (how == JUMPED && grid.cell(x, y + 2, z) == Cell.OPEN
							&& grid.cell(nx, y + 2, nz) == Cell.OPEN && sidesOpen(x, z, nx, nz, y + 2, y + 2)) {
						relax(current, nx, y, nz, PathMove.WALK, STEP_UP_COST);
					}
				}
			} else if (standable(nx, y + 1, nz)) {
				if (!offAPanel && !farPlate(DX[i], DZ[i], nx, y + 1, nz)) {
					diagonalStepUp(current, x, y, z, nx, nz, top);
				}
			} else {
				diagonalDrop(current, x, y, z, nx, nz);
			}
		}
		if (!dropsOnly) {
			// The diagonal gap and the neo: the landings off both axes no walked
			// diagonal reaches, over the columns the body sweeps between them.
			diagonalParkour(current, x, y, z, top);
		}
	}

	/**
	 * Whether a body passing there climbs: a {@link CellGrid#climbable} feet block
	 * (a ladder, which reads {@link Cell#EDGE}, or a vine, which reads
	 * {@link Cell#OPEN}), feet and head each passable, and at least one
	 * {@link CellGrid#climbFaces face} to press into. A vine hanging with none is
	 * no climb cell: nothing holds a body there.
	 */
	private boolean climbCell(int x, int y, int z) {
		return grid.climbable(x, y, z) && grid.cell(x, y, z).passable() && grid.cell(x, y + 1, z).passable()
				&& grid.climbFaces(x, y, z) != 0;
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
	 * {@link BlockModel#SNEAK_ROOM} blocks over the floor's high top. A body
	 * sneaking in scaffolding sinks through it, so a column is no sneak floor.
	 */
	private boolean sneakable(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.SOLID && grid.cell(x, y, z) == Cell.OPEN
				&& grid.cell(x, y + 1, z) == Cell.SOLID
				&& 2 + grid.bottom(x, y + 1, z) - grid.high(x, y - 1, z) >= BlockModel.SNEAK_ROOM - EPSILON;
	}

	/**
	 * A straight move on the water's surface along direction {@code i} (Story
	 * 7.17's package S2a): to the next surface cell, hinted {@link PathMove#SWIM}
	 * and costed the slower of the two cells' water — a swim into a wade slows to
	 * the wade, never speeds to the swim — or out onto a floor standing at the
	 * water's own level, hinted {@link PathMove#WALK} and costed the water the body
	 * crosses on the way out, the mirror of the move in. A bank standing higher
	 * than the water is {@link #bankExit}'s, and the body walks down into a pool
	 * off a bank above it (package S2b, see {@link #expand}). Neither end has a
	 * blocked face at the feet or the head, and {@link #relax} asks the rule for
	 * the target.
	 */
	private void swimMove(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (!crosses(x, z, nx, nz, FACES[i], FACES[(i + 2) & 3], y, y + 1)) {
			return;
		}
		if (swimCell(nx, y, nz)) {
			relax(current, nx, y, nz, PathMove.SWIM, Math.max(waterCost(x, y, z), waterCost(nx, y, nz)));
		} else if (standable(nx, y, nz)) {
			relax(current, nx, y, nz, PathMove.WALK, waterCost(x, y, z));
		}
	}

	/**
	 * The bank climbed out of the surface cell along direction {@code i} (Story
	 * 7.17's package S2b): the bank of a pool stood one or two levels above the
	 * water, which the same-level {@link #swimMove} never reaches. The walker
	 * sinks, then holds forward, jump and sprint into the bank's face until the
	 * server's wall kick lifts it onto the bank: {@code SwimReachIT}'s rows stand
	 * on a floor whose top is up to {@link SwimReach#BANK_RISE_MAX} above the
	 * bottom of the top water block, at both paces, and never on 2.0, and the
	 * slowest climb stood in {@link SwimReach#EXIT_STAND_TICKS} ticks — the price
	 * of the move, hinted {@link PathMove#STEP_UP} the way the walker arms it. The
	 * floor it stands the body on is a plain {@link Cell#SOLID} block, slab cell
	 * included: {@link fr.nekotine.core.navigation.PathWalker} arms the
	 * dip-and-rise at no other — its {@code exitDrive} reads the block under the
	 * point as a plain {@code Kind.FLOOR}, which a scaffold's column is not, and
	 * refuses a point the body was aimed at, which one standing on a plate's top is
	 * — so the {@link Cell#SCAFFOLD} and {@link Cell#EDGE} floors {@link #holds}
	 * counts all the same are no bank to the walker and never one to the search.
	 * Its target is a {@link #standable} cell over that floor, its rise above the
	 * water's own level (a floor standing at the water's is {@link #swimMove}'s
	 * exit), the body's column passable up to its new head — the room to rise —
	 * {@link #crosses} free at every level it moves through, and {@link #relax}
	 * asks the rule for the target.
	 */
	private void bankExit(int current, int x, int y, int z, int i) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		for (int ny = y + 1; ny <= y + 2; ny++) {
			// The bank's floor top, in blocks above the bottom of the water block.
			double rise = ny - 1 + grid.high(nx, ny - 1, nz) - y;
			if (rise <= EPSILON || rise > SwimReach.BANK_RISE_MAX + EPSILON || grid.cell(nx, ny - 1, nz) != Cell.SOLID
					|| !standable(nx, ny, nz) || !risesFree(x, y, z, ny)
					|| !crosses(x, z, nx, nz, FACES[i], FACES[(i + 2) & 3], y, ny + 1)) {
				continue;
			}
			relax(current, nx, ny, nz, PathMove.STEP_UP, SwimReach.EXIT_STAND_TICKS * TICK);
		}
	}

	/**
	 * @param ny
	 *            the feet level a bank climb rises the body to
	 * @return whether the body's own column lets it rise there: passable from the
	 *         water's head block up to its new head (the cell above a bank's slab
	 *         floor still has to be air for the body to stand in it)
	 */
	private boolean risesFree(int x, int y, int z, int ny) {
		for (int level = y + 1; level <= ny + 1; level++) {
			if (!grid.cell(x, level, z).passable()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The diagonal swims out of the surface cell (Story 7.17's packages S2a and
	 * S3): the target is a surface cell, and a diagonal cuts no corner — a head
	 * plate standing on a face the body moves through is refused at either end (as
	 * a straight move is through {@link #crosses}), and each side column holds
	 * water or air where the body skims past its feet and a {@link #floatableHead
	 * floatable head} with no plate in the corner it sweeps, the rule asked of
	 * both. The stride is the cells' own cost over the slower water, times
	 * {@link #DIAGONAL_COST} for its length.
	 */
	private void swimDiagonals(int current, int x, int y, int z) {
		for (int i = 4; i < 8; i++) {
			int dx = DX[i];
			int dz = DZ[i];
			int nx = x + dx;
			int nz = z + dz;
			if (!swimCell(nx, y, nz)) {
				continue;
			}
			int outX = BlockModel.face(dx, 0);
			int inX = BlockModel.face(-dx, 0);
			int outZ = BlockModel.face(0, dz);
			int inZ = BlockModel.face(0, -dz);
			// A plate in the head cell of either end, on a face the body moves through,
			// is in the way. The feet cell is water or air and holds no face.
			if (blocked(x, y + 1, z, outX | outZ) || blocked(nx, y + 1, nz, inX | inZ)) {
				continue;
			}
			// Each side column may hold an edge head, but no plate in the corner it cuts.
			if (swimSide(nx, y, z, inX | outZ) && swimSide(x, y, nz, outX | inZ)) {
				relax(current, nx, y, nz, PathMove.SWIM,
						DIAGONAL_COST * Math.max(waterCost(x, y, z), waterCost(nx, y, nz)));
			}
		}
	}

	/**
	 * @param faces
	 *            the two faces of the side column the diagonal sweeps past: a plate
	 *            on either is in the way
	 * @return whether the side column (x, z) of a diagonal over the surface lets
	 *         the body past: water or air at its feet, a {@link #floatableHead
	 *         floatable head} with no plate on {@code faces}, and allowed by the
	 *         rule (the same reading a dry diagonal asks of {@link #sidesOpen} and
	 *         {@link #sidesAllowed}, relaxed to the surface's edge head)
	 */
	private boolean swimSide(int x, int y, int z, int faces) {
		var feet = grid.cell(x, y, z);
		return (feet == Cell.LIQUID || feet == Cell.OPEN) && floatableHead(grid.cell(x, y + 1, z))
				&& !blocked(x, y + 1, z, faces) && allowed(x, y, z);
	}

	/** @return whether the cell at (x, level, z) blocks any of {@code faces}. */
	private boolean blocked(int x, int level, int z, int faces) {
		return (grid.faces(x, level, z) & faces) != 0;
	}

	/**
	 * @return the cost of one block of travel through the surface cell (Story
	 *         7.17's package S2a): its water swum at {@link #swimScale} where more
	 *         water holds the body up, waded at {@link #wadeScale} where a floor
	 *         does
	 */
	private double waterCost(int x, int y, int z) {
		return grid.cell(x, y - 1, z) == Cell.LIQUID ? swimScale : wadeScale;
	}

	/**
	 * Whether a body passing there uses a post move: a {@link Cell#SOLID} floor
	 * below, feet and head each {@link Cell#OPEN} or {@link Cell#POST}, one of the
	 * two a {@link Cell#POST}. The walker only threads a post over a
	 * {@link BlockModel.Kind#FLOOR} floor, so a column holds none.
	 */
	private boolean postCell(int x, int y, int z) {
		var feet = grid.cell(x, y, z);
		var head = grid.cell(x, y + 1, z);
		return grid.cell(x, y - 1, z) == Cell.SOLID && (feet == Cell.OPEN || feet == Cell.POST)
				&& (head == Cell.OPEN || head == Cell.POST) && (feet == Cell.POST || head == Cell.POST);
	}

	/**
	 * @return whether the body's feet and head blocks there are each open or a
	 *         post.
	 */
	private boolean postEnd(int x, int y, int z) {
		var feet = grid.cell(x, y, z);
		var head = grid.cell(x, y + 1, z);
		return (feet == Cell.OPEN || feet == Cell.POST) && (head == Cell.OPEN || head == Cell.POST);
	}

	/**
	 * A straight move on the same level into, out of or between post cells along
	 * direction {@code i}: both ends hold the body with only open or post blocks,
	 * the target is standable or a post cell, the rise onto it is walked, and on
	 * one side, tried {@code +1} first, every end's side column is
	 * {@link Cell#OPEN} at the feet and head, not {@link Cell#POST} one below (a
	 * lower fence or wall pokes half a block into the feet layer), and allowed by
	 * the rule at its feet, and the gaps the ends' posts leave intersect over at
	 * least {@link BlockModel#POST_SLACK}. The ends are both cells, plus the cell
	 * the body came from when this move leaves a post cell: that is the window the
	 * walker aims, so a path never switches sides inside a post cell. A path never
	 * turns at one either: out of a post cell whose parent sits one step away on
	 * the same level, only a move along the parent's axis is tried.
	 */
	private void postMove(int current, int x, int y, int z, int i, double top) {
		int nx = x + DX[i];
		int nz = z + DZ[i];
		if (!postEnd(x, y, z) || !postEnd(nx, y, nz) || !standable(nx, y, nz) && !postCell(nx, y, nz)) {
			return;
		}
		double rise = grid.low(nx, y - 1, nz) - top;
		if (rise < -step - EPSILON || rise(rise, inner(nx, y - 1, nz)) != WALKED) {
			return;
		}
		boolean alongX = DX[i] != 0;
		boolean leaving = postCell(x, y, z);
		if (leaving && !keepsTheParentAxis(current, x, y, z, alongX)) {
			return;
		}
		// Leaving a post cell, the cell before it is the third end of the window: its
		// side must hold there too, and no start or non-adjacent parent is one.
		int before = leaving ? parentBefore(current, x, y, z, i) : -1;
		int px = before >= 0 ? xs[before] : x;
		int pz = before >= 0 ? zs[before] : z;
		int ends = before >= 0 ? 3 : 2;
		// A hop into the strip of post cells came down on its take-off's side (see
		// postBand), and the body cannot cross the strip.
		int landing = current;
		int landedSide = 0;
		for (int p = before; p >= 0 && postCell(xs[p], y, zs[p]); p = parentBefore(p, xs[p], y, zs[p], i)) {
			landing = p;
		}
		int takeOff = parent[landing];
		if (leaving && takeOff >= 0 && parentBefore(landing, xs[landing], y, zs[landing], i) < 0) {
			int hopX = xs[landing] - xs[takeOff];
			int hopZ = zs[landing] - zs[takeOff];
			if (Math.abs(hopX) >= Math.abs(hopZ) != alongX) {
				landedSide = -Integer.signum(alongX ? hopZ : hopX);
			}
		}
		for (int s = 0; s < 2; s++) {
			int side = s == 0 ? 1 : -1;
			if (landedSide != 0 && side != landedSide) {
				continue;
			}
			int ox = alongX ? 0 : side;
			int oz = alongX ? side : 0;
			double lo = Double.NEGATIVE_INFINITY;
			double hi = Double.POSITIVE_INFINITY;
			boolean fits = true;
			for (int e = 0; e < ends && fits; e++) {
				int ex = e == 0 ? x : e == 1 ? nx : px;
				int ez = e == 0 ? z : e == 1 ? nz : pz;
				if (!passesSide(ex, y, ez, ox, oz)) {
					fits = false;
					break;
				}
				var gap = gapOf(ex, y, ez, alongX, side);
				if (gap == null) {
					fits = false;
					break;
				}
				lo = Math.max(lo, gap[0]);
				hi = Math.min(hi, gap[1]);
			}
			if (fits && hi - lo >= BlockModel.POST_SLACK) {
				relax(current, nx, y, nz, PathMove.WALK, postCost());
				return;
			}
		}
	}

	/**
	 * @return whether a body passing the cell (x, y, z) beside its posts fits on
	 *         the side (ox, oz) of the move: the column there is {@link Cell#OPEN}
	 *         at its feet and head, holds no {@link Cell#POST} one below, and the
	 *         rule allows it at its feet
	 */
	private boolean passesSide(int x, int y, int z, int ox, int oz) {
		return grid.cell(x + ox, y, z + oz) == Cell.OPEN && grid.cell(x + ox, y + 1, z + oz) == Cell.OPEN
				&& grid.cell(x + ox, y - 1, z + oz) != Cell.POST && allowed(x + ox, y, z + oz);
	}

	/**
	 * @return the node a body leaving the post cell (x, y, z) in direction
	 *         {@code i} came from, when it sits one step back along that axis on
	 *         the same level, else {@code -1} (a start, or a parent reached by a
	 *         move that is not a step: no cell before the post to keep on the same
	 *         side)
	 */
	private int parentBefore(int current, int x, int y, int z, int i) {
		int p = parent[current];
		if (p < 0 || ys[p] != y || xs[p] != x - DX[i] || zs[p] != z - DZ[i]) {
			return -1;
		}
		return p;
	}

	/**
	 * @param alongX
	 *            whether the post move runs along x
	 * @return whether the move out of this post cell keeps the axis its parent came
	 *         on: true unless the parent sits one step away on the same level along
	 *         the other axis (a path does not turn at a post cell).
	 */
	private boolean keepsTheParentAxis(int current, int x, int y, int z, boolean alongX) {
		int p = parent[current];
		if (p < 0 || ys[p] != y || Math.abs(xs[p] - x) + Math.abs(zs[p] - z) != 1) {
			return true;
		}
		return alongX == (xs[p] != x);
	}

	/**
	 * @param alongX
	 *            whether the body moves along x: the axis across the move is then z
	 * @param side
	 *            {@code +1} or {@code -1} on that axis
	 * @return the range of the body's centre on the axis across the move that
	 *         passes this cell's posts, still over its floor
	 *         ({@link BlockModel#postGap}), or {@code null} when too narrow
	 */
	private double[] gapOf(int x, int y, int z, boolean alongX, int side) {
		var feet = grid.cell(x, y, z);
		var head = grid.cell(x, y + 1, z);
		return BlockModel.postGap(feet == Cell.POST ? grid.footprint(x, y, z) : null,
				head == Cell.POST ? grid.footprint(x, y + 1, z) : null, grid.footprint(x, y - 1, z), alongX, side);
	}

	/**
	 * The band beside a landing's posts that a hop's body stops in (Story 7.16's
	 * Package A6): the cell holds a post the flight runs into and the body comes to
	 * rest on the take-off's side of it, the way the Story 7.18 walker then walks
	 * it on. Only the landing is relaxed this way: a post in a gap column still
	 * ends the arc, and a body never leaps out of a post cell (see
	 * {@link #expand}).
	 *
	 * @param dx
	 *            the hop's direction along x, {@code 0} for one along z
	 * @param dz
	 *            its direction along z, {@code 0} for one along x (a diagonal asks
	 *            its dominant axis, the way a leaf's edge does)
	 * @return the band, or {@code null} when the cell stands a body on its own,
	 *         holds no post the flight runs into, or leaves the body no room its
	 *         floor still holds
	 */
	private double[] postBand(int x, int y, int z, int dx, int dz) {
		// Story 7.16's review T10: the floor must be a Cell.SOLID one, as postCell asks
		// it, because the node this landing makes is a post node and only a post move
		// leaves one. Over a leaf's edge, a scaffold or a slab's top the cell is no
		// postCell at all, so expand never routes out of it: the hop lands in a dead
		// end, and its straight walk goes through the fence the body stopped short of.
		return postEnd(x, y, z) && grid.cell(x, y - 1, z) == Cell.SOLID && !climbCell(x, y, z)
				? gapBand(x, y, z, dx, dz)
				: null;
	}

	/**
	 * @return the band the cell's own posts leave toward {@code (dx, dz)}, asked
	 *         along the axis the hop travels: {@link BlockModel#postGap} names the
	 *         move's axis and answers across it, so a flight along x asks it for x
	 *         by moving along z
	 */
	private double[] gapBand(int x, int y, int z, int dx, int dz) {
		var feet = grid.cell(x, y, z);
		var head = grid.cell(x, y + 1, z);
		if (feet != Cell.POST && head != Cell.POST) {
			return null;
		}
		boolean alongX = dx != 0;
		return BlockModel.postGap(feet == Cell.POST ? grid.footprint(x, y, z) : null,
				head == Cell.POST ? grid.footprint(x, y + 1, z) : null, grid.footprint(x, y - 1, z), !alongX,
				(alongX ? dx : dz) > 0 ? -1 : 1);
	}

	/**
	 * @return whether the column a diagonal hop sweeps is a cell of the strip its
	 *         landing stands in (Story 7.16's Package A6): the landing's own file,
	 *         a post cell leaving the same band, so the body's box flies along the
	 *         gap it walks on. A post across that gap is no strip, and no hop
	 *         passes through it.
	 */
	private boolean fliesTheStrip(int x, int y, int z, int lx, int lz, int dx, int dz) {
		return (dx != 0 ? x == lx : z == lz) && postCell(x, y, z) && gapBand(x, y, z, dx, dz) != null;
	}

	/**
	 * @return the cost of a post move: a walk at the search's pace (the walker
	 *         sprints or walks past posts)
	 */
	double postCost() {
		return WALK_COST * scale;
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
	 *         carries it into a leaf (which a tall step height would climb). The
	 *         face ahead is free over a climbable block: a body climbing a ladder
	 *         or vine presses into its own leaf, so a column is entered from the
	 *         side its planks face; crossing into it is still refused.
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
	 * @return whether a body leaving (x, z) diagonally toward (nx, nz) crosses one
	 *         of its own block's faces on the way out: a diagonal move along (dx,
	 *         dz) leaves through the face of each axis it moves on, at its feet and
	 *         head
	 */
	private boolean leavesThroughABlockedFace(int x, int y, int z, int nx, int nz) {
		int exit = BlockModel.face(nx - x, 0) | BlockModel.face(0, nz - z);
		for (int level = y; level <= y + 1; level++) {
			if ((grid.faces(x, level, z) & exit) != 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the cell under a column's foot leaves no place to stand, so the leap
	 * across a corner is the only way into the rungs (Story 7.14): neither a block
	 * the body walks up to, nor a cell a floor holds up. The top edge of a leaf
	 * under the foot is no such place (Story 7.16's Hangar shaft): it holds the
	 * body at the foot's own level, which is where the leap lands, and the shaft
	 * under it leaves its cell nowhere to walk from.
	 */
	private boolean hangsOverAShaft(int x, int y, int z) {
		return !grid.cell(x, y, z).floor() && !standable(x, y, z);
	}

	/**
	 * A diagonal jump into a column's foot: the body leaves a standable cell on the
	 * ground, so it needs room over its head, both side columns open from its feet
	 * to above its head, the rule to allow them, and the two faces the diagonal
	 * comes in through may be neither the cell's own leaf (which the body would
	 * walk through) nor a leaf at the level its head lands on.
	 */
	private boolean jumpsIn(int x, int y, int z, int nx, int nz, int dx, int dz) {
		// The two faces of the target the body crosses on the way in: a diagonal
		// comes from (x, z), so along x it meets the target's face turned back.
		int entry = (dx > 0 ? BlockModel.WEST : BlockModel.EAST) | (dz > 0 ? BlockModel.NORTH : BlockModel.SOUTH);
		return standable(x, y, z) && grid.cell(x, y + 2, z).passable() && sidesOpen(x, z, nx, nz, y, y + 2)
				&& sidesAllowed(x, z, nx, nz, y, y + 1)
				&& ((grid.faces(nx, y, nz) | grid.faces(nx, y + 1, nz)) & entry) == 0;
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
		relax(current, nx, y + 1, nz, PathMove.STEP_UP, how == WALKED ? DIAGONAL_COST * scale : STEP_UP_COST);
	}

	/**
	 * A diagonal walk off an edge, landing up to {@link #maxDrop} blocks lower: the
	 * target column must be open (no door) from the landing feet up to y+1, and
	 * both sides open from the landing feet up to y+1; the rule is asked about the
	 * sides from the landing feet up to y, the edge and the levels fallen through,
	 * and no climb cell is fallen through or landed on (a body hangs in a column,
	 * it does not pass one). Out of a door or an edge cell the fall crosses that
	 * block too, as a straight one does through {@link #crosses}: the two faces it
	 * leaves along must be free.
	 */
	private void diagonalDrop(int current, int x, int y, int z, int nx, int nz) {
		if (grid.cell(x, y, z).faced() && leavesThroughABlockedFace(x, y, z, nx, nz)) {
			return;
		}
		if (!clear(nx, y, nz)) {
			return;
		}
		for (int drop = 1; drop <= maxDrop; drop++) {
			if (grid.cell(nx, y - drop, nz) != Cell.OPEN || climbCell(nx, y - drop, nz)) {
				// A column stops the fall, and it is asked for by name: a vine leaves its
				// own cell OPEN and still holds a body, so the rungs of a column are
				// neither fallen through nor landed on, as the straight drop refuses them.
				// An open trapdoor leaf does catch a fall (Story 7.16): its cell is the
				// floor under a body's feet, never a level it falls through.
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

	/**
	 * The cost of a hop's flight, in walk units: its ticks from {@code
	 * ParkourReachIT}, whatever the pace — sprinting does not make a jump fly
	 * longer, only land further. The ticks a standing body spends reaching speed
	 * before its first move belong to that acceleration, walked or jumped, and the
	 * walked ones are already folded into {@link #scale} (Story 7.16's P2).
	 *
	 * @param dy
	 *            how far above the take-off the landing's feet stand, negative
	 *            below
	 * @param apex
	 *            how high the flight rises there, capped by any ceiling over the
	 *            arc
	 */
	private double hopCost(int dy, double apex) {
		double ticks = dy < 0
				? FALL_TICKS[Math.min(-dy, FALL_TICKS.length) - 1]
				: apex < ParkourReach.APEX - EPSILON ? CAPPED_TICKS : dy == 0 ? HOP_TICKS : RISE_TICKS;
		return ticks * TICK;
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
			if (ly == NO_LANDING || (ly > y && n > MAX_GAP_UP) || !columnOpen(lx, lz, ly, Math.max(y, ly) + 2)
					|| !leafLanding(dx, dz, lx, ly, lz) || meetsBesideAPanel(x, y, z, dx, dz, n, y, y + 2)
					|| meetsBesideAPanel(lx, ly, lz, -dx, -dz, n, Math.min(y, ly), y + 2)) {
				continue;
			}
			if (ly >= y && grid.low(lx, ly - 1, lz) > grid.high(x, y - 1, z) + EPSILON) {
				// The landing is higher, against the take-off floor, than the jump allows.
				continue;
			}
			if (ly > y && !ParkourReach.lands(ParkourReach.APEX, ly - 1 + grid.high(lx, ly - 1, lz),
					y - 1 + grid.high(x, y - 1, z))) {
				continue;
			}
			if (ly < y && (!gapsOpen(x, z, dx, dz, n, ly, y - 2) || gapHasFloor(x, z, dx, dz, n, ly - 1))) {
				continue;
			}
			double extra = farLand(dx, dz, y, lx, ly, lz, false)
					+ ParkourReach.takeOffBack(takeOffPlate(x, y, z, dx, dz));
			if (extra > 0 && !parkourReaches(lx, ly, lz, y - 1 + grid.high(x, y - 1, z), ParkourReach.APEX,
					n + 1 + extra, false)) {
				continue;
			}
			if (!gapsAllowed(x, z, dx, dz, n, Math.min(y, ly), y + 1) || !fallAllowed(lx, y, lz, y - ly)) {
				continue;
			}
			relax(current, lx, ly, lz, PathMove.GAP_JUMP, hopCost(ly - y, ParkourReach.APEX));
		}
	}

	/**
	 * The parkour gap jumps out of (x, y, z) along (dx, dz): the 1 to
	 * {@link #MAX_PARKOUR_GAP} gap columns a plain {@link #gapJumps} does not
	 * offer, hinted {@link PathMove#PARKOUR}. Three cases, all Story 7.16's: the
	 * body leaves a climbable cell (whose leap a plain gap's check of its own cells
	 * would not describe, and which is shorter: {@link #MAX_PARKOUR_GAP}, not
	 * {@link #MAX_GAP}); a ceiling over the arc caps its apex, and the jump is then
	 * as short and as low as that apex makes it (a head-hitter); or a gap column
	 * holds water, over which the body flies and on whose far side it lands (what a
	 * body that falls in does is Story 7.17's package S2b, which ends a walk's drop
	 * on a surface — but never a hop's arc: the search flies a surface, it drops no
	 * body off a jump into one). Faces are asked for as a body crosses them, never
	 * ahead of a landing it stops at, and the rule allows every swept cell: a
	 * landing on a leaf with no floor under it is kept to that leaf's edge by
	 * {@link #leafLanding}, and one whose cell holds a post to the band that post
	 * leaves toward the take-off by {@link #postBand}. {@code climbing} is the
	 * {@link #expand} one: a leap out of a column is taken from a rung, not from a
	 * standing body, and so cannot rise (Story 7.16's review T4, see
	 * {@link #parkourLanding}).
	 */
	private void parkourJumps(int current, int x, int y, int z, int dx, int dz, int exit, int entry, double top,
			boolean climbing) {
		double floor = y - 1 + top;
		double rise = arcRise(x, z, y, floor, true);
		if (rise <= 0) {
			return;
		}
		// The plate of a leaf under the body shifts where the hop can leave (Story
		// 7.16's review, W5): the near edge's panel pulls the flight back, the far
		// edge's and a side's leave it whole.
		int plate = takeOffPlate(x, y, z, dx, dz);
		double back = ParkourReach.takeOffBack(plate);
		int px = x;
		int pz = z;
		for (int n = 1; n <= MAX_PARKOUR_GAP; n++) {
			int gx = x + n * dx;
			int gz = z + n * dz;
			if (!entersFree(px, pz, gx, gz, exit, entry, y, y + 2)) {
				return;
			}
			px = gx;
			pz = gz;
			rise = Math.min(rise, arcRise(gx, gz, y, floor, false));
			if (rise <= 0) {
				// The leaf, door, wall or column the arc ends on: no wider gap clears it.
				return;
			}
			int lx = gx + dx;
			int lz = gz + dz;
			parkourLanding(current, x, y, z, dx, dz, n, lx, lz, landing(lx, y, lz), floor, rise, exit, entry, climbing,
					plate, back);
		}
	}

	/**
	 * Which side of the take-off cell, or of the landing's for {@link #farPlate},
	 * an open plate's panel stands against, seen from the body hopping along
	 * ({@code dx}, {@code dz}): its leaf, if the floor under the body is one (a
	 * {@link Cell#EDGE} no body climbs, the plate {@link #holds} it on). The panel
	 * behind the body is the near one, which takes the hop off
	 * {@link ParkourReach#NEAR_TAKE_OFF_BACK} blocks early; the one ahead, or
	 * across the line, leaves the flight where a full block's is. A plain floor, or
	 * a rung's own leaf (a climb's foot is its column, never a plate the body
	 * springs from), is no plate at all.
	 *
	 * @param x
	 *            the take-off's x
	 * @param y
	 *            the body's feet level
	 * @param z
	 *            the take-off's z
	 * @param dx
	 *            the hop's direction along x
	 * @param dz
	 *            its direction along z
	 * @return one of {@link ParkourReach#TAKE_OFF_BLOCK},
	 *         {@link ParkourReach#TAKE_OFF_FAR_PLATE},
	 *         {@link ParkourReach#TAKE_OFF_NEAR_PLATE} or
	 *         {@link ParkourReach#TAKE_OFF_SIDE_PLATE}
	 */
	private int takeOffPlate(int x, int y, int z, int dx, int dz) {
		var floor = grid.cell(x, y - 1, z);
		if (floor != Cell.EDGE || grid.climbable(x, y - 1, z)) {
			return ParkourReach.TAKE_OFF_BLOCK;
		}
		int faces = grid.faces(x, y - 1, z);
		int near = dx != 0 && dz != 0 ? BlockModel.face(-dx, 0) | BlockModel.face(0, -dz) : BlockModel.face(-dx, -dz);
		int far = dx != 0 && dz != 0 ? BlockModel.face(dx, 0) | BlockModel.face(0, dz) : BlockModel.face(dx, dz);
		if ((faces & near) != 0) {
			return ParkourReach.TAKE_OFF_NEAR_PLATE;
		}
		if ((faces & far) != 0) {
			return ParkourReach.TAKE_OFF_FAR_PLATE;
		}
		return ParkourReach.TAKE_OFF_SIDE_PLATE;
	}

	/**
	 * Offers one parkour landing, if the arc reaches it: a floor to stand on (a
	 * leaf's edge included, see {@link #floor}) with room for the body and no
	 * column to hang in, or a post cell the body stops beside (see
	 * {@link #postBand}), a level up only within the up-gap the jump clears
	 * ({@link #MAX_GAP_UP}), the gap columns clear of a floor the body would fall
	 * on and allowed by the rule, a landing below the take-off flown down a column
	 * open from its own head up to the take-off's, and that column's ceiling
	 * capping the arc as the swept ones do (Story 7.16's review T1), faces free
	 * where the body crosses them ({@link #entersFree}, never the face ahead of the
	 * cell it stops at), and a fall checked the way a drop's is. {@code climbing}
	 * refuses the landing above the take-off: a leap out of a column is taken from
	 * a rung, with no standing body to spring it, so it reaches level or lower only
	 * (Story 7.16's review T4, and the matrix's Climb jump row), and it is charged
	 * the hang table's carry rather than this pace's reach, by
	 * {@link #climbExitCharge} (Story 7.16's CLM). {@code plate} and {@code back}
	 * are the take-off's leaf-plate side and what it takes the flight back off,
	 * {@link #takeOffPlate} (Story 7.16's review, W5).
	 *
	 * @param plate
	 *            one of {@link ParkourReach#TAKE_OFF_BLOCK} and its codes
	 * @param back
	 *            the flight's extra charge, {@link ParkourReach#takeOffBack}
	 */
	private void parkourLanding(int current, int x, int y, int z, int dx, int dz, int n, int lx, int lz, int ly,
			double floor, double rise, int exit, int entry, boolean climbing, int plate, double back) {
		if (ly == NO_LANDING || ly > y && (n > MAX_GAP_UP || climbing) || !leafLanding(dx, dz, lx, ly, lz)) {
			// A leaf with no floor under it is a landing by its edge alone (Story 7.16's
			// Package A5, see leafLanding).
			return;
		}
		// What the landing adds to the flight: a far plate's extra, or a post's band,
		// which stands on a solid floor and so never meets a plate.
		double band = farLand(dx, dz, y, lx, ly, lz, climbing);
		if (!parkourStand(lx, ly, lz)) {
			// Story 7.16's Package A6: the landing may instead be a post cell the body
			// stops short of, in the band its posts leave toward the take-off.
			var gap = postBand(lx, ly, lz, dx, dz);
			if (gap == null) {
				return;
			}
			band = ParkourReach.bandOffset(gap, dx != 0 ? dx : dz);
		}
		if (ly < y && (!gapsClear(x, z, dx, dz, n, ly, y - 2) || gapHasFloor(x, z, dx, dz, n, ly - 1))) {
			// The body falls past the gap columns: air or water all the way down, and
			// a floor among them at its own level is a drop off the edge, not a gap.
			return;
		}
		if (ly < y && !columnOpen(lx, lz, ly + 2, y + 1)) {
			// Story 7.16's review T1: a lower landing is come down through, never landed
			// in at once. Until its feet reach the landing, the body's head is at the
			// take-off's own height, so everything between the landing's head and the
			// take-off's is a wall it flies into head-first: a lintel, a lip, a cobweb.
			// Story 7.4's gap asks the same column open over its flight, and a body
			// dropped into a hole has no more room to turn than a jumped one.
			return;
		}
		if (!entersFree(x + n * dx, z + n * dz, lx, lz, exit, entry, Math.min(y, ly), Math.max(y, ly) + 1)) {
			return;
		}
		// The landing's own ceiling is the last word on the apex: it caps the arc where
		// the body stands. And a landing one level up must not hang under an overhang
		// lower than the one the flight passes: the body rises into it head-first,
		// which
		// is a stall, whereas a jump through a low tunnel lands on a step inside it
		// (Story 7.16's Secretariat window, where both ceilings are the same slab).
		double ceiling = ceilingRise(lx, lz, ly, floor);
		if (ly < y) {
			// And the ceiling over the flight down the landing column caps the arc the way
			// every other swept column's does (Story 7.16's review T1): the body passes
			// under it with all of ParkourReach.BODY, at the take-off's level, before it
			// comes down to stand.
			ceiling = Math.min(ceiling, ceilingRise(lx, lz, y, floor));
		}
		if (ly > y && ceiling + EPSILON < rise) {
			return;
		}
		double apex = Math.min(rise, ceiling);
		if (apex <= 0) {
			return;
		}
		int highest = apex < ParkourReach.APEX - EPSILON ? y + 1 : y + 2;
		if (meetsBesideAPanel(x, y, z, dx, dz, n, y, highest)
				|| meetsBesideAPanel(lx, ly, lz, -dx, -dz, n, Math.min(y, ly), highest)) {
			return;
		}
		double charged;
		if (climbing) {
			// Story 7.16's CLM: out of a column the leap is the hang table's own, not
			// this pace's floor-bound reach.
			charged = climbExitCharge(lx, ly, lz, floor, apex, n + 1 + band + back);
			if (charged < 0) {
				return;
			}
		} else {
			charged = ParkourReach.charged(n + 1 + band + back, false);
			if (!parkourReaches(lx, ly, lz, floor, apex, n + 1 + band + back, false)) {
				return;
			}
		}
		if (!allowed(lx, ly, lz) || !gapsAllowed(x, z, dx, dz, n, Math.min(y, ly), y + 1)
				|| !fallAllowed(lx, y, lz, y - ly)) {
			return;
		}
		relax(current, lx, ly, lz, PathMove.PARKOUR,
				hopCost(ly - y, apex) + (climbing ? CLIMB_RUN_UP_TICKS * TICK : 0));
		recordHop(current, lx, ly, lz, charged, apex, plate);
	}

	/**
	 * What a leap out of a climbable column is charged, and whether it is charged
	 * enough to land: {@link ParkourReach#climbExitCarry} of the climb exit's own
	 * reach at this pace, its fall below the rung credited back (Story 7.16's CLM,
	 * the {@code hang-*} rows of {@code ParkourReachIT}). The hop is then recorded
	 * at the fraction of this pace's flat {@link #parkourReach} the hang law just
	 * spent, which is the number {@code PathWalker} replays with
	 * {@link ParkourReach#reaches} at shelf 0: the walk of the same pace refuses
	 * exactly the leap this search refused, and makes exactly the one it offered,
	 * with {@code PathWalker} knowing nothing of columns (Story 7.16's review, W1,
	 * kept whole).
	 *
	 * @param travel
	 *            the landing's cell distance from the column's, plus a post band's
	 *            offset or {@link #farLand}, and what a plate takes off the
	 *            take-off
	 * @return what {@link #recordHop} keeps for the hop, or {@code -1} when the arc
	 *         never reaches the landing
	 */
	private double climbExitCharge(int lx, int ly, int lz, double floor, double apex, double travel) {
		double lip = (ly - 1) + grid.low(lx, ly - 1, lz);
		if (!ParkourReach.lands(apex, lip, floor)) {
			return -1;
		}
		double carry = ParkourReach.climbExitCarry(climbExitReach, apex, floor - lip);
		double charged = ParkourReach.charged(travel, false);
		if (charged > carry + EPSILON) {
			return -1;
		}
		return charged * ParkourReach.carry(parkourReach, apex, 0) / carry;
	}

	/**
	 * The diagonal parkour jumps out of (x, y, z) (Story 7.16): a landing off both
	 * axes, over the columns the body sweeps between the two. The landing is 1 to 3
	 * cells on each axis, never 3 on both, within the reach of a full apex, and on
	 * the take-off's own level: a diagonal step up is a walked move or a straight
	 * jump, never one of these. Every swept column is void from the body's feet to
	 * above its head, and one of them must be: there has to be a gap to fly; or
	 * ground as level as the take-off's own floor with air over it, which the
	 * body's box flies past the same way. At most one column may be a wall, and
	 * that only on the take-off's own row or file: it is the neo's pillar. Only a
	 * line that swings no pillar, rides at most two columns of void beside its
	 * ground and lands on ground the flight does not hang off may cut the
	 * take-off's and landing's corners off its reach: the others rub the box on an
	 * obstacle's face and cost the body's full offset, past what a walking body
	 * reaches across. The strip the landing stands in is the one post column flown
	 * along (Story 7.16's Package A6): it is ground beside the line, and the body
	 * comes down in the same gap it walks on.
	 */
	private void diagonalParkour(int current, int x, int y, int z, double top) {
		double floor = y - 1 + top;
		double rise = arcRise(x, z, y, floor, true);
		if (rise <= 0) {
			return;
		}
		for (int i = 4; i < 8; i++) {
			int sx = DX[i];
			int sz = DZ[i];
			if (leavesThroughABlockedFace(x, y, z, x + sx, z + sz)) {
				continue;
			}
			// The mask is the direction's: its sixteen columns read once, shared by every
			// (a, b) rectangle below (see {@link #sweptVoid}).
			sweptVoids = -1;
			int plate = takeOffPlate(x, y, z, sx, sz);
			for (int a = 1; a <= 3; a++) {
				for (int b = 1; b <= 3; b++) {
					if (a <= 2 || b <= 2) {
						diagonalHop(current, x, y, z, sx, sz, a, b, floor, rise, plate);
					}
				}
			}
		}
	}

	/**
	 * Story 7.16's review T8: the cheap geometry that decides a diagonal hop before
	 * its sweep is read. A column is void only where the row under the body is air
	 * or water ({@link #fliesOver}), so a swept rectangle with no such column holds
	 * no gap to fly, and {@link #diagonalHop} would drop it at the end of a full
	 * sweep: 196 columns of an open floor per expansion, each with its reads and
	 * the rule slots its cells allocate. The direction's sixteen columns are read
	 * once, on the first ask.
	 *
	 * @param x
	 *            the take-off's x
	 * @param y
	 *            the body's feet level
	 * @param z
	 *            the take-off's z
	 * @param sx
	 *            the hop's direction along x
	 * @param sz
	 *            its direction along z
	 * @param a
	 *            the landing's cells along x
	 * @param b
	 *            its cells along z
	 * @return whether any column between the two, the take-off's and the landing's
	 *         own aside, is air or water under the body
	 */
	private boolean sweptVoid(int x, int y, int z, int sx, int sz, int a, int b) {
		if (sweptVoids < 0) {
			int mask = 0;
			for (int i = 0; i < 4; i++) {
				for (int j = 0; j < 4; j++) {
					var under = grid.cell(x + i * sx, y - 1, z + j * sz);
					if (under == Cell.OPEN || under == Cell.LIQUID) {
						mask |= 1 << (i * 4 + j);
					}
				}
			}
			sweptVoids = mask;
		}
		for (int i = 0; i <= a; i++) {
			for (int j = 0; j <= b; j++) {
				if ((i != 0 || j != 0) && (i != a || j != b) && (sweptVoids & 1 << (i * 4 + j)) != 0) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * One diagonal parkour landing: the columns between the take-off and (a, b)
	 * cells away on the axes (sx, sz), and the landing itself, which the body
	 * stands in with both its cells in plain air unless they hold the post it stops
	 * beside. Story 7.16's review T8 orders the checks by what they cost: the reach
	 * and the landing's own cells, then the void mask, then the band the landing
	 * stands in, and only then the sweep; its rule asks come once every column is
	 * cleared, and at the two levels the body's feet pass (review T9, as
	 * {@link #gapsAllowed} asks a straight gap's).
	 */
	private void diagonalHop(int current, int x, int y, int z, int sx, int sz, int a, int b, double floor,
			double takeOffRise, int plate) {
		double offset = Math.hypot(a, b) + ParkourReach.takeOffBack(plate);
		if (ParkourReach.charged(offset, false) > parkourReach) {
			return;
		}
		int lx = x + a * sx;
		int lz = z + b * sz;
		int hx = a >= b ? sx : 0;
		int hz = b >= a ? sz : 0;
		if (landing(lx, y, lz) != y || !leafLanding(hx, hz, lx, y, lz) || !sweptVoid(x, y, z, sx, sz, a, b)) {
			// Same level only: the floor under the landing is the take-off's own. And
			// never a column: a jump lands where a body stands, not in rungs to hang in.
			// A landing on a leaf alone is kept to the leaf's near edge, the hop's
			// dominant axis choosing it (Story 7.16's Package A5). And no void column in
			// the swept rectangle is no gap to fly, so the sweep is not read at all
			// (Story 7.16's review T8).
			return;
		}
		double far = farLand(hx, hz, y, lx, y, lz, false);
		double band = far;
		boolean strip = false;
		if (!parkourStand(lx, y, lz)) {
			// A landing beside a post is kept to the band its posts leave toward the
			// take-off (Story 7.16's Package A6), asked for only once the cell proves no
			// place to stand: a post is not passable, so the two never hold at once.
			var gap = postBand(lx, y, lz, hx, hz);
			if (gap == null) {
				return;
			}
			band = ParkourReach.bandOffset(gap, hx != 0 ? hx : hz);
			strip = true;
		} else if (!clear(lx, y, lz)) {
			// Story 7.16's review T2: the body comes down in the landing's own column, so
			// the two cells it stands in must be plain air, as the walked diagonal of the
			// very same corner asks them. A top-half trapdoor's leaf (or any other faced
			// cell) over the landing's feet is a plate the hop would land through. A
			// landing beside a post keeps its post: that is Package A6's band, and
			// postEnd already leaves it nothing but air and posts.
			return;
		}
		if (!allowed(lx, y, lz)) {
			return;
		}
		double rise = takeOffRise;
		int walls = 0;
		int platforms = 0;
		int voids = 0;
		// The columns the sweep clears, to ask the rule about once the hop stands.
		int swept = 0;
		for (int i = 0; i <= a; i++) {
			for (int j = 0; j <= b; j++) {
				if (i == 0 && j == 0 || i == a && j == b) {
					continue;
				}
				int cx = x + i * sx;
				int cz = z + j * sz;
				double column;
				if (fliesOver(cx, cz, y)) {
					if (climbCell(cx, y, cz)) {
						// A column to fly through: no jump.
						return;
					}
					voids++;
					column = ceilingRise(cx, cz, y, floor);
				} else if (airThrough(cx, cz, y) && holds(cx, y - 1, cz)
						&& y - 1 + grid.low(cx, y - 1, cz) <= floor + EPSILON) {
					// The platform beside the line: ground as level as the floor the jump
					// leaves, with air over it, is flown over as the hole itself is. It
					// is the body's box that makes the diagonal a jump, not its corners.
					platforms++;
					column = ceilingRise(cx, cz, y, floor);
				} else if (neoPillar(cx, y, cz) && j == 0 && ++walls <= 1 && allowed(cx, y, cz)) {
					// The wall pillar beside the line: a full block whose face the body's
					// box swings past, the one blocked column a neo clears. A leaf, a
					// door, a post: no jump passes through one (Story 7.15's rule). The
					// pillar must stand on the take-off's own row: Story 7.16's "R" refit,
					// measured in ParkourReachIT's T7, found a pillar in the file the run
					// goes down is jumped onto, not swung, so only the side pillar is a
					// wall the body clears.
					continue;
				} else if (strip && fliesTheStrip(cx, y, cz, lx, lz, hx, hz)) {
					// The strip the body lands in: its posts stand along the flight, and the
					// box flies the gap it will walk on, as the Secretariat's diagonal reaches
					// its window (Story 7.16's Package A6). The ceiling over it still caps.
					platforms++;
					column = ceilingRise(cx, cz, y, floor);
				} else {
					return;
				}
				if (column <= 0) {
					return;
				}
				rise = Math.min(rise, column);
				swept |= 1 << (i * 4 + j);
			}
		}
		if (voids == 0) {
			// A corner is no jump: where nothing is void under the line, the body walks
			// the diagonal, and a hop priced as a jump would be the cheaper lie. The mask
			// only promised a column could be void; the sweep is what found none.
			return;
		}
		boolean rubs = walls > 0 || platforms > 0
				&& (voids > 2 || airOrWater(lx + sx, lz, y - 1, y + 1) || airOrWater(lx, lz + sz, y - 1, y + 1));
		double apex = Math.min(rise, ceilingRise(lx, lz, y, floor));
		if (apex <= 0 || !parkourReaches(lx, y, lz, floor, apex, offset + band, true)) {
			return;
		}
		if (rubs) {
			// The margin the reach check leaves a line belongs to a body flying a clear
			// one: columns of void on both sides, or ground beside it that the flight runs
			// along onto ground beyond its landing. A pillar swung past, a line over three
			// columns of void, or a landing hanging over the gap it has just crossed rubs
			// the body's box on the obstacle's own face: the hop then costs its offset
			// entire, and only a sprinting body has reach that far. Rubbing lines onto a
			// far plate are unmeasured: its extra comes on top, which errs on refusing.
			// This is the question PathWalker replays, at shelf 0.
			if (!ParkourReach.reaches(parkourReach, apex, 0, offset + far)) {
				return;
			}
		}
		// The rule is the last word, on a flight the map and the reach already allow
		// (Story 7.16's review T8): only the columns the sweep cleared, at the two
		// levels the body's feet pass, y and y+1, as {@link #gapsAllowed} asks a
		// straight gap's (review T9: the block over the head is a ceiling the arc
		// reads, no feet level a rule stands on).
		for (int bits = swept; bits != 0; bits &= bits - 1) {
			int bit = Integer.numberOfTrailingZeros(bits);
			int cx = x + (bit >> 2) * sx;
			int cz = z + (bit & 3) * sz;
			if (!allowed(cx, y, cz) || !allowed(cx, y + 1, cz)) {
				return;
			}
		}
		relax(current, lx, y, lz, PathMove.PARKOUR, hopCost(0, apex));
		// A rubbing line keeps none of the touch credit, only what the rule above
		// charged it with; a clear one is replayed on the travel the reach check read.
		recordHop(current, lx, y, lz, rubs ? offset + far : ParkourReach.charged(offset + band, false), apex, plate);
	}

	/**
	 * @return whether the column beside a neo's line is the pillar its body swings
	 *         past: a wall of {@link Cell#SOLID} full cubes, the course it stands
	 *         in, over the whole height the body passes. A plate's leaf, a door, a
	 *         post: the body's box hits them, no jump swings past one, and
	 *         {@link Cell#BLOCKED} is no pillar either (Story 7.16's review T13):
	 *         the grid reads it for what it has no model of, a cobweb, fire, lava,
	 *         powder snow, a cactus, a closed fence gate, a chunk with no data, and
	 *         the box rubs a hazard or swings through what was never measured. A
	 *         real full cube reads SOLID, so this only lets go of the blocks that
	 *         were never walls to stand against.
	 */
	private boolean neoPillar(int x, int y, int z) {
		return fullCube(x, y, z) && fullCube(x, y + 1, z);
	}

	/**
	 * @return whether the cell is one whole block: nothing of it is a floor to
	 *         stand on, and its collision fills the cell to its top face
	 */
	private boolean fullCube(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.SOLID && grid.low(x, y, z) >= 1 - EPSILON && grid.bottom(x, y, z) <= EPSILON;
	}

	/**
	 * @param takeOff
	 *            whether this is the column the body leaves: its own cells are
	 *            passable, not air (a body hangs in a climbable block, and one
	 *            stands in a door's leaf), which is all a jump needs under it
	 * @param floor
	 *            the world y of the top of the floor it leaves
	 * @return how far above that floor the jump's apex rises passing this column,
	 *         or a negative number when the column stops the arc: not air at the
	 *         body's feet and head, water only in the row under them, or a wall,
	 *         hazard or unknown block above them. Anything solid above the head, a
	 *         block or a plate, is a ceiling the body passes under with all
	 *         {@link ParkourReach#BODY} blocks of itself, which caps the apex
	 *         (Story 7.16's head-hitter); a rung, which collides with nothing, caps
	 *         nothing; and a capped apex is a jump only a sprinting body makes.
	 */
	private double arcRise(int x, int z, int y, double floor, boolean takeOff) {
		if (takeOff) {
			// The body's own column: it stands (or hangs, or presses) in it, and the
			// floor under its feet is what it leaves, not what it flies over. A door
			// leaf and a plate are no take-off: a jump leaves air, water or a rung.
			if (!takesOffFrom(x, y, z) || !takesOffFrom(x, y + 1, z)) {
				return -1;
			}
		} else if (!fliesOver(x, z, y)) {
			// The hole: air at the body's feet and head over air or water under them. A
			// floor at its feet level, a leaf's edge included, is nothing to fly over,
			// and a leaf, a door or a post in the arc is a block it hits. A vine leaves
			// its cell air and is flown over as a plain gap flies over it (Story 7.4).
			return -1;
		}
		return ceilingRise(x, z, y, floor);
	}

	/**
	 * @return whether a parkour jump leaves this cell: air, water, or the rung of a
	 *         column, which is the one block a body hangs in and leaps out of
	 *         (Story 7.16's climb jump).
	 */
	private boolean takesOffFrom(int x, int y, int z) {
		var cell = grid.cell(x, y, z);
		return cell == Cell.OPEN || cell == Cell.LIQUID || cell.passable() && grid.climbable(x, y, z);
	}

	/**
	 * The same as what {@link #arcRise} answers about the block above the body's
	 * head, for a column the body only ever reaches at {@code level}: a landing
	 * holds a floor under its feet, which is the jump's purpose and nothing to fly
	 * over, so its walls are not asked for, only its ceiling.
	 */
	private double ceilingRise(int x, int z, int level, double floor) {
		// What hangs above the head: a block a body rises past freely (air, and a rung
		// of a ladder or vine, which holds no collision of its own), one that stops the
		// arc (a wall, a post, water, no data), or the ceiling of a head-hitter, which
		// the body passes under with all ParkourReach.BODY blocks of itself and so caps
		// the apex. Story 7.16's review T6: water over the head is no free sky, the
		// Decision lets a hop cross water only below the level it leaves.
		int over = level + 2;
		var ceiling = grid.cell(x, over, z);
		if (ceiling == Cell.OPEN || ceiling == Cell.EDGE && grid.climbable(x, over, z)) {
			return ParkourReach.APEX;
		}
		if (ceiling == Cell.BLOCKED || ceiling == Cell.POST || ceiling == Cell.LIQUID) {
			return -1;
		}
		double cap = over + grid.bottom(x, over, z) - floor - ParkourReach.BODY;
		if (cap < ParkourReach.APEX - EPSILON) {
			// A capped apex is a head-hitter, and ParkourReachIT landed none of them at
			// a walking pace: the body has no run to clear the ceiling with.
			return jumpsUnderACeiling ? cap : -1;
		}
		return ParkourReach.APEX;
	}

	/**
	 * Whether the arc of the hop to this landing reaches it and stands the body on
	 * it: the one law of {@link ParkourReach}, which {@code PathWalker} replays
	 * with the numbers {@link #recordHop} keeps (Story 7.16's review, W1). A capped
	 * apex flies for less time, and reach grows with the square root of the apex
	 * (flight time does), so the jump covers {@link ParkourReach#REACH} times that
	 * factor at full height and less under a ceiling; a landing raised over the
	 * floor takes its rise off the flight too, since the arc falls past the lip's
	 * height before it can land (Story 7.16's "R" refit, {@code ParkourReachIT}'s
	 * ledge rows); and the landing's top stays {@link ParkourReach#LANDING_MARGIN}
	 * below the apex, the body landing on the way down (both measured by Story
	 * 7.16's {@code ParkourReachIT}).
	 *
	 * @param travel
	 *            the landing's cell distance from the take-off's, planar, plus what
	 *            {@link ParkourReach#bandOffset} adds for a post band or
	 *            {@link #farLand} for a leaf's far edge; a line that rubs an
	 *            obstacle's face is refused for its raw offset above, which is
	 *            where that stricter rule lives
	 * @param diagonal
	 *            whether this is a diagonal hop's landing, which the press seam's
	 *            second word also judges (Story 7.16's SEAM): a capped arc flown
	 *            onto a raised lip off both axes has only the ticks it really has
	 *            to cross it, and a landing beyond them is one the walker grazes
	 *            and falls
	 * @return whether the arc reaches the landing and stands the body on it
	 */
	private boolean parkourReaches(int x, int y, int z, double floor, double apex, double travel, boolean diagonal) {
		// The highest top: a body that meets stairs from the side has to clear their
		// high half (Story 7.29).
		double lip = (y - 1) + grid.high(x, y - 1, z);
		double shelf = ParkourReach.shelf(apex, lip, floor);
		double charged = ParkourReach.charged(travel, false);
		// ParkourReachIT's 0.70-headroom rows measured it from both ends: onto a lip
		// half a block up 2 cells out the body lands (1.92 cells of carry), and the
		// same
		// jump aimed 3 cells out over a 2.5-deep void, or diagonally onto a window's
		// (2,2) corner, falls short. A landing above the capped apex is clamped to it:
		// the margin below refuses it, the way the flat law did.
		return ParkourReach.lands(apex, lip, floor) && ParkourReach.reaches(parkourReach, apex, shelf, charged)
		// Story 7.16's SEAM: a body flying a head-hitter's capped arc onto a raised
		// lip spends its ticks, and it lets go of the ground only at the seam
		// PathWalker presses at, not at the cell's centre the reach charges from. The
		// square-root law reads that flight as a full apex's; this second word counts
		// the ticks the capped arc really has and refuses what the walker could never
		// fly - the Secretariat's (2,-1) window corner, where the arc grazes the sill
		// and the body falls. A capped arc onto a lip half a block up is judged twice:
		// seamReaches counts the ticks its flight has, and arcCoversLip asks how high
		// it still is when the box reaches the lip - the corner misses its ledge by
		// three hundredths, and only the height word takes that offer away. Both only
		// ever take offers away, so the walk (which replays the looser law at shelf 0)
		// still makes every hop the search keeps. A straight lip is left to the
		// square-root law, which ParkourReachIT calibrated from the body's own
		// measured landings (its sill-band row reaches 1.75 of that 1.92 and lands);
		// the seam words are for the diagonal's corner, where the box rides the lip's
		// edge and the arc has none of these ticks to spare.
				&& (!diagonal || ParkourReach.seamReaches(parkourReach, apex, shelf, charged)
						&& ParkourReach.arcCoversLip(parkourReach, apex, shelf, charged));
	}

	/**
	 * Keeps a parkour hop's two numbers for {@code PathWalker}: what the flight was
	 * charged and the apex it rose to, so the walk asks the same
	 * {@link ParkourReach#reaches} at the pace its body walks now (Story 7.16's
	 * review, W1). Call it right after the {@link #relax} that offers the hop: it
	 * records only where that relax really adopted it, so a hop a cheaper one later
	 * replaces never leaves its numbers behind.
	 *
	 * @param charged
	 *            the distance the flight carries: {@link ParkourReach#charged} of
	 *            the landing's travel, or the raw cell offset, {@link #farLand}
	 *            included, for a line that rubs an obstacle's face, which keeps
	 *            none of the touch credit
	 * @param apex
	 *            how far above the floor the arc rose, which a ceiling caps
	 * @param plate
	 *            the take-off's leaf-plate side, {@link #takeOffPlate} (Story
	 *            7.16's review, W5)
	 */
	private void recordHop(int current, int x, int y, int z, double charged, double apex, int plate) {
		int id = idOf(x, y, z);
		if (parent[id] == current && move[id] == PathMove.PARKOUR.ordinal()) {
			hopCharged[id] = charged;
			hopApex[id] = apex;
			hopPlate[id] = (byte) plate;
		}
	}

	/**
	 * @return whether the column is air or water at every level from {@code from}
	 *         to {@code to}: a body flies through air and over water, and through
	 *         nothing else.
	 */
	private boolean airOrWater(int x, int z, int from, int to) {
		for (int level = from; level <= to; level++) {
			var cell = grid.cell(x, level, z);
			if (cell != Cell.OPEN && cell != Cell.LIQUID) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether the column is plain air at both of the body's levels, feet
	 *         and head: a hop flies through air, and Story 7.16's review T6 takes
	 *         water out of the cells its body passes through, leaving it for the
	 *         row under its feet alone (see {@link #fliesOver}).
	 */
	private boolean airThrough(int x, int z, int y) {
		return grid.cell(x, y, z) == Cell.OPEN && grid.cell(x, y + 1, z) == Cell.OPEN;
	}

	/**
	 * @return whether the body flies this column of the arc at the take-off's level
	 *         {@code y}: air at its feet and head, air or water in the row under
	 *         them (Story 7.16's review T6). The Decision of Story 7.16 lets a hop
	 *         cross the water below the level it leaves, the Jardin's pond among
	 *         them, and nothing else: a column wet at the body's own levels is a
	 *         pool it swims out of — the search of Story 7.17's package S2a crosses
	 *         such a surface on its swim moves, but it never lets a hop fall into
	 *         one — not a gap it flies over, and one whose row under the feet holds
	 *         neither air nor water has a floor to spring from, so it is nothing to
	 *         clear.
	 */
	private boolean fliesOver(int x, int z, int y) {
		if (!airThrough(x, z, y)) {
			return false;
		}
		var under = grid.cell(x, y - 1, z);
		return under == Cell.OPEN || under == Cell.LIQUID;
	}

	/**
	 * @return whether the n gap columns after (x, z) along (dx, dz) are air or
	 *         water at every level from {@code from} to {@code to}
	 */
	private boolean gapsClear(int x, int z, int dx, int dz, int n, int from, int to) {
		for (int k = 1; k <= n; k++) {
			if (!airOrWater(x + k * dx, z + k * dz, from, to)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether a jump crosses free faces into the column (nx, nz) from (x,
	 *         z) at every level from {@code from} to {@code to}: the source's
	 *         {@code exit} face and the target's {@code entry} one. Unlike
	 *         {@link #crosses} the face ahead of the body is not asked for: a
	 *         jumping body lands in the column and stops there, so a leaf on its
	 *         far edge is a trapdoor the body lands under rather than one its
	 *         momentum carries it into (Story 7.16's Jardin bank). The levels asked
	 *         for are the body's feet and head, so a landing one level up includes
	 *         its own support cell: a leaf standing on the edge the body enters
	 *         through refuses it head-on, and the near edge Story 7.16's Package A5
	 *         accepts ({@link #leafLanding}) is that edge. The plain gap jump asks
	 *         no landing face and judges its leaf by {@link #leafLanding} alone. No
	 *         map case needs an up-landing on a leaf's near edge, and it is left
	 *         refused.
	 */
	private boolean entersFree(int x, int z, int nx, int nz, int exit, int entry, int from, int to) {
		for (int level = from; level <= to; level++) {
			if ((grid.faces(x, level, z) & exit) != 0 || (grid.faces(nx, level, nz) & entry) != 0) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return the feet y of the only possible gap landing in the column (one level
	 *         up onto a floor at y, or on the first floor below y within
	 *         {@link #MAX_DROP} blocks), or {@link #NO_LANDING}; whether the column
	 *         is open above it is left to the caller
	 */
	private int landing(int x, int y, int z) {
		if (holds(x, y, z)) {
			return y + 1;
		}
		for (int level = y - 1; level >= y - 1 - MAX_DROP; level--) {
			var cell = grid.cell(x, level, z);
			if (holds(x, level, z)) {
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
	 *         floor at {@code level}: a {@link Cell#SOLID} or {@link Cell#SCAFFOLD}
	 *         block, or the edge of a leaf a body stands on (see {@link #holds}):
	 *         it could stand there at the landing level, so walking off the edge
	 *         drops there and there is no gap to jump
	 */
	private boolean gapHasFloor(int x, int z, int dx, int dz, int n, int level) {
		for (int k = 1; k <= n; k++) {
			if (holds(x + k * dx, level, z + k * dz)) {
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

	/**
	 * Whether a body stands there: something {@link #holds} it, its feet and head
	 * pass, and a panel's top that holds it has no other panel standing on it, on
	 * the same face, where the body would be (Story 7.29).
	 */
	private boolean standable(int x, int y, int z) {
		if (!holds(x, y - 1, z) || !grid.cell(x, y, z).passable() || !grid.cell(x, y + 1, z).passable()) {
			return false;
		}
		return grid.cell(x, y - 1, z).floor()
				|| (grid.faces(x, y - 1, z) & ~(grid.faces(x, y, z) | grid.faces(x, y + 1, z))) != 0;
	}

	/**
	 * Whether a body floats there (Story 7.17's packages S2a and S3): a
	 * {@link Cell#LIQUID} feet block, a {@link #floatableHead head a standing body
	 * fits}, and under its feet either more water, which it swims through, or a
	 * floor it stands on to wade. Never {@link #standable}, whose feet block a
	 * liquid is not: the two divide every cell a same-level move can enter. Water
	 * with its top open to nothing but water above is no surface cell — the surface
	 * is one cell, at the water's top.
	 */
	private boolean swimCell(int x, int y, int z) {
		return swimCell(grid, x, y, z);
	}

	/** The same, for a grid that is not this search's (see {@link #settle}). */
	private static boolean swimCell(CellGrid grid, int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.LIQUID && floatableHead(grid.cell(x, y + 1, z))
				&& (grid.cell(x, y - 1, z) == Cell.LIQUID || holds(grid, x, y - 1, z));
	}

	/**
	 * Whether a cell holds a floating body's head dry: any cell a standing body's
	 * head may be in ({@link Cell#passable()}, the same test {@link #standable}
	 * uses), so an open trapdoor's {@link Cell#EDGE} plate over water is a surface
	 * cell. A {@link Cell#DOOR} is refused though it is passable: a wooden door's
	 * lower half stands on a solid block, so a DOOR can never sit over a
	 * {@link Cell#LIQUID} feet cell in a real world, and the impossible grid it
	 * would admit is no place to float a body. A {@link Cell#SOLID},
	 * {@link Cell#BLOCKED}, {@link Cell#POST} or {@link Cell#LIQUID} (the head
	 * under water) cell is no dry head either.
	 */
	private static boolean floatableHead(Cell head) {
		return head.passable() && head != Cell.DOOR;
	}

	/**
	 * @return whether a parkour jump lands on the cell: a body stands there (see
	 *         {@link #standable}), never in the rungs of a column, which a climb
	 *         move enters and a landing never does, and never in a doorway, whose
	 *         leaf a body squeezes through on a walk and takes off from on no jump.
	 *         The cell of a plate is a landing all the same: a body stands in the
	 *         air it leaves.
	 */
	private boolean parkourStand(int x, int y, int z) {
		return standable(x, y, z) && !climbCell(x, y, z) && grid.cell(x, y, z) != Cell.DOOR
				&& grid.cell(x, y + 1, z) != Cell.DOOR;
	}

	/**
	 * Whether the block holds a body up: a {@link Cell#floor()}, or the plate of an
	 * open trapdoor leaf, whose top edge one stands on and walks along (Story
	 * 7.16's decision, which supersedes Story 7.15's reading of a leaf as no floor
	 * wherever the two meet). Never the rung of a ladder or a vine: a body hangs in
	 * those, it does not stand on them, and {@link BlockModel} gives them the same
	 * box as a leaf.
	 */
	private boolean holds(int x, int y, int z) {
		return holds(grid, x, y, z);
	}

	/** The same, for a grid that is not this search's (see {@link #settle}). */
	private static boolean holds(CellGrid grid, int x, int y, int z) {
		var cell = grid.cell(x, y, z);
		return cell.floor() || cell == Cell.EDGE && !grid.climbable(x, y, z);
	}

	/**
	 * Whether a hop's landing stands on the support it is given. A real floor under
	 * its feet is one. The leaf of an open trapdoor with no floor below the body is
	 * one only when it is nailed to the cell's edge the body came from, along the
	 * axis the hop travels: standing on the leaf's top edge is what the jump
	 * reaches, and it is the same reading as the one a body walks along a leaf row
	 * with. On an equal diagonal, whose direction is as far on both axes, either of
	 * the two near edges serves. A far or a side leaf is nothing to land on, the
	 * body would hang over the gap it has just crossed: it is a landing only if the
	 * cell just beyond it along that axis holds a real floor as high as the
	 * landing's own feet, which catches the overshoot (Story 7.16's Jardin bank,
	 * whose landing's leaf faces away from the pond and whose landing opens on
	 * mycelium at the feet level). That ground catches a body flying too far, not
	 * one falling short, which {@link #farLand} charges for. Callers have already
	 * asked {@link #holds}, so a climb cell's rung, which holds nobody up, is never
	 * a support (Story 7.16's Package A5).
	 */
	private boolean leafLanding(int dx, int dz, int lx, int ly, int lz) {
		if (grid.cell(lx, ly - 1, lz).floor()) {
			return true;
		}
		int near = dx != 0 && dz != 0 ? BlockModel.face(-dx, 0) | BlockModel.face(0, -dz) : BlockModel.face(-dx, -dz);
		if ((grid.faces(lx, ly - 1, lz) & near) != 0) {
			return true;
		}
		return caught(dx, dz, lx, ly, lz);
	}

	/**
	 * @return whether the landing's support is a leaf whose panel stands on the
	 *         cell's far edge, and on no near one
	 */
	private boolean farPlate(int dx, int dz, int lx, int ly, int lz) {
		return takeOffPlate(lx, ly, lz, dx, dz) == ParkourReach.TAKE_OFF_FAR_PLATE;
	}

	/**
	 * Whether a straight hop off or onto a panel beside its line runs into a block
	 * beside the gap (Story 7.29): a body stands centred on the panel's top, so its
	 * box hangs {@link #OVERHANG} blocks over the next column, unless a wall beside
	 * the panel holds it off.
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
	 * What a landing {@link #leafLanding} accepted adds to the hop's travel because
	 * what holds the body starts past the cell's near face. A block narrower than
	 * its cell (a flower pot) adds the way to it (Story 7.29). So does a panel on
	 * the cell's far edge ({@link #farPlate}): a body falling short of it drops
	 * into the cell the panel leaves open. A panel adds nothing where that cell has
	 * a floor one block under the landing's feet and the body's step height climbs
	 * back onto the panel's top from it, nor for a landing below a floor take-off.
	 *
	 * @param y
	 *            the take-off's feet level
	 * @param climbing
	 *            whether the body leaps off a rung
	 * @return the way to the narrow block, {@link ParkourReach#FAR_LAND},
	 *         {@link ParkourReach#CLIMB_FAR_LAND} off a rung, or {@code 0}
	 */
	private double farLand(int dx, int dz, int y, int lx, int ly, int lz, boolean climbing) {
		if (grid.cell(lx, ly - 1, lz) == Cell.SOLID) {
			var box = grid.footprint(lx, ly - 1, lz);
			return Math.max(dx > 0 ? box.minX() : dx < 0 ? 1 - box.maxX() : 0,
					dz > 0 ? box.minZ() : dz < 0 ? 1 - box.maxZ() : 0);
		}
		if (ly < y && !climbing || !farPlate(dx, dz, lx, ly, lz)) {
			return 0;
		}
		if (step + EPSILON >= 1 && floored(lx, ly - 1, lz)) {
			return 0;
		}
		return climbing ? ParkourReach.CLIMB_FAR_LAND : ParkourReach.FAR_LAND;
	}

	/**
	 * @return whether the cell beyond {@code (lx, ly, lz)} along {@code (dx, dz)}
	 *         (either of the two, on a diagonal) holds a real floor as high as the
	 *         landing's feet: the ground the overshoot stands on (see
	 *         {@link #leafLanding})
	 */
	private boolean caught(int dx, int dz, int lx, int ly, int lz) {
		return dx != 0 && floored(lx + dx, ly, lz) || dz != 0 && floored(lx, ly, lz + dz);
	}

	/**
	 * @return whether {@code (x, y - 1, z)} is a real floor whose top reaches
	 *         {@code y}: ground a body stands on at that level
	 */
	private boolean floored(int x, int y, int z) {
		return grid.cell(x, y - 1, z).floor() && y - 1 + grid.high(x, y - 1, z) + EPSILON >= y;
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
		if (!allowed(id)) {
			return;
		}
		double candidate = g[current] + cost + extra[id];
		if (candidate < g[id]) {
			// Story 7.16's PF-4a: a cheaper way has reached a node the search had
			// already expanded. A ceiling-capped flight prices itself under the
			// heuristic's floor, so the first path found to a node can be dearer than
			// a later one; re-opening the node lets that better way propagate and its
			// successors be relaxed again, rather than leaving the dearer one closed.
			// With an admissible heuristic this branch never fires, so the reopen costs
			// nothing where the search was already optimal. It is kept under the weight
			// (PF-3): it can only drive the returned cost down, so the ≤ weight bound
			// still holds and a capped arc's shortcut is not lost to the inflation.
			flags[id] &= ~CLOSED;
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

	private double distanceSquared(int id) {
		double dx = xs[id] - gx;
		double dy = ys[id] - gy;
		double dz = zs[id] - gz;
		return dx * dx + dy * dy + dz * dz;
	}

	/**
	 * The horizontal distance on the octile metric — a straight block is one, a
	 * diagonal {@link #DIAGONAL_COST} — at {@link #cheapest}, the fastest cost per
	 * block any move of this pace reaches. No uncapped way to the goal costs less
	 * time than this: a walk of the ground it needs costs at least its octile
	 * distance at {@link #scale} or {@link #chainScale}, a full flight less but
	 * never cheaper per octile-block than {@link #cheapest} (Story 7.16's PF-1).
	 * The search re-opens a node a cheaper way reaches, which covers the one edge
	 * that does break the bound, a flight a ceiling caps (Story 7.16's PF-4a). This
	 * value itself is never weighted: the priority inflates it to
	 * {@code g + weight ·
	 * h}, where {@code weight} is the search's own factor (default
	 * {@link #WEIGHT}), and because {@code h} is this admissible bound the weighted
	 * search returns a path within {@code weight} of the cheapest. Keeping
	 * {@code h} raw lets the admissibility test check it directly.
	 */
	private double heuristic(int x, int z) {
		double dx = Math.abs(x - gx);
		double dz = Math.abs(z - gz);
		return (Math.max(dx, dz) + (DIAGONAL_COST - 1) * Math.min(dx, dz)) * cheapest;
	}

	/**
	 * Whether a walked block from (x, y, z) along (dx, dz) is run at the chained
	 * sprint-jump speed: only {@link Pace#FASTEST} chains, and only along a
	 * straight stretch the body would sprint-jump its whole length of — same floor
	 * level, {@link #CHAIN_REACH} blocks clear ahead with room over the head for
	 * the jump (feet, head and feet+2 open), no column or door to break the stride.
	 * It is read from the ground the move sees, not the route taken to reach it:
	 * the same test {@link fr.nekotine.core.navigation.PathWalker} drives its
	 * sprint-jump by, given as a property of the move (Story 7.16's PF-2). A
	 * diagonal needs both the cells its box sweeps beside it clear as well.
	 */
	private boolean chained(int x, int y, int z, int dx, int dz) {
		if (!chains) {
			return false;
		}
		int steps = (int) Math.ceil(CHAIN_REACH);
		for (int s = 0; s < steps; s++) {
			int nx = x + dx * s;
			int nz = z + dz * s;
			if (!chainedCell(nx, y, nz)) {
				return false;
			}
			if (dx != 0 && dz != 0 && (!chainedCell(nx + dx, y, nz) || !chainedCell(nx, y, nz + dz))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return whether (x, y, z) is a block of a chain-jumpable stretch: an open
	 *         floor the body stands on with its head and the room a jump needs
	 *         above it all clear air, so nothing breaks its stride along the way
	 */
	private boolean chainedCell(int x, int y, int z) {
		return grid.cell(x, y, z) == Cell.OPEN && grid.cell(x, y + 1, z) == Cell.OPEN
				&& grid.cell(x, y + 2, z) == Cell.OPEN && holds(x, y - 1, z);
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
		var charged = new double[length];
		var apex = new double[length];
		var plate = new int[length];
		int i = length;
		for (int id = last; id >= 0; id = parent[id]) {
			i--;
			px[i] = xs[id];
			py[i] = ys[id];
			pz[i] = zs[id];
			moves[i] = MOVES[move[id]];
			if (moves[i] == PathMove.PARKOUR) {
				charged[i] = hopCharged[id];
				apex[i] = hopApex[id];
				plate[i] = hopPlate[id];
			}
		}
		return new Result(px, py, pz, moves, charged, apex, plate, reached, expanded, g[last]);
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
		hopCharged[id] = 0;
		hopApex[id] = 0;
		hopPlate[id] = 0;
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
	 * block. A cell is cached packed: its ordinal in 3 bits (the grid has eight
	 * cells, and 3 bits hold eight), its faces, and its floor's low and high tops
	 * and lowest bottom in 1/64 of a block. {@link Passage#OPEN} reads as an open
	 * cell with no face, {@link Passage#FLOOR} as a full block (bottom 0). An
	 * overridden block also reads as a full {@link BlockModel.Footprint}: its own
	 * shape is not seen. The faces a climbable block offers to press into are
	 * cached apart (see {@link #climbFaces}): the packed cell has no room for them.
	 */
	private static final class PassageGrid implements CellGrid {

		private static final Cell[] CELLS = Cell.values();

		/**
		 * The packed cell's override flag: the rule's passage, not the block's own
		 * reading.
		 */
		private static final int OVERRIDDEN = 1 << 29;

		private static final int FULL = pack(Cell.SOLID, 0, 1, 1, 0) | OVERRIDDEN;

		private static final int OPEN = pack(Cell.OPEN, 0, 1, 1, 0) | OVERRIDDEN;

		private static final int BLOCKED = pack(Cell.BLOCKED, 0, 1, 1, 0) | OVERRIDDEN;

		/** The packed cell's climbable flag: a block the body slides down. */
		private static final int CLIMBABLE = 1 << 28;

		private final CellGrid grid;

		private final BlockView view;

		private final PathRule rule;

		private final IdTable cache = new IdTable();

		/**
		 * The press faces of climbable blocks only, seen as the packed cell has no
		 * room.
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

		/**
		 * The press faces are cached apart: the packed cell has no room for four more
		 * bits. Only a climbable block is ever looked up, so the map stays near empty.
		 */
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
				// A scaffolding block keeps the shape of its reading: its top is the floor
				// the cell above it stands on.
				case SOLID, SCAFFOLD -> pack(cell, 0, grid.low(x, y, z), grid.high(x, y, z), grid.bottom(x, y, z));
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
