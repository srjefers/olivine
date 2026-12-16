package io.github.srjefers.olivine.bench;

/**
 * Settings of the development benchmark driver, read from system properties.
 *
 * <p>The driver is off unless {@code olivine.bench.mode} is set. It is a
 * development tool; players never see it.
 */
public final class BenchConfig {
	public enum Mode {
		/** Driver off. */
		NONE,
		/** Write the benchmark's game options and quit. */
		PREPARE,
		/** Create the test world and generate the chunks the route needs. */
		GENERATE,
		/** Fly the route and record every frame. */
		RUN,
		/** Take one screenshot at each fixed viewpoint. */
		SHOTS
	}

	public static final Mode MODE = parseMode(System.getProperty("olivine.bench.mode", "none"));
	/** A label written to the CSV, such as "baseline" or "route1". */
	public static final String VARIANT = System.getProperty("olivine.bench.variant", "baseline");
	/** Folder name of the test world under saves/. */
	public static final String WORLD = System.getProperty("olivine.bench.world", "olivine-bench");
	/** Where RUN writes its CSV, relative to the game directory. */
	public static final String OUT = System.getProperty("olivine.bench.out", "bench/results/run.csv");
	/** Extra camera poses, "name,x,y,z,yaw,pitch" separated by ';'. Empty means the fixed viewpoints. */
	public static final String POSES = System.getProperty("olivine.bench.poses", "");
	/** In SHOTS, play this scene of {@link Scenes} instead of standing at the fixed viewpoints. */
	public static final String SCENE = System.getProperty("olivine.bench.scene", "");
	/** In GENERATE, skip the route and only visit the poses. Used while choosing the route. */
	public static final boolean SKIP_ROUTE = Boolean.getBoolean("olivine.bench.skipRoute");
	/**
	 * In GENERATE, open the existing world and only visit the poses, so a
	 * viewpoint can be added without generating the route again. With a
	 * scene named, the stops of the scene are visited instead.
	 */
	public static final boolean EXTEND = Boolean.getBoolean("olivine.bench.extend");
	/**
	 * In SHOTS, record the screenshot's copy during the tick, before the frame's
	 * level is drawn, as the game's screenshot key does. The default copies at
	 * the end of the frame.
	 */
	public static final boolean EARLY_SHOTS = Boolean.getBoolean("olivine.bench.earlyShots");
	/**
	 * In RUN, fly one lap of the route before the measured flight, so that
	 * what the flight looks at has been visited once. Without it a run never
	 * sees land it has left, and the LOD has nothing to draw. In SHOTS the
	 * same lap comes before the first stop, so that the pictures have the
	 * land of the whole route behind them.
	 */
	public static final boolean PRELAP = Boolean.getBoolean("olivine.bench.prelap");
	/**
	 * During that lap, take a picture of up to this many frames in which the LOD looks at a border between two
	 * levels from the coarser side, to search them for holes. Land is new in the lap, so a mesh can be late there.
	 */
	public static final int LAP_SHOTS = Integer.getInteger("olivine.bench.lapShots", 0);
	/**
	 * During that lap, also take a picture at each of these ticks of it, borders or not, to see the same frame with
	 * other settings: {@code -Dolivine.bench.lapShotTicks=212,480}, in rising order.
	 */
	public static final int[] LAP_SHOT_TICKS = ticks(System.getProperty("olivine.bench.lapShotTicks", ""));
	/** The render distance the driver sets. The benchmark's is 12; other values are for trying out changes to it. */
	public static final int RENDER_DISTANCE = Integer.getInteger("olivine.bench.renderDistance", 12);
	/** In SHOTS, stand at this many points spread evenly over the route instead of at the fixed viewpoints. */
	public static final int ROUTE_POSES = Integer.getInteger("olivine.bench.routePoses", 0);
	/**
	 * Improved Transparency, which the benchmark has off, and Improved Fog, which it has on. They are for
	 * photographing the other setting. The driver only plays with the options it finds written, so a play with
	 * either changed comes after a PREPARE with the same change, and a plain PREPARE puts them back.
	 */
	public static final boolean IMPROVED_TRANSPARENCY = Boolean.getBoolean("olivine.bench.improvedTransparency");
	public static final boolean IMPROVED_FOG = !"false".equalsIgnoreCase(System.getProperty("olivine.bench.improvedFog", "true"));
	/**
	 * Frames a run can record, GPU times included: 400,000, or more when {@code olivine.bench.seconds} asks for a
	 * flight long enough to need them at 150 frames a second.
	 */
	public static final int FRAME_CAPACITY =
		(int) Math.max(400_000L, (Math.max(1L, Integer.getInteger("olivine.bench.seconds", 120)) + 60L) * 150L);

	private BenchConfig() { }

	private static Mode parseMode(String s) {
		return switch (s.toLowerCase()) {
			case "prepare" -> Mode.PREPARE;
			case "generate" -> Mode.GENERATE;
			case "run" -> Mode.RUN;
			case "shots" -> Mode.SHOTS;
			default -> Mode.NONE;
		};
	}

	private static int[] ticks(String list) {
		if (list.isBlank()) {
			return new int[0];
		}
		String[] parts = list.split(",");
		int[] ticks = new int[parts.length];
		for (int i = 0; i < parts.length; i++) {
			ticks[i] = Integer.parseInt(parts[i].trim());
		}
		return ticks;
	}
}
