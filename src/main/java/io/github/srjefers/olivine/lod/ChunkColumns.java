package io.github.srjefers.olivine.lod;

/**
 * The columns of one chunk at level 0: one column per block, each a short
 * list of spans from the top down. Immutable once built.
 */
public final class ChunkColumns {
	/** Columns along one side of a chunk. */
	public static final int SIZE = 16;
	/** A column keeps this many spans at most; what lies under the last one is left out. */
	public static final int MAX_SPANS = 16;

	public final int chunkX;
	public final int chunkZ;
	/** Index of each column's first span, and one more entry for the end. A column's index is z * 16 + x. */
	private final short[] start;
	private final long[] spans;

	public ChunkColumns(int chunkX, int chunkZ, short[] start, long[] spans) {
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.start = start;
		this.spans = spans;
	}

	public int first(int column) {
		return this.start[column];
	}

	public int end(int column) {
		return this.start[column + 1];
	}

	public long span(int index) {
		return this.spans[index];
	}

	public int spanCount() {
		return this.spans.length;
	}

	/** Heap bytes this object holds, object headers included. */
	public long bytes() {
		return 32L + 16L + 2L * this.start.length + 16L + 8L * this.spans.length;
	}
}
