package dev.goattech.easygraves;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueOutput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EasyGraves implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("EasyGraves");

    @Override public void onInitialize() {
        if (FabricLoader.getInstance().isModLoaded("universal_graves")) {
            LOGGER.error("EasyGraves is disabled while Universal Graves is installed");
            return;
        }
        FloatingGraves.register();
        GraveMarker.register();
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
            var root = dispatcher.register(Commands.literal("graves")
                    .executes(c -> open(c.getSource().getPlayerOrException(), false))
                    .then(Commands.literal("classic").executes(c -> open(c.getSource().getPlayerOrException(), true))));
            dispatcher.register(Commands.literal("grave").executes(c -> open(c.getSource().getPlayerOrException(), false))
                    .redirect(root));
        });
    }

    private static int open(ServerPlayer player, boolean classic) {
        if (!player.isAlive() || player.isSpectator()) return 0;
        if (GraveData.of(player).locked()) {
            tell(player, "Grave data couldn't be read. Ask an admin before trying to restore it.");
            return 0;
        }
        GraveMenu.show(player, classic, 0, null);
        return 1;
    }

    // Scoped to vanilla's death equipment call, including when another mod wraps it.
    public static void withDeathAttacker(ServerPlayer player, Entity attacker, Runnable dropEquipment) {
        var state = GraveData.of(player);
        var previous = state.deathAttacker;
        state.deathAttacker = attacker;
        try { dropEquipment.run(); }
        finally { state.deathAttacker = previous; }
    }

    public static boolean capture(ServerPlayer player) {
        if (FabricLoader.getInstance().isModLoaded("universal_graves")) return false;
        var data = GraveData.of(player);
        if (data.locked()) {
            tell(player, "No new grave was made because your grave data needs admin help. Items drop normally.");
            return false;
        }
        var inventory = player.getInventory();
        var stacks = new ArrayList<>(inventory.getNonEquipmentItems());
        var equipped = equipment(player);
        if (stacks.stream().allMatch(ItemStack::isEmpty) && equipped.values().stream().allMatch(ItemStack::isEmpty)) return false;
        var level = player.level();
        var pos = player.blockPosition();
        if (pos.getY() < level.getMinY() || pos.getY() > level.getMaxY()) {
            pos = new BlockPos(pos.getX(), Math.clamp(pos.getY(), level.getMinY(), level.getMaxY()), pos.getZ());
        }
        var marker = GraveMarker.findSpot(level, pos);
        if (marker == null) {
            tell(player, "No safe place for a grave. Your items dropped normally.");
            return false;
        }
        var planned = new GraveBook(data.book.snapshot());
        int xp = player.wasExperienceConsumed() || player.isSpectator() ? 0 : player.getExperienceReward(level, data.deathAttacker);
        var grave = planned.bury(level.dimension().identifier(), marker, stacks, equipped, xp);
        if (grave == null) return false;
        try {
            GraveData.encode(planned, player.registryAccess());
        } catch (RuntimeException invalidItem) {
            LOGGER.error("Death grave could not be encoded for {}; using vanilla drops", player.getUUID(), invalidItem);
            tell(player, "No new grave was made. Your items dropped normally.");
            return false;
        }
        if (!GraveMarker.place(level, marker, player.getUUID(), grave.id(), grave.expiresAt())) {
            tell(player, "No safe place for a grave. Your items dropped normally.");
            return false;
        }
        data.book = planned;
        inventory.clearContent();
        inventory.setChanged();
        player.skipDropExperience();
        tell(player, "Grave created. Unclaimed items and XP are deleted after 10 minutes. Use /graves to check the time left.");
        return true;
    }

    static boolean claim(ServerPlayer player, GraveBook.Grave shown) {
        if (!player.isAlive() || player.isSpectator() || player.hasDisconnected()) return false;
        var data = GraveData.of(player);
        if (data.locked()) return false;
        if (shown.remainingMillis() == 0) {
            data.book.pruneExpired();
            tell(player, "This grave has expired.");
            return false;
        }
        var inventory = player.getInventory();
        var before = data.book.snapshot();
        var planned = new GraveBook(before);
        var oldSlots = inventory.getNonEquipmentItems().toArray(ItemStack[]::new);
        var slots = oldSlots.clone();
        var oldEquipment = equipment(player);
        var newEquipment = new EnumMap<>(oldEquipment);
        if (!shown.near(player.level().dimension().identifier(), player.blockPosition())) {
            tell(player, "Get within 8 blocks of your grave to recover the items.");
            return false;
        }
        var result = planned.claimWithExperience(shown.id(), player.level().dimension().identifier(), player.blockPosition(), slots, shown,
                newEquipment, (slot, stack) -> player.canUseSlot(slot)
                        && (slot == EquipmentSlot.OFFHAND || player.getEquipmentSlotForItem(stack) == slot));
        if (result.items() == 0 && result.experience() == 0) {
            tell(player, "Nothing recovered. Check your inventory space or reopen the grave if its contents changed.");
            return false;
        }
        // The forced player save below must not get ahead of the world: items just taken from a chest
        // would otherwise exist in both after a crash. Nothing has changed yet, so failing is safe.
        if (!saveWorld(player)) {
            tell(player, "Couldn't save the world, so nothing was recovered. Your items are still in the grave.");
            return false;
        }
        int oldLevel = player.experienceLevel, oldTotal = player.totalExperience;
        int oldScore = player.getScore();
        float oldProgress = player.experienceProgress;
        data.book = planned;
        setSlots(player, slots, newEquipment);
        if (result.experience() > 0) player.giveExperiencePoints(result.experience());
        try {
            saveClaim(player);
        } catch (IOException | RuntimeException failure) {
            data.book = new GraveBook(before);
            setSlots(player, oldSlots, oldEquipment);
            player.experienceLevel = oldLevel;
            player.totalExperience = oldTotal;
            player.experienceProgress = oldProgress;
            player.increaseScore(oldScore - player.getScore());
            LOGGER.error("Claim save failed for {}; inventory and grave were restored in memory", player.getUUID(), failure);
            tell(player, "Couldn't save this claim. Your items are still in the grave.");
            return false;
        }
        boolean leftovers = planned.get(shown.id()) != null;
        if (!leftovers) GraveMarker.remove(player.level(), shown.pos(), player.getUUID(), shown.id());
        tell(player, "Recovered " + result.items() + " item(s) and " + result.experience() + " XP."
                + (leftovers ? " Items that didn't fit are still in the grave." : ""));
        return true;
    }

    private static EnumMap<EquipmentSlot, ItemStack> equipment(ServerPlayer player) {
        var result = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        Inventory.EQUIPMENT_SLOT_MAPPING.values().forEach(slot -> result.put(slot, player.getItemBySlot(slot)));
        return result;
    }

    private static void setSlots(ServerPlayer player, ItemStack[] slots, Map<EquipmentSlot, ItemStack> worn) {
        var inventory = player.getInventory();
        for (int i = 0; i < slots.length; i++) inventory.setItem(i, slots[i]);
        Inventory.EQUIPMENT_SLOT_MAPPING.int2ObjectEntrySet().forEach(entry -> {
            var stack = worn.get(entry.getValue());
            if (stack != null && stack != player.getItemBySlot(entry.getValue())) inventory.setItem(entry.getIntKey(), stack);
        });
        inventory.setChanged();
    }

    /** Counts chunk, entity and point-of-interest write errors the server reports. */
    public static final AtomicInteger STORAGE_FAILURES = new AtomicInteger();

    // Everything /save-all flush writes, players first, so no other player is left behind the chunks.
    private static boolean saveWorld(ServerPlayer player) {
        int failures = STORAGE_FAILURES.get();
        try {
            return player.level().getServer().saveEverything(true, true, true) && STORAGE_FAILURES.get() == failures;
        } catch (RuntimeException failure) {
            LOGGER.error("World save before a claim failed for {}", player.getUUID(), failure);
            return false;
        }
    }

    private static void saveClaim(ServerPlayer player) throws IOException {
        var folder = player.level().getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var issues = new ProblemReporter.Collector();
        var output = TagValueOutput.createWithContext(issues, player.registryAccess());
        player.saveWithoutId(output);
        var data = output.buildResult();
        String report = issues.getReport();
        if (!report.isEmpty()) throw new IOException("Player data could not be encoded: " + report);
        var id = player.getStringUUID();
        replaceSave(folder.resolve(id + ".dat"), data);
        // Refresh the fallback with the committed state, not a claimable pre-claim copy.
        try { replaceSave(folder.resolve(id + ".dat_old"), data); }
        catch (IOException | RuntimeException e) { LOGGER.warn("Claim committed, but the backup could not be refreshed for {}", id, e); }
    }

    private static void replaceSave(Path target, net.minecraft.nbt.CompoundTag data) throws IOException {
        var temporary = Files.createTempFile(target.getParent(), "easygraves-", ".dat");
        try {
            NbtIo.writeCompressed(data, temporary);
            try (var file = FileChannel.open(temporary, StandardOpenOption.WRITE)) { file.force(true); }
            // Never fall back to a non-atomic write and never roll back after this succeeds.
            Files.move(temporary, target,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try { Files.deleteIfExists(temporary); }
            catch (IOException | RuntimeException e) { LOGGER.warn("Could not clean up grave save temporary file", e); }
        }
    }

    static boolean canAdmin(ServerPlayer player) {
        return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    static void tell(ServerPlayer player, String message) { player.sendSystemMessage(Component.literal(message)); }
}
