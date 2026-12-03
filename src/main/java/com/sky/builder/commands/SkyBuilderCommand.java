package com.sky.builder.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.sky.builder.modules.AutoBuilder;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.command.CommandSource;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;

import static com.mojang.brigadier.Command.SINGLE_SUCCESS;

public class SkyBuilderCommand extends Command {
    public SkyBuilderCommand() {
        super("skybuilder", "Controls the Sky Builder auto builder.", "sb");
    }

    @Override
    public void build(LiteralArgumentBuilder<CommandSource> builder) {
        builder.then(literal("origin").executes(ctx -> {
            AutoBuilder ab = Modules.get().get(AutoBuilder.class);
            ab.setOrigin(mc.player.getBlockPos());
            info("Origin set to %s. Re-enable auto-builder to apply.", mc.player.getBlockPos().toShortString());
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("load").then(argument("file", StringArgumentType.greedyString()).executes(ctx -> {
            String file = StringArgumentType.getString(ctx, "file");
            Modules.get().get(AutoBuilder.class).setSchematic(file);
            info("Schematic set to %s. Re-enable auto-builder to load it.", file);
            return SINGLE_SUCCESS;
        })));

        builder.then(literal("chest").executes(ctx -> {
            if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
                error("Look at your shulker chest first.");
                return SINGLE_SUCCESS;
            }
            Modules.get().get(AutoBuilder.class).setSupplyChest(hit.getBlockPos());
            info("Supply chest set to %s.", hit.getBlockPos().toShortString());
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("materials").executes(ctx -> {
            info("Materials still needed:\n%s", Modules.get().get(AutoBuilder.class).materialsReport());
            return SINGLE_SUCCESS;
        }));
    }
}
