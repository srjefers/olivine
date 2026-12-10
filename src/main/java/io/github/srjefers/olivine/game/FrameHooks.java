package io.github.srjefers.olivine.game;

/**
 * Per-frame hooks on the render thread.
 *
 * <p>The mixins call in here; the rest of the mod registers listeners. Nothing
 * here may block: no disk access, no waiting on the GPU.
 */
public final class FrameHooks {
	/** Called once per presented frame, right after the game measures its own frame time. */
	public interface FrameListener {
		void onFrameEnd(long nowNs);

		/** Called when the frame is fully recorded, right before the game submits it. */
		default void onBeforeSubmit() { }
	}

	private static volatile FrameListener listener;

	/** Runs once per frame on the render thread, after the frame is presented. */
	private static volatile Runnable frameTask;

	/** Nanoseconds spent in Olivine's own render-thread work during the current frame. */
	private static long lodCpuNs;
	/** Nanoseconds spent copying chunks for the LOD during the current frame. */
	private static long captureNs;

	/**
	 * Nanoseconds the render thread spent inside the game's three blocking
	 * calls during the current frame: getting the next window image, the
	 * submit, and the present. Only filled while a frame listener is set.
	 */
	public static long acquireNs;
	public static long submitNs;
	public static long presentNs;
	/**
	 * The two parts of the submit on the Vulkan backend: handing the commands
	 * to the driver, and waiting for an earlier frame to finish on the GPU.
	 */
	public static long queueSubmitNs;
	public static long awaitNs;

	private FrameHooks() { }

	public static void setListener(FrameListener l) {
		listener = l;
	}

	/** Adds render-thread time spent on the LOD in this frame. */
	public static void addLodCpuNs(long ns) {
		lodCpuNs += ns;
	}

	/** Returns the LOD time of the frame that just ended and starts a new count. */
	public static long takeLodCpuNs() {
		long v = lodCpuNs;
		lodCpuNs = 0L;
		return v;
	}

	public static void setFrameTask(Runnable task) {
		frameTask = task;
	}

	/** Adds main-thread time spent copying chunks in this frame. */
	public static void addCaptureNs(long ns) {
		captureNs += ns;
	}

	/** Returns the capture time of the frame that just ended and starts a new count. */
	public static long takeCaptureNs() {
		long v = captureNs;
		captureNs = 0L;
		return v;
	}

	/** True while something records frames, so the mixins know whether to time the game's calls. */
	public static boolean timing() {
		return listener != null;
	}

	/** The frame is fully recorded; the game submits it next. */
	public static void beforeSubmit() {
		FrameListener l = listener;
		if (l != null) {
			l.onBeforeSubmit();
		}
		LateScreenshots.beforeSubmit();
		MainPass.beforeSubmit();
	}

	public static void frameEnd() {
		Runnable task = frameTask;
		if (task != null) {
			task.run();
		}
		FrameListener l = listener;
		if (l != null) {
			l.onFrameEnd(System.nanoTime());
		}
		acquireNs = 0L;
		submitNs = 0L;
		presentNs = 0L;
		queueSubmitNs = 0L;
		awaitNs = 0L;
	}
}
