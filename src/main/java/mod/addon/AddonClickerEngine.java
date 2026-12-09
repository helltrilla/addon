package mod.addon;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;
import mod.addon.mixin.KeyMappingAccessor;

import java.util.concurrent.ThreadLocalRandom;

public class AddonClickerEngine {
    private static final int RING_SIZE = 1024;
    private final long[] clickStampsNs = new long[RING_SIZE];
    private int ringWritePos = 0;
    private int ringCount    = 0;

    private double  nextGridNs     = 0.0;
    private double  lastTargetCps  = -1.0;
    private boolean wasActive      = false;
    private long    sessionClicks  = 0;

    public void reset() {
        wasActive = false;
        ringWritePos = 0;
        ringCount = 0;
        nextGridNs = 0.0;
    }

    public long getSessionClicks() {
        return sessionClicks;
    }

    public void onFrame(Minecraft client, AddonConfig cfg) {
        if (!cfg.clickerEnabled || client.player == null || client.level == null) {
            wasActive = false;
            return;
        }

        if (client.gui == null || client.gui.screen() != null || !client.isWindowActive()) {
            wasActive = false;
            return;
        }

        if (cfg.weaponOnly && !isHoldingWeapon(client.player.getMainHandItem())) {
            wasActive = false;
            return;
        }

        boolean shouldFire;
        long windowHandle = client.getWindow().handle();
        if (cfg.triggerMode == 0) {
            boolean lmbHeld = GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
            boolean rmbHeld = GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
            boolean bindHeld = AddonClient.isBindDown(windowHandle, cfg.toggleClickerBind);

            if (cfg.buttonMode == 0) {
                shouldFire = lmbHeld || bindHeld;
            } else if (cfg.buttonMode == 1) {
                shouldFire = rmbHeld || bindHeld;
            } else {
                shouldFire = lmbHeld || rmbHeld || bindHeld;
            }
        } else {
            shouldFire = true;
        }

        if (!shouldFire) {
            wasActive = false;
            return;
        }

        boolean pauseLmbForMining = false;
        if (cfg.breakBlocksCheck && client.hitResult != null
                && client.hitResult.getType() == HitResult.Type.BLOCK) {
            pauseLmbForMining = true;
        }
        if (pauseLmbForMining && cfg.buttonMode == 0) {
            wasActive = false;
            return;
        }

        long nowNs = System.nanoTime();
        double cps = Math.max(0.10, Math.min(250.00, cfg.targetCps));
        double periodNs = 1_000_000_000.0 / cps;

        if (!wasActive || Math.abs(cps - lastTargetCps) > 0.001) {
            wasActive = true;
            lastTargetCps = cps;
            nextGridNs = (double) nowNs;
            if (Math.abs(cps - lastTargetCps) > 0.001) {
                ringWritePos = 0;
                ringCount = 0;
            }
        }

        if ((double) nowNs - nextGridNs > periodNs * 2.5) {
            nextGridNs = (double) nowNs;
        }

        int burstGuard = 0;
        while (burstGuard < 5) {
            double fireNsD = nextGridNs;
            if (cfg.jitterEnabled && cfg.jitterMs > 0) {
                ThreadLocalRandom rng = ThreadLocalRandom.current();
                double tri = (rng.nextDouble() + rng.nextDouble()) - 1.0;
                double maxShiftNs = Math.min(cfg.jitterMs * 1_000_000.0, periodNs * 0.40);
                fireNsD += tri * maxShiftNs;
            }

            if ((double) nowNs < fireNsD) {
                break;
            }

            performMinecraftClick(client, cfg, pauseLmbForMining);
            recordStamp((long) nextGridNs);
            nextGridNs += periodNs;
            sessionClicks++;
            burstGuard++;
        }
    }

    private void performMinecraftClick(Minecraft client, AddonConfig cfg, boolean skipLmb) {
        if (client.options == null) return;

        if ((cfg.buttonMode == 0 || cfg.buttonMode == 2) && !skipLmb) {
            InputConstants.Key attackKey = ((KeyMappingAccessor) client.options.keyAttack).addon$getKey();
            if (attackKey != null && !attackKey.equals(InputConstants.UNKNOWN)) {
                KeyMapping.click(attackKey);
            }
        }
        if (cfg.buttonMode == 1 || cfg.buttonMode == 2) {
            InputConstants.Key useKey = ((KeyMappingAccessor) client.options.keyUse).addon$getKey();
            if (useKey != null && !useKey.equals(InputConstants.UNKNOWN)) {
                KeyMapping.click(useKey);
            }
        }
    }

    private boolean isHoldingWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) return false;
        String path = id.getPath();
        return path.endsWith("_sword") || path.endsWith("_axe") || path.equals("mace") || path.endsWith("_spear");
    }

    private void recordStamp(long stampNs) {
        clickStampsNs[ringWritePos & (RING_SIZE - 1)] = stampNs;
        ringWritePos++;
        if (ringCount < RING_SIZE) ringCount++;
    }

    public double getMeasuredCps(double targetCps) {
        if (!wasActive || ringCount < 2) return 0.0;

        long nowNs = System.nanoTime();
        double expectedPeriodNs = 1_000_000_000.0 / Math.max(0.10, targetCps);
        long newest = clickStampsNs[(ringWritePos - 1) & (RING_SIZE - 1)];

        if ((double) (nowNs - newest) > Math.max(500_000_000.0, expectedPeriodNs * 2.5)) {
            return 0.0;
        }

        long windowNs = (long) Math.max(2_000_000_000.0, expectedPeriodNs * 5.0);
        long cutoff = newest - windowNs;
        long oldest = newest;
        int count = 1;

        int maxBack = Math.min(ringCount, RING_SIZE - 2);
        for (int b = 2; b <= maxBack; b++) {
            long t = clickStampsNs[(ringWritePos - b) & (RING_SIZE - 1)];
            if (t <= 0 || t > oldest || t < cutoff) break;
            oldest = t;
            count++;
        }

        if (count >= 2 && newest > oldest) {
            double spanSec = (double) (newest - oldest) / 1_000_000_000.0;
            if (spanSec > 0.0001) {
                return (double) (count - 1) / spanSec;
            }
        }
        return 0.0;
    }
}
