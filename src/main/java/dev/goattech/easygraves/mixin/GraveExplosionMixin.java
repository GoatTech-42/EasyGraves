package dev.goattech.easygraves.mixin;

import dev.goattech.easygraves.GraveMarker;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks the block being hit, not the list of exploded positions: Lithium replaces the code that
 * builds that list and returns early, so a hook there never runs.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class GraveExplosionMixin {
    @Inject(method = "onExplosionHit", at = @At("HEAD"), cancellable = true)
    private void easygraves$keepMarker(ServerLevel level, BlockPos pos, Explosion explosion,
            BiConsumer<ItemStack, BlockPos> drops, CallbackInfo ci) {
        if (((BlockState) (Object) this).is(Blocks.SKELETON_SKULL)
                && GraveMarker.marker(level.getBlockEntity(pos)) != null) {
            ci.cancel();
        }
    }
}
