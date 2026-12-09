package mod.addon.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "renderFrame", at = @At("HEAD"))
    private void addon$onRenderFrameHead(boolean renderLevel, CallbackInfo ci) {
        AddonClient.inRenderFrame = false;
        AddonClient.onFrame((Minecraft) (Object) this);
        AddonClient.inRenderFrame = renderLevel;
    }

    @Inject(method = "renderFrame", at = @At("RETURN"))
    private void addon$onRenderFrameReturn(boolean renderLevel, CallbackInfo ci) {
        AddonClient.inRenderFrame = false;
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void addon$onTickHead(CallbackInfo ci) {
        AddonClient.inClientTick = true;
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void addon$onTickReturn(CallbackInfo ci) {
        AddonClient.inClientTick = false;
    }
}
