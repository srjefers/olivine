package io.github.srjefers.olivine;

import io.github.srjefers.olivine.experiment.Experiment;
import io.github.srjefers.olivine.game.BlockTable;
import io.github.srjefers.olivine.game.ChunkCapture;
import io.github.srjefers.olivine.game.ChunkSnapshot;
import io.github.srjefers.olivine.game.ColumnBuilder;
import io.github.srjefers.olivine.game.FrameHooks;
import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.LodStore;
import io.github.srjefers.olivine.lod.Workers;
import io.github.srjefers.olivine.metal.NativeLibrary;
import io.github.srjefers.olivine.metal.NativeThread;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;

/**
 * The LOD as a whole: it connects the game's chunk events to the capture,
 * the capture to the workers, and the workers to the store.
 *
 * <p>Everything here is for one world at a time. Leaving the world or
 * changing dimension throws the LOD away; nothing is kept on disk yet.
 */
public final class Lod {
	/** Off with {@code -Dolivine.lod=off}, and while the phase 0 experiment is on. */
	public static final boolean ENABLED =
		!"off".equalsIgnoreCase(System.getProperty("olivine.lod", "on")) && Experiment.MODE == Experiment.Mode.NONE;

	private static final int WORKERS = 2;
	/** The capture pauses while this many chunks wait for a worker. */
	private static final int MAX_WAITING_BUILDS = 1024;
	private static final long LOG_EVERY_NS = 5_000_000_000L;

	private static final LodStore store = new LodStore();
	private static final AtomicLong generation = new AtomicLong();
	private static final ThreadLocal<ColumnBuilder> builders = ThreadLocal.withInitial(ColumnBuilder::new);
	private static final AtomicLong buildNs = new AtomicLong();
	private static final AtomicLong built = new AtomicLong();
	private static final AtomicLong workerErrors = new AtomicLong();
	/** Chunks that were marked as lit but came with no sky light data at all; should stay 0. */
	private static final AtomicLong litWithoutData = new AtomicLong();

	private static Workers<ChunkSnapshot> workers;
	private static ChunkCapture capture;
	/** The level the LOD is being built for; null while there is none or the LOD is inactive in it. Main thread only. */
	private static ClientLevel level;
	private static volatile String inactiveReason = "";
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
		capture = new ChunkCapture(workers::addBuild, () -> workers.waitingBuilds() < MAX_WAITING_BUILDS);
		ClientChunkEvents.CHUNK_LOAD.register((chunkLevel, chunk) -> {
			if (chunkLevel != level) {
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
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((mc, newLevel) -> enter(newLevel));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> enter(null));
		FrameHooks.setFrameTask(Lod::frame);
		workers.start();
	}

	/** Starts over for another world or dimension, or for none. Main thread. */
	private static void enter(ClientLevel newLevel) {
		long next = generation.incrementAndGet();
		capture.reset(next);
		workers.clear();
		store.clear(next);
		if (newLevel != null && newLevel.dimension() == Level.NETHER) {
			// Columns describe land seen from above, which does not suit the Nether: open decision 12 of docs/PLAN.md.
			inactiveReason = "the Nether is not covered";
			level = null;
		} else {
			inactiveReason = "";
			level = newLevel;
		}
		if (newLevel != null) {
			Olivine.LOG.info("LOD {} in {}", level == null ? "inactive (" + inactiveReason + ")" : "started", newLevel.dimension().identifier());
		}
	}

	/** Once per frame on the render thread, after the frame is presented. */
	private static void frame() {
		ThreadRules.rememberRenderThread();
		ClientLevel current = Minecraft.getInstance().level;
		if (current != level && (current == null || level != null)) {
			// The level went away or was replaced without an event reaching us.
			enter(current);
		}
		if (level == null) {
			return;
		}
		FrameHooks.addCaptureNs(capture.frame(level));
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
		Olivine.LOG.info(
			"LOD state: copied={} (unlit={} litWithoutData={} atUnload={} forgotten={}) waiting={} copy avg={}us max={}us lightWait avg={} frames | "
				+ "builds waiting={} avg={}us | store chunks={} spans={} ({} per column) heap={}KB | worker errors={}",
			capture.copied, capture.copiedUnlit, litWithoutData.get(), capture.copiedAtUnload, capture.forgotten, capture.waiting(),
			capture.copyNs / copies / 1000L, capture.maxCopyNs / 1000L, String.format("%.1f", (double) capture.waitedFrames / copies),
			workers.waitingBuilds(), buildNs.get() / builds / 1000L,
			store.chunkCount(), store.spanCount(), String.format("%.2f", store.spanCount() / Math.max(1.0, store.chunkCount() * 256.0)),
			store.bytes() / 1024L, workerErrors.get());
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

	private static void build(ChunkSnapshot snapshot) {
		if (snapshot.generation != generation.get()) {
			return;
		}
		if (ThreadRules.DEBUG && snapshot.lit && snapshot.sky != null && snapshot.hasBlocks() && !snapshot.hasSkyData()) {
			litWithoutData.incrementAndGet();
		}
		long start = System.nanoTime();
		ChunkColumns columns = builders.get().build(snapshot, BlockTable.get());
		buildNs.addAndGet(System.nanoTime() - start);
		built.incrementAndGet();
		store.put(columns, snapshot.generation);
	}

	private static void mesh(long sectionKey) {
		// Meshing comes with the next step.
	}

	private static void workerFailed(Throwable t) {
		if (workerErrors.getAndIncrement() < 5) {
			Olivine.LOG.error("An LOD worker failed", t);
		}
	}
}
