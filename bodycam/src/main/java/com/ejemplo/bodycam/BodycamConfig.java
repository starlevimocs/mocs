package com.ejemplo.bodycam;

import net.minecraftforge.common.ForgeConfigSpec;

/** Opciones en config/bodycam-client.toml */
public class BodycamConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.DoubleValue SHAKE;
    public static final ForgeConfigSpec.DoubleValue ROLL;
    public static final ForgeConfigSpec.DoubleValue LAG;
    public static final ForgeConfigSpec.BooleanValue SHADER;
    public static final ForgeConfigSpec.DoubleValue BLOOM;
    public static final ForgeConfigSpec.DoubleValue FOG;
    public static final ForgeConfigSpec.DoubleValue MOTION_BLUR;
    public static final ForgeConfigSpec.DoubleValue SHARPEN;
    public static final ForgeConfigSpec.BooleanValue STAMP;
    public static final ForgeConfigSpec.BooleanValue EXPOSURE;
    public static final ForgeConfigSpec.DoubleValue AO;
    public static final ForgeConfigSpec.DoubleValue LINES;
    public static final ForgeConfigSpec.DoubleValue GRAIN;
    public static final ForgeConfigSpec.BooleanValue WATER;
    public static final ForgeConfigSpec.DoubleValue STEPS;
    public static final ForgeConfigSpec.BooleanValue FREE_AIM;
    public static final ForgeConfigSpec.DoubleValue AIM_ZONE;
    public static final ForgeConfigSpec.DoubleValue RECENTER;
    public static final ForgeConfigSpec.DoubleValue FOLLOW;
    public static final ForgeConfigSpec.BooleanValue CROSSHAIR;
    public static final ForgeConfigSpec.DoubleValue BREATH;
    public static final ForgeConfigSpec.DoubleValue WIND;
    public static final ForgeConfigSpec.DoubleValue AMBIENCE;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        SHAKE = b.comment("Fuerza del temblor (0 = apagado)").defineInRange("temblor", 1.0, 0.0, 3.0);
        ROLL = b.comment("Inclinacion al girar y caminar de costado").defineInRange("inclinacion", 1.0, 0.0, 3.0);
        LAG = b.comment("Retraso de la camara al mover el mouse (solo sin punteria libre)").defineInRange("retraso", 0.6, 0.0, 1.0);
        SHADER = b.comment("Filtro de camara: lente, color, grano, niebla, resplandor y desenfoque").define("filtro", true);
        BLOOM = b.comment("Resplandor de las luces").defineInRange("resplandor", 0.6, 0.0, 2.0);
        FOG = b.comment("Aire cargado: lo lejano se oscurece").defineInRange("niebla", 0.5, 0.0, 3.0);
        MOTION_BLUR = b.comment("Desenfoque al girar la camara").defineInRange("desenfoque", 0.6, 0.0, 2.0);
        SHARPEN = b.comment("Nitidez artificial de camara").defineInRange("nitidez", 0.35, 0.0, 1.5);
        EXPOSURE = b.comment("Exposicion automatica al cambiar de luz").define("exposicion", true);
        AO = b.comment("Oclusion ambiental: rincones y uniones mas oscuros (0 = apagada)").defineInRange("oclusion", 0.8, 0.0, 2.0);
        GRAIN = b.comment("Cantidad de grano de la imagen (1 = el de antes, 0 = sin grano)").defineInRange("grano", 0.5, 0.0, 2.0);
        LINES = b.comment("Lineas de interferencia VHS (0 = apagadas)").defineInRange("lineas", 1.0, 0.0, 2.0);
        WATER = b.comment("Agua mas clara y luz ondulante bajo el agua").define("agua", true);
        STAMP = b.comment("Fecha, hora y nombre en la esquina").define("sello", true);
        FREE_AIM = b.comment("Punteria libre con armas de TACZ, arco y ballesta: el arma se mueve dentro de una zona y la camara la sigue")
                .define("punteria_libre", true);
        AIM_ZONE = b.comment("Tamano horizontal de la zona libre, en grados").defineInRange("zona_libre", 14.0, 0.0, 30.0);
        FOLLOW = b.comment("Cuanto acompana la camara al arma dentro de la zona (0 = quieta, 1 = sin zona)").defineInRange("seguimiento", 0.35, 0.0, 1.0);
        RECENTER = b.comment("Velocidad con la que la camara vuelve a centrarse en el arma").defineInRange("recentrado", 0.6, 0.0, 5.0);
        CROSSHAIR = b.comment("Mostrar la mira donde apunta el arma (false = sin mira)").define("mira", true);
        STEPS = b.comment("Volumen de los pasos").defineInRange("pasos", 0.8, 0.0, 1.0);
        BREATH = b.comment("Volumen de la respiracion").defineInRange("respiracion", 0.8, 0.0, 1.0);
        WIND = b.comment("Volumen del aire al correr").defineInRange("viento", 0.35, 0.0, 1.0);
        AMBIENCE = b.comment("Volumen del ambiente (0 = apagado)").defineInRange("ambiente", 0.3, 0.0, 1.0);
        SPEC = b.build();
    }
}
