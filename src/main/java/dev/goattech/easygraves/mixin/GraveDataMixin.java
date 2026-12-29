package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class GraveDataMixin implements GraveData.Holder {
    @Unique private GraveData easygraves$data = new GraveData();

    @Override public GraveData easygraves$data() { return easygraves$data; }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void easygraves$save(ValueOutput output, CallbackInfo ci) { easygraves$data.save(output); }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void easygraves$load(ValueInput input, CallbackInfo ci) { easygraves$data.load(input); }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void easygraves$respawn(ServerPlayer old, boolean alive, CallbackInfo ci) {
        easygraves$data = ((GraveData.Holder) old).easygraves$data();
    }
}
