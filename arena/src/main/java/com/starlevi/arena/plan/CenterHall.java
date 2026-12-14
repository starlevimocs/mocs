package com.starlevi.arena.plan;

/**
 * Centro del mapa: un gran vestibulo de marmol con columnas, fortificaciones y el mejor loot.
 * Es simetrico en las cuatro direcciones.
 */
public class CenterHall extends Zone {
    public CenterHall() {
        super(10);
    }

    @Override public String name() { return "Gran vestibulo"; }
    @Override protected String floor() { return "doomsday_decoration:marble|minecraft:polished_diorite"; }
    @Override protected String wall() { return "sa_decor:dark_brick_wall|minecraft:bricks"; }
    @Override protected String ceiling() { return "sa_decor:ceiling_tile[facing=north]|minecraft:smooth_quartz"; }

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
    protected void generate() {
        // Un cuarto del salon, copiado en las cuatro direcciones
        for (int q = 0; q < 4; q++) {
            for (int x = 8; x < 64; x += 16) {
                for (int z = 8; z < 64; z += 16) {
                    if (x == 56 && z == 56) continue;
                    pillar(q, x, z);
                }
            }
        }
        // Anillo de sacos alrededor del centro, con 4 entradas
        for (int x = 1; x < L - 1; x++) {
            for (int z = 1; z < L - 1; z++) {
                double d = Math.hypot(x - 63.5, z - 63.5);
                double a = Math.toDegrees(Math.atan2(z - 63.5, x - 63.5));
                double m = ((a % 90) + 90) % 90;
                if (d > 14 && d < 15.3 && (m < 35 || m > 55)) set(x, 1, z, "sa_decor:sand_bag[type=double]|minecraft:mud_bricks", 0);
                if (d > 30 && d < 31.3 && (m > 15 && m < 30 || m > 60 && m < 75)) set(x, 1, z, "sa_decor:concrete_barrier_small[shape=straight]|minecraft:polished_andesite", 0);
            }
        }
        for (int x = 6; x < L - 4; x += 8) {
            for (int z = 6; z < L - 4; z += 8) {
                if (isAir(x, height, z)) {
                    set(x, height, z, "doomsday_decoration:fluorescentlamp_1|minecraft:air", 0);
                    light(x, height - 1, z, 14);
                }
            }
        }
        updateSurface();
        collectSpots(3);
    }

    private void pillar(int q, int x, int z) {
        int px = x, pz = z;
        for (int k = 0; k < q; k++) {
            int t = px;
            px = L - 1 - pz - 2;
            pz = t;
        }
        fill(px, 1, pz, px + 2, height, pz + 2, wall());
    }
}
