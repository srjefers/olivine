package io.github.srjefers.olivine;

import io.github.srjefers.olivine.bench.BenchDriver;
import io.github.srjefers.olivine.disk.DiskIo;
import io.github.srjefers.olivine.disk.SectionCodec;
import io.github.srjefers.olivine.experiment.Experiment;
import io.github.srjefers.olivine.game.BlockTable;
import io.github.srjefers.olivine.game.ChunkCapture;
import io.github.srjefers.olivine.game.ChunkSnapshot;
import io.github.srjefers.olivine.game.ColumnBuilder;
import io.github.srjefers.olivine.game.FarPlane;
import io.github.srjefers.olivine.game.FrameHooks;
import io.github.srjefers.olivine.game.LateScreenshots;
import io.github.srjefers.olivine.game.MainPass;
import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.LevelBuilder;
import io.github.srjefers.olivine.lod.LodStore;
import io.github.srjefers.olivine.lod.QuadList;
import io.github.srjefers.olivine.lod.SectionMesher;
import io.github.srjefers.olivine.lod.Workers;
import io.github.srjefers.olivine.metal.NativeLibrary;
import io.github.srjefers.olivine.metal.NativeThread;
import io.github.srjefers.olivine.render.LodRenderer;
import io.github.srjefers.olivine.render.QuadArena;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The LOD as a whole: it connects the game's chunk events to the capture,
 * the capture to the workers, and the workers to the store and the renderer.
 *
 * <p>A captured chunk is built into columns of every level, and the section
 * it lies in is meshed again at every level. A section of level 0 is meshed
 * at once. A coarser one covers up to 64 x 64 chunks and each of them
 * changes it, so its mesh waits a moment for the chunks that follow.
 *
 * <p>Everything here is for one world at a time. Leaving the world or
 * changing dimension throws the LOD away. In a single-player world the
 * land is also kept on disk, by save folder and dimension: the I/O thread
 * writes what was captured a few seconds later. When the world is opened
 * again it hands the renderer the list of sections the files hold, and the
 * renderer asks for the meshes it needs. A mesh whose land is not in memory
 * waits for the I/O thread to read it: the section and the four beside it,
 * whose edges its side faces look at.
 *
 * <p>Everything the LOD keeps in RAM stays under a cap, 128 MB by default:
 * the store lets go of the sections used longest ago, which are on disk or
 * wait to be written.
 */
public final class Lod {
	/** Off with {@code -Dolivine.lod=off}, and while the phase 0 experiment is on. */
	public static final boolean ENABLED =
		!"off".equalsIgnoreCase(System.getProperty("olivine.lod", "on")) && Experiment.MODE == Experiment.Mode.NONE;

	private static final int WORKERS = 2;
	/** The capture pauses while this many chunks wait for a worker. */
	private static final int MAX_WAITING_BUILDS = 1024;
	private static final long LOG_EVERY_NS = 5_000_000_000L;
	/** A section of level 1 is meshed this long after a chunk changed it; each level above waits twice as long as the one below. */
	private static final long MESH_DELAY_NS = 250_000_000L;
	private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

	/**
	 * The RAM cap, in MB: what the LOD keeps on the heap, the store and everything around it. A larger cap draws
	 * nothing more, since land let go of is read again when a mesh needs it, and the heap it fills is what the
	 * collector goes through, whose pauses then become late frames. The player's setting comes with the others;
	 * until then {@code -Dolivine.debug.ramCap=n} stands in for it.
	 */
	public static final long RAM_CAP = Math.max(32L, Long.getLong("olivine.debug.ramCap", 128L)) << 20;
	/**
	 * Chunks waiting to be written may take up to half the RAM cap; past it a chunk is kept in memory only, and
	 * the cap can let go of it. They are written long before, at an eighth of that, so this is reached only when
	 * the disk cannot keep up.
	 */
	private static final int WAITING_SHARE = 2;
	/** Meshes that wait for land to be read, at most; the rest wait their turn, so that what is read is meshed before it can be let go of. */
	private static final int MAX_PARKED = 32;
	/** Heap bytes of one worker's grid of chunks. */
	private static final long GRID_BYTES = 16L + 4L * LodStore.MAX_GRID * LodStore.MAX_GRID;
	/** How long quitting the game waits for the last land to be written. The game's own watchdog ends the process after 15 s. */
	private static final long QUIT_WAIT_MS = 10_000L;
	/** Where the land is kept: the game folder's olivine/lod, or another folder for tests. */
	private static final String LOD_DIR = System.getProperty("olivine.lodDir", "");

	/** A captured chunk on its way to a worker, with the world whose files it goes to, or null. */
	private record Job(ChunkSnapshot snapshot, DiskIo.World disk) { }

	/** What one worker thread keeps between jobs. */
	private static final class Bench {
		final ColumnBuilder builder = new ColumnBuilder();
		final SectionMesher mesher = new SectionMesher();
		final QuadList quads = new QuadList();
		final ChunkColumns[] grid = new ChunkColumns[LodStore.MAX_GRID * LodStore.MAX_GRID];
		/** What this bench last added to bufferBytes. */
		long counted;
		final java.util.ArrayList<Long> missing = new java.util.ArrayList<>();

