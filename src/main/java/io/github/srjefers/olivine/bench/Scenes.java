package io.github.srjefers.olivine.bench;

import java.util.List;

/**
 * Scenes for screenshots of things the benchmark's world does not have by
 * itself. A scene is a list of stops like the fixed viewpoints, but a stop
 * may also run commands on the server once its chunks are there.
 *
 * <p>The LOD takes a chunk when the client loads it and does not look at it
 * again while it stays loaded. So a scene that builds something leaves the
 * place and comes back before it steps away to look at it.
 */
final class Scenes {
	private Scenes() { }

	static List<BenchDriver.Stop> stops(String scene) {
		return switch (scene) {
			case "platforms" -> platforms();
			case "end" -> end();
			default -> List.of();
		};
	}

	/**
	 * Two platforms of 64 x 64 blocks over flat land beside the route, where
	 * the ground is 63 to 70 high. No sky light reaches the ground under the
	 * middle of a platform that wide. One is some 95 blocks above the ground,
	 * more than the cave limit, and is drawn floating. The other is some 45
	 * above it, less than the limit, and keeps a solid base under its middle.
	 */
	private static List<BenchDriver.Stop> platforms() {
		Route.Pose site = new Route.Pose(208.5, 200.0, -560.5, 0.0F, 60.0F);
		return List.of(
			new BenchDriver.Stop("site", site, false,
				"fill 176 160 -648 239 160 -585 minecraft:oak_planks",
				"fill 176 110 -542 239 110 -479 minecraft:oak_planks"),
			new BenchDriver.Stop("away", Route.at(0), false),
			new BenchDriver.Stop("site-again", site, false),
			// From over the water to the east, below both platforms.
			new BenchDriver.Stop("platforms-east", new Route.Pose(470.5, 90.0, -640.5, 75.0F, -8.0F), true),
			// From just over the water, looking up at the high one.
			new BenchDriver.Stop("platforms-low", new Route.Pose(448.5, 66.0, -664.5, 79.0F, -14.0F), true));
	}

	/**
	 * The End's main island, which floats over nothing. The first stop only
	 * takes the player to the End; the island is then visited once and looked
	 * at from beyond the render distance.
	 */
	private static List<BenchDriver.Stop> end() {
		return List.of(
			new BenchDriver.Stop("to-the-end", Route.at(0), false,
				"execute in minecraft:the_end run tp @a 640.5 160 0.5"),
			new BenchDriver.Stop("island", new Route.Pose(0.5, 120.0, 0.5, 0.0F, 60.0F), false),
			// Level with the island's top, from the west.
			new BenchDriver.Stop("end-side", new Route.Pose(-430.5, 66.0, 0.5, -90.0F, 2.0F), true),
			// From under it, looking up at its underside.
			new BenchDriver.Stop("end-below", new Route.Pose(-340.5, 6.0, 0.5, -90.0F, -12.0F), true));
	}
}
