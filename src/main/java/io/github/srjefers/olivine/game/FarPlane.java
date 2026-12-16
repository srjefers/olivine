package io.github.srjefers.olivine.game;

import java.util.function.DoubleSupplier;

/**
 * How far the game's far plane must reach for the LOD to be seen.
 *
 * <p>The game puts its far plane at four times the render distance, or at
 * the cloud range when that is more. The LOD is drawn with the game's own
 * projection, so land beyond that plane would be cut off. While the LOD is
 * drawn, the plane is moved out to where the LOD needs it; otherwise it
 * stays where the game puts it. Depth is reversed and kept as a float, so
 * a plane farther away costs the near terrain no precision worth the name.
 */
public final class FarPlane {
	private static volatile DoubleSupplier needed = () -> 0.0;

	private FarPlane() { }

	/** @param blocks gives the distance the far plane must reach in this frame, or 0 when the game's own will do */
	public static void setNeeded(DoubleSupplier blocks) {
		needed = blocks;
	}

	/** Called by the mixin with the far plane the game chose; returns the one to use. */
	public static float atLeast(float gameFar) {
		return Math.max(gameFar, (float) needed.getAsDouble());
	}
}
