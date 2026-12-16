package io.github.srjefers.olivine.lod;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * The column store, in memory: the columns of every captured chunk of one
 * dimension, at every level.
 *
 * <p>The unit that is meshed and drawn is the section: 64 x 64 columns of
 * one level. At level 0 that is 4 x 4 chunks, and each level above doubles
 * the side, up to 64 x 64 chunks at level 4. Worker threads only: the render
 * thread never comes here, so it never waits for this lock.
 *
 * <p>Land comes from two places: the chunks captured in this play, and the
 * files an earlier play left. A capture always replaces what the store
 * holds of its chunk. What is read from the files only fills levels that
 * are missing, and never a chunk captured in this play, whichever of the
 * two arrives first.
 */
public final class LodStore {
	/** Chunks along one side of a section of level 0. */
	public static final int SECTION_CHUNKS = 4;
	/** Columns along one side of a section, at every level. */
	public static final int SECTION_SIZE = SECTION_CHUNKS * ChunkColumns.SIZE;
	/** Chunks along one side of the largest grid {@link #sectionChunks} fills: a section of the last level and the ring around it. */
	public static final int MAX_GRID = gridSide(ChunkColumns.LEVELS - 1);

	private Long2ObjectOpenHashMap<ChunkColumns> chunks = new Long2ObjectOpenHashMap<>();
	private long bytes;
	private long coarseBytes;
	private long spans;
	/** Counts worlds: columns built for an older one are refused. */
	private long generation;

	/** The key of a chunk. */
	public static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	/** The key of a section: its level, and its place counted in sections of that level. */
	public static long sectionKey(int level, int x, int z) {
		return (long) level << 60 | (x & 0x3FFFFFFFL) << 30 | z & 0x3FFFFFFFL;
	}

	public static int sectionLevel(long key) {
		return (int) (key >>> 60);
	}

	public static int sectionX(long key) {
		return (int) (key << 4 >> 34);
	}

	public static int sectionZ(long key) {
		return (int) (key << 34 >> 34);
	}

	/** Chunks along one side of a section of a level. */
	public static int sectionChunks(int level) {
		return SECTION_CHUNKS << level;
	}

	/** A section's chunks and the ring of chunks around them, along one side. */
	public static int gridSide(int level) {
		return (SECTION_CHUNKS << level) + 2;
	}

	/** Stores a chunk's columns. Returns false, and stores nothing, when they were built for an older world. */
	public synchronized boolean put(ChunkColumns columns, long builtFor) {
		if (builtFor != this.generation) {
			return false;
		}
		ChunkColumns old = this.chunks.put(key(columns.chunkX, columns.chunkZ), columns);
		if (old != null) {
			this.count(old, -1);
		}
		this.count(columns, 1);
		return true;
	}

	/**
	 * Stores one level of a chunk read from the files. Returns false, and
	 * stores nothing, when it was read for an older world or the chunk was
	 * captured in this play.
	 */
	public synchronized boolean putLoaded(int level, int chunkX, int chunkZ, short[] start, long[] spans, long builtFor) {
		if (builtFor != this.generation) {
			return false;
		}
		long key = key(chunkX, chunkZ);
		ChunkColumns old = this.chunks.get(key);
		if (old != null && old.captured) {
			return false;
		}
		ChunkColumns columns = old == null ? ChunkColumns.loaded(chunkX, chunkZ, level, start, spans) : old.withLevel(level, start, spans);
		this.chunks.put(key, columns);
		if (old != null) {
			this.count(old, -1);
		}
		this.count(columns, 1);
		return true;
	}

	private void count(ChunkColumns columns, int sign) {
		long all = columns.bytes();
		this.bytes += sign * all;
		this.coarseBytes += sign * (all - columns.bytes(0));
		this.spans += sign * columns.spanCount(0);
	}

	/**
	 * Fills {@code out} with the chunks a section's mesh needs: its own and the
	 * ring around them, {@link #gridSide} entries along each side. Entry
	 * (z + 1) * side + (x + 1) is the chunk x, z counted from the section's
	 * first chunk; null where nothing has been captured.
	 *
	 * @return how many of the section's own chunks are present, or -1 when the request is for an older world
	 */
	public synchronized int sectionChunks(int level, int sectionX, int sectionZ, ChunkColumns[] out, long askedFor) {
		if (askedFor != this.generation) {
			return -1;
		}
		int chunksAlong = sectionChunks(level);
		int side = chunksAlong + 2;
		int own = 0;
		for (int z = -1; z <= chunksAlong; z++) {
			for (int x = -1; x <= chunksAlong; x++) {
				ChunkColumns c = this.chunks.get(key(sectionX * chunksAlong + x, sectionZ * chunksAlong + z));
				if (c != null && !c.has(level)) {
					// Read from the files, and this level not yet.
					c = null;
				}
				out[(z + 1) * side + (x + 1)] = c;
				if (c != null && x >= 0 && x < chunksAlong && z >= 0 && z < chunksAlong) {
					own++;
				}
			}
		}
		return own;
	}

	/**
	 * Which quarters of a section have a chunk, read from a grid that
	 * {@link #sectionChunks} filled. A quarter is the place of one section of
	 * the level below. Bit 0 is the quarter at the lowest x and z, bit 1 the
	 * one east of it, bits 2 and 3 the two south of those.
	 */
	public static int quarters(int level, ChunkColumns[] grid) {
		int chunksAlong = sectionChunks(level);
		int side = chunksAlong + 2;
		int half = chunksAlong / 2;
		int quarters = 0;
		for (int z = 0; z < chunksAlong; z++) {
			for (int x = 0; x < chunksAlong; x++) {
				if (grid[(z + 1) * side + (x + 1)] != null) {
					quarters |= 1 << ((z >= half ? 2 : 0) | (x >= half ? 1 : 0));
				}
			}
		}
		return quarters;
	}

	/**
	 * Empties the store for a new world. The old map is handed back whole and
	 * nothing changes it after this; a debug switch writes it out to check
	 * the files against it.
	 */
	public synchronized Long2ObjectOpenHashMap<ChunkColumns> clear(long newGeneration) {
		Long2ObjectOpenHashMap<ChunkColumns> old = this.chunks;
		this.chunks = new Long2ObjectOpenHashMap<>();
		this.bytes = 0L;
		this.coarseBytes = 0L;
		this.spans = 0L;
		this.generation = newGeneration;
		return old;
	}

	public synchronized int chunkCount() {
		return this.chunks.size();
	}

	/** Spans of level 0. */
	public synchronized long spanCount() {
		return this.spans;
	}

	/** Heap bytes of the stored columns, every level; the map's own tables are not counted. */
	public synchronized long bytes() {
		return this.bytes;
	}

	/** The part of {@link #bytes} that the levels above 0 take. */
	public synchronized long coarseBytes() {
		return this.coarseBytes;
	}
}
