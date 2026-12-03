package com.sky.builder.util;

import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

public final class ShulkerUtils {
    private ShulkerUtils() {}

    public static boolean isShulker(ItemStack stack) {
        return stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock;
    }

    public static int countIn(ItemStack shulker, Item item) {
        if (!isShulker(shulker)) return 0;
        ContainerComponent container = shulker.get(DataComponentTypes.CONTAINER);
        if (container == null) return 0;
        return container.stream().filter(s -> s.isOf(item)).mapToInt(ItemStack::getCount).sum();
    }

    public static boolean isEmptyShulker(ItemStack stack) {
        if (!isShulker(stack)) return false;
        ContainerComponent container = stack.get(DataComponentTypes.CONTAINER);
        return container == null || container.stream().allMatch(ItemStack::isEmpty);
    }

    /** Total of {@code item} carried inside shulkers in the player's inventory. */
    public static int countInInventoryShulkers(PlayerEntity player, Item item) {
        int total = 0;
        for (int i = 0; i < 36; i++) total += countIn(player.getInventory().getStack(i), item);
        return total;
    }

    /** Inventory slot (0-35) of the shulker holding the most of {@code item}, or -1. */
    public static int findShulkerWith(PlayerEntity player, Item item) {
        int best = -1, bestCount = 0;
        for (int i = 0; i < 36; i++) {
            int c = countIn(player.getInventory().getStack(i), item);
            if (c > bestCount) {
                bestCount = c;
                best = i;
            }
        }
        return best;
    }
}
