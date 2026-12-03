package com.sky.builder.util;

import com.sky.builder.SkyBuilderAddon;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.BlockPos;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * Reads the currently selected Litematica placement via reflection,
 * so the addon doesn't need Litematica to compile or to run.
 */
public final class LitematicaBridge {
    private LitematicaBridge() {}

    public record Placement(Path file, BlockPos origin, String name, boolean rotated) {}

    public static boolean present() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    /** The selected placement, or the only placement if just one exists. Null if none / Litematica missing. */
    public static Placement selected() {
        if (!present()) return null;
        try {
            Class<?> dataManager = Class.forName("fi.dy.masa.litematica.data.DataManager");
            Object manager = dataManager.getMethod("getSchematicPlacementManager").invoke(null);

            Object placement = call(manager, "getSelectedSchematicPlacement");
            if (placement == null) {
                Object all = call(manager, "getAllSchematicsPlacements");
                if (all instanceof List<?> list && list.size() == 1) placement = list.get(0);
            }
            if (placement == null) return null;

            Object f = call(placement, "getSchematicFile");
            Path path = f instanceof Path p ? p : f instanceof File file ? file.toPath() : null;

            Object o = call(placement, "getOrigin");
            BlockPos origin = o instanceof BlockPos bp ? bp : null;
            if (origin == null) return null;

            Object rot = call(placement, "getRotation");
            Object mir = call(placement, "getMirror");
            boolean rotated = (rot != null && !rot.toString().equals("NONE")) || (mir != null && !mir.toString().equals("NONE"));

            Object name = call(placement, "getName");
            return new Placement(path, origin, name != null ? name.toString() : "placement", rotated);
        } catch (Throwable t) {
            SkyBuilderAddon.LOG.warn("Couldn't read Litematica placement", t);
            return null;
        }
    }

    private static Object call(Object target, String method) {
        try {
            return target.getClass().getMethod(method).invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }
}
