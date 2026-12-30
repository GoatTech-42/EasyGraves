package dev.goattech.easygraves;

import com.mojang.math.Transformation;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Client-only displays. Nothing is spawned, tracked, or saved on the server. */
public final class FloatingGraves {
    private static final Map<ServerPlayer, FloatingGraves> OPEN = new IdentityHashMap<>();
    // The same plane as the EasyEconomy shop: size, distance, lift and depth layering.
    private static final double DISTANCE = 1.25, UNIT = .00243, LIFT = 39;
    private static final int WHITE = 0xf4f4f6, MUTED = 0xaaaaaf, INK = 0x151517;
    private static final Skin SHOP = Skin.shop();

    private final ServerPlayer player;
    private final ServerLevel level;
    private final Vec3 origin, eye, center, forward, right;
    private final float yaw;
    private final long expires;
    private final boolean pack;
    private final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
    private final List<Integer> entities = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private final List<Runnable> live = new ArrayList<>();
    private GraveMenu.View view;
    private boolean refreshing;
    private int hitbox;
    private Button hovered;

    /** One display entity and the tag it was built from, so it can be changed in place. */
    private record Shown(Display entity, CompoundTag data) { }

    private record Button(int x, int y, int width, int height, Consumer<Boolean> hover, Runnable action) {
        boolean contains(double xx, double yy) {
            return xx >= x && xx < x + width && yy >= y && yy < y + height;
        }
    }

