package mod.addon;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

public class AddonXrayRenderer {
    private static final int   MAX_RENDERED_BLOCKS = 180;
    private static final long  SCAN_COOLDOWN_MS    = 300L;
    private static final long  MAX_SCAN_BUDGET_NS  = 300_000L; // 0.30ms max per frame -> zero frame spikes
    private static final float NEAR_CLIP           = 0.08f;

    private static final int[][] CUBE_EDGES = {
            {0, 1}, {1, 2}, {2, 3}, {3, 0},
            {4, 5}, {5, 6}, {6, 7}, {7, 4},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
    };

    public record LookTarget(String id, String displayName, boolean isCustomEntity) {
    }

    public record FoundBox(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            String id, String displayName, int color, double distSq) {
    }

    private record CustomEntityInfo(String id, String displayName, double cx, double cy, double cz, double halfSize, int priority) {
    }

    private final List<FoundBox> foundBoxes = new ArrayList<>(MAX_RENDERED_BLOCKS);
    private final List<FoundBox> stagingCandidates = new ArrayList<>(256);
    private final Set<Block> cachedTargetBlocks = Collections.newSetFromMap(new IdentityHashMap<>(64));
    private final Set<String> cachedEntityTargets = new HashSet<>();
    private boolean matchAllCustomEntities = false;
    private final Map<Block, String> blockToId = new IdentityHashMap<>(64);
    private final Map<Block, String> blockToName = new IdentityHashMap<>(64);
    private final Map<Block, Integer> blockToColor = new IdentityHashMap<>(64);
    private final Predicate<BlockState> sectionPredicate = state -> cachedTargetBlocks.contains(state.getBlock());

    private final float[] scratchVx = new float[8];
    private final float[] scratchVy = new float[8];
    private final float[] scratchVz = new float[8];

    private int cachedListHash = 0;
    private long lastScanCompleteMs = 0L;
    private boolean dirty = true;

    // Incremental multi-frame scan state
    private boolean scanInProgress = false;
    private ClientLevel scanLevel = null;
    private double scanPx, scanPy, scanPz, scanRSq;
    private int scanMinY, scanMaxY;
    private int scanMinCx, scanMaxCx, scanMinCz, scanMaxCz;
    private int scanCurCx, scanCurCz;

    public void markDirty() {
        this.dirty = true;
        this.scanInProgress = false;
    }

    public void clear() {
        foundBoxes.clear();
        stagingCandidates.clear();
        scanInProgress = false;
        dirty = true;
    }

    public int getFoundCount() {
        return foundBoxes.size();
    }

    private static CustomEntityInfo inspectCustomEntity(Entity ent) {
        if (ent instanceof Display.ItemDisplay itemDisp) {
            Display.ItemDisplay.ItemRenderState rs = itemDisp.itemRenderState();
            if (rs != null && rs.itemStack() != null && !rs.itemStack().isEmpty()) {
                ItemStack st = rs.itemStack();
                Identifier itemId = BuiltInRegistries.ITEM.getKey(st.getItem());
                String idStr = "entity:item_display:" + (itemId != null ? itemId.toString() : "unknown");
                String shortItem = itemId != null ? itemId.getPath() : "item";
                return new CustomEntityInfo(idStr, "3D Объект (" + shortItem + ")",
                        ent.getX(), ent.getY() + 0.25, ent.getZ(), 0.38, 3);
            }
        } else if (ent instanceof Display.BlockDisplay blockDisp) {
            Display.BlockDisplay.BlockRenderState rs = blockDisp.blockRenderState();
            if (rs != null && rs.blockState() != null && !rs.blockState().isAir()) {
                Block b = rs.blockState().getBlock();
                Identifier bid = BuiltInRegistries.BLOCK.getKey(b);
                String idStr = "entity:block_display:" + (bid != null ? bid.toString() : "block");
                return new CustomEntityInfo(idStr, "3D Блок (" + b.getName().getString() + ")",
                        ent.getX() + 0.4, ent.getY() + 0.4, ent.getZ() + 0.4, 0.42, 3);
            }
        } else if (ent instanceof ArmorStand stand) {
            ItemStack head = stand.getItemBySlot(EquipmentSlot.HEAD);
            ItemStack hand = stand.getItemBySlot(EquipmentSlot.MAINHAND);
            ItemStack chosen = (head != null && !head.isEmpty()) ? head : hand;
            if (chosen != null && !chosen.isEmpty()) {
                Identifier itemId = BuiltInRegistries.ITEM.getKey(chosen.getItem());
                String idStr = "entity:armor_stand:" + (itemId != null ? itemId.toString() : "item");
                String shortItem = itemId != null ? itemId.getPath() : "head";
                double cy = stand.getY() + (stand.isSmall() ? 0.82 : 1.55);
                return new CustomEntityInfo(idStr, "3D Модель (" + shortItem + ")",
                        stand.getX(), cy, stand.getZ(), 0.38, 2);
            }
        } else if (ent instanceof Interaction) {
            double h = Math.max(0.4, ent.getBbHeight());
            return new CustomEntityInfo("entity:interaction", "3D Интерактив (Хитбокс)",
                    ent.getX(), ent.getY() + h * 0.5, ent.getZ(), 0.36, 1);
        }
        return null;
    }

