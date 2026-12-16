package io.github.srjefers.olivine.render;

import io.github.srjefers.olivine.ThreadRules;
import io.github.srjefers.olivine.lod.QuadList;
import io.github.srjefers.olivine.metal.LodNative;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The GPU memory the meshes live in: a few large Metal buffers in shared
 * storage, cut into ranges.
 *
 * <p>A worker stores a mesh by taking a free range and writing the quads
 * straight into the buffer's memory. The render thread never takes this
 * lock: it only hands ranges back through a queue, and the next worker that
 * stores something puts them on the free list.
 *
 * <p>The Metal memory the LOD holds stays under a cap: 768 MB by default, the
 * VRAM limit of docs/DESIGN.md, and another with {@code
 * -Dolivine.debug.vramCap=n}, in MB. The cap counts every Metal buffer the
 * LOD makes: these blocks, the index buffer and the draw tables. The blocks
 * may take the cap less 4 MB, which is left to the other two; when they are
 * all made and full, a new mesh is refused. The arena does not choose what
 * to drop: the renderer, which knows where the camera is, keeps the meshes
 * under a budget a little smaller than the blocks. What the budget leaves of
 * the blocks is room for meshes on their way in, for ranges the GPU may
 * still be reading and for the gaps between ranges.
 *
 * <p>Once every range has been handed back, as when a world is left, a worker
 * can let go of the buffers themselves, and the arena starts again from none.
 */
public final class QuadArena {
	/** Quads per block: 8 MB. A section's mesh must fit in one block. */
	public static final int BLOCK_QUADS = 1 << 19;
	public static final long BLOCK_BYTES = (long) BLOCK_QUADS * QuadList.BYTES;
	/** The cap of docs/DESIGN.md, in MB. */
	public static final int DEFAULT_CAP_MB = 768;
	/** Left under the cap for the index buffer and the draw tables. */
	public static final long OTHER_BYTES = 4L << 20;
	/** The cap on the LOD's Metal memory: at least three blocks, at most what the native side can hold. */
	public static final long CAP_BYTES =
		Math.clamp(Long.getLong("olivine.debug.vramCap", DEFAULT_CAP_MB), 28L, 8192L) << 20;
	public static final int MAX_BLOCKS = (int) ((CAP_BYTES - OTHER_BYTES) / BLOCK_BYTES);
	/** All the blocks together. */
	public static final long BLOCKS_BYTES = MAX_BLOCKS * BLOCK_BYTES;
	/**
	 * What the renderer keeps the meshes under: the blocks less an eighth of them, at least two blocks and at
	 * most half. With the default cap that is 665 MB of meshes in 760 MB of blocks.
	 */
	public static final long MESH_BUDGET =
		BLOCKS_BYTES - Math.min(Math.max(2L * BLOCK_BYTES, BLOCKS_BYTES / 8L), BLOCKS_BYTES / 2L);

	/**
	 * A run of quads in one block.
	 *
	 * @param epoch how many times the arena had let go of its blocks when the range was handed out
	 */
	public record Range(int epoch, int block, int first, int count) { }

	private final long context;
	private final IntBuffer[] memory = new IntBuffer[MAX_BLOCKS];
	/** Free runs per block, sorted by where they start: first quad, count, first quad, count... */
	private final ArrayList<int[]> free = new ArrayList<>();
	private final int[] freeRuns = new int[MAX_BLOCKS];
	private int blocks;
	/** The same count, for readers that must not take the lock. */
	private volatile int blocksMade;
	private final ConcurrentLinkedQueue<Range> handedBack = new ConcurrentLinkedQueue<>();
	private final AtomicLong quadsInUse = new AtomicLong();
	private final AtomicLong refused = new AtomicLong();
	/** How many times the blocks were let go of. A range of an earlier epoch belongs to blocks that are gone. */
	private int epoch;
	private volatile long releasedBytes;
	private volatile int releases;

	public QuadArena(long context) {
		this.context = context;
	}

	/** Copies a mesh into free memory. Returns where it went, or null when there is no room. Workers only. */
	public synchronized Range store(QuadList quads) {
		ThreadRules.offRenderThread("storing a mesh");
		int count = quads.count();
		if (count <= 0 || count > BLOCK_QUADS) {
			this.refused.incrementAndGet();
			return null;
		}
		this.takeBack();
		Range range = this.take(count);
		if (range == null) {
			this.refused.incrementAndGet();
			return null;
		}
		// An absolute put: it does not touch the buffer's position, so two workers never trip over each other.
		this.memory[range.block].put(range.first * QuadList.WORDS, quads.words(), 0, count * QuadList.WORDS);
		this.quadsInUse.addAndGet(count);
		return range;
	}

