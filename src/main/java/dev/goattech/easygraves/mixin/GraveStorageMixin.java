package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.StorageGuard;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class GraveStorageMixin {
    @Inject(method = "reportChunkSaveFailure", at = @At("HEAD"))
    private void easygraves$writeFailed(CallbackInfo ci) {
        StorageGuard.writeFailed();
    }
}
