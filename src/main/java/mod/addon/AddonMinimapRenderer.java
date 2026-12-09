package mod.addon;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class AddonMinimapRenderer {
    private static final Identifier MAP_TEX_ID = Identifier.fromNamespaceAndPath("addon", "dynamic/minimap_hd");

    private static final int TEX_RES      = 256; // 256x256 North-Up GPU texture with hardware LINEAR filtering
    private static final int CACHE_CHUNKS = 48;  // 48x48 chunks = 768x768 blocks (±384m, covers full 240m * sqrt(2) rotated!)
    private static final int CACHE_SIZE   = CACHE_CHUNKS * 16;
    private static final int CACHE_HALF   = CACHE_SIZE / 2;
    private static final int VOID_COLOR   = 0xFF0C0B10;

    // Strict per-frame scan budget: 0.25 milliseconds max -> zero frame spikes!
    private static final long MAX_SCAN_BUDGET_NS = 250_000L;
    private static final float ROT_OVERSCAN      = 1.43f; // > sqrt(2) so 45-deg GPU rotation never clips corners

    private static final byte FLAG_KNOWN = 1;
    private static final byte FLAG_WALL  = 2;

    // Pre-sorted spiral of chunk offsets (dcx, dcz) from center outward for instant nearby terrain
    private static final int[] SPIRAL_DCX;
    private static final int[] SPIRAL_DCZ;
    private static final int[] SPIRAL_DIST_SQ;

    static {
        int r = CACHE_CHUNKS / 2;
        List<int[]> pts = new ArrayList<>((2 * r + 1) * (2 * r + 1));
        for (int dz = -r; dz <= r; dz++) {
            for (int dx = -r; dx <= r; dx++) {
                int d2 = dx * dx + dz * dz;
                if (d2 <= r * r) {
                    pts.add(new int[]{dx, dz, d2});
                }
            }
        }
        pts.sort(Comparator.comparingInt(a -> a[2]));
        SPIRAL_DCX = new int[pts.size()];
        SPIRAL_DCZ = new int[pts.size()];
        SPIRAL_DIST_SQ = new int[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            int[] p = pts.get(i);
            SPIRAL_DCX[i] = p[0];
            SPIRAL_DCZ[i] = p[1];
            SPIRAL_DIST_SQ[i] = p[2];
        }
    }

    private static final class LinearDynamicTexture extends DynamicTexture {
        LinearDynamicTexture(int width, int height) {
            super(() -> "addon_minimap_hd", width, height, false);
            applyLinearSampler();
        }

        void applyLinearSampler() {
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }

        @Override
        public void upload() {
            super.upload();
            applyLinearSampler();
        }
    }

    private final int[]   rawColors        = new int[CACHE_SIZE * CACHE_SIZE];
    private final int[]   shadedColors     = new int[CACHE_SIZE * CACHE_SIZE];
    private final short[] surfaceHeights   = new short[CACHE_SIZE * CACHE_SIZE];
    private final byte[]  surfaceFlags     = new byte[CACHE_SIZE * CACHE_SIZE];
    private final long[]  chunkScannedAtMs = new long[CACHE_CHUNKS * CACHE_CHUNKS];

    private final Map<Block, Integer> blockColorCache = new IdentityHashMap<>(256);
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
    private final List<Plip> reusablePlips = new ArrayList<>(48);

    private LinearDynamicTexture mapTexture = null;

    private int cacheOriginX = Integer.MIN_VALUE;
    private int cacheOriginZ = Integer.MIN_VALUE;
    private int lastPlayerBlockY = Integer.MIN_VALUE;
    private int lastScanMode = -1;
    private boolean lastIndoorState = false;
    private long lastIndoorCheckMs = 0L;
    private int spiralCursor = 0;
    private ClientLevel lastLevel = null;

    // North-Up GPU texture anchor state
    private double texCenterWx = Double.NaN;
    private double texCenterWz = Double.NaN;
    private int    texZoomBlocks = -1;
    private long   lastTexUploadMs = 0L;
    private boolean texDirty = true;

    private boolean dragging = false;
    private boolean resizing = false;
    private int dragOffX = 0;
    private int dragOffY = 0;
    private int startSize = 106;
    private int startMx = 0;
    private int startMy = 0;

    private record Plip(AbstractClientPlayer player, String name, AddonConfig.PlayerTagEntry tag,
                        float sx, float sy, double dist, int dy, boolean clamped) {
    }

    public AddonMinimapRenderer() {
        Arrays.fill(shadedColors, VOID_COLOR);
    }

    public record NearbyPlayerEntry(String name, PlayerSkin skin, double dist, int dy) {
    }

    public void markForceRescan() {
        lastScanMode = -1;
        Arrays.fill(chunkScannedAtMs, 0L);
        spiralCursor = 0;
        texDirty = true;
    }

    public void adjustZoom(AddonConfig cfg, int dir) {
        if (cfg == null || dir == 0) return;
        int step = Math.max(6, (int) Math.round(cfg.minimapZoomBlocks * 0.15));
        cfg.minimapZoomBlocks = Math.max(16, Math.min(240, cfg.minimapZoomBlocks + dir * step));
        texDirty = true;
        cfg.save();
    }

    public List<NearbyPlayerEntry> getNearbyPlayers(Minecraft mc, double maxRange) {
        List<NearbyPlayerEntry> out = new ArrayList<>();
        if (mc == null || mc.level == null || mc.player == null) return out;

        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();
        double maxSq = maxRange * maxRange;

        for (AbstractClientPlayer p : mc.level.players()) {
            if (p == mc.player || p.isSpectator()) continue;
            String name = p.getScoreboardName();
            if (name == null || name.isBlank()) continue;
            if (p.isInvisible() && name.startsWith("CIT-")) continue;

            // Built-in Fair-Play: never reveal invisible players or sneaking players hidden behind blocks
            if (p.isInvisibleTo(mc.player)) continue;
            if (p.isDiscrete() && !mc.player.hasLineOfSight(p)) continue;

            double dx = p.getX() - px;
            double dz = p.getZ() - pz;
            double dSq = dx * dx + dz * dz;
            if (dSq > maxSq) continue;

            int dy = (int) Math.round(p.getY() - py);
            out.add(new NearbyPlayerEntry(name, p.getSkin(), Math.sqrt(dSq), dy));
        }

        out.sort(Comparator.comparingDouble(NearbyPlayerEntry::dist));
        return out;
    }

    public boolean onChatScreenMouseDown(double mx, double my) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.minimapEnabled) return false;

        Minecraft mc = Minecraft.getInstance();
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        clampPos(cfg, sw, sh);

        int totalH = cfg.minimapSize + (cfg.minimapShowCoords ? 14 : 0);
        if (mx >= cfg.minimapX && mx <= cfg.minimapX + cfg.minimapSize
                && my >= cfg.minimapY && my <= cfg.minimapY + totalH) {
            if (my >= cfg.minimapY + 2 && my <= cfg.minimapY + 14) {
                int minusX = cfg.minimapX + cfg.minimapSize - 26;
                int plusX  = cfg.minimapX + cfg.minimapSize - 14;
                if (mx >= minusX && mx < plusX) {
                    adjustZoom(cfg, 1);
                    return true;
                }
                if (mx >= plusX && mx <= cfg.minimapX + cfg.minimapSize - 2) {
                    adjustZoom(cfg, -1);
                    return true;
                }
            }
            if (mx >= cfg.minimapX + cfg.minimapSize - 10
                    && my >= cfg.minimapY + cfg.minimapSize - 10
                    && my <= cfg.minimapY + cfg.minimapSize + 2) {
                resizing = true;
                startSize = cfg.minimapSize;
                startMx = (int) Math.round(mx);
                startMy = (int) Math.round(my);
            } else {
                dragging = true;
                dragOffX = (int) Math.round(mx) - cfg.minimapX;
                dragOffY = (int) Math.round(my) - cfg.minimapY;
            }
            return true;
        }
        return false;
    }

    public boolean onChatScreenMouseUp() {
        if (dragging || resizing) {
            dragging = false;
            resizing = false;
            if (AddonClient.CONFIG != null) {
                AddonClient.CONFIG.save();
            }
            return true;
        }
        return false;
    }

    public boolean onChatScreenScroll(double mx, double my, double vertical) {
        AddonConfig cfg = AddonClient.CONFIG;
        if (cfg == null || !cfg.minimapEnabled) return false;
        int dir = vertical > 0 ? -1 : (vertical < 0 ? 1 : 0);
        if (dir == 0) return false;

        if (mx >= cfg.minimapX && mx <= cfg.minimapX + cfg.minimapSize
                && my >= cfg.minimapY && my <= cfg.minimapY + cfg.minimapSize) {
            adjustZoom(cfg, dir);
            return true;
        }
        return false;
    }

    private void clampPos(AddonConfig cfg, int sw, int sh) {
        cfg.minimapSize = Math.max(72, Math.min(176, cfg.minimapSize));
        int totalH = cfg.minimapSize + (cfg.minimapShowCoords ? 14 : 0);
        cfg.minimapX = Math.max(5, Math.min(sw - cfg.minimapSize - 5, cfg.minimapX));
        cfg.minimapY = Math.max(5, Math.min(sh - totalH - 16, cfg.minimapY));
    }

    private void ensureTexture(Minecraft mc) {
        if (mapTexture == null) {
            mapTexture = new LinearDynamicTexture(TEX_RES, TEX_RES);
            mc.getTextureManager().register(MAP_TEX_ID, mapTexture);
            texDirty = true;
        }
    }

    private static boolean isInvisibleBarrierOrAir(BlockState st) {
        if (st.isAir()) return true;
        Block b = st.getBlock();
        return b == Blocks.BARRIER || b == Blocks.LIGHT || b == Blocks.STRUCTURE_VOID;
    }

    private int resolveFastBlockColor(ClientLevel level, int wx, int wy, int wz, BlockState st) {
        Block b = st.getBlock();
        Integer cached = blockColorCache.get(b);
        if (cached != null) {
            return cached;
        }
        int rgb = computeBlockColorOnce(level, wx, wy, wz, b, st);
        blockColorCache.put(b, rgb);
        return rgb;
    }

    private int computeBlockColorOnce(ClientLevel level, int wx, int wy, int wz, Block b, BlockState st) {
        if (b == Blocks.LAVA) return 0xFA5816;
        if (b == Blocks.NETHER_PORTAL) return 0x8C2EFF;
        if (b == Blocks.END_PORTAL) return 0x1A1032;
        if (b == Blocks.GLOWSTONE || b == Blocks.SHROOMLIGHT) return 0xF2C864;
        if (b == Blocks.SEA_LANTERN) return 0xB8EAE2;
        if (b == Blocks.GLASS || b == Blocks.GLASS_PANE) return 0x9AC4D4;
        if (b == Blocks.TORCH || b == Blocks.WALL_TORCH || b == Blocks.LANTERN) return 0xFFB844;

        MapColor mcCol = st.getMapColor(level, scratchPos.set(wx, wy, wz));
        if (mcCol != null && mcCol.col != 0) {
            return mcCol.col & 0x00FFFFFF;
        }
        return 0x4A4C56;
    }

    private boolean detectPlayerIndoorOrCave(ClientLevel level, int px, int py, int pz) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(px >> 4, pz >> 4);
        if (chunk == null) return false;
        if (level.dimensionType().hasCeiling()) return true;

        int topMotion = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, px & 15, pz & 15);
        int maxCheck = Math.min(topMotion + 1, py + 44);
        int solidAbove = 0;
        for (int y = py + 2; y <= maxCheck; y++) {
            BlockState st = fastGetBlock(chunk, level.getMinSectionY(), px & 15, y, pz & 15);
            if (st == null || isInvisibleBarrierOrAir(st)) continue;
            if (st.getBlock() == Blocks.GLASS || st.getFluidState().isSource()) continue;
            solidAbove++;
            if (solidAbove >= 2) {
                return true;
            }
        }
        return false;
    }

    private static BlockState fastGetBlock(LevelChunk chunk, int minSecY, int lx, int wy, int lz) {
        int secIdx = (wy >> 4) - minSecY;
        LevelChunkSection[] secs = chunk.getSections();
        if (secIdx < 0 || secIdx >= secs.length) return null;
        LevelChunkSection sec = secs[secIdx];
        if (sec == null || sec.hasOnlyAir()) return null;
        return sec.getBlockState(lx, wy & 15, lz);
    }

    private void clearAllCache() {
        Arrays.fill(rawColors, 0);
        Arrays.fill(shadedColors, VOID_COLOR);
        Arrays.fill(surfaceHeights, (short) 0);
        Arrays.fill(surfaceFlags, (byte) 0);
        Arrays.fill(chunkScannedAtMs, 0L);
    }

    /**
     * Zero-allocation in-place chunk-aligned cache shift (0 bytes GC!).
     */
    private void shiftCacheChunkAligned(int shiftChunksX, int shiftChunksZ) {
        int shiftX = shiftChunksX << 4;
        int shiftZ = shiftChunksZ << 4;
        if (Math.abs(shiftX) >= CACHE_SIZE || Math.abs(shiftZ) >= CACHE_SIZE) {
            clearAllCache();
            return;
        }

        // 1. Shift block arrays in-place
        int zStart = shiftZ >= 0 ? 0 : (CACHE_SIZE - 1);
        int zEnd   = shiftZ >= 0 ? CACHE_SIZE : -1;
        int zStep  = shiftZ >= 0 ? 1 : -1;

        for (int dz = zStart; dz != zEnd; dz += zStep) {
            int srcZ = dz + shiftZ;
            int dstRow = dz * CACHE_SIZE;
            if (srcZ < 0 || srcZ >= CACHE_SIZE) {
                Arrays.fill(rawColors, dstRow, dstRow + CACHE_SIZE, 0);
                Arrays.fill(shadedColors, dstRow, dstRow + CACHE_SIZE, VOID_COLOR);
                Arrays.fill(surfaceHeights, dstRow, dstRow + CACHE_SIZE, (short) 0);
                Arrays.fill(surfaceFlags, dstRow, dstRow + CACHE_SIZE, (byte) 0);
                continue;
            }
            int srcRow = srcZ * CACHE_SIZE;
            if (shiftX == 0) {
                if (dstRow != srcRow) {
                    System.arraycopy(rawColors, srcRow, rawColors, dstRow, CACHE_SIZE);
                    System.arraycopy(shadedColors, srcRow, shadedColors, dstRow, CACHE_SIZE);
                    System.arraycopy(surfaceHeights, srcRow, surfaceHeights, dstRow, CACHE_SIZE);
                    System.arraycopy(surfaceFlags, srcRow, surfaceFlags, dstRow, CACHE_SIZE);
                }
            } else if (shiftX > 0) {
                int copyLen = CACHE_SIZE - shiftX;
                System.arraycopy(rawColors, srcRow + shiftX, rawColors, dstRow, copyLen);
                System.arraycopy(shadedColors, srcRow + shiftX, shadedColors, dstRow, copyLen);
                System.arraycopy(surfaceHeights, srcRow + shiftX, surfaceHeights, dstRow, copyLen);
                System.arraycopy(surfaceFlags, srcRow + shiftX, surfaceFlags, dstRow, copyLen);
                Arrays.fill(rawColors, dstRow + copyLen, dstRow + CACHE_SIZE, 0);
                Arrays.fill(shadedColors, dstRow + copyLen, dstRow + CACHE_SIZE, VOID_COLOR);
                Arrays.fill(surfaceHeights, dstRow + copyLen, dstRow + CACHE_SIZE, (short) 0);
                Arrays.fill(surfaceFlags, dstRow + copyLen, dstRow + CACHE_SIZE, (byte) 0);
            } else {
                int pad = -shiftX;
                int copyLen = CACHE_SIZE - pad;
                System.arraycopy(rawColors, srcRow, rawColors, dstRow + pad, copyLen);
                System.arraycopy(shadedColors, srcRow, shadedColors, dstRow + pad, copyLen);
                System.arraycopy(surfaceHeights, srcRow, surfaceHeights, dstRow + pad, copyLen);
                System.arraycopy(surfaceFlags, srcRow, surfaceFlags, dstRow + pad, copyLen);
                Arrays.fill(rawColors, dstRow, dstRow + pad, 0);
                Arrays.fill(shadedColors, dstRow, dstRow + pad, VOID_COLOR);
                Arrays.fill(surfaceHeights, dstRow, dstRow + pad, (short) 0);
                Arrays.fill(surfaceFlags, dstRow, dstRow + pad, (byte) 0);
            }
        }

        // 2. Shift chunk timestamp grid in-place
        int czStart = shiftChunksZ >= 0 ? 0 : (CACHE_CHUNKS - 1);
        int czEnd   = shiftChunksZ >= 0 ? CACHE_CHUNKS : -1;
        int czStep  = shiftChunksZ >= 0 ? 1 : -1;
        for (int cz = czStart; cz != czEnd; cz += czStep) {
            int srcCz = cz + shiftChunksZ;
            int dstOff = cz * CACHE_CHUNKS;
            if (srcCz < 0 || srcCz >= CACHE_CHUNKS) {
                Arrays.fill(chunkScannedAtMs, dstOff, dstOff + CACHE_CHUNKS, 0L);
                continue;
            }
            int srcOff = srcCz * CACHE_CHUNKS;
            if (shiftChunksX == 0) {
                if (dstOff != srcOff) {
                    System.arraycopy(chunkScannedAtMs, srcOff, chunkScannedAtMs, dstOff, CACHE_CHUNKS);
                }
            } else if (shiftChunksX > 0) {
                int len = CACHE_CHUNKS - shiftChunksX;
                System.arraycopy(chunkScannedAtMs, srcOff + shiftChunksX, chunkScannedAtMs, dstOff, len);
                Arrays.fill(chunkScannedAtMs, dstOff + len, dstOff + CACHE_CHUNKS, 0L);
            } else {
                int pad = -shiftChunksX;
                int len = CACHE_CHUNKS - pad;
                System.arraycopy(chunkScannedAtMs, srcOff, chunkScannedAtMs, dstOff + pad, len);
                Arrays.fill(chunkScannedAtMs, dstOff, dstOff + pad, 0L);
            }
        }
    }

    private void scanSingleChunk(ClientLevel level, LevelChunk chunk, int cacheCx, int cacheCz, int playerY, boolean sliceMode) {
        int minY = level.getMinY();
        int maxY = minY + level.getHeight() - 1;
        int minSecY = level.getMinSectionY();
        LevelChunkSection[] sections = chunk.getSections();

        int baseDx = cacheCx << 4;
        int baseDz = cacheCz << 4;
        int baseWx = cacheOriginX + baseDx;
        int baseWz = cacheOriginZ + baseDz;

        for (int lz = 0; lz < 16; lz++) {
            int wz = baseWz + lz;
            int rowOff = (baseDz + lz) * CACHE_SIZE + baseDx;
            for (int lx = 0; lx < 16; lx++) {
                scanColumnFast(level, chunk, sections, minSecY, baseWx + lx, wz, lx, lz, minY, maxY, playerY, sliceMode, rowOff + lx);
            }
        }

        // Shade this chunk + 1px seam border so slopes connect seamlessly across chunk edges
        int sx0 = Math.max(0, baseDx - 1);
        int sz0 = Math.max(0, baseDz - 1);
        int sx1 = Math.min(CACHE_SIZE - 1, baseDx + 16);
        int sz1 = Math.min(CACHE_SIZE - 1, baseDz + 16);
        shadeRegion(sx0, sz0, sx1, sz1, playerY);
        texDirty = true;
    }

    private void scanColumnFast(ClientLevel level, LevelChunk chunk, LevelChunkSection[] sections, int minSecY,
                                int wx, int wz, int lx, int lz, int minY, int maxY, int playerY, boolean sliceMode, int idx) {
        if (sliceMode) {
            int checkHead = Math.min(maxY, playerY + 1);
            int checkFoot = Math.max(minY, playerY);
            int checkCeil = Math.min(maxY, playerY + 2);

            BlockState stHead = fastGetFromSections(sections, minSecY, lx, checkHead, lz);
            BlockState stFoot = fastGetFromSections(sections, minSecY, lx, checkFoot, lz);
            BlockState stCeil = fastGetFromSections(sections, minSecY, lx, checkCeil, lz);

            boolean headBlocked = stHead != null && !isInvisibleBarrierOrAir(stHead) && stHead.getFluidState().isEmpty();
            boolean footBlocked = stFoot != null && !isInvisibleBarrierOrAir(stFoot) && stFoot.getFluidState().isEmpty();
            boolean ceilBlocked = stCeil != null && !isInvisibleBarrierOrAir(stCeil) && stCeil.getFluidState().isEmpty();

            if (headBlocked && (footBlocked || ceilBlocked)) {
                rawColors[idx] = resolveFastBlockColor(level, wx, checkHead, wz, stHead);
                surfaceHeights[idx] = (short) (playerY + 2);
                surfaceFlags[idx] = (byte) (FLAG_KNOWN | FLAG_WALL);
                return;
            }

            int startY = headBlocked ? (checkFoot - 1) : checkHead;
            int floorLimit = Math.max(minY, playerY - 28);
            int y = startY;
            while (y >= floorLimit) {
                int secIdx = (y >> 4) - minSecY;
                if (secIdx < 0 || secIdx >= sections.length) break;
                LevelChunkSection sec = sections[secIdx];
                if (sec == null || sec.hasOnlyAir()) {
                    y = (y & ~15) - 1; // Skip entire 16-block empty section in O(1)!
                    continue;
                }
                int secBottom = Math.max(floorLimit, y & ~15);
                for (; y >= secBottom; y--) {
                    BlockState st = sec.getBlockState(lx, y & 15, lz);
                    if (isInvisibleBarrierOrAir(st)) continue;
                    rawColors[idx] = resolveColumnWithWaterFast(level, sections, minSecY, wx, y, wz, lx, lz, minY, st);
                    surfaceHeights[idx] = (short) y;
                    surfaceFlags[idx] = FLAG_KNOWN;
                    return;
                }
            }
        }

        // Top-Down Real-Surface Scan with O(1) 16-block empty section skipping!
        int y = Math.min(maxY, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, lx, lz));
        while (y >= minY) {
            int secIdx = (y >> 4) - minSecY;
            if (secIdx < 0 || secIdx >= sections.length) {
                y -= 16;
                continue;
            }
            LevelChunkSection sec = sections[secIdx];
            if (sec == null || sec.hasOnlyAir()) {
                y = (y & ~15) - 1; // Instant 16-block skip under sky barriers!
                continue;
            }
            int secBottom = Math.max(minY, y & ~15);
            for (; y >= secBottom; y--) {
                BlockState st = sec.getBlockState(lx, y & 15, lz);
                if (isInvisibleBarrierOrAir(st)) continue;
                rawColors[idx] = resolveColumnWithWaterFast(level, sections, minSecY, wx, y, wz, lx, lz, minY, st);
                surfaceHeights[idx] = (short) y;
                surfaceFlags[idx] = FLAG_KNOWN;
                return;
            }
        }

        rawColors[idx] = 0;
        surfaceHeights[idx] = (short) minY;
        surfaceFlags[idx] = 0;
    }

    private static BlockState fastGetFromSections(LevelChunkSection[] sections, int minSecY, int lx, int wy, int lz) {
        int secIdx = (wy >> 4) - minSecY;
        if (secIdx < 0 || secIdx >= sections.length) return null;
        LevelChunkSection sec = sections[secIdx];
        if (sec == null || sec.hasOnlyAir()) return null;
        return sec.getBlockState(lx, wy & 15, lz);
    }

    private int resolveColumnWithWaterFast(ClientLevel level, LevelChunkSection[] sections, int minSecY,
                                           int wx, int topY, int wz, int lx, int lz, int minY, BlockState topState) {
        if (topState.getBlock() == Blocks.WATER
                || (!topState.getFluidState().isEmpty() && topState.getFluidState().is(Fluids.WATER))) {
            int depth = 1;
            int seabedRgb = 0x1A3456;
            int limitY = Math.max(minY, topY - 12);
            for (int wy = topY - 1; wy >= limitY; wy--) {
                BlockState below = fastGetFromSections(sections, minSecY, lx, wy, lz);
                if (below == null || isInvisibleBarrierOrAir(below)) continue;
                if (below.getBlock() == Blocks.WATER
                        || (!below.getFluidState().isEmpty() && below.getFluidState().is(Fluids.WATER))) {
                    depth++;
                    continue;
                }
                seabedRgb = resolveFastBlockColor(level, wx, wy, wz, below);
                break;
            }
            float waterMix = Math.min(0.86f, 0.36f + depth * 0.048f);
            int wr = depth <= 3 ? 46  : (depth <= 7 ? 30  : 20);
            int wg = depth <= 3 ? 132 : (depth <= 7 ? 96  : 64);
            int wb = depth <= 3 ? 228 : (depth <= 7 ? 196 : 154);

            int sr = (seabedRgb >> 16) & 0xFF;
            int sg = (seabedRgb >> 8) & 0xFF;
            int sb = seabedRgb & 0xFF;

            int r = Math.round(sr * (1.0f - waterMix) + wr * waterMix);
            int g = Math.round(sg * (1.0f - waterMix) + wg * waterMix);
            int b = Math.round(sb * (1.0f - waterMix) + wb * waterMix);
            return (r << 16) | (g << 8) | b;
        }
        return resolveFastBlockColor(level, wx, topY, wz, topState);
    }

    private void shadeRegion(int x0, int z0, int x1, int z1, int playerY) {
        for (int dz = z0; dz <= z1; dz++) {
            int rowOff = dz * CACHE_SIZE;
            int northOff = Math.max(0, dz - 1) * CACHE_SIZE;
            int southOff = Math.min(CACHE_SIZE - 1, dz + 1) * CACHE_SIZE;

            for (int dx = x0; dx <= x1; dx++) {
                int idx = rowOff + dx;
                byte flg = surfaceFlags[idx];
                if ((flg & FLAG_KNOWN) == 0) {
                    shadedColors[idx] = VOID_COLOR;
                    continue;
                }

                int rgb = rawColors[idx];
                int h = surfaceHeights[idx];
                int westIdx = rowOff + Math.max(0, dx - 1);
                int eastIdx = rowOff + Math.min(CACHE_SIZE - 1, dx + 1);
                int hNorth = (surfaceFlags[northOff + dx] & FLAG_KNOWN) != 0 ? surfaceHeights[northOff + dx] : h;
                int hWest  = (surfaceFlags[westIdx] & FLAG_KNOWN) != 0 ? surfaceHeights[westIdx] : h;

                boolean isWall = (flg & FLAG_WALL) != 0;
                float shade = 1.0f;

                if (isWall) {
                    boolean bordersFloor = ((surfaceFlags[northOff + dx] & FLAG_WALL) == 0)
                            || ((surfaceFlags[southOff + dx] & FLAG_WALL) == 0)
                            || ((surfaceFlags[westIdx] & FLAG_WALL) == 0)
                            || ((surfaceFlags[eastIdx] & FLAG_WALL) == 0);
                    shade = bordersFloor ? 0.62f : 0.88f;
                } else {
                    int slope = (h - hNorth) + (h - hWest);
                    if (slope > 0) {
                        shade = Math.min(1.24f, 1.0f + slope * 0.09f);
                    } else if (slope < 0) {
                        shade = Math.max(0.72f, 1.0f + slope * 0.08f);
                    }
                    float relY = Math.max(-0.10f, Math.min(0.10f, (h - playerY) * 0.005f));
                    shade += relY;

                    if (((surfaceFlags[northOff + dx] & FLAG_WALL) != 0)
                            || ((surfaceFlags[westIdx] & FLAG_WALL) != 0)) {
                        shade *= 0.84f;
                    }
                }

                int r = Math.min(255, Math.max(0, Math.round(((rgb >> 16) & 0xFF) * shade)));
                int g = Math.min(255, Math.max(0, Math.round(((rgb >> 8) & 0xFF) * shade)));
                int b = Math.min(255, Math.max(0, Math.round((rgb & 0xFF) * shade)));
                shadedColors[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private void updateWorldCacheBudgeted(Minecraft mc, AddonConfig cfg, double px, double py, double pz) {
        ClientLevel level = mc.level;
        if (level == null) return;

        int centerBlockX = (int) Math.floor(px);
        int centerBlockY = (int) Math.floor(py);
        int centerBlockZ = (int) Math.floor(pz);

        // Chunk-aligned origin so cache shifts cleanly on 16-block boundaries
        int desiredOriginX = ((centerBlockX - CACHE_HALF) >> 4) << 4;
        int desiredOriginZ = ((centerBlockZ - CACHE_HALF) >> 4) << 4;

        if (level != lastLevel || cacheOriginX == Integer.MIN_VALUE) {
            lastLevel = level;
            cacheOriginX = desiredOriginX;
            cacheOriginZ = desiredOriginZ;
            clearAllCache();
            spiralCursor = 0;
            texDirty = true;
        } else {
            int shiftChunksX = (desiredOriginX - cacheOriginX) >> 4;
            int shiftChunksZ = (desiredOriginZ - cacheOriginZ) >> 4;
            if (Math.abs(shiftChunksX) >= 3 || Math.abs(shiftChunksZ) >= 3) {
                shiftCacheChunkAligned(shiftChunksX, shiftChunksZ);
                cacheOriginX = desiredOriginX;
                cacheOriginZ = desiredOriginZ;
                spiralCursor = 0;
                texDirty = true;
            }
        }

        long nowMs = System.currentTimeMillis();
        if (nowMs - lastIndoorCheckMs >= 400L || lastScanMode != cfg.minimapScanMode) {
            lastIndoorCheckMs = nowMs;
            boolean indoorNow = (cfg.minimapScanMode == 1)
                    || (cfg.minimapScanMode == 0 && detectPlayerIndoorOrCave(level, centerBlockX, centerBlockY, centerBlockZ));
            boolean modeOrFloorChanged = (cfg.minimapScanMode != lastScanMode)
                    || (indoorNow != lastIndoorState)
                    || (indoorNow && Math.abs(centerBlockY - lastPlayerBlockY) >= 2);
            if (modeOrFloorChanged) {
                lastScanMode = cfg.minimapScanMode;
                lastIndoorState = indoorNow;
                lastPlayerBlockY = centerBlockY;
                Arrays.fill(chunkScannedAtMs, 0L);
                spiralCursor = 0;
            }
        }

        ClientChunkCache cm = level.getChunkSource();
        int playerCacheCx = (centerBlockX - cacheOriginX) >> 4;
        int playerCacheCz = (centerBlockZ - cacheOriginZ) >> 4;

        long startNs = System.nanoTime();
        int scannedThisFrame = 0;
        int maxChecks = 64;

        for (int step = 0; step < maxChecks; step++) {
            int sIdx = spiralCursor;
            spiralCursor = (spiralCursor + 1) % SPIRAL_DCX.length;

            int ccx = playerCacheCx + SPIRAL_DCX[sIdx];
            int ccz = playerCacheCz + SPIRAL_DCZ[sIdx];
            if (ccx < 0 || ccx >= CACHE_CHUNKS || ccz < 0 || ccz >= CACHE_CHUNKS) continue;

            int gridIdx = ccz * CACHE_CHUNKS + ccx;
            long prevMs = chunkScannedAtMs[gridIdx];
            int distSq = SPIRAL_DIST_SQ[sIdx];

            // Inner 4-chunk radius refreshes every 900ms; outer chunks scan once and stay cached!
            if (prevMs != 0L) {
                if (distSq > 16) continue;
                if (nowMs - prevMs < 900L) continue;
            }

            int worldCx = (cacheOriginX >> 4) + ccx;
            int worldCz = (cacheOriginZ >> 4) + ccz;
            LevelChunk chunk = cm.getChunkNow(worldCx, worldCz);
            if (chunk == null) continue;

            scanSingleChunk(level, chunk, ccx, ccz, centerBlockY, lastIndoorState);
            chunkScannedAtMs[gridIdx] = nowMs;
            scannedThisFrame++;

            if (scannedThisFrame >= 2 || (System.nanoTime() - startNs) >= MAX_SCAN_BUDGET_NS) {
                break;
            }
        }
    }

    /**
     * Builds North-Up 256x256 GPU texture at most ~4 times/sec (NEVER on mouse rotation!).
     */
    private void uploadNorthUpTextureIfNeeded(double px, double pz, int zoomBlocks) {
        if (mapTexture == null) return;
        NativeImage img = mapTexture.getPixels();
        if (img == null) return;

        long nowMs = System.currentTimeMillis();
        boolean zoomChanged = (zoomBlocks != texZoomBlocks);
        boolean walkedFar   = Double.isNaN(texCenterWx)
                || Math.abs(px - texCenterWx) >= 2.0
                || Math.abs(pz - texCenterWz) >= 2.0;

        if (!zoomChanged && !walkedFar) {
            if (!texDirty || (nowMs - lastTexUploadMs) < 220L) {
                return;
            }
        }

        texDirty = false;
        lastTexUploadMs = nowMs;
        texCenterWx = Math.floor(px) + 0.5;
        texCenterWz = Math.floor(pz) + 0.5;
        texZoomBlocks = zoomBlocks;

        float halfTex = TEX_RES * 0.5f;
        float spanBlocks = zoomBlocks * ROT_OVERSCAN;
        float blocksPerTexel = spanBlocks / halfTex;

        for (int ty = 0; ty < TEX_RES; ty++) {
            double wz = texCenterWz + (ty + 0.5f - halfTex) * blocksPerTexel;
            int iz = (int) Math.floor(wz - cacheOriginZ);
            if (iz < 0 || iz >= CACHE_SIZE) {
                for (int tx = 0; tx < TEX_RES; tx++) {
                    img.setPixel(tx, ty, VOID_COLOR);
                }
                continue;
            }
            int rowOff = iz * CACHE_SIZE;

            for (int tx = 0; tx < TEX_RES; tx++) {
                double wx = texCenterWx + (tx + 0.5f - halfTex) * blocksPerTexel;
                int ix = (int) Math.floor(wx - cacheOriginX);
                int argb = (ix >= 0 && ix < CACHE_SIZE) ? shadedColors[rowOff + ix] : VOID_COLOR;
                img.setPixel(tx, ty, argb);
            }
        }
        mapTexture.upload();
    }

    public void render(GuiGraphicsExtractor gfx, AddonConfig cfg) {
        if (!cfg.minimapEnabled) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.gameRenderer == null) return;

        ensureTexture(mc);

        boolean chatOpen = (mc.gui != null && mc.gui.screen() instanceof ChatScreen);
        int sw = gfx.guiWidth();
        int sh = gfx.guiHeight();

        if (chatOpen && mc.getWindow() != null) {
            long handle = mc.getWindow().handle();
            boolean lmb = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
            if (!lmb && (dragging || resizing)) {
                dragging = false;
                resizing = false;
                cfg.save();
            } else if (lmb) {
                int mx = (int) Math.round(mc.mouseHandler.getScaledXPos(mc.getWindow()));
                int my = (int) Math.round(mc.mouseHandler.getScaledYPos(mc.getWindow()));
                if (dragging) {
                    cfg.minimapX = mx - dragOffX;
                    cfg.minimapY = my - dragOffY;
                } else if (resizing) {
                    int delta = Math.max(mx - startMx, my - startMy);
                    cfg.minimapSize = Math.max(72, Math.min(176, startSize + delta));
                }
            }
        } else {
            dragging = false;
            resizing = false;
        }

        clampPos(cfg, sw, sh);

        Camera cam = mc.gameRenderer.mainCamera();
        Vec3 camPos = (cam != null && cam.isInitialized()) ? cam.position() : mc.player.position();
        float camYaw = (cam != null && cam.isInitialized()) ? cam.yRot() : mc.player.getYRot();

        updateWorldCacheBudgeted(mc, cfg, camPos.x, mc.player.getY(), camPos.z);
        uploadNorthUpTextureIfNeeded(camPos.x, camPos.z, cfg.minimapZoomBlocks);

        float mapYaw = cfg.minimapRotate ? camYaw : 180.0f;

        int mx0 = cfg.minimapX;
        int my0 = cfg.minimapY;
        int size = cfg.minimapSize;
        int innerX = mx0 + 3;
        int innerY = my0 + 3;
        int innerSize = size - 6;
        float halfInner = innerSize * 0.5f;
        float centerX = innerX + halfInner;
        float centerY = innerY + halfInner;

        AddonUiTheme.drawSoftShadow(gfx, mx0, my0, size, size);
        AddonUiTheme.fillRounded(gfx, mx0, my0, size, size, 0xF40B0A0F);
        AddonUiTheme.drawRoundedOutline(gfx, mx0, my0, size, size, chatOpen ? AddonUiTheme.WHITE_PURE : 0xFF461824);
        gfx.fill(mx0 + 6, my0, mx0 + size / 2, my0 + 1, AddonUiTheme.WHITE_PURE);
        gfx.fill(mx0 + size / 2, my0, mx0 + size - 6, my0 + 1, AddonUiTheme.RED_CORE);

        double rad = Math.toRadians(mapYaw);
        float sy = (float) Math.sin(rad);
        float cy = (float) Math.cos(rad);
        float fx = -sy, fz = cy;
        float rx = -cy, rz = -sy;

        float radiusBlocks = cfg.minimapZoomBlocks;
        float blocksPerPx = radiusBlocks / halfInner;
        float pxPerBlock = halfInner / radiusBlocks;

        // 1. Hardware-Rotated & Linear-Filtered 256x256 GPU Quad (0.000ms CPU cost on mouse movement!)
        gfx.enableScissor(innerX, innerY, innerX + innerSize, innerY + innerSize);
        Matrix3x2fStack pose = gfx.pose();
        if (!Double.isNaN(texCenterWx)) {
            int quadSize = Math.round(innerSize * ROT_OVERSCAN);
            float quadHalf = quadSize * 0.5f;
            float subShiftX = (float) ((texCenterWx - camPos.x) * pxPerBlock);
            float subShiftZ = (float) ((texCenterWz - camPos.z) * pxPerBlock);

            pose.pushMatrix();
            pose.translate(centerX, centerY);
            if (cfg.minimapRotate) {
                pose.rotate((float) Math.toRadians(180.0f - mapYaw));
            }
            pose.translate(subShiftX - quadHalf, subShiftZ - quadHalf);
            gfx.blit(RenderPipelines.GUI_TEXTURED, MAP_TEX_ID,
                    0, 0, 0.0f, 0.0f, quadSize, quadSize, TEX_RES, TEX_RES, TEX_RES, TEX_RES);
            pose.popMatrix();
        }

        // Subtle crosshair lines
        gfx.horizontalLine(innerX + 8, innerX + innerSize - 9, Math.round(centerY), 0x16FFFFFF);
        gfx.verticalLine(Math.round(centerX), innerY + 8, innerY + innerSize - 9, 0x16FFFFFF);

        // 2. Render Nearby Players (2D Skin Heads + Clanmate / Enemy Tags + Nicknames)
        Font font = mc.font;
        reusablePlips.clear();

        for (AbstractClientPlayer p : mc.level.players()) {
            if (p == mc.player || p.isSpectator()) continue;
            String pName = p.getScoreboardName();
            if (pName == null || pName.isEmpty()) continue;
            if (p.isInvisible() && pName.startsWith("CIT-")) continue;

            // Built-in Fair-Play: never reveal invisible players or sneaking players hidden behind blocks
            if (p.isInvisibleTo(mc.player)) continue;
            if (p.isDiscrete() && !mc.player.hasLineOfSight(p)) continue;

            AddonConfig.PlayerTagEntry pTag = (cfg.playerTagsEnabled && cfg.playerTagsMinimap)
                    ? cfg.findPlayerTag(pName)
                    : null;

            double dx = p.getX() - camPos.x;
            double dz = p.getZ() - camPos.z;
            double dist = Math.hypot(dx, dz);
            if (dist > radiusBlocks * 1.45) continue;

            float ox = (float) ((dx * rx + dz * rz) / blocksPerPx);
            float oy = (float) (-(dx * fx + dz * fz) / blocksPerPx);

            float maxOff = halfInner - 5.0f;
            boolean clamped = false;
            if (Math.abs(ox) > maxOff || Math.abs(oy) > maxOff) {
                float scale = maxOff / Math.max(Math.abs(ox), Math.abs(oy));
                ox *= scale;
                oy *= scale;
                clamped = true;
            }

            int dy = (int) Math.round(p.getY() - mc.player.getY());
            reusablePlips.add(new Plip(p, pName, pTag, centerX + ox, centerY + oy, dist, dy, clamped));
        }

        if (reusablePlips.size() > 1) {
            reusablePlips.sort(Comparator.comparing((Plip pl) -> pl.tag == null).thenComparingDouble(Plip::dist));
        }
        int maxRenderHeads = Math.min(44, reusablePlips.size());
        int maxRenderNames = 12;

        for (int i = maxRenderHeads - 1; i >= 0; i--) {
            Plip pl = reusablePlips.get(i);
            boolean tagged = (pl.tag != null);
            int hs = pl.clamped ? (tagged ? 7 : 6) : (tagged ? 9 : 8);
            int hx = Math.round(pl.sx) - hs / 2;
            int hy = Math.round(pl.sy) - hs / 2;

            gfx.fill(hx - 2, hy - 2, hx + hs + 2, hy + hs + 2, 0x80000000);
            int borderCol = tagged
                    ? AddonPlayerTags.getArgbColor(pl.tag.colorIndex)
                    : (pl.clamped ? AddonUiTheme.RED_BRIGHT : AddonUiTheme.WHITE_PURE);
            int bw = tagged ? 2 : 1;
            gfx.fill(hx - bw, hy - bw, hx + hs + bw, hy + hs + bw, borderCol);

            if (cfg.minimapShowHeads) {
                PlayerFaceExtractor.extractRenderState(gfx, pl.player.getSkin(), hx, hy, hs);
            } else {
                gfx.fill(hx, hy, hx + hs, hy + hs, tagged ? borderCol : AddonUiTheme.RED_CORE);
            }

            if ((cfg.minimapShowNames || tagged) && (i < maxRenderNames || tagged) && (!pl.clamped || tagged)) {
                String heightInd = pl.dy >= 5 ? " §c▲" : (pl.dy <= -5 ? " §7▼" : "");
                Component labelComp = tagged
                        ? AddonPlayerTags.decorateInternal(pl.tag, pl.name, Component.literal(pl.name + heightInd))
                        : Component.literal("§f" + pl.name + heightInd);

                pose.pushMatrix();
                pose.translate(pl.sx, hy + hs + 2.5f);
                pose.scale(0.60f, 0.60f);
                int lw = font.width(labelComp);
                gfx.fill(-lw / 2 - 2, -1, lw / 2 + 2, 9, 0xC809080C);
                gfx.text(font, labelComp, -lw / 2, 0, AddonUiTheme.WHITE_PURE);
                pose.popMatrix();
            }
        }

        // 3. Crisp Self Direction Pointer
        pose.pushMatrix();
        pose.translate(centerX, centerY);
        if (!cfg.minimapRotate) {
            pose.rotate((float) Math.toRadians(camYaw + 180.0f));
        }
        gfx.fill(-3, -3, 3, 3, 0x90000000);
        gfx.fill(-2, -2, 2, 2, AddonUiTheme.WHITE_PURE);
        gfx.fill(-1, -4, 1, -1, AddonUiTheme.RED_BRIGHT);
        pose.popMatrix();

        gfx.disableScissor();

        gfx.horizontalLine(innerX, innerX + innerSize - 1, innerY, 0x24FFFFFF);

        drawCardinal(gfx, font, centerX, centerY, halfInner - 3.5f, 0.0f, -1.0f, rx, rz, fx, fz, "N", AddonUiTheme.RED_BRIGHT);
        drawCardinal(gfx, font, centerX, centerY, halfInner - 3.5f, 0.0f,  1.0f, rx, rz, fx, fz, "S", AddonUiTheme.WHITE_SILVER);
        drawCardinal(gfx, font, centerX, centerY, halfInner - 3.5f, 1.0f,  0.0f, rx, rz, fx, fz, "E", AddonUiTheme.WHITE_SILVER);
        drawCardinal(gfx, font, centerX, centerY, halfInner - 3.5f, -1.0f, 0.0f, rx, rz, fx, fz, "W", AddonUiTheme.WHITE_SILVER);

        if (chatOpen) {
            AddonUiTheme.fillRounded(gfx, mx0 + 3, my0 + 3, size - 6, 12, 0xDF180910);
            gfx.text(font, "✥ " + cfg.minimapZoomBlocks + "м", mx0 + 6, my0 + 5, AddonUiTheme.WHITE_PURE);

            int minusX = mx0 + size - 26;
            int plusX  = mx0 + size - 14;
            AddonUiTheme.fillRounded(gfx, minusX, my0 + 4, 11, 10, 0xFF2B131C);
            gfx.centeredText(font, "-", minusX + 5, my0 + 5, AddonUiTheme.WHITE_PURE);
            AddonUiTheme.fillRounded(gfx, plusX, my0 + 4, 11, 10, 0xFF2B131C);
            gfx.centeredText(font, "+", plusX + 5, my0 + 5, AddonUiTheme.WHITE_PURE);

            gfx.horizontalLine(mx0 + size - 7, mx0 + size - 3, my0 + size - 3, AddonUiTheme.WHITE_PURE);
            gfx.verticalLine(mx0 + size - 3, my0 + size - 7, my0 + size - 3, AddonUiTheme.WHITE_PURE);
        }

        if (cfg.minimapShowCoords) {
            int cyBar = my0 + size + 2;
            AddonUiTheme.fillRounded(gfx, mx0, cyBar, size, 12, 0xE20B0A0F);
            AddonUiTheme.drawRoundedOutline(gfx, mx0, cyBar, size, 12, 0xFF341822);

            String modeTag = lastIndoorState ? " §7[Срез]" : "";
            String coords = String.format(Locale.US, "§cX §f%d §cY §f%d §cZ §f%d%s",
                    (int) Math.floor(mc.player.getX()),
                    (int) Math.floor(mc.player.getY()),
                    (int) Math.floor(mc.player.getZ()),
                    modeTag);
            pose.pushMatrix();
            pose.translate(mx0 + size * 0.5f, cyBar + 3.0f);
            float sc = Math.min(0.72f, (size - 8.0f) / Math.max(1.0f, font.width(coords)));
            pose.scale(sc, sc);
            gfx.centeredText(font, coords, 0, 0, AddonUiTheme.WHITE_PURE);
            pose.popMatrix();
        }
    }

    private static void drawCardinal(GuiGraphicsExtractor gfx, Font font,
                                     float cx, float cy, float distPx,
                                     float dirX, float dirZ,
                                     float rx, float rz, float fx, float fz,
                                     String letter, int color) {
        float ox = (dirX * rx + dirZ * rz) * distPx;
        float oy = -(dirX * fx + dirZ * fz) * distPx;
        if (Math.abs(ox) > 0.001f || Math.abs(oy) > 0.001f) {
            float s = distPx / Math.max(Math.abs(ox), Math.abs(oy));
            ox *= s;
            oy *= s;
        }
        int lx = Math.round(cx + ox) - 3;
        int ly = Math.round(cy + oy) - 4;
        AddonUiTheme.fillRounded(gfx, lx - 2, ly - 1, 9, 9, 0xCC0A090E);
        gfx.text(font, letter, lx + 1, ly, color);
    }
}
