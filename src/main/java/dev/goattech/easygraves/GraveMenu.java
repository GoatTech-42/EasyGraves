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

/** Builds what a grave screen shows. No screen ever carries a grave's position. */
final class GraveMenu {
    static final int FLOATING_GRAVES = 5, FLOATING_ITEMS = 28, CHEST_PAGE = 12;

    record Row(GraveBook.Grave grave, Runnable open) { }

    /** grave == null is the list screen. recover == null means the player is too far away. */
    record View(List<Row> rows, GraveBook.Grave grave, List<ItemStack> items, int current, int max,
                Runnable previous, Runnable next, Runnable back, Runnable recover, Runnable refresh) {
        String title() { return grave == null ? "Your graves" : "Grave contents"; }
    }

    static void show(ServerPlayer player, boolean classic, int page, UUID selected) {
        show(player, classic, page, selected, false);
    }

    /** single: opened from a skull. That screen only ever shows that one grave, and closes when it is gone. */
    static void show(ServerPlayer player, boolean classic, int page, UUID selected, boolean single) {
        if (!player.isAlive() || player.hasDisconnected() || player.isSpectator()) return;
        FloatingGraves.close(player);
        var data = GraveData.of(player);
        if (data.locked()) return;
        var chosen = selected == null ? null : data.book.get(selected);
        if (single && (chosen == null || chosen.remainingMillis() == 0)) {
            if (player.containerMenu instanceof Classic) player.closeContainer();
            return;
        }
        boolean floating = !classic && FloatingGraves.available(player);
        var view = view(player, data, classic, floating, page, selected, single);
        // Close our own classic screen before switching views, not someone else's container.
        if (player.containerMenu instanceof Classic) player.closeContainer();
        if (floating) {
            if (FloatingGraves.open(player, view)) return;
            view = view(player, data, classic, false, page, selected, single);
        }
        if (player.containerMenu == player.inventoryMenu) {
            var screen = view;
            player.openMenu(new SimpleMenuProvider((syncId, inventory, viewer) -> new Classic(syncId, player, screen),
                    Component.literal(view.title())));
        }
    }

    private static View view(ServerPlayer player, GraveData data, boolean classic, boolean floating, int page, UUID selected, boolean single) {
        var found = selected == null ? null : data.book.get(selected);
        var grave = found == null || found.remainingMillis() == 0 ? null : found;
        var saved = data.book.snapshot().stream().filter(g -> g.remainingMillis() > 0).toList();
        int count = grave == null ? saved.size() : grave.items().size();
        int size = !floating ? CHEST_PAGE : grave == null ? FLOATING_GRAVES : FLOATING_ITEMS;
        int max = Math.max(0, (count - 1) / size);
        int current = Math.clamp(page, 0, max);
        var rows = new ArrayList<Row>();
        var items = new ArrayList<ItemStack>();
        for (int i = current * size; i < Math.min(count, (current + 1) * size); i++) {
            if (grave == null) {
                var row = saved.get(i);
                rows.add(new Row(row, () -> show(player, classic, 0, row.id())));
            } else {
                items.add(grave.items().get(i).copy());
            }
        }
        UUID id = grave == null ? null : grave.id();
        Runnable previous = current > 0 ? () -> show(player, classic, current - 1, id, single) : null;
        Runnable next = current < max ? () -> show(player, classic, current + 1, id, single) : null;
        Runnable back = grave == null || single ? null : () -> show(player, classic, 0, null);
        Runnable recover = null;
        if (grave != null && grave.near(player.level().dimension().identifier(), player.blockPosition())) {
            recover = () -> {
                EasyGraves.claim(player, grave);
                show(player, classic, current, grave.id(), single);
            };
        }
        return new View(List.copyOf(rows), grave, List.copyOf(items), current, max,
                previous, next, back, recover, () -> show(player, classic, current, id, single));
    }

    static String clock(long millis) {
        if (millis == Long.MAX_VALUE) return "No limit";
        long seconds = (millis + 999) / 1000;
        return seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }

