package com.starlevi.arena.plan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Plano de la arena, sin depender de Minecraft (asi se puede previsualizar como imagen).
 *
 * Es un edificio de 8x8 celdas de 16 bloques con simetria de rotacion de 90 grados: los cuatro
 * cuartos tienen la misma forma, la misma cobertura y el mismo loot, girados. Asi ninguna zona
 * de aparicion tiene ventaja. Cada cuarto se decora con otra tematica.
 */
public final class Layout {
    public static final int N = 8;
    public static final int S = 16;
    public static final int SIZE = N * S + 1;
    /** Altura libre entre piso y techo. */
    public static final int HEIGHT = 4;

    public static final int FREE = 0, WALL = 1, DOOR_X = 2, DOOR_Z = 3;

    /** Tematica por cuarto; el centro tiene la suya. */
    public static final int OFFICES = 0, HOSPITAL = 1, WAREHOUSE = 2, PARKING = 3, CENTER = 4;

    /** Tipos de contenedor. */
    public static final int WEAPON = 0, AMMO = 1, MEDICAL = 2, FOOD = 3, MISC = 4;

    public enum CellType { ROOM, CORRIDOR, CENTER, SPAWN }

    enum EdgeState { WALL, DOOR, OPEN, FULL }

    public final long seed;
    private final Random rnd;
    public final CellType[][] cells = new CellType[N][N];
    /** Nivel de luz de cada celda (0 = sin luces). */
    public final int[][] cellLight = new int[N][N];
    public final int[][] tiles = new int[SIZE][SIZE];
    private final boolean[][] reserved = new boolean[SIZE][SIZE];
    private final boolean[][] blocked = new boolean[SIZE][SIZE];
    public final List<Placement> placements = new ArrayList<>();
    /** Puntos de aparicion (x, z), 16 en total, 4 por cuarto. */
    public final List<int[]> spawns = new ArrayList<>();

    private final List<int[]> edges = new ArrayList<>();   // {x1, z1, x2, z2}
    private EdgeState[] edgeState;

    public Layout(long seed) {
        this.seed = seed;
        this.rnd = new Random(seed);
        build();
    }

    // ---------------------------------------------------------------- simetria

    private static int[] rotCell(int x, int z) {
        return new int[]{N - 1 - z, x};
    }

    private static int[] rotPoint(int x, int z) {
        return new int[]{SIZE - 1 - z, x};
    }

    private void setTileSym(int x, int z, int value) {
        for (int k = 0; k < 4; k++) {
            int v = value;
            if (k % 2 == 1 && (v == DOOR_X || v == DOOR_Z)) {
                v = v == DOOR_X ? DOOR_Z : DOOR_X;
            }
            tiles[x][z] = v;
            int[] p = rotPoint(x, z);
            x = p[0];
            z = p[1];
        }
    }

    private void setFlagSym(boolean[][] grid, int x, int z, boolean value) {
        for (int k = 0; k < 4; k++) {
            grid[x][z] = value;
            int[] p = rotPoint(x, z);
            x = p[0];
            z = p[1];
        }
    }

    private void addSym(Placement p) {
        for (int k = 0; k < 4; k++) {
            placements.add(p);
            p = p.rotate();
        }
    }

    /** Zona tematica de un bloque del plano. */
    public static int themeAt(int x, int z) {
        int cx = Math.min(N - 1, x / S);
        int cz = Math.min(N - 1, z / S);
        if ((cx == 3 || cx == 4) && (cz == 3 || cz == 4)) {
            return CENTER;
        }
        if (cx < 4 && cz < 4) return OFFICES;
        if (cx >= 4 && cz < 4) return HOSPITAL;
        if (cx >= 4) return WAREHOUSE;
        return PARKING;
    }

    /** 0 = centro, 3 = borde exterior. */
    public static int ring(int cx, int cz) {
        return (int) Math.max(Math.abs(cx - 3.5), Math.abs(cz - 3.5));
    }

    // ---------------------------------------------------------------- armado

