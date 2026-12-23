package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.register;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.BotMovementIT.clear;
import static fr.nekotine.botstesthost.it.BotMovementIT.structure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import fr.nekotine.botstesthost.it.BotMovementIT.MoveEvents;
import fr.nekotine.botstesthost.it.BotMovementIT.Structure;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.combat.MeleeController;
import fr.nekotine.core.combat.MeleePositioning;
import fr.nekotine.core.navigation.ControlPriority;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathFinder;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.PathWalker;
import fr.nekotine.core.navigation.WalkStatus;
import fr.nekotine.core.navigation.astar.AStarPathFinder;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/**
 * Story 6.1: a melee controller drives a real bot through the control port: it
 * cuts off a fleeing bot's retreat and hits it within cooldown and reach, and
 * leaves the bot to its walker once disengaged.
 */
class MeleeControllerIT {

	private static final String MELEE = "Bot_Melee";

	private static final String TARGET = "Bot_Target";

	/** Feet level on the platform. */
	private static final int FEET_Y = FLOOR_Y + 1;

	/** How long the chase runs, in melee bot ticks. */
	private static final int CHASE_TICKS = 300;

	/** How far the retreat point is from the target's start, along +Z. */
	private static final int RETREAT_DZ = 20;

	/** One hit of the melee bot on the target. */
	private record Hit(int tick, double eyeToBox, double reach) {
	}

	/**
	 * Runs a melee bot's controller and walker, and a target bot's walker, from
	 * their own tick events; records the melee bot's hits on the target. Main
	 * thread only.
	 */
	public static final class Fight implements Listener {
		final Bot melee;
		final Bot target;
		final MeleeController controller;
		final PathWalker walker;
		final PathWalker targetWalker;
		final PathFinder finder;
		final Location retreat;
		/** Filled on the main thread, read from the test thread. */
		final List<Hit> hits = new CopyOnWriteArrayList<>();
		/** Per melee tick, before the controller ran: the bot's look and heading. */
		final List<float[]> looks = new ArrayList<>();
		final List<Float> headings = new ArrayList<>();
		final List<WalkStatus> statuses = new ArrayList<>();
		volatile int ticks;
		volatile boolean cut;
		/** The walker's status right after {@link MeleeController#disengage()}. */
		volatile WalkStatus afterDisengage;
		/** The first exception the controller or walker threw while ticking. */
		volatile RuntimeException error;
		volatile Consumer<Fight> before = f -> {
		};

		Fight(Bot melee, Bot target, PathFinder finder, Location retreat) {
			this.melee = melee;
			this.target = target;
			this.finder = finder;
			this.retreat = retreat;
			this.walker = new PathWalker(melee.body());
			this.controller = new MeleeController(melee.body(), walker, finder, PathRule.ANY);
			this.targetWalker = new PathWalker(target.body());
		}

		@EventHandler
		public void onTick(BotTickEvent event) {
			if (event.getBot() == melee && ticks < CHASE_TICKS) {
				ticks++;
				looks.add(new float[]{melee.getLookYaw(), melee.getLookPitch()});
				headings.add(melee.getHeading());
				before.accept(this);
				if (retreat != null && !cut) {
					cut = cuts(melee.player().getLocation(), target.player().getLocation(), retreat);
				}
				try {
					controller.tick();
					statuses.add(walker.tick());
				} catch (RuntimeException e) {
					if (error == null) {
						error = e;
					}
				}
			} else if (event.getBot() == target && ticks < CHASE_TICKS) {
				var player = target.player();
				if (player.isDead()) {
					return;
				}
				double max = player.getAttribute(Attribute.MAX_HEALTH).getValue();
				if (player.getHealth() < max) {
					player.setHealth(max);
				}
				if (retreat != null && targetWalker.getStatus() != WalkStatus.WALKING
						&& player.getLocation().distance(retreat) > 1) {
					targetWalker.walkTo(retreat, finder, PathRule.ANY);
				}
				targetWalker.tick();
			}
		}

		@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
		public void onHit(EntityDamageByEntityEvent event) {
			if (event.getDamager().equals(melee.player()) && event.getEntity().equals(target.player())) {
				hits.add(new Hit(Bukkit.getCurrentTick(),
						distance(melee.player().getEyeLocation().toVector(), target.player().getBoundingBox()),
						melee.player().getAttribute(Attribute.ENTITY_INTERACTION_RANGE).getValue()));
			}
		}

