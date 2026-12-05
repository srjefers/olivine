package io.github.srjefers.olivine.metal;

/**
 * Scheduling class of the calling thread, from the native library.
 *
 * <p>macOS decides which cores a thread may use from its quality-of-service
 * class. Java has no way to set it, so the library does.
 */
public final class NativeThread {
	public static final int BACKGROUND = 0;
	public static final int UTILITY = 1;
	public static final int USER_INITIATED = 2;

	private NativeThread() { }

	/** Sets the calling thread's class. Returns 0 when it worked. */
	public static native int setQos(int qos);

	/** The calling thread's class as macOS numbers it: 0x09 background, 0x11 utility, 0x19 user-initiated, 0x21 user-interactive. */
	public static native int currentQos();
}
