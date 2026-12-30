package dev.goattech.easygraves.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.goattech.easygraves.GraveMarker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The ender dragon removes the blocks it flies through. */
@Mixin(EnderDragon.class)
abstract class GraveDragonMixin {
    @WrapOperation(method = "checkWalls", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean easygraves$keepMarker(ServerLevel level, BlockPos pos, boolean moving, Operation<Boolean> original) {
        return GraveMarker.marker(level.getBlockEntity(pos)) == null && original.call(level, pos, moving);
    }
}
