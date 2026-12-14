package com.starlevi.arena.plan;

/** Piezas abstractas del plano. Cada zona las traduce a bloques distintos. */
public enum Piece {
    /** Lampara de techo (variant 0 normal, 1 otra, 2 rota). */
    LAMP,
    /** Fuente de luz invisible (variant = nivel de luz). */
    LIGHT,
    /** Cobertura baja suelta (variant elige el modelo). */
    COVER,
    /** Cobertura en fila: escritorios, camas, sacos, barreras. */
    ROW,
    /** Contenedor con loot (variant = tipo, tier = nivel). */
    CONTAINER,
    /** Detalle en el piso: papeles, sangre, vidrios. */
    DECAL,
    /** Detalle en la pared: extintor, impactos de bala. */
    WALL_DECOR,
    /** Cartel de salida sobre una puerta. */
    SIGN
}
