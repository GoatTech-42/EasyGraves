package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(ServerExplosion.class)
abstract class GraveExplosionMixin {
    @Shadow @Final private ServerLevel level;

    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"))
    private void easygraves$keepMarkers(CallbackInfoReturnable<List<BlockPos>> result) {
        result.getReturnValue().removeIf(pos -> GraveMarker.marker(level.getBlockEntity(pos)) != null);
    }
}
