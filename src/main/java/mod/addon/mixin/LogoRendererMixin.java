package mod.addon.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.LogoRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonUiTheme;

@Mixin(LogoRenderer.class)
public class LogoRendererMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IFI)V", at = @At("HEAD"), cancellable = true)
    private void addon$renderHeroLogo(GuiGraphicsExtractor gfx, int screenWidth, float alpha, int heightOffset, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.font != null) {
            AddonUiTheme.renderTitleHero(gfx, mc.font, screenWidth, alpha, heightOffset, "26.2");
            ci.cancel();
        }
    }
}