		Bench() {
			this.count();
		}

		/** Keeps bufferBytes up to date with this bench's quad list, which grows with the largest mesh. */
		void count() {
			long now = this.quads.capacityBytes() + GRID_BYTES;
			if (now != this.counted) {
				bufferBytes.addAndGet(now - this.counted);
				boolean grew = now > this.counted;
				this.counted = now;
				if (grew) {
					store.trim();
				}
			}
		}
	}

	/** The store of the world being built; a change of world puts a new one in place. */
	private static volatile LodStore store = new LodStore(RAM_CAP, Lod::otherBytes, 0L, false);
	/** Heap bytes of land read and not yet in the store; of the workers' quad lists. */
	private static final AtomicLong loadBytes = new AtomicLong();
	private static final AtomicLong bufferBytes = new AtomicLong();
	/**
	 * For one world: the sections being read, the meshes that wait for each, the meshes waiting, and those
	 * waiting their turn, guarded by the object's own lock. A change of world puts a new one in place, so the
	 * render thread never takes the lock: it reads the sizes, published under it.
	 */
	private static final class Parking {
		final long generation;
		final Set<Long> reading = new java.util.HashSet<>();
		final Map<Long, Set<Long>> waiters = new java.util.HashMap<>();
		final Set<Long> parkedForReads = new java.util.HashSet<>();
		final java.util.LinkedHashSet<Long> deferred = new java.util.LinkedHashSet<>();
		volatile int parkedNow;
		volatile int deferredNow;
		volatile int readingNow;

		Parking(long generation) {
			this.generation = generation;
		}

		/** Under the object's lock. */
		void publish() {
			this.parkedNow = this.parkedForReads.size();
			this.deferredNow = this.deferred.size();
			this.readingNow = this.reading.size();
		}
	}

	private static volatile Parking parking = new Parking(0L);
	private static final AtomicLong readsAsked = new AtomicLong();
	private static final AtomicLong goneAnswers = new AtomicLong();
	private static final AtomicLong generation = new AtomicLong();
	private static final ThreadLocal<Bench> benches = ThreadLocal.withInitial(Bench::new);
	/** Sections asked for before the renderer could store meshes. */
	private static volatile Set<Long> parked = ConcurrentHashMap.newKeySet();
	/** Orders the meshes of one section: a mesh with a higher stamp read the store later. */
	private static final AtomicLong meshStamp = new AtomicLong();
	private static final AtomicLong buildNs = new AtomicLong();
	private static final AtomicLong built = new AtomicLong();
	private static final AtomicLong meshNs = new AtomicLong();
	private static final AtomicLong meshed = new AtomicLong();
	private static final AtomicLong maxMeshNs = new AtomicLong();
	/** What the slowest mesh was, for the log. */
	private static volatile String slowestMesh = "none";
	/** The same without the first meshes of a world, which run while the game is still loading it. */
	private static final int FIRST_MESHES = 1000;
	private static final AtomicLong maxLaterMeshNs = new AtomicLong();
	private static volatile String slowestLaterMesh = "none";
	/** The part of buildNs that went into the levels above 0. */
	private static final AtomicLong levelsNs = new AtomicLong();
	private static final AtomicLongArray meshNsByLevel = new AtomicLongArray(ChunkColumns.LEVELS);
	private static final AtomicLongArray meshedByLevel = new AtomicLongArray(ChunkColumns.LEVELS);
	private static final AtomicLong workerErrors = new AtomicLong();

	private static Workers<Job> workers;
	private static DiskIo io;
	/** The files of the world being built, or null when it is not kept on disk. Main thread only. */
	private static DiskIo.World disk;
	/** The same, for the workers. */
	private static volatile DiskIo.World diskForWorkers;
	/** When the world was entered, and whether the land read back has been reported as drawn. Main thread only. */
	private static long enteredNs;
	private static boolean loadReported;
	private static ChunkCapture capture;
	private static LodRenderer renderer;
	/** The level last entered, covered or not. Main thread only. */
	private static ClientLevel seen;
	/** The level the LOD is being built for; null while there is none or the LOD is inactive in it. Main thread only. */
	private static ClientLevel level;
	private static volatile String inactiveReason = "";
	private static volatile boolean offThreadEventSeen;
	private static long lastLogNs;

	private Lod() { }

