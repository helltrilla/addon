package mod.addon.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import mod.addon.AddonPlayerTags;

import java.util.ArrayList;
import java.util.List;

@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
public class PreparedTextBuilderMixin {
    @Shadow
    float x;

    @Shadow
    float y;

    @Shadow
    @Final
    int color;

    @Unique
    private List<TextRenderable> addon$bgPills;

    @Unique
    private float addon$beforeX;

    @Inject(
            method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
            at = @At("HEAD")
    )
    private void addon$beforeAcceptGlyph(int index, Style style, BakedGlyph glyph, CallbackInfoReturnable<Boolean> cir) {
        this.addon$beforeX = this.x;
    }

    @Inject(
            method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
            at = @At("RETURN")
    )
    private void addon$afterAcceptGlyph(int index, Style style, BakedGlyph glyph, CallbackInfoReturnable<Boolean> cir) {
        if (style == null || this.x <= this.addon$beforeX) return;
        String ins = style.getInsertion();
        if (ins == null || !ins.startsWith(AddonPlayerTags.BG_PREFIX)) return;

        int rawBg = AddonPlayerTags.parseBgInsertion(ins);
        if (rawBg == 0) return;

        int textAlpha = (this.color >>> 24) & 0xFF;
        if (textAlpha <= 4) return;
        int pillAlpha = (((rawBg >>> 24) & 0xFF) * textAlpha) / 255;
        int scaledBg = (pillAlpha << 24) | (rawBg & 0x00FFFFFF);

        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.font != null) {
            EffectGlyph eg = ((FontAccessor) mc.font).addon$getProvider().effect();
            if (eg != null) {
                TextRenderable pill = eg.createEffect(
                        this.addon$beforeX - 0.35f,
                        this.y - 1.0f,
                        this.x + 0.35f,
                        this.y + 8.5f,
                        -0.005f,
                        scaledBg,
                        0,
                        0.0f
                );
                if (this.addon$bgPills == null) {
                    this.addon$bgPills = new ArrayList<>(8);
                }
                this.addon$bgPills.add(pill);
            }
        }
    }

    @Inject(
            method = "visit(Lnet/minecraft/client/gui/Font$GlyphVisitor;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/gui/Font$PreparedTextBuilder;glyphs:Ljava/util/List;",
                    ordinal = 0
            )
    )
    private void addon$emitBgPills(Font.GlyphVisitor visitor, CallbackInfo ci) {
        if (this.addon$bgPills != null && !this.addon$bgPills.isEmpty()) {
            for (TextRenderable pill : this.addon$bgPills) {
                visitor.acceptEffect(pill);
            }
        }
    }
}
