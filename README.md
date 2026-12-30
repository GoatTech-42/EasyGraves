![EasyGraves banner](docs/banner.png)

# EasyGraves

Server-side graves for Minecraft 26.1.2, 26.2, 26.3, 26.4 and 26.4.1 on Fabric. When you die, the items that would normally drop and the XP vanilla would drop (7 points per level, at most 100) go into an owner-only grave. Unclaimed items and XP are deleted after 10 minutes, even during logout or a server stop. No client mod is needed. EasyGraves does not send its own resource pack.

## In game

- `/graves` opens your grave list. `/graves classic` always uses a standard chest screen. The floating menus reuse the EasyEconomy resource pack on compatible Java clients. The floating menus were checked with EasyEconomy 2.2.1 on 26.2, 26.4 and 26.4.1. They are not verified on 26.1.2 or 26.3. Standalone servers, Bedrock clients, and Java clients without the loaded pack use the chest screen.
- Right-click a grave marker to see its contents. That screen only shows and recovers that one grave. Sneak and right-click it, or try to break it, to pick up what fits in your inventory. Armor and offhand items return to their original slots if those slots are empty. They go to inventory otherwise. Overflow stays in the grave. Recovery is refused while saving is off (`/save-off`) or after a failed storage write, until the latter is fixed and the server restarted. You have to be within eight blocks in the same dimension to recover anything.
- Dying gives you no item or location hint. Return to where you died to find the skull. Use `/graves` to check your graves.
- `keepInventory` and Curse of Vanishing still use the vanilla rules. A death that would drop no items does not create an XP-only grave.

The marker is a vanilla skull. It never replaces a solid block. Explosions (including with Lithium installed), the wither, the ender dragon, pistons, flowing water or lava and emptied buckets cannot remove it. If no nearby or vertically reachable air block in a loaded chunk can hold the marker, normal death drops apply. If world damage removes the marker, an owner in range can still recover the grave from `/graves` before it expires.

## Install and upgrade

Use Java 25, Fabric Loader 0.20.1 or newer, and Fabric API for your Minecraft version. Choose the EasyGraves jar that exactly matches your version. Stop the server before changing mods. EasyGraves doesn't run beside Universal Graves and does not import its saved graves. Recover existing graves before switching and retain a stopped-server backup with the old mod and world data. EasyGraves does not currently provide a server-wide admin grave list, admin bypass, remote breaking/unlocking, protection removal, or creative-only teleport. The current build is for sandbox testing, not a production migration.

Player data stores EasyGraves format `easygraves_v1` and the Minecraft item data version. Minecraft's built-in world upgrades do not migrate the mod's nested item list. Before changing Minecraft versions or removing item-providing mods, recover all graves or use a separately tested migration and keep a stopped-server backup. This build reads earlier 26.4.1 sandbox data without an item version. Legacy sandbox graves with no recorded deadline retain their contents rather than being deleted on upgrade; new graves always have a ten-minute deadline. Unknown item versions or unreadable grave data are kept intact and locked rather than silently cleared. A successful claim refreshes the vanilla `.dat_old` backup with the same committed state. If a backup refresh fails, the primary claim remains committed and the failure is logged. Only restore player and world data together from a consistent backup.

## Build and test

```sh
./gradlew -PmcTarget=26.4.1 build runServerGameTest
```

Omit `-PmcTarget` for the 26.4.1 default. The Fabric test suite checks item codecs, capacity, stale claims, range, dimension, XP and expiry. It runs actual death and respawn code on a disposable world and checks the marker, stored inventory, another player's denial, XP, encoding failure, repeat deaths, marker serialization and removal, a failed claim save, a fresh load of the committed player save, full-inventory overflow, equipment recovery, and repeat claims. Its report is in `build/gametest-server/<version>/reports/report.xml`. 

Source available under [MITNC-1.0](LICENSE).
