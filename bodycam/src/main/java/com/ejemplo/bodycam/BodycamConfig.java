package com.ejemplo.bodycam;

import net.minecraftforge.common.ForgeConfigSpec;

/** Opciones en config/bodycam-client.toml */
public class BodycamConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.DoubleValue SHAKE;
    public static final ForgeConfigSpec.DoubleValue ROLL;
    public static final ForgeConfigSpec.DoubleValue LAG;
    public static final ForgeConfigSpec.BooleanValue SHADER;
    public static final ForgeConfigSpec.DoubleValue STEPS;
    public static final ForgeConfigSpec.DoubleValue BREATH;
    public static final ForgeConfigSpec.DoubleValue WIND;
    public static final ForgeConfigSpec.DoubleValue AMBIENCE;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        SHAKE = b.comment("Fuerza del temblor (0 = apagado)").defineInRange("temblor", 1.0, 0.0, 3.0);
        ROLL = b.comment("Inclinacion al girar y caminar de costado").defineInRange("inclinacion", 1.0, 0.0, 3.0);
        LAG = b.comment("Retraso de la camara al mover el mouse").defineInRange("retraso", 0.6, 0.0, 1.0);
        SHADER = b.comment("Filtro de lente, grano y vineta").define("filtro", true);
        STEPS = b.comment("Volumen de los pasos").defineInRange("pasos", 0.8, 0.0, 1.0);
        BREATH = b.comment("Volumen de la respiracion").defineInRange("respiracion", 0.8, 0.0, 1.0);
        WIND = b.comment("Volumen del aire al correr").defineInRange("viento", 0.35, 0.0, 1.0);
        AMBIENCE = b.comment("Volumen del ambiente (0 = apagado)").defineInRange("ambiente", 0.3, 0.0, 1.0);
        SPEC = b.build();
    }
}
