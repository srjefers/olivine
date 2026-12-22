package io.github.srjefers.olivine.lod;

/**
 * A span: one vertical run of blocks in a column, packed into a long.
 *
 * <p>Heights count from the lowest block of the dimension, so they are never
 * negative; the top is exclusive. The state is the game's number for the
 * block state the run shows. The light is the light of the air above the
 * run: sky light in the high four bits, block light in the low four.
 *
 * <p>Two more bits say that the run is part of a tree, for the rule that
 * thins trees with distance; see LevelBuilder. A run of anything else has
 * neither.
 */
public final class Spans {
	/** Heights fit in 12 bits. The game's tallest possible dimension is 4064 blocks. */
	public static final int MAX_HEIGHT = 4095;
	public static final int MAX_STATE = (1 << 20) - 1;

	private Spans() { }

	/**
	 * The mark of a span that thins: it is kept in the level above only where
	 * a second span stands beside it. At level 0 only leaves stand in such a
	 * span; above it, only leaves and logs.
	 */
	public static final long TREE = 1L << 52;
	/**
	 * The mark of a trunk, at level 0 only: only logs stand in the span. It
	 * is kept by itself in level 1, and what it becomes there thins.
	 */
	public static final long TRUNK = 1L << 53;

	public static long pack(int bottom, int top, int state, int light) {
		return (long) bottom | (long) top << 12 | (long) state << 24 | (long) light << 44;
	}

	/** @param mark {@link #TREE}, {@link #TRUNK} or 0 */
	public static long pack(int bottom, int top, int state, int light, long mark) {
		return pack(bottom, top, state, light) | mark;
	}

	/** True when the span is kept in the level above only where a second one stands beside it. */
	public static boolean thins(long span) {
		return (span & TREE) != 0L;
	}

	/** True when only blocks of trees, leaves and logs, stand in the span. */
	public static boolean ofTree(long span) {
		return (span & (TREE | TRUNK)) != 0L;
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
