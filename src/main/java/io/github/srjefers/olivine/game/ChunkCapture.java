package io.github.srjefers.olivine.game;

import io.github.srjefers.olivine.ThreadRules;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Takes snapshots of the chunks the client loads. Main thread only.
 *
 * <p>The game applies a chunk's light some frames after the chunk itself, so
 * a loaded chunk first waits here. Once its light is in, it is copied; the
 * copies of one frame stop when they have used their time, and the rest
 * wait for the next frame. A chunk that is unloaded while it still waits is
 * copied at once, because its light is removed right after.
 */
public final class ChunkCapture {
	/** Copying stops for the frame once this much time is used. */
	public static final long BUDGET_NS = 200_000L;
	/** A chunk whose light has not arrived after this many frames is copied without it. */
	private static final int MAX_WAIT_FRAMES = 600;
	/** Chunks waiting here at most; beyond it the oldest are forgotten. */
	private static final int MAX_WAITING = 8192;

	/** For tests: a chunk is not copied before it has waited this many frames, so that copies happen when chunks unload. */
	private static final int HOLD_FRAMES = Integer.getInteger("olivine.debug.captureHold", 0);

	private static final class Waiting {
		LevelChunk chunk;
		int since;
	}

	private final Long2ObjectOpenHashMap<Waiting> waiting = new Long2ObjectOpenHashMap<>();
	private final LongArrayFIFOQueue order = new LongArrayFIFOQueue();
	private final Consumer<ChunkSnapshot> sink;
	private final BooleanSupplier sinkHasRoom;
	private int frame;
	private long generation;
	/** A running estimate of what one copy costs, so a frame does not start one it has no time for. */
	private long typicalNs = 30_000L;
	/** The frame whose copies at unload are counted in unloadNs, and the time they took. */
	private int unloadFrame = -1;
	private long unloadNs;

	// Counters for the log and the benchmark.
	public long copied;
	public long copiedUnlit;
	public long copiedAtUnload;
	public long droppedAtUnload;
	/** Chunks that unloaded while they waited, past the frame's budget for copies at unload, and were not copied. */
	public long skippedAtUnload;
	public long forgotten;
	public long copyNs;
	public long waitedFrames;
	public long maxCopyNs;

	public ChunkCapture(Consumer<ChunkSnapshot> sink, BooleanSupplier sinkHasRoom) {
		this.sink = sink;
		this.sinkHasRoom = sinkHasRoom;
	}

	public void onLoad(LevelChunk chunk) {
		ThreadRules.onRenderThread("chunk capture");
		long key = chunk.getPos().pack();
		Waiting w = this.waiting.get(key);
		if (w == null) {
			w = new Waiting();
			this.waiting.put(key, w);
			this.order.enqueue(key);
			if (this.waiting.size() > MAX_WAITING) {
				this.waiting.remove(this.order.dequeueLong());
				this.forgotten++;
			}
		}
		w.chunk = chunk;
		w.since = this.frame;
	}

	public void onUnload(ClientLevel level, LevelChunk chunk) {
		ThreadRules.onRenderThread("chunk capture");
		long key = chunk.getPos().pack();
		Waiting w = this.waiting.get(key);
		if (w != null && w.chunk == chunk) {
			this.waiting.remove(key);
			if (this.unloadFrame != this.frame) {
				this.unloadFrame = this.frame;
				this.unloadNs = 0L;
			}
			if (this.unloadNs >= BUDGET_NS) {
				// The game can unload hundreds of chunks in one frame, as when the player is moved far away. The
				// copies at unload get the frame's budget again, and what is past it is not copied: it was still
				// waiting for its light, and is taken when the player comes back.
				this.skippedAtUnload++;
				return;
			}
			long start = System.nanoTime();
			// The game has switched the chunk's light off by now. The light data itself is still there when the
			// server has just taken the chunk away, and gone when the chunk fell out of range earlier, as after
			// a teleport. So the copy asks for the light and is kept only if it found some: a copy without light
			// would replace a good one from an earlier visit.
			if (this.copy(level, chunk, true, this.frame - w.since, false)) {
				this.copiedAtUnload++;
			} else {
				this.droppedAtUnload++;
			}
			this.unloadNs += System.nanoTime() - start;
		}
	}

	/** Once per frame. Returns the nanoseconds it used. */
	public long frame(ClientLevel level) {
		ThreadRules.onRenderThread("chunk capture");
		this.frame++;
		if (this.order.isEmpty()) {
			return 0L;
		}
		long start = System.nanoTime();
		long used = 0L;
		int copiedBefore = (int) this.copied;
		for (int n = this.order.size(); n > 0 && this.sinkHasRoom.getAsBoolean(); n--) {
			// The first copy of a frame is always made, so the capture cannot stall; further ones only while they fit.
			if (used >= BUDGET_NS || (int) this.copied != copiedBefore && used + this.typicalNs > BUDGET_NS) {
				break;
			}
			long key = this.order.dequeueLong();
			Waiting w = this.waiting.get(key);
			if (w != null) {
				boolean lit = isLit(level, w.chunk.getPos());
				int waited = this.frame - w.since;
				if (!lit && waited < MAX_WAIT_FRAMES || waited < HOLD_FRAMES) {
					this.order.enqueue(key);
				} else {
					this.waiting.remove(key);
					this.copy(level, w.chunk, lit, waited, true);
				}
			}
			used = System.nanoTime() - start;
		}
		return System.nanoTime() - start;
	}

	/** @return false when the copy came without light and was thrown away for that */
	private boolean copy(ClientLevel level, LevelChunk chunk, boolean lit, int waited, boolean keepWithoutLight) {
		long start = System.nanoTime();
		ChunkSnapshot snapshot = ChunkSnapshot.take(level, chunk, lit, this.generation);
		long ns = System.nanoTime() - start;
		// One slow copy, such as one a garbage collection lands on, must not pass for the usual cost.
		this.typicalNs += (Math.min(ns, BUDGET_NS) - this.typicalNs) / 8;
		this.copyNs += ns;
		this.maxCopyNs = Math.max(this.maxCopyNs, ns);
		if (!snapshot.lit && !keepWithoutLight) {
			return false;
		}
		this.copied++;
		this.waitedFrames += waited;
		if (!snapshot.lit) {
			this.copiedUnlit++;
		}
		this.sink.accept(snapshot);
		return true;
	}

	private static boolean isLit(ClientLevel level, ChunkPos pos) {
		return level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(pos.x(), pos.z()));
	}

	public int waiting() {
		return this.waiting.size();
	}

	/** Forgets every waiting chunk and marks later snapshots as belonging to a new world. */
	public void reset(long newGeneration) {
		this.waiting.clear();
		this.order.clear();
		this.generation = newGeneration;
	}
}
