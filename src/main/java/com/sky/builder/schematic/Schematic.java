package com.sky.builder.schematic;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal .litematic reader. Positions are relative to the Litematica placement origin
 * (the origin you see in Litematica's placement menu, with no rotation/mirror).
 */
public class Schematic {
    public final String name;
    public final List<BlockPos> positions = new ArrayList<>();
    public final List<BlockState> states = new ArrayList<>();
    /** Detected format + a few root keys, for error messages. */
    public String format = "unknown";
    public String rootKeys = "";

    private Schematic(String name) {
        this.name = name;
    }

    /** Loads .litematic, Sponge .schem (v2/v3) or vanilla structure .nbt, detected by content. */
    public static Schematic load(Path path) throws IOException {
        NbtCompound root = NbtIo.readCompressed(path, NbtSizeTracker.ofUnlimitedBytes());
        Schematic schem = new Schematic(path.getFileName().toString());
        schem.rootKeys = String.join(", ", root.getKeys());

        if (root.contains("Regions")) {
            schem.format = "litematic";
            loadLitematic(root, schem);
        } else if (root.contains("Schematic") || root.contains("BlockData") || root.contains("Palette")) {
            schem.format = "sponge .schem";
            loadSponge(root, schem);
        } else if (root.contains("blocks") && (root.contains("palette") || root.contains("palettes"))) {
            schem.format = "structure .nbt";
            loadStructure(root, schem);
        }
        return schem;
    }

    // ------------------------------------------------------------------ Sponge .schem (WorldEdit)

    private static void loadSponge(NbtCompound root, Schematic schem) {
        NbtCompound s = root.contains("Schematic") ? root.getCompoundOrEmpty("Schematic") : root;
        int w = s.getShort("Width", (short) 0) & 0xFFFF;
        int h = s.getShort("Height", (short) 0) & 0xFFFF;
        int l = s.getShort("Length", (short) 0) & 0xFFFF;
        if (w == 0 || h == 0 || l == 0) return;

        NbtCompound paletteNbt;
        byte[] data;
        if (s.contains("Blocks")) { // v3
            NbtCompound blocks = s.getCompoundOrEmpty("Blocks");
            paletteNbt = blocks.getCompoundOrEmpty("Palette");
            data = blocks.getByteArray("Data").orElse(new byte[0]);
        } else { // v2
            paletteNbt = s.getCompoundOrEmpty("Palette");
            data = s.getByteArray("BlockData").orElse(new byte[0]);
        }

        int maxId = 0;
        for (String key : paletteNbt.getKeys()) maxId = Math.max(maxId, paletteNbt.getInt(key, 0));
        BlockState[] palette = new BlockState[maxId + 1];
        for (String key : paletteNbt.getKeys()) {
            int id = paletteNbt.getInt(key, -1);
            if (id >= 0) palette[id] = parseStateString(key);
        }

        long layer = (long) w * l;
        int i = 0;
        long index = 0;
        while (i < data.length) {
            int value = 0, shift = 0, b;
            do {
                b = data[i++];
                value |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0 && i < data.length);

            if (value < palette.length && palette[value] != null && !palette[value].isAir()) {
                int y = (int) (index / layer);
                long rem = index % layer;
                int z = (int) (rem / w);
                int x = (int) (rem % w);
                schem.positions.add(new BlockPos(x, y, z));
                schem.states.add(palette[value]);
            }
            index++;
        }
    }

    // ------------------------------------------------------------------ vanilla structure .nbt

    private static void loadStructure(NbtCompound root, Schematic schem) {
        NbtList paletteNbt = root.getListOrEmpty("palette");
        if (paletteNbt.isEmpty()) {
            NbtList palettes = root.getListOrEmpty("palettes");
            if (!palettes.isEmpty()) paletteNbt = palettes.getListOrEmpty(0);
        }
        BlockState[] palette = new BlockState[paletteNbt.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = parseState(paletteNbt.getCompoundOrEmpty(i));

        NbtList blocks = root.getListOrEmpty("blocks");
        for (int i = 0; i < blocks.size(); i++) {
            NbtCompound b = blocks.getCompoundOrEmpty(i);
            int st = b.getInt("state", -1);
            if (st < 0 || st >= palette.length || palette[st].isAir()) continue;
            NbtList pos = b.getListOrEmpty("pos");
            schem.positions.add(new BlockPos(pos.getInt(0, 0), pos.getInt(1, 0), pos.getInt(2, 0)));
            schem.states.add(palette[st]);
        }
    }

    /** "minecraft:oak_stairs[facing=east,half=bottom]" -> BlockState */
    private static BlockState parseStateString(String s) {
        String name = s;
        String props = "";
        int br = s.indexOf('[');
        if (br >= 0) {
            name = s.substring(0, br);
            props = s.substring(br + 1, s.endsWith("]") ? s.length() - 1 : s.length());
        }
        Identifier id = Identifier.tryParse(name);
        if (id == null) return Blocks.AIR.getDefaultState();
        Block block = Registries.BLOCK.get(id);
        BlockState state = block.getDefaultState();
        if (!props.isEmpty()) {
            for (String kv : props.split(",")) {
                int eq = kv.indexOf('=');
                if (eq < 0) continue;
                Property<?> p = block.getStateManager().getProperty(kv.substring(0, eq).trim());
                if (p != null) state = with(state, p, kv.substring(eq + 1).trim());
            }
        }
        return state;
    }

    // ------------------------------------------------------------------ .litematic

    private static void loadLitematic(NbtCompound root, Schematic schem) {
        NbtCompound regions = root.getCompoundOrEmpty("Regions");
        for (String key : regions.getKeys()) {
            NbtCompound region = regions.getCompoundOrEmpty(key);
            BlockPos pos = readPos(region.getCompoundOrEmpty("Position"));
            BlockPos size = readPos(region.getCompoundOrEmpty("Size"));

            NbtList paletteNbt = region.getListOrEmpty("BlockStatePalette");
            BlockState[] palette = new BlockState[paletteNbt.size()];
            for (int i = 0; i < palette.length; i++) palette[i] = parseState(paletteNbt.getCompoundOrEmpty(i));
            if (palette.length == 0) continue;

            long[] data = region.getLongArray("BlockStates").orElse(new long[0]);

            int sx = Math.abs(size.getX()), sy = Math.abs(size.getY()), sz = Math.abs(size.getZ());
            int minX = size.getX() < 0 ? pos.getX() + size.getX() + 1 : pos.getX();
            int minY = size.getY() < 0 ? pos.getY() + size.getY() + 1 : pos.getY();
            int minZ = size.getZ() < 0 ? pos.getZ() + size.getZ() + 1 : pos.getZ();

            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.length - 1));
            long mask = (1L << bits) - 1L;
            long volume = (long) sx * sy * sz;
            long layer = (long) sx * sz;

            for (long index = 0; index < volume; index++) {
                int id = (int) getPacked(data, index, bits, mask);
                if (id < 0 || id >= palette.length) continue;
                BlockState state = palette[id];
                if (state.isAir()) continue;

                int y = (int) (index / layer);
                long rem = index % layer;
                int z = (int) (rem / sx);
                int x = (int) (rem % sx);

                schem.positions.add(new BlockPos(minX + x, minY + y, minZ + z));
                schem.states.add(state);
            }
        }

    }

    // Litematica's LitematicaBitArray layout (values may span two longs).
    private static long getPacked(long[] data, long index, int bits, long mask) {
        long startOffset = index * bits;
        int startArr = (int) (startOffset >> 6);
        int endArr = (int) (((index + 1) * bits - 1) >> 6);
        int startBit = (int) (startOffset & 63);
        if (startArr >= data.length) return -1;

        if (startArr == endArr) return (data[startArr] >>> startBit) & mask;
        if (endArr >= data.length) return -1;
        int endOffset = 64 - startBit;
        return ((data[startArr] >>> startBit) | (data[endArr] << endOffset)) & mask;
    }

    private static BlockPos readPos(NbtCompound nbt) {
        return new BlockPos(nbt.getInt("x", 0), nbt.getInt("y", 0), nbt.getInt("z", 0));
    }

    private static BlockState parseState(NbtCompound nbt) {
        Identifier id = Identifier.tryParse(nbt.getString("Name", "minecraft:air"));
        if (id == null) return Blocks.AIR.getDefaultState();

        Block block = Registries.BLOCK.get(id);
        BlockState state = block.getDefaultState();
        StateManager<Block, BlockState> manager = block.getStateManager();

        NbtCompound props = nbt.getCompoundOrEmpty("Properties");
        for (String key : props.getKeys()) {
            Property<?> property = manager.getProperty(key);
            if (property != null) state = with(state, property, props.getString(key, ""));
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.parse(value).map(v -> state.with(property, v)).orElse(state);
    }
}
