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
    public static final ForgeConfigSpec.BooleanValue FREE_AIM;
    public static final ForgeConfigSpec.DoubleValue AIM_ZONE;
    public static final ForgeConfigSpec.DoubleValue RECENTER;
    public static final ForgeConfigSpec.BooleanValue CROSSHAIR;
    public static final ForgeConfigSpec.DoubleValue BREATH;
    public static final ForgeConfigSpec.DoubleValue WIND;
    public static final ForgeConfigSpec.DoubleValue AMBIENCE;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        SHAKE = b.comment("Fuerza del temblor (0 = apagado)").defineInRange("temblor", 1.0, 0.0, 3.0);
        ROLL = b.comment("Inclinacion al girar y caminar de costado").defineInRange("inclinacion", 1.0, 0.0, 3.0);
        LAG = b.comment("Retraso de la camara al mover el mouse (solo sin punteria libre)").defineInRange("retraso", 0.6, 0.0, 1.0);
        SHADER = b.comment("Filtro de lente, grano y vineta").define("filtro", true);
        FREE_AIM = b.comment("Punteria libre: el arma se mueve dentro de una zona y la camara la sigue al llegar al borde")
                .define("punteria_libre", true);
        AIM_ZONE = b.comment("Tamano horizontal de la zona libre, en grados").defineInRange("zona_libre", 9.0, 0.0, 25.0);
        RECENTER = b.comment("Velocidad con la que la camara vuelve a centrarse en el arma").defineInRange("recentrado", 0.6, 0.0, 5.0);
        CROSSHAIR = b.comment("Mostrar la mira donde apunta el arma (false = sin mira)").define("mira", true);
        STEPS = b.comment("Volumen de los pasos").defineInRange("pasos", 0.8, 0.0, 1.0);
        BREATH = b.comment("Volumen de la respiracion").defineInRange("respiracion", 0.8, 0.0, 1.0);
        WIND = b.comment("Volumen del aire al correr").defineInRange("viento", 0.35, 0.0, 1.0);
        AMBIENCE = b.comment("Volumen del ambiente (0 = apagado)").defineInRange("ambiente", 0.3, 0.0, 1.0);
        SPEC = b.build();
    }
}
