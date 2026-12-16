package io.github.srjefers.olivine.bench;

/**
 * The benchmark's camera path: one circle flown at constant speed and height,
 * with the camera turned towards the inside of the circle.
 *
 * <p>The path is a function of the tick count, so every run sees the same
 * places at the same ticks. Positions are the player's feet; the eye is 1.62
 * blocks higher.
 */
public final class Route {
	/** Seed of the test world, as written in the README. */
	public static final long SEED = -4801110353838028514L;

	public static final int TICKS_PER_SECOND = 20;
	/** 20 s that are flown but not measured. */
	public static final int WARMUP_TICKS = 20 * TICKS_PER_SECOND;
	/**
	 * 120 s that are measured, or as many seconds as {@code -Dolivine.bench.seconds} says: the route is flown
	 * round and round for as long, as in the loop of 30 minutes.
	 */
	public static final int MEASURED_TICKS = Math.max(1, Integer.getInteger("olivine.bench.seconds", 120)) * TICKS_PER_SECOND;
	public static final int TOTAL_TICKS = WARMUP_TICKS + MEASURED_TICKS;

	/** One full circle takes 144 s, so a run covers 350 degrees of it. */
	public static final int LOOP_TICKS = 144 * TICKS_PER_SECOND;

	/**
	 * The circle. It goes over forest, hills, a frozen patch and open water;
	 * the ground under it is between y 48 and 122.
	 */
	public static final double CENTER_X = 0.0;
	public static final double CENTER_Z = 0.0;
	public static final double RADIUS = 640.0;
	public static final double FEET_Y = 160.0;
	/**
	 * The camera looks this many degrees inwards from its direction of travel,
	 * so whatever stands at the centre of the circle stays in view.
	 */
	public static final double LOOK_INWARD_DEGREES = 70.0;
	/** Positive is down. */
	public static final float PITCH_DEGREES = 10.0F;

	/** A camera pose: feet position and view angles in the game's convention. */
	public record Pose(double x, double y, double z, float yaw, float pitch) { }

	private Route() { }

	/** The pose at a tick counted from the start of the warm-up. */
	public static Pose at(int tick) {
		double a = 2.0 * Math.PI * tick / LOOP_TICKS;
		double cos = Math.cos(a);
		double sin = Math.sin(a);
		double x = CENTER_X + RADIUS * cos;
		double z = CENTER_Z + RADIUS * sin;
		// Direction of travel, and the direction towards the centre.
		double tx = -sin;
		double tz = cos;
		double ix = -cos;
		double iz = -sin;
		double turn = Math.toRadians(LOOK_INWARD_DEGREES);
		double lx = Math.cos(turn) * tx + Math.sin(turn) * ix;
		double lz = Math.cos(turn) * tz + Math.sin(turn) * iz;
		// The game's yaw: 0 looks towards +Z, 90 towards -X.
		float yaw = (float) Math.toDegrees(Math.atan2(-lx, lz));
		return new Pose(x, FEET_Y, z, yaw, PITCH_DEGREES);
	}

	public static String describe() {
		return "circle cx=" + CENTER_X + " cz=" + CENTER_Z + " r=" + RADIUS + " feetY=" + FEET_Y
			+ " loopTicks=" + LOOP_TICKS + " lookInwardDeg=" + LOOK_INWARD_DEGREES + " pitchDeg=" + PITCH_DEGREES;
	}
}
