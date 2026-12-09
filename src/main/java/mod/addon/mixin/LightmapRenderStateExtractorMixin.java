package mod.addon.mixin;

import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;

@Mixin(LightmapRenderStateExtractor.class)
public class LightmapRenderStateExtractorMixin {
    @Shadow
    private boolean needsUpdate;

    @Unique
    private boolean addon$prevFullBright = false;

    @Unique
    private boolean addon$prevAntiBlind = false;

    @Inject(method = "extract", at = @At("HEAD"))
    private void addon$onExtractHead(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        boolean fb = AddonClient.isFullBrightActive();
        boolean ab = AddonClient.isAntiBlindActive();
        if (fb != addon$prevFullBright || ab != addon$prevAntiBlind) {
            addon$prevFullBright = fb;
            addon$prevAntiBlind = ab;
            this.needsUpdate = true;
        }
    }

    @Inject(method = "extract", at = @At("RETURN"))
    private void addon$onExtractReturn(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        if (AddonClient.isFullBrightActive()) {
            state.brightness = 16.0f;
        }
        if (AddonClient.isAntiBlindActive()) {
            state.darknessEffectScale = 0.0f;
        }
    }
}
