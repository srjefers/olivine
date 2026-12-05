package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * Builds the quads of one section, 64 x 64 columns, from its chunks' columns.
 * One mesher per worker thread: it keeps its working arrays between sections.
 *
 * <p>A span gets a face on top unless another span of its column rests on
 * it, and one underneath unless it rests on another span or on the bottom of
 * the world. Flat faces at the same height that show the same block in the
 * same light are merged into rectangles.
 *
 * <p>A span gets side faces where the column beside it leaves it uncovered.
 * Side faces that line up along a row of columns are merged into one quad.
 * A chunk that has not been captured counts as empty, so the captured land
 * ends in a wall and is never seen from inside; the section is meshed again
 * when that chunk arrives.
 *
 * <p>Each face is a corner and two edges. Counted from the corner, the edges
 * run: up south then east; down east then south; east up then south; west
 * south then up; south east then up; north up then east. The first edge
 * crossed with the second points out of the face, so every quad is
 * counter-clockwise seen from outside.
 */
public final class SectionMesher {
	private static final int SIZE = LodStore.SECTION_SIZE;
	private static final int GRID = LodStore.GRID;
	/** Side faces of one column, and side faces still growing along a row, at most. */
	private static final int MAX_SIDES = 64;

	// Flat faces waiting to be merged, one long each: face, height, state, light, z, x from the top bit down.
	private long[] flats = new long[2 * SIZE * SIZE];
	private int flatCount;
	private final long[] rows = new long[SIZE];

	// Side faces of the column being looked at.
	private final int[] nowLow = new int[MAX_SIDES];
	private final int[] nowHigh = new int[MAX_SIDES];
	private final int[] nowState = new int[MAX_SIDES];
	private final int[] nowLight = new int[MAX_SIDES];
	private final boolean[] nowUsed = new boolean[MAX_SIDES];
	private int nowCount;
	// Side faces that started at an earlier column of the row and may go on.
	private final int[] openLow = new int[MAX_SIDES];
	private final int[] openHigh = new int[MAX_SIDES];
	private final int[] openState = new int[MAX_SIDES];
	private final int[] openLight = new int[MAX_SIDES];
	private final int[] openStart = new int[MAX_SIDES];
	private final int[] openLength = new int[MAX_SIDES];
	private int openCount;

	private ChunkColumns[] grid;
	private int[] colors;
	private QuadList out;

	/**
	 * @param grid the section's chunks and the ring around them, as LodStore.sectionChunks fills it
	 * @param colors the colour of each block state
	 * @param out receives the quads; it is not cleared first
	 */
	public void mesh(ChunkColumns[] grid, int[] colors, QuadList out) {
		this.grid = grid;
		this.colors = colors;
		this.out = out;
		this.flatFaces();
		for (int side = 0; side < 4; side++) {
			this.sideFaces(side);
		}
		this.grid = null;
		this.out = null;
	}

	private ChunkColumns chunkAt(int x, int z) {
		return this.grid[((z + 16) >> 4) * GRID + ((x + 16) >> 4)];
	}

	private static int columnAt(int x, int z) {
		return (z & 15) << 4 | x & 15;
	}

	// ---- tops and undersides ----------------------------------------------

	private void flatFaces() {
		this.flatCount = 0;
		for (int z = 0; z < SIZE; z++) {
			for (int x = 0; x < SIZE; x++) {
				ChunkColumns chunk = this.chunkAt(x, z);
				if (chunk == null) {
					continue;
				}
				int column = columnAt(x, z);
				int first = chunk.first(column);
				int end = chunk.end(column);
				if (this.flats.length < this.flatCount + 2 * (end - first)) {
					this.flats = Arrays.copyOf(this.flats, this.flats.length * 2);
				}
				long place = (long) z << 6 | x;
				// Spans run from the top of the column down. Where two of them touch, the face between them is never seen.
				for (int i = first; i < end; i++) {
					long span = chunk.span(i);
					int top = Spans.top(span);
					int bottom = Spans.bottom(span);
					long what = (long) Spans.state(span) << 20 | (long) Spans.light(span) << 12 | place;
					if (i == first || Spans.bottom(chunk.span(i - 1)) != top) {
						this.flats[this.flatCount++] = (long) QuadList.UP << 52 | (long) top << 40 | what;
					}
					if (bottom > 0 && (i + 1 == end || Spans.top(chunk.span(i + 1)) != bottom)) {
						this.flats[this.flatCount++] = (long) QuadList.DOWN << 52 | (long) bottom << 40 | what;
					}
				}
			}
		}
		// Sorting brings faces that may merge next to each other: same face, height, state and light.
		Arrays.sort(this.flats, 0, this.flatCount);
		int from = 0;
		while (from < this.flatCount) {
			long group = this.flats[from] >>> 12;
			int to = from;
			int minZ = SIZE;
			int maxZ = -1;
			while (to < this.flatCount && this.flats[to] >>> 12 == group) {
				int z = (int) (this.flats[to] >>> 6) & 63;
				this.rows[z] |= 1L << (this.flats[to] & 63);
				minZ = Math.min(minZ, z);
				maxZ = Math.max(maxZ, z);
				to++;
			}
			this.mergeRows(this.flats[from], minZ, maxZ);
			from = to;
		}
	}

