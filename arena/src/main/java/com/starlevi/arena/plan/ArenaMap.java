package com.starlevi.arena.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * El mapa completo: 3 x 3 zonas de 128 bloques (384 x 384). El centro es el gran vestibulo y
 * alrededor estan los ocho niveles. Cada zona se arma en su marco local y se gira a su lugar.
 */
public final class ArenaMap {
    public static final int SIZE = Zone.L * 3;
    public static final String[] TIER_NAMES = {"bajo", "medio", "alto", "elite"};
    /** Nombre de cada casilla, numeradas de 1 a 9 de izquierda a derecha y de arriba abajo. */
    public static final String[] ZONE_NAMES = {"Nivel 2", "Nivel 0 (oeste)", "Nivel 0 (este)", "Campo de Pasto (norte)",
            "Poolrooms (centro)", "Nivel 324", "Campo de Pasto (sur)", "Nivel 1 (oeste)", "Nivel 1 (este)"};

    public final long seed;
    public final Zone[] zones = new Zone[9];
    /** Sala de espera, fuera del mapa (al norte). */
    public final Lobby lobby = new Lobby();
    /** Puntos de aparicion en coordenadas del mapa: x, y, z. */
    public final List<int[]> spawns = new ArrayList<>();

    public ArenaMap(long seed) {
        this.seed = seed;
        place(0, 0, new Level2(), Zone.Frame.CORNER, 0);
        place(1, 0, new Level0(), Zone.Frame.EDGE, 0);
        place(2, 0, new Level0(), Zone.Frame.CORNER, 1);
        place(2, 1, new Level324(), Zone.Frame.EDGE, 1);
        place(2, 2, new Level1(), Zone.Frame.CORNER, 2);
        place(1, 2, new Level1(), Zone.Frame.EDGE, 2);
        place(0, 2, new InfGrass(), Zone.Frame.CORNER, 3);
        place(0, 1, new InfGrass(), Zone.Frame.EDGE, 3);
        place(1, 1, new Poolrooms(6, 6), Zone.Frame.CENTER, 0);
        for (int i = 0; i < 9; i++) {
            zones[i].build(seed * 31 + i);
        }
        lobby.frame = Zone.Frame.NONE;
        lobby.originX = Zone.L;
        lobby.originZ = -Zone.L - 40;
        lobby.build(seed);
        assignLoot();
        assignSpawns();
    }

    private void place(int gx, int gz, Zone zone, Zone.Frame frame, int rotation) {
        zone.frame = frame;
        zone.rotation = rotation;
        zone.originX = gx * Zone.L;
        zone.originZ = gz * Zone.L;
        zones[gz * 3 + gx] = zone;
    }

    /** Pasa coordenadas locales de una zona a coordenadas del mapa. */
    public static int[] toMap(Zone z, int lx, int lz) {
        int m = Zone.L - 1;
        int x, w;
        switch (z.rotation & 3) {
            case 1 -> { x = m - lz; w = lx; }
            case 2 -> { x = m - lx; w = m - lz; }
            case 3 -> { x = lz; w = m - lx; }
            default -> { x = lx; w = lz; }
        }
        return new int[]{z.originX + x, z.originZ + w};
    }

    private static int tierAt(int mx, int mz) {
        double d = Math.hypot(mx - SIZE / 2.0, mz - SIZE / 2.0);
        if (d < 56) return 3;
        if (d < 110) return 2;
        if (d < 170) return 1;
        return 0;
    }

    /**
     * Contenedores parejos: todas las zonas del mismo tipo de marco reciben la misma cantidad de
     * cada nivel de loot y la misma mezcla de tipos (armas, municion, medicos...).
     */
    private void assignLoot() {
        Map<Zone.Frame, int[]> targets = new EnumMap<>(Zone.Frame.class);
        targets.put(Zone.Frame.CORNER, new int[]{30, 22, 8, 0});
        targets.put(Zone.Frame.EDGE, new int[]{14, 26, 24, 0});
        targets.put(Zone.Frame.CENTER, new int[]{0, 0, 26, 36});
        targets.put(Zone.Frame.NONE, new int[]{0, 0, 0, 0});
        int[] kinds = {Zone.WEAPON, Zone.MEDICAL, Zone.AMMO, Zone.WEAPON, Zone.MEDICAL, Zone.AMMO, Zone.FOOD, Zone.MEDICAL, Zone.MISC};
        for (Zone.Frame frame : Zone.Frame.values()) {
            List<Zone> group = new ArrayList<>();
            for (Zone z : zones) if (z.frame == frame) group.add(z);
            int[] want = targets.get(frame).clone();
            // Cada nivel: lo que pide el objetivo, limitado por la zona con menos lugares
            List<List<List<Zone.Spot>>> byZone = new ArrayList<>();
            for (Zone z : group) {
                List<List<Zone.Spot>> tiers = new ArrayList<>();
                for (int t = 0; t < 4; t++) tiers.add(new ArrayList<>());
                for (Zone.Spot s : z.spots) {
                    int[] m = toMap(z, s.x(), s.z());
                    tiers.get(tierAt(m[0], m[1])).add(s);
                }
                for (List<Zone.Spot> l : tiers) Collections.shuffle(l, z.rnd);
                byZone.add(tiers);
                for (int t = 0; t < 4; t++) want[t] = Math.min(want[t], tiers.get(t).size());
            }
            for (int i = 0; i < group.size(); i++) {
                Zone z = group.get(i);
                int k = 0;
                for (int t = 3; t >= 0; t--) {
                    List<Zone.Spot> chosen = spread(byZone.get(i).get(t), want[t]);
                    for (Zone.Spot s : chosen) {
                        int kind = kinds[k++ % kinds.length];
                        z.chests.add(new Zone.Chest(s.x(), s.y(), s.z(), s.facing(), kind, t, z.container(kind)));
                    }
                }
            }
        }
    }

    /** Elige n lugares separados entre si al menos 6 bloques cuando se puede. */
    private static List<Zone.Spot> spread(List<Zone.Spot> spots, int n) {
        List<Zone.Spot> out = new ArrayList<>();
        for (int minGap : new int[]{7, 4, 0}) {
            for (Zone.Spot s : spots) {
                if (out.size() >= n) return out;
                if (out.contains(s)) continue;
                boolean ok = true;
                for (Zone.Spot o : out) ok &= Math.abs(o.x() - s.x()) + Math.abs(o.z() - s.z()) >= minGap;
                if (ok) out.add(s);
            }
        }
        return out;
    }

    /** Dos apariciones por zona exterior, en el mismo lugar relativo de cada marco. */
    private void assignSpawns() {
        for (Zone z : zones) {
            int[][] targets = switch (z.frame) {
                case CORNER -> new int[][]{{20, 64}, {64, 20}};
                case EDGE -> new int[][]{{32, 18}, {95, 18}};
                case CENTER, NONE -> new int[0][];
            };
            for (int[] t : targets) {
                int[] p = z.nearestWalkable(t[0], t[1]);
                z.spawns.add(p);
                int[] m = toMap(z, p[0], p[2]);
                spawns.add(new int[]{m[0], p[1], m[1]});
            }
        }
    }
}
