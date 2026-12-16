package io.github.srjefers.olivine.metal;

import java.nio.ByteBuffer;

/**
 * The LOD pass, implemented in src/main/native/olivine_lod.mm.
 *
 * <p>Pointers travel as {@code long}. Device, queue and textures are the
 * game's own objects, exported from MoltenVK. One call encodes one whole
 * pass; nothing here waits on the GPU.
 */
public final class LodNative {
	/**
	 * Bytes of the header at the start of the frame buffer: a 4 x 4 matrix, the clip radius squared, the depth scale,
	 * the debug switch that tints each level (1 or 0), and the radius at which the LOD ends, squared.
	 */
	public static final int HEADER_BYTES = 80;
	/** Bytes of one draw record: block, first quad, quad count, flags, then the section's origin from the camera as three floats and one unused. */
	public static final int DRAW_BYTES = 32;
	/** Draw flag: the section crosses the clip radius or the end of the LOD, so its pixels are tested against both. */
	public static final int DRAW_CLIPPED = 1;
	/** The section's level sits in the flags from this bit up, four bits. Its columns are 2 to that power blocks wide. */
	public static final int DRAW_LEVEL_SHIFT = 4;

	private LodNative() { }

	/**
	 * Compiles the shaders and the pipelines for the two attachment formats.
	 * Slow; call it off the render thread. Returns 0 when a pointer is null;
	 * otherwise a context whose {@link #error} says whether it is usable.
	 */
	public static native long create(long device, long queue, int colorFormat, int depthFormat, int gpuTimeCapacity);

	/** The context's last error, or null. */
	public static native String error(long context);

	/** Makes the block of quad memory at an index. Returns its size in bytes, or -1. One caller at a time. */
	public static native long newBlock(long context, int index, int bytes);

	/**
	 * Lets go of the first {@code count} blocks and returns the bytes they held. Only once no mesh is
	 * left in them; a pass still on the GPU keeps what it reads alive by itself.
	 */
	public static native long releaseBlocks(long context, int count);

	/** Lets go of the draw tables no pass is using and returns their bytes. Render thread only. */
	public static native long releaseTables(long context);

	/** Bytes of the Metal buffers the LOD holds: the blocks, the index buffer and the draw tables. */
	public static native long bytesHeld(long context);

	/** The memory of a block, to write quads into. */
	public static native ByteBuffer blockMemory(long context, int index);

	/**
	 * Commits one pass on the game's queue: clear colour and depth, draw the
	 * listed sections, store. {@code frame} is a direct buffer holding the
	 * header and {@code drawCount} draw records. Returns the pass's serial
	 * number, which is positive, or a negative number when nothing was drawn.
	 */
	public static native long drawPass(
		long context, long colorTexture, long depthTexture, ByteBuffer frame, int drawCount,
		float clearRed, float clearGreen, float clearBlue, float clearAlpha, int frameIndex);

	/** The serial number of the newest pass the GPU has finished; 0 before the first. */
	public static native long completedSerial(long context);

	/** How many passes the GPU has finished with an error. Cheap enough to ask every frame. */
	public static native long failedPasses(long context);

	/** What Metal said about the first pass that failed; null when none has, or when the text is not written yet. */
	public static native String passFailure(long context);

	/** Debug: the next pass drawn is counted as failed once the GPU has finished it. */
	public static native void failNextPass(long context);

	/** Fills {@code out} with the GPU time of each recorded frame's pass in nanoseconds; -1 where unknown. */
	public static native void gpuTimes(long context, long[] out);

	/**
	 * Fills {@code out} with the GPU time of the passes finished since the last
	 * call: their sum in nanoseconds, how many they were, and the longest.
	 */
	public static native void takeGpuStats(long context, long[] out);

	/** Fills {@code out} with passes committed, completed and failed. */
	public static native void passCounts(long context, long[] out);

	/**
	 * Debug, for the benchmark: compiles a fixed piece of GPU arithmetic and runs it after every pass from now on,
	 * with {@code iterations} rounds per thread. Off the render thread, before the first pass.
	 * Returns whether it is on.
	 */
	public static native boolean startGpuLoad(long context, int iterations);

	/** Debug: fills {@code out} with the GPU time of the last load finished and how many passes began before the load ahead of them ended; -1 without a load. */
	public static native void loadStats(long context, long[] out);
}