	/** Hands a range back. Any thread; takes no lock. The caller makes sure the GPU has finished with it. */
	public void free(Range range) {
		if (range != null) {
			// Queued before it stops counting as in use: whoever sees nothing in use finds every range in the queue.
			this.handedBack.add(range);
			this.quadsInUse.addAndGet(-range.count);
		}
	}

	private void takeBack() {
		for (Range range = this.handedBack.poll(); range != null; range = this.handedBack.poll()) {
			if (range.epoch == this.epoch) {
				this.release(range);
			}
		}
	}

	/**
	 * Lets go of every block once no range is in use, and returns the bytes let go of; 0 when a range is
	 * still in use or there is no block. Workers only: it takes the lock.
	 */
	public synchronized long releaseIfUnused() {
		ThreadRules.offRenderThread("letting go of the LOD's GPU memory");
		if (this.quadsInUse.get() != 0L || this.blocks == 0) {
			return 0L;
		}
		// Nothing is in use, so every range handed out has been handed back, and the queue holds them all.
		this.handedBack.clear();
		for (int b = 0; b < this.blocks; b++) {
			this.memory[b] = null;
		}
		long released = LodNative.releaseBlocks(this.context, this.blocks);
		this.free.clear();
		java.util.Arrays.fill(this.freeRuns, 0);
		this.blocks = 0;
		this.blocksMade = 0;
		this.epoch++;
		this.releases++;
		this.releasedBytes += released;
		return released;
	}

	private Range take(int count) {
		for (int b = 0; b < this.blocks; b++) {
			int[] runs = this.free.get(b);
			for (int i = 0; i < this.freeRuns[b]; i++) {
				int first = runs[i * 2];
				int length = runs[i * 2 + 1];
				if (length >= count) {
					if (length == count) {
						System.arraycopy(runs, (i + 1) * 2, runs, i * 2, (this.freeRuns[b] - i - 1) * 2);
						this.freeRuns[b]--;
					} else {
						runs[i * 2] = first + count;
						runs[i * 2 + 1] = length - count;
					}
					return new Range(this.epoch, b, first, count);
				}
			}
		}
		if (this.blocks == MAX_BLOCKS) {
			return null;
		}
		int index = this.blocks;
		if (LodNative.newBlock(this.context, index, BLOCK_QUADS * QuadList.BYTES) <= 0L) {
			return null;
		}
		this.memory[index] = LodNative.blockMemory(this.context, index).order(ByteOrder.nativeOrder()).asIntBuffer();
		int[] runs = new int[64];
		runs[0] = count;
		runs[1] = BLOCK_QUADS - count;
		this.free.add(runs);
		this.freeRuns[index] = count < BLOCK_QUADS ? 1 : 0;
		this.blocks++;
		this.blocksMade = this.blocks;
		return new Range(this.epoch, index, 0, count);
	}

	/** Puts a range back on its block's free list and joins it with free neighbours. */
	private void release(Range range) {
		int b = range.block;
		int[] runs = this.free.get(b);
		int n = this.freeRuns[b];
		int at = 0;
		while (at < n && runs[at * 2] < range.first) {
			at++;
		}
		boolean joinsBefore = at > 0 && runs[(at - 1) * 2] + runs[(at - 1) * 2 + 1] == range.first;
		boolean joinsAfter = at < n && range.first + range.count == runs[at * 2];
		if (joinsBefore && joinsAfter) {
			runs[(at - 1) * 2 + 1] += range.count + runs[at * 2 + 1];
			System.arraycopy(runs, (at + 1) * 2, runs, at * 2, (n - at - 1) * 2);
			this.freeRuns[b] = n - 1;
		} else if (joinsBefore) {
			runs[(at - 1) * 2 + 1] += range.count;
		} else if (joinsAfter) {
			runs[at * 2] = range.first;
			runs[at * 2 + 1] += range.count;
		} else {
			if ((n + 1) * 2 > runs.length) {
				runs = java.util.Arrays.copyOf(runs, runs.length * 2);
				this.free.set(b, runs);
			}
			System.arraycopy(runs, at * 2, runs, (at + 1) * 2, (n - at) * 2);
			runs[at * 2] = range.first;
			runs[at * 2 + 1] = range.count;
			this.freeRuns[b] = n + 1;
		}
	}

	public long quadsInUse() {
		return this.quadsInUse.get();
	}

	/** Meshes that found no room. */
	public long refused() {
		return this.refused.get();
	}

	public long bytesReserved() {
		return (long) this.blocksMade * BLOCK_QUADS * QuadList.BYTES;
	}

	/** Blocks held now. Any thread. */
	public int blockCount() {
		return this.blocksMade;
	}

	/** How many times, and how many bytes, the blocks were let go of. */
	public int releases() {
		return this.releases;
	}

	public long releasedBytes() {
		return this.releasedBytes;
	}
}
