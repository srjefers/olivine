package io.github.srjefers.olivine.game;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * A copy of what the LOD needs from one loaded chunk: the block states and
 * biomes of every section that is not all air, and the light around them.
 *
 * <p>The copy is made on the main thread, which is the only thread that may
 * read a live chunk. It copies arrays and looks at no block, so a worker can
 * do the rest.
 */
public final class ChunkSnapshot {
	public final int chunkX;
	public final int chunkZ;
	/** One entry per chunk section from the bottom up; null where the section is all air. */
	public final PalettedContainer<BlockState>[] states;
	/**
	 * The biomes of the same sections. Nothing reads them yet: grass, leaves
	 * and water take their tint from the biome, which comes with the textures.
	 * They are copied already so that the capture costs what it will cost.
	 */
	public final PalettedContainer<Holder<Biome>>[] biomes;
	/** How many light sections lie under the first chunk section; the game keeps one extra at each end. */
	public final int lightSectionsBelow;
	/** Sky light per light section, null where the game stores none; the whole array is null in a dimension without sky light. */
	public final DataLayer[] sky;
	/** Block light per light section, null where the game stores none. */
	public final DataLayer[] block;
	/** False when the chunk's light had not arrived when the copy was made, or no light data was found. */
	public final boolean lit;
	/** The world this chunk belongs to, as counted by the LOD; work for an older world is thrown away. */
	public final long generation;

	private ChunkSnapshot(int chunkX, int chunkZ, PalettedContainer<BlockState>[] states, PalettedContainer<Holder<Biome>>[] biomes,
		int lightSectionsBelow, DataLayer[] sky, DataLayer[] block, boolean lit, long generation) {
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.states = states;
		this.biomes = biomes;
		this.lightSectionsBelow = lightSectionsBelow;
		this.sky = sky;
		this.block = block;
		this.lit = lit;
		this.generation = generation;
	}

	/**
	 * Main thread only.
	 *
	 * @param lit whether to copy the chunk's light. In a dimension with sky
	 *     light, a chunk with blocks whose copy finds no sky light data at all
	 *     counts as not lit: ground always casts a shadow somewhere.
	 */
	@SuppressWarnings("unchecked")
	public static ChunkSnapshot take(ClientLevel level, LevelChunk chunk, boolean lit, long generation) {
		LevelChunkSection[] sections = chunk.getSections();
		PalettedContainer<BlockState>[] states = new PalettedContainer[sections.length];
		PalettedContainer<Holder<Biome>>[] biomes = new PalettedContainer[sections.length];
		int lowest = -1;
		int highest = -1;
		for (int i = 0; i < sections.length; i++) {
			LevelChunkSection section = sections[i];
			if (section != null && !section.hasOnlyAir()) {
				states[i] = section.getStates().copy();
				biomes[i] = section.getBiomes().copy();
				if (lowest < 0) {
					lowest = i;
				}
				highest = i;
			}
		}

		LevelLightEngine engine = level.getLightEngine();
		int minLightSection = engine.getMinLightSection();
		int lightSections = engine.getLightSectionCount();
		int below = level.getMinSectionY() - minLightSection;
		DataLayer[] sky = level.dimensionType().hasSkyLight() ? new DataLayer[lightSections] : null;
		DataLayer[] block = new DataLayer[lightSections];
		if (lit && lowest >= 0) {
			LayerLightEventListener skyLight = engine.getLayerListener(LightLayer.SKY);
			LayerLightEventListener blockLight = engine.getLayerListener(LightLayer.BLOCK);
			ChunkPos pos = chunk.getPos();
			// Light is read in and right above blocks, so only those sections are copied.
			int first = Math.max(0, lowest + below);
			int last = Math.min(lightSections - 1, highest + below + 1);
			for (int i = first; i <= last; i++) {
				SectionPos sectionPos = SectionPos.of(pos, minLightSection + i);
				if (sky != null) {
					DataLayer layer = skyLight.getDataLayerData(sectionPos);
					sky[i] = layer == null ? null : layer.copy();
				}
				DataLayer layer = blockLight.getDataLayerData(sectionPos);
				block[i] = layer == null ? null : layer.copy();
			}
		}
		boolean gotLight = lit;
		if (lit && sky != null && lowest >= 0) {
			gotLight = false;
			for (DataLayer layer : sky) {
				if (layer != null) {
					gotLight = true;
					break;
				}
			}
		}
		return new ChunkSnapshot(chunk.getPos().x(), chunk.getPos().z(), states, biomes, below, sky, block, gotLight, generation);
	}
}
