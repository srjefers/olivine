package io.github.srjefers.olivine.disk;

import io.github.srjefers.olivine.ThreadRules;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32;
import net.jpountz.lz4.LZ4Compressor;
import net.jpountz.lz4.LZ4Exception;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.lz4.LZ4SafeDecompressor;

/**
 * One region file: 8 x 8 sections of one level, each stored as one block
 * of LZ4, which {@link SectionCodec} lays out.
 *
 * <p>The layout, all numbers big-endian:
 * <pre>
 * 0    4  "OLVR"
 * 4    2  format version, 1
 * 6    1  level
 * 7    1  sections along a side of the region, 8
 * 8    4  region x, in regions of this level
 * 12   4  region z
 * 16   4  the lowest block of the dimension, y
 * 20  12  zero
 * 32  64 entries of 16 bytes, entry i for the section at x = i % 8, z = i / 8 of the region:
 *         u32 where its block starts, from the start of the file; 0 when there is none
 *         u32 the block's length
 *         u32 the section's length before compression
 *         u32 CRC-32 of the block
 * 1056    the blocks, in any order, with unused bytes between them
 * </pre>
 *
 * <p>A section is written to the end of the file, and only then does its
 * entry point to it. The old block stays where it was, unused. So a write
 * cut short, by a crash or a full disk, leaves the entry on the old block.
 * An entry that was itself torn, which only a crash of the system could
 * do, fails its CRC, and costs that section alone. When the unused bytes
 * reach half the used ones, the file is copied without them to a new file,
 * which then takes the old one's name in one step.
 *
 * <p>One thread only: the I/O thread. No game class is used here.
 */
public final class RegionFile implements Closeable {
	public static final int MAGIC = 0x4F4C5652;
	public static final int VERSION = 1;
	public static final int ALONG = 8;
	public static final int SECTIONS = ALONG * ALONG;
	private static final int FIXED = 32;
	public static final int HEADER = FIXED + SECTIONS * 16;
	/** A file is copied without its unused bytes once they reach this and half the used ones. */
	private static final long COMPACT_FROM = 1L << 20;

	private static final LZ4Factory LZ4 = LZ4Factory.safeInstance();
	/**
	 * LZ4's slower compressor, at level 5 of its 17: on the benchmark's land
	 * its blocks are 38% smaller than the fast one's, for 2.7 ms a section
	 * on the I/O thread instead of 0.3. Any LZ4 reader reads them.
	 */
	private static final LZ4Compressor COMPRESSOR = LZ4.highCompressor(5);
	private static final LZ4SafeDecompressor DECOMPRESSOR = LZ4.safeDecompressor();

	/** Runs between writing a section and pointing its entry at it; a debug switch makes it wait, to kill the game there. */
	public static volatile Runnable betweenBlockAndEntry = () -> { };

	public final Path path;
	public final int level;
	public final int regionX;
	public final int regionZ;
	private final int lowestY;
	private FileChannel channel;
	private boolean writable;
	private final int[] offset = new int[SECTIONS];
	private final int[] stored = new int[SECTIONS];
	private final int[] raw = new int[SECTIONS];
	private final int[] crc = new int[SECTIONS];
	private long size;
	private long used;
	/** Why the file's land cannot be read, or null. */
	private String unreadable;
	/** A file of a newer version: left as it is. */
	private boolean newer;
	/** Entries that pointed outside the file when it was opened, as in a file cut short; their sections are lost. */
	private int lost;
	public long compactions;
	/** Copies without the unused bytes that failed, as on a full disk; after one the file is not copied again while open. */
	public long compactFailures;

	private RegionFile(Path path, int level, int regionX, int regionZ, int lowestY) {
		this.path = path;
		this.level = level;
		this.regionX = regionX;
		this.regionZ = regionZ;
		this.lowestY = lowestY;
	}

