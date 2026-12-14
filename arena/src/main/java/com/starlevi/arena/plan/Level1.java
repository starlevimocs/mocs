package com.starlevi.arena.plan;

/**
 * Nivel 1, la Zona Habitable: galpones de concreto con canos y tubos fluorescentes, en celdas de 8.
 * Incluye una sala de columnas y un deposito del mod original.
 */
public class Level1 extends Zone {
    private static final int[] VARIANTS = {6, 24, 24, 12, 24}; // a, b, c, d, e

    public Level1() {
        super(4);
    }

    @Override public String name() { return "Nivel 1"; }
    @Override protected String floor() { return "arena:concrete6"; }
    @Override protected String wall() { return "arena:concrete11"; }
    @Override protected String ceiling() { return "arena:concrete9"; }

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
    String[] props() {
        return new String[]{"sa_decor:dirty_props", "sa_decor:garbage_props", "sa_decor:paper_props"};
    }

    @Override
    protected void generate() {
        int n = 16;
        boolean[][] skip = new boolean[n][n];
        boolean hall = rnd.nextBoolean();
        // La nave gigante del mod (48 x 80) o una sala de columnas y un deposito
        int hx = 1 + rnd.nextInt(n - 7), hz = 1 + rnd.nextInt(n - 11);
        int px = 2 + rnd.nextInt(4), pz = 2 + rnd.nextInt(10);
        int sx = 9 + rnd.nextInt(4), sz = 2 + rnd.nextInt(11);
        if (hall) {
            for (int a = hx; a < hx + 6; a++) for (int b = hz; b < hz + 10; b++) skip[a][b] = true;
        } else {
            mark(skip, px, pz, 3);
            mark(skip, sx, sz, 2);
        }
        Maze maze = new Maze(n, rnd, 0.35, skip);
        if (hall) {
            openRect(maze, hx, hz, 6, 10);
        } else {
            openAround(maze, px, pz, 3);
            openAround(maze, sx, sz, 2);
        }
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                if (skip[cx][cz]) continue;
                Object[] r = Maze.roomFor(maze.wallsWithBorder(cx, cz));
                String fam = (String) r[0];
                int variants = VARIANTS["abcde".indexOf(fam)];
                stamp("level1/" + fam + "room_" + (1 + rnd.nextInt(variants)), cx * 8, 0, cz * 8, (Integer) r[1]);
            }
        }
        if (hall) {
            stamp("level1/megaroom1", hx * 8, -1, hz * 8, 0);
            stamp("level1/light" + (1 + rnd.nextInt(6)), hx * 8, -1, hz * 8, 0);
            for (int i = 0; i < 10; i++) {
                doorway(hx * 8, hz * 8 + i * 8 + 3, true);
                doorway(hx * 8 + 47, hz * 8 + i * 8 + 3, true);
            }
            for (int i = 0; i < 6; i++) {
                doorway(hx * 8 + i * 8 + 3, hz * 8, false);
                doorway(hx * 8 + i * 8 + 3, hz * 8 + 79, false);
            }
        } else {
            stamp("level1/pillars", px * 8, -1, pz * 8, 0);
            stamp("level1/storage", sx * 8, -1, sz * 8, 0);
            for (int i = 0; i < 2; i++) {
                doorway(sx * 8, sz * 8 + i * 8 + 3, true);
                doorway(sx * 8 + 15, sz * 8 + i * 8 + 3, true);
                doorway(sx * 8 + i * 8 + 3, sz * 8, false);
                doorway(sx * 8 + i * 8 + 3, sz * 8 + 15, false);
            }
        }
        closeBorder();
    }

    static void openRect(Maze maze, int x, int z, int w, int h) {
        for (int i = 0; i < h; i++) {
            if (x > 0) maze.open(new int[]{x - 1, z + i, x, z + i});
            if (x + w < maze.n) maze.open(new int[]{x + w - 1, z + i, x + w, z + i});
        }
        for (int i = 0; i < w; i++) {
            if (z > 0) maze.open(new int[]{x + i, z - 1, x + i, z});
            if (z + h < maze.n) maze.open(new int[]{x + i, z + h - 1, x + i, z + h});
        }
    }

    static void mark(boolean[][] skip, int x, int z, int size) {
        for (int a = x; a < x + size; a++) for (int b = z; b < z + size; b++) skip[a][b] = true;
    }

    static void openAround(Maze maze, int x, int z, int size) {
        for (int i = 0; i < size; i++) {
            if (x > 0) maze.open(new int[]{x - 1, z + i, x, z + i});
            if (x + size < maze.n) maze.open(new int[]{x + size - 1, z + i, x + size, z + i});
            if (z > 0) maze.open(new int[]{x + i, z - 1, x + i, z});
            if (z + size < maze.n) maze.open(new int[]{x + i, z + size - 1, x + i, z + size});
        }
    }

    private void doorway(int x, int z, boolean alongZ) {
        for (int w = 0; w < 2; w++) {
            int px = alongZ ? x : x + w, pz = alongZ ? z + w : z;
            fill(px, 1, pz, px, 3, pz, null);
            set(px, 0, pz, floor());
        }
    }

    void closeBorder() {
        for (int t = 0; t < L; t++) {
            for (int y = 1; y <= height; y++) {
                set(0, y, t, wall());
                set(L - 1, y, t, wall());
                set(t, y, 0, wall());
                set(t, y, L - 1, wall());
            }
        }
        updateSurface();
    }
}
