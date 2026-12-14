package com.starlevi.arena.plan;

/**
 * Nivel 324: un salon subterraneo gigante con columnas y lamparas colgantes, y en el medio la
 * estacion de servicio con su tienda, del mod original.
 */
public class Level324 extends Zone {
    private static final int SX = 40, SZ = 52; // estacion: 48 x 28

    public Level324() {
        super(44);
    }

    @Override public String name() { return "Nivel 324"; }
    @Override protected String floor() { return "arena:concrete11"; }
    @Override protected String wall() { return "arena:concrete11"; }
    @Override protected String ceiling() { return "arena:concrete11"; }

    @Override
    public String container(int kind) {
        return switch (kind) {
            case WEAPON -> "sa_decor:military_crate|minecraft:barrel";
            case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
            case MEDICAL -> "sa_decor:medicinal_crate|minecraft:barrel";
            case FOOD -> "sa_decor:food_crate|minecraft:barrel";
            default -> "sa_decor:tool_storage|minecraft:barrel";
        };
    }

    private boolean inStation(int x, int z, int margin) {
        return x >= SX - margin && x < SX + 48 + margin && z >= SZ - margin && z < SZ + 28 + margin;
    }

    @Override
    protected void generate() {
        // Ruta que cruza el salon
        for (int x = 1; x < L - 1; x++) for (int z = 20; z < 28; z++) set(x, 0, z, "arena:road");
        // Columnas de 4 x 4 cada 16 bloques
        for (int x = 16; x < L; x += 16) {
            for (int z = 16; z < L; z += 16) {
                if (inStation(x, z, 3)) continue;
                fill(x - 2, 1, z - 2, x + 1, height, z + 1, "arena:concrete11");
            }
        }
        // Lamparas colgantes del techo, pocas encendidas
        for (int x = 8; x < L; x += 16) {
            for (int z = 7; z < L; z += 16) {
                if (inStation(x, z, 2)) continue;
                boolean on = rnd.nextInt(3) == 0;
                stamp(on ? "level324/hanging_lamp_on" : "level324/hanging_lamp_off", x, 0, z, 0);
                fill(x, height + 1, z, x, Y_MAX, z, null);
                if (on) light(x, 3, z + 2, 14);
            }
        }
        // La estacion: su superficie (y 66 de la plantilla) queda al nivel del piso
        stamp("level324/gas_station", SX, -66, SZ, 0);
        // Postes de luz sobre la ruta
        for (int x = 9; x < L - 4; x += 21) stamp("inf_grass/utility_pole", x, 1, 29, 0);
        // Autos de Survivor Arsenal (un solo bloque con su colision), estacionados o abandonados
        String[] cars = {"sa_decor:sedan", "sa_decor:broken_sedan", "sa_decor:destroyed_sedan", "sa_decor:police_car",
                "sa_decor:broken_police_car", "sa_decor:pickup", "sa_decor:broken_pickup", "sa_decor:destroyed_van", "sa_decor:broken_van"};
        for (int i = 0, tries = 0; i < 12 && tries < 150; tries++) {
            int x = 6 + rnd.nextInt(L - 12), z = 6 + rnd.nextInt(L - 12);
            if (inStation(x, z, 5) || !areaClear(x - 3, z - 3, x + 3, z + 3) || nearOpening(x, z)) continue;
            set(x, 1, z, cars[rnd.nextInt(cars.length)] + "|minecraft:air", rnd.nextInt(4));
            // Reserva el lugar para que no se ponga nada encima ni al lado
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) if (dx != 0 || dz != 0) set(x + dx, 3, z + dz, "minecraft:light[level=0]");
            i++;
        }
        updateSurface();
    }

    @Override
    String[] props() {
        return new String[]{"sa_decor:garbage_props", "sa_decor:paper_props", "sa_decor:broken_glass"};
    }

    @Override
    int propCount() {
        return 70;
    }

    private boolean areaClear(int x1, int z1, int x2, int z2) {
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) if (!isAir(x, 1, z) || !isAir(x, 2, z)) return false;
        return true;
    }
}
