package io.github.srjefers.olivine.game;

import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.Spans;
import java.util.Arrays;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * Turns a chunk snapshot into columns. Runs on a worker; one builder per
 * thread, because it keeps its working arrays between chunks.
 *
 * <p>A column is walked from the top down. Blocks that touch each other make
 * one run. A run is cut into spans where the colour changes, but only where
 * that can be seen: next to an open block on one of the four sides. Rock
 * that is closed in on all sides stays in the span above it, whatever it is
 * made of, so flat ground costs one span per column.
 *
 * <p>An empty block that no sky light reaches is a cave. It cannot be seen
 * from far away, so it counts as closed-in rock. Without this every cave
 * would be meshed. In a dimension without sky light nothing is filled.
 */
public final class ColumnBuilder {
	/** An empty block that is lit by the sky, or any empty block where sky light is not known. */
	private static final int OPEN = -1;
	/** An empty block that no sky light reaches. */
	private static final int FILLED = Integer.MIN_VALUE;
	// A cover block with state number n is stored as -2 - n. Any other value is the state number of a solid block.

	private int[] cells = new int[0];
	private final long[] column = new long[ChunkColumns.MAX_SPANS];
	private long[] out = new long[2048];

	// The snapshot's light, resolved per light section for the chunk being built.
	private DataLayer[] sky;
	private DataLayer[] block;
	private boolean skyKnown;
	private int lightBelow;
	private int height;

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

		this.decode(snapshot, table);
		if (this.skyKnown) {
			this.fillCaves(sections);
		}

		short[] start = new short[ChunkColumns.SIZE * ChunkColumns.SIZE + 1];
		int total = 0;
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				start[z * 16 + x] = (short) total;
				int count = this.walk(x, z, table.color);
				if (this.out.length < total + count) {
					this.out = Arrays.copyOf(this.out, Math.max(this.out.length * 2, total + count));
				}
				System.arraycopy(this.column, 0, this.out, total, count);
				total += count;
			}
		}
		start[start.length - 1] = (short) total;
		return new ChunkColumns(snapshot.chunkX, snapshot.chunkZ, start, Arrays.copyOf(this.out, total));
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

	private void fillCaves(int sections) {
		for (int s = 0; s < sections; s++) {
			int lightSection = s + this.lightBelow;
			DataLayer layer = this.skyLayer(lightSection);
			if (layer == null) {
				// No data here or anywhere above: full sky light, nothing to fill.
				continue;
			}
			// A section without data of its own takes the bottom layer of the first one above that has some.
			boolean borrowed = lightSection < 0 || lightSection >= this.sky.length || this.sky[lightSection] == null;
			int i = s * 4096;
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++, i++) {
						if (this.cells[i] < 0 && layer.get(x, borrowed ? 0 : y, z) == 0) {
							this.cells[i] = FILLED;
						}
					}
				}
			}
		}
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

	/** Builds the spans of one column into {@link #column} and returns how many there are. */
	private int walk(int x, int z, int[] colors) {
		int count = 0;
		boolean inRun = false;
		int top = 0;
		// The state the current span shows; -1 until the run reaches a real block.
		int shown = -1;
		int light = 0;
		int cover = -1;
		for (int y = this.height - 1; y >= 0; y--) {
			int cell = this.cells[(y * 16 + z) * 16 + x];
			if (cell >= 0 || cell == FILLED) {
				if (!inRun) {
					inRun = true;
					top = y + 1;
					light = this.lightAt(x, y + 1, z);
					shown = cell >= 0 ? (cover >= 0 ? cover : cell) : -1;
				} else if (cell >= 0) {
					if (shown < 0) {
						shown = cell;
					} else if (cell != shown && colors[cell] != colors[shown] && count < ChunkColumns.MAX_SPANS - 1
						&& this.sideIsOpen(x, y, z)) {
						this.column[count++] = Spans.pack(y + 1, top, shown, light);
						top = y + 1;
						shown = cell;
					}
				}
				cover = -1;
			} else {
				if (inRun) {
					inRun = false;
					if (shown >= 0) {
						this.column[count++] = Spans.pack(y + 1, top, shown, light);
						if (count == ChunkColumns.MAX_SPANS) {
							return count;
						}
					}
				}
				cover = cell <= -2 ? -2 - cell : -1;
			}
		}
		if (inRun && shown >= 0) {
			this.column[count++] = Spans.pack(0, top, shown, light);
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
