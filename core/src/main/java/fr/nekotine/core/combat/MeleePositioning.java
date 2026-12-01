package fr.nekotine.core.combat;

import java.util.Objects;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;

/**
 * How a {@link MeleeController} places its body against its target: turns the
 * body's and the target's state into the goal its walker walks to, each engaged
 * tick.
 *
 * <p>
 * Implementations are called on the main thread, with valid arguments: a target
 * in the body's world and a finite, non-negative standoff. The library ships
 * {@link #closeIn()} and {@link #cutRetreat(Location)}; other policies (keep
 * distance, strafe) can be written the same way.
 */
@FunctionalInterface
public interface MeleePositioning {

	/**
	 * @param self
	 *            where the body stands
	 * @param target
	 *            the engaged target
	 * @param standoff
	 *            how far from the target the caller wants the body, in blocks; 0 =
	 *            as close as possible
	 * @return the goal for the body's walker, in the target's world
	 */
	Location goal(Location self, LivingEntity target, double standoff);

	/**
	 * Straight at the target: the goal is on the line from the target to the body,
	 * {@code standoff} blocks from the target (the target's position with a
	 * standoff of 0, or when the body stands on it).
	 *
	 * <p>
	 * Its {@link #goal} throws {@link IllegalArgumentException} if {@code self} or
	 * {@code target} is {@code null}, or {@code standoff} is negative or not
	 * finite.
	 */
	static MeleePositioning closeIn() {
		return (self, target, standoff) -> {
			check(self, target, standoff);
			var at = target.getLocation();
			return along(at, self, standoff);
		};
	}

	/**
	 * Between the target and the point it retreats to: the goal is on the line from
	 * the target to {@code retreat}, {@code max(standoff, 1)} blocks from the
	 * target, or at {@code retreat} when that is closer to the target.
	 *
	 * <p>
	 * Its {@link #goal} throws {@link IllegalArgumentException} if {@code self} or
	 * {@code target} is {@code null}, {@code standoff} is negative or not finite,
	 * or the target is in another world than {@code retreat}.
	 *
	 * @param retreat
	 *            the point the target retreats to
	 * @throws IllegalArgumentException
	 *             if {@code retreat} is {@code null}
	 */
	static MeleePositioning cutRetreat(Location retreat) {
		if (retreat == null) {
			throw new IllegalArgumentException("retreat is null");
		}
		var point = retreat.clone();
		return (self, target, standoff) -> {
			check(self, target, standoff);
			var at = target.getLocation();
			if (!Objects.equals(point.getWorld(), at.getWorld())) {
				throw new IllegalArgumentException("the retreat point is in another world than the target");
			}
			double distance = Math.max(standoff, 1);
			if (Math.sqrt(squared(at, point)) <= distance) {
				return point.clone();
			}
			return along(at, point, distance);
		};
	}

	private static void check(Location self, LivingEntity target, double standoff) {
		if (self == null || target == null) {
			throw new IllegalArgumentException("self and target must not be null");
		}
		if (!Double.isFinite(standoff) || standoff < 0) {
			throw new IllegalArgumentException("standoff must be finite and non-negative, got " + standoff);
		}
	}

	private static double squared(Location a, Location b) {
		double dx = b.getX() - a.getX();
		double dy = b.getY() - a.getY();
		double dz = b.getZ() - a.getZ();
		return dx * dx + dy * dy + dz * dz;
	}

	/**
	 * @return the point {@code distance} blocks from {@code from} toward
	 *         {@code toward}, in {@code from}'s world; {@code from} itself when the
	 *         two coincide or {@code distance} is 0
	 */
	private static Location along(Location from, Location toward, double distance) {
		var goal = new Location(from.getWorld(), from.getX(), from.getY(), from.getZ());
		double dx = toward.getX() - from.getX();
		double dy = toward.getY() - from.getY();
		double dz = toward.getZ() - from.getZ();
		double length = Math.sqrt(squared(from, toward));
		if (distance == 0 || length < 1e-9) {
			return goal;
		}
		double scale = distance / length;
		return goal.add(dx * scale, dy * scale, dz * scale);
	}
}
