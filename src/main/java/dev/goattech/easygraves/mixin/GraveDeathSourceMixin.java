package dev.goattech.easygraves.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.goattech.easygraves.EasyGraves;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class GraveDeathSourceMixin {
    @WrapOperation(method = "dropAllDeathLoot", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;dropEquipment(Lnet/minecraft/server/level/ServerLevel;)V"))
    private void easygraves$carryAttacker(LivingEntity entity, ServerLevel level, Operation<Void> vanilla,
                                         @Local(argsOnly = true) DamageSource source) {
        if (entity instanceof ServerPlayer player)
            EasyGraves.withDeathAttacker(player, source.getEntity(), () -> vanilla.call(entity, level));
        else vanilla.call(entity, level);
    }
}
