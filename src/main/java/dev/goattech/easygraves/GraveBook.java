package dev.goattech.easygraves;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/** The owner's inventory and this book are saved in the same player record. */
public final class GraveBook {
    static final long LIFETIME_MILLIS = 10 * 60 * 1_000L;
    static final long LEGACY_NO_DEADLINE = Long.MAX_VALUE;
    static final Codec<Long> DEADLINE_CODEC = Codec.LONG.validate(value -> value > 0
            ? com.mojang.serialization.DataResult.success(value)
            : com.mojang.serialization.DataResult.error(() -> "Invalid grave deadline"));
    public record Grave(UUID id, Identifier dimension, BlockPos pos, List<ItemStack> items, int experience,
                        Map<EquipmentSlot, Integer> worn, long expiresAt) {
        Grave(UUID id, Identifier dimension, BlockPos pos, List<ItemStack> items, int experience) {
            this(id, dimension, pos, items, experience, Map.of(), LEGACY_NO_DEADLINE);
        }

        long remainingMillis() {
            return remainingAt(System.currentTimeMillis());
        }

        private long remainingAt(long now) {
            return expiresAt == LEGACY_NO_DEADLINE ? LEGACY_NO_DEADLINE : Math.max(0, expiresAt - now);
        }

        // Stacks remain in the original list so saves without slot hints still recover every item.
        // Ignore ambiguous or invalid hints instead of granting an extra item or equipping blindly.
        EquipmentSlot wornAt(int index) {
            EquipmentSlot original = null;
            for (var entry : worn.entrySet()) {
                if (entry.getValue() != index || !wearable(entry.getKey())) continue;
                if (original != null) return null;
                original = entry.getKey();
            }
            return original;
        }

        static final Codec<Grave> CODEC = RecordCodecBuilder.create(o -> o.group(
                UUIDUtil.CODEC.fieldOf("id").forGetter(Grave::id),
                Identifier.CODEC.fieldOf("dimension").forGetter(Grave::dimension),
                BlockPos.CODEC.fieldOf("pos").forGetter(Grave::pos),
                ItemStack.CODEC.listOf().fieldOf("items").forGetter(Grave::items),
                Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("experience", 0).forGetter(Grave::experience),
                Codec.unboundedMap(EquipmentSlot.CODEC, Codec.intRange(0, Integer.MAX_VALUE))
                        .optionalFieldOf("worn", Map.of()).forGetter(Grave::worn),
                DEADLINE_CODEC.optionalFieldOf("expires_at", LEGACY_NO_DEADLINE).forGetter(Grave::expiresAt)
        ).apply(o, Grave::new));

        boolean near(Identifier world, BlockPos position) {
            return dimension.equals(world) && pos.distSqr(position) <= 8 * 8;
        }
    }

    static final Codec<List<Grave>> CODEC = Grave.CODEC.listOf();
    private final List<Grave> graves;
    private final LongSupplier clock;

    GraveBook() { this(List.of()); }
    GraveBook(List<Grave> graves) { this(graves, System::currentTimeMillis); }
    GraveBook(List<Grave> graves, LongSupplier clock) {
        this.graves = new ArrayList<>(graves);
        this.clock = clock;
    }

    void pruneExpired() {
        long now = clock.getAsLong();
        graves.removeIf(grave -> grave.remainingAt(now) == 0);
    }

    List<Grave> snapshot() {
        pruneExpired();
        return List.copyOf(graves);
    }

    Grave get(UUID id) {
        pruneExpired();
        for (var grave : graves) if (grave.id().equals(id)) return grave;
        return null;
    }

    Grave bury(Identifier dimension, BlockPos pos, List<ItemStack> stacks) {
        return bury(dimension, pos, stacks, 0);
    }

