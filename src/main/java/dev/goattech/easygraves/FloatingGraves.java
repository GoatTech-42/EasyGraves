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
    private static final double DISTANCE = 1.52;
    private static final double UNIT = .00245;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final Vec3 origin, eye, center, normal, right;
    private final float yaw;
    private final long expires;
    private final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
    private final List<Integer> entities = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private int hitbox;

    private record Button(int x, int y, int width, int height, Runnable action) {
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
        center = eye.add(normal.scale(DISTANCE)).add(0, .14, 0);
        expires = level.getGameTime() + 1200;
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var scene : List.copyOf(OPEN.values())) if (!scene.valid()) close(scene.player);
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
        if (!still(player) || !nativeJava(player)) return false;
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

    private void pick() {
        if (!valid()) { close(player); return; }
        var from = player.getEyePosition();
        var ray = Vec3.directionFromRotation(player.getXRot(), player.getYRot());
        double direction = ray.dot(normal);
        if (direction < .15) return;
        double distance = center.subtract(from).dot(normal) / direction;
        if (distance < .25 || distance > 3) return;
        var target = from.add(ray.scale(distance));
        if (level.clip(new ClipContext(from, target, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS) return;
        var delta = target.subtract(center);
        double x = delta.dot(right) / UNIT;
        double y = -delta.y / UNIT;
        for (var button : buttons) {
            if (!button.contains(x, y)) continue;
            sound(player);
            button.action().run();
            return;
        }
    }

    static void sound(ServerPlayer player) {
        var position = player.position();
        player.connection.send(new ClientboundSoundPacket(SoundEvents.UI_BUTTON_CLICK, SoundSource.MASTER,
                position.x, position.y, position.z, .45f, 1f, 0));
    }

    private void draw(GraveMenu.Page page) {
        fill(0, 0, 716, 416, 0, 0xf41a1b20);
        label(0, -178, page.title(), .041f, 0xeae9f0);
        label(0, -145, shorten(page.subtitle(), 58), .025f, 0xbec1cb);
        button(330, -174, 40, "×", () -> close(player));
        for (int i = 0; i < page.cells().size(); i++) {
            var cell = page.cells().get(i);
            int x = -255 + (i % 4) * 170, y = -94 + (i / 4) * 84;
            fill(x, y, 156, 72, .012, cell.action() == null ? 0xff24262d : 0xff343640);
            icon(x, y - 10, cell.icon());
            label(x, y + 24, shorten(cell.label(), 25), .023f, 0xeae9f0);
            if (cell.action() != null) buttons.add(new Button(x, y, 156, 72, cell.action()));
        }
        int start = -84 * (page.buttons().size() - 1);
        for (int i = 0; i < page.buttons().size(); i++) {
            var button = page.buttons().get(i);
            button(start + i * 168, 171, 153, button.label(), button.action());
        }
        var proxy = new Interaction(EntityTypes.INTERACTION, level);
        var metadata = new CompoundTag();
        metadata.putFloat("width", 3f);
        metadata.putFloat("height", 3f);
        sendEntity(proxy, metadata, eye.add(0, -1.5, 0), 0);
        hitbox = proxy.getId();
    }

    private void button(int x, int y, int width, String text, Runnable action) {
        fill(x, y, width, 42, .012, 0xff424550);
        label(x, y, text, .026f, 0xf4f3f7);
        buttons.add(new Button(x, y, width, 42, action));
    }

    private static String shorten(String name, int count) {
        var cleaned = name.replaceAll("[\\p{Cntrl}]", " ");
        if (cleaned.codePointCount(0, cleaned.length()) <= count) return cleaned;
        return cleaned.substring(0, cleaned.offsetByCodePoints(0, count - 1)) + "…";
    }

    private void fill(int x, int y, int width, int height, double depth, int color) {
        // Blank vanilla monospace cells make solid rectangles without a resource pack.
        int columns = 30, rows = 10;
        var text = (" ".repeat(columns) + "\n").repeat(rows - 1) + " ".repeat(columns);
        float sx = (float) (UNIT * width / ((columns * 4 + 2) * .025));
        float sy = (float) (UNIT * height / ((rows * 9 + 2) * .025));
        text(x, y + height / 2.0 - 3, depth, sx, sy, Component.literal(text), color);
    }

    private void label(int x, int y, String text, float scale, int color) {
        text(x, y + 5, .028, scale * 4, scale * 4, Component.literal(text).withStyle(s -> s.withColor(color)), 0);
    }

    private void text(double x, double y, double depth, float sx, float sy, Component text, int color) {
        var data = visual(sx, sy, .1f);
        data.store("text", ComponentSerialization.CODEC, player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), text);
        data.putInt("background", color);
        data.putInt("line_width", 1000);
        data.putBoolean("shadow", false);
        sendEntity(new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, level), data, point(x, y, depth), yaw + 180);
    }

    private void icon(int x, int y, ItemStack source) {
        var icon = new ItemStack(source.getItem());
        var data = visual(.125f, .125f, .125f);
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
