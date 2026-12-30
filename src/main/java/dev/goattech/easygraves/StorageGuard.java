package dev.goattech.easygraves;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * A claim forces a player save, which must not get ahead of the rest of the world or items just taken
 * from a chest would exist twice after a crash. Same order as /save-all flush, checked on the way.
 * After any storage write error claims stay off until the server restarts.
 */
public final class StorageGuard {
    private static final AtomicBoolean failed = new AtomicBoolean();

    /** Also called from storage worker threads. */
    public static void writeFailed() {
        if (failed.compareAndSet(false, true)) {
            EasyGraves.LOGGER.error("Grave recovery is off after a failed storage write. Fix storage and restart.");
        }
    }

    static void reset() { failed.set(false); }

    static boolean saveWorld(MinecraftServer server) {
        if (!writable(server)) return false;
        try {
            server.getPlayerList().saveAll();
            for (var player : server.getPlayerList().getPlayers()) verify(server, player);
            return writable(server) && server.saveAllChunks(true, true, false) && writable(server);
        } catch (IOException | RuntimeException failure) {
            EasyGraves.LOGGER.error("World save before a claim failed", failure);
            writeFailed();
            return false;
        }
    }

    private static boolean writable(MinecraftServer server) {
        if (failed.get() || SharedConstants.DEBUG_DONT_SAVE_WORLD) return false;
        for (var level : server.getAllLevels()) if (level.noSave()) return false;
        return true;
    }

    // Only the primary file counts: vanilla's own load can fall back to the older backup.
    private static void verify(MinecraftServer server, ServerPlayer player) throws IOException {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, player.registryAccess());
        player.saveWithoutId(output);
        var live = output.buildResult();
        var file = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
        var disk = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        for (var key : new String[] {"Inventory", "equipment", "EnderItems", GraveData.KEY}) {
            if (!Objects.equals(live.get(key), disk.get(key))) {
                throw new IOException("saved " + key + " does not match for " + player.getUUID());
            }
        }
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) { channel.force(true); }
    }
}
