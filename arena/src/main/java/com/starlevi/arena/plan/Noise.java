package com.starlevi.arena.plan;

import java.util.Random;

/** Ruido suave para colinas y nubes. */
final class Noise {
    private final double[] grid = new double[64 * 64];

    Noise(long seed) {
        Random r = new Random(seed);
        for (int i = 0; i < grid.length; i++) grid[i] = r.nextDouble();
    }

    private double at(int x, int z) {
        return grid[(x & 63) * 64 + (z & 63)];
    }

    private double value(double x, double z) {
        int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
        double fx = x - x0, fz = z - z0;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        double a = at(x0, z0) + (at(x0 + 1, z0) - at(x0, z0)) * fx;
        double b = at(x0, z0 + 1) + (at(x0 + 1, z0 + 1) - at(x0, z0 + 1)) * fx;
        return a + (b - a) * fz;
    }

    /** 0 a 1, con dos octavas. */
    double sample(double x, double z, double scale) {
        return value(x / scale, z / scale) * 0.7 + value(x / (scale / 2.5), z / (scale / 2.5)) * 0.3;
    }
}
