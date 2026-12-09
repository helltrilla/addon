package mod.addon.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mod.addon.AddonClient;

@Mixin(ClientLevel.class)
public class ClientLevelMixin {
    @Inject(method = "addDestroyBlockEffect", at = @At("HEAD"), cancellable = true)
    private void addon$onAddDestroyBlockEffect(BlockPos pos, BlockState state, CallbackInfo ci) {
        if (AddonClient.isNoBreakParticlesActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "addBreakingBlockEffect", at = @At("HEAD"), cancellable = true)
    private void addon$onAddBreakingBlockEffect(BlockPos pos, Direction direction, CallbackInfo ci) {
        if (AddonClient.isNoBreakParticlesActive()) {
            ci.cancel();
        }
    }
}