    public static LookTarget getLookAtTarget(Minecraft client) {
        if (client == null || client.level == null) return null;
        Entity camEnt = client.getCameraEntity();
        if (camEnt == null) return null;

        Vec3 eye = camEnt.getEyePosition();
        Vec3 dir = camEnt.getViewVector(1.0f);

        double maxRayDist = 64.0;
        Block solidBlock = null;
        HitResult blockHit = camEnt.pick(64.0, 1.0f, false);
        if (blockHit instanceof BlockHitResult bhr && blockHit.getType() == HitResult.Type.BLOCK) {
            BlockState st = client.level.getBlockState(bhr.getBlockPos());
            if (!st.isAir()) {
                solidBlock = st.getBlock();
                maxRayDist = Math.sqrt(blockHit.getLocation().distanceToSqr(eye)) + 0.75;
            }
        }

        CustomEntityInfo bestEnt = null;
        double bestScore = Double.MAX_VALUE;

        for (Entity ent : client.level.entitiesForRendering()) {
            if (ent == camEnt) continue;
            CustomEntityInfo info = inspectCustomEntity(ent);
            if (info == null) continue;

            double hitT = raySphereCheck(eye, dir, info.cx, info.cy, info.cz, 0.78, maxRayDist);
            if (hitT < 0) {
                hitT = raySphereCheck(eye, dir, ent.getX(), ent.getY() + 0.35, ent.getZ(), 0.78, maxRayDist);
            }
            if (hitT >= 0) {
                double score = hitT - info.priority * 1.5;
                if (score < bestScore) {
                    bestScore = score;
                    bestEnt = info;
                }
            }
        }

        if (bestEnt != null) {
            return new LookTarget(bestEnt.id, bestEnt.displayName, true);
        }

        if (solidBlock != null) {
            Identifier bid = BuiltInRegistries.BLOCK.getKey(solidBlock);
            if (bid != null) {
                return new LookTarget(bid.toString(), solidBlock.getName().getString(), false);
            }
        }
        return null;
    }

    private static double raySphereCheck(Vec3 orig, Vec3 dir, double cx, double cy, double cz, double radius, double maxDist) {
        double ocx = cx - orig.x;
        double ocy = cy - orig.y;
        double ocz = cz - orig.z;
        double proj = ocx * dir.x + ocy * dir.y + ocz * dir.z;
        if (proj < 0.1 || proj > maxDist) return -1.0;

        double perpSq = (ocx * ocx + ocy * ocy + ocz * ocz) - proj * proj;
        if (perpSq <= radius * radius) {
            return proj;
        }
        return -1.0;
    }

