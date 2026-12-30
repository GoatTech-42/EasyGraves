package dev.goattech.easygraves;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import java.nio.file.Files;
import net.minecraft.core.BlockPos;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.util.ProblemReporter;

public final class GravesGameTest {
    private static void move(GameTestHelper t, net.minecraft.server.level.ServerPlayer player, BlockPos pos) {
        player.snapTo(t.absoluteVec(net.minecraft.world.phys.Vec3.atBottomCenterOf(pos)));
    }

    private static net.minecraft.server.level.ServerPlayer addPlayer(GameTestHelper t) {
        var level = t.getLevel();
        var profile = new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "probe-" + java.util.UUID.randomUUID().toString().substring(0, 8));
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(profile, false);
        var player = new net.minecraft.server.level.ServerPlayer(level.getServer(), level, profile, cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }

    @GameTest
    public void ledgerChecks(GameTestHelper t) {
        GraveChecks.run(t.getLevel().registryAccess());
        t.succeed();
    }

    @GameTest
    public void invalidItemLeavesDeathStateUntouched(GameTestHelper t) {
        var player = addPlayer(t);
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        move(t, player, position);
        var malformed = new ItemStack(Items.DIAMOND, 100);
        player.getInventory().setItem(0, malformed);
        player.giveExperiencePoints(23);
        t.assertTrue(!EasyGraves.capture(player), "invalid stack fails preflight (vanilla drops remain in charge)");
        t.assertTrue(player.getInventory().getItem(0) == malformed && GraveData.of(player).book.snapshot().isEmpty(),
                "no grave is installed and malformed item is untouched");
        t.assertTrue(!player.wasExperienceConsumed() && player.totalExperience == 23, "XP is left to vanilla");
        t.assertTrue(t.getLevel().getBlockEntity(t.absolutePos(position)) == null, "no marker installed");
        player.getInventory().setItem(0, ItemStack.EMPTY);
        t.succeed();
    }

