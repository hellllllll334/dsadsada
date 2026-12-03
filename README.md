# Sky Builder: Meteor auto-builder addon (MC 1.21.11)

The **auto-builder** module (in the "Sky Builder" category) does the following:
1. Reads a Litematica `.litematic` file and works out which blocks are still missing.
2. Takes off with an elytra and flies to the lowest missing layer, then the nearest block on it.
3. Hovers above that spot and places every missing block in reach, matching the rotation of stairs, logs, slabs, skulls and similar blocks.
4. When a block runs out, it places a shulker that has it, takes stacks out, mines the shulker and picks it back up, all in the air.
5. Moves on until the build is finished, then turns itself off.

## Build the jar
1. Clone https://github.com/MeteorDevelopment/meteor-addon-template on the 1.21.11 branch.
2. Replace its `src/` folder with this one. Copy this `build.gradle`, or keep the template's and just make sure it depends on Meteor.
3. Use the template's `gradle.properties` version numbers for 1.21.11, then change `archives_base_name` / `maven_group` as you like.
4. Run `gradlew build`. The jar ends up in `build/libs/`. Put it in `mods/` next to Meteor.

## Use
1. Put your schematic in `.minecraft/schematics/` (Litematica's normal folder).
2. In the module settings, set **schematic** to the file name.
3. Stand on the Litematica placement origin and run `.sb origin`, or type the origin into **origin**.
4. Wear an elytra, carry shulkers of materials and a pickaxe, then enable **auto-builder**.

5. Look at the chest your shulkers are in and run `.sb chest`. A double chest, barrel or ender chest also works.

When the bot runs out of a block, it first checks the shulkers it's carrying. If none have the block, it flies to the supply chest, hovers above it and opens it. It puts empty shulkers back, takes up to `shulkers-per-trip` shulkers holding what's still needed (and any loose stacks), then flies back and keeps building. Keep the block above the chest clear so it can open.

### Movement modes (`movement-mode`)
- **Elytra** (default): flies with an elytra and hovers over each spot.
- **Walk**: walks on the ground or on top of the build. It finds a standable block within reach of each missing block, jumps up 1-block steps and sneaks near edges so it doesn't fall off. It walks in straight lines with no pathfinding, so it skips spots it can't reach within 30 s. Best for flat builds like map art on a platform.
- **Hover**: flies without an elytra using velocity control, with gravity cancelled, like Meteor's Flight. It's the easiest to control, but anticheat is the most likely to notice it.

### XP bottles and apples
- **Auto-mend:** if your elytra has Mending and drops under 40%, it hovers over the build and throws XP bottles straight down until the elytra is back to 95%.
- **Auto-eat:** at 14 hunger or lower, it eats apples mid-air until it's back to 18. Normal apples go first, then golden apples. Enchanted golden apples are never eaten.
- **Restocking:** every chest visit tops you up to 128 XP bottles and 32 apples. If you run out completely, it flies to the chest just for those.
- All of these numbers are in the **Supplies** settings.

Commands: `.sb origin`, `.sb chest`, `.sb load <file>`, `.sb materials`

### Using your printer addon instead
Set **printer-mode** to `External` and **external-printer** to the printer module's name as shown in the GUI. Sky Builder will then fly, hover and refill, and turn that printer on while hovering. Load the same schematic at the same origin in Litematica so the printer sees it.

## Notes and limits
- Litematica placements that are rotated or mirrored aren't supported. Place the schematic unrotated.
- Double slabs, doors, beds and redstone dust are best-effort.
- Turn **rotate** off if you want more than 1 block per tick (`blocks-per-tick`).
- If 6b6t rubberbands you, lower **speed** or switch **flight-mode** to `MeteorElytraFly` for long trips.
- Keep at least 1 empty inventory slot. **reserve-slots** keeps one free so the shulker can be picked back up.
