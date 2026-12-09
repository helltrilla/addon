package mod.addon.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;

@Mixin(ChatComponent.class)
public class ChatComponentMixin {
    @Inject(method = "addMessage", at = @At("HEAD"), cancellable = true)
    private void addon$onAddMessage(Component content, MessageSignature signature, GuiMessageSource source, GuiMessageTag tag, CallbackInfo ci) {
        if (AddonClient.CHAT != null && AddonClient.CHAT.handleIncomingMessage((ChatComponent) (Object) this, content, source, tag)) {
            ci.cancel();
        }
    }
}