    @GameTest
    public void respawnGivesNoItemAndRepeatDeathKeepsBothGraves(GameTestHelper t) {
        var player = addPlayer(t);
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        move(t, player, position);
        player.getInventory().setItem(0, new ItemStack(Items.STICK));
        player.setHealth(0);
        player.die(player.damageSources().genericKill());
        var list = player.level().getServer().getPlayerList();
        var respawned = list.respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, respawned, position);
        t.assertTrue(respawned.getInventory().isEmpty(), "respawn hands out no compass or other item");
        respawned.getInventory().add(new ItemStack(Items.DIAMOND));
        respawned.getInventory().add(new ItemStack(Items.COMPASS));
        respawned.setHealth(0);
        respawned.die(respawned.damageSources().genericKill());
        var graves = GraveData.of(respawned).book.snapshot();
        t.assertTrue(graves.size() == 2, "second death created a new grave");
        t.assertTrue(graves.getFirst().items().stream().anyMatch(stack -> stack.is(Items.COMPASS)), "a player's own compass is retained like any item");
        t.succeed();
    }

    @GameTest
    public void fullInventoryPreservesOverflowAndOccupiedArmor(GameTestHelper t) {
        var dead = addPlayer(t);
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        move(t, dead, position);
        dead.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
        dead.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        dead.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        dead.giveExperiencePoints(50);
        dead.setHealth(0);
        dead.die(dead.damageSources().genericKill());
        var list = dead.level().getServer().getPlayerList();
        var heir = list.respawn(dead, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, heir, position);
        var inventory = heir.getInventory();
        for (int i = 0; i < inventory.getNonEquipmentItems().size(); i++) inventory.setItem(i, new ItemStack(Items.DIRT, 64));
        inventory.setItem(0, new ItemStack(Items.DIAMOND, 62));
        heir.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
        var grave = GraveData.of(heir).book.snapshot().getFirst();
        t.assertTrue(EasyGraves.claim(heir, grave), "partial claim succeeds");
        t.assertTrue(inventory.getItem(0).getCount() == 64, "dedicated server merged only the space available");
        t.assertTrue(heir.getItemBySlot(EquipmentSlot.CHEST).is(Items.LEATHER_CHESTPLATE), "worn gear is never swapped");
        t.assertTrue(heir.getOffhandItem().is(Items.SHIELD), "free original slot restored even while inventory is full");
        var remaining = GraveData.of(heir).book.get(grave.id());
        t.assertTrue(remaining != null && remaining.experience() == 0 && remaining.items().size() == 2
                        && remaining.items().getFirst().is(Items.DIAMOND) && remaining.items().getFirst().getCount() == 5,
                "five overflow diamonds and the blocked chestplate remain, XP already credited");
        t.assertTrue(remaining.wornAt(1) == EquipmentSlot.CHEST, "equipment hint follows the remaining item after partial claim");
        t.assertTrue(GraveMarker.marker(heir.level().getBlockEntity(grave.pos())) != null, "marker remains for partial claim");
        t.assertTrue(!EasyGraves.claim(heir, remaining), "unchanged full inventory cannot consume ledger or XP twice");
        inventory.setItem(1, ItemStack.EMPTY);
        t.assertTrue(EasyGraves.claim(heir, remaining) && inventory.getItem(1).is(Items.DIAMOND), "first free slot recovers only remaining diamonds");
        inventory.setItem(1, ItemStack.EMPTY);
        t.assertTrue(EasyGraves.claim(heir, GraveData.of(heir).book.get(grave.id())) && inventory.getItem(1).is(Items.IRON_CHESTPLATE),
                "blocked armor recovers to inventory after room is made");
        t.assertTrue(heir.getItemBySlot(EquipmentSlot.CHEST).is(Items.LEATHER_CHESTPLATE)
                        && Experience.points(heir.experienceLevel, heir.experienceProgress, heir.getXpNeededForNextLevel()) == 28,
                "equipped gear and exact XP are unchanged after the rest is claimed");
        t.succeed();
    }

    @GameTest
    public void markerSurvivesWitherAndDragon(GameTestHelper t) throws ReflectiveOperationException {
        var level = t.getLevel();
        var pos = t.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        t.assertTrue(GraveMarker.place(level, pos, java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                System.currentTimeMillis() + 60_000), "created an active skull");
        var control = pos.west();

        // Run each boss's own block-breaking step once, over the skull and an ordinary block.
        level.setBlockAndUpdate(control, Blocks.DIRT.defaultBlockState());
        var wither = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .getValue(net.minecraft.resources.Identifier.withDefaultNamespace("wither")).create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        wither.snapTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        var countdown = wither.getClass().getDeclaredField("destroyBlocksTick");
        countdown.setAccessible(true);
        countdown.setInt(wither, 1);
        var step = wither.getClass().getDeclaredMethod("customServerAiStep", net.minecraft.server.level.ServerLevel.class);
        step.setAccessible(true);
        step.invoke(wither, level);
        t.assertTrue(level.isEmptyBlock(control), "the wither really broke blocks");
        t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull survives a wither");

        level.setBlockAndUpdate(control, Blocks.DIRT.defaultBlockState());
        var dragon = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .getValue(net.minecraft.resources.Identifier.withDefaultNamespace("ender_dragon")).create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        var walls = dragon.getClass().getDeclaredMethod("checkWalls", net.minecraft.server.level.ServerLevel.class,
                net.minecraft.world.phys.AABB.class);
        walls.setAccessible(true);
        walls.invoke(dragon, level, new net.minecraft.world.phys.AABB(control).minmax(new net.minecraft.world.phys.AABB(pos)));
        t.assertTrue(level.isEmptyBlock(control), "the dragon really broke blocks");
        t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull survives the dragon");
        level.removeBlock(pos, false);
        t.succeed();
    }

    @GameTest(maxTicks = 90)
    public void markerSurvivesExplosionsPistonsAndFluids(GameTestHelper t) {
        var level = t.getLevel();
        var pos = t.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        t.assertTrue(GraveMarker.place(level, pos, java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                System.currentTimeMillis() + 60_000), "created an active skull");
        var control = pos.west();
        level.setBlockAndUpdate(control, Blocks.DIRT.defaultBlockState());
        level.explode(null, pos.getX() + .5, pos.getY() + 1.5, pos.getZ() + .5, 4f,
                net.minecraft.world.level.Level.ExplosionInteraction.TNT);
        t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull survives an explosion");
        t.assertTrue(level.isEmptyBlock(control), "the explosion really broke blocks");
        for (var bucket : new net.minecraft.world.item.Item[] {Items.WATER_BUCKET, Items.LAVA_BUCKET}) {
            ((net.minecraft.world.item.BucketItem) bucket).emptyContents(null, level, pos, null);
            t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull survives a bucket");
        }
        level.setBlockAndUpdate(pos.west(), Blocks.PISTON.defaultBlockState()
                .setValue(net.minecraft.world.level.block.DirectionalBlock.FACING, net.minecraft.core.Direction.EAST));
        level.setBlockAndUpdate(pos.west(2), Blocks.REDSTONE_BLOCK.defaultBlockState());
        // A source beside the skull, on a floor, spreads sideways into it and the other way.
        for (int z = 1; z <= 2; z++) level.setBlockAndUpdate(pos.north(z).below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.north(), Blocks.WATER.defaultBlockState());
        t.runAfterDelay(60, () -> {
            t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull survives a piston and flowing water");
            t.assertTrue(java.util.stream.Stream.of(pos.north(2), pos.north().east(), pos.north().west())
                    .anyMatch(next -> !level.getFluidState(next).isEmpty()), "the water really flowed");
            level.removeBlock(pos.north(), false);
            level.removeBlock(pos.west(2), false);
            level.removeBlock(pos, false);
            t.succeed();
        });
    }

    @GameTest
    public void skullScreenNeverReachesAnotherGrave(GameTestHelper t) {
        var player = addPlayer(t);
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        var list = player.level().getServer().getPlayerList();
        for (var item : new net.minecraft.world.item.Item[] {Items.STICK, Items.DIAMOND}) {
            move(t, player, position);
            player.getInventory().add(new ItemStack(item));
            player.setHealth(0);
            player.die(player.damageSources().genericKill());
            player = list.respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        }
        move(t, player, position);
        var graves = GraveData.of(player).book.snapshot();
        var other = graves.getFirst();
        var opened = graves.getLast();
        var pos = opened.pos();
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(player, player.level(),
                net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                        net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false));
        t.assertTrue(player.containerMenu != player.inventoryMenu, "the skull opened a screen");
        // Press everything, repeatedly, including on any screen a press opens.
        for (int round = 0; round < 4; round++) {
            for (int slot = 35; slot >= 0 && player.containerMenu != player.inventoryMenu; slot--) {
                player.containerMenu.clicked(slot, 0, ContainerInput.PICKUP, player);
            }
        }
        t.assertTrue(player.getInventory().countItem(Items.DIAMOND) == 0, "no loot came from another grave");
        t.assertTrue(player.getInventory().countItem(Items.STICK) == 1, "this grave's loot was recovered");
        t.assertTrue(GraveData.of(player).book.get(other.id()) != null, "the other grave is untouched");
        t.assertTrue(player.containerMenu == player.inventoryMenu, "the emptied grave's screen closed");
        t.succeed();
    }

    @GameTest
    public void graveItemsCannotBeUsedBeforeRecovery(GameTestHelper t) {
        var player = addPlayer(t);
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        move(t, player, position);
        player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 64));
        player.getInventory().setItem(9, new ItemStack(Items.BREAD, 5));
        player.setHealth(0);
        player.die(player.damageSources().genericKill());
        player = player.level().getServer().getPlayerList().respawn(player, false,
                net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, player, position);
        var grave = GraveData.of(player).book.snapshot().getFirst();
        t.assertTrue(player.getInventory().isEmpty(), "nothing stays with the player, so nothing can be crafted or eaten");
        // Both chest screens: the skull's own, and the one behind /graves classic.
        for (boolean single : new boolean[] {true, false}) {
            GraveMenu.show(player, true, 0, grave.id(), single);
            var menu = player.containerMenu;
            t.assertTrue(menu != player.inventoryMenu, "the grave screen opened");
            t.assertTrue(menu.slots.stream().anyMatch(slot -> slot.getItem().is(Items.OAK_PLANKS)), "planks are on show");
            for (var input : ContainerInput.values()) {
                for (int button = 0; button <= 40; button++) {
                    for (int slot = -1; slot < menu.slots.size(); slot++) {
                        // A plain left click on the bottom row is the real Recover and navigation controls.
                        if (input == ContainerInput.PICKUP && button == 0 && slot >= 27 && slot < 36) continue;
                        menu.clicked(slot == -1 ? -999 : slot, button, input, player);
                    }
                }
            }
            for (int slot = 0; slot < menu.slots.size(); slot++) menu.quickMoveStack(player, slot);
            t.assertTrue(menu.getCarried().isEmpty(), "nothing is picked up onto the cursor");
            player.closeContainer();
            t.assertTrue(player.getInventory().isEmpty(), "no grave item reaches the inventory");
            t.assertTrue(player.inventoryMenu.slots.stream().allMatch(slot -> slot.getItem().isEmpty())
                    && player.inventoryMenu.getCarried().isEmpty(), "crafting grid and cursor stay empty");
            var kept = GraveData.of(player).book.get(grave.id());
            t.assertTrue(kept != null && ItemStack.listMatches(kept.items(), grave.items()), "the grave is unchanged");
        }
        t.succeed();
    }

    @GameTest
    public void claimWritesTheWorldBeforeThePlayer(GameTestHelper t) throws Exception {
        var player = addPlayer(t);
        var level = t.getLevel();
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        var chestPos = t.absolutePos(new BlockPos(3, 1, 3));
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(chestPos);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 5));
        level.getServer().saveEverything(true, true, true);
        // Take the diamonds, die with them and claim, without any autosave in between.
        move(t, player, position);
        player.getInventory().add(chest.removeItemNoUpdate(0));
        chest.setChanged();
        player.setHealth(0);
        player.die(player.damageSources().genericKill());
        player = level.getServer().getPlayerList().respawn(player, false,
                net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, player, position);
        t.assertTrue(EasyGraves.claim(player, GraveData.of(player).book.snapshot().getFirst()), "claimed");
        var saved = level.getChunkSource().chunkMap.read(net.minecraft.world.level.ChunkPos.containing(chestPos))
                .get().orElseThrow();
        var entry = saved.getListOrEmpty("block_entities").stream()
                .map(tag -> (net.minecraft.nbt.CompoundTag) tag)
                .filter(tag -> tag.getIntOr("x", 0) == chestPos.getX() && tag.getIntOr("z", 0) == chestPos.getZ()
                        && tag.getIntOr("y", 0) == chestPos.getY())
                .findFirst().orElseThrow();
        t.assertTrue(entry.getListOrEmpty("Items").isEmpty(), "the chest on disk no longer holds the claimed diamonds");
        level.removeBlock(chestPos, false);
        t.succeed();
    }

    @GameTest
    public void claimRefusedWhileSavingIsOff(GameTestHelper t) throws Exception {
        var player = addPlayer(t);
        var server = t.getLevel().getServer();
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        move(t, player, position);
        player.getInventory().add(new ItemStack(Items.DIAMOND, 3));
        player.setHealth(0);
        player.die(player.damageSources().genericKill());
        player = server.getPlayerList().respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, player, position);
        var grave = GraveData.of(player).book.snapshot().getFirst();
        server.getPlayerList().saveAll();
        var file = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
        var before = Files.readAllBytes(file);
        // What an admin runs before copying the world.
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "save-off");
        try {
            t.assertTrue(t.getLevel().noSave(), "save-off took effect");
            t.assertTrue(!EasyGraves.claim(player, grave), "no claim while saving is off");
            t.assertTrue(player.getInventory().isEmpty() && GraveData.of(player).book.get(grave.id()) != null,
                    "items stay in the grave");
            t.assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(file)), "nothing was written");
        } finally {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "save-on");
        }
        t.assertTrue(EasyGraves.claim(player, grave), "claims work again after save-on, without a restart");
        t.succeed();
    }

    @GameTest
    public void markerExpiresWithoutDrops(GameTestHelper t) {
        var level = t.getLevel();
        var pos = t.absolutePos(new BlockPos(0, 1, 0));
        long deadline = System.currentTimeMillis() + 15_000;
        t.assertTrue(GraveMarker.place(level, pos, java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), deadline),
                "created an active skull");
        GraveMarker.expireMarkers(deadline - 1);
        t.assertTrue(level.getBlockState(pos).is(Blocks.SKELETON_SKULL), "skull remains before its deadline");
        GraveMarker.expireMarkers(deadline);
        t.assertTrue(level.isEmptyBlock(pos), "expired marker disappears");
        var box = new net.minecraft.world.phys.AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1).inflate(1);
        t.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box).isEmpty()
                && level.getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class, box).isEmpty(),
                "expiry does not drop any items or XP");
        t.succeed();
    }

    @GameTest
    public void pvpGraveRewardMatchesActualVanillaOrbs(GameTestHelper t) {
        var level = t.getLevel();
        var vanillaPos = new BlockPos(0, 1, 0);
        var gravePos = new BlockPos(6, 1, 0);
        var killer = addPlayer(t);
        var plain = addPlayer(t);
        var buried = addPlayer(t);
        move(t, killer, new BlockPos(3, 1, 0));
        move(t, plain, vanillaPos);
        move(t, buried, gravePos);
        plain.giveExperienceLevels(16);
        buried.giveExperienceLevels(16);
        var vanillaHit = plain.damageSources().playerAttack(killer);
        var graveHit = buried.damageSources().playerAttack(killer);
        buried.getInventory().setItem(0, new ItemStack(Items.STICK));
        plain.setHealth(0);
        plain.die(vanillaHit);
        buried.setHealth(0);
        buried.die(graveHit);
        var vanillaBox = net.minecraft.world.phys.AABB.ofSize(plain.position(), 3, 3, 3);
        var graveBox = net.minecraft.world.phys.AABB.ofSize(buried.position(), 3, 3, 3);
        int vanillaPoints = level.getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class, vanillaBox).stream()
                .mapToInt(orb -> {
                    var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                    orb.saveWithoutId(out);
                    return orb.getValue() * out.buildResult().getIntOr("Count", 1);
                }).sum();
        var grave = GraveData.of(buried).book.snapshot().getFirst();
        t.assertTrue(vanillaPoints == 100 && grave.experience() == vanillaPoints, "same player-caused vanilla death reward, including cap");
        t.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class, graveBox).isEmpty(), "no second XP payment in orbs");
        t.succeed();
    }

    @GameTest
    public void deathTransfersItemsXpAndMarker(GameTestHelper t) throws Exception {
        var position = new BlockPos(0, 1, 0);
        t.setBlock(position.below(), Blocks.STONE);
        var dead = addPlayer(t);
        dead.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        t.getLevel().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY, false, t.getLevel().getServer());
        move(t, dead, position);
        dead.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 7));
        dead.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        dead.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        dead.giveExperiencePoints(50);
        dead.setHealth(0);
        dead.die(dead.damageSources().genericKill());
        var book = GraveData.of(dead).book;
        t.assertTrue(book.snapshot().size() == 1, "death routed into exactly one grave");
        var grave = book.snapshot().getFirst();
        t.assertTrue(grave.experience() == 28, "vanilla death reward is 28 points, not the 50-point balance");
        t.assertTrue(dead.wasExperienceConsumed(), "no second XP payment from drops");
        t.assertTrue(dead.getInventory().isEmpty(), "inventory and armor moved");
        var marker = t.getLevel().getBlockEntity(grave.pos());
        t.assertTrue(marker instanceof GraveMarker.MarkedSkull s && s.easygraves$marker().grave().equals(grave.id()), "marker points to the captured grave");
        var level = t.getLevel();
        var state = level.getBlockState(grave.pos());
        var liveChunk = level.getChunk(grave.pos());
        var chunk = SerializableChunkData.copyOf(level, liveChunk);
        boolean reloaded = chunk.blockEntities().stream().filter(tag -> grave.pos().equals(
                BlockEntity.getPosFromTag(liveChunk.getPos(), tag))).anyMatch(tag -> {
            var restored = BlockEntity.loadStatic(grave.pos(), state, tag, level.registryAccess());
            return restored instanceof GraveMarker.MarkedSkull s && s.easygraves$marker() != null
                    && s.easygraves$marker().grave().equals(grave.id())
                    && s.easygraves$marker().expiresAt() == grave.expiresAt();
        });
        t.assertTrue(reloaded, "vanilla chunk serialization and skull loading preserve grave ID");
        t.assertTrue(net.minecraft.world.level.block.Block.getDrops(state, level, grave.pos(), marker, null, ItemStack.EMPTY).isEmpty(),
                "marked skull generates no vanilla loot");
        t.assertTrue(!net.minecraft.world.level.block.Block.getDrops(state, level, grave.pos(), null, null, ItemStack.EMPTY).isEmpty(),
                "ordinary skull still generates vanilla loot");
        t.assertTrue(level.destroyBlock(grave.pos(), true), "a non-player removal path can remove the marker");
        var outsider = addPlayer(t);
        move(t, outsider, position);
        t.assertTrue(!EasyGraves.claim(outsider, grave), "another player cannot open this owner record");
        var heir = t.getLevel().getServer().getPlayerList().respawn(dead, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        move(t, heir, position);
        t.assertTrue(GraveData.of(heir).book.get(grave.id()) != null, "real vanilla restore call preserves the book");
        var save = t.getLevel().getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(heir.getStringUUID() + ".dat");
        var preFixture = save.resolveSibling(save.getFileName() + ".fixture");
        if (Files.exists(save)) Files.move(save, preFixture);
        Files.createDirectory(save);
        var blockRename = Files.createFile(save.resolve("block-replacement"));
        // The world save before a claim would rotate that fixture into .dat_old, so block the rotation too.
        var rotation = save.resolveSibling(heir.getStringUUID() + ".dat_old");
        Files.deleteIfExists(rotation);
        Files.createDirectory(rotation);
        var blockBackup = Files.createFile(rotation.resolve("block-replacement"));
        try {
            int oldScore = heir.getScore();
            t.assertTrue(!EasyGraves.claim(heir, grave), "a failed atomic replacement does not report a claim");
            t.assertTrue(heir.getInventory().countItem(Items.DIAMOND) == 0 && heir.totalExperience == 0 && heir.getScore() == oldScore
                            && heir.getItemBySlot(EquipmentSlot.CHEST).isEmpty() && heir.getOffhandItem().isEmpty(),
                    "failed commit restores items, XP and score");
            t.assertTrue(GraveData.of(heir).book.get(grave.id()).experience() == 28, "failed commit restores the grave");
        } finally {
            Files.delete(blockRename);
            Files.delete(save);
            Files.delete(blockBackup);
            Files.delete(rotation);
            if (Files.exists(preFixture)) Files.move(preFixture, save);
        }
        t.assertTrue(!EasyGraves.claim(heir, grave), "claims stay off after a failed save, even once the file is writable");
        t.assertTrue(heir.getInventory().countItem(Items.DIAMOND) == 0, "nothing was handed out");
        StorageGuard.reset(); // a server restart
        // Use the same menu path as /graves classic after a removed marker.
        // No EasyEconomy pack is installed in this fixture: the default is the vanilla chest.
        GraveMenu.show(heir, false, 0, null);
        t.assertTrue(heir.containerMenu instanceof net.minecraft.world.inventory.ChestMenu, "standalone defaults to chest");
        var row = heir.containerMenu.getSlot(10).getItem().getHoverName().getString();
        t.assertTrue(row.contains("Deleted in ") && !row.contains(","), "list shows time, not coordinates");
        heir.containerMenu.clicked(10, 0, ContainerInput.PICKUP, heir);
        heir.containerMenu.clicked(28, 0, ContainerInput.PICKUP, heir);
        t.assertTrue(!EasyGraves.claim(heir, grave), "claim cannot pay twice");
        t.assertTrue(heir.getInventory().countItem(Items.DIAMOND) == 7, "exact item count returned");
        t.assertTrue(heir.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "original armor slot restored");
        t.assertTrue(heir.getOffhandItem().is(Items.SHIELD), "original offhand restored");
        t.assertTrue(Experience.points(heir.experienceLevel, heir.experienceProgress, heir.getXpNeededForNextLevel()) == 28, "exact XP returned");
        var nbt = t.getLevel().getServer().getPlayerList().loadPlayerData(new NameAndId(heir.getGameProfile())).orElseThrow();
        var loaderProfile = new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "reload-fixture");
        var fresh = new net.minecraft.server.level.ServerPlayer(level.getServer(), level, loaderProfile, heir.clientInformation());
        fresh.load(TagValueInput.create(ProblemReporter.DISCARDING, fresh.registryAccess(), nbt));
        t.assertTrue(fresh.getInventory().countItem(Items.DIAMOND) == 7
                        && fresh.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE) && fresh.getOffhandItem().is(Items.SHIELD),
                "fresh player loads exact items from committed save, without a logout save");
        t.assertTrue(Experience.points(fresh.experienceLevel, fresh.experienceProgress, fresh.getXpNeededForNextLevel()) == 28,
                "fresh player loads exact XP");
        var backup = NbtIo.readCompressed(save.resolveSibling(save.getFileName() + "_old"), NbtAccounter.unlimitedHeap());
        t.assertTrue(backup.equals(nbt), "backup snapshot matches the committed claim");
        var restored = new GraveData();
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, heir.registryAccess(), nbt));
        t.assertTrue(restored.book.get(grave.id()) == null, "no claimable grave in the durable save");
        t.succeed();
    }
}
