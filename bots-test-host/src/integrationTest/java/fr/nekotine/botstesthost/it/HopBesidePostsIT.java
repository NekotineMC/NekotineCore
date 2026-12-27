package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotMovementIT.FLOOR_Y;
import static fr.nekotine.botstesthost.it.HopRunner.RUN_UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import fr.nekotine.botstesthost.it.HopRunner.Route;
import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathMove;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.WalkStatus;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Slab;
import org.junit.jupiter.api.Test;

/**
 * Straight hops onto a landing in front of a glass pane, with something in the
 * column the body comes down from that it does not touch, on the search's own
 * paths, from starts spread over a stride.
 */
class HopBesidePostsIT {

	private static final int TAKE_OFF_X = -5;
	private static final int[] LANES = {-9, -3, 3};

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

	@Test
	void aHopOverWaterBesideItsLandingLands() throws Exception {
		assertLands(Beside.WATER, 3);
	}

	@Test
	void aHopOverAFenceBesideItsLandingLands() throws Exception {
		assertLands(Beside.A_FENCE_BELOW, 2);
		assertLands(Beside.A_FENCE_BELOW, 3);
	}

	@Test
	void aHopUpUnderASlabLands() throws Exception {
		assertLands(Beside.A_SLAB_OVERHEAD, 2);
	}

	/**
	 * Out of a turn many miss, with posts or without, and it is known: only the
	 * straight run-up is asserted.
	 */
	@Test
	void aHopUpPastALadderLandsFromAStraightRunUp() throws Exception {
		assertLands(Beside.A_LADDER_OVERHEAD, 2);
		assertLands(Beside.A_LADDER_OVERHEAD, 3);
	}

	/**
	 * @param a
	 *            how many blocks from the take-off the landing is
	 */
	private static void assertLands(Beside beside, int a) throws Exception {
		int landingY = switch (beside) {
			case WATER, A_FENCE_BELOW -> 0;
			case A_SLAB_OVERHEAD, A_LADDER_OVERHEAD -> 2;
		};
		var failures = new ArrayList<String>();
		try (var runner = new HopRunner(TAKE_OFF_X, FLOOR_Y, -90, LANES)) {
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
			for (var drive : runner.walk(paths, Pace.FASTEST, 10, (lane, back) -> runner.at(lane, back, 1, 0))) {
				if (drive.walker.getStatus() != WalkStatus.ARRIVED || drive.lowest() < Math.min(1, landingY) - 0.1) {
					failures.add("start " + drive.start + ": " + drive.walker.getStatus() + drive.track());
				}
			}
		}
		assertEquals(List.of(), failures, beside + ", " + a + " out");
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
