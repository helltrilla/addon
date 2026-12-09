package mod.addon;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffects;
import org.joml.Matrix3x2fStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AddonClient implements ClientModInitializer {
    public static final Identifier LOGO_ID = Identifier.fromNamespaceAndPath("addon", "textures/gui/logo.png");
    public static final String CHAT_PREFIX = "§c[§fAddon§c] §f";
    private static final String CORNER_MARK = "gg -VnT";

    public static AddonConfig CONFIG;
    public static final AddonClickerEngine   ENGINE  = new AddonClickerEngine();
    public static final AddonXrayRenderer    XRAY    = new AddonXrayRenderer();
    public static final AddonMacroManager    MACROS  = new AddonMacroManager();
    public static final AddonChatManager     CHAT    = new AddonChatManager();
    public static final AddonMinimapRenderer MINIMAP = new AddonMinimapRenderer();

    public static boolean inRenderFrame = false;
    public static boolean inClientTick  = false;

    private static boolean prevGuiKey       = false;
    private static boolean prevClickKey     = false;
    private static boolean prevXrayKey      = false;
    private static boolean prevXrayPickKey  = false;
    private static boolean prevZoomInKey    = false;
    private static boolean prevZoomOutKey   = false;
    private static boolean wasForcingSprint = false;

    private static int  fpsAccumFrames = 0;
    private static long fpsWindowStartNs = System.nanoTime();
    private static int  measuredFps = 120;

    @Override
    public void onInitializeClient() {
        CONFIG = AddonConfig.load();
    }

    public static boolean isFullBrightActive() {
        return CONFIG != null && CONFIG.fullBright;
    }

    public static boolean isAntiBlindActive() {
        return CONFIG != null && CONFIG.antiBlind;
    }

    public static boolean isAntiBlindRenderPassActive() {
        return inRenderFrame && !inClientTick && isAntiBlindActive();
    }

    public static boolean isNoBreakParticlesActive() {
        return CONFIG != null && CONFIG.noBreakParticles;
    }

    public static boolean isLowFireActive() {
        return CONFIG != null && CONFIG.lowFire;
    }

    public static boolean isNoHurtCamActive() {
        return CONFIG != null && CONFIG.noHurtCam;
    }

    public static boolean isBindDown(long windowHandle, int bindCode) {
        if (bindCode == 0 || windowHandle == 0L) return false;
        if (bindCode < 0) {
            int btn = -1 - bindCode;
            return GLFW.glfwGetMouseButton(windowHandle, btn) == GLFW.GLFW_PRESS;
        }
        return GLFW.glfwGetKey(windowHandle, bindCode) == GLFW.GLFW_PRESS;
    }

    public static void notifyChat(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
            mc.gui.hud.getChat().addClientSystemMessage(Component.literal(CHAT_PREFIX + message));
        }
    }

    public static void onFrame(Minecraft client) {
        fpsAccumFrames++;
        long nowNs = System.nanoTime();
        long elapsedNs = nowNs - fpsWindowStartNs;
        if (elapsedNs >= 500_000_000L) {
            measuredFps = Math.max(1, (int) Math.round(fpsAccumFrames * 1_000_000_000.0 / elapsedNs));
            fpsAccumFrames = 0;
            fpsWindowStartNs = nowNs;
        }

        if (CONFIG == null || client.getWindow() == null || client.gui == null) return;
        AddonRemoteSync.onFrame(client);
        AddonKeybinds.tickSync(client, CONFIG);
        long win = client.getWindow().handle();

        Screen curScreen = client.gui.screen();
        boolean inVanillaKeybinds = curScreen != null
                && curScreen.getClass().getSimpleName().toLowerCase(Locale.ROOT).contains("keybind");
        boolean capturing = ((curScreen instanceof AddonScreen vs) && vs.isBusyInput()) || inVanillaKeybinds;

        boolean guiDown      = isBindDown(win, CONFIG.openGuiBind);
        boolean clickDown    = isBindDown(win, CONFIG.toggleClickerBind);
        boolean xrayDown     = isBindDown(win, CONFIG.xrayToggleBind);
        boolean xrayPickDown = isBindDown(win, CONFIG.xrayPickBind);
        boolean zoomInDown   = isBindDown(win, CONFIG.minimapZoomInBind);
        boolean zoomOutDown  = isBindDown(win, CONFIG.minimapZoomOutBind);

        if (guiDown && !prevGuiKey && !capturing) {
            if (curScreen == null) {
                client.gui.setScreen(new AddonScreen(null));
            } else if (curScreen instanceof TitleScreen) {
                client.gui.setScreen(new AddonScreen(curScreen));
            } else if (curScreen instanceof AddonScreen vs) {
                vs.onClose();
            }
        }

        if (curScreen == null && client.isWindowActive()) {
            if (clickDown && !prevClickKey && CONFIG.triggerMode == 1) {
                CONFIG.clickerEnabled = !CONFIG.clickerEnabled;
                CONFIG.save();
            }
            if (xrayDown && !prevXrayKey) {
                CONFIG.xrayEnabled = !CONFIG.xrayEnabled;
                XRAY.markDirty();
                CONFIG.save();
                notifyChat(CONFIG.xrayEnabled ? "§aX-Ray блоки: ВКЛ" : "§7X-Ray блоки: ВЫКЛ");
            }
            if (xrayPickDown && !prevXrayPickKey) {
                XRAY.toggleLookAtBlock(client, CONFIG);
            }
            if (CONFIG.minimapEnabled) {
                if (zoomInDown && !prevZoomInKey) {
                    MINIMAP.adjustZoom(CONFIG, -1);
                }
                if (zoomOutDown && !prevZoomOutKey) {
                    MINIMAP.adjustZoom(CONFIG, 1);
                }
            }
        }

        prevGuiKey      = guiDown;
        prevClickKey    = clickDown;
        prevXrayKey     = xrayDown;
        prevXrayPickKey = xrayPickDown;
        prevZoomInKey   = zoomInDown;
        prevZoomOutKey  = zoomOutDown;

        if (CONFIG.autoSprint && client.player != null
                && !client.player.hasEffect(MobEffects.BLINDNESS)
                && curScreen == null && client.isWindowActive()) {
            client.options.keySprint.setDown(true);
            wasForcingSprint = true;
        } else if (wasForcingSprint && client.options != null) {
            client.options.keySprint.setDown(false);
            wasForcingSprint = false;
        }

        ENGINE.onFrame(client, CONFIG);
        MACROS.onFrame(client, CONFIG);
    }

    private record HudLine(String text, int width) {
    }

    private static long lastHudRefreshMs = 0L;
    private static String cachedHudHeader = "§f§lADDON";
    private static int cachedHudHeaderW = 40;
    private static final List<HudLine> cachedHudLines = new ArrayList<>(10);

    private static void refreshHudStringsIfNeeded(Font font) {
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastHudRefreshMs < 120L && !cachedHudHeader.isEmpty()) {
            return;
        }
        lastHudRefreshMs = nowMs;

        double liveCps = ENGINE.getMeasuredCps(CONFIG.targetCps);
        double shownCps = liveCps > 0.01 ? liveCps : CONFIG.targetCps;
        cachedHudHeader = String.format(Locale.US, "§f§lADDON §8• §c%.2f CPS §8• §7%d FPS", shownCps, measuredFps);
        cachedHudHeaderW = font.width(cachedHudHeader);

        cachedHudLines.clear();
        if (CONFIG.clickerEnabled) {
            addHudLine(font, String.format(Locale.US, "§fАвтокликер §c%.2f", CONFIG.targetCps));
        }
        if (CONFIG.xrayEnabled) {
            addHudLine(font, String.format(Locale.US, "§fX-Ray блоки §c%d §7(%dm)", XRAY.getFoundCount(), CONFIG.xrayRadius));
        }
        if (CONFIG.playerTagsEnabled && CONFIG.playerTags != null && !CONFIG.playerTags.isEmpty()) {
            addHudLine(font, "§fМетки §c" + CONFIG.playerTags.size());
        }
        if (CONFIG.autoSprint)       addHudLine(font, "§fAutoSprint");
        if (CONFIG.fullBright)       addHudLine(font, "§fFullBright");
        if (CONFIG.antiBlind)        addHudLine(font, "§fAntiBlind");
        if (CONFIG.splitChatEnabled) addHudLine(font, "§fМини-чаты §c" + CONFIG.chatWindows.size());
        if (CONFIG.autoMsgEnabled) {
            addHudLine(font, "§fАвто-чат §c" + MACROS.formatCountdown(CONFIG));
        }
        int activeBinds = MACROS.countActiveBinds(CONFIG);
        if (activeBinds > 0) {
            addHudLine(font, "§fБинды §c" + activeBinds);
        }

        cachedHudLines.sort((a, b) -> Integer.compare(b.width(), a.width()));
    }

    private static void addHudLine(Font font, String s) {
        cachedHudLines.add(new HudLine(s, font.width(s)));
    }

    public static void renderHud(GuiGraphicsExtractor gfx) {
        if (CONFIG == null) return;
        Minecraft mc = Minecraft.getInstance();

        if (CONFIG.xrayEnabled) {
            XRAY.renderEsp(gfx, CONFIG);
        }
        if (CONFIG.splitChatEnabled) {
            CHAT.renderMiniWindows(gfx, CONFIG);
        }
        boolean debugOpen = mc.getDebugOverlay() != null && mc.getDebugOverlay().showDebugScreen();
        if (CONFIG.minimapEnabled && !debugOpen) {
            MINIMAP.render(gfx, CONFIG);
        }

        Font font = mc.font;
        int sw = gfx.guiWidth();
        int sh = gfx.guiHeight();

        // Subtle tiny corner signature at bottom-right (never collides with hotbar, chat, scoreboard, or top HUD)
        if (!debugOpen && font != null) {
            Matrix3x2fStack pose = gfx.pose();
            pose.pushMatrix();
            float sc = 0.80f;
            int markW = Math.round(font.width(CORNER_MARK) * sc);
            pose.translate(sw - markW - 4, sh - 9);
            pose.scale(sc, sc);
            gfx.text(font, CORNER_MARK, 0, 0, 0x8C9EA2B0);
            pose.popMatrix();
        }

        if (!CONFIG.showHud || debugOpen || font == null) return;

        refreshHudStringsIfNeeded(font);
        int boxW = cachedHudHeaderW + 30;
        int boxH = 20;
        int bx   = sw - boxW - 7;
        int by   = 7;

        AddonUiTheme.drawSoftShadow(gfx, bx, by, boxW, boxH);
        AddonUiTheme.fillRoundedGrad(gfx, bx, by, boxW, boxH, 0xEC160B10, 0xF20B0A0E);
        AddonUiTheme.drawRoundedOutline(gfx, bx, by, boxW, boxH, 0xFF4A1824);
        gfx.fill(bx + 6, by, bx + 42, by + 1, AddonUiTheme.WHITE_PURE);
        gfx.fill(bx + 42, by, bx + boxW - 4, by + 1, AddonUiTheme.RED_CORE);
        gfx.fill(bx + boxW - 2, by + 4, bx + boxW - 1, by + boxH - 4, AddonUiTheme.RED_BRIGHT);

        gfx.blit(RenderPipelines.GUI_TEXTURED, LOGO_ID,
                bx + 5, by + 2, 0.0f, 0.0f, 16, 16, 256, 256, 256, 256);
        gfx.text(font, cachedHudHeader, bx + 24, by + 6, AddonUiTheme.WHITE_PURE);

        int ry = by + boxH + 4;
        for (int i = 0; i < cachedHudLines.size(); i++) {
            HudLine hl = cachedHudLines.get(i);
            int mw = hl.width() + 12;
            int mx = sw - mw - 7;
            AddonUiTheme.fillRounded(gfx, mx, ry, mw, 14, 0xDC0E0D12);
            AddonUiTheme.drawRoundedOutline(gfx, mx, ry, mw, 14, 0xFF2E1720);
            gfx.fill(mx + mw - 2, ry + 3, mx + mw - 1, ry + 11, AddonUiTheme.RED_CORE);
            gfx.text(font, hl.text(), mx + 5, ry + 3, AddonUiTheme.WHITE_SILVER);
            ry += 16;
        }
    }
}
