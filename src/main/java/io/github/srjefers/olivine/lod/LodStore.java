package io.github.srjefers.olivine.lod;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * The column store, in memory: the land of one dimension that is in RAM now,
 * kept section by section, one level each, as the files keep it.
 *
 * <p>The unit that is meshed and drawn is the section: 64 x 64 columns of
 * one level. At level 0 that is 4 x 4 chunks, and each level above doubles
 * the side, up to 64 x 64 chunks at level 4. Worker threads and the I/O
 * thread only: the render thread never takes this lock, so it never waits
 * for a worker. The figures the render thread reads for the log and the
 * benchmark are published in volatile fields, written under the lock.
 *
 * <p>The store holds what fits under the RAM cap, and lets go of the
 * section used longest ago when it is over. A section comes from the chunks
 * captured in this play, from the files, or both. One that a capture made
 * before the files were read is partial: it is not meshed until the files'
 * part of it has been read and laid under the captured chunks, which always
 * win. A section that is let go of loses nothing: its land is in the files,
 * or waits in the I/O thread's map of chunks to write, which a read lays
 * over what it reads. Where nothing can be written, land let go of is lost
 * for this play.
 */
public final class LodStore {
	/** Chunks along one side of a section of level 0. */
	public static final int SECTION_CHUNKS = 4;
	/** Columns along one side of a section, at every level. */
	public static final int SECTION_SIZE = SECTION_CHUNKS * ChunkColumns.SIZE;
	/** Chunks along one side of the largest grid {@link #sectionChunks} fills: a section of the last level and the ring around it. */
	public static final int MAX_GRID = gridSide(ChunkColumns.LEVELS - 1);
	/** What {@link #sectionChunks} returns when a section it needs is not complete in memory. */
	public static final int NOT_READ = -2;
	/** The store stays at least this far under the RAM cap; see {@link #evict}. */
	private static final long MIN_MARGIN = 2L << 20;
	/** Heap bytes of a section's own object and map entry, besides its chunks' references. */
	private static final long SECTION_BYTES = 96L;

	/** One section of one level in memory. */
	private static final class Sec {
		/** Each chunk's columns at this level, index z * along + x; null where there is no land. */
		ChunkColumns[] chunks;
		long bytes;
		/** False while the files' part of the section has not been read. */
		boolean complete;
	}

	/** In the order of use: the first was used longest ago. */
	private Long2ObjectLinkedOpenHashMap<Sec> sections = new Long2ObjectLinkedOpenHashMap<>();
	private volatile long bytes;
	private volatile long coarseBytes;
	private volatile long spans;
	private volatile int chunkLevels;
	private volatile int sectionsHeld;
	/** Counts worlds: work for an older one is refused. */
	private long generation;
	/** Whether this world has files to read from; without them a section not in memory has no land. */
	private boolean hasFiles;
	/** Sections let go of at the cap since the game started, in any world's store, and their bytes. */
	private static final java.util.concurrent.atomic.AtomicLong EVICTIONS = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong EVICTED_BYTES = new java.util.concurrent.atomic.AtomicLong();
	/** The RAM cap, in bytes, and the bytes the rest of the LOD keeps in RAM besides the store. */
	private final long cap;
	private final LongSupplier otherBytes;

	/**
	 * A store for one world. A change of world makes a new one, so the render thread never empties a store
	 * whose lock a worker may hold; what a worker still does with the old one is refused by its generation.
	 */
	public LodStore(long cap, LongSupplier otherBytes, long generation, boolean hasFiles) {
		this.cap = cap;
		this.otherBytes = otherBytes;
		this.generation = generation;
		this.hasFiles = hasFiles;
	}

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

	/** The section of a level that holds a chunk. */
	public static long sectionOf(int level, int chunkX, int chunkZ) {
		int along = sectionChunks(level);
		return sectionKey(level, Math.floorDiv(chunkX, along), Math.floorDiv(chunkZ, along));
	}

	/** Stores a captured chunk at every level. Returns false, and stores nothing, when it was built for an older world. */
	public synchronized boolean put(ChunkColumns columns, long builtFor) {
		if (builtFor != this.generation) {
			return false;
		}
		for (int level = 0; level < ChunkColumns.LEVELS; level++) {
			int along = sectionChunks(level);
			long key = sectionOf(level, columns.chunkX, columns.chunkZ);
			Sec sec = this.sections.getAndMoveToLast(key);
			if (sec == null) {
				sec = this.newSection(key, !this.hasFiles);
			}
			int c = Math.floorMod(columns.chunkZ, along) * along + Math.floorMod(columns.chunkX, along);
			this.set(sec, level, c, columns.levelOf(level));
		}
		this.evict();
		return true;
	}

