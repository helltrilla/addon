package mod.addon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;
import mod.addon.mixin.ChatComponentAccessor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

public class AddonChatManager {
    private static final int MAX_WINDOW_MESSAGES = 140;
    private static final long FADE_START_MS      = 8_500L;
    private static final long FADE_TOTAL_MS      = 10_000L;

    private record StackMeta(String plainKey, int count) {
    }

    private record WrappedLine(FormattedCharSequence text, float alpha) {
    }

    private static class MiniEntry {
        final Component baseText;
        final String plainKey;
        int count;
        long timestampMs;
        Component renderedText;
        List<FormattedCharSequence> cachedLines;
        int cachedWrapWidth = -1;

        MiniEntry(Component baseText, String plainKey, int count, long timestampMs) {
            this.baseText = baseText;
            this.plainKey = plainKey;
            this.count = count;
            this.timestampMs = timestampMs;
            rebuildText();
        }

        void rebuildText() {
            if (count > 1) {
                this.renderedText = baseText.copy().append(Component.literal(" §8[§cx" + count + "§8]"));
            } else {
                this.renderedText = baseText;
            }
            this.cachedLines = null;
            this.cachedWrapWidth = -1;
        }

        List<FormattedCharSequence> getWrapped(Font font, int width) {
            if (cachedLines == null || cachedWrapWidth != width) {
                cachedLines = font.split(renderedText, width);
                cachedWrapWidth = width;
            }
            return cachedLines;
        }
    }

    private static class WindowState {
        final List<MiniEntry> entries = new ArrayList<>();
        int scrollLines = 0;
    }

    private final WeakHashMap<GuiMessage, StackMeta> mainChatMeta = new WeakHashMap<>();
    private final Map<Integer, WindowState> windowStates = new HashMap<>();
    private final List<WrappedLine> scratchWrapped = new ArrayList<>(160);
    private boolean reenteringMainChat = false;

    private int draggingUid  = -1;
    private int resizingUid  = -1;
    private int dragOffsetX  = 0;
    private int dragOffsetY  = 0;
    private int startResizeW = 0;
    private int startResizeH = 0;
    private int startMouseX  = 0;
    private int startMouseY  = 0;