    static boolean wearable(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD, CHEST, LEGS, FEET, OFFHAND -> true;
            default -> false;
        };
    }

    Grave bury(Identifier dimension, BlockPos pos, List<ItemStack> stacks, int xp) {
        return bury(dimension, pos, stacks, Map.of(), xp);
    }

    Grave bury(Identifier dimension, BlockPos pos, List<ItemStack> stacks, Map<EquipmentSlot, ItemStack> equipment, int xp) {
        var copies = new ArrayList<ItemStack>();
        stacks.stream().filter(s -> !s.isEmpty()).map(ItemStack::copy).forEach(copies::add);
        var hints = new EnumMap<EquipmentSlot, Integer>(EquipmentSlot.class);
        for (var entry : equipment.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            if (wearable(entry.getKey())) hints.put(entry.getKey(), copies.size());
            copies.add(entry.getValue().copy());
        }
        if (copies.isEmpty()) return null;
        var grave = new Grave(UUID.randomUUID(), dimension, pos.immutable(), List.copyOf(copies), xp, Map.copyOf(hints), clock.getAsLong() + LIFETIME_MILLIS);
        graves.addFirst(grave);
        return grave;
    }

    record Claim(int items, int experience) { }

    int claim(UUID id, Identifier world, BlockPos position, ItemStack[] slots, List<ItemStack> shown) {
        return claimWithExperience(id, world, position, slots, new Grave(id, world, position, shown, 0)).items();
    }

    Claim claimWithExperience(UUID id, Identifier world, BlockPos position, ItemStack[] slots, Grave shown) {
        return claimWithExperience(id, world, position, slots, shown, Map.of(), (slot, item) -> false);
    }

    Claim claimWithExperience(UUID id, Identifier world, BlockPos position, ItemStack[] slots, Grave shown,
                              Map<EquipmentSlot, ItemStack> equipment, BiPredicate<EquipmentSlot, ItemStack> canEquip) {
        var grave = get(id);
        if (grave == null || !grave.near(world, position) || shown.experience() != grave.experience()
                || !ItemStack.listMatches(shown.items(), grave.items()) || !shown.worn().equals(grave.worn())) return new Claim(0, 0);
        var remaining = new ArrayList<ItemStack>();
        var remainingHints = new EnumMap<EquipmentSlot, Integer>(EquipmentSlot.class);
        int moved = 0;
        for (int j = 0; j < grave.items().size(); j++) {
            var stack = grave.items().get(j);
            int left = stack.getCount();
            var original = grave.wornAt(j);
            if (original != null && equipment.getOrDefault(original, ItemStack.EMPTY).isEmpty() && canEquip.test(original, stack)) {
                int amount = original == EquipmentSlot.OFFHAND ? Math.min(left, stack.getMaxStackSize()) : 1;
                equipment.put(original, stack.copyWithCount(amount));
                left -= amount;
            }
            for (int i = 0; left > 0 && i < slots.length; i++) {
                var in = slots[i];
                if (in.isEmpty() || !ItemStack.isSameItemSameComponents(stack, in)) continue;
                int amount = Math.min(left, Math.max(0, in.getMaxStackSize() - in.getCount()));
                slots[i] = in.copyWithCount(in.getCount() + amount);
                left -= amount;
            }
            for (int i = 0; left > 0 && i < slots.length; i++) {
                if (!slots[i].isEmpty()) continue;
                int amount = Math.min(left, stack.getMaxStackSize());
                slots[i] = stack.copyWithCount(amount);
                left -= amount;
            }
            moved += stack.getCount() - left;
            if (left > 0) {
                if (original != null) remainingHints.put(original, remaining.size());
                remaining.add(stack.copyWithCount(left));
            }
        }
        if (moved > 0 || grave.experience() > 0) {
            int index = graves.indexOf(grave);
            if (remaining.isEmpty()) graves.remove(index);
            else graves.set(index, new Grave(id, world, grave.pos(), List.copyOf(remaining), 0, Map.copyOf(remainingHints), grave.expiresAt()));
        }
        return new Claim(moved, grave.experience());
    }
}
