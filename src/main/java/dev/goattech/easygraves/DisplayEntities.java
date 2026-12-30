package dev.goattech.easygraves;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Interaction;

/** Matches the vanilla entity IDs across revisions which move the static constants. */
final class DisplayEntities {
    private DisplayEntities() { }

    private static Entity create(String id, ServerLevel level) {
        return BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(id)).create(level, EntitySpawnReason.COMMAND);
    }

    static Interaction interaction(ServerLevel level) { return (Interaction) create("interaction", level); }
    static Display.TextDisplay text(ServerLevel level) { return (Display.TextDisplay) create("text_display", level); }
    static Display.ItemDisplay item(ServerLevel level) { return (Display.ItemDisplay) create("item_display", level); }
}
