package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * Builds the quads of one section, 64 x 64 columns of one level, from its
 * chunks' columns. One mesher per worker thread: it keeps its working arrays
 * between sections.
 *
 * <p>Places and widths are counted in columns of the section's level, and
 * heights in blocks at every level. The renderer stretches a section to its
 * size in the world.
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
 * <p>Along the section's four outer sides, the column beside is the same
 * level's column of the next section. That is right while the next section
 * is drawn at this level too. When the land there is drawn at a finer level
 * its heights are others, and what its coarser columns covered may show. So
 * a section above level 0 also gets four seam walls, one per side: the part
 * of its outer wall that the column beside does cover. A side face and the
 * seam wall under it make the whole wall between them. Level 0 has nothing
 * finer beside it and gets none.
 *
 * <p>Each face is a corner and two edges. Counted from the corner, the edges
 * run: up south then east; down east then south; east up then south; west
 * south then up; south east then up; north up then east. The first edge
 * crossed with the second points out of the face, so every quad is
 * counter-clockwise seen from outside.
 */
public final class SectionMesher {
	private static final int SIZE = LodStore.SECTION_SIZE;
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
	private int level;
	/** A chunk has this many columns of the level along a side, as a shift and as a mask. */
	private int chunkShift;
	private int chunkMask;
	private int gridSide;
	private int[] colors;
	private QuadList out;

	/**
	 * @param grid the section's chunks and the ring around them, as LodStore.sectionChunks fills it for the level
	 * @param colors the colour of each block state
	 * @param out receives the quads; it is not cleared first
	 */
	public void mesh(ChunkColumns[] grid, int level, int[] colors, QuadList out) {
		this.grid = grid;
		this.level = level;
		this.chunkShift = 4 - level;
		this.chunkMask = (1 << this.chunkShift) - 1;
		this.gridSide = LodStore.gridSide(level);
		this.colors = colors;
		this.out = out;
		this.flatFaces();
		for (int side = 0; side < 4; side++) {
			this.sideFaces(side, false);
		}
		if (level > 0) {
			for (int side = 0; side < 4; side++) {
				this.sideFaces(side, true);
			}
		}
		this.grid = null;
		this.out = null;
	}

	/** The chunk of the column x, z, counted in columns from the section's corner; -1 and 64 are the columns beside the section. */
	private ChunkColumns chunkAt(int x, int z) {
		int ring = this.chunkMask + 1;
		return this.grid[((z + ring) >> this.chunkShift) * this.gridSide + ((x + ring) >> this.chunkShift)];
	}

	private int columnAt(int x, int z) {
		return (z & this.chunkMask) << this.chunkShift | x & this.chunkMask;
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
				int level = this.level;
				int column = this.columnAt(x, z);
				int first = chunk.first(level, column);
				int end = chunk.end(level, column);
				if (this.flats.length < this.flatCount + 2 * (end - first)) {
					this.flats = Arrays.copyOf(this.flats, this.flats.length * 2);
				}
				long place = (long) z << 6 | x;
				// Spans run from the top of the column down. Where two of them touch, the face between them is never seen.
				for (int i = first; i < end; i++) {
					long span = chunk.span(level, i);
					int top = Spans.top(span);
					int bottom = Spans.bottom(span);
					long what = (long) Spans.state(span) << 20 | (long) Spans.light(span) << 12 | place;
					if (i == first || Spans.bottom(chunk.span(level, i - 1)) != top) {
						this.flats[this.flatCount++] = (long) QuadList.UP << 52 | (long) top << 40 | what;
					}
					if (bottom > 0 && (i + 1 == end || Spans.top(chunk.span(level, i + 1)) != bottom)) {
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
					this.out.add(face, x, height, z, deep, wide, 0, light, color, state);
				} else {
					this.out.add(face, x, height, z, wide, deep, 0, light, color, state);
				}
			}
		}
	}

	// ---- sides -----------------------------------------------------------

	/**
	 * @param side 0 east, 1 west, 2 south, 3 north
	 * @param seam false for the side faces of every column; true for the seam wall, which only the outermost line of columns has
	 */
	private void sideFaces(int side, boolean seam) {
		boolean alongZ = side < 2;
		int stepX = side == 0 ? 1 : side == 1 ? -1 : 0;
		int stepZ = side == 2 ? 1 : side == 3 ? -1 : 0;
		int outermost = side == 0 || side == 2 ? SIZE - 1 : 0;
		int run = (seam ? QuadList.SEAM : QuadList.EAST) + side;
		for (int line = seam ? outermost : 0; line <= (seam ? outermost : SIZE - 1); line++) {
			this.openCount = 0;
			for (int at = 0; at < SIZE; at++) {
				int x = alongZ ? line : at;
				int z = alongZ ? at : line;
				this.beside(x, z, x + stepX, z + stepZ, seam);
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
						this.emitSide(side, run, line, o);
						this.dropOpen(o);
					}
				}
				for (int n = 0; n < this.nowCount; n++) {
					if (!this.nowUsed[n]) {
						if (this.openCount == MAX_SIDES) {
							this.emitSide(side, run, line, 0);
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
				this.emitSide(side, run, line, o);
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

	private void emitSide(int side, int run, int line, int o) {
		int low = this.openLow[o];
		int tall = this.openHigh[o] - low;
		int start = this.openStart[o];
		int length = this.openLength[o];
		int state = this.openState[o];
		int light = this.openLight[o];
		int color = this.colors[state];
		switch (side) {
			case 0 -> this.out.add(run, line + 1, low, start, tall, length, tall, light, color, state);
			case 1 -> this.out.add(run, line, low, start, length, tall, tall, light, color, state);
			case 2 -> this.out.add(run, start, low, line + 1, length, tall, tall, light, color, state);
			default -> this.out.add(run, start, low, line, tall, length, tall, light, color, state);
		}
	}

	/**
	 * Lists the parts of the column at x, z that the column at nx, nz leaves
	 * uncovered; or, with {@code covered}, the parts that it covers.
	 */
	private void beside(int x, int z, int nx, int nz, boolean covered) {
		this.nowCount = 0;
		ChunkColumns chunk = this.chunkAt(x, z);
		if (chunk == null) {
			return;
		}
		ChunkColumns beside = this.chunkAt(nx, nz);
		int level = this.level;
		int column = this.columnAt(x, z);
		int besideColumn = this.columnAt(nx, nz);
		// A chunk that is not there covers nothing.
		int besideFirst = beside == null ? 0 : beside.first(level, besideColumn);
		int besideEnd = beside == null ? 0 : beside.end(level, besideColumn);
		for (int i = chunk.first(level, column), end = chunk.end(level, column); i < end; i++) {
			long span = chunk.span(level, i);
			int bottom = Spans.bottom(span);
			// Everything from here up to the span's top is already dealt with.
			int high = Spans.top(span);
			// Both lists run from the top down.
			for (int j = besideFirst; j < besideEnd && high > bottom; j++) {
				long other = beside.span(level, j);
				int otherBottom = Spans.bottom(other);
				if (otherBottom >= high) {
					continue;
				}
				int otherTop = Spans.top(other);
				if (otherTop <= bottom) {
					break;
				}
				if (covered) {
					this.addNow(Math.max(otherBottom, bottom), Math.min(otherTop, high), span);
				} else if (otherTop < high) {
					this.addNow(otherTop, high, span);
				}
				high = otherBottom;
			}
			if (!covered && high > bottom) {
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
