package mod.addon;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AddonRemoteSync {
    public static volatile String API_ENDPOINT = "https://addon-panel.helltrilla.workers.dev/api/heartbeat";

    private static final long HEARTBEAT_INTERVAL_MS = 25_000L;
    private static final long SAMPLE_INTERVAL_MS    = 1_500L;
    private static final long SAVE_FLUSH_MS         = 15_000L;

    private static final Pattern BRACKET_LVL_PATTERN = Pattern.compile("\\[(\\d{1,5})]");
    private static final Pattern TEXT_LVL_PATTERN    = Pattern.compile(
            "(?:уровень|ур\\.?|level|lvl)\\s*[:\\-—»]?\\s*(\\d{1,5})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // Matches Clan Points lines in Scoreboard, /clan GUI lore, and Server Chat
    private static final Pattern CLAN_POINTS_STRICT_PATTERN = Pattern.compile(
            "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|ваш\\s+вклад|личный\\s+вклад|вклад\\s+в\\s+клан|очков\\s+клана|\\bко)\\s*[:\\-—»]?\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?|млрд\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    // Inside a player's own head lore in /clan menu, simpler labels like "Очки: 450" / "Вклад: 450" also appear
    private static final Pattern PLAYER_SLOT_POINTS_PATTERN = Pattern.compile(
            "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|вклад\\S*|заработан\\S*\\s*очк\\S*|очков|очки|\\bко)\\s*[:\\-—»]?\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // Matches Server Scoreboard mined blocks lines (e.g. "Блоков: 245 810", "Вскопано: 1.42M")
    private static final Pattern BLOCKS_MINED_PATTERN = Pattern.compile(
            "(?:вскопан\\S*(?:\\s+блок\\S*)?|добыт\\S*\\s+блок\\S*|блок(?:ов|и))\\s*[:\\-—»]?\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?|млрд\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // Filters out normal player chat messages ("[G] [140] Player: text" or "<Player> text") to prevent chat spoofing
    private static final Pattern PLAYER_CHAT_SENDER_PATTERN = Pattern.compile(
            "^(?:\\[[^\\]]{1,24}]\\s*)*<?[A-Za-z0-9_]{3,16}>?\\s*[:»>].*"
    );

    private static final int[] WATCHED_KEYS = {
            GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_S, GLFW.GLFW_KEY_D,
            GLFW.GLFW_KEY_SPACE, GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_LEFT_CONTROL,
            GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_T,
            GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_ESCAPE,
            GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4,
            GLFW.GLFW_KEY_5, GLFW.GLFW_KEY_6, GLFW.GLFW_KEY_7, GLFW.GLFW_KEY_8, GLFW.GLFW_KEY_9
    };

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "addon-remote-sync");
        t.setDaemon(true);
        return t;
    });

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .build();

    private static final AtomicBoolean requestInFlight   = new AtomicBoolean(false);
    private static final AtomicBoolean forcePointsFlag   = new AtomicBoolean(false);
    private static final AtomicLong    sessionBlocks     = new AtomicLong(0L);
    private static volatile boolean    configDirty       = false;
    private static long                lastConfigSaveMs  = 0L;

    private static volatile boolean checkedOnce      = false;
    private static volatile boolean lastConnectionOk = false;

    private static volatile String  cachedNick        = "";
    private static volatile boolean cachedInWorld     = false;
    private static volatile String  cachedServerIp    = "";
    private static volatile int     cachedPlayerLevel = 0;

    // Real physical human input tracking for accurate AFK minutes
    private static volatile long lastHumanActivityMs = System.currentTimeMillis();
    private static float         prevPlayerYaw       = Float.NaN;
    private static float         prevPlayerPitch     = Float.NaN;
    private static double        prevCursorX         = Double.NaN;
    private static double        prevCursorY         = Double.NaN;
    private static final double[] cursorXBuf         = new double[1];
    private static final double[] cursorYBuf         = new double[1];

    private static long lastHeartbeatMs = 0L;
    private static long lastSampleMs    = 0L;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (configDirty && AddonClient.CONFIG != null) {
                try {
                    AddonClient.CONFIG.save();
                } catch (Exception ignored) {
                }
            }
            AddonConfig cfg = AddonClient.CONFIG;
            String nick = cachedNick;
            if (cfg != null && cfg.clanShareConfirmed && nick != null && !nick.isBlank()) {
                sendSyncBlocking(nick, false, cachedServerIp, cachedPlayerLevel,
                        getClanPoints(), false, getTotalBlocksMined(), 0, true);
            }
        }, "addon-remote-bye"));
    }

    private AddonRemoteSync() {
    }

    public static boolean isCheckedOnce() {
        return checkedOnce;
    }

    public static boolean isLastConnectionOk() {
        return lastConnectionOk;
    }

    public static String getCurrentNick() {
        return cachedNick;
    }

    public static int getDetectedLevel() {
        return cachedPlayerLevel;
    }

    public static long getClanPoints() {
        AddonConfig cfg = AddonClient.CONFIG;
        return cfg != null ? Math.max(0L, cfg.cachedClanPoints) : 0L;
    }

    public static void setManualClanPoints(long pts) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            cfg.cachedClanPoints = Math.max(0L, Math.min(2_000_000_000L, pts));
            cfg.save();
            forcePointsFlag.set(true);
            triggerImmediateSync();
        }
    }

    public static long getTotalBlocksMined() {
        AddonConfig cfg = AddonClient.CONFIG;
        return cfg != null ? Math.max(0L, cfg.totalBlocksMined) : sessionBlocks.get();
    }

    public static long getSessionBlocksMined() {
        return sessionBlocks.get();
    }

    public static int getAfkMinutes() {
        if (!cachedInWorld) return 0;
        long idleMs = Math.max(0L, System.currentTimeMillis() - lastHumanActivityMs);
        return (int) (idleMs / 60_000L);
    }

    public static int getAfkSeconds() {
        if (!cachedInWorld) return 0;
        long idleMs = Math.max(0L, System.currentTimeMillis() - lastHumanActivityMs);
        return (int) (idleMs / 1000L);
    }

    public static void recordHumanActivity() {
        lastHumanActivityMs = System.currentTimeMillis();
    }

    public static void onLocalBlockMined() {
        sessionBlocks.incrementAndGet();
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            cfg.totalBlocksMined = Math.max(0L, cfg.totalBlocksMined) + 1L;
            configDirty = true;
        }
    }

    public static boolean requestClanScanInGame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && mc.player.connection != null) {
            mc.player.connection.sendCommand("clan");
            return true;
        }
        return false;
    }

    public static void triggerImmediateSync() {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.clanShareConfirmed) {
            return;
        }
        lastHeartbeatMs = 0L;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            sampleGameContext(mc);
            dispatchHeartbeatAsync(false);
        }
    }

    public static void sendOptOutOfflinePing() {
        String nick = cachedNick;
        if (nick == null || nick.isBlank()) return;
        checkedOnce = false;
        lastConnectionOk = false;
        EXECUTOR.execute(() -> sendSyncBlocking(
                nick, false, cachedServerIp, cachedPlayerLevel,
                getClanPoints(), false, getTotalBlocksMined(), 0, true
        ));
    }

    public static void onFrame(Minecraft mc) {
        if (mc == null) return;
        long now = System.currentTimeMillis();

        pollHardwareHumanActivity(mc, now);

        if (configDirty && now - lastConfigSaveMs >= SAVE_FLUSH_MS) {
            lastConfigSaveMs = now;
            configDirty = false;
            if (AddonClient.CONFIG != null) {
                AddonClient.CONFIG.save();
            }
        }

        if (now - lastSampleMs >= SAMPLE_INTERVAL_MS || cachedNick.isEmpty()) {
            lastSampleMs = now;
            sampleGameContext(mc);
        }

        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null && cfg.clanShareConfirmed) {
            if (now - lastHeartbeatMs >= HEARTBEAT_INTERVAL_MS && !cachedNick.isEmpty()) {
                lastHeartbeatMs = now;
                dispatchHeartbeatAsync(false);
            }
        }
    }

    private static void pollHardwareHumanActivity(Minecraft mc, long now) {
        if (mc.player != null) {
            float yaw = mc.player.getYRot();
            float pitch = mc.player.getXRot();
            if (!Float.isNaN(prevPlayerYaw) && (Math.abs(yaw - prevPlayerYaw) > 0.08f || Math.abs(pitch - prevPlayerPitch) > 0.08f)) {
                lastHumanActivityMs = now;
            }
            prevPlayerYaw = yaw;
            prevPlayerPitch = pitch;
        } else {
            prevPlayerYaw = Float.NaN;
            prevPlayerPitch = Float.NaN;
        }

        if (mc.getWindow() == null || !mc.isWindowActive()) return;
        long win = mc.getWindow().handle();
        if (win == 0L) return;

        GLFW.glfwGetCursorPos(win, cursorXBuf, cursorYBuf);
        if (!Double.isNaN(prevCursorX)
                && (Math.abs(cursorXBuf[0] - prevCursorX) > 1.5 || Math.abs(cursorYBuf[0] - prevCursorY) > 1.5)) {
            lastHumanActivityMs = now;
        }
        prevCursorX = cursorXBuf[0];
        prevCursorY = cursorYBuf[0];

        if (GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_MIDDLE) == GLFW.GLFW_PRESS) {
            lastHumanActivityMs = now;
            return;
        }

        for (int key : WATCHED_KEYS) {
            if (GLFW.glfwGetKey(win, key) == GLFW.GLFW_PRESS) {
                lastHumanActivityMs = now;
                return;
            }
        }
    }

    private static void sampleGameContext(Minecraft mc) {
        String nick = "";
        if (mc.player != null && mc.player.getGameProfile() != null && mc.player.getGameProfile().name() != null) {
            nick = mc.player.getGameProfile().name();
        } else if (mc.getUser() != null && mc.getUser().getName() != null) {
            nick = mc.getUser().getName();
        }
        if (nick != null && !nick.isBlank()) {
            if (!nick.equalsIgnoreCase(cachedNick)) {
                cachedPlayerLevel = 0;
                lastHeartbeatMs = 0L;
            }
            cachedNick = nick.trim();
        }

        boolean wasInWorld = cachedInWorld;
        boolean inWorld = (mc.level != null && mc.player != null);
        cachedInWorld = inWorld;
        if (inWorld && !wasInWorld) {
            lastHumanActivityMs = System.currentTimeMillis();
        }

        if (inWorld) {
            ServerData sd = mc.getCurrentServer();
            if (sd != null && sd.ip != null && !sd.ip.isBlank()) {
                cachedServerIp = sd.ip.trim();
            } else if (mc.isLocalServer()) {
                cachedServerIp = "Singleplayer";
            }

            List<String> sbLines = collectScoreboardLines(mc);

            int lvl = detectPlayerLevel(mc, cachedNick, sbLines);
            if (lvl > 0) {
                cachedPlayerLevel = lvl;
            }

            scanScoreboardStats(sbLines);
            scanOpenContainerForClanPoints(mc, cachedNick);
        }
    }

    private static List<String> collectScoreboardLines(Minecraft mc) {
        List<String> lines = new ArrayList<>(20);
        if (mc.level == null) return lines;
        Scoreboard sb = mc.level.getScoreboard();
        if (sb == null) return lines;

        Objective sidebar = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar != null) {
            String title = AddonChatManager.stripFormatting(sidebar.getDisplayName().getString()).trim();
            if (!title.isEmpty()) lines.add(title);

            Collection<PlayerScoreEntry> scores = sb.listPlayerScores(sidebar);
            for (PlayerScoreEntry entry : scores) {
                if (entry == null) continue;
                if (entry.display() != null) {
                    String d = AddonChatManager.stripFormatting(entry.display().getString()).trim();
                    if (!d.isEmpty()) lines.add(d);
                }
                String owner = entry.owner();
                if (owner != null && !owner.isEmpty()) {
                    PlayerTeam team = sb.getPlayersTeam(owner);
                    Component formatted = PlayerTeam.formatNameForTeam(team, Component.literal(owner));
                    String s = AddonChatManager.stripFormatting(formatted.getString()).trim();
                    if (!s.isEmpty()) lines.add(s);
                }
            }
        }

        for (PlayerTeam team : sb.getPlayerTeams()) {
            String line = AddonChatManager.stripFormatting(
                    team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString()
            ).trim();
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static void scanScoreboardStats(List<String> sbLines) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || sbLines.isEmpty()) return;

        for (String line : sbLines) {
            Matcher pm = CLAN_POINTS_STRICT_PATTERN.matcher(line);
            if (pm.find()) {
                long pts = parseCompactNumber(pm.group(1));
                if (pts >= 0 && pts != cfg.cachedClanPoints) {
                    cfg.cachedClanPoints = pts;
                    configDirty = true;
                }
            }

            Matcher bm = BLOCKS_MINED_PATTERN.matcher(line);
            if (bm.find()) {
                long blocks = parseCompactNumber(bm.group(1));
                if (blocks > cfg.totalBlocksMined) {
                    cfg.totalBlocksMined = blocks;
                    configDirty = true;
                }
            }
        }
    }

    private static void scanOpenContainerForClanPoints(Minecraft mc, String playerNick) {
        if (mc.player == null) return;
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || menu.slots == null) return;

        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return;

        String nickLow = playerNick != null ? playerNick.toLowerCase(Locale.ROOT) : "";
        long personalFound = -1L;
        long generalFound  = -1L;

        for (Slot slot : menu.slots) {
            if (slot == null || !slot.hasItem()) continue;
            // Skip player's own 36 inventory slots at bottom when scanning server chest top area if container has > 36 slots
            if (menu.slots.size() > 36 && slot.container == mc.player.getInventory()) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) continue;

            String title = AddonChatManager.stripFormatting(stack.getHoverName().getString()).trim();
            boolean isSelfHead = !nickLow.isEmpty() && title.toLowerCase(Locale.ROOT).contains(nickLow);

            Matcher tm = CLAN_POINTS_STRICT_PATTERN.matcher(title);
            if (tm.find()) {
                long val = parseCompactNumber(tm.group(1));
                if (val >= 0) generalFound = val;
            }

            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null && lore.lines() != null) {
                for (Component lc : lore.lines()) {
                    if (lc == null) continue;
                    String line = AddonChatManager.stripFormatting(lc.getString()).trim();
                    if (line.isEmpty()) continue;

                    if (isSelfHead) {
                        Matcher sm = PLAYER_SLOT_POINTS_PATTERN.matcher(line);
                        if (sm.find()) {
                            long val = parseCompactNumber(sm.group(1));
                            if (val >= 0) personalFound = val;
                        }
                    }
                    Matcher gm = CLAN_POINTS_STRICT_PATTERN.matcher(line);
                    if (gm.find()) {
                        long val = parseCompactNumber(gm.group(1));
                        if (val >= 0) generalFound = val;
                    }
                }
            }
        }

        long chosen = personalFound >= 0 ? personalFound : generalFound;
        if (chosen >= 0 && chosen != cfg.cachedClanPoints) {
            cfg.cachedClanPoints = chosen;
            configDirty = true;
        }
    }

    public static void inspectIncomingChat(String plain) {
        if (plain == null || plain.length() < 4 || plain.length() > 260) return;
        // Ignore player-authored chat messages so other players cannot spoof stats in chat
        if (PLAYER_CHAT_SENDER_PATTERN.matcher(plain).matches()) {
            return;
        }
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return;

        Matcher pm = CLAN_POINTS_STRICT_PATTERN.matcher(plain);
        if (pm.find()) {
            long pts = parseCompactNumber(pm.group(1));
            if (pts >= 0 && pts != cfg.cachedClanPoints) {
                cfg.cachedClanPoints = pts;
                configDirty = true;
            }
        }
    }

    public static long parseCompactNumber(String raw) {
        if (raw == null || raw.isBlank()) return -1L;
        String s = raw.trim().toLowerCase(Locale.ROOT)
                .replace("\u00a0", "")
                .replace(" ", "");
        double mult = 1.0;
        if (s.endsWith("млрд") || s.endsWith("млрд.")) {
            mult = 1_000_000_000.0;
            s = s.replaceAll("млрд\\.?", "");
        } else if (s.endsWith("млн") || s.endsWith("млн.")) {
            mult = 1_000_000.0;
            s = s.replaceAll("млн\\.?", "");
        } else if (s.endsWith("тыс") || s.endsWith("тыс.")) {
            mult = 1_000.0;
            s = s.replaceAll("тыс\\.?", "");
        } else if (s.endsWith("b") || s.endsWith("б")) {
            mult = 1_000_000_000.0;
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("m") || s.endsWith("м")) {
            mult = 1_000_000.0;
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("k") || s.endsWith("к")) {
            mult = 1_000.0;
            s = s.substring(0, s.length() - 1);
        }

        if (s.isEmpty()) return -1L;

        if (mult > 1.0) {
            s = s.replace(',', '.');
            try {
                double val = Double.parseDouble(s);
                return val >= 0 ? Math.round(val * mult) : -1L;
            } catch (NumberFormatException e) {
                return -1L;
            }
        } else {
            String digitsOnly = s.replace(".", "").replace(",", "");
            try {
                long val = Long.parseLong(digitsOnly);
                return val >= 0 ? val : -1L;
            } catch (NumberFormatException e) {
                return -1L;
            }
        }
    }

    private static int detectPlayerLevel(Minecraft mc, String rawNick, List<String> sbLines) {
        if (mc.player == null || mc.level == null) return 0;

        Component disp = mc.player.getDisplayName();
        if (disp != null) {
            int parsed = parseBracketOrTextLevel(disp.getString(), rawNick);
            if (parsed > 0) return parsed;
        }

        ClientPacketListener conn = mc.getConnection();
        if (conn != null) {
            PlayerInfo info = conn.getPlayerInfo(mc.player.getUUID());
            if (info != null) {
                if (info.getTabListDisplayName() != null) {
                    int parsed = parseBracketOrTextLevel(info.getTabListDisplayName().getString(), rawNick);
                    if (parsed > 0) return parsed;
                }
                if (info.getTeam() != null) {
                    String teamStr = info.getTeam().getPlayerPrefix().getString() + " " + info.getTeam().getPlayerSuffix().getString();
                    int parsed = parseBracketOrTextLevel(teamStr, rawNick);
                    if (parsed > 0) return parsed;
                }
            }
        }

        for (String line : sbLines) {
            Matcher m = TEXT_LVL_PATTERN.matcher(line);
            if (m.find()) {
                int val = safeParsePositiveInt(m.group(1));
                if (val > 0) return val;
            }
        }

        if (mc.player.experienceLevel > 0) {
            return mc.player.experienceLevel;
        }
        return 0;
    }

    private static int parseBracketOrTextLevel(String rawFormatted, String rawNick) {
        if (rawFormatted == null || rawFormatted.isEmpty()) return 0;
        String clean = AddonChatManager.stripFormatting(rawFormatted);
        if (rawNick != null && !rawNick.isEmpty()) {
            clean = clean.replace(rawNick, " ");
        }

        Matcher tm = TEXT_LVL_PATTERN.matcher(clean);
        if (tm.find()) {
            int v = safeParsePositiveInt(tm.group(1));
            if (v > 0) return v;
        }

        int bestBracket = 0;
        Matcher bm = BRACKET_LVL_PATTERN.matcher(clean);
        while (bm.find()) {
            int v = safeParsePositiveInt(bm.group(1));
            if (v > 0) {
                bestBracket = v;
            }
        }
        return bestBracket;
    }

    private static int safeParsePositiveInt(String s) {
        try {
            int v = Integer.parseInt(s);
            return v > 0 ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void dispatchHeartbeatAsync(boolean closing) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.clanShareConfirmed) return;
        String nick = cachedNick;
        if (nick == null || nick.isBlank()) return;
        if (!requestInFlight.compareAndSet(false, true)) return;

        final boolean inWorld      = cachedInWorld;
        final String  serverIp     = cachedServerIp;
        final int     level        = cachedPlayerLevel;
        final long    clanPoints   = getClanPoints();
        final boolean forcePoints  = forcePointsFlag.getAndSet(false);
        final long    blocksMined  = getTotalBlocksMined();
        final int     afkMinutes   = getAfkMinutes();

        EXECUTOR.execute(() -> {
            try {
                sendSyncBlocking(nick, inWorld, serverIp, level, clanPoints, forcePoints, blocksMined, afkMinutes, closing);
            } finally {
                requestInFlight.set(false);
            }
        });
    }

    private static void sendSyncBlocking(String nick, boolean inWorld, String serverIp, int level,
                                         long clanPoints, boolean forceClanPoints, long blocksMined, int afkMinutes, boolean closing) {
        String endpoint = API_ENDPOINT;
        if (endpoint == null || endpoint.isBlank()) return;

        try {
            AddonConfig cfg = AddonClient.CONFIG;
            JsonObject payload = new JsonObject();
            payload.addProperty("nick", nick);
            payload.addProperty("inWorld", inWorld);
            payload.addProperty("closing", closing);
            payload.addProperty("server", serverIp != null ? serverIp : "");
            payload.addProperty("level", level);
            payload.addProperty("clanPoints", clanPoints);
            payload.addProperty("forceClanPoints", forceClanPoints);
            payload.addProperty("blocksMined", blocksMined);
            payload.addProperty("afkMinutes", afkMinutes);
            if (cfg != null) {
                payload.addProperty("hasContacts", true);
                payload.addProperty("telegram", cfg.contactTelegram != null ? cfg.contactTelegram.trim() : "");
                payload.addProperty("discord", cfg.contactDiscord != null ? cfg.contactDiscord.trim() : "");
            }

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(6))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("User-Agent", "Addon/26.2")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                if (obj.has("ok") && obj.get("ok").getAsBoolean()) {
                    checkedOnce = true;
                    lastConnectionOk = true;
                    return;
                }
            }
            lastConnectionOk = false;
            checkedOnce = true;
        } catch (Exception ignored) {
            lastConnectionOk = false;
            checkedOnce = true;
        }
    }
}
