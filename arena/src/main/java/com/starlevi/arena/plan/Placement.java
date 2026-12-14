package com.starlevi.arena.plan;

/**
 * Una pieza del plano. x y z son relativos al origen de la arena (y = 0 es el piso).
 * facing: 0 norte, 1 este, 2 sur, 3 oeste.
 */
public record Placement(int x, int y, int z, Piece piece, int facing, int variant, int tier) {
    /** Gira 90 grados en sentido horario alrededor del centro de la arena. */
    public Placement rotate() {
        return new Placement(Layout.SIZE - 1 - z, y, x, piece, (facing + 1) & 3, variant, tier);
    }
}