    private FloatingGraves(ServerPlayer player) {
        this.player = player;
        level = player.level();
        pack = SHOP != null && SHOP.loaded(player);
        origin = player.position();
        eye = player.getEyePosition();
        // Match the client's packed rotation so picking lines up with what is drawn.
        yaw = Mth.unpackDegrees(Mth.packDegrees(Mth.wrapDegrees(player.getYRot())));
        forward = Vec3.directionFromRotation(0, yaw);
        right = forward.cross(new Vec3(0, 1, 0)).normalize();
        double view = -Math.tan(Math.toRadians(player.getXRot())) * DISTANCE;
        center = eye.add(forward.scale(DISTANCE)).add(0, LIFT * UNIT + Math.clamp(view, -.9, .9), 0);
        expires = level.getGameTime() + 1200;
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var scene : List.copyOf(OPEN.values())) {
                if (!scene.valid()) close(scene.player);
                else scene.tick();
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> OPEN.remove(listener.player));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof ServerPlayer player && (taken > 0 || blocked)) close(player);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) close(player);
        });
    }

    /**
     * With EasyEconomy installed, only players who loaded its pack get the floating screen;
     * declined, failed and Bedrock players get the chest, as do servers without EasyEconomy.
     */
    static boolean available(ServerPlayer player) {
        if (!still(player) || Math.abs(player.getXRot()) > 55) return false;
        if (SHOP == null || !nativeJava(player) || !SHOP.loaded(player)) return false;
        var scene = new FloatingGraves(player);
        return player.level().clip(new ClipContext(scene.eye, scene.center, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    static boolean open(ServerPlayer player, GraveMenu.View view) {
        var scene = new FloatingGraves(player);
        try {
            scene.view = view;
            scene.draw(view);
            player.connection.send(new ClientboundBundlePacket(List.copyOf(scene.packets)));
            scene.packets.clear();
            OPEN.put(player, scene);
            return true;
        } catch (RuntimeException failed) {
            scene.remove();
            OPEN.remove(player);
            EasyGraves.LOGGER.warn("Floating graves menu could not open; using a chest menu", failed);
            return false;
        }
    }

    // An unknown translator or player identity uses the vanilla chest instead.
    private static boolean nativeJava(ServerPlayer player) {
        var loader = FabricLoader.getInstance();
        try {
            if (loader.isModLoaded("floodgate")) {
                var type = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                Object api = type.getMethod("getInstance").invoke(null);
                if ((boolean) type.getMethod("isFloodgatePlayer", java.util.UUID.class).invoke(api, player.getUUID())) return false;
            } else if (loader.isModLoaded("geyser-fabric") || loader.isModLoaded("geyser")) return false;
            if (loader.isModLoaded("viaversion")) {
                var type = Class.forName("com.viaversion.viaversion.api.Via");
                var apiType = Class.forName("com.viaversion.viaversion.api.ViaAPI");
                var version = apiType.getMethod("getPlayerProtocolVersion", java.util.UUID.class)
                        .invoke(type.getMethod("getAPI").invoke(null), player.getUUID());
                return (int) version.getClass().getMethod("getVersion").invoke(version)
                        == SharedConstants.getCurrentVersion().protocolVersion();
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return false;
        }
    }

    private static boolean still(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isShiftKeyDown() && !p.hasDisconnected()
                && p.onGround() && !p.getAbilities().flying && !p.isSwimming() && !p.isPassenger()
                && p.containerMenu == p.inventoryMenu;
    }

    private boolean valid() {
        return still(player) && level == player.level() && level.getGameTime() < expires
                && origin.distanceToSqr(player.position()) < 0.75 * 0.75;
    }

    static void close(ServerPlayer player) {
        var scene = OPEN.remove(player);
        if (scene != null) scene.remove();
    }

    private void remove() {
        if (!player.hasDisconnected()) player.connection.send(new ClientboundRemoveEntitiesPacket(
                entities.stream().mapToInt(Integer::intValue).toArray()));
    }

    public static boolean click(ServerPlayer player, int id, boolean run) {
        var scene = OPEN.get(player);
        if (scene == null || scene.hitbox != id) return false;
        if (run) scene.pick();
        return true;
    }

    private Button aimedButton() {
        var from = player.getEyePosition();
        var ray = Vec3.directionFromRotation(player.getXRot(), player.getYRot());
        double direction = ray.dot(forward);
        if (direction < .15) return null;
        double distance = center.subtract(from).dot(forward) / direction;
        if (distance < .25 || distance > 3) return null;
        var target = from.add(ray.scale(distance));
        var delta = target.subtract(center);
        double x = 520 + delta.dot(right) / UNIT;
        double y = 294 - delta.y / UNIT;
        for (var button : buttons) {
            if (button.contains(x, y) && level.clip(new ClipContext(from, target, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS) return button;
        }
        return null;
    }

    private void pick() {
        if (!valid()) { close(player); return; }
        var action = aimedButton();
        if (action != null) { sound(player); action.action().run(); }
    }

    private void tick() {
        var current = aimedButton();
        if (hovered != current) {
            if (hovered != null) hovered.hover().accept(false);
            hovered = current;
            if (current != null) current.hover().accept(true);
        }
        for (var update : live) {
            update.run();
            // A countdown refresh replaces this screen; drawing anything else would leave it floating.
            if (OPEN.get(player) != this) return;
        }
        if (!packets.isEmpty()) {
            player.connection.send(new ClientboundBundlePacket(List.copyOf(packets)));
            packets.clear();
        }
        boolean gone = view.grave() != null ? view.grave().remainingMillis() == 0
                : view.rows().stream().anyMatch(row -> row.grave().remainingMillis() == 0);
        if (gone && !refreshing) {
            refreshing = true;
            view.refresh().run();
        }
    }

    static void sound(ServerPlayer player) {
        var position = player.position();
        player.connection.send(new ClientboundSoundPacket(SoundEvents.UI_BUTTON_CLICK, SoundSource.MASTER,
                position.x, position.y, position.z, .45f, 1f, 0));
    }

    // ---- screens, drawn on a 1040 x 588 canvas from the top left ----

    private void draw(GraveMenu.View view) {
        panel("backplate", 0, 0, 1040, 588, .001);
        left(40, 46, view.title(), 36, WHITE, true);
        String subtitle = view.grave() != null ? GraveMenu.world(view.grave()) + " · " + GraveMenu.summary(view.grave())
                : "Unclaimed items and XP are deleted when the timer hits 0:00";
        left(40, 84, subtitle, 17, MUTED, false);
        button(972, 24, 40, 36, "×", false, () -> close(player));
        if (view.grave() == null) list(view); else contents(view);
        if (view.previous() != null) button(40, 522, 100, 40, "Previous", false, view.previous());
        if (view.next() != null) button(148, 522, 100, 40, "Next", false, view.next());
        if (view.max() > 0) left(266, 542, (view.current() + 1) + " / " + (view.max() + 1), 16, MUTED, false);
        centered(view.grave() == null ? 520 : 329, 552, "Sneak to close", 17, MUTED, false);
        var proxy = DisplayEntities.interaction(level);
        var metadata = new CompoundTag();
        metadata.putFloat("width", 3f);
        metadata.putFloat("height", 3f);
        sendEntity(proxy, metadata, eye.add(0, -1.5, 0), 0);
        hitbox = proxy.getId();
    }

    private void list(GraveMenu.View view) {
        if (view.rows().isEmpty()) {
            icon(520, 240, 96, new ItemStack(Items.SKELETON_SKULL));
            centered(520, 332, "No graves", 28, WHITE, true);
            centered(520, 368, "If you die, your items wait in a grave for 10 minutes.", 18, MUTED, false);
            return;
        }
        for (int i = 0; i < view.rows().size(); i++) {
            var row = view.rows().get(i);
            var grave = row.grave();
            int y = 116 + i * 78;
            var tile = panel("tile", 26, y, 988, 62, .004);
            buttons.add(new Button(26, y, 988, 62, on -> model(tile, on ? "selected" : "tile", 988, 62), row.open()));
            icon(62, y + 31, 46, new ItemStack(Items.SKELETON_SKULL));
            left(96, y + 21, GraveMenu.world(grave), 21, WHITE, true);
            left(96, y + 45, GraveMenu.summary(grave), 15, MUTED, false);
            int shown = Math.min(5, grave.items().size());
            for (int j = 0; j < shown; j++) icon(330 + j * 54, y + 31, 42, grave.items().get(j));
            if (grave.items().size() > shown) left(330 + shown * 54 - 14, y + 31, "+" + (grave.items().size() - shown), 16, MUTED, false);
            left(640, y + 21, "Deleted in", 15, MUTED, false);
            bar(640, y + 36, grave);
            countdown(990, y + 31, 30, grave, true);
        }
    }

    private void contents(GraveMenu.View view) {
        var grave = view.grave();
        // Right: the countdown and the one thing to do about it.
        panel("detail", 690, 104, 310, 459, .004);
        icon(845, 166, 76, new ItemStack(Items.SKELETON_SKULL));
        centered(845, 230, "Items deleted in", 18, MUTED, false);
        countdown(845, 282, 64, grave, false);
        bar(723, 322, grave);
        centered(845, 358, grave.experience() + " XP", 18, WHITE, false);
        if (view.recover() != null) {
            button(711, 396, 267, 43, "Recover items", true, view.recover());
        } else {
            panel("button", 711, 396, 267, 43, .009);
            centered(845, 417, "Recover items", 18, MUTED, false);
            centered(845, 456, "Get within 8 blocks of your grave", 14, MUTED, false);
        }
        if (view.back() != null) button(711, 472, 267, 36, "All graves", false, view.back());

        // Left: the inventory. Aim at a slot to read its name.
        Consumer<ItemStack> name = nameLine();
        for (int i = 0; i < GraveMenu.FLOATING_ITEMS; i++) {
            int x = 40 + (i % 7) * 84, y = 108 + (i / 7) * 84;
            if (i >= view.items().size()) {
                panel("detail", x, y, 74, 74, .004);
                continue;
            }
            var stack = view.items().get(i);
            var tile = panel("tile", x, y, 74, 74, .004);
            icon(x + 37, y + 35, 46, stack);
            if (stack.getCount() > 1) right(x + 68, y + 61, Integer.toString(stack.getCount()), 17, WHITE, true);
            buttons.add(new Button(x, y, 74, 74, on -> {
                model(tile, on ? "selected" : "tile", 74, 74);
                name.accept(on ? stack : null);
            }, () -> { }));
        }
    }

    private Consumer<ItemStack> nameLine() {
        var line = centered(329, 462, "Aim at an item to see its name", 17, MUTED, false);
        return stack -> {
            if (stack == null) set(line, "Aim at an item to see its name", 17, MUTED, false);
            else set(line, fit(stack.getHoverName().getString() + (stack.getCount() > 1 ? "  × " + stack.getCount() : ""),
                    560, 21, true), 21, WHITE, true);
        };
    }

    // ---- countdown ----

    /** Time left as text; inverts to a white chip for the final minute, so urgency needs no color. */
    private void countdown(int x, int y, int size, GraveBook.Grave grave, boolean alignRight) {
        LongSupplier remaining = grave::remainingMillis;
        String[] last = {GraveMenu.clock(remaining.getAsLong())};
        boolean urgent = remaining.getAsLong() <= 60_000;
        int chipWidth = size > 40 ? 222 : 100, chipHeight = size > 40 ? 51 : 40;
        int middle = alignRight ? x - chipWidth / 2 : x;
        int color = urgent ? INK : WHITE;
        Shown chip = urgent ? panel("primary", middle - chipWidth / 2, y - chipHeight / 2, chipWidth, chipHeight, .009) : null;
        int textSize = urgent ? Math.min(size, chipHeight - 8) : size;
        var text = alignRight && !urgent ? right(x, y, last[0], textSize, color, true) : centered(middle, y, last[0], textSize, color, true);
        live.add(() -> {
            long left = remaining.getAsLong();
            if (left == 0) return;
            if (!urgent && left <= 60_000 && !refreshing) {
                refreshing = true;
                view.refresh().run();
                return;
            }
            String now = GraveMenu.clock(left);
            if (now.equals(last[0])) return;
            last[0] = now;
            // Right aligned digits keep the same center; tabular enough not to shift visibly.
            set(text, now, textSize, color, true);
        });
    }

    /** Drains left to right over the grave's ten minutes. Same 245 x 8 track as the shop. */
    private void bar(int x, int y, GraveBook.Grave grave) {
        if (grave.remainingMillis() == Long.MAX_VALUE) return;
        // The shop pack draws bars 6 high and up to 130 wide, so those models are stretched to 245 x 8.
        if (pack) stretched("bar", 130, 6, x, y, 245, 8, .007);
        else panel("bar", x, y, 245, 8, .007);
        int[] last = {barWidth(grave)};
        Shown[] fill = {barFill(x, y, last[0])};
        live.add(() -> {
            int now = barWidth(grave);
            if (now == last[0]) return;
            last[0] = now;
            int old = fill[0].entity().getId();
            entities.remove((Integer) old);
            packets.add(new ClientboundRemoveEntitiesPacket(old));
            fill[0] = barFill(x, y, now);
        });
    }

    private Shown barFill(int x, int y, int width) {
        if (!pack) return panel("primary", x, y, width, 8, .011);
        return stretched("primary", Math.clamp(Math.round(width * 130f / 245), 1, 130), 6, x, y, width, 8, .011);
    }

    private static int barWidth(GraveBook.Grave grave) {
        return (int) Math.clamp(grave.remainingMillis() * 245 / GraveBook.LIFETIME_MILLIS, 1, 245);
    }

    // ---- primitives ----

    private void button(int x, int y, int width, int height, String text, boolean primary, Runnable action) {
        String surface = primary ? "primary" : "button";
        var shown = panel(surface, x, y, width, height, .009);
        centered(x + width / 2, y + height / 2, text, height > 40 ? 20 : 18, primary ? INK : WHITE, primary);
        buttons.add(new Button(x, y, width, height, on -> {
            String lit = (primary ? "primaryhover" : "hover");
            if (pack && SHOP.has(lit, width, height)) model(shown, on ? lit : surface, width, height);
            else scale(shown, on ? 1.05f : 1f);
        }, action));
    }

    private Shown stretched(String surface, int modelWidth, int modelHeight, int x, int y, int width, int height, double layer) {
        double depth = layer * .18;
        var tile = new ItemStack(Items.PAPER);
        tile.set(DataComponents.ITEM_MODEL, Skin.model(surface, modelWidth, modelHeight));
        float shrink = (float) shrink(depth);
        var data = visual((float) (width * UNIT) * shrink, (float) (height * UNIT) * shrink, .01f * shrink);
        return item(data, tile, x + width / 2.0, y + height / 2.0, depth);
    }

    private Shown panel(String surface, int x, int y, int width, int height, double layer) {
        double depth = layer * .18;
        if (pack) return stretched(surface, width, height, x, y, width, height, layer);
        // Without a pack: blank vanilla text on an opaque background.
        int color = switch (surface) {
            case "backplate" -> 0xff121214;
            case "tile" -> 0xff1e1e21;
            case "selected", "hover" -> 0xff34343a;
            case "primary", "primaryhover" -> 0xfff4f4f6;
            case "bar" -> 0xff3e3e44;
            case "detail" -> 0xff1a1a1d;
            default -> 0xff28282c;
        };
        float shrink = (float) shrink(depth);
        var data = visual((float) (UNIT * width / (201 * .025)) * shrink, (float) (UNIT * height / .25) * shrink, shrink);
        data.putInt("background", color);
        data.putInt("line_width", 1024);
        store(data, Component.literal(" ".repeat(50)));
        var entity = DisplayEntities.text(level);
        sendEntity(entity, data, point(x + width / 2.0 - width / 402.0, y + height, depth), yaw - 180);
        return new Shown(entity, data);
    }

    private Shown icon(int x, int y, int size, ItemStack stack) {
        double depth = .016 * .18;
        float scale = (float) (size * UNIT * shrink(depth));
        return item(visual(scale, scale, scale * .05f), stack.copyWithCount(1), x, y, depth);
    }

    private Shown item(CompoundTag data, ItemStack stack, double x, double y, double depth) {
        data.store("item", ItemStack.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack);
        data.putString("item_display", "gui");
        var entity = DisplayEntities.item(level);
        sendEntity(entity, data, point(x, y, depth), yaw - 180);
        return new Shown(entity, data);
    }

    private Shown centered(int x, int y, String content, int size, int color, boolean bold) {
        double depth = .03 * .18;
        float scale = (float) (UNIT * size / .25 * shrink(depth));
        var data = visual(scale, scale, scale);
        data.putInt("background", 0);
        data.putInt("line_width", 1024);
        data.putBoolean("see_through", true);
        data.putBoolean("shadow", false);
        store(data, styled(content, color, bold));
        var entity = DisplayEntities.text(level);
        // A text line anchors at its bottom and the capitals sit above its middle.
        sendEntity(entity, data, point(x, y + size * .64, depth), yaw - 180);
        return new Shown(entity, data);
    }

    private Shown left(int x, int y, String content, int size, int color, boolean bold) {
        return centered(x + width(content, size, bold) / 2, y, content, size, color, bold);
    }

    private Shown right(int x, int y, String content, int size, int color, boolean bold) {
        return centered(x - width(content, size, bold) / 2, y, content, size, color, bold);
    }

    private Component styled(String content, int color, boolean bold) {
        return Component.literal(content).withStyle(style -> {
            var colored = style.withColor(color);
            if (!pack) return colored;
            return colored.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("easyeconomy", bold ? "world-bold" : "world")));
        });
    }

    private int width(String text, int size, boolean bold) {
        if (pack) return SHOP.width(text, size, bold);
        return text.codePoints().map(c -> switch (c) {
            case 'i', '.', ':', ',', '!', '|', '\'' -> 2;
            case 'l' -> 3;
            case ' ', 't', 'I', '·' -> 4;
            case 'f', 'k' -> 5;
            default -> 6;
        }).sum() * size / 10;
    }

    private String fit(String text, int max, int size, boolean bold) {
        text = text.replaceAll("[\\p{Cntrl}]", " ");
        if (width(text, size, bold) <= max) return text;
        int end = text.length();
        while (end > 0 && width(text.substring(0, end) + "…", size, bold) > max) end = text.offsetByCodePoints(end, -1);
        return text.substring(0, end).stripTrailing() + "…";
    }

    private void set(Shown shown, String content, int size, int color, boolean bold) {
        var data = shown.data();
        float scale = (float) (UNIT * size / .25 * shrink(.03 * .18));
        data.put(Display.TAG_TRANSFORMATION, visual(scale, scale, scale).get(Display.TAG_TRANSFORMATION));
        store(data, styled(content, color, bold));
        update(shown);
    }

    private void model(Shown shown, String surface, int width, int height) {
        if (!pack) {
            shown.data().putInt("background", switch (surface) {
                case "tile" -> 0xff1e1e21;
                default -> 0xff34343a;
            });
        } else {
            var tile = new ItemStack(Items.PAPER);
            tile.set(DataComponents.ITEM_MODEL, Skin.model(surface, width, height));
            shown.data().store("item", ItemStack.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), tile);
        }
        update(shown);
    }

    private void scale(Shown shown, float factor) {
        var data = shown.data().copy();
        var base = data.read(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC).orElseThrow();
        var grown = new Vector3f(base.scale()).mul(factor, factor, 1);
        data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
                new Transformation(new Vector3f(), new Quaternionf(), grown, new Quaternionf()));
        update(new Shown(shown.entity(), data));
    }

    private void update(Shown shown) {
        shown.entity().load(TagValueInput.create(ProblemReporter.DISCARDING, player.registryAccess(), shown.data()));
        var changes = shown.entity().getEntityData().packDirty();
        if (changes != null && !changes.isEmpty()) {
            packets.add(new ClientboundSetEntityDataPacket(shown.entity().getId(), changes));
        }
    }

    private void store(CompoundTag data, Component text) {
        data.store("text", ComponentSerialization.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), text);
    }

    private static CompoundTag visual(float sx, float sy, float sz) {
        var data = new CompoundTag();
        data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
                new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(sx, sy, sz), new Quaternionf()));
        var light = new CompoundTag();
        light.putInt("block", 15);
        light.putInt("sky", 15);
        data.put(Display.TAG_BRIGHTNESS, light);
        return data;
    }

    // Layers come toward the eye; shrinking them by the same ratio keeps them aligned on screen.
    private static double shrink(double depth) {
        return (DISTANCE - depth) / DISTANCE;
    }

    private Vec3 point(double x, double y, double depth) {
        double shrink = shrink(depth);
        return center.subtract(forward.scale(depth))
                .add(right.scale((x - 520) * UNIT * shrink))
                .add(0, (294 - y) * UNIT * shrink - (center.y - eye.y) * depth / DISTANCE, 0);
    }

    private void sendEntity(Entity entity, CompoundTag tag, Vec3 position, float angle) {
        entity.load(TagValueInput.create(ProblemReporter.DISCARDING, player.registryAccess(), tag));
        int id = entity.getId();
        entities.add(id);
        packets.add(new ClientboundAddEntityPacket(id, entity.getUUID(), position.x, position.y, position.z,
                0, angle, entity.getType(), 0, Vec3.ZERO, angle));
        var changes = entity.getEntityData().getNonDefaultValues();
        if (changes != null && !changes.isEmpty()) packets.add(new ClientboundSetEntityDataPacket(id, changes));
    }

    /** EasyEconomy's pack, used when that mod is installed. Looked up by name so it stays optional. */
    private record Skin(Method loadedCheck, Map<Integer, Integer> regular, Map<Integer, Integer> heavy, Set<String> files) {
        static Skin shop() {
            if (!FabricLoader.getInstance().isModLoaded("easyeconomy")) return null;
            try {
                var type = Class.forName("dev.easyeconomy.gui.world.WorldPack");
                var files = new HashSet<>(lines(type, "/easyeconomy-world-pack.txt"));
                return new Skin(type.getMethod("loaded", ServerPlayer.class),
                        advances(type, "/easyeconomy-world-widths.txt"),
                        advances(type, "/easyeconomy-world-widths-bold.txt"), files);
            } catch (ReflectiveOperationException | IOException | LinkageError | RuntimeException failure) {
                EasyGraves.LOGGER.warn("This EasyEconomy version has no floating-menu pack; graves use the chest menu", failure);
                return null;
            }
        }

        private static List<String> lines(Class<?> owner, String path) throws IOException {
            try (var in = owner.getResourceAsStream(path)) {
                if (in == null) throw new IOException("missing " + path);
                return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).toList();
            }
        }

        private static Map<Integer, Integer> advances(Class<?> owner, String path) throws IOException {
            var result = new HashMap<Integer, Integer>();
            for (var line : lines(owner, path)) {
                var parts = line.split(" ");
                result.put(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
            }
            return result;
        }

        boolean loaded(ServerPlayer player) {
            try {
                return (boolean) loadedCheck.invoke(null, player);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                return false;
            }
        }

        boolean has(String surface, int width, int height) {
            return files.contains("assets/easyeconomy/items/world/" + surface + "_" + width + "x" + height + ".json");
        }

        static Identifier model(String surface, int width, int height) {
            return Identifier.fromNamespaceAndPath("easyeconomy", "world/" + surface + "_" + width + "x" + height);
        }

        int width(String text, int size, boolean bold) {
            var table = bold ? heavy : regular;
            return (int) Math.ceil(text.codePoints().map(c -> table.getOrDefault(c, 600)).sum() * size / 1000.0);
        }
    }
}
