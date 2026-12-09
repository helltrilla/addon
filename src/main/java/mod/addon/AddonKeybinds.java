package mod.addon;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import mod.addon.mixin.KeyMappingAccessor;

import java.util.Arrays;

public final class AddonKeybinds {
    public static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("addon", "controls"));

    public static final KeyMapping KEY_OPEN_GUI       = new KeyMapping("key.addon.open_gui",         GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY);
    public static final KeyMapping KEY_TOGGLE_CLICKER = new KeyMapping("key.addon.toggle_clicker",   GLFW.GLFW_KEY_F6,          CATEGORY);
    public static final KeyMapping KEY_TOGGLE_XRAY    = new KeyMapping("key.addon.toggle_xray",      GLFW.GLFW_KEY_X,           CATEGORY);
    public static final KeyMapping KEY_PICK_XRAY      = new KeyMapping("key.addon.pick_xray",        GLFW.GLFW_KEY_Y,           CATEGORY);
    public static final KeyMapping KEY_ZOOM_OUT       = new KeyMapping("key.addon.minimap_zoom_out", GLFW.GLFW_KEY_MINUS,       CATEGORY);
    public static final KeyMapping KEY_ZOOM_IN        = new KeyMapping("key.addon.minimap_zoom_in",  GLFW.GLFW_KEY_EQUAL,       CATEGORY);

    private static final KeyMapping[] ALL_ADDON_KEYS = {
            KEY_OPEN_GUI,
            KEY_TOGGLE_CLICKER,
            KEY_TOGGLE_XRAY,
            KEY_PICK_XRAY,
            KEY_ZOOM_OUT,
            KEY_ZOOM_IN
    };

    private static boolean initialSynced = false;
    private static final int[] lastCodes = new int[ALL_ADDON_KEYS.length];

    private AddonKeybinds() {
    }

    public static KeyMapping[] injectInto(KeyMapping[] existing) {
        if (existing == null) return ALL_ADDON_KEYS.clone();
        for (KeyMapping km : existing) {
            if (km == KEY_OPEN_GUI) {
                return existing;
            }
        }
        KeyMapping[] merged = Arrays.copyOf(existing, existing.length + ALL_ADDON_KEYS.length);
        System.arraycopy(ALL_ADDON_KEYS, 0, merged, existing.length, ALL_ADDON_KEYS.length);
        return merged;
    }

    public static int toConfigCode(KeyMapping mapping) {
        InputConstants.Key k = ((KeyMappingAccessor) mapping).addon$getKey();
        if (k == null || k.equals(InputConstants.UNKNOWN) || k.getValue() < 0) {
            return 0;
        }
        if (k.getType() == InputConstants.Type.MOUSE) {
            return -1 - k.getValue();
        }
        if (k.getType() == InputConstants.Type.KEYSYM) {
            return k.getValue();
        }
        return 0;
    }

    public static InputConstants.Key fromConfigCode(int code) {
        if (code == 0) {
            return InputConstants.UNKNOWN;
        }
        if (code < 0) {
            return InputConstants.Type.MOUSE.getOrCreate(-1 - code);
        }
        return InputConstants.Type.KEYSYM.getOrCreate(code);
    }

    public static void applyConfigToVanilla(Minecraft mc, AddonConfig cfg) {
        if (cfg == null) return;
        KEY_OPEN_GUI.setKey(fromConfigCode(cfg.openGuiBind));
        KEY_TOGGLE_CLICKER.setKey(fromConfigCode(cfg.toggleClickerBind));
        KEY_TOGGLE_XRAY.setKey(fromConfigCode(cfg.xrayToggleBind));
        KEY_PICK_XRAY.setKey(fromConfigCode(cfg.xrayPickBind));
        KEY_ZOOM_OUT.setKey(fromConfigCode(cfg.minimapZoomOutBind));
        KEY_ZOOM_IN.setKey(fromConfigCode(cfg.minimapZoomInBind));

        KeyMapping.resetMapping();
        snapshotCurrentCodes();
        initialSynced = true;
        if (mc != null && mc.options != null) {
            mc.options.save();
        }
    }

    private static void snapshotCurrentCodes() {
        for (int i = 0; i < ALL_ADDON_KEYS.length; i++) {
            lastCodes[i] = toConfigCode(ALL_ADDON_KEYS[i]);
        }
    }

    public static void tickSync(Minecraft mc, AddonConfig cfg) {
        if (mc == null || mc.options == null || cfg == null) return;
        if (!initialSynced) {
            applyConfigToVanilla(mc, cfg);
            return;
        }

        boolean changed = false;
        for (int i = 0; i < ALL_ADDON_KEYS.length; i++) {
            int cur = toConfigCode(ALL_ADDON_KEYS[i]);
            if (cur != lastCodes[i]) {
                lastCodes[i] = cur;
                changed = true;
                switch (i) {
                    case 0 -> cfg.openGuiBind        = (cur == 0 ? GLFW.GLFW_KEY_RIGHT_SHIFT : cur);
                    case 1 -> cfg.toggleClickerBind  = cur;
                    case 2 -> cfg.xrayToggleBind     = cur;
                    case 3 -> cfg.xrayPickBind       = cur;
                    case 4 -> cfg.minimapZoomOutBind = cur;
                    case 5 -> cfg.minimapZoomInBind  = cur;
                }
            }
        }
        if (changed) {
            if (toConfigCode(KEY_OPEN_GUI) == 0) {
                KEY_OPEN_GUI.setKey(fromConfigCode(cfg.openGuiBind));
                KeyMapping.resetMapping();
                lastCodes[0] = cfg.openGuiBind;
            }
            cfg.save();
        }
    }
}
