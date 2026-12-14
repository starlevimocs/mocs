package com.starlevi.arena.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Laberinto de n x n celdas con vueltas extra. walls[x][z] usa los bits del mod original:
 * 8 = pared hacia +z, 4 = hacia +x, 2 = hacia -z, 1 = hacia -x.
 */
final class Maze {
    final int n;
    final int[][] walls;
    final boolean[][] skip;
    /** Aristas abiertas por el arbol de expansion (no las extra). */
    final List<int[]> tree = new ArrayList<>();

    Maze(int n, Random rnd, double extraOpen, boolean[][] skip) {
        this.n = n;
        this.skip = skip;
        walls = new int[n][n];
        for (int[] row : walls) java.util.Arrays.fill(row, 15);
        int[] parent = new int[n * n];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        List<int[]> edges = new ArrayList<>();
        for (int x = 0; x < n; x++)
            for (int z = 0; z < n; z++) {
                if (x + 1 < n) edges.add(new int[]{x, z, x + 1, z});
                if (z + 1 < n) edges.add(new int[]{x, z, x, z + 1});
            }
        Collections.shuffle(edges, rnd);
        List<int[]> rest = new ArrayList<>();
        for (int[] e : edges) {
            if (blocked(e)) continue;
            int a = find(parent, e[0] * n + e[1]), b = find(parent, e[2] * n + e[3]);
            if (a != b) {
                parent[a] = b;
                open(e);
                tree.add(e);
            } else {
                rest.add(e);
            }
        }
        for (int[] e : rest) {
            if (rnd.nextDouble() < extraOpen) open(e);
        }
    }

    private boolean blocked(int[] e) {
        return skip != null && (skip[e[0]][e[1]] || skip[e[2]][e[3]]);
    }

    void open(int[] e) {
        if (e[2] > e[0]) { // +x
            walls[e[0]][e[1]] &= ~4;
            walls[e[2]][e[3]] &= ~1;
        } else {           // +z
            walls[e[0]][e[1]] &= ~8;
            walls[e[2]][e[3]] &= ~2;
        }
    }

    /** Familia de sala (a, b, c, d, e) y giro segun las paredes, como en el mod original. */
    static Object[] roomFor(int walls) {
        return switch (walls) {
            case 0 -> new Object[]{"a", 0};
            case 8 -> new Object[]{"b", 2};
            case 4 -> new Object[]{"b", 1};
            case 2 -> new Object[]{"b", 0};
            case 1 -> new Object[]{"b", 3};
            case 12 -> new Object[]{"c", 1};
            case 9 -> new Object[]{"c", 2};
            case 6 -> new Object[]{"c", 0};
            case 3 -> new Object[]{"c", 3};
            case 10 -> new Object[]{"d", 1};
            case 5 -> new Object[]{"d", 0};
            case 14 -> new Object[]{"e", 1};
            case 7 -> new Object[]{"e", 0};
            case 11 -> new Object[]{"e", 3};
            case 13 -> new Object[]{"e", 2};
            default -> new Object[]{"a", 0};
        };
    }

    /** Paredes de la celda, cerrando siempre los lados del borde. */
    int wallsWithBorder(int x, int z) {
        int w = walls[x][z];
        if (x == 0) w |= 1;
        if (x == n - 1) w |= 4;
        if (z == 0) w |= 2;
        if (z == n - 1) w |= 8;
        return w;
    }

    boolean openToward(int x, int z, int bit) {
        return (walls[x][z] & bit) == 0;
    }

    private static int find(int[] p, int i) {
        while (p[i] != i) i = p[i] = p[p[i]];
        return i;
    }
}
