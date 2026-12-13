package com.ejemplo.bodycam;

import net.minecraftforge.common.ForgeConfigSpec;

/** Opciones en config/bodycam-client.toml */
public class BodycamConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.DoubleValue SHAKE;
    public static final ForgeConfigSpec.DoubleValue ROLL;
    public static final ForgeConfigSpec.DoubleValue LAG;
    public static final ForgeConfigSpec.BooleanValue SHADER;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        SHAKE = b.comment("Fuerza del temblor (0 = apagado)").defineInRange("temblor", 1.0, 0.0, 3.0);
        ROLL = b.comment("Inclinacion al girar y caminar de costado").defineInRange("inclinacion", 1.0, 0.0, 3.0);
        LAG = b.comment("Retraso de la camara al mover el mouse").defineInRange("retraso", 0.6, 0.0, 1.0);
        SHADER = b.comment("Filtro de lente, grano y vineta").define("filtro", true);
        SPEC = b.build();
    }
}
