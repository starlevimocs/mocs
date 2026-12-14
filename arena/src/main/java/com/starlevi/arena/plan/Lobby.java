package com.starlevi.arena.plan;

/** Sala de espera: una sala gigante del Nivel 0 cerrada, sin salidas, fuera del mapa. */
public class Lobby extends Zone {
    public static final int X0 = 40, Z0 = 40, SIZE = 48;

    public Lobby() {
        super(4);
    }

    @Override public String name() { return "Sala de espera"; }
    @Override protected String floor() { return "arena:carpet_block"; }
    @Override protected String wall() { return "arena:wall_block[bottom_wall=false]"; }
    @Override protected String ceiling() { return "arena:ceiling_tile"; }
    @Override public String container(int kind) { return null; }

    @Override
    public void build(long seed) {
        rnd = new java.util.Random(seed ^ 77);
        generate();
    }

    @Override
    protected void generate() {
        fill(X0, 0, Z0, X0 + SIZE - 1, 0, Z0 + SIZE - 1, floor());
        stamp("level0/megaroom4", X0, -2, Z0, 0);
        for (int x = X0; x < X0 + SIZE; x += 8)
            for (int z = Z0; z < Z0 + SIZE; z += 8)
                stamp(rnd.nextInt(3) == 0 ? "level0/roof2" : "level0/roof1", x, 5, z, rnd.nextInt(2));
        for (int t = -1; t <= SIZE; t++) {
            for (int y = 0; y <= 5; y++) {
                set(X0 - 1, y, Z0 + t, wall());
                set(X0 + SIZE, y, Z0 + t, wall());
                set(X0 + t, y, Z0 - 1, wall());
                set(X0 + t, y, Z0 + SIZE, wall());
            }
        }
        // Piso parejo en todo el salon
        for (int x = X0 + 1; x < X0 + SIZE - 1; x++)
            for (int z = Z0 + 1; z < Z0 + SIZE - 1; z++) {
                if (get(x, 0, z) == null) set(x, 0, z, floor());
            }
    }

    /** Centro de la sala, en coordenadas locales. */
    public int[] center() {
        return new int[]{X0 + SIZE / 2, 1, Z0 + SIZE / 2};
    }
}
