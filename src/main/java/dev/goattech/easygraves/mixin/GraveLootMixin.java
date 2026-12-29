package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.class)
abstract class GraveLootMixin {
    @Inject(method = "getDrops", at = @At("HEAD"), cancellable = true)
    private void easygraves$noMarkerLoot(BlockState state, LootParams.Builder loot,
            CallbackInfoReturnable<List<ItemStack>> result) {
        if (GraveMarker.marker(loot.getOptionalParameter(LootContextParams.BLOCK_ENTITY)) != null) {
            result.setReturnValue(List.of());
        }
    }
}