	/** The file's name for a level and a region. */
	public static String name(int level, int regionX, int regionZ) {
		return "l" + level + "." + regionX + "." + regionZ + ".olr";
	}

	/** The entry of a section, from its place in sections of its level. */
	public static int index(int sectionX, int sectionZ) {
		return Math.floorMod(sectionZ, ALONG) * ALONG + Math.floorMod(sectionX, ALONG);
	}

	/**
	 * Opens a file, or prepares one that does not exist yet; nothing is
	 * created before the first write. A file that cannot be read is opened
	 * all the same, with {@link #unreadable} saying why.
	 */
	public static RegionFile open(Path path, int level, int regionX, int regionZ, int lowestY) throws IOException {
		ThreadRules.offRenderThread("opening a region file");
		RegionFile file = new RegionFile(path, level, regionX, regionZ, lowestY);
		if (!Files.exists(path)) {
			return file;
		}
		try {
			file.channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE);
			file.writable = true;
		} catch (AccessDeniedException e) {
			file.channel = FileChannel.open(path, StandardOpenOption.READ);
		}
		try {
			file.readHeader();
		} catch (IOException | RuntimeException e) {
			file.channel.close();
			throw e;
		}
		return file;
	}

	private void readHeader() throws IOException {
		this.size = this.channel.size();
		if (this.size == 0L) {
			// Left so by a crash before its header was written, or emptied by something else.
			this.unreadable = "it is empty";
			return;
		}
		if (this.size < HEADER) {
			this.unreadable = "it is cut short at " + this.size + " bytes";
			return;
		}
		ByteBuffer header = ByteBuffer.allocate(HEADER);
		readFully(this.channel, header, 0L);
		header.flip();
		int magic = header.getInt();
		int version = Short.toUnsignedInt(header.getShort());
		int storedLevel = header.get();
		int along = header.get();
		int x = header.getInt();
		int z = header.getInt();
		int lowest = header.getInt();
		if (magic != MAGIC) {
			this.unreadable = "it is not an Olivine region file";
			return;
		}
		if (version != VERSION) {
			this.newer = version > VERSION;
			this.unreadable = "it is of format version " + version + ", and this Olivine reads " + VERSION
				+ (this.newer ? "; it is left as it is" : "");
			return;
		}
		if (storedLevel != this.level || along != ALONG || x != this.regionX || z != this.regionZ) {
			this.unreadable = "its header says level " + storedLevel + " region " + x + "," + z;
			return;
		}
		if (lowest != this.lowestY) {
			this.unreadable = "it was written for a dimension whose lowest block is " + lowest + ", not " + this.lowestY;
			return;
		}
		header.position(FIXED);
		for (int i = 0; i < SECTIONS; i++) {
			this.offset[i] = header.getInt();
			this.stored[i] = header.getInt();
			this.raw[i] = header.getInt();
			this.crc[i] = header.getInt();
			long at = Integer.toUnsignedLong(this.offset[i]);
			long length = Integer.toUnsignedLong(this.stored[i]);
			if (at != 0L && (at < HEADER || length == 0L || at + length > this.size)) {
				// Its block is not in the file: the section is lost, and the copy that drops unused bytes must not look for it.
				this.offset[i] = 0;
				this.lost++;
			} else if (at != 0L) {
				this.used += length;
			}
		}
	}

	/** True for a file of a newer format version, which is left as it is. */
	public boolean newer() {
		return this.newer;
	}

	/** Entries that pointed outside the file when it was opened. */
	public int lost() {
		return this.lost;
	}

	/** Why the file's land cannot be read, or null when it can. */
	public String unreadable() {
		return this.unreadable;
	}

	/** Bytes the file takes, as far as this object knows. */
	public long size() {
		return this.size;
	}

	/** A section's length before compression, as its entry says; 0 where there is none. */
	public int rawLength(int index) {
		return this.has(index) ? this.raw[index] : 0;
	}

	public boolean has(int index) {
		return this.unreadable == null && this.offset[index] != 0;
	}

	/**
	 * Reads one section, decompressed; null when the file has none there.
	 *
	 * @throws SectionCodec.BadData when the entry or its block is damaged
	 */
	public byte[] read(int index) throws IOException, SectionCodec.BadData {
		ThreadRules.offRenderThread("reading a region file");
		if (!this.has(index)) {
			return null;
		}
		long at = Integer.toUnsignedLong(this.offset[index]);
		long length = Integer.toUnsignedLong(this.stored[index]);
		long rawLength = Integer.toUnsignedLong(this.raw[index]);
		if (at < HEADER || at + length > this.size || length == 0L || rawLength > 64L << 20 || length > 64L << 20) {
			throw new SectionCodec.BadData("its entry points outside the file");
		}
		ByteBuffer block = ByteBuffer.allocate((int) length);
		readFully(this.channel, block, at);
		CRC32 check = new CRC32();
		check.update(block.array(), 0, (int) length);
		if ((int) check.getValue() != this.crc[index]) {
			throw new SectionCodec.BadData("its block fails its CRC");
		}
		byte[] out = new byte[(int) rawLength];
		try {
			int n = DECOMPRESSOR.decompress(block.array(), 0, (int) length, out, 0, out.length);
			if (n != out.length) {
				throw new SectionCodec.BadData("its block decompresses to " + n + " bytes, not " + out.length);
			}
		} catch (LZ4Exception e) {
			throw new SectionCodec.BadData("its block does not decompress");
		}
		return out;
	}

	/**
	 * Writes one section: its block at the end of the file, then its entry.
	 * A file that could not be read is started again from nothing; one of a
	 * newer version is not written to.
	 *
	 * @return the bytes the file grew by
	 */
	public long write(int index, byte[] section) throws IOException {
		ThreadRules.offRenderThread("writing a region file");
		if (this.newer) {
			throw new IOException(this.path.getFileName() + " is of a newer format version and is left as it is");
		}
		long before = this.size;
		if (this.channel == null) {
			Files.createDirectories(this.path.getParent());
			this.channel = FileChannel.open(this.path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
			this.writable = true;
			this.size = this.channel.size();
			if (this.size > 0L) {
				// Made by someone else since it was opened; read what it holds.
				this.readHeader();
			}
		}
		if (!this.writable) {
			throw new AccessDeniedException(this.path.toString(), null, "the file can only be read");
		}
		if (this.size == 0L || this.unreadable != null) {
			this.startAgain();
		}
		byte[] block = new byte[COMPRESSOR.maxCompressedLength(section.length)];
		int length = COMPRESSOR.compress(section, 0, section.length, block, 0, block.length);
		CRC32 check = new CRC32();
		check.update(block, 0, length);
		long at = this.size;
		if (at + length > 0xFFFF_FFFFL) {
			throw new IOException(this.path.getFileName() + " would grow past 4 GB");
		}
		writeFully(this.channel, ByteBuffer.wrap(block, 0, length), at);
		this.size = at + length;
		betweenBlockAndEntry.run();
		ByteBuffer entry = ByteBuffer.allocate(16);
		entry.putInt((int) at).putInt(length).putInt(section.length).putInt((int) check.getValue()).flip();
		writeFully(this.channel, entry, FIXED + 16L * index);
		if (this.offset[index] != 0) {
			this.used -= Integer.toUnsignedLong(this.stored[index]);
		}
		this.offset[index] = (int) at;
		this.stored[index] = length;
		this.raw[index] = section.length;
		this.crc[index] = (int) check.getValue();
		this.used += length;
		if (this.compactFailures == 0L && this.size - HEADER - this.used > Math.max(this.used / 2, COMPACT_FROM)) {
			this.compact();
		}
		return this.size - before;
	}

	/** Makes the file an empty one of this version: what it held could not be read. */
	private void startAgain() throws IOException {
		this.channel.truncate(0L);
		ByteBuffer header = ByteBuffer.allocate(HEADER);
		header.putInt(MAGIC).putShort((short) VERSION).put((byte) this.level).put((byte) ALONG)
			.putInt(this.regionX).putInt(this.regionZ).putInt(this.lowestY);
		header.position(HEADER).flip();
		writeFully(this.channel, header, 0L);
		this.size = HEADER;
		this.used = 0L;
		this.unreadable = null;
		for (int i = 0; i < SECTIONS; i++) {
			this.offset[i] = 0;
		}
	}

	/**
	 * Copies the used blocks to a new file, which then replaces this one. If
	 * the copy fails, as on a full disk, the copy is deleted and the file goes
	 * on as it was, unused bytes and all: it is whole.
	 */
	private void compact() throws IOException {
		ThreadRules.offRenderThread("compacting a region file");
		Path temporary = this.path.resolveSibling(this.path.getFileName() + ".tmp");
		int[] newOffset = new int[SECTIONS];
		long at = HEADER;
		try {
			at = this.copyTo(temporary, newOffset);
		} catch (IOException e) {
			this.compactFailures++;
			Files.deleteIfExists(temporary);
			return;
		}
		this.channel.close();
		try {
			Files.move(temporary, this.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			this.compactFailures++;
			this.channel = FileChannel.open(this.path, StandardOpenOption.READ, StandardOpenOption.WRITE);
			Files.deleteIfExists(temporary);
			return;
		}
		this.channel = FileChannel.open(this.path, StandardOpenOption.READ, StandardOpenOption.WRITE);
		this.size = at;
		System.arraycopy(newOffset, 0, this.offset, 0, SECTIONS);
		this.compactions++;
	}

	/** Writes the used blocks to another file, forced to disk, and returns its length. */
	private long copyTo(Path temporary, int[] newOffset) throws IOException {
		long at = HEADER;
		try (FileChannel out = FileChannel.open(temporary,
			StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
			for (int i = 0; i < SECTIONS; i++) {
				if (this.offset[i] == 0) {
					continue;
				}
				ByteBuffer block = ByteBuffer.allocate(this.stored[i]);
				readFully(this.channel, block, Integer.toUnsignedLong(this.offset[i]));
				block.flip();
				writeFully(out, block, at);
				newOffset[i] = (int) at;
				at += this.stored[i];
			}
			ByteBuffer header = ByteBuffer.allocate(HEADER);
			header.putInt(MAGIC).putShort((short) VERSION).put((byte) this.level).put((byte) ALONG)
				.putInt(this.regionX).putInt(this.regionZ).putInt(this.lowestY);
			header.position(FIXED);
			for (int i = 0; i < SECTIONS; i++) {
				header.putInt(newOffset[i]).putInt(newOffset[i] == 0 ? 0 : this.stored[i])
					.putInt(newOffset[i] == 0 ? 0 : this.raw[i]).putInt(newOffset[i] == 0 ? 0 : this.crc[i]);
			}
			header.flip();
			writeFully(out, header, 0L);
			// On disk before it takes the old file's name, so that a crash leaves one whole file or the other.
			out.force(true);
		}
		return at;
	}

	@Override
	public void close() throws IOException {
		if (this.channel != null) {
			ThreadRules.offRenderThread("closing a region file");
			this.channel.close();
			this.channel = null;
		}
	}

	private static void readFully(FileChannel channel, ByteBuffer into, long at) throws IOException {
		while (into.hasRemaining()) {
			int n = channel.read(into, at + into.position());
			if (n < 0) {
				throw new IOException("the file ends early");
			}
		}
	}

	private static void writeFully(FileChannel channel, ByteBuffer from, long at) throws IOException {
		long position = at;
		while (from.hasRemaining()) {
			position += channel.write(from, position);
		}
	}
}