    public static String getLocalizedBlockName(String targetId) {
        if (targetId == null) return "";
        if (targetId.equals("entity:all_custom")) return "Все 3D Объекты / Секретки";
        if (targetId.equals("entity:interaction")) return "3D Интерактив (Хитбокс)";
        if (targetId.startsWith("entity:item_display:")) {
            String sub = targetId.substring("entity:item_display:".length());
            int c = sub.indexOf(':');
            return "3D Объект (" + (c >= 0 ? sub.substring(c + 1) : sub) + ")";
        }
        if (targetId.startsWith("entity:block_display:")) {
            String sub = targetId.substring("entity:block_display:".length());
            return "3D Блок (" + getLocalizedBlockName(sub) + ")";
        }
        if (targetId.startsWith("entity:armor_stand:")) {
            String sub = targetId.substring("entity:armor_stand:".length());
            int c = sub.indexOf(':');
            return "3D Модель (" + (c >= 0 ? sub.substring(c + 1) : sub) + ")";
        }

        Identifier id = Identifier.tryParse(targetId);
        if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
            Block b = BuiltInRegistries.BLOCK.getValue(id);
            if (b != null && b != Blocks.AIR) {
                return b.getName().getString();
            }
        }
        int colon = targetId.indexOf(':');
        return colon >= 0 ? targetId.substring(colon + 1) : targetId;
    }

    public void toggleLookAtBlock(Minecraft client, AddonConfig cfg) {
        LookTarget target = getLookAtTarget(client);
        if (target == null) {
            AddonClient.notifyChat("§7Наведи прицел на любой блок или кастомный 3D-объект (до 64м)!");
            return;
        }

        String idStr = target.id();
        String rusName = target.displayName();

        if (cfg.xrayBlocks.contains(idStr)) {
            cfg.xrayBlocks.remove(idStr);
            cfg.save();
            markDirty();
            AddonClient.notifyChat("§c- Убран из X-Ray: §f" + rusName + " §8(" + idStr + ")");
        } else {
            cfg.xrayBlocks.add(0, idStr);
            if (!cfg.xrayEnabled) {
                cfg.xrayEnabled = true;
            }
            cfg.save();
            markDirty();
            String prefix = target.isCustomEntity() ? "§e+ Подсветка 3D-сущности: §f" : "§a+ Подсветка сквозь блоки: §f";
            AddonClient.notifyChat(prefix + rusName + " §8(" + idStr + ")");
        }
    }

    public static int getBlockColor(String blockId) {
        if (blockId == null) return 0xFFFF2E54;
        if (blockId.startsWith("entity:")) return 0xFFFFE02E;

        String path = blockId.contains(":") ? blockId.substring(blockId.indexOf(':') + 1) : blockId;

        if (path.contains("diamond"))        return 0xFF00F0FF;
        if (path.contains("ancient_debris") || path.contains("netherite")) return 0xFFFF5E1A;
        if (path.contains("emerald"))        return 0xFF1AFF6E;
        if (path.contains("gold") || path.contains("gilded")) return 0xFFFFD819;
        if (path.contains("lapis"))          return 0xFF3D7BFF;
        if (path.contains("redstone"))       return 0xFFFF2438;
        if (path.contains("iron"))           return 0xFFFFB085;
        if (path.contains("copper"))         return 0xFFFF7F42;
        if (path.contains("quartz"))         return 0xFFF5EFE6;
        if (path.contains("amethyst"))       return 0xFFC259FF;
        if (path.contains("spawner") || path.contains("vault")) return 0xFFD938FF;
        if (path.contains("ender_chest"))    return 0xFFA64DFF;
        if (path.contains("shulker_box"))    return 0xFFFF52C8;
        if (path.contains("chest") || path.contains("barrel") || path.contains("hopper")) return 0xFFFFAE2B;
        if (path.contains("obsidian") || path.contains("anchor")) return 0xFF9146FF;

        int hash = path.hashCode() & 0x7FFFFFFF;
        float hue = (hash % 360) / 360.0f;
        return hsvToArgb(hue, 0.80f, 1.0f);
    }

    private static int hsvToArgb(float h, float s, float v) {
        float hh = (h - (float) Math.floor(h)) * 6.0f;
        int sector = (int) Math.floor(hh);
        float f = hh - sector;
        float p = v * (1.0f - s);
        float q = v * (1.0f - s * f);
        float t = v * (1.0f - s * (1.0f - f));
        float r, g, b;
        switch (sector) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        int ri = Math.min(255, Math.max(0, Math.round(r * 255.0f)));
        int gi = Math.min(255, Math.max(0, Math.round(g * 255.0f)));
        int bi = Math.min(255, Math.max(0, Math.round(b * 255.0f)));
        return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
    }

    private void rebuildTargetCache(AddonConfig cfg) {
        int h = cfg.xrayBlocks.hashCode();
        if (!dirty && h == cachedListHash) return;

        cachedListHash = h;
        cachedTargetBlocks.clear();
        cachedEntityTargets.clear();
        matchAllCustomEntities = false;
        blockToId.clear();
        blockToName.clear();
        blockToColor.clear();
        scanInProgress = false;

        for (String raw : cfg.xrayBlocks) {
            if (raw == null) continue;
            if (raw.equals("entity:all_custom")) {
                matchAllCustomEntities = true;
                continue;
            }
            if (raw.startsWith("entity:")) {
                cachedEntityTargets.add(raw);
                continue;
            }
            Identifier id = Identifier.tryParse(raw);
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                Block b = BuiltInRegistries.BLOCK.getValue(id);
                if (b != null && b != Blocks.AIR && b != Blocks.CAVE_AIR && b != Blocks.VOID_AIR) {
                    String idStr = id.toString();
                    cachedTargetBlocks.add(b);
                    blockToId.put(b, idStr);
                    blockToName.put(b, b.getName().getString());
                    blockToColor.put(b, getBlockColor(idStr));
                }
            }
        }
    }

    private void scanWorldIncremental(Minecraft client, AddonConfig cfg) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            foundBoxes.clear();
            stagingCandidates.clear();
            scanInProgress = false;
            return;
        }

        if (scanLevel != level) {
            scanLevel = level;
            foundBoxes.clear();
            stagingCandidates.clear();
            scanInProgress = false;
            dirty = true;
        }

        rebuildTargetCache(cfg);
        boolean wantEntities = matchAllCustomEntities || !cachedEntityTargets.isEmpty();
        if (cachedTargetBlocks.isEmpty() && !wantEntities) {
            foundBoxes.clear();
            stagingCandidates.clear();
            scanInProgress = false;
            dirty = false;
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (!scanInProgress) {
            if (!dirty && (nowMs - lastScanCompleteMs) < SCAN_COOLDOWN_MS) {
                return;
            }
            dirty = false;
            stagingCandidates.clear();

            Vec3 eye = client.player.getEyePosition();
            scanPx = eye.x;
            scanPy = eye.y;
            scanPz = eye.z;

            int radius = cfg.xrayRadius;
            scanRSq = (double) radius * (double) radius;
            scanMinY = Math.max(level.getMinY(), (int) Math.floor(scanPy - radius));
            scanMaxY = Math.min(level.getMaxY() - 1, (int) Math.ceil(scanPy + radius));

            scanMinCx = ((int) Math.floor(scanPx - radius)) >> 4;
            scanMaxCx = ((int) Math.floor(scanPx + radius)) >> 4;
            scanMinCz = ((int) Math.floor(scanPz - radius)) >> 4;
            scanMaxCz = ((int) Math.floor(scanPz + radius)) >> 4;

            scanCurCx = scanMinCx;
            scanCurCz = scanMinCz;
            scanInProgress = true;
        }

        // 1. Incrementally scan chunk columns within strict 0.30ms frame budget
        if (!cachedTargetBlocks.isEmpty() && scanCurCx <= scanMaxCx) {
            long startNs = System.nanoTime();
            ClientChunkCache cm = level.getChunkSource();
            int bottomSecCoord = level.getMinSectionY();

            while (scanCurCx <= scanMaxCx) {
                if (cm.hasChunk(scanCurCx, scanCurCz)) {
                    LevelChunk chunk = cm.getChunkNow(scanCurCx, scanCurCz);
                    if (chunk != null) {
                        scanSingleChunk(chunk, scanCurCx, scanCurCz, bottomSecCoord);
                    }
                }

                scanCurCz++;
                if (scanCurCz > scanMaxCz) {
                    scanCurCz = scanMinCz;
                    scanCurCx++;
                }

                if ((System.nanoTime() - startNs) >= MAX_SCAN_BUDGET_NS) {
                    return; // Resume seamlessly next frame without stalling FPS
                }
            }
        }

        // 2. Scan Custom 3D Entities & finalize pass
        if (wantEntities) {
            List<double[]> clusteredCenters = new ArrayList<>();
            for (Entity ent : level.entitiesForRendering()) {
                if (ent == client.player) continue;
                double dx = ent.getX() - scanPx;
                double dy = ent.getY() - scanPy;
                double dz = ent.getZ() - scanPz;
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq > scanRSq) continue;

                CustomEntityInfo info = inspectCustomEntity(ent);
                if (info == null) continue;
                if (matchAllCustomEntities && info.priority <= 1 && !cachedEntityTargets.contains(info.id)) {
                    continue;
                }
                if (!matchAllCustomEntities && !cachedEntityTargets.contains(info.id)) {
                    continue;
                }

                boolean merged = false;
                for (double[] prev : clusteredCenters) {
                    double cdx = info.cx - prev[0];
                    double cdy = info.cy - prev[1];
                    double cdz = info.cz - prev[2];
                    if (cdx * cdx + cdy * cdy + cdz * cdz < 1.32) {
                        merged = true;
                        break;
                    }
                }
                if (merged) continue;
                clusteredCenters.add(new double[]{info.cx, info.cy, info.cz});

                double hs = info.halfSize;
                stagingCandidates.add(new FoundBox(
                        info.cx - hs, info.cy - hs, info.cz - hs,
                        info.cx + hs, info.cy + hs, info.cz + hs,
                        info.id, info.displayName, getBlockColor(info.id), distSq));
            }
        }

        stagingCandidates.sort(Comparator.comparingDouble(FoundBox::distSq));
        foundBoxes.clear();
        int limit = Math.min(MAX_RENDERED_BLOCKS, stagingCandidates.size());
        for (int i = 0; i < limit; i++) {
            foundBoxes.add(stagingCandidates.get(i));
        }

        scanInProgress = false;
        lastScanCompleteMs = nowMs;
    }

    private void scanSingleChunk(LevelChunk chunk, int cx, int cz, int bottomSecCoord) {
        LevelChunkSection[] sections = chunk.getSections();
        int chunkBaseX = cx << 4;
        int chunkBaseZ = cz << 4;

        for (int sIdx = 0; sIdx < sections.length; sIdx++) {
            LevelChunkSection sec = sections[sIdx];
            if (sec == null || sec.hasOnlyAir()) continue;

            int secBaseY = (bottomSecCoord + sIdx) << 4;
            if (secBaseY + 15 < scanMinY || secBaseY > scanMaxY) continue;
            if (!sec.maybeHas(sectionPredicate)) continue;

            for (int ly = 0; ly < 16; ly++) {
                int wy = secBaseY + ly;
                if (wy < scanMinY || wy > scanMaxY) continue;
                double dy = (wy + 0.5) - scanPy;
                double dySq = dy * dy;
                if (dySq > scanRSq) continue;

                for (int lz = 0; lz < 16; lz++) {
                    int wz = chunkBaseZ + lz;
                    double dz = (wz + 0.5) - scanPz;
                    double dyzSq = dySq + dz * dz;
                    if (dyzSq > scanRSq) continue;

                    for (int lx = 0; lx < 16; lx++) {
                        Block b = sec.getBlockState(lx, ly, lz).getBlock();
                        if (!cachedTargetBlocks.contains(b)) continue;

                        int wx = chunkBaseX + lx;
                        double dx = (wx + 0.5) - scanPx;
                        double distSq = dyzSq + dx * dx;
                        if (distSq <= scanRSq) {
                            String id = blockToId.getOrDefault(b, "minecraft:stone");
                            String name = blockToName.getOrDefault(b, id);
                            int col = blockToColor.getOrDefault(b, 0xFFFF2E54);
                            stagingCandidates.add(new FoundBox(
                                    wx + 0.015, wy + 0.015, wz + 0.015,
                                    wx + 0.985, wy + 0.985, wz + 0.985,
                                    id, name, col, distSq));
                        }
                    }
                }
            }
        }
    }

    public void renderEsp(GuiGraphicsExtractor gfx, AddonConfig cfg) {
        if (!cfg.xrayEnabled) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.gameRenderer == null) return;

        scanWorldIncremental(mc, cfg);
        if (foundBoxes.isEmpty()) return;

        Camera cam = mc.gameRenderer.mainCamera();
        if (cam == null || !cam.isInitialized()) return;

        Vec3 camPos = cam.position();
        float fov = Math.max(10.0f, Math.min(170.0f, cam.getFov()));

        int sw = gfx.guiWidth();
        int sh = gfx.guiHeight();
        if (sw <= 0 || sh <= 0) return;

        float aspect = (float) sw / (float) sh;
        float m11 = 1.0f / (float) Math.tan(Math.toRadians(fov * 0.5));
        float m00 = m11 / aspect;
        float halfW = sw * 0.5f;
        float halfH = sh * 0.5f;

        double yawRad = Math.toRadians(cam.yRot());
        double pitchRad = Math.toRadians(cam.xRot());
        float sy = (float) Math.sin(yawRad);
        float cy = (float) Math.cos(yawRad);
        float sp = (float) Math.sin(pitchRad);
        float cp = (float) Math.cos(pitchRad);

        float rx = -cy,      ry = 0.0f, rz = -sy;
        float ux = -sy * sp, uy = cp,   uz = cy * sp;
        float fx = -sy * cp, fy = -sp,  fz = cy * cp;

        float[] vx = scratchVx;
        float[] vy = scratchVy;
        float[] vz = scratchVz;

        FoundBox hoveredBox = null;
        float bestCenterDistSq = 18.0f * 18.0f;

        for (int idx = foundBoxes.size() - 1; idx >= 0; idx--) {
            FoundBox fb = foundBoxes.get(idx);

            float minX = (float) (fb.minX - camPos.x);
            float maxX = (float) (fb.maxX - camPos.x);
            float minY = (float) (fb.minY - camPos.y);
            float maxY = (float) (fb.maxY - camPos.y);
            float minZ = (float) (fb.minZ - camPos.z);
            float maxZ = (float) (fb.maxZ - camPos.z);

            boolean anyInFront = false;
            for (int c = 0; c < 8; c++) {
                float wx = (c == 1 || c == 2 || c == 5 || c == 6) ? maxX : minX;
                float wy = (c >= 4) ? maxY : minY;
                float wz = (c == 2 || c == 3 || c == 6 || c == 7) ? maxZ : minZ;

                vx[c] = wx * rx + wy * ry + wz * rz;
                vy[c] = wx * ux + wy * uy + wz * uz;
                vz[c] = wx * fx + wy * fy + wz * fz;
                if (vz[c] >= NEAR_CLIP) anyInFront = true;
            }
            if (!anyInFront) continue;

            int baseRgb = fb.color & 0x00FFFFFF;
            int lineCol = 0xEB000000 | baseRgb;
            int haloCol = 0x55000000;

            for (int[] edge : CUBE_EDGES) {
                int a = edge[0];
                int b = edge[1];
                drawClipped3DSegment(gfx, vx[a], vy[a], vz[a], vx[b], vy[b], vz[b],
                        m00, m11, halfW, halfH, sw, sh, lineCol, haloCol);
            }

            float cxW = (minX + maxX) * 0.5f;
            float cyW = (minY + maxY) * 0.5f;
            float czW = (minZ + maxZ) * 0.5f;
            float cvx = cxW * rx + cyW * ry + czW * rz;
            float cvy = cxW * ux + cyW * uy + czW * uz;
            float cvz = cxW * fx + cyW * fy + czW * fz;

            if (cvz >= NEAR_CLIP) {
                float sx = (cvx * m00 / cvz) * halfW + halfW;
                float sy2 = halfH - (cvy * m11 / cvz) * halfH;

                float dcx = sx - halfW;
                float dcy = sy2 - halfH;
                float cDistSq = dcx * dcx + dcy * dcy;
                if (cDistSq < bestCenterDistSq) {
                    bestCenterDistSq = cDistSq;
                    hoveredBox = fb;
                }
            }
        }

        if (hoveredBox != null && mc.gui != null && mc.gui.screen() == null) {
            Font font = mc.font;
            double curDx = (hoveredBox.minX + hoveredBox.maxX) * 0.5 - camPos.x;
            double curDy = (hoveredBox.minY + hoveredBox.maxY) * 0.5 - camPos.y;
            double curDz = (hoveredBox.minZ + hoveredBox.maxZ) * 0.5 - camPos.z;
            int distM = (int) Math.round(Math.sqrt(curDx * curDx + curDy * curDy + curDz * curDz));
            String tag = hoveredBox.displayName + " §7[" + distM + "м]";
            int tw = font.width(tag) + 8;
            int tx = (sw - tw) / 2;
            int ty = sh / 2 + 10;
            gfx.fill(tx, ty, tx + tw, ty + 12, 0xB80E070B);
            gfx.fill(tx, ty, tx + 2, ty + 12, hoveredBox.color);
            gfx.text(font, tag, tx + 4, ty + 2, 0xFFF5F3F7);
        }
    }

    private static void drawClipped3DSegment(
            GuiGraphicsExtractor gfx,
            float ax, float ay, float az,
            float bx, float by, float bz,
            float m00, float m11, float halfW, float halfH, int sw, int sh,
            int lineCol, int haloCol) {

        if (az < NEAR_CLIP && bz < NEAR_CLIP) return;

        if (az < NEAR_CLIP) {
            float t = (NEAR_CLIP - az) / (bz - az);
            ax = ax + (bx - ax) * t;
            ay = ay + (by - ay) * t;
            az = NEAR_CLIP;
        } else if (bz < NEAR_CLIP) {
            float t = (NEAR_CLIP - bz) / (az - bz);
            bx = bx + (ax - bx) * t;
            by = by + (ay - by) * t;
            bz = NEAR_CLIP;
        }

        float sx1 = (ax * m00 / az) * halfW + halfW;
        float sy1 = halfH - (ay * m11 / az) * halfH;
        float sx2 = (bx * m00 / bz) * halfW + halfW;
        float sy2 = halfH - (by * m11 / bz) * halfH;

        drawClippedScreenLine(gfx, sx1, sy1, sx2, sy2, 2.1f, haloCol, sw, sh);
        drawClippedScreenLine(gfx, sx1, sy1, sx2, sy2, 1.15f, lineCol, sw, sh);
    }

    private static void drawClippedScreenLine(
            GuiGraphicsExtractor gfx, float x1, float y1, float x2, float y2,
            float thickness, int color, int sw, int sh) {

        float minX = -4.0f, maxX = sw + 4.0f;
        float minY = -4.0f, maxY = sh + 4.0f;
        float dx = x2 - x1;
        float dy = y2 - y1;

        float u1 = 0.0f;
        float u2 = 1.0f;

        // Inline zero-allocation Liang-Barsky clipping (left, right, top, bottom)
        float p0 = -dx, q0 = x1 - minX;
        if (Math.abs(p0) < 1e-5f) { if (q0 < 0.0f) return; }
        else { float r = q0 / p0; if (p0 < 0.0f) { if (r > u2) return; if (r > u1) u1 = r; } else { if (r < u1) return; if (r < u2) u2 = r; } }

        float p1 = dx, q1 = maxX - x1;
        if (Math.abs(p1) < 1e-5f) { if (q1 < 0.0f) return; }
        else { float r = q1 / p1; if (p1 < 0.0f) { if (r > u2) return; if (r > u1) u1 = r; } else { if (r < u1) return; if (r < u2) u2 = r; } }

        float p2 = -dy, q2 = y1 - minY;
        if (Math.abs(p2) < 1e-5f) { if (q2 < 0.0f) return; }
        else { float r = q2 / p2; if (p2 < 0.0f) { if (r > u2) return; if (r > u1) u1 = r; } else { if (r < u1) return; if (r < u2) u2 = r; } }

        float p3 = dy, q3 = maxY - y1;
        if (Math.abs(p3) < 1e-5f) { if (q3 < 0.0f) return; }
        else { float r = q3 / p3; if (p3 < 0.0f) { if (r > u2) return; if (r > u1) u1 = r; } else { if (r < u1) return; if (r < u2) u2 = r; } }

        float cx1 = x1 + u1 * dx;
        float cy1 = y1 + u1 * dy;
        float cx2 = x1 + u2 * dx;
        float cy2 = y1 + u2 * dy;

        float segDx = cx2 - cx1;
        float segDy = cy2 - cy1;
        float len = (float) Math.hypot(segDx, segDy);
        if (len < 0.35f) return;

        Matrix3x2fStack m = gfx.pose();
        m.pushMatrix();
        m.translate(cx1, cy1);
        m.rotate((float) Math.atan2(segDy, segDx));
        m.scale(len / 100.0f, thickness * 0.5f);
        gfx.fill(0, -1, 100, 1, color);
        m.popMatrix();
    }
}
