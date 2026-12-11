package io.github.srjefers.olivine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.srjefers.olivine.game.FarPlane;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The game's far plane. Each frame the camera takes the larger of four times
 * the render distance and the cloud range; while the LOD is drawn, the
 * result is raised to where the LOD ends. The projection, the frustum the
 * game culls with and everything else that reads the far plane follow from
 * that one value.
 */
@Mixin(Camera.class)
abstract class CameraMixin {
	@WrapOperation(
		method = "update(Lnet/minecraft/client/DeltaTracker;)V",
		at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F")
	)
	private float olivine$farPlane(float byRenderDistance, float byCloudRange, Operation<Float> original) {
		return FarPlane.atLeast(original.call(byRenderDistance, byCloudRange));
	}
}
