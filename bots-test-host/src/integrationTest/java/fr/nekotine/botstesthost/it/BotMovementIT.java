package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.spawnLocation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import fr.nekotine.botstesthost.it.BotLifecycleIT.LogCapture;
import fr.nekotine.botstesthost.it.BotLifecycleIT.PlayerEvents;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.internal.BotBody;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import io.papermc.paper.event.player.PlayerFailMoveEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Pig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/**
 * Story 1.6: bots walk, look, jump, sneak and sprint through real packets, on a
 * stone platform built high above spawn. Story 7.1: a bot holding sprint
 * resends the sprint start after the server cleared its sprinting, while it
 * could sprint. Story 7.3: a press sends the sprint start only if the bot could
 * sprint.
 */
class BotMovementIT {

	private static final String NAME = "Bot_Mover";

	/** The platform's block layer: bots stand at {@code FLOOR_Y + 1}. */
	static final int FLOOR_Y = 199;

	private static final int RADIUS = 10;

	private static final double EPSILON = 0.01;

	/** The tests build from 182 up to 311. */
	private static final int LOWEST_Y = 176;
	private static final int HIGHEST_Y = 319;

	/** The last test {@link #structure} gave the area to. */
	private static String lastTest = "no test";

	/** Ticks a structure's chunks may take to start entity ticking. */
	private static final int CHUNK_LOAD_TICKS = 10_000;

	/**
	 * Stone blocks placed by a test, cleared afterwards. Its chunks hold a plugin
	 * ticket from creation to {@link #clear}: this world has no spawn chunks, and a
	 * bot's own chunks load at a rate counted in wall-clock time, so at a high tick
	 * rate nothing else keeps them entity ticking (entity physics, entity tracking,
	 * path searches) from the first tick on.
	 */
	static final class Structure {
		final World world;
		final int cx;
		final int cz;
		final List<Block> placed = new ArrayList<>();

		Structure(Location spawn) {
			world = spawn.getWorld();
			cx = spawn.getBlockX();
			cz = spawn.getBlockZ();
		}

		/** Runs {@code action} on each chunk the structure may reach. */
		private void forEachChunk(ChunkAction action) {
			for (int x = (cx - RADIUS - 1) >> 4; x <= (cx + RADIUS + 1) >> 4; x++) {
				for (int z = (cz - RADIUS - 1) >> 4; z <= (cz + RADIUS + 1) >> 4; z++) {
					action.run(x, z);
				}
			}
		}

		private boolean entityTicking() {
			var ticking = new boolean[]{true};
			forEachChunk((x, z) -> ticking[0] &= world.isChunkLoaded(x, z)
					&& world.getChunkAt(x, z).getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING);
			return ticking[0];
		}

		/** Fills a box of stone, bounds inclusive, relative to the centre column. */
		Structure fill(int dx1, int y1, int dz1, int dx2, int y2, int dz2) {
			for (int x = dx1; x <= dx2; x++) {
				for (int y = y1; y <= y2; y++) {
					for (int z = dz1; z <= dz2; z++) {
						var block = world.getBlockAt(cx + x, y, cz + z);
						block.setType(Material.STONE, false);
						placed.add(block);
					}
				}
			}
			return this;
		}

		Structure platform() {
			return fill(-RADIUS, FLOOR_Y, -RADIUS, RADIUS, FLOOR_Y, RADIUS);
		}

		/** @return the centre of the block column, at height {@code y}, facing +Z. */
		Location at(double y) {
			return new Location(world, cx + 0.5, y, cz + 0.5, 0, 0);
		}

		/**
		 * @return the blocks of its chunks that it did not place, and those it placed
		 *         that are gone
		 */
		List<Block> strangeBlocks() {
			var strange = new ArrayList<Block>();
			forEachChunk((x, z) -> {
				var chunk = world.getChunkAt(x, z);
				var blocks = chunk.getChunkSnapshot(false, false, false);
				for (int y = LOWEST_Y; y <= HIGHEST_Y; y++) {
					// Counted from the world's bottom, though the Javadoc says it is by height
					if (blocks.isSectionEmpty(y - world.getMinHeight() >> 4)) {
						continue;
					}
					for (int inX = 0; inX < 16; inX++) {
						for (int inZ = 0; inZ < 16; inZ++) {
							if (!blocks.getBlockType(inX, y, inZ).isAir()) {
								strange.add(chunk.getBlock(inX, y, inZ));
							}
						}
					}
				}
			});
			strange.removeAll(new HashSet<>(placed));
			placed.stream().distinct().filter(Block::isEmpty).forEach(strange::add);
			return strange;
		}

		private static List<String> named(List<Block> blocks) {
			return blocks.stream()
					.map(block -> block.getType() + " " + block.getX() + " " + block.getY() + " " + block.getZ())
					.toList();
		}

		/** Takes its blocks away, and keeps its chunks. */
		void wipe() {
			placed.forEach(block -> block.setType(Material.AIR, false));
			var left = placed.stream().distinct().filter(block -> !block.isEmpty()).toList();
			assertEquals(List.of(), named(left), "still there after the clean-up");
			placed.clear();
		}

		void clear() {
			try {
				wipe();
			} finally {
				forEachChunk((x, z) -> world.removePluginChunkTicket(x, z, PaperServer.plugin()));
			}
		}
	}

	@FunctionalInterface
	private interface ChunkAction {
		void run(int x, int z);
	}

	/** Bukkit events of one player; refuses its failed moves if asked. */
	public static final class MoveEvents implements Listener {
		final String name;
		final boolean refuse;
		final Queue<Location> moves = new ConcurrentLinkedQueue<>();
		final Queue<Boolean> sneaks = new ConcurrentLinkedQueue<>();
		final Queue<Boolean> sprints = new ConcurrentLinkedQueue<>();
		final Queue<PlayerFailMoveEvent.FailReason> fails = new ConcurrentLinkedQueue<>();
		final Queue<Location> jumps = new ConcurrentLinkedQueue<>();