    public static String stripFormatting(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public boolean handleIncomingMessage(ChatComponent chatComp, Component message, GuiMessageSource source, GuiMessageTag tag) {
        if (reenteringMainChat || message == null) return false;
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return false;

        String rawStr = message.getString();
        boolean isInternalNotice = rawStr.startsWith(AddonClient.CHAT_PREFIX);
        String plain = stripFormatting(rawStr).trim();
        if (plain.isEmpty()) return false;

        if (!isInternalNotice) {
            AddonRemoteSync.inspectIncomingChat(plain);
        }

        Component workingMsg = isInternalNotice ? message : AddonPlayerTags.decorateChatMessage(message, plain);

        if (!isInternalNotice && cfg.splitChatEnabled && cfg.chatWindows != null) {
            String plainLower = plain.toLowerCase(Locale.ROOT);
            boolean hideFromMain = false;

            for (AddonConfig.ChatFilterWindow win : cfg.chatWindows) {
                if (!win.enabled || win.keywords == null || win.keywords.isBlank()) continue;
                if (matchesKeywords(plainLower, win.keywords)) {
                    pushToMiniWindow(win.uid, workingMsg, plain, cfg.chatStackDuplicates);
                    if (win.hideFromMain) {
                        hideFromMain = true;
                    }
                }
            }

            if (hideFromMain) {
                return true;
            }
        }

        if (cfg.chatStackDuplicates && !isInternalNotice) {
            ChatComponentAccessor acc = (ChatComponentAccessor) chatComp;
            List<GuiMessage> lines = acc.addon$getAllMessages();
            int scanDepth = Math.min(8, lines.size());

            for (int i = 0; i < scanDepth; i++) {
                GuiMessage existing = lines.get(i);
                StackMeta meta = mainChatMeta.get(existing);
                String existingKey = (meta != null)
                        ? meta.plainKey()
                        : stripFormatting(existing.content().getString()).trim();
                int prevCount = (meta != null) ? meta.count() : 1;

                if (existingKey.equals(plain)) {
                    int nextCount = prevCount + 1;
                    lines.remove(i);
                    acc.addon$invokeRefreshTrimmedMessages();

                    MutableComponent stacked = workingMsg.copy().append(Component.literal(" §8[§cx" + nextCount + "§8]"));
                    reenteringMainChat = true;
                    try {
                        acc.addon$invokeAddMessage(stacked, null, source, tag);
                    } finally {
                        reenteringMainChat = false;
                    }

                    if (!lines.isEmpty()) {
                        mainChatMeta.put(lines.get(0), new StackMeta(plain, nextCount));
                    }
                    return true;
                }
            }
        }

        if (workingMsg != message) {
            ChatComponentAccessor acc = (ChatComponentAccessor) chatComp;
            reenteringMainChat = true;
            try {
                acc.addon$invokeAddMessage(workingMsg, null, source, tag);
            } finally {
                reenteringMainChat = false;
            }
            List<GuiMessage> lines = acc.addon$getAllMessages();
            if (!lines.isEmpty()) {
                mainChatMeta.put(lines.get(0), new StackMeta(plain, 1));
            }
            return true;
        }

        return false;
    }

    private static boolean matchesKeywords(String plainLower, String keywordsRaw) {
        String[] parts = keywordsRaw.split("[,;]");
        for (String part : parts) {
            String kw = part.trim().toLowerCase(Locale.ROOT);
            if (!kw.isEmpty() && plainLower.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private void pushToMiniWindow(int uid, Component msg, String plainKey, boolean stackDuplicates) {
        WindowState st = windowStates.computeIfAbsent(uid, k -> new WindowState());
        long now = System.currentTimeMillis();

        if (stackDuplicates && !st.entries.isEmpty()) {
            int check = Math.min(6, st.entries.size());
            for (int i = st.entries.size() - 1; i >= st.entries.size() - check; i--) {
                MiniEntry e = st.entries.get(i);
                if (e.plainKey.equals(plainKey)) {
                    st.entries.remove(i);
                    e.count++;
                    e.timestampMs = now;
                    e.rebuildText();
                    st.entries.add(e);
                    return;
                }
            }
        }

        st.entries.add(new MiniEntry(msg, plainKey, 1, now));
        while (st.entries.size() > MAX_WINDOW_MESSAGES) {
            st.entries.remove(0);
        }
    }

    public void clearWindowMessages(int uid) {
        WindowState st = windowStates.get(uid);
        if (st != null) {
            st.entries.clear();
            st.scrollLines = 0;
        }
    }

    private void ensureAnchoredAndClamped(AddonConfig.ChatFilterWindow w, int sw, int sh, int idx) {
        w.width = Math.max(110, Math.min(Math.min(360, sw - 8), w.width));
        w.height = Math.max(48, Math.min(Math.min(240, sh - 24), w.height));

        if (w.x < 0 || w.y < 0) {
            w.x = Math.max(4, sw - w.width - 8);
            int slot = (w.y == -2) ? 1 : idx;
            w.y = Math.max(28, sh - 55 - w.height - slot * (w.height + 8));
        }

        w.x = Math.max(2, Math.min(sw - w.width - 2, w.x));
        w.y = Math.max(2, Math.min(sh - w.height - 16, w.y));
    }

    public boolean onChatScreenMouseDown(double mx, double my) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.splitChatEnabled || cfg.chatWindows == null) {
            return false;
        }

        Minecraft mc = Minecraft.getInstance();
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();

        for (int i = cfg.chatWindows.size() - 1; i >= 0; i--) {
            AddonConfig.ChatFilterWindow w = cfg.chatWindows.get(i);
            if (!w.enabled) continue;
            ensureAnchoredAndClamped(w, sw, sh, i);

            if (mx >= w.x && mx <= w.x + w.width && my >= w.y && my <= w.y + w.height) {
                int clearX = w.x + w.width - 13;
                if (my <= w.y + 13 && mx >= clearX) {
                    clearWindowMessages(w.uid);
                    return true;
                }
                int pinX = w.x + w.width - 26;
                if (my <= w.y + 13 && mx >= pinX && mx < clearX) {
                    w.alwaysVisible = !w.alwaysVisible;
                    cfg.save();
                    return true;
                }
                if (my <= w.y + 13) {
                    draggingUid = w.uid;
                    dragOffsetX = (int) Math.round(mx) - w.x;
                    dragOffsetY = (int) Math.round(my) - w.y;
                    return true;
                }
                if (mx >= w.x + w.width - 10 && my >= w.y + w.height - 10) {
                    resizingUid = w.uid;
                    startResizeW = w.width;
                    startResizeH = w.height;
                    startMouseX = (int) Math.round(mx);
                    startMouseY = (int) Math.round(my);
                    return true;
                }
                return true;
            }
        }
        return false;
    }

    public boolean onChatScreenMouseUp() {
        if (draggingUid != -1 || resizingUid != -1) {
            draggingUid = -1;
            resizingUid = -1;
            if (AddonClient.CONFIG != null) {
                AddonClient.CONFIG.save();
            }
            return true;
        }
        return false;
    }

    public boolean onChatScreenScroll(double mx, double my, double vertical) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.splitChatEnabled || cfg.chatWindows == null) {
            return false;
        }
        int dir = vertical > 0 ? 1 : (vertical < 0 ? -1 : 0);
        if (dir == 0) return false;

        for (int i = cfg.chatWindows.size() - 1; i >= 0; i--) {
            AddonConfig.ChatFilterWindow w = cfg.chatWindows.get(i);
            if (!w.enabled) continue;
            if (mx >= w.x && mx <= w.x + w.width && my >= w.y && my <= w.y + w.height) {
                WindowState st = windowStates.computeIfAbsent(w.uid, k -> new WindowState());
                st.scrollLines = Math.max(0, st.scrollLines + dir * 2);
                return true;
            }
        }
        return false;
    }

