package fr.nekotine.core.bot.internal;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.papermc.paper.util.IntervalledCounter;
import java.lang.reflect.Field;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.world.phys.Vec3;

/**
 * The bot's server-side connection. {@link #send} may run on any thread: it
 * only records what the bot must answer or adopt (latest teleport id,
 * keep-alive ids, latest held slot, a respawn, the velocity the server gives
 * the bot's own entity) in thread-safe fields; the bot answers from its tick,
 * on the main thread.
 */
final class BotConnection extends Connection {

	static final int NO_TELEPORT = -1;

	static final int NO_SLOT = -1;

	private final AtomicInteger pendingTeleportId = new AtomicInteger(NO_TELEPORT);

	private final Queue<Long> pendingKeepAlives = new ConcurrentLinkedQueue<>();

	private final AtomicInteger pendingHeldSlot = new AtomicInteger(NO_SLOT);

	private final AtomicBoolean pendingRespawn = new AtomicBoolean();

	/** The bot's own entity id, set once its player exists. */
	private volatile int ownEntityId = Integer.MIN_VALUE;

	/** Guards {@link #pendingMotion} and {@link #pendingPush}. */
	private final Object motionLock = new Object();

	/** The latest velocity the server set on the bot's entity, or {@code null}. */
	private Vec3 pendingMotion;

	/** Explosion knockback received since, added on top. */
	private Vec3 pendingPush = Vec3.ZERO;

	/**
	 * Paper's packet limiter counter, or {@code null} if this Paper build has none
	 * by that name and type. The limiter counts packets per wall-clock second and
	 * kicks past its limit (500/s by default); a bot sends its packets each tick,
	 * so a server ticking well above 20 TPS (a test run, catching up after lag)
	 * would kick its bots.
	 */
	private static final Field PACKET_COUNTER_FIELD = packetCounterField();

	/** Null too when Paper's configuration turns the limiter off. */
	private final IntervalledCounter packetCounter;

	BotConnection() {
		super(PacketFlow.SERVERBOUND);
		try {
			packetCounter = PACKET_COUNTER_FIELD == null ? null : (IntervalledCounter) PACKET_COUNTER_FIELD.get(this);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException("could not exempt a bot from Paper's packet limiter", e);
		}
	}

	@Override
	protected void channelRead0(ChannelHandlerContext context, Packet<?> packet) {
		if (packetCounter != null) {
			// Takes back the one Paper is about to count: the field is final, so the
			// counter cannot be removed. Per-packet limits still apply.
			packetCounter.updateAndAdd(-1);
		}
		super.channelRead0(context, packet);
	}

	@Override
	public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
		record(packet);
		super.send(packet, listener, flush);
	}

	private void record(Packet<?> packet) {
		switch (packet) {
			case ClientboundPlayerPositionPacket position -> {
				// The client lands on the teleport target with no velocity: what came
				// before is gone.
				synchronized (motionLock) {
					pendingMotion = null;
					pendingPush = Vec3.ZERO;
				}
				pendingTeleportId.set(position.id());
			}
			case ClientboundSetEntityMotionPacket motion when motion.id() == ownEntityId -> {
				synchronized (motionLock) {
					pendingMotion = motion.movement();
					pendingPush = Vec3.ZERO;
				}
			}
			case ClientboundExplodePacket explosion when explosion.playerKnockback().isPresent() -> {
				synchronized (motionLock) {
					pendingPush = pendingPush.add(explosion.playerKnockback().get());
				}
			}
			case ClientboundKeepAlivePacket keepAlive -> pendingKeepAlives.add(keepAlive.getId());
			case ClientboundSetHeldSlotPacket heldSlot -> pendingHeldSlot.set(heldSlot.slot());
			case ClientboundRespawnPacket _ -> pendingRespawn.set(true);
			case BundlePacket<?> bundle -> {
				for (Packet<?> sub : bundle.subPackets()) {
					record(sub);
				}
			}
			default -> {
			}
		}
	}

	/** Also the self-test's check: the bytecode does not show this access. */
	static Field packetCounterField() {
		try {
			var field = Connection.class.getDeclaredField("allPacketCounts");
			if (field.getType() != IntervalledCounter.class) {
				return null;
			}
			field.setAccessible(true);
			return field;
		} catch (NoSuchFieldException e) {
			return null;
		}
	}

	/**
	 * @return the latest teleport id sent since the last call, or
	 *         {@link #NO_TELEPORT}.
	 */
	int takeTeleportId() {
		return pendingTeleportId.getAndSet(NO_TELEPORT);
	}

	/** @return whether the server sent a teleport not taken yet. */
	boolean teleports() {
		return pendingTeleportId.get() != NO_TELEPORT;
	}

	/** @return the oldest unanswered keep-alive id, or {@code null}. */
	Long pollKeepAlive() {
		return pendingKeepAlives.poll();
	}

	/**
	 * @return the latest held slot the server set since the last call, or
	 *         {@link #NO_SLOT}.
	 */
	int takeHeldSlot() {
		return pendingHeldSlot.getAndSet(NO_SLOT);
	}

	/** Sets the bot's own entity id, whose motion packets the bot adopts. */
	void ownEntity(int id) {
		ownEntityId = id;
	}

	/**
	 * Takes the velocity the server gave the bot since the last call, as a client
	 * applies it: the latest entity motion replaces {@code current}, then the
	 * explosion knockback received after it is added.
	 *
	 * @return the client's new velocity, or {@code current} if nothing came
	 */
	Vec3 takeVelocity(Vec3 current) {
		synchronized (motionLock) {
			if (pendingMotion == null && pendingPush.equals(Vec3.ZERO)) {
				return current;
			}
			var velocity = (pendingMotion != null ? pendingMotion : current).add(pendingPush);
			pendingMotion = null;
			pendingPush = Vec3.ZERO;
			return velocity;
		}
	}

	/** @return whether the server sent a respawn since the last call. */
	boolean takeRespawn() {
		return pendingRespawn.getAndSet(false);
	}
}
