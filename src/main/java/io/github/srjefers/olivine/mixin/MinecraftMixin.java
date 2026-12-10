package io.github.srjefers.olivine.mixin;

import io.github.srjefers.olivine.game.FrameHooks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Frame boundaries. Nothing here changes what the game does: one hook runs
 * right before the frame is submitted, and one marks the end of a frame.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	/** The frame is fully recorded; the game submits it next. */
	@Inject(
		method = "renderFrame(Z)V",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V")
	)
	private void olivine$beforeSubmit(boolean advanceGameTime, CallbackInfo ci) {
		FrameHooks.beforeSubmit();
	}

	/** The game measures its own frame time right before this call; so do we. */
	@Inject(
		method = "renderFrame(Z)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;logFrameDuration(J)V")
	)
	private void olivine$frameEnd(boolean advanceGameTime, CallbackInfo ci) {
		FrameHooks.frameEnd();
	}
}
