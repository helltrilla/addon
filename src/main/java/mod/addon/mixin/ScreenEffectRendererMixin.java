package mod.addon.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;

@Mixin(ScreenEffectRenderer.class)
public class ScreenEffectRendererMixin {
    @Unique
    private static boolean addon$pushedLowFire = false;

    @Inject(method = "submitFire", at = @At("HEAD"))
    private static void addon$onSubmitFireHead(PoseStack poseStack, SubmitNodeCollector collector, TextureAtlasSprite sprite, CallbackInfo ci) {
        if (AddonClient.isLowFireActive()) {
            poseStack.pushPose();
            poseStack.translate(0.0f, -0.34f, 0.0f);
            addon$pushedLowFire = true;
        } else {
            addon$pushedLowFire = false;
        }
    }

    @Inject(method = "submitFire", at = @At("RETURN"))
    private static void addon$onSubmitFireReturn(PoseStack poseStack, SubmitNodeCollector collector, TextureAtlasSprite sprite, CallbackInfo ci) {
        if (addon$pushedLowFire) {
            poseStack.popPose();
            addon$pushedLowFire = false;
        }
    }
}