		MoveEvents(String name, boolean refuse) {
			this.name = name;
			this.refuse = refuse;
		}

		MoveEvents(String name) {
			this(name, false);
		}

		@EventHandler
		public void onMove(PlayerMoveEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				moves.add(event.getTo());
			}
		}

		@EventHandler
		public void onJump(PlayerJumpEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				jumps.add(event.getTo());
			}
		}

		@EventHandler
		public void onSneak(PlayerToggleSneakEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				sneaks.add(event.isSneaking());
			}
		}

		@EventHandler
		public void onSprint(PlayerToggleSprintEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				sprints.add(event.isSprinting());
			}
		}

		@EventHandler(priority = EventPriority.LOW)
		public void onFailMove(PlayerFailMoveEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				fails.add(event.getFailReason());
				if (refuse) {
					event.setAllowed(false);
					event.setLogWarning(false);
				}
			}
		}
	}

	/**
	 * One received packet of the watched player; {@code action} is the player
	 * command's action, {@code null} for other packets.
	 */
	private record Seen(PacketType type, int tick, Action action) {
	}

	/** Records the input, player-command and move packets one player sends. */
	private static final class Packets extends PacketAdapter {
		final String name;
		final Queue<Seen> seen = new ConcurrentLinkedQueue<>();

		Packets(String name) {
			super(PaperServer.plugin(), PacketType.Play.Client.STEER_VEHICLE, PacketType.Play.Client.ENTITY_ACTION,
					PacketType.Play.Client.POSITION_LOOK);
			this.name = name;
		}

		@Override
		public void onPacketReceiving(PacketEvent event) {
			if (event.getPlayer().getName().equals(name)) {
				var action = event.getPacket().getHandle() instanceof ServerboundPlayerCommandPacket command
						? command.getAction()
						: null;
				seen.add(new Seen(event.getPacketType(), Bukkit.getCurrentTick(), action));
			}
		}

		List<Seen> of(PacketType type) {
			return seen.stream().filter(s -> s.type() == type).toList();
		}
	}

	/** Counts the tick events of one bot, running an optional hook. */
	public static final class Ticks extends BotDriver {
		final Bot bot;
		final AtomicInteger count = new AtomicInteger();
		volatile Runnable hook = () -> {
		};

		Ticks(Bot bot) {
			this.bot = bot;
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked == bot) {
				count.incrementAndGet();
				hook.run();
			}
		}
	}

	/**
	 * Fails if the test before left a block behind, and leaves it there.
	 *
	 * @return a structure at the spawn whose chunks entity tick, however long
	 *         loading them takes
	 */
	static Structure structure() throws Exception {
		var tests = BotMovementIT.class.getPackageName();
		var test = StackWalker.getInstance().walk(frames -> frames.filter(f -> f.getClassName().startsWith(tests))
				.reduce((inner, outer) -> outer).orElseThrow());
		var structure = new Structure(spawnLocation());
		PaperServer.onMain(() -> {
			// A vine spreads within seconds at 1000 TPS, onto blocks no test knows to clear
			structure.world.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
			structure.forEachChunk((x, z) -> structure.world.addPluginChunkTicket(x, z, PaperServer.plugin()));
			return null;
		});
		PaperServer.awaitUntil(structure::entityTicking, CHUNK_LOAD_TICKS);
		PaperServer.onMain(() -> {
			assertEquals(List.of(), Structure.named(structure.strangeBlocks()),
					"blocks left behind, by " + lastTest + " or since");
			lastTest = test.getClassName() + "." + test.getMethodName();
			return null;
		});
		return structure;
	}

	static void build(Structure structure) throws Exception {
		PaperServer.onMain(() -> {
			structure.platform();
			return null;
		});
	}

	static void clear(Structure structure) throws Exception {
		PaperServer.onMain(() -> {
			structure.clear();
			return null;
		});
	}

	private static Bot spawn(BotRoster roster, Location location) throws Exception {
		return PaperServer.onMain(() -> roster.spawn(NAME, location));
	}

	private static Location location(Bot bot) throws Exception {
		return PaperServer.onMain(() -> bot.player().getLocation());
	}

	private static void control(Runnable change) throws Exception {
		PaperServer.onMain(() -> {
			change.run();
			return null;
		});
	}

	/**
	 * Presses keys, then releases them {@code ticks} ticks later. The server thread
	 * counts them: the test's own thread may wake up many ticks late.
	 *
	 * @return what {@code release} returned
	 */
	static <T> T holdKeys(Runnable press, int ticks, Supplier<T> release) throws Exception {
		var released = new CompletableFuture<T>();
		control(() -> {
			press.run();
			Bukkit.getScheduler().runTaskLater(PaperServer.plugin(), () -> {
				try {
					released.complete(release.get());
				} catch (Throwable t) {
					released.completeExceptionally(t);
				}
			}, ticks);
		});
		return released.get(30, TimeUnit.SECONDS);
	}

	private static void holdForward(Bot bot, int ticks) throws Exception {
		holdKeys(() -> bot.setForward(true), ticks, () -> {
			bot.setForward(false);
			return null;
		});
	}

	private static void assertNoServerMoveWarnings(LogCapture logs) {
		var warnings = logs.lines.stream().filter(l -> l.contains("moved wrongly") || l.contains("moved too quickly"))
				.toList();
		assertEquals(List.of(), warnings, "the server complained about the bot's moves");
	}

	private static void assertOnGroundAt(Bot bot, double y) throws Exception {
		PaperServer.onMain(() -> {
			var location = bot.player().getLocation();
			assertTrue(Math.abs(location.getY() - y) < EPSILON, "expected the bot at y " + y + ", got " + location);
			assertTrue(bot.player().isOnGround(), "bot is not on ground at " + location);
			return null;
		});
	}

	@Test
	void walkMovesAlongHeading() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			holdForward(bot, 20);
			PaperServer.awaitTicks(10);
			var end = location(bot);
			assertTrue(end.getZ() - start.getZ() > 2, "bot did not walk along +Z: " + start + " -> " + end);
			assertTrue(Math.abs(end.getX() - start.getX()) < EPSILON, "bot drifted on X: " + start + " -> " + end);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertFalse(events.moves.isEmpty(), "no PlayerMoveEvent for the bot");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void headingSeparateFromLook() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			var walking = holdKeys(() -> {
				assertNull(bot.getHeading(), "heading does not follow the look by default");
				bot.setLook(0, 0);
				bot.setHeading(90f);
				bot.setForward(true);
			}, 16, () -> {
				var at = bot.player().getLocation();
				bot.setForward(false);
				return at;
			});
			PaperServer.awaitTicks(10);
			var end = location(bot);
			assertTrue(start.getX() - end.getX() > 2, "bot did not walk toward -X: " + start + " -> " + end);
			assertTrue(Math.abs(end.getZ() - start.getZ()) < EPSILON, "bot drifted on Z: " + start + " -> " + end);
			assertEquals(0f, walking.getYaw(), 0.001f, "the look yaw followed the heading while walking");
			assertEquals(0f, end.getYaw(), 0.001f, "the look yaw followed the heading");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void jumpStepsUpOneBlock() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			PaperServer.onMain(() -> structure.platform().fill(-RADIUS, FLOOR_Y + 1, 3, RADIUS, FLOOR_Y + 1, RADIUS));
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			holdKeys(() -> {
				bot.setForward(true);
				bot.setJump(true);
			}, 25, () -> {
				bot.setForward(false);
				bot.setJump(false);
				return null;
			});
			PaperServer.awaitTicks(20);
			var end = location(bot);
			assertTrue(end.getZ() > structure.cz + 3, "bot is not past the step: " + end);
			assertOnGroundAt(bot, FLOOR_Y + 2);
			assertFalse(events.jumps.isEmpty(), "no PlayerJumpEvent for the bot");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void walkOffLedgeLandsBelow() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			// A 3-block ledge whose edge is at z = cz + 2.
			PaperServer.onMain(() -> structure.platform().fill(-RADIUS, FLOOR_Y + 1, -RADIUS, RADIUS, FLOOR_Y + 3, 1));
			var bot = spawn(roster, structure.at(FLOOR_Y + 4));
			PaperServer.awaitTicks(10);
			assertOnGroundAt(bot, FLOOR_Y + 4);
			register(events);
			holdForward(bot, 15);
			PaperServer.awaitTicks(30);
			var end = location(bot);
			assertTrue(end.getZ() > structure.cz + 2, "bot did not leave the ledge: " + end);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			PaperServer.onMain(() -> {
				assertEquals(bot.player().getAttribute(Attribute.MAX_HEALTH).getValue(), bot.player().getHealth(),
						"the 3-block drop hurt the bot");
				return null;
			});
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void lookReachesServerAndDrivesMovement() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var spawnAt = structure.at(FLOOR_Y + 1);
			spawnAt.setYaw(45);
			spawnAt.setPitch(-20);
			var bot = spawn(roster, spawnAt);
			PaperServer.onMain(() -> {
				assertEquals(45f, bot.getLookYaw(), "look yaw is not the spawn yaw");
				assertEquals(-20f, bot.getLookPitch(), "look pitch is not the spawn pitch");
				return null;
			});
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			holdKeys(() -> {
				bot.setLook(90, 30);
				bot.setForward(true);
			}, 15, () -> {
				bot.setForward(false);
				return null;
			});
			PaperServer.awaitTicks(10);
			var end = location(bot);
			assertEquals(90f, end.getYaw(), 0.001f, "the look yaw did not reach the server");
			assertEquals(30f, end.getPitch(), 0.001f, "the look pitch did not reach the server");
			assertTrue(start.getX() - end.getX() > 2, "bot did not walk toward -X: " + start + " -> " + end);
			assertTrue(Math.abs(end.getZ() - start.getZ()) < EPSILON, "bot drifted on Z: " + start + " -> " + end);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	/** Holds {@code key} for 10 ticks, then lets the bot stop. */
	private static Location displacement(Bot bot, Consumer<Boolean> key) throws Exception {
		var start = location(bot);
		holdKeys(() -> key.accept(true), 10, () -> {
			key.accept(false);
			return null;
		});
		PaperServer.awaitTicks(10);
		return location(bot).subtract(start);
	}

	@Test
	void strafeAndBackwardMoveAlongTheirAxes() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			// Facing +Z: left is +X, right is -X, backward is -Z.
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var left = displacement(bot, bot::setLeft);
			var right = displacement(bot, bot::setRight);
			var backward = displacement(bot, bot::setBackward);
			assertTrue(left.getX() > 1 && Math.abs(left.getZ()) < EPSILON, "left did not move along +X: " + left);
			assertTrue(right.getX() < -1 && Math.abs(right.getZ()) < EPSILON, "right did not move along -X: " + right);
			assertTrue(backward.getZ() < -1 && Math.abs(backward.getX()) < EPSILON,
					"backward did not move along -Z: " + backward);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	/** Spawns a fresh bot, holds forward plus {@code extra} for 15 ticks. */
	private static double forwardDistance(BotRoster roster, Structure structure, Consumer<Bot> extra) throws Exception {
		var bot = spawn(roster, structure.at(FLOOR_Y + 1));
		try {
			PaperServer.awaitTicks(10);
			double[] start = new double[1];
			return holdKeys(() -> {
				start[0] = bot.player().getLocation().getZ();
				bot.setForward(true);
				extra.accept(bot);
			}, 15, () -> bot.player().getLocation().getZ() - start[0]);
		} finally {
			PaperServer.onMain(() -> {
				roster.remove(bot);
				return null;
			});
		}
	}

	@Test
	void sneakSlowsAndSprintSpeedsWalking() throws Exception {
		var roster = roster();
		var structure = structure();
		try (var logs = new LogCapture()) {
			build(structure);
			double plain = forwardDistance(roster, structure, bot -> {
			});
			double sneaking = forwardDistance(roster, structure, bot -> bot.setSneak(true));
			double sprinting = forwardDistance(roster, structure, bot -> bot.setSprint(true));
			assertTrue(plain > 1, "plain walking barely moved: " + plain);
			assertTrue(sneaking < plain * 0.6, "sneaking is not clearly slower: " + sneaking + " vs " + plain);
			assertTrue(sprinting > plain * 1.15, "sprinting is not clearly faster: " + sprinting + " vs " + plain);
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure);
		}
	}

	@Test
	void teleportWhileWalkingStaysAtTarget() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var target = structure.at(FLOOR_Y + 1).add(-5, 0, -5);
			holdKeys(() -> bot.setForward(true), 5, () -> {
				bot.setForward(false);
				assertTrue(bot.player().teleport(target), "teleport refused");
				return null;
			});
			PaperServer.awaitTicks(15);
			var end = location(bot);
			assertTrue(end.distance(target) < EPSILON, "bot did not stay at the teleport target: " + end);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void serverVelocityPushesTheBot() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Ticks ticks = null;
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			ticks = new Ticks(bot);
			var pushed = new AtomicInteger();
			ticks.hook = () -> {
				if (pushed.getAndIncrement() == 0) {
					// As knockback does: the server sends the bot's own entity motion. Set
					// inside the bot's tick event, after its server tick, which would
					// otherwise apply a tick of ground friction before the motion is sent,
					// as it does for any player.
					bot.player().setVelocity(new Vector(0.8, 0, 0));
				}
			};
			register(ticks);
			PaperServer.awaitTicks(20);
			var end = location(bot);
			assertTrue(pushed.get() > 0, "the tick hook never ran");
			assertTrue(end.getX() - start.getX() >= 1,
					"the velocity did not push the bot along +X: " + start + " -> " + end);
			assertTrue(Math.abs(end.getZ() - start.getZ()) < EPSILON, "bot drifted on Z: " + start + " -> " + end);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, ticks);
		}
	}

	@Test
	void anotherEntitysVelocityDoesNotMoveTheBot() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		Ticks ticks = null;
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			// In tracking range: the bot gets the other bot's motion packets.
			var other = PaperServer.onMain(() -> roster.spawn("Bot_Other", structure.at(FLOOR_Y + 1).add(-3, 0, 0)));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			var otherStart = location(other);
			var pushes = new Ticks(other);
			ticks = pushes;
			var pushed = new AtomicInteger();
			pushes.hook = () -> {
				if (pushed.getAndIncrement() == 0) {
					other.player().setVelocity(new Vector(-0.8, 0, 0));
				}
			};
			register(pushes);
			PaperServer.awaitTicks(20);
			var end = location(bot);
			assertTrue(pushed.get() > 0, "the tick hook never ran");
			assertTrue(otherStart.getX() - location(other).getX() >= 1, "the other bot was not pushed");
			assertTrue(start.distance(end) < EPSILON,
					"the other bot's velocity moved the bot: " + start + " -> " + end);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, ticks);
		}
	}

	@Test
	void anExplosionPushesTheBotAway() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			PaperServer.onMain(() -> {
				// East of the bot, no fire, no block damage.
				assertTrue(structure.world.createExplosion(start.clone().add(2, 0, 0), 2f, false, false),
						"the explosion was cancelled");
				return null;
			});
			PaperServer.awaitTicks(20);
			var end = location(bot);
			assertTrue(start.getX() - end.getX() > 0.3,
					"the explosion did not push the bot west: " + start + " -> " + end);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void aTeleportDropsTheVelocitySentBeforeIt() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var target = structure.at(FLOOR_Y + 1).add(-5, 0, -5);
			PaperServer.onMain(() -> {
				bot.player().setVelocity(new Vector(0.8, 0, 0));
				assertTrue(bot.player().teleport(target), "teleport refused");
				return null;
			});
			for (int i = 0; i < 10; i++) {
				PaperServer.awaitTicks(1);
				var at = location(bot);
				assertTrue(at.distance(target) < EPSILON, "the bot left the teleport target: " + at);
			}
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void sneakAndSprintSendOnePacketPerChange() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			register(packets);
			holdKeys(() -> bot.setSneak(true), 5, () -> {
				assertTrue(bot.isSneak() && bot.player().isSneaking(), "bot is not sneaking");
				bot.setSneak(false);
				return null;
			});
			PaperServer.awaitTicks(5);
			assertFalse(PaperServer.onMain(() -> bot.player().isSneaking()), "bot is still sneaking");
			// Forward with it: a press without forward sends no sprint start.
			holdKeys(() -> {
				bot.setForward(true);
				bot.setSprint(true);
			}, 5, () -> {
				bot.setForward(false);
				bot.setSprint(false);
				return null;
			});
			PaperServer.awaitTicks(5);
			assertEquals(4, packets.of(PacketType.Play.Client.STEER_VEHICLE).size(),
					"not one input packet per change: " + packets.seen);
			assertEquals(2, packets.of(PacketType.Play.Client.ENTITY_ACTION).size(),
					"not one sprint command per sprint change: " + packets.seen);
			assertEquals(List.of(true, false), List.copyOf(events.sneaks),
					"PlayerToggleSneakEvent not once per change");
			assertEquals(List.of(true, false), List.copyOf(events.sprints),
					"PlayerToggleSprintEvent not once per change");
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	@Test
	void controlSetInTickEventAppliesThatTick() throws Exception {
		var roster = roster();
		var structure = structure();
		var packets = new Packets(NAME);
		Ticks ticks = null;
		try {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			var setAt = new AtomicInteger(-1);
			ticks = new Ticks(bot);
			ticks.hook = () -> {
				if (setAt.get() < 0) {
					setAt.set(Bukkit.getCurrentTick());
					bot.setForward(true);
				}
			};
			register(packets);
			register(ticks);
			PaperServer.awaitTicks(5);
			control(() -> bot.setForward(false));
			var inputs = packets.of(PacketType.Play.Client.STEER_VEHICLE);
			assertTrue(setAt.get() >= 0, "the tick listener never ran");
			assertFalse(inputs.isEmpty(), "no input packet");
			assertEquals(setAt.get(), inputs.getFirst().tick(), "the input was not sent in the tick it was set");
		} finally {
			cleanUp(roster, structure, packets, ticks);
		}
	}

	@Test
	void unchangedControlsSendOnlyMoves() throws Exception {
		var roster = roster();
		var structure = structure();
		var packets = new Packets(NAME);
		Ticks ticks = null;
		try {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			var counter = new Ticks(bot);
			ticks = counter;
			PaperServer.onMain(() -> {
				Bukkit.getPluginManager().registerEvents(counter, PaperServer.plugin());
				ProtocolLibrary.getProtocolManager().addPacketListener(packets);
				return null;
			});
			PaperServer.awaitTicks(20);
			// Freeze the counts: stop listening, in one go.
			PaperServer.onMain(() -> {
				HandlerList.unregisterAll(counter);
				ProtocolLibrary.getProtocolManager().removePacketListener(packets);
				return null;
			});
			int tickCount = counter.count.get();
			assertTrue(tickCount >= 20, "too few ticks: " + tickCount);
			assertEquals(List.of(), packets.of(PacketType.Play.Client.STEER_VEHICLE), "input sent without change");
			assertEquals(List.of(), packets.of(PacketType.Play.Client.ENTITY_ACTION), "command sent without change");
			assertEquals(tickCount, packets.of(PacketType.Play.Client.POSITION_LOOK).size(),
					"not one move packet per tick");
		} finally {
			cleanUp(roster, structure, packets, ticks);
		}
	}

	@Test
	void refusedMoveIsLoggedOnce() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME, true);
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(events);
			var start = location(bot);
			PaperServer.onMain(() -> {
				// As a cheating client would: a move far beyond the bot's reach.
				assertInstanceOf(BotBody.class, bot).writeInbound(new ServerboundMovePlayerPacket.Pos(start.getX(),
						start.getY() + 100, start.getZ(), false, false));
				return null;
			});
			PaperServer.awaitTicks(5);
			assertEquals(1, events.fails.size(), "not one PlayerFailMoveEvent: " + events.fails);
			var lines = logs.byLogger.stream().filter(e -> e.getKey().startsWith("NekotineCore")).map(e -> e.getValue())
					.filter(l -> l.contains(" move ")).toList();
			assertEquals(1, lines.size(), "not one fail-move line: " + lines);
			assertTrue(lines.getFirst().startsWith(NAME + " move refused"), "unexpected line: " + lines);
			assertTrue(lines.getFirst().contains(String.valueOf(events.fails.peek())), "reason missing: " + lines);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertTrue(PaperServer.onMain(() -> bot.player().isOnline()), "bot was disconnected");
		} finally {
			cleanUp(roster, structure, events);
		}
	}

	@Test
	void idleBotStaysOnPlatform() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var players = new PlayerEvents();
		try (var logs = new LogCapture()) {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(5);
			register(events);
			register(players);
			var start = location(bot);
			PaperServer.awaitTicks(200);
			var end = location(bot);
			assertTrue(PaperServer.onMain(() -> bot.player().isOnline()), "idle bot was disconnected");
			assertTrue(players.kicked.isEmpty(), "idle bot was kicked");
			assertTrue(start.distance(end) < EPSILON, "idle bot moved: " + start + " -> " + end);
			assertOnGroundAt(bot, FLOOR_Y + 1);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, players);
		}
	}

	@Test
	void controlsAreMainThreadOnlyAndNeutralOnFailure() throws Exception {
		var roster = roster();
		var structure = structure();
		try {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			assertThrows(IllegalStateException.class, () -> bot.setForward(true));
			assertThrows(IllegalStateException.class, () -> bot.setLook(0, 0));
			PaperServer.onMain(() -> {
				assertEquals(0f, bot.getLookYaw());
				assertThrows(IllegalArgumentException.class, () -> bot.setLook(Float.NaN, 0));
				assertThrows(IllegalArgumentException.class, () -> bot.setHeading(Float.POSITIVE_INFINITY));
				bot.setForward(true);
				bot.setSneak(true);
				bot.setHeading(45f);
				assertInstanceOf(BotBody.class, bot).fail();
				assertFalse(bot.isForward() || bot.isSneak(), "keys still held after failure");
				assertNull(bot.getHeading(), "heading not back to the look after failure");
				return null;
			});
		} finally {
			cleanUp(roster, structure);
		}
	}

	// Story 7.1: sprint resync.

	/** Cancels the next {@code count} sprint starts of one player. */
	public static final class RefuseSprint implements Listener {
		final String name;
		final AtomicInteger left;

		RefuseSprint(String name, int count) {
			this.name = name;
			this.left = new AtomicInteger(count);
		}

		@EventHandler
		public void onSprint(PlayerToggleSprintEvent event) {
			if (event.getPlayer().getName().equals(name) && event.isSprinting()
					&& left.getAndUpdate(n -> Math.max(n - 1, 0)) > 0) {
				event.setCancelled(true);
			}
		}
	}

	/**
	 * Builds the platform plus a 5-wide runway along +Z, spawns the bot, and has it
	 * sprint forward along +Z for 20 ticks, so its last sprint command is older
	 * than {@link BotBody#SPRINT_RESYNC_TICKS} ticks. It is left sprinting, some
	 * 250 ticks away from the runway's end.
	 */
	private static Bot sprintingBot(BotRoster roster, Structure structure, Packets packets, MoveEvents events)
			throws Exception {
		PaperServer.onMain(() -> structure.platform().fill(-2, FLOOR_Y, RADIUS, 2, FLOOR_Y, RADIUS + 80));
		var bot = spawn(roster, structure.at(FLOOR_Y + 1));
		PaperServer.awaitTicks(10);
		register(events);
		register(packets);
		return holdKeys(() -> {
			bot.setHeading(0f);
			bot.setForward(true);
			bot.setSprint(true);
		}, 20, () -> {
			assertTrue(bot.player().isSprinting(), "the bot is not sprinting");
			assertEquals(1, sprintCommands(packets), "not one sprint command for the key change: " + packets.seen);
			return bot;
		});
	}

	/** @return the START_SPRINTING and STOP_SPRINTING commands seen, in order */
	private static List<Seen> sprintSeen(Packets packets) {
		return packets.of(PacketType.Play.Client.ENTITY_ACTION).stream()
				.filter(s -> s.action() == Action.START_SPRINTING || s.action() == Action.STOP_SPRINTING).toList();
	}

	private static int sprintCommands(Packets packets) {
		return sprintSeen(packets).size();
	}

	private static void assertStart(Seen command) {
		assertEquals(Action.START_SPRINTING, command.action(), "the resent command is not a sprint start");
	}

	@Test
	void aServerClearedSprintIsResentOnce() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try (var logs = new LogCapture()) {
			var bot = sprintingBot(roster, structure, packets, events);
			int clearedAt = PaperServer.onMain(() -> {
				bot.player().setSprinting(false);
				return Bukkit.getCurrentTick();
			});
			PaperServer.awaitTicks(3);
			assertTrue(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot did not sprint again");
			PaperServer.awaitTicks(20);
			var commands = sprintSeen(packets);
			assertEquals(2, commands.size(), "not exactly one resent sprint command: " + commands);
			assertStart(commands.getLast());
			assertTrue(commands.getLast().tick() - clearedAt <= 2,
					"the sprint command was not resent at once: " + commands + ", cleared at " + clearedAt);
			assertTrue(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot stopped sprinting");
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	@Test
	void aSprintHitIsFollowedBySprintingAgain() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		Pig pig = null;
		try (var logs = new LogCapture()) {
			var bot = sprintingBot(roster, structure, packets, events);
			var target = PaperServer.onMain(() -> {
				// Beside the running bot, to its west (yaw 90), within reach.
				var at = bot.player().getLocation().add(-1.5, 0, 0.5);
				at.setYaw(0);
				at.setPitch(0);
				var spawned = (Pig) at.getWorld().spawnEntity(at, EntityType.PIG);
				spawned.setAI(false);
				bot.setLook(90, 20);
				bot.attack(spawned);
				return spawned;
			});
			pig = target;
			double max = PaperServer.onMain(() -> target.getAttribute(Attribute.MAX_HEALTH).getValue());
			PaperServer.awaitUntil(() -> target.getHealth() < max, 20);
			PaperServer.awaitTicks(5);
			assertTrue(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot did not sprint again");
			var commands = sprintSeen(packets);
			assertEquals(2, commands.size(), "not one resent sprint command after the hit: " + packets.seen);
			assertStart(commands.getLast());
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			var spawned = pig;
			if (spawned != null) {
				control(spawned::remove);
			}
			cleanUp(roster, structure, events, packets);
		}
	}

	@Test
	void aRefusedSprintIsRetriedAfterTheResyncDelay() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		var refuse = new RefuseSprint(NAME, 2);
		try (var logs = new LogCapture()) {
			var bot = sprintingBot(roster, structure, packets, events);
			register(refuse);
			PaperServer.onMain(() -> {
				bot.player().setSprinting(false);
				return null;
			});
			PaperServer.awaitTicks(2 * BotBody.SPRINT_RESYNC_TICKS + 10);
			var commands = sprintSeen(packets);
			assertEquals(0, refuse.left.get(), "the refusing listener did not see two sprint starts");
			assertEquals(4, commands.size(), "not two refused and one retried sprint command: " + commands);
			for (int i = 1; i < commands.size(); i++) {
				assertStart(commands.get(i));
			}
			for (int i = 2; i < commands.size(); i++) {
				int gap = commands.get(i).tick() - commands.get(i - 1).tick();
				assertTrue(gap >= BotBody.SPRINT_RESYNC_TICKS,
						"retry " + (i - 1) + " came " + gap + " ticks after the previous sprint command: " + commands);
			}
			assertTrue(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot did not sprint after the retry");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, packets, refuse);
		}
	}

	/**
	 * Has a sprinting bot apply {@code cannot}, clears its sprinting, then checks
	 * no sprint command is sent for 40 ticks.
	 */
	private static void noResyncWhen(String why, Consumer<Bot> cannot) throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try {
			var bot = sprintingBot(roster, structure, packets, events);
			PaperServer.onMain(() -> {
				cannot.accept(bot);
				bot.player().setSprinting(false);
				return null;
			});
			PaperServer.awaitTicks(40);
			assertEquals(1, sprintCommands(packets), "a sprint command was sent " + why + ": " + packets.seen);
			assertFalse(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot sprints " + why);
			assertTrue(PaperServer.onMain(bot::isSprint), "the sprint key was released");
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	@Test
	void aHungryBotDoesNotResendTheSprint() throws Exception {
		noResyncWhen("while hungry", bot -> {
			bot.player().setFoodLevel(0);
			bot.player().setSaturation(0);
		});
	}

	@Test
	void aBotNotMovingForwardDoesNotResendTheSprint() throws Exception {
		noResyncWhen("without forward", bot -> bot.setForward(false));
	}

	@Test
	void aSneakingBotDoesNotResendTheSprint() throws Exception {
		noResyncWhen("while sneaking", bot -> bot.setSneak(true));
	}

	@Test
	void aBotAtSixFoodDoesNotResendTheSprint() throws Exception {
		noResyncWhen("at 6 food", bot -> {
			bot.player().setFoodLevel(6);
			bot.player().setSaturation(0);
		});
	}

	@Test
	void aDeadBotDoesNotResendTheSprint() throws Exception {
		noResyncWhen("while dead", bot -> bot.player().setHealth(0));
	}

	@Test
	void aHungryBotAllowedToFlyResendsTheSprint() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try {
			var bot = sprintingBot(roster, structure, packets, events);
			PaperServer.onMain(() -> {
				bot.player().setFoodLevel(0);
				bot.player().setSaturation(0);
				bot.player().setAllowFlight(true);
				bot.player().setSprinting(false);
				return null;
			});
			PaperServer.awaitTicks(5);
			var commands = sprintSeen(packets);
			assertEquals(2, commands.size(), "not one resent sprint command while allowed to fly: " + commands);
			assertStart(commands.getLast());
			assertTrue(PaperServer.onMain(() -> bot.player().isSprinting()), "the bot did not sprint again");
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	// Story 7.3: the press follows the client's sprint rule.

	@Test
	void aHungryBotPressingSprintSendsNoSprintStartAndSprintsOnceFed() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try (var logs = new LogCapture()) {
			PaperServer.onMain(() -> structure.platform().fill(-2, FLOOR_Y, RADIUS, 2, FLOOR_Y, RADIUS + 80));
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			control(() -> {
				bot.player().setFoodLevel(0);
				bot.player().setSaturation(0);
			});
			register(events);
			register(packets);
			holdKeys(() -> {
				bot.setHeading(0f);
				bot.setForward(true);
				bot.setSprint(true);
			}, 20, () -> {
				assertEquals(List.of(), sprintSeen(packets), "a hungry bot sent a sprint command");
				assertEquals(List.of(), List.copyOf(events.sprints), "a hungry bot toggled sprinting");
				assertFalse(bot.player().isSprinting(), "the server sprints a hungry bot");
				assertTrue(bot.isSprint(), "the sprint key was released");
				return null;
			});
			// Fed: the held key starts sprinting through the resync.
			holdKeys(() -> bot.player().setFoodLevel(20), 5, () -> {
				var commands = sprintSeen(packets);
				assertEquals(1, commands.size(), "not one sprint start once fed: " + commands);
				assertStart(commands.getFirst());
				assertTrue(bot.player().isSprinting(), "the fed bot does not sprint");
				bot.setForward(false);
				bot.setSprint(false);
				return null;
			});
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNoServerMoveWarnings(logs);
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	@Test
	void aSprintPressWithoutForwardOrWhileSneakingSendsNoSprintStart() throws Exception {
		var roster = roster();
		var structure = structure();
		var packets = new Packets(NAME);
		try {
			build(structure);
			var bot = spawn(roster, structure.at(FLOOR_Y + 1));
			PaperServer.awaitTicks(10);
			register(packets);
			holdKeys(() -> bot.setSprint(true), 5, () -> {
				assertEquals(List.of(), sprintSeen(packets), "a sprint press without forward sent a command");
				bot.setSprint(false);
				return null;
			});
			PaperServer.awaitTicks(5);
			assertEquals(List.of(), sprintSeen(packets), "a release of a bot not sprinting sent a command");
			holdKeys(() -> {
				bot.setSneak(true);
				bot.setForward(true);
				bot.setSprint(true);
			}, 5, () -> {
				assertEquals(List.of(), sprintSeen(packets), "a sneaking sprint press sent a command");
				assertFalse(bot.player().isSprinting(), "the server sprints a sneaking bot");
				return null;
			});
			holdKeys(() -> bot.setSprint(false), 5, () -> {
				assertEquals(List.of(), sprintSeen(packets), "a release while sneaking sent a command");
				bot.setForward(false);
				bot.setSneak(false);
				return null;
			});
		} finally {
			cleanUp(roster, structure, packets);
		}
	}

	@Test
	void aSprintingBotOutOfFoodSendsOneSprintStop() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(NAME);
		var packets = new Packets(NAME);
		try {
			var bot = sprintingBot(roster, structure, packets, events);
			holdKeys(() -> {
				bot.player().setFoodLevel(0);
				bot.player().setSaturation(0);
			}, 20, () -> {
				var commands = sprintSeen(packets);
				assertEquals(2, commands.size(), "not one sprint stop once out of food: " + commands);
				assertEquals(Action.STOP_SPRINTING, commands.getLast().action(), "not a sprint stop: " + commands);
				assertFalse(bot.player().isSprinting(), "the server still sprints the bot");
				assertTrue(bot.isSprint(), "the sprint key was released");
				return null;
			});
		} finally {
			cleanUp(roster, structure, events, packets);
		}
	}

	private static final int HOP_RUN_UP = 4;

	private static final int HOP_WATCH_TICKS = 90;

	/** Past a block's centre, where the walker presses jump. */
	private static final double EARLY_PRESS = 0.3;

	/** When a scripted hop holds sneak, in ticks from its jump's press. */
	private enum SneakAt {
		NEVER(Integer.MAX_VALUE),
		/** From three ticks before the press. */
		BEFORE(-3), PRESS(0), NEXT(1),
		/** Under the apex. */
		RISING(4),
		/** Past the apex. */
		FALLING(7);

		final int delay;

		SneakAt(int delay) {
			this.delay = delay;
		}
	}

	/** One tick of a scripted hop: the body as the tick event finds it. */
	private record HopTick(double x, double y, double z, double height) {
	}

	/**
	 * Sprints a bot along x off its take-off at (0, 0) onto a landing {@code a}
	 * blocks on, by raw keys: the jump pressed {@link #EARLY_PRESS} past the
	 * take-off's centre, or as late as the block allows, and sneak held from a
	 * moment of the jump.
	 */
	private static final class ScriptedHop extends BotDriver {
		final Bot bot;
		final Location origin;
		final double rise;
		final SneakAt sneak;
		final boolean late;
		final List<HopTick> ticks = new ArrayList<>();
		int pressed = -1;
		volatile boolean over;

		ScriptedHop(Bot bot, Location origin, double rise, SneakAt sneak, boolean late) {
			this.bot = bot;
			this.origin = origin;
			this.rise = rise;
			this.sneak = sneak;
			this.late = late;
		}

		@Override
		protected void tick(Bot ticked) {
			if (ticked != bot || over) {
				return;
			}
			var at = bot.player().getLocation().subtract(origin);
			int tick = ticks.size();
			ticks.add(new HopTick(at.getX(), at.getY(), at.getZ(), bot.player().getHeight()));
			if (pressed >= 0 && tick > pressed + 1 && bot.body().isOnGround()) {
				over = true;
			}
			over |= at.getY() < Math.min(0, rise) - 1.2 || tick >= HOP_WATCH_TICKS;
			bot.setForward(!over);
			bot.setSprint(!over);
			bot.setJump(false);
			bot.setSneak(false);
			if (over) {
				return;
			}
			double step = tick == 0
					? 0
					: Math.hypot(at.getX() - ticks.get(tick - 1).x, at.getZ() - ticks.get(tick - 1).z);
			// The latest press still leaves from the block: the box meets it to 0.8
			double press = late ? 0.8 - step - 0.02 : EARLY_PRESS;
			if (pressed < 0 && at.getX() >= press) {
				pressed = tick;
				bot.setJump(true);
			}
			int since = pressed < 0 ? (int) Math.floor((at.getX() - press) / Math.max(step, 0.01)) : tick - pressed;
			bot.setSneak(since >= sneak.delay);
		}

		@Override
		public String toString() {
			return "sneak " + sneak + ", jump pressed " + (late ? "late" : "early");
		}
	}

	/**
	 * The client moves with the box of the tick before, then takes the pose of the
	 * key: the box is short from the tick after the press, also in the air.
	 */
	@Test
	void theBoxIsShortFromTheTickAfterThePress() throws Exception {
		for (var hop : scriptedHops(3, 0)) {
			if (hop.late) {
				continue;
			}
			int from = hop.sneak == SneakAt.NEVER ? Integer.MAX_VALUE : hop.pressed + hop.sneak.delay;
			assertTrue(hop.pressed > 3, hop + " never jumped");
			for (int i = 0; i < hop.ticks.size(); i++) {
				if (hop.sneak == SneakAt.BEFORE && Math.abs(i - from) <= 2) {
					// That one guesses the press ahead of it
					continue;
				}
				assertEquals(i > from ? 1.5 : 1.8, hop.ticks.get(i).height, 1e-6,
						hop + ", " + (i - hop.pressed) + " ticks after the press");
			}
		}
	}

	/** Paper drops one move of the first jump after a teleport. */
	@Test
	void theFirstJumpAfterATeleportLosesNoTick() throws Exception {
		for (var hop : scriptedHops(4, -1)) {
			double height = 0;
			double rise = 0.42;
			for (int i = hop.pressed + 1; i < hop.ticks.size() - 1; i++) {
				height += rise;
				rise = (rise - 0.08) * 0.98;
				assertEquals(height, hop.ticks.get(i).y, 1e-4,
						hop + ", " + (i - hop.pressed) + " ticks after the press");
			}
		}
	}

	/**
	 * Flies a hop {@code a} blocks along x onto a landing {@code rise} levels up,
	 * with every sneak and both presses, by one bot teleported back to the run-up
	 * each time.
	 */
	private static List<ScriptedHop> scriptedHops(int a, int rise) throws Exception {
		var roster = roster();
		var structure = structure();
		var hops = new ArrayList<ScriptedHop>();
		try {
			var origin = new Location(structure.world, structure.cx + 0.5, FLOOR_Y + 1, structure.cz + 0.5);
			var bot = PaperServer.onMain(() -> {
				structure.fill(-HOP_RUN_UP, FLOOR_Y, 0, 0, FLOOR_Y, 0).fill(a, FLOOR_Y + rise, 0, a + 2, FLOOR_Y + rise,
						0);
				var spawned = roster.spawn(NAME, origin);
				spawned.player().setInvulnerable(true);
				spawned.player().getAttribute(Attribute.STEP_HEIGHT).setBaseValue(1.1);
				return spawned;
			});
			for (var sneak : SneakAt.values()) {
				for (boolean late : new boolean[]{false, true}) {
					var hop = new ScriptedHop(bot, origin, rise, sneak, late);
					PaperServer.onMain(() -> {
						var player = bot.player();
						player.teleport(origin.clone().add(-HOP_RUN_UP, 0, 0).setDirection(new Vector(1, 0, 0)));
						player.setVelocity(new Vector());
						player.setFoodLevel(20);
						bot.setLook(player.getLocation().getYaw(), 0);
						return null;
					});
					PaperServer.awaitTicks(8);
					PaperServer.onMain(() -> {
						Bukkit.getPluginManager().registerEvents(hop, PaperServer.plugin());
						return null;
					});
					try {
						PaperServer.awaitUntil(() -> hop.failed() || hop.over, HOP_WATCH_TICKS + 100);
					} finally {
						BotDriver.stop(List.of(hop));
					}
					hops.add(hop);
				}
			}
		} finally {
			cleanUp(roster, structure);
		}
		return hops;
	}
}
