package dev.goattech.easygraves.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.goattech.easygraves.GraveMarker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The wither breaks the blocks around it directly, not through an explosion. */
@Mixin(WitherBoss.class)
abstract class GraveWitherMixin {
    @WrapOperation(method = "customServerAiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;)Z"))
    private boolean easygraves$keepMarker(ServerLevel level, BlockPos pos, boolean drop, Entity breaker,
            Operation<Boolean> original) {
        return GraveMarker.marker(level.getBlockEntity(pos)) == null && original.call(level, pos, drop, breaker);
    }
}
