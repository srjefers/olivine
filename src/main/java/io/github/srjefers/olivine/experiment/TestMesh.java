package io.github.srjefers.olivine.experiment;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The fixed mesh of the phase 0 experiment: a checkerboard box standing at the
 * centre of the benchmark route.
 *
 * <p>From the route it is 480 to 820 blocks away: beyond the render distance
 * of 12 chunks and inside the vanilla far plane of 1024 blocks. It is cut into
 * quads of 8 blocks, 10,880 in all, so it can be drawn as up to 10,000
 * separate draws. The checker squares are 32 blocks, and every face has its own
 * pair of colours, which shows at a glance whether the right faces are in front.
 *
 * <p>Vertices are 16 bytes: three floats and four colour bytes, the layout of
 * the game's POSITION_COLOR format. Faces are counter-clockwise seen from
 * outside, like the game's own geometry.
 */
public final class TestMesh {
	public static final float MIN_X = -160.0F;
	public static final float MAX_X = 160.0F;
	public static final float MIN_Y = -64.0F;
	public static final float MAX_Y = 320.0F;
	public static final float MIN_Z = -160.0F;
	public static final float MAX_Z = 160.0F;
	private static final float QUAD = 8.0F;
	private static final float CHECK = 32.0F;

	public static final int VERTEX_BYTES = 16;

	/** Colour pairs per face as 0xRRGGBB: west, east, north, south, top, bottom. */
	private static final int[][] FACE_COLORS = {
		{0xFF00FF, 0x400040},
		{0x00FFFF, 0x004040},
		{0xFFFF00, 0x404000},
		{0xFF8000, 0x402000},
		{0xFFFFFF, 0x404040},
		{0xFF0000, 0x400000},
	};

	public final ByteBuffer vertices;
	public final ByteBuffer indices;
	public final int vertexCount;
	public final int indexCount;
	public final int quadCount;

	private TestMesh(ByteBuffer vertices, ByteBuffer indices, int quadCount) {
		this.vertices = vertices;
		this.indices = indices;
		this.quadCount = quadCount;
		this.vertexCount = quadCount * 4;
		this.indexCount = quadCount * 6;
	}

	public static TestMesh build() {
		int nx = Math.round((MAX_X - MIN_X) / QUAD);
		int ny = Math.round((MAX_Y - MIN_Y) / QUAD);
		int nz = Math.round((MAX_Z - MIN_Z) / QUAD);
		int quads = 2 * (nz * ny) + 2 * (nx * ny) + 2 * (nx * nz);
		ByteBuffer v = ByteBuffer.allocateDirect(quads * 4 * VERTEX_BYTES).order(ByteOrder.nativeOrder());
		ByteBuffer i = ByteBuffer.allocateDirect(quads * 6 * Integer.BYTES).order(ByteOrder.nativeOrder());
		Builder b = new Builder(v, i);

		// Each face: an origin, then the directions of its two edges, u and v.
		// The outward normal is u x v.
		b.face(0, MIN_X, MIN_Y, MIN_Z, 0, 0, 1, 0, 1, 0, nz, ny);   // west, -X
		b.face(1, MAX_X, MIN_Y, MAX_Z, 0, 0, -1, 0, 1, 0, nz, ny);  // east, +X
		b.face(2, MAX_X, MIN_Y, MIN_Z, -1, 0, 0, 0, 1, 0, nx, ny);  // north, -Z
		b.face(3, MIN_X, MIN_Y, MAX_Z, 1, 0, 0, 0, 1, 0, nx, ny);   // south, +Z
		b.face(4, MIN_X, MAX_Y, MAX_Z, 1, 0, 0, 0, 0, -1, nx, nz);  // top, +Y
		b.face(5, MIN_X, MIN_Y, MIN_Z, 1, 0, 0, 0, 0, 1, nx, nz);   // bottom, -Y

		v.flip();
		i.flip();
		return new TestMesh(v, i, quads);
	}

	/** First quad of draw {@code draw} when the mesh is split into {@code draws} draws. */
	public int firstQuad(int draw, int draws) {
		return (int) ((long) draw * this.quadCount / draws);
	}

	private static final class Builder {
		private final ByteBuffer vertices;
		private final ByteBuffer indices;
		private int vertexCount;

		Builder(ByteBuffer vertices, ByteBuffer indices) {
			this.vertices = vertices;
			this.indices = indices;
		}

		/**
		 * Adds one face as a grid of quads. Each quad's corners go origin, +u,
		 * +u+v, +v, which is counter-clockwise seen from the side u x v points to.
		 */
		void face(int face, float ox, float oy, float oz, float ux, float uy, float uz, float vx, float vy, float vz, int nu, int nv) {
			for (int b = 0; b < nv; b++) {
				for (int a = 0; a < nu; a++) {
					boolean light = (((int) (a * QUAD / CHECK)) + ((int) (b * QUAD / CHECK))) % 2 == 0;
					int rgb = FACE_COLORS[face][light ? 0 : 1];
					float a0 = a * QUAD;
					float a1 = a0 + QUAD;
					float b0 = b * QUAD;
					float b1 = b0 + QUAD;
					int first = this.vertexCount;
					this.vertex(ox + ux * a0 + vx * b0, oy + uy * a0 + vy * b0, oz + uz * a0 + vz * b0, rgb);
					this.vertex(ox + ux * a1 + vx * b0, oy + uy * a1 + vy * b0, oz + uz * a1 + vz * b0, rgb);
					this.vertex(ox + ux * a1 + vx * b1, oy + uy * a1 + vy * b1, oz + uz * a1 + vz * b1, rgb);
					this.vertex(ox + ux * a0 + vx * b1, oy + uy * a0 + vy * b1, oz + uz * a0 + vz * b1, rgb);
					this.indices.putInt(first).putInt(first + 1).putInt(first + 2);
					this.indices.putInt(first).putInt(first + 2).putInt(first + 3);
				}
			}
		}

		private void vertex(float x, float y, float z, int rgb) {
			this.vertices.putFloat(x).putFloat(y).putFloat(z);
			this.vertices.put((byte) (rgb >> 16)).put((byte) (rgb >> 8)).put((byte) rgb).put((byte) 0xFF);
			this.vertexCount++;
		}
	}
}
