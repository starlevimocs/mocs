package com.ejemplo.bodycam;

import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

@Mod(BodycamMod.ID)
public class BodycamMod {
    public static final String ID = "bodycam";

    public BodycamMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, BodycamConfig.SPEC);
    }
}
