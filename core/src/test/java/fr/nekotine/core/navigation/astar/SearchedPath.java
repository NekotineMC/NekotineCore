package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.HintedPathResult;
import fr.nekotine.core.navigation.Pace;
import fr.nekotine.core.navigation.PathRule;
import fr.nekotine.core.navigation.physics.BlockModel;
import org.bukkit.Location;

/**
 * Gives tests outside this package the search's own path, over blocks they make
 * up, without a server.
 */
public final class SearchedPath {

	/** The blocks a search reads. */
	public interface Blocks {
		BlockModel.Reading read(int x, int y, int z);

		BlockModel.Footprint footprint(int x, int y, int z);

		boolean climbable(int x, int y, int z);

		int climbFaces(int x, int y, int z);
	}

	private SearchedPath() {
	}

	/** Between two feet blocks. */
	public static HintedPathResult find(Blocks blocks, PathRule rule, Pace pace, Location from, Location to) {
		var grid = new CellGrid() {
			@Override
			public Cell cell(int x, int y, int z) {
				return SnapshotView.cellOf(blocks.read(x, y, z).kind());
			}

			@Override
			public int faces(int x, int y, int z) {
				return blocks.read(x, y, z).faces();
			}

			@Override
			public double low(int x, int y, int z) {
				return blocks.read(x, y, z).low();
			}

			@Override
			public double high(int x, int y, int z) {
				return blocks.read(x, y, z).high();
			}

			@Override
			public double bottom(int x, int y, int z) {
				return blocks.read(x, y, z).bottom();
			}

			@Override
			public boolean climbable(int x, int y, int z) {
				return blocks.climbable(x, y, z);
			}

			@Override
			public int climbFaces(int x, int y, int z) {
				return blocks.climbFaces(x, y, z);
			}

			@Override
			public BlockModel.Footprint footprint(int x, int y, int z) {
				return blocks.footprint(x, y, z);
			}
		};
		return new AStarPath(from.getWorld(),
				AStarSearchFixture.search(grid, rule, pace,
						new AStarSearchFixture.Point(from.getBlockX(), from.getBlockY(), from.getBlockZ()),
						new AStarSearchFixture.Point(to.getBlockX(), to.getBlockY(), to.getBlockZ())));
	}
}
