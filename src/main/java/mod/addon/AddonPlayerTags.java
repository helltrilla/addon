package mod.addon;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AddonPlayerTags {
    public static final FontDescription ICONS_FONT =
            new FontDescription.Resource(Identifier.fromNamespaceAndPath("addon", "icons"));

    public static final String CLAN_BADGE_CHAR     = "\ue001";
    public static final String CLAN_MINI_CHAR      = "\ue002";
    public static final String ENEMY_MINI_CHAR     = "\ue003";
    public static final String DECORATED_INSERTION = "addon_decorated";
    public static final String BG_PREFIX           = "addon_bg:";

    public record TagColor(String title, int textRgb, int pillBgArgb, int pillFgRgb) {
    }

    public static final TagColor[] PALETTE = {
            new TagColor("Алый",     0xFF2840, 0xE2C81026, 0xFFFFFF),
            new TagColor("Изумруд",  0x26EB82, 0xE20C8A46, 0xFFFFFF),
            new TagColor("Белый",    0xFFFFFF, 0xEAEAEAF2, 0x100E16),
            new TagColor("Золотой",  0xFFC42E, 0xE2B87606, 0xFFFFFF),
            new TagColor("Голубой",  0x38CCFF, 0xE20B74A6, 0xFFFFFF),
            new TagColor("Фиолет",   0xBC5CFF, 0xE26A1EB6, 0xFFFFFF),
            new TagColor("Оранж",    0xFF7A28, 0xE2BE4408, 0xFFFFFF),
            new TagColor("Розовый",  0xFF56B2, 0xE2B41A70, 0xFFFFFF)
    };

    private record CachedDecoration(Component original, Component decorated) {
    }

    private static final Map<String, CachedDecoration> WORLD_CACHE = new HashMap<>(64);
    private static final Map<String, CachedDecoration> TAB_CACHE   = new HashMap<>(64);
    private static int cachedTagVersion = -1;

    private AddonPlayerTags() {
    }

    public static TagColor getColor(int idx) {
        int safe = Math.max(0, Math.min(PALETTE.length - 1, idx));
        return PALETTE[safe];
    }

    public static int getArgbColor(int idx) {
        return 0xFF000000 | getColor(idx).textRgb();
    }

    public static int parseBgInsertion(String ins) {
        if (ins == null || !ins.startsWith(BG_PREFIX)) return 0;
        try {
            return (int) Long.parseUnsignedLong(ins.substring(BG_PREFIX.length()), 16);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void syncCacheVersion(int currentVersion) {
        if (cachedTagVersion != currentVersion) {
            cachedTagVersion = currentVersion;
            WORLD_CACHE.clear();
            TAB_CACHE.clear();
        } else if (WORLD_CACHE.size() > 256 || TAB_CACHE.size() > 256) {
            WORLD_CACHE.clear();
            TAB_CACHE.clear();
        }
    }

    public static Component decorateForWorld(String rawName, Component original) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.playerTagsEnabled || !cfg.playerTagsIn3d || original == null) return original;
        AddonConfig.PlayerTagEntry tag = cfg.findPlayerTag(rawName);
        if (tag == null) return original;

        syncCacheVersion(cfg.getTagVersion());
        CachedDecoration hit = WORLD_CACHE.get(rawName);
        if (hit != null && (hit.original == original || hit.original.equals(original))) {
            return hit.decorated;
        }
        Component built = decorateInternal(tag, rawName, original);
        WORLD_CACHE.put(rawName, new CachedDecoration(original, built));
        return built;
    }

    public static Component decorateForTab(String rawName, Component original) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.playerTagsEnabled || !cfg.playerTagsInTab || original == null) return original;
        AddonConfig.PlayerTagEntry tag = cfg.findPlayerTag(rawName);
        if (tag == null) return original;

        syncCacheVersion(cfg.getTagVersion());
        CachedDecoration hit = TAB_CACHE.get(rawName);
        if (hit != null && (hit.original == original || hit.original.equals(original))) {
            return hit.decorated;
        }
        Component built = decorateInternal(tag, rawName, original);
        TAB_CACHE.put(rawName, new CachedDecoration(original, built));
        return built;
    }

    public static Component buildPreview(String name, int role, int colorIndex, String badgeText, boolean colorNick) {
        String shownName = (name == null || name.isBlank()) ? "PlayerName" : name.trim();
        AddonConfig.PlayerTagEntry temp = new AddonConfig.PlayerTagEntry(shownName, role, colorIndex, badgeText, colorNick, true);
        return decorateInternal(temp, shownName, Component.literal(shownName));
    }

    public static Component decorateInternal(AddonConfig.PlayerTagEntry tag, String rawName, Component original) {
        if (tag == null || original == null || !tag.enabled) return original;
        if (DECORATED_INSERTION.equals(original.getStyle().getInsertion())) {
            return original;
        }

        TagColor col = getColor(tag.colorIndex);
        MutableComponent out = Component.empty().withStyle(Style.EMPTY.withInsertion(DECORATED_INSERTION));

        if (tag.role == 0) {
            Style iconStyle = Style.EMPTY
                    .withFont(ICONS_FONT)
                    .withColor(0xFFFFFF)
                    .withoutShadow();
            out.append(Component.literal(CLAN_BADGE_CHAR).withStyle(iconStyle));
            out.append(Component.literal(" "));
        }

        String word = tag.badgeText != null ? tag.badgeText.trim() : "";
        if (!word.isEmpty()) {
            Style pillStyle = Style.EMPTY
                    .withColor(col.pillFgRgb())
                    .withInsertion(BG_PREFIX + Integer.toUnsignedString(col.pillBgArgb(), 16));
            if (col.pillFgRgb() == 0x100E16) {
                pillStyle = pillStyle.withoutShadow();
            }
            out.append(Component.literal(" " + word + " ").withStyle(pillStyle));
            out.append(Component.literal(" "));
        }

        if (tag.colorNick) {
            out.append(recolorNameInComponent(original, rawName, col.textRgb()));
        } else {
            out.append(original);
        }
        return out;
    }

    /**
     * Injects a very tiny 7px inline icon (\ue002 clan shield or \ue003 colored crossed swords)
     * right next to tagged players' nicknames in chat while preserving ClickEvent / HoverEvent styles.
     */
    public static Component decorateChatMessage(Component message, String plainText) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.playerTagsEnabled || !cfg.playerTagsInChat || message == null) {
            return message;
        }
        if (cfg.playerTags == null || cfg.playerTags.isEmpty() || plainText == null || plainText.isEmpty()) {
            return message;
        }
        if (DECORATED_INSERTION.equals(message.getStyle().getInsertion())) {
            return message;
        }

        String plainLower = plainText.toLowerCase(Locale.ROOT);
        List<AddonConfig.PlayerTagEntry> candidates = null;
        for (AddonConfig.PlayerTagEntry entry : cfg.playerTags) {
            if (entry == null || !entry.enabled || entry.name == null || entry.name.length() < 2) continue;
            String nl = entry.name.toLowerCase(Locale.ROOT);
            if (findWordMatch(plainLower, nl, 0) >= 0) {
                if (candidates == null) candidates = new ArrayList<>(4);
                candidates.add(entry);
            }
        }
        if (candidates == null) {
            return message;
        }
        // Prefer longer nicknames first so "Player123" matches before "Player"
        if (candidates.size() > 1) {
            candidates.sort((a, b) -> Integer.compare(b.name.length(), a.name.length()));
        }

        List<Component> parts = message.toFlatList();
        if (parts.isEmpty()) return message;

        MutableComponent rebuilt = Component.empty().withStyle(Style.EMPTY.withInsertion(DECORATED_INSERTION));
        boolean modifiedAny = false;

        for (Component part : parts) {
            String txt = part.getString();
            if (txt.isEmpty()) {
                rebuilt.append(part);
                continue;
            }
            Style baseStyle = part.getStyle();
            if (ICONS_FONT.equals(baseStyle.getFont())) {
                rebuilt.append(part);
                continue;
            }

            String lower = txt.toLowerCase(Locale.ROOT);
            int cursor = 0;
            boolean segmentTouched = false;

            while (cursor < txt.length()) {
                int bestPos = -1;
                AddonConfig.PlayerTagEntry bestTag = null;

                for (AddonConfig.PlayerTagEntry cand : candidates) {
                    String nl = cand.name.toLowerCase(Locale.ROOT);
                    int pos = findWordMatch(lower, nl, cursor);
                    if (pos >= 0 && (bestPos < 0 || pos < bestPos)) {
                        bestPos = pos;
                        bestTag = cand;
                    }
                }

                if (bestPos < 0 || bestTag == null) {
                    break;
                }

                segmentTouched = true;
                modifiedAny = true;

                if (bestPos > cursor) {
                    rebuilt.append(Component.literal(txt.substring(cursor, bestPos)).withStyle(baseStyle));
                }

                TagColor col = getColor(bestTag.colorIndex);
                boolean isClan = (bestTag.role == 0);
                Style miniIconStyle = Style.EMPTY
                        .withFont(ICONS_FONT)
                        .withColor(isClan ? 0xFFFFFF : col.textRgb())
                        .withoutShadow();
                if (baseStyle.getClickEvent() != null) {
                    miniIconStyle = miniIconStyle.withClickEvent(baseStyle.getClickEvent());
                }
                if (baseStyle.getHoverEvent() != null) {
                    miniIconStyle = miniIconStyle.withHoverEvent(baseStyle.getHoverEvent());
                }
                rebuilt.append(Component.literal(isClan ? CLAN_MINI_CHAR : ENEMY_MINI_CHAR).withStyle(miniIconStyle));

                int endPos = bestPos + bestTag.name.length();
                String matchedNick = txt.substring(bestPos, endPos);
                Style nickStyle = bestTag.colorNick ? baseStyle.withColor(col.textRgb()) : baseStyle;
                rebuilt.append(Component.literal(matchedNick).withStyle(nickStyle));

                cursor = endPos;
            }

            if (!segmentTouched) {
                rebuilt.append(part);
            } else if (cursor < txt.length()) {
                rebuilt.append(Component.literal(txt.substring(cursor)).withStyle(baseStyle));
            }
        }

        return modifiedAny ? rebuilt : message;
    }

    private static int findWordMatch(String haystackLower, String needleLower, int fromIndex) {
        int nLen = needleLower.length();
        int hLen = haystackLower.length();
        int idx = fromIndex;
        while (idx <= hLen - nLen) {
            int found = haystackLower.indexOf(needleLower, idx);
            if (found < 0) return -1;
            boolean leftOk = (found == 0) || !isNickChar(haystackLower.charAt(found - 1));
            int after = found + nLen;
            boolean rightOk = (after >= hLen) || !isNickChar(haystackLower.charAt(after));
            if (leftOk && rightOk) {
                return found;
            }
            idx = found + 1;
        }
        return -1;
    }

    private static boolean isNickChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_';
    }

    private static Component recolorNameInComponent(Component original, String rawName, int rgb) {
        if (rawName == null || rawName.isBlank()) {
            return original.copy().withStyle(Style.EMPTY.withColor(rgb));
        }

        List<Component> parts = original.toFlatList();
        if (parts.isEmpty()) {
            return original.copy().withStyle(Style.EMPTY.withColor(rgb));
        }

        String needleLower = rawName.toLowerCase(Locale.ROOT);
        MutableComponent rebuilt = Component.empty();
        boolean matchedAny = false;

        for (Component part : parts) {
            String txt = part.getString();
            int idx = txt.toLowerCase(Locale.ROOT).indexOf(needleLower);
            if (idx >= 0) {
                Style st = part.getStyle();
                matchedAny = true;
                if (idx > 0) {
                    rebuilt.append(Component.literal(txt.substring(0, idx)).withStyle(st));
                }
                String mid = txt.substring(idx, idx + rawName.length());
                rebuilt.append(Component.literal(mid).withStyle(st.withColor(rgb)));
                if (idx + rawName.length() < txt.length()) {
                    rebuilt.append(Component.literal(txt.substring(idx + rawName.length())).withStyle(st));
                }
            } else {
                rebuilt.append(part);
            }
        }

        if (!matchedAny) {
            return original.copy().withStyle(original.getStyle().withColor(rgb));
        }
        return rebuilt;
    }
}
