package mod.addon.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import mod.addon.AddonClient;

@Mixin(LivingEntity.class)
public class LivingEntityMixin {
    @Unique
    private boolean addon$shouldSuppressBlindnessRender(Holder<MobEffect> effect) {
        if (!AddonClient.isAntiBlindRenderPassActive()) {
            return false;
        }
        if (effect != MobEffects.BLINDNESS && effect != MobEffects.DARKNESS) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return false;
        Object self = this;
        return self == mc.player || self == mc.getCameraEntity();
    }

    @Inject(method = "hasEffect", at = @At("HEAD"), cancellable = true)
    private void addon$onHasEffect(Holder<MobEffect> effect, CallbackInfoReturnable<Boolean> cir) {
        if (addon$shouldSuppressBlindnessRender(effect)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "getEffect", at = @At("HEAD"), cancellable = true)
    private void addon$onGetEffect(Holder<MobEffect> effect, CallbackInfoReturnable<MobEffectInstance> cir) {
        if (addon$shouldSuppressBlindnessRender(effect)) {
            cir.setReturnValue(null);
        }
    }
}
