package io.github.srjefers.olivine.game;

import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.LevelBuilder;
import io.github.srjefers.olivine.lod.Spans;
import java.util.Arrays;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * Turns a chunk snapshot into columns: level 0 here, one column per block,
 * and from it the coarser levels, which {@link LevelBuilder} makes. Runs on
 * a worker; one builder per thread, because it keeps its working arrays
 * between chunks.
 *
 * <p>A column is walked from the top down. Blocks that touch each other make
 * one run. A run is cut into spans where the colour changes, but only where
 * that can be seen: next to an open block on one of the four sides. Rock
 * that is closed in on all sides stays in the span above it, whatever it is
 * made of, so flat ground costs one span per column.
 *
 * <p>Empty blocks that no sky light reaches are dark. A run of them in a
 * column is a cave when a block lies right above it, another right below
 * it, and it is no taller than {@link #CAVE_LIMIT}. A cave cannot be seen
 * from far away, so it counts as closed-in rock; without this every cave
 * would be meshed. A dark run that is taller, or has nothing under it, is
 * the space under floating land or under a wide roof. It stays empty, and
 * what is above it is drawn floating, with its underside. In a dimension
 * without sky light nothing is filled.
 */
public final class ColumnBuilder {
	/**
	 * The tallest run of dark empty blocks that is filled as a cave. Lower,
	 * and the insides of more caves are built; higher, and a wide platform
	 * that far above the ground gets a solid base. In the benchmark 64 costs
	 * the same as no limit at all, 32 costs 5% more quads and 16 costs 17%;
	 * the figures are in docs/results/fixes-before-phase-2.md.
	 */
	public static final int CAVE_LIMIT = Integer.getInteger("olivine.debug.caveLimit", 64);

	/** An empty block that is not part of a cave, or any empty block where sky light is not known. */
	private static final int OPEN = -1;
	/** An empty block inside a cave. */
	private static final int FILLED = Integer.MIN_VALUE;
	// A cover block with state number n is stored as -2 - n. Any other value is the state number of a solid block.

	// What fillCaves knows about each column while it walks down: one of the two values below, or the
	// height of the highest block of a dark run that has a block right above it.
	private static final int BLOCK_ABOVE = -1;
	private static final int NO_ROOF = -2;

	private int[] cells = new int[0];
	private final int[] above = new int[ChunkColumns.SIZE * ChunkColumns.SIZE];
	private final long[] column = new long[ChunkColumns.MAX_SPANS];
	private long[] out = new long[2048];
	private final LevelBuilder levels = new LevelBuilder();

	// The snapshot's light, resolved per light section for the chunk being built.
	private DataLayer[] sky;
	private DataLayer[] block;
	private boolean skyKnown;
	private int lightBelow;
	private int height;

	/** How long the last build spent on the levels above 0, in nanoseconds. */
	public long levelsNs;

	public ChunkColumns build(ChunkSnapshot snapshot, BlockTable table) {
		int sections = snapshot.states.length;
		this.height = Math.min(sections * 16, Spans.MAX_HEIGHT);
		if (this.cells.length < sections * 4096) {
			this.cells = new int[sections * 4096];
		}
		this.sky = snapshot.sky;
		this.block = snapshot.block;
		this.skyKnown = snapshot.lit && snapshot.sky != null;
		this.lightBelow = snapshot.lightSectionsBelow;

		try {
			return this.buildLit(snapshot, table, sections);
		} finally {
			// The light layers belong to the snapshot; a worker keeps no chunk's data past its build.
			this.sky = null;
			this.block = null;
		}
	}

	private ChunkColumns buildLit(ChunkSnapshot snapshot, BlockTable table, int sections) {
		this.decode(snapshot, table);
		if (this.skyKnown) {
			this.fillCaves(sections);
		}

		short[] start = new short[ChunkColumns.SIZE * ChunkColumns.SIZE + 1];
		int total = 0;
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				start[z * 16 + x] = (short) total;
				int count = this.walk(x, z, table.color, table.treeMark);
				if (this.out.length < total + count) {
					this.out = Arrays.copyOf(this.out, Math.max(this.out.length * 2, total + count));
				}
				System.arraycopy(this.column, 0, this.out, total, count);
				total += count;
			}
		}
		start[start.length - 1] = (short) total;
		// Level 0 is done; the coarser levels are made from it.
		long levelsStart = System.nanoTime();
		ChunkColumns columns = this.levels.build(snapshot.chunkX, snapshot.chunkZ, start, Arrays.copyOf(this.out, total), table.color);
		this.levelsNs = System.nanoTime() - levelsStart;
		return columns;
	}

	/** Writes one number per block into {@link #cells}, in y, z, x order. */
	private void decode(ChunkSnapshot snapshot, BlockTable table) {
		byte[] kind = table.kind;
		for (int s = 0; s < snapshot.states.length; s++) {
			PalettedContainer<BlockState> container = snapshot.states[s];
			int i = s * 4096;
			if (container == null) {
				Arrays.fill(this.cells, i, i + 4096, OPEN);
				continue;
			}
			// Neighbouring blocks are very often the same state; look each state up once per streak.
			BlockState last = null;
			int lastCell = OPEN;
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = container.get(x, y, z);
						if (state != last) {
							last = state;
							int id = Block.getId(state);
							byte k = id < kind.length ? kind[id] : BlockTable.EMPTY;
							lastCell = k == BlockTable.SOLID ? id : k == BlockTable.COVER ? -2 - id : OPEN;
						}
						this.cells[i++] = lastCell;
					}
				}
			}
		}
	}

	/** Marks the caves of every column as {@link #FILLED}. Goes through the chunk from the top down, one layer at a time. */
	private void fillCaves(int sections) {
		int[] above = this.above;
		// Nothing lies above the top of the world, so a dark run that starts there has no roof.
		Arrays.fill(above, NO_ROOF);
		for (int s = sections - 1; s >= 0; s--) {
			int lightSection = s + this.lightBelow;
			DataLayer layer = this.skyLayer(lightSection);
			// A section without data of its own takes the bottom layer of the first one above that has some.
			boolean borrowed = lightSection < 0 || lightSection >= this.sky.length || this.sky[lightSection] == null;
			for (int y = 15; y >= 0; y--) {
				if (layer == null && y < 15 && y > 0) {
					// No data here or anywhere above: full sky light, so no block of this section is dark.
					// Its top layer ends the runs that reach it and its bottom layer is what lies above
					// the next section; the layers between change nothing.
					continue;
				}
				int blockY = s * 16 + y;
				int i = blockY * 256;
				int lightY = borrowed ? 0 : y;
				for (int c = 0; c < 256; c++, i++) {
					int cell = this.cells[i];
					if (cell < 0 && layer != null && layer.get(c & 15, lightY, c >> 4) == 0) {
						if (above[c] == BLOCK_ABOVE) {
							above[c] = blockY;
						}
						continue;
					}
					int top = above[c];
					if (top >= 0 && cell >= 0 && top - blockY <= CAVE_LIMIT) {
						// A dark run with a block above it ends on a block: a cave.
						for (int j = i + 256, last = top * 256 + c; j <= last; j += 256) {
							this.cells[j] = FILLED;
						}
					}
					above[c] = cell >= 0 ? BLOCK_ABOVE : NO_ROOF;
				}
			}
		}
		// A run still open here reaches the bottom of the world with nothing under it, and stays empty.
	}

	/** The sky light data that applies to a light section, as the game resolves it; null means full light. */
	private DataLayer skyLayer(int lightSection) {
		for (int i = Math.max(lightSection, 0); i < this.sky.length; i++) {
			if (this.sky[i] != null) {
				return this.sky[i];
			}
		}
		return null;
	}

	/**
	 * Builds the spans of one column into {@link #column} and returns how many there are.
	 *
	 * @param treeMark for each block state, the mark of the part of a tree it is, or 0
	 */
	private int walk(int x, int z, int[] colors, long[] treeMark) {
		int count = 0;
		boolean inRun = false;
		int top = 0;
		// The state the current span shows; -1 until the run reaches a real block.
		int shown = -1;
		int light = 0;
		int cover = -1;
		// The part of a tree the span in hand is made of, as its mark; 0 once anything else stands in it.
		long mark = 0L;
		for (int y = this.height - 1; y >= 0; y--) {
			int cell = this.cells[(y * 16 + z) * 16 + x];
			if (cell >= 0 || cell == FILLED) {
				if (!inRun) {
					inRun = true;
					top = y + 1;
					light = this.lightAt(x, y + 1, z);
					shown = cell >= 0 ? (cover >= 0 ? cover : cell) : -1;
					mark = cell >= 0 ? treeMark[cell] : 0L;
				} else if (cell >= 0) {
					if (shown < 0) {
						shown = cell;
					} else if (mark != 0L && treeMark[cell] != mark || cell != shown && colors[cell] != colors[shown] && count < ChunkColumns.MAX_SPANS - 1
						&& this.sideIsOpen(x, y, z)) {
						// A span of leaves or of logs also ends where they do, in sight or not: leaves thin with
						// distance, a trunk thins one level later, and what is under a tree must not thin with it.
						if (count < ChunkColumns.MAX_SPANS - 1) {
							this.column[count++] = Spans.pack(y + 1, top, shown, light, mark);
							top = y + 1;
							shown = cell;
							mark = treeMark[cell];
						} else {
							mark = 0L;
						}
					}
				} else {
					mark = 0L;
				}
				cover = -1;
			} else {
				if (inRun) {
					inRun = false;
					if (shown >= 0) {
						this.column[count++] = Spans.pack(y + 1, top, shown, light, mark);
						if (count == ChunkColumns.MAX_SPANS) {
							return count;
						}
					}
				}
				cover = cell <= -2 ? -2 - cell : -1;
			}
		}
		if (inRun && shown >= 0) {
			this.column[count++] = Spans.pack(0, top, shown, light, mark);
		}
		return count;
	}

	/** True when one of the four blocks beside this one is open. Beyond the chunk's edge nothing is known, so it counts as open. */
	private boolean sideIsOpen(int x, int y, int z) {
		if (x == 0 || x == 15 || z == 0 || z == 15) {
			return true;
		}
		int i = (y * 16 + z) * 16 + x;
		return isOpen(this.cells[i - 1]) || isOpen(this.cells[i + 1]) || isOpen(this.cells[i - 16]) || isOpen(this.cells[i + 16]);
	}

	private static boolean isOpen(int cell) {
		return cell < 0 && cell != FILLED;
	}

	/** Sky light in the high four bits, block light in the low four. */
	private int lightAt(int x, int y, int z) {
		int skyLight;
		int blockLight = 0;
		int lightSection = (y >> 4) + this.lightBelow;
		if (this.sky == null) {
			skyLight = 0;
		} else if (!this.skyKnown) {
			skyLight = 15;
		} else {
			DataLayer layer = this.skyLayer(lightSection);
			if (layer == null) {
				skyLight = 15;
			} else {
				boolean borrowed = lightSection >= this.sky.length || this.sky[lightSection] == null;
				skyLight = layer.get(x, borrowed ? 0 : y & 15, z);
			}
		}
		if (lightSection < this.block.length && this.block[lightSection] != null) {
			blockLight = this.block[lightSection].get(x, y & 15, z);
		}
		return skyLight << 4 | blockLight;
	}
}
