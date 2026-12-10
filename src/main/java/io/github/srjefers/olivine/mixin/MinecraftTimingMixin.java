package io.github.srjefers.olivine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuSurface;
import io.github.srjefers.olivine.game.FrameHooks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Benchmark only: applied when the benchmark records frames, and in no other
 * run. Times the game's three blocking calls of a frame: getting the next
 * window image, the submit, and the present. Nothing here changes what the
 * game does.
 */
@Mixin(Minecraft.class)
abstract class MinecraftTimingMixin {
	@WrapOperation(
		method = "renderFrame(Z)V",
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
		method = "renderFrame(Z)V",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V")
	)
	private void olivine$timeSubmit(CommandEncoder encoder, Operation<Void> original) {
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
		method = "renderFrame(Z)V",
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