    private void build() {
        // Celdas: centro 2x2, puntos de aparicion en el borde y algunos pasillos
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                cells[x][z] = CellType.ROOM;
            }
        }
        for (int x = 3; x <= 4; x++) {
            for (int z = 3; z <= 4; z++) {
                cells[x][z] = CellType.CENTER;
            }
        }
        chooseSpawnCells();
        List<int[]> candidates = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                if (cells[x][z] == CellType.ROOM && ring(x, z) >= 1) {
                    candidates.add(new int[]{x, z});
                }
            }
        }
        Collections.shuffle(candidates, rnd);
        for (int i = 0; i < 3 && i < candidates.size(); i++) {
            setCellSym(candidates.get(i)[0], candidates.get(i)[1], CellType.CORRIDOR);
        }
        // Luz: la mayoria iluminadas, algunas en penumbra y unas pocas oscuras (igual en los 4 cuartos)
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                double r = rnd.nextDouble();
                int light = r < 0.65 ? 13 : r < 0.88 ? 9 : 5;
                if (cells[x][z] == CellType.CENTER || cells[x][z] == CellType.SPAWN) light = 13;
                int cx = x, cz = z;
                for (int k = 0; k < 4; k++) {
                    cellLight[cx][cz] = light;
                    int[] c = rotCell(cx, cz);
                    cx = c[0];
                    cz = c[1];
                }
            }
        }

        // Paredes en todas las lineas de la grilla
        for (int i = 0; i < SIZE; i++) {
            for (int j = 0; j < SIZE; j++) {
                if (i % S == 0 || j % S == 0) {
                    tiles[i][j] = WALL;
                }
            }
        }

        connect();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                if (cells[x][z] == CellType.CORRIDOR) {
                    fillCorridor(x, z);
                }
            }
        }
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                switch (cells[x][z]) {
                    case CORRIDOR -> lightCorridor(x, z);
                    case CENTER -> planCenter(x, z);
                    case SPAWN -> planSpawn(x, z);
                    default -> planRoom(x, z);
                }
                decorate(x, z);
            }
        }
    }

    private void setCellSym(int x, int z, CellType type) {
        for (int k = 0; k < 4; k++) {
            cells[x][z] = type;
            int[] c = rotCell(x, z);
            x = c[0];
            z = c[1];
        }
    }

    /** Elige 4 celdas del borde por cuarto que dejen a los 16 duos lo mas separados posible. */
    private void chooseSpawnCells() {
        int[][] border = {{0, 3}, {0, 2}, {0, 1}, {0, 0}, {1, 0}, {2, 0}, {3, 0}};
        int[] best = null;
        double bestScore = -1;
        for (int a = 0; a < 7; a++)
            for (int b = a + 1; b < 7; b++)
                for (int c = b + 1; c < 7; c++)
                    for (int d = c + 1; d < 7; d++) {
                        List<double[]> pts = new ArrayList<>();
                        for (int i : new int[]{a, b, c, d}) {
                            int x = border[i][0], z = border[i][1];
                            for (int k = 0; k < 4; k++) {
                                pts.add(new double[]{x, z});
                                int[] r = rotCell(x, z);
                                x = r[0];
                                z = r[1];
                            }
                        }
                        // Puntaje: la distancia minima y, a igualdad, la suma de distancias al vecino mas cercano
                        double min = Double.MAX_VALUE, sum = 0;
                        for (int i = 0; i < pts.size(); i++) {
                            double nearest = Double.MAX_VALUE;
                            for (int j = 0; j < pts.size(); j++) {
                                if (i == j) continue;
                                nearest = Math.min(nearest, Math.hypot(pts.get(i)[0] - pts.get(j)[0], pts.get(i)[1] - pts.get(j)[1]));
                            }
                            min = Math.min(min, nearest);
                            sum += nearest;
                        }
                        double score = min * 1000 + sum;
                        if (score > bestScore) {
                            bestScore = score;
                            best = new int[]{a, b, c, d};
                        }
                    }
        for (int i : best) {
            int x = border[i][0], z = border[i][1];
            setCellSym(x, z, CellType.SPAWN);
            int px = x * S + 8, pz = z * S + 8;
            for (int k = 0; k < 4; k++) {
                spawns.add(new int[]{px, pz});
                int[] p = rotPoint(px, pz);
                px = p[0];
                pz = p[1];
            }
        }
    }

    // ---------------------------------------------------------------- conexiones

    private int edgeIndex(int x1, int z1, int x2, int z2) {
        if (x2 < x1 || z2 < z1) {
            int t = x1; x1 = x2; x2 = t;
            t = z1; z1 = z2; z2 = t;
        }
        for (int i = 0; i < edges.size(); i++) {
            int[] e = edges.get(i);
            if (e[0] == x1 && e[1] == z1 && e[2] == x2 && e[3] == z2) return i;
        }
        return -1;
    }

    private int rotEdge(int index) {
        int[] e = edges.get(index);
        int[] a = rotCell(e[0], e[1]), b = rotCell(e[2], e[3]);
        return edgeIndex(a[0], a[1], b[0], b[1]);
    }

    private EdgeState stateBetween(int x1, int z1, int x2, int z2) {
        if (x2 < 0 || z2 < 0 || x2 >= N || z2 >= N) return EdgeState.WALL;
        return edgeState[edgeIndex(x1, z1, x2, z2)];
    }

    private void connect() {
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                if (x + 1 < N) edges.add(new int[]{x, z, x + 1, z});
                if (z + 1 < N) edges.add(new int[]{x, z, x, z + 1});
            }
        }
        edgeState = new EdgeState[edges.size()];
        java.util.Arrays.fill(edgeState, EdgeState.WALL);

        // Orbitas: cada arista con sus 3 copias giradas
        boolean[] seen = new boolean[edges.size()];
        List<int[]> orbits = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) {
            if (seen[i]) continue;
            int[] orbit = new int[4];
            int e = i;
            for (int k = 0; k < 4; k++) {
                orbit[k] = e;
                seen[e] = true;
                e = rotEdge(e);
            }
            orbits.add(orbit);
        }

        int[] parent = new int[N * N];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        List<int[]> pending = new ArrayList<>();
        for (int[] orbit : orbits) {
            int[] e = edges.get(orbit[0]);
            if (cells[e[0]][e[1]] == CellType.CENTER && cells[e[2]][e[3]] == CellType.CENTER) {
                applyOrbit(orbit, EdgeState.FULL, 8, parent);
            } else {
                pending.add(orbit);
            }
        }
        // Arbol de expansion por orbitas: todo queda conectado y simetrico
        Collections.shuffle(pending, rnd);
        List<int[]> unused = new ArrayList<>();
        for (int[] orbit : pending) {
            if (joinsNew(orbit, parent)) {
                applyOrbit(orbit, passage(orbit), offset(orbit), parent);
            } else {
                unused.add(orbit);
            }
        }
        // Vueltas extra para que no haya callejones sin salida y se pueda flanquear
        for (int[] orbit : unused) {
            if (rnd.nextDouble() < 0.4) {
                applyOrbit(orbit, passage(orbit), offset(orbit), parent);
            }
        }
        // Algunas salas grandes: dos habitaciones unidas sin pared
        for (int[] orbit : orbits) {
            int[] e = edges.get(orbit[0]);
            if (edgeState[orbit[0]] != EdgeState.WALL && edgeState[orbit[0]] != EdgeState.FULL
                    && cells[e[0]][e[1]] == CellType.ROOM && cells[e[2]][e[3]] == CellType.ROOM
                    && rnd.nextDouble() < 0.2) {
                for (int idx : orbit) edgeState[idx] = EdgeState.FULL;
            }
        }
        // Tallar las aberturas
        for (int[] orbit : orbits) {
            EdgeState state = edgeState[orbit[0]];
            if (state == EdgeState.WALL) continue;
            int[] e = edges.get(orbit[0]);
            int o = touchesCorridor(e) || state == EdgeState.FULL ? 8 : offsets.getOrDefault(orbit[0], 8);
            carve(e, state, o);
        }
    }

    private final java.util.Map<Integer, Integer> offsets = new java.util.HashMap<>();

    private int offset(int[] orbit) {
        int o = touchesCorridor(edges.get(orbit[0])) ? 8 : 4 + rnd.nextInt(9);
        offsets.put(orbit[0], o);
        return o;
    }

    private boolean touchesCorridor(int[] e) {
        return cells[e[0]][e[1]] == CellType.CORRIDOR || cells[e[2]][e[3]] == CellType.CORRIDOR;
    }

    private EdgeState passage(int[] orbit) {
        int[] e = edges.get(orbit[0]);
        if (touchesCorridor(e) || cells[e[0]][e[1]] == CellType.CENTER || cells[e[2]][e[3]] == CellType.CENTER) {
            return EdgeState.OPEN;
        }
        return rnd.nextDouble() < 0.45 ? EdgeState.DOOR : EdgeState.OPEN;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) i = parent[i] = parent[parent[i]];
        return i;
    }

    private boolean joinsNew(int[] orbit, int[] parent) {
        for (int idx : orbit) {
            int[] e = edges.get(idx);
            if (find(parent, e[0] * N + e[1]) != find(parent, e[2] * N + e[3])) return true;
        }
        return false;
    }

    private void applyOrbit(int[] orbit, EdgeState state, int o, int[] parent) {
        for (int idx : orbit) {
            edgeState[idx] = state;
            int[] e = edges.get(idx);
            parent[find(parent, e[0] * N + e[1])] = find(parent, e[2] * N + e[3]);
        }
    }

    /** Talla la abertura de la arista representante; setTileSym copia a las otras tres. */
    private void carve(int[] e, EdgeState state, int o) {
        boolean alongX = e[2] > e[0]; // la pared es una linea x = constante
        int line = alongX ? e[2] * S : e[3] * S;
        int base = alongX ? e[1] * S : e[0] * S;
        int from = state == EdgeState.FULL ? 1 : state == EdgeState.OPEN ? o - 1 : o;
        int to = state == EdgeState.FULL ? 15 : state == EdgeState.OPEN ? o + 1 : o;
        for (int t = from; t <= to; t++) {
            int x = alongX ? line : base + t;
            int z = alongX ? base + t : line;
            setTileSym(x, z, state == EdgeState.DOOR ? (alongX ? DOOR_X : DOOR_Z) : FREE);
            // Delante y detras de la abertura no se pone nada
            for (int d = 1; d <= 2; d++) {
                if (alongX) {
                    setFlagSym(reserved, x - d, z, true);
                    setFlagSym(reserved, x + d, z, true);
                } else {
                    setFlagSym(reserved, x, z - d, true);
                    setFlagSym(reserved, x, z + d, true);
                }
            }
        }
        if (state == EdgeState.DOOR && rnd.nextDouble() < 0.5) {
            // Cartel de salida sobre la puerta, del lado de la celda menor
            int x = alongX ? line - 1 : base + o;
            int z = alongX ? base + o : line - 1;
            addSym(new Placement(x, HEIGHT, z, Piece.SIGN, alongX ? 3 : 0, 0, 0));
        }
    }

    // ---------------------------------------------------------------- pasillos

    private void fillCorridor(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        boolean n = stateBetween(cx, cz, cx, cz - 1) != EdgeState.WALL;
        boolean s = stateBetween(cx, cz, cx, cz + 1) != EdgeState.WALL;
        boolean w = stateBetween(cx, cz, cx - 1, cz) != EdgeState.WALL;
        boolean e = stateBetween(cx, cz, cx + 1, cz) != EdgeState.WALL;
        for (int lx = 1; lx < S; lx++) {
            for (int lz = 1; lz < S; lz++) {
                boolean core = lx >= 6 && lx <= 10 && lz >= 6 && lz <= 10;
                boolean armX = lz >= 6 && lz <= 10 && ((w && lx < 6) || (e && lx > 10));
                boolean armZ = lx >= 6 && lx <= 10 && ((n && lz < 6) || (s && lz > 10));
                if (!core && !armX && !armZ) {
                    setTileSym(x0 + lx, z0 + lz, WALL);
                }
            }
        }
    }

    private void lightCorridor(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        int[][] spots = {{8, 8}, {8, 2}, {8, 14}, {2, 8}, {14, 8}};
        for (int[] p : spots) {
            if (tiles[x0 + p[0]][z0 + p[1]] == FREE) {
                light(x0 + p[0], z0 + p[1], cellLight[cx][cz], p[0] == 8 ? 0 : 1);
            }
        }
    }

    // ---------------------------------------------------------------- habitaciones

    private int containerTier(int cx, int cz) {
        return 3 - ring(cx, cz); // 0 bajo ... 3 elite
    }

    private void planRoom(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        int archetype = rnd.nextInt(5);
        switch (archetype) {
            case 0 -> { // Columnas
                int[][] pillars = {{4, 4}, {11, 4}, {4, 11}, {11, 11}};
                for (int[] p : pillars) pillar(x0 + p[0], z0 + p[1], 2);
                scatter(cx, cz, 4 + rnd.nextInt(3));
            }
            case 1 -> { // Filas (cubiculos, camas, estanterias)
                boolean alongX = rnd.nextBoolean();
                for (int line : new int[]{4, 8, 12}) {
                    int start = 2 + rnd.nextInt(3);
                    int len = 4 + rnd.nextInt(5);
                    row(x0, z0, alongX, line, start, Math.min(14, start + len));
                }
            }
            case 2 -> { // Sala dividida en dos con una pared interna
                boolean alongX = rnd.nextBoolean();
                int gap = rnd.nextBoolean() ? 3 + rnd.nextInt(3) : 10 + rnd.nextInt(3);
                for (int t = 1; t < S; t++) {
                    if (t >= gap && t <= gap + 2) continue;
                    int x = alongX ? x0 + t : x0 + 8;
                    int z = alongX ? z0 + 8 : z0 + t;
                    tryWall(x, z);
                }
                scatter(cx, cz, 3 + rnd.nextInt(3));
            }
            case 3 -> { // Deposito: filas contra las paredes y una isla al medio
                boolean alongX = rnd.nextBoolean();
                row(x0, z0, alongX, 2, 2, 7);
                row(x0, z0, alongX, 14, 9, 14);
                for (int a = 6; a <= 9; a++) for (int b = 7; b <= 8; b++) {
                    tryBlock(alongX ? x0 + a : x0 + b, alongX ? z0 + b : z0 + a, Piece.COVER, rnd.nextInt(4));
                }
            }
            default -> scatter(cx, cz, 6 + rnd.nextInt(4)); // Desordenada
        }
        containers(cx, cz, roomKinds(ring(cx, cz)));
        roomLights(cx, cz);
    }

    private int[] roomKinds(int ring) {
        return switch (ring) {
            case 3 -> new int[]{WEAPON, rnd.nextBoolean() ? AMMO : MEDICAL, MISC};
            case 2 -> new int[]{WEAPON, AMMO, rnd.nextBoolean() ? MEDICAL : FOOD};
            default -> new int[]{WEAPON, AMMO, MEDICAL, MISC};
        };
    }

    private void planSpawn(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        // Zona libre de 5x5 donde aparece el duo
        for (int a = 6; a <= 10; a++) for (int b = 6; b <= 10; b++) setFlagSym(reserved, x0 + a, z0 + b, true);
        scatter(cx, cz, 4);
        containers(cx, cz, new int[]{WEAPON, FOOD});
        roomLights(cx, cz);
    }

    private void planCenter(int cx, int cz) {
        // La celda (3,3); las otras tres son copias giradas. El centro del mapa es su esquina (16,16).
        int x0 = cx * S, z0 = cz * S;
        pillar(x0 + 6, z0 + 6, 2);
        // Anillo de sacos alrededor del centro, con huecos para entrar
        for (int t = 9; t <= 15; t++) {
            if (t == 12 || t == 13) continue;
            tryBlock(x0 + t, z0 + 10, Piece.ROW, 0, 0);
            tryBlock(x0 + 10, z0 + t, Piece.ROW, 0, 1);
        }
        containers(cx, cz, new int[]{WEAPON, WEAPON, AMMO, MEDICAL, AMMO});
        roomLights(cx, cz);
    }

    private void pillar(int x, int z, int size) {
        for (int a = 0; a < size; a++) for (int b = 0; b < size; b++) tryWall(x + a, z + b);
    }

    private void row(int x0, int z0, boolean alongX, int line, int from, int to) {
        for (int t = from; t <= to; t++) {
            int x = alongX ? x0 + t : x0 + line;
            int z = alongX ? z0 + line : z0 + t;
            tryBlock(x, z, Piece.ROW, 0, alongX ? 0 : 1);
        }
    }

    private void scatter(int cx, int cz, int count) {
        int x0 = cx * S, z0 = cz * S;
        for (int i = 0, tries = 0; i < count && tries < 60; tries++) {
            int x = x0 + 2 + rnd.nextInt(13), z = z0 + 2 + rnd.nextInt(13);
            boolean pair = rnd.nextBoolean();
            if (tryBlock(x, z, Piece.COVER, rnd.nextInt(4))) {
                i++;
                if (pair) tryBlock(x + (rnd.nextBoolean() ? 1 : 0), z + (rnd.nextBoolean() ? 0 : 1), Piece.COVER, rnd.nextInt(4));
            }
        }
    }

    /** Contenedores contra las paredes, mirando hacia la sala y con espacio delante. */
    private void containers(int cx, int cz, int[] kinds) {
        int x0 = cx * S, z0 = cz * S;
        int tier = containerTier(cx, cz);
        List<int[]> spots = new ArrayList<>();
        for (int lx = 1; lx < S; lx++) {
            for (int lz = 1; lz < S; lz++) {
                int x = x0 + lx, z = z0 + lz;
                if (!free(x, z)) continue;
                int[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}}; // facing 0..3
                for (int f = 0; f < 4; f++) {
                    int bx = x - dirs[f][0], bz = z - dirs[f][1]; // atras: pared
                    int fx = x + dirs[f][0], fz = z + dirs[f][1]; // adelante: libre
                    if (tiles[bx][bz] == WALL && free(fx, fz)) {
                        spots.add(new int[]{x, z, f, fx, fz});
                        break;
                    }
                }
            }
        }
        Collections.shuffle(spots, rnd);
        int placed = 0;
        for (int[] s : spots) {
            if (placed >= kinds.length) break;
            if (!free(s[0], s[1]) || !free(s[3], s[4])) continue;
            if (!keepsConnected(s[0], s[1])) continue;
            setFlagSym(blocked, s[0], s[1], true);
            setFlagSym(reserved, s[3], s[4], true);
            addSym(new Placement(s[0], 1, s[1], Piece.CONTAINER, s[2], kinds[placed], tier));
            placed++;
        }
    }

    private void roomLights(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        int level = cellLight[cx][cz];
        int[][] spots = level >= 13 ? new int[][]{{4, 4}, {12, 4}, {4, 12}, {12, 12}, {8, 8}}
                : level >= 9 ? new int[][]{{5, 5}, {11, 11}}
                : new int[][]{{8, 8}};
        for (int[] p : spots) {
            int x = x0 + p[0], z = z0 + p[1];
            if (tiles[x][z] != FREE) {
                x++;
            }
            if (tiles[x][z] == FREE) {
                light(x, z, level, level <= 5 ? 2 : rnd.nextDouble() < 0.15 ? 1 : 0);
            }
        }
    }

    private void light(int x, int z, int level, int lampVariant) {
        addSym(new Placement(x, HEIGHT, z, Piece.LAMP, rnd.nextBoolean() ? 0 : 1, lampVariant, 0));
        addSym(new Placement(x, HEIGHT - 1, z, Piece.LIGHT, 0, level, 0));
    }

    /** Detalles sin bloquear el paso: papeles, sangre y vidrios contra las paredes, impactos y extintores. */
    private void decorate(int cx, int cz) {
        int x0 = cx * S, z0 = cz * S;
        int decals = 2 + rnd.nextInt(4);
        for (int i = 0, tries = 0; i < decals && tries < 40; tries++) {
            int x = x0 + 1 + rnd.nextInt(15), z = z0 + 1 + rnd.nextInt(15);
            if (free(x, z) && nearWall(x, z) && keepsConnected(x, z)) {
                setFlagSym(blocked, x, z, true);
                addSym(new Placement(x, 1, z, Piece.DECAL, rnd.nextInt(4), rnd.nextInt(16), 0));
                i++;
            }
        }
        if (rnd.nextDouble() < 0.6) {
            for (int tries = 0; tries < 30; tries++) {
                int x = x0 + 1 + rnd.nextInt(15), z = z0 + 1 + rnd.nextInt(15);
                int f = wallFacing(x, z);
                if (f >= 0 && free(x, z) && keepsConnected(x, z)) {
                    setFlagSym(blocked, x, z, true);
                    addSym(new Placement(x, 1, z, Piece.WALL_DECOR, f, rnd.nextInt(2), 0));
                    break;
                }
            }
        }
    }

    // ---------------------------------------------------------------- utilidades

    private boolean free(int x, int z) {
        return x > 0 && z > 0 && x < SIZE - 1 && z < SIZE - 1 && tiles[x][z] == FREE && !blocked[x][z] && !reserved[x][z];
    }

    private boolean nearWall(int x, int z) {
        return tiles[x + 1][z] == WALL || tiles[x - 1][z] == WALL || tiles[x][z + 1] == WALL || tiles[x][z - 1] == WALL;
    }

    /** Direccion hacia la sala si el bloque esta pegado a una pared, o -1. */
    private int wallFacing(int x, int z) {
        if (tiles[x][z + 1] == WALL) return 0;
        if (tiles[x - 1][z] == WALL) return 1;
        if (tiles[x][z - 1] == WALL) return 2;
        if (tiles[x + 1][z] == WALL) return 3;
        return -1;
    }

    private boolean tryBlock(int x, int z, Piece piece, int variant) {
        return tryBlock(x, z, piece, variant, rnd.nextInt(4));
    }

    private boolean tryBlock(int x, int z, Piece piece, int variant, int facing) {
        if (!free(x, z) || !keepsConnected(x, z)) return false;
        setFlagSym(blocked, x, z, true);
        addSym(new Placement(x, 1, z, piece, facing, variant, 0));
        return true;
    }

    private void tryWall(int x, int z) {
        if (free(x, z) && keepsConnected(x, z)) {
            setTileSym(x, z, WALL);
        }
    }

    /** Comprueba que bloquear (x, z) no deje partes de la celda sin acceso. */
    private boolean keepsConnected(int x, int z) {
        int cx = x / S, cz = z / S;
        int x0 = cx * S, z0 = cz * S;
        boolean[][] seen = new boolean[S + 1][S + 1];
        int total = 0, startX = -1, startZ = -1;
        for (int lx = 1; lx < S; lx++) {
            for (int lz = 1; lz < S; lz++) {
                int ax = x0 + lx, az = z0 + lz;
                if (walkable(ax, az) && !(ax == x && az == z)) {
                    total++;
                    if (startX < 0) {
                        startX = lx;
                        startZ = lz;
                    }
                }
            }
        }
        if (total == 0) return true;
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{startX, startZ});
        seen[startX][startZ] = true;
        int reached = 0;
        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            reached++;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int lx = p[0] + d[0], lz = p[1] + d[1];
                if (lx < 1 || lz < 1 || lx >= S || lz >= S || seen[lx][lz]) continue;
                int ax = x0 + lx, az = z0 + lz;
                if (!walkable(ax, az) || (ax == x && az == z)) continue;
                seen[lx][lz] = true;
                queue.add(new int[]{lx, lz});
            }
        }
        return reached == total;
    }

    private boolean walkable(int x, int z) {
        return tiles[x][z] == FREE && !blocked[x][z];
    }
}
