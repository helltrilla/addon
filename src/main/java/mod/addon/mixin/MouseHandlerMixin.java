package mod.addon.mixin;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;
import mod.addon.AddonRemoteSync;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    public abstract double getScaledXPos(Window window);

    @Shadow
    public abstract double getScaledYPos(Window window);

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void addon$onButton(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        AddonRemoteSync.recordHumanActivity();
        if (this.minecraft.gui != null && this.minecraft.gui.screen() instanceof ChatScreen && this.minecraft.getWindow() != null) {
            double mx = this.getScaledXPos(this.minecraft.getWindow());
            double my = this.getScaledYPos(this.minecraft.getWindow());
            if (buttonInfo.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                if (action == GLFW.GLFW_PRESS) {
                    if ((AddonClient.MINIMAP != null && AddonClient.MINIMAP.onChatScreenMouseDown(mx, my))
                            || (AddonClient.CHAT != null && AddonClient.CHAT.onChatScreenMouseDown(mx, my))) {
                        ci.cancel();
                    }
                } else if (action == GLFW.GLFW_RELEASE) {
                    boolean handled = false;
                    if (AddonClient.MINIMAP != null && AddonClient.MINIMAP.onChatScreenMouseUp()) handled = true;
                    if (AddonClient.CHAT != null && AddonClient.CHAT.onChatScreenMouseUp()) handled = true;
                    if (handled) ci.cancel();
                }
            }
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void addon$onScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        AddonRemoteSync.recordHumanActivity();
        if (this.minecraft.gui != null && this.minecraft.gui.screen() instanceof ChatScreen && this.minecraft.getWindow() != null) {
            double mx = this.getScaledXPos(this.minecraft.getWindow());
            double my = this.getScaledYPos(this.minecraft.getWindow());
            if ((AddonClient.MINIMAP != null && AddonClient.MINIMAP.onChatScreenScroll(mx, my, vertical))
                    || (AddonClient.CHAT != null && AddonClient.CHAT.onChatScreenScroll(mx, my, vertical))) {
                ci.cancel();
            }
        }
    }
}
