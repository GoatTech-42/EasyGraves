package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.EasyGraves;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Player.class)
abstract class GraveDeathMixin {
    // Vanilla already checked keepInventory and applied curse of vanishing here.
    @Redirect(method = "dropEquipment", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Inventory;dropAll()V"))
    private void easygraves$keepAtGrave(Inventory inventory) {
        if (!(inventory.player instanceof ServerPlayer player) || !EasyGraves.capture(player)) inventory.dropAll();
    }
}
