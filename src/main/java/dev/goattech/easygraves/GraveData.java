package dev.goattech.easygraves;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class GraveData {
    private static final String KEY = "easygraves_v1";
    private static final String ITEM_VERSION = "item_data_version";

    GraveBook book = new GraveBook();
    Entity deathAttacker;
    private CompoundTag unreadable;

    public interface Holder { GraveData easygraves$data(); }

    static GraveData of(ServerPlayer player) { return ((Holder) player).easygraves$data(); }
    boolean locked() { return unreadable != null; }

    public void load(ValueInput input) {
        book = new GraveBook();
        unreadable = null;
        input.read(KEY, CompoundTag.CODEC).ifPresent(raw -> {
            var tag = raw.get("graves");
            var version = raw.get(ITEM_VERSION);
            // The first 26.4.1 sandbox build saved this same schema without the inner version.
            boolean compatible = version == null || (version instanceof NumericTag n && n.intValue() == itemVersion());
            if (tag != null && compatible) {
                var ops = input.lookup().createSerializationContext(NbtOps.INSTANCE);
                var decoded = GraveBook.CODEC.parse(ops, tag).result();
                if (decoded.isPresent()) {
                    book = new GraveBook(decoded.get());
                    book.pruneExpired();
                    return;
                }
            }
            unreadable = raw;
            EasyGraves.LOGGER.error("Unreadable EasyGraves player data was kept intact; grave access is locked for this record");
        });
    }

    private static int itemVersion() { return SharedConstants.getCurrentVersion().dataVersion().version(); }

    static CompoundTag encode(GraveBook planned, HolderLookup.Provider registries) {
        var result = new CompoundTag();
        result.putInt(ITEM_VERSION, itemVersion());
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        result.put("graves", GraveBook.CODEC.encodeStart(ops, planned.snapshot()).getOrThrow());
        return result;
    }

    public void save(ValueOutput output) {
        if (unreadable != null) output.store(KEY, CompoundTag.CODEC, unreadable);
        else {
            var active = book.snapshot();
            if (!active.isEmpty()) {
                var child = output.child(KEY);
                child.putInt(ITEM_VERSION, itemVersion());
                child.store("graves", GraveBook.CODEC, active);
            }
        }
    }
}
