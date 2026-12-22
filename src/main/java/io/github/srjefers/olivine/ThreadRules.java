package io.github.srjefers.olivine;

/**
 * The debug build's checks of who may do what.
 *
 * <p>The render thread never touches the disk and never waits on the GPU or
 * on a lock a worker can hold. Code that may only run off the render thread,
 * or only on it, says so here. The checks run with {@code -Dolivine.debug=true}
 * and cost nothing otherwise.
 */
public final class ThreadRules {
	public static final boolean DEBUG = Boolean.getBoolean("olivine.debug");

	private static volatile Thread renderThread;

	private ThreadRules() { }

	/** Called once, on the render thread. */
	public static void rememberRenderThread() {
		renderThread = Thread.currentThread();
	}

	/** Whether this is the render thread; false before the first frame. */
	public static boolean isRenderThread() {
		return Thread.currentThread() == renderThread;
	}

	/** For disk access, waiting, and anything else that may take long. */
	public static void offRenderThread(String what) {
		if (DEBUG && Thread.currentThread() == renderThread) {
			throw new IllegalStateException(what + " on the render thread");
		}
	}

	public static void onRenderThread(String what) {
		if (DEBUG && renderThread != null && Thread.currentThread() != renderThread) {
			throw new IllegalStateException(what + " off the render thread, on " + Thread.currentThread().getName());
		}
	}
}
