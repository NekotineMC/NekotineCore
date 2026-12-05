package fr.nekotine.core.combat;

import fr.nekotine.core.navigation.Body;
import fr.nekotine.core.navigation.BodyControls;
import fr.nekotine.core.navigation.ControlPriority;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathFinder;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;

/**
 * Fights one target at melee range with a {@link Body}: aims at it, attacks it
 * when the attack is ready and the target is within reach and in sight, and
 * moves the body's walker toward the goal its {@link MeleePositioning} gives.
 *
 * <h2>Tick</h2>
 *
 * <p>
 * The controller has no listener or task of its own: its caller calls
 * {@link #tick()} once per body tick, from the body's tick event (for a bot,
 * {@code BotTickEvent}), then ticks the walker itself; the controller never
 * ticks the walker. It writes at {@link ControlPriority#MELEE}: each engaged
 * tick, the aim group (a look at the centre of the target's bounding box) and,
 * when it attacks, the hands group (one {@link BodyControls#attack}). It never
 * writes movement keys: it moves the body only through
 * {@link PathWalker#walkTo}, whose movement and look still apply where the
 * controller writes nothing. A {@link ControlPriority#BRAIN} write to the aim
 * or hands group the same tick wins over the controller's.
 *
 * <h2>Attack</h2>
 *
 * <p>
 * An engaged tick attacks only when the target is in the body's world, the
 * body's attack cooldown is ready ({@link Body#getAttackCooldown()} at 1), the
 * target's bounding box is within {@link Body#getEntityReach()} minus
 * {@value #REACH_MARGIN} block of the body's eye (the margin covers both
 * bodies' moves before the server checks the hit), and the body sees the
 * target. The cooldown is read from the server each tick, never inferred from
 * the controller's own attacks. The caller picks the weapon (the hotbar slot);
 * the controller never blocks, shoots or aims for critical hits.
 *
 * <h2>Pace</h2>
 *
 * <p>
 * {@link #setPace} picks how fast the body closes in, {@link Pace#WALK} by
 * default. Each engaged tick sets that pace on the walker
 * ({@link PathWalker#setPace}) before moving its goal; the walker keeps it
 * after {@link #disengage()}, until its caller sets another.
 *
 * <h2>Disengage</h2>
 *
 * <p>
 * {@link #disengage()}, or a target that dies, becomes invalid (e.g. a player
 * quits) or leaves the body's world, stops the walker; from the next tick the
 * controller writes nothing, so the walker's look applies again once it walks.
 * The walker re-searches only when the goal moves (see {@link PathWalker}):
 * once it arrived or got stuck, the controller restarts it after the goal moved
 * {@value PathWalker#RESEARCH_DISTANCE} block or more from the last goal it
 * gave. A walker {@link WalkStatus#STUCK stuck} for {@value #RETRY_TICKS} ticks
 * in a row while the target is out of reach also restarts, with a new search
 * from where the body stands, even if the goal did not move; the count starts
 * again at each restart, {@link #engage} and {@link #disengage}. Reach is
 * distance only: a body stuck within reach of a target it cannot see does not
 * restart. A goal that stays unreachable is searched again every
 * {@value #RETRY_TICKS} ticks or so, for as long as the fight lasts.
 *
 * <p>
 * Main thread only: every method but the getters throws
 * {@link IllegalStateException} off it. Exceptions thrown while ticking (by the
 * body, the walker, the finder or the positioning) propagate to the caller.
 */
public final class MeleeController {

	/**
	 * How far inside the body's reach the target's box must be to attack, in
	 * blocks.
	 */
	public static final double REACH_MARGIN = 0.5;

	/**
	 * Ticks in a row a walker stays {@link WalkStatus#STUCK}, with the target out
	 * of reach, before the controller restarts it on the same goal.
	 */
	public static final int RETRY_TICKS = 20;

	private final Body body;

	private final BodyControls controls;

	private final PathWalker walker;

	private final PathFinder finder;

	private final PathRule rule;

	private final BooleanSupplier mainThread;

	private LivingEntity target;

	private double standoff;

	private MeleePositioning positioning = MeleePositioning.closeIn();

	private Pace pace = Pace.WALK;

	/** The last goal given to the walker, or {@code null} since engaging. */
	private Location lastGoal;

	/** Ticks in a row the walker was stuck with the target out of reach. */
	private int stuckTicks;

	/**
	 * @param body
	 *            the body to fight with
	 * @param walker
	 *            the body's walker, ticked by the caller
	 * @param finder
	 *            the finder the walker searches with
	 * @param rule
	 *            the rule of those searches
	 * @throws IllegalArgumentException
	 *             if an argument is {@code null}
	 */
	public MeleeController(Body body, PathWalker walker, PathFinder finder, PathRule rule) {
		this(body, walker, finder, rule, Bukkit::isPrimaryThread);
	}

	MeleeController(Body body, PathWalker walker, PathFinder finder, PathRule rule, BooleanSupplier mainThread) {
		if (body == null || walker == null || finder == null || rule == null) {
			throw new IllegalArgumentException("body, walker, finder and rule must not be null");
		}
		this.body = body;
		this.walker = walker;
		this.finder = finder;
		this.rule = rule;
		this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
		this.controls = body.controls(ControlPriority.MELEE);
	}

