package com.sky.builder.modules;

import com.sky.builder.SkyBuilderAddon;
import com.sky.builder.schematic.Schematic;
import com.sky.builder.util.LitematicaBridge;
import com.sky.builder.util.PlacementSolver;
import com.sky.builder.util.ShulkerUtils;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IVec3d;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.movement.elytrafly.ElytraFly;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.EnderChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class AutoBuilder extends Module {
    public enum PrinterMode { BuiltIn, External }
    public enum FlightMode { Control, MeteorElytraFly }
    public enum MoveMode { Elytra, Walk, Hover }
    private enum State { Takeoff, Travel, Build, RefillPlace, RefillOpen, RefillTake, RefillBreak, RefillPickup, ChestTravel, ChestOpen, ChestLoot, Eat, Mend }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgFlight = settings.createGroup("Flight");
    private final SettingGroup sgPlace = settings.createGroup("Placing");
    private final SettingGroup sgRefill = settings.createGroup("Refill");
    private final SettingGroup sgSupplies = settings.createGroup("Supplies");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // ---------------- General ----------------
    private final Setting<Boolean> useLitematica = sgGeneral.add(new BoolSetting.Builder()
        .name("use-litematica-placement")
        .description("Build whatever placement is selected in Litematica (file + origin). Falls back to the settings below.")
        .defaultValue(true)
        .build());

    private final Setting<String> schematicFile = sgGeneral.add(new StringSetting.Builder()
        .name("schematic")
        .description("File name of the .litematic (looks in .minecraft/schematics, then meteor-client/schematics). Absolute paths work too.")
        .defaultValue("build.litematic")
        .build());

    private final Setting<BlockPos> origin = sgGeneral.add(new BlockPosSetting.Builder()
        .name("origin")
        .description("Litematica placement origin. Use .skybuilder origin to set it to where you stand.")
        .defaultValue(BlockPos.ORIGIN)
        .build());

    private final Setting<PrinterMode> printerMode = sgGeneral.add(new EnumSetting.Builder<PrinterMode>()
        .name("printer-mode")
        .description("BuiltIn = this module places blocks. External = toggles another printer module (e.g. your printer addon) while hovering.")
        .defaultValue(PrinterMode.BuiltIn)
        .build());

    private final Setting<String> externalPrinter = sgGeneral.add(new StringSetting.Builder()
        .name("external-printer")
        .description("Name of the external printer module, exactly as shown in the Meteor GUI (e.g. printer).")
        .defaultValue("printer")
        .visible(() -> printerMode.get() == PrinterMode.External)
        .build());

    private final Setting<Integer> scanPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("scan-blocks-per-tick")
        .description("How many schematic blocks to re-check each tick. Lower = more FPS on huge builds.")
        .defaultValue(8000).min(500).sliderRange(500, 50000)
        .build());

    private final Setting<Boolean> sortByInventory = sgGeneral.add(new BoolSetting.Builder()
        .name("sort-by-inventory")
        .description("Build blocks you're carrying first (loose, then in your shulkers) before ones that need the supply chest.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> strictOrientation = sgGeneral.add(new BoolSetting.Builder()
        .name("strict-orientation")
        .description("Count a block as wrong if its rotation differs from the schematic.")
        .defaultValue(false)
        .build());

    private final Setting<Boolean> breakWrong = sgGeneral.add(new BoolSetting.Builder()
        .name("break-wrong-blocks")
        .description("Mine blocks that don't match the schematic.")
        .defaultValue(false)
        .build());

    // ---------------- Flight ----------------
    private final Setting<MoveMode> moveMode = sgFlight.add(new EnumSetting.Builder<MoveMode>()
        .name("movement-mode")
        .description("Elytra = fly and hover with an elytra. Walk = walk on the ground/build. Hover = fly without an elytra (velocity flight).")
        .defaultValue(MoveMode.Elytra)
        .build());

    private final Setting<FlightMode> flightMode = sgFlight.add(new EnumSetting.Builder<FlightMode>()
        .name("flight-mode")
        .description("Control = built-in elytra control flight. MeteorElytraFly = steer Meteor's ElytraFly for long trips, Control for hovering.")
        .defaultValue(FlightMode.Control)
        .visible(() -> moveMode.get() == MoveMode.Elytra)
        .build());

    private final Setting<Double> speed = sgFlight.add(new DoubleSetting.Builder()
        .name("speed")
        .description("Control flight speed in blocks per second.")
        .defaultValue(20).min(1).sliderMax(60)
        .visible(() -> moveMode.get() != MoveMode.Walk)
        .build());

    private final Setting<Integer> hoverHeight = sgFlight.add(new IntSetting.Builder()
        .name("hover-height")
        .description("How many blocks above the target block to hover while building.")
        .defaultValue(3).min(1).sliderMax(5)
        .visible(() -> moveMode.get() != MoveMode.Walk)
        .build());

    private final Setting<Integer> cruiseHeight = sgFlight.add(new IntSetting.Builder()
        .name("cruise-height")
        .description("Blocks above the top of the schematic to fly at when travelling far.")
        .defaultValue(4).min(0).sliderMax(30)
        .visible(() -> moveMode.get() != MoveMode.Walk)
        .build());

    private final Setting<Integer> elytraWarn = sgFlight.add(new IntSetting.Builder()
        .name("elytra-durability-stop")
        .description("Turn off when elytra durability drops below this.")
        .defaultValue(15).min(0).sliderMax(100)
        .visible(() -> moveMode.get() == MoveMode.Elytra)
        .build());

    // ---------------- Placing ----------------
    private final Setting<Double> range = sgPlace.add(new DoubleSetting.Builder()
        .name("range")
        .description("Place reach.")
        .defaultValue(4.5).min(1).sliderMax(6)
        .build());

    private final Setting<Integer> blocksPerTick = sgPlace.add(new IntSetting.Builder()
        .name("blocks-per-tick")
        .description("Max blocks per tick (only above 1 when rotate is off).")
        .defaultValue(2).min(1).sliderMax(8)
        .build());

    private final Setting<Integer> placeDelay = sgPlace.add(new IntSetting.Builder()
        .name("place-delay")
        .description("Ticks between placements.")
        .defaultValue(0).min(0).sliderMax(10)
        .build());

    private final Setting<Boolean> rotate = sgPlace.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Rotate server-side towards placed blocks.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> orientation = sgPlace.add(new BoolSetting.Builder()
        .name("match-orientation")
        .description("Rotate so stairs/logs/slabs/skulls etc. face the right way.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> airPlace = sgPlace.add(new BoolSetting.Builder()
        .name("air-place")
        .description("Place blocks with nothing next to them.")
        .defaultValue(false)
        .build());

    private final Setting<Integer> swapSlot = sgPlace.add(new IntSetting.Builder()
        .name("swap-slot")
        .description("Hotbar slot (1-9) used for blocks/shulkers pulled from the inventory.")
        .defaultValue(9).range(1, 9).sliderRange(1, 9)
        .build());

    // ---------------- Refill ----------------
    private final Setting<Boolean> refill = sgRefill.add(new BoolSetting.Builder()
        .name("refill-from-shulkers")
        .description("Place, loot and re-mine shulkers from your inventory when out of a block.")
        .defaultValue(true)
        .build());

    private final Setting<Integer> reserveSlots = sgRefill.add(new IntSetting.Builder()
        .name("reserve-slots")
        .description("Empty inventory slots to keep free (needed to pick the shulker back up).")
        .defaultValue(1).min(1).sliderMax(5)
        .build());

    private final Setting<Integer> takeDelay = sgRefill.add(new IntSetting.Builder()
        .name("take-delay")
        .description("Ticks between taking stacks out of the shulker.")
        .defaultValue(1).min(0).sliderMax(10)
        .build());

    private final Setting<Boolean> useSupplyChest = sgRefill.add(new BoolSetting.Builder()
        .name("supply-chest")
        .description("Fetch shulkers from a chest when none in your inventory have the block. Set it with .sb chest.")
        .defaultValue(true)
        .build());

    private final Setting<BlockPos> supplyChest = sgRefill.add(new BlockPosSetting.Builder()
        .name("supply-chest-pos")
        .description("Chest / double chest / barrel / ender chest holding your shulkers.")
        .defaultValue(BlockPos.ORIGIN)
        .visible(useSupplyChest::get)
        .build());

    private final Setting<Integer> shulkersPerTrip = sgRefill.add(new IntSetting.Builder()
        .name("shulkers-per-trip")
        .description("Max shulkers to take from the chest per visit.")
        .defaultValue(3).min(1).sliderMax(9)
        .visible(useSupplyChest::get)
        .build());

    private final Setting<Boolean> returnEmpties = sgRefill.add(new BoolSetting.Builder()
        .name("return-empty-shulkers")
        .description("Put empty shulkers back into the supply chest.")
        .defaultValue(true)
        .visible(useSupplyChest::get)
        .build());

    // ---------------- Supplies ----------------
    private final Setting<Boolean> autoMend = sgSupplies.add(new BoolSetting.Builder()
        .name("auto-mend")
        .description("Throw XP bottles to repair a Mending elytra while hovering over the build.")
        .defaultValue(true)
        .build());

    private final Setting<Integer> mendBelow = sgSupplies.add(new IntSetting.Builder()
        .name("mend-below-%")
        .description("Start mending when elytra durability drops under this percent.")
        .defaultValue(40).range(1, 99).sliderRange(1, 99)
        .visible(autoMend::get)
        .build());

    private final Setting<Integer> mendUntil = sgSupplies.add(new IntSetting.Builder()
        .name("mend-until-%")
        .description("Stop mending at this percent.")
        .defaultValue(95).range(2, 100).sliderRange(2, 100)
        .visible(autoMend::get)
        .build());

    private final Setting<Integer> throwDelay = sgSupplies.add(new IntSetting.Builder()
        .name("throw-delay")
        .description("Ticks between XP bottle throws.")
        .defaultValue(2).min(0).sliderMax(10)
        .visible(autoMend::get)
        .build());

    private final Setting<Integer> xpKeep = sgSupplies.add(new IntSetting.Builder()
        .name("xp-bottles-to-carry")
        .description("Top up to this many XP bottles at the supply chest.")
        .defaultValue(128).min(0).sliderMax(576)
        .visible(autoMend::get)
        .build());

    private final Setting<Boolean> autoEat = sgSupplies.add(new BoolSetting.Builder()
        .name("auto-eat")
        .description("Eat apples mid-air when hungry.")
        .defaultValue(true)
        .build());

    private final Setting<Integer> hungerBelow = sgSupplies.add(new IntSetting.Builder()
        .name("eat-at-hunger")
        .description("Eat when the hunger bar is at or below this (20 = full).")
        .defaultValue(14).range(1, 19).sliderRange(1, 19)
        .visible(autoEat::get)
        .build());

    private final Setting<Boolean> eatGolden = sgSupplies.add(new BoolSetting.Builder()
        .name("eat-golden-apples")
        .description("Also eat golden apples (normal apples are always eaten first).")
        .defaultValue(true)
        .visible(autoEat::get)
        .build());

    private final Setting<Integer> foodKeep = sgSupplies.add(new IntSetting.Builder()
        .name("apples-to-carry")
        .description("Top up to this many apples at the supply chest.")
        .defaultValue(32).min(0).sliderMax(128)
        .visible(autoEat::get)
        .build());

    // ---------------- Render ----------------
    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render").description("Highlight missing blocks nearby.").defaultValue(true).build());

    private final Setting<Integer> renderRange = sgRender.add(new IntSetting.Builder()
        .name("render-range").defaultValue(16).min(4).sliderMax(64).visible(render::get).build());

    private final Setting<Integer> maxRender = sgRender.add(new IntSetting.Builder()
        .name("max-boxes").description("Max highlighted blocks. Lower = more FPS.")
        .defaultValue(300).min(10).sliderMax(2000).visible(render::get).build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 105, 180, 30)).visible(render::get).build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 105, 180, 200)).visible(render::get).build());

    // ---------------- Runtime ----------------
    private BlockPos[] positions;
    private BlockState[] targets;
    private boolean[] missing;
    private final Map<BlockPos, Integer> indexOf = new HashMap<>();
    private final Map<Item, Integer> needed = new HashMap<>();
    private final Set<Item> unavailable = new HashSet<>();
    private final Set<BlockPos> skipped = new HashSet<>();
    private final Map<BlockPos, Integer> recentlyPlaced = new HashMap<>();
    private int missingCount, lastMissing, maxY;

    private State state = State.Takeoff;
    private BlockPos target;
    private Vec3d hover, refillHover;
    private Vec3d desired;
    private int tick, stateTicks, placeTimer, actionTimer, lastProgressTick;

    private Item refillItem, chestItem;
    private BlockPos shulkerPos;
    private int takenThisTrip;
    private State returnState = State.Travel;
    private Vec3d holdPos;
    private boolean holdingUse;
    private final Map<Item, Integer> supplyCooldown = new HashMap<>();
    private boolean enabledElytraFly, enabledPrinter, holdingKeys;

    public AutoBuilder() {
        super(SkyBuilderAddon.CATEGORY, "auto-builder", "Elytra-flies around a Litematica schematic, prints it and refills from shulkers.");
    }

    // ===================================================================== lifecycle

    @Override
    public void onActivate() {
        if (mc.player == null || mc.world == null) {
            toggle();
            return;
        }
        if (!loadSchematic()) {
            toggle();
            return;
        }

        unavailable.clear();
        skipped.clear();
        recentlyPlaced.clear();
        tick = 0;
        lastMissing = Integer.MAX_VALUE;
        target = null;
        hover = null;
        refillItem = null;
        chestItem = null;
        shulkerPos = null;
        setState(State.Takeoff);

        rescan();
        if (isActive()) info("Loaded %d blocks, %d still to place.", positions.length, missingCount);
    }

    @Override
    public void onDeactivate() {
        releaseKeys();
        releaseUse();
        stopElytraFly();
        stopPrinter();
        desired = null;
        if (mc.player != null && (mc.player.currentScreenHandler instanceof ShulkerBoxScreenHandler
            || mc.player.currentScreenHandler instanceof GenericContainerScreenHandler)) {
            mc.player.closeHandledScreen();
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        if (isActive()) toggle();
    }

    public void setOrigin(BlockPos pos) {
        origin.set(pos);
    }

    public BlockPos getOrigin() {
        return origin.get();
    }

    public void setSupplyChest(BlockPos pos) {
        supplyChest.set(pos);
        useSupplyChest.set(true);
    }

    public void setSchematic(String name) {
        schematicFile.set(name);
    }

    public String materialsReport() {
        if (needed.isEmpty()) return "Nothing needed (enable the module to scan).";
        StringBuilder sb = new StringBuilder();
        needed.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue())
            .forEach(e -> {
                int have = InvUtils.find(e.getKey()).count();
                sb.append(e.getKey().getName().getString()).append(": ").append(e.getValue())
                    .append(" (have ").append(have).append(")\n");
            });
        return sb.toString();
    }

    // ===================================================================== loading / scanning

    private boolean loadSchematic() {
        Path found = null;

        // 1. Whatever is loaded & selected in Litematica (file + origin).
        if (useLitematica.get() && LitematicaBridge.present()) {
            LitematicaBridge.Placement pl = LitematicaBridge.selected();
            if (pl == null) {
                warning("No Litematica placement selected, falling back to the schematic setting.");
            } else if (pl.file() == null || !Files.exists(pl.file())) {
                warning("Litematica placement '%s' isn't saved to a file. Save it, or use the schematic setting.", pl.name());
            } else {
                found = pl.file();
                origin.set(pl.origin());
                info("Using Litematica placement '%s' at %s.", pl.name(), pl.origin().toShortString());
                if (pl.rotated()) warning("That placement is rotated/mirrored. Sky Builder builds it unrotated, so reset rotation in Litematica.");
            }
        }

        // 2. The schematic setting: exact path, then searched by name (including subfolders).
        String name = schematicFile.get().trim();
        if (!name.endsWith(".litematic")) name += ".litematic";
        if (found == null) {
            Path given = Path.of(name);
            if (given.isAbsolute() && Files.exists(given)) found = given;
        }
        List<Path> dirs = List.of(
            mc.runDirectory.toPath().resolve("schematics"),
            MeteorClient.FOLDER.toPath().resolve("schematics")
        );
        if (found == null) found = searchByName(dirs, Path.of(name).getFileName().toString());

        if (found == null) {
            List<String> available = listSchematics(dirs);
            error("Couldn't find %s. Select a placement in Litematica, or set the schematic setting to one of: %s",
                name, available.isEmpty() ? "(no .litematic files found)" : String.join(", ", available));
            return false;
        }

        Schematic schem;
        try {
            schem = Schematic.load(found);
        } catch (Exception e) {
            error("Failed to read schematic: %s", e.getMessage());
            SkyBuilderAddon.LOG.error("Schematic load failed", e);
            return false;
        }

        BlockPos o = origin.get();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> st = new ArrayList<>();
        indexOf.clear();
        maxY = Integer.MIN_VALUE;

        for (int i = 0; i < schem.positions.size(); i++) {
            BlockState s = schem.states.get(i);
            if (s.getBlock().asItem() == Items.AIR) continue; // fluids, fire, piston heads...
            BlockPos p = schem.positions.get(i).add(o);
            indexOf.put(p, pos.size());
            pos.add(p);
            st.add(s);
            maxY = Math.max(maxY, p.getY());
        }

        if (pos.isEmpty()) {
            error("Schematic has no placeable blocks. File: %s | format: %s | read %d blocks | root keys: %s",
                found.getFileName(), schem.format, schem.positions.size(), schem.rootKeys);
            return false;
        }

        positions = pos.toArray(new BlockPos[0]);
        targets = st.toArray(new BlockState[0]);
        missing = new boolean[positions.length];
        return true;
    }

    private Path searchByName(List<Path> dirs, String fileName) {
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (var stream = Files.walk(dir, 6)) {
                var hit = stream.filter(p -> p.getFileName().toString().equalsIgnoreCase(fileName)).findFirst();
                if (hit.isPresent()) return hit.get();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private List<String> listSchematics(List<Path> dirs) {
        List<String> out = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (var stream = Files.walk(dir, 6)) {
                stream.filter(p -> p.toString().endsWith(".litematic")).limit(15)
                    .forEach(p -> out.add(p.getFileName().toString()));
            } catch (Exception ignored) {}
        }
        return out;
    }

    private boolean loaded(BlockPos p) {
        return mc.world.getChunkManager().isChunkLoaded(p.getX() >> 4, p.getZ() >> 4);
    }

    private boolean matches(BlockState world, BlockState want) {
        if (world.getBlock() != want.getBlock()) return false;
        return !strictOrientation.get() || PlacementSolver.orientationMatches(world, want);
    }

    private Item itemFor(int idx) {
        return targets[idx].getBlock().asItem();
    }

    private int scanCursor, passMissing;
    private final Map<Item, Integer> passNeeded = new HashMap<>();

    /** Full scan (used once on enable). */
    private void rescan() {
        scanCursor = 0;
        passMissing = 0;
        passNeeded.clear();
        scanStep(Integer.MAX_VALUE);
    }

    /** Re-checks up to {@code budget} blocks, spread over ticks so big schematics don't drop FPS. */
    private void scanStep(int budget) {
        int n = positions.length;
        int done = 0;
        long lastChunk = Long.MIN_VALUE;
        boolean chunkLoaded = false;

        while (done < budget) {
            int i = scanCursor;
            BlockPos p = positions[i];
            long chunk = ((long) (p.getX() >> 4) << 32) | ((p.getZ() >> 4) & 0xFFFFFFFFL);
            if (chunk != lastChunk) {
                lastChunk = chunk;
                chunkLoaded = loaded(p);
            }
            boolean miss = !chunkLoaded || !matches(mc.world.getBlockState(p), targets[i]);
            missing[i] = miss;
            if (miss) {
                passMissing++;
                passNeeded.merge(itemFor(i), 1, Integer::sum);
            }
            done++;
            if (++scanCursor >= n) {
                finishPass();
                return;
            }
        }
    }

    private void finishPass() {
        missingCount = passMissing;
        needed.clear();
        needed.putAll(passNeeded);
        passMissing = 0;
        passNeeded.clear();
        scanCursor = 0;

        if (missingCount < lastMissing) lastProgressTick = tick;
        lastMissing = missingCount;

        unavailable.removeIf(it -> InvUtils.find(it).found() || ShulkerUtils.findShulkerWith(mc.player, it) >= 0);

        if (missingCount == 0) {
            info("Build complete!");
            toggle();
        }
    }

    // ===================================================================== main loop

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || positions == null) return;

        tick++;
        stateTicks++;
        if (placeTimer > 0) placeTimer--;
        if (actionTimer > 0) actionTimer--;
        recentlyPlaced.values().removeIf(t -> tick - t > 10);
        if (tick % 400 == 0) skipped.clear();

        scanStep(scanPerTick.get());
        if (!isActive()) return;
        if (render.get() && tick % 10 == 0) rebuildRenderCache();

        if (moveMode.get() == MoveMode.Elytra) {
            ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);
            if (!chest.isOf(Items.ELYTRA)) {
                error("Equip an elytra first (or switch movement-mode to Walk/Hover).");
                toggle();
                return;
            }
            if (chest.isDamageable() && chest.getMaxDamage() - chest.getDamage() < elytraWarn.get()) {
                error("Elytra durability is too low, stopping.");
                toggle();
                return;
            }
        }

        desired = null;

        if (checkSupplies()) return;

        switch (state) {
            case Takeoff -> tickTakeoff();
            case Travel -> tickTravel();
            case Build -> tickBuild();
            case RefillPlace -> tickRefillPlace();
            case RefillOpen -> tickRefillOpen();
            case RefillTake -> tickRefillTake();
            case RefillBreak -> tickRefillBreak();
            case RefillPickup -> tickRefillPickup();
            case ChestTravel -> tickChestTravel();
            case ChestOpen -> tickChestOpen();
            case ChestLoot -> tickChestLoot();
            case Eat -> tickEat();
            case Mend -> tickMend();
        }
    }

    private void setState(State s) {
        if (s != State.Build) stopPrinter();
        if (s == State.Build) lastProgressTick = tick;
        state = s;
        stateTicks = 0;
    }

    /** True when we're in a state where we can act: gliding (Elytra), on the ground (Walk), always (Hover). */
    private boolean ready() {
        return switch (moveMode.get()) {
            case Elytra -> mc.player.isGliding();
            case Walk -> mc.player.isOnGround();
            case Hover -> true;
        };
    }

    private void tickTakeoff() {
        if (moveMode.get() != MoveMode.Elytra || mc.player.isGliding()) {
            setState(State.Travel);
            return;
        }
        takeoff();
    }

    private void tickTravel() {
        if (target == null || !isStillMissing(target)) {
            target = pickTarget();
            if (target == null) {
                handleNoTarget();
                return;
            }
            hover = hoverFor(target);
        }

        // Walking: re-pick the standing spot now and then (chunks load in, blocks get placed).
        if (moveMode.get() == MoveMode.Walk && stateTicks % 20 == 0) {
            Vec3d h = hoverFor(target);
            if (h != null) hover = h;
        }
        if (hover == null || stateTicks > 600) {
            if (hover != null) warning("Couldn't reach %s, skipping it for now.", target.toShortString());
            skipped.add(target);
            target = null;
            stateTicks = 0;
            return;
        }

        if (travelTo(hover)) setState(State.Build);
    }

    /** Climbs to cruise height for long hops, then drops onto {@code dest}. Returns true when arrived. */
    private boolean travelTo(Vec3d dest) {
        Vec3d pos = playerPos();
        if (moveMode.get() == MoveMode.Walk) {
            walk(dest);
            return ready() && Math.hypot(dest.x - pos.x, dest.z - pos.z) < 0.4 && Math.abs(dest.y - pos.y) < 1.5;
        }
        double horiz = Math.hypot(dest.x - pos.x, dest.z - pos.z);
        Vec3d aim = dest;
        if (horiz > 6) {
            double cruise = Math.max(dest.y, maxY + cruiseHeight.get() + 1);
            aim = pos.y < cruise - 3 ? new Vec3d(pos.x, cruise, pos.z) : new Vec3d(dest.x, cruise, dest.z);
        }
        fly(aim);
        return ready() && pos.distanceTo(dest) < 0.8;
    }

    private void tickBuild() {
        fly(hover);
        if (!ready()) return;
        if (playerPos().distanceTo(hover) > 3) {
            setState(State.Travel);
            return;
        }

        List<Integer> cands = candidatesInReach();
        if (cands.isEmpty()) {
            target = pickTarget();
            if (target == null) {
                handleNoTarget();
                return;
            }
            hover = hoverFor(target);
            setState(State.Travel);
            return;
        }

        // Place what we're already holding first; only refill when nothing in reach can be placed.
        if (sortByInventory.get()) {
            List<Integer> held = new ArrayList<>();
            for (int idx : cands) if (InvUtils.find(itemFor(idx)).found()) held.add(idx);
            if (!held.isEmpty()) cands = held;
        }

        // Make sure we have the materials for what's in reach, refill if not.
        for (int idx : cands) {
            Item it = itemFor(idx);
            if (unavailable.contains(it) || InvUtils.find(it).found()) continue;
            if (refill.get() && startRefill(it)) return;
            if (startChestTrip(it)) return;
            unavailable.add(it);
            warning("Out of %s and no shulker has any, skipping it.", it.getName().getString());
        }
        cands.removeIf(i -> unavailable.contains(itemFor(i)));
        if (cands.isEmpty()) return;

        // Stuck (unsupported blocks, anticheat rejecting, etc.) -> skip these for a while.
        if (tick - lastProgressTick > 100) {
            for (int idx : cands) skipped.add(positions[idx]);
            lastProgressTick = tick;
            return;
        }

        if (printerMode.get() == PrinterMode.External) {
            startPrinter();
            return;
        }

        placeBlocks(cands);
    }

    private void placeBlocks(List<Integer> cands) {
        if (placeTimer > 0) return;
        int placed = 0;
        int solves = 0;

        for (int idx : cands) {
            if (placed >= blocksPerTick.get()) break;
            BlockPos pos = positions[idx];
            BlockState want = targets[idx];
            BlockState cur = mc.world.getBlockState(pos);

            if (!cur.isReplaceable()) {
                if (breakWrong.get() && cur.getBlock() != want.getBlock()) {
                    equipPickaxe();
                    BlockUtils.breakBlock(pos, true);
                    return;
                }
                continue;
            }
            if (recentlyPlaced.containsKey(pos)) continue;
            if (!BlockUtils.canPlace(pos, true)) continue;

            int slot = toHotbar(itemFor(idx));
            if (slot < 0) continue;
            ItemStack stack = mc.player.getInventory().getStack(slot);

            if (orientation.get() && PlacementSolver.isOriented(want)) {
                if (++solves > 3) continue; // rotation solving is expensive, cap it per tick
                PlacementSolver.Plan plan = PlacementSolver.solve(pos, want, stack, range.get(), airPlace.get());
                if (plan == null) continue;
                InvUtils.swap(slot, false);
                Rotations.rotate(plan.yaw(), plan.pitch(), 50, () -> BlockUtils.interact(plan.hit(), Hand.MAIN_HAND, true));
                recentlyPlaced.put(pos, tick);
                placed++;
                break; // one forced rotation per tick
            }

            if (!airPlace.get() && BlockUtils.getPlaceSide(pos) == null) continue;
            if (BlockUtils.place(pos, new FindItemResult(slot, stack.getCount()), rotate.get(), 50)) {
                recentlyPlaced.put(pos, tick);
                placed++;
                if (rotate.get()) break;
            }
        }

        if (placed > 0) placeTimer = placeDelay.get();
    }

    private void handleNoTarget() {
        if (missingCount == 0) return; // rescan will finish us
        if (!skipped.isEmpty()) {
            skipped.clear();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Item it : unavailable) sb.append(it.getName().getString()).append(", ");
        error("Out of materials: %s", sb.length() > 2 ? sb.substring(0, sb.length() - 2) : "unknown");
        toggle();
    }

    // ===================================================================== target selection

    private boolean isStillMissing(BlockPos p) {
        Integer idx = indexOf.get(p);
        return idx != null && missing[idx] && !skipped.contains(p) && !unavailable.contains(itemFor(idx));
    }

    /**
     * 0 = block is loose in your inventory, 1 = it's in a shulker you're carrying, 2 = must be fetched.
     * With sort-by-inventory on, lower tiers are always built first.
     */
    private int tier(Item item, Map<Item, Integer> cache) {
        if (!sortByInventory.get()) return 0;
        return cache.computeIfAbsent(item, it -> {
            if (InvUtils.find(it).found()) return 0;
            if (ShulkerUtils.findShulkerWith(mc.player, it) >= 0) return 1;
            return 2;
        });
    }

    /** Blocks you carry first (loose, then in shulkers), then lowest layer, then nearest. Unloaded areas last. */
    private BlockPos pickTarget() {
        Vec3d me = playerPos();
        Map<Item, Integer> tiers = new HashMap<>();
        int bestIdx = -1, bestTier = Integer.MAX_VALUE, bestY = Integer.MAX_VALUE;
        double bestD = Double.MAX_VALUE;
        int unloadedIdx = -1;
        double unloadedD = Double.MAX_VALUE;

        for (int i = 0; i < positions.length; i++) {
            if (!missing[i]) continue;
            BlockPos p = positions[i];
            if (skipped.contains(p) || unavailable.contains(itemFor(i))) continue;

            double d = sqHoriz(me, p);
            if (!loaded(p)) {
                if (d < unloadedD) { unloadedD = d; unloadedIdx = i; }
                continue;
            }
            int t = tier(itemFor(i), tiers);
            int y = p.getY();
            boolean better = t < bestTier
                || (t == bestTier && y < bestY)
                || (t == bestTier && y == bestY && d < bestD);
            if (better) {
                bestTier = t;
                bestY = y;
                bestD = d;
                bestIdx = i;
            }
        }
        if (bestIdx >= 0) return positions[bestIdx];
        return unloadedIdx >= 0 ? positions[unloadedIdx] : null;
    }

    private Vec3d hoverFor(BlockPos t) {
        if (moveMode.get() == MoveMode.Walk) {
            if (!loaded(t)) return new Vec3d(t.getX() + 0.5, mc.player.getY(), t.getZ() + 0.5); // walk that way to load it
            return standSpot(t);
        }
        Vec3d h = new Vec3d(t.getX() + 0.5, t.getY() + hoverHeight.get(), t.getZ() + 0.5);
        Box box = mc.player.getBoundingBox();
        Vec3d me = playerPos();
        for (int i = 0; i < 12; i++) {
            if (mc.world.isSpaceEmpty(box.offset(h.subtract(me)))) break;
            h = h.add(0, 1, 0);
        }
        return h;
    }

    private List<Integer> candidatesInReach() {
        List<Integer> out = new ArrayList<>();
        Vec3d eye = mc.player.getEyePos();
        double r2 = range.get() * range.get();
        int r = (int) Math.ceil(range.get());
        BlockPos e = BlockPos.ofFloored(eye);

        for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
            BlockPos p = e.add(dx, dy, dz);
            Integer idx = indexOf.get(p);
            if (idx == null || !missing[idx] || skipped.contains(p)) continue;
            if (eye.squaredDistanceTo(Vec3d.ofCenter(p)) > r2) continue;
            if (matches(mc.world.getBlockState(p), targets[idx])) continue;
            out.add(idx);
        }

        Map<Item, Integer> tiers = new HashMap<>();
        out.sort(Comparator.<Integer>comparingInt(i -> tier(itemFor(i), tiers))
            .thenComparingInt(i -> positions[i].getY())
            .thenComparingDouble(i -> eye.squaredDistanceTo(Vec3d.ofCenter(positions[i]))));
        return out;
    }

    // ===================================================================== flight

    private Vec3d playerPos() {
        return new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());
    }

    private static double sqHoriz(Vec3d a, BlockPos b) {
        double dx = a.x - (b.getX() + 0.5), dz = a.z - (b.getZ() + 0.5);
        return dx * dx + dz * dz;
    }

    private void takeoff() {
        releaseKeys();
        stopElytraFly();
        if (mc.player.isOnGround()) {
            if (actionTimer == 0) {
                mc.player.jump();
                actionTimer = 6;
            }
        } else if (mc.player.getVelocity().y < 0 && mc.player.checkGliding()) {
            mc.getNetworkHandler().sendPacket(new ClientCommandC2SPacket(mc.player, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
        }
    }

    /** Moves towards {@code to} using the selected movement mode. */
    private void fly(Vec3d to) {
        switch (moveMode.get()) {
            case Walk -> walk(to);
            case Hover -> hoverMove(to);
            default -> elytraMove(to);
        }
    }

    /** No elytra: velocity-controlled flight with gravity cancelled (like Meteor's Flight). */
    private void hoverMove(Vec3d to) {
        releaseKeys();
        stopElytraFly();
        Vec3d d = to.subtract(playerPos());
        double dist = d.length();
        double step = Math.min(speed.get() / 20.0, dist);
        desired = dist < 0.05 ? Vec3d.ZERO : d.multiply(step / dist);
        mc.player.setVelocity(desired);
    }

    /** Walks in a straight line: steers, jumps over 1-block steps, sneaks near the spot so it won't fall off edges. */
    private void walk(Vec3d to) {
        stopElytraFly();
        Vec3d me = playerPos();
        double h = Math.hypot(to.x - me.x, to.z - me.z);

        if (h < 0.3) {
            releaseKeys();
            mc.player.setSprinting(false);
            mc.player.setVelocity(0, mc.player.getVelocity().y, 0);
            return;
        }

        mc.player.setYaw((float) Rotations.getYaw(to));
        mc.options.forwardKey.setPressed(true);
        mc.options.sneakKey.setPressed(h < 1.5);
        mc.options.jumpKey.setPressed(mc.player.horizontalCollision && mc.player.isOnGround());
        mc.player.setSprinting(h > 6);
        holdingKeys = true;
    }

    /** A spot to stand on (solid below, 2 blocks of air) with the target in reach. Null if none nearby. */
    private Vec3d standSpot(BlockPos t) {
        Vec3d me = playerPos();
        Vec3d targetCenter = Vec3d.ofCenter(t);
        double reach = range.get() - 0.3;
        Vec3d best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -3; dy <= 2; dy++) {
            BlockPos p = t.add(dx, dy, dz);
            if (p.equals(t) || p.up().equals(t)) continue; // would be standing in the block we want to place
            if (!walkable(p)) continue;
            Vec3d eye = new Vec3d(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5);
            if (eye.distanceTo(targetCenter) > reach) continue;

            Vec3d feet = new Vec3d(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            double score = feet.squaredDistanceTo(me);
            Integer idx = indexOf.get(p);
            if (idx != null && missing[idx]) score += 50; // avoid standing where a block still has to go
            if (score < bestScore) {
                bestScore = score;
                best = feet;
            }
        }
        return best;
    }

    private boolean walkable(BlockPos p) {
        return mc.world.getBlockState(p).getCollisionShape(mc.world, p).isEmpty()
            && mc.world.getBlockState(p.up()).getCollisionShape(mc.world, p.up()).isEmpty()
            && !mc.world.getBlockState(p.down()).getCollisionShape(mc.world, p.down()).isEmpty();
    }

    private void elytraMove(Vec3d to) {
        if (!mc.player.isGliding()) {
            takeoff();
            return;
        }

        Vec3d d = to.subtract(playerPos());
        double dist = d.length();

        if (flightMode.get() == FlightMode.MeteorElytraFly && dist > 12) {
            ElytraFly ef = Modules.get().get(ElytraFly.class);
            if (ef != null) {
                if (!ef.isActive()) {
                    ef.toggle();
                    enabledElytraFly = true;
                }
                mc.player.setYaw((float) Rotations.getYaw(to));
                mc.player.setPitch(0);
                mc.options.forwardKey.setPressed(true);
                mc.options.jumpKey.setPressed(d.y > 2);
                mc.options.sneakKey.setPressed(d.y < -2);
                holdingKeys = true;
                return;
            }
        }

        releaseKeys();
        stopElytraFly();

        double step = Math.min(speed.get() / 20.0, dist);
        desired = dist < 0.05 ? Vec3d.ZERO : d.multiply(step / dist);
        mc.player.setVelocity(desired);
    }

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (desired == null || event.type != MovementType.SELF || mc.player == null) return;
        if (moveMode.get() == MoveMode.Elytra && !mc.player.isGliding()) return;
        ((IVec3d) event.movement).meteor$set(desired.x, desired.y, desired.z);
    }

    private void releaseKeys() {
        if (!holdingKeys) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        holdingKeys = false;
    }

    private void stopElytraFly() {
        if (!enabledElytraFly) return;
        ElytraFly ef = Modules.get().get(ElytraFly.class);
        if (ef != null && ef.isActive()) ef.toggle();
        enabledElytraFly = false;
    }

    // ===================================================================== external printer

    private void startPrinter() {
        Module m = Modules.get().get(externalPrinter.get());
        if (m == null) {
            warning("No module called '%s', falling back to the built-in printer.", externalPrinter.get());
            printerMode.set(PrinterMode.BuiltIn);
            return;
        }
        if (!m.isActive()) {
            m.toggle();
            enabledPrinter = true;
        }
    }

    private void stopPrinter() {
        if (!enabledPrinter) return;
        Module m = Modules.get().get(externalPrinter.get());
        if (m != null && m.isActive()) m.toggle();
        enabledPrinter = false;
    }

    // ===================================================================== inventory helpers

    private int toHotbar(Item item) {
        FindItemResult h = InvUtils.findInHotbar(item);
        if (h.found()) return h.slot();
        FindItemResult r = InvUtils.find(item);
        if (!r.found()) return -1;
        int hs = swapSlot.get() - 1;
        InvUtils.move().from(r.slot()).toHotbar(hs);
        return hs;
    }

    private int slotToHotbar(int invSlot) {
        if (invSlot < 9) return invSlot;
        int hs = swapSlot.get() - 1;
        InvUtils.move().from(invSlot).toHotbar(hs);
        return hs;
    }

    private void equipPickaxe() {
        FindItemResult p = InvUtils.findInHotbar(s -> s.isIn(ItemTags.PICKAXES));
        if (p.found()) {
            InvUtils.swap(p.slot(), false);
            return;
        }
        FindItemResult any = InvUtils.find(s -> s.isIn(ItemTags.PICKAXES));
        if (any.found()) InvUtils.swap(slotToHotbar(any.slot()), false);
    }

    private int freeSlots() {
        int free = 0;
        for (int i = 0; i < 36; i++) if (mc.player.getInventory().getStack(i).isEmpty()) free++;
        return free;
    }

    // ===================================================================== shulker refill

    private boolean startRefill(Item item) {
        if (ShulkerUtils.findShulkerWith(mc.player, item) < 0) return false;
        refillItem = item;
        shulkerPos = null;
        refillHover = playerPos();
        info("Refilling %s from a shulker.", item.getName().getString());
        setState(State.RefillPlace);
        return true;
    }

    private void finishRefill() {
        refillItem = null;
        shulkerPos = null;
        unavailable.removeIf(it -> InvUtils.find(it).found());
        setState(State.Travel);
    }

    /** A spot with a solid block below and air on the other 5 sides, so the shulker faces up and can open. */
    private BlockPos findShulkerSpot() {
        Vec3d eye = mc.player.getEyePos();
        BlockPos e = BlockPos.ofFloored(eye);
        int r = (int) Math.ceil(range.get());
        double r2 = (range.get() - 0.5) * (range.get() - 0.5);
        Box me = mc.player.getBoundingBox();

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
            BlockPos p = e.add(dx, dy, dz);
            double d = eye.squaredDistanceTo(Vec3d.ofCenter(p));
            if (d > r2) continue;
            if (!mc.world.getBlockState(p).isAir()) continue;
            if (mc.world.getBlockState(p.down()).isReplaceable()) continue;
            if (!mc.world.getBlockState(p.up()).isAir()) continue;
            boolean open = true;
            for (Direction dir : Direction.Type.HORIZONTAL) {
                if (!mc.world.getBlockState(p.offset(dir)).isReplaceable()) { open = false; break; }
            }
            if (!open) continue;
            if (new Box(p).expand(0, 1, 0).intersects(me)) continue;

            double score = d + (indexOf.containsKey(p) ? 100 : 0); // prefer spots that aren't part of the build
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private Vec3d groundHoverBelow() {
        BlockPos start = mc.player.getBlockPos();
        for (int i = 1; i < 80; i++) {
            BlockPos p = start.down(i);
            if (p.getY() < mc.world.getBottomY()) break;
            if (!mc.world.getBlockState(p).isReplaceable()) {
                return new Vec3d(mc.player.getX(), p.getY() + 3, mc.player.getZ());
            }
        }
        return null;
    }

    private void tickRefillPlace() {
        fly(refillHover);
        if (!ready()) return;

        if (shulkerPos == null) shulkerPos = findShulkerSpot();
        if (shulkerPos == null) {
            if (stateTicks > 20) {
                Vec3d g = groundHoverBelow();
                if (g == null) {
                    warning("No surface to place a shulker on, skipping refill.");
                    unavailable.add(refillItem);
                    finishRefill();
                    return;
                }
                refillHover = g;
                stateTicks = 0;
            }
            return;
        }
        if (actionTimer > 0) return;

        int inv = ShulkerUtils.findShulkerWith(mc.player, refillItem);
        if (inv < 0) {
            finishRefill();
            return;
        }
        int hs = slotToHotbar(inv);
        if (BlockUtils.place(shulkerPos, new FindItemResult(hs, 1), rotate.get(), 50)) {
            actionTimer = 4;
            setState(State.RefillOpen);
        } else {
            shulkerPos = null;
            actionTimer = 5;
        }
    }

    private void tickRefillOpen() {
        fly(refillHover);
        if (mc.player.currentScreenHandler instanceof ShulkerBoxScreenHandler) {
            actionTimer = takeDelay.get();
            setState(State.RefillTake);
            return;
        }

        if (!(mc.world.getBlockState(shulkerPos).getBlock() instanceof ShulkerBoxBlock)) {
            if (stateTicks > 20) {
                shulkerPos = null;
                setState(State.RefillPlace);
            }
            return;
        }

        if (actionTimer == 0) {
            BlockUtils.interact(new BlockHitResult(Vec3d.ofCenter(shulkerPos), Direction.UP, shulkerPos, false), Hand.MAIN_HAND, true);
            actionTimer = 10;
        }
        if (stateTicks > 100) {
            warning("Couldn't open the shulker, mining it back.");
            setState(State.RefillBreak);
        }
    }

    private void tickRefillTake() {
        fly(refillHover);
        if (!(mc.player.currentScreenHandler instanceof ShulkerBoxScreenHandler handler)) {
            setState(State.RefillBreak);
            return;
        }
        if (actionTimer > 0) return;

        int slot = pickTakeSlot(handler);
        if (slot < 0 || freeSlots() <= reserveSlots.get()) {
            mc.player.closeHandledScreen();
            setState(State.RefillBreak);
            return;
        }
        mc.interactionManager.clickSlot(handler.syncId, slot, 0, SlotActionType.QUICK_MOVE, mc.player);
        actionTimer = takeDelay.get();
    }

    private int pickTakeSlot(ShulkerBoxScreenHandler h) {
        for (int i = 0; i < 27; i++) {
            if (h.getSlot(i).getStack().isOf(refillItem)) return i;
        }
        for (int i = 0; i < 27; i++) {
            ItemStack s = h.getSlot(i).getStack();
            if (s.isEmpty()) continue;
            Item it = s.getItem();
            if (needed.containsKey(it) || isSupply(it)) {
                int want = isSupply(it) ? stillNeed(it) + ShulkerUtils.countInInventoryShulkers(mc.player, it)
                                        : needed.get(it);
                if (InvUtils.find(it).count() < want) return i;
            }
        }
        return -1;
    }

    private void tickRefillBreak() {
        fly(refillHover);
        if (!(mc.world.getBlockState(shulkerPos).getBlock() instanceof ShulkerBoxBlock)) {
            setState(State.RefillPickup);
            return;
        }
        equipPickaxe();
        BlockUtils.breakBlock(shulkerPos, true);
        if (stateTicks > 300) {
            warning("Took too long to mine the shulker, leaving it.");
            finishRefill();
        }
    }

    private void tickRefillPickup() {
        ItemEntity best = null;
        double bestD = 36;
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof ItemEntity item) || !ShulkerUtils.isShulker(item.getStack())) continue;
            double d = e.squaredDistanceTo(Vec3d.ofCenter(shulkerPos));
            if (d < bestD) {
                bestD = d;
                best = item;
            }
        }

        if (best == null) {
            if (stateTicks > 10) finishRefill();
            return;
        }
        fly(new Vec3d(best.getX(), best.getY() + 0.3, best.getZ()));
        if (stateTicks > 120) {
            warning("Couldn't pick the shulker back up.");
            finishRefill();
        }
    }

    // ===================================================================== supply chest

    private boolean startChestTrip(Item item) {
        if (!useSupplyChest.get() || supplyChest.get().equals(BlockPos.ORIGIN)) return false;
        if (item == chestItem) return false; // already tried this trip
        chestItem = item;
        takenThisTrip = 0;
        info("Going to the supply chest for %s.", item.getName().getString());
        setState(State.ChestTravel);
        return true;
    }

    private Vec3d chestHover() {
        BlockPos c = supplyChest.get();
        if (moveMode.get() == MoveMode.Walk) {
            Vec3d s = loaded(c) ? standSpot(c) : null;
            return s != null ? s : new Vec3d(c.getX() + 0.5, mc.player.getY(), c.getZ() + 0.5);
        }
        Vec3d h = new Vec3d(c.getX() + 0.5, c.getY() + 2, c.getZ() + 0.5);
        Box box = mc.player.getBoundingBox();
        Vec3d me = playerPos();
        for (int i = 0; i < 8; i++) {
            if (mc.world.isSpaceEmpty(box.offset(h.subtract(me)))) break;
            h = h.add(0, 1, 0);
        }
        return h;
    }

    private boolean isContainer(BlockState s) {
        return s.getBlock() instanceof ChestBlock || s.getBlock() instanceof BarrelBlock || s.getBlock() instanceof EnderChestBlock;
    }

    private void tickChestTravel() {
        if (travelTo(chestHover())) setState(State.ChestOpen);
    }

    private void tickChestOpen() {
        fly(chestHover());
        if (mc.player.currentScreenHandler instanceof GenericContainerScreenHandler) {
            actionTimer = takeDelay.get();
            setState(State.ChestLoot);
            return;
        }
        if (!ready()) return;

        BlockPos c = supplyChest.get();
        if (!loaded(c)) return;
        if (!isContainer(mc.world.getBlockState(c))) {
            error("No chest at the supply chest position %s.", c.toShortString());
            endChestTrip();
            return;
        }
        if (actionTimer == 0) {
            BlockUtils.interact(new BlockHitResult(Vec3d.ofCenter(c).add(0, 0.4, 0), Direction.UP, c, false), Hand.MAIN_HAND, true);
            actionTimer = 10;
        }
        if (stateTicks > 100) {
            warning("Couldn't open the supply chest.");
            endChestTrip();
        }
    }

    private void tickChestLoot() {
        fly(chestHover());
        if (!(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h)) {
            endChestTrip();
            return;
        }
        if (actionTimer > 0) return;

        int chestSize = h.getRows() * 9;

        // 1. Drop off empty shulkers.
        if (returnEmpties.get() && hasEmptySlot(h, chestSize)) {
            for (int i = chestSize; i < chestSize + 36; i++) {
                if (ShulkerUtils.isEmptyShulker(h.getSlot(i).getStack())) {
                    click(h, i);
                    return;
                }
            }
        }

        // 2. Take shulkers that hold what we need.
        if (takenThisTrip < shulkersPerTrip.get() && freeSlots() > reserveSlots.get()) {
            int slot = bestChestShulker(h, chestSize);
            if (slot >= 0) {
                click(h, slot);
                takenThisTrip++;
                return;
            }
        }

        // 3. Loose stacks of needed blocks.
        if (freeSlots() > reserveSlots.get()) {
            for (int i = 0; i < chestSize; i++) {
                ItemStack s = h.getSlot(i).getStack();
                if (s.isEmpty() || ShulkerUtils.isShulker(s)) continue;
                if (stillNeed(s.getItem()) > 0) {
                    click(h, i);
                    return;
                }
            }
        }

        mc.player.closeHandledScreen();
        endChestTrip();
    }

    private void click(GenericContainerScreenHandler h, int slot) {
        mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.QUICK_MOVE, mc.player);
        actionTimer = takeDelay.get();
    }

    private boolean hasEmptySlot(GenericContainerScreenHandler h, int chestSize) {
        for (int i = 0; i < chestSize; i++) if (h.getSlot(i).getStack().isEmpty()) return true;
        return false;
    }

    /** How many more of {@code item} we want beyond what we carry (loose + in shulkers). Covers build blocks, XP and apples. */
    private int stillNeed(Item item) {
        if (item == Items.EXPERIENCE_BOTTLE) {
            return autoMend.get() ? xpKeep.get() - carried(item) : 0;
        }
        if (isAllowedFood(item)) {
            int haveFood = 0;
            for (Item f : foods()) haveFood += carried(f);
            return foodKeep.get() - haveFood;
        }
        Integer want = needed.get(item);
        if (want == null) return 0;
        return want - carried(item);
    }

    private int carried(Item item) {
        return InvUtils.find(item).count() + ShulkerUtils.countInInventoryShulkers(mc.player, item);
    }

    private Set<Item> wantedItems() {
        Set<Item> s = new HashSet<>(needed.keySet());
        if (autoMend.get()) s.add(Items.EXPERIENCE_BOTTLE);
        if (autoEat.get()) s.addAll(foods());
        return s;
    }

    /** Prefer the shulker with the most of the block we came for, otherwise any shulker with something still needed. */
    private int bestChestShulker(GenericContainerScreenHandler h, int chestSize) {
        int best = -1, bestCount = 0;
        if (chestItem != null && stillNeed(chestItem) > 0) {
            for (int i = 0; i < chestSize; i++) {
                int c = ShulkerUtils.countIn(h.getSlot(i).getStack(), chestItem);
                if (c > bestCount) { bestCount = c; best = i; }
            }
            if (best >= 0) return best;
        }

        bestCount = 0;
        for (int i = 0; i < chestSize; i++) {
            ItemStack s = h.getSlot(i).getStack();
            if (!ShulkerUtils.isShulker(s)) continue;
            int useful = 0;
            for (Item it : wantedItems()) {
                int need = stillNeed(it);
                if (need > 0) useful += Math.min(need, ShulkerUtils.countIn(s, it));
            }
            if (useful > bestCount) { bestCount = useful; best = i; }
        }
        return best;
    }

    private void endChestTrip() {
        if (chestItem != null && !InvUtils.find(chestItem).found() && ShulkerUtils.findShulkerWith(mc.player, chestItem) < 0) {
            if (isSupply(chestItem)) {
                supplyCooldown.put(chestItem, tick + 1200); // don't fly back for this for a minute
                warning("The supply chest has no %s.", chestItem.getName().getString());
            } else {
                unavailable.add(chestItem);
                warning("The supply chest has no %s either, skipping it.", chestItem.getName().getString());
            }
        }
        chestItem = null;
        setState(State.Travel);
    }

    // ===================================================================== supplies: eating + mending

    private List<Item> foods() {
        List<Item> f = new ArrayList<>();
        f.add(Items.APPLE);
        if (eatGolden.get()) f.add(Items.GOLDEN_APPLE);
        return f;
    }

    private boolean isAllowedFood(Item item) {
        return autoEat.get() && foods().contains(item);
    }

    private boolean isSupply(Item item) {
        return item == Items.EXPERIENCE_BOTTLE || foods().contains(item);
    }

    private Item foodInInventory() {
        for (Item f : foods()) if (InvUtils.find(f).found()) return f;
        return null;
    }

    private int elytraPercent() {
        ItemStack e = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        if (!e.isDamageable()) return 100;
        return (e.getMaxDamage() - e.getDamage()) * 100 / e.getMaxDamage();
    }

    private boolean elytraHasMending() {
        ItemStack e = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        for (RegistryEntry<Enchantment> ench : e.getEnchantments().getEnchantments()) {
            if (ench.matchesKey(Enchantments.MENDING)) return true;
        }
        return false;
    }

    /** Gets a supply from a carried shulker, or the chest. Returns true if a refill/trip started. */
    private boolean fetchSupply(Item item) {
        if (refill.get() && startRefill(item)) return true;
        if (supplyCooldown.getOrDefault(item, 0) > tick) return false;
        if (startChestTrip(item)) return true;
        supplyCooldown.put(item, tick + 1200);
        return false;
    }

    /** Runs before the state machine. Interrupts travel/build to eat or mend. */
    private boolean checkSupplies() {
        if (state != State.Travel && state != State.Build) return false;
        if (!ready()) return false;

        if (autoEat.get() && mc.player.getHungerManager().getFoodLevel() <= hungerBelow.get()) {
            if (foodInInventory() != null) {
                returnState = state;
                holdPos = state == State.Build ? hover : playerPos();
                setState(State.Eat);
                return true;
            }
            if (fetchSupply(Items.APPLE)) return true;
        }

        if (state == State.Build && moveMode.get() == MoveMode.Elytra && autoMend.get() && elytraPercent() < mendBelow.get() && elytraHasMending()) {
            if (InvUtils.find(Items.EXPERIENCE_BOTTLE).found()) {
                returnState = State.Build;
                holdPos = hover;
                setState(State.Mend);
                return true;
            }
            if (fetchSupply(Items.EXPERIENCE_BOTTLE)) return true;
        }
        return false;
    }

    private void tickEat() {
        fly(holdPos);
        int food = mc.player.getHungerManager().getFoodLevel();
        Item f = foodInInventory();

        boolean done = food >= 18 || f == null || stateTicks > 200;
        if (done && !mc.player.isUsingItem()) {
            releaseUse();
            setState(returnState);
            return;
        }

        if (!mc.player.isUsingItem() && f != null) {
            int slot = toHotbar(f);
            if (slot < 0) return;
            InvUtils.swap(slot, false);
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        }
        mc.options.useKey.setPressed(true);
        holdingUse = true;
    }

    private void releaseUse() {
        if (!holdingUse) return;
        mc.options.useKey.setPressed(false);
        holdingUse = false;
    }

    private void tickMend() {
        fly(holdPos);
        if (elytraPercent() >= mendUntil.get() || stateTicks > 1200) {
            setState(returnState);
            return;
        }
        if (!InvUtils.find(Items.EXPERIENCE_BOTTLE).found()) {
            setState(returnState);
            if (!fetchSupply(Items.EXPERIENCE_BOTTLE)) warning("Out of XP bottles.");
            return;
        }
        if (actionTimer > 0 || !ready()) return;

        int slot = toHotbar(Items.EXPERIENCE_BOTTLE);
        if (slot < 0) return;
        InvUtils.swap(slot, false);
        Rotations.rotate(mc.player.getYaw(), 90, 60, () -> mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND));
        actionTimer = throwDelay.get();
    }

    // ===================================================================== render / info

    private final List<Integer> renderCache = new ArrayList<>();

    /** Runs every 10 ticks instead of every frame. */
    private void rebuildRenderCache() {
        renderCache.clear();
        double r2 = renderRange.get() * renderRange.get();
        Vec3d me = playerPos();
        int max = maxRender.get();
        for (int i = 0; i < positions.length && renderCache.size() < max; i++) {
            if (missing[i] && me.squaredDistanceTo(Vec3d.ofCenter(positions[i])) <= r2) renderCache.add(i);
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || positions == null || mc.player == null) return;
        for (int i : renderCache) {
            if (!missing[i]) continue;
            event.renderer.box(positions[i], sideColor.get(), lineColor.get(), ShapeMode.Both, 0);
        }
        if (shulkerPos != null) event.renderer.box(shulkerPos, sideColor.get(), lineColor.get(), ShapeMode.Lines, 0);
    }

    @Override
    public String getInfoString() {
        if (positions == null) return null;
        return missingCount + " left | " + state.name();
    }
}
