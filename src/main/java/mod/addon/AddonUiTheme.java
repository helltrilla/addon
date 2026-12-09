package mod.addon;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix3x2fStack;

public final class AddonUiTheme {
    // === Red-White-Obsidian Palette (inspired by the emblem) ===
    public static final int BG_WINDOW     = 0xF50B0A0E;
    public static final int BG_HEADER_TOP = 0xFA17090E;
    public static final int BG_HEADER_BOT = 0xFA0F0B0E;
    public static final int BG_CARD       = 0xEC111015;
    public static final int BG_LIST       = 0xDF0A090D;
    public static final int BG_ROW        = 0xFF17161D;
    public static final int BG_ROW_HOV    = 0xFF23181F;
    public static final int BG_ROW_ON     = 0xFF2A1118;

    public static final int RED_BRIGHT    = 0xFFFF2E44;
    public static final int RED_CORE      = 0xFFE0182D;
    public static final int RED_DEEP      = 0xFF880B19;
    public static final int RED_DARK_RIM  = 0xFF471722;

    public static final int WHITE_PURE    = 0xFFFFFFFF;
    public static final int WHITE_SILVER  = 0xFFECEEF4;
    public static final int TEXT_MUTED    = 0xFF9CA0AE;
    public static final int TEXT_DIM      = 0xFF686B78;
    public static final int BORDER_SUBTLE = 0xFF272630;
    public static final int BORDER_GLASS  = 0x26FFFFFF;

    private static final int EMBER_COUNT = 46;

    private AddonUiTheme() {
    }

    public static int withAlpha(int rgbOrArgb, float alphaMult) {
        int baseA = (rgbOrArgb >>> 24);
        if (baseA == 0) baseA = 255;
        int outA = Math.max(0, Math.min(255, Math.round(baseA * Math.max(0.0f, Math.min(1.0f, alphaMult)))));
        return (outA << 24) | (rgbOrArgb & 0x00FFFFFF);
    }

    public static void drawSoftShadow(GuiGraphicsExtractor gfx, int x, int y, int w, int h) {
        if (w <= 4 || h <= 4) return;
        fillRounded(gfx, x - 2, y - 1, w + 4, h + 4, 0x28000000);
        fillRounded(gfx, x - 1, y,     w + 2, h + 2, 0x42000000);
    }

    /**
     * Smooth 2px chamfered rounded rectangle (zero harsh 90-degree boxy corners).
     */
    public static void fillRounded(GuiGraphicsExtractor gfx, int x, int y, int w, int h, int col) {
        if (w <= 0 || h <= 0 || (col >>> 24) == 0) return;
        if (w < 5 || h < 5) {
            gfx.fill(x, y, x + w, y + h, col);
            return;
        }
        gfx.fill(x + 2, y, x + w - 2, y + 1, col);
        gfx.fill(x + 1, y + 1, x + w - 1, y + h - 1, col);
        gfx.fill(x + 2, y + h - 1, x + w - 2, y + h, col);

        int halfCol = (((col >>> 24) >> 1) << 24) | (col & 0x00FFFFFF);
        if ((halfCol >>> 24) > 4) {
            gfx.fill(x + 1, y, x + 2, y + 1, halfCol);
            gfx.fill(x + w - 2, y, x + w - 1, y + 1, halfCol);
            gfx.fill(x, y + 1, x + 1, y + 2, halfCol);
            gfx.fill(x + w - 1, y + 1, x + w, y + 2, halfCol);
            gfx.fill(x, y + h - 2, x + 1, y + h - 1, halfCol);
            gfx.fill(x + w - 1, y + h - 2, x + w, y + h - 1, halfCol);
            gfx.fill(x + 1, y + h - 1, x + 2, y + h, halfCol);
            gfx.fill(x + w - 2, y + h - 1, x + w - 1, y + h, halfCol);
        }
    }

