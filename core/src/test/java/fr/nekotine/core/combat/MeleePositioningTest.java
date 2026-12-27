package fr.nekotine.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.junit.jupiter.api.Test;

/** Story 6.1: the geometry of the shipped melee positioning policies. */
class MeleePositioningTest {

	private static final double EPSILON = 1e-9;

	private final World world = world("w");

	private static World world(String name) {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getName", "toString" -> name;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	/** A living entity that only knows where it stands. */
	private static LivingEntity entityAt(Location location) {
		return (LivingEntity) Proxy.newProxyInstance(LivingEntity.class.getClassLoader(),
				new Class<?>[]{LivingEntity.class}, (proxy, method, args) -> switch (method.getName()) {
					case "getLocation" -> location.clone();
					case "getWorld" -> location.getWorld();
					case "toString" -> "entity" + location;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	private Location at(double x, double y, double z) {
		return new Location(world, x, y, z);
	}

	private static void assertAt(double x, double y, double z, Location actual) {
		assertEquals(x, actual.getX(), EPSILON, "x of " + actual);
		assertEquals(y, actual.getY(), EPSILON, "y of " + actual);
		assertEquals(z, actual.getZ(), EPSILON, "z of " + actual);
	}

	@Test
	void closeInWithNoStandoffIsTheTargetsPosition() {
		var goal = MeleePositioning.closeIn().goal(at(5, 64, 0), entityAt(at(0, 64, 0)), 0);
		assertAt(0, 64, 0, goal);
		assertSame(world, goal.getWorld());
	}

	@Test
	void closeInStandsOffOnTheLineFromTheTargetToTheBody() {
		assertAt(2, 64, 0, MeleePositioning.closeIn().goal(at(5, 64, 0), entityAt(at(0, 64, 0)), 2));
		assertAt(1.8, 64, 2.4, MeleePositioning.closeIn().goal(at(3, 64, 4), entityAt(at(0, 64, 0)), 3));
		// Beyond the body: still on the line, standoff from the target.
		assertAt(0, 64, -4, MeleePositioning.closeIn().goal(at(0, 64, -1), entityAt(at(0, 64, 0)), 4));
	}

	@Test
	void closeInOnTheTargetIsTheTargetsPosition() {
		assertAt(1, 64, 1, MeleePositioning.closeIn().goal(at(1, 64, 1), entityAt(at(1, 64, 1)), 2));
	}

	@Test
	void cutRetreatStandsOnTheLineToTheRetreat() {
		var cut = MeleePositioning.cutRetreat(at(0, 64, 20));
		// At least 1 block from the target, even with no standoff.
		assertAt(0, 64, 1, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 0)), 0));
		assertAt(0, 64, 1, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 0)), 0.5));
		assertAt(0, 64, 3, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 0)), 3));
		assertAt(6, 64, 8, MeleePositioning.cutRetreat(at(12, 64, 16)).goal(at(0, 64, 0), entityAt(at(0, 64, 0)), 10));
	}

	@Test
	void cutRetreatIsTheRetreatPointWhenItIsCloser() {
		var cut = MeleePositioning.cutRetreat(at(0, 64, 20));
		assertAt(0, 64, 20, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 19.5)), 0));
		assertAt(0, 64, 20, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 18)), 2));
		assertAt(0, 64, 20, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 20)), 0));
	}

	@Test
	void theRetreatPointIsCopied() {
		var retreat = at(0, 64, 20);
		var cut = MeleePositioning.cutRetreat(retreat);
		retreat.setZ(-20);
		assertAt(0, 64, 1, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 0)), 0));
		var goal = cut.goal(at(5, 64, 5), entityAt(at(0, 64, 20)), 0);
		goal.setZ(100);
		assertAt(0, 64, 20, cut.goal(at(5, 64, 5), entityAt(at(0, 64, 20)), 0));
	}

	@Test
	void badArgumentsAreRejected() {
		var target = entityAt(at(0, 64, 0));
		var self = at(1, 64, 0);
		assertThrows(IllegalArgumentException.class, () -> MeleePositioning.cutRetreat(null));
		for (var policy : new MeleePositioning[]{MeleePositioning.closeIn(),
				MeleePositioning.cutRetreat(at(0, 64, 20))}) {
			assertThrows(IllegalArgumentException.class, () -> policy.goal(null, target, 0));
			assertThrows(IllegalArgumentException.class, () -> policy.goal(self, null, 0));
			assertThrows(IllegalArgumentException.class, () -> policy.goal(self, target, -0.1));
			assertThrows(IllegalArgumentException.class, () -> policy.goal(self, target, Double.NaN));
			assertThrows(IllegalArgumentException.class, () -> policy.goal(self, target, Double.POSITIVE_INFINITY));
		}
		var elsewhere = MeleePositioning.cutRetreat(new Location(world("other"), 0, 64, 20));
		assertThrows(IllegalArgumentException.class, () -> elsewhere.goal(self, target, 0));
	}
}