	/**
	 * Lays land read from the files under a section: it fills the chunks the
	 * section has no land for, and the section is complete. Null means the
	 * files have nothing there. Returns false when it was read for an older
	 * world.
	 *
	 * @param start per chunk of the section, as SectionCodec.Section has it, or null
	 */
	public synchronized boolean load(long key, short[][] start, long[][] spans, long builtFor) {
		if (builtFor != this.generation) {
			return false;
		}
		Sec sec = this.sections.getAndMoveToLast(key);
		if (sec != null && sec.complete) {
			// Read twice: the first read made it complete, and what was captured since is newer.
			return true;
		}
		if (sec == null) {
			sec = this.newSection(key, true);
		}
		sec.complete = true;
		if (start != null) {
			int level = sectionLevel(key);
			int along = sectionChunks(level);
			int baseX = sectionX(key) * along;
			int baseZ = sectionZ(key) * along;
			for (int c = 0; c < start.length; c++) {
				if (start[c] != null && (sec.chunks == null || sec.chunks[c] == null)) {
					this.set(sec, level, c, ChunkColumns.loaded(baseX + c % along, baseZ + c / along, level, start[c], spans[c]));
				}
			}
		}
		this.evict();
		return true;
	}

	/**
	 * Lets go of what is over the cap now. For the parts of the LOD's RAM that grow outside the store: the I/O
	 * thread calls it when it hands over land it read, and a worker when its buffers grew. Not the render thread.
	 */
	public synchronized void trim() {
		this.evict();
	}

	private Sec newSection(long key, boolean complete) {
		Sec sec = new Sec();
		sec.complete = complete;
		sec.bytes = SECTION_BYTES;
		this.bytes += SECTION_BYTES;
		this.sections.putAndMoveToLast(key, sec);
		this.sectionsHeld = this.sections.size();
		return sec;
	}

	private void set(Sec sec, int level, int c, ChunkColumns columns) {
		if (sec.chunks == null) {
			int along = sectionChunks(level);
			sec.chunks = new ChunkColumns[along * along];
			long array = 16L + 4L * along * along;
			sec.bytes += array;
			this.bytes += array;
		}
		ChunkColumns old = sec.chunks[c];
		if (old != null) {
			this.count(sec, old, level, -1);
		}
		sec.chunks[c] = columns;
		this.count(sec, columns, level, 1);
	}

	private void count(Sec sec, ChunkColumns columns, int level, int sign) {
		long all = columns.bytes();
		sec.bytes += sign * all;
		this.bytes += sign * all;
		if (level == 0) {
			this.spans += sign * columns.spanCount(0);
		} else {
			this.coarseBytes += sign * all;
		}
		this.chunkLevels += sign;
	}

	/**
	 * Lets go of the sections used longest ago while the LOD's RAM is over the cap, less a margin. The section
	 * used last stays. The margin covers what the rest can grow by before the store is next changed: the
	 * renderer's list of land, which grows by a part each frame, and a worker's buffers.
	 */
	private void evict() {
		long others = this.otherBytes.getAsLong();
		long under = this.cap - Math.max(MIN_MARGIN, this.cap / 128L);
		while (this.bytes + others > under && this.sections.size() > 1) {
			long key = this.sections.firstLongKey();
			Sec sec = this.sections.removeFirst();
			int level = sectionLevel(key);
			EVICTED_BYTES.addAndGet(sec.bytes);
			if (sec.chunks != null) {
				for (ChunkColumns c : sec.chunks) {
					if (c != null) {
						this.count(sec, c, level, -1);
					}
				}
			}
			this.bytes -= sec.bytes;
			EVICTIONS.incrementAndGet();
		}
		this.sectionsHeld = this.sections.size();
	}

	/**
	 * Fills {@code out} with the chunks a section's mesh needs: its own and the
	 * ring around them, {@link #gridSide} entries along each side. Entry
	 * (z + 1) * side + (x + 1) is the chunk x, z counted from the section's
	 * first chunk; null where there is no land. The corners of the ring are
	 * left null: the mesher looks across edges only.
	 *
	 * <p>The section and the four beside it must be complete in memory. Those
	 * that are not are handed to {@code missing}, and nothing is filled.
	 *
	 * @return how many of the section's own chunks have land; -1 when the request is for an older world;
	 *     {@link #NOT_READ} when a section must be read first
	 */
	public synchronized int sectionChunks(int level, int sectionX, int sectionZ, ChunkColumns[] out, long askedFor, LongConsumer missing) {
		if (askedFor != this.generation) {
			return -1;
		}
		Sec own = this.ready(level, sectionX, sectionZ, missing);
		Sec west = this.ready(level, sectionX - 1, sectionZ, missing);
		Sec east = this.ready(level, sectionX + 1, sectionZ, missing);
		Sec north = this.ready(level, sectionX, sectionZ - 1, missing);
		Sec south = this.ready(level, sectionX, sectionZ + 1, missing);
		if (own == null || west == null || east == null || north == null || south == null) {
			return NOT_READ;
		}
		int along = sectionChunks(level);
		int side = along + 2;
		java.util.Arrays.fill(out, 0, side * side, null);
		int present = 0;
		for (int z = 0; z < along; z++) {
			for (int x = 0; x < along; x++) {
				ChunkColumns c = own.chunks == null ? null : own.chunks[z * along + x];
				out[(z + 1) * side + (x + 1)] = c;
				if (c != null) {
					present++;
				}
			}
		}
		for (int i = 0; i < along; i++) {
			out[(i + 1) * side] = west.chunks == null ? null : west.chunks[i * along + along - 1];
			out[(i + 1) * side + along + 1] = east.chunks == null ? null : east.chunks[i * along];
			out[i + 1] = north.chunks == null ? null : north.chunks[(along - 1) * along + i];
			out[(along + 1) * side + i + 1] = south.chunks == null ? null : south.chunks[i];
		}
		return present;
	}

