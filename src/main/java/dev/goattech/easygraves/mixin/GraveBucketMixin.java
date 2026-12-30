package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(BucketItem.class)
abstract class GraveBucketMixin {
    @Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true)
    private void easygraves$keepMarker(LivingEntity user, Level level, BlockPos pos, BlockHitResult hit,
            CallbackInfoReturnable<Boolean> result) {
        if (GraveMarker.marker(level.getBlockEntity(pos)) != null) result.setReturnValue(false);
    }
}
