package dev.goattech.easygraves;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class GraveMarker {
    private static final String COMPASS = "easygraves_compass";

    public record Marker(UUID owner, UUID grave) {
        public static final Codec<Marker> CODEC = RecordCodecBuilder.create(o -> o.group(
                UUIDUtil.CODEC.fieldOf("owner").forGetter(Marker::owner),
                UUIDUtil.CODEC.fieldOf("grave").forGetter(Marker::grave)
        ).apply(o, Marker::new));
    }

    public interface MarkedSkull {
        Marker easygraves$marker();
        void easygraves$marker(Marker marker);
    }

    static void register() {
        UseBlockCallback.EVENT.register((entity, level, hand, hit) -> {
            if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) return InteractionResult.PASS;
            var marker = marker(level.getBlockEntity(hit.getBlockPos()));
            if (marker == null) return InteractionResult.PASS;
            // Vanilla may also submit use-item after a client-side block-use miss.
            GraveData.of(player).suppressCompassThrough = player.level().getServer().getTickCount() + 3;
            if (hand == InteractionHand.MAIN_HAND) use(player, marker, hit.getBlockPos(), player.isShiftKeyDown());
            return InteractionResult.SUCCESS_SERVER;
        });
        PlayerBlockBreakEvents.BEFORE.register((level, entity, pos, state, be) -> {
            var marker = marker(be);
            if (marker == null) return true;
            if (entity instanceof ServerPlayer player && player.isAlive() && !player.isSpectator()) use(player, marker, pos, true);
            return false;
        });
        UseItemCallback.EVENT.register((entity, level, hand) -> {
            if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()
                    || !compass(player.getItemInHand(hand))) return InteractionResult.PASS;
            if (player.isShiftKeyDown() || player.level().getServer().getTickCount() <= GraveData.of(player).suppressCompassThrough)
                return InteractionResult.SUCCESS_SERVER;
            GraveMenu.show(player, false, 0, null);
            return InteractionResult.SUCCESS_SERVER;
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> {
            if (!alive) giveCompass(player);
        });
    }

    public static Marker marker(BlockEntity be) {
        return be instanceof MarkedSkull marked ? marked.easygraves$marker() : null;
    }

    private static void use(ServerPlayer player, Marker marker, BlockPos clicked, boolean quick) {
        if (!marker.owner().equals(player.getUUID())) { EasyGraves.tell(player, "This grave belongs to another player."); return; }
        var data = GraveData.of(player);
        if (data.locked()) { EasyGraves.tell(player, "Grave data needs admin help."); return; }
        var grave = data.book.get(marker.grave());
        if (grave == null || !grave.pos().equals(clicked) || !grave.dimension().equals(player.level().dimension().identifier())) {
            remove(player.level(), clicked, marker.owner(), marker.grave());
            return;
        }
        if (quick) EasyGraves.claim(player, grave);
        else GraveMenu.show(player, false, 0, grave.id());
    }

    static BlockPos findSpot(ServerLevel level, BlockPos start) {
        for (var candidate : BlockPos.withinManhattan(start, 8)) {
            if (candidate.distSqr(start) <= 64 && empty(level, candidate)) return candidate.immutable();
        }
        for (int dy = 9; dy <= 40; dy++) {
            var up = start.above(dy);
            if (empty(level, up)) return up;
            var down = start.below(dy);
            if (empty(level, down)) return down;
        }
        return null;
    }

    private static boolean empty(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.hasChunkAt(pos) && level.isEmptyBlock(pos);
    }

    static void place(ServerLevel level, BlockPos pos, UUID owner, UUID grave) {
        if (!empty(level, pos) || !level.setBlockAndUpdate(pos, Blocks.SKELETON_SKULL.defaultBlockState())) return;
        var be = level.getBlockEntity(pos);
        if (be instanceof MarkedSkull skull) {
            skull.easygraves$marker(new Marker(owner, grave));
            be.setChanged();
        }
    }

    static void remove(ServerLevel level, BlockPos pos, UUID owner, UUID grave) {
        if (level.hasChunkAt(pos) && new Marker(owner, grave).equals(marker(level.getBlockEntity(pos)))) {
            level.removeBlock(pos, false);
        }
    }

    static boolean compass(ItemStack stack) {
        var custom = stack.get(DataComponents.CUSTOM_DATA);
        return stack.is(Items.COMPASS) && custom != null && custom.copyTag().getBooleanOr(COMPASS, false);
    }

    private static void giveCompass(ServerPlayer player) {
        var graves = GraveData.of(player).book.snapshot();
        if (graves.isEmpty()) return;
        var latest = graves.getFirst();
        var inventory = player.getInventory();
        ItemStack compass = ItemStack.EMPTY;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (compass(stack)) { compass = stack; break; }
        }
        boolean needsOne = compass.isEmpty();
        if (needsOne) {
            if (inventory.getFreeSlot() == -1) return;
            compass = new ItemStack(Items.COMPASS);
            compass.set(DataComponents.CUSTOM_NAME, Component.literal("Grave Compass"));
            var tag = new CompoundTag();
            tag.putBoolean(COMPASS, true);
            compass.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        var location = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, latest.dimension()), latest.pos());
        compass.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(location), false));
        if (needsOne) inventory.add(compass);
        inventory.setChanged();
    }
}
