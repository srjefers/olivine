package io.github.srjefers.olivine.disk;

import io.github.srjefers.olivine.Olivine;
import io.github.srjefers.olivine.ThreadRules;
import io.github.srjefers.olivine.game.StateNames;
import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.LodStore;
import io.github.srjefers.olivine.lod.Spans;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The I/O thread: the only thread that opens, reads, writes, lists or
 * deletes Olivine's files.
 *
 * <p>The render thread only posts messages, to a queue that takes no lock:
 * a world opened, a world closed, the game quitting. It never waits for
 * this thread. Workers hand it the chunks they built through each world's
 * own map of chunks to write, and ask it for sections to read, which it
 * hands back to the workers as loads, which they put into the store. Reads
 * come before writes, and between the sections of a write, so that land
 * needed now does not wait behind a write.
 *
 * <p>Each world and dimension has its own {@link World}, with its own
 * folder and its own chunks to write, so land is only ever written to the
 * files of the world it was captured in. A world is closed in the order
 * the messages came, so a world left and opened again reads what was
 * written before it was left.
 */
public final class DiskIo {
	/** Chunks waiting to be written go to disk this often. */
	public static final long WRITE_EVERY_NS = 5_000_000_000L;
	/** At this many chunks waiting, or half the bytes allowed, they are written at once. */
	private static final int WRITE_AT = 4_096;
	/**
	 * The chunks waiting are written as soon as they take this share of their limit, reads or not. The limit is
	 * far above what a write leaves waiting, so that a chunk is dropped from the writes only when the disk cannot
	 * keep up at all.
	 */
	private static final int WRITE_SHARE = 8;
	/** Sections of the list of land handed to the renderer at once. */
	private static final int INDEX_BATCH = 4_096;
	/** Heap bytes of one entry of the set of sections the files hold. */
	private static final long INDEX_ENTRY_BYTES = 16L;
	/**
	 * The disk cap: the bytes the files of one world may take, all its dimensions together. The player's setting
	 * comes with the others; until then {@code -Dolivine.debug.diskCap=n}, in MB, stands in for it.
	 */
	public static final long DISK_CAP = Math.max(16L, Long.getLong("olivine.debug.diskCap", 2048L)) << 20;
	/** At the cap, files are deleted until the world's take this share of it, so that the next write does not start again. */
	private static final double CAP_DOWN_TO = 0.9;
	/** A file written this recently is deleted at the cap only when nothing else is left: it is the land the player is on. */
	private static final long RECENT_MS = 120_000L;
	/**
	 * Nor is a file of the open dimension that comes this near, in blocks, to where the player was when the world
	 * was opened. Without its land the level above would be drawn right past the game's terrain, and over it.
	 */
	private static final int NEAR_BLOCKS = 1_024;
	/** The I/O thread stops reading while this many loads wait for a worker. */
	private static final int MAX_LOADS_WAITING = 64;
	/** Region files kept open at once, per world. */
	private static final int OPEN_FILES = 64;
	/** How long closing a world waits for the builds of its last chunks. */
	private static final long BUILDS_WAIT_NS = 5_000_000_000L;
	/** A region file's name. Nine digits at most, so that a stray name is not taken and the number always fits an int. */
	private static final Pattern FILE = Pattern.compile("l([0-4])\\.(-?\\d{1,9})\\.(-?\\d{1,9})\\.olr");
	private static final String IDENTITY = "world.txt";
	/** The form of world.txt as written; anything else is a damaged file. */
	private static final Pattern IDENTITY_FORM = Pattern.compile("seed=-?\\d{1,19}\nsave-folder-created-seconds=-?\\d{1,19}\n");

	/** Where the land read goes: the workers, through their loads, and the renderer, through the list of land there is. */
	public interface Sink {
		/**
		 * Hands over one section that was asked for, with the chunks waiting to be written laid over what the
		 * files hold; its spans hold the game's numbers for the states. Null arrays: there is no land there.
		 */
		void loaded(World world, long key, short[][] start, long[][] spans);

		/** Hands over part of the list of sections the files hold, with each one's length before compression. */
		void indexed(World world, long[] keys, int[] rawBytes);

		/** Loads that wait for a worker. */
		int waitingLoads();
	}

	/** One world and dimension: its folder, and the chunks waiting to be written to it. */
	public static final class World {
		public final String saveName;
		final Path saveFolder;
		final Path root;
		public final Path folder;
		final long seed;
		final int lowestY;
		public final long generation;
		final int startX;
		final int startZ;
		/**
		 * Chunks built and not written yet, by chunk; a newer build of a chunk replaces the one waiting. Workers add,
		 * the I/O thread takes a chunk out once it is written, and lays these over the sections it reads.
		 */
		final ConcurrentHashMap<Long, ChunkColumns> waiting = new ConcurrentHashMap<>();
		/** Heap bytes of the chunks waiting, and the most they may take: past it a chunk is not kept for writing. */
		public final AtomicLong waitingBytes = new AtomicLong();
		final long maxWaitingBytes;
		/** The same bytes over every world, as the RAM cap counts them. */
		private final AtomicLong allWaitingBytes;
		/** Sections asked for by the workers, by key. */
		final ConcurrentLinkedQueue<Long> reads = new ConcurrentLinkedQueue<>();
		/** Snapshots of this world queued or being built. Closing waits for them, so that the last chunks are written too. */
		public final AtomicInteger builds = new AtomicInteger();
		/** False once a write failed: nothing more is kept for writing in this play. */
		volatile boolean writing = true;
		/** True until the land in the files has been handed to the workers. */
		volatile boolean loading = true;
		volatile long loadDoneNs;
		final long openedNs = System.nanoTime();
		final AtomicInteger dropped = new AtomicInteger();

