package io.github.srjefers.olivine.lod;

/**
 * A span: one vertical run of blocks in a column, packed into a long.
 *
 * <p>Heights count from the lowest block of the dimension, so they are never
 * negative; the top is exclusive. The state is the game's number for the
 * block state the run shows. The light is the light of the air above the
 * run: sky light in the high four bits, block light in the low four.
 */
public final class Spans {
	/** Heights fit in 12 bits. The game's tallest possible dimension is 4064 blocks. */
	public static final int MAX_HEIGHT = 4095;
	public static final int MAX_STATE = (1 << 20) - 1;

	private Spans() { }

	public static long pack(int bottom, int top, int state, int light) {
		return (long) bottom | (long) top << 12 | (long) state << 24 | (long) light << 44;
	}

	public static int bottom(long span) {
		return (int) (span & 0xFFF);
	}

	public static int top(long span) {
		return (int) (span >>> 12 & 0xFFF);
	}

	public static int state(long span) {
		return (int) (span >>> 24 & 0xFFFFF);
	}

	public static int light(long span) {
		return (int) (span >>> 44 & 0xFF);
	}
}
