package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.StorageGuard;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(IOWorker.class)
abstract class GraveWriteErrorMixin {
    @Inject(method = "runStore", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;completeExceptionally(Ljava/lang/Throwable;)Z"))
    private void easygraves$writeFailed(CallbackInfo ci) {
        StorageGuard.writeFailed();
    }
}
