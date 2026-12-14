package com.starlevi.arena.plan;

import java.util.ArrayList;
import java.util.List;

/**
 * Poolrooms: salas de azulejos con agua en el piso, salas gigantes y el gran salon de entrada de
 * 50 bloques de alto del mod original. Algunas zonas estan iluminadas y otras a oscuras.
 */
public class Poolrooms extends Zone {
    private static final String[] MEGA = {"16x16", "16x24", "16x32", "24x24", "24x32", "32x32"};

    private final int hallX, hallZ;

    /** El gran salon de entrada va en la celda (hallX, hallZ) de la grilla de 16 x 16. */
    public Poolrooms(int hallX, int hallZ) {
        super(6);
        this.hallX = hallX;
        this.hallZ = hallZ;
    }

    @Override
    String[] props() {
        return new String[0]; // las piletas estan limpias
    }

    @Override public String name() { return "Poolrooms"; }
    @Override protected String floor() { return "arena:pool_tiles"; }
    @Override protected String wall() { return "arena:pool_tiles"; }
    @Override protected String ceiling() { return "arena:pool_tiles"; }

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
        int n = 16;
        Noise light = new Noise(rnd.nextLong());
        boolean[][] skip = new boolean[n][n];
        List<int[]> rooms = new ArrayList<>();
        // El gran salon de entrada (32 x 32) en el medio
        rooms.add(new int[]{hallX, hallZ, 4, 4, -1});
        Level1.mark(skip, hallX, hallZ, 4);
        // Salas gigantes, separadas por al menos una celda
        for (int tries = 0; tries < 60 && rooms.size() < 6; tries++) {
            int type = rnd.nextInt(MEGA.length);
            String[] wh = MEGA[type].split("x");
            int w = Integer.parseInt(wh[0]) / 8, h = Integer.parseInt(wh[1]) / 8;
            if (rnd.nextBoolean()) { int t = w; w = h; h = t; }
            int x = 1 + rnd.nextInt(n - w - 1), z = 1 + rnd.nextInt(n - h - 1);
            boolean ok = true;
            for (int a = x - 1; a <= x + w && ok; a++) for (int b = z - 1; b <= z + h && ok; b++) ok = !skip[a][b];
            if (!ok) continue;
            rooms.add(new int[]{x, z, w, h, type});
            for (int a = x; a < x + w; a++) for (int b = z; b < z + h; b++) skip[a][b] = true;
        }
        Maze maze = new Maze(n, rnd, 0.25, skip);
        // Puertas angostas en algunas uniones, como en el original
        int[][] doors = new int[n][n];
        for (int[] e : maze.tree) {
            boolean alongX = e[2] > e[0];
            if (rnd.nextDouble() < (alongX ? 0.2 : 0.33)) {
                if (alongX) { doors[e[0]][e[1]] |= 4; doors[e[2]][e[3]] |= 1; }
                else { doors[e[0]][e[1]] |= 8; doors[e[2]][e[3]] |= 2; }
            }
        }
        for (int[] r : rooms) Level1.openAround(maze, r[0], r[1], 1); // al menos se abren los vecinos de la esquina
        for (int[] r : rooms) openRect(maze, r[0], r[1], r[2], r[3]);

        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                if (skip[cx][cz]) continue;
                String dir = light.sample(cx * 8, cz * 8, 40) > 0.42 ? "sky" : "dark";
                cell(dir, cx * 8, cz * 8, maze.wallsWithBorder(cx, cz), doors[cx][cz]);
            }
        }
        for (int[] r : rooms) {
            if (r[4] < 0) {
                stamp("poolrooms/entrance", r[0] * 8, -2, r[1] * 8, 0);
                continue;
            }
            String dir = light.sample(r[0] * 8, r[1] * 8, 40) > 0.42 ? "sky" : "dark";
            int w = r[2] * 8, h = r[3] * 8;
            boolean rotated = w > h; // las plantillas tienen X <= Z
            String size = Math.min(w, h) + "x" + Math.max(w, h);
            String name = pickExisting(dir, size);
            if (name != null) stamp(name, r[0] * 8, -2, r[1] * 8, rotated ? 3 : 0);
            // Pasos de 2 bloques hacia cada celda vecina
            for (int i = 0; i < r[3]; i++) {
                gap(r[0] * 8, r[1] * 8 + i * 8 + 3, true);
                gap(r[0] * 8 + w - 1, r[1] * 8 + i * 8 + 3, true);
            }
            for (int i = 0; i < r[2]; i++) {
                gap(r[0] * 8 + i * 8 + 3, r[1] * 8, false);
                gap(r[0] * 8 + i * 8 + 3, r[1] * 8 + h - 1, false);
            }
        }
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

    /** Hay pasarelas elevadas y agua poco profunda: se busca el piso firme desde arriba. */
    @Override
    void updateSurface() {
        computeSurface(3);
    }

    private String pickExisting(String dir, String size) {
        for (int tries = 0; tries < 6; tries++) {
            String name = "poolrooms/" + dir + "/megaroom_" + size + "_" + (1 + rnd.nextInt(3));
            if (Template.get(name) != null) return name;
        }
        String name = "poolrooms/sky/megaroom_" + size + "_1";
        return Template.get(name) != null ? name : null;
    }

    private void openRect(Maze maze, int x, int z, int w, int h) {
        for (int i = 0; i < h; i++) {
            if (x > 0) maze.open(new int[]{x - 1, z + i, x, z + i});
            if (x + w < maze.n) maze.open(new int[]{x + w - 1, z + i, x + w, z + i});
        }
        for (int i = 0; i < w; i++) {
            if (z > 0) maze.open(new int[]{x + i, z - 1, x + i, z});
            if (z + h < maze.n) maze.open(new int[]{x + i, z + h - 1, x + i, z + h});
        }
    }

    private void gap(int x, int z, boolean alongZ) {
        for (int w = 0; w < 2; w++) {
            int px = alongZ ? x : x + w, pz = alongZ ? z + w : z;
            fill(px, 1, pz, px, 3, pz, null);
            set(px, 0, pz, floor());
        }
    }

    private static int rotr(int v, int k) {
        k &= 3;
        return ((v >> k) | (v << (4 - k))) & 15;
    }

    private void cell(String dir, int x0, int z0, int walls, int doors) {
        Object[] r = Maze.roomFor(walls);
        String fam = (String) r[0];
        int rot = (Integer) r[1];
        String name;
        if (fam.equals("a")) {
            int[] map = {doors == 0 ? 0 : -1};
            switch (doors) {
                case 0 -> { name = "aroom_1"; rot = 0; }
                case 8 -> { name = "aroom_1door_1"; rot = 0; }
                case 4 -> { name = "aroom_1door_1"; rot = 3; }
                case 2 -> { name = "aroom_1door_1"; rot = 2; }
                case 1 -> { name = "aroom_1door_1"; rot = 1; }
                case 9 -> { name = "aroom_cornerdoor_1"; rot = 0; }
                case 3 -> { name = "aroom_cornerdoor_1"; rot = 1; }
                case 6 -> { name = "aroom_cornerdoor_1"; rot = 2; }
                case 12 -> { name = "aroom_cornerdoor_1"; rot = 3; }
                case 10 -> { name = "aroom_halldoor_1"; rot = 0; }
                case 5 -> { name = "aroom_halldoor_1"; rot = 1; }
                case 13 -> { name = "aroom_3door_1"; rot = 0; }
                case 11 -> { name = "aroom_3door_1"; rot = 1; }
                case 7 -> { name = "aroom_3door_1"; rot = 2; }
                case 14 -> { name = "aroom_3door_1"; rot = 3; }
                default -> { name = "aroom_4door_1"; rot = 0; }
            }
        } else {
            int t = rotr(doors & ~walls, rot);
            name = switch (fam) {
                case "b" -> switch (t) {
                    case 0 -> "broom_1";
                    case 1 -> "broom_1door_east_1";
                    case 4 -> "broom_1door_west_1";
                    case 8 -> "broom_1door_north_1";
                    case 9 -> "broom_2door_1_1";
                    case 12 -> "broom_2door_2_1";
                    case 5 -> "broom_2door_1";
                    default -> "broom_3door_1";
                };
                case "c" -> switch (t) {
                    case 0 -> "croom_1";
                    case 1 -> "croom_1door_1_1";
                    case 8 -> "croom_1door_2_1";
                    default -> "croom_2door_1";
                };
                case "d" -> switch (t) {
                    case 0 -> "droom_1";
                    case 2 -> "droom_1door_1_1";
                    case 8 -> "droom_1door_2_1";
                    default -> "droom_2door_1";
                };
                default -> t == 8 ? "eroom_door_1" : "eroom_1";
            };
        }
        String full = "poolrooms/" + dir + "/" + name;
        if (Template.get(full) == null) full = "poolrooms/sky/" + name;
        stamp(full, x0, 0, z0, rot);
    }
}
