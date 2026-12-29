package dev.goattech.easygraves;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** The owner's inventory and this book are saved in the same player record. */
public final class GraveBook {
    public record Grave(UUID id, Identifier dimension, BlockPos pos, List<ItemStack> items, int experience) {
        static final Codec<Grave> CODEC = RecordCodecBuilder.create(o -> o.group(
                UUIDUtil.CODEC.fieldOf("id").forGetter(Grave::id),
                Identifier.CODEC.fieldOf("dimension").forGetter(Grave::dimension),
                BlockPos.CODEC.fieldOf("pos").forGetter(Grave::pos),
                ItemStack.CODEC.listOf().fieldOf("items").forGetter(Grave::items),
                Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("experience", 0).forGetter(Grave::experience)
        ).apply(o, Grave::new));

        boolean near(Identifier world, BlockPos position) {
            return dimension.equals(world) && pos.distSqr(position) <= 8 * 8;
        }
    }

    static final Codec<List<Grave>> CODEC = Grave.CODEC.listOf();
    private final List<Grave> graves;

    GraveBook() { this(List.of()); }
    GraveBook(List<Grave> graves) { this.graves = new ArrayList<>(graves); }
    List<Grave> snapshot() { return List.copyOf(graves); }

    Grave get(UUID id) {
        for (var grave : graves) if (grave.id().equals(id)) return grave;
        return null;
    }

    Grave bury(Identifier dimension, BlockPos pos, List<ItemStack> stacks) {
        return bury(dimension, pos, stacks, 0);
    }

    Grave bury(Identifier dimension, BlockPos pos, List<ItemStack> stacks, int xp) {
        var copies = stacks.stream().filter(s -> !s.isEmpty()).map(ItemStack::copy).toList();
        if (copies.isEmpty()) return null;
        var grave = new Grave(UUID.randomUUID(), dimension, pos.immutable(), copies, xp);
        graves.addFirst(grave);
        return grave;
    }

    record Claim(int items, int experience) { }

    int claim(UUID id, Identifier world, BlockPos position, ItemStack[] slots, List<ItemStack> shown) {
        return claimWithExperience(id, world, position, slots, new Grave(id, world, position, shown, 0)).items();
    }

    Claim claimWithExperience(UUID id, Identifier world, BlockPos position, ItemStack[] slots, Grave shown) {
        var grave = get(id);
        if (grave == null || !grave.near(world, position) || shown.experience() != grave.experience()
                || !ItemStack.listMatches(shown.items(), grave.items())) return new Claim(0, 0);
        var remaining = new ArrayList<ItemStack>();
        int moved = 0;
        for (var stack : grave.items()) {
            int left = stack.getCount();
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
            if (left > 0) remaining.add(stack.copyWithCount(left));
        }
        if (moved > 0 || grave.experience() > 0) {
            int index = graves.indexOf(grave);
            if (remaining.isEmpty()) graves.remove(index);
            else graves.set(index, new Grave(id, world, grave.pos(), List.copyOf(remaining), 0));
        }
        return new Claim(moved, grave.experience());
    }
}
