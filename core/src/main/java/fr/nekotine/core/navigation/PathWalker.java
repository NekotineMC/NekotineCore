package fr.nekotine.core.navigation;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.core.navigation.astar.BlockModel;
import fr.nekotine.core.navigation.astar.BlockModel.Kind;
import fr.nekotine.core.navigation.astar.BlockModel.Reading;
import fr.nekotine.core.navigation.astar.ParkourReach;
import fr.nekotine.core.navigation.astar.SwimReach;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Door;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Drives a {@link Body} along a path, like a vanilla mob follows its own: over
 * 1-block steps, off drops, across gaps and through wooden doors, and in
 * straight lines across open ground, at any angle, reporting a
 * {@link WalkStatus} at each tick.
 *
 * <h2>Tick</h2>
 *
 * <p>
 * The walker has no listener or task of its own: its caller calls
 * {@link #tick()} once per body tick, from the body's tick event (for a bot,
 * {@code BotTickEvent}), so its writes apply that same tick. It writes at
 * {@link ControlPriority#WALKER}, the lowest priority: a melee controller or a
 * brain writing a group the same tick overrides that group only (e.g. a brain's
 * aim wins while the walker's movement still applies).
 *
 * <p>
 * Each tick spent {@link WalkStatus#WALKING} writes the whole movement group
 * (heading toward the next point, forward held, jump on a step, a gap's
 * take-off or a sprint-jump, sprint as the pace asks, every other key released)
 * and a look toward the next point; to open a door it also writes hands. While
 * it waits for the first path of a goal, and when it stops
 * ({@link WalkStatus#ARRIVED}, {@link WalkStatus#STUCK} or {@link #stop()}), it
 * writes neutral movement (every key released, sprint included, heading
 * {@code null}, save the jump it holds in water while it waits); once stopped,
 * it then writes nothing until it gets a new path or goal. It holds sneak
 * through sneak points (see Paths), with sprint and jump released there, holds
 * forward to climb a ladder or vine column (see Paths), the other keys
 * released, and climbs a scaffolding column on jump going up and sneak going
 * down, walking only to the centre of the cell it stands in. While water stands
 * at its body deeper than the swim threshold, four tenths of the distance from
 * its feet to its eye ({@link Clearance#water}, {@link Clearance#waterLevel}:
 * Story 7.17's Package W0, the cut {@code BotPlayer.jump} draws), the walker
 * holds jump on every driving tick, so a bot's held jump swims it up, but not
 * on a climb's, a sneak point's, the walk into a climb cell's or a leaf hop's
 * braking or gliding flight, each of which keeps its own keys; shallower water,
 * where a held key would only bunny-hop the body over a wet floor, holds
 * nothing. A body floating on the water's surface, whose feet sit in a wet cell
 * and whose bob never lands, stands in place of the ground for the gates that
 * wait on a landing, and arms the bank exit too (Story 7.17's Package W2, see
 * {@link #afloat}). At the face of a bank wall it cannot climb, though - the
 * next point of the path standing above the water's own surface on a floor, the
 * body's box pressed against one face of the wall's column - the dip-and-rise
 * takes over the hold, and with it the walker's stall watchdog: the tick
 * releases jump and keeps forward to sink under the bank's top, then holds
 * jump, forward and the sprint the body can give to ride the wall kick up the
 * face and onto the bank, retrying a rise that gains nothing, ending the walk
 * STUCK after as many failed tries as {@link SwimReach#EXIT_TRIES} counts or
 * once the manoeuvre outlasts {@link #EXIT_TICKS} armed ticks, and handing the
 * drive back the moment the body stands dry, finds a climb, or is flung past
 * {@link #OFF_PATH_DISTANCE} from its own track (Story 7.17's Package W0b). And
 * a body whose breath runs out under the surface - eyes under it with no more
 * than {@link #BREATH_GUARD} ticks of air left, the breath the tallest rise a
 * path plans costs to swim - is driven for its head instead of its walk: the
 * tick holds jump and gives up sprint over whatever the drive had chosen, and a
 * dip still sinking is turned into its rise on that tick, so the body climbs to
 * breathe rather than finish a sink it has no breath for (Story 7.17's Package
 * W3). A body that reports {@link Body#FULL_AIR} whatever happens - the dry
 * answer of {@link Body}, which a body tracking no breath gives - is never
 * guarded: it keeps W0's hold and W0b's bounds, which end the walk on their
 * own. Beyond that the walker does no more for water: it never closes doors,
 * teleports or sets velocity; on a climbable block standing above the next
 * point of its own path it releases its keys and the body slides down until it
 * first lands: the body's own physics move it.
 *
 * <p>
 * Water is where a body most easily leaves its walk without noticing, and a
 * walker walking to a goal takes the leaving itself as the signal to search
 * again: a body that stands - or floats, since Package W2's bob stands in place
 * of the ground - further than {@link #OFF_PATH_DISTANCE} blocks from the
 * stretch of track it is driving is somewhere else than its path says, and the
 * walker asks its finder afresh from where the body actually is, once per
 * straying. Until that search lands the old path is neither driven nor counted
 * against the stuck delay - a distance watchdog would else report STUCK on the
 * very fall, push or teleport the search was asked to answer - and the body
 * coasts with its keys released, W0's held jump kept while the water stands
 * deep enough to swim. A search that fails leaves the walk with a track the
 * body is not on, and ends it {@link WalkStatus#STUCK} like a failed first one;
 * an armed bank exit is no shelter either, and disarms before a body flung past
 * the distance (Story 7.17's Package W3, review W3). And the distance is not
 * the only leaving it reads: a body that settles - stood or floating - within
 * it in water no point of the driven stretch planned for, the swimmer a hop
 * that fell short left in a pond cell the dry path only crossed above, asks the
 * same one search from where it is, so it is re-routed out of the water rather
 * than drive a counted stall down to STUCK inside it (Story 7.17's Package W3b,
 * see {@link #strayedIntoWater}).
 *
 * <h2>Pace</h2>
 *
 * <p>
 * {@link #setPace} picks the pace, {@link Pace#WALK} by default. The pace is
 * kept across walks, stops and arrivals, and a change applies from the next
 * tick's write, also mid-walk (no neutral tick, the path and stuck delay are
 * kept). Every movement is keys held through the body's controls, never a
 * velocity: the body's own physics move it.
 * <ul>
 * <li>{@link Pace#WALK}: sprint released, also for a gap that needs it.</li>
 * <li>{@link Pace#SPRINT}: sprint held, whatever {@link Body#canSprint()}: a
 * bot starts sprinting only when a vanilla client could, and walks with the key
 * held otherwise.</li>
 * <li>{@link Pace#FASTEST}: the walker picks the movement on each tick. When
 * {@link Body#canSprint()} is false it walks (sprint released, jump only for a
 * step or a rise). On a line (see Lines below), it holds sprint, and also jump
 * when the body stands on the ground at the line's level, within
 * {@value #LINE_TOLERANCE} block of it, at least {@value #SPRINT_JUMP_REACH}
 * blocks along it from the next rise it jumps or the line's end (a rise it
 * walks up does not stop it), with the block above head height (the column's
 * level + 2) passable over every column swept until there. Off a line, it holds
 * sprint, and also jump (a sprint-jump, which the body's physics boost) when
 * the body stands on the ground on a straight flat stretch, within
 * {@value #LINE_TOLERANCE} block of its line, at least
 * {@value #SPRINT_JUMP_REACH} blocks horizontally from the stretch's last
 * point, and the block above head height (feet + 2) is passable in every column
 * from the body's segment to that point (both side columns of each diagonal
 * move included). A stretch is a run of consecutive points on one level, each
 * one step in the same axis or diagonal direction, from the point before the
 * current one, with no door in any point's feet or head block and no sneak
 * point; a turn, step, drop, gap, door, sneak or climb point ends it. Jump is
 * pressed on each grounded tick that qualifies and released in the air, so the
 * body jumps again on its first tick on the ground; the reach leaves it a
 * stride of ground to settle at sprint speed before the stretch ends.</li>
 * </ul>
 * A {@link PathFinder} search started by {@link #walkTo} is for the pace at
 * that time, with the body's step height
 * ({@link PathFinder#find(Location, Location, PathRule, Pace, double)}), or for
 * {@link Pace#WALK} when {@link Body#canSprint()} is false then, so it offers
 * no gap that needs sprint to a body that cannot sprint for it. A pace changed
 * while walking to a goal starts a new search at the next tick; the old path is
 * followed until the new one lands, as for a moved goal. No search starts while
 * the body is in the air over a gap or a drop: it starts on its first tick on
 * the ground.
 *
 * <h2>Paths</h2>
 *
 * <p>
 * Any {@link PathResult} works, a {@link PathFinder}'s or a vanilla mob's. It
 * is read once and never changed: its points are copied as feet block
 * positions, {@link PathResult#getNextPointIndex()} is ignored and the walker
 * keeps its own cursor, starting at the first point after the one nearest the
 * body. The walker infers each move without hints, reading blocks as
 * {@link BlockModel} does: a point on the body's level or above it is a step
 * when the rise from the body's feet to the point's floor (its low top) or that
 * floor's own height difference (high top minus low top) is more than the
 * body's {@link Body#getStepHeight()}, jumped when the body is on the ground
 * within {@value #STEP_REACH} blocks of it; a lower rise is walked up with no
 * jump. The body's level is the block its feet are in, or, on the ground on a
 * partial floor (a slab, a closed trapdoor, a dirt path), the block above that
 * floor. A lower point is a drop, walked off with no special input, and reached
 * only once the body landed; a body in the air one block above a flat point (as
 * a sprint-jump passes it) reaches that point; a point more than one block from
 * the one before along one axis (the other coordinate equal) is a gap jump from
 * that take-off point, which needs sprint when the gap between them is more
 * than 1 block: the body heads for the landing with forward held (and sprint,
 * at {@link Pace#SPRINT}, or at {@link Pace#FASTEST} when it can sprint, on the
 * run-up as in the air), presses jump once it stands on the ground at the
 * take-off level at least {@value #GAP_TAKEOFF} block past the take-off block's
 * centre along the gap's axis (sooner off a leaf's plate, see
 * {@link #seamTakeOffs}), up to the tick after the step that leaves the block
 * at a straight gap, on which a jump still takes, and reaches the landing only
 * once landed in it (a {@link PathMove#PARKOUR} point is the same leap, off
 * both axes or under a low ceiling, and that hint is the only one the walker
 * needs for a move its own geometry does not tell it). A body that is there but
 * still moving away from the landing, because it came onto the take-off from
 * the landing's side, does not jump on that speed: it goes back to the block's
 * centre first and runs up from there, once per take-off (Story 7.24, see
 * {@link #backsForARunUp}); a closed wooden door in the next point's feet or
 * head block is right-clicked, at most once every {@value #DOOR_RETRY_TICKS}
 * ticks. A point is a sneak point when its head block is a {@link Kind#FLOOR}
 * (only a sneaking body fits under it), or when a {@link HintedPathResult}
 * hints it {@link PathMove#SNEAK}: the body holds sneak, walking (sprint and
 * jump released), from when its current point is a sneak point until its box,
 * at the point's level, no longer overlaps a sneak point among the current one
 * and the two before it. A point is a climb point when a
 * {@link HintedPathResult} hints it {@link PathMove#CLIMB}, or, with no hint,
 * when the point before it stands in the same column one level up or down and
 * either end's feet block is climbable (a ladder or vine) or scaffolding, or
 * the lower end stands on scaffolding: it is reached when the body's block and
 * level match it, no ground needed. While the body's feet are in a ladder or
 * vine and its point is no leap out of that column, it holds forward with
 * sprint, jump and sneak released (a held sneak would stop the slide and the
 * climb): toward the first press face of its own block, north, east, south then
 * west, when its point is above it in the same column, on the ground as much as
 * in the air (a column's foot often stands on a floor of its own, and only the
 * press takes the body off it), or toward that point when it is above it in a
 * neighbouring column (the top exit: pressing into its floor block climbs the
 * body until it steps onto it); every key released when its point is a climb
 * point below it in the same column, so the path's own descent slides (a jump
 * through a ladder past a point that is no climb of its own keeps driving, and
 * a descent cannot be driven at all: pressing a climb face is what makes a body
 * rise), and half-way between its face and its point when that point is a climb
 * cell beside it on its own level (the move along the wall: aimed at the point
 * alone the body lets go of the wall, and a vine has no box of its own to hold
 * it, so it sinks out of the column). A body walking up to a column on its own
 * level walks the last step in: sprint and jump released toward a climb point,
 * since a run (or a leap) carries it past a vine, which has no box to stop it.
 * A column the body's feet are not in is entered from the ground, with jump
 * held: toward the press face of the climb cell over its head (the lowest rung
 * of a ladder nailed above the floor), toward the climb cell diagonally beside
 * it on its own level (the foot of a column hung over a shaft, the only cell of
 * it out of reach of a walk), and toward the exit above a column whose top
 * floor stands higher than the climb leaves the body (a slab over a wall's top
 * course: the rungs end below its face, and a held jump is all the rise a body
 * off the ground can ask for). A scaffolding column is climbed with no press:
 * when its cursor is the climb point one level above it in its own column and
 * its feet block is scaffolding, the body holds jump, and when the cursor is
 * the climb point one level below and the block under its feet is, it holds
 * sneak once its box is inside the cell (a scaffold holds a body that does not
 * sneak, and lets a sneaking one sink to the top of the next); releasing the
 * key leaves the body standing where it is. Forward comes with either while the
 * body's box still overlaps a neighbour, aimed at the cell's centre: the
 * scaffold's own cube squeezes a body that entered the cell edge-first back out
 * of the column, and it climbs nothing until it stands inside the block. Going
 * down, that walk is unsneaked: a sneaking body gets no step, so the block it
 * came off catches it at the column's edge and it never sinks. Scaffolding
 * slides nothing: a body in it with no descent to take stands on the block
 * under its feet until it is driven. A {@link HintedPathResult}'s other hints
 * name the same moves the walker infers, so the walker needs none of them; its
 * {@link PathMove#CLIMB} points are what a slide, a traverse along the wall and
 * the three entries above ask for, since a cell a body can stand in is often
 * climbable (a vine hangs in a walkable cell).
 *
 * <p>
 * A {@link PathMove#PARKOUR} point is a leap from the point before it (Story
 * 7.16): a landing off both axes over the columns the body sweeps, a straight
 * one whose arc a ceiling caps, a diagonal one whose line runs into a wall
 * pillar - a neo - or a leap out of a ladder or vine column, away from the wall
 * it hangs on. It is driven as a gap jump is: the body holds forward (and
 * sprint, at {@link Pace#SPRINT}, or at {@link Pace#FASTEST} when it can
 * sprint) on the run-up and through the air, presses jump once it stands on the
 * ground at the take-off level at least {@value #GAP_TAKEOFF} block past the
 * take-off block's centre <em>along the hop's own direction</em>, and reaches
 * the landing only once landed in its block. Off both axes, the body is lined
 * up first: while it still stands on the take-off block short of that point, or
 * off the hop's line by more than {@link #HOP_ALIGNMENT} block, it is aimed at
 * the point rather than at the landing, which brings it onto the line without
 * leaving the floor under it; once it stands on the seam, its heading is the
 * one the landing is aimed along, so it turns as the body travels and no other
 * key changes in the air - except on a <em>neo</em>: a hop off both axes whose
 * body's swept line runs through a wall pillar standing in the take-off's row
 * or file, with the column beside it on the landing's side open. The keys are
 * held the same; only the heading swings - at the open side column until the
 * body's box has cleared the pillar's plane past the wall's inner face, then
 * back along the hop to the landing. A neo is read with the path, like the
 * ceiling, from blocks the walker reads itself; the refusal on the take-off is
 * unchanged. Its hop runs along its own line into the pillar it swings round,
 * so the seam a diagonal gap is leapt from is a point the body can never stand
 * on: the run-up stops against the wall short of it, and the neo is jumped from
 * there once the body reaches the pillar, from a take-off point it can actually
 * reach, the swing in the air carrying it round. A leap out of a column is
 * taken off the rungs, where no ground is to be had: a body whose feet are in
 * the take-off cell, at its level, off the ground, with a
 * {@link PathMove#PARKOUR} leap away from that column as its point, stops
 * pressing the wall it climbed, is aimed at the landing (the heading that
 * leaves the column is the one away from its face, since no climb jump runs
 * along the wall), holds forward with sprint as the pace asks, and presses jump
 * there and then: the press is what takes a body off a rung, and a seam inside
 * a block that clamps its speed to what the climb allows has nothing to stand
 * on. Its reach is the search's own law, {@link ParkourReach}, replayed with
 * the charge and apex that search recorded for the hop - and a path that
 * records none is judged from the cells' centre distance, which stops a walking
 * body past {@value #PARKOUR_WALK_REACH} block. A walking body - a body out of
 * food at {@link Pace#FASTEST} among them, for a body that cannot sprint walks
 * - leaps what that law gives to a walking reach: a straight gap of 1 block
 * (Story 7.4), a hop off both axes within it, its (1,1) neos included (Story
 * 7.16 measured walking bodies take them); a longer hop, or one an obstacle's
 * face is swung past at full reach, is a sprinting body's leap only, and so is
 * a straight gap of 2 blocks. No walking body was measured clearing an arc a
 * ceiling caps - a block at the level above the head, over the take-off, over
 * any column the hop sweeps, or over the landing, leaves it no room to rise
 * ({@code ParkourReachIT}), and a walking body is stopped by that cap at any
 * distance. The walker reads the ceiling, and the pillar and open column of a
 * neo, once, with the path, and refuses what the body cannot do: standing on
 * the ground, or hanging in the column a climb jump leaves, with a leap the
 * body's pace cannot fly as its current point, is {@link WalkStatus#STUCK} on
 * the take-off, so it never falls into the columns it would not clear; a body
 * the rungs hold is left to slide back down the column it came off. The hint
 * asks for none of that on its own: a straight gap is still read from the
 * geometry alone, and {@link PathMove#PARKOUR} only says a diagonal stride is a
 * leap, and names the head-hitter it was searched for.
 *
 * <p>
 * Two things delay the press of a gap jump or a parkour hop (Story 7.30). A
 * body whose leap would come down short, for want of speed or under a ceiling,
 * runs on over its take-off first, see {@link #runsOn}. And one off the row of
 * a straight gap lines up on it, as for a hop off both axes, where a block
 * beside that row is in its way, see {@link #onHopLine}.
 *
 * <p>
 * Points are aimed at their block centre, except past a post and onto a leaf:
 * the points of the move through a cell whose feet or head block is a
 * {@link Kind#POST} — that cell and the neighbours one step away along its
 * axis, a path that turns at a post not being aimed — are aimed at the middle
 * of the band they share on the axis across the move, and reached only with the
 * body inside it. The band is the overlap of the {@link BlockModel#postGap}s of
 * all those points, on the side, {@code +1} tried first, that is open and
 * allowed by the rule at their feet and holds no post one below, and at least
 * {@link BlockModel#POST_SLACK} wide; posts aiming one point together intersect
 * their bands, and a point whose bands share too little takes the later post's.
 * A point whose floor block reads {@link Kind#EDGE} and is not climbable — the
 * plate of an open trapdoor or iron door, whose top edge is the only floor of
 * its cell, the same one {@code AStarSearch} holds a body on — has nothing
 * under the cell's centre: it is aimed at the middle of the band of centres
 * whose box still overlaps that plate by {@link BlockModel#FLOOR_OVERLAP}
 * block, on the axis of the face it stands against, and reached only inside
 * that band; a final point is arrived at only inside it too. A point a leaf and
 * a post both aims keeps the post's band, or the two intersected when they
 * share an axis. The blocks are read as a line reads them, through the walk's
 * rule, and the aim is frozen with the path. How the body moves there is
 * unchanged: the pace still sprints, and jumps where a jump is allowed. Only a
 * hop onto such a plate, or onto a landing with nothing behind it that it would
 * slide off (Story 7.25, see {@link #brakeOnLanding}), brakes. The arc onto a
 * plate flies some three and a half blocks from the seam, further than the band
 * is wide, and the shaft behind the leaf catches nothing, so once the room left
 * to the aim is no more than {@link #HOP_BRAKE} times the body's step of the
 * last tick, the air holds the backward key instead of the forward one, and
 * neither once the body stops gaining on the aim, which sets it down at the
 * middle of the band with no speed left to slide it off the plate's far edge
 * (Story 7.16's Package B6b). A braking hop keeps the heading of its line
 * rather than the aim's, which would turn about as the body came level with it;
 * its seam and its sprint are its own still. A diagonal hop onto such a plate
 * is pressed only once the body's step across the plate's thin axis is one that
 * brake can be expected to stop inside the band; until then the body steers
 * back at its seam, which sheds the step (Story 7.23, see
 * {@link #runUpCrossesThePlate}).
 *
 * <h2>Lines</h2>
 *
 * <p>
 * The path says where the body may go; the walker picks how it travels it.
 * Rather than aim at each point in turn (45° zigzags), it heads in a straight
 * line from the body to the furthest point it can reach, its line's end, and
 * its cursor jumps to that point. A line goes to a point P at most
 * {@value #LOOKAHEAD} points past the current one, and replaces only walks and
 * 1-block steps up: a drop, a gap or parkour jump, a sneak point, a climb
 * point, a point aimed past a post or onto a leaf, or a door (open or closed)
 * in a point's feet or head block ends the lines before that point; no line is
 * taken while the body sneaks, climbs or heads for an aimed point. It is only
 * taken from the ground, when shorter than the path stretch it replaces, and
 * when it holds against the blocks: the body's box, widened by
 * {@value #LINE_MARGIN} block on each side, swept along it, overlaps only
 * columns with a floor and open feet and head blocks (doors excluded) at their
 * level, as {@code AStarPathFinder} reads blocks ({@link BlockModel}), at every
 * point over a column of the line's level there; the level rises by one block
 * at a time, never falls, and the column the body passes over above its own
 * level (after a rise, or while it may jump one) has its blocks open up to the
 * body's head. In {@link #walkTo}, the walker's rule applies as in a search:
 * its {@link PathRule#passage} overrides the blocks (read through a
 * {@link BlockView} of the live world), {@link PathRule#allows} must hold for
 * each swept column at its level (and at each level the body crosses above it),
 * and {@link PathRule#cost} must be 0 there unless it is one of the points the
 * lines replace, from the one before the point the body walked to when it left
 * the path; on a path given to {@link #follow}, {@link PathRule#ANY}. Lines to
 * later points are looked for each tick on the ground, from the furthest point
 * down, at most {@value #MAX_LINE_CHECKS} lines checked per tick (the next tick
 * goes on from there); a longer line found while on one replaces it. Floors may
 * be partial: the floors of one level spread at most the body's step height,
 * and a rise is walked when it lifts the body by at most its step height,
 * jumped up to {@link BlockModel#JUMP_RISE}, and refused above it. On a line,
 * the body jumps a rise it does not walk when it stands on the ground within
 * {@value #RISE_REACH} block of it along the line ({@value #SPRINT_RISE_REACH}
 * when sprinting), from where its widened box first overlaps the higher column.
 * A body more than {@value #LINE_MARGIN} block from its line (pushed, or off a
 * missed step), or on the ground off its levels, leaves it: its cursor goes
 * back to the point after the one nearest it, and it looks for a line again.
 *
 * <h2>Status</h2>
 *
 * <p>
 * {@link WalkStatus#ARRIVED}: the body stands within {@value #ARRIVAL_RADIUS}
 * blocks horizontally of the final point's aim, at its level, inside its band
 * when one aims it past a post or onto a leaf, and the path reaches its goal;
 * at the end of a path whose {@link PathResult#canReachFinalPoint()} is false,
 * the walker reports {@link WalkStatus#STUCK} instead. {@link WalkStatus#STUCK}
 * also when, for the stuck delay, the body reached no new point and got no
 * {@value #PROGRESS_STEP} block closer to the current one; and at once when the
 * body stands on the ground, or hangs in the climbable column a
 * {@link PathMove#PARKOUR} leap takes off from, with a gap or a parkour hop
 * that needs sprint as its current point, and cannot sprint for it (at
 * {@link Pace#WALK}, or {@link Body#canSprint()} false), so it never jumps a
 * gap it cannot clear and stops on the take-off; and, walking to a goal, when
 * the same leap - the same take-off and landing blocks - came down short
 * {@value #LEAP_TRIES} times in the walk, on the tick the last one comes down
 * (Story 7.24, see {@link #leapMissedForGood}).
 *
 * <h2>Goal</h2>
 *
 * <p>
 * {@link #walkTo} walks to a goal through a {@link PathFinder}. Called again
 * while walking, it only moves the goal: a new search starts once the goal is
 * {@value #RESEARCH_DISTANCE} block or more from the last searched goal and no
 * search is in flight. The body keeps following the old path until the new one
 * lands; the walker adopts it at its next tick (never in the search's
 * callback), or at the landing of the gap or drop the body is in the air over,
 * resuming at the first point after the one nearest the body, with no neutral
 * tick and without restarting its stuck delay - save for a path the walk needs,
 * its first or a strayed body's, which starts it anew. While a newer goal is
 * being searched, the end of the old path is neither an arrival nor stuck. A
 * failed search keeps the old path, or reports {@link WalkStatus#STUCK} when
 * there is none - save the one asked because the body strayed off its track,
 * which ends the walk however the path is held: the path it would keep is the
 * stray the search was asked to answer (Story 7.17's Package W3, see Tick
 * above). {@link #rewalkTo} starts a new walk, under another rule say, without
 * stopping the body: it carries on along the old path until the new one lands.
 *
 * <p>
 * The same world and inputs give the same walk. Main thread only:
 * {@link #follow}, {@link #walkTo}, {@link #rewalkTo}, {@link #stop},
 * {@link #setPace} and {@link #tick} throw {@link IllegalStateException} off
 * it. Exceptions thrown while ticking (by the body or the finder) propagate to
 * the caller.
 */
public final class PathWalker {

	/** Default stuck delay, in ticks. */
	public static final int DEFAULT_STUCK_TICKS = 40;

	/** How close, horizontally, the body must stand to the final point. */
	public static final double ARRIVAL_RADIUS = 0.5;

	/** The gain toward the current point that counts as progress, in blocks. */
	public static final double PROGRESS_STEP = 0.1;

	/** How far, horizontally, from a step the body jumps, in blocks. */
	public static final double STEP_REACH = 1.2;

	/**
	 * How far, horizontally, from a stretch's last point the body must stand to
	 * sprint-jump, in blocks: one sprint-jump (about 3.7 to 4 blocks, measured on a
	 * bot in {@code PathWalkerIT}) plus a stride to settle.
	 */
	public static final double SPRINT_JUMP_REACH = 5.0;

	/**
	 * How far from a stretch's line the body may stand to sprint-jump, in blocks:
	 * with half the body's width (0.3), its box stays inside the stretch's columns.
	 */
	public static final double LINE_TOLERANCE = 0.2;

	/**
	 * How far past the take-off block's centre, along the move's direction, the
	 * body jumps a gap or a parkour hop, in blocks. Its box leaves the block past
	 * 0.8, so a body moving up to 0.5 block per tick still jumps from the block.
	 * The same seam {@code ParkourReachIT} measured a hop's reach from.
	 */
	public static final double GAP_TAKEOFF = 0.3;

	/**
	 * How far apart, centre to centre, the blocks of a parkour hop may be for a
	 * walking body to make it, in blocks, when the path carries no recorded charge
	 * for the hop: {@code ParkourReach}'s walking leap reaches 1.85 block past the
	 * take-off seam ({@code ParkourReachIT}'s walking runs), and a centre-to-centre
	 * distance leaves that seam 0.5 block plus the body's own half-width early
	 * ({@link ParkourReach#charged}), so the hop reads walkable up to 1.85 + 0.5 +
	 * 0.3 = 2.65 block away. A hinted path of this library's own search carries the
	 * hop's true charge and apex, which {@link Track#hopRefused} asks the shared
	 * law with; this figure is what a foreign, unhinted, or unrecorded path is
	 * judged by, reading the cell geometry alone: a walking body is stopped past
	 * it, a sprinting one not at all. Whether a walking body may cross a straight
	 * gap of 2 blocks at all is the search's own rule, not this measure's.
	 */
	public static final double PARKOUR_WALK_REACH = ParkourReach.WALK_REACH + 0.5 + BlockModel.BODY_HALF_WIDTH;

	/**
	 * How far off the line of a hop off both axes the body may stand and leap from
	 * it still, in blocks. The arc keeps the sideways offset the take-off had, and
	 * the landing is one block, which holds the body's box with half a block minus
	 * {@link BlockModel#BODY_HALF_WIDTH} to spare at each edge: a body aligned
	 * within this much of the line, which runs from the take-off block's centre to
	 * the landing's aim (its band's middle once a post bands it, Story 7.16's
	 * Package B6a), comes down inside the landing's block. {@code ParkourReachIT}
	 * pressed jump exactly on it; a body standing at the take-off block's centre is
	 * on it too, so this only lets a drifted body back onto the line.
	 */
	public static final double HOP_ALIGNMENT = 0.2;

	/**
	 * How far inside the face of a neo's pillar the body's box may be, or fall
	 * short of it, and still count as having run up against the wall it swings
	 * round, in blocks. A sprint run-up settles against a face with a sub-block of
	 * give, and the walker reads the box a hair narrower than it is (see
	 * {@link #BODY_HALF_WIDTH}), so a body stopped at the pillar is judged to have
	 * reached it within this much.
	 */
	private static final double NEO_CONTACT = 0.05;

	/**
	 * How far short of the face of a bank's wall the body's box may stand and still
	 * count as pressed against it for the dip-and-rise (Story 7.17's Package W0b).
	 * The same give as {@link #NEO_CONTACT}: a swimming body settles against a wall
	 * within a hair of its face, and the box is read a hair narrow.
	 */
	private static final double BANK_CONTACT = 0.05;

	/**
	 * How long the whole dip-and-rise may stay armed before the walk is given up
	 * STUCK (Story 7.17's Package W0b): half of {@link SwimReach#AIR_MAX} over
	 * {@link SwimReach#AIR_LOSS_PER_TICK}, 150 ticks — a body that spent half its
	 * breath at one bank has no bank left to reach. Dip and rise ticks count
	 * together, and an armed exit suspends the walker's own stall watchdog, so this
	 * bound and {@link SwimReach#EXIT_TRIES} are the only patience the manoeuvre
	 * answers to (see {@link #exitDrive}).
	 */
	private static final int EXIT_TICKS = SwimReach.AIR_MAX / SwimReach.AIR_LOSS_PER_TICK / 2;

	/**
	 * How much slack {@link #BREATH_GUARD} adds to the bare climb it covers (Story
	 * 7.17's Package W3), in ticks. A body told to rise is not rising at
	 * {@link SwimReach#RISE_WALK_SPEED} on the tick it is told: it comes out of a
	 * dip of {@link SwimReach#EXIT_DIP} through the pose and the surface bob, and
	 * the meter drains a tick only while the head stays under, so the clock and the
	 * climb never start together. Fifteen: a tenth of {@link SwimReach#AIR_MAX},
	 * two blocks of this rise. Provisional, like {@link SwimReach#EXIT_DIP}, until
	 * package W4's swim rows re-pin it against a measured drown.
	 */
	private static final int BREATH_GUARD_MARGIN = 15;

	/**
	 * The air, in ticks, at which a body under water is driven for its head and not
	 * for its walk: it holds jump and gives up sprint, whatever else the tick had
	 * chosen, and a bank dip still sinking turns into its rise at once (Story
	 * 7.17's Package W3, see {@link #breathless()}).
	 *
	 * <p>
	 * What the tallest climb a path plans costs to swim, plus
	 * {@link #BREATH_GUARD_MARGIN}. That climb is {@link SwimReach#MAX_RISE} levels
	 * - 15, the tighter of half a breath of rise and the reach of the world a
	 * default finder reads, derived there - which a walked body's held jump crosses
	 * at {@link SwimReach#RISE_WALK_SPEED}, 0.131 of a block a tick: 15 / 0.131 =
	 * 114.5, 115 ticks, and the meter loses {@link SwimReach#AIR_LOSS_PER_TICK} a
	 * tick, so 130 with the margin. A body under water with less left cannot also
	 * make the climb its walk is asking of it and must be sent up on its own; with
	 * more it keeps its drive, its bank exit, and their bounds -
	 * {@link #EXIT_TICKS} of 150 armed ticks, and
	 * {@link SwimReach#AIR_GAIN_PER_TICK} refills four times faster than the drain
	 * once the head clears.
	 *
	 * <p>
	 * The read is the body's own: {@link Body#isUnderWater()} and
	 * {@link Body#getRemainingAir()}. {@link Body}'s defaults answer dry and at
	 * {@link Body#FULL_AIR}, so a body that tracks no breath is never guarded here
	 * - it keeps W0's hold and W0b's exit, which end the walk STUCK on
	 * {@link #EXIT_TICKS} or {@link SwimReach#EXIT_TRIES} whatever the meter says.
	 */
	public static final int BREATH_GUARD = (int) Math.ceil(SwimReach.MAX_RISE / SwimReach.RISE_WALK_SPEED)
			+ BREATH_GUARD_MARGIN;

	/**
	 * How many rise ticks without a gain of {@link #EXIT_RISE_GAIN} call a rise
	 * failed (Story 7.17's Package W0b): a rise that does not sustain the measured
	 * climb within six ticks is failed. M1b measured the rise at about a
	 * {@code 0.13} of a block a tick (see {@link SwimReach#RISE_PER_TICK}) while
	 * the surface bob the tap rides gains no more than three hundredths a tick
	 * (that band's {@link SwimReach#FLOAT_LOW} to {@link SwimReach#FLOAT_HIGH} over
	 * the taps' eight-tick rhythm): six ticks of it never reach the measured climb,
	 * while six ticks of a real rise clear half a block. Provisional, like
	 * {@link SwimReach#EXIT_DIP}, until Package M1c measures it.
	 */
	private static final int EXIT_RISE_STALL = 6;

	/**
	 * What a rise tick must gain over the best before it to stay alive (W0b): well
	 * under M1b's measured rise of 0.13 a tick, well over the surface bob's few
	 * hundredths. Provisional, like {@link #EXIT_RISE_STALL}.
	 */
	private static final double EXIT_RISE_GAIN = 0.05;

	/**
	 * How far, in multiples of the body's own step of the last tick along the
	 * plate's axis, the room left to a leaf plate's aim still counts as a braking
	 * arc (Story 7.16's B6b). A body braking in the air loses a tenth of its speed
	 * and the input's own measure every tick, so it covers about three times the
	 * step it had before it stops: a sprint pace's 0.29 block per tick brakes over
	 * 0.85 block, the walking pace's 0.15 over 0.45. The rule reads a little beyond
	 * that, since the fall which follows the brake still carries the body on;
	 * against its own last step rather than a fixed length is what holds it to the
	 * pace it is driven at.
	 */
	private static final double HOP_BRAKE = 3.1;

	/**
	 * How many times one walk to a goal may come down short of the same leap before
	 * it is given up {@link WalkStatus#STUCK} (Story 7.24): each miss before the
	 * last is answered by a new search, which offers the same leap again.
	 */
	public static final int LEAP_TRIES = 3;

	/**
	 * How far behind the take-off block's centre, along each axis of the leap, a
	 * body going back for its run-up aims, in blocks: past the centre it must
	 * reach, so its heading does not turn about as it comes level with it.
	 */
	private static final double RUN_UP_BACK = 0.1;

	/**
	 * The longest step, in blocks, that may have carried a body off the take-off
	 * block it stood on the tick before: twice what a sprint-jump's first tick
	 * covers. A longer one is a teleport, and the block is not under it (Story
	 * 7.22).
	 */
	private static final double STEP_OFF = 1;

	/**
	 * The step along the leap, in blocks a tick, under which a body still moves
	 * away from its landing: a hair below zero, so a body at rest leaps at once.
	 */
	private static final double BACKWARD_STEP = -1e-6;

	/**
	 * How much, in blocks a tick along one axis, a body in flight may gain on its
	 * own: more was given to it, by a knockback or a teleport. The air's own input
	 * gains it 0.026 at a sprint, a knockback several tenths; a wall only slows it.
	 */
	private static final double FLIGHT_GAIN = 0.1;

	/** Ticks between two right-clicks on the same closed door. */
	public static final int DOOR_RETRY_TICKS = 10;

	/** How far the goal must move from the last searched goal to search again. */
	public static final double RESEARCH_DISTANCE = 1;

	/**
	 * How far, in blocks, the body may stand from the stretch of track it is
	 * driving before the walk is taken for a stray, and a walker that walks to a
	 * goal searches again from where the body actually is (Story 7.17's Package W3,
	 * see {@link #offPath} and {@link #distanceToTrack}, which is what this
	 * measures).
	 *
	 * <p>
	 * Four, whatever the depth of the drop (Story 7.19 plans them down to 16
	 * blocks): the distance is measured to the whole segment from the edge to the
	 * landing, so a body falling beside it is near it all the way down. The arc a
	 * body flies off such an edge, or off a leaf's plate whose seam the flight from
	 * carries the body some three and a half blocks, lands wide of the straight
	 * chord between the two points - up to about two blocks wide for a walked drop,
	 * more for a body with speed on it. A knockback of the size the integration
	 * rows push with, a sprint run settling against a wall its line turns, a bob on
	 * a surface float, and the few tenths a refused leap leaves the body short of
	 * its take-off all stay inside four. Beyond it stands ground no planned step of
	 * this path reaches: a fall off the walk's own edge, a swept-away swimmer, a
	 * teleport - the Vi6 bot left walking the shore of a pond it had been dropped
	 * into, and reporting STUCK for it.
	 *
	 * <p>
	 * Wide on purpose: a false stray costs a search and a tick of coasting, where a
	 * missed one costs the walk.
	 */
	public static final double OFF_PATH_DISTANCE = 4;

	/**
	 * How many path points past the current one the walker looks at for a straight
	 * line.
	 */
	public static final int LOOKAHEAD = 12;

	/** The most lines the walker checks against the blocks in one tick. */
	public static final int MAX_LINE_CHECKS = 4;

	/**
	 * The margin added to the body's half-width (0.3) when a line is checked, and
	 * how far from its line the body may stray before it falls back to the path, in
	 * blocks.
	 */
	public static final double LINE_MARGIN = 0.2;

	/**
	 * How far before a rise on a line, along it, a walking body jumps, in blocks,
	 * from where its widened box first overlaps the higher column: crossing the
	 * rise square on, its centre is then 0.9 to 1.1 block from the edge, and its
	 * jump (about 0.4 block of travel before it is a block up) clears the edge.
	 */
	public static final double RISE_REACH = 0.6;

	/**
	 * {@link #RISE_REACH} for a sprinting body, whose jump travels about 1 block
	 * before it is a block up, and 2.2 before it comes back down to it (measured on
	 * a bot in {@code PathWalkerIT}).
	 */
	public static final double SPRINT_RISE_REACH = 1.3;

	/** How much shorter than the path stretch it replaces a line must be. */
	private static final double LINE_GAIN = 1e-3;

	/** Tolerance on the body's height when telling its block level. */
	private static final double LEVEL_EPSILON = 1e-3;

	/** What a tick on ordinary ground leaves of a body's step: 0.6 of 0.91. */
	private static final double GROUND_KEPT = 0.546;

	/** What a walk's forward key adds to a body's step on ordinary ground. */
	private static final double GROUND_PUSH = 0.098;

	/** What a sprint's forward key adds to it. */
	private static final double SPRINT_GROUND_PUSH = 0.1274;

	/** A jump's first rise, and what a sprinting one adds to the body's step. */
	private static final double JUMP_RISE = 0.42;
	private static final double SPRINT_JUMP_PUSH = 0.2;

	/**
	 * The step across a plate, in a tick, under which a body has no speed to shed.
	 */
	private static final double AT_REST = 0.02;

	/** What the forward or backward key adds to a body's step in the air. */
	private static final double AIR_PUSH = 0.0196;

	/** What the forward key adds to a sprinting body's step in the air. */
	private static final double SPRINT_AIR_PUSH = 0.0255;

	/** What a tick in the air leaves of a body's step. */
	private static final double AIR_KEPT = 0.91;

	/** What a tick takes from a body's rise, and what it leaves of the result. */
	private static final double GRAVITY = 0.08;
	private static final double FALL_KEPT = 0.98;

	/**
	 * How far above the bottom of an edge's floor block a body still stands at the
	 * edge's level: between a carpet (0.0625), which a path reads as nothing, so a
	 * body landed on one a block below the edge stands that much above its point,
	 * and the lowest floors (0.125, a repeater or two layers of snow).
	 */
	private static final double LOWEST_EDGE = 0.1;

	/** Half the body's width, a hair less so a box flush with a block skips it. */
	private static final double BODY_HALF_WIDTH = 0.3 - 1e-6;

	/**
	 * How far off a cell's centre a body may be with its whole box still inside the
	 * cell: any farther and it overlaps the neighbour's block.
	 */
	private static final double CELL_CENTRE_EDGE = 0.5 - BODY_HALF_WIDTH;

	/** How high a floor must stand for its block to be a wall's full cube. */
	private static final double FULL_TOP = 1.0 - 1e-6;

	/**
	 * How far outside an aim's band a body still stands in it: a hair, so a body
	 * set down exactly on the edge, where the band's own half-width already keeps
	 * the box clear of the post, is not held out of the landing by rounding.
	 */
	private static final double BAND_EPSILON = 1e-6;

	/** Reads closed wooden doors in the world; a seam for tests. */
	@FunctionalInterface
	interface Doors {

		/**
		 * @return the block at that position if it is a closed wooden door, otherwise
		 *         {@code null}
		 */
		Block closedDoor(World world, int x, int y, int z);
	}

	/** The live world's closed wooden doors. */
	static final Doors WORLD_DOORS = (world, x, y, z) -> {
		var block = world.getBlockAt(x, y, z);
		if (Tag.WOODEN_DOORS.isTagged(block.getType()) && block.getBlockData() instanceof Door door && !door.isOpen()) {
			return block;
		}
		return null;
	};

	/**
	 * Reads the blocks a sprint-jump needs clear and a line crosses, those a climb
	 * or a scaffolding ascent holds or slides on, and those that hold water; a seam
	 * for tests.
	 */
	interface Clearance {

		/** @return whether a body's head passes through the block at that position */
		boolean passable(World world, int x, int y, int z);

		/**
		 * @return whether the cell at that position holds water: a water block at any
		 *         flow level, a bubble column, a water plant (seagrass or kelp), or a
		 *         waterlogged block; lava is not water, and the read is the live
		 *         block's, not a {@link BlockModel} one, which has no water kind. That
		 *         the cell holds water says nothing about how deep it stands: see
		 *         {@link #waterLevel}; false where it is not known
		 */
		default boolean water(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return the flow {@code level} of the water block at that position: 0 for a
		 *         source through 7 for the shallowest stand, 8 and above for falling
		 *         water; 0 for any other block, wet or dry, whose water (if it holds
		 *         any) stands like a source's
		 */
		default int waterLevel(World world, int x, int y, int z) {
			return 0;
		}

		/** @return whether the block at that position is a door, open or closed */
		boolean door(World world, int x, int y, int z);

		/**
		 * @return whether a body in the block at that position slides down it; not
		 *         scaffolding, which a body only descends while sneaking
		 */
		default boolean climbable(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return whether the block at that position is a scaffolding a body climbs by
		 *         holding jump or sneak; not a bottom block, which is a plain floor
		 */
		default boolean scaffolding(World world, int x, int y, int z) {
			return false;
		}

		/**
		 * @return for a {@link #climbable} block, the {@link BlockModel#NORTH},
		 *         {@link BlockModel#EAST}, {@link BlockModel#SOUTH} or
		 *         {@link BlockModel#WEST} faces a body in it presses into to climb (a
		 *         ladder's wall side, a vine's attached faces); 0 by default
		 */
		default int climbFaces(World world, int x, int y, int z) {
			return 0;
		}

		/**
		 * @return what the block at that position is to the body, as A* reads it
		 *         ({@link BlockModel#read}), before any rule override;
		 *         {@link Kind#BLOCKED} where it is not known
		 */
		Reading read(World world, int x, int y, int z);

		/**
		 * @return the area of the block's collision boxes on the horizontal plane, in
		 *         block coordinates, as A* reads it
		 *         ({@link BlockModel#footprint(org.bukkit.block.data.BlockData, org.bukkit.World)});
		 *         the full block where it is not known or has no box
		 */
		default BlockModel.Footprint footprint(World world, int x, int y, int z) {
			return BlockModel.Footprint.FULL;
		}

		/** @return the world's blocks, as a rule reads them */
		BlockView view(World world);
	}

	/** The live world's blocks. */
	static final Clearance WORLD_CLEARANCE = new Clearance() {

		@Override
		public boolean passable(World world, int x, int y, int z) {
			return world.getBlockAt(x, y, z).isPassable();
		}

		@Override
		public boolean water(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			if (data == null) {
				return false;
			}
			// The live block, read whole. BlockModel has had a water kind since
			// Package S1, but it is the search's passability view: it leaves the
			// bubble column out of LIQUID and settles a waterlogged block by its
			// shape, while what the swim rules ask here is what carries the body
			// (Story 7.17's Package W0), so the materials are named again.
			var material = data.getMaterial();
			if (material == Material.WATER || material == Material.BUBBLE_COLUMN || material == Material.SEAGRASS
					|| material == Material.TALL_SEAGRASS || material == Material.KELP
					|| material == Material.KELP_PLANT) {
				return true;
			}
			return data instanceof Waterlogged logged && logged.isWaterlogged();
		}

		@Override
		public int waterLevel(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			// Only flowing water names a level: a plant, a column and a waterlogged
			// block hold water with none, and stand the cell like a source does.
			if (data != null && data.getMaterial() == Material.WATER && data instanceof Levelled levelled) {
				return levelled.getLevel();
			}
			return 0;
		}

		@Override
		public boolean door(World world, int x, int y, int z) {
			return Tag.DOORS.isTagged(world.getBlockAt(x, y, z).getType());
		}

		@Override
		public boolean climbable(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			if (data == null) {
				return false;
			}
			// Tag.CLIMBABLE holds scaffolding, but a body there only descends while
			// sneaking: it does not slide on its own.
			var material = data.getMaterial();
			return material != Material.SCAFFOLDING && Tag.CLIMBABLE.isTagged(material);
		}

		@Override
		public boolean scaffolding(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			// The same read a search makes of the same block (BlockModel is the one
			// model): only a scaffold of a grounded column, neither a bottom block nor
			// water.
			return data != null && data.getMaterial() == Material.SCAFFOLDING
					&& BlockModel.read(data, world).kind() == Kind.SCAFFOLD;
		}

		@Override
		public int climbFaces(World world, int x, int y, int z) {
			var data = data(world, x, y, z);
			// The same read a search makes of the same block (BlockModel is the one
			// model): 0 for anything that is not climbed.
			return data == null ? 0 : BlockModel.climbFaces(data, world);
		}

		@Override
		public Reading read(World world, int x, int y, int z) {
			return BlockModel.read(data(world, x, y, z), world);
		}

		@Override
		public BlockModel.Footprint footprint(World world, int x, int y, int z) {
			var footprint = BlockModel.footprint(data(world, x, y, z), world);
			return footprint == null ? BlockModel.Footprint.FULL : footprint;
		}

		@Override
		public BlockView view(World world) {
			return (x, y, z) -> data(world, x, y, z);
		}

		/**
		 * @return the block data, or {@code null} outside the world or a loaded chunk
		 */
		private static BlockData data(World world, int x, int y, int z) {
			if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) {
				return null;
			}
			return world.getBlockAt(x, y, z).getBlockData();
		}
	};

	/** How the walker moves its body this tick, picked from the pace. */
	private enum Movement {
		WALK, SPRINT, SPRINT_JUMP
	}

	/**
	 * What this tick's drive did about the bank exit (Story 7.17's Package W0b, see
	 * {@link #exitDrive}).
	 */
	private enum Exit {

		/** No exit runs: the tick drives its path the ordinary way. */
		NONE,

		/** The tick dipped or rose: its keys were written, nothing else drives. */
		KEYS,

		/** The tries ran out at the bank: the walk ends stuck. */
		STUCK
	}

	/**
	 * What a body in the air does about the leaf's plate it comes down on (see
	 * {@link #brakeOnPlate}).
	 */
	private enum Brake {

		/** Hold forward: the aim is still further than the brake would carry. */
		RUN,

		/** Hold backward: the arc overshoots the plate, so the air brakes it. */
		BRAKE,

		/** Hold neither: the brake has done its work, the body falls onto the plate. */
		GLIDE
	}

	/**
	 * What a body does about its cursor when the move it is on climbs: either its
	 * feet are in a climbable block, or the block it is heading for is one.
	 */
	private enum Climb {

		/** Its feet are not in one, or its cursor is no move along the column. */
		NONE,

		/** Hold forward into a press face of its own block: the cursor is above it. */
		PRESS,

		/**
		 * Hold forward into a press face of the block over its head and jump: the
		 * cursor is that block, the foot of a column whose lowest rung is above the
		 * floor the body stands on.
		 */
		ENTER,

		/**
		 * Jump toward the cursor: the cursor is a climb point diagonally beside the
		 * body, on its own level, with no floor under it (the foot of a column hung
		 * over a shaft, the only cell of it a body can reach from the ground).
		 */
		JUMP_IN,

		/** Hold forward toward the cursor: the exit beside and above the column. */
		EXIT,

		/**
		 * Hold forward toward the cursor and jump: the exit is a climb point two levels
		 * above the body, onto a floor no higher than its step over the column's top (a
		 * bottom slab on a wall's top course). The body climbs to the top of its cell,
		 * which is not enough, and the leap lands it on the floor.
		 */
		RISE,

		/**
		 * Hold forward into a press face of its own block and toward the cursor at
		 * once: the cursor is a climb point beside it on its own level, the move along
		 * the wall the body climbs.
		 */
		TRAVERSE,

		/** Release every key: the cursor is a climb point below it, off the ground. */
		SLIDE,

		/**
		 * Hold jump, and forward toward the cell's centre while the body's box overlaps
		 * a neighbour: the cursor is a climb point one level above in the column of the
		 * scaffolding the body's feet are in, which takes it up while the jump is held.
		 */
		SCAFFOLD_UP,

		/**
		 * Hold sneak once its box is inside the cell, and walk unsneaked toward the
		 * cell's centre while it still overlaps a neighbour: the cursor is a climb
		 * point one level below, in the scaffolding under the body's feet, which lets
		 * it sink into while the sneak is held and stands it on the top of the next
		 * once released.
		 */
		SCAFFOLD_DOWN
	}

	/**
	 * A copied path: feet block positions, read-only, which points are sneak
	 * points, which are climb points, which are parkour hops, which of those a
	 * ceiling caps and which of those a wall pillar stands in the way of (the neo
	 * to swing round it), which are aimed off their block centre because they pass
	 * a post or stand on a leaf (their aim, the axis the band runs across, and the
	 * band they must stay in), and which parkour landings the walker finds
	 * unbandable on their take-off side (the hop to a point whose cell an aim would
	 * leave inside a post) and so must be refused on the take-off. A point
	 * {@link #leaves()} marks is aimed at a leaf's plate: that plate is the only
	 * floor its cell has, and {@link #plateLo} to {@link #plateHi} is that plate's
	 * own band, before the blocks beside it, and the ledge a drop leaves, clip it
	 * into the one the body must stay in. For each parkour hop the search recorded,
	 * {@link #charged} keeps what it charged the flight and {@link #apex} how high
	 * the arc rose, so the walk asks the same law at its own pace (Story 7.16's
	 * review, W1). {@link #seams} says how far past its take-off block's centre the
	 * body leaps each gap hop: {@link #GAP_TAKEOFF} for a full block, less what a
	 * leaf's plate takes back when its panel stands on the edge the body comes from
	 * (Story 7.16's review, W5). {@link #plates} marks every point whose floor is a
	 * leaf's plate, also where a post beside the path took over its aim and it is
	 * no longer in {@link #leaves}: the post moves where the body stands across the
	 * walk, not where the panel ends (Story 7.22).
	 */
	private record Track(PathResult source, World world, int[] xs, int[] ys, int[] zs, boolean[] sneaks,
			boolean[] climbs, boolean[] parkour, boolean[] capped, Neo[] neos, double[] ax, double[] az,
			boolean[] aimed, boolean[] leaves, boolean[] alongX, double[] gapLo, double[] gapHi, double[] plateLo,
			double[] plateHi, boolean[] unflyable, double[] charged, double[] apex, double[] seams, boolean[] plates,
			boolean reaches) {

		int size() {
			return xs.length;
		}

		boolean isDrop(int i) {
			return i > 0 && ys[i] < ys[i - 1] && !climbs[i];
		}

		/**
		 * Whether point {@code i} stands off both axes from the one before it, the way
		 * a diagonal parkour hop does.
		 */
		boolean isDiagonal(int i) {
			return i > 0 && xs[i] != xs[i - 1] && zs[i] != zs[i - 1];
		}

		/**
		 * Whether point {@code i} is a leap from the point before it: more than one
		 * block along one axis, the other coordinate equal, which is read from the
		 * geometry alone, or a {@link PathMove#PARKOUR} landing off both axes, which
		 * only the hint tells (Story 7.16: a diagonal stride is a walk until the search
		 * says it is a jump).
		 */
		boolean isGap(int i) {
			return isLeap(xs, zs, i, parkour);
		}

		/**
		 * Whether point {@code i} is a leap the body cannot fly at its pace: the one
		 * law of {@link ParkourReach}, asked with the charge and apex the search
		 * recorded for this very hop at the reach the body's pace gives a leap (Story
		 * 7.16's review, W1) - so the walk refuses exactly what the search would not
		 * have flown it. An arc below the free apex keeps the ceiling's word: no
		 * walking body was measured clearing one. Where the path records nothing - a
		 * foreign hint, or a straight gap, which is Story 7.4's measure and not a
		 * parkour one - the cell geometry stands in, charged as
		 * {@link #PARKOUR_WALK_REACH} explains, and only a walking body is refused: a
		 * sprinting one was never stopped by an unhinted leap's length.
		 */
		boolean hopRefused(int i, double reach, boolean sprints) {
			if (!isGap(i)) {
				return false;
			}
			if (charged[i] != 0) {
				return !ParkourReach.reaches(reach, apex[i], 0, charged[i])
						|| !sprints && apex[i] < ParkourReach.APEX - 1e-6;
			}
			if (capped[i]) {
				return !sprints;
			}
			return !sprints && !ParkourReach.reaches(reach, ParkourReach.APEX, 0,
					ParkourReach.charged(Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]), false));
		}

		/**
		 * Whether point {@code i} is a parkour landing the walker cannot aim: its cell
		 * holds a post, but the take-off's side of it has no gap to stand in (Story
		 * 7.16's Package C, review W4). An aim there would put the body inside the
		 * post, so the leap to it is refused STUCK on the take-off.
		 */
		boolean hopUnflyable(int i) {
			return unflyable[i];
		}

		/**
		 * Whether point {@code i} is reached only once the body landed in it: never a
		 * climb point, whose rungs hold it.
		 */
		boolean needsGround(int i) {
			return !climbs[i] && (isDrop(i) || isGap(i));
		}

		/**
		 * Whether point {@code i} is a walk level with the one before, itself reached
		 * on foot.
		 */
		boolean isFlat(int i) {
			return i > 0 && ys[i] == ys[i - 1] && !isGap(i) && !needsGround(i - 1);
		}
	}

	/**
	 * @return whether point {@code i} leaps from the one before it, the geometry
	 *         {@link Track#isGap} reads: see it for what the two cases are. The
	 *         arrays are passed for the passes that run before a track is built.
	 */
	private static boolean isLeap(int[] xs, int[] zs, int i, boolean[] parkour) {
		if (i == 0) {
			return false;
		}
		int dx = Math.abs(xs[i] - xs[i - 1]);
		int dz = Math.abs(zs[i] - zs[i - 1]);
		return (dx == 0) != (dz == 0) && Math.max(dx, dz) > 1 || parkour[i] && dx != 0 && dz != 0;
	}

	/**
	 * The hop that swings: a parkour hop off both axes whose line from the
	 * take-off's centre to the landing's crosses exactly one full-block wall pillar
	 * standing in the take-off's own row or file, the column beside that pillar on
	 * the landing's side open at the body's level and above it: the hole the body
	 * swings through. What to aim at in the air until the body's box has passed the
	 * pillar's plane: the side column's centre (its cell, and the face of the
	 * pillar that opens onto it, with the sign that leaves the pillar for it).
	 */
	private record Neo(int sideX, int sideZ, boolean acrossZ, double plane, int sign, int pillarX, int pillarZ) {

		/**
		 * Whether the body's box has cleared the pillar's plane: far enough into the
		 * side column that the landing can be aimed at again without the box catching
		 * the pillar on its way.
		 */
		boolean swung(Location location) {
			double c = acrossZ ? location.getZ() : location.getX();
			return sign * (c - plane) > BODY_HALF_WIDTH;
		}

		/** @return the heading that aims the body at the side column's centre */
		float yaw(Location location) {
			double dx = sideX + 0.5 - location.getX();
			double dz = sideZ + 0.5 - location.getZ();
			return (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f;
		}
	}

	private final Body body;

	private final BodyControls controls;

	private final int stuckTicks;

	private final BooleanSupplier mainThread;

	private final Doors doors;

	private final Clearance clearance;

	private WalkStatus status = WalkStatus.IDLE;

	private Track track;

	/** Index of the point the body walks to: the line's end while on a line. */
	private int cursor;

	/** The straight line the body follows, or {@code null}. */
	private PathLine line;

	/** The next point to check a line to, or -1 to start from the furthest. */
	private int scan = -1;

	/**
	 * The point before the one the body walked to when it left the path for its
	 * first line, kept while lines chain: the first point lines replace.
	 */
	private int lineStart;

	/** The highest cursor reached on the current path. */
	private int furthest;

	/** Lines checked against the blocks so far; read by tests. */
	long lineChecks;

	/** Ticks since the last progress. */
	private int stall;

	/** Closest distance to the current point since the last progress. */
	private double best;

	/**
	 * Where the body stood on the previous tick that drove it, or {@code null}
	 * before the first: the hop braking for a leaf's plate reads the step of its
	 * own last tick off this (see {@link #brakeOnPlate}), and so does the one
	 * braking for a short landing (see {@link #brakeOnLanding}).
	 */
	private Location previous;

	/** Whether the body stood on the ground at {@link #previous}. */
	private boolean previousOnGround;

	/**
	 * What the body in the air does about the plate it comes down on this tick (see
	 * {@link #brakeOnPlate}): read afresh while the hop flies, held once it glides,
	 * and given up when the body stands or reaches the point it was braking for.
	 */
	private Brake brake = Brake.RUN;

	/**
	 * Where the body stood on the last tick of this walk, or {@code null} on its
	 * first. Unlike {@link #previous} a new path does not forget it: the body still
	 * moves the way it did.
	 */
	private Location before;

	/**
	 * Whether the body is going back to its take-off block's centre for a run-up
	 * (see {@link #backsForARunUp}).
	 */
	private boolean backing;

	/**
	 * The leap point whose take-off the body went back on, or -1: once per
	 * take-off, so a body that cannot run up leaps all the same.
	 */
	private int backed = -1;

	/**
	 * The bank point of the dip-and-rise in progress (Story 7.17's Package W0b, see
	 * {@link #exitDrive}), or -1 while none runs. Once armed the manoeuvre is held
	 * through its phases until it ends: the body stands on the bank or back on dry
	 * ground, takes a climb, its rises use up their tries, its ticks use up their
	 * bound, or the walk is given a new path.
	 */
	private int exitBank = -1;

	/** Whether the exit in progress is rising (false: still dipping). */
	private boolean exitRising;

	/**
	 * Ticks the exit has been armed, dips and rises together (see
	 * {@link #EXIT_TICKS}).
	 */
	private int exitTicks;

	/** Rises this exit has failed and dipped again over. */
	private int exitTries;

	/** The highest feet the current rise has seen, for {@link #EXIT_RISE_STALL}. */
	private double exitBest;

	/** Rise ticks in a row that gained nothing, for {@link #EXIT_RISE_STALL}. */
	private int exitStall;

	/** The walker's own tick count. */
	private long ticks;

	/** Tick of the last door click, or a value long ago. */
	private long lastDoorClick = Long.MIN_VALUE / 2;

	private Pace pace = Pace.WALK;

	// Goal mode.

	private Location goal;

	private PathFinder finder;

	private PathRule rule;

	/** Goal of the last search started. */
	private Location searchedGoal;

	/** Goal of the search the current path came from, null if not from a search. */
	private Location trackGoal;

	private boolean searching;

	/** Bumped to ignore the results of searches started before it. */
	private int generation;

	/**
	 * A search result waiting for the next tick, or for the landing of the gap or
	 * drop the body is in the air over: see {@link #midFlight}.
	 */
	private Landed pending;

	/**
	 * Whether a search is running because the body strayed off its track: one per
	 * straying, set once that search has actually started - a finder that throws
	 * synchronously sets nothing - and held until the search lands and its path is
	 * adopted, or the walk is given up (Story 7.17's Package W3, see
	 * {@link #offPath}). While it is set the track the walker holds drives nothing
	 * and counts nothing toward the stuck delay.
	 */
	private boolean offPathPending;

	/**
	 * Whether the track is the path of the walk before, which the body carries on
	 * along until the first path of this one lands (see {@link #rewalkTo}).
	 */
	private boolean carrying;

	/**
	 * Whether the body has stood on the ground since this walk started: a walk that
	 * starts up a climbable column slides down it until the first such tick.
	 */
	private boolean landed;

	private record Landed(PathResult path, Throwable error, Location goal) {
	}

	/** A leap, by the feet blocks it leaves and lands in. */
	private record Leap(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
	}

	/**
	 * The leap the body pressed jump for and has not come down from, or
	 * {@code null}; kept only while walking to a goal.
	 */
	private Leap leap;

	/** Whether the body has left the ground since it pressed {@link #leap}. */
	private boolean leapFlown;

	/** Whether something else than the body's own keys moved it in the leap. */
	private boolean leapPushed;

	/** The body's last step in the leap, along x and z. */
	private double leapStepX;

	private double leapStepZ;

	/**
	 * How often each leap came down short in this walk to a goal: kept across its
	 * searches and its goal's moves, each leap's count forgotten once it is landed.
	 */
	private final Map<Leap, Integer> leapMisses = new HashMap<>();

	/**
	 * A walker with {@link #DEFAULT_STUCK_TICKS}.
	 *
	 * @throws IllegalArgumentException
	 *             if {@code body} is {@code null}
	 */
	public PathWalker(Body body) {
		this(body, DEFAULT_STUCK_TICKS);
	}

	/**
	 * @param body
	 *            the body to drive
	 * @param stuckTicks
	 *            the stuck delay: ticks without progress before
	 *            {@link WalkStatus#STUCK}
	 * @throws IllegalArgumentException
	 *             if {@code body} is {@code null} or {@code stuckTicks} is below 1
	 */
	public PathWalker(Body body, int stuckTicks) {
		this(body, stuckTicks, Bukkit::isPrimaryThread, WORLD_DOORS, WORLD_CLEARANCE);
	}

	PathWalker(Body body, int stuckTicks, BooleanSupplier mainThread, Doors doors, Clearance clearance) {
		if (body == null) {
			throw new IllegalArgumentException("body is null");
		}
		if (stuckTicks < 1) {
			throw new IllegalArgumentException("stuckTicks must be at least 1, got " + stuckTicks);
		}
		this.body = body;
		this.stuckTicks = stuckTicks;
		this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
		this.doors = Objects.requireNonNull(doors, "doors");
		this.clearance = Objects.requireNonNull(clearance, "clearance");
		this.controls = body.controls(ControlPriority.WALKER);
	}

	/**
	 * Follows {@code path} from now on, instead of any path or goal it had, from
	 * the first point after the one nearest the body. Writes nothing until the next
	 * {@link #tick()}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code path} is {@code null} or empty, or one of its points is
	 *             not in the body's world
	 */
	public void follow(PathResult path) {
		requireMainThread();
		if (path == null) {
			throw new IllegalArgumentException("path is null");
		}
		var copy = copy(path, body.getLocation().getWorld(), PathRule.ANY);
		var starting = status != WalkStatus.WALKING;
		leaveGoalMode();
		adopt(copy, null);
		stall = 0;
		if (starting) {
			// A new walk: its descent rule is armed until the body first lands.
			landed = false;
			before = null;
		}
		status = WalkStatus.WALKING;
	}

	/**
	 * Walks to {@code goal}, searching paths with {@code finder} under
	 * {@code rule}. While {@link WalkStatus#WALKING}, it only moves the goal (and
	 * takes the finder and rule for the next search); otherwise it starts a new
	 * walk with a search now, with no path until that search lands.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread, or as the finder throws
	 * @throws IllegalArgumentException
	 *             if an argument is {@code null}, or {@code goal} is not in the
	 *             body's world
	 */
	public void walkTo(Location goal, PathFinder finder, PathRule rule) {
		requireMainThread();
		requireGoal(goal, finder, rule);
		if (status != WalkStatus.WALKING) {
			leaveGoalMode();
			awaitFirstPath();
			status = WalkStatus.WALKING;
		}
		this.goal = goal.clone();
		this.finder = finder;
		this.rule = rule;
		searchIfMoved();
	}

	/**
	 * Starts a new walk to {@code goal}, as {@link #stop()} then {@link #walkTo}
	 * do, but lets go of no key: a {@link WalkStatus#WALKING} body carries on along
	 * its present path until the new one lands. For a caller whose rule changes in
	 * the middle of a walk; each call starts the search over, so call it once per
	 * change.
	 *
	 * <p>
	 * Any older search is dropped, and the new one starts now, or at the landing of
	 * the gap or drop the body is in the air over. Until its path is adopted,
	 * {@link #getPath()} is {@code null}, as for a walk waiting for its first path:
	 * the old path is not the new walk's. It never ends the new walk either, even
	 * at the goal: at its end, or with no way on along it, the body waits with
	 * neutral keys, and a whole stuck delay starts there. A new search that fails
	 * ends the walk {@link WalkStatus#STUCK}. Without a path to carry on along (not
	 * walking, waiting for a first path, strayed off its path), this is a
	 * {@link #walkTo} from {@link WalkStatus#IDLE}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread, or as the finder throws
	 * @throws IllegalArgumentException
	 *             if an argument is {@code null}, or {@code goal} is not in the
	 *             body's world
	 */
	public void rewalkTo(Location goal, PathFinder finder, PathRule rule) {
		requireMainThread();
		requireGoal(goal, finder, rule);
		if (status != WalkStatus.WALKING || track == null || offPathPending || !track.world().equals(goal.getWorld())) {
			leaveGoalMode();
			awaitFirstPath();
			status = WalkStatus.WALKING;
		} else {
			// What the body is in the middle of goes on: its landing rule, its brake, its
			// run-up and the leap it flies, which counts in the new walk if missed.
			forgetSearches();
			stall = 0;
			carrying = true;
		}
		this.goal = goal.clone();
		this.finder = finder;
		this.rule = rule;
		searchIfMoved();
	}

	/**
	 * Stops walking: writes neutral movement once if it was
	 * {@link WalkStatus#WALKING}, forgets its path and goal, and reports
	 * {@link WalkStatus#IDLE}.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 */
	public void stop() {
		requireMainThread();
		if (status == WalkStatus.WALKING) {
			neutral();
		}
		leaveGoalMode();
		track = null;
		line = null;
		status = WalkStatus.IDLE;
	}

	/**
	 * Drives the body for this tick; call it once per body tick, from the body's
	 * tick event.
	 *
	 * @return the walker's status after this tick
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 */
	public WalkStatus tick() {
		requireMainThread();
		ticks++;
		if (status != WalkStatus.WALKING) {
			return status;
		}
		var location = body.getLocation();
		try {
			return walk(location);
		} finally {
			before = location;
		}
	}

	private WalkStatus walk(Location location) {
		boolean onGround = body.isOnGround();
		if (onGround) {
			// From the first tick with the body on the ground, the walk has landed: the
			// descent rule is done, a later jump through a ladder keeps driving.
			landed = true;
		}
		if (leapMissedForGood(location, onGround)) {
			// Asked before a landed search is adopted: the leap is read against the track
			// it was flown on.
			return endOfTrack(WalkStatus.STUCK, location);
		}
		// A path that lands while the body flies a hop or falls a drop waits for its
		// landing: adopting it in the air resumes the new path after the point nearest
		// the body, which there is past the landing, so the landing is never asked for,
		// and the neo swing or the band aim it flies with it (Story 7.16). The first
		// grounded tick adopts it. This is the window searchIfMoved refuses to start a
		// search in: a body floating at the water's surface (Story 7.17's Package W2)
		// never lands, and is adopted on its bob rather than waiting out the flight.
		if (pending != null && !midFlight(location)) {
			var result = pending;
			pending = null;
			// Whether this is the answer to a stray: the walk the body was on is not the
			// one it stands in, so a search that brings nothing back leaves the walker
			// holding a track it cannot walk, and the walk ends as a failed first search
			// does (Story 7.17's Package W3). So does the first search of a walk, whether
			// the body waited for it or carried on along the path of the walk before.
			boolean needed = track == null || carrying || offPathPending;
			if (!take(result, location)) {
				if (needed) {
					return finish(WalkStatus.STUCK);
				}
			} else if (needed) {
				// The track the body stands on, at last: the watchdog starts on a fresh
				// budget, as it does when the bank exit hands its body back.
				stall = 0;
			}
		}
		if (track == null) {
			return waitForPath(location);
		}
		if (!track.world().equals(location.getWorld())) {
			return finish(WalkStatus.STUCK);
		}
		int level = level(location, onGround);
		int last = track.size() - 1;
		int start = cursor;
		while (cursor < last) {
			if (reached(cursor, location, level, onGround)) {
				cursor++;
			} else if (reached(cursor + 1, location, level, onGround)) {
				// Passed the current point between two ticks.
				cursor = Math.min(cursor + 2, last);
			} else {
				break;
			}
		}
		if (cursor != start) {
			// The brake belongs to the hop the body was flying to; the point it reached
			// is behind it now, and the next flight reads its own plate again.
			brake = Brake.RUN;
		}
		if (line != null && cursor != line.end()) {
			// Past the line's end.
			line = null;
		}
		if (cursor == last && arrived(location, level, onGround) && (carrying || !newerGoalPending())) {
			return endOfTrack(track.reaches() ? WalkStatus.ARRIVED : WalkStatus.STUCK, location);
		}
		if ((track.hopUnflyable(cursor) || track.hopRefused(cursor, hopReach(), canSprintForGaps()))
				&& onTakeOff(location, level, onGround)) {
			// Never jump a gap or a parkour hop the body cannot clear: stop on the
			// take-off. A body hanging in a column is stopped the same way, and the
			// released keys leave it to slide down the rungs it came off, never to fall
			// into the columns of a leap it has no pace for. A hop onto a post cell the
			// walker cannot band on the take-off's side is refused at every pace: an aim
			// would stand the body inside the post (Story 7.16's Package C, review W4).
			// The predicate is the one the leap itself asks: a body the flight carried
			// onto the landing holds no take-off, so a refused hop stops the body on its
			// block, not wherever it came down (review W3).
			return endOfTrack(WalkStatus.STUCK, location);
		}
		followLine(location, level, onGround);
		// Story 7.17's Package W0b: the bank exit is decided before the stall
		// accounting, which it suspends: a deliberate dip walks away from the
		// cursor point on purpose, and a distance watchdog would cut the manoeuvre
		// off mid-sink. While an exit is armed its own bounds are the only rule.
		var climb = climb(location, level, onGround);
		boolean exitWas = exitBank >= 0;
		var exit = exitDrive(location, onGround, climb);
		if (exit == Exit.STUCK) {
			return endOfTrack(WalkStatus.STUCK, location);
		}
		if (exit != Exit.KEYS) {
			if (offPathPending) {
				// Story 7.17's Package W3: the body left its track and the search that
				// would bring it back runs. The track it holds drives nothing and is
				// counted for nothing toward the stuck delay: a distance watchdog would
				// report STUCK on exactly the fall, push or teleport this search was asked
				// to answer, which is the bot standing in its pond. The wait is bounded by
				// the finder rather than by ticks: AStarPathFinder spends its node budget
				// and then completes the future one way or the other, and the answer lands
				// on the take above (review W3).
				strayKeys(location);
				return status;
			}
			if (offPath(location)) {
				// Past the furthest deviation a walk of this path explains, or sunk in
				// water it planned nothing for (Story 7.17's Package W3b): ask once, from
				// where the body stands, for a walk that reaches the goal from there. The
				// old path is kept until the new one lands. The flag is set after the ask
				// rather than before it: a finder that throws out of find synchronously
				// leaves no coast behind on a search that never started, only this tick's
				// throw, and the next tick reads the straying afresh (review W3).
				search();
				offPathPending = true;
				strayKeys(location);
				return status;
			}
			boolean advanced = cursor > furthest;
			if (advanced) {
				furthest = cursor;
			} else if (cursor != start) {
				// Back on the path, or on a line to a point already reached.
				best = distanceTo(cursor, location);
			}
			double distance = distanceTo(cursor, location);
			if (advanced || exitWas || distance <= best - PROGRESS_STEP) {
				// A point reached, a gain toward the cursor, or the dip-and-rise
				// handing its body back: the watchdog starts on a fresh budget.
				best = distance;
				stall = 0;
			} else if (++stall >= stuckTicks) {
				return endOfTrack(WalkStatus.STUCK, location);
			}
			if (climb == Climb.SLIDE || descending(level, onGround, location)) {
				// Off the ground on a column its path goes down, or up a ladder above it
				// (Story 7.10): release the keys and let the body slide down to the path.
				neutral();
			} else {
				drive(location, level, onGround, climb);
				openDoor(location);
			}
		}
		previous = location;
		previousOnGround = onGround;
		searchIfMoved();
		return status;
	}

	/** One tick of the wait for the first path of a goal. */
	private WalkStatus waitForPath(Location location) {
		if (++stall >= stuckTicks) {
			return finish(WalkStatus.STUCK);
		}
		// Story 7.17's Package W0: in water deep enough to swim, the wait keeps
		// its neutral keys but holds jump, so a body whose search is still
		// running keeps its head up instead of sinking.
		writeMovement(null, false, swimsUp(location), false, false, false);
		return status;
	}

	/**
	 * Ends the walk where its track does - or, on the track of the walk before,
	 * drops that track and waits for this walk's own (see {@link #rewalkTo}), whose
	 * search starts here if the body was in the air until now.
	 */
	private WalkStatus endOfTrack(WalkStatus end, Location location) {
		if (!carrying) {
			return finish(end);
		}
		awaitFirstPath();
		var waited = waitForPath(location);
		searchIfMoved();
		return waited;
	}

	/**
	 * Whether the body is in the air over the gap or the drop its cursor asks for:
	 * a path adopted there would skip the landing, and a search would start from a
	 * column with no floor. A body floating has landed. One that never lands is not
	 * waited for longer than the stuck delay, which its track still counts - but
	 * for a strayed body (see {@link #offPathPending}), which is waited for until
	 * it lands.
	 *
	 * <p>
	 * A drop begins with the body still at the edge's level, its centre off the
	 * edge's block and over the column it falls down, or over one of the two beside
	 * a diagonal drop, whatever the body reports: on its first tick off an edge a
	 * body still reports the ground its feet left ({@code ParkourReachIT}).
	 */
	private boolean midFlight(Location location) {
		if (track == null || !track.isGap(cursor) && !track.isDrop(cursor)) {
			return false;
		}
		if (body.isOnGround()) {
			if (!track.isDrop(cursor) || location.getY() <= track.ys()[cursor - 1] - 1 + LOWEST_EDGE) {
				return false;
			}
			int x = location.getBlockX();
			int z = location.getBlockZ();
			int fromX = track.xs()[cursor - 1];
			int fromZ = track.zs()[cursor - 1];
			return (x == fromX || x == track.xs()[cursor]) && (z == fromZ || z == track.zs()[cursor])
					&& (x != fromX || z != fromZ);
		}
		return !afloat(location);
	}

	/**
	 * Whether the body is a falling climber: this walk has not landed yet, the body
	 * is off the ground, feet in a climbable block, and the cursor or the point
	 * before it below it in the same column, so its own physics slide it down the
	 * ladder to the path before it walks. Once the body has stood on the ground in
	 * this walk, the rule never fires again: a jump rising through a ladder keeps
	 * driving. Scaffolding is not {@link Clearance#climbable}: a body in a column
	 * of it stands on the block under its feet and slides nowhere, it descends by
	 * sneaking ({@link Climb#SCAFFOLD_DOWN}).
	 */
	private boolean descending(int level, boolean onGround, Location location) {
		if (landed || onGround) {
			return false;
		}
		var world = track.world();
		int x = location.getBlockX();
		int z = location.getBlockZ();
		if (!clearance.climbable(world, x, level, z)) {
			return false;
		}
		var xs = track.xs();
		var ys = track.ys();
		var zs = track.zs();
		for (int j = cursor; j >= cursor - 1; j--) {
			if (j >= 0 && xs[j] == x && zs[j] == z && ys[j] < level) {
				return true;
			}
		}
		return false;
	}

	/**
	 * How the body climbs toward its cursor, read from where its feet are: the
	 * ordinary drive when they are in no climbable block and its cursor is no climb
	 * it is heading into, the leap into a column the body is not in yet when the
	 * cursor is the cell over its head or a climb cell across a corner, press into
	 * the column when the cursor is above it (also from the ground, where a body
	 * standing on a floor of its own inside the column climbs nothing but a press),
	 * slide down to it when the cursor is a climb point below it in the same
	 * column, toward it when the cursor is the exit above the column beside the
	 * body (and leaping for it when the climb alone never reaches that floor), and
	 * into the wall it climbs when the cursor is a climb point beside it on its own
	 * level. A vine hanging with no face to press into climbs nothing. Scaffolding
	 * is none of that: it holds no body to press and slides none, so a body whose
	 * cursor is a climb point straight above or below it in its own column, feet in
	 * a scaffold or standing on one, climbs it on the jump or the sneak key, and
	 * walks toward the cell's centre while its box still overlaps a neighbour. A
	 * climbable block whose cursor stands further off than the neighbouring cells
	 * climbs nothing either way: a body in it is leaving it, and the leap away from
	 * the column is driven as a gap is (Story 7.16's climb jump), press released.
	 */
	private Climb climb(Location location, int level, boolean onGround) {
		var world = track.world();
		int x = location.getBlockX();
		int z = location.getBlockZ();
		if (track.xs()[cursor] == x && track.zs()[cursor] == z && track.climbs()[cursor]) {
			int dy = track.ys()[cursor] - level;
			if (dy == 1 && clearance.scaffolding(world, x, level, z)) {
				return Climb.SCAFFOLD_UP;
			}
			if (dy == -1 && clearance.scaffolding(world, x, level - 1, z)) {
				return Climb.SCAFFOLD_DOWN;
			}
		}
		if (!clearance.climbable(world, x, level, z)) {
			return entering(world, x, z, level);
		}
		var faces = clearance.climbFaces(world, x, level, z);
		int dy = track.ys()[cursor] - level;
		boolean beside = Math.abs(track.xs()[cursor] - x) <= 1 && Math.abs(track.zs()[cursor] - z) <= 1;
		if (track.xs()[cursor] == x && track.zs()[cursor] == z) {
			if (dy == 0) {
				return Climb.NONE;
			}
			if (dy < 0) {
				// A jump through a ladder past a point that is no climb of its own
				// keeps driving (Story 7.10): only the path's own descent slides. It
				// cannot be driven, pressing or otherwise: pressing a climb face is what
				// makes a body rise, so a driven descent climbs back up instead, and a
				// ladder's bounces between two levels until it is given up as stuck.
				return !onGround && track.climbs()[cursor] ? Climb.SLIDE : Climb.NONE;
			}
			if (onGround && !track.climbs()[cursor]) {
				return Climb.NONE;
			}
			return faces != 0 ? Climb.PRESS : Climb.NONE;
		}
		if (!beside) {
			// No move along the column: the body is on its way to the point, or leaving
			// the column for it, and a leap out of a climbable cell drives itself.
			return Climb.NONE;
		}
		if (dy > 1 && faces != 0) {
			// The raised top exit: the point is above the body's own reach. No climb
			// ends that high, the body has to leap for it from the rungs.
			return Climb.RISE;
		}
		if (dy > 0 && !onGround) {
			return Climb.EXIT;
		}
		// Along the wall, to the next cell of the climb on the body's own level. A vine
		// has no box of its own: a body aiming straight at that point lets go of the
		// wall it was pressing, sinks out of the column and falls. Holding its face and
		// the point together keeps the wall holding it up while it edges along.
		return dy == 0 && !onGround && track.climbs()[cursor] && faces != 0 ? Climb.TRAVERSE : Climb.NONE;
	}

	/**
	 * How the body gets into a column its feet are not in: the cursor is the climb
	 * cell over its head (a ladder whose lowest rung is above the floor, so no walk
	 * reaches it: the body jumps up into the rungs, held into the wall they are
	 * nailed to), or a climb cell diagonally beside it on its own level (the foot
	 * of a column hung over a shaft: the cell under it leaves nothing to stand on,
	 * so the body leaps across the corner at it). Anywhere else it is on its way to
	 * a column, not climbing one. Only a point the path calls a climb enters one: a
	 * cell a body can stand in is often climbable (a vine hangs in a walkable
	 * cell), and a plain walk past such a vine must stay a walk, never a leap off
	 * the edge it stands on.
	 */
	private Climb entering(World world, int x, int z, int level) {
		if (!track.climbs()[cursor]) {
			return Climb.NONE;
		}
		int cx = track.xs()[cursor] - x;
		int cy = track.ys()[cursor] - level;
		int cz = track.zs()[cursor] - z;
		if (cx == 0 && cz == 0) {
			return cy == 1 && clearance.climbable(world, x, level + 1, z) ? Climb.ENTER : Climb.NONE;
		}
		if (cy == 0 && Math.abs(cx) == 1 && Math.abs(cz) == 1) {
			return clearance.climbable(world, track.xs()[cursor], level, track.zs()[cursor])
					? Climb.JUMP_IN
					: Climb.NONE;
		}
		return Climb.NONE;
	}

	/**
	 * @return the heading that presses a body into the first press face of its
	 *         block, north, east, south then west: while it holds forward into one,
	 *         the block it presses against keeps it climbing
	 */
	private static float pressYaw(int faces) {
		if ((faces & BlockModel.NORTH) != 0) {
			return 180f;
		}
		if ((faces & BlockModel.EAST) != 0) {
			return -90f;
		}
		if ((faces & BlockModel.SOUTH) != 0) {
			return 0f;
		}
		return 90f;
	}

	/**
	 * @return the heading that presses a body into the first press face of its
	 *         block <em>and</em> edges it toward the point at {@code dx},
	 *         {@code dz} at once, the two directions half and half: the wall keeps
	 *         holding the body up while it moves along it. Aimed clean away from
	 *         its face, there is no press left to keep and the point is aimed at
	 *         straight.
	 */
	private static float pressYaw(int faces, double dx, double dz) {
		var face = pressYaw(faces);
		var length = Math.sqrt(dx * dx + dz * dz);
		if (length < 1e-6) {
			return face;
		}
		// The heading's forward: (-sin yaw, cos yaw), the pair the yaw is read from.
		var px = -Math.sin(Math.toRadians(face));
		var pz = Math.cos(Math.toRadians(face));
		var nx = px + dx / length;
		var nz = pz + dz / length;
		if (nx * px + nz * pz <= 1e-6) {
			return (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f;
		}
		return (float) Math.toDegrees(Math.atan2(-nx, nz)) + 0f;
	}

	/**
	 * Sets the pace, from the next tick's write; kept across walks.
	 * {@link Pace#WALK} by default.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code pace} is {@code null}
	 */
	public void setPace(Pace pace) {
		requireMainThread();
		if (pace == null) {
			throw new IllegalArgumentException("pace is null");
		}
		if (pace != this.pace && goal != null) {
			// The path was found for the old pace: search again at the next tick.
			searchedGoal = null;
		}
		this.pace = pace;
	}

	/** @return the pace */
	public Pace getPace() {
		return pace;
	}

	/** @return the status of the last {@link #tick()}, or after the last call */
	public WalkStatus getStatus() {
		return status;
	}

	/**
	 * @return the path being followed, or {@code null} with none (idle, or waiting
	 *         for the first path of a goal, also while the body carries on along
	 *         the path of the walk before: see {@link #rewalkTo}); after an arrival
	 *         or stuck, the last path followed
	 */
	public PathResult getPath() {
		return track == null || carrying ? null : track.source();
	}

	private void requireMainThread() {
		if (!mainThread.getAsBoolean()) {
			throw new IllegalStateException("PathWalker must be used on the main thread");
		}
	}

	private void requireGoal(Location goal, PathFinder finder, PathRule rule) {
		if (goal == null || finder == null || rule == null) {
			throw new IllegalArgumentException("goal, finder and rule must not be null");
		}
		var world = body.getLocation().getWorld();
		if (goal.getWorld() == null || !goal.getWorld().equals(world)) {
			throw new IllegalArgumentException(
					"goal is in world " + worldName(goal.getWorld()) + ", not in the body's " + worldName(world));
		}
	}

	private static String worldName(World world) {
		return world == null ? null : world.getName();
	}

	/**
	 * Copies {@code path}'s points, checking they are all in {@code world}, marks
	 * its sneak points, and aims the ones that pass a post or stand on a leaf under
	 * {@code walkRule}.
	 */
	private Track copy(PathResult path, World world, PathRule walkRule) {
		var points = path.getPoints();
		if (points == null || points.isEmpty()) {
			throw new IllegalArgumentException("path has no points");
		}
		int n = points.size();
		var xs = new int[n];
		var ys = new int[n];
		var zs = new int[n];
		var sneaks = new boolean[n];
		for (int i = 0; i < n; i++) {
			var point = points.get(i);
			if (point == null || point.getWorld() == null || !point.getWorld().equals(world)) {
				throw new IllegalArgumentException(
						"path point " + i + " is in world " + (point == null ? null : worldName(point.getWorld()))
								+ ", not in the body's " + worldName(world));
			}
			xs[i] = point.getBlockX();
			ys[i] = point.getBlockY();
			zs[i] = point.getBlockZ();
		}
		var hinted = path instanceof HintedPathResult h ? h : null;
		for (int i = 0; i < n; i++) {
			sneaks[i] = hinted != null && hinted.getMove(i) == PathMove.SNEAK
					|| clearance.read(world, xs[i], ys[i] + 1, zs[i]).kind() == Kind.FLOOR;
		}
		var climbs = new boolean[n];
		for (int i = 1; i < n; i++) {
			climbs[i] = hinted != null && hinted.getMove(i) == PathMove.CLIMB || infersClimb(xs, ys, zs, i, world);
		}
		var parkour = new boolean[n];
		for (int i = 1; i < n; i++) {
			parkour[i] = hinted != null && hinted.getMove(i) == PathMove.PARKOUR;
		}
		// What the search charged each of those hops and the apex it flew to, where it
		// records at all (Story 7.16's review, W1): the walk replays the law with them,
		// and a zero charge keeps the planar fallback.
		var charged = new double[n];
		var hopApex = new double[n];
		for (int i = 1; i < n; i++) {
			if (parkour[i]) {
				charged[i] = hinted.parkourCharged(i);
				hopApex[i] = hinted.parkourApex(i);
				if (charged[i] <= 0 || hopApex[i] <= 0) {
					charged[i] = 0;
					hopApex[i] = 0;
				}
			}
		}
		var ax = new double[n];
		var az = new double[n];
		var aimed = new boolean[n];
		var leaves = new boolean[n];
		var alongX = new boolean[n];
		var gapLo = new double[n];
		var gapHi = new double[n];
		var plateLo = new double[n];
		var plateHi = new double[n];
		var unflyable = new boolean[n];
		for (int i = 0; i < n; i++) {
			ax[i] = xs[i] + 0.5;
			az[i] = zs[i] + 0.5;
		}
		var blocks = new LineBlocks(world, walkRule == null ? PathRule.ANY : walkRule);
		aimLeaves(blocks, world, xs, ys, zs, parkour, aimed, leaves, alongX, gapLo, gapHi, plateLo, plateHi);
		// A post's band may replace a plate's, on the other axis: the panel still ends
		// where it ends (Story 7.22).
		var plates = leaves.clone();
		var platesAlongX = alongX.clone();
		aimPosts(blocks, xs, ys, zs, parkour, aimed, leaves, alongX, gapLo, gapHi, unflyable);
		writeAims(xs, zs, ax, az, aimed, alongX, gapLo, gapHi);
		var seams = seamTakeOffs(xs, zs, ax, az, parkour, plates, platesAlongX, plateLo, plateHi);
		// The aims are written first: a neo is detected along the line the body
		// actually flies, which is the landing's aim, not its cell centre (a post or
		// leaf landing shifts that aim, and a wall the centre line alone meets is no
		// pillar the banded flight swings - Story 7.16's review, W10). The ceiling
		// reads follow: the hop's pillar is a column the body swings round, never
		// flies over, so it caps nothing (W8).
		var neos = neoHops(blocks, xs, ys, zs, parkour, ax, az);
		var capped = cappedHops(blocks, world, xs, ys, zs, parkour, neos);
		return new Track(path, world, xs, ys, zs, sneaks, climbs, parkour, capped, neos, ax, az, aimed, leaves, alongX,
				gapLo, gapHi, plateLo, plateHi, unflyable, charged, hopApex, seams, plates, path.canReachFinalPoint());
	}

	/**
	 * Marks the hops a ceiling caps: a {@link PathMove#PARKOUR} point whose leap a
	 * {@code AStarSearch} offers only as a <em>head-hitter</em>, because a block at
	 * the head-plus-one level over its take-off, one of the columns its box sweeps,
	 * or over its landing, leaves the body less room than its free apex needs. The
	 * search measures a capped arc at a sprinting pace only (no walking body
	 * cleared one: Story 7.16's {@code ParkourReachIT}), so the walker has to know
	 * the hop needs sprint even where its planar distance is short, and refuses it
	 * at {@link Pace#WALK} or for a body that cannot sprint. A hinted hop the
	 * search recorded replays with its capped apex instead, which carries the same
	 * word; this mark is what an unrecorded path is judged by (Story 7.16's review,
	 * W1). Every point gets an entry, but only a hinted leap is read: an unhinted
	 * gap's own geometry decides whether it is sprinted, as Story 7.4 wrote it.
	 */
	private boolean[] cappedHops(LineBlocks blocks, World world, int[] xs, int[] ys, int[] zs, boolean[] parkour,
			Neo[] neos) {
		var capped = new boolean[xs.length];
		for (int i = 1; i < xs.length; i++) {
			if (!parkour[i] || !isLeap(xs, zs, i, parkour)) {
				continue;
			}
			capped[i] = capsArc(blocks, world, xs, ys, zs, i, neos[i]);
		}
		return capped;
	}

	/**
	 * Whether the arc of the leap to point {@code i} is capped: the take-off block,
	 * a block its line sweeps, or the landing, holds something a head does not pass
	 * at the level above the body's head. Swept columns are the rectangle between
	 * the two points, which is the line itself for a straight gap: the same columns
	 * {@code AStarSearch} reads a parkour hop's ceiling from, at the level the body
	 * is leaving (the landing's own, when it stands higher or lower). A neo's
	 * pillar is skipped: the body swings round that column, never flies over it, so
	 * what stands above it caps nothing - the same cell {@code AStarSearch}'s
	 * {@code diagonalHop} continues past, which is why it never reads a cap there.
	 */
	private boolean capsArc(LineBlocks blocks, World world, int[] xs, int[] ys, int[] zs, int i, Neo neo) {
		int x1 = xs[i - 1];
		int x2 = xs[i];
		int z1 = zs[i - 1];
		int z2 = zs[i];
		for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
			for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
				if (neo != null && x == neo.pillarX() && z == neo.pillarZ()) {
					continue;
				}
				int level = x == x2 && z == z2 ? ys[i] : ys[i - 1];
				if (capsColumn(blocks, world, x, level + 2, z)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * @return whether a block at that position stops a jump from rising over it:
	 *         anything a head hits there. Air and water leave the arc its free
	 *         height, and a rung (a ladder, a vine: {@code AStarSearch}'s climbable
	 *         edge) holds no box to hit one on. Everything else there has a box at
	 *         the cell's bottom, at most 2 blocks above the floor the jump leaves,
	 *         and the body needs its {@code AStarSearch} measured 1.8 blocks of
	 *         itself plus a 1.25-block apex: it is a ceiling, and the arc cannot
	 *         rise to its free height under it. The same reading
	 *         {@code AStarSearch} caps an arc with.
	 */
	private boolean capsColumn(LineBlocks blocks, World world, int x, int y, int z) {
		var kind = blocks.shape(x, y, z).reading().kind();
		if (kind == Kind.OPEN || kind == Kind.LIQUID) {
			return false;
		}
		return !(kind == Kind.EDGE && clearance.climbable(world, x, y, z));
	}

	/**
	 * Names the hops that swing: the {@link Neo} of every {@link PathMove#PARKOUR}
	 * leap off both axes on one level whose line runs into a wall pillar, {@code
	 * null} for the rest. The hint names no neo - {@code AStarSearch} describes the
	 * one it found only as a {@link PathMove#PARKOUR} point - so the walker reads
	 * the wall from the same blocks it reads the ceiling from, and flies only what
	 * it sees. The line is the one the body flies: from the take-off's centre to
	 * the landing's <em>aim</em> ({@code ax}/{@code az}, written by
	 * {@link #writeAims}), not its cell centre. A landing a post or leaf band
	 * shifts its aim off the centre, and a wall the centre line alone meets is a
	 * phantom pillar the banded flight never touches: the swing would then aim the
	 * cell centre, inside the very posts the band stepped clear of.
	 */
	private Neo[] neoHops(LineBlocks blocks, int[] xs, int[] ys, int[] zs, boolean[] parkour, double[] ax,
			double[] az) {
		var neos = new Neo[xs.length];
		for (int i = 1; i < xs.length; i++) {
			if (parkour[i] && ys[i] == ys[i - 1] && xs[i] != xs[i - 1] && zs[i] != zs[i - 1]) {
				neos[i] = swingRound(blocks, xs, ys, zs, i, ax, az);
			}
		}
		return neos;
	}

	/**
	 * @return the neo the leap to point {@code i} swings: the crossed cell of the
	 *         rectangle between the two blocks that stands in the take-off's own
	 *         row or file, of which there must be exactly one and it must be a full
	 *         wall, with the column beside it on the landing's side open.
	 *         {@code null} when the hop has no such pillar, or two, or its wall has
	 *         no hole beside it: a wall thicker than one block, or a corner no
	 *         swing fits, is a body's collision, not a neo, and is driven plain.
	 *         The line the pillar must meet runs to the landing's aim
	 *         {@code ax[i]}/ {@code az[i]}, the flight {@link #neoHops} is asked to
	 *         read.
	 */
	private Neo swingRound(LineBlocks blocks, int[] xs, int[] ys, int[] zs, int i, double[] ax, double[] az) {
		int xt = xs[i - 1];
		int zt = zs[i - 1];
		int xl = xs[i];
		int zl = zs[i];
		int sx = Integer.signum(xl - xt);
		int sz = Integer.signum(zl - zt);
		double cx = xt + 0.5;
		double cz = zt + 0.5;
		Neo found = null;
		for (int x = Math.min(xt, xl); x <= Math.max(xt, xl); x++) {
			for (int z = Math.min(zt, zl); z <= Math.max(zt, zl); z++) {
				boolean onRow = z == zt && x != xt;
				boolean onFile = x == xt && z != zt;
				if ((!onRow && !onFile) || !crossesLine(cx, cz, ax[i], az[i], x, z)
						|| !fullWall(blocks, x, ys[i - 1], z)) {
					continue;
				}
				if (found != null) {
					return null;
				}
				int sideX = onRow ? x : x + sx;
				int sideZ = onRow ? z + sz : z;
				if (!openColumn(blocks, sideX, ys[i - 1], sideZ)) {
					return null;
				}
				found = onRow
						? new Neo(sideX, sideZ, true, sz > 0 ? z + 1.0 : z, sz, x, z)
						: new Neo(sideX, sideZ, false, sx > 0 ? x + 1.0 : x, sx, x, z);
			}
		}
		return found;
	}

	/**
	 * Whether the body's line, widened by half its width, runs through the cell:
	 * the same box-swept-along-a-segment test {@link PathLine} crosses columns
	 * with, at the body's own half-width and clipped to the segment. The segment
	 * runs from the take-off's centre ({@code cx}/{@code cz}) to the landing's aim
	 * ({@code lx}/{@code lz}): the line of a diagonal hop runs off both axes, so it
	 * meets each axis's band within the segment or not at all.
	 */
	private boolean crossesLine(double cx, double cz, double lx, double lz, int x, int z) {
		double length = Math.hypot(lx - cx, lz - cz);
		double ux = (lx - cx) / length;
		double uz = (lz - cz) / length;
		double reach = 0.5 + BODY_HALF_WIDTH;
		double enter = 0;
		double exit = length;
		double tx1 = (x + 0.5 - reach - cx) / ux;
		double tx2 = (x + 0.5 + reach - cx) / ux;
		enter = Math.max(enter, Math.min(tx1, tx2));
		exit = Math.min(exit, Math.max(tx1, tx2));
		double tz1 = (z + 0.5 - reach - cz) / uz;
		double tz2 = (z + 0.5 + reach - cz) / uz;
		enter = Math.max(enter, Math.min(tz1, tz2));
		exit = Math.min(exit, Math.max(tz1, tz2));
		return exit > enter;
	}

	/**
	 * @return whether the block at that position is a wall the body hits: a full
	 *         cube, which {@link Kind#BLOCKED} is and which a {@link Kind#FLOOR}
	 *         standing flush with the cell's top reads as. A leaf, a door, a post
	 *         or a half block holds no wall to swing round: the body walks through,
	 *         opens, squeezes past or steps onto it, and its leap is the plain one
	 *         those columns ask for.
	 */
	private boolean fullWall(LineBlocks blocks, int x, int y, int z) {
		var reading = blocks.shape(x, y, z).reading();
		return switch (reading.kind()) {
			case BLOCKED -> true;
			case FLOOR -> reading.low() >= FULL_TOP;
			default -> false;
		};
	}

	/**
	 * @return whether the body's swing fits through the column: no box in the cell
	 *         at the leap's level or at the head's level above it. Air and water
	 *         leave the swing its room, as through the air a straight gap is taken.
	 */
	private boolean openColumn(LineBlocks blocks, int x, int y, int z) {
		return openCell(blocks, x, y, z) && openCell(blocks, x, y + 1, z);
	}

	private boolean openCell(LineBlocks blocks, int x, int y, int z) {
		var kind = blocks.shape(x, y, z).reading().kind();
		return kind == Kind.OPEN || kind == Kind.LIQUID;
	}

	/**
	 * Whether the step from point {@code i - 1} to point {@code i} climbs a column:
	 * both stand in the same column one level apart, and the feet block of either
	 * end is climbable or scaffolding, or the lower end stands on scaffolding (the
	 * move onto a floor beside a column's top reads as a step up: only a
	 * {@link HintedPathResult} hint names it a climb, and the walker needs nothing
	 * from it, it holds forward toward that point all the same).
	 */
	private boolean infersClimb(int[] xs, int[] ys, int[] zs, int i, World world) {
		if (xs[i] != xs[i - 1] || zs[i] != zs[i - 1] || Math.abs(ys[i] - ys[i - 1]) != 1) {
			return false;
		}
		int lower = ys[i] < ys[i - 1] ? i : i - 1;
		return clearance.climbable(world, xs[i], ys[i], zs[i])
				|| clearance.climbable(world, xs[i - 1], ys[i - 1], zs[i - 1])
				|| clearance.scaffolding(world, xs[i], ys[i], zs[i])
				|| clearance.scaffolding(world, xs[i - 1], ys[i - 1], zs[i - 1])
				|| clearance.scaffolding(world, xs[lower], ys[lower] - 1, zs[lower]);
	}

	/**
	 * Marks the points walking past a post cell, and aims them, reading the blocks
	 * through the rule of the walk that adopts the path. A point is a post point
	 * when its floor block reads {@link Kind#FLOOR}, its feet and head blocks each
	 * read {@link Kind#OPEN} or {@link Kind#POST} and one of them is a post. It is
	 * aimed, with the points of its move, only when that move runs along one axis:
	 * the steps to the point before and the one after, when both are one step away
	 * on the same level, must run along the same axis, so a path turning at a post
	 * leaves it unaimed. The ends of the move are the post point and each of those
	 * two neighbours that is one step away along that axis. The side the body
	 * passes is the first of {@code +1} and {@code -1} where, at every end, the
	 * side column reads {@link Kind#OPEN} at the feet and head and not
	 * {@link Kind#POST} one below (a lower fence or wall pokes half a block into
	 * the feet layer), the rule allows the side column's feet block, and
	 * {@link BlockModel#postGap} of that end's own posts and floor leaves a range,
	 * and where the ranges of all the ends overlap by at least
	 * {@link BlockModel#POST_SLACK}: that intersection is their band, in world
	 * coordinates on the axis across the move. A body that stands on the low side
	 * of the point's posts, across the move, with the move at the body or a step
	 * past it, has {@code -1} tried before {@code +1}: it cannot cross the posts to
	 * reach the other side, and an aim across would wedge it against them (Story
	 * 7.16's Package B7, the walk resumed along a strip the body landed beside). A
	 * point a leaf or an earlier post already aims keeps the intersection of the
	 * two bands when they run along the same axis and it is wide enough, and takes
	 * this post's band and axis otherwise. Of the sides that hold, one whose band
	 * meets the points already aimed is taken before one that would replace them: a
	 * walk along a strip the body was aimed onto stays on its side. With no such
	 * side, nothing around the post is aimed, and the body walks to the block
	 * centres as to any other point. A {@link PathMove#PARKOUR} landing's own point
	 * (Story 7.16's Package B6a, corrected by review W4) breaks those rules the way
	 * {@code AStarSearch}'s A6 banded it: the axis is the one the hop flies along,
	 * its dominant one with a tie along x as the search chooses it, the side is the
	 * one toward the take-off, and the band is judged on the landing alone — never
	 * folded with the next strip point, and never taken from the posts' far side. A
	 * block beside the strip's next cell therefore cannot flip a band the search
	 * measured: the landing keeps the take-off-side band, and that next cell is
	 * left to its own pass, narrowed to the landing's band only where the two share
	 * a body's width of room. Where the landing alone has no take-off-side band,
	 * the walker and A6 disagree and no aim fits (an aim at the cell's centre
	 * stands the body inside the post), so the hop is marked unflyable and the
	 * take-off refuses it STUCK rather than fly the body through the pane. A point
	 * whose leaf band this post's band replaces stops being a plate the body comes
	 * down on, and is no longer marked in {@code leaves}.
	 */
	private void aimPosts(LineBlocks blocks, int[] xs, int[] ys, int[] zs, boolean[] parkour, boolean[] aimed,
			boolean[] leaves, boolean[] alongX, double[] gapLo, double[] gapHi, boolean[] unflyable) {
		int n = xs.length;
		var location = body.getLocation();
		var feet = new Shape[n];
		var head = new Shape[n];
		var below = new Shape[n];
		for (int i = 0; i < n; i++) {
			feet[i] = blocks.shape(xs[i], ys[i], zs[i]);
			head[i] = blocks.shape(xs[i], ys[i] + 1, zs[i]);
			below[i] = blocks.shape(xs[i], ys[i] - 1, zs[i]);
		}
		for (int i = 0; i < n; i++) {
			if (!holdsPost(feet[i].reading().kind(), head[i].reading().kind(), below[i].reading().kind())) {
				continue;
			}
			// The move through the post: a path turning at the post has no axis.
			int in = i > 0 ? stepAxis(xs, ys, zs, i, i - 1) : -1;
			int out = i + 1 < n ? stepAxis(xs, ys, zs, i, i + 1) : -1;
			boolean landing = parkour[i] && isLeap(xs, zs, i, parkour);
			boolean along;
			int toward = 0;
			if (landing) {
				// The hop's own band, as A6 banded it: on the axis it flies along, its
				// dominant one with a tie to x, toward its take-off. A point leaving
				// along that axis stands past the post, not beside it: only a step
				// along the strip joins the move.
				int dx = xs[i] - xs[i - 1];
				int dz = zs[i] - zs[i - 1];
				boolean xFlight = Math.abs(dx) >= Math.abs(dz);
				toward = xFlight ? dx : dz;
				along = !xFlight;
				out = out == (along ? 1 : 0) ? out : -1;
				in = -1;
			} else {
				if (in >= 0 && out >= 0 && in != out) {
					continue;
				}
				int axis = in >= 0 ? in : out;
				if (axis < 0) {
					continue;
				}
				along = axis == 1;
			}
			int lateral = along ? zs[i] : xs[i];
			// The take-off's side first for a hop landing, the body's own side for a
			// body walking this move already, else the walk's +1 first.
			int first;
			if (toward != 0) {
				first = -Integer.signum(toward);
			} else if (bodyBesidePost(along, lateral, feet[i], head[i], location)
					&& Math.abs((along ? location.getX() : location.getZ()) - (along ? xs[i] : zs[i])) <= 2.5) {
				// Story 7.16's B7: a body aimed beside the posts by its last move cannot
				// cross them to reach the other side. Only a move at the body, or a step
				// off it, reads that position: further along the path it is stale, and a
				// distant strip takes the side the near points were aimed onto, or its +1
				// as always, well before the walk reaches it.
				first = -1;
			} else {
				first = 1;
			}
			if (landing) {
				// Story 7.16's Package C (review W4): a hop landing is banded on the
				// take-off's side, judged on the landing alone. A6 measures that side's
				// gap off the landing's own posts and floor, so an obstacle beside the
				// strip's next cell must not flip the aim to the posts' far side (which
				// would fly the body through them) nor leave it unaimed. The next point
				// walking along the strip narrows the band only where its own take-off
				// side shares a body's width of room; a point whose side is blocked is
				// left to its own pass. With no take-off-side band on the landing alone
				// the walker and A6 disagree and no aim fits (the cell's centre is inside
				// the post), so the hop is unflyable and its take-off refuses it.
				double[] alone = sideBandAt(blocks, feet, head, below, xs, ys, zs, i, lateral, along, first);
				if (alone == null) {
					unflyable[i] = true;
					continue;
				}
				aimPoint(i, alone, along, aimed, alongX, gapLo, gapHi);
				leaves[i] = false;
				if (out >= 0) {
					double[] next = sideBandAt(blocks, feet, head, below, xs, ys, zs, i + 1, lateral, along, first);
					if (next != null
							&& Math.min(alone[1], next[1]) - Math.max(alone[0], next[0]) >= BlockModel.POST_SLACK) {
						aimPoint(i + 1, new double[]{Math.max(alone[0], next[0]), Math.min(alone[1], next[1])}, along,
								aimed, alongX, gapLo, gapHi);
						leaves[i + 1] = false;
					}
				}
				continue;
			}
			double[] band = null;
			double[][] bands = new double[2][];
			for (int s = 0; s < 2; s++) {
				int off = s == 0 ? first : -first;
				int ox = along ? 0 : off;
				int oz = along ? off : 0;
				double lo = Double.NEGATIVE_INFINITY;
				double hi = Double.POSITIVE_INFINITY;
				boolean holds = true;
				for (int e = i - 1; e <= i + 1; e++) {
					if ((e == i - 1 && in < 0) || (e == i + 1 && out < 0)) {
						continue;
					}
					if (!passesSide(blocks, xs[e] + ox, ys[e], zs[e] + oz)) {
						holds = false;
						break;
					}
					var gap = BlockModel.postGap(feet[e].reading().kind() == Kind.POST ? feet[e].footprint() : null,
							head[e].reading().kind() == Kind.POST ? head[e].footprint() : null, below[e].footprint(),
							along, off);
					if (gap == null) {
						holds = false;
						break;
					}
					lo = Math.max(lo, lateral + gap[0]);
					hi = Math.min(hi, lateral + gap[1]);
				}
				if (holds && hi - lo >= BlockModel.POST_SLACK) {
					bands[s] = new double[]{lo, hi};
				}
			}
			if (bands[0] == null) {
				band = bands[1];
			} else if (bands[1] == null || fitsTheAims(bands[0], i, in, out, along, aimed, alongX, gapLo, gapHi)) {
				band = bands[0];
			} else if (fitsTheAims(bands[1], i, in, out, along, aimed, alongX, gapLo, gapHi)) {
				band = bands[1];
			} else {
				band = bands[0];
			}
			// Review W4: this fallback to the posts' other side is only ever reached by a
			// plain walk-through post. A hop landing is banded above, on its take-off's
			// side judged on the landing alone, and never falls across to the far band -
			// so an aim is never taken through the pane it just landed beside.
			if (band == null) {
				continue;
			}
			for (int e = i - 1; e <= i + 1; e++) {
				if ((e == i - 1 && in < 0) || (e == i + 1 && out < 0)) {
					continue;
				}
				if (aimed[e] && alongX[e] == along
						&& Math.min(gapHi[e], band[1]) - Math.max(gapLo[e], band[0]) >= BlockModel.POST_SLACK) {
					gapLo[e] = Math.max(gapLo[e], band[0]);
					gapHi[e] = Math.min(gapHi[e], band[1]);
				} else if (parkour[e] && isLeap(xs, zs, e, parkour)) {
					// Review W4: the strip point after a hop landing never moves that
					// landing's aim. A landing is banded on its take-off's side, judged on
					// the landing alone, so a walk band that does not share it - the far
					// side of the same post - must not replace it and aim the body through
					// the pane it just landed beside.
					continue;
				} else {
					aimed[e] = true;
					leaves[e] = false;
					alongX[e] = along;
					gapLo[e] = band[0];
					gapHi[e] = band[1];
				}
			}
		}
	}

	/**
	 * The band the take-off's side {@code off} of a post leaves at a single point
	 * {@code e} (Story 7.16's Package C, review W4): the side column must hold, and
	 * {@link BlockModel#postGap} of {@code e}'s own posts and floor must leave a
	 * range of at least {@link BlockModel#POST_SLACK} at the move's lateral cell
	 * {@code lateral}. The landing's aim is judged on this alone, never folded with
	 * a neighbouring point, so an obstacle beside a neighbour cannot flip a band A6
	 * measured on the landing's own cells.
	 */
	private static double[] sideBandAt(LineBlocks blocks, Shape[] feet, Shape[] head, Shape[] below, int[] xs, int[] ys,
			int[] zs, int e, double lateral, boolean along, int off) {
		int ox = along ? 0 : off;
		int oz = along ? off : 0;
		if (!passesSide(blocks, xs[e] + ox, ys[e], zs[e] + oz)) {
			return null;
		}
		var gap = BlockModel.postGap(feet[e].reading().kind() == Kind.POST ? feet[e].footprint() : null,
				head[e].reading().kind() == Kind.POST ? head[e].footprint() : null, below[e].footprint(), along, off);
		if (gap == null) {
			return null;
		}
		double lo = lateral + gap[0];
		double hi = lateral + gap[1];
		return hi - lo >= BlockModel.POST_SLACK ? new double[]{lo, hi} : null;
	}

	/**
	 * Aims one point at a band: it keeps the intersection with a leaf or an earlier
	 * post already aimed across the same axis, and takes this band otherwise (Story
	 * 7.16's Package B1's aim machinery, shared with the strip walk).
	 */
	private static void aimPoint(int e, double[] band, boolean along, boolean[] aimed, boolean[] alongX, double[] gapLo,
			double[] gapHi) {
		if (aimed[e] && alongX[e] == along
				&& Math.min(gapHi[e], band[1]) - Math.max(gapLo[e], band[0]) >= BlockModel.POST_SLACK) {
			gapLo[e] = Math.max(gapLo[e], band[0]);
			gapHi[e] = Math.min(gapHi[e], band[1]);
		} else {
			aimed[e] = true;
			alongX[e] = along;
			gapLo[e] = band[0];
			gapHi[e] = band[1];
		}
	}

	/**
	 * @return whether the body stands on the low side of a post point's posts: its
	 *         centre on the axis across the move below where they begin. A body
	 *         cannot stand in a post, so one below their low end was aimed there by
	 *         the move that brought it, and the walk stays on that side: the posts
	 *         stand between the body and the {@code +1} band (Story 7.16's Package
	 *         B7, the Secretariat's window seen from its landing).
	 */
	private static boolean bodyBesidePost(boolean along, double lateral, Shape feet, Shape head, Location location) {
		double bodyAxis = along ? location.getZ() : location.getX();
		double low = Double.POSITIVE_INFINITY;
		if (feet.reading().kind() == Kind.POST) {
			low = Math.min(low, lateral + (along ? feet.footprint().minZ() : feet.footprint().minX()));
		}
		if (head.reading().kind() == Kind.POST) {
			low = Math.min(low, lateral + (along ? head.footprint().minZ() : head.footprint().minX()));
		}
		return bodyAxis < low;
	}

	/**
	 * @return whether a candidate band leaves the points of this move already aimed
	 *         across the same axis a range of {@link BlockModel#POST_SLACK} to
	 *         stand in as well: a side that does is walked without crossing the
	 *         post those points were aimed beside.
	 */
	private static boolean fitsTheAims(double[] band, int i, int in, int out, boolean along, boolean[] aimed,
			boolean[] alongX, double[] gapLo, double[] gapHi) {
		for (int e = i - 1; e <= i + 1; e++) {
			if ((e == i - 1 && in < 0) || (e == i + 1 && out < 0) || !aimed[e] || alongX[e] != along) {
				continue;
			}
			if (Math.min(gapHi[e], band[1]) - Math.max(gapLo[e], band[0]) < BlockModel.POST_SLACK) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Aims the points that stand on a leaf: a point whose floor block reads
	 * {@link Kind#EDGE} and is not climbable is the plate of an open trapdoor or
	 * iron door, and {@code AStarSearch} holds a body on its top edge, the only
	 * floor that cell has. Such a point has no floor under its centre: a body there
	 * stands on the plate, so it is aimed at the middle of the centres whose box
	 * still overlaps the plate by at least {@link BlockModel#FLOOR_OVERLAP} block,
	 * the range {@link BlockModel#postGap} takes from a floor, on the axis of the
	 * face the plate stands against, and reached only inside that band. The other
	 * axis keeps the block centre. That band is then clipped against the two
	 * columns standing beside the plate along the axis it runs across, the way
	 * {@link #aimPosts} narrows a band past a post (Story 7.23's R1: the hedge's
	 * leaves beside the plate stop the body and its step height lifts it onto the
	 * carpet above them): a neighbour {@link #boundsTheBand bounds the band} at
	 * {@link BlockModel#BODY_HALF_WIDTH} from the face of its box toward the plate,
	 * the centre kept off it as a post's is. A column the body walks through, and a
	 * rise high enough to hold the body but not to leave the point's level - a half
	 * slab - leave the band free; a band clipped to nothing keeps the plate's own.
	 * The ledge a drop onto the plate walks off, and the floors level with it, clip
	 * it the same way: the body falls only once its box is clear of them. The clip
	 * narrows only where a body may stand: a plate a hop leaves from still seams
	 * from the plate's own band, which this writes beside the clipped one for
	 * {@link #seamTakeOffs} to read. A cell the rule overrides, a climbable
	 * {@link Kind#EDGE} block (a ladder or vine, which holds no body) and a plate
	 * as thin along one axis as along the other leave the point unaimed, at the
	 * block centre. {@link #aimPosts} runs after this: it intersects a leaf point's
	 * band when the post aims across the same axis, and replaces it when it aims
	 * across the other. A point aimed here is marked in {@code leaves}, which is
	 * how a hop knows to brake for the plate it comes down on (see {@link #drive}).
	 */
	private void aimLeaves(LineBlocks blocks, World world, int[] xs, int[] ys, int[] zs, boolean[] parkour,
			boolean[] aimed, boolean[] leaves, boolean[] alongX, double[] gapLo, double[] gapHi, double[] plateLo,
			double[] plateHi) {
		for (int i = 0; i < xs.length; i++) {
			var floor = blocks.shape(xs[i], ys[i] - 1, zs[i]);
			if (floor.reading().kind() != Kind.EDGE || clearance.climbable(world, xs[i], ys[i] - 1, zs[i])) {
				continue;
			}
			var plate = floor.footprint();
			double spanX = plate.maxX() - plate.minX();
			double spanZ = plate.maxZ() - plate.minZ();
			if (spanX == spanZ) {
				continue;
			}
			// The plate is a thin box against one face of the cell: the axis it is thin on
			// is the one the band runs across, the other the free axis.
			boolean along = spanZ < spanX;
			double base = along ? zs[i] : xs[i];
			aimed[i] = true;
			leaves[i] = true;
			alongX[i] = along;
			// The plate's own band: the clip below narrows where a body may stand, and
			// the seam of a hop off the plate reads where the panel ends.
			plateLo[i] = base + (along ? plate.minZ() : plate.minX()) - BlockModel.BODY_HALF_WIDTH
					+ BlockModel.FLOOR_OVERLAP;
			plateHi[i] = base + (along ? plate.maxZ() : plate.maxX()) + BlockModel.BODY_HALF_WIDTH
					- BlockModel.FLOOR_OVERLAP;
			gapLo[i] = plateLo[i];
			gapHi[i] = plateHi[i];
			double lo = gapLo[i];
			double hi = gapHi[i];
			// The columns beside the plate, along the axis the band runs across: each of
			// the two cells the body standing on the plate fills, its feet and its head,
			// holds the centre off its face as a post's band is held (Story 7.23's R1:
			// the leaves at 186 10 103 stop the box on the plate's face at x 187, so the
			// room that is really there begins 0.3 past it).
			for (int off = -1; off <= 1; off += 2) {
				int nx = along ? xs[i] : xs[i] + off;
				int nz = along ? zs[i] + off : zs[i];
				for (int dy = 0; dy <= 1; dy++) {
					var column = blocks.shape(nx, ys[i] + dy, nz);
					if (!boundsTheBand(column.reading(), ys[i] + dy, ys[i])) {
						continue;
					}
					var box = column.footprint();
					// The face the body meets: the column's end toward the plate.
					double face = along
							? off < 0 ? nz + box.maxZ() : nz + box.minZ()
							: off < 0 ? nx + box.maxX() : nx + box.minX();
					if (off < 0) {
						lo = Math.max(lo, face + BlockModel.BODY_HALF_WIDTH);
					} else {
						hi = Math.min(hi, face - BlockModel.BODY_HALF_WIDTH);
					}
				}
			}
			if (i > 0 && ys[i - 1] > ys[i] && !isLeap(xs, zs, i, parkour)) {
				// The ledge a drop walks off, and any floor level with it on the plate's
				// sides, holds the box up until it is clear of it: at the middle of a plate
				// hung against that ledge's side, the body still stands on the ledge and
				// never falls (the map's 123 13 104 to 124 10 104).
				int ledge = along
						? xs[i - 1] == xs[i] ? zs[i - 1] - zs[i] : 0
						: zs[i - 1] == zs[i] ? xs[i - 1] - xs[i] : 0;
				for (int off = -1; off <= 1; off += 2) {
					// The ledge's own floor counts whatever its height: a half slab one step
					// up holds the box too.
					int from = off == ledge ? Math.min(ys[i] + 2, ys[i - 1] - 1) : ys[i] + 2;
					for (int y = from; y < ys[i - 1]; y++) {
						var side = blocks.shape(along ? xs[i] : xs[i] + off, y, along ? zs[i] + off : zs[i]);
						if (!holdsTheBox(side.reading().kind())) {
							continue;
						}
						var box = side.footprint();
						if (off < 0) {
							lo = Math.max(lo,
									base - 1 + (along ? box.maxZ() : box.maxX()) + BlockModel.BODY_HALF_WIDTH);
						} else {
							hi = Math.min(hi,
									base + 1 + (along ? box.minZ() : box.minX()) - BlockModel.BODY_HALF_WIDTH);
						}
					}
				}
			}
			// A band the clip empties is a stand the search offers and no body holds:
			// that cell is not this story's to build (spec 7-23's Boundaries leave it as
			// deferred work), so the plate's own band stays as it was written. It cannot
			// empty while every neighbour's boxes stay inside its own cell: the column
			// on the low side bounds the centre at the plate's cell face at most, that
			// on the high side a cell further at least, and the band of a panel as thin
			// as a trapdoor's 3/16 runs past both.
			if (hi > lo) {
				gapLo[i] = lo;
				gapHi[i] = hi;
			}
		}
	}

	/**
	 * @param cell
	 *            a block beside a leaf point's plate, at the point's feet or head
	 *            level
	 * @param y
	 *            that block's bottom
	 * @param ys
	 *            the leaf point's feet level
	 * @return whether its box bounds the plate's band: the body walks through a
	 *         block it passes - open air, water, scaffolding - and the band is
	 *         free; else a floor, a leaf's panel or a door, which the body can be
	 *         lifted onto, bounds it when standing there would read another
	 *         {@link #level} than the point's, which a carpet's hair of a rise and
	 *         a half slab do not, and a block that holds no body at all - a wall, a
	 *         post - bounds it at either level
	 */
	private static boolean boundsTheBand(Reading cell, int y, int ys) {
		return switch (cell.kind()) {
			case FLOOR, EDGE, DOOR -> y + cell.high() >= ys + 1 - LEVEL_EPSILON;
			case BLOCKED, POST -> true;
			default -> false;
		};
	}

	/** @return whether a block of that kind stops a box falling past it */
	private static boolean holdsTheBox(Kind kind) {
		return switch (kind) {
			case FLOOR, EDGE, DOOR, BLOCKED, POST -> true;
			default -> false;
		};
	}

	/**
	 * Writes the aim of every aimed point: the middle of its band across the move,
	 * the block's centre on the free axis.
	 */
	private static void writeAims(int[] xs, int[] zs, double[] ax, double[] az, boolean[] aimed, boolean[] alongX,
			double[] gapLo, double[] gapHi) {
		for (int i = 0; i < xs.length; i++) {
			if (aimed[i]) {
				double mid = (gapLo[i] + gapHi[i]) / 2;
				ax[i] = alongX[i] ? xs[i] + 0.5 : mid;
				az[i] = alongX[i] ? mid : zs[i] + 0.5;
			}
		}
	}

	/**
	 * Seams every gap hop: how far past its take-off block's centre, along the
	 * flight's line to the landing's aim, the body leaps. A full block holds the
	 * box until a centre {@link BlockModel#BODY_HALF_WIDTH} past its far face, and
	 * {@link #GAP_TAKEOFF} is that point less the stride a moving body covers on
	 * the tick it jumps. A cell whose only floor is a leaf's plate loses the body
	 * where its panel ends: nailed to the edge the body comes from, that is
	 * {@link ParkourReach#PLATE} into the cell plus half the box, a stride short of
	 * the plain seam ({@code ParkourReachIT}'s W5M runs: near-plate take-off
	 * centres 0.38 to 0.49 in the cell where a full block leaves at 1.3); nailed
	 * along the line it runs - a far plate, or a straight hop beside a side one -
	 * it holds as far as the block did and the seam stays. A side plate narrows the
	 * band across the line instead, which {@link #aimLeaves} has already written
	 * into the take-off's aim: the seam reads the plate's own band beside it, since
	 * a neighbour's clip narrows where a body may stand, not where the panel ends.
	 * Diagonal lines take the plate's axis fraction of the measure, since the
	 * stride along the line is what must still land on the panel (Story 7.16's
	 * review, W5).
	 */
	private double[] seamTakeOffs(int[] xs, int[] zs, double[] ax, double[] az, boolean[] parkour, boolean[] leaves,
			boolean[] alongX, double[] plateLo, double[] plateHi) {
		var seams = new double[xs.length];
		for (int i = 1; i < xs.length; i++) {
			seams[i] = GAP_TAKEOFF;
			int from = i - 1;
			// {@code leaves} says a plate, {@code alongX} the axis it is thin on: the
			// plate's own band {@link #aimLeaves} read both into (Story 7.16's review,
			// W5).
			if (!leaves[from] || !isLeap(xs, zs, i, parkour)) {
				continue;
			}
			boolean thinZ = alongX[from];
			double dx = ax[i] - (xs[from] + 0.5);
			double dz = az[i] - (zs[from] + 0.5);
			double length = Math.hypot(dx, dz);
			double along = thinZ ? dz : dx;
			if (length < 1e-6 || along == 0) {
				// The hop runs along the panel: the whole cell is its own floor.
				continue;
			}
			double base = thinZ ? zs[from] : xs[from];
			double min = plateLo[from] - base + BlockModel.BODY_HALF_WIDTH - BlockModel.FLOOR_OVERLAP;
			double max = plateHi[from] - base - BlockModel.BODY_HALF_WIDTH + BlockModel.FLOOR_OVERLAP;
			double near = along > 0 ? max : 1 - min;
			seams[i] = Math.min(GAP_TAKEOFF,
					(near + BlockModel.BODY_HALF_WIDTH - 0.5) * length / Math.abs(along) - 0.5);
		}
		return seams;
	}

	/**
	 * @return whether a body passing the cell between these blocks walks past a
	 *         post: a floor below, feet and head each open or a post, one of them a
	 *         post
	 */
	private static boolean holdsPost(Kind feet, Kind head, Kind floor) {
		return floor == Kind.FLOOR && openOrPost(feet) && openOrPost(head) && (feet == Kind.POST || head == Kind.POST);
	}

	/** @return whether a body passes through a block on its way past a post */
	private static boolean openOrPost(Kind kind) {
		return kind == Kind.OPEN || kind == Kind.POST;
	}

	/**
	 * @return the axis a step from point {@code i} to point {@code j} runs along:
	 *         {@code 1} for x, {@code 0} for z, or {@code -1} when {@code j} is not
	 *         one step away from {@code i} on the same level
	 */
	private static int stepAxis(int[] xs, int[] ys, int[] zs, int i, int j) {
		if (j < 0 || j >= xs.length || ys[j] != ys[i]) {
			return -1;
		}
		int dx = Math.abs(xs[i] - xs[j]);
		int dz = Math.abs(zs[i] - zs[j]);
		return dx + dz == 1 ? dx : -1;
	}

	/**
	 * @return whether a body passes the side column of a post move: open at its
	 *         feet and head, no post one below, and allowed by the rule at its feet
	 */
	private static boolean passesSide(LineBlocks blocks, int x, int y, int z) {
		return blocks.shape(x, y, z).reading().kind() == Kind.OPEN
				&& blocks.shape(x, y + 1, z).reading().kind() == Kind.OPEN
				&& blocks.shape(x, y - 1, z).reading().kind() != Kind.POST && blocks.allows(x, y, z);
	}

	/**
	 * Sets the track, its cursor after the point nearest the body, and the gain
	 * reference.
	 */
	private void adopt(Track copy, Location fromGoal) {
		var location = body.getLocation();
		track = copy;
		trackGoal = fromGoal;
		cursor = afterNearest(location);
		furthest = cursor;
		best = distanceTo(cursor, location);
		line = null;
		scan = -1;
		brake = Brake.RUN;
		backing = false;
		backed = -1;
		exitBank = -1;
		exitRising = false;
		exitTicks = 0;
		exitTries = 0;
		carrying = false;
		offPathPending = false;
		previous = null;
	}

	/**
	 * @return the index of the point after the one nearest the body, or the last
	 */
	private int afterNearest(Location location) {
		int nearest = 0;
		double nearestDistance = Double.POSITIVE_INFINITY;
		for (int i = 0; i < track.size(); i++) {
			double d = distanceTo(i, location);
			if (d < nearestDistance) {
				nearest = i;
				nearestDistance = d;
			}
		}
		return Math.min(nearest + 1, track.size() - 1);
	}

	/** Adopts a landed search result. @return whether a path was adopted */
	private boolean take(Landed result, Location location) {
		if (result.error() != null || result.path() == null) {
			return false;
		}
		Track copy;
		try {
			copy = copy(result.path(), location.getWorld(), rule);
		} catch (IllegalArgumentException e) {
			// An empty path, or the body changed world since the search.
			return false;
		}
		adopt(copy, result.goal());
		return true;
	}

	private void leaveGoalMode() {
		forgetSearches();
		goal = null;
		finder = null;
		rule = null;
		carrying = false;
		offPathPending = false;
		previous = null;
		leap = null;
	}

	/** Drops the searches, and what the walk to a goal counted. */
	private void forgetSearches() {
		generation++;
		searchedGoal = null;
		trackGoal = null;
		searching = false;
		pending = null;
		leapMisses.clear();
	}

	/** Leaves the walk with no path, waiting for its first from now on. */
	private void awaitFirstPath() {
		track = null;
		carrying = false;
		offPathPending = false;
		line = null;
		cursor = 0;
		stall = 0;
		best = Double.POSITIVE_INFINITY;
		// A new walk: its descent rule is armed until the body first lands.
		landed = false;
		before = null;
	}

	/** Starts a search to the current goal. */
	private void search() {
		var target = goal.clone();
		int searchGeneration = generation;
		searchedGoal = target;
		searching = true;
		CompletableFuture<PathResult> future;
		try {
			future = finder.find(body.getLocation(), target.clone(), rule, body.canSprint() ? pace : Pace.WALK,
					body.getStepHeight());
		} catch (RuntimeException e) {
			searching = false;
			throw e;
		}
		future.whenComplete((path, error) -> {
			if (searchGeneration != generation) {
				return;
			}
			searching = false;
			pending = new Landed(path, error, target);
		});
	}

	private void searchIfMoved() {
		if (goal == null || searching || status != WalkStatus.WALKING) {
			return;
		}
		var location = body.getLocation();
		if (midFlight(location)) {
			// A search from mid-air would start in the pit: wait for the landing,
			// unless the body floats on the water there: its bob is the landing
			// (Story 7.17's Package W2).
			return;
		}
		if (searchedGoal == null || distance(goal, searchedGoal) >= RESEARCH_DISTANCE) {
			search();
		}
	}

	/**
	 * Whether the body has left the walk it was given, and a walker that owns a
	 * finder must search again from where the body stands (Story 7.17's Package
	 * W3).
	 *
	 * <p>
	 * Only a walk to a goal is asked: a followed path comes from the caller, who
	 * holds the finder, and the walker has nothing to re-search with. Never while a
	 * search is in flight or a result waits to be adopted - one per straying, and
	 * the episode is the {@link #offPathPending} flag this question refuses to
	 * re-ask. Never in the air: a body off the ground is flying the leap, drop or
	 * push it was driven to, and where it comes down is where it reads itself - the
	 * same gate {@link #searchIfMoved} asks of a gap or a drop, with Package W2's
	 * float standing in place of the ground it never finds. Past that, the leaving
	 * itself is two readings of the settled body: the measure of
	 * {@link #distanceToTrack(location)} against {@link #OFF_PATH_DISTANCE}, and,
	 * since Story 7.17's Package W3b, the water question of
	 * {@link #strayedIntoWater(location)}; either asks the one search.
	 */
	private boolean offPath(Location location) {
		if (goal == null || finder == null || searching || pending != null) {
			return false;
		}
		if (!body.isOnGround() && !afloat(location)) {
			return false;
		}
		return distanceToTrack(location) > OFF_PATH_DISTANCE || strayedIntoWater(location);
	}

	/**
	 * Whether the body stands or floats in water the track it drives planned
	 * nothing for: the water's own answer to {@link #OFF_PATH_DISTANCE}, asked of
	 * the same settled body walking to a goal (Story 7.17's Package W3b). A hop
	 * that falls short leaves its body in a pond cell the path only crossed above -
	 * the Jardin's kelp under a missed leaf top: two blocks from its chord, inside
	 * the distance that would read it strayed, with the cursor aiming a point no
	 * input reaches from the water, driving a stall down to STUCK in the wet. The
	 * body's side asks the two reads that put water at the body: {@link #afloat},
	 * or {@link Clearance#water} at the feet cell. Bare {@link #swimsUp} is not
	 * among them: its cut is met by a wet layer hung at the head above a dry stand
	 * - under a waterfall, or beneath a layer the dry path passes - and every
	 * re-asked path starts on that dry cell, so reading it as water would chain the
	 * searches past any one straying; where the feet do stand wet, the cell read
	 * covers it. The track's side asks the driven stretch -
	 * {@link #distanceToTrack}'s anchor to the cursor, and the planned point one
	 * stride ahead of it - and a single wet point there plans the water: a planned
	 * swim, a wade and a drop into water all stand their points in wet cells, a
	 * column deeper than one reads wet at every level of it, and the body sunk or
	 * drifted into the next wet point before {@link #reached} takes it was meant to
	 * be there.
	 *
	 * <p>
	 * An armed bank exit is a plan the points do not name - its bank stands dry,
	 * the dip is the manoeuvre's own - so the rule is never asked while one drives:
	 * the real exclusion is the reading's place behind {@link #exitDrive} in
	 * {@link #tick()}, exactly where W3's distance sits, and an exit hands its tick
	 * back disarmed; the {@link #exitBank} read at the head is purely defensive,
	 * kept against a later reordering of that fall-through. What the reads do not
	 * tell apart is a settled body merely grazing an unplanned wet cell's corner,
	 * its centre a tick inside a channel a dry path hugs, or water the path plans
	 * further than one stride past the cursor: each such false stray costs the walk
	 * one search, the price {@link #OFF_PATH_DISTANCE} pays wide on purpose for the
	 * same answer.
	 */
	private boolean strayedIntoWater(Location location) {
		if (exitBank >= 0) {
			// Defensive, see the Javadoc: exitDrive only hands a tick back
			// disarmed, so nothing reaches this read with the exit still armed.
			return false;
		}
		var world = track.world();
		if (!afloat(location)
				&& !clearance.water(world, location.getBlockX(), location.getBlockY(), location.getBlockZ())) {
			return false;
		}
		int ahead = Math.min(cursor + 1, track.size() - 1);
		for (int i = Math.max(line == null ? cursor - 1 : lineStart, 0); i <= ahead; i++) {
			if (wetPoint(i)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * How far the body stands from the stretch of track it is driving: every point
	 * from the first the current lines replaced, or the point before the cursor
	 * where the body walks the path itself, to the path's last point (Story 7.17's
	 * Package W3).
	 *
	 * <p>
	 * The cursor is where the walker aims the body, and a line taken across an open
	 * room carries it a dozen points past the body on the tick it is taken; the
	 * flight of a gap or a parkour hop comes down beyond it too. Measured to the
	 * cursor's own segment alone, either would read as a stray the walk has no
	 * reason to answer, so the measure is the whole stretch ahead of the body's
	 * anchor: a body anywhere along it, however far the cursor has run, is still on
	 * its walk, and one beside it, under it or behind it by
	 * {@link #OFF_PATH_DISTANCE} is not.
	 *
	 * <p>
	 * The ends of each segment are the aims {@link #distanceTo} drives to, at the
	 * points' feet levels, and the body is measured to them in the round: a fall
	 * under the track, a drift over it and a push beside it are all the same stray.
	 */
	private double distanceToTrack(Location location) {
		int anchor = Math.max(line == null ? cursor - 1 : lineStart, 0);
		int last = track.size() - 1;
		if (anchor >= last) {
			return distanceToSegment(last, last, location);
		}
		double distance = Double.POSITIVE_INFINITY;
		for (int i = anchor; i < last; i++) {
			distance = Math.min(distance, distanceToSegment(i, i + 1, location));
		}
		return distance;
	}

	/**
	 * How far the body stands from the segment between two points of the track,
	 * which is its distance to the further point when the two are one and the same.
	 */
	private double distanceToSegment(int from, int to, Location location) {
		double x0 = track.ax()[from];
		double y0 = track.ys()[from];
		double z0 = track.az()[from];
		double ux = track.ax()[to] - x0;
		double uy = track.ys()[to] - y0;
		double uz = track.az()[to] - z0;
		double length = ux * ux + uy * uy + uz * uz;
		double along = length == 0
				? 0
				: Math.clamp(((location.getX() - x0) * ux + (location.getY() - y0) * uy + (location.getZ() - z0) * uz)
						/ length, 0, 1);
		double dx = x0 + along * ux - location.getX();
		double dy = y0 + along * uy - location.getY();
		double dz = z0 + along * uz - location.getZ();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/**
	 * The keys of a tick spent off its track with a re-search running: the write of
	 * the wait for a first path, neutral keys with W0's held jump kept while the
	 * water stands at the body deep enough to swim (Story 7.17's Package W3).
	 */
	private void strayKeys(Location location) {
		writeMovement(null, false, swimsUp(location), false, false, false);
	}

	/**
	 * @return whether the goal moved away from the one the current path was
	 *         searched for.
	 */
	private boolean newerGoalPending() {
		return goal != null && (trackGoal == null || distance(goal, trackGoal) >= RESEARCH_DISTANCE);
	}

	private static double distance(Location a, Location b) {
		double dx = a.getX() - b.getX();
		double dy = a.getY() - b.getY();
		double dz = a.getZ() - b.getZ();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/**
	 * @return the body's feet level: the block its feet are in, or, on the ground
	 *         on a partial floor (feet above the block's bottom, a
	 *         {@link Kind#FLOOR} there in a column its box overlaps whose low or
	 *         high top is at the feet: not an end rod beside a carpet), the block
	 *         above it
	 */
	private int level(Location location, boolean onGround) {
		double y = location.getY();
		int level = (int) Math.floor(y + LEVEL_EPSILON);
		if (!onGround || y - level <= LEVEL_EPSILON) {
			return level;
		}
		var world = track.world();
		double x = location.getX();
		double z = location.getZ();
		int minX = (int) Math.floor(x - BODY_HALF_WIDTH);
		int maxX = (int) Math.floor(x + BODY_HALF_WIDTH);
		int minZ = (int) Math.floor(z - BODY_HALF_WIDTH);
		int maxZ = (int) Math.floor(z + BODY_HALF_WIDTH);
		for (int cx = minX; cx <= maxX; cx++) {
			for (int cz = minZ; cz <= maxZ; cz++) {
				var floor = clearance.read(world, cx, level, cz);
				if (floor.kind() == Kind.FLOOR && (Math.abs(floor.low() - (y - level)) <= LEVEL_EPSILON
						|| Math.abs(floor.high() - (y - level)) <= LEVEL_EPSILON)) {
					return level + 1;
				}
			}
		}
		return level;
	}

	/**
	 * Whether the body jumps to reach point {@code i}: the rise from its feet to
	 * the point's floor (its low top), or that floor's own height difference, is
	 * more than its step height.
	 */
	private boolean stepNeedsJump(int i, Location location) {
		var floor = clearance.read(track.world(), track.xs()[i], track.ys()[i] - 1, track.zs()[i]);
		double low = floor.kind() == Kind.FLOOR ? floor.low() : 1;
		double high = floor.kind() == Kind.FLOOR ? floor.high() : 1;
		double step = body.getStepHeight() + LEVEL_EPSILON;
		return track.ys()[i] - 1 + low - location.getY() > step || high - low > step;
	}

	private double distanceTo(int i, Location location) {
		double dx = track.ax()[i] - location.getX();
		double dy = track.ys()[i] - location.getY();
		double dz = track.az()[i] - location.getZ();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private double horizontalDistanceTo(int i, Location location) {
		double dx = track.ax()[i] - location.getX();
		double dz = track.az()[i] - location.getZ();
		return Math.sqrt(dx * dx + dz * dz);
	}

	/**
	 * Whether the body stands in point {@code i}'s block (landed, for a drop), or
	 * is in the air one block above it, for a flat point. A climb point needs no
	 * ground: its rungs hold the body at its level as it passes. An aimed point is
	 * reached with the body in its band: on the free axis in the point's block, and
	 * within the band across it (the gap beside a post, the plate of a leaf).
	 */
	private boolean reached(int i, Location location, int level, boolean onGround) {
		if (!inAim(i, location)) {
			return false;
		}
		if (!track.aimed()[i] && (location.getBlockX() != track.xs()[i] || location.getBlockZ() != track.zs()[i])) {
			return false;
		}
		if (track.climbs()[i]) {
			return level == track.ys()[i];
		}
		if (level == track.ys()[i]) {
			// Story 7.17's Package W2: the point the water covers is reached by the
			// body floating at its level - the bob is that drop's landing. One on
			// dry land still waits for the ground.
			return onGround || !track.needsGround(i) || afloatAt(i, location);
		}
		// Passed over in a sprint-jump.
		return !onGround && level == track.ys()[i] + 1 && track.isFlat(i);
	}

	/**
	 * Whether the body stands in the point's aim: an aimed point (past a post, or
	 * on a leaf) wants the body in its block along the axis the move runs, and
	 * inside its band along the other; any body is in an unaimed point's aim. The
	 * band's edges count: they already hold the box clear of the post by
	 * {@link BlockModel#BODY_HALF_WIDTH}, and a body standing on one is in it.
	 */
	private boolean inAim(int i, Location location) {
		if (!track.aimed()[i]) {
			return true;
		}
		double along = track.alongX()[i] ? location.getX() : location.getZ();
		double lateral = track.alongX()[i] ? location.getZ() : location.getX();
		return (int) Math.floor(along) == (track.alongX()[i] ? track.xs()[i] : track.zs()[i])
				&& lateral >= track.gapLo()[i] - BAND_EPSILON && lateral <= track.gapHi()[i] + BAND_EPSILON;
	}

	private boolean arrived(Location location, int level, boolean onGround) {
		// Story 7.17's Package W2: a body bobbing at the surface of the water the
		// goal stands in has arrived there; arrival only waits on a body in the
		// air over dry ground.
		int last = track.size() - 1;
		boolean landed = onGround || !track.needsGround(last) || afloatAt(last, location);
		return level == track.ys()[last] && inAim(last, location)
				&& horizontalDistanceTo(last, location) <= ARRIVAL_RADIUS && landed;
	}

	private void drive(Location location, int level, boolean onGround, Climb climb) {
		double dx = track.ax()[cursor] - location.getX();
		double dz = track.az()[cursor] - location.getZ();
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		// + 0f turns -0.0 into 0.0.
		float yaw = horizontal > 1e-6 ? (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f : body.getLookYaw();
		boolean jump;
		Movement movement;
		boolean sneak = sneaking(location, level);
		boolean forward = true;
		boolean intoClimb = false;
		Brake air = Brake.RUN;
		if (climb != Climb.NONE) {
			// Up the column, or onto the floor above its top: forward only. Sprint
			// throws the body past the exit and sneak stops it on the rungs. A jump
			// belongs to four of them only: into a column no walk reaches, across the
			// corner into one hung over a shaft, for the floor above a column whose top
			// the climb alone never clears, and up a scaffolding column.
			if (climb == Climb.PRESS || climb == Climb.TRAVERSE || climb == Climb.RISE) {
				var faces = clearance.climbFaces(track.world(), location.getBlockX(), level, location.getBlockZ());
				yaw = climb == Climb.PRESS ? pressYaw(faces) : pressYaw(faces, dx, dz);
			} else if (climb == Climb.ENTER) {
				var faces = clearance.climbFaces(track.world(), location.getBlockX(), level + 1, location.getBlockZ());
				if (faces != 0) {
					yaw = pressYaw(faces);
				}
			}
			movement = Movement.WALK;
			jump = climb == Climb.ENTER || climb == Climb.JUMP_IN || climb == Climb.RISE || climb == Climb.SCAFFOLD_UP;
			// A scaffolding climb is steering only: the body rides the column it stands
			// in. A body reached at its edge rides nothing (review pass 1, #3): the
			// neighbour's block above the void squeezes its box back out of the column, so
			// until the box is inside it walks the way it is already aimed, into the cell's
			// centre. Going down it walks unsneaked: a sneaking body gets no step, so the
			// block it came off catches it at the column's edge and it never sinks.
			boolean scaffolding = climb == Climb.SCAFFOLD_UP || climb == Climb.SCAFFOLD_DOWN;
			boolean inside = Math.abs(dx) <= CELL_CENTRE_EDGE && Math.abs(dz) <= CELL_CENTRE_EDGE;
			sneak = climb == Climb.SCAFFOLD_DOWN && inside;
			forward = !scaffolding || !inside;
		} else if (sneak) {
			// A sneaking body walks: no sprint, no jump.
			movement = Movement.WALK;
			jump = false;
		} else if (track.climbs()[cursor] && track.ys()[cursor] <= level) {
			// Into a column's cell at its own level or below it: walk in, never sprint
			// or leap. A climb takes no sprint anyway, and a body that arrives with a
			// run's speed (or in a jump) passes the column by: a vine has no box to
			// stop it. A climb point above is entered the ordinary way, jump and all.
			movement = Movement.WALK;
			jump = false;
			intoClimb = true;
		} else if (track.isGap(cursor)) {
			movement = canSprintForGaps() || pace == Pace.SPRINT ? Movement.SPRINT : Movement.WALK;
			// A leap out of a climbable column is taken off the rungs: the body hangs in
			// the take-off cell, there is no ground under it and no seam to stand on
			// inside a block that clamps its speed, so the press of the jump - aimed at
			// the landing, which is the heading away from the wall - is what leaves it
			// (Story 7.16's climb jump). The refusal of a leap the pace cannot make asks
			// the same question, and stops the body on the column instead.
			boolean fromRungs = climbTakeOff(location, level, onGround);
			// On the take-off: on the ground at the level the leap leaves with the body's
			// box still on its block, or hanging in the climbable column a climb jump
			// leaves. A sprint run-up can carry the body's centre over the block's far
			// edge on the very tick it leaps, so this reads where the feet stand, not
			// which cell the centre falls in - and a body whose box left the block is on
			// the ground of its own, which it walks rather than leaps again (W3).
			boolean onTakeOff = fromRungs || groundedOnTakeOff(location, level, onGround);
			boolean hop = track.parkour()[cursor] && track.isDiagonal(cursor);
			Neo neo = track.neos()[cursor];
			// A hop the body has already taken: it swung round the pillar and came down
			// on the open side column, standing on that column's own ground - on the
			// ground at the take-off's level, its block the side column's, and its box
			// clear of the take-off block on the axis the swing crosses. There is no more
			// seam to line up on: it is aimed at the landing and walks the rest (B3b).
			// Only a neo has a side column to come down in - the cell past a straight
			// gap, or beside a plain diagonal hop, is the void it leaps - and a sprint's
			// step carries the centre into a neighbouring cell while the body still
			// stands on the take-off's edge, where the seam is ahead of it, not behind:
			// there it lines up and jumps like any other tick of the run-up (W2).
			boolean committed = neo != null && onGround && level == track.ys()[cursor - 1]
					&& location.getBlockX() == neo.sideX() && location.getBlockZ() == neo.sideZ()
					&& swungPast(neo, location);
			boolean aligned = onHopLine(location, hop);
			// A hop off both axes leaves from a seam on its own line, not from wherever
			// the body came to the take-off block: until it stands on that seam it is
			// aimed at it, and a straight gap with nothing beside its row is
			// driven as Story 7.4 wrote it. A take-off standing on a leaf's plate seams
			// and lines up inside that plate's band (Story 7.16's review, W5). A
			// diagonal onto a plate waits on its seam while the body crosses the plate's
			// thin axis too fast for the air's brake (Story 7.23's W2); a straight hop
			// has no line-up to shed that step with, so it never waits.
			boolean seam = pastTakeOff(location) >= track.seams()[cursor] && aligned
					&& !(hop && runUpCrossesThePlate(location));
			// The seam reads where the body is, not where it is going: one that came onto
			// the take-off from the landing's side stands past it while it still moves
			// away, and a leap on that speed falls short (Story 7.24). Neither a leap off
			// the rungs nor a neo has a run-up to take again.
			boolean backs = onTakeOff && !fromRungs && neo == null && backsForARunUp(location, seam);
			seam &= !backs;
			// Not on a neo: its heading swings, so its flight is not the forecast's.
			boolean runsOn = seam && !fromRungs && neo == null && runsOn(location);
			seam &= !runsOn;
			// A neo's seam runs straight into the pillar the hop swings round - that is
			// what makes it a neo - so the point a diagonal gap would leap from is one a
			// body can never stand on: its box meets the wall short of the seam. The run-
			// up is bounded by that wall; once the body reaches it, with the whole of the
			// reachable line-up behind it, the neo is jumped from there and the in-air
			// swing (below) carries it round the pillar (Story 7.16 B3b). No pace gate: a
			// walking body jumps the neos its reach makes - Story 7.16 measured a walking
			// (1,1) - and the refusal above has stopped it on the take-off for the ones
			// it does not (Story 7.16's review, W1).
			boolean neoRun = hop && !fromRungs && !committed && onTakeOff && neo != null && aligned && !seam
					&& pastTakeOff(location) > 0 && againstNeoPillar(neo, location);
			jump = onTakeOff && !committed && (fromRungs || seam || neoRun);
			if (jump && goal != null) {
				int from = cursor - 1;
				leap = new Leap(track.xs()[from], track.ys()[from], track.zs()[from], track.xs()[cursor],
						track.ys()[cursor], track.zs()[cursor]);
				leapFlown = false;
				leapPushed = false;
			}
			if (backing && backs) {
				yaw = runUpYaw(location);
			} else if (onTakeOff && !jump && !runsOn && (hop || !aligned) && !committed) {
				yaw = lineUpYaw(location);
			} else if (onTakeOff && !jump && !hop && !committed && sidePlate(cursor - 1)) {
				// A straight hop off a plate nailed along the line it runs: the panel
				// holds the body's band across that line, and the seam it jumps at lies
				// inside it. Turning for the landing's centre would slide the box off
				// the panel before the seam is met, so the heading keeps the band,
				// straight along the move (Story 7.16's review, W5).
				yaw = bandYaw(location);
			} else if (hop && !onTakeOff) {
				// In the air only the heading moves. On a neo, it swings: the body is
				// aimed at the open side of the pillar it must pass, past the wall's
				// inner face, until its box has cleared the pillar's plane - and the
				// landing is aimed at again from there, the hop taken as it was lined up.
				if (neo != null && !neo.swung(location)) {
					yaw = neo.yaw(location);
				}
			}
			// A landing held only by a leaf's plate is narrower along the plate's own
			// axis than the arc that flies to it: the flight from the seam carries the
			// body some three and a half blocks, the band of the plate under one, and the
			// shaft behind the leaf catches nothing. So such a hop brakes in the air: the
			// forward key gives way to the backward one while the body still gains on the
			// aim, and to neither once it stops gaining, which leaves it to fall the rest
			// of the way onto the plate it was aimed at (Story 7.16's Package B6b). The
			// seam and the sprint are their own still, and a body standing on the ground
			// holds no brake: its own walk reads the keys again.
			if (track.leaves()[cursor] && !onGround && !fromRungs) {
				air = brakeOnPlate(location);
			} else {
				brake = Brake.RUN;
				// Not on a neo: its heading swings, so its flight does not follow the line
				// the brake reckons on.
				if (!onGround && !fromRungs && neo == null) {
					air = brakeOnLanding(location);
				}
			}
			if (air != Brake.RUN) {
				// The heading must stay on the hop's line: aimed at the aim, it turns
				// about as the body comes level with it, and the backward key then drives
				// the body forward, off the plate's far edge and into the shaft.
				yaw = hopLineYaw();
				forward = false;
			}
		} else if (line != null) {
			movement = movement(location, level, onGround);
			double along = line.along(location.getX(), location.getZ());
			double reach = movement != Movement.WALK && body.canSprint() ? SPRINT_RISE_REACH : RISE_REACH;
			boolean rise = onGround && line.jumpsBefore(level, along + reach);
			jump = rise || movement == Movement.SPRINT_JUMP;
		} else {
			movement = movement(location, level, onGround);
			boolean step = onGround && horizontal <= STEP_REACH && track.ys()[cursor] >= level
					&& stepNeedsJump(cursor, location);
			jump = step || movement == Movement.SPRINT_JUMP;
			if (dropsAcrossAPlate(level)) {
				// Off a ledge at a walk's speed, the body flies past a plate that holds
				// its centre within a few hundredths of a block: it comes to the edge
				// slowly, and brakes in the air.
				movement = Movement.WALK;
				jump = false;
				air = brakeOnDrop(location, onGround);
				if (air != Brake.RUN) {
					yaw = acrossPlateYaw(location);
					forward = false;
				}
			}
		}
		// Story 7.17's Package W0: in water standing deeper than the swim threshold,
		// the tick holds jump on top of the branch's write - a bot's held jump
		// swims it up. A climb (its foot and the walk into the column's cell
		// included), a sneak point and a hop's braking or gliding flight keep
		// their own keys; shallow water, where a held key would only bunny-hop the
		// body over a wet floor, holds nothing.
		boolean wading = climb == Climb.NONE && !sneak && !intoClimb && air == Brake.RUN && swimsUp(location);
		// Story 7.17's Package W3: a body whose breath runs out under water is
		// driven for its head. The jump that lifts it is held over every branch's
		// write, and the sprint given up: a run's key is a horizontal one, and the
		// climb is what the breath is short of. The heading and the forward key stay
		// the walk's own, so a gasping body still goes where it was going, up.
		boolean gasping = breathless();
		writeMovement(yaw, forward, jump || wading || gasping, gasping ? false : movement != Movement.WALK, sneak,
				air == Brake.BRAKE);
		// From the eye to the point's eye level: flat ahead, up toward a step.
		double dy = track.ys()[cursor] - location.getY();
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(horizontal, 1e-6))) + 0f;
		controls.setLook(yaw, Math.clamp(pitch, -90f, 90f));
	}

	/**
	 * Whether the body sneaks: its current point is a sneak point, or its box
	 * overlaps one of the two sneak points before it, at that point's level.
	 */
	private boolean sneaking(Location location, int level) {
		var sneaks = track.sneaks();
		if (sneaks[cursor]) {
			return true;
		}
		double x = location.getX();
		double z = location.getZ();
		for (int i = Math.max(0, cursor - 2); i < cursor; i++) {
			if (sneaks[i] && track.ys()[i] == level && x + BODY_HALF_WIDTH > track.xs()[i]
					&& x - BODY_HALF_WIDTH < track.xs()[i] + 1 && z + BODY_HALF_WIDTH > track.zs()[i]
					&& z - BODY_HALF_WIDTH < track.zs()[i] + 1) {
				return true;
			}
		}
		return false;
	}

	/** Whether the body may sprint for a gap: a pace above walking, and food. */
	private boolean canSprintForGaps() {
		return pace != Pace.WALK && body.canSprint();
	}

	/**
	 * How far a leap carries for the walk's refusal: {@link ParkourReach}'s
	 * sprinting reach when the body can run the gap off, its walking reach when it
	 * cannot - a pace of {@link Pace#WALK}, or a body out of food (Story 7.16's
	 * review, W1: the hungry body jumps what a walking leap makes, neos included,
	 * and is stopped on the take-off by the same law the search read).
	 */
	private double hopReach() {
		return canSprintForGaps() ? ParkourReach.REACH : ParkourReach.WALK_REACH;
	}

	/**
	 * Whether the body hangs in the climbable column its current leap takes off
	 * from: Story 7.16's <em>climb jump</em>. Its feet are in a ladder or a vine,
	 * in the cell the leap leaves, at that cell's level, off the ground: the rungs
	 * hold the body up, so the ground a plain take-off stands on is not to be had
	 * there, and {@link #climb} asks nothing of a point further from the column
	 * than the next cell. Only a hinted leap leaves a column: a search offers no
	 * gap jump out of a climbable cell, whose horizontal speed the clamp cuts down,
	 * and the climb jump it offers instead has a reach of its own, measured off a
	 * ladder ({@code ParkourReachIT}) - the walker trusts that model, it measures
	 * nothing.
	 */
	private boolean climbTakeOff(Location location, int level, boolean onGround) {
		if (onGround || cursor == 0 || !track.parkour()[cursor] || !track.isGap(cursor)) {
			return false;
		}
		int x = location.getBlockX();
		int z = location.getBlockZ();
		if (x != track.xs()[cursor - 1] || z != track.zs()[cursor - 1] || level != track.ys()[cursor - 1]) {
			return false;
		}
		return clearance.climbable(track.world(), x, level, z);
	}

	/**
	 * Whether the body's feet are on the take-off of the leap to the cursor:
	 * hanging on the rungs of a climb jump, or on the ground at the level that leap
	 * leaves with its box still meeting its block. The one question the leap asks
	 * itself and the refusal asks before it stops the body: a flight that carried
	 * the body onto the landing left the block behind, so it neither presses jump
	 * again there nor is refused on it (Story 7.16's review W3).
	 */
	private boolean onTakeOff(Location location, int level, boolean onGround) {
		return climbTakeOff(location, level, onGround) || groundedOnTakeOff(location, level, onGround);
	}

	/**
	 * Whether a grounded body may leap from the take-off block of the leap to the
	 * cursor: it {@link #standsOnTakeOff stands on it}, or, at a straight gap, its
	 * last step has just carried it off. The ground flag tells what the body met
	 * before that step moved it sideways, so it stays set for one tick with no
	 * block under the box, and a jump pressed on that tick still takes. A body that
	 * comes down on the block at a run may have no other tick to press on (Story
	 * 7.22). Neither a body over the landing nor one moved further than
	 * {@link #STEP_OFF}, by a teleport, has just stepped off.
	 */
	private boolean groundedOnTakeOff(Location location, int level, boolean onGround) {
		if (standsOnTakeOff(location, level, onGround)) {
			return true;
		}
		if (!onGround || before == null || cursor < 1 || !track.isGap(cursor) || track.isDiagonal(cursor)
				|| holds(track.xs()[cursor], location.getX()) && holds(track.zs()[cursor], location.getZ())
				|| Math.hypot(location.getX() - before.getX(), location.getZ() - before.getZ()) > STEP_OFF) {
			return false;
		}
		var stood = location.clone();
		stood.setX(before.getX());
		stood.setZ(before.getZ());
		return standsOnTakeOff(stood, level(stood, true), true);
	}

	/**
	 * Whether a grounded body stands on the take-off block of the leap to the
	 * cursor: at the level that leap leaves, with its box meeting the block on the
	 * axis the leap runs along - the one a straight gap moves on, the further of
	 * the two for a hop off both. Which cell the centre falls in measures nothing:
	 * a sprint's step carries the centre over the block's far edge while the body
	 * still stands on it, and a body past its box is on ground of its own, the
	 * landing it has not reached, where the seam lies behind it.
	 */
	private boolean standsOnTakeOff(Location location, int level, boolean onGround) {
		int from = cursor - 1;
		if (from < 0 || !onGround || !track.isGap(cursor) || level != track.ys()[from]) {
			return false;
		}
		return Math.abs(track.xs()[cursor] - track.xs()[from]) >= Math.abs(track.zs()[cursor] - track.zs()[from])
				? holds(track.xs()[from], location.getX())
				: holds(track.zs()[from], location.getZ());
	}

	/**
	 * Whether the body's box still meets the block that spans {@code block} to
	 * {@code block + 1} on the measured axis: it stands on that block while any
	 * part of the box lies in it.
	 */
	private static boolean holds(int block, double c) {
		return Math.floor(c - BODY_HALF_WIDTH) <= block && block <= Math.floor(c + BODY_HALF_WIDTH);
	}

	/**
	 * Whether a body standing in a neo's side column has left the take-off block's
	 * own row or file: its box is clear of that block on the axis the swing
	 * crosses, past its face by as much as the body is wide, so the ground under it
	 * is the side column's and not the take-off's edge the swing came over (Story
	 * 7.16's review W2).
	 */
	private boolean swungPast(Neo neo, Location location) {
		double c = neo.acrossZ() ? location.getZ() : location.getX();
		double takeOff = neo.acrossZ() ? track.zs()[cursor - 1] : track.xs()[cursor - 1];
		return Math.abs(c - (takeOff + 0.5)) >= 0.5 + BODY_HALF_WIDTH;
	}

	/**
	 * @return how far the body is past the take-off block's centre, along the
	 *         direction of the leap to the current point: the axis of a straight
	 *         gap (where it is the same number the sign of the offset used to
	 *         give), the diagonal of a parkour hop. It flies to the point the
	 *         landing is aimed at (its band's middle once a post bands it), so the
	 *         seam and the heading line up on the same line (Story 7.16's Package
	 *         B6a).
	 */
	private double pastTakeOff(Location location) {
		int from = cursor - 1;
		double dx = track.ax()[cursor] - (track.xs()[from] + 0.5);
		double dz = track.az()[cursor] - (track.zs()[from] + 0.5);
		double length = Math.hypot(dx, dz);
		if (length < 1e-6) {
			return 0;
		}
		return (location.getX() - (track.xs()[from] + 0.5)) * (dx / length)
				+ (location.getZ() - (track.zs()[from] + 0.5)) * (dz / length);
	}

	/**
	 * @return the heading that lines the body up on the hop to its current point:
	 *         aimed at the point it leaps from, {@link Track#seams()} blocks past
	 *         the take-off block's centre along the line to the landing's aim -
	 *         {@link #GAP_TAKEOFF} off a full block, nearer its edge off a leaf's
	 *         plate (Story 7.16's review, W5). That point stands inside the
	 *         take-off block's plate, so a body walking to it never leaves the
	 *         floor under it, and the heading it takes there is the one the landing
	 *         is aimed along once it is: the line-up turns the yaw onto the hop's
	 *         line and changes nothing else.
	 */
	private float lineUpYaw(Location location) {
		int from = cursor - 1;
		double dx = track.ax()[cursor] - (track.xs()[from] + 0.5);
		double dz = track.az()[cursor] - (track.zs()[from] + 0.5);
		double length = Math.hypot(dx, dz);
		double seam = track.seams()[cursor];
		double x = track.xs()[from] + 0.5 + seam * (dx / length) - location.getX();
		double z = track.zs()[from] + 0.5 + seam * (dz / length) - location.getZ();
		return (float) Math.toDegrees(Math.atan2(-x, z)) + 0f;
	}

	/**
	 * @return how far the body's last step carried it along the leap to the current
	 *         point, below zero when it moves away from the landing; 0 on the first
	 *         tick of a walk, which has no last step to read
	 */
	private double stepAlongLeap(Location location) {
		return before == null ? 0 : pastTakeOff(location) - pastTakeOff(before);
	}

	/**
	 * Whether a body on the take-off gives up this tick's press to run up again
	 * (Story 7.24): it is due to leap, and its last step went away from the
	 * landing. It then goes back to the take-off block's centre
	 * ({@link #runUpYaw}), on every tick until it is level with it, and is driven
	 * from there as any run-up is; once per take-off. A body that something stops
	 * on the way back leaps from where it stands. A leaf's plate leaves no room to
	 * go back on: the body only waits there, heading as it does short of its seam,
	 * until it moves away no longer.
	 *
	 * @param due
	 *            whether the body stands where it presses jump
	 */
	private boolean backsForARunUp(Location location, boolean due) {
		if (track.plates()[cursor - 1]) {
			backing = false;
			return due && stepAlongLeap(location) < BACKWARD_STEP;
		}
		if (backed != cursor) {
			backing = due && stepAlongLeap(location) < BACKWARD_STEP;
			if (backing) {
				backed = cursor;
			}
		} else if (backing && (pastTakeOff(location) <= 0 || stepAlongLeap(location) >= BACKWARD_STEP)) {
			backing = false;
		}
		return backing;
	}

	/**
	 * @return the heading of a body going back for its run-up: to a point
	 *         {@link #RUN_UP_BACK} behind the take-off block's centre on each axis
	 *         the leap moves along
	 */
	private float runUpYaw(Location location) {
		int from = cursor - 1;
		double x = track.xs()[from] + 0.5 - RUN_UP_BACK * Integer.signum(track.xs()[cursor] - track.xs()[from]);
		double z = track.zs()[from] + 0.5 - RUN_UP_BACK * Integer.signum(track.zs()[cursor] - track.zs()[from]);
		return (float) Math.toDegrees(Math.atan2(-(x - location.getX()), z - location.getZ())) + 0f;
	}

	/**
	 * Reads where the last leap came down, on the first tick the body stands or
	 * floats after it, and counts it if it fell short (Story 7.24). A leap falls
	 * short when the body is below both its ends, within {@link #OFF_PATH_DISTANCE}
	 * of the line between them on the horizontal plane - farther, it was carried
	 * off, not short - and on no block its track goes on to. A leap that lands
	 * forgets its misses.
	 *
	 * <p>
	 * Nothing else is counted: a body pushed or teleported off its walk, or in the
	 * leap itself ({@link #FLIGHT_GAIN}), is only searched for again (see
	 * {@link #offPath}).
	 *
	 * @return whether this is miss number {@link #LEAP_TRIES} of the same leap,
	 *         which ends the walk
	 */
	private boolean leapMissedForGood(Location location, boolean onGround) {
		if (leap == null) {
			return false;
		}
		if (before != null) {
			double stepX = location.getX() - before.getX();
			double stepZ = location.getZ() - before.getZ();
			// The first step holds the jump's own boost: it is only compared to.
			leapPushed |= leapFlown && (pushed(leapStepX, stepX) || pushed(leapStepZ, stepZ));
			leapStepX = stepX;
			leapStepZ = stepZ;
		}
		if (!onGround && !afloat(location)) {
			leapFlown = true;
			return false;
		}
		var flown = leapFlown ? leap : null;
		leap = null;
		if (flown == null || track == null || !track.world().equals(location.getWorld())) {
			return false;
		}
		int level = level(location, onGround);
		if (level == flown.toY() && holds(flown.toX(), location.getX()) && holds(flown.toZ(), location.getZ())) {
			leapMisses.remove(flown);
			return false;
		}
		if (leapPushed || level >= Math.min(flown.fromY(), flown.toY())
				|| besideLeap(flown, location) > OFF_PATH_DISTANCE) {
			return false;
		}
		for (int i = cursor; i < track.size(); i++) {
			if (level == track.ys()[i] && holds(track.xs()[i], location.getX())
					&& holds(track.zs()[i], location.getZ())) {
				return false;
			}
		}
		return leapMisses.merge(flown, 1, Integer::sum) >= LEAP_TRIES;
	}

	/**
	 * @return whether a flying body's step along one axis went past what it could
	 *         do from the step before: keep it, lose it, or gain
	 *         {@link #FLIGHT_GAIN}
	 */
	private static boolean pushed(double last, double step) {
		return step > Math.max(last, 0) + FLIGHT_GAIN || step < Math.min(last, 0) - FLIGHT_GAIN;
	}

	/**
	 * @return how far, horizontally, the body stands from the line between the two
	 *         ends of a leap
	 */
	private static double besideLeap(Leap leap, Location location) {
		double ux = leap.toX() - leap.fromX();
		double uz = leap.toZ() - leap.fromZ();
		double x = location.getX() - leap.fromX() - 0.5;
		double z = location.getZ() - leap.fromZ() - 0.5;
		double along = Math.clamp((x * ux + z * uz) / (ux * ux + uz * uz), 0, 1);
		return Math.hypot(x - along * ux, z - along * uz);
	}

	/**
	 * Whether the body's last step carries it across the thin axis of the leaf
	 * plate it hops onto faster than a braking flight is expected to stop inside
	 * the plate's band: that step times {@link #HOP_BRAKE}, the distance
	 * {@link #brakeOnPlate} reckons a braking body still covers, reaches further
	 * past the band's far edge than {@link ParkourReach#NEAR_LAND_CARRY}.
	 *
	 * <p>
	 * An estimate, not the flight itself: every run-up along the hop's line that
	 * Story 7.23's M1 measured stays under it, and the Jardin hedge's, still moving
	 * west from the step before, goes over it and landed behind the panel. While it
	 * holds, {@link #lineUpYaw} steers the body back at the seam, which sheds the
	 * crossing step, and the jump is pressed on a later tick. A path adopted since
	 * the last tick leaves no step to read, so the press waits one tick for it. A
	 * move that does not cross the plate's thin axis is never held, and a neo's
	 * press against its pillar does not ask.
	 */
	private boolean runUpCrossesThePlate(Location location) {
		if (cursor == 0 || !track.leaves()[cursor]) {
			return false;
		}
		// The plate's thin axis and the direction the move crosses it, as
		// brakeOnPlate reads them.
		boolean acrossZ = track.alongX()[cursor];
		int from = acrossZ ? track.zs()[cursor - 1] : track.xs()[cursor - 1];
		int to = acrossZ ? track.zs()[cursor] : track.xs()[cursor];
		if (from == to) {
			return false;
		}
		if (previous == null) {
			return true;
		}
		double dir = Math.signum(to - from);
		double now = acrossZ ? location.getZ() : location.getX();
		double was = acrossZ ? previous.getZ() : previous.getX();
		// The far edge of the plate's own band, the one NEAR_LAND_CARRY is measured
		// from: a clip narrows where the body may stand, not where the panel ends.
		double edge = dir < 0 ? track.plateLo()[cursor] : track.plateHi()[cursor];
		return (now - was) * dir * HOP_BRAKE > (edge - now) * dir + ParkourReach.NEAR_LAND_CARRY;
	}

	/**
	 * @return whether the current straight gap leaps from a plate standing on the
	 *         take-off cell's side: the band {@link #aimLeaves} wrote for the
	 *         take-off runs across the move, so the box must hold it to the seam
	 *         (Story 7.16's review, W5). A diagonal's line-up seams its plate
	 *         itself, and a plate nailed to the edge the body comes from caps the
	 *         seam along the move rather than across it.
	 */
	private boolean sidePlate(int from) {
		if (!track.leaves()[from]) {
			return false;
		}
		int dx = track.xs()[cursor] - track.xs()[from];
		int dz = track.zs()[cursor] - track.zs()[from];
		return (dx == 0) != (dz == 0) && track.alongX()[from] == (dz == 0);
	}

	/**
	 * The heading of a body on a side plate: it holds the take-off's band across
	 * the line and drives straight along it, the point ahead being the body's own
	 * place on the free axis and the plate band's middle on the other.
	 */
	private float bandYaw(Location location) {
		int from = cursor - 1;
		boolean bandZ = track.alongX()[from];
		int sign = (int) Math
				.signum(bandZ ? track.xs()[cursor] - track.xs()[from] : track.zs()[cursor] - track.zs()[from]);
		double x = bandZ ? location.getX() + sign : track.ax()[from];
		double z = bandZ ? track.az()[from] : location.getZ() + sign;
		return (float) Math.toDegrees(Math.atan2(-(x - location.getX()), z - location.getZ())) + 0f;
	}

	/**
	 * Whether the body stands close enough to the line of the hop to its current
	 * point to leap from it: within {@link #HOP_ALIGNMENT} block of the line from
	 * the take-off block's centre to the landing's aim, which runs through the
	 * take-off block's centre, for a hop off both axes. A straight gap is aimed
	 * along an axis the two blocks share, and the body has all the room the block
	 * gives it, unless a block beside its row would lift it off its course, stop it
	 * or cap its jump (Story 7.30).
	 *
	 * @param hop
	 *            whether the current point is a parkour hop off both axes
	 */
	private boolean onHopLine(Location location, boolean hop) {
		int from = cursor - 1;
		double dx = track.ax()[cursor] - (track.xs()[from] + 0.5);
		double dz = track.az()[cursor] - (track.zs()[from] + 0.5);
		double length = Math.hypot(dx, dz);
		double ox = location.getX() - (track.xs()[from] + 0.5);
		double oz = location.getZ() - (track.zs()[from] + 0.5);
		if (Math.abs(ox * dz - oz * dx) / length <= HOP_ALIGNMENT) {
			return true;
		}
		if (hop) {
			return false;
		}
		if (track.aimed()[from]) {
			return true;
		}
		int alongX = Integer.signum(track.xs()[cursor] - track.xs()[from]);
		int alongZ = Integer.signum(track.zs()[cursor] - track.zs()[from]);
		int besideX = alongX == 0 ? (int) Math.signum(ox) : 0;
		int besideZ = alongZ == 0 ? (int) Math.signum(oz) : 0;
		int gap = Math.abs(track.xs()[cursor] - track.xs()[from]) + Math.abs(track.zs()[cursor] - track.zs()[from]);
		// Not beside the landing: heading for its centre, the body is back in its row
		// by
		// then.
		for (int i = 0; i < gap; i++) {
			for (int y = track.ys()[from]; y < location.getY() + ParkourReach.APEX + ParkourReach.BODY; y++) {
				if (stopsABody(track.xs()[from] + i * alongX + besideX, y, track.zs()[from] + i * alongZ + besideZ)) {
					return false;
				}
			}
		}
		return true;
	}

	private boolean stopsABody(int x, int y, int z) {
		var kind = clearance.read(track.world(), x, y, z).kind();
		return kind == Kind.FLOOR || kind == Kind.POST || kind == Kind.BLOCKED
				|| kind == Kind.EDGE && !clearance.climbable(track.world(), x, y, z);
	}

	/**
	 * Whether a body due to leap runs on instead (Story 7.30), while the leap would
	 * come down short of the landing and its next step still ends on the take-off:
	 * one slowed by a turn on that block, or under a ceiling that cuts its arc.
	 */
	private boolean runsOn(Location location) {
		double past = pastTakeOff(location);
		boolean sprints = canSprintForGaps();
		double step = stepAlongLeap(location) * (previousOnGround ? GROUND_KEPT : AIR_KEPT)
				+ (sprints ? SPRINT_GROUND_PUSH : GROUND_PUSH);
		if (past + step > track.seams()[cursor] + 0.5) {
			return false;
		}
		int from = cursor - 1;
		double dx = track.ax()[cursor] - (track.xs()[from] + 0.5);
		double dz = track.az()[cursor] - (track.zs()[from] + 0.5);
		double length = Math.hypot(dx, dz);
		// Where the box meets the landing, on each axis the leap crosses: its block, or
		// its leaf's plate on that plate's thin axis
		double roomX = Math.abs(track.xs()[cursor] - track.xs()[from]) - 0.5 - BODY_HALF_WIDTH;
		double roomZ = Math.abs(track.zs()[cursor] - track.zs()[from]) - 0.5 - BODY_HALF_WIDTH;
		if (track.leaves()[cursor] && track.alongX()[cursor] && roomZ > 0) {
			roomZ = Math.abs((dz > 0 ? track.plateLo() : track.plateHi())[cursor] - track.zs()[from] - 0.5);
		} else if (track.leaves()[cursor] && !track.alongX()[cursor] && roomX > 0) {
			roomX = Math.abs((dx > 0 ? track.plateLo() : track.plateHi())[cursor] - track.xs()[from] - 0.5);
		}
		double touches = Math.max(roomX > 0 ? roomX * length / Math.abs(dx) : 0,
				roomZ > 0 ? roomZ * length / Math.abs(dz) : 0);
		var floor = clearance.read(track.world(), track.xs()[cursor], track.ys()[cursor] - 1, track.zs()[cursor]);
		double top = track.ys()[cursor] - 1 + (floor.kind() == Kind.FLOOR ? floor.low() : 1);

		// THE FLIGHT, FORWARD HELD
		step += sprints ? SPRINT_JUMP_PUSH : 0;
		double x = location.getX();
		double z = location.getZ();
		double height = location.getY();
		double rise = JUMP_RISE;
		double kept = GROUND_KEPT;
		while (true) {
			height += rise;
			int head = (int) Math.floor(height + ParkourReach.BODY);
			for (int cx = (int) Math.floor(x - BODY_HALF_WIDTH); rise > 0 && cx <= x + BODY_HALF_WIDTH; cx++) {
				for (int cz = (int) Math.floor(z - BODY_HALF_WIDTH); cz <= z + BODY_HALF_WIDTH; cz++) {
					double ceiling = head + clearance.read(track.world(), cx, head, cz).bottom() - ParkourReach.BODY;
					if (height > ceiling && stopsABody(cx, head, cz)) {
						height = ceiling;
						rise = 0;
					}
				}
			}
			if (rise <= 0 && height <= top) {
				return past < touches;
			}
			past += step;
			x += step * dx / length;
			z += step * dz / length;
			step = step * kept + (sprints ? SPRINT_AIR_PUSH : AIR_PUSH);
			kept = AIR_KEPT;
			rise = (rise - GRAVITY) * FALL_KEPT;
		}
	}

	/**
	 * Whether a body running up a neo has met the pillar it swings round. A neo's
	 * hop runs along its own line into that pillar, so the seam a diagonal gap
	 * leaps from ({@link #GAP_TAKEOFF} past the take-off centre on that line) sits
	 * inside the wall: the body's box stops against its near face short of the
	 * seam. This is that stop: the body is within {@link #NEO_CONTACT} of the
	 * pillar's face it runs into - the face turned back toward the take-off on the
	 * axis the pillar is offset along - while still lying in the pillar's band on
	 * the other axis, the axis the swing crosses.
	 *
	 * @param neo
	 *            the hop's pillar
	 * @param location
	 *            where the body stands
	 */
	private boolean againstNeoPillar(Neo neo, Location location) {
		double half = BODY_HALF_WIDTH + NEO_CONTACT;
		double x = location.getX();
		double z = location.getZ();
		if (neo.acrossZ()) {
			// The pillar is offset from the take-off along x; the body meets its face
			// turned back along x, while in its row along z.
			boolean inRow = z + half >= neo.pillarZ() && z - half <= neo.pillarZ() + 1;
			boolean met = x + half >= neo.pillarX() && x - half <= neo.pillarX() + 1;
			return inRow && met;
		}
		// The pillar is offset along z: the face turned back along z, in its file on x.
		boolean inFile = x + half >= neo.pillarX() && x - half <= neo.pillarX() + 1;
		boolean met = z + half >= neo.pillarZ() && z - half <= neo.pillarZ() + 1;
		return inFile && met;
	}

	/**
	 * What the hop in the air does about the plate it comes down on: it flies while
	 * the room left to the cursor's aim is more than {@link #HOP_BRAKE} times the
	 * body's own step of the last tick along the axis the plate is thin on, braked
	 * while that step still gains on the aim, and gliding once it stops gaining -
	 * which is where the brake leaves it, a little short of the aim, with no speed
	 * left to slide it off the plate's far edge. The brake is read afresh every
	 * tick, so a body that finds its speed again gets its forward key back; only
	 * the glide is held, for the rest of the flight - a body with no key creeps
	 * forward as it falls, and re-arming the brake on that creep would rock it
	 * between the two keys across the ticks of the landing.
	 *
	 * <p>
	 * The plate must lie across the hop's travel: a leaf nailed to the side of the
	 * cell the body walks onto (Story 7.16's pond) keeps its flight whole, since
	 * flying at it overshoots nothing of the aim.
	 */
	private Brake brakeOnPlate(Location location) {
		if (brake == Brake.GLIDE) {
			return brake;
		}
		if (cursor == 0 || previous == null) {
			return Brake.RUN;
		}
		int i = cursor;
		// The plate's thin axis: alongX reads the band as running across z.
		boolean acrossZ = track.alongX()[i];
		int from = acrossZ ? track.zs()[i - 1] : track.xs()[i - 1];
		int to = acrossZ ? track.zs()[i] : track.xs()[i];
		if (from == to) {
			return Brake.RUN;
		}
		double dir = Math.signum(to - from);
		double aim = acrossZ ? track.az()[i] : track.ax()[i];
		double now = acrossZ ? location.getZ() : location.getX();
		// What the body's last tick gained on the plate.
		double gain = (now - (acrossZ ? previous.getZ() : previous.getX())) * dir;
		if (gain <= 0) {
			brake = Brake.GLIDE;
		} else if ((aim - now) * dir <= HOP_BRAKE * gain) {
			brake = Brake.BRAKE;
		} else {
			brake = Brake.RUN;
		}
		return brake;
	}

	/**
	 * What a hop in the air does about a landing with nothing past it to catch the
	 * body (Story 7.25): it brakes on each tick from which forward, held to the
	 * touch-down, would leave the body to coast to rest further than
	 * {@link #ARRIVAL_RADIUS} past the landing's aim. A hop that comes down short
	 * of that keeps every key, so the longest ones lose nothing. The coast is
	 * ordinary ground's: on ice the body still slides off.
	 */
	private Brake brakeOnLanding(Location location) {
		var world = track.world();
		int x = track.xs()[cursor];
		int y = track.ys()[cursor];
		int z = track.zs()[cursor];
		var floor = clearance.read(world, x, y - 1, z);
		double top = y - 1 + floor.low();
		if (previous == null || floor.kind() != Kind.FLOOR && floor.kind() != Kind.SCAFFOLD || location.getY() < top) {
			return Brake.RUN;
		}
		double ax = track.ax()[cursor];
		double az = track.az()[cursor];
		double ux = ax - (track.xs()[cursor - 1] + 0.5);
		double uz = az - (track.zs()[cursor - 1] + 0.5);
		double length = Math.hypot(ux, uz);
		ux /= length;
		uz /= length;

		// WHAT CATCHES A BODY ONE BLOCK PAST THE AIM: a floor no lower than a step
		// down, or a wall
		for (int cx = (int) Math.floor(ax + ux - BODY_HALF_WIDTH); cx <= ax + ux + BODY_HALF_WIDTH; cx++) {
			for (int cz = (int) Math.floor(az + uz - BODY_HALF_WIDTH); cz <= az + uz + BODY_HALF_WIDTH; cz++) {
				for (int cy = y - 2; cy <= y + 1 && (cx != x || cz != z); cy++) {
					var kind = clearance.read(world, cx, cy, cz).kind();
					if (kind == Kind.FLOOR || kind == Kind.SCAFFOLD || kind == Kind.POST) {
						return Brake.RUN;
					}
				}
			}
		}

		// THE REST OF THE FLIGHT, FORWARD HELD
		double past = (location.getX() - ax) * ux + (location.getZ() - az) * uz;
		double step = (location.getX() - previous.getX()) * ux + (location.getZ() - previous.getZ()) * uz;
		double kept = previousOnGround ? GROUND_KEPT : AIR_KEPT;
		double push = canSprintForGaps() ? SPRINT_AIR_PUSH : AIR_PUSH;
		double height = location.getY();
		double rise = height - previous.getY();
		while (height > top) {
			rise = (rise - GRAVITY) * FALL_KEPT;
			height += rise;
			step = step * kept + push;
			past += step;
			kept = AIR_KEPT;
		}
		// The first tick after the touch-down still slides as in the air.
		double coast = step * AIR_KEPT / (1 - GROUND_KEPT);
		return past + coast > ARRIVAL_RADIUS ? Brake.BRAKE : Brake.RUN;
	}

	/**
	 * Whether the body is above a leaf's plate its path drops onto, walking or
	 * falling across the plate's thin axis.
	 */
	private boolean dropsAcrossAPlate(int level) {
		int i = cursor;
		return i > 0 && track.leaves()[i] && track.isDrop(i) && !track.isGap(i) && level > track.ys()[i]
				&& (track.alongX()[i] ? track.xs()[i - 1] == track.xs()[i] : track.zs()[i - 1] == track.zs()[i]);
	}

	/** @return how far the plate's aim is, signed, along the plate's thin axis */
	private double roomAcrossPlate(Location location) {
		return track.alongX()[cursor] ? track.az()[cursor] - location.getZ() : track.ax()[cursor] - location.getX();
	}

	/** @return the heading along the plate's thin axis, toward its aim */
	private float acrossPlateYaw(Location location) {
		double toward = Math.signum(roomAcrossPlate(location));
		return (float) Math.toDegrees(track.alongX()[cursor] ? Math.atan2(0, toward) : Math.atan2(-toward, 0)) + 0f;
	}

	/**
	 * What a body dropping off a ledge onto a plate does about its speed (see
	 * {@link #dropsAcrossAPlate}). On the ledge, it holds forward only when the
	 * step that gives ends inside the plate's band, brakes when its speed alone
	 * would carry it past the aim, and otherwise lets its speed go. At rest it
	 * always walks on to the aim: something beside the drop may hold it up over the
	 * band. In the air it brakes once it needs the room left to stop. The measures
	 * are ordinary ground's: on ice the body still slides past.
	 */
	private Brake brakeOnDrop(Location location, boolean onGround) {
		if (previous == null) {
			return Brake.RUN;
		}
		double room = roomAcrossPlate(location);
		double step = track.alongX()[cursor] ? location.getZ() - previous.getZ() : location.getX() - previous.getX();
		double gain = step * Math.signum(room);
		room = Math.abs(room);
		if (!onGround) {
			return gain > 0 && room <= gain * gain / (2 * AIR_PUSH) ? Brake.BRAKE : Brake.RUN;
		}
		if (Math.abs(step) < AT_REST) {
			return Brake.RUN;
		}
		double slack = (track.gapHi()[cursor] - track.gapLo()[cursor]) / 2;
		double kept = gain * GROUND_KEPT;
		if (kept + GROUND_PUSH <= room + slack) {
			return Brake.RUN;
		}
		return kept > room ? Brake.BRAKE : Brake.GLIDE;
	}

	/**
	 * @return the heading along the cursor's hop line, from the block before it to
	 *         the aim the body brakes for, which is the direction a braking body
	 *         keeps
	 */
	private float hopLineYaw() {
		double dx = track.ax()[cursor] - (track.xs()[cursor - 1] + 0.5);
		double dz = track.az()[cursor] - (track.zs()[cursor - 1] + 0.5);
		return (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f;
	}

	/** The movement for this tick, from the pace and where the body is. */
	private Movement movement(Location location, int level, boolean onGround) {
		return switch (pace) {
			case WALK -> Movement.WALK;
			case SPRINT -> Movement.SPRINT;
			case FASTEST -> {
				if (!body.canSprint()) {
					yield Movement.WALK;
				}
				boolean jumps = line != null
						? sprintJumpsOnLine(location, level, onGround)
						: sprintJumps(location, level, onGround);
				yield jumps ? Movement.SPRINT_JUMP : Movement.SPRINT;
			}
		};
	}

	/**
	 * Whether the body may sprint-jump: on the ground on the level of the stretch
	 * it walks, near its line, far enough from its last point, with headroom over
	 * it. Geometry first, world reads last.
	 */
	private boolean sprintJumps(Location location, int level, boolean onGround) {
		if (!onGround || cursor == 0) {
			return false;
		}
		var xs = track.xs();
		var ys = track.ys();
		var zs = track.zs();
		int from = cursor - 1;
		if (ys[from] != level || ys[cursor] != level) {
			return false;
		}
		int dx = xs[cursor] - xs[from];
		int dz = zs[cursor] - zs[from];
		if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || (dx == 0 && dz == 0)) {
			return false;
		}
		int end = cursor;
		while (end + 1 < track.size() && ys[end + 1] == level && xs[end + 1] - xs[end] == dx
				&& zs[end + 1] - zs[end] == dz && !track.isGap(end + 1)) {
			end++;
		}
		// The offset from the aim of the point before the cursor, which a post run
		// shifts off the block centres.
		double ox = location.getX() - track.ax()[from];
		double oz = location.getZ() - track.az()[from];
		if (Math.abs(ox * dz - oz * dx) / Math.hypot(dx, dz) > LINE_TOLERANCE) {
			return false;
		}
		if (horizontalDistanceTo(end, location) < SPRINT_JUMP_REACH) {
			return false;
		}
		var world = track.world();
		// A door, a sneak point or a climb point ends the stretch before it.
		for (int i = from; i <= end; i++) {
			if (track.sneaks()[i] || track.climbs()[i] || clearance.door(world, xs[i], level, zs[i])
					|| clearance.door(world, xs[i], level + 1, zs[i])) {
				if (i <= cursor) {
					return false;
				}
				end = i - 1;
				break;
			}
		}
		if (horizontalDistanceTo(end, location) < SPRINT_JUMP_REACH) {
			return false;
		}
		int head = level + 2;
		for (int i = from; i <= end; i++) {
			if (!clearance.passable(world, xs[i], head, zs[i])) {
				return false;
			}
			if (i < end && dx != 0 && dz != 0 && (!clearance.passable(world, xs[i + 1], head, zs[i])
					|| !clearance.passable(world, xs[i], head, zs[i + 1]))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether the body may sprint-jump on its line: on the ground at the line's
	 * level there, near it, at least {@link #SPRINT_JUMP_REACH} from the next rise
	 * or the line's end, with headroom over every column swept until then.
	 */
	private boolean sprintJumpsOnLine(Location location, int level, boolean onGround) {
		if (!onGround) {
			return false;
		}
		double x = location.getX();
		double z = location.getZ();
		double along = line.along(x, z);
		if (!line.onLevel(level, along) || line.offset(x, z) > LINE_TOLERANCE) {
			return false;
		}
		double stop = line.stretchEnd(level);
		if (stop - along < SPRINT_JUMP_REACH) {
			return false;
		}
		var world = track.world();
		for (int i = 0; i < line.columns(); i++) {
			// Above head height over each column, at its own level past a walked rise.
			int head = Math.max(level, line.columnLevel(i)) + 2;
			if (line.exit(i) > along && line.enter(i) < stop
					&& !clearance.passable(world, line.columnX(i), head, line.columnZ(i))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Falls back to the path when the body left its line, then looks ahead for a
	 * line to a later point, within the tick's budget.
	 */
	private void followLine(Location location, int level, boolean onGround) {
		if (line != null && (line.offset(location.getX(), location.getZ()) > LINE_MARGIN
				|| onGround && (level < line.fromLevel() || level > line.toLevel()))) {
			line = null;
			scan = -1;
			cursor = afterNearest(location);
		}
		lookAhead(location, level, onGround);
	}

	/**
	 * Checks lines to the points after the cursor, furthest first, at most
	 * {@link #MAX_LINE_CHECKS} this tick, resuming where the last tick stopped;
	 * takes the first that holds.
	 */
	private void lookAhead(Location location, int level, boolean onGround) {
		int last = track.size() - 1;
		if (!onGround || cursor == 0 || cursor >= last || sneaking(location, level)) {
			return;
		}
		var ys = track.ys();
		if (line == null && (!walkOrStep(cursor) || hasDoor(cursor) || track.sneaks()[cursor] || track.climbs()[cursor]
				|| track.aimed()[cursor] || (level != ys[cursor - 1] && level != ys[cursor]))) {
			// The body is not walking or stepping to the current point, or aims past a
			// post.
			return;
		}
		int limit = cursor;
		while (limit < last && limit - cursor < LOOKAHEAD && walkOrStep(limit + 1) && !track.sneaks()[limit + 1]
				&& !track.climbs()[limit + 1] && !track.aimed()[limit + 1] && !hasDoor(limit + 1)) {
			limit++;
		}
		if (limit == cursor) {
			scan = -1;
			return;
		}
		if (scan <= cursor || scan > limit) {
			scan = limit;
		}
		var blocks = new LineBlocks(track.world(), rule == null ? PathRule.ANY : rule);
		blocks.start = line == null ? cursor - 1 : lineStart;
		for (int checks = 0; checks < MAX_LINE_CHECKS && scan > cursor; checks++, scan--) {
			lineChecks++;
			var candidate = lineTo(scan, location, level, blocks);
			if (candidate != null) {
				lineStart = blocks.start;
				line = candidate;
				cursor = scan;
				scan = -1;
				return;
			}
		}
		if (scan <= cursor) {
			scan = -1;
		}
	}

	/**
	 * @return the line from the body to point {@code end}, if shorter than the path
	 *         stretch it replaces and the blocks allow it, otherwise {@code null}
	 */
	private PathLine lineTo(int end, Location location, int level, LineBlocks blocks) {
		var xs = track.xs();
		var zs = track.zs();
		double stretch = horizontalDistanceTo(cursor, location);
		for (int i = cursor + 1; i <= end; i++) {
			stretch += Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
		}
		if (horizontalDistanceTo(end, location) >= stretch - LINE_GAIN) {
			return null;
		}
		blocks.end = end;
		return PathLine.check(blocks, location.getX(), location.getZ(), level, end, xs[end], track.ys()[end], zs[end],
				body.getStepHeight());
	}

	/**
	 * Whether point {@code i} is a walk level with the one before or a 1-block step
	 * up from it, to a neighbouring column. Never a leap, which a line may not
	 * carry the body over: a parkour hop off both axes is a neighbouring column,
	 * and only the hint makes it a jump.
	 */
	private boolean walkOrStep(int i) {
		if (i == 0 || track.isGap(i)) {
			return false;
		}
		int dx = Math.abs(track.xs()[i] - track.xs()[i - 1]);
		int dy = track.ys()[i] - track.ys()[i - 1];
		int dz = Math.abs(track.zs()[i] - track.zs()[i - 1]);
		return dx <= 1 && dz <= 1 && dx + dz > 0 && (dy == 0 || dy == 1);
	}

	/** Whether point {@code i}'s feet or head block is a door, open or closed. */
	private boolean hasDoor(int i) {
		var world = track.world();
		int x = track.xs()[i];
		int y = track.ys()[i];
		int z = track.zs()[i];
		return clearance.door(world, x, y, z) || clearance.door(world, x, y + 1, z);
	}

	/** A block as a walk's rule reads it: what it is, and the area it covers. */
	private record Shape(Reading reading, BlockModel.Footprint footprint) {
	}

	/**
	 * The blocks a line reads: the world through the clearance seam, with the
	 * rule's passage overrides where the view covers a block, and the rule.
	 */
	private final class LineBlocks implements PathLine.Blocks {

		private final World world;

		private final PathRule lineRule;

		private final BlockView view;

		/** The first path point the line replaces. */
		int start;

		/** The last path point the line replaces. */
		int end;

		LineBlocks(World world, PathRule lineRule) {
			this.world = world;
			this.lineRule = lineRule;
			this.view = clearance.view(world);
		}

		/**
		 * @return what the block at that position is to the body and the area of its
		 *         collision boxes: where the rule overrides the block, its reading and
		 *         the full block, as a search reads an overridden cell
		 */
		Shape shape(int x, int y, int z) {
			if (lineRule != PathRule.ANY && view.getBlockData(x, y, z) != null) {
				var passage = lineRule.passage(view, x, y, z);
				if (passage == null) {
					throw new IllegalStateException(
							"the path rule returned a null passage at " + x + " " + y + " " + z);
				}
				switch (passage) {
					case OPEN :
						return new Shape(Reading.OPEN, BlockModel.Footprint.FULL);
					case FLOOR :
						return new Shape(Reading.FULL_FLOOR, BlockModel.Footprint.FULL);
					case BLOCKED :
						return new Shape(Reading.BLOCKED, BlockModel.Footprint.FULL);
					case DEFAULT :
						break;
				}
			}
			return new Shape(clearance.read(world, x, y, z), clearance.footprint(world, x, y, z));
		}

		@Override
		public Reading read(int x, int y, int z) {
			return shape(x, y, z).reading();
		}

		@Override
		public boolean allows(int x, int y, int z) {
			return lineRule.allows(view, x, y, z);
		}

		@Override
		public double cost(int x, int y, int z) {
			return lineRule.cost(view, x, y, z);
		}

		@Override
		public boolean pathPoint(int x, int y, int z) {
			for (int i = start; i <= end; i++) {
				if (track.xs()[i] == x && track.ys()[i] == y && track.zs()[i] == z) {
					return true;
				}
			}
			return false;
		}
	}

	/** Right-clicks a closed wooden door in the next point's feet or head block. */
	private void openDoor(Location location) {
		if (ticks - lastDoorClick < DOOR_RETRY_TICKS) {
			return;
		}
		int x = track.xs()[cursor];
		int y = track.ys()[cursor];
		int z = track.zs()[cursor];
		var door = doors.closedDoor(track.world(), x, y, z);
		if (door == null) {
			door = doors.closedDoor(track.world(), x, y + 1, z);
		}
		if (door == null) {
			return;
		}
		double dx = location.getX() - (x + 0.5);
		double dz = location.getZ() - (z + 0.5);
		BlockFace face;
		if (Math.abs(dx) > Math.abs(dz)) {
			face = dx > 0 ? BlockFace.EAST : BlockFace.WEST;
		} else {
			face = dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
		}
		controls.useItemOn(door, face, EquipmentSlot.HAND);
		lastDoorClick = ticks;
	}

	/**
	 * Whether water stands at the body above the swim threshold: the top of the
	 * water read from the body's feet cell up to its eye cell, minus the feet's y,
	 * past four tenths of the feet-to-eye distance - the cut {@code BotPlayer.jump}
	 * draws between a tap and swimming the body up (Story 7.17's Package W0: below
	 * it a held jump would only bunny-hop the body over a wet floor).
	 */
	private boolean swimsUp(Location location) {
		var eye = body.getEyeLocation();
		if (location.getWorld() == null || eye.getWorld() == null) {
			return false;
		}
		return waterTop(location) - location.getY() > 0.4 * (eye.getY() - location.getY());
	}

	/**
	 * Whether the body's breath runs out with its eyes under the water (Story
	 * 7.17's Package W3): what {@link #BREATH_GUARD} counts, read off the body. The
	 * guard is the breath alone - a body at full air, or one swimming with its head
	 * dry, keeps the drive it was given - and {@link Body}'s defaults report a dry
	 * body with a whole tank, so an implementation that reads no breath is never
	 * guarded.
	 */
	private boolean breathless() {
		return body.isUnderWater() && body.getRemainingAir() <= BREATH_GUARD;
	}

	/**
	 * How far above a body's feet the water's top must stand for the body to count
	 * as floating there (see {@link #afloat}). Package M1c measured a body bobbing
	 * on a source's cell with its feet between 0.228 and 0.368 above the block's
	 * bottom, at the surface's 8 / 9: its shallowest depth is then 0.521, a margin
	 * of 0.071 over this cut. A wet floor shallower than the float fails it with a
	 * like margin: the measured stand on a waterlogged slab leaves 0.389, 0.061
	 * under the cut, and level-6 flowing water stands 0.222 high at most (Story
	 * 7.17's Package W2).
	 */
	private static final double AFLOAT_DEPTH = 0.45;

	/**
	 * Whether the body floats in the water: off the ground, its feet in a wet cell,
	 * and the water's top {@link #AFLOAT_DEPTH} or more above its feet. The read
	 * holds at any depth from there up, a submerged body with it: it says the water
	 * carries the body, not that the body rides the surface. A floating body is one
	 * the gates of {@link #reached}, {@link #arrived} and {@link #searchIfMoved}
	 * may read as landed, and the one that arms the bank exit beside a surface swim
	 * does not reach (Story 7.17's Package W2).
	 */
	private boolean afloat(Location location) {
		var world = location.getWorld();
		if (world == null || body.isOnGround()) {
			return false;
		}
		if (!clearance.water(world, location.getBlockX(), location.getBlockY(), location.getBlockZ())) {
			return false;
		}
		return waterTop(location) - location.getY() >= AFLOAT_DEPTH;
	}

	/**
	 * Whether the cell of point {@code i} holds water: the point-read of
	 * {@link #afloatAt}, the wet point W2's float stands a path on, and the plan
	 * Story 7.17's Package W3b reads the driven stretch for.
	 */
	private boolean wetPoint(int i) {
		return clearance.water(track.world(), track.xs()[i], track.ys()[i], track.zs()[i]);
	}

	/**
	 * Whether the body floats in the water of point {@code i}'s cell: the ground
	 * the point stands on with its own surface (Story 7.17's Package W2).
	 */
	private boolean afloatAt(int i, Location location) {
		return afloat(location) && wetPoint(i);
	}

	/**
	 * The height to which water stands around the body: the top of the wettest cell
	 * from its feet block up to its eye block, the feet block itself if dry (see
	 * {@link #swimsUp}). NaN when the body has no world to read.
	 */
	private double waterTop(Location location) {
		var world = location.getWorld();
		var eye = body.getEyeLocation();
		if (world == null || eye.getWorld() == null) {
			return Double.NaN;
		}
		int x = location.getBlockX();
		int z = location.getBlockZ();
		double top = location.getBlockY();
		for (int y = location.getBlockY(); y <= eye.getBlockY(); y++) {
			if (clearance.water(world, x, y, z)) {
				top = Math.max(top, fluidTop(world, x, y, z));
			}
		}
		return top;
	}

	/**
	 * The height to which the water in the wet cell at that position stands: a cell
	 * another wet cell crowns is filled to its top; flowing water of level 1..7 to
	 * (8 - level) / 9 of its own; a source, a plant, a bubble column and a
	 * waterlogged block to 8 / 9; falling water, which has a level of 8 or above,
	 * to the full cell.
	 */
	private double fluidTop(World world, int x, int y, int z) {
		if (clearance.water(world, x, y + 1, z)) {
			return y + 1.0;
		}
		int level = clearance.waterLevel(world, x, y, z);
		if (level >= 8) {
			return y + 1.0;
		}
		return y + (8 - level) / 9.0;
	}

	/**
	 * Drives one tick of the bank exit of Story 7.17's Package W0b. Against a bank
	 * wall it cannot climb (see {@link #armExit}) a swimming body first dips: it
	 * releases W0's held jump, keeps the forward key, and sinks to
	 * {@link SwimReach#EXIT_DIP} under the bank's top, or onto the floor under the
	 * wall if the floor stops it sooner. Then it rises: forward, jump and the
	 * sprint the body can give, held into the face until the wall kick
	 * {@link SwimReach#STEP_KICK} describes stands it on the bank. A rise that
	 * fails to sustain its climb for {@link #EXIT_RISE_STALL} ticks is a failed
	 * try, and {@link SwimReach#EXIT_TRIES} failed tries end the walk STUCK; the
	 * whole manoeuvre, dips and rises together, may not outlast {@link #EXIT_TICKS}
	 * armed ticks, which ends it STUCK on its own. Once armed the exit is held
	 * through its phases - the final breach carries the feet out of the water,
	 * where no swim rule would see it - and hands the walk back when the cursor
	 * passes the bank point, the body leaves the state that armed it (stood on
	 * ground the water does not cover, or set to a climb the walk would rather
	 * take), or the body stands past {@link #OFF_PATH_DISTANCE} from its own track,
	 * flung off into water elsewhere: that exit disarms as the hand-back does and
	 * the tick falls through to the stray's re-search (Story 7.17's Package W3,
	 * review W3). A body whose breath runs out mid-dip skips the rest of the sink
	 * and rises on that tick (Story 7.17's Package W3, see {@link #breathless()}),
	 * and the rise it begins is no failed try; the manoeuvre keeps its own bounds -
	 * {@link #EXIT_TICKS} armed ticks, {@link SwimReach#EXIT_TRIES} failed rises -
	 * whatever the meter says.
	 */
	private Exit exitDrive(Location location, boolean onGround, Climb climb) {
		if (exitBank < 0) {
			if (!armExit(location, climb)) {
				return Exit.NONE;
			}
		} else if (cursor > exitBank || climb != Climb.NONE || onGround && !swimsUp(location)
				|| distanceToTrack(location) > OFF_PATH_DISTANCE) {
			// The body reached the bank point, found a climb, stands where no
			// swim rule would have armed this, or stands further from its track than
			// OFF_PATH_DISTANCE: water flung across the room is not the bank this exit
			// was armed at, and the tick falls through to the stray's re-search rather
			// than drowning on the old wall (Story 7.17's Package W3, review W3). A
			// body stood on a floor under water swimsUp-deep keeps the exit: the arm of
			// Story 7.17's Package W2 reads the float too, but this test asks the
			// swim alone, and the float's own state has no ground to stand on.
			exitBank = -1;
			return Exit.NONE;
		}
		if (++exitTicks > EXIT_TICKS) {
			// Half a breath spent at one wall: no bank is worth the drown.
			exitBank = -1;
			return Exit.STUCK;
		}
		int bank = exitBank;
		double feet = location.getY();
		if (exitRising) {
			if (feet > exitBest + EXIT_RISE_GAIN) {
				exitBest = feet;
				exitStall = 0;
			} else {
				exitStall++;
			}
			if (exitStall < EXIT_RISE_STALL) {
				exitKeys(bank, location, true);
				return Exit.KEYS;
			}
			if (++exitTries >= SwimReach.EXIT_TRIES) {
				exitBank = -1;
				return Exit.STUCK;
			}
			// The rise failed: this tick dips again.
			exitRising = false;
		} else if (breathless() || feet <= track.ys()[bank] - SwimReach.EXIT_DIP || onGround) {
			// The dip has depth under the bank's top, the floor stopped it under the gate
			// a kick needs, or the breath ran out before any of that (Story 7.17's Package
			// W3): the rise starts on this tick. A dip cut short this way is no failed try
			// - the rise begins with its stall and its best read fresh.
			exitRising = true;
			exitBest = feet;
			exitStall = 0;
		}
		exitKeys(bank, location, exitRising);
		return Exit.KEYS;
	}

	/**
	 * Whether the dip-and-rise starts this tick (Story 7.17's Package W0b): the
	 * walk drives normally (no climb, no gap flown from the cursor), the body swims
	 * under the water's surface or floats on it (Story 7.17's Package W2), and the
	 * point it walks to - or the one after - is a bank (see {@link #isBank}). The
	 * manoeuvre's tick bound counts from here; its one reset since is
	 * {@link #adopt}.
	 */
	private boolean armExit(Location location, Climb climb) {
		if (climb != Climb.NONE || track.isGap(cursor) || !(swimsUp(location) || afloat(location))) {
			// Story 7.17's Package W2: a body riding a shallow bob fails swimsUp at
			// every phase of it, and at the sprinted pace too: floating is the
			// state the bank dip starts from as much as swimming under it is.
			return false;
		}
		double surface = waterTop(location);
		for (int bank = cursor; bank <= cursor + 1 && bank < track.size(); bank++) {
			if (isBank(bank, surface, location)) {
				exitBank = bank;
				exitRising = false;
				exitTicks = 0;
				exitTries = 0;
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether point {@code bank} is the wall the swimmer dips at: no hop's, aim's,
	 * climb's, parkour's or sneak's point, its feet block above the water's own
	 * surface, on a floor the read {@link Clearance#read} gives, with the body's
	 * box pressed against one face of the column: within {@link #BANK_CONTACT} of
	 * that face with its centre abreast of the cell on the other axis. A body
	 * grazing only the corner of the column, abreast of neither face, dips at
	 * nothing.
	 */
	private boolean isBank(int bank, double surface, Location location) {
		if (track.isGap(bank) || track.aimed()[bank] || track.climbs()[bank] || track.parkour()[bank]
				|| track.sneaks()[bank]) {
			return false;
		}
		if (track.ys()[bank] <= surface) {
			// Not a bank: the point stands at or under the water's own surface.
			return false;
		}
		var below = clearance.read(track.world(), track.xs()[bank], track.ys()[bank] - 1, track.zs()[bank]);
		if (below.kind() != Kind.FLOOR) {
			return false;
		}
		double half = BODY_HALF_WIDTH + BANK_CONTACT;
		double x = location.getX();
		double z = location.getZ();
		boolean abreastX = x >= track.xs()[bank] && x <= track.xs()[bank] + 1;
		boolean abreastZ = z >= track.zs()[bank] && z <= track.zs()[bank] + 1;
		boolean touchX = x + half >= track.xs()[bank] && x - half <= track.xs()[bank] + 1;
		boolean touchZ = z + half >= track.zs()[bank] && z - half <= track.zs()[bank] + 1;
		return abreastX && touchZ || abreastZ && touchX;
	}

	/**
	 * Writes one tick of the exit's keys: aimed at the bank cell's centre with
	 * forward held - the dip presses the box into the face as it sinks, the rise
	 * kicks up it - the jump and the sprint only on the rise. The sprint is held on
	 * every rise the body can give one, whatever the pace: no walked bot stood on
	 * any bank from the water in the M1b rows, and the burst is what the climb rode
	 * (see {@link SwimReach#BANK_RISE_MAX}).
	 */
	private void exitKeys(int bank, Location location, boolean rising) {
		double dx = track.xs()[bank] + 0.5 - location.getX();
		double dz = track.zs()[bank] + 0.5 - location.getZ();
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f;
		writeMovement(yaw, true, rising, rising && body.canSprint(), false, false);
		// Look along the face: to the bank's centre, and up its wall.
		double dy = track.ys()[bank] - location.getY();
		double horizontal = Math.hypot(dx, dz);
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(horizontal, 1e-6))) + 0f;
		controls.setLook(yaw, Math.clamp(pitch, -90f, 90f));
	}

	/**
	 * Writes the keys of this tick. {@code backward} is the counter-move of a hop
	 * braking for a leaf's plate (see {@link #brakeOnPlate}); every other driving
	 * sends it false, as the walk never walks backwards to a point.
	 */
	private void writeMovement(Float heading, boolean forward, boolean jump, boolean sprint, boolean sneak,
			boolean backward) {
		controls.setHeading(heading);
		controls.setForward(forward);
		controls.setBackward(backward);
		controls.setLeft(false);
		controls.setRight(false);
		controls.setJump(jump);
		controls.setSneak(sneak);
		controls.setSprint(sprint);
	}

	private void neutral() {
		writeMovement(null, false, false, false, false, false);
	}

	private WalkStatus finish(WalkStatus end) {
		neutral();
		status = end;
		return end;
	}
}
