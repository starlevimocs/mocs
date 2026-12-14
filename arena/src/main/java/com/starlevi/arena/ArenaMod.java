package com.starlevi.arena;

import com.starlevi.arena.block.ArenaBlocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/** Arena de los Hunger Games: bloques de Found Footage, generacion del mapa, loot y comandos. */
@Mod(ArenaMod.ID)
public class ArenaMod {
    public static final String ID = "arena";

    public ArenaMod() {
        ArenaBlocks.register(FMLJavaModLoadingContext.get().getModEventBus());
        ArenaSounds.register(FMLJavaModLoadingContext.get().getModEventBus());
        MinecraftForge.EVENT_BUS.addListener(ArenaCommands::register);
        com.starlevi.arena.game.ArenaNet.register();
    }
}
