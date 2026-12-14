package com.starlevi.arena.plan;

/**
 * Zona de habitaciones con los mods de decoracion (deposito militar u hospital): laberinto de
 * salas de 16 x 16 con cobertura, columnas y estanterias.
 */
public class Rooms extends Zone {
    public enum Theme { MILITARY, HOSPITAL }

    private final Theme theme;

    public Rooms(Theme theme) {
        super(5);
        this.theme = theme;
    }

    @Override public String name() { return theme == Theme.MILITARY ? "Deposito militar" : "Hospital"; }

    @Override
    protected String floor() {
        return theme == Theme.MILITARY ? "sa_decor:polished_concrete|minecraft:smooth_stone" : "sa_decor:cracked_white_tiles|minecraft:white_concrete";
    }

    @Override
    protected String wall() {
        return theme == Theme.MILITARY ? "sa_decor:cinder_block|minecraft:stone_bricks" : "minecraft:white_concrete";
    }

    @Override
    protected String ceiling() {
        return theme == Theme.MILITARY ? "sa_decor:polished_concrete|minecraft:gray_concrete" : "sa_decor:ceiling_tile[facing=north]|minecraft:smooth_quartz";
    }

    @Override
    public String container(int kind) {
        if (theme == Theme.MILITARY) {
            return switch (kind) {
                case WEAPON -> "sa_decor:military_crate|minecraft:barrel";
                case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
                case MEDICAL -> "sa_decor:medicinal_crate|minecraft:barrel";
                case FOOD -> "sa_decor:food_crate|minecraft:barrel";
                default -> "sa_decor:oak_supply_crate|minecraft:barrel";
            };
        }
        return switch (kind) {
            case WEAPON -> "sa_decor:handgun_case|minecraft:barrel";
            case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
            case MEDICAL -> "sa_decor:hospital_cabinet|minecraft:barrel";
            case FOOD -> "sa_decor:counter_cabinet|minecraft:barrel";
            default -> "sa_decor:medicinal_cabinet|minecraft:barrel";
        };
    }

    private String[] cover() {
        return theme == Theme.MILITARY
                ? new String[]{"sa_decor:sand_bag[type=double]|minecraft:mud_bricks", "sa_decor:oil_barrel|minecraft:barrel",
                "doomsday_decoration:goodsshelves|minecraft:bookshelf", "sa_decor:concrete_barrier_small[shape=straight]|minecraft:polished_andesite"}
                : new String[]{"doomsday_decoration:lockers|minecraft:iron_block", "doomsday_decoration:officepartitiondesk|minecraft:white_concrete",
                "doomsday_decoration:goodsshelves|minecraft:bookshelf", "doomsday_decoration:sofa|minecraft:white_wool"};
    }

    @Override
    protected void generate() {
        int n = 8;
        Maze maze = new Maze(n, rnd, 0.45, null);
        String[] cover = cover();
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                int x0 = cx * 16, z0 = cz * 16;
                // Paredes hacia -x y -z (la de +x/+z la pone la celda vecina o el marco)
                if (cx > 0) wallLine(x0, z0, true, maze.openToward(cx, cz, 1));
                if (cz > 0) wallLine(x0, z0, false, maze.openToward(cx, cz, 2));
                // Interior: una de cuatro formas
                int kind = rnd.nextInt(4);
                if (kind == 0) {
                    for (int[] p : new int[][]{{4, 4}, {11, 4}, {4, 11}, {11, 11}}) fill(x0 + p[0], 1, z0 + p[1], x0 + p[0] + 1, height, z0 + p[1] + 1, wall());
                } else if (kind == 1) {
                    boolean alongX = rnd.nextBoolean();
                    for (int line : new int[]{5, 10}) {
                        int start = 3 + rnd.nextInt(2), len = 5 + rnd.nextInt(4);
                        for (int t = start; t < start + len; t++) {
                            int x = alongX ? x0 + t : x0 + line, z = alongX ? z0 + line : z0 + t;
                            set(x, 1, z, cover[2], alongX ? 0 : 1);
                        }
                    }
                } else {
                    for (int i = 0; i < 6; i++) {
                        int x = x0 + 3 + rnd.nextInt(10), z = z0 + 3 + rnd.nextInt(10);
                        set(x, 1, z, cover[rnd.nextInt(cover.length)], rnd.nextInt(4));
                    }
                }
                // Luces
                String lamp = theme == Theme.MILITARY ? "doomsday_decoration:fluorescentlamp_2|minecraft:air" : "doomsday_decoration:fluorescentlamp_1|minecraft:air";
                int level = rnd.nextDouble() < 0.8 ? 13 : 7;
                for (int[] p : new int[][]{{8, 4}, {8, 12}}) {
                    if (isAir(x0 + p[0], height, z0 + p[1])) {
                        set(x0 + p[0], height, z0 + p[1], lamp, 1);
                        light(x0 + p[0], height - 1, z0 + p[1], level);
                    }
                }
            }
        }
        updateSurface();
        collectSpots(5);
    }

    /** Pared a lo largo de la linea x = x0 (alongZ) o z = z0, con una abertura si el laberinto conecta. */
    private void wallLine(int x0, int z0, boolean alongZ, boolean open) {
        int gap = 5 + rnd.nextInt(6);
        for (int t = 0; t <= 16; t++) {
            int x = alongZ ? x0 : x0 + t, z = alongZ ? z0 + t : z0;
            if (x >= L || z >= L) continue;
            if (open && t >= gap && t < gap + 3) {
                fill(x, 1, z, x, height, z, null);
                fill(x, 4, z, x, height, z, wall());
                continue;
            }
            fill(x, 1, z, x, height, z, wall());
        }
    }
}
