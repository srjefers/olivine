import io.github.srjefers.olivine.disk.RegionFile;
import io.github.srjefers.olivine.disk.SectionCodec;
import io.github.srjefers.olivine.lod.ChunkColumns;
import io.github.srjefers.olivine.lod.Spans;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills a whole circle of land for the benchmark, outside the game, from land
 * the LOD captured: a rectangle of chunks that are all present is left where
 * it is, and the rest of the circle is covered with copies of it, mirrored in
 * x and z from one copy to the next, so that the heights meet at every border.
 * Every section is encoded again, since a section carries its own place.
 *
 * <p>Uses only Olivine's file classes, which use no game class. Run it with
 * the build's classes, lz4-java and fastutil on the class path:
 * <pre>
 * java -Xmx3g -cp build/classes/java/main:lz4.jar:fastutil.jar bench/FillHorizon.java \
 *     source-dimension-folder target-dimension-folder lowest-y radius-in-blocks [x z width height]
 * </pre>
 * The rectangle is in chunks; without one, the largest one whose chunks are
 * all present is taken. The target folder must be empty. The circle is
 * centred on block 0, 0 and takes every chunk whose middle lies inside it.
 */
public final class FillHorizon {
	private static final Pattern FILE = Pattern.compile("l([0-4])\\.(-?\\d+)\\.(-?\\d+)\\.olr");
	private static final int LEVELS = ChunkColumns.LEVELS;

	/** One level of one source chunk: start indices, and spans whose state is an index into the shared palette. */
	private record Level(short[] start, long[] spans) { }

	private static final List<String> palette = new ArrayList<>();
	private static final Map<String, Integer> paletteIndex = new HashMap<>();
	private static final Map<Long, Level[]> source = new HashMap<>();

