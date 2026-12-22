package io.github.srjefers.olivine.disk;

import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.LodStore;
import io.github.srjefers.olivine.lod.Spans;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * One section of one level as the files keep it, before compression: the
 * columns of every chunk of the section that has land, at that level only,
 * and a palette of the block states they show, by name.
 *
 * <p>The layout, all numbers big-endian:
 * <pre>
 * u8      level
 * i32     section x, in sections of this level
 * i32     section z
 * u16     palette size P
 * P times u16 length, then that many bytes of UTF-8: a block state by name,
 *         as "namespace:path" or "namespace:path[key=value,...]"
 * bytes   one bit per chunk of the section, chunk i = z * along + x at bit
 *         i % 8 of byte i / 8; set where the chunk has land.
 *         along = 4 << level, so 2 bytes at level 0 and 512 at level 4
 * then, for the chunks that have land in the order of their bits, and for
 * their columns in order (column = z * side + x, side = 16 >> level):
 * u8      the number of spans of each column, 0 to 16
 * then the spans of all those columns in the same order, field by field:
 * u16     top of each span, exclusive, counted from the lowest block of the dimension
 * u16     bottom of each span
 * u16     palette index of each span
 * u8      light of each span: sky light in the high four bits, block light in the low four
 * u8      marks of each span: 1 for a tree's leaves, 2 for a trunk, 0 for anything else
 * </pre>
 * Each field is written for all spans before the next field, so that LZ4
 * finds the repeats.
 *
 * <p>No game class is used here, so a program outside the game can read a
 * file with it.
 */
public final class SectionCodec {
	/** A palette larger than this is refused; a section has 4,096 columns of at most 16 spans. */
	public static final int MAX_PALETTE = 65_535;
	private static final int MAX_NAME_BYTES = 4_096;

	private SectionCodec() { }

	/** What is wrong with the bytes of a section. */
	public static final class BadData extends Exception {
		public BadData(String message) {
			super(message);
		}
	}

	/**
	 * A decoded section. Each chunk's spans keep the palette index where a
	 * span in the store keeps the game's number for the block state.
	 */
	public static final class Section {
		public final int level;
		public final int sectionX;
		public final int sectionZ;
		public final String[] palette;
		/** Per chunk of the section, index z * along + x: the start of each column's spans and one more for the end, or null. */
		public final short[][] start;
		public final long[][] spans;

		public Section(int level, int sectionX, int sectionZ, String[] palette, short[][] start, long[][] spans) {
			this.level = level;
			this.sectionX = sectionX;
			this.sectionZ = sectionZ;
			this.palette = palette;
			this.start = start;
			this.spans = spans;
		}

		public int chunkCount() {
			int n = 0;
			for (short[] s : this.start) {
				if (s != null) {
					n++;
				}
			}
			return n;
		}
	}

	/** Chunks along one side of a section of a level. */
	public static int along(int level) {
		return LodStore.sectionChunks(level);
	}

	public static byte[] encode(Section section) throws BadData {
		int level = section.level;
		int chunks = along(level) * along(level);
		int columns = ChunkColumns.side(level) * ChunkColumns.side(level);
		if (section.palette.length > MAX_PALETTE) {
			throw new BadData("palette of " + section.palette.length + " states");
		}
		byte[][] names = new byte[section.palette.length][];
		int size = 1 + 4 + 4 + 2 + (chunks + 7) / 8;
		for (int i = 0; i < names.length; i++) {
			names[i] = section.palette[i].getBytes(StandardCharsets.UTF_8);
			if (names[i].length > MAX_NAME_BYTES) {
				throw new BadData("a block state's name of " + names[i].length + " bytes");
			}
			size += 2 + names[i].length;
		}
		int present = 0;
		int spanCount = 0;
		for (int c = 0; c < chunks; c++) {
			if (section.start[c] != null) {
				present++;
				spanCount += section.spans[c].length;
			}
		}
		size += present * columns + spanCount * 8;
		ByteBuffer out = ByteBuffer.allocate(size);
		out.put((byte) level).putInt(section.sectionX).putInt(section.sectionZ).putShort((short) names.length);
		for (byte[] name : names) {
			out.putShort((short) name.length).put(name);
		}
		byte[] bits = new byte[(chunks + 7) / 8];
		for (int c = 0; c < chunks; c++) {
			if (section.start[c] != null) {
				bits[c >> 3] |= (byte) (1 << (c & 7));
			}
		}
		out.put(bits);
		for (int c = 0; c < chunks; c++) {
			short[] start = section.start[c];
			if (start != null) {
				for (int col = 0; col < columns; col++) {
					out.put((byte) (start[col + 1] - start[col]));
				}
			}
		}
		for (int field = 0; field < 5; field++) {
			for (int c = 0; c < chunks; c++) {
				if (section.start[c] == null) {
					continue;
				}
				for (long span : section.spans[c]) {
					switch (field) {
						case 0 -> out.putShort((short) Spans.top(span));
						case 1 -> out.putShort((short) Spans.bottom(span));
						case 2 -> {
							int index = Spans.state(span);
							if (index >= names.length) {
								throw new BadData("palette index " + index + " of " + names.length);
							}
							out.putShort((short) index);
						}
						case 3 -> out.put((byte) Spans.light(span));
						default -> out.put((byte) ((span & Spans.TREE) != 0L ? 1 : (span & Spans.TRUNK) != 0L ? 2 : 0));
					}
				}
			}
		}
		return out.array();
	}

