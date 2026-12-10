package io.github.srjefers.olivine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuSurface;
import io.github.srjefers.olivine.game.FrameHooks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Frame boundaries. Nothing here changes what the game does: one hook runs
 * right before the frame is submitted, one marks the end of a frame, and
 * three time the game's blocking calls for the benchmark.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	/** The game measures its own frame time right before this call; so do we. */
	@Inject(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;logFrameDuration(J)V")
	)
	private void olivine$frameEnd(boolean advanceGameTime, CallbackInfo ci) {
		FrameHooks.frameEnd();
	}

	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V")
	)
	private void olivine$timeAcquire(GpuSurface surface, Operation<Void> original) {
		if (!FrameHooks.timing()) {
			original.call(surface);
			return;
		}
		long start = System.nanoTime();
		try {
			original.call(surface);
		} finally {
			FrameHooks.acquireNs += System.nanoTime() - start;
		}
	}

	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V")
	)
	private void olivine$timeSubmit(CommandEncoder encoder, Operation<Void> original) {
		FrameHooks.beforeSubmit();
		if (!FrameHooks.timing()) {
			original.call(encoder);
			return;
		}
		long start = System.nanoTime();
		try {
			original.call(encoder);
		} finally {
			FrameHooks.submitNs += System.nanoTime() - start;
		}
	}

	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V")
	)
	private void olivine$timePresent(GpuSurface surface, Operation<Void> original) {
		if (!FrameHooks.timing()) {
			original.call(surface);
			return;
		}
		long start = System.nanoTime();
		try {
			original.call(surface);
		} finally {
			FrameHooks.presentNs += System.nanoTime() - start;
		}
	}
}
