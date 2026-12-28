package mod.addon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.glfw.GLFW;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class AddonConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("addon.json");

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

    // === 2. QoL Visual & Movement Boosts ===
    public boolean fullBright          = false; // 100% daylight in caves/mines without torches
    public boolean antiBlind           = false; // Visual-only Blindness & Darkness fog removal
    public boolean autoSprint          = false; // Legit vanilla sprintKey auto-hold
    public boolean noBreakParticles    = false; // Disable block mining & break dust particles (huge FPS boost)
    public boolean lowFire             = false; // Lower fire overlay on screen in PvP
    public boolean noHurtCam           = false; // Disable screen tilt/shake on damage
    public boolean chatStackDuplicates = true;  // Stack identical spam messages into [x2], [x3]...

    // === 3. Multi-Window Split Chat by Keywords ===
    public boolean                splitChatEnabled = false;
    public int                    nextWindowUid    = 10;
    public List<ChatFilterWindow> chatWindows      = createDefaultChatWindows();

    // === 4. Custom Key-to-Command Binds ===
    public List<CommandBind> commandBinds = createDefaultCommandBinds();

    // === 5. Configurable Auto-Message (1–7+ minutes) ===
    public boolean autoMsgEnabled     = false;
    public double  autoMsgIntervalMin = 3.0; // Adjustable 1.0 .. 7.0 min on slider (0.5 .. 15.0 via wheel)
    public int     autoMsgJitterSec   = 5;   // Anti-spam random offset (± seconds)
    public String  autoMsgText        = "!Куплю/продам редкие ресурсы — писать в лс!";

    // === 6. HD Real-Location Minimap ===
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

    // === 7. Opt-In Clan Stats Sharing & Optional Contacts ===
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
}
