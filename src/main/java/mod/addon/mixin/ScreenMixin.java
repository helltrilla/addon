package mod.addon.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonUiTheme;

@Mixin(Screen.class)
public class ScreenMixin {
    @Shadow
    public int width;

    @Shadow
    public int height;

    @Inject(method = "extractPanorama", at = @At("HEAD"), cancellable = true)
    private void addon$extractPanorama(GuiGraphicsExtractor gfx, float delta, CallbackInfo ci) {
        AddonUiTheme.renderAnimatedBackdrop(gfx, this.width, this.height, 1.0f);
        ci.cancel();
    }
}