	public static void main(String[] args) throws Exception {
		Path from = Path.of(args[0]);
		Path to = Path.of(args[1]);
		int lowestY = Integer.parseInt(args[2]);
		int radius = Integer.parseInt(args[3]);
		if (Files.isDirectory(to)) {
			try (DirectoryStream<Path> s = Files.newDirectoryStream(to)) {
				if (s.iterator().hasNext()) {
					throw new IllegalStateException(to + " is not empty");
				}
			}
		}
		long start = System.nanoTime();
		read(from, lowestY);
		System.out.printf("read %d chunks of source land in %d ms%n", source.size(), (System.nanoTime() - start) / 1_000_000L);
		int[] rect = args.length >= 8
			? new int[] {Integer.parseInt(args[4]), Integer.parseInt(args[5]), Integer.parseInt(args[6]), Integer.parseInt(args[7])}
			: largestRectangle();
		int x0 = rect[0], z0 = rect[1], w = rect[2], h = rect[3];
		for (int z = z0; z < z0 + h; z++) {
			for (int x = x0; x < x0 + w; x++) {
				Level[] l = source.get(key(x, z));
				for (int level = 0; level < LEVELS; level++) {
					if (l == null || l[level] == null) {
						throw new IllegalStateException("chunk " + x + "," + z + " lacks level " + level);
					}
				}
			}
		}
		System.out.printf("rectangle: chunks x %d to %d, z %d to %d (%d by %d, %d chunks; blocks x %d to %d, z %d to %d)%n",
			x0, x0 + w - 1, z0, z0 + h - 1, w, h, w * h, x0 * 16, (x0 + w) * 16 - 1, z0 * 16, (z0 + h) * 16 - 1);

		// Which sections of each level the circle touches, grouped by region file.
		int chunkRadius = (radius + 15) / 16 + 1;
		long r2 = (long) radius * radius;
		Map<String, List<int[]>> byFile = new HashMap<>();
		long chunks = 0L;
		for (int cz = -chunkRadius; cz <= chunkRadius; cz++) {
			for (int cx = -chunkRadius; cx <= chunkRadius; cx++) {
				if (inside(cx, cz, r2)) {
					chunks++;
				}
			}
		}
		for (int level = 0; level < LEVELS; level++) {
			int along = SectionCodec.along(level);
			int sr = Math.floorDiv(chunkRadius, along) + 1;
			for (int sz = -sr; sz <= sr; sz++) {
				for (int sx = -sr; sx <= sr; sx++) {
					String name = RegionFile.name(level, Math.floorDiv(sx, RegionFile.ALONG), Math.floorDiv(sz, RegionFile.ALONG));
					byFile.computeIfAbsent(name, n -> new ArrayList<>()).add(new int[] {level, sx, sz});
				}
			}
		}
		System.out.printf("circle of %d blocks: %d chunks%n", radius, chunks);
		Files.createDirectories(to);
		ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2));
		AtomicLong sections = new AtomicLong();
		AtomicLong raw = new AtomicLong();
		long writeStart = System.nanoTime();
		List<Future<?>> done = new ArrayList<>();
		for (Map.Entry<String, List<int[]>> e : byFile.entrySet()) {
			done.add(pool.submit(() -> {
				RegionFile file = null;
				try {
					for (int[] s : e.getValue()) {
						SectionCodec.Section section = section(s[0], s[1], s[2], x0, z0, w, h, r2);
						if (section == null) {
							continue;
						}
						if (file == null) {
							file = RegionFile.open(to.resolve(e.getKey()), s[0], Math.floorDiv(s[1], RegionFile.ALONG),
								Math.floorDiv(s[2], RegionFile.ALONG), lowestY);
						}
						byte[] bytes = SectionCodec.encode(section);
						file.write(RegionFile.index(s[1], s[2]), bytes);
						sections.incrementAndGet();
						raw.addAndGet(bytes.length);
					}
					if (file != null) {
						file.close();
					}
				} catch (Exception x) {
					throw new RuntimeException(e.getKey(), x);
				}
				return null;
			}));
		}
		for (Future<?> f : done) {
			f.get();
		}
		pool.shutdown();
		long bytes = 0L;
		long files = 0L;
		long[] byLevel = new long[LEVELS];
		try (DirectoryStream<Path> s = Files.newDirectoryStream(to, "*.olr")) {
			for (Path f : s) {
				Matcher m = FILE.matcher(f.getFileName().toString());
				if (m.matches()) {
					long size = Files.size(f);
					bytes += size;
					files++;
					byLevel[Integer.parseInt(m.group(1))] += size;
				}
			}
		}
		System.out.printf("wrote %d sections, %d MB before compression, in %d files of %d bytes (%.1f MB) in %d s; by level: %s%n",
			sections.get(), raw.get() >> 20, files, bytes, bytes / 1048576.0, (System.nanoTime() - writeStart) / 1_000_000_000L,
			java.util.Arrays.toString(byLevel));
	}

	private static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	private static boolean inside(int cx, int cz, long r2) {
		long bx = cx * 16L + 8L;
		long bz = cz * 16L + 8L;
		return bx * bx + bz * bz <= r2;
	}

	/** Reads every section of every level of the source into chunks, with states in one palette. */
	private static void read(Path folder, int lowestY) throws Exception {
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.olr")) {
			for (Path f : files) {
				Matcher m = FILE.matcher(f.getFileName().toString());
				if (!m.matches()) {
					continue;
				}
				int level = Integer.parseInt(m.group(1));
				int rx = Integer.parseInt(m.group(2));
				int rz = Integer.parseInt(m.group(3));
				try (RegionFile file = RegionFile.open(f, level, rx, rz, lowestY)) {
					if (file.unreadable() != null) {
						throw new IllegalStateException(f + ": " + file.unreadable());
					}
					for (int i = 0; i < RegionFile.SECTIONS; i++) {
						if (!file.has(i)) {
							continue;
						}
						int sx = rx * RegionFile.ALONG + i % RegionFile.ALONG;
						int sz = rz * RegionFile.ALONG + i / RegionFile.ALONG;
						SectionCodec.Section s = SectionCodec.decode(file.read(i), level, sx, sz);
						int[] remap = new int[s.palette.length];
						for (int p = 0; p < remap.length; p++) {
							remap[p] = paletteIndex.computeIfAbsent(s.palette[p], n -> {
								palette.add(n);
								return palette.size() - 1;
							});
						}
						int along = SectionCodec.along(level);
						for (int c = 0; c < s.start.length; c++) {
							if (s.start[c] == null) {
								continue;
							}
							long[] spans = s.spans[c];
							for (int k = 0; k < spans.length; k++) {
								spans[k] = withState(spans[k], remap[Spans.state(spans[k])]);
							}
							int cx = sx * along + c % along;
							int cz = sz * along + c / along;
							source.computeIfAbsent(key(cx, cz), k -> new Level[LEVELS])[level] = new Level(s.start[c], spans);
						}
					}
				}
			}
		}
	}

	private static long withState(long span, int state) {
		return span & ~(0xFFFFFL << 24) | (long) state << 24;
	}

	/** The largest rectangle of chunks that all have every level. */
	private static int[] largestRectangle() {
		int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
		for (long k : source.keySet()) {
			int x = (int) (k >> 32), z = (int) k;
			minX = Math.min(minX, x);
			maxX = Math.max(maxX, x);
			minZ = Math.min(minZ, z);
			maxZ = Math.max(maxZ, z);
		}
		int w = maxX - minX + 1;
		int[] height = new int[w];
		long best = 0L;
		int[] rect = null;
		for (int z = minZ; z <= maxZ; z++) {
			for (int i = 0; i < w; i++) {
				Level[] l = source.get(key(minX + i, z));
				boolean all = l != null;
				for (int level = 0; all && level < LEVELS; level++) {
					all = l[level] != null;
				}
				height[i] = all ? height[i] + 1 : 0;
			}
			// The largest rectangle under this row's histogram.
			for (int i = 0; i < w; i++) {
				int hgt = Integer.MAX_VALUE;
				for (int j = i; j < w && height[j] > 0; j++) {
					hgt = Math.min(hgt, height[j]);
					long area = (long) hgt * (j - i + 1);
					if (area > best) {
						best = area;
						rect = new int[] {minX + i, z - hgt + 1, j - i + 1, hgt};
					}
				}
			}
		}
		return rect;
	}

	/** One target section: every chunk of it inside the circle, a mirrored copy of a chunk of the rectangle. */
	private static SectionCodec.Section section(int level, int sx, int sz, int x0, int z0, int w, int h, long r2) throws SectionCodec.BadData {
		int along = SectionCodec.along(level);
		int side = ChunkColumns.side(level);
		short[][] start = new short[along * along][];
		long[][] spans = new long[along * along][];
		List<String> names = new ArrayList<>();
		Map<Integer, Integer> local = new HashMap<>();
		boolean any = false;
		for (int c = 0; c < along * along; c++) {
			int tx = sx * along + c % along;
			int tz = sz * along + c / along;
			if (!inside(tx, tz, r2)) {
				continue;
			}
			int i = Math.floorDiv(tx - x0, w);
			int j = Math.floorDiv(tz - z0, h);
			int lx = Math.floorMod(tx - x0, w);
			int lz = Math.floorMod(tz - z0, h);
			boolean flipX = (i & 1) != 0;
			boolean flipZ = (j & 1) != 0;
			int fx = x0 + (flipX ? w - 1 - lx : lx);
			int fz = z0 + (flipZ ? h - 1 - lz : lz);
			Level l = source.get(key(fx, fz))[level];
			short[] s = new short[side * side + 1];
			long[] out = new long[l.spans.length];
			int at = 0;
			for (int col = 0; col < side * side; col++) {
				int cx = col % side;
				int cz = col / side;
				int from = (flipZ ? side - 1 - cz : cz) * side + (flipX ? side - 1 - cx : cx);
				s[col] = (short) at;
				for (int k = l.start[from]; k < l.start[from + 1]; k++) {
					long span = l.spans[k];
					int state = local.computeIfAbsent(Spans.state(span), g -> {
						names.add(palette.get(g));
						return names.size() - 1;
					});
					out[at++] = withState(span, state);
				}
			}
			s[side * side] = (short) at;
			start[c] = s;
			spans[c] = out;
			any = true;
		}
		return any ? new SectionCodec.Section(level, sx, sz, names.toArray(new String[0]), start, spans) : null;
	}
}
