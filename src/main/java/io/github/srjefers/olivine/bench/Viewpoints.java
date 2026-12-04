package io.github.srjefers.olivine.bench;

/**
 * The four fixed viewpoints used for screenshots. Each one puts something the
 * game draws between the camera and the centre of the route, where the test
 * mesh stands.
 */
final class Viewpoints {
	/** "name,x,y,z,yaw,pitch" separated by ';'. Positions are the player's feet. */
	static final String SPEC =
		// On the ground in a spruce forest, a hill to the left: trunks and leaves in front.
		"terrain,544.5,64,-159.5,73.7,-8;"
		// Under water, looking up through the surface.
		+ "water,592.5,55,160.5,105.2,-15;"
		// On the route, looking at the centre under and through the cloud layer.
		+ "clouds,-640,160,0,-90,-8;"
		// Above a forest, three animals nine blocks ahead.
		+ "entities,0.5,130,420.5,180,-5";

	/** The viewpoint whose animals GENERATE puts in the world. */
	static final String ENTITIES_VIEWPOINT = "entities";

	/**
	 * Run once by GENERATE at the entities viewpoint. Mobs without AI do not
	 * move or fall, so they stay where they are put. They are more than 200
	 * blocks from the route and never load during a measured flight.
	 */
	static final String[] ENTITY_COMMANDS = {
		"summon minecraft:cow -3.5 129.5 411.5 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[0f,0f]}",
		"summon minecraft:iron_golem 0.5 129.5 411.5 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[0f,0f]}",
		"summon minecraft:sheep 4.5 129.5 411.5 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[0f,0f]}",
	};

	private Viewpoints() { }
}
