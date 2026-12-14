package com.starlevi.arena.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Una zona de 128 x 128 en su propio marco local, que despues se gira a su lugar en el mapa de 3 x 3.
 *
 * Marcos:
 *  - ESQUINA: (0, 0) es la esquina exterior; los lados x = 127 y z = 127 tocan zonas vecinas.
 *  - BORDE:   z = 0 es el exterior; x = 0 y x = 127 tocan esquinas; z = 127 toca el centro.
 *  - CENTRO:  los cuatro lados tocan zonas de borde.
 * Con estos marcos las aberturas de zonas vecinas caen en el mismo lugar del mapa.
 */
public abstract class Zone {
    public static final int L = 128;
    public static final int Y_MIN = -8, Y_MAX = 110;
    static final int YS = Y_MAX - Y_MIN + 1;

    public enum Frame { CORNER, EDGE, CENTER, NONE }

    /** Aberturas entre zonas, medidas desde el lado exterior. */
    static final int[] SIDE_OPENINGS = {22, 102};
    /** Aberturas de las zonas de borde hacia el centro (simetricas). */
    static final int[] CENTER_OPENINGS = {38, 86};
    static final int OPENING_WIDTH = 4, OPENING_HEIGHT = 3;

    public static final int WEAPON = 0, AMMO = 1, MEDICAL = 2, FOOD = 3, MISC = 4;

    public record Spot(int x, int y, int z, int facing) {
    }

    public record Chest(int x, int y, int z, int facing, int kind, int tier, String spec) {
    }

    protected Random rnd;
    public Frame frame;
    /** Cuartos de vuelta para pasar del marco local al mapa, y origen de la zona en el mapa. */
    public int rotation, originX, originZ;
    /** Altura del techo de la zona (lo mas alto que cierra la caja). */
    public final int height;
    final List<String> palette = new ArrayList<>();
    private final short[] blocks = new short[L * L * YS];
    private final byte[] facings = new byte[L * L * YS];
    private final boolean[] written = new boolean[L * L];
    /** Altura del suelo caminable de cada columna. */
    public final int[][] surface = new int[L][L];
    final List<Spot> spots = new ArrayList<>();
    public final List<Chest> chests = new ArrayList<>();
    public final List<int[]> spawns = new ArrayList<>();

    protected Zone(int height) {
        this.height = height;
        palette.add(null);
    }

    public abstract String name();

    /** Suelo, pared y techo del marco. */
    protected abstract String floor();

    protected abstract String wall();

    protected abstract String ceiling();

    /** Contenedor para cada tipo: arma, municion, medico, comida, varios. */
    public abstract String container(int kind);

    /** Arma el interior; el marco ya esta puesto y las aberturas se tallan despues. */
    protected abstract void generate();

    // ---------------------------------------------------------------- acceso

    private static int idx(int x, int y, int z) {
        return ((x * L) + z) * YS + (y - Y_MIN);
    }

    static boolean inside(int x, int y, int z) {
        return x >= 0 && z >= 0 && x < L && z < L && y >= Y_MIN && y <= Y_MAX;
    }

    void set(int x, int y, int z, String spec) {
        set(x, y, z, spec, -1);
    }

    void set(int x, int y, int z, String spec, int facing) {
        if (!inside(x, y, z)) return;
        int i = idx(x, y, z);
        blocks[i] = (short) (spec == null ? 0 : paletteId(spec));
        facings[i] = (byte) facing;
        written[x * L + z] = true;
    }

