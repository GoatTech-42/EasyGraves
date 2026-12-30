package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.StorageGuard;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerDataStorage.class)
abstract class GravePlayerErrorMixin {
    @Inject(method = "save", at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;Ljava/lang/Object;)V"))
    private void easygraves$writeFailed(CallbackInfo ci) {
        StorageGuard.writeFailed();
    }
}
