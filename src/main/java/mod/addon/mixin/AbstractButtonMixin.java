package mod.addon.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonUiTheme;

@Mixin(AbstractButton.class)
public class AbstractButtonMixin {
    @Inject(method = "extractDefaultSprite", at = @At("HEAD"), cancellable = true)
    private void addon$renderRedWhiteButton(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        AbstractWidget w = (AbstractWidget) (Object) this;
        AddonUiTheme.renderStyledButton(
                gfx, w.getX(), w.getY(), w.getWidth(), w.getHeight(),
                w.isHoveredOrFocused(), w.isActive(), w.getAlpha()
        );
        ci.cancel();
    }
}
