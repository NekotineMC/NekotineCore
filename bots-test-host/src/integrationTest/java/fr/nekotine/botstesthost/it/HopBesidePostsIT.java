package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.HopRunner.RUN_UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import fr.nekotine.botstesthost.it.HopRunner.Route;
import fr.nekotine.botstesthost.it.HopRunner.Size;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.WalkStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Slab;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Hops onto a landing in front of posts, on the search's own paths, from starts
 * spread over a stride: straight ones, with something in the column the body
 * comes down from that it does not touch, and diagonal ones with air behind the
 * posts.
 */
class HopBesidePostsIT {

	private static final int TAKE_OFF_X = -5;
	private static final int[] LANES = {-9, -3, 3};

	/** Ticks a body is watched once its walk is over: it may slide off. */
	private static final int REST_TICKS = 30;

	private enum Beside {
		/** One level down, water beside the landing, at its level. */
		WATER,
		/** One level down, a fence one block under that column. */
		A_FENCE_BELOW,
		/** Half a block up, a slab at the head's level of that column. */
		A_SLAB_OVERHEAD,
		/** One block up, a ladder there. */
		A_LADDER_OVERHEAD
	}

	@ParameterizedTest
	@EnumSource
	void aHopOverWaterBesideItsLandingLands(Size size) throws Exception {
		assertLands(size, Beside.WATER, 3);
	}

	@ParameterizedTest
	@EnumSource
	void aHopOverAFenceBesideItsLandingLands(Size size) throws Exception {
		assertLands(size, Beside.A_FENCE_BELOW, 2);
		assertLands(size, Beside.A_FENCE_BELOW, 3);
	}

	@ParameterizedTest
	@EnumSource
	void aHopUpUnderASlabLands(Size size) throws Exception {
		assertLands(size, Beside.A_SLAB_OVERHEAD, 2);
	}

	/**
	 * Out of a turn many miss, with posts or without, and it is known: only the
	 * straight run-up is asserted.
	 */
	@ParameterizedTest
	@EnumSource
	void aHopUpPastALadderLandsFromAStraightRunUp(Size size) throws Exception {
		assertLands(size, Beside.A_LADDER_OVERHEAD, 2);
		assertLands(size, Beside.A_LADDER_OVERHEAD, 3);
	}

	@ParameterizedTest
	@EnumSource
	void aDiagonalHopWithAirBehindItsPostsLandsFromAStraightRunUp(Size size) throws Exception {
		assertDiagonalsLand(size, false, new HopRunner(size, TAKE_OFF_X, FLOOR_Y, -90, LANES));
	}

	@ParameterizedTest
	@EnumSource
	void aDiagonalHopWithAirBehindItsPostsLandsOutOfATurn(Size size) throws Exception {
		assertDiagonalsLand(size, true, new HopRunner(size, TAKE_OFF_X, FLOOR_Y, 0, -5, 5));
	}

	/**
	 * Hops of 3 by 1, 1 by 3 and 2 by 2 blocks, and one of 1 by 1 round a pillar,
	 * onto a fence and onto a pane.
	 *
	 * @param turns
	 *            whether the run-up comes along z, and the body turns on the
	 *            take-off, else along x
	 */
	private static void assertDiagonalsLand(Size size, boolean turns, HopRunner newRunner) throws Exception {
		var failures = new ArrayList<String>();
		try (var runner = newRunner) {
			runner.spawnBodies();
			for (int[] hop : new int[][]{{3, 1}, {1, 3}, {2, 2}, {1, 1}}) {
				int a = hop[0];
				int l = hop[1];
				var pane = (MultipleFacing) Material.GLASS_PANE.createBlockData();
				for (var face : a >= l
						? List.of(BlockFace.NORTH, BlockFace.SOUTH)
						: List.of(BlockFace.EAST, BlockFace.WEST)) {
					pane.setFace(face, true);
				}
				// Out of a turn round the pillar, 2 starts of 28 fly along the fence, past the
				// lone post, and off the landing's far side
				for (var post : turns && a == 1 && l == 1
						? List.of(pane)
						: List.of(Material.OAK_FENCE.createBlockData(), pane)) {
					var course = a + " by " + l + ", " + post.getAsString();
					var paths = runner.search(Pace.FASTEST, lane -> {
						for (int back = -RUN_UP; back <= 0; back++) {
							runner.put(lane, turns ? 0 : back, 1, turns ? back : 0);
						}
						if (a == 1 && l == 1) {
							runner.put(lane, 1, 2, 0);
							runner.put(lane, 1, 3, 0);
						}
						runner.put(lane, a, 1, l);
						for (int y = 1; y <= 2; y++) {
							var block = runner.at(lane, a, y, l).getBlock();
							block.setBlockData(post, false);
							runner.structure.placed.add(block);
						}
						var takeOff = runner.at(lane, 0, 1, 0);
						int takeOffX = takeOff.getBlockX();
						int takeOffZ = takeOff.getBlockZ();
						// Off the end of the run-up alone
						PathRule rule = turns
								? (view, x, y, z) -> x == takeOffX || z >= takeOffZ
								: (view, x, y, z) -> z == takeOffZ || x >= takeOffX;
						return new Route(runner.at(lane, turns ? 0 : -RUN_UP, 1, turns ? -RUN_UP : 0),
								runner.at(lane, a, 1, l), rule);
					});
					for (var path : paths) {
						int last = path.getPoints().size() - 1;
						var hinted = (HintedPathResult) path;
						assertEquals(PathMove.PARKOUR, hinted.getMove(last), course + ": " + path.getPoints());
						assertNotNull(hinted.getHop(last).band(), course + ": " + hinted.getHop(last));
					}
					for (var failure : runner.walk(paths, Pace.FASTEST, REST_TICKS,
							(lane, back) -> runner.at(lane, turns ? 0 : back, 1, turns ? back : 0),
							drive -> drive.walker.getStatus() == WalkStatus.ARRIVED && drive.lowest() >= 0.9)) {
						failures.add(course + ", " + failure);
					}
				}
			}
		}
		HopRunner.assertOnlyKnownMisses(size, turns ? "posts-diagonal-turn" : "posts-diagonal", failures);
	}

