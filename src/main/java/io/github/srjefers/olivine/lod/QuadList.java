package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * The quads of one section's mesh, in the 16-byte form the GPU reads.
 *
 * <p>A quad is four 32-bit words:
 * <ol>
 * <li>its corner inside the section: x in bits 0-6, z in bits 7-13, height
 *     in bits 14-25, and the face in bits 26-28. x and z count columns of
 *     the section's level, and the height counts blocks;</li>
 * <li>how far it reaches along its two edges, 12 bits each, in columns or in
 *     blocks like the corner, and the light in bits 24-31;</li>
 * <li>its colour: red in the lowest byte, then green, then blue;</li>
 * <li>the block state it shows, for the textures of a later phase.</li>
 * </ol>
 * Faces are numbered up, down, east, west, south, north. The shader knows
 * each face's two edge directions; they are listed in SectionMesher.
 *
 * <p>Quads are added run by run, so the list is ten runs. The first six are
 * the faces, in that order, and the renderer skips those that look away from
 * the camera. The last four are the seam walls of the east, west, south and
 * north side: the part of the section's outer wall on that side that the
 * land beside it hides when both are drawn at the same level. The renderer
 * draws a seam wall only when the land beside it is drawn at a finer level,
 * whose heights differ.
 */
public final class QuadList {
	public static final int WORDS = 4;
	public static final int BYTES = WORDS * 4;

	public static final int UP = 0;
	public static final int DOWN = 1;
	public static final int EAST = 2;
	public static final int WEST = 3;
	public static final int SOUTH = 4;
	public static final int NORTH = 5;
	public static final int FACES = 6;
	/** The first seam wall's run; east, west, south and north follow each other like the faces. */
	public static final int SEAM = FACES;
	public static final int RUNS = FACES + 4;

	private int[] words = new int[WORDS * 4096];
	private int count;
	/** How many quads there are in each run and the runs before it. */
	private final int[] runEnd = new int[RUNS];
	private int lastRun;
	/** The lowest and highest height any quad of the six faces reaches, counted like span heights. */
	private int minHeight;
	private int maxHeight;
	/** The lowest height a seam wall reaches. */
	private int seamMinHeight;

	public QuadList() {
		this.clear();
	}

	public void clear() {
		this.count = 0;
		this.lastRun = 0;
		Arrays.fill(this.runEnd, 0);
		this.minHeight = Integer.MAX_VALUE;
		this.maxHeight = Integer.MIN_VALUE;
		this.seamMinHeight = Integer.MAX_VALUE;
	}

	/**
	 * @param run a face, or {@link #SEAM} plus 0 to 3 for the seam wall of the east, west, south or north side
	 * @param tall how far the quad reaches upwards; 0 for the two flat faces
	 */
	public void add(int run, int x, int height, int z, int alongFirst, int alongSecond, int tall, int light, int color, int state) {
		if (run < this.lastRun) {
			throw new IllegalStateException("quads must be added run by run");
		}
		this.lastRun = run;
		// A seam wall on the east side is made of east faces, and so on.
		int face = run < SEAM ? run : run - SEAM + EAST;
		int i = this.count * WORDS;
		if (i == this.words.length) {
			this.words = Arrays.copyOf(this.words, this.words.length * 2);
		}
		this.words[i] = x | z << 7 | height << 14 | face << 26;
		this.words[i + 1] = alongFirst | alongSecond << 12 | light << 24;
		this.words[i + 2] = color;
		this.words[i + 3] = state;
		this.count++;
		for (int r = run; r < RUNS; r++) {
			this.runEnd[r] = this.count;
		}
		if (run < SEAM) {
			this.minHeight = Math.min(this.minHeight, height);
			this.maxHeight = Math.max(this.maxHeight, height + tall);
		} else {
			this.seamMinHeight = Math.min(this.seamMinHeight, height);
		}
	}

	/** Heap bytes this list keeps, which grow with the largest mesh it has held. */
	public long capacityBytes() {
		return 16L + 4L * this.words.length;
	}

	public int count() {
		return this.count;
	}

	/** The words of all quads; only the first {@code count() * WORDS} are in use. */
	public int[] words() {
		return this.words;
	}

	/** A copy of where each run ends: entry r is the number of quads of runs 0 to r. */
	public int[] runEnds() {
		return this.runEnd.clone();
	}

	public int minHeight() {
		return this.minHeight;
	}

	public int maxHeight() {
		return this.maxHeight;
	}

	/** The lowest height a seam wall reaches; no lower than {@link #minHeight} when there is none. */
	public int seamMinHeight() {
		return Math.min(this.seamMinHeight, this.minHeight);
	}
}
