package mod.addon.mixin;

import com.mojang.blaze3d.platform.IconSet;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import mod.addon.AddonClient;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@Mixin(IconSet.class)
public class IconSetMixin {
    private static final String[] ADDON_PNG_ICONS = {
            "/assets/addon/icons/icon_16x16.png",
            "/assets/addon/icons/icon_32x32.png",
            "/assets/addon/icons/icon_48x48.png",
            "/assets/addon/icons/icon_128x128.png",
            "/assets/addon/icons/icon_256x256.png"
    };
    private static final String ADDON_MAC_ICON = "/assets/addon/icons/addon.icns";

    @Inject(method = "getStandardIcons", at = @At("HEAD"), cancellable = true)
    private void addon$getStandardIcons(PackResources resources, CallbackInfoReturnable<List<IoSupplier<InputStream>>> cir) {
        List<IoSupplier<InputStream>> list = new ArrayList<>(ADDON_PNG_ICONS.length);
        for (String path : ADDON_PNG_ICONS) {
            if (AddonClient.class.getResource(path) != null) {
                list.add(() -> AddonClient.class.getResourceAsStream(path));
            }
        }
        if (!list.isEmpty()) {
            cir.setReturnValue(list);
        }
    }

    @Inject(method = "getMacIcon", at = @At("HEAD"), cancellable = true)
    private void addon$getMacIcon(PackResources resources, CallbackInfoReturnable<IoSupplier<InputStream>> cir) {
        if (AddonClient.class.getResource(ADDON_MAC_ICON) != null) {
            cir.setReturnValue(() -> AddonClient.class.getResourceAsStream(ADDON_MAC_ICON));
        }
    }
}