	/**
	 * Fights {@code target} from the next {@link #tick()}, instead of any target it
	 * had.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code target} is {@code null}
	 */
	public void engage(LivingEntity target) {
		requireMainThread();
		if (target == null) {
			throw new IllegalArgumentException("target is null");
		}
		this.target = target;
		lastGoal = null;
		stuckTicks = 0;
	}

	/**
	 * Stops fighting: stops the walker if engaged; from the next tick the
	 * controller writes nothing. Does nothing if not engaged.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 */
	public void disengage() {
		requireMainThread();
		if (target == null) {
			return;
		}
		target = null;
		lastGoal = null;
		stuckTicks = 0;
		walker.stop();
	}

	/** @return whether the controller has a target */
	public boolean isEngaged() {
		return target != null;
	}

	/** @return the engaged target, or {@code null} */
	public LivingEntity getTarget() {
		return target;
	}

	/**
	 * Sets how far from the target the positioning places the body, from the next
	 * tick; 0 (the default) is as close as possible.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code standoff} is negative or not finite
	 */
	public void setStandoff(double standoff) {
		requireMainThread();
		if (!Double.isFinite(standoff) || standoff < 0) {
			throw new IllegalArgumentException("standoff must be finite and non-negative, got " + standoff);
		}
		this.standoff = standoff;
	}

	/** @return the standoff, in blocks */
	public double getStandoff() {
		return standoff;
	}

	/**
	 * Sets the positioning policy, from the next tick;
	 * {@link MeleePositioning#closeIn()} by default.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 * @throws IllegalArgumentException
	 *             if {@code positioning} is {@code null}
	 */
	public void setPositioning(MeleePositioning positioning) {
		requireMainThread();
		if (positioning == null) {
			throw new IllegalArgumentException("positioning is null");
		}
		this.positioning = positioning;
	}

	/** @return the positioning policy */
	public MeleePositioning getPositioning() {
		return positioning;
	}

	/**
	 * Sets the pace the walker moves at, from the next engaged tick;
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
		this.pace = pace;
	}

	/** @return the pace */
	public Pace getPace() {
		return pace;
	}

	/**
	 * Fights for this tick; call it once per body tick, from the body's tick event,
	 * before ticking the walker. Disengages first if the target died, became
	 * invalid or left the body's world, then writes nothing this tick.
	 *
	 * @throws IllegalStateException
	 *             if not called on the main thread
	 */
	public void tick() {
		requireMainThread();
		if (target == null) {
			return;
		}
		var self = body.getLocation();
		if (target.isDead() || !target.isValid() || !Objects.equals(target.getWorld(), self.getWorld())) {
			disengage();
			return;
		}
		var eye = body.getEyeLocation();
		var box = target.getBoundingBox();
		aim(eye, box);
		boolean inReach = distance(eye, box) <= body.getEntityReach() - REACH_MARGIN;
		position(self, inReach);
		if (body.getAttackCooldown() >= 1 && inReach && body.hasLineOfSight(target)) {
			controls.attack(target);
		}
	}

	private void requireMainThread() {
		if (!mainThread.getAsBoolean()) {
			throw new IllegalStateException("MeleeController must be used on the main thread");
		}
	}

	/** Looks from the eye at the centre of the box. */
	private void aim(Location eye, BoundingBox box) {
		double dx = box.getCenterX() - eye.getX();
		double dy = box.getCenterY() - eye.getY();
		double dz = box.getCenterZ() - eye.getZ();
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		// + 0f turns -0.0 into 0.0.
		float yaw = horizontal > 1e-6 ? (float) Math.toDegrees(Math.atan2(-dx, dz)) + 0f : body.getLookYaw();
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(horizontal, 1e-6))) + 0f;
		controls.setLook(yaw, Math.clamp(pitch, -90f, 90f));
	}

	/**
	 * Sets the walker's pace and moves its goal; restarts a walker that stopped
	 * once the goal moved, or once it stayed stuck {@value #RETRY_TICKS} ticks with
	 * the target out of reach.
	 */
	private void position(Location self, boolean inReach) {
		var goal = positioning.goal(self, target, standoff);
		walker.setPace(pace);
		var status = walker.getStatus();
		stuckTicks = status == WalkStatus.STUCK && !inReach ? stuckTicks + 1 : 0;
		if (status == WalkStatus.WALKING || lastGoal == null || stuckTicks >= RETRY_TICKS
				|| squared(goal, lastGoal) >= PathWalker.RESEARCH_DISTANCE * PathWalker.RESEARCH_DISTANCE) {
			walker.walkTo(goal, finder, rule);
			lastGoal = goal.clone();
			stuckTicks = 0;
		}
	}

	private static double squared(Location a, Location b) {
		double dx = a.getX() - b.getX();
		double dy = a.getY() - b.getY();
		double dz = a.getZ() - b.getZ();
		return dx * dx + dy * dy + dz * dz;
	}

	/** @return the distance from {@code eye} to the closest point of {@code box} */
	private static double distance(Location eye, BoundingBox box) {
		double dx = Math.max(Math.max(box.getMinX() - eye.getX(), 0), eye.getX() - box.getMaxX());
		double dy = Math.max(Math.max(box.getMinY() - eye.getY(), 0), eye.getY() - box.getMaxY());
		double dz = Math.max(Math.max(box.getMinZ() - eye.getZ(), 0), eye.getZ() - box.getMaxZ());
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}
}
