package io.github.srjefers.olivine.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.srjefers.olivine.game.LateScreenshots;
import java.util.function.Consumer;
import net.minecraft.client.Screenshot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets Olivine put a screenshot off until the frame is fully recorded; see
 * {@link LateScreenshots}. While Olivine is not drawing, nothing changes.
 */
@Mixin(Screenshot.class)
abstract class ScreenshotMixin {
	@Inject(
		method = "takeScreenshot(Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private static void olivine$afterTheFrame(RenderTarget target, int downscaleFactor, Consumer<NativeImage> callback, CallbackInfo ci) {
		if (LateScreenshots.putOff(target, () -> Screenshot.takeScreenshot(target, downscaleFactor, callback))) {
			ci.cancel();
		}
	}
}
