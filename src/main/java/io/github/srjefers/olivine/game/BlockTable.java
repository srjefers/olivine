package io.github.srjefers.olivine.game;

import io.github.srjefers.olivine.lod.LevelBuilder;
import io.github.srjefers.olivine.lod.Spans;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

/**
 * What the LOD needs to know about each block state, indexed by the game's
 * number for it: whether it is part of the LOD, and its flat colour.
 *
 * <p>A block is part of the LOD when the game's maps give it a colour and it
 * is either solid or holds a fluid. Plants, torches, glass and the like are
 * left out. A snow layer is too thin to be a block of its own; it colours
 * the block under it instead.
 *
 * <p>The colour is the one the game's maps use. Textures replace it in a
 * later phase.
 */
@SuppressWarnings("deprecation")
public final class BlockTable {
	public static final byte EMPTY = 0;
	public static final byte SOLID = 1;
	/** Not a block of its own, but it gives its colour to the block under it. */
	public static final byte COVER = 2;

	private static volatile BlockTable instance;

	public final byte[] kind;
	/** Red in the lowest byte, then green, then blue: the byte order of the render target. */
	public final int[] color;
	/**
	 * Which part of a tree a block is, as the mark a span of such blocks gets:
	 * Spans.TREE for leaves, Spans.TRUNK for logs, 0 for anything else.
	 * Leaves and logs are the game's block tags of those names.
	 */
	public final long[] treeMark;
	public final int solidStates;

	private BlockTable() {
		int size = Block.BLOCK_STATE_REGISTRY.size();
		this.kind = new byte[size];
		this.color = new int[size];
		this.treeMark = new long[size];
		int solid = 0;
		for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
			int id = Block.BLOCK_STATE_REGISTRY.getId(state);
			if (id < 0 || id >= size) {
				continue;
			}
			MapColor mapColor = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
			if (state.isAir() || mapColor == MapColor.NONE) {
				continue;
			}
			int rgb = mapColor.col;
			this.color[id] = rgb >> 16 & 0xFF | rgb & 0xFF00 | (rgb & 0xFF) << 16;
			// isSolid is the game's own rule of thumb for "this is a block, not a thing on a block".
			// The game marks it as deprecated but still uses it; a rule of our own can replace it with the textures.
			if (state.isSolid() || !state.getFluidState().isEmpty()) {
				this.kind[id] = SOLID;
				if (LevelBuilder.THIN_TREES) {
					this.treeMark[id] = state.is(BlockTags.LEAVES) ? Spans.TREE : state.is(BlockTags.LOGS) ? Spans.TRUNK : 0L;
				}
				solid++;
			} else if (state.getBlock() == Blocks.SNOW) {
				this.kind[id] = COVER;
			}
		}
		this.solidStates = solid;
	}

	/** The table, built on first use. The first call takes a few milliseconds; make it off the render thread. */
	public static BlockTable get() {
		BlockTable table = instance;
		if (table == null) {
			synchronized (BlockTable.class) {
				table = instance;
				if (table == null) {
					table = new BlockTable();
					instance = table;
				}
			}
		}
		return table;
	}
}