    public void renderMiniWindows(GuiGraphicsExtractor gfx, AddonConfig cfg) {
        if (!cfg.splitChatEnabled || cfg.chatWindows == null || cfg.chatWindows.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        boolean chatOpen = (mc.gui != null && mc.gui.screen() instanceof ChatScreen);
        int sw = gfx.guiWidth();
        int sh = gfx.guiHeight();

        if (chatOpen && mc.getWindow() != null) {
            long handle = mc.getWindow().handle();
            boolean lmb = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
            if (!lmb && (draggingUid != -1 || resizingUid != -1)) {
                draggingUid = -1;
                resizingUid = -1;
                cfg.save();
            } else if (lmb) {
                int mx = (int) Math.round(mc.mouseHandler.getScaledXPos(mc.getWindow()));
                int my = (int) Math.round(mc.mouseHandler.getScaledYPos(mc.getWindow()));
                for (AddonConfig.ChatFilterWindow w : cfg.chatWindows) {
                    if (w.uid == draggingUid) {
                        w.x = mx - dragOffsetX;
                        w.y = my - dragOffsetY;
                    } else if (w.uid == resizingUid) {
                        w.width = Math.max(110, Math.min(360, startResizeW + (mx - startMouseX)));
                        w.height = Math.max(48, Math.min(240, startResizeH + (my - startMouseY)));
                    }
                }
            }
        } else {
            draggingUid = -1;
            resizingUid = -1;
        }

        Font font = mc.font;
        long now = System.currentTimeMillis();
        int curMx = (chatOpen && mc.getWindow() != null) ? (int) Math.round(mc.mouseHandler.getScaledXPos(mc.getWindow())) : -999;
        int curMy = (chatOpen && mc.getWindow() != null) ? (int) Math.round(mc.mouseHandler.getScaledYPos(mc.getWindow())) : -999;

        for (int i = 0; i < cfg.chatWindows.size(); i++) {
            AddonConfig.ChatFilterWindow w = cfg.chatWindows.get(i);
            if (!w.enabled) continue;
            ensureAnchoredAndClamped(w, sw, sh, i);

            WindowState st = windowStates.computeIfAbsent(w.uid, k -> new WindowState());

            scratchWrapped.clear();
            List<WrappedLine> wrapped = scratchWrapped;
            int innerW = Math.max(40, w.width - 10);

            for (int mIdx = 0; mIdx < st.entries.size(); mIdx++) {
                MiniEntry e = st.entries.get(mIdx);
                float alpha = 1.0f;
                if (!chatOpen && !w.alwaysVisible) {
                    long age = now - e.timestampMs;
                    if (age >= FADE_TOTAL_MS) continue;
                    if (age > FADE_START_MS) {
                        alpha = 1.0f - (float) (age - FADE_START_MS) / (float) (FADE_TOTAL_MS - FADE_START_MS);
                    }
                }
                List<FormattedCharSequence> parts = e.getWrapped(font, innerW);
                for (int pIdx = 0; pIdx < parts.size(); pIdx++) {
                    wrapped.add(new WrappedLine(parts.get(pIdx), alpha));
                }
            }

            if (!chatOpen && !w.alwaysVisible && wrapped.isEmpty()) {
                continue;
            }

            int headerH = (chatOpen || w.alwaysVisible) ? 14 : 0;
            int bodyY = w.y + headerH;
            int bodyH = w.height - headerH;
            int lineH = 10;
            int maxVisLines = Math.max(1, (bodyH - 4) / lineH);

            if (!chatOpen) {
                st.scrollLines = 0;
            }
            int maxScroll = Math.max(0, wrapped.size() - maxVisLines);
            st.scrollLines = Math.max(0, Math.min(maxScroll, st.scrollLines));

            if (chatOpen) {
                AddonUiTheme.drawSoftShadow(gfx, w.x, w.y, w.width, w.height);
                AddonUiTheme.fillRounded(gfx, w.x, w.y, w.width, w.height, 0xE60B0A0F);
                AddonUiTheme.fillRoundedGrad(gfx, w.x + 1, w.y + 1, w.width - 2, 13, 0xF0240C14, 0xF0140A0E);
                AddonUiTheme.drawRoundedOutline(gfx, w.x, w.y, w.width, w.height, AddonUiTheme.RED_CORE);

                String hdr = "✥ " + w.title + " §7(" + st.entries.size() + ")";
                gfx.text(font, font.plainSubstrByWidth(hdr, w.width - 32), w.x + 5, w.y + 3, AddonUiTheme.WHITE_PURE);

                int pinX = w.x + w.width - 25;
                boolean pinHov = curMx >= pinX && curMx < pinX + 12 && curMy >= w.y && curMy <= w.y + 13;
                gfx.text(font, "•", pinX + 4, w.y + 3, w.alwaysVisible ? AddonUiTheme.RED_BRIGHT : (pinHov ? AddonUiTheme.WHITE_PURE : AddonUiTheme.TEXT_DIM));

                int clrX = w.x + w.width - 12;
                boolean clrHov = curMx >= clrX && curMx <= w.x + w.width && curMy >= w.y && curMy <= w.y + 13;
                gfx.text(font, "✕", clrX + 2, w.y + 3, clrHov ? AddonUiTheme.RED_BRIGHT : AddonUiTheme.TEXT_MUTED);

                gfx.horizontalLine(w.x + w.width - 6, w.x + w.width - 3, w.y + w.height - 2, AddonUiTheme.WHITE_PURE);
                gfx.verticalLine(w.x + w.width - 2, w.y + w.height - 6, w.y + w.height - 3, AddonUiTheme.WHITE_PURE);
            } else if (w.alwaysVisible) {
                AddonUiTheme.fillRounded(gfx, w.x, w.y, w.width, w.height, 0x8A0A090D);
                AddonUiTheme.drawRoundedOutline(gfx, w.x, w.y, w.width, w.height, 0x663A1822);
                gfx.fill(w.x + 1, w.y + 3, w.x + 3, w.y + w.height - 3, AddonUiTheme.RED_CORE);
                gfx.text(font, w.title, w.x + 6, w.y + 3, AddonUiTheme.WHITE_PURE);
            } else {
                int shownCount = Math.min(maxVisLines, wrapped.size());
                int dynH = shownCount * lineH + 6;
                int dynY = w.y + w.height - dynH;
                AddonUiTheme.fillRounded(gfx, w.x, dynY, w.width, dynH, 0x940A090D);
                gfx.fill(w.x + 1, dynY + 2, w.x + 3, w.y + w.height - 2, AddonUiTheme.RED_CORE);
            }

            gfx.enableScissor(w.x + 1, bodyY + 1, w.x + w.width - 1, w.y + w.height - 1);
            if (wrapped.isEmpty() && chatOpen) {
                gfx.centeredText(font, "§8Пусто (" + font.plainSubstrByWidth(w.keywords, Math.max(10, w.width - 36)) + ")",
                        w.x + w.width / 2, bodyY + bodyH / 2 - 4, AddonUiTheme.TEXT_DIM);
            } else {
                int endExclusive = wrapped.size() - st.scrollLines;
                int startInclusive = Math.max(0, endExclusive - maxVisLines);
                int drawY = w.y + w.height - 3 - (endExclusive - startInclusive) * lineH;

                for (int ln = startInclusive; ln < endExclusive; ln++) {
                    WrappedLine wl = wrapped.get(ln);
                    int a = Math.min(255, Math.max(8, Math.round(wl.alpha * 255.0f)));
                    if (a > 12) {
                        int argb = (a << 24) | 0x00FFFFFF;
                        gfx.text(font, wl.text, w.x + 6, drawY, argb);
                    }
                    drawY += lineH;
                }
            }
            gfx.disableScissor();

            if (chatOpen && maxScroll > 0) {
                int barTrackH = bodyH - 4;
                int barH = Math.max(8, barTrackH * maxVisLines / Math.max(1, wrapped.size()));
                int barY = bodyY + 2 + (barTrackH - barH) * (maxScroll - st.scrollLines) / maxScroll;
                gfx.fill(w.x + w.width - 3, barY, w.x + w.width - 1, barY + barH, AddonUiTheme.RED_CORE);
            }
        }
    }
}
