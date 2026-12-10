package io.github.srjefers.olivine.game;

import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Vector4fc;

/**
 * The point of the frame where Olivine draws: right before the game creates
 * the level's main render pass.
 *
 * <p>One drawer at most is registered. It may draw into the main colour and
 * depth textures with Metal; when it has, the game's pass loads them instead
 * of clearing. Render thread only.
 */
public final class MainPass {
	public interface Drawer {
		/**
		 * @return true when a Metal pass has cleared and drawn into both
		 *     textures, so the game's pass must load them instead of clearing
		 */
		boolean beforeMainPass(LevelRenderState state, GpuTexture color, GpuTexture depth, Vector4fc clearColor);
	}

	private static volatile Drawer drawer;
	private static boolean askedThisFrame;

	private MainPass() { }

	public static void setDrawer(Drawer d) {
		drawer = d;
	}

	/** Called by the mixin with the textures the main pass draws into and the colour it would clear them to. */
	public static boolean before(LevelRenderState state, GpuTexture color, GpuTexture depth, Vector4fc clearColor) {
		LateScreenshots.mainPassStarted();
		Drawer d = drawer;
		// A Metal pass runs ahead of the whole frame, so only the first level drawn in a frame can have one.
		if (d == null || askedThisFrame) {
			return false;
		}
		askedThisFrame = true;
		return d.beforeMainPass(state, color, depth, clearColor);
	}

	static void beforeSubmit() {
		askedThisFrame = false;
	}
}