		boolean done() {
			return ticks >= CHASE_TICKS;
		}
	}

	/**
	 * @return whether {@code self} is within 1.5 blocks of the segment from
	 *         {@code target} to {@code retreat}, and closer to {@code retreat} than
	 *         {@code target}
	 */
	static boolean cuts(Location self, Location target, Location retreat) {
		var a = target.toVector();
		var ab = retreat.toVector().subtract(a);
		var p = self.toVector();
		double length = ab.lengthSquared();
		double t = length < 1e-9 ? 0 : Math.clamp(p.clone().subtract(a).dot(ab) / length, 0, 1);
		var closest = a.clone().add(ab.multiply(t));
		return p.distance(closest) <= 1.5 && self.distance(retreat) < target.distance(retreat);
	}

	static double distance(Vector eye, BoundingBox box) {
		double dx = Math.max(Math.max(box.getMinX() - eye.getX(), 0), eye.getX() - box.getMaxX());
		double dy = Math.max(Math.max(box.getMinY() - eye.getY(), 0), eye.getY() - box.getMaxY());
		double dz = Math.max(Math.max(box.getMinZ() - eye.getZ(), 0), eye.getZ() - box.getMaxZ());
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static PathFinder finder() {
		return new AStarPathFinder(Bukkit.getPluginManager().getPlugin("BotsTestHost"));
	}

	private static Location at(Structure structure, double dx, double dz) {
		return new Location(structure.world, structure.cx + dx + 0.5, FEET_Y, structure.cz + dz + 0.5, 0, 0);
	}

	private static Bot spawn(BotRoster roster, String name, Location location) throws Exception {
		return PaperServer.onMain(() -> roster.spawn(name, location));
	}

	/** Builds a fight on the main thread, gives its first orders and starts it. */
	private static Fight start(Supplier<Fight> build, Consumer<Fight> order) throws Exception {
		return PaperServer.onMain(() -> {
			var fight = build.get();
			order.accept(fight);
			Bukkit.getPluginManager().registerEvents(fight, PaperServer.plugin());
			return fight;
		});
	}

	@RepeatedTest(3)
	void theMeleeBotCutsTheRetreatAndHitsWithinCooldownAndReach() throws Exception {
		var roster = roster();
		var structure = structure();
		var meleeEvents = new MoveEvents(MELEE);
		var targetEvents = new MoveEvents(TARGET);
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.fill(-12, FLOOR_Y, -12, 12, FLOOR_Y, RETREAT_DZ + 8));
			var target = spawn(roster, TARGET, at(structure, 0, 0));
			// Beside the target, on the retreat side: both walk at the same speed.
			var melee = spawn(roster, MELEE, at(structure, 2, 6));
			PaperServer.onMain(() -> {
				melee.player().getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
				return null;
			});
			PaperServer.awaitTicks(20);
			register(meleeEvents);
			register(targetEvents);
			var retreat = at(structure, 0, RETREAT_DZ);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			fight = start(() -> new Fight(melee, target, finder, retreat), f -> {
				f.controller.setStandoff(0);
				f.controller.setPositioning(MeleePositioning.cutRetreat(retreat));
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(running::done, CHASE_TICKS * 4);
			var hits = PaperServer.onMain(() -> List.copyOf(running.hits));
			double attackSpeed = PaperServer
					.onMain(() -> melee.player().getAttribute(Attribute.ATTACK_SPEED).getValue());
			int cooldown = (int) Math.floor(20 / attackSpeed);
			assertEquals(12, cooldown, "the iron sword's cooldown is not the expected one: " + attackSpeed);
			assertTrue(PaperServer.onMain(() -> running.cut), "the melee bot never cut the retreat");
			assertTrue(hits.size() >= 3, "fewer than 3 hits: " + hits);
			for (int i = 0; i < hits.size(); i++) {
				var hit = hits.get(i);
				assertTrue(hit.eyeToBox() <= hit.reach(), "hit " + i + " beyond reach: " + hits);
				if (i > 0) {
					assertTrue(hit.tick() - hits.get(i - 1).tick() >= cooldown,
							"hits " + (i - 1) + " and " + i + " closer than the cooldown: " + hits);
				}
			}
			assertEquals(List.of(), List.copyOf(meleeEvents.fails), "PlayerFailMoveEvent fired for the melee bot");
			assertEquals(List.of(), List.copyOf(targetEvents.fails), "PlayerFailMoveEvent fired for the target");
		} finally {
			cleanUp(roster, meleeEvents, targetEvents, fight);
			clear(structure);
		}
	}

	@Test
	void theBotClosesInAtTheWalkersSprintPace() throws Exception {
		var roster = roster();
		var structure = structure();
		var events = new MoveEvents(MELEE);
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 0, 8));
			var melee = spawn(roster, MELEE, at(structure, 0, -8));
			PaperServer.awaitTicks(20);
			register(events);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			// Per melee tick, before the controller: walker pace, server sprint, distance.
			var paces = new CopyOnWriteArrayList<Pace>();
			var sprinting = new CopyOnWriteArrayList<Boolean>();
			var distances = new CopyOnWriteArrayList<Double>();
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.walker.setPace(Pace.SPRINT);
				f.controller.engage(f.target.player());
				f.before = g -> {
					paces.add(g.walker.getPace());
					sprinting.add(g.melee.player().isSprinting());
					distances.add(g.melee.player().getLocation().distance(g.target.player().getLocation()));
				};
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= 40, 400);
			assertEquals(Pace.SPRINT, PaperServer.onMain(() -> running.walker.getPace()),
					"the controller changed the walker's pace");
			int closingSprints = 0;
			// The fight goes on: distances is the last list each tick fills.
			for (int i = 0; i < distances.size(); i++) {
				assertEquals(Pace.SPRINT, paces.get(i), "the walker's pace at tick " + i);
				if (sprinting.get(i) && distances.get(i) > 4) {
					closingSprints++;
				}
			}
			assertTrue(closingSprints >= 5, "the bot did not sprint while closing in: " + sprinting);
			assertEquals(List.of(), List.copyOf(events.fails), "PlayerFailMoveEvent fired");
			assertNull(PaperServer.onMain(() -> running.error), "the tick threw");
		} finally {
			cleanUp(roster, events, fight);
			clear(structure);
		}
	}

	/** Keeps the body where it stands. */
	private static final MeleePositioning STAY = (self, t, standoff) -> self.clone();

	@Test
	void noHitThroughAWallThenAHitOnceItIsGone() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			// A 2-high, 1-thick stone wall at dz 1, between the bots at dz 0 and dz 2.
			PaperServer.onMain(() -> structure.platform().fill(-4, FEET_Y, 1, 4, FEET_Y + 1, 1));
			var target = spawn(roster, TARGET, at(structure, 0, 2));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.onMain(() -> {
				melee.player().getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
				return null;
			});
			PaperServer.awaitTicks(30);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning(STAY);
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= 60, 400);
			PaperServer.onMain(() -> {
				assertTrue(melee.body().getAttackCooldown() >= 1, "the cooldown is not ready");
				double reach = melee.body().getEntityReach() - MeleeController.REACH_MARGIN;
				double eyeToBox = distance(melee.player().getEyeLocation().toVector(),
						target.player().getBoundingBox());
				assertTrue(eyeToBox <= reach, "the target is out of reach: " + eyeToBox);
				assertFalse(melee.body().hasLineOfSight(target.player()), "the wall does not block the sight");
				assertEquals(List.of(), running.hits, "hit through the wall");
				return null;
			});
			int removedAt = PaperServer.onMain(() -> {
				for (int x = -4; x <= 4; x++) {
					for (int y = FEET_Y; y <= FEET_Y + 1; y++) {
						structure.world.getBlockAt(structure.cx + x, y, structure.cz + 1).setType(Material.AIR, false);
					}
				}
				return running.ticks;
			});
			PaperServer.awaitUntil(() -> !running.hits.isEmpty() || running.ticks >= removedAt + 40, 400);
			assertFalse(PaperServer.onMain(() -> running.hits.isEmpty()),
					"no hit within 40 ticks of removing the wall");
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aBrainsAimWinsOverTheController() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			// East of the melee bot: the controller aims at yaw -90.
			var target = spawn(roster, TARGET, at(structure, 3, 0));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			final int brainFrom = 10;
			final int brainTo = 29;
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning(STAY);
				f.controller.engage(f.target.player());
				var brain = f.melee.body().controls(ControlPriority.BRAIN);
				f.before = g -> {
					if (g.ticks >= brainFrom && g.ticks <= brainTo) {
						brain.setLook(90, -30);
					}
				};
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= brainTo + 10, 400);
			PaperServer.onMain(() -> {
				// looks.get(t): the look applied by tick t, read at the start of tick t + 1.
				var looks = running.looks;
				assertTrue(angle(looks.get(brainFrom - 1)[0], -90) < 5,
						"not aiming at the target before the brain: " + looks.get(brainFrom - 1)[0]);
				for (int t = brainFrom; t <= brainTo; t++) {
					assertEquals(90f, looks.get(t)[0], 0.001f, "the brain's yaw lost at tick " + t);
					assertEquals(-30f, looks.get(t)[1], 0.001f, "the brain's pitch lost at tick " + t);
				}
				assertTrue(angle(looks.get(brainTo + 2)[0], -90) < 5,
						"the look did not turn back to the target: " + looks.get(brainTo + 2)[0]);
				return null;
			});
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	/**
	 * Engages a melee bot walking toward a target 16 blocks away, applies
	 * {@code leave} to the target on the main thread outside the tick event, then
	 * checks the controller disengaged cleanly.
	 */
	private static void disengagesWhenTheTarget(String why, Consumer<Bot> leave) throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 0, 8));
			var melee = spawn(roster, MELEE, at(structure, 0, -8));
			PaperServer.awaitTicks(20);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setStandoff(3);
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= 5, 200);
			assertTrue(PaperServer.onMain(() -> running.walker.getStatus() == WalkStatus.WALKING),
					"the walker is not walking before the target " + why);
			int at = PaperServer.onMain(() -> {
				leave.accept(target);
				return running.ticks;
			});
			PaperServer.awaitUntil(() -> running.ticks >= at + 5, 200);
			PaperServer.onMain(() -> {
				assertFalse(running.controller.isEngaged(), "still engaged after the target " + why);
				assertNull(running.controller.getTarget());
				assertEquals(WalkStatus.IDLE, running.walker.getStatus(), "the walker still walks");
				assertNull(running.error, "the tick threw after the target " + why);
				return null;
			});
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aTargetInAnotherWorldDisengages() throws Exception {
		disengagesWhenTheTarget("left the world", target -> {
			var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(target.player().getWorld())).findFirst()
					.orElseThrow();
			assertTrue(target.player().teleport(other.getSpawnLocation()), "the teleport was refused");
		});
	}

	@Test
	void aRemovedTargetDisengages() throws Exception {
		var roster = roster();
		disengagesWhenTheTarget("was removed", roster::remove);
	}

	/** Counts the searches of a finder. */
	private record CountingFinder(PathFinder inner, AtomicInteger searches) implements PathFinder {

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule) {
			searches.incrementAndGet();
			return inner.find(from, to, rule);
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace) {
			searches.incrementAndGet();
			return inner.find(from, to, rule, pace);
		}

		@Override
		public CompletableFuture<PathResult> find(Location from, Location to, PathRule rule, Pace pace,
				double stepHeight) {
			searches.incrementAndGet();
			return inner.find(from, to, rule, pace, stepHeight);
		}
	}

	@Test
	void aStoppedWalkerRestartsOnlyOnceTheGoalMovedOneBlock() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 6, -6));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var searches = new AtomicInteger();
			var finder = PaperServer.onMain(() -> new CountingFinder(finder(), searches));
			var goal = new AtomicReference<>(at(structure, 0, 3));
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning((self, t, standoff) -> goal.get().clone());
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.walker.getStatus() == WalkStatus.ARRIVED, 200);
			int arrived = searches.get();
			assertTrue(arrived >= 1, "the walker never searched");
			// Less than 1 block from the last goal given: no new search.
			goal.set(at(structure, 0.5, 3));
			PaperServer.awaitTicks(10);
			goal.set(at(structure, 0.9, 3));
			PaperServer.awaitTicks(10);
			assertEquals(arrived, searches.get(), "searched again while the goal moved less than 1 block");
			assertEquals(WalkStatus.ARRIVED, PaperServer.onMain(() -> running.walker.getStatus()));
			// 1.5 blocks from the last goal given: one new search.
			goal.set(at(structure, 1.5, 3));
			PaperServer.awaitTicks(20);
			assertEquals(arrived + 1, searches.get(), "not one new search once the goal moved 1 block or more");
			assertNull(PaperServer.onMain(() -> running.error), "the tick threw");
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aStuckWalkerRestartsOnTheSameGoalWhileTheTargetIsOutOfReach() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 6, -6));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var searches = new AtomicInteger();
			var finder = PaperServer.onMain(() -> new CountingFinder(finder(), searches));
			// In mid-air, never reached: the walker gets stuck, and the goal never moves.
			var goal = at(structure, 0, 3).add(0, 6, 0);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning((self, t, standoff) -> goal.clone());
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.walker.getStatus() == WalkStatus.STUCK, 200);
			int stuck = searches.get();
			int stuckAt = running.ticks;
			assertTrue(stuck >= 1, "the walker never searched");
			// Searches land asynchronously: wait for two restarts, however long they take.
			PaperServer.awaitUntil(() -> searches.get() >= stuck + 2, 250);
			int restarts = searches.get() - stuck;
			int elapsed = running.ticks - stuckAt;
			assertTrue(restarts <= elapsed / MeleeController.RETRY_TICKS + 1,
					restarts + " restarts in " + elapsed + " ticks: more than one per " + MeleeController.RETRY_TICKS);
			assertNull(PaperServer.onMain(() -> running.error), "the tick threw");
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aStuckWalkerRestartsWhileTheTargetIsBehindAWallInReach() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			// A 2-high, 1-thick stone wall at dz 1, between the bots at dz 0 and dz 2.
			PaperServer.onMain(() -> structure.platform().fill(-4, FEET_Y, 1, 4, FEET_Y + 1, 1));
			var target = spawn(roster, TARGET, at(structure, 0, 2));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(30);
			var searches = new AtomicInteger();
			var finder = PaperServer.onMain(() -> new CountingFinder(finder(), searches));
			// Straight above the melee bot, never reached: it gets stuck where it stands.
			var goal = at(structure, 0, 0).add(0, 6, 0);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning((self, t, standoff) -> goal.clone());
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.walker.getStatus() == WalkStatus.STUCK, 200);
			int stuck = searches.get();
			int stuckAt = running.ticks;
			assertTrue(stuck >= 1, "the walker never searched");
			PaperServer.onMain(() -> {
				double reach = melee.body().getEntityReach() - MeleeController.REACH_MARGIN;
				double eyeToBox = distance(melee.player().getEyeLocation().toVector(),
						target.player().getBoundingBox());
				assertTrue(eyeToBox <= reach, "the target is out of reach: " + eyeToBox);
				assertFalse(melee.body().hasLineOfSight(target.player()), "the wall does not block the sight");
				return null;
			});
			// Searches land asynchronously: wait for two restarts, however long they take.
			PaperServer.awaitUntil(() -> searches.get() >= stuck + 2, 250);
			int restarts = searches.get() - stuck;
			int elapsed = running.ticks - stuckAt;
			assertTrue(restarts >= 2, "fewer than 2 restarts: " + restarts);
			assertTrue(restarts <= elapsed / MeleeController.RETRY_TICKS + 1,
					restarts + " restarts in " + elapsed + " ticks: more than one per " + MeleeController.RETRY_TICKS);
			assertEquals(List.of(), running.hits, "hit through the wall");
			assertNull(PaperServer.onMain(() -> running.error), "the tick threw");
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aStuckWalkerDoesNotRestartWhileItCanHitTheTarget() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			// A wall behind the target: knockback cannot push it out of reach.
			PaperServer.onMain(() -> structure.platform().fill(-1, FEET_Y, 3, 1, FEET_Y + 2, 3));
			var target = spawn(roster, TARGET, at(structure, 0, 2));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var searches = new AtomicInteger();
			var finder = PaperServer.onMain(() -> new CountingFinder(finder(), searches));
			// Straight above the melee bot, never reached: it gets stuck where it stands.
			var goal = at(structure, 0, 0).add(0, 6, 0);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setPositioning((self, t, standoff) -> goal.clone());
				f.controller.engage(f.target.player());
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.walker.getStatus() == WalkStatus.STUCK, 200);
			int stuck = searches.get();
			PaperServer.awaitTicks(MeleeController.RETRY_TICKS * 3);
			assertFalse(running.hits.isEmpty(), "the target was never in reach");
			assertEquals(stuck, searches.get(), "a stuck walker restarted while it could hit the target");
			assertNull(PaperServer.onMain(() -> running.error), "the tick threw");
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aDisengagedControllerLeavesTheLookToTheWalker() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 6, 0));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var south = at(structure, 0, -8);
			var north = at(structure, 0, 8);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			final int disengageAt = 30;
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				// Walk away from the target, so the look (at the target, east) and the
				// walker's heading (south) differ.
				f.controller.setPositioning((self, t, standoff) -> south.clone());
				f.controller.engage(f.target.player());
				f.before = g -> {
					if (g.ticks == disengageAt) {
						g.controller.disengage();
						g.afterDisengage = g.walker.getStatus();
						g.walker.walkTo(north, finder, PathRule.ANY);
					}
				};
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= disengageAt + 20, 400);
			PaperServer.onMain(() -> {
				assertFalse(running.controller.isEngaged());
				assertEquals(WalkStatus.IDLE, running.afterDisengage, "disengage did not stop the walker");
				// Before disengaging: the controller's aim, not the walker's look.
				int engagedWalking = 0;
				for (int i = 10; i < disengageAt; i++) {
					var heading = running.headings.get(i);
					if (heading != null) {
						engagedWalking++;
						assertTrue(angle(running.looks.get(i)[0], heading) > 45,
								"the walker's look won while engaged, at tick " + i);
					}
				}
				assertTrue(engagedWalking > 0, "the walker never walked while engaged");
				// Recorded at the start of a tick: the state of the tick before. From the
				// tick after disengaging, the look is the walker's.
				for (int i = disengageAt + 1; i < running.ticks; i++) {
					var heading = running.headings.get(i);
					if (heading == null) {
						continue;
					}
					assertTrue(angle(running.looks.get(i)[0], heading) < 1,
							"the look does not follow the walker at tick " + i + ": " + running.looks.get(i)[0] + " vs "
									+ heading);
				}
				return null;
			});
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void aDeadTargetDisengages() throws Exception {
		var roster = roster();
		var structure = structure();
		Fight fight = null;
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 6, 0));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			PaperServer.awaitTicks(20);
			var finder = PaperServer.onMain(MeleeControllerIT::finder);
			fight = start(() -> new Fight(melee, target, finder, null), f -> {
				f.controller.setStandoff(3);
				f.controller.engage(f.target.player());
				f.before = g -> {
					if (g.ticks == 10) {
						g.target.player().setHealth(0);
					}
				};
			});
			var running = fight;
			PaperServer.awaitUntil(() -> running.ticks >= 15, 200);
			PaperServer.onMain(() -> {
				assertFalse(running.controller.isEngaged(), "still engaged on a dead target");
				assertNull(running.controller.getTarget());
				assertEquals(WalkStatus.IDLE, running.walker.getStatus(), "the walker still walks");
				return null;
			});
		} finally {
			cleanUp(roster, fight);
			clear(structure);
		}
	}

	@Test
	void badCallsAreRejected() throws Exception {
		var roster = roster();
		var structure = structure();
		try {
			PaperServer.onMain(() -> structure.platform());
			var target = spawn(roster, TARGET, at(structure, 3, 0));
			var melee = spawn(roster, MELEE, at(structure, 0, 0));
			var controller = PaperServer.onMain(() -> {
				var walker = new PathWalker(melee.body());
				var finder = finder();
				assertThrows(IllegalArgumentException.class,
						() -> new MeleeController(null, walker, finder, PathRule.ANY));
				assertThrows(IllegalArgumentException.class,
						() -> new MeleeController(melee.body(), null, finder, PathRule.ANY));
				assertThrows(IllegalArgumentException.class,
						() -> new MeleeController(melee.body(), walker, null, PathRule.ANY));
				assertThrows(IllegalArgumentException.class,
						() -> new MeleeController(melee.body(), walker, finder, null));
				var built = new MeleeController(melee.body(), walker, finder, PathRule.ANY);
				assertThrows(IllegalArgumentException.class, () -> built.engage(null));
				assertThrows(IllegalArgumentException.class, () -> built.setPositioning(null));
				assertThrows(IllegalArgumentException.class, () -> built.setStandoff(-1));
				assertThrows(IllegalArgumentException.class, () -> built.setStandoff(Double.NaN));
				assertThrows(IllegalArgumentException.class, () -> built.setStandoff(Double.POSITIVE_INFINITY));
				assertFalse(built.isEngaged());
				// Ticking a disengaged controller writes nothing and does not fail.
				built.tick();
				return built;
			});
			assertThrows(IllegalStateException.class, () -> controller.engage(target.player()));
			assertThrows(IllegalStateException.class, controller::tick);
			assertThrows(IllegalStateException.class, controller::disengage);
		} finally {
			cleanUp(roster);
			clear(structure);
		}
	}

	/** @return the absolute difference of two yaws, in degrees, in 0-180 */
	private static double angle(float a, float b) {
		double d = Math.abs(((a - b) % 360 + 360) % 360);
		return Math.min(d, 360 - d);
	}
}
