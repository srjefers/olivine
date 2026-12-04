package io.github.srjefers.olivine.metal;

import java.nio.ByteBuffer;

/**
 * The native bridge to Metal, implemented in src/main/native/olivine_metal.mm.
 *
 * <p>Pointers travel as {@code long}. Device, queue and textures are the
 * game's own objects, exported from MoltenVK; the native side does not own
 * them. One call encodes one whole pass; nothing here waits on the GPU.
 */
public final class MetalNative {
	private MetalNative() { }

	/** The raw Metal pixel format of a texture; 0 for a null pointer. */
	public static native int pixelFormat(long texture);

	/**
	 * Compiles the shaders and the pipeline for the two attachment formats.
	 * Slow; call it off the render thread. Returns 0 when a pointer is null;
	 * otherwise a context whose {@link #error} says whether it is usable.
	 */
	public static native long create(long device, long queue, int colorFormat, int depthFormat, int gpuTimeCapacity);

	/** The context's last error, or null. */
	public static native String error(long context);

	/** Copies the mesh: 16-byte vertices and 32-bit indices, six per quad. Both buffers must be direct. */
	public static native boolean setMesh(long context, ByteBuffer vertexBytes, int vertexByteCount, ByteBuffer indexBytes, int indexCount);

	/**
	 * Commits one pass on the game's queue: clear colour and depth, draw the
	 * mesh in {@code draws} draw calls, store. Returns 0 when it was committed.
	 */
	public static native int drawPass(
		long context, long colorTexture, long depthTexture, float[] clipFromModel,
		float clearRed, float clearGreen, float clearBlue, float clearAlpha, int draws, int frameIndex);

	/** Fills {@code out} with the GPU time of each recorded frame's pass in nanoseconds; -1 where unknown. */
	public static native void gpuTimes(long context, long[] out);

	/** Fills {@code out} with passes committed, completed and failed. */
	public static native void passCounts(long context, long[] out);

	/** Bytes the device has allocated for this process, the game's included. */
	public static native long deviceAllocatedBytes(long device);

	public static native String describeDevice(long device, long queue);

	/**
	 * Benchmark only. Starts timing every command buffer made on this queue,
	 * the game's own included, by wrapping the queue's factory methods.
	 * Returns how many of the three were wrapped, or -1.
	 */
	public static native int startQueueTimer(long queue, int capacity);

	/**
	 * Benchmark only. Starts timing every call that asks a window layer for
	 * its next drawable, which blocks while the display has none free.
	 */
	public static native boolean startDrawableTimer();

	/** Benchmark only. Nanoseconds spent in those calls since the last time this was asked. */
	public static native long takeDrawableWaitNs();

	/** Benchmark only. Command buffers made from now on count towards this recorded frame; -1 stops counting. */
	public static native void setTimerFrame(int frameIndex);

	/**
	 * Benchmark only. Fills the summed GPU time of each recorded frame's
	 * command buffers and how many of them have finished. Returns how many
	 * command buffers the timer has seen in all.
	 */
	public static native long queueTimes(long[] nanoseconds, int[] buffers);

	public static native String describeTexture(long texture);
}
