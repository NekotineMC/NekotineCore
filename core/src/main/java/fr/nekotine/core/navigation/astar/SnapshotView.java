package fr.nekotine.core.navigation.astar;

import fr.nekotine.core.navigation.BlockView;
import fr.nekotine.core.navigation.astar.BlockModel.Kind;
import fr.nekotine.core.navigation.astar.BlockModel.Reading;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.MossyCarpet;

/**
 * The blocks of a box of a world, read from chunk snapshots taken on the main
 * thread: the only world access of an off-thread search. Positions outside the
 * box, or in a chunk that was not loaded, read as {@code null} and
 * {@link Cell#BLOCKED}. Blocks are read by {@link BlockModel}, each distinct
 * block state once per view (its collision shape is the state's own, never read
 * from the world). Thread-safe once built, so any thread may read it.
 */
final class SnapshotView implements BlockView, CellGrid {

	private final World world;
	private final int minX;
	private final int minY;
	private final int minZ;
	private final int maxX;
	private final int maxY;
	private final int maxZ;
	private final int chunkX;
	private final int chunkZ;
	private final int chunksAlongX;
	private final ChunkSnapshot[] chunks;
	private final ConcurrentHashMap<BlockData, Reading> readings = new ConcurrentHashMap<>();

	private final ConcurrentHashMap<BlockData, BlockModel.Footprint> footprints = new ConcurrentHashMap<>();

	private final ConcurrentHashMap<BlockData, Integer> climbFaces = new ConcurrentHashMap<>();

	private SnapshotView(World world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
			ChunkSnapshot[] chunks, int chunksAlongX) {
		this.world = world;
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.maxX = maxX;
		this.maxY = maxY;
		this.maxZ = maxZ;
		this.chunkX = minX >> 4;
		this.chunkZ = minZ >> 4;
		this.chunksAlongX = chunksAlongX;
		this.chunks = chunks;
	}

	/**
	 * Snapshots the loaded chunks over a box, bounds inclusive, clamped to the
	 * world height; never loads a chunk. Main thread only.
	 */
	static SnapshotView take(World world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		int lowY = Math.max(minY, world.getMinHeight());
		int highY = Math.min(maxY, world.getMaxHeight() - 1);
		int alongX = (maxX >> 4) - (minX >> 4) + 1;
		int alongZ = (maxZ >> 4) - (minZ >> 4) + 1;
		var chunks = new ChunkSnapshot[alongX * alongZ];
		for (int i = 0; i < alongX; i++) {
			for (int j = 0; j < alongZ; j++) {
				int cx = (minX >> 4) + i;
				int cz = (minZ >> 4) + j;
				if (world.isChunkLoaded(cx, cz)) {
					chunks[j * alongX + i] = world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false);
				}
			}
		}
		return new SnapshotView(world, minX, lowY, minZ, maxX, highY, maxZ, chunks, alongX);
	}

	@Override
	public BlockData getBlockData(int x, int y, int z) {
		if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
			return null;
		}
		var chunk = chunks[((z >> 4) - chunkZ) * chunksAlongX + (x >> 4) - chunkX];
		return chunk == null ? null : chunk.getBlockData(x & 15, y, z & 15);
	}

	@Override
	public Cell cell(int x, int y, int z) {
		return cellOf(reading(x, y, z).kind());
	}

	@Override
	public int faces(int x, int y, int z) {
		return reading(x, y, z).faces();
	}

	@Override
	public double low(int x, int y, int z) {
		return reading(x, y, z).low();
	}

	@Override
	public double high(int x, int y, int z) {
		return reading(x, y, z).high();
	}

	@Override
	public double bottom(int x, int y, int z) {
		return reading(x, y, z).bottom();
	}

	@Override
	public BlockModel.Footprint footprint(int x, int y, int z) {
		var data = getBlockData(x, y, z);
		// The very constant: a panel or scaffolding under a carpet, see #reading.
		if (data == null || reading(x, y, z) == Reading.FULL_FLOOR) {
			return BlockModel.Footprint.FULL;
		}
		return footprints.computeIfAbsent(data, d -> {
			var footprint = BlockModel.footprint(d, world);
			return footprint == null ? BlockModel.Footprint.FULL : footprint;
		});
	}

	@Override
	public boolean climbable(int x, int y, int z) {
		var data = getBlockData(x, y, z);
		if (data == null) {
			return false;
		}
		// Tag.CLIMBABLE holds scaffolding, but a body there only descends while
		// sneaking: it does not slide on its own.
		var material = data.getMaterial();
		return material != Material.SCAFFOLDING && Tag.CLIMBABLE.isTagged(material);
	}

	@Override
	public int climbFaces(int x, int y, int z) {
		var data = getBlockData(x, y, z);
		// BlockModel reads 0 for a block that is not climbable, so a body there
		// presses nothing (scaffolding included, see #climbable).
		return data == null ? 0 : climbFaces.computeIfAbsent(data, d -> BlockModel.climbFaces(d, world));
	}

	/**
	 * @return the block at that position as {@link BlockModel} reads it, but for a
	 *         carpet on something other than a floor, which reads open there: a
	 *         body under it is lifted onto it by its step height (Story 7.29). On a
	 *         scaffolding block or an open trapdoor, which hold a body, the two are
	 *         one full floor; on anything else the carpet blocks.
	 */
	Reading reading(int x, int y, int z) {
		var reading = ownReading(x, y, z);
		if (carpet(x, y, z)) {
			var under = ownReading(x, y - 1, z).kind();
			return under == Kind.FLOOR || under == Kind.SCAFFOLD || under == Kind.EDGE && !climbable(x, y - 1, z)
					? reading
					: Reading.BLOCKED;
		}
		boolean holds = reading.kind() == Kind.SCAFFOLD || reading.kind() == Kind.EDGE && !climbable(x, y, z);
		return holds && carpet(x, y + 1, z) ? Reading.FULL_FLOOR : reading;
	}

	/** Each distinct block state is read once. */
	private Reading ownReading(int x, int y, int z) {
		var data = getBlockData(x, y, z);
		return data == null ? Reading.BLOCKED : readings.computeIfAbsent(data, d -> BlockModel.read(d, world));
	}

	private boolean carpet(int x, int y, int z) {
		var data = getBlockData(x, y, z);
		if (data instanceof MossyCarpet moss) {
			// What grows up the walls beside it is not solid.
			return moss.isBottom();
		}
		return data != null
				&& (Tag.WOOL_CARPETS.isTagged(data.getMaterial()) || data.getMaterial() == Material.MOSS_CARPET);
	}

	/** @return the search's cell for a {@link BlockModel} kind */
	static Cell cellOf(Kind kind) {
		return switch (kind) {
			case FLOOR -> Cell.SOLID;
			case OPEN -> Cell.OPEN;
			case DOOR -> Cell.DOOR;
			case EDGE -> Cell.EDGE;
			case BLOCKED -> Cell.BLOCKED;
			case POST -> Cell.POST;
			case SCAFFOLD -> Cell.SCAFFOLD;
			case LIQUID -> Cell.LIQUID;
		};
	}
}