	/** Reads a section, checking every count and index against the limits of the format. */
	public static Section decode(byte[] raw, int level, int sectionX, int sectionZ) throws BadData {
		try {
			ByteBuffer in = ByteBuffer.wrap(raw);
			int storedLevel = in.get();
			int storedX = in.getInt();
			int storedZ = in.getInt();
			if (storedLevel != level || storedX != sectionX || storedZ != sectionZ) {
				throw new BadData("holds level " + storedLevel + " section " + storedX + "," + storedZ + " where level " + level
					+ " section " + sectionX + "," + sectionZ + " was expected");
			}
			int paletteSize = Short.toUnsignedInt(in.getShort());
			String[] palette = new String[paletteSize];
			for (int i = 0; i < paletteSize; i++) {
				int length = Short.toUnsignedInt(in.getShort());
				if (length > MAX_NAME_BYTES || length > in.remaining()) {
					throw new BadData("a block state's name of " + length + " bytes");
				}
				byte[] name = new byte[length];
				in.get(name);
				palette[i] = new String(name, StandardCharsets.UTF_8);
			}
			int chunks = along(level) * along(level);
			int columns = ChunkColumns.side(level) * ChunkColumns.side(level);
			byte[] bits = new byte[(chunks + 7) / 8];
			in.get(bits);
			short[][] start = new short[chunks][];
			long[][] spans = new long[chunks][];
			for (int c = 0; c < chunks; c++) {
				if ((bits[c >> 3] >> (c & 7) & 1) == 0) {
					continue;
				}
				short[] s = new short[columns + 1];
				int total = 0;
				for (int col = 0; col < columns; col++) {
					s[col] = (short) total;
					int count = Byte.toUnsignedInt(in.get());
					if (count > ChunkColumns.MAX_SPANS) {
						throw new BadData("a column of " + count + " spans");
					}
					total += count;
				}
				s[columns] = (short) total;
				start[c] = s;
				spans[c] = new long[total];
			}
			for (int field = 0; field < 5; field++) {
				for (int c = 0; c < chunks; c++) {
					long[] list = spans[c];
					if (list == null) {
						continue;
					}
					for (int i = 0; i < list.length; i++) {
						switch (field) {
							case 0 -> list[i] = readHeight(in);
							case 1 -> {
								int bottom = readHeight(in);
								int t = (int) list[i];
								if (bottom >= t) {
									throw new BadData("a span from " + bottom + " to " + t);
								}
								list[i] = Spans.pack(bottom, t, 0, 0);
							}
							case 2 -> {
								int index = Short.toUnsignedInt(in.getShort());
								if (index >= paletteSize) {
									throw new BadData("palette index " + index + " of " + paletteSize);
								}
								list[i] |= (long) index << 24;
							}
							case 3 -> list[i] |= (long) Byte.toUnsignedInt(in.get()) << 44;
							default -> {
								int marks = in.get();
								if (marks < 0 || marks > 2) {
									throw new BadData("marks " + marks);
								}
								list[i] |= marks == 1 ? Spans.TREE : marks == 2 ? Spans.TRUNK : 0L;
							}
						}
					}
				}
			}
			if (in.hasRemaining()) {
				throw new BadData(in.remaining() + " bytes after the end");
			}
			return new Section(level, sectionX, sectionZ, palette, start, spans);
		} catch (BufferUnderflowException e) {
			throw new BadData("ends too early");
		}
	}

	private static int readHeight(ByteBuffer in) throws BadData {
		int h = Short.toUnsignedInt(in.getShort());
		if (h > Spans.MAX_HEIGHT) {
			throw new BadData("a height of " + h);
		}
		return h;
	}
}
