package dev.goattech.easygraves;

import com.mojang.math.Transformation;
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
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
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
    // Match EasyEconomy's charcoal palette and angular panel scale without its pack.
    private static final double DISTANCE = 1.45;
    private static final double UNIT = .00226;
    private static final int BACK = 0xf9121214, TILE = 0xff1e1e21, BUTTON = 0xff28282c;
    private static final int WHITE = 0xf4f4f6, MUTED = 0xaaaaaf, SELECTED = 0xff3e3e44, PRIMARY = 0xfff4f4f6;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final Vec3 origin, eye, center, normal, right;
    private final float yaw;
    private final long expires;
    private final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
    private final List<Integer> entities = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private int hitbox;
    private Button hovered;

    private record Surface(Display.TextDisplay entity, CompoundTag metadata, int color) { }

    private record Button(int x, int y, int width, int height, Surface surface, Runnable action) {
        boolean contains(double xx, double yy) {
            return Math.abs(x - xx) < width / 2.0 && Math.abs(y - yy) < height / 2.0;
        }
    }

    private FloatingGraves(ServerPlayer player) {
        this.player = player;
        level = player.level();
        origin = player.position();
        eye = player.getEyePosition();
        yaw = player.getYRot();
        normal = Vec3.directionFromRotation(0, yaw);
        right = normal.cross(new Vec3(0, 1, 0));
        double viewHeight = -Math.tan(Math.toRadians(player.getXRot())) * DISTANCE;
        center = eye.add(normal.scale(DISTANCE)).add(0, .14 + Math.clamp(viewHeight, -1.12, 1.12), 0);
        expires = level.getGameTime() + 1200;
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var scene : List.copyOf(OPEN.values())) {
                if (!scene.valid()) close(scene.player);
                else scene.updateHover();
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

    static boolean open(ServerPlayer player, GraveMenu.Page screen) {
        if (!still(player) || Math.abs(player.getXRot()) > 55 || !nativeJava(player)) return false;
        var scene = new FloatingGraves(player);
        if (player.level().clip(new ClipContext(scene.eye, scene.center, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS) return false;
        try {
            scene.draw(screen);
            player.connection.send(new ClientboundBundlePacket(List.copyOf(scene.packets)));
            OPEN.put(player, scene);
            player.sendOverlayMessage(Component.literal("Aim and click. Sneak to close."));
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
        double direction = ray.dot(normal);
        if (direction < .15) return null;
        double distance = center.subtract(from).dot(normal) / direction;
        if (distance < .25 || distance > 3) return null;
        var target = from.add(ray.scale(distance));
        var delta = target.subtract(center);
        double x = delta.dot(right) / UNIT;
        double y = -delta.y / UNIT;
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

    private void updateHover() {
        var current = aimedButton();
        if (hovered == current) return;
        if (hovered != null) update(hovered.surface(), hovered.surface().color());
        hovered = current;
        if (current != null) update(current.surface(), current.surface().color() == PRIMARY ? 0xffccccd0 : SELECTED);
    }

    private void update(Surface surface, int color) {
        var metadata = surface.metadata().copy();
        metadata.putInt("background", color);
        surface.entity().load(TagValueInput.create(ProblemReporter.DISCARDING, player.registryAccess(), metadata));
        var changes = surface.entity().getEntityData().packDirty();
        if (changes != null && !changes.isEmpty()) {
            player.connection.send(new ClientboundSetEntityDataPacket(surface.entity().getId(), changes));
        }
    }

    static void sound(ServerPlayer player) {
        var position = player.position();
        player.connection.send(new ClientboundSoundPacket(SoundEvents.UI_BUTTON_CLICK, SoundSource.MASTER,
                position.x, position.y, position.z, .45f, 1f, 0));
    }

    private void draw(GraveMenu.Page page) {
        boolean list = page.title().equals("Your graves");
        int count = page.cells().size();
        int columns = Math.min(list ? 3 : 4, Math.max(1, count));
        int rows = Math.max(1, (count + columns - 1) / columns);
        int width = columns < 3 ? 716 : 1040;
        int tileHeight = list ? 112 : 108;
        int above = 105, below = page.buttons().isEmpty() ? 32 : 87;
        int height = above + rows * tileHeight + (rows - 1) * 10 + below;
        int top = -height / 2, bottom = height / 2;
        fill(0, 0, width, height, 0, BACK);
        label(0, top + 38, page.title(), 33, WHITE, width - 160);
        label(0, top + 71, page.subtitle(), 21, MUTED, width - 90);
        button(width / 2 - 49, top + 38, 53, "×", false, () -> close(player));
        int tile = (width - 64 - (columns - 1) * 12) / columns;
        if (count == 0) {
            int y = top + above + tileHeight / 2;
            fill(0, y, width - 64, tileHeight, .012, TILE);
            label(0, y, "Lost items appear here.", 21, WHITE, width - 112);
        }
        for (int i = 0; i < count; i++) {
            var cell = page.cells().get(i);
            int rowCount = Math.min(columns, count - (i / columns) * columns);
            int x = (2 * (i % columns) - rowCount + 1) * (tile + 12) / 2;
            int y = top + above + tileHeight / 2 + (i / columns) * (tileHeight + 10);
            var surface = fill(x, y, tile, tileHeight, .012, TILE);
            int separator = list ? cell.label().lastIndexOf("  ") : -1;
            if (separator > 0) {
                icon(x, y - 26, cell.icon());
                label(x, y + 7, cell.label().substring(0, separator), 19, MUTED, tile - 20);
                var coordinates = cell.label().substring(separator + 2);
                int size = Math.clamp((int) ((tile - 26) / Math.max(1, coordinates.length()) / .72), 12, 20);
                label(x, y + 34, coordinates, size, WHITE, tile - 20);
            } else {
                icon(x, y - 18, cell.icon());
                label(x, y + 26, cell.label(), 21, WHITE, tile - 20);
            }
            if (cell.action() != null) buttons.add(new Button(x, y, tile, tileHeight, surface, cell.action()));
        }
        int buttonWidth = Math.min(248, (width - 54) / Math.max(1, page.buttons().size()) - 12);
        for (int i = 0; i < page.buttons().size(); i++) {
            var action = page.buttons().get(i);
            button((2 * i - page.buttons().size() + 1) * (buttonWidth + 12) / 2,
                    bottom - 44, buttonWidth, action.label(), action.label().equals("Recover items"), action.action());
        }
        var proxy = new Interaction(EntityTypes.INTERACTION, level);
        var metadata = new CompoundTag();
        metadata.putFloat("width", 3f);
        metadata.putFloat("height", 3f);
        sendEntity(proxy, metadata, eye.add(0, -1.5, 0), 0);
        hitbox = proxy.getId();
    }

    private void button(int x, int y, int width, String text, boolean primary, Runnable action) {
        var surface = fill(x, y, width, 47, .012, primary ? PRIMARY : BUTTON);
        int size = Math.clamp((int) ((width - 18) / (text.codePointCount(0, text.length()) * .9)), 14, 22);
        label(x, y, text, size, primary ? 0x151517 : WHITE, width - 13);
        buttons.add(new Button(x, y, width, 47, surface, action));
    }

    private static String shorten(String name, int count) {
        var cleaned = name.replaceAll("[\\p{Cntrl}]", " ");
        if (cleaned.codePointCount(0, cleaned.length()) <= count) return cleaned;
        return cleaned.substring(0, cleaned.offsetByCodePoints(0, count - 1)) + "…";
    }

    private Surface fill(int x, int y, int width, int height, double depth, int color) {
        // Blank vanilla text on an opaque background doesn't require a client pack.
        int columns = 30, rows = 10;
        var text = (" ".repeat(columns) + "\n").repeat(rows - 1) + " ".repeat(columns);
        float sx = (float) (UNIT * width / ((columns * 4 + 2) * .025));
        float sy = (float) (UNIT * height / ((rows * 9 + 2) * .025));
        return text(x, y + height / 2.0 - 3, depth, sx, sy, Component.literal(text), color);
    }

    private void label(int x, int y, String content, int height, int color, int width) {
        int max = Math.max(1, (int) (width / (height * .9)));
        var message = Component.literal(shorten(content, max)).withStyle(s -> s.withColor(color));
        float scale = (float) (UNIT * height / .20);
        text(x, y + height * .57, .028, scale, scale, message, 0);
    }

    private Surface text(double x, double y, double depth, float sx, float sy, Component text, int color) {
        var data = visual(sx, sy, .1f);
        data.store("text", ComponentSerialization.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), text);
        data.putInt("background", color);
        data.putInt("line_width", 1000);
        data.putBoolean("shadow", false);
        var entity = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, level);
        sendEntity(entity, data, point(x, y, depth), yaw + 180);
        return new Surface(entity, data, color);
    }

    private void icon(int x, int y, ItemStack source) {
        var icon = new ItemStack(source.getItem());
        var data = visual(.112f, .112f, .112f);
        data.store("item", ItemStack.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), icon);
        data.putString("item_display", "gui");
        sendEntity(new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, level), data, point(x, y, .043), yaw + 180);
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

    private Vec3 point(double x, double y, double depth) {
        return center.add(right.scale(x * UNIT)).add(0, -y * UNIT, 0).subtract(normal.scale(depth));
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
}