	static void install() {
		if (!ENABLED) {
			Olivine.LOG.info("The LOD is off.");
			return;
		}
		if (!NativeLibrary.load()) {
			inactiveReason = "the native library did not load: " + NativeLibrary.failure();
			Olivine.LOG.warn("Olivine is inactive: {}", inactiveReason);
			return;
		}
		workers = new Workers<>(WORKERS, Lod::workerStarted, Lod::build, Lod::mesh, Lod::workerFailed);
		capture = new ChunkCapture(snapshot -> {
			DiskIo.World world = disk;
			if (world != null) {
				// Counted until built, so that closing the world waits for this chunk.
				world.builds.incrementAndGet();
			}
			workers.addBuild(new Job(snapshot, world));
		}, () -> workers.waitingBuilds() < MAX_WAITING_BUILDS);
		io = new DiskIo(new DiskIo.Sink() {
			@Override
			public void loaded(DiskIo.World world, long key, short[][] start, long[][] spans) {
				long bytes = 0L;
				if (start != null) {
					for (int c = 0; c < start.length; c++) {
						bytes += start[c] == null ? 0L : 32L + 2L * start[c].length + 8L * spans[c].length;
					}
				}
				long counted = bytes;
				loadBytes.addAndGet(counted);
				// Counted in the LOD's RAM from now on, before the store takes it: the store makes room at once.
				store.trim();
				workers.addLoad(() -> {
					try {
						finishLoad(world.generation, key, start, spans);
					} finally {
						loadBytes.addAndGet(-counted);
					}
				});
			}

			@Override
			public void indexed(DiskIo.World world, long[] keys, int[] rawBytes) {
				renderer.known(world.generation, keys, rawBytes);
			}

			@Override
			public int waitingLoads() {
				return workers.waitingLoads();
			}
		}, generation::get);
		BenchDriver.lodDiskBytes = io::diskBytes;
		BenchDriver.lodRamCounts = Lod::ramCounts;
		renderer = new LodRenderer(Lod::unpark, workers::addChore, workers::requestMeshFromRenderThread);
		BenchDriver.rendererInfo = () -> {
			Map<String, String> info = renderer.describe();
			info.put("lod_work", describe());
			return info;
		};
		BenchDriver.lodIdle = () -> idle() && renderer.viewComplete();
		BenchDriver.lodCaptured = () -> capture.waiting() == 0;
		BenchDriver.lodCoarseSideBorders = renderer::coarseSideBordersNow;
		BenchDriver.lodLog = () -> {
			if (level != null) {
				logState();
			} else {
				Olivine.LOG.info("LOD memory, no world drawn: {}; {}; meshes waiting {}, builds waiting {}, loads waiting {}",
					renderer.capNow(), ramNow(), workers.waitingMeshes() + parked.size(), workers.waitingBuilds(), workers.waitingLoads());
			}
		};
		MainPass.setDrawer(renderer);
		// The LOD pass runs ahead of the frame, so screenshots asked for early in a frame are taken at its end.
		LateScreenshots.setDrawsAhead(Lod::drawsAhead);
		// And it reaches beyond the game's far plane, which is moved out for as long as the LOD is drawn.
		FarPlane.setNeeded(() -> drawsAhead() ? LodRenderer.farPlaneNeeded() : 0.0);
		ClientChunkEvents.CHUNK_LOAD.register((chunkLevel, chunk) -> {
			if (chunkLevel != seen) {
				enter(chunkLevel);
			}
			if (level != null) {
				capture.onLoad(chunk);
			}
		});
		ClientChunkEvents.CHUNK_UNLOAD.register((chunkLevel, chunk) -> {
			if (chunkLevel == level && level != null) {
				long start = System.nanoTime();
				capture.onUnload(chunkLevel, chunk);
				FrameHooks.addCaptureNs(System.nanoTime() - start);
			}
		});
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((mc, newLevel) -> enterFromEvent(newLevel));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> enterFromEvent(null));
		FrameHooks.setFrameTask(Lod::frame);
		workers.start();
		io.start();
		Runtime.getRuntime().addShutdownHook(new Thread(Lod::quit, "Olivine quit"));
	}

	/** The game is quitting, its last frame gone: the land not written yet is written. The JVM's shutdown hook. */
	private static void quit() {
		long next = generation.incrementAndGet();
		Long2ObjectOpenHashMap<ChunkColumns> old = store.clear(next, false, DiskIo.dumping());
		long waited = io.stopAndWait(old, QUIT_WAIT_MS);
		// The game's log is shut by now, and System.out goes to it; the process's own output does not.
		@SuppressWarnings("resource")
		java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);
		out.println("Olivine: quitting waited " + waited / 1_000_000L + " ms for the files; " + io.summary());
	}

	/**
	 * True while a pass of the LOD may come ahead of the game's frame: there is
	 * a world the LOD covers, the renderer has not given up, and Improved Fog
	 * is on, without which nothing is drawn. Main thread.
	 */
	private static boolean drawsAhead() {
		return level != null && renderer.failure() == null && Minecraft.getInstance().options.improvedFog().get();
	}

	/**
	 * A change of world from one of the game's events. Fabric reports a lost connection from the network thread
	 * as well, as soon as the channel closes, and the LOD must only start over on the render thread, which the
	 * renderer and the capture belong to. From any other thread nothing is done here: the frame sees the level
	 * go and starts over itself.
	 */
	private static void enterFromEvent(ClientLevel newLevel) {
		if (ThreadRules.isRenderThread()) {
			enter(newLevel);
		} else if (!offThreadEventSeen) {
			offThreadEventSeen = true;
			Olivine.LOG.info("A change of world was reported on the thread {}; the LOD starts over when the frame sees it",
				Thread.currentThread().getName());
		}
	}

	/**
	 * Starts over for another world or dimension, or for none. Render thread. It takes no lock that a worker or
	 * the I/O thread can hold: the old world's requests for meshes, its sets of meshes waiting for land and its
	 * store are put aside whole and new ones put in their place, and what a worker still does for the old world
	 * is refused by its generation. The I/O thread writes the old world's last chunks and opens the new one's
	 * files; nothing here waits for it.
	 */
	private static void enter(ClientLevel newLevel) {
		long start = System.nanoTime();
		long next = generation.get() + 1L;
		int waitingForLight = capture.waiting();
		// The requests go before the generation moves on: a request a worker makes for the old world in between
		// lands in the new ones, and the mesh made for it in the new world costs a mesh and nothing more.
		workers.clear();
		parked = ConcurrentHashMap.newKeySet();
		parking = new Parking(next);
		generation.set(next);
		capture.reset(next);
		LodStore old = store;
		diskForWorkers = null;
		if (disk != null) {
			// Written by the I/O thread, with the chunks still being built; nothing here waits for it.
			io.close(disk, DiskIo.dumping() ? old::landForCheck : null);
			Olivine.LOG.info("Left {} with {} chunks still waiting for their light, which are not kept; {} copied as they unloaded, {} not copied "
				+ "past the frame's budget, {} not copied for want of light, since the game started",
				disk.folder, waitingForLight, capture.copiedAtUnload, capture.skippedAtUnload, capture.droppedAtUnload);
			disk = null;
		}
		long cleared = System.nanoTime();
		seen = newLevel;
		String failure = renderer.failure();
		if (newLevel == null) {
			inactiveReason = "";
			level = null;
		} else if (failure != null) {
			inactiveReason = failure;
			level = null;
		} else if (newLevel.dimension() == Level.NETHER) {
			// Columns describe land seen from above, which does not suit the Nether: open decision 12 of docs/PLAN.md.
			inactiveReason = "the Nether is not covered";
			level = null;
		} else {
			inactiveReason = "";
			level = newLevel;
		}
		int meshesHeld = renderer.sectionCount();
		renderer.reset(next, newLevel == null ? 0 : newLevel.getMinY());
		long reset = System.nanoTime();
		if (level != null) {
			disk = openFiles(level, next);
		}
		// No work of this world has begun yet: the capture of its first chunk comes after this. The files go first:
		// a worker that sees the new store and has to wait for land finds the files to ask it of.
		diskForWorkers = disk;
		store = new LodStore(RAM_CAP, Lod::otherBytes, next, disk != null);
		long end = System.nanoTime();
		enteredNs = end;
		loadReported = false;
		Olivine.LOG.info("The LOD's change of world took {} us on the render thread: {} us to put the old world's work aside, {} us for the renderer "
				+ "to let go of {} meshes, {} us to open the new world",
			(end - start) / 1000L, (cleared - start) / 1000L, (reset - cleared) / 1000L, meshesHeld, (end - reset) / 1000L);
		if (newLevel != null) {
			Olivine.LOG.info("LOD {} in {}", level == null ? "inactive (" + inactiveReason + ")" : "started", newLevel.dimension().identifier());
		}
	}

	/**
	 * The files of a single-player world's dimension, kept in the game folder
	 * by save folder and dimension. Null for a world on a server, which is
	 * not kept yet. Render thread; touches no file.
	 */
	private static DiskIo.World openFiles(ClientLevel level, long gen) {
		Minecraft mc = Minecraft.getInstance();
		IntegratedServer server = mc.getSingleplayerServer();
		if (server == null) {
			Olivine.LOG.info("The LOD of this world is not kept on disk: it is not a single-player world");
			return null;
		}
		Path save = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
		String saveName = save.getFileName().toString();
		Path root = (LOD_DIR.isBlank() ? mc.gameDirectory.toPath().resolve("olivine").resolve("lod") : Path.of(LOD_DIR)).resolve(saveName);
		Identifier dimension = level.dimension().identifier();
		Path folder;
		try {
			// The game's own way to a dimension's folder: a path may hold slashes, and one that leaves the root is refused. No file is touched.
			folder = dimension.resolveAgainst(root);
		} catch (IllegalStateException e) {
			Olivine.LOG.warn("The LOD of {} is not kept on disk: {}", dimension, e.getMessage());
			return null;
		}
		int x = mc.player == null ? 0 : mc.player.getBlockX();
		int z = mc.player == null ? 0 : mc.player.getBlockZ();
		long seed;
		try {
			seed = server.overworld().getSeed();
		} catch (RuntimeException e) {
			Olivine.LOG.warn("The LOD of this world is not kept on disk: its seed could not be read ({})", e.toString());
			return null;
		}
		return io.open(saveName, save, root, folder, seed, level.getMinY(), gen, x, z, RAM_CAP / WAITING_SHARE);
	}

	/** Once per frame on the render thread, after the frame is presented. */
	private static void frame() {
		ThreadRules.rememberRenderThread();
		ClientLevel current = Minecraft.getInstance().level;
		if (current != seen || level != null && renderer.failure() != null) {
			// The level went away or was replaced without an event reaching us, or the renderer gave up.
			enter(current);
		}
		// Without a world the renderer gives its GPU memory back.
		renderer.afterFrame(level != null);
		if (level == null) {
			return;
		}
		FrameHooks.addCaptureNs(capture.frame(level));
		if (!loadReported && disk != null && !disk.loading() && idle() && renderer.viewComplete()) {
			loadReported = true;
			Olivine.LOG.info("The LOD is complete {} ms after entering {}: the files listed in {} ms; {} sections drawn of {} meshed; "
					+ "{} sections asked of the I/O thread; RAM {} KB; {}",
				(System.nanoTime() - enteredNs) / 1_000_000L, disk.folder, disk.loadNs() / 1_000_000L,
				renderer.lastSections(), renderer.sectionCount(), readsAsked.get(), ramBytes() >> 10, io.summary());
		}
		viewSettled();
		if (ThreadRules.DEBUG) {
			long now = System.nanoTime();
			if (now - lastLogNs > LOG_EVERY_NS) {
				lastLogNs = now;
				logState();
			}
		}
	}

	private static void logState() {
		long copies = Math.max(1L, capture.copied);
		long builds = Math.max(1L, built.get());
		long meshes = Math.max(1L, meshed.get());
		QuadArena arena = renderer.arena();
		long[] gpu = renderer.takeGpuTimes();
		Olivine.LOG.info(
			"LOD state: copied={} (unlit={} atUnload={} droppedAtUnload={} forgotten={}) waiting={} copy avg={}us max={}us lightWait avg={} frames | "
				+ "builds waiting={} avg={}us | store sections={} chunk-levels={} spans={} heap={}KB | {} | "
				+ "meshes waiting={} done={} ({} by level) avg={}us ({}) max={}us | drawn sections={} of {} draws={} quads={} of {} arena={}MB refused={} "
				+ "gpu avg={}us max={}us | worker errors={} | levels avg={}us, trees {}, heap above level 0={}KB | {} | {} | slowest mesh: {} | after the first {}: {} | files: {}",
			capture.copied, capture.copiedUnlit, capture.copiedAtUnload, capture.droppedAtUnload, capture.forgotten, capture.waiting(),
			capture.copyNs / copies / 1000L, capture.maxCopyNs / 1000L, String.format("%.1f", (double) capture.waitedFrames / copies),
			workers.waitingBuilds(), buildNs.get() / builds / 1000L,
			store.sectionCount(), store.chunkLevelCount(), store.spanCount(), store.bytes() / 1024L, ramNow(),
			workers.waitingMeshes() + parked.size(), meshed.get(), byLevel(false), meshNs.get() / meshes / 1000L, byLevel(true), maxMeshNs.get() / 1000L,
			renderer.lastSections(), renderer.sectionCount(), renderer.lastDraws(), renderer.lastQuads(), renderer.quadCount(),
			arena == null ? 0L : arena.bytesReserved() >> 20, arena == null ? 0L : arena.refused(),
			gpu[1] == 0L ? 0L : gpu[0] / gpu[1] / 1000L, gpu[2] / 1000L, workerErrors.get(),
			levelsNs.get() / builds / 1000L, LevelBuilder.THIN_TREES ? "thinned" : "solid", store.coarseBytes() / 1024L, renderer.levelsNow(),
			renderer.capNow(), slowestMesh,
			FIRST_MESHES, slowestLaterMesh, io.summary());
	}

	/** True when no chunk waits to be copied, built, read from the files or meshed. Main thread; takes no lock. */
	private static boolean idle() {
		Parking p = parking;
		boolean noneWaiting = p.parkedNow == 0 && p.deferredNow == 0 && p.readingNow == 0;
		return capture.waiting() == 0 && workers.waitingBuilds() == 0 && workers.waitingMeshes() == 0 && parked.isEmpty()
			&& workers.waitingLoads() == 0 && noneWaiting && (disk == null || !disk.loading());
	}

	/** When the view last stopped being complete, or 0 while it is; and the reads and meshes counted then. Main thread. */
	private static long unsettledSinceNs;
	private static long unsettledReads;
	private static long unsettledMeshes;
	private static long unsettledEvictions;

	/**
	 * Notes, for the log, how long the view takes to be complete again once something made it incomplete, such as
	 * joining or raising the spyglass, and how much was read and meshed meanwhile. Only waits of a quarter second
	 * and more are written, in the debug build. Main thread.
	 */
	private static void viewSettled() {
		long now = System.nanoTime();
		boolean complete = idle() && renderer.viewComplete();
		if (!complete) {
			if (unsettledSinceNs == 0L) {
				unsettledSinceNs = now;
				unsettledReads = readsAsked.get();
				unsettledMeshes = meshed.get();
				unsettledEvictions = store.evictions();
			}
		} else if (unsettledSinceNs != 0L) {
			long took = now - unsettledSinceNs;
			if (ThreadRules.DEBUG && took >= 250_000_000L) {
				Olivine.LOG.info("The LOD view is complete after {} ms: {} sections read, {} meshes made, {} sections let go of; {} sections drawn; RAM {} KB",
					took / 1_000_000L, readsAsked.get() - unsettledReads, meshed.get() - unsettledMeshes, store.evictions() - unsettledEvictions,
					renderer.lastSections(), ramBytes() >> 10);
			}
			unsettledSinceNs = 0L;
		}
	}

	/** Figures for the benchmark's CSV header. Main thread. */
	private static String describe() {
		return "chunks_copied=" + capture.copied + " unlit=" + capture.copiedUnlit + " at_unload=" + capture.copiedAtUnload + " dropped_at_unload=" + capture.droppedAtUnload + " skipped_at_unload=" + capture.skippedAtUnload
			+ " forgotten=" + capture.forgotten + " max_copy_us=" + capture.maxCopyNs / 1000L
			+ " chunks_built=" + built.get() + " build_avg_us=" + buildNs.get() / Math.max(1L, built.get()) / 1000L
			+ " levels_avg_us=" + levelsNs.get() / Math.max(1L, built.get()) / 1000L + " trees=" + (LevelBuilder.THIN_TREES ? "thinned" : "solid")
			+ " cave_limit=" + ColumnBuilder.CAVE_LIMIT + " store_sections=" + store.sectionCount() + " store_chunk_levels=" + store.chunkLevelCount()
			+ " spans=" + store.spanCount() + " ram=[" + ramNow() + "]"
			+ " heap_bytes=" + store.bytes() + " heap_bytes_above_level_0=" + store.coarseBytes()
			+ " meshes=" + meshed.get() + " mesh_avg_us=" + meshNs.get() / Math.max(1L, meshed.get()) / 1000L
			+ " mesh_max_us=" + maxMeshNs.get() / 1000L + " meshes_by_level=" + byLevel(false) + " mesh_avg_us_by_level=" + byLevel(true)
			+ " worker_errors=" + workerErrors.get() + " slowest_mesh=[" + slowestMesh + "] slowest_after_" + FIRST_MESHES + "=[" + slowestLaterMesh + "]"
			+ " files=[" + io.summary() + "]";
	}

	/** The RAM cap and what it counts, for the log. Any thread. */
	private static String ramNow() {
		LodRenderer r = renderer;
		return "RAM cap " + (RAM_CAP >> 20) + " MB, counted " + (ramBytes() >> 10) + " KB: store " + (store.bytes() >> 10)
			+ " KB, waiting to be written " + (io.waitingBytes() >> 10) + " KB, read and not stored " + (loadBytes.get() >> 10)
			+ " KB, lists of land " + ((io.indexBytes() + (r == null ? 0L : r.indexBytes())) >> 10) + " KB, workers' buffers "
			+ (bufferBytes.get() >> 10) + " KB; let go of " + store.evictions() + " sections, " + (store.evictedBytes() >> 10)
			+ " KB; asked of the I/O thread " + readsAsked.get() + ", meshes waiting for land " + parking.parkedNow + " and their turn " + parking.deferredNow
			+ ", answered with no land " + goneAnswers.get() + "; " + (r == null ? "" : r.askNow());
	}

	/** How many meshes were made of each level, or the average time one took in microseconds, as "a/b/c/d/e". */
	private static String byLevel(boolean time) {
		StringBuilder text = new StringBuilder();
		for (int level = 0; level < ChunkColumns.LEVELS; level++) {
			long count = meshedByLevel.get(level);
			text.append(level == 0 ? "" : "/").append(time ? meshNsByLevel.get(level) / Math.max(1L, count) / 1000L : count);
		}
		return text.toString();
	}

	// ---- worker threads --------------------------------------------------

	private static void workerStarted(int index) {
		// Utility class: the work is not urgent, and macOS may keep it off the performance cores.
		int result = NativeThread.setQos(NativeThread.UTILITY);
		if (index == 0) {
			Olivine.LOG.info("LOD workers: {} threads, scheduling class 0x{} (set returned {})",
				WORKERS, Integer.toHexString(NativeThread.currentQos()), result);
		}
	}

	private static void build(Job job) {
		ChunkSnapshot snapshot = job.snapshot();
		DiskIo.World world = job.disk();
		try {
			build(snapshot, world);
		} finally {
			if (world != null) {
				world.builds.decrementAndGet();
			}
		}
	}

	/**
	 * Builds a chunk's columns. One captured before the world was left is
	 * still built for that world's files, and goes no further.
	 */
	private static void build(ChunkSnapshot snapshot, DiskIo.World world) {
		boolean current = snapshot.generation == generation.get();
		if (!current && world == null) {
			return;
		}
		long start = System.nanoTime();
		ColumnBuilder builder = benches.get().builder;
		ChunkColumns columns = builder.build(snapshot, BlockTable.get());
		buildNs.addAndGet(System.nanoTime() - start);
		levelsNs.addAndGet(builder.levelsNs);
		built.incrementAndGet();
		if (world != null) {
			world.add(columns);
		}
		if (!current || !store.put(columns, snapshot.generation)) {
			return;
		}
		for (int level = 0; level < ChunkColumns.LEVELS; level++) {
			// The chunk's own section, and the one across each section edge the chunk lies on: its side faces change too.
			int chunksAlong = LodStore.sectionChunks(level);
			int sectionX = Math.floorDiv(columns.chunkX, chunksAlong);
			int sectionZ = Math.floorDiv(columns.chunkZ, chunksAlong);
			int inX = Math.floorMod(columns.chunkX, chunksAlong);
			int inZ = Math.floorMod(columns.chunkZ, chunksAlong);
			requestMesh(level, sectionX, sectionZ);
			if (inX == 0) {
				requestMesh(level, sectionX - 1, sectionZ);
			} else if (inX == chunksAlong - 1) {
				requestMesh(level, sectionX + 1, sectionZ);
			}
			if (inZ == 0) {
				requestMesh(level, sectionX, sectionZ - 1);
			} else if (inZ == chunksAlong - 1) {
				requestMesh(level, sectionX, sectionZ + 1);
			}
		}
	}

	/** Puts a section read for the workers into the store, and wakes the meshes that waited for it. A worker. */
	private static void finishLoad(long builtFor, long key, short[][] start, long[][] spans) {
		if (!store.load(key, start, spans, builtFor)) {
			// Read for a world that is gone: the sets below belong to the new one, whose keys can be the same.
			return;
		}
		Parking p = parking;
		if (p.generation != builtFor) {
			return;
		}
		Set<Long> woken;
		synchronized (p) {
			p.reading.remove(key);
			woken = p.waiters.remove(key);
			p.publish();
		}
		if (woken != null) {
			for (Long mesh : woken) {
				workers.requestMesh(mesh);
			}
		}
	}

	/**
	 * A mesh whose land is not all in memory: the sections missing are asked of the I/O thread, and the mesh waits
	 * for them, or waits its turn when enough meshes wait already. A worker.
	 */
	private static void park(long sectionKey, long builtFor, java.util.List<Long> missing) {
		DiskIo.World world = diskForWorkers;
		java.util.List<Long> toRead = new java.util.ArrayList<>(missing.size());
		Parking p = parking;
		if (p.generation != builtFor) {
			// The world changed while the mesh was being made; the new world's sets are not for it.
			return;
		}
		synchronized (p) {
			if (!p.parkedForReads.contains(sectionKey) && p.parkedForReads.size() >= MAX_PARKED) {
				p.deferred.add(sectionKey);
				p.publish();
				return;
			}
			p.parkedForReads.add(sectionKey);
			for (Long key : missing) {
				// Registered before the read is asked for, so that its answer cannot come in between unseen.
				p.waiters.computeIfAbsent(key, k -> new java.util.HashSet<>()).add(sectionKey);
				if (p.reading.add(key)) {
					toRead.add(key);
				}
			}
			p.publish();
		}
		if (world == null || world.generation != generation.get()) {
			return;
		}
		for (Long key : toRead) {
			readsAsked.incrementAndGet();
			io.read(world, key);
		}
	}

	/**
	 * A mesh has what it needs, or there is nothing to mesh: it no longer waits for land, and one mesh waiting its
	 * turn goes. Each mesh that goes on lets one go, so the turns go on as long as meshes are made.
	 */
	private static void unparkForReads(long sectionKey, long builtFor) {
		Parking p = parking;
		if (p.generation != builtFor) {
			return;
		}
		Long next = null;
		synchronized (p) {
			p.parkedForReads.remove(sectionKey);
			java.util.Iterator<Long> it = p.deferred.iterator();
			if (it.hasNext() && p.parkedForReads.size() < MAX_PARKED) {
				next = it.next();
				it.remove();
			}
			p.publish();
		}
		if (next != null) {
			workers.requestMesh(next);
		}
	}

	/**
	 * Everything the LOD keeps on the heap besides the store: the chunks waiting to be written, land read and not
	 * yet in the store, the lists of land there is, and the workers' quad lists and grids. Any thread.
	 */
	private static long otherBytes() {
		LodRenderer r = renderer;
		return io.waitingBytes() + loadBytes.get() + io.indexBytes() + (r == null ? 0L : r.indexBytes()) + bufferBytes.get();
	}

	/** Everything the LOD keeps on the heap, as the RAM cap counts it. Any thread. */
	public static long ramBytes() {
		return store.bytes() + otherBytes();
	}

	/** For the benchmark's frames, into {@code out} from index 7: RAM counted, the store's part, the chunks waiting, reads asked, sections let go of, meshes made, sections answered as having no land. */
	private static void ramCounts(long[] out) {
		out[7] = ramBytes();
		out[8] = store.bytes();
		out[9] = io.waitingBytes();
		out[10] = readsAsked.get();
		out[11] = store.evictions();
		out[12] = meshed.get();
		out[13] = goneAnswers.get();
	}

	private static void requestMesh(int level, int sectionX, int sectionZ) {
		long key = LodStore.sectionKey(level, sectionX, sectionZ);
		if (level == 0) {
			workers.requestMesh(key);
		} else {
			workers.requestMeshLater(key, MESH_DELAY_NS << (level - 1));
		}
	}

	private static void mesh(long sectionKey) {
		QuadArena arena = renderer.arena();
		if (arena == null) {
			// The Metal side is not ready yet. Keep the request; it is asked again when it is.
			parked.add(sectionKey);
			if (renderer.arena() != null) {
				unpark();
			}
			return;
		}
		Bench bench = benches.get();
		long builtFor = generation.get();
		// Taken before the store is read: of two meshes of one section, the one with the higher stamp saw the newer chunks.
		long stamp = meshStamp.incrementAndGet();
		int level = LodStore.sectionLevel(sectionKey);
		bench.missing.clear();
		int own = store.sectionChunks(level, LodStore.sectionX(sectionKey), LodStore.sectionZ(sectionKey), bench.grid, builtFor, bench.missing::add);
		if (own == LodStore.NOT_READ) {
			park(sectionKey, builtFor, bench.missing);
			return;
		}
		unparkForReads(sectionKey, builtFor);
		if (own < 0) {
			return;
		}
		long start = System.nanoTime();
		long cpuStart = THREADS.getCurrentThreadCpuTime();
		long quarterChunks;
		try {
			if (own == 0) {
				// No land here, in memory or in the files: the renderer is told, so that it does not ask again.
				goneAnswers.incrementAndGet();
				renderer.publish(new LodRenderer.MeshUpdate(sectionKey, builtFor, stamp, null, null, 0, 0, 0, 0, 0L, 0, false, true));
				return;
			}
			bench.quads.clear();
			bench.mesher.mesh(bench.grid, level, BlockTable.get().color, bench.quads);
			quarterChunks = level == 0 ? 0L : LodStore.quarterChunks(level, bench.grid);
		} finally {
			// The grid holds the ring of chunks around the section too, even when the section has none: none of them is kept past the mesh.
			Arrays.fill(bench.grid, 0, LodStore.gridSide(level) * LodStore.gridSide(level), null);
		}
		bench.count();
		long meshedAt = System.nanoTime();
		QuadArena.Range range = null;
		if (bench.quads.count() > 0) {
			range = arena.store(bench.quads);
			if (range == null) {
				// No room. The section keeps the mesh it had, if any, and the renderer asks for it again when there is room.
				renderer.publish(new LodRenderer.MeshUpdate(
					sectionKey, builtFor, stamp, null, null, 0, 0, 0, own, quarterChunks, bench.quads.count(), true, false));
				return;
			}
		}
		long took = System.nanoTime() - start;
		meshNs.addAndGet(took);
		long nth = meshed.incrementAndGet();
		if (took > maxMeshNs.get() || nth > FIRST_MESHES && took > maxLaterMeshNs.get()) {
			// Two workers can both come here; the log only needs one of the slow ones.
			String what = "level " + level + " quads=" + bench.quads.count() + " chunks=" + own + " meshing=" + (meshedAt - start) / 1000L
				+ "us storing=" + (start + took - meshedAt) / 1000L + "us cpu=" + (THREADS.getCurrentThreadCpuTime() - cpuStart) / 1000L
				+ "us mesh number " + nth;
			if (took > maxMeshNs.get()) {
				slowestMesh = what;
			}
			if (nth > FIRST_MESHES && took > maxLaterMeshNs.get()) {
				slowestLaterMesh = what;
				maxLaterMeshNs.accumulateAndGet(took, Math::max);
			}
		}
		maxMeshNs.accumulateAndGet(took, Math::max);
		meshNsByLevel.addAndGet(level, took);
		meshedByLevel.incrementAndGet(level);
		renderer.publish(new LodRenderer.MeshUpdate(
			sectionKey, builtFor, stamp, range, bench.quads.runEnds(), bench.quads.minHeight(), bench.quads.maxHeight(),
			bench.quads.seamMinHeight(), own, quarterChunks, bench.quads.count(), false, false));
	}

	/** Asks again for the sections that could not be meshed earlier. Any thread. */
	private static void unpark() {
		for (Long key : parked) {
			if (parked.remove(key)) {
				workers.requestMesh(key);
			}
		}
	}

	private static void workerFailed(Throwable t) {
		if (workerErrors.getAndIncrement() < 5) {
			Olivine.LOG.error("An LOD worker failed", t);
		}
	}
}
