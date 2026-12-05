package io.github.srjefers.olivine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.srjefers.olivine.experiment.Experiment;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The one place where Olivine changes what the game draws: the creation of
 * the level's main render pass.
 *
 * <p>Right before the game opens that pass, Olivine may draw its own pass
 * into the same colour and depth textures with Metal. When it has, the game's
 * pass must keep what is there, so its two clear values are taken away and it
 * loads instead. When Olivine drew nothing, the call goes through unchanged.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	private LevelRenderState levelRenderState;

	@WrapOperation(
		method = "lambda$addMainPass$0",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Ljava/util/Optional;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/renderpearl/api/commands/RenderPass;"
		)
	)
	private RenderPass olivine$mainPass(
		CommandEncoder encoder, Supplier<String> label, RenderPassLayout layout, GpuTextureView color, Optional<Vector4fc> clearColor,
		GpuTextureView depth, OptionalDouble clearDepth, Operation<RenderPass> original) {
		if (clearColor.isPresent() && depth != null
			&& Experiment.beforeMainPass(this.levelRenderState, color.texture(), depth.texture(), clearColor.get())) {
			return original.call(encoder, label, layout, color, Optional.empty(), depth, OptionalDouble.empty());
		}
		return original.call(encoder, label, layout, color, clearColor, depth, clearDepth);
	}
}