		// The I/O thread's own.
		private final LinkedHashMap<String, RegionFile> files = new LinkedHashMap<>(16, 0.75F, true);
		/** Every section the files hold, by key; kept as sections are written and files deleted. */
		private final LongOpenHashSet onDisk = new LongOpenHashSet();
		long readsServed;
		long readsNone;
		/** Bytes of the files of the world's other dimensions, as last listed. */
		long otherDimensionsBytes;
		long capDeletedFiles;
		long capDeletedBytes;
		/** Files that could not be opened or written this play: their land is not written, the rest is. */
		final Set<String> unwritable = new HashSet<>();
		/** Sections the files held when the world was opened. */
		long listed;
		private final Set<String> reported = new HashSet<>();
		long diskBytes;
		long sectionsRead;
		long chunkLevelsRead;
		long bytesRead;
		long readNs;
		long sectionsWritten;
		long bytesWritten;
		long writeNs;
		long maxFlushNs;
		long flushes;
		long chunksWritten;
		long damaged;
		long skipped;

		World(String saveName, Path saveFolder, Path root, Path folder, long seed, int lowestY, long generation, int startX, int startZ,
			long maxWaitingBytes, AtomicLong allWaitingBytes) {
			this.maxWaitingBytes = maxWaitingBytes;
			this.allWaitingBytes = allWaitingBytes;
			this.saveName = saveName;
			this.saveFolder = saveFolder;
			this.root = root;
			this.folder = folder;
			this.seed = seed;
			this.lowestY = lowestY;
			this.generation = generation;
			this.startX = startX;
			this.startZ = startZ;
		}

		/** Keeps a chunk's new columns for the next write. Workers; takes no lock the render thread takes. */
		public void add(ChunkColumns columns) {
			if (!this.writing) {
				return;
			}
			if (this.waitingBytes.get() >= this.maxWaitingBytes) {
				if (this.dropped.getAndIncrement() == 0) {
					Olivine.LOG.warn("Olivine: {} chunks, {} KB, wait to be written, and the disk does not keep up; more are kept in memory only, "
							+ "and lost for this play if the RAM cap lets go of them",
						this.waiting.size(), this.waitingBytes.get() >> 10);
				}
				return;
			}
			ChunkColumns old = this.waiting.put(LodStore.key(columns.chunkX, columns.chunkZ), columns);
			this.countWaiting(columns.bytes() - (old == null ? 0L : old.bytes()));
		}

		void countWaiting(long bytes) {
			this.waitingBytes.addAndGet(bytes);
			this.allWaitingBytes.addAndGet(bytes);
		}

		/** True when the chunks waiting should be written now, before their time. */
		boolean full() {
			return this.waiting.size() >= WRITE_AT || this.waitingBytes.get() >= this.maxWaitingBytes / WRITE_SHARE;
		}

		/** True while the land in the files is still being handed to the workers. Any thread. */
		public boolean loading() {
			return this.loading;
		}

		/** Nanoseconds from opening to the last section read, or 0 while reading. */
		public long loadNs() {
			return this.loadDoneNs == 0L ? 0L : this.loadDoneNs - this.openedNs;
		}
	}

	private final ConcurrentLinkedQueue<Runnable> messages = new ConcurrentLinkedQueue<>();
	private final Sink sink;
	private final LongSupplier currentGeneration;
	private final Thread thread;
	private final List<World> open = new ArrayList<>();
	private StateNames names;
	private volatile boolean stopped;
	private volatile long diskBytes;
	/** Heap bytes of the chunks waiting to be written, in every world. */
	private final AtomicLong waitingBytes = new AtomicLong();
	/** Heap bytes of the sets of sections the files hold, of every world open. */
	private volatile long indexBytes;
	private volatile String summary = "none";
	private long nextWriteNs = System.nanoTime() + WRITE_EVERY_NS;
	private static final String DUMP = System.getProperty("olivine.debug.dumpStore", "");