    void fill(int x1, int y1, int z1, int x2, int y2, int z2, String spec) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++)
                    set(x, y, z, spec);
    }

    public String get(int x, int y, int z) {
        return inside(x, y, z) ? palette.get(blocks[idx(x, y, z)]) : null;
    }

    public int facing(int x, int y, int z) {
        return facings[idx(x, y, z)];
    }

    private int paletteId(String spec) {
        int i = palette.indexOf(spec);
        if (i < 0) {
            palette.add(spec);
            i = palette.size() - 1;
        }
        return i;
    }

    boolean isAir(int x, int y, int z) {
        String s = get(x, y, z);
        return s == null || s.startsWith("minecraft:light[") || s.startsWith("minecraft:air")
                || s.equals("minecraft:grass") || s.startsWith("minecraft:tall_grass")
                || s.startsWith("minecraft:dandelion") || s.startsWith("minecraft:poppy") || s.startsWith("minecraft:cornflower")
                || s.startsWith("minecraft:oxeye_daisy") || s.startsWith("minecraft:azure_bluet");
    }

    /** Aire o agua: se puede pasar. */
    boolean clear(int x, int y, int z) {
        String s = get(x, y, z);
        return isAir(x, y, z) || (s != null && s.startsWith("minecraft:water"));
    }

    boolean solid(int x, int y, int z) {
        String s = get(x, y, z);
        return s != null && !isAir(x, y, z) && !s.contains("water");
    }

    /** Recalcula la superficie caminable de cada columna (el bloque firme mas alto con aire encima, bajo el techo). */
    void computeSurface(int maxY) {
        for (int x = 0; x < L; x++) {
            for (int z = 0; z < L; z++) {
                int s = Integer.MIN_VALUE;
                for (int y = Math.min(maxY, Y_MAX - 2); y >= Y_MIN; y--) {
                    String g = get(x, y, z);
                    boolean canopy = g != null && (g.contains("leaves") || g.contains("_log") || g.contains("power_pole") || g.contains("barrier"));
                    if (!canopy && solid(x, y, z) && clear(x, y + 1, z) && clear(x, y + 2, z)) {
                        s = y;
                        break;
                    }
                }
                surface[x][z] = s;
            }
        }
    }

    /** Por defecto el suelo es plano a la altura 0; las zonas con relieve lo cambian. */
    void updateSurface() {
        for (int x = 0; x < L; x++)
            for (int z = 0; z < L; z++)
                surface[x][z] = solid(x, 0, z) ? 0 : Integer.MIN_VALUE;
    }

    /** Se puede aparecer ahi: suelo firme, aunque haya agua poco profunda encima. */
    boolean standable(int x, int z) {
        if (x <= 0 || z <= 0 || x >= L - 1 || z >= L - 1) return false;
        int s = surface[x][z];
        if (s == Integer.MIN_VALUE) return false;
        String feet = get(x, s + 1, z);
        return (isAir(x, s + 1, z) || (feet != null && feet.startsWith("minecraft:water"))) && isAir(x, s + 2, z);
    }

    /** Se puede estar parado ahi. */
    boolean walkable(int x, int z) {
        if (x <= 0 || z <= 0 || x >= L - 1 || z >= L - 1) return false;
        int s = surface[x][z];
        if (s == Integer.MIN_VALUE) return false;
        String ground = get(x, s, z);
        return ground != null && !ground.contains("water") && isAir(x, s + 1, z) && isAir(x, s + 2, z);
    }

    /** Pega una estructura del mod original con la esquina menor de su caja (ya girada) en (x0, y0, z0). */
    void stamp(String name, int x0, int y0, int z0, int rot) {
        Template t = Template.get(name);
        if (t == null) return;
        rot &= 3;
        int w = (rot & 1) == 0 ? t.sx : t.sz;
        for (int i = 0; i < t.xs.length; i++) {
            String state = t.states.get(t.ids[i]);
            if (state.startsWith("minecraft:structure_void")) continue;
            // Marcadores de dibujos del mod original: sin su renderizado se ven como un bloque verde
            if (state.startsWith("arena:drawing_marker")) state = "minecraft:air";
            int x = t.xs[i], z = t.zs[i];
            int rx, rz;
            switch (rot) {
                case 1 -> { rx = t.sz - 1 - z; rz = x; }
                case 2 -> { rx = t.sx - 1 - x; rz = t.sz - 1 - z; }
                case 3 -> { rx = z; rz = t.sx - 1 - x; }
                default -> { rx = x; rz = z; }
            }
            String spec = state.startsWith("minecraft:air") || state.startsWith("minecraft:cave_air") ? null : Template.rotate(state, rot);
            set(x0 + rx, y0 + t.ys[i], z0 + rz, spec);
        }
    }

    // ---------------------------------------------------------------- marco

    public void build(long seed) {
        buildFrame(seed);
    }

    void buildFrame(long seed) {
        rnd = new Random(seed);
        for (int x = 0; x < L; x++) {
            for (int z = 0; z < L; z++) {
                set(x, 0, z, floor());
                set(x, height + 1, z, ceiling());
                if (x == 0 || z == 0 || x == L - 1 || z == L - 1) {
                    fill(x, 1, z, x, height, z, wall());
                }
            }
        }
        generate();
        for (Opening o : openings()) {
            carve(o);
        }
        updateSurface();
        decorate();
        updateSurface();
        findSpots();
    }

    record Opening(int x, int z, int dx, int dz) {
    }

    /** Aberturas segun el marco: (x, z) es el primer bloque, (dx, dz) apunta hacia afuera de la zona. */
    List<Opening> openings() {
        List<Opening> list = new ArrayList<>();
        switch (frame) {
            case CORNER -> {
                for (int o : SIDE_OPENINGS) {
                    list.add(new Opening(L - 1, o, 1, 0));
                    list.add(new Opening(o, L - 1, 0, 1));
                }
            }
            case EDGE -> {
                for (int o : SIDE_OPENINGS) {
                    list.add(new Opening(0, o, -1, 0));
                    list.add(new Opening(L - 1, o, 1, 0));
                }
                for (int o : CENTER_OPENINGS) list.add(new Opening(o, L - 1, 0, 1));
            }
            case NONE -> {
            }
            case CENTER -> {
                for (int o : CENTER_OPENINGS) {
                    list.add(new Opening(o, 0, 0, -1));
                    list.add(new Opening(o, L - 1, 0, 1));
                    list.add(new Opening(0, o, -1, 0));
                    list.add(new Opening(L - 1, o, 1, 0));
                }
            }
        }
        return list;
    }

    /** Abertura de 4 x 3 en la pared y un vestibulo despejado de 7 bloques hacia adentro. */
    private void carve(Opening o) {
        for (int w = 0; w < OPENING_WIDTH; w++) {
            int px = o.x + (o.dx == 0 ? w : 0), pz = o.z + (o.dz == 0 ? w : 0);
            for (int d = 0; d <= 7; d++) {
                int vx = px - o.dx * d, vz = pz - o.dz * d;
                if (vx < 0 || vz < 0 || vx >= L || vz >= L) continue;
                int top = d == 0 ? OPENING_HEIGHT : Math.min(height, OPENING_HEIGHT + 2);
                fill(vx, 1, vz, vx, top, vz, null);
                fill(vx, Y_MIN, vz, vx, -1, vz, "minecraft:stone");
                set(vx, 0, vz, floor());
                if (d == 0) {
                    // dintel: la pared sigue arriba de la abertura
                    fill(vx, OPENING_HEIGHT + 1, vz, vx, height, vz, wall());
                }
            }
        }
    }

    /** Busca el lugar caminable mas cercano a (x, z) con un poco de espacio alrededor. */
    int[] nearestWalkable(int x, int z) {
        for (int r = 0; r < 60; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int px = x + dx, pz = z + dz;
                    if (standable(px, pz) && standable(px + 1, pz) && standable(px, pz + 1) && standable(px - 1, pz) && standable(px, pz - 1)) {
                        return new int[]{px, surface[px][pz] + 1, pz};
                    }
                }
            }
        }
        return new int[]{x, 1, z};
    }

    /** Candidatos a contenedor: caminable, con algo solido atras y espacio adelante. */
    void collectSpots(int every) {
        spots.clear();
        int[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (int x = 2; x < L - 2; x++) {
            for (int z = 2; z < L - 2; z++) {
                if (!walkable(x, z) || rnd.nextInt(every) != 0 || nearOpening(x, z)) continue;
                int y = surface[x][z] + 1;
                for (int f = 0; f < 4; f++) {
                    int bx = x - dirs[f][0], bz = z - dirs[f][1];
                    int fx = x + dirs[f][0], fz = z + dirs[f][1];
                    if (solid(bx, y, bz) && solid(bx, y + 1, bz) && walkable(fx, fz) && surface[fx][fz] == surface[x][z]) {
                        spots.add(new Spot(x, y, z, f));
                        break;
                    }
                }
            }
        }
    }

    boolean nearOpening(int x, int z) {
        for (Opening o : openings()) {
            if (Math.abs(x - o.x) <= 9 && Math.abs(z - o.z) <= 9) return true;
        }
        return false;
    }

    /** Lugares para contenedores; las zonas con pasillos angostos lo cambian. */
    void findSpots() {
        collectSpots(2);
    }

    /** Detalles de Survivor Arsenal que tira la zona (papeles, vidrios...). Vacio = ninguno. */
    String[] props() {
        return new String[]{"sa_decor:paper_props", "sa_decor:dirty_props"};
    }

    int propCount() {
        return 45;
    }

    /** Papeles, basura y vidrios rotos pegados a las paredes, sin tapar pasos. */
    void decorate() {
        String[] props = props();
        if (props.length == 0) return;
        int[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (int i = 0, tries = 0; i < propCount() && tries < propCount() * 40; tries++) {
            int x = 2 + rnd.nextInt(L - 4), z = 2 + rnd.nextInt(L - 4);
            if (!walkable(x, z) || nearOpening(x, z)) continue;
            int y = surface[x][z] + 1;
            boolean againstWall = false;
            for (int[] d : dirs) againstWall |= solid(x + d[0], y, z + d[1]) && solid(x + d[0], y + 1, z + d[1]);
            if (!againstWall) continue;
            set(x, y, z, props[rnd.nextInt(props.length)] + "[variant=" + rnd.nextInt(16) + "]|minecraft:air", rnd.nextInt(4));
            i++;
        }
    }

    /** Lampara opcional y luz invisible. */
    void light(int x, int y, int z, int level) {
        set(x, y, z, "minecraft:light[level=" + level + "]");
    }

    boolean written(int x, int z) {
        return written[x * L + z];
    }
}