	/** A section that is complete in memory, now marked as used; otherwise null, and its key goes to {@code missing}. */
	private Sec ready(int level, int x, int z, LongConsumer missing) {
		long key = sectionKey(level, x, z);
		Sec sec = this.sections.getAndMoveToLast(key);
		if (sec == null && !this.hasFiles) {
			// Nothing to read it from: it has no land.
			return this.newSection(key, true);
		}
		if (sec == null || !sec.complete) {
			missing.accept(key);
			return null;
		}
		return sec;
	}

	/**
	 * How many chunks each quarter of a section has, read from a grid that
	 * {@link #sectionChunks} filled, 16 bits each. A quarter is the place of one
	 * section of the level below. Bits 0 to 15 count the quarter at the lowest
	 * x and z, bits 16 to 31 the one east of it, bits 32 to 63 the two south of
	 * those.
	 */
	public static long quarterChunks(int level, ChunkColumns[] grid) {
		int chunksAlong = sectionChunks(level);
		int side = chunksAlong + 2;
		int half = chunksAlong / 2;
		long counts = 0L;
		for (int z = 0; z < chunksAlong; z++) {
			for (int x = 0; x < chunksAlong; x++) {
				if (grid[(z + 1) * side + (x + 1)] != null) {
					counts += 1L << 16 * ((z >= half ? 2 : 0) | (x >= half ? 1 : 0));
				}
			}
		}
		return counts;
	}

	/** One quarter's count from {@link #quarterChunks}. */
	public static int quarterCount(long quarterChunks, int quarter) {
		return (int) (quarterChunks >>> 16 * quarter & 0xFFFFL);
	}

	/** Which quarters have a chunk, bit 0 for the first, from {@link #quarterChunks}. */
	public static int quarters(long quarterChunks) {
		int quarters = 0;
		for (int quarter = 0; quarter < 4; quarter++) {
			if (quarterCount(quarterChunks, quarter) != 0) {
				quarters |= 1 << quarter;
			}
		}
		return quarters;
	}

	/**
	 * Empties the store for a new world. With {@code dump}, the land it held
	 * is handed back chunk by chunk, for a debug switch that writes it out to
	 * check the files against it; otherwise null.
	 */
	public synchronized Long2ObjectOpenHashMap<ChunkColumns> clear(long newGeneration, boolean newHasFiles, boolean dump) {
		Long2ObjectOpenHashMap<ChunkColumns> old = dump ? this.byChunk() : null;
		this.sections = new Long2ObjectLinkedOpenHashMap<>();
		this.bytes = 0L;
		this.coarseBytes = 0L;
		this.spans = 0L;
		this.chunkLevels = 0;
		this.sectionsHeld = 0;
		this.generation = newGeneration;
		this.hasFiles = newHasFiles;
		return old;
	}

	/** The land held, chunk by chunk, for the debug switch that checks the files against it. Not the render thread. */
	public synchronized Long2ObjectOpenHashMap<ChunkColumns> landForCheck() {
		return this.byChunk();
	}

	/** The land held, chunk by chunk, with the levels each chunk has in memory. */
	private Long2ObjectOpenHashMap<ChunkColumns> byChunk() {
		Long2ObjectOpenHashMap<ChunkColumns> out = new Long2ObjectOpenHashMap<>();
		for (var e : this.sections.long2ObjectEntrySet()) {
			Sec sec = e.getValue();
			if (sec.chunks == null) {
				continue;
			}
			int level = sectionLevel(e.getLongKey());
			for (ChunkColumns c : sec.chunks) {
				if (c != null) {
					long k = key(c.chunkX, c.chunkZ);
					ChunkColumns had = out.get(k);
					out.put(k, had == null ? c.levelOf(level) : had.with(level, c.levelStart(level), c.levelSpans(level), c.captured));
				}
			}
		}
		return out;
	}

	// The figures below take no lock: any thread, the render thread included, reads what the last change published.

	/** Chunk levels held, each chunk counted once for each level of it in memory. */
	public int chunkLevelCount() {
		return this.chunkLevels;
	}

	public int sectionCount() {
		return this.sectionsHeld;
	}

	/** Spans of level 0. */
	public long spanCount() {
		return this.spans;
	}

	/** Heap bytes of the store: the sections' objects and every level of the columns they hold. */
	public long bytes() {
		return this.bytes;
	}

	/** The part of the columns' bytes that the levels above 0 take. */
	public long coarseBytes() {
		return this.coarseBytes;
	}

	/** Sections let go of at the cap since the game started, in every world, and their bytes. */
	public long evictions() {
		return EVICTIONS.get();
	}

	public long evictedBytes() {
		return EVICTED_BYTES.get();
	}

	public long cap() {
		return this.cap;
	}
}
