package mod.addon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public class AddonMacroManager {
    private final Map<Integer, Boolean> prevBindDown = new HashMap<>();

    private boolean wasAutoEnabled  = false;
    private double  lastIntervalMin = -1.0;
    private long    nextAutoMsgMs   = 0L;

    public void reset() {
        prevBindDown.clear();
        wasAutoEnabled = false;
        nextAutoMsgMs = 0L;
    }

    public void onFrame(Minecraft client, AddonConfig cfg) {
        if (client.player == null || client.level == null) {
            prevBindDown.clear();
            wasAutoEnabled = false;
            return;
        }

        if (client.gui != null && client.gui.screen() == null && client.isWindowActive() && client.getWindow() != null) {
            long win = client.getWindow().handle();
            for (int i = 0; i < cfg.commandBinds.size(); i++) {
                AddonConfig.CommandBind bind = cfg.commandBinds.get(i);
                if (!bind.enabled || bind.keyCode == 0 || bind.command == null || bind.command.isBlank()) {
                    prevBindDown.put(i, false);
                    continue;
                }

                boolean down = AddonClient.isBindDown(win, bind.keyCode);
                boolean wasDown = prevBindDown.getOrDefault(i, false);
                if (down && !wasDown) {
                    sendCommandOrChat(client, bind.command);
                }
                prevBindDown.put(i, down);
            }
        } else {
            prevBindDown.clear();
        }

        if (!cfg.autoMsgEnabled || cfg.autoMsgText == null || cfg.autoMsgText.isBlank()) {
            wasAutoEnabled = false;
            return;
        }

        long now = System.currentTimeMillis();
        if (!wasAutoEnabled) {
            wasAutoEnabled = true;
            lastIntervalMin = cfg.autoMsgIntervalMin;
            scheduleNext(now, cfg);
            return;
        }

        if (Math.abs(cfg.autoMsgIntervalMin - lastIntervalMin) > 0.01) {
            lastIntervalMin = cfg.autoMsgIntervalMin;
            long maxTarget = now + computeIntervalMs(cfg);
            if (nextAutoMsgMs > maxTarget) {
                nextAutoMsgMs = maxTarget;
            }
        }

        if (now >= nextAutoMsgMs) {
            sendPlainChatOnly(client, cfg.autoMsgText);
            scheduleNext(now, cfg);
        }
    }

    private long computeIntervalMs(AddonConfig cfg) {
        long baseMs = Math.round(cfg.autoMsgIntervalMin * 60_000.0);
        long jitterMs = 0L;
        if (cfg.autoMsgJitterSec > 0) {
            jitterMs = ThreadLocalRandom.current().nextLong(
                    -cfg.autoMsgJitterSec * 1000L,
                    cfg.autoMsgJitterSec * 1000L + 1L
            );
        }
        return Math.max(5_000L, baseMs + jitterMs);
    }

    private void scheduleNext(long nowMs, AddonConfig cfg) {
        nextAutoMsgMs = nowMs + computeIntervalMs(cfg);
    }

    public String formatCountdown(AddonConfig cfg) {
        if (!cfg.autoMsgEnabled || !wasAutoEnabled) {
            int totalSec = (int) Math.round(cfg.autoMsgIntervalMin * 60.0);
            return String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60);
        }
        long remMs = Math.max(0L, nextAutoMsgMs - System.currentTimeMillis());
        long totalSec = (remMs + 999L) / 1000L;
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L);
    }

    public int countActiveBinds(AddonConfig cfg) {
        int c = 0;
        for (AddonConfig.CommandBind b : cfg.commandBinds) {
            if (b.enabled && b.keyCode != 0 && b.command != null && !b.command.isBlank()) {
                c++;
            }
        }
        return c;
    }

    public static boolean sendPlainChatOnly(Minecraft client, String raw) {
        if (client == null || client.player == null || raw == null) return false;
        String trimmed = raw.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) return false;

        ClientPacketListener conn = client.getConnection();
        if (conn == null) return false;
        conn.sendChat(trimmed);
        return true;
    }

    public static boolean sendCommandOrChat(Minecraft client, String raw) {
        if (client == null || client.player == null || raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;

        ClientPacketListener conn = client.getConnection();
        if (conn == null) return false;

        if (trimmed.startsWith("/")) {
            String cmd = trimmed.substring(1).trim();
            if (cmd.isEmpty()) return false;
            conn.sendCommand(cmd);
        } else {
            conn.sendChat(trimmed);
        }
        return true;
    }
}
