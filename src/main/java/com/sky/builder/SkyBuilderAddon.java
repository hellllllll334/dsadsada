package com.sky.builder;

import com.mojang.logging.LogUtils;
import com.sky.builder.commands.SkyBuilderCommand;
import com.sky.builder.modules.AutoBuilder;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.commands.Commands;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.item.Items;
import org.slf4j.Logger;

public class SkyBuilderAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("Sky Builder", Items.ELYTRA.getDefaultStack());

    @Override
    public void onInitialize() {
        LOG.info("Initializing Sky Builder");
        Modules.get().add(new AutoBuilder());
        Commands.add(new SkyBuilderCommand());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.sky.builder";
    }
}
