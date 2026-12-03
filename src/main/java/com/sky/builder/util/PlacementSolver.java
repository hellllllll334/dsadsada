package com.sky.builder.util;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * Works out how to look and which face to click so that a block gets placed with the
 * orientation the schematic wants (stairs, logs, slabs, skulls, observers...).
 * It does this by asking the block itself what it would place for each candidate rotation.
 */
public final class PlacementSolver {
    private PlacementSolver() {}

    public record Plan(BlockHitResult hit, float yaw, float pitch) {}

    private static final List<Property<?>> ORIENTATION = List.of(
        Properties.FACING, Properties.HORIZONTAL_FACING, Properties.HOPPER_FACING,
        Properties.AXIS, Properties.HORIZONTAL_AXIS, Properties.BLOCK_HALF,
        Properties.SLAB_TYPE, Properties.ROTATION, Properties.BLOCK_FACE,
        Properties.ORIENTATION, Properties.VERTICAL_DIRECTION
    );

    private static final float[] PITCHES = {0f, 90f, -90f};

    public static boolean isOriented(BlockState state) {
        for (Property<?> p : ORIENTATION) if (state.contains(p)) return true;
        return false;
    }

    public static boolean orientationMatches(BlockState a, BlockState b) {
        if (a.getBlock() != b.getBlock()) return false;
        for (Property<?> p : ORIENTATION) {
            if (a.contains(p) && b.contains(p) && !a.get(p).equals(b.get(p))) return false;
        }
        return true;
    }

    public static Plan solve(BlockPos pos, BlockState target, ItemStack stack, double range, boolean airPlace) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) return null;

        float oldYaw = p.getYaw(), oldPitch = p.getPitch();
        Vec3d eye = p.getEyePos();
        try {
            for (Direction dir : Direction.values()) {
                BlockPos neighbor = pos.offset(dir);
                if (mc.world.getBlockState(neighbor).isReplaceable()) continue;
                Direction face = dir.getOpposite();

                double[] ys = dir.getAxis() == Direction.Axis.Y
                    ? new double[]{dir == Direction.UP ? 1.0 : 0.0}
                    : new double[]{0.25, 0.75};

                for (double hy : ys) {
                    Vec3d hit = new Vec3d(
                        pos.getX() + 0.5 + dir.getOffsetX() * 0.5,
                        pos.getY() + hy,
                        pos.getZ() + 0.5 + dir.getOffsetZ() * 0.5
                    );
                    if (eye.distanceTo(hit) > range) continue;
                    Plan plan = tryRotations(p, pos, target, stack, new BlockHitResult(hit, face, neighbor, false));
                    if (plan != null) return plan;
                }
            }

            if (airPlace && eye.distanceTo(Vec3d.ofCenter(pos)) <= range) {
                for (double hy : new double[]{0.25, 0.75}) {
                    Vec3d hit = new Vec3d(pos.getX() + 0.5, pos.getY() + hy, pos.getZ() + 0.5);
                    Plan plan = tryRotations(p, pos, target, stack, new BlockHitResult(hit, Direction.UP, pos, false));
                    if (plan != null) return plan;
                }
            }
        } finally {
            p.setYaw(oldYaw);
            p.setPitch(oldPitch);
        }
        return null;
    }

    private static Plan tryRotations(ClientPlayerEntity p, BlockPos pos, BlockState target, ItemStack stack, BlockHitResult hit) {
        for (float pitch : PITCHES) {
            for (int i = 0; i < 16; i++) {
                float yaw = i * 22.5f - 180f;
                p.setYaw(yaw);
                p.setPitch(pitch);
                ItemPlacementContext ctx = new ItemPlacementContext(p, Hand.MAIN_HAND, stack, hit);
                if (!ctx.getBlockPos().equals(pos)) return null;
                BlockState result = target.getBlock().getPlacementState(ctx);
                if (result != null && orientationMatches(result, target)) return new Plan(hit, yaw, pitch);
            }
        }
        return null;
    }
}
