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
 * <p>There is a fixed limit and nothing is thrown out to make room yet: when
 * the arena is full, new meshes are refused. The limit and what to drop
 * first belong to the next phase.
 */
public final class QuadArena {
	/** Quads per block: 8 MB. A section's mesh must fit in one block. */
	public static final int BLOCK_QUADS = 1 << 19;
	/** 256 MB in all. */
	public static final int MAX_BLOCKS = 32;

	/** A run of quads in one block. */
	public record Range(int block, int first, int count) { }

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
		for (Range range = this.handedBack.poll(); range != null; range = this.handedBack.poll()) {
			this.release(range);
		}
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
			this.quadsInUse.addAndGet(-range.count);
			this.handedBack.add(range);
		}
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
					return new Range(b, first, count);
				}
			}
		}
		if (this.blocks == MAX_BLOCKS) {
			return null;
		}
		int index = LodNative.newBlock(this.context, BLOCK_QUADS * QuadList.BYTES);
		if (index != this.blocks) {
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
		return new Range(index, 0, count);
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
}
