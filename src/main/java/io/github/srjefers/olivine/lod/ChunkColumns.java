package io.github.srjefers.olivine.lod;

/**
 * The columns of one chunk at every level. Level 0 has one column per block,
 * 16 x 16 of them. Each level above has half as many along a side, down to
 * level 4, where one column stands for the whole chunk. A column is a short
 * list of spans from the top down. Immutable once built.
 *
 * <p>A chunk captured in this play has every level. A chunk read from the
 * files has the levels read so far, since the files keep each level apart
 * and the coarse ones are read first.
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
	/** True when the chunk was captured in this play; false when its columns come from the files. */
	public final boolean captured;
	/** For each level, the index of each column's first span, and one more entry for the end; null for a level not read yet. A column's index is z * side + x. */
	private final short[][] start;
	private final long[][] spans;

	public ChunkColumns(int chunkX, int chunkZ, short[][] start, long[][] spans) {
		this(chunkX, chunkZ, start, spans, true);
	}

	private ChunkColumns(int chunkX, int chunkZ, short[][] start, long[][] spans, boolean captured) {
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.start = start;
		this.spans = spans;
		this.captured = captured;
	}

	/** A chunk read from the files, with one level so far. */
	public static ChunkColumns loaded(int chunkX, int chunkZ, int level, short[] start, long[] spans) {
		return new ChunkColumns(chunkX, chunkZ, new short[LEVELS][], new long[LEVELS][], false).withLevel(level, start, spans);
	}

	/** A copy of this chunk with one more level, captured or not as given. */
	public ChunkColumns with(int level, short[] levelStart, long[] levelSpans, boolean isCaptured) {
		short[][] newStart = this.start.clone();
		long[][] newSpans = this.spans.clone();
		newStart[level] = levelStart;
		newSpans[level] = levelSpans;
		return new ChunkColumns(this.chunkX, this.chunkZ, newStart, newSpans, isCaptured);
	}

	/** A copy of this chunk, read from the files, with one more level. */
	public ChunkColumns withLevel(int level, short[] levelStart, long[] levelSpans) {
		return this.with(level, levelStart, levelSpans, false);
	}

	/**
	 * This chunk with only one of its levels, which the store keeps in that
	 * level's section; the arrays are shared, not copied. Captured stays
	 * captured.
	 */
	public ChunkColumns levelOf(int level) {
		boolean only = true;
		for (int l = 0; l < LEVELS; l++) {
			only &= l == level || this.start[l] == null;
		}
		if (only) {
			return this;
		}
		short[][] newStart = new short[LEVELS][];
		long[][] newSpans = new long[LEVELS][];
		newStart[level] = this.start[level];
		newSpans[level] = this.spans[level];
		return new ChunkColumns(this.chunkX, this.chunkZ, newStart, newSpans, this.captured);
	}

	/** Columns along one side of a chunk at a level. */
	public static int side(int level) {
		return SIZE >> level;
	}

	public boolean has(int level) {
		return this.start[level] != null;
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

	/** A level's start indices, as {@link #first} reads them; null for a level the chunk does not have. Not to be changed. */
	public short[] levelStart(int level) {
		return this.start[level];
	}

	/** A level's spans; null for a level the chunk does not have. Not to be changed. */
	public long[] levelSpans(int level) {
		return this.spans[level];
	}

	public int spanCount(int level) {
		return this.spans[level] == null ? 0 : this.spans[level].length;
	}

	/** Heap bytes this object holds at one level, array headers included; 0 for a level it does not have. */
	public long bytes(int level) {
		return this.start[level] == null ? 0L : 16L + 2L * this.start[level].length + 16L + 8L * this.spans[level].length;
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
