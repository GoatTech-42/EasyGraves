package dev.goattech.easygraves;

import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class GraveChecks {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var base = net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var resources = new net.minecraft.server.packs.resources.MultiPackResourceManager(
                net.minecraft.server.packs.PackType.SERVER_DATA, List.of(net.minecraft.server.packs.repository.ServerPacksSource.createVanillaPackSource().fullResources()));
        var tags = net.minecraft.tags.TagLoader.loadTagsForExistingRegistries(resources, base);
        var tagged = net.minecraft.tags.TagLoader.buildUpdatedLookups(base, tags);
        var loaded = net.minecraft.resources.RegistryDataLoader.load(resources, tagged,
                net.minecraft.resources.RegistryDataLoader.WORLD_REGISTRIES, Runnable::run).join();
        var lookup = net.minecraft.core.HolderLookup.Provider.create(java.util.stream.Stream.concat(tagged.stream(), loaded.listRegistries()));
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(net.minecraft.core.component.DataComponentInitializers.PendingComponents::apply);
        resources.close();
        var ops = lookup.createSerializationContext(NbtOps.INSTANCE);
        var dimension = Identifier.withDefaultNamespace("overworld");
        var loc = new BlockPos(10, 60, 10);
        var book = new GraveBook();
        var source = new ItemStack(Items.DIAMOND, 9);
        var grave = book.bury(dimension, loc, List.of(source));
        require(grave != null, "nonempty death creates a grave");
        source.setCount(1);
        require(grave.items().getFirst().getCount() == 9, "grave owns a copy");
        var other = book.bury(dimension, loc, List.of(new ItemStack(Items.IRON_INGOT, 4)));
        var nbt = GraveBook.CODEC.encodeStart(ops, book.snapshot()).getOrThrow();
        var restored = new GraveBook(GraveBook.CODEC.parse(ops, nbt).getOrThrow());
        require(restored.get(grave.id()).items().getFirst().getCount() == 9, "restart restores stacks");
        require(restored.get(other.id()).items().getFirst().getCount() == 4, "second grave persists");
        require(restored.get(UUID.randomUUID()) == null, "unknown grave rejected");
        require(!grave.near(Identifier.withDefaultNamespace("the_nether"), loc), "other dimension rejected");
        require(!grave.near(dimension, loc.offset(20, 0, 0)), "remote claim rejected");
        require(grave.near(dimension, loc.offset(4, 0, 0)), "near claim allowed");
        ItemStack[] pockets = {new ItemStack(Items.DIAMOND, 60), ItemStack.EMPTY};
        int moved = restored.claim(grave.id(), dimension, loc, pockets, List.of(new ItemStack(Items.DIAMOND, 9)));
        require(moved == 9 && pockets[0].getCount() == 64 && pockets[1].getCount() == 5, "claim merges and fills");
        require(restored.claim(grave.id(), dimension, loc, pockets, List.of(new ItemStack(Items.DIAMOND, 9))) == 0,
                "repeat claim changes nothing");
        ItemStack[] full = {new ItemStack(Items.IRON_INGOT, 62), new ItemStack(Items.DIRT, 64)};
        require(restored.claim(other.id(), dimension, loc, full, List.of(new ItemStack(Items.IRON_INGOT, 4))) == 2,
                "only room available transferred");
        require(restored.get(other.id()).items().getFirst().getCount() == 2, "overflow remains in grave");
        require(restored.claim(other.id(), dimension, loc, full, List.of(new ItemStack(Items.IRON_INGOT, 4))) == 0,
                "old preview cannot claim updated contents");
        require(restored.claim(other.id(), dimension, loc, full, List.of(new ItemStack(Items.IRON_INGOT, 2))) == 0,
                "full inventory leaves rest untouched");
        require(restored.get(other.id()).items().getFirst().getCount() == 2, "no loss on full inventory");
        require(Experience.points(16, .5f, 42) == 373, "level 16 plus half progress");
        require(Experience.points(17, 0, 47) == 394, "level 17 curve");
        require(Experience.points(32, 0, 130) == 1628, "level 32 curve");
        var credited = restored.bury(dimension, loc, List.of(new ItemStack(Items.COAL)), 24);
        var result = restored.claimWithExperience(credited.id(), dimension, loc, full, credited);
        require(result.items() == 0 && result.experience() == 24, "XP can be recovered with no inventory space");
        require(restored.get(credited.id()).items().size() == 1 && restored.get(credited.id()).experience() == 0,
                "XP is removed only once and blocked items remain");
        require(restored.claimWithExperience(credited.id(), dimension, loc, full, credited).experience() == 0,
                "old preview cannot reclaim XP");
        require(Experience.deathReward(0) == 0 && Experience.deathReward(4) == 28
                && Experience.deathReward(14) == 98 && Experience.deathReward(15) == 100, "vanilla death levels and cap");

        var now = new java.util.concurrent.atomic.AtomicLong(1_800_000_000_000L);
        var timed = new GraveBook(List.of(), now::get);
        var timedGrave = timed.bury(dimension, loc, List.of(new ItemStack(Items.DIAMOND, 3)), 28);
        var deadline = now.get() + 600_000;
        require(timedGrave.expiresAt() == deadline, "exact ten minute lifetime");
        var persisted = GraveBook.CODEC.encodeStart(ops, timed.snapshot()).getOrThrow();
        now.set(deadline - 1);
        var restart = new GraveBook(GraveBook.CODEC.parse(ops, persisted).getOrThrow(), now::get);
        require(restart.get(timedGrave.id()) != null, "not deleted early on restart");
        ItemStack[] almostFull = {new ItemStack(Items.DIAMOND, 63)};
        var partial = restart.claimWithExperience(timedGrave.id(), dimension, loc, almostFull, timedGrave);
        require(partial.items() == 1 && partial.experience() == 28, "claim before deadline credits only what fits and the XP once");
        var remaining = restart.get(timedGrave.id());
        require(remaining.expiresAt() == deadline && remaining.experience() == 0 && remaining.items().getFirst().getCount() == 2,
                "partial claim does not reset timer or XP");
        persisted = GraveBook.CODEC.encodeStart(ops, restart.snapshot()).getOrThrow();
        now.set(deadline);
        restart = new GraveBook(GraveBook.CODEC.parse(ops, persisted).getOrThrow(), now::get);
        ItemStack[] empty = {ItemStack.EMPTY};
        var expired = restart.claimWithExperience(remaining.id(), dimension, loc, empty, remaining);
        require(expired.items() == 0 && expired.experience() == 0 && empty[0].isEmpty() && restart.snapshot().isEmpty(),
                "stale view at deadline after restart cannot recover its leftovers or XP");
        System.out.println("Grave checks passed: persistence, scope, capacity, stale and repeated claims");
    }

    private static void require(boolean succeeds, String reason) {
        if (!succeeds) throw new AssertionError(reason);
    }
}
