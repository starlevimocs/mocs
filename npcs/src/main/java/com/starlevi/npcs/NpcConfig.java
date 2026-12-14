package com.starlevi.npcs;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

public final class NpcConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue LETHAL;
    public static final ForgeConfigSpec.DoubleValue MIN_HEALTH;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> NAMES;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> SKINS;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        LETHAL = b.comment("Si los NPCs pueden matar a jugadores reales. Entre NPCs siempre es letal.")
                .define("letal", false);
        MIN_HEALTH = b.comment("Sin letalidad: vida minima (en medios corazones) a la que un NPC puede dejar a un jugador real")
                .defineInRange("vida_minima", 4.0, 1.0, 19.0);
        NAMES = b.comment("Nombres para los NPCs. Vacio: se inventan nombres de jugador al azar.")
                .defineListAllowEmpty("nombres", List.of(), o -> o instanceof String s && s.matches("[A-Za-z0-9_]{3,16}"));
        SKINS = b.comment("Cuentas de Minecraft de las que se toma la skin (una al azar por NPC).",
                        "Vacio: cada NPC usa la skin de la cuenta que tenga su mismo nombre, si existe.")
                .defineListAllowEmpty("skins", List.of(), o -> o instanceof String s && s.matches("[A-Za-z0-9_]{3,16}"));
        SPEC = b.build();
    }

    private NpcConfig() {
    }
}
