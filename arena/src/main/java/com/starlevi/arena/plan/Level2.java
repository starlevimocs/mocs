package com.starlevi.arena.plan;

/**
 * Nivel 2, Pipe Dreams: tuneles angostos de mantenimiento con canos, algunos iluminados y otros a
 * oscuras, excavados en concreto. Los tramos son los del mod original; se cruzan en una grilla.
 */
public class Level2 extends Zone {
    public Level2() {
        super(3);
    }

    @Override public String name() { return "Nivel 2"; }
    @Override protected String floor() { return "arena:concrete6"; }
    @Override protected String wall() { return "arena:concrete9"; }
    @Override protected String ceiling() { return "arena:concrete6"; }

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

    @Override
    protected void generate() {
        fill(1, 1, 1, L - 2, height, L - 2, "arena:concrete6");
        Noise lit = new Noise(rnd.nextLong());
        int n = 8;
        Maze maze = new Maze(n, rnd, 0.3, null);
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                int c0 = cx * 16 + 8, c1 = cz * 16 + 8;
                if (cz + 1 < n && maze.openToward(cx, cz, 8)) stamp(segment(lit, c0, c1), c0 - 1, 0, c1, 0);
                if (cx + 1 < n && maze.openToward(cx, cz, 4)) stamp(segment(lit, c0, c1), c0, 0, c1 - 1, 1);
            }
        }
        // Cruces: 3 x 3 libres en el centro de cada celda
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                int c0 = cx * 16 + 8, c1 = cz * 16 + 8;
                fill(c0 - 1, 1, c1 - 1, c0 + 2, height, c1 + 2, null);
                fill(c0 - 1, 0, c1 - 1, c0 + 2, 0, c1 + 2, floor());
                fill(c0 - 1, height + 1, c1 - 1, c0 + 2, height + 1, c1 + 2, ceiling());
                if (lit.sample(c0, c1, 30) > 0.45) light(c0, height, c1, 10);
            }
        }
        updateSurface();
    }

    @Override
    String[] props() {
        return new String[]{"sa_decor:dirty_props", "sa_decor:garbage_props"};
    }

    @Override
    int propCount() {
        return 0; // los tuneles son de un bloque: nada en el piso
    }

    /** Contenedores solo en las esquinas de los cruces, asi no tapan el tunel. */
    @Override
    void findSpots() {
        spots.clear();
        for (int cx = 0; cx < 8; cx++) {
            for (int cz = 0; cz < 8; cz++) {
                int c0 = cx * 16 + 8, c1 = cz * 16 + 8;
                int[][] corners = {{-1, -1, 2}, {2, -1, 2}, {-1, 2, 0}, {2, 2, 0}};
                for (int[] k : corners) {
                    int x = c0 + k[0], z = c1 + k[1];
                    if (walkable(x, z) && solid(x, 1, z + (k[1] < 0 ? -1 : 1)) && !nearOpening(x, z)) spots.add(new Spot(x, 1, z, k[2]));
                }
            }
        }
    }

    private String segment(Noise lit, int x, int z) {
        boolean on = lit.sample(x, z, 30) > 0.45;
        return "level2/" + (on ? "room" : "dark_room") + (1 + rnd.nextInt(18));
    }
}
