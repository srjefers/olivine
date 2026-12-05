package io.github.srjefers.olivine.metal;

import io.github.srjefers.olivine.Olivine;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Loads libolivine.dylib.
 *
 * <p>Fabric has no mechanism for native libraries, so the library travels
 * inside the jar and is copied to a folder in the game directory named after
 * its content hash. A new build gets a new folder; an unchanged one is reused.
 */
public final class NativeLibrary {
	private static final String RESOURCE = "/natives/macos-arm64/libolivine.dylib";

	private static boolean tried;
	private static boolean loaded;
	private static String failure = "";

	private NativeLibrary() { }

	/** Loads the library once. Returns false, with a reason in {@link #failure}, when it cannot. */
	public static synchronized boolean load() {
		if (tried) {
			return loaded;
		}
		tried = true;
		String os = System.getProperty("os.name", "").toLowerCase();
		String arch = System.getProperty("os.arch", "");
		if (!os.contains("mac") || !arch.equals("aarch64")) {
			failure = "not macOS on Apple silicon (" + os + ", " + arch + ")";
			return false;
		}
		try (InputStream in = NativeLibrary.class.getResourceAsStream(RESOURCE)) {
			if (in == null) {
				failure = "the jar has no " + RESOURCE;
				return false;
			}
			byte[] bytes = in.readAllBytes();
			String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 16);
			Path dir = FabricLoader.getInstance().getGameDir().resolve("olivine").resolve("natives").resolve(hash);
			Path file = dir.resolve("libolivine.dylib");
			if (!Files.isRegularFile(file) || Files.size(file) != bytes.length) {
				Files.createDirectories(dir);
				Files.write(file, bytes);
			}
			System.load(file.toAbsolutePath().toString());
			loaded = true;
			Olivine.LOG.info("Native library loaded from {}", file);
		} catch (Throwable t) {
			failure = t.toString();
		}
		return loaded;
	}

	public static synchronized String failure() {
		return failure;
	}
}