	/** Cuts the marked squares of one group into rectangles, greedily, and clears the marks. */
	private void mergeRows(long sample, int minZ, int maxZ) {
		int face = (int) (sample >>> 52) & 7;
		int height = (int) (sample >>> 40) & 0xFFF;
		int state = (int) (sample >>> 20) & 0xFFFFF;
		int light = (int) (sample >>> 12) & 0xFF;
		int color = this.colors[state];
		for (int z = minZ; z <= maxZ; z++) {
			while (this.rows[z] != 0L) {
				int x = Long.numberOfTrailingZeros(this.rows[z]);
				int wide = Long.numberOfTrailingZeros(~(this.rows[z] >>> x));
				long mask = (wide == 64 ? -1L : (1L << wide) - 1L) << x;
				int deep = 1;
				while (z + deep <= maxZ && (this.rows[z + deep] & mask) == mask) {
					this.rows[z + deep] &= ~mask;
					deep++;
				}
				this.rows[z] &= ~mask;
				if (face == QuadList.UP) {
					this.out.add(x, height, z, face, deep, wide, 0, light, color, state);
				} else {
					this.out.add(x, height, z, face, wide, deep, 0, light, color, state);
				}
			}
		}
	}

	// ---- sides -----------------------------------------------------------

	/** @param side 0 east, 1 west, 2 south, 3 north */
	private void sideFaces(int side) {
		boolean alongZ = side < 2;
		int stepX = side == 0 ? 1 : side == 1 ? -1 : 0;
		int stepZ = side == 2 ? 1 : side == 3 ? -1 : 0;
		for (int line = 0; line < SIZE; line++) {
			this.openCount = 0;
			for (int at = 0; at < SIZE; at++) {
				int x = alongZ ? line : at;
				int z = alongZ ? at : line;
				this.uncovered(x, z, x + stepX, z + stepZ);
				// Faces from the column before go on where this column has the same face.
				for (int o = this.openCount - 1; o >= 0; o--) {
					boolean goesOn = false;
					for (int n = 0; n < this.nowCount; n++) {
						if (!this.nowUsed[n] && this.nowLow[n] == this.openLow[o] && this.nowHigh[n] == this.openHigh[o]
							&& this.nowState[n] == this.openState[o] && this.nowLight[n] == this.openLight[o]) {
							this.nowUsed[n] = true;
							goesOn = true;
							break;
						}
					}
					if (goesOn) {
						this.openLength[o]++;
					} else {
						this.emitSide(side, line, o);
						this.dropOpen(o);
					}
				}
				for (int n = 0; n < this.nowCount; n++) {
					if (!this.nowUsed[n]) {
						if (this.openCount == MAX_SIDES) {
							this.emitSide(side, line, 0);
							this.dropOpen(0);
						}
						int o = this.openCount++;
						this.openLow[o] = this.nowLow[n];
						this.openHigh[o] = this.nowHigh[n];
						this.openState[o] = this.nowState[n];
						this.openLight[o] = this.nowLight[n];
						this.openStart[o] = at;
						this.openLength[o] = 1;
					}
				}
			}
			for (int o = 0; o < this.openCount; o++) {
				this.emitSide(side, line, o);
			}
		}
	}

	private void dropOpen(int o) {
		int last = --this.openCount;
		this.openLow[o] = this.openLow[last];
		this.openHigh[o] = this.openHigh[last];
		this.openState[o] = this.openState[last];
		this.openLight[o] = this.openLight[last];
		this.openStart[o] = this.openStart[last];
		this.openLength[o] = this.openLength[last];
	}

	private void emitSide(int side, int line, int o) {
		int low = this.openLow[o];
		int tall = this.openHigh[o] - low;
		int start = this.openStart[o];
		int length = this.openLength[o];
		int state = this.openState[o];
		int light = this.openLight[o];
		int color = this.colors[state];
		switch (side) {
			case 0 -> this.out.add(line + 1, low, start, QuadList.EAST, tall, length, tall, light, color, state);
			case 1 -> this.out.add(line, low, start, QuadList.WEST, length, tall, tall, light, color, state);
			case 2 -> this.out.add(start, low, line + 1, QuadList.SOUTH, length, tall, tall, light, color, state);
			default -> this.out.add(start, low, line, QuadList.NORTH, tall, length, tall, light, color, state);
		}
	}

	/** Lists the parts of the column at x, z that the column at nx, nz leaves uncovered. */
	private void uncovered(int x, int z, int nx, int nz) {
		this.nowCount = 0;
		ChunkColumns chunk = this.chunkAt(x, z);
		if (chunk == null) {
			return;
		}
		ChunkColumns beside = this.chunkAt(nx, nz);
		int column = columnAt(x, z);
		int besideColumn = columnAt(nx, nz);
		// A chunk that is not there covers nothing.
		int besideFirst = beside == null ? 0 : beside.first(besideColumn);
		int besideEnd = beside == null ? 0 : beside.end(besideColumn);
		for (int i = chunk.first(column), end = chunk.end(column); i < end; i++) {
			long span = chunk.span(i);
			int bottom = Spans.bottom(span);
			// Everything from here up to the span's top is already dealt with.
			int high = Spans.top(span);
			// Both lists run from the top down.
			for (int j = besideFirst; j < besideEnd && high > bottom; j++) {
				long other = beside.span(j);
				int otherBottom = Spans.bottom(other);
				if (otherBottom >= high) {
					continue;
				}
				int otherTop = Spans.top(other);
				if (otherTop <= bottom) {
					break;
				}
				if (otherTop < high) {
					this.addNow(otherTop, high, span);
				}
				high = otherBottom;
			}
			if (high > bottom) {
				this.addNow(bottom, high, span);
			}
		}
	}

	private void addNow(int low, int high, long span) {
		if (this.nowCount == MAX_SIDES) {
			return;
		}
		int n = this.nowCount++;
		this.nowLow[n] = low;
		this.nowHigh[n] = high;
		this.nowState[n] = Spans.state(span);
		this.nowLight[n] = Spans.light(span);
		this.nowUsed[n] = false;
	}
}
