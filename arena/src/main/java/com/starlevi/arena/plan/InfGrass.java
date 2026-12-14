package com.starlevi.arena.plan;

/**
 * Campo de Pasto Infinito del mod: llanura de pasto con filas de postes de luz, monolitos de
 * concreto de 100 bloques (uno con escalera por dentro) y pilares chicos. Va dentro de una caja
 * pintada de cielo, porque la arena no tiene cielo real.
 */
public class InfGrass extends Zone {
    private static final String SKY = "minecraft:light_blue_concrete";
    private static final String CLOUD = "minecraft:white_concrete";

    public InfGrass() {
        super(104);
    }

    @Override public String name() { return "Campo de Pasto"; }
    @Override protected String floor() { return "arena:dirt"; }
    @Override protected String wall() { return SKY; }
    @Override protected String ceiling() { return SKY; }

    @Override
    public String container(int kind) {
        return switch (kind) {
            case WEAPON -> "sa_decor:military_crate|minecraft:barrel";
            case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
            case MEDICAL -> "sa_decor:medicinal_crate|minecraft:barrel";
            case FOOD -> "sa_decor:food_crate|minecraft:barrel";
            default -> "sa_decor:oak_supply_crate|minecraft:barrel";
        };
    }

    @Override
    String[] props() {
        return new String[0];
    }

    @Override
    protected void generate() {
        Noise clouds = new Noise(rnd.nextLong());
        for (int x = 1; x < L - 1; x++) {
            for (int z = 1; z < L - 1; z++) {
                fill(x, Y_MIN, z, x, -1, z, "minecraft:dirt");
                if (rnd.nextDouble() < 0.45) set(x, 1, z, "minecraft:grass");
            }
        }
        // Cielo pintado con nubes
        for (int a = 0; a < L; a++) {
            for (int b = 0; b < L; b++) if (clouds.sample(a, b, 18) > 0.66) set(a, height + 1, b, CLOUD);
            for (int y = 20; y <= height; y++) {
                for (int[] p : new int[][]{{a, 0}, {a, L - 1}, {0, a}, {L - 1, a}}) {
                    if (clouds.sample(p[0] + p[1] * 0.7, y * 3, 14) > 0.7) set(p[0], y, p[1], CLOUD);
                }
            }
        }
        // Filas de postes de luz cada 21 bloques, como en el mod
        for (int row : new int[]{30 + rnd.nextInt(10), 85 + rnd.nextInt(10)}) {
            int offset = rnd.nextInt(10);
            for (int z = 6 + offset; z < L - 6; z += 21) stamp("inf_grass/utility_pole", row, 1, z, 0);
        }
        // Monolitos: varios lisos y uno con escalera
        int placed = 0;
        for (int tries = 0; tries < 80 && placed < 5; tries++) {
            int rot = rnd.nextInt(2);
            int w = rot == 0 ? 20 : 6, d = rot == 0 ? 6 : 20;
            int x = 14 + rnd.nextInt(L - 28 - w), z = 14 + rnd.nextInt(L - 28 - d);
            if (!clearArea(x - 4, z - 4, x + w + 4, z + d + 4)) continue;
            stamp(placed == 0 ? "inf_grass/exit" : "inf_grass/feature1", x, 1, z, rot);
            placed++;
        }
        for (int i = 0, tries = 0; i < 6 && tries < 60; tries++) {
            int x = 10 + rnd.nextInt(L - 20), z = 10 + rnd.nextInt(L - 20);
            if (!clearArea(x - 2, z - 2, x + 6, z + 6)) continue;
            stamp("inf_grass/feature3", x, 1, z, rnd.nextInt(4));
            i++;
        }
        // Luz de dia: fuentes invisibles a baja altura
        for (int x = 3; x < L - 2; x += 7) {
            for (int z = 3; z < L - 2; z += 7) {
                if (isAir(x, 6, z)) light(x, 6, z, 15);
            }
        }
    }

    private boolean clearArea(int x1, int z1, int x2, int z2) {
        for (int x = Math.max(1, x1); x <= Math.min(L - 2, x2); x++)
            for (int z = Math.max(1, z1); z <= Math.min(L - 2, z2); z++)
                for (int y = 1; y <= 3; y++) if (!isAir(x, y, z)) return false;
        return true;
    }
}
