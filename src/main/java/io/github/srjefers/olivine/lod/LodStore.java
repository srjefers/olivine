package io.github.srjefers.olivine.lod;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * Level 0 of the column store, in memory: the columns of every captured
 * chunk of one dimension.
 *
 * <p>Chunks are grouped in sections of 4 x 4 chunks, 64 x 64 columns, which
 * is the unit that is meshed and drawn. Worker threads only: the render
 * thread never comes here, so it never waits for this lock.
 */
public final class LodStore {
	/** Chunks along one side of a section. */
	public static final int SECTION_CHUNKS = 4;
	/** Columns along one side of a section. */
	public static final int SECTION_SIZE = SECTION_CHUNKS * ChunkColumns.SIZE;
	/** A section's chunks and the ring of chunks around them, along one side. */
	public static final int GRID = SECTION_CHUNKS + 2;

	private final Long2ObjectOpenHashMap<ChunkColumns> chunks = new Long2ObjectOpenHashMap<>();
	private long bytes;
	private long spans;
	/** Counts worlds: columns built for an older one are refused. */
	private long generation;

	public static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	public static int keyX(long key) {
		return (int) (key >> 32);
	}

	public static int keyZ(long key) {
		return (int) key;
	}

	/** Stores a chunk's columns. Returns false, and stores nothing, when they were built for an older world. */
	public synchronized boolean put(ChunkColumns columns, long builtFor) {
		if (builtFor != this.generation) {
			return false;
		}
		ChunkColumns old = this.chunks.put(key(columns.chunkX, columns.chunkZ), columns);
		if (old != null) {
			this.bytes -= old.bytes();
			this.spans -= old.spanCount();
		}
		this.bytes += columns.bytes();
		this.spans += columns.spanCount();
		return true;
	}

	/**
	 * Fills {@code out}, GRID x GRID entries, with the chunks a section's mesh
	 * needs: its own and the ring around them. Entry (z + 1) * GRID + (x + 1)
	 * is the chunk x, z counted from the section's first chunk; null where
	 * nothing has been captured.
	 *
	 * @return how many of the section's own chunks are present, or -1 when the request is for an older world
	 */
	public synchronized int sectionChunks(int sectionX, int sectionZ, ChunkColumns[] out, long askedFor) {
		if (askedFor != this.generation) {
			return -1;
		}
		int own = 0;
		for (int z = -1; z <= SECTION_CHUNKS; z++) {
			for (int x = -1; x <= SECTION_CHUNKS; x++) {
				ChunkColumns c = this.chunks.get(key(sectionX * SECTION_CHUNKS + x, sectionZ * SECTION_CHUNKS + z));
				out[(z + 1) * GRID + (x + 1)] = c;
				if (c != null && x >= 0 && x < SECTION_CHUNKS && z >= 0 && z < SECTION_CHUNKS) {
					own++;
				}
			}
		}
		return own;
	}

	/** Empties the store for a new world. */
	public synchronized void clear(long newGeneration) {
		this.chunks.clear();
		this.bytes = 0L;
		this.spans = 0L;
		this.generation = newGeneration;
	}

	public synchronized int chunkCount() {
		return this.chunks.size();
	}

	public synchronized long spanCount() {
		return this.spans;
	}

	/** Heap bytes of the stored columns; the map's own tables are not counted. */
	public synchronized long bytes() {
		return this.bytes;
	}
}
