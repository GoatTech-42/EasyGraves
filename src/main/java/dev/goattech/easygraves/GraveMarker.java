package dev.goattech.easygraves;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.UUID;
import java.util.Comparator;
import java.util.PriorityQueue;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class GraveMarker {
    public record Marker(UUID owner, UUID grave, long expiresAt) {
        boolean expired(long now) { return expiresAt != GraveBook.LEGACY_NO_DEADLINE && now >= expiresAt; }
        public static final Codec<Marker> CODEC = RecordCodecBuilder.create(o -> o.group(
                UUIDUtil.CODEC.fieldOf("owner").forGetter(Marker::owner),
                UUIDUtil.CODEC.fieldOf("grave").forGetter(Marker::grave),
                GraveBook.DEADLINE_CODEC.optionalFieldOf("expires_at", GraveBook.LEGACY_NO_DEADLINE)
                        .forGetter(Marker::expiresAt)
        ).apply(o, Marker::new));
    }

    public interface MarkedSkull {
        Marker easygraves$marker();
        void easygraves$marker(Marker marker);
    }

    private record Cleanup(ServerLevel level, BlockPos pos, Marker marker) { }
    // Tick thread only. Does not load chunks or require the owner to be online.
    private static final PriorityQueue<Cleanup> cleanup = new PriorityQueue<>(Comparator.comparingLong(e -> e.marker().expiresAt()));

    private static void track(ServerLevel level, BlockPos pos, Marker marker) {
        if (marker.expiresAt() != GraveBook.LEGACY_NO_DEADLINE) cleanup.add(new Cleanup(level, pos.immutable(), marker));
    }

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, fresh) -> chunk.getBlockEntitiesPos().forEach(pos -> {
            if (!chunk.getBlockState(pos).is(Blocks.SKELETON_SKULL)) return;
            var marked = marker(chunk.getBlockEntity(pos));
            if (marked != null) track(level, pos, marked);
        }));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            expireMarkers(System.currentTimeMillis());
            for (var player : server.getPlayerList().getPlayers()) GraveData.of(player).book.pruneExpired();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> cleanup.clear());
        UseBlockCallback.EVENT.register((entity, level, hand, hit) -> {
            if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) return InteractionResult.PASS;
            var marker = marker(level.getBlockEntity(hit.getBlockPos()));
            if (marker == null) return InteractionResult.PASS;
            if (hand == InteractionHand.MAIN_HAND) use(player, marker, hit.getBlockPos(), player.isShiftKeyDown());
            return InteractionResult.SUCCESS_SERVER;
        });
        PlayerBlockBreakEvents.BEFORE.register((level, entity, pos, state, be) -> {
            var marker = marker(be);
            if (marker == null) return true;
            if (entity instanceof ServerPlayer player && player.isAlive() && !player.isSpectator()) use(player, marker, pos, true);
            return false;
        });
    }

    static void expireMarkers(long now) {
        while (!cleanup.isEmpty() && cleanup.peek().marker().expired(now)) {
            var next = cleanup.remove();
            remove(next.level(), next.pos(), next.marker().owner(), next.marker().grave());
        }
    }

    public static Marker marker(BlockEntity be) {
        return be instanceof MarkedSkull marked ? marked.easygraves$marker() : null;
    }

    private static void use(ServerPlayer player, Marker marker, BlockPos clicked, boolean quick) {
        if (marker.expired(System.currentTimeMillis())) {
            remove(player.level(), clicked, marker.owner(), marker.grave());
            if (marker.owner().equals(player.getUUID())) EasyGraves.tell(player, "This grave has expired.");
            return;
        }
        if (!marker.owner().equals(player.getUUID())) { EasyGraves.tell(player, "This grave belongs to another player."); return; }
        var data = GraveData.of(player);
        if (data.locked()) { EasyGraves.tell(player, "Grave data needs admin help."); return; }
        var grave = data.book.get(marker.grave());
        if (grave == null || !grave.pos().equals(clicked) || !grave.dimension().equals(player.level().dimension().identifier())) {
            remove(player.level(), clicked, marker.owner(), marker.grave());
            return;
        }
        if (quick) EasyGraves.claim(player, grave);
        else GraveMenu.show(player, false, 0, grave.id(), true);
    }

    static BlockPos findSpot(ServerLevel level, BlockPos start) {
        for (int distance = 0; distance <= 8; distance++) {
            for (int x = -distance; x <= distance; x++) {
                int rest = distance - Math.abs(x);
                for (int y = -rest; y <= rest; y++) {
                    int z = rest - Math.abs(y);
                    var first = start.offset(x, y, z);
                    if (empty(level, first)) return first;
                    if (z != 0) {
                        var second = start.offset(x, y, -z);
                        if (empty(level, second)) return second;
                    }
                }
            }
        }
        for (int dy = 9, distance = Math.max(level.getMaxY() - start.getY(), start.getY() - level.getMinY()); dy <= distance; dy++) {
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

    static boolean place(ServerLevel level, BlockPos pos, UUID owner, UUID grave, long expiresAt) {
        if (!empty(level, pos) || !level.setBlockAndUpdate(pos, Blocks.SKELETON_SKULL.defaultBlockState())) return false;
        var be = level.getBlockEntity(pos);
        if (!(be instanceof MarkedSkull skull)) {
            if (level.getBlockState(pos).is(Blocks.SKELETON_SKULL)) level.removeBlock(pos, false);
            return false;
        }
        var marked = new Marker(owner, grave, expiresAt);
        skull.easygraves$marker(marked);
        be.setChanged();
        track(level, pos, marked);
        return true;
    }

    static void remove(ServerLevel level, BlockPos pos, UUID owner, UUID grave) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        var marked = chunk == null ? null : marker(chunk.getBlockEntity(pos));
        if (marked != null && marked.owner().equals(owner) && marked.grave().equals(grave)) level.removeBlock(pos, false);
    }
}
