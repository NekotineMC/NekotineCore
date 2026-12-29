package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import fr.nekotine.core.navigation.physics.SwimReach;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 7.17 package W1: a {@link Body} that never overrides the water and air
 * reads reports dry and full air, so every existing fake and adapter keeps
 * compiling and answers as if water did not exist.
 */
class BodyDefaultsTest {

	/** A body that implements only the abstract methods: the reads dry answer. */
	private static final Body PLAIN = new Body() {

		@Override
		public Location getLocation() {
			throw new UnsupportedOperationException();
		}

		@Override
		public Vector getVelocity() {
			throw new UnsupportedOperationException();
		}

		@Override
		public boolean isOnGround() {
			throw new UnsupportedOperationException();
		}

		@Override
		public float getLookYaw() {
			throw new UnsupportedOperationException();
		}

		@Override
		public float getLookPitch() {
			throw new UnsupportedOperationException();
		}

		@Override
		public Location getEyeLocation() {
			throw new UnsupportedOperationException();
		}

		@Override
		public double getEntityReach() {
			throw new UnsupportedOperationException();
		}

		@Override
		public float getAttackCooldown() {
			throw new UnsupportedOperationException();
		}

		@Override
		public boolean hasLineOfSight(Entity entity) {
			throw new UnsupportedOperationException();
		}

		@Override
		public boolean canSprint() {
			throw new UnsupportedOperationException();
		}

		@Override
		public double getStepHeight() {
			throw new UnsupportedOperationException();
		}

		@Override
		public BodyControls controls(ControlPriority priority) {
			throw new UnsupportedOperationException();
		}
	};

	@Test
	void waterReadsDefaultToDry() {
		assertFalse(PLAIN.isInWater());
		assertFalse(PLAIN.isUnderWater());
	}

	@Test
	void airReadsDefaultToFull() {
		assertEquals(SwimReach.AIR_MAX, PLAIN.getRemainingAir());
		assertEquals(SwimReach.AIR_MAX, PLAIN.getMaximumAir());
	}

	@Test
	void sizeAndGravityDefaultToANormalPlayers() {
		assertEquals(1, PLAIN.getScale());
		assertEquals(0.08, PLAIN.getGravity());
	}
}
