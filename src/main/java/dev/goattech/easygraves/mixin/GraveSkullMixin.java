package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkullBlockEntity.class)
abstract class GraveSkullMixin implements GraveMarker.MarkedSkull {
    @Unique private GraveMarker.Marker easygraves$marker;

    @Override public GraveMarker.Marker easygraves$marker() { return easygraves$marker; }
    @Override public void easygraves$marker(GraveMarker.Marker marker) { easygraves$marker = marker; }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void easygraves$saveMarker(ValueOutput output, CallbackInfo ci) {
        if (easygraves$marker != null) output.store("easygraves_marker", GraveMarker.Marker.CODEC, easygraves$marker);
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void easygraves$loadMarker(ValueInput input, CallbackInfo ci) {
        easygraves$marker = input.read("easygraves_marker", GraveMarker.Marker.CODEC).orElse(null);
    }
}
