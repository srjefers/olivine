package io.github.srjefers.olivine.lod;

/**
 * The columns of one chunk at every level. Level 0 has one column per block,
 * 16 x 16 of them. Each level above has half as many along a side, down to
 * level 4, where one column stands for the whole chunk. A column is a short
 * list of spans from the top down. Immutable once built.
 */
public final class ChunkColumns {
	/** Columns along one side of a chunk at level 0. */
	public static final int SIZE = 16;
	/** Levels 0 to 4. A column of level n is 2^n blocks wide, so a chunk has (16 >> n) of them along a side. */
	public static final int LEVELS = 5;
	/** A column keeps this many spans at most; what lies under the last one is left out. */
	public static final int MAX_SPANS = 16;

	public final int chunkX;
	public final int chunkZ;
	/** For each level, the index of each column's first span, and one more entry for the end. A column's index is z * side + x. */
	private final short[][] start;
	private final long[][] spans;

	public ChunkColumns(int chunkX, int chunkZ, short[][] start, long[][] spans) {
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.start = start;
		this.spans = spans;
	}

	public int first(int level, int column) {
		return this.start[level][column];
	}

	public int end(int level, int column) {
		return this.start[level][column + 1];
	}

	public long span(int level, int index) {
		return this.spans[level][index];
	}

	public int spanCount(int level) {
		return this.spans[level].length;
	}

	/** Heap bytes this object holds at one level, array headers included. */
	public long bytes(int level) {
		return 16L + 2L * this.start[level].length + 16L + 8L * this.spans[level].length;
	}

	/** Heap bytes this object holds, object headers included. */
	public long bytes() {
		long bytes = 32L + 2L * (16L + 8L * LEVELS);
		for (int level = 0; level < LEVELS; level++) {
			bytes += this.bytes(level);
		}
		return bytes;
	}
}
