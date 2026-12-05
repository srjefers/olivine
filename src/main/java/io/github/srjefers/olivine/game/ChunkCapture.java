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

	// Counters for the log and the benchmark.
	public long copied;
	public long copiedUnlit;
	public long copiedAtUnload;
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
			this.copy(level, chunk, isLit(level, chunk.getPos()), 0);
			this.copiedAtUnload++;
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
		for (int n = this.order.size(); n > 0 && this.sinkHasRoom.getAsBoolean(); n--) {
			if (used + this.typicalNs > BUDGET_NS) {
				break;
			}
			long key = this.order.dequeueLong();
			Waiting w = this.waiting.get(key);
			if (w != null) {
				boolean lit = isLit(level, w.chunk.getPos());
				int waited = this.frame - w.since;
				if (!lit && waited < MAX_WAIT_FRAMES) {
					this.order.enqueue(key);
				} else {
					this.waiting.remove(key);
					this.copy(level, w.chunk, lit, waited);
				}
			}
			used = System.nanoTime() - start;
		}
		return System.nanoTime() - start;
	}

	private void copy(ClientLevel level, LevelChunk chunk, boolean lit, int waited) {
		long start = System.nanoTime();
		ChunkSnapshot snapshot = ChunkSnapshot.take(level, chunk, lit, this.generation);
		long ns = System.nanoTime() - start;
		this.typicalNs += (ns - this.typicalNs) / 8;
		this.copyNs += ns;
		this.maxCopyNs = Math.max(this.maxCopyNs, ns);
		this.copied++;
		this.waitedFrames += waited;
		if (!lit) {
			this.copiedUnlit++;
		}
		this.sink.accept(snapshot);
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
