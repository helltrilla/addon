package mod.addon;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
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
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;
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

    private record BossContributionEvent(String nick, String boss, long points, long capturedAtMs, int burstSeq) {
    }

    private record BossDefenseEvent(String defenderClan, String boss, String attackerClan, long capturedAtMs) {
    }

    private static final Pattern BRACKET_LVL_PATTERN = Pattern.compile("\\[(\\d{1,5})]");
    private static final Pattern TEXT_LVL_PATTERN    = Pattern.compile(
            "(?:уровень|ур\\.?|level|lvl)\\s*[:\\-—»]?\\s*(\\d{1,5})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // 1. Incremental Boss Drop Chat Patterns (e.g. "+ 78 очков клана", "+76 клановых очков", "+120 кланового золота")
    private static final String DROP_NUM_AND_ICON =
            "([0-9][0-9.,]*(?:\\s[0-9]{3})*)\\s*(?:[^0-9A-Za-zА-Яа-яЁё+\\-\\n]{0,4}\\s*)?";

    private static final Pattern CHAT_POINTS_DROP_PATTERN = Pattern.compile(
            "(?:\\+\\s*|(?:получен\\S*|начислен\\S*|заработан\\S*|выпал\\S*)\\s*:?\\s*\\+?\\s*)"
                    + DROP_NUM_AND_ICON
                    + "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|к\\.?\\s*о\\.?(?=$|[\\s,!.)\\]]))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern CHAT_CLAN_GOLD_DROP_PATTERN = Pattern.compile(
            "(?:\\+\\s*|(?:получен\\S*|начислен\\S*|заработан\\S*|выпал\\S*)\\s*:?\\s*\\+?\\s*)"
                    + DROP_NUM_AND_ICON
                    + "(?:кланов\\S*\\s+золот\\S*|золот\\S*\\s+клана)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern CHAT_BOSS_BURST_GOLD_PATTERN = Pattern.compile(
            "(?:\\+\\s*|(?:получен\\S*|начислен\\S*|заработан\\S*|выпал\\S*)\\s*:?\\s*\\+?\\s*)"
                    + DROP_NUM_AND_ICON
                    + "золот(?:а|о)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    // Matches "Ваша награда за убийство босса \"Адский слизень\" (1917 🗡):" as well as other boss defeat lines
    private static final Pattern CHAT_BOSS_DEFEAT_PATTERN = Pattern.compile(
            "(?:награда\\s+за\\s+убийство\\s+босса|за\\s+убийство\\s+босса|вы\\s+(?:убили|одолели)\\s+босса|босс\\s+(?:.+\\s+)?(?:был\\s+)?(?:повержен|убит)|убит\\s+босс|участие\\s+в\\s+убийстве\\s+босса)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // 1b. Boss Clan Points Contribution Chat Patterns (e.g. "Nick отдал 500 клановых очков в босса \"Название\"")
    private static final String CONTRIB_PREFIX =
            "^(?:(?:\\[[^\\]]{1,24}]|[!•▪▸»>|]|(?:клан|босс|рейд|система)\\s*[:»>|\\-])\\s*)*(?:игрок\\s+)?";
    private static final String CONTRIB_ACTOR = "(вы|[A-Za-z0-9_]{3,16})";
    private static final String CONTRIB_VERB =
            "\\s+(?:отдал[аи]?|вложил[аи]?|влил[аи]?|вн[её]с(?:ла|ли)?|пожертвовал[аи]?|передал[аи]?|потратил[аи]?)\\s+";
    private static final String CONTRIB_NUM =
            "([0-9][0-9.,]*(?:\\s[0-9]{3})*(?:\\s*(?:[kкmм]|тыс\\.?))?)";
    private static final String CONTRIB_ICON_OPT =
            "\\s*(?:[^0-9A-Za-zА-Яа-яЁё+\\-\\n\"«»]{0,4}\\s*)?";
    private static final String CONTRIB_UNIT =
            "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|к\\.?\\s*о\\.?|очк(?:ов|а|и|о))";
    private static final String CONTRIB_TO_BOSS =
            "(?:(?:в|на|для)\\s+)?(?:кланов\\S*\\s+|рейдов\\S*\\s+)?босс(?:а|у)\\s+";
    private static final String CONTRIB_BOSS_END =
            "(?:\"([^\"]{1,56})\"|«([^»]{1,56})»|“([^”]{1,56})”|'([^']{1,56})'|\\[([^\\]]{1,56})]|([A-Za-zА-Яа-яЁё0-9][A-Za-zА-Яа-яЁё0-9 _\\-]{1,42}?))(?=$|\\s*[!.,;(])";
    private static final String CONTRIB_BOSS_MID =
            "(?:\"([^\"]{1,56})\"|«([^»]{1,56})»|“([^”]{1,56})”|'([^']{1,56})'|\\[([^\\]]{1,56})]|([A-Za-zА-Яа-яЁё0-9][A-Za-zА-Яа-яЁё0-9 _\\-]{1,42}?))";

    private static final Pattern BOSS_CONTRIB_PAT_A1 = Pattern.compile(
            CONTRIB_PREFIX + CONTRIB_ACTOR + CONTRIB_VERB + CONTRIB_NUM + CONTRIB_ICON_OPT + CONTRIB_UNIT + "\\s+" + CONTRIB_TO_BOSS + CONTRIB_BOSS_END,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BOSS_CONTRIB_PAT_A2 = Pattern.compile(
            CONTRIB_PREFIX + CONTRIB_ACTOR + CONTRIB_VERB + CONTRIB_UNIT + "\\s*[:(\\-—]?\\s*" + CONTRIB_NUM + "\\)?\\s+" + CONTRIB_TO_BOSS + CONTRIB_BOSS_END,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BOSS_CONTRIB_PAT_B1 = Pattern.compile(
            CONTRIB_PREFIX + CONTRIB_ACTOR + CONTRIB_VERB + CONTRIB_TO_BOSS + CONTRIB_BOSS_MID + "\\s*[:\\-—]?\\s*" + CONTRIB_NUM + CONTRIB_ICON_OPT + CONTRIB_UNIT,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BOSS_CONTRIB_PAT_B2 = Pattern.compile(
            CONTRIB_PREFIX + CONTRIB_ACTOR + CONTRIB_VERB + CONTRIB_UNIT + "\\s+" + CONTRIB_TO_BOSS + CONTRIB_BOSS_MID + "\\s*[:(\\-—]\\s*" + CONTRIB_NUM + "\\)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // 1c. Boss Defense Broadcast Pattern (e.g. "Клан vVeny защитил босса Кобольд от клана Fleas!")
    private static final Pattern BOSS_DEFENSE_PATTERN = Pattern.compile(
            "^(?:(?:\\[[^\\]]{1,24}]|[!•▪▸»>|])\\s*)*клан\\s+[\"«\\[]?([A-Za-zА-Яа-яЁё0-9_\\-]{2,24})[\"»\\]]?\\s+защитил\\s+(?:(?:кланов\\S*|рейдов\\S*)\\s+)?босса\\s+(.+?)\\s+от\\s+клана\\s+[\"«\\[]?([A-Za-zА-Яа-яЁё0-9_\\-]{2,24})[\"»\\]]?\\s*[!.]?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // 2. Total / In-Game Statistics GUI & /clan Member List Patterns
    // Exact /clan "Список участников клана" row: "[Сов.] <icon> Terpila [Ур. 600] (+) 141401 (3366)"
    private static final Pattern CLAN_MEMBER_ROSTER_LINE_PATTERN = Pattern.compile(
            "([A-Za-z0-9_]{3,16})\\s*\\[Ур\\.\\s*(\\d{1,5})]\\s*\\(([^)]+)\\)\\s*(\\d[\\d\\s.,]*)\\s*\\((\\d[\\d\\s.,]*)\\)\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern TOTAL_POINTS_LINE_PATTERN = Pattern.compile(
            "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|ваш\\s+вклад|личный\\s+вклад|вклад\\s+в\\s+клан|заработан\\S*\\s+(?:кланов\\S*\\s+)?очк\\S*|\\bк\\.?\\s*о\\.?)\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?|млрд\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern SELF_SLOT_POINTS_PATTERN = Pattern.compile(
            "(?:кланов\\S*\\s+очк\\S*|очк\\S*\\s+клана|вклад\\S*|заработан\\S*\\s*очк\\S*|очков|очки|\\bк\\.?\\s*о\\.?)\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern TOTAL_GOLD_LINE_PATTERN = Pattern.compile(
            "(?:кланов\\S*\\s+золот\\S*|золот\\S*\\s+клана|заработан\\S*\\s+(?:кланов\\S*\\s+)?золот\\S*|вклад\\s+золот\\S*|внесено\\s+золот\\S*)\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?|млрд\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BOSSES_KILLED_STRICT_PATTERN = Pattern.compile(
            "(?:убит\\S*\\s+босс\\S*|босс\\S*\\s+убит\\S*|побежден\\S*\\s+босс\\S*|босс\\S*\\s+побежден\\S*|рейдов\\S*\\s+босс\\S*)\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BOSSES_KILLED_SHORT_PATTERN = Pattern.compile(
            "^\\s*(?:[•▪▸\\-*]\\s*)?босс(?:ов|ы)\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern BLOCKS_MINED_PATTERN = Pattern.compile(
            "(?:вскопан\\S*(?:\\s+блок\\S*)?|добыт\\S*\\s+блок\\S*|сломан\\S*\\s+блок\\S*|блок(?:ов|и))\\s*[:\\-—»]\\s*([0-9][0-9\\s.,]*\\s*(?:[kкmмbб]|тыс\\.?|млн\\.?|млрд\\.?)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // Anti-spoof: filters out player-authored chat lines (global/local/clan/PM)
    private static final Pattern PLAYER_CHAT_SENDER_PATTERN = Pattern.compile(
            "^(?:\\[[^\\]]{1,28}]\\s*)*(?:[А-Яа-яЁёA-Za-z0-9_]{2,20}\\s+){0,2}<?[A-Za-z0-9_]{3,16}>?\\s*(?:[:»>]|->|шепчет)\\s+.*"
    );

    private static final int[] WATCHED_KEYS = {
            GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_S, GLFW.GLFW_KEY_D,
            GLFW.GLFW_KEY_SPACE, GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_LEFT_CONTROL,
            GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_T,
            GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_ESCAPE,
            GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4,
            GLFW.GLFW_KEY_5, GLFW.GLFW_KEY_6, GLFW.GLFW_KEY_7, GLFW.GLFW_KEY_8,
            GLFW.GLFW_KEY_9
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
    private static final AtomicBoolean forceOverwriteFlg = new AtomicBoolean(false);
    private static final AtomicLong    sessionBlocks     = new AtomicLong(0L);
    private static final AtomicLong    sessionClanPoints = new AtomicLong(0L);
    private static final AtomicLong    sessionClanGold   = new AtomicLong(0L);
    private static final AtomicLong    sessionBosses     = new AtomicLong(0L);

    private static final ConcurrentLinkedDeque<BossContributionEvent> PENDING_CONTRIBUTIONS = new ConcurrentLinkedDeque<>();
    private static final ConcurrentLinkedDeque<BossDefenseEvent>      PENDING_DEFENSES      = new ConcurrentLinkedDeque<>();
    private static final List<BossContributionEvent> RECENT_CONTRIB_BURSTS = new ArrayList<>();
    private static volatile long    pendingContribFlushAtMs = 0L;
    private static volatile String  lastContribNick         = "";
    private static volatile String  lastContribBoss         = "";
    private static volatile long    lastContribPoints       = 0L;
    private static volatile long    lastContribMs           = 0L;
    private static volatile boolean lastContribWasSelfWord  = false;
    private static volatile String  lastDefenseSig          = "";
    private static volatile long    lastDefenseMs           = 0L;
    private static volatile boolean explicitClanScanPending = false;

    private static volatile boolean configDirty      = false;
    private static long             lastConfigSaveMs = 0L;

    // Boss reward burst correlation timestamps (filters out trash mini-bosses that drop 0 clan points!)
    private static volatile long    lastBossKillMsgMs       = 0L;
    private static volatile long    lastClanPointsDropMs    = 0L;
    private static volatile long    lastCountedBossKillMs   = 0L;
    private static volatile boolean pendingUncountedBossMsg = false;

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
                        getClanPoints(), cfg.shareClanPoints,
                        getClanGold(), cfg.shareClanGold,
                        getBossesKilled(), false, getTotalBlocksMined(), 0, true);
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

    // Moscow is permanently UTC+3, so 03:00:00 MSK === 00:00:00 UTC!
    public static long getCurrentMsk3amDayKey(long utcMs) {
        return utcMs / 86_400_000L;
    }

    private static void ensureMsk3amDailyRollover(AddonConfig cfg, long nowMs) {
        if (cfg == null) return;
        long todayKey = getCurrentMsk3amDayKey(nowMs);
        if (cfg.clanPointsDayKey != todayKey) {
            if (cfg.clanPointsDayKey == todayKey - 1L) {
                cfg.yesterdayClanPoints = Math.max(0L, cfg.dailyClanPoints);
            } else if (cfg.clanPointsDayKey > 0L) {
                cfg.yesterdayClanPoints = 0L;
            }
            cfg.dailyClanPoints = 0L;
            cfg.clanPointsDayKey = todayKey;
            configDirty = true;
        }
    }

    public static long getClanPoints() {
        AddonConfig cfg = AddonClient.CONFIG;
        return cfg != null ? Math.max(0L, cfg.cachedClanPoints) : 0L;
    }

    public static long getDailyClanPoints() {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return 0L;
        ensureMsk3amDailyRollover(cfg, System.currentTimeMillis());
        return Math.max(0L, cfg.dailyClanPoints);
    }

    public static long getYesterdayClanPoints() {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return 0L;
        ensureMsk3amDailyRollover(cfg, System.currentTimeMillis());
        return Math.max(0L, cfg.yesterdayClanPoints);
    }

    public static long getSessionClanPoints() {
        return sessionClanPoints.get();
    }

    public static long getClanGold() {
        AddonConfig cfg = AddonClient.CONFIG;
        return cfg != null ? Math.max(0L, cfg.cachedClanGold) : 0L;
    }

    public static long getSessionClanGold() {
        return sessionClanGold.get();
    }

    public static long getBossesKilled() {
        AddonConfig cfg = AddonClient.CONFIG;
        return cfg != null ? Math.max(0L, cfg.totalBossesKilled) : 0L;
    }

    public static long getSessionBossesKilled() {
        return sessionBosses.get();
    }

    public static void setManualClanPoints(long pts) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            cfg.cachedClanPoints = Math.max(0L, Math.min(2_000_000_000L, pts));
            cfg.save();
            forceOverwriteFlg.set(true);
            triggerImmediateSync();
        }
    }

    public static void setManualClanGold(long gold) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            cfg.cachedClanGold = Math.max(0L, Math.min(2_000_000_000L, gold));
            cfg.save();
            forceOverwriteFlg.set(true);
            triggerImmediateSync();
        }
    }

    public static void setManualBossesKilled(long bosses) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            cfg.totalBossesKilled = Math.max(0L, Math.min(2_000_000_000L, bosses));
            cfg.save();
            forceOverwriteFlg.set(true);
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
            explicitClanScanPending = true;
            mc.player.connection.sendCommand("clan");
            return true;
        }
        return false;
    }

    public static boolean requestStatsScanInGame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && mc.player.connection != null) {
            mc.player.connection.sendCommand("stats");
            return true;
        }
        return false;
    }

    public static void markForceOverwriteAndSync() {
        forceOverwriteFlg.set(true);
        triggerImmediateSync();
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
        AddonConfig cfg = AddonClient.CONFIG;
        if (nick == null || nick.isBlank() || cfg == null) return;
        checkedOnce = false;
        lastConnectionOk = false;
        EXECUTOR.execute(() -> sendSyncBlocking(
                nick, false, cachedServerIp, cachedPlayerLevel,
                getClanPoints(), cfg.shareClanPoints,
                getClanGold(), cfg.shareClanGold,
                getBossesKilled(), false, getTotalBlocksMined(), 0, true
        ));
    }

    public static void onFrame(Minecraft mc) {
        if (mc == null) return;
        long now = System.currentTimeMillis();

        pollHardwareHumanActivity(mc, now);

        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null) {
            ensureMsk3amDailyRollover(cfg, now);
        }

        if (configDirty && now - lastConfigSaveMs >= SAVE_FLUSH_MS) {
            lastConfigSaveMs = now;
            configDirty = false;
            if (cfg != null) {
                cfg.save();
            }
        }

        if (now - lastSampleMs >= SAMPLE_INTERVAL_MS || cachedNick.isEmpty()) {
            lastSampleMs = now;
            sampleGameContext(mc);
        }

        if (cfg != null && cfg.clanShareConfirmed && !cachedNick.isEmpty()) {
            long flushAt = pendingContribFlushAtMs;
            if (flushAt > 0L && now >= flushAt && (!PENDING_CONTRIBUTIONS.isEmpty() || !PENDING_DEFENSES.isEmpty())) {
                pendingContribFlushAtMs = 0L;
                lastHeartbeatMs = now;
                dispatchHeartbeatAsync(false);
            } else if (now - lastHeartbeatMs >= HEARTBEAT_INTERVAL_MS) {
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
            scanOpenContainerStats(mc, cachedNick);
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
            if (cfg.lastAppliedPointsRev == 0L) {
                Matcher pm = TOTAL_POINTS_LINE_PATTERN.matcher(line);
                if (pm.find()) {
                    long pts = parseCompactNumber(pm.group(1));
                    if (pts > cfg.cachedClanPoints) {
                        cfg.cachedClanPoints = pts;
                        configDirty = true;
                    }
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

            Matcher bossM = BOSSES_KILLED_STRICT_PATTERN.matcher(line);
            if (bossM.find()) {
                long bosses = parseCompactNumber(bossM.group(1));
                if (bosses > cfg.totalBossesKilled) {
                    cfg.totalBossesKilled = bosses;
                    configDirty = true;
                }
            }
        }
    }

    /**
     * Automatically calibrates official Bosses Killed, Blocks Mined, Clan Points (Current & Daily/Yesterday),
     * Level, and Clan Gold whenever the player opens /stats, /profile, or /clan ("Список участников клана").
     */
    private static void scanOpenContainerStats(Minecraft mc, String playerNick) {
        if (mc.player == null) return;
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || menu.slots == null) return;

        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return;

        long now = System.currentTimeMillis();
        ensureMsk3amDailyRollover(cfg, now);

        String nickLow = playerNick != null ? playerNick.toLowerCase(Locale.ROOT) : "";
        Screen curScreen = mc.gui != null ? mc.gui.screen() : null;
        String screenTitleLow = (curScreen != null && curScreen.getTitle() != null)
                ? AddonChatManager.stripFormatting(curScreen.getTitle().getString()).trim().toLowerCase(Locale.ROOT)
                : "";

        boolean isPersonalStatsMenu = screenTitleLow.contains("статистик")
                || screenTitleLow.contains("профил")
                || (!nickLow.isEmpty() && screenTitleLow.contains(nickLow));

        for (Slot slot : menu.slots) {
            if (slot == null || !slot.hasItem()) continue;
            if (menu.slots.size() > 36 && slot.container == mc.player.getInventory()) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) continue;

            String itemTitle = AddonChatManager.stripFormatting(stack.getHoverName().getString()).trim();
            String itemTitleLow = itemTitle.toLowerCase(Locale.ROOT);
            boolean isSelfSlot = isPersonalStatsMenu
                    || (!nickLow.isEmpty() && itemTitleLow.contains(nickLow))
                    || itemTitleLow.contains("моя статистик")
                    || itemTitleLow.contains("ваша статистик")
                    || itemTitleLow.contains("личная статистик");

            List<String> linesToCheck = new ArrayList<>(24);
            if (!itemTitle.isEmpty()) linesToCheck.add(itemTitle);
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null && lore.lines() != null) {
                for (Component lc : lore.lines()) {
                    if (lc != null) {
                        String l = AddonChatManager.stripFormatting(lc.getString()).trim();
                        if (!l.isEmpty()) linesToCheck.add(l);
                    }
                }
            }

            // Detect "Статистика: за сегодня / за сутки / за вчера" header inside /clan "Список участников клана"
            // 0 = unknown, 1 = today (since 03:00 MSK), 2 = yesterday, 3 = other (week/month)
            int clanRosterStatMode = 0;
            for (String line : linesToCheck) {
                String lLow = line.toLowerCase(Locale.ROOT);
                if (lLow.startsWith("статистика:")) {
                    if (lLow.contains("сегодня") || lLow.contains("сутки") || lLow.contains("за день")) {
                        clanRosterStatMode = 1;
                    } else if (lLow.contains("вчера")) {
                        clanRosterStatMode = 2;
                    } else {
                        clanRosterStatMode = 3;
                    }
                    break;
                }
            }

            for (String line : linesToCheck) {
                // 0. Exact DiamondWorld /clan "Список участников клана" row:
                // "[Сов.] <icon> Terpila [Ур. 600] (+) 141401 (3366)"
                if (!nickLow.isEmpty()) {
                    Matcher rosterM = CLAN_MEMBER_ROSTER_LINE_PATTERN.matcher(line);
                    if (rosterM.find()) {
                        String rowNick = rosterM.group(1);
                        if (rowNick != null && rowNick.equalsIgnoreCase(playerNick)) {
                            int lvl = safeParsePositiveInt(rosterM.group(2));
                            if (lvl > 0) {
                                cachedPlayerLevel = lvl;
                            }
                            long currentKo = parseCompactNumber(rosterM.group(4));
                            if (currentKo >= 0L && (cfg.lastAppliedPointsRev == 0L || explicitClanScanPending)) {
                                explicitClanScanPending = false;
                                if (currentKo != cfg.cachedClanPoints) {
                                    cfg.cachedClanPoints = currentKo;
                                    forceOverwriteFlg.set(true);
                                    configDirty = true;
                                }
                            }
                            long periodKo = parseCompactNumber(rosterM.group(5));
                            if (periodKo >= 0L) {
                                if (clanRosterStatMode == 1 && periodKo > cfg.dailyClanPoints) {
                                    cfg.dailyClanPoints = periodKo;
                                    configDirty = true;
                                } else if (clanRosterStatMode == 2 && periodKo != cfg.yesterdayClanPoints) {
                                    cfg.yesterdayClanPoints = periodKo;
                                    configDirty = true;
                                }
                            }
                        }
                        continue;
                    }
                }

                // 1. Official Bosses Killed from in-game statistics (ignores trash bosses that server doesn't count!)
                Matcher bStrict = BOSSES_KILLED_STRICT_PATTERN.matcher(line);
                if (bStrict.find() && (isSelfSlot || !screenTitleLow.contains("клан"))) {
                    long val = parseCompactNumber(bStrict.group(1));
                    if (val >= 0 && val != cfg.totalBossesKilled) {
                        cfg.totalBossesKilled = val;
                        forceOverwriteFlg.set(true);
                        configDirty = true;
                    }
                } else if (isSelfSlot) {
                    Matcher bShort = BOSSES_KILLED_SHORT_PATTERN.matcher(line);
                    if (bShort.find()) {
                        long val = parseCompactNumber(bShort.group(1));
                        if (val >= 0 && val != cfg.totalBossesKilled) {
                            cfg.totalBossesKilled = val;
                            forceOverwriteFlg.set(true);
                            configDirty = true;
                        }
                    }
                }

                // 2. Official Blocks Mined from in-game statistics
                if (isSelfSlot) {
                    Matcher blkM = BLOCKS_MINED_PATTERN.matcher(line);
                    if (blkM.find()) {
                        long val = parseCompactNumber(blkM.group(1));
                        if (val > cfg.totalBlocksMined) {
                            cfg.totalBlocksMined = val;
                            configDirty = true;
                        }
                    }

                    // 3. Personal Clan Points (only before any website admin КО reset/override so resets aren't undone!)
                    if (cfg.lastAppliedPointsRev == 0L) {
                        Matcher ptM = SELF_SLOT_POINTS_PATTERN.matcher(line);
                        if (ptM.find()) {
                            long val = parseCompactNumber(ptM.group(1));
                            if (val > cfg.cachedClanPoints) {
                                cfg.cachedClanPoints = val;
                                configDirty = true;
                            }
                        }
                    }

                    // 4. Personal Clan Gold earned
                    Matcher gM = TOTAL_GOLD_LINE_PATTERN.matcher(line);
                    if (gM.find()) {
                        long val = parseCompactNumber(gM.group(1));
                        if (val > cfg.cachedClanGold) {
                            cfg.cachedClanGold = val;
                            configDirty = true;
                        }
                    }
                }
            }
        }
    }

    /**
     * Parses real-time boss reward drops, clan boss КО contributions, and clan boss defenses in chat:
     * - "Клан vVeny защитил босса Кобольд от клана Fleas!" -> queues BossDefenseEvent for website Boss Defenses tab
     * - "<Nick> отдал <N> клановых очков в босса \"<Boss>\"" -> queues BossContributionEvent for website Excel table
     * - "+ 78 очков клана" / "+76 клановых очков" -> adds +78 to both Current КО and Daily КО (03:00 MSK cycle)
     * - "Ваша награда за убийство босса \"...\"" + "+ X очков клана" -> increments Bosses Killed
     */
    public static void inspectIncomingChat(String plain) {
        if (plain == null || plain.length() < 3 || plain.length() > 340) return;
        String low = plain.toLowerCase(Locale.ROOT);
        if (low.contains("[лс]") || low.contains("шепчет") || low.contains(" -> ") || low.contains(" <- ")) {
            return;
        }
        if (PLAYER_CHAT_SENDER_PATTERN.matcher(plain).matches()) {
            return;
        }

        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null) return;
        long now = System.currentTimeMillis();

        // 0a. Check for Boss Defense Broadcast ("Клан vVeny защитил босса Кобольд от клана Fleas!")
        if (tryParseBossDefense(plain, now)) {
            return;
        }

        // 0b. Check for Boss Clan Points Contribution ("<Nick> отдал <N> клановых очков в босса \"<Boss>\"")
        if (tryParseBossContribution(plain, now)) {
            return;
        }

        // 1. Check for Boss Kill / Reward header ("Ваша награда за убийство босса \"Адский слизень\" (1917 🗡):")
        if (CHAT_BOSS_DEFEAT_PATTERN.matcher(plain).find()) {
            lastBossKillMsgMs = now;
            if (now - lastClanPointsDropMs <= 2500L) {
                recordCorrelatedRealBossKill(cfg, now);
                pendingUncountedBossMsg = false;
            } else {
                pendingUncountedBossMsg = true;
            }
        }

        // 2. Check for "+ 78 очков клана" / "+76 клановых очков" incremental drop
        boolean matchedPointsDrop = false;
        Matcher dropPts = CHAT_POINTS_DROP_PATTERN.matcher(plain);
        if (dropPts.find()) {
            long gain = parseCompactNumber(dropPts.group(1));
            if (gain > 0) {
                matchedPointsDrop = true;
                lastClanPointsDropMs = now;
                ensureMsk3amDailyRollover(cfg, now);
                cfg.cachedClanPoints = Math.max(0L, cfg.cachedClanPoints) + gain;
                cfg.dailyClanPoints = Math.max(0L, cfg.dailyClanPoints) + gain;
                sessionClanPoints.addAndGet(gain);
                configDirty = true;

                if (pendingUncountedBossMsg && (now - lastBossKillMsgMs <= 4500L)) {
                    recordCorrelatedRealBossKill(cfg, now);
                    pendingUncountedBossMsg = false;
                }
            }
        }

        // 3. Check for "+X кланового золота" / "+X золота клана" (or "+X золота" inside a boss kill reward burst)
        Matcher dropClanGold = CHAT_CLAN_GOLD_DROP_PATTERN.matcher(plain);
        if (dropClanGold.find()) {
            long goldGain = parseCompactNumber(dropClanGold.group(1));
            if (goldGain > 0) {
                cfg.cachedClanGold = Math.max(0L, cfg.cachedClanGold) + goldGain;
                sessionClanGold.addAndGet(goldGain);
                configDirty = true;
            }
        } else if (now - lastBossKillMsgMs <= 4000L || now - lastClanPointsDropMs <= 3500L) {
            Matcher burstGold = CHAT_BOSS_BURST_GOLD_PATTERN.matcher(plain);
            if (burstGold.find()) {
                long goldGain = parseCompactNumber(burstGold.group(1));
                if (goldGain > 0) {
                    cfg.cachedClanGold = Math.max(0L, cfg.cachedClanGold) + goldGain;
                    sessionClanGold.addAndGet(goldGain);
                    configDirty = true;
                }
            }
        }

        // 4. Check for personal total stats printed to chat (e.g. text /stats output)
        if (!matchedPointsDrop && !plain.contains("+")) {
            Matcher bTot = BOSSES_KILLED_STRICT_PATTERN.matcher(plain);
            if (bTot.find()) {
                long val = parseCompactNumber(bTot.group(1));
                if (val > cfg.totalBossesKilled) {
                    cfg.totalBossesKilled = val;
                    configDirty = true;
                }
            }
        }
    }

    private static boolean tryParseBossDefense(String plain, long now) {
        Matcher m = BOSS_DEFENSE_PATTERN.matcher(plain);
        if (!m.matches()) return false;

        String defClan = m.group(1) != null ? m.group(1).trim() : "";
        String rawBoss = m.group(2) != null ? m.group(2).trim() : "";
        String atkClan = m.group(3) != null ? m.group(3).trim() : "";

        // Strip optional surrounding quotes/brackets from boss name
        while (!rawBoss.isEmpty()) {
            char f = rawBoss.charAt(0);
            if (f == '"' || f == '«' || f == '“' || f == '\'' || f == '[') {
                rawBoss = rawBoss.substring(1).trim();
            } else {
                break;
            }
        }
        while (!rawBoss.isEmpty()) {
            char l = rawBoss.charAt(rawBoss.length() - 1);
            if (l == '"' || l == '»' || l == '”' || l == '\'' || l == ']') {
                rawBoss = rawBoss.substring(0, rawBoss.length() - 1).trim();
            } else {
                break;
            }
        }

        if (defClan.isEmpty() || rawBoss.isEmpty() || atkClan.isEmpty()) {
            return false;
        }

        String sig = (defClan + "|" + rawBoss + "|" + atkClan).toLowerCase(Locale.ROOT);
        if (sig.equals(lastDefenseSig) && (now - lastDefenseMs) <= 2500L) {
            return true;
        }
        lastDefenseSig = sig;
        lastDefenseMs = now;

        while (PENDING_DEFENSES.size() >= 100) {
            PENDING_DEFENSES.pollFirst();
        }
        PENDING_DEFENSES.addLast(new BossDefenseEvent(defClan, rawBoss, atkClan, now));
        pendingContribFlushAtMs = now + 2200L;
        return true;
    }

    private static boolean tryParseBossContribution(String plain, long now) {
        Pattern[] patterns = {
                BOSS_CONTRIB_PAT_A1,
                BOSS_CONTRIB_PAT_A2,
                BOSS_CONTRIB_PAT_B1,
                BOSS_CONTRIB_PAT_B2
        };
        for (int idx = 0; idx < patterns.length; idx++) {
            Matcher m = patterns[idx].matcher(plain);
            if (m.find()) {
                String rawActor = m.group(1) != null ? m.group(1).trim() : "";
                String rawAmount;
                String bossName = "";
                if (idx == 0 || idx == 1) {
                    rawAmount = m.group(2);
                    for (int g = 3; g <= m.groupCount(); g++) {
                        String cand = m.group(g);
                        if (cand != null && !cand.isBlank()) {
                            bossName = cand.trim();
                            break;
                        }
                    }
                } else {
                    for (int g = 2; g <= 7 && g <= m.groupCount(); g++) {
                        String cand = m.group(g);
                        if (cand != null && !cand.isBlank()) {
                            bossName = cand.trim();
                            break;
                        }
                    }
                    rawAmount = m.groupCount() >= 8 ? m.group(8) : "";
                }

                long pts = parseCompactNumber(rawAmount);
                if (!rawActor.isEmpty() && !bossName.isEmpty() && pts > 0L) {
                    recordBossContribution(rawActor, pts, bossName, now);
                    return true;
                }
            }
        }
        return false;
    }

    private static synchronized void recordBossContribution(String rawActor, long points, String bossName, long now) {
        boolean wasSelfWord = "вы".equalsIgnoreCase(rawActor);
        String localNick = resolveLocalNickFallback();
        String nick = wasSelfWord ? localNick : rawActor;
        if (nick == null || nick.isBlank()) return;
        nick = nick.trim();

        // Guard against single-click dual server echo ("Вы отдали..." + "[Клан] MyNick отдал..." within 450ms)
        if (wasSelfWord != lastContribWasSelfWord
                && nick.equalsIgnoreCase(lastContribNick)
                && bossName.equalsIgnoreCase(lastContribBoss)
                && points == lastContribPoints
                && (now - lastContribMs) <= 450L) {
            return;
        }
        lastContribNick = nick;
        lastContribBoss = bossName;
        lastContribPoints = points;
        lastContribMs = now;
        lastContribWasSelfWord = wasSelfWord;

        // Deduct spent КО from local player's current balance when they pour points into a boss
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg != null && !localNick.isEmpty() && nick.equalsIgnoreCase(localNick)) {
            cfg.cachedClanPoints = Math.max(0L, cfg.cachedClanPoints - points);
            forceOverwriteFlg.set(true);
            configDirty = true;
        }

        Iterator<BossContributionEvent> it = RECENT_CONTRIB_BURSTS.iterator();
        int sameInWindow = 0;
        while (it.hasNext()) {
            BossContributionEvent prev = it.next();
            if (now - prev.capturedAtMs() > 7500L) {
                it.remove();
            } else if (prev.nick().equalsIgnoreCase(nick)
                    && prev.boss().equalsIgnoreCase(bossName)
                    && prev.points() == points) {
                sameInWindow++;
            }
        }
        int burstSeq = sameInWindow + 1;
        BossContributionEvent ev = new BossContributionEvent(nick, bossName, points, now, burstSeq);
        RECENT_CONTRIB_BURSTS.add(ev);

        while (PENDING_CONTRIBUTIONS.size() >= 120) {
            PENDING_CONTRIBUTIONS.pollFirst();
        }
        PENDING_CONTRIBUTIONS.addLast(ev);
        pendingContribFlushAtMs = now + 2200L;
    }

    private static String resolveLocalNickFallback() {
        if (cachedNick != null && !cachedNick.isBlank()) return cachedNick;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && mc.player.getGameProfile() != null && mc.player.getGameProfile().name() != null) {
            return mc.player.getGameProfile().name();
        }
        if (mc != null && mc.getUser() != null && mc.getUser().getName() != null) {
            return mc.getUser().getName();
        }
        return "";
    }

    private static void recordCorrelatedRealBossKill(AddonConfig cfg, long now) {
        if (now - lastCountedBossKillMs < 3500L) {
            return;
        }
        lastCountedBossKillMs = now;
        sessionBosses.incrementAndGet();
        cfg.totalBossesKilled = Math.max(0L, cfg.totalBossesKilled) + 1L;
        configDirty = true;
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

        final boolean inWorld       = cachedInWorld;
        final String  serverIp      = cachedServerIp;
        final int     level         = cachedPlayerLevel;
        final long    clanPoints    = getClanPoints();
        final boolean sharePoints   = cfg.shareClanPoints;
        final long    clanGold      = getClanGold();
        final boolean shareGold     = cfg.shareClanGold;
        final long    bossesKilled  = getBossesKilled();
        final boolean forceOvr      = forceOverwriteFlg.getAndSet(false);
        final long    blocksMined   = getTotalBlocksMined();
        final int     afkMinutes    = getAfkMinutes();

        EXECUTOR.execute(() -> {
            try {
                sendSyncBlocking(nick, inWorld, serverIp, level,
                        clanPoints, sharePoints, clanGold, shareGold,
                        bossesKilled, forceOvr, blocksMined, afkMinutes, closing);
            } finally {
                requestInFlight.set(false);
            }
        });
    }

    private static void sendSyncBlocking(String nick, boolean inWorld, String serverIp, int level,
                                         long clanPoints, boolean sharePoints,
                                         long clanGold, boolean shareGold,
                                         long bossesKilled, boolean forceOverwrite,
                                         long blocksMined, int afkMinutes, boolean closing) {
        String endpoint = API_ENDPOINT;
        if (endpoint == null || endpoint.isBlank()) return;

        try {
            AddonConfig cfg = AddonClient.CONFIG;
            long now = System.currentTimeMillis();
            if (cfg != null) {
                ensureMsk3amDailyRollover(cfg, now);
            }

            JsonObject payload = new JsonObject();
            payload.addProperty("nick", nick);
            payload.addProperty("inWorld", inWorld);
            payload.addProperty("closing", closing);
            payload.addProperty("server", serverIp != null ? serverIp : "");
            payload.addProperty("level", level);
            payload.addProperty("sharePoints", sharePoints);
            payload.addProperty("clanPoints", sharePoints ? clanPoints : 0L);
            payload.addProperty("dailyPoints", (sharePoints && cfg != null) ? Math.max(0L, cfg.dailyClanPoints) : 0L);
            payload.addProperty("yesterdayPoints", (sharePoints && cfg != null) ? Math.max(0L, cfg.yesterdayClanPoints) : 0L);
            payload.addProperty("pointsDayKey", cfg != null ? Math.max(0L, cfg.clanPointsDayKey) : getCurrentMsk3amDayKey(now));
            payload.addProperty("ackPointsRev", cfg != null ? Math.max(0L, cfg.lastAppliedPointsRev) : 0L);
            payload.addProperty("shareGold", shareGold);
            payload.addProperty("clanGold", shareGold ? clanGold : 0L);
            payload.addProperty("bossesKilled", bossesKilled);
            payload.addProperty("forceOverwrite", forceOverwrite);
            payload.addProperty("blocksMined", blocksMined);
            payload.addProperty("afkMinutes", afkMinutes);
            if (cfg != null) {
                payload.addProperty("hasContacts", true);
                payload.addProperty("telegram", cfg.contactTelegram != null ? cfg.contactTelegram.trim() : "");
                payload.addProperty("discord", cfg.contactDiscord != null ? cfg.contactDiscord.trim() : "");
            }

            List<BossContributionEvent> sentBatch = new ArrayList<>();
            if (sharePoints && !PENDING_CONTRIBUTIONS.isEmpty()) {
                JsonArray contribArr = new JsonArray();
                for (BossContributionEvent ev : PENDING_CONTRIBUTIONS) {
                    if (sentBatch.size() >= 35) break;
                    sentBatch.add(ev);
                    JsonObject item = new JsonObject();
                    item.addProperty("nick", ev.nick());
                    item.addProperty("boss", ev.boss());
                    item.addProperty("points", ev.points());
                    item.addProperty("ageMs", Math.max(0L, now - ev.capturedAtMs()));
                    item.addProperty("burstSeq", ev.burstSeq());
                    contribArr.add(item);
                }
                if (!sentBatch.isEmpty()) {
                    payload.add("bossContributions", contribArr);
                }
            }

            List<BossDefenseEvent> sentDefBatch = new ArrayList<>();
            if (!PENDING_DEFENSES.isEmpty()) {
                JsonArray defArr = new JsonArray();
                for (BossDefenseEvent ev : PENDING_DEFENSES) {
                    if (sentDefBatch.size() >= 25) break;
                    sentDefBatch.add(ev);
                    JsonObject item = new JsonObject();
                    item.addProperty("defender", ev.defenderClan());
                    item.addProperty("boss", ev.boss());
                    item.addProperty("attacker", ev.attackerClan());
                    item.addProperty("ageMs", Math.max(0L, now - ev.capturedAtMs()));
                    defArr.add(item);
                }
                if (!sentDefBatch.isEmpty()) {
                    payload.add("bossDefenses", defArr);
                }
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
                    if (!sentBatch.isEmpty()) {
                        PENDING_CONTRIBUTIONS.removeAll(sentBatch);
                    }
                    if (!sentDefBatch.isEmpty()) {
                        PENDING_DEFENSES.removeAll(sentDefBatch);
                    }
                    if (cfg != null) {
                        long remoteRev = (obj.has("pointsRev") && !obj.get("pointsRev").isJsonNull())
                                ? obj.get("pointsRev").getAsLong() : 0L;
                        if (remoteRev > cfg.lastAppliedPointsRev) {
                            if (obj.has("overrideClanPoints") && !obj.get("overrideClanPoints").isJsonNull()) {
                                long overridePts = Math.max(0L, obj.get("overrideClanPoints").getAsLong());
                                long gainedInFlight = Math.max(0L, cfg.cachedClanPoints - clanPoints);
                                cfg.cachedClanPoints = overridePts + gainedInFlight;
                                if (overridePts == 0L && gainedInFlight == 0L) {
                                    sessionClanPoints.set(0L);
                                }
                            }
                            cfg.lastAppliedPointsRev = remoteRev;
                            cfg.save();
                        }
                    }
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
