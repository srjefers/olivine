package io.github.srjefers.olivine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanQueue;
import io.github.srjefers.olivine.game.FrameHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Benchmark only. Splits the time of the game's submit in two: handing the
 * frame's commands to the driver, where MoltenVK turns them into Metal
 * commands, and waiting for an earlier frame to finish on the GPU. Nothing
 * here changes what the game does.
 */
@Mixin(VulkanCommandEncoder.class)
abstract class VulkanCommandEncoderMixin {
	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanQueue$Submission;close()V")
	)
	private void olivine$timeQueueSubmit(VulkanQueue.Submission submission, Operation<Void> original) {
		if (!FrameHooks.timing()) {
			original.call(submission);
			return;
		}
		long start = System.nanoTime();
		try {
			original.call(submission);
		} finally {
			FrameHooks.queueSubmitNs += System.nanoTime() - start;
		}
	}

	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;awaitSubmitCompletion(JJ)Z")
	)
	private boolean olivine$timeAwait(VulkanCommandEncoder encoder, long submitIndex, long timeoutNs, Operation<Boolean> original) {
		if (!FrameHooks.timing()) {
			return original.call(encoder, submitIndex, timeoutNs);
		}
		long start = System.nanoTime();
		try {
			return original.call(encoder, submitIndex, timeoutNs);
		} finally {
			FrameHooks.awaitNs += System.nanoTime() - start;
		}
	}
}
