package dev.goattech.easygraves;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class GraveMenu {
    private static final int PAGE_SIZE = 12;
    record Entry(ItemStack icon, String label, Runnable action) { }
    record Page(String title, String subtitle, List<Entry> cells, List<Entry> buttons) { }

    static void show(ServerPlayer player, boolean classic, int page, UUID selected) {
        if (!player.isAlive() || player.hasDisconnected() || player.isSpectator()) return;
        FloatingGraves.close(player);
        var data = GraveData.of(player);
        if (data.locked()) return;
        var grave = selected == null ? null : data.book.get(selected);
        var saved = data.book.snapshot();
        int count = grave == null ? saved.size() : grave.items().size();
        int max = Math.max(0, (count - 1) / PAGE_SIZE);
        int current = Math.clamp(page, 0, max);
        var cells = new ArrayList<Entry>();
        for (int i = current * PAGE_SIZE; i < Math.min(count, (current + 1) * PAGE_SIZE); i++) {
            if (grave == null) {
                var row = saved.get(i);
                cells.add(entry(Items.CHEST, coordinates(row), () -> show(player, classic, 0, row.id())));
            } else {
                var stack = grave.items().get(i);
                cells.add(new Entry(stack.copy(), stack.getHoverName().getString() + " ×" + stack.getCount(), null));
            }
        }
        var buttons = new ArrayList<Entry>();
        if (grave != null) {
            buttons.add(entry(Items.ARROW, "Your graves", () -> show(player, classic, 0, null)));
            if (grave.near(player.level().dimension().identifier(), player.blockPosition())) {
                buttons.add(entry(Items.HOPPER, "Recover items", () -> {
                    EasyGraves.claim(player, grave);
                    show(player, classic, current, grave.id());
                }));
            }
        }
        UUID id = grave == null ? null : grave.id();
        if (current > 0) buttons.add(entry(Items.ARROW, "Previous", () -> show(player, classic, current - 1, id)));
        if (current < max) buttons.add(entry(Items.ARROW, "Next", () -> show(player, classic, current + 1, id)));
        String title = grave == null ? "Your graves" : "Grave contents";
        String subtitle = grave == null ? (count == 0 ? "No graves to recover" : count + " to recover") : coordinates(grave) + "  ·  " + grave.experience() + " XP";
        if (max > 0) subtitle += "  ·  " + (current + 1) + "/" + (max + 1);
        var screen = new Page(title, subtitle, List.copyOf(cells), List.copyOf(buttons));
        // Close our own classic screen before switching views, not someone else's container.
        if (player.containerMenu instanceof Classic) player.closeContainer();
        if (!classic && FloatingGraves.open(player, screen)) return;
        if (player.containerMenu == player.inventoryMenu) {
            player.openMenu(new SimpleMenuProvider((syncId, inventory, viewer) -> new Classic(syncId, player, screen),
                    Component.literal(title)));
        }
    }

    static String coordinates(GraveBook.Grave grave) {
        var position = grave.pos();
        String place = grave.dimension().getPath().replace('_', ' ');
        return place + "  " + position.getX() + ", " + position.getY() + ", " + position.getZ();
    }

    private static Entry entry(Item item, String label, Runnable action) {
        var icon = new ItemStack(item);
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return new Entry(icon, label, action);
    }

    private static final class Classic extends ChestMenu {
        private final ServerPlayer viewer;
        private final Runnable[] clicks = new Runnable[36];

        Classic(int syncId, ServerPlayer player, Page page) {
            this(syncId, player, page, new SimpleContainer(36));
        }

        Classic(int syncId, ServerPlayer player, Page page, SimpleContainer display) {
            super(MenuType.GENERIC_9x4, syncId, player.getInventory(), display, 4);
            this.viewer = player;
            for (int i = 0; i < page.cells().size(); i++) put(display, 10 + i % 6 + 9 * (i / 6), page.cells().get(i));
            for (int i = 0; i < page.buttons().size(); i++) put(display, 27 + i, page.buttons().get(i));
            var status = entry(Items.PAPER, page.subtitle(), null);
            put(display, 4, status);
        }

        private void put(SimpleContainer container, int slot, Entry entry) {
            container.setItem(slot, entry.icon().copy());
            clicks[slot] = entry.action();
        }

        @Override public boolean stillValid(Player player) { return player == viewer && player.isAlive() && !player.isSpectator(); }

        @Override public void clicked(int slot, int button, ContainerInput input, Player sender) {
            if (!stillValid(sender) || viewer.containerMenu != this) return;
            if (input == ContainerInput.PICKUP && button == 0 && slot >= 0 && slot < clicks.length && clicks[slot] != null) {
                clicks[slot].run();
            }
            if (viewer.containerMenu == this) broadcastFullState();
        }

        @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    }
}
