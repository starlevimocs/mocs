package com.starlevi.arena.plan;

/**
 * Nivel 0: los backrooms clasicos. Salas de 16 x 16 del mod original elegidas segun sus paredes,
 * techos de 8 x 8 con tubos fluorescentes y una sala gigante.
 */
public class Level0 extends Zone {
    public Level0() {
        super(4);
    }

    @Override public String name() { return "Nivel 0"; }
    @Override protected String floor() { return "arena:carpet_block"; }
    @Override protected String wall() { return "arena:wall_block[bottom_wall=false]"; }
    @Override protected String ceiling() { return "arena:ceiling_tile"; }

    @Override
    public String container(int kind) {
        return switch (kind) {
            case WEAPON -> "sa_decor:handgun_case|minecraft:barrel";
            case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
            case MEDICAL -> "sa_decor:medicinal_cabinet|minecraft:barrel";
            case FOOD -> "sa_decor:cardboard_box|minecraft:barrel";
            default -> "sa_decor:medium_cardboard_box|minecraft:barrel";
        };
    }

    @Override
    String[] props() {
        return new String[]{"sa_decor:paper_props", "sa_decor:dirty_props"};
    }

    @Override
    protected void generate() {
        int n = 8;
        boolean[][] mega = new boolean[n][n];
        int mx = 2 + rnd.nextInt(3), mz = 2 + rnd.nextInt(3);
        for (int x = mx; x < mx + 3; x++) for (int z = mz; z < mz + 3; z++) mega[x][z] = true;
        Maze maze = new Maze(n, rnd, 0.5, mega);
        // La sala gigante se conecta por los lados donde el laberinto llega
        for (int i = 0; i < 3; i++) {
            if (mx > 0) maze.open(new int[]{mx - 1, mz + i, mx, mz + i});
            if (mx + 3 < n) maze.open(new int[]{mx + 2, mz + i, mx + 3, mz + i});
            if (mz > 0) maze.open(new int[]{mx + i, mz - 1, mx + i, mz});
            if (mz + 3 < n) maze.open(new int[]{mx + i, mz + 2, mx + i, mz + 3});
        }

        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                if (mega[cx][cz]) continue;
                int w = maze.walls[cx][cz];
                // Las celdas del borde siempre tienen pared hacia afuera
                if (cx == 0) w |= 1;
                if (cx == n - 1) w |= 4;
                if (cz == 0) w |= 2;
                if (cz == n - 1) w |= 8;
                room(cx * 16, cz * 16, w);
            }
        }
        String megaName = "level0/megaroom" + new int[]{1, 2, 4, 5}[rnd.nextInt(4)];
        stamp(megaName, mx * 16, -2, mz * 16, rnd.nextInt(4));
        // Puertas en el contorno de la sala gigante donde el laberinto conecta
        for (int i = 0; i < 3; i++) {
            doorway(mx * 16, (mz + i) * 16 + 6, true);
            doorway((mx + 3) * 16 - 1, (mz + i) * 16 + 6, true);
            doorway((mx + i) * 16 + 6, mz * 16, false);
            doorway((mx + i) * 16 + 6, (mz + 3) * 16 - 1, false);
        }
        // Techos: placas de 8 x 8, una de cada cinco con tubos fluorescentes
        for (int x = 0; x < L; x += 8) {
            for (int z = 0; z < L; z += 8) {
                stamp(rnd.nextInt(5) == 0 ? "level0/roof2" : "level0/roof1", x, 5, z, rnd.nextInt(2));
            }
        }
        // El borde de la zona queda cerrado
        for (int t = 0; t < L; t++) {
            for (int y = 1; y <= 4; y++) {
                set(0, y, t, wall());
                set(L - 1, y, t, wall());
                set(t, y, 0, wall());
                set(t, y, L - 1, wall());
            }
        }
        for (int x = 0; x < L; x++) for (int z = 0; z < L; z++) if (get(x, 0, z) == null) set(x, 0, z, floor());
        updateSurface();
    }

    private void room(int x0, int z0, int walls) {
        Object[] r = Maze.roomFor(walls);
        stamp("level0/" + r[0] + "room_" + (1 + rnd.nextInt(8)), x0, 0, z0, (Integer) r[1]);
    }

    /** Abre un paso de 4 x 3 en una pared que corre a lo largo de z (alongZ) o de x. */
    private void doorway(int x, int z, boolean alongZ) {
        for (int w = 0; w < 4; w++) {
            int px = alongZ ? x : x + w, pz = alongZ ? z + w : z;
            fill(px, 1, pz, px, 3, pz, null);
            set(px, 0, pz, floor());
        }
    }
}