    public static void fillRoundedGrad(GuiGraphicsExtractor gfx, int x, int y, int w, int h, int colTop, int colBot) {
        if (w <= 0 || h <= 0) return;
        if (w < 5 || h < 5) {
            gfx.fillGradient(x, y, x + w, y + h, colTop, colBot);
            return;
        }
        gfx.fill(x + 2, y, x + w - 2, y + 1, colTop);
        gfx.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, colTop, colBot);
        gfx.fill(x + 2, y + h - 1, x + w - 2, y + h, colBot);
    }

    public static void drawRoundedOutline(GuiGraphicsExtractor gfx, int x, int y, int w, int h, int col) {
        if (w <= 2 || h <= 2 || (col >>> 24) == 0) return;
        if (w < 5 || h < 5) {
            gfx.horizontalLine(x, x + w - 1, y, col);
            gfx.horizontalLine(x, x + w - 1, y + h - 1, col);
            gfx.verticalLine(x, y, y + h - 1, col);
            gfx.verticalLine(x + w - 1, y, y + h - 1, col);
            return;
        }
        gfx.horizontalLine(x + 2, x + w - 3, y, col);
        gfx.horizontalLine(x + 2, x + w - 3, y + h - 1, col);
        gfx.verticalLine(x, y + 2, y + h - 3, col);
        gfx.verticalLine(x + w - 1, y + 2, y + h - 3, col);

        // 4 diagonal corner pixels for smooth curve
        gfx.fill(x + 1, y + 1, x + 2, y + 2, col);
        gfx.fill(x + w - 2, y + 1, x + w - 1, y + 2, col);
        gfx.fill(x + 1, y + h - 2, x + 2, y + h - 1, col);
        gfx.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, col);
    }

    /**
     * Modern iOS/Client sliding pill switch (20x10 px): Scarlet track + Pure White thumb when ON.
     */
    public static void drawSwitch(GuiGraphicsExtractor gfx, int x, int y, boolean on, boolean hovered) {
        int trackW = 20;
        int trackH = 10;
        int trackCol = on ? (hovered ? RED_BRIGHT : RED_CORE) : (hovered ? 0xFF343240 : 0xFF25242E);
        fillRounded(gfx, x, y, trackW, trackH, trackCol);
        drawRoundedOutline(gfx, x, y, trackW, trackH, on ? 0x55FFFFFF : 0xFF383746);

        int knobSize = 6;
        int knobX = on ? (x + trackW - knobSize - 2) : (x + 2);
        int knobY = y + 2;
        gfx.fill(knobX, knobY, knobX + knobSize, knobY + knobSize, on ? WHITE_PURE : 0xFFB4B8C6);
    }

    /**
     * Global vanilla button replacement: Sleek Red-White-Obsidian rounded glass button.
     */
    public static void renderStyledButton(GuiGraphicsExtractor gfx, int x, int y, int w, int h,
                                          boolean hovered, boolean active, float alpha) {
        if (alpha <= 0.02f || w <= 0 || h <= 0) return;

        if (!active) {
            fillRounded(gfx, x, y, w, h, withAlpha(0xB40C0B0F, alpha));
            drawRoundedOutline(gfx, x, y, w, h, withAlpha(0xFF23212A, alpha));
            return;
        }

        if (hovered) {
            // Soft outer crimson glow + rich scarlet gradient + crisp PURE WHITE rim!
            fillRounded(gfx, x - 1, y - 1, w + 2, h + 2, withAlpha(0x38FF243C, alpha));
            fillRoundedGrad(gfx, x, y, w, h, withAlpha(0xFFD6162C, alpha), withAlpha(0xFF7D0917, alpha));
            drawRoundedOutline(gfx, x, y, w, h, withAlpha(0xE8FFFFFF, alpha));
            if (h >= 8) {
                gfx.fill(x + 2, y + 3, x + 4, y + h - 3, withAlpha(WHITE_PURE, alpha));
            }
        } else {
            fillRoundedGrad(gfx, x, y, w, h, withAlpha(0xE615131A, alpha), withAlpha(0xF00C0B0F, alpha));
            drawRoundedOutline(gfx, x, y, w, h, withAlpha(0xFF3A1A24, alpha));
            if (w >= 8) {
                gfx.horizontalLine(x + 3, x + w - 4, y + 1, withAlpha(0x1EFFFFFF, alpha));
            }
            if (h >= 8) {
                gfx.fill(x + 2, y + 4, x + 4, y + h - 4, withAlpha(RED_CORE, alpha));
            }
        }
    }

    /**
     * Animated Red-White-Obsidian Aurora + Rising Embers backdrop for Main Menu & out-of-game screens.
     */
    public static void renderAnimatedBackdrop(GuiGraphicsExtractor gfx, int w, int h, float alpha) {
        if (w <= 0 || h <= 0) return;
        long ms = System.currentTimeMillis();
        double t = (ms % 120000L) / 1000.0;

        // 1. Deep obsidian -> dark blood-crimson sky gradient
        int topCol = withAlpha(0xFF07060A, alpha);
        int midCol = withAlpha(0xFF12070C, alpha);
        int botCol = withAlpha(0xFF280710, alpha);
        int splitY = (h * 58) / 100;
        gfx.fillGradient(0, 0, w, splitY, topCol, midCol);
        gfx.fillGradient(0, splitY, w, h, midCol, botCol);

        // 2. Smooth drifting crimson aurora waves in lower/middle sky
        int bands = 14;
        for (int i = 0; i < bands; i++) {
            double phase = t * 0.65 + i * 0.45;
            int waveY = (int) Math.round(h * 0.34 + Math.sin(phase) * (h * 0.08) + i * (h * 0.032));
            int bandH = Math.max(8, h / 14);
            int waveA = (int) Math.round((10 + 7 * Math.sin(phase * 1.3)) * alpha);
            if (waveA > 1) {
                int cTop = (waveA << 24) | 0x00D8142A;
                gfx.fillGradient(0, waveY, w, Math.min(h, waveY + bandH), cTop, 0x00D8142A);
            }
        }

        // 3. Subtle architectural horizon lines
        int gridTop = (h * 68) / 100;
        int lineCol = withAlpha(0x14FF2A42, alpha);
        for (int gy = gridTop; gy < h; gy += Math.max(10, (gy - gridTop) / 3 + 7)) {
            gfx.horizontalLine(0, w - 1, gy, lineCol);
        }

        // 4. Soft radial crimson-white glow centered behind top emblem area
        int cx = w / 2;
        int cy = Math.max(46, h / 5);
        fillRounded(gfx, cx - 110, cy - 34, 220, 72, withAlpha(0x16E0182D, alpha));
        fillRounded(gfx, cx - 68,  cy - 24, 136, 52, withAlpha(0x22FF2E44, alpha));

        // 5. Floating Red & Pure-White glowing embers rising smoothly
        for (int i = 0; i < EMBER_COUNT; i++) {
            int seed = (i + 1) * 7919;
            double speed = 11.0 + (seed % 19);
            double rawY = h + 10.0 - ((t * speed + (seed % 499)) % (h + 24.0));
            double sway = Math.sin(t * (1.1 + (seed % 7) * 0.18) + i) * (8.0 + (seed % 11));
            int px = (int) Math.round(((seed * 37) % Math.max(1, w)) + sway);
            int py = (int) Math.round(rawY);
            if (px < 2 || px >= w - 2 || py < 2 || py >= h - 2) continue;

            float lifeFade = 1.0f - Math.abs((float) py / (float) h - 0.5f) * 1.6f;
            lifeFade = Math.max(0.15f, Math.min(1.0f, lifeFade)) * alpha;

            boolean whiteSpark = (i % 3 == 0);
            int sz = (i % 5 == 0) ? 2 : 1;
            int coreCol = withAlpha(whiteSpark ? 0xE6FFFFFF : 0xEBFF2E44, lifeFade);
            int haloCol = withAlpha(whiteSpark ? 0x38FFFFFF : 0x42E0182D, lifeFade);

            gfx.fill(px - 1, py - 1, px + sz + 1, py + sz + 1, haloCol);
            gfx.fill(px, py, px + sz, py + sz, coreCol);
        }

        // 6. Crisp top & bottom red-white accent hairlines
        gfx.fill(0, 0, w, 1, withAlpha(RED_CORE, alpha * 0.85f));
        gfx.fill(w / 2 - 70, 0, w / 2 + 70, 1, withAlpha(WHITE_PURE, alpha * 0.75f));
        gfx.fill(0, h - 1, w, h, withAlpha(RED_DEEP, alpha * 0.85f));
    }

    /**
     * Main Menu Hero Centerpiece: Floating White-Red Emblem + Bold Pure-White ADDON.
     */
    public static void renderTitleHero(GuiGraphicsExtractor gfx, Font font, int screenWidth,
                                       float alpha, int yOffset, String mcVer) {
        if (alpha <= 0.02f) return;
        double t = (System.currentTimeMillis() % 60000L) / 1000.0;
        float bob = (float) Math.sin(t * 2.1) * 1.6f;

        int cx = screenWidth / 2;
        int logoSize = 44;
        int logoY = Math.max(6, yOffset - 20 + Math.round(bob));

        // Emblem (256x256 transparent glowing PNG)
        gfx.blit(RenderPipelines.GUI_TEXTURED, AddonClient.LOGO_ID,
                cx - logoSize / 2, logoY, 0.0f, 0.0f, logoSize, logoSize, 256, 256, 256, 256);

        // Bold 1.35x scaled "ADDON" title right below emblem
        int titleY = logoY + logoSize + 1;
        String title = "ADDON";
        Matrix3x2fStack pose = gfx.pose();
        pose.pushMatrix();
        pose.translate(cx, titleY);
        pose.scale(1.35f, 1.35f);
        int tw = font.width(title);
        gfx.text(font, "§l" + title, -tw / 2 - 2, 0, withAlpha(WHITE_PURE, alpha));
        pose.popMatrix();

        // Sleek Red-White ornamental divider + version pill
        int divY = titleY + 15;
        gfx.fill(cx - 52, divY, cx - 6, divY + 1, withAlpha(RED_CORE, alpha * 0.85f));
        gfx.fill(cx - 3, divY - 1, cx + 3, divY + 2, withAlpha(WHITE_PURE, alpha));
        gfx.fill(cx + 6, divY, cx + 52, divY + 1, withAlpha(RED_CORE, alpha * 0.85f));

        String sub = "MINECRAFT " + mcVer;
        pose.pushMatrix();
        pose.translate(cx, divY + 4);
        pose.scale(0.75f, 0.75f);
        gfx.centeredText(font, sub, 0, 0, withAlpha(TEXT_MUTED, alpha));
        pose.popMatrix();
    }
}