	/**
	 * @param a
	 *            how many blocks from the take-off the landing is
	 */
	private static void assertLands(Size size, Beside beside, int a) throws Exception {
		int landingY = switch (beside) {
			case WATER, A_FENCE_BELOW -> 0;
			case A_SLAB_OVERHEAD, A_LADDER_OVERHEAD -> 2;
		};
		var failures = new ArrayList<String>();
		try (var runner = new HopRunner(size, TAKE_OFF_X, FLOOR_Y, -90, LANES)) {
			runner.spawnBodies();
			var paths = runner.search(Pace.FASTEST, lane -> {
				for (int back = -RUN_UP; back <= 0; back++) {
					runner.put(lane, back, 1, 0);
				}
				switch (beside) {
					case WATER, A_FENCE_BELOW -> {
						set(runner, lane, a, -1, Material.STONE.createBlockData());
						set(runner, lane, a, 1, pane());
						if (beside == Beside.WATER) {
							set(runner, lane, a - 1, 0, Material.WATER.createBlockData());
						} else {
							set(runner, lane, a - 1, -1, Material.OAK_FENCE.createBlockData());
						}
					}
					case A_SLAB_OVERHEAD, A_LADDER_OVERHEAD -> {
						set(runner, lane, a, 2, pane());
						set(runner, lane, a, 3, pane());
						if (beside == Beside.A_SLAB_OVERHEAD) {
							set(runner, lane, a, 1, slab(Slab.Type.BOTTOM));
							for (int x = 0; x < a; x++) {
								set(runner, lane, x, 3, slab(Slab.Type.TOP));
							}
						} else {
							set(runner, lane, a, 1, Material.STONE.createBlockData());
							var ladder = (Ladder) Material.LADDER.createBlockData();
							ladder.setFacing(BlockFace.NORTH);
							set(runner, lane, a - 1, 3, ladder);
						}
					}
				}
				return new Route(runner.at(lane, -RUN_UP, 1, 0), runner.at(lane, a, landingY, 0), PathRule.ANY);
			});
			for (var path : paths) {
				int last = path.getPoints().size() - 1;
				var hinted = (HintedPathResult) path;
				assertEquals(PathMove.PARKOUR, hinted.getMove(last), beside + ": " + path.getPoints());
				assertNotNull(hinted.getHop(last).band(), "not beside the pane: " + hinted.getHop(last));
			}
			for (var failure : runner.walk(paths, Pace.FASTEST, 10, (lane, back) -> runner.at(lane, back, 1, 0),
					drive -> drive.walker.getStatus() == WalkStatus.ARRIVED
							&& drive.lowest() >= Math.min(1, landingY) - 0.1)) {
				failures.add(beside + ", " + a + " out, " + failure);
			}
		}
		HopRunner.assertOnlyKnownMisses(size, "posts-" + beside.name().toLowerCase(Locale.ROOT) + "-" + a, failures);
	}

	private static void set(HopRunner runner, int lane, int a, int y, BlockData data) {
		var block = runner.at(lane, a, y, 0).getBlock();
		block.setBlockData(data, false);
		runner.structure.placed.add(block);
	}

	private static BlockData pane() {
		var pane = (MultipleFacing) Material.GLASS_PANE.createBlockData();
		pane.setFace(BlockFace.NORTH, true);
		pane.setFace(BlockFace.SOUTH, true);
		return pane;
	}

	private static BlockData slab(Slab.Type type) {
		var slab = (Slab) Material.STONE_SLAB.createBlockData();
		slab.setType(type);
		return slab;
	}
}
