package mod.addon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.glfw.GLFW;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AddonConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("addon.json");

    private transient volatile Map<String, PlayerTagEntry> fastTagLookup = Collections.emptyMap();
    private transient volatile int tagVersion = 1;

    public static final String[] PRESET_DIAMONDS = {
            "minecraft:diamond_ore",
            "minecraft:deepslate_diamond_ore",
            "minecraft:diamond_block"
    };

    public static final String[] PRESET_NETHERITE = {
            "minecraft:ancient_debris",
            "minecraft:netherite_block",
            "minecraft:gilded_blackstone"
    };

    public static final String[] PRESET_ORES = {
            "minecraft:emerald_ore",
            "minecraft:deepslate_emerald_ore",
            "minecraft:gold_ore",
            "minecraft:deepslate_gold_ore",
            "minecraft:nether_gold_ore",
            "minecraft:iron_ore",
            "minecraft:deepslate_iron_ore",
            "minecraft:lapis_ore",
            "minecraft:deepslate_lapis_ore"
    };

    public static final String[] PRESET_STORAGE = {
            "minecraft:chest",
            "minecraft:trapped_chest",
            "minecraft:ender_chest",
            "minecraft:barrel",
            "minecraft:shulker_box",
            "minecraft:white_shulker_box",
            "minecraft:orange_shulker_box",
            "minecraft:magenta_shulker_box",
            "minecraft:light_blue_shulker_box",
            "minecraft:yellow_shulker_box",
            "minecraft:lime_shulker_box",
            "minecraft:pink_shulker_box",
            "minecraft:gray_shulker_box",
            "minecraft:light_gray_shulker_box",
            "minecraft:cyan_shulker_box",
            "minecraft:purple_shulker_box",
            "minecraft:blue_shulker_box",
            "minecraft:brown_shulker_box",
            "minecraft:green_shulker_box",
            "minecraft:red_shulker_box",
            "minecraft:black_shulker_box"
    };

    public static final String[] PRESET_SPAWNERS = {
            "minecraft:spawner",
            "minecraft:trial_spawner",
            "minecraft:vault"
    };

    public static final String[] PRESET_CUSTOM_3D = {
            "entity:all_custom"
    };

    public static class CommandBind {
        public int     keyCode = 0;
        public String  command = "/spawn";
        public boolean enabled = true;

        public CommandBind() {
        }

        public CommandBind(int keyCode, String command, boolean enabled) {
            this.keyCode = keyCode;
            this.command = command;
            this.enabled = enabled;
        }
    }

    public static class ChatFilterWindow {
        public int     uid           = 1;
        public String  title         = "Клан";
        public String  keywords      = "[Клан], Клан, [C]";
        public boolean enabled       = true;
        public boolean hideFromMain  = true;  // Hide matched messages from main vanilla chat
        public boolean alwaysVisible = false; // False = fade after 10s unless Chat (T) is open; True = pinned 24/7
        public int     x             = -1;    // -1 = auto-anchor on right side of screen on first render
        public int     y             = -1;
        public int     width         = 196;
        public int     height        = 82;

        public ChatFilterWindow() {
        }

        public ChatFilterWindow(int uid, String title, String keywords, boolean enabled, boolean hideFromMain, boolean alwaysVisible, int x, int y) {
            this.uid = uid;
            this.title = title;
            this.keywords = keywords;
            this.enabled = enabled;
            this.hideFromMain = hideFromMain;
            this.alwaysVisible = alwaysVisible;
            this.x = x;
            this.y = y;
        }
    }

    public static class PlayerTagEntry {
        public String  name       = "";
        public int     role       = 0;    // 0 = Соклан (Значок), 1 = Враг / Метка
        public int     colorIndex = 1;    // 0..7 palette index (0=Алый, 1=Изумруд, 2=Белый, 3=Золото, 4=Голубой, 5=Фиолет, 6=Оранж, 7=Розовый)
        public String  badgeText  = "";   // Optional word on colored pill background (e.g. "ВРАГ", "ЛИДЕР")
        public boolean colorNick  = true; // Color player's nickname in chosen color
        public boolean enabled    = true;

        public PlayerTagEntry() {
        }

        public PlayerTagEntry(String name, int role, int colorIndex, String badgeText, boolean colorNick, boolean enabled) {
            this.name = name;
            this.role = role;
            this.colorIndex = colorIndex;
            this.badgeText = badgeText;
            this.colorNick = colorNick;
            this.enabled = enabled;
        }
    }

    // === 1. Auto-Clicker Settings ===
    public boolean clickerEnabled   = false;
    public double  targetCps        = 15.50; // Exact 0.01 CPS precision (e.g. 29.32)
    public int     buttonMode       = 0;     // 0 = LMB, 1 = RMB, 2 = Both
    public int     triggerMode      = 0;     // 0 = Hold (Удержание), 1 = Toggle (По хоткею)
    public boolean jitterEnabled    = false; // Phase-locked jitter (OFF = exact locked period)
    public int     jitterMs         = 8;
    public boolean breakBlocksCheck = true;  // Pause LMB spam when mining blocks
    public boolean weaponOnly       = false; // Only click with Sword / Axe / Mace
    public boolean showHud          = true;  // Corner HUD overlay & active modules

    // Negative code = Mouse button (-1 - glfwMouseButton), Positive = GLFW key code
    public int openGuiBind       = GLFW.GLFW_KEY_RIGHT_SHIFT;
    public int toggleClickerBind = GLFW.GLFW_KEY_F6;

    // === 2. Real Through-Wall Block X-Ray ===
    public boolean      xrayEnabled    = false;
    public int          xrayToggleBind = GLFW.GLFW_KEY_X;
    public int          xrayPickBind   = GLFW.GLFW_KEY_Y; // Aim at block + press to highlight through walls
    public int          xrayRadius     = 48;              // 16 .. 96 blocks
    public List<String> xrayBlocks     = createDefaultXrayBlocks();

    // === 3. QoL Visual & Movement Boosts ===
    public boolean fullBright          = false; // 100% daylight in caves/mines without torches
    public boolean antiBlind           = false; // Visual-only Blindness & Darkness fog removal
    public boolean autoSprint          = false; // Legit vanilla sprintKey auto-hold
    public boolean noBreakParticles    = false; // Disable block mining & break dust particles (huge FPS boost)
    public boolean lowFire             = false; // Lower fire overlay on screen in PvP
    public boolean noHurtCam           = false; // Disable screen tilt/shake on damage
    public boolean chatStackDuplicates = true;  // Stack identical spam messages into [x2], [x3]...

    // === 4. Multi-Window Split Chat by Keywords ===
    public boolean                splitChatEnabled = false;
    public int                    nextWindowUid    = 10;
    public List<ChatFilterWindow> chatWindows      = createDefaultChatWindows();

    // === 5. Custom Key-to-Command Binds ===
    public List<CommandBind> commandBinds = createDefaultCommandBinds();

    // === 6. Configurable Auto-Message (1–7+ minutes) ===
    public boolean autoMsgEnabled     = false;
    public double  autoMsgIntervalMin = 3.0; // Adjustable 1.0 .. 7.0 min on slider (0.5 .. 15.0 via wheel)
    public int     autoMsgJitterSec   = 5;   // Anti-spam random offset (± seconds)
    public String  autoMsgText        = "!Куплю/продам редкие ресурсы — писать в лс!";

    // === 7. HD Real-Location Minimap & Player Radar ===
    public boolean minimapEnabled     = true;
    public boolean minimapRotate      = true;  // Rotate with camera yaw (false = North-Up)
    public boolean minimapShowHeads   = true;  // Draw real 8x8 player skin faces + hat overlay
    public boolean minimapShowNames   = true;  // Draw player nicknames under heads
    public boolean minimapShowCoords  = true;  // Show X, Y, Z under minimap
    public int     minimapScanMode    = 0;     // 0 = Auto (Outdoor + Mines/Caves), 1 = Player Y-Slice, 2 = Top Surface
    public int     minimapSize        = 106;   // 72 .. 176 px
    public int     minimapZoomBlocks  = 64;    // Radius in blocks: 16 .. 240 m (up to 480x480 blocks!)
    public int     minimapZoomInBind  = GLFW.GLFW_KEY_EQUAL;
    public int     minimapZoomOutBind = GLFW.GLFW_KEY_MINUS;
    public int     minimapX           = 8;
    public int     minimapY           = 8;

    // === 8. Player Tags (Clanmates Badge + Enemies / Custom Colored Pill Tags + Tiny Chat Icons) ===
    public boolean              playerTagsEnabled = true;
    public boolean              playerTagsIn3d    = true;
    public boolean              playerTagsInTab   = true;
    public boolean              playerTagsMinimap = true;
    public boolean              playerTagsInChat  = true;
    public List<PlayerTagEntry> playerTags        = new ArrayList<>();

    // === 9. Opt-In Clan Stats Sharing & Optional Contacts ===
    public boolean clanShareConfirmed   = false;
    public boolean shareClanPoints      = true;
    public boolean shareClanGold        = true;
    public long    totalBlocksMined     = 0L;
    public long    cachedClanPoints     = 0L;
    public long    dailyClanPoints      = 0L;
    public long    yesterdayClanPoints  = 0L;
    public long    clanPointsDayKey     = 0L;
    public long    lastAppliedPointsRev = 0L;
    public long    cachedClanGold       = 0L;
    public long    totalBossesKilled    = 0L;
    public String  contactTelegram      = "";
    public String  contactDiscord       = "";

    public static List<String> createDefaultXrayBlocks() {
        List<String> list = new ArrayList<>();
        for (String id : PRESET_DIAMONDS)  if (!list.contains(id)) list.add(id);
        for (String id : PRESET_NETHERITE) if (!list.contains(id)) list.add(id);
        list.add("minecraft:emerald_ore");
        list.add("minecraft:deepslate_emerald_ore");
        for (String id : PRESET_SPAWNERS)  if (!list.contains(id)) list.add(id);
        list.add("minecraft:chest");
        list.add("minecraft:ender_chest");
        list.add("minecraft:shulker_box");
        return list;
    }

    public static List<CommandBind> createDefaultCommandBinds() {
        List<CommandBind> binds = new ArrayList<>();
        binds.add(new CommandBind(GLFW.GLFW_KEY_G, "/spawn", false));
        binds.add(new CommandBind(GLFW.GLFW_KEY_H, "/home", false));
        binds.add(new CommandBind(-1 - GLFW.GLFW_MOUSE_BUTTON_4, "/ec", false));
        return binds;
    }

    public static List<ChatFilterWindow> createDefaultChatWindows() {
        List<ChatFilterWindow> list = new ArrayList<>();
        list.add(new ChatFilterWindow(1, "Клан", "[Клан], Клан, [C]", true, true, false, -1, -1));
        list.add(new ChatFilterWindow(2, "ЛС & Трейд", "ЛС, ->, <-, шепчет, Трейд, [ЛС]", true, true, false, -1, -2));
        return list;
    }

    public boolean hasPreset(String[] group) {
        if (xrayBlocks == null || group.length == 0) return false;
        return xrayBlocks.contains(group[0]);
    }

    public void togglePreset(String[] group) {
        if (xrayBlocks == null) xrayBlocks = new ArrayList<>();
        boolean remove = hasPreset(group);
        if (remove) {
            for (String id : group) {
                xrayBlocks.remove(id);
            }
        } else {
            for (String id : group) {
                if (!xrayBlocks.contains(id)) {
                    xrayBlocks.add(id);
                }
            }
        }
    }

    public static AddonConfig load() {
        try {
            if (Files.exists(CONFIG_PATH)) {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                AddonConfig loaded = GSON.fromJson(json, AddonConfig.class);
                if (loaded != null) {
                    loaded.clamp();
                    return loaded;
                }
            }
        } catch (Exception ignored) {
        }
        AddonConfig def = new AddonConfig();
        def.save();
        return def;
    }

    public void clamp() {
        if (Double.isNaN(targetCps) || Double.isInfinite(targetCps)) targetCps = 15.50;
        targetCps = Math.max(0.10, Math.min(250.00, targetCps));
        buttonMode = Math.max(0, Math.min(2, buttonMode));
        triggerMode = Math.max(0, Math.min(1, triggerMode));
        jitterMs = Math.max(0, Math.min(250, jitterMs));

        xrayRadius = Math.max(16, Math.min(96, xrayRadius));
        if (xrayBlocks == null) {
            xrayBlocks = createDefaultXrayBlocks();
        } else {
            Set<String> dedup = new LinkedHashSet<>();
            for (String s : xrayBlocks) {
                if (s != null && !s.isBlank()) {
                    String clean = s.trim().toLowerCase();
                    if (!clean.contains(":")) clean = "minecraft:" + clean;
                    dedup.add(clean);
                }
            }
            xrayBlocks = new ArrayList<>(dedup);
        }

        if (chatWindows == null) {
            chatWindows = createDefaultChatWindows();
        } else {
            chatWindows.removeIf(w -> w == null);
            int maxUid = Math.max(2, nextWindowUid);
            for (ChatFilterWindow w : chatWindows) {
                if (w.uid <= 0) w.uid = ++maxUid;
                if (w.uid >= maxUid) maxUid = w.uid + 1;
                if (w.title == null || w.title.isBlank()) w.title = "Чат";
                if (w.keywords == null) w.keywords = "";
                w.width = Math.max(110, Math.min(360, w.width));
                w.height = Math.max(48, Math.min(240, w.height));
            }
            nextWindowUid = maxUid;
        }

        if (commandBinds == null) {
            commandBinds = createDefaultCommandBinds();
        } else {
            commandBinds.removeIf(b -> b == null);
            for (CommandBind b : commandBinds) {
                if (b.command == null) b.command = "";
            }
        }

        if (Double.isNaN(autoMsgIntervalMin) || Double.isInfinite(autoMsgIntervalMin)) {
            autoMsgIntervalMin = 3.0;
        }
        autoMsgIntervalMin = Math.max(0.5, Math.min(15.0, Math.round(autoMsgIntervalMin * 10.0) / 10.0));
        autoMsgJitterSec = Math.max(0, Math.min(30, autoMsgJitterSec));
        if (autoMsgText == null) {
            autoMsgText = "!Куплю/продам редкие ресурсы — писать в лс!";
        }

        minimapScanMode = Math.max(0, Math.min(2, minimapScanMode));
        minimapSize = Math.max(72, Math.min(176, minimapSize <= 0 ? 106 : minimapSize));
        minimapZoomBlocks = Math.max(16, Math.min(240, minimapZoomBlocks <= 0 ? 64 : minimapZoomBlocks));

        if (playerTags == null) {
            playerTags = new ArrayList<>();
        } else {
            playerTags.removeIf(t -> t == null || t.name == null || t.name.isBlank());
            for (PlayerTagEntry t : playerTags) {
                t.name = t.name.trim();
                t.role = (t.role == 1) ? 1 : 0;
                t.colorIndex = Math.max(0, Math.min(7, t.colorIndex));
                if (t.badgeText == null) t.badgeText = "";
                if (t.badgeText.length() > 18) t.badgeText = t.badgeText.substring(0, 18);
            }
        }

        totalBlocksMined     = Math.max(0L, totalBlocksMined);
        cachedClanPoints     = Math.max(0L, cachedClanPoints);
        dailyClanPoints      = Math.max(0L, dailyClanPoints);
        yesterdayClanPoints  = Math.max(0L, yesterdayClanPoints);
        clanPointsDayKey     = Math.max(0L, clanPointsDayKey);
        lastAppliedPointsRev = Math.max(0L, lastAppliedPointsRev);
        cachedClanGold       = Math.max(0L, cachedClanGold);
        totalBossesKilled    = Math.max(0L, totalBossesKilled);

        if (contactTelegram == null) contactTelegram = "";
        else contactTelegram = contactTelegram.trim();
        if (contactTelegram.length() > 64) contactTelegram = contactTelegram.substring(0, 64);

        if (contactDiscord == null) contactDiscord = "";
        else contactDiscord = contactDiscord.trim();
        if (contactDiscord.length() > 64) contactDiscord = contactDiscord.substring(0, 64);

        rebuildTagLookup();
    }

    public void rebuildTagLookup() {
        if (!playerTagsEnabled || playerTags == null || playerTags.isEmpty()) {
            fastTagLookup = Collections.emptyMap();
        } else {
            Map<String, PlayerTagEntry> map = new HashMap<>(playerTags.size() * 2);
            for (PlayerTagEntry t : playerTags) {
                if (t != null && t.enabled && t.name != null && !t.name.isEmpty()) {
                    map.put(t.name.toLowerCase(Locale.ROOT), t);
                }
            }
            fastTagLookup = map.isEmpty() ? Collections.emptyMap() : map;
        }
        tagVersion++;
    }

    public int getTagVersion() {
        return tagVersion;
    }

    public PlayerTagEntry findPlayerTag(String rawName) {
        Map<String, PlayerTagEntry> map = this.fastTagLookup;
        if (map.isEmpty() || !playerTagsEnabled || rawName == null || rawName.isEmpty()) return null;
        return map.get(rawName.toLowerCase(Locale.ROOT));
    }

    public PlayerTagEntry findPlayerTagAnyState(String rawName) {
        if (rawName == null || rawName.isBlank() || playerTags == null) return null;
        String needle = rawName.trim();
        for (PlayerTagEntry t : playerTags) {
            if (t != null && t.name != null && t.name.equalsIgnoreCase(needle)) {
                return t;
            }
        }
        return null;
    }

    public void upsertPlayerTag(String rawName, int role, int colorIndex, String badgeText, boolean colorNick) {
        if (rawName == null || rawName.isBlank()) return;
        if (playerTags == null) playerTags = new ArrayList<>();
        String clean = rawName.trim();
        if (clean.length() > 32) clean = clean.substring(0, 32);
        String cleanBadge = badgeText == null ? "" : badgeText.trim();
        if (cleanBadge.length() > 18) cleanBadge = cleanBadge.substring(0, 18);

        for (PlayerTagEntry existing : playerTags) {
            if (existing != null && existing.name != null && existing.name.equalsIgnoreCase(clean)) {
                existing.name = clean;
                existing.role = (role == 1) ? 1 : 0;
                existing.colorIndex = Math.max(0, Math.min(7, colorIndex));
                existing.badgeText = cleanBadge;
                existing.colorNick = colorNick;
                existing.enabled = true;
                save();
                return;
            }
        }
        playerTags.add(new PlayerTagEntry(clean, (role == 1) ? 1 : 0, Math.max(0, Math.min(7, colorIndex)), cleanBadge, colorNick, true));
        save();
    }

    public void save() {
        clamp();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    public static String formatBind(int code) {
        if (code == 0) return "NONE";
        if (code < 0) {
            int btn = -1 - code;
            return switch (btn) {
                case GLFW.GLFW_MOUSE_BUTTON_LEFT   -> "LMB";
                case GLFW.GLFW_MOUSE_BUTTON_RIGHT  -> "RMB";
                case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MMB";
                case GLFW.GLFW_MOUSE_BUTTON_4      -> "Mouse4";
                case GLFW.GLFW_MOUSE_BUTTON_5      -> "Mouse5";
                default -> "Mouse" + (btn + 1);
            };
        }
        return switch (code) {
            case GLFW.GLFW_KEY_RIGHT_SHIFT   -> "RShift";
            case GLFW.GLFW_KEY_LEFT_SHIFT    -> "LShift";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCtrl";
            case GLFW.GLFW_KEY_LEFT_CONTROL  -> "LCtrl";
            case GLFW.GLFW_KEY_RIGHT_ALT     -> "RAlt";
            case GLFW.GLFW_KEY_LEFT_ALT      -> "LAlt";
            case GLFW.GLFW_KEY_INSERT        -> "Insert";
            case GLFW.GLFW_KEY_DELETE        -> "Delete";
            case GLFW.GLFW_KEY_HOME          -> "Home";
            case GLFW.GLFW_KEY_END           -> "End";
            case GLFW.GLFW_KEY_CAPS_LOCK     -> "CapsLock";
            case GLFW.GLFW_KEY_SPACE         -> "Space";
            case GLFW.GLFW_KEY_TAB           -> "Tab";
            default -> {
                if (code >= GLFW.GLFW_KEY_F1 && code <= GLFW.GLFW_KEY_F25) {
                    yield "F" + (code - GLFW.GLFW_KEY_F1 + 1);
                }
                String kn = GLFW.glfwGetKeyName(code, 0);
                if (kn != null && !kn.isBlank()) {
                    yield kn.toUpperCase();
                }
                yield "K" + code;
            }
        };
    }

    public static String formatBindShort(int code) {
        if (code == 0) return "---";
        if (code < 0) {
            int btn = -1 - code;
            return switch (btn) {
                case GLFW.GLFW_MOUSE_BUTTON_LEFT   -> "LMB";
                case GLFW.GLFW_MOUSE_BUTTON_RIGHT  -> "RMB";
                case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MMB";
                case GLFW.GLFW_MOUSE_BUTTON_4      -> "M4";
                case GLFW.GLFW_MOUSE_BUTTON_5      -> "M5";
                default -> "M" + (btn + 1);
            };
        }
        String full = formatBind(code);
        return full.length() > 4 ? full.substring(0, 4) : full;
    }
}
