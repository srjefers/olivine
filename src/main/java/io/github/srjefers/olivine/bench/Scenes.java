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
			case "far" -> far();
			case "nether" -> nether();
			case "strip" -> strip();
			case "stripzoom" -> stripZoom();
			case "leave" -> leave();
			case "still" -> still();
			case "restart" -> restart();
			case "join" -> join();
			case "horizon" -> horizon();
			case "look" -> look();
			case "change" -> change();
			case "hops" -> hops();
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
	 * What reads the game's far plane besides the camera: the hand's
	 * projection and the wall of the world border. The hand is drawn for a
	 * player who is not a spectator and has the HUD on, so the player goes to
	 * creative mode, is handed a tool, and the HUD is shown for that one
	 * picture. The border is then drawn in to 20 blocks east of the camera;
	 * its wall shows only from that near. One picture looks along the wall
	 * at the land behind it, and one up it.
	 */
	private static List<BenchDriver.Stop> far() {
		List<BenchDriver.Stop> stops = walk();
		Route.Pose along = new Route.Pose(640.0, 160.0, 0.0, 25.0F, 10.0F);
		stops.add(new BenchDriver.Stop("hands", along, false,
			"gamemode creative @a", "item replace entity @a weapon.mainhand with minecraft:diamond_pickaxe"));
		stops.add(new BenchDriver.Stop("far-hand", along, true).withHud());
		stops.add(new BenchDriver.Stop("border", along, false, "worldborder center 0 0", "worldborder set 1320"));
		stops.add(new BenchDriver.Stop("far-border", new Route.Pose(640.0, 160.0, 0.0, -20.0F, 10.0F), true));
		stops.add(new BenchDriver.Stop("far-border-up", new Route.Pose(640.0, 160.0, 0.0, -90.0F, -80.0F), true));
		return stops;
	}

	/**
	 * The Nether, which the LOD does not cover. The first picture is taken
	 * in the Overworld, where the LOD is drawn and the far plane is moved
	 * out; the log of the second shows where the far plane is once it is
	 * not.
	 */
	private static List<BenchDriver.Stop> nether() {
		return List.of(
			new BenchDriver.Stop("overworld", Route.at(0), true),
			new BenchDriver.Stop("to-the-nether", Route.at(0), false,
				"execute in minecraft:the_nether run tp @a 80.5 100 0.5"),
			new BenchDriver.Stop("nether", new Route.Pose(80.5, 100.0, 0.5, 0.0F, 10.0F), true));
	}

	/**
	 * Leaving the world and coming back to it. The LOD is looked at from the
	 * route's start, the world is left for the title screen, where the log
	 * has the Metal memory once a second, and the same world is opened again
	 * and looked at from the same place. With the lap before the stops, the
	 * LOD holds the land of the whole route when the world is left.
	 */
	private static List<BenchDriver.Stop> leave() {
		return List.of(
			new BenchDriver.Stop("before", Route.at(0), true),
			BenchDriver.Stop.leaving("leave", Route.at(0)),
			new BenchDriver.Stop("after", Route.at(0), true));
	}

	/**
	 * One picture where the route starts. Played once after the lap with an
	 * empty store, and again in a new game without the lap and with the files
	 * the first play left, it shows the land kept on disk across a restart.
	 */
	private static List<BenchDriver.Stop> restart() {
		return List.of(new BenchDriver.Stop("view", Route.at(0), true));
	}

	/**
	 * Joining and nothing else: without the lap, the camera stands where the route starts for 32 s once the chunks
	 * there have settled, and the play ends. The log's lines on the first 30 s in the world give each late frame of
	 * that time, and played with the LOD and without it, they say what joining costs.
	 */
	private static List<BenchDriver.Stop> join() {
		return List.of(BenchDriver.Stop.standing("stand", Route.at(0), 32));
	}

	/**
	 * For a store that holds a whole horizon, as bench/FillHorizon.java makes one: the view where the route starts,
	 * joined without the lap; the same place looking west, where land lies out to the end of the LOD, through the
	 * spyglass and without it; then a minute standing there.
	 */
	private static List<BenchDriver.Stop> horizon() {
		Route.Pose west = new Route.Pose(640.0, 160.0, 0.0, 90.0F, 2.0F);
		return List.of(
			new BenchDriver.Stop("view", Route.at(0), true),
			new BenchDriver.Stop("west", west, true),
			new BenchDriver.Stop("hands", west, false,
				"gamemode creative @a", "item replace entity @a weapon.mainhand with minecraft:spyglass"),
			new BenchDriver.Stop("zoom-west", west, true, true),
			new BenchDriver.Stop("west-again", west, true),
			BenchDriver.Stop.standing("still", west, 60),
			new BenchDriver.Stop("after", west, true));
	}

	/**
	 * A picture at the route's start, two minutes standing there, and the
	 * same picture again. With a small VRAM cap the counts written while the
	 * camera stands show whether meshes are dropped and asked for again
	 * without end. Played after the lap, so the whole route is held.
	 */
	private static List<BenchDriver.Stop> still() {
		// Where the route starts, or with -Dolivine.bench.stillTick=n where the lap's camera is at tick n of it.
		Route.Pose pose = Route.at(Integer.getInteger("olivine.bench.stillTick", 0));
		return List.of(
			new BenchDriver.Stop("view", pose, true),
			BenchDriver.Stop.standing("still", pose, 120),
			new BenchDriver.Stop("after", pose, true));
	}

	/**
	 * One picture from where {@code -Dolivine.bench.pose=x,y,z,yaw,pitch} says, joined without the lap; with
	 * {@code -Dolivine.bench.poseLeave=true} the world is left and entered again first, and pictured again.
	 */
	private static List<BenchDriver.Stop> look() {
		String[] p = System.getProperty("olivine.bench.pose", "640,160,0,90,10").split(",");
		Route.Pose pose = new Route.Pose(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
			Float.parseFloat(p[3]), Float.parseFloat(p[4]));
		List<BenchDriver.Stop> stops = new ArrayList<>();
		stops.add(new BenchDriver.Stop("view", pose, true));
		if (Boolean.getBoolean("olivine.bench.poseLeave")) {
			stops.add(BenchDriver.Stop.leaving("leave", pose));
			stops.add(new BenchDriver.Stop("again", pose, true));
		}
		return stops;
	}

	/**
	 * Each change of world a player makes, from where the route starts: to the End and back, to the Nether and
	 * back, and out to the title and in again, with a picture after each once everything is drawn. The log counts
	 * the frames of each change, from its stop until the next or for 30 s.
	 */
	private static List<BenchDriver.Stop> change() {
		Route.Pose start = Route.at(0);
		Route.Pose nether = new Route.Pose(80.5, 100.0, 0.5, 0.0F, 10.0F);
		return List.of(
			new BenchDriver.Stop("before", start, true),
			new BenchDriver.Stop("to-the-end", start, false, "execute in minecraft:the_end run tp @a 640.5 160 0.5"),
			new BenchDriver.Stop("end", new Route.Pose(640.5, 160.0, 0.5, 90.0F, 10.0F), true),
			new BenchDriver.Stop("from-the-end", new Route.Pose(640.5, 160.0, 0.5, 90.0F, 10.0F), false,
				"execute in minecraft:overworld run tp @a 640.5 160 0.5"),
			new BenchDriver.Stop("back-from-the-end", start, true),
			new BenchDriver.Stop("to-the-nether", start, false, "execute in minecraft:the_nether run tp @a 80.5 100 0.5"),
			new BenchDriver.Stop("nether", nether, true),
			new BenchDriver.Stop("from-the-nether", nether, false, "execute in minecraft:overworld run tp @a 640.5 160 0.5"),
			new BenchDriver.Stop("back-from-the-nether", start, true),
			BenchDriver.Stop.leaving("leave", start),
			new BenchDriver.Stop("after", start, true));
	}

	/**
	 * Changes of world in the middle of the LOD's work: right after joining, while a whole horizon is read, to
	 * the End and back; then three changes run in one tick; then the same world left and entered again at once.
	 * The last picture is taken once everything is drawn again, and the log has the counts.
	 */
	private static List<BenchDriver.Stop> hops() {
		Route.Pose start = Route.at(0);
		return List.of(
			new BenchDriver.Stop("hop-1", start, false, false, false, true, false, 0,
				"execute in minecraft:the_end run tp @a 640.5 160 0.5", "execute in minecraft:overworld run tp @a 640.5 160 0.5"),
			new BenchDriver.Stop("hop-2", start, false, false, false, true, false, 0,
				"execute in minecraft:the_end run tp @a 640.5 160 0.5", "execute in minecraft:overworld run tp @a 640.5 160 0.5",
				"execute in minecraft:the_end run tp @a 640.5 160 0.5", "execute in minecraft:overworld run tp @a 640.5 160 0.5"),
			BenchDriver.Stop.leaving("leave", start),
			new BenchDriver.Stop("after", start, true));
	}

	/** The strip ends this far east. The land ends at about x 4,740, and the sea beyond it is walked for a little. */
	private static final int STRIP_END = 4864;

	/**
	 * A strip of land some 4,200 blocks long and 370 to 480 wide, due east
	 * of the route's start, so that there is land out to where the LOD
	 * ends. From the start: a spruce wood, a frozen sea with ice spikes, a
	 * snowy rise with trees between 1,000 and 1,600 blocks, more ice, and
	 * green hills of 100 to 180 blocks between 3,200 and 3,900. The stops
	 * are 192 blocks apart and are only passed through. `bench/bench.sh
	 * extend -Polivine.bench.scene=strip` generates its chunks in the
	 * archived world, once.
	 */
	private static List<BenchDriver.Stop> stripWalk() {
		List<BenchDriver.Stop> stops = new ArrayList<>();
		for (int x = 640; x <= STRIP_END; x += 192) {
			stops.add(BenchDriver.Stop.passing("strip-" + x, new Route.Pose(x, 160.0, 0.0, -90.0F, 10.0F)));
		}
		return stops;
	}

	/**
	 * The strip, looked at from four places, all under the clouds. The walk
	 * ends in the east, so the first picture is taken there, from over the
	 * hills and back along the strip. The next two look west from over the
	 * ice: from 1,300 to 1,900 blocks short of the wood on the snowy rise,
	 * and from 550 to 1,150 short of it. The other three look east from
	 * where the walk began: from the route's height, from just under the
	 * clouds and from 30 blocks over the ground.
	 */
	private static List<BenchDriver.Stop> strip() {
		List<BenchDriver.Stop> stops = stripWalk();
		stops.add(new BenchDriver.Stop("strip-west", new Route.Pose(4416.5, 185.0, 0.5, 90.0F, 6.0F), true));
		stops.add(new BenchDriver.Stop("strip-far", new Route.Pose(3456.5, 170.0, 0.5, 90.0F, 4.0F), true));
		stops.add(new BenchDriver.Stop("strip-mid", new Route.Pose(2752.5, 160.0, 0.5, 90.0F, 5.0F), true));
		stops.add(new BenchDriver.Stop("strip-along", new Route.Pose(640.0, 160.0, 0.0, -90.0F, 6.0F), true));
		stops.add(new BenchDriver.Stop("strip-high", new Route.Pose(640.0, 185.0, 0.0, -90.0F, 5.0F), true));
		stops.add(new BenchDriver.Stop("strip-low", new Route.Pose(640.0, 100.0, 0.0, -90.0F, 1.0F), true));
		return stops;
	}

	/**
	 * The strip through a spyglass, from where its walk began: first the
	 * hills at its far end, then the snowy rise, then the same view as the
	 * first without the spyglass.
	 */
	private static List<BenchDriver.Stop> stripZoom() {
		List<BenchDriver.Stop> stops = stripWalk();
		Route.Pose hills = new Route.Pose(640.0, 160.0, 0.0, -90.0F, 1.0F);
		stops.add(new BenchDriver.Stop("hands", hills, false,
			"gamemode creative @a", "item replace entity @a weapon.mainhand with minecraft:spyglass"));
		stops.add(new BenchDriver.Stop("stripzoom-hills", hills, true, true));
		stops.add(new BenchDriver.Stop("stripzoom-rise", new Route.Pose(640.0, 160.0, 0.0, -90.0F, 4.0F), true, true));
		stops.add(new BenchDriver.Stop("stripzoom-none", hills, true));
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
