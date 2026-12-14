package com.starlevi.npcs;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

@Mod(NpcsMod.ID)
public class NpcsMod {
    public static final String ID = "npcs";

    public NpcsMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, NpcConfig.SPEC);
        MinecraftForge.EVENT_BUS.addListener(NpcCommands::register);
    }
}
