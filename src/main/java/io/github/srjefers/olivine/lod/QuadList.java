package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * The quads of one section's mesh, in the 16-byte form the GPU reads.
 *
 * <p>A quad is four 32-bit words:
 * <ol>
 * <li>its corner inside the section: x in bits 0-6, z in bits 7-13, height
 *     in bits 14-25, and the face in bits 26-28;</li>
 * <li>how far it reaches along its two edges, 12 bits each, and the light in
 *     bits 24-31;</li>
 * <li>its colour: red in the lowest byte, then green, then blue;</li>
 * <li>the block state it shows, for the textures of a later phase.</li>
 * </ol>
 * Faces are numbered up, down, east, west, south, north. The shader knows
 * each face's two edge directions; they are listed in SectionMesher.
 *
 * <p>Quads are added face by face, in that order, so the list is six runs.
 * The renderer skips the runs whose faces all look away from the camera.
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

	private int[] words = new int[WORDS * 4096];
	private int count;
	/** How many quads there are of each face and the faces before it. */
	private final int[] faceEnd = new int[FACES];
	private int lastFace;
	/** The lowest and highest height any quad reaches, counted like span heights. */
	private int minHeight;
	private int maxHeight;

	public QuadList() {
		this.clear();
	}

	public void clear() {
		this.count = 0;
		this.lastFace = 0;
		java.util.Arrays.fill(this.faceEnd, 0);
		this.minHeight = Integer.MAX_VALUE;
		this.maxHeight = Integer.MIN_VALUE;
	}

	/**
	 * @param tall how far the quad reaches upwards; 0 for the two flat faces
	 */
	public void add(int x, int height, int z, int face, int alongFirst, int alongSecond, int tall, int light, int color, int state) {
		if (face < this.lastFace) {
			throw new IllegalStateException("quads must be added face by face");
		}
		this.lastFace = face;
		int i = this.count * WORDS;
		if (i == this.words.length) {
			this.words = Arrays.copyOf(this.words, this.words.length * 2);
		}
		this.words[i] = x | z << 7 | height << 14 | face << 26;
		this.words[i + 1] = alongFirst | alongSecond << 12 | light << 24;
		this.words[i + 2] = color;
		this.words[i + 3] = state;
		this.count++;
		for (int f = face; f < FACES; f++) {
			this.faceEnd[f] = this.count;
		}
		this.minHeight = Math.min(this.minHeight, height);
		this.maxHeight = Math.max(this.maxHeight, height + tall);
	}

	public int count() {
		return this.count;
	}

	/** The words of all quads; only the first {@code count() * WORDS} are in use. */
	public int[] words() {
		return this.words;
	}

	/** A copy of where each face's run ends: entry f is the number of quads of faces 0 to f. */
	public int[] faceEnds() {
		return this.faceEnd.clone();
	}

	public int minHeight() {
		return this.minHeight;
	}

	public int maxHeight() {
		return this.maxHeight;
	}
}
