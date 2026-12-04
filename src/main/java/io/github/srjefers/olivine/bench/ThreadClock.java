package io.github.srjefers.olivine.bench;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * The CPU time the calling thread has used, from macOS.
 *
 * <p>Time the thread spends blocked is not counted, so on the render thread
 * this is the frame's real work, the driver's included, without the wait for
 * the display.
 */
final class ThreadClock {
	/** CLOCK_THREAD_CPUTIME_ID in time.h. */
	private static final int CLOCK_THREAD_CPUTIME_ID = 16;

	private final MethodHandle clock;

	ThreadClock() {
		Linker linker = Linker.nativeLinker();
		this.clock = linker.downcallHandle(
			linker.defaultLookup().find("clock_gettime_nsec_np").orElseThrow(),
			FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
	}

	/** Nanoseconds of CPU time used by the calling thread so far, or -1 if the call fails. */
	long nowNs() {
		try {
			return (long) this.clock.invokeExact(CLOCK_THREAD_CPUTIME_ID);
		} catch (Throwable t) {
			return -1L;
		}
	}
}
