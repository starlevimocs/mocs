package com.starlevi.arena;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;

/** Arena interior para los Hunger Games: generacion, loot y comandos. Corre en el servidor. */
@Mod(ArenaMod.ID)
public class ArenaMod {
    public static final String ID = "arena";

    public ArenaMod() {
        MinecraftForge.EVENT_BUS.addListener(ArenaCommands::register);
    }
}
