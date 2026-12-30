package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A piston that would break a marker does not move at all. */
@Mixin(PistonStructureResolver.class)
abstract class GravePistonMixin {
    @Shadow @Final private Level level;
    @Shadow @Final private List<BlockPos> toDestroy;

    @Inject(method = "resolve", at = @At("RETURN"), cancellable = true)
    private void easygraves$keepMarker(CallbackInfoReturnable<Boolean> result) {
        if (toDestroy.stream().anyMatch(pos -> GraveMarker.marker(level.getBlockEntity(pos)) != null)) {
            result.setReturnValue(false);
        }
    }
}
