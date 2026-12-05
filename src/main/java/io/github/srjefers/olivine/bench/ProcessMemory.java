package io.github.srjefers.olivine.bench;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Reads this process's memory footprint from macOS.
 *
 * <p>It calls {@code proc_pid_rusage} with {@code RUSAGE_INFO_V2} and reads
 * {@code ri_phys_footprint}, the figure Activity Monitor shows as "Memory".
 * On Apple silicon it includes the memory of GPU resources.
 */
final class ProcessMemory {
	private static final int RUSAGE_INFO_V2 = 2;
	/** Offset of ri_phys_footprint in struct rusage_info_v2 (sys/resource.h). */
	private static final long OFFSET_PHYS_FOOTPRINT = 72L;
	private static final long STRUCT_BYTES = 160L;

	private final MethodHandle procPidRusage;
	private final MemorySegment buffer;
	private final int pid;

	ProcessMemory() {
		Linker linker = Linker.nativeLinker();
		SymbolLookup libc = linker.defaultLookup();
		try {
			MethodHandle getpid = linker.downcallHandle(
				libc.find("getpid").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT));
			this.pid = (int) getpid.invokeExact();
		} catch (Throwable t) {
			throw new IllegalStateException("getpid failed", t);
		}
		this.procPidRusage = linker.downcallHandle(
			libc.find("proc_pid_rusage").orElseThrow(),
			FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
		this.buffer = Arena.global().allocate(STRUCT_BYTES, 8L);
	}

	/** Returns the footprint in bytes, or -1 if the call fails. */
	long footprintBytes() {
		try {
			int rc = (int) this.procPidRusage.invokeExact(this.pid, RUSAGE_INFO_V2, this.buffer);
			return rc == 0 ? this.buffer.get(ValueLayout.JAVA_LONG, OFFSET_PHYS_FOOTPRINT) : -1L;
		} catch (Throwable t) {
			return -1L;
		}
	}
}