    static String world(GraveBook.Grave grave) {
        return switch (grave.dimension().getPath()) {
            case "overworld" -> "Overworld";
            case "the_nether" -> "The Nether";
            case "the_end" -> "The End";
            default -> grave.dimension().getPath().replace('_', ' ');
        };
    }

    static String summary(GraveBook.Grave grave) {
        int stacks = grave.items().size();
        return stacks + (stacks == 1 ? " stack" : " stacks") + " · " + grave.experience() + " XP";
    }

    private static final class Classic extends ChestMenu {
        private final ServerPlayer viewer;
        private final SimpleContainer display;
        private final View view;
        private final Runnable[] clicks = new Runnable[36];
        private final String[] rowLabels = new String[CHEST_PAGE];
        private String status = "";
        private boolean clearedExpiredContents;

        Classic(int syncId, ServerPlayer player, View view) {
            this(syncId, player, view, new SimpleContainer(36));
        }

        Classic(int syncId, ServerPlayer player, View view, SimpleContainer display) {
            super(MenuType.GENERIC_9x4, syncId, player.getInventory(), display, 4);
            this.viewer = player;
            this.view = view;
            this.display = display;
            for (int i = 0; i < view.items().size(); i++) display.setItem(cellSlot(i), view.items().get(i).copy());
            int slot = 27;
            if (view.back() != null) put(slot++, Items.ARROW, "All graves", view.back());
            if (view.recover() != null) put(slot++, Items.HOPPER, "Recover items", view.recover());
            if (view.previous() != null) put(slot++, Items.ARROW, "Previous", view.previous());
            if (view.next() != null) put(slot, Items.ARROW, "Next", view.next());
            status();
        }

        private static String label(GraveBook.Grave grave) {
            return world(grave) + " · " + summary(grave) + " · " + time(grave);
        }

        private static String time(GraveBook.Grave grave) {
            long left = grave.remainingMillis();
            return left == 0 ? "Deleted" : left == Long.MAX_VALUE ? "No time limit" : "Deleted in " + clock(left);
        }

        private static int cellSlot(int index) { return 10 + index % 6 + 9 * (index / 6); }

        private void status() {
            boolean any = false;
            for (int i = 0; i < view.rows().size(); i++) {
                var row = view.rows().get(i);
                int slot = cellSlot(i);
                if (row.grave().remainingMillis() == 0) {
                    if (rowLabels[i] != null) {
                        rowLabels[i] = null;
                        clicks[slot] = null;
                        display.setItem(slot, ItemStack.EMPTY);
                    }
                } else {
                    any = true;
                    String next = label(row.grave());
                    if (!next.equals(rowLabels[i])) {
                        rowLabels[i] = next;
                        put(slot, Items.SKELETON_SKULL, next, row.open());
                    }
                }
            }
            boolean expired = view.grave() != null && view.grave().remainingMillis() == 0;
            if (expired && !clearedExpiredContents) {
                clearedExpiredContents = true;
                for (int i = 0; i < view.items().size(); i++) display.setItem(cellSlot(i), ItemStack.EMPTY);
                // Back/previous/next still work.
                if (view.recover() != null) {
                    int recover = view.back() != null ? 28 : 27;
                    clicks[recover] = null;
                    display.setItem(recover, ItemStack.EMPTY);
                }
            }
            String text = expired ? "Grave expired. Items and XP were deleted."
                    : view.grave() != null ? time(view.grave()) + " · " + view.grave().experience() + " XP"
                    : !any ? "No graves to recover" : "Unclaimed graves are deleted when time runs out";
            if (view.max() > 0) text += " · " + (view.current() + 1) + "/" + (view.max() + 1);
            if (!text.equals(status)) {
                status = text;
                put(4, Items.CLOCK, text, null);
            }
        }

        private void put(int slot, Item item, String name, Runnable action) {
            var icon = new ItemStack(item);
            icon.set(DataComponents.CUSTOM_NAME, Component.literal(name));
            display.setItem(slot, icon);
            clicks[slot] = action;
        }

        // Runs every tick while open, so the countdown stays live in the chest too.
        @Override public void broadcastChanges() {
            if (view != null) status();
            super.broadcastChanges();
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
