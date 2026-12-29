package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.FloatingGraves;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class GraveInputMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleAttack", at = @At("HEAD"), cancellable = true)
    private void easygraves$attack(ServerboundAttackPacket packet, CallbackInfo callback) {
        if (player.level().getServer().isSameThread() && FloatingGraves.click(player, packet.entityId(), true)) callback.cancel();
    }

    @Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
    private void easygraves$interact(ServerboundInteractPacket packet, CallbackInfo callback) {
        if (player.level().getServer().isSameThread() && FloatingGraves.click(player, packet.entityId(),
                packet.hand() == InteractionHand.MAIN_HAND)) callback.cancel();
    }
}
