package io.github.srjefers.olivine.bench;

import java.util.ArrayList;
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
			case "levels" -> levels();
			case "zoom" -> zoom();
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
	 * A third of the benchmark's route, to see the levels of the LOD one
	 * behind the other. The stops walk the circle from its start, 134 blocks
	 * at a time, until the land is as far from the start as the game's far
	 * plane, so the LOD has all of it. The shots then look along that land
	 * from where the walk began.
	 */
	private static List<BenchDriver.Stop> levels() {
		List<BenchDriver.Stop> stops = walk();
		// From the route's own height, along the land that was walked.
		stops.add(new BenchDriver.Stop("levels-along", new Route.Pose(640.0, 160.0, 0.0, 25.0F, 10.0F), true));
		// From higher up, looking down on it.
		stops.add(new BenchDriver.Stop("levels-high", new Route.Pose(640.0, 300.0, 0.0, 27.0F, 22.0F), true));
		// From 30 blocks over the ground, which is 69 high here, with the land's outline against the sky.
		stops.add(new BenchDriver.Stop("levels-low", new Route.Pose(640.0, 100.0, 0.0, 25.0F, 2.0F), true));
		return stops;
	}

	/** The walk of the scene levels: a third of the route, so that the LOD has the land along it. */
	private static List<BenchDriver.Stop> walk() {
		List<BenchDriver.Stop> stops = new ArrayList<>();
		for (int degrees = 0; degrees <= 108; degrees += 12) {
			stops.add(new BenchDriver.Stop("walk-" + degrees, Route.at(degrees * Route.LOOP_TICKS / 360), false));
		}
		return stops;
	}

	/**
	 * The land of the scene levels, looked at through a spyglass, which
	 * shows it about eleven times larger. A spectator cannot use an item,
	 * so the player goes to creative mode first and is handed one. The first
	 * shot looks at land 450 to 1,000 blocks away and the second at land
	 * from 570 blocks to the edge of what was walked; one more is taken from
	 * the same place without the spyglass.
	 */
	private static List<BenchDriver.Stop> zoom() {
		List<BenchDriver.Stop> stops = walk();
		Route.Pose near = new Route.Pose(640.0, 160.0, 0.0, 25.0F, 8.0F);
		stops.add(new BenchDriver.Stop("hands", near, false,
			"gamemode creative @a", "item replace entity @a weapon.mainhand with minecraft:spyglass"));
		stops.add(new BenchDriver.Stop("zoom-near", near, true, true));
		stops.add(new BenchDriver.Stop("zoom-far", new Route.Pose(640.0, 160.0, 0.0, 25.0F, 6.0F), true, true));
		stops.add(new BenchDriver.Stop("zoom-none", near, true));
		return stops;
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
