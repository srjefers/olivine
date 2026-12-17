package io.github.srjefers.olivine.bench;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Per-frame samples of one benchmark run.
 *
 * <p>Arrays are allocated up front and nothing is written to disk until the
 * run is over, so recording does not disturb the frames it measures.
 */
final class FrameLog {
	static final String[] LOD_COLUMNS = {"lod_bytes", "lod_mesh_bytes", "lod_dropped", "lod_asked", "lod_refused", "load_gpu_ns", "load_overlaps",
		"ram_bytes", "ram_store_bytes", "ram_waiting_bytes", "reads", "evictions", "meshes", "no_land", "heap_used", "heap_committed",
		"gc_count", "gc_ms"};

	private final int capacity;
	private final long[] timeNs;
	private final long[] frameNs;
	private final long[] lodCpuNs;
	private final long[] footprintBytes;
	private final long[] metalBytes;
	private final long[] diskBytes;
	private final long[] acquireNs;
	private final long[] submitNs;
	private final long[] presentNs;
	private final long[] queueSubmitNs;
	private final long[] awaitNs;
	private final long[] renderCpuNs;
	private final long[] drawableWaitNs;
	private final long[] captureNs;
	/**
	 * The LOD's own Metal bytes, its meshes' bytes, and its meshes dropped, asked for again and refused so far; then the
	 * RAM cap's figures and the Java heap's. The last two are the frame's own: the collections that ended in it and the
	 * time the collectors give for them, in ms.
	 */
	private final long[][] lod = new long[LOD_COLUMNS.length][];
	private final int[] tick;
	private final byte[] focused;
	private int count;
	private boolean overflow;

	FrameLog(int capacity) {
		this.capacity = capacity;
		this.timeNs = new long[capacity];
		this.frameNs = new long[capacity];
		this.lodCpuNs = new long[capacity];
		this.footprintBytes = new long[capacity];
		this.metalBytes = new long[capacity];
		this.diskBytes = new long[capacity];
		this.acquireNs = new long[capacity];
		this.submitNs = new long[capacity];
		this.presentNs = new long[capacity];
		this.queueSubmitNs = new long[capacity];
		this.awaitNs = new long[capacity];
		this.renderCpuNs = new long[capacity];
		this.drawableWaitNs = new long[capacity];
		this.captureNs = new long[capacity];
		for (int c = 0; c < LOD_COLUMNS.length; c++) {
			this.lod[c] = new long[capacity];
		}
		this.tick = new int[capacity];
		this.focused = new byte[capacity];
	}

	void add(long tNs, int tickIndex, long frame, long lodCpu, long footprint, long metal, boolean windowFocused,
		long acquire, long submit, long present, long queueSubmit, long await, long renderCpu, long drawableWait, long capture) {
		if (this.count == this.capacity) {
			this.overflow = true;
			return;
		}
		int i = this.count++;
		this.timeNs[i] = tNs;
		this.tick[i] = tickIndex;
		this.frameNs[i] = frame;
		this.lodCpuNs[i] = lodCpu;
		this.footprintBytes[i] = footprint;
		this.metalBytes[i] = metal;
		this.acquireNs[i] = acquire;
		this.submitNs[i] = submit;
		this.presentNs[i] = present;
		this.queueSubmitNs[i] = queueSubmit;
		this.awaitNs[i] = await;
		this.renderCpuNs[i] = renderCpu;
		this.drawableWaitNs[i] = drawableWait;
		this.captureNs[i] = capture;
		this.focused[i] = (byte) (windowFocused ? 1 : 0);
	}

	int count() {
		return this.count;
	}

	/** The bytes of the LOD's files for the frame added last, as the I/O thread last counted them. */
	void setDisk(long bytes) {
		if (this.count == 0 || this.overflow) {
			return;
		}
		this.diskBytes[this.count - 1] = bytes;
	}

	/** The LOD's figures for the frame added last, in the order of LOD_COLUMNS. */
	void setLod(long[] values) {
		if (this.count == 0 || this.overflow) {
			return;
		}
		for (int c = 0; c < LOD_COLUMNS.length; c++) {
			this.lod[c][this.count - 1] = values[c];
		}
	}

	/**
	 * Writes the samples as CSV. {@code lodGpuNs} gives the GPU time of the
	 * LOD pass per frame index, or is null when nothing measured it;
	 * {@code queueGpuNs} is the same for all the frame's command buffers,
	 * added up, and {@code queueBusyNs} is the time during which at least one
	 * of them was running.
	 */
	void write(Path file, Map<String, String> header, long[] lodGpuNs, long[] queueGpuNs, long[] queueBusyNs)
		throws IOException {
		Files.createDirectories(file.getParent());
		try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			for (Map.Entry<String, String> e : header.entrySet()) {
				w.write("# " + e.getKey() + "=" + e.getValue().replace('\n', ' '));
				w.newLine();
			}
			w.write("# frames=" + this.count + " overflow=" + this.overflow);
			w.newLine();
			w.write("frame,t_ns,tick,frame_ns,lod_cpu_ns,lod_gpu_ns,footprint_bytes,metal_bytes,disk_bytes,focused,acquire_ns,submit_ns,present_ns,gpu_all_ns,queue_submit_ns,await_ns,render_cpu_ns,drawable_wait_ns,capture_ns,gpu_busy_ns,"
				+ String.join(",", LOD_COLUMNS));
			w.newLine();
			StringBuilder sb = new StringBuilder(128);
			for (int i = 0; i < this.count; i++) {
				sb.setLength(0);
				sb.append(i).append(',')
					.append(this.timeNs[i]).append(',')
					.append(this.tick[i]).append(',')
					.append(this.frameNs[i]).append(',')
					.append(this.lodCpuNs[i]).append(',')
					.append(lodGpuNs != null && i < lodGpuNs.length ? lodGpuNs[i] : -1L).append(',')
					.append(this.footprintBytes[i]).append(',')
					.append(this.metalBytes[i]).append(',')
					.append(this.diskBytes[i]).append(',')
					.append(this.focused[i]).append(',')
					.append(this.acquireNs[i]).append(',')
					.append(this.submitNs[i]).append(',')
					.append(this.presentNs[i]).append(',')
					.append(queueGpuNs != null && i < queueGpuNs.length ? queueGpuNs[i] : -1L).append(',')
					.append(this.queueSubmitNs[i]).append(',')
					.append(this.awaitNs[i]).append(',')
					.append(this.renderCpuNs[i]).append(',')
					.append(this.drawableWaitNs[i]).append(',')
					.append(this.captureNs[i]).append(',')
					.append(queueBusyNs != null && i < queueBusyNs.length ? queueBusyNs[i] : -1L);
				for (long[] column : this.lod) {
					sb.append(',').append(column[i]);
				}
				w.write(sb.toString());
				w.newLine();
			}
		}
	}
}
