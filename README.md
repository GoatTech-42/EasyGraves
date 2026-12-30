# EasyGraves

Server-side graves for Minecraft 26.4.1 on Fabric. When you die, the items that would normally drop and all your recoverable XP go into an owner-only grave. Graves don't expire. No client mod or custom resource pack is needed.

## In game

- `/graves` opens your grave list. `/graves classic` always uses a standard chest screen. Bedrock players connected through Geyser/Floodgate get the chest screen by default.
- Right-click a grave marker to see its contents. Sneak and right-click it, or try to break it, to pick up what fits in your inventory. Armor and offhand items return to their original slots if those slots are empty. They go to inventory otherwise. Overflow stays in the grave. You have to be within eight blocks in the same dimension to recover anything.
- The grave compass points at your most recent grave. Use it to open the list. You can still use `/graves` if you lose the compass or the marker.
- `keepInventory` and Curse of Vanishing still use the vanilla rules. A death that would drop no items does not create an XP-only grave.

The marker is a vanilla skull. It never replaces a solid block. If no suitable loaded air block is available, use the listed coordinates instead. Removing a marker through world damage doesn't delete its items.

## Install and upgrade

Use Fabric Loader 0.20.1 or newer, Fabric API for 26.4.1 and Java 25. Stop the server before changing mods. EasyGraves doesn't run beside Universal Graves and does not import its saved graves. Recover existing graves before switching and retain a stopped-server backup with the old mod and world data. EasyGraves does not currently provide a server-wide admin grave list, admin bypass, remote breaking/unlocking, protection removal, or creative-only teleport. The current build is for sandbox testing, not a production migration.

Player data stores EasyGraves format `easygraves_v1` and the Minecraft item data version. Minecraft's built-in world upgrades do not migrate the mod's nested item list. Before changing Minecraft versions or removing item-providing mods, recover all graves or use a separately tested migration and keep a stopped-server backup. The first 26.4.1 sandbox build wrote the same format without the item version; this build reads it. Unknown item versions or unreadable grave data are kept intact and locked rather than silently cleared. A successful claim refreshes the vanilla `.dat_old` backup with the same committed state. If a backup refresh fails, the primary claim remains committed and the failure is logged. Only restore player and world data together from a consistent backup.

## Build and test

```sh
./gradlew build
./gradlew runServerGameTest
```

`build` compiles the mod and checks item codecs, capacity, stale claims, range, dimension and XP. The Fabric GameTest runs actual death and respawn code on a disposable world and checks the marker, stored inventory, another player's denial, XP, encoding failure, repeat deaths, marker serialization and removal, a failed claim save, a fresh load of the committed player save, full-inventory overflow, equipment recovery, and repeat claims. Its report is in `build/gametest-server/reports/report.xml`. The standard Java client menu and Bedrock fallback still need real-client checks before deployment.

Source available under [MITNC-1.0](LICENSE).