	public DiskIo(Sink sink, LongSupplier currentGeneration) {
		this.sink = sink;
		this.currentGeneration = currentGeneration;
		this.thread = new Thread(this::run, "Olivine I/O");
		this.thread.setDaemon(true);
		this.thread.setPriority(Thread.NORM_PRIORITY - 2);
		// Debug: the n-th section written waits this long between its block and its entry, so that the game can be killed there.
		int pause = Integer.getInteger("olivine.debug.writePauseMs", 0);
		int pauseAt = Integer.getInteger("olivine.debug.writePauseAt", 1);
		if (pause > 0) {
			AtomicInteger writes = new AtomicInteger();
			RegionFile.betweenBlockAndEntry = () -> {
				if (writes.incrementAndGet() != pauseAt) {
					return;
				}
				Olivine.LOG.info("Olivine: pausing {} ms between a section's block and its entry, at write {}", pause, pauseAt);
				try {
					Thread.sleep(pause);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			};
		}
	}

	public void start() {
		this.thread.start();
	}

	/** Whether the debug switch that writes the store out at the end of a world is on. */
	public static boolean dumping() {
		return !DUMP.isBlank();
	}

	/** Bytes of the files of the world opened last. Any thread. */
	public long diskBytes() {
		return this.diskBytes;
	}

	/** What the files did, for the log. Any thread. */
	public String summary() {
		return this.summary;
	}

	// ---- messages, posted from the render thread -------------------------

	/**
	 * A world to keep on disk, and to read the land of. Render thread;
	 * touches no file.
	 *
	 * @param saveFolder the game's save folder, whose age tells a world from one made again under its name
	 * @param root the folder of this save's land
	 * @param dimension the folder of this dimension's land, under root
	 */
	public World open(String saveName, Path saveFolder, Path root, Path dimension, long seed, int lowestY, long generation, int x, int z,
		long maxWaitingBytes) {
		World world = new World(saveName, saveFolder, root, dimension, seed, lowestY, generation, x, z, maxWaitingBytes, this.waitingBytes);
		this.post(() -> this.opened(world));
		return world;
	}

	/** A world left: its last chunks are written and its files closed. Render thread; touches no file. */
	public void close(World world, java.util.function.Supplier<Long2ObjectOpenHashMap<ChunkColumns>> storeForCheck) {
		// The store's land, for the debug switch that checks the files, is taken on the I/O thread, not here.
		this.post(() -> this.closed(world, storeForCheck == null ? null : storeForCheck.get()));
	}

	/**
	 * The game quits: every world still open is closed, and this waits until
	 * that is done or the time is up. Called from the shutdown hook, once the
	 * game's last frame is gone.
	 *
	 * @return the nanoseconds it waited
	 */
	public long stopAndWait(Long2ObjectOpenHashMap<ChunkColumns> storeForCheck, long timeoutMs) {
		long start = System.nanoTime();
		this.post(() -> {
			for (World world : new ArrayList<>(this.open)) {
				this.closed(world, storeForCheck);
			}
			this.stopped = true;
		});
		try {
			this.thread.join(timeoutMs);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return System.nanoTime() - start;
	}

	/** Asks for a section to be read and handed to the workers. Any thread; takes no lock. */
	public void read(World world, long key) {
		world.reads.add(key);
		LockSupport.unpark(this.thread);
	}

	/** Heap bytes of the chunks waiting to be written, in every world. Any thread. */
	public long waitingBytes() {
		return this.waitingBytes.get();
	}

	/** Heap bytes of the sets of sections the files hold. Any thread. */
	public long indexBytes() {
		return this.indexBytes;
	}

	private void post(Runnable message) {
		this.messages.add(message);
		LockSupport.unpark(this.thread);
	}

	// ---- the I/O thread ---------------------------------------------------

	private void run() {
		while (!this.stopped) {
			try {
				Runnable message = this.messages.poll();
				if (message != null) {
					message.run();
					continue;
				}
				boolean full = false;
				for (World world : this.open) {
					full |= world.full();
				}
				// Reads come first, unless the chunks waiting to be written pile up: a write serves reads between its sections.
				if (!full && this.serveReads(null)) {
					continue;
				}
				this.writeIfDue(false);
				long wait = this.nextWriteNs - System.nanoTime();
				if (wait > 0L) {
					LockSupport.parkNanos(this, Math.min(wait, 1_000_000_000L));
				}
			} catch (Throwable t) {
				Olivine.LOG.error("Olivine's I/O thread failed", t);
			}
		}
	}

	private void writeIfDue(boolean now) {
		long time = System.nanoTime();
		boolean full = false;
		for (World world : this.open) {
			full |= world.full();
		}
		if (!now && !full && time < this.nextWriteNs) {
			return;
		}
		this.nextWriteNs = time + WRITE_EVERY_NS;
		for (World world : this.open) {
			this.write(world);
		}
	}

	private void opened(World world) {
		this.open.add(world);
		if (this.names == null) {
			this.names = new StateNames();
		}
		try {
			this.checkIdentity(world);
			this.keepUnderCap(world, true);
			this.diskBytes = this.listAndIndex(world);
		} catch (IOException | RuntimeException e) {
			world.writing = false;
			Olivine.LOG.warn("Olivine cannot keep land on disk for {}: {}", world.folder, describe(e));
		} finally {
			world.loading = false;
			world.loadDoneNs = System.nanoTime();
		}
		this.reportUnknownStates(world);
		this.summary = this.describeWorld(world);
		Olivine.LOG.info("Olivine read {}: {}", world.folder, this.summary);
	}

	/**
	 * The save folder's age and the seed, kept beside the land. A world
	 * deleted and made again under the same name has a younger folder, so
	 * the land kept for the old one is deleted, every dimension of it. The
	 * age is kept in whole seconds: the file system keeps a fraction, which
	 * Java reads today as zero and a later Java might not.
	 */
	private void checkIdentity(World world) throws IOException {
		ThreadRules.offRenderThread("checking the files' world");
		long created = Files.readAttributes(world.saveFolder, BasicFileAttributes.class).creationTime().to(TimeUnit.SECONDS);
		String expected = "seed=" + world.seed + "\nsave-folder-created-seconds=" + created + "\n";
		Path identity = world.root.resolve(IDENTITY);
		String found = null;
		boolean damaged = false;
		if (Files.exists(identity)) {
			try {
				// Bytes that are not UTF-8 become replacement characters here, and the file then does not match the form.
				found = new String(Files.readAllBytes(identity), StandardCharsets.UTF_8);
				damaged = !IDENTITY_FORM.matcher(found).matches();
			} catch (IOException e) {
				found = describe(e);
				damaged = true;
			}
		}
		if (expected.equals(found)) {
			return;
		}
		if (damaged) {
			// A damaged file costs only itself: a world made again with a damaged file as well is far rarer than the damage alone.
			Olivine.LOG.warn("Olivine: {} cannot be read as Olivine writes it; it is written again and the land kept is kept", identity);
		} else if (found != null) {
			int deleted = this.deleteLand(world.root);
			Olivine.LOG.info("Olivine: the land kept under {} was another world's ({}), now {}; {} files deleted",
				world.root, found.replace('\n', ' ').trim(), expected.replace('\n', ' ').trim(), deleted);
		}
		Files.createDirectories(world.root);
		Path temporary = world.root.resolve(IDENTITY + ".tmp");
		Files.writeString(temporary, expected, StandardCharsets.UTF_8);
		Files.move(temporary, identity, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	/**
	 * Deletes Olivine's own region files in every folder under a save's
	 * folder of land, and nothing else. A dimension's path may hold slashes,
	 * so its folder may lie at any depth. Links are not followed, so nothing
	 * outside the folder is touched.
	 */
	private int deleteLand(Path root) throws IOException {
		ThreadRules.offRenderThread("listing the land to delete");
		int[] deleted = {0};
		int[] failed = {0};
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				String name = file.getFileName().toString();
				String base = name.endsWith(".tmp") ? name.substring(0, name.length() - 4) : name;
				if (attributes.isRegularFile() && FILE.matcher(base).matches()) {
					ThreadRules.offRenderThread("deleting a region file");
					try {
						Files.deleteIfExists(file);
						deleted[0]++;
					} catch (IOException e) {
						failed[0]++;
						Olivine.LOG.warn("Olivine could not delete {}: {}", file, describe(e));
					}
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				failed[0]++;
				Olivine.LOG.warn("Olivine could not look at {}: {}", file, describe(e));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException e) {
				return FileVisitResult.CONTINUE;
			}
		});
		if (failed[0] > 0) {
			// Land of the other world would stay, and be read as this one's. Its identity is left as it was, and this
			// world's land is neither read nor kept in this play; the next play tries again.
			throw new IOException(failed[0] + " files of another world's land could not be deleted or looked at, so this world's land is not kept in this play");
		}
		return deleted[0];
	}

	/**
	 * Lists the world's files and reads their headers, not their land: every
	 * section they hold goes into the world's set and, nearest to where the
	 * player came in first, by its level's reach, to the renderer, which asks
	 * for what it needs. Returns the bytes of the files.
	 */
	private long listAndIndex(World world) throws IOException {
		ThreadRules.offRenderThread("listing region files");
		if (!Files.isDirectory(world.folder)) {
			return 0L;
		}
		List<int[]> found = new ArrayList<>();
		long bytes = 0L;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(world.folder, "l*.olr*")) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				if (name.endsWith(".olr.tmp")) {
					// Left by a copy that a crash cut short; the file it was copied from is whole.
					Files.delete(file);
					continue;
				}
				Matcher m = FILE.matcher(name);
				if (m.matches()) {
					long size;
					try {
						size = Files.size(file);
					} catch (IOException e) {
						// Gone since it was listed: there is nothing of it to read.
						continue;
					}
					found.add(new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))});
					bytes += size;
				}
			}
		}
		world.diskBytes = bytes;
		this.diskBytes = bytes;
		List<long[]> sections = new ArrayList<>();
		for (int[] f : found) {
			int level = f[0];
			RegionFile file;
			try {
				file = this.region(world, level, f[1], f[2]);
			} catch (IOException e) {
				world.damaged++;
				if (world.reported.add(RegionFile.name(level, f[1], f[2]))) {
					Olivine.LOG.warn("Olivine: {} in {} cannot be opened: {}; its land is not read, the rest is",
						RegionFile.name(level, f[1], f[2]), world.folder, describe(e));
				}
				continue;
			}
			if (file.unreadable() != null) {
				this.report(world, file, file.unreadable());
				continue;
			}
			if (file.lost() > 0) {
				world.damaged += file.lost();
				this.report(world, file, file.lost() + " sections point outside the file, which is cut short");
			}
			double reach = 512.0 * (1 << level);
			double blocks = 64 << level;
			for (int i = 0; i < RegionFile.SECTIONS; i++) {
				if (file.has(i)) {
					int sx = f[1] * RegionFile.ALONG + i % RegionFile.ALONG;
					int sz = f[2] * RegionFile.ALONG + i / RegionFile.ALONG;
					long key = LodStore.sectionKey(level, sx, sz);
					world.onDisk.add(key);
					double dx = (sx + 0.5) * blocks - world.startX;
					double dz = (sz + 0.5) * blocks - world.startZ;
					// By the distance over the level's reach, as the renderer ranks: what a view needs first comes first.
					sections.add(new long[] {(long) (1000.0 * Math.sqrt(dx * dx + dz * dz) / reach), key, file.rawLength(i)});
				}
			}
		}
		this.indexBytes = world.onDisk.size() * INDEX_ENTRY_BYTES;
		sections.sort((a, b) -> Long.compare(a[0], b[0]));
		for (int from = 0; from < sections.size(); from += INDEX_BATCH) {
			if (this.currentGeneration.getAsLong() != world.generation) {
				Olivine.LOG.info("Olivine: the world changed while its land was listed; the rest is not handed over");
				return bytes;
			}
			int n = Math.min(INDEX_BATCH, sections.size() - from);
			long[] keys = new long[n];
			int[] raw = new int[n];
			for (int i = 0; i < n; i++) {
				keys[i] = sections.get(from + i)[1];
				raw[i] = (int) sections.get(from + i)[2];
			}
			this.sink.indexed(world, keys, raw);
		}
		world.listed = sections.size();
		return bytes;
	}

	/** Reads the sections the workers asked for. Only those of {@code only} when it is given. Returns whether any was read. */
	private boolean serveReads(World only) {
		boolean any = false;
		for (World world : this.open) {
			if (only != null && world != only) {
				continue;
			}
			for (Long key = world.reads.poll(); key != null; key = world.reads.poll()) {
				if (this.currentGeneration.getAsLong() != world.generation) {
					// Asked for in a world that is gone; nobody waits for it.
					world.reads.clear();
					break;
				}
				any = true;
				this.readForLoad(world, key);
				while (this.sink.waitingLoads() > MAX_LOADS_WAITING && this.currentGeneration.getAsLong() == world.generation) {
					LockSupport.parkNanos(200_000L);
				}
			}
		}
		return any;
	}

	/**
	 * Reads one section for the workers: what the files hold, if they hold
	 * it, with the chunks waiting to be written laid over it, since those are
	 * newer. A section that cannot be read is handed over without its land.
	 */
	private void readForLoad(World world, long key) {
		int level = LodStore.sectionLevel(key);
		int sx = LodStore.sectionX(key);
		int sz = LodStore.sectionZ(key);
		int along = SectionCodec.along(level);
		short[][] start = null;
		long[][] spans = null;
		long begin = System.nanoTime();
		world.readsServed++;
		if (world.onDisk.contains(key)) {
			SectionCodec.Section section = null;
			try {
				section = this.readSection(world, level, sx, sz);
			} catch (RuntimeException e) {
				// Whatever goes wrong, the read is answered: a mesh waits for it.
				world.damaged++;
				Olivine.LOG.warn("Olivine could not read section {},{} of level {} in {}: {}", sx, sz, level, world.folder, describe(e));
			}
			if (section != null) {
				start = section.start;
				spans = section.spans;
			}
		} else {
			world.readsNone++;
		}
		// The chunks not written yet, at this level.
		int baseX = sx * along;
		int baseZ = sz * along;
		if (!world.waiting.isEmpty()) {
			if (world.waiting.size() < along * along) {
				for (ChunkColumns c : world.waiting.values()) {
					int x = c.chunkX - baseX;
					int z = c.chunkZ - baseZ;
					if (x >= 0 && x < along && z >= 0 && z < along && c.has(level)) {
						if (start == null) {
							start = new short[along * along][];
							spans = new long[along * along][];
						}
						start[z * along + x] = c.levelStart(level);
						spans[z * along + x] = c.levelSpans(level);
					}
				}
			} else {
				for (int i = 0; i < along * along; i++) {
					ChunkColumns c = world.waiting.get(LodStore.key(baseX + i % along, baseZ + i / along));
					if (c != null && c.has(level)) {
						if (start == null) {
							start = new short[along * along][];
							spans = new long[along * along][];
						}
						start[i] = c.levelStart(level);
						spans[i] = c.levelSpans(level);
					}
				}
			}
		}
		world.readNs += System.nanoTime() - begin;
		this.sink.loaded(world, key, start, spans);
	}

	/** One section from its file, with the game's numbers for its states; null when it cannot be read. */
	private SectionCodec.Section readSection(World world, int level, int sx, int sz) {
		RegionFile file;
		try {
			file = this.region(world, level, Math.floorDiv(sx, RegionFile.ALONG), Math.floorDiv(sz, RegionFile.ALONG));
		} catch (IOException e) {
			world.damaged++;
			if (world.reported.add(RegionFile.name(level, Math.floorDiv(sx, RegionFile.ALONG), Math.floorDiv(sz, RegionFile.ALONG)))) {
				Olivine.LOG.warn("Olivine: a file of {} cannot be opened again: {}; its land is not read, the rest is", world.folder, describe(e));
			}
			return null;
		}
		SectionCodec.Section section;
		try {
			byte[] raw = file.read(RegionFile.index(sx, sz));
			if (raw == null) {
				return null;
			}
			world.bytesRead += raw.length;
			section = SectionCodec.decode(raw, level, sx, sz);
		} catch (SectionCodec.BadData | IOException e) {
			world.damaged++;
			this.report(world, file, "section " + sx + "," + sz + ": " + e.getMessage());
			return null;
		}
		// The game's numbers for the states, in place of the palette's.
		int[] numbers = new int[section.palette.length];
		for (int i = 0; i < numbers.length; i++) {
			numbers[i] = this.names.number(section.palette[i]);
		}
		for (long[] spans : section.spans) {
			if (spans != null) {
				for (int i = 0; i < spans.length; i++) {
					long span = spans[i];
					spans[i] = span & ~(0xFFFFFL << 24) | (long) numbers[Spans.state(span)] << 24;
				}
			}
		}
		world.sectionsRead++;
		world.chunkLevelsRead += section.chunkCount();
		return section;
	}

	/**
	 * Keeps the files of the world, all its dimensions together, under the disk cap. Over it, files are deleted
	 * until they take 90% of it: level 0 first, the file written longest ago first, then level 1, and so on, so
	 * the coarse land of the horizon goes last. A file written in the last two minutes, or one that comes within
	 * 1,024 blocks of where the player was at opening, goes only when nothing else is left. Only Olivine's own region files are deleted. The sections of a deleted file are no longer read;
	 * asked for, they answer that there is no land, and the section above is drawn in their place.
	 *
	 * @param atOpen whether the world is being opened: the other dimensions are listed then, and the total said
	 */
	private void keepUnderCap(World world, boolean atOpen) throws IOException {
		ThreadRules.offRenderThread("listing the land of a world for the disk cap");
		if (!Files.isDirectory(world.root)) {
			return;
		}
		record Entry(Path path, int level, long size, long modified, boolean keep) { }
		List<Entry> all = new ArrayList<>();
		long now = System.currentTimeMillis();
		long[] total = {0L};
		long[] here = {0L};
		Files.walkFileTree(world.root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
				Matcher m = FILE.matcher(file.getFileName().toString());
				if (attributes.isRegularFile() && m.matches()) {
					int level = Integer.parseInt(m.group(1));
					long modified = attributes.lastModifiedTime().toMillis();
					boolean keep = now - modified < RECENT_MS || file.getParent().equals(world.folder)
						&& nearStart(world, level, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
					all.add(new Entry(file, level, attributes.size(), modified, keep));
					total[0] += attributes.size();
					if (file.getParent().equals(world.folder)) {
						here[0] += attributes.size();
					}
				}
				return FileVisitResult.CONTINUE;
			}

			// A folder that cannot be read, or a file gone during the walk, costs only itself.
			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException e) {
				return FileVisitResult.CONTINUE;
			}
		});
		world.otherDimensionsBytes = total[0] - here[0];
		if (atOpen) {
			Olivine.LOG.info("Olivine: the land of {} takes {} MB on disk in {} files, against a cap of {} MB", world.saveName,
				total[0] >> 20, all.size(), DISK_CAP >> 20);
		}
		if (total[0] <= DISK_CAP) {
			return;
		}
		// Finest level first, the one written longest ago first; recent files and those near the player after all the others.
		all.sort((a, b) -> {
			if (a.keep != b.keep) {
				return a.keep ? 1 : -1;
			}
			return a.level != b.level ? Integer.compare(a.level, b.level) : Long.compare(a.modified, b.modified);
		});
		long target = (long) (DISK_CAP * CAP_DOWN_TO);
		long before = total[0];
		int deleted = 0;
		int[] byLevel = new int[ChunkColumns.LEVELS];
		for (Entry e : all) {
			if (total[0] <= target) {
				break;
			}
			String name = e.path.getFileName().toString();
			boolean open = e.path.getParent().equals(world.folder);
			if (open) {
				RegionFile file = world.files.remove(name);
				if (file != null) {
					try {
						file.close();
					} catch (IOException x) {
						Olivine.LOG.warn("Olivine could not close {}: {}", file.path, describe(x));
					}
				}
			}
			ThreadRules.offRenderThread("deleting a region file at the disk cap");
			try {
				Files.deleteIfExists(e.path);
			} catch (IOException x) {
				Olivine.LOG.warn("Olivine could not delete {} at the disk cap: {}", e.path, describe(x));
				continue;
			}
			total[0] -= e.size;
			deleted++;
			byLevel[e.level]++;
			world.capDeletedFiles++;
			world.capDeletedBytes += e.size;
			if (open) {
				world.diskBytes -= e.size;
				Matcher m = FILE.matcher(name);
				if (m.matches()) {
					int rx = Integer.parseInt(m.group(2));
					int rz = Integer.parseInt(m.group(3));
					for (int i = 0; i < RegionFile.SECTIONS; i++) {
						world.onDisk.remove(LodStore.sectionKey(e.level, rx * RegionFile.ALONG + i % RegionFile.ALONG, rz * RegionFile.ALONG + i / RegionFile.ALONG));
					}
				}
			} else {
				world.otherDimensionsBytes -= e.size;
			}
		}
		this.indexBytes = world.onDisk.size() * INDEX_ENTRY_BYTES;
		this.diskBytes = world.diskBytes;
		Olivine.LOG.info("Olivine: the land of {} took {} MB, over the disk cap of {} MB; {} files deleted, {} of each level from 0 to 4, now {} MB",
			world.saveName, before >> 20, DISK_CAP >> 20, deleted, java.util.Arrays.toString(byLevel), total[0] >> 20);
	}

	/** Whether a region file of the open dimension comes within NEAR_BLOCKS of where the player was at opening. */
	private static boolean nearStart(World world, int level, int regionX, int regionZ) {
		long size = (long) RegionFile.ALONG * LodStore.SECTION_SIZE << level;
		long x0 = regionX * size;
		long z0 = regionZ * size;
		long dx = Math.max(0L, Math.max(x0 - world.startX, world.startX - (x0 + size)));
		long dz = Math.max(0L, Math.max(z0 - world.startZ, world.startZ - (z0 + size)));
		return dx * dx + dz * dz < (long) NEAR_BLOCKS * NEAR_BLOCKS;
	}

	private void closed(World world, Long2ObjectOpenHashMap<ChunkColumns> storeForCheck) {
		if (!this.open.remove(world)) {
			return;
		}
		long start = System.nanoTime();
		// The chunks captured before the world was left are still being built; they belong to it.
		while (world.builds.get() > 0 && System.nanoTime() - start < BUILDS_WAIT_NS) {
			LockSupport.parkNanos(1_000_000L);
		}
		if (world.builds.get() > 0) {
			Olivine.LOG.warn("Olivine: {} chunks of {} were still being built after {} s, and are not written",
				world.builds.get(), world.folder, BUILDS_WAIT_NS / 1_000_000_000L);
		}
		this.write(world);
		for (RegionFile file : world.files.values()) {
			try {
				file.close();
			} catch (IOException e) {
				Olivine.LOG.warn("Olivine could not close {}: {}", file.path, describe(e));
			}
		}
		world.files.clear();
		// The list of what its files hold goes with the world: the RAM cap counts only the worlds still open.
		long index = 0L;
		for (World other : this.open) {
			index += other.onDisk.size() * INDEX_ENTRY_BYTES;
		}
		this.indexBytes = index;
		this.summary = this.describeWorld(world);
		Olivine.LOG.info("Olivine closed {} in {} ms: {}", world.folder, (System.nanoTime() - start) / 1_000_000L, this.summary);
		if (storeForCheck != null && dumping()) {
			this.dump(world, storeForCheck);
		}
	}

	// ---- writing ----------------------------------------------------------

	/** Writes every chunk waiting, section by section, each merged with what its file holds. */
	private void write(World world) {
		if (!world.writing || world.waiting.isEmpty()) {
			return;
		}
		long start = System.nanoTime();
		// Sections of each level, by region so that a file is opened once. A chunk stays in the map until it is
		// written, so that a read meanwhile still finds it; a newer build of it then stays for the next write.
		TreeMap<Long, List<ChunkColumns>> bySection = new TreeMap<>();
		List<ChunkColumns> taken = new ArrayList<>();
		int chunks = 0;
		for (ChunkColumns columns : world.waiting.values()) {
			taken.add(columns);
			chunks++;
			for (int level = 0; level < ChunkColumns.LEVELS; level++) {
				int along = SectionCodec.along(level);
				int sx = Math.floorDiv(columns.chunkX, along);
				int sz = Math.floorDiv(columns.chunkZ, along);
				bySection.computeIfAbsent(order(level, sx, sz), k -> new ArrayList<>()).add(columns);
			}
		}
		try {
			for (Map.Entry<Long, List<ChunkColumns>> entry : bySection.entrySet()) {
				List<ChunkColumns> list = entry.getValue();
				int level = (int) (entry.getKey() >>> 60);
				int along = SectionCodec.along(level);
				int sx = Math.floorDiv(list.get(0).chunkX, along);
				int sz = Math.floorDiv(list.get(0).chunkZ, along);
				String name = RegionFile.name(level, Math.floorDiv(sx, RegionFile.ALONG), Math.floorDiv(sz, RegionFile.ALONG));
				if (world.unwritable.contains(name)) {
					continue;
				}
				try {
					if (this.writeSection(world, level, sx, sz, list)) {
						world.onDisk.add(LodStore.sectionKey(level, sx, sz));
					}
				} catch (FileSystemException e) {
					// This one file cannot be opened or written, as when it can only be read: its land is lost, the rest is written.
					world.unwritable.add(name);
					world.skipped++;
					Olivine.LOG.warn("Olivine: {} in {} cannot be written: {}; its land is not kept, the rest is", name, world.folder, describe(e));
				}
				// Land asked for does not wait for the rest of the write.
				this.serveReads(world);
			}
			for (ChunkColumns columns : taken) {
				if (world.waiting.remove(LodStore.key(columns.chunkX, columns.chunkZ), columns)) {
					world.countWaiting(-columns.bytes());
				}
			}
		} catch (IOException | SectionCodec.BadData | RuntimeException e) {
			world.writing = false;
			for (Map.Entry<Long, ChunkColumns> left : world.waiting.entrySet()) {
				if (world.waiting.remove(left.getKey(), left.getValue())) {
					world.countWaiting(-left.getValue().bytes());
				}
			}
			Olivine.LOG.warn("Olivine stops keeping land on disk for {} in this play: {}", world.folder, describe(e));
		}
		this.indexBytes = world.onDisk.size() * INDEX_ENTRY_BYTES;
		if (world.writing && world.diskBytes + world.otherDimensionsBytes > DISK_CAP) {
			try {
				this.keepUnderCap(world, false);
			} catch (IOException e) {
				Olivine.LOG.warn("Olivine could not keep the land of {} under the disk cap: {}", world.saveName, describe(e));
			}
		}
		long took = System.nanoTime() - start;
		world.writeNs += took;
		world.maxFlushNs = Math.max(world.maxFlushNs, took);
		world.flushes++;
		world.chunksWritten += chunks;
		this.diskBytes = world.diskBytes;
		this.reportUnknownStates(world);
		if (ThreadRules.DEBUG) {
			Olivine.LOG.info("Olivine wrote {} chunks in {} sections in {} ms", chunks, bySection.size(), took / 1_000_000L);
		}
	}

	/** Sorts sections by level, then region, then place in the region. */
	private static long order(int level, int sx, int sz) {
		long rx = Math.floorDiv(sx, RegionFile.ALONG) & 0xFFFFFL;
		long rz = Math.floorDiv(sz, RegionFile.ALONG) & 0xFFFFFL;
		return (long) level << 60 | rx << 40 | rz << 20 | (long) RegionFile.index(sx, sz) & 0xFFFFFL;
	}

	/** Writes one section, merged with what its file holds. Returns false when its file is left as it is. */
	private boolean writeSection(World world, int level, int sx, int sz, List<ChunkColumns> chunks) throws IOException, SectionCodec.BadData {
		RegionFile file = this.region(world, level, Math.floorDiv(sx, RegionFile.ALONG), Math.floorDiv(sz, RegionFile.ALONG));
		if (file.newer()) {
			// Written by a newer Olivine: its land is not written over, and the rest of the world's is still written.
			this.report(world, file, file.unreadable());
			world.skipped++;
			return false;
		}
		int index = RegionFile.index(sx, sz);
		int along = SectionCodec.along(level);
		int count = along * along;
		short[][] start = new short[count][];
		long[][] spans = new long[count][];
		List<String> palette = new ArrayList<>();
		Map<String, Integer> paletteIndex = new HashMap<>();
		// What the file holds of the section's other chunks is kept.
		if (file.unreadable() == null) {
			try {
				byte[] raw = file.read(index);
				if (raw != null) {
					SectionCodec.Section old = SectionCodec.decode(raw, level, sx, sz);
					int[] remap = new int[old.palette.length];
					for (int i = 0; i < remap.length; i++) {
						remap[i] = paletteIndex.computeIfAbsent(old.palette[i], name -> {
							palette.add(name);
							return palette.size() - 1;
						});
					}
					for (int c = 0; c < count; c++) {
						if (old.start[c] != null) {
							start[c] = old.start[c];
							spans[c] = old.spans[c];
							for (int i = 0; i < spans[c].length; i++) {
								long span = spans[c][i];
								spans[c][i] = span & ~(0xFFFFFL << 24) | (long) remap[Spans.state(span)] << 24;
							}
						}
					}
				}
			} catch (SectionCodec.BadData e) {
				world.damaged++;
				this.report(world, file, "section " + sx + "," + sz + " is written again: " + e.getMessage());
			}
		} else {
			this.report(world, file, file.unreadable() + "; it is started again");
		}
		// Then the chunks captured in this play take their places.
		for (ChunkColumns columns : chunks) {
			int c = (columns.chunkZ - sz * along) * along + (columns.chunkX - sx * along);
			long[] from = columns.levelSpans(level);
			long[] to = new long[from.length];
			for (int i = 0; i < from.length; i++) {
				long span = from[i];
				String name = this.names.name(Spans.state(span));
				int at = paletteIndex.computeIfAbsent(name, n -> {
					palette.add(n);
					return palette.size() - 1;
				});
				to[i] = span & ~(0xFFFFFL << 24) | (long) at << 24;
			}
			start[c] = columns.levelStart(level);
			spans[c] = to;
		}
		// States no chunk uses any more leave the palette.
		boolean[] used = new boolean[palette.size()];
		for (long[] list : spans) {
			if (list != null) {
				for (long span : list) {
					used[Spans.state(span)] = true;
				}
			}
		}
		int[] compact = new int[palette.size()];
		List<String> kept = new ArrayList<>();
		for (int i = 0; i < used.length; i++) {
			if (used[i]) {
				compact[i] = kept.size();
				kept.add(palette.get(i));
			}
		}
		if (kept.size() != palette.size()) {
			for (long[] list : spans) {
				if (list != null) {
					for (int i = 0; i < list.length; i++) {
						list[i] = list[i] & ~(0xFFFFFL << 24) | (long) compact[Spans.state(list[i])] << 24;
					}
				}
			}
		}
		byte[] raw = SectionCodec.encode(new SectionCodec.Section(level, sx, sz, kept.toArray(new String[0]), start, spans));
		long grew = file.write(index, raw);
		world.diskBytes += grew;
		world.sectionsWritten++;
		world.bytesWritten += raw.length;
		return true;
	}

	private RegionFile region(World world, int level, int rx, int rz) throws IOException {
		String name = RegionFile.name(level, rx, rz);
		RegionFile file = world.files.get(name);
		if (file == null) {
			file = RegionFile.open(world.folder.resolve(name), level, rx, rz, world.lowestY);
			world.files.put(name, file);
			if (world.files.size() > OPEN_FILES) {
				Iterator<RegionFile> oldest = world.files.values().iterator();
				RegionFile closing = oldest.next();
				oldest.remove();
				try {
					closing.close();
				} catch (IOException e) {
					// The file being closed is to blame, not the one being opened.
					Olivine.LOG.warn("Olivine could not close {}: {}", closing.path, describe(e));
				}
			}
		}
		return file;
	}

	// ---- the log ----------------------------------------------------------

	/** One line per file and play for what is wrong with it. */
	private void report(World world, RegionFile file, String what) {
		if (world.reported.add(file.path.getFileName().toString())) {
			Olivine.LOG.warn("Olivine: {} in {}: {}; its land is not read, the rest is", file.path.getFileName(), world.folder, what);
		}
	}

	private void reportUnknownStates(World world) {
		if (this.names == null) {
			return;
		}
		Map<String, String> unknown = this.names.takeUnknown();
		for (Map.Entry<String, String> e : unknown.entrySet()) {
			Olivine.LOG.warn("Olivine: the files of {} name a block state the game does not have, {}: {}", world.folder, e.getKey(), e.getValue());
		}
	}

	private String describeWorld(World world) {
		return "files=" + world.diskBytes + "B listed sections=" + world.listed + " asked=" + world.readsServed + " (none on disk "
			+ world.readsNone + ") read sections=" + world.sectionsRead + " chunk-levels=" + world.chunkLevelsRead
			+ " raw=" + world.bytesRead + "B in " + world.readNs / 1_000_000L + "ms (" + world.readNs / Math.max(1L, world.sectionsRead) / 1000L
			+ "us each) load=" + world.loadNs() / 1_000_000L + "ms damaged=" + world.damaged
			+ " | written chunks=" + world.chunksWritten + " sections=" + world.sectionsWritten + " raw=" + world.bytesWritten
			+ "B in " + world.flushes + " writes, " + world.writeNs / 1_000_000L + "ms (" + world.writeNs / Math.max(1L, world.sectionsWritten) / 1000L
			+ "us a section, longest write " + world.maxFlushNs / 1_000_000L + "ms) writing=" + world.writing + " dropped=" + world.dropped
			+ " skipped=" + world.skipped + " | disk cap " + (DISK_CAP >> 20) + " MB, other dimensions " + (world.otherDimensionsBytes >> 20)
			+ " MB, deleted " + world.capDeletedFiles + " files, " + (world.capDeletedBytes >> 20) + " MB";
	}

	private static String describe(Throwable e) {
		return e.getClass().getSimpleName() + ": " + e.getMessage();
	}

	// ---- the check, a debug switch ------------------------------------------

	/**
	 * Writes the store as it was when the world was left, for a program
	 * outside the game that compares it with the files, span by span. Each
	 * chunk: x, z, whether captured, then for each level a flag and, when
	 * present, the span count of each column and each span's bottom, top,
	 * light, marks and block state by name.
	 */
	private void dump(World world, Long2ObjectOpenHashMap<ChunkColumns> store) {
		Path out = Path.of(DUMP).resolve("store-" + world.saveName + "-" + world.folder.getFileName() + "-" + world.generation + ".bin");
		ThreadRules.offRenderThread("writing the store for the check");
		try {
			Files.createDirectories(out.getParent());
			try (DataOutputStream data = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out)))) {
				data.writeInt(store.size());
				for (ChunkColumns c : store.values()) {
					data.writeInt(c.chunkX);
					data.writeInt(c.chunkZ);
					data.writeBoolean(c.captured);
					for (int level = 0; level < ChunkColumns.LEVELS; level++) {
						data.writeBoolean(c.has(level));
						if (!c.has(level)) {
							continue;
						}
						int columns = ChunkColumns.side(level) * ChunkColumns.side(level);
						for (int col = 0; col < columns; col++) {
							data.writeByte(c.end(level, col) - c.first(level, col));
						}
						for (long span : c.levelSpans(level)) {
							data.writeShort(Spans.bottom(span));
							data.writeShort(Spans.top(span));
							data.writeByte(Spans.light(span));
							data.writeByte((span & Spans.TREE) != 0L ? 1 : (span & Spans.TRUNK) != 0L ? 2 : 0);
							data.writeUTF(this.names.name(Spans.state(span)));
						}
					}
				}
			}
			Olivine.LOG.info("Olivine wrote the store of {} chunks to {} for the check", store.size(), out);
		} catch (IOException e) {
			Olivine.LOG.warn("Olivine could not write the store for the check: {}", describe(e));
		}
	}
}
