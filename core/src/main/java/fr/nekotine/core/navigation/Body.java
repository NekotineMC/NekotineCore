package fr.nekotine.core.navigation;

import fr.nekotine.core.navigation.physics.SwimReach;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * A body navigation strategies (walkers, melee controllers, brains) drive,
 * whatever it is (a bot, later a mob): world-space reads and
 * {@link BodyControls} per {@link ControlPriority}.
 *
 * <h2>Tick</h2>
 *
 * <p>
 * A body ticks once per server tick and fires its own tick event (for a bot,
 * {@code BotTickEvent}). Strategies run only inside that event, never from
 * their own tick listener: controls written in it apply that same tick; written
 * anywhere else, they apply at the body's next tick.
 *
 * <h2>Priority</h2>
 *
 * <p>
 * Any writer may write any group. Per control group (movement, aim, hands) and
 * per tick, the highest {@link ControlPriority} that wrote anything in that
 * group wins: only its writes in that group apply, in call order; lower writes
 * in that group are dropped. A movement write sets every key, so those the
 * winner leaves out are released; a tick with no write in a group leaves that
 * group as it is. No write fails for a priority reason: there is no claim,
 * release or ownership. A losing write is dropped without notice, so a strategy
 * that writes only on change can fall out of sync (e.g. its one release, lost
 * to a brain's movement write that tick, leaves the brain's keys held once the
 * brain stops writing): strategies should write their whole group state every
 * tick they drive that group. Writes to a body that no longer ticks (e.g. a
 * failed or removed bot) are dropped.
 *
 * <p>
 * Main thread only.
 */
public interface Body {

	/** @return a copy of the body's location, with its world. */
	Location getLocation();

	/**
	 * @return the body's velocity, in blocks per tick, world-space, as the body's
	 *         own movement produced it: an adapter may return a simulated velocity
	 *         (a bot returns its client velocity, which includes the knockback and
	 *         {@code setVelocity} the server sent it, see {@code Bot})
	 */
	Vector getVelocity();

	/** @return whether the body stands on the ground. */
	boolean isOnGround();

	/** @return the body's look yaw, in degrees (Minecraft convention). */
	float getLookYaw();

	/** @return the body's look pitch, in degrees (Minecraft convention). */
	float getLookPitch();

	/**
	 * @return a copy of the body's eye location, with its world, as
	 *         {@link LivingEntity#getEyeLocation()}
	 */
	Location getEyeLocation();

	/**
	 * @return how far from its eye the body reaches entities, in blocks: the value
	 *         of its {@link Attribute#ENTITY_INTERACTION_RANGE}
	 */
	double getEntityReach();

	/**
	 * @return the body's attack cooldown, from 0 (just attacked) to 1 (a full
	 *         strength attack is ready), as {@link HumanEntity#getAttackCooldown()}
	 *         reads it on the server
	 */
	float getAttackCooldown();

	/**
	 * @return whether the body sees {@code entity}, as
	 *         {@link LivingEntity#hasLineOfSight(Entity)}
	 */
	boolean hasLineOfSight(Entity entity);

	/**
	 * @return whether the body has what sprinting needs, as a vanilla client's food
	 *         rule reads it: more than 6 food, or flight allowed. Keys (forward,
	 *         sneak) are not part of it.
	 */
	boolean canSprint();

	/**
	 * @return how high the body walks up without jumping, in blocks: the value of
	 *         its {@link Attribute#STEP_HEIGHT} (0.6 for a vanilla player)
	 */
	double getStepHeight();

	/** A normal player's gravity, in blocks a tick, each tick. */
	double GRAVITY = 0.08;

	/**
	 * @return the body's size against a normal player's, which is 0.6 wide and 1.8
	 *         high: the value of its {@link Attribute#SCALE}. It may change at any
	 *         time. 1 unless overridden.
	 */
	default double getScale() {
		return 1;
	}

	/**
	 * @return what a tick in the air takes from the body's rise, in blocks a tick:
	 *         the value of its {@link Attribute#GRAVITY}. It may change at any
	 *         time. {@link #GRAVITY} unless overridden.
	 */
	default double getGravity() {
		return GRAVITY;
	}

	/**
	 * A vanilla body's whole breath, in ticks of air: the value
	 * {@link SwimReach#AIR_MAX} measures, stated here so the interface's own dry
	 * defaults do not hang on a measurement class that later packages re-pin.
	 *
	 * <p>
	 * An implementation whose body can get wet or hold its breath must override the
	 * four water and air reads below: the dry answer hides a real meter, so a
	 * breath guard would never see the air run out.
	 * </p>
	 */
	int FULL_AIR = 300;

	/**
	 * @return whether the body is in water, as the server's own flag reads it:
	 *         {@link Entity#isInWater()}. A body that cannot be wet (a dry adapter,
	 *         a fake) reports {@code false}.
	 */
	default boolean isInWater() {
		return false;
	}

	/**
	 * @return whether the body's eyes are under the water's surface — the state in
	 *         which a vanilla body's air meter drains, up to a tick either way as
	 *         it crosses the surface — as {@link Entity#isUnderWater()}, which the
	 *         Paper API documents only as "underwater". A body that cannot submerge
	 *         reports {@code false}.
	 */
	default boolean isUnderWater() {
		return false;
	}

	/**
	 * @return the body's remaining air, in ticks, as
	 *         {@link LivingEntity#getRemainingAir()}. A body with no breath to run
	 *         out reports a full one: {@link #FULL_AIR}.
	 */
	default int getRemainingAir() {
		return FULL_AIR;
	}

	/**
	 * @return the body's maximum air, in ticks, as
	 *         {@link LivingEntity#getMaximumAir()}. A body with no breath reports
	 *         {@link #FULL_AIR}, the dry answer of {@link #getRemainingAir()}.
	 */
	default int getMaximumAir() {
		return FULL_AIR;
	}

	/**
	 * @return the writer of the body's controls at {@code priority}; the same
	 *         writer for every call with the same priority
	 */
	BodyControls controls(ControlPriority priority);
}
