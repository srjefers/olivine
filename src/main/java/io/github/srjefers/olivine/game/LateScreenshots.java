package io.github.srjefers.olivine.game;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.srjefers.olivine.Olivine;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;

/**
 * Keeps the game's screenshots whole while Olivine draws ahead of the game.
 *
 * <p>Olivine's Metal pass runs before everything the game records for the
 * same frame. A copy of the main target that the game records before its main
 * pass, as the screenshot key does, would therefore read the cleared target
 * with only the LOD in it. Such a copy is put off until the frame is fully
 * recorded, where it reads the finished picture. A copy asked for after the
 * main pass, as the world icon is, already reads the right thing and is left
 * alone.
 *
 * <p>Render thread only.
 */
public final class LateScreenshots {
	private static final List<Runnable> pending = new ArrayList<>();
	private static boolean drawsAhead;
	private static boolean mainPassStarted;
	private static boolean running;

	private LateScreenshots() { }

	/** Says whether a renderer that draws ahead of the game's main pass is in use. */
	public static void setDrawsAhead(boolean value) {
		drawsAhead = value;
	}

	/** The game is about to create this frame's main pass. */
	static void mainPassStarted() {
		mainPassStarted = true;
	}

	/**
	 * Called at the start of the game's screenshot function.
	 *
	 * @param copy calls that same function again with the same arguments
	 * @return true when the copy was put off, so the game must not make it now
	 */
	public static boolean putOff(RenderTarget target, Runnable copy) {
		if (!drawsAhead || running || mainPassStarted || !RenderSystem.isOnRenderThread()) {
			return false;
		}
		if (target != Minecraft.getInstance().gameRenderer.mainRenderTarget()) {
			return false;
		}
		pending.add(copy);
		return true;
	}

	/** The frame is fully recorded and about to be submitted: make the copies that were put off. */
	static void beforeSubmit() {
		mainPassStarted = false;
		if (pending.isEmpty()) {
			return;
		}
		running = true;
		try {
			for (Runnable copy : pending) {
				try {
					copy.run();
				} catch (RuntimeException e) {
					Olivine.LOG.warn("A screenshot could not be taken", e);
				}
			}
		} finally {
			pending.clear();
			running = false;
		}
	}
}
