package com.starlevi.arena.plan;

/**
 * Campo de pasto (dreamcore): colinas, arboles y postes de luz dentro de una caja gigante
 * pintada de cielo. Parece exterior, pero es todo artificial.
 */
public class GrassField extends Zone {
    private static final String SKY = "minecraft:light_blue_concrete";
    private static final String CLOUD = "minecraft:white_concrete";

    public GrassField() {
        super(40);
    }

    @Override public String name() { return "Campo de pasto"; }
    @Override protected String floor() { return "minecraft:grass_block"; }
    @Override protected String wall() { return SKY; }
    @Override protected String ceiling() { return SKY; }

    @Override
    public String container(int kind) {
        return switch (kind) {
            case WEAPON -> "sa_decor:military_crate|minecraft:barrel";
            case AMMO -> "sa_decor:ammo_box|minecraft:barrel";
            case MEDICAL -> "sa_decor:medicinal_crate|minecraft:barrel";
            case FOOD -> "sa_decor:food_crate|minecraft:barrel";
            default -> "sa_decor:oak_supply_crate|minecraft:barrel";
        };
    }

    @Override
    protected void generate() {
        Noise hills = new Noise(rnd.nextLong());
        Noise clouds = new Noise(rnd.nextLong());
        int[][] h = new int[L][L];
        for (int x = 1; x < L - 1; x++) {
            for (int z = 1; z < L - 1; z++) {
                int edge = Math.min(Math.min(x, z), Math.min(L - 1 - x, L - 1 - z));
                double f = smooth((edge - 6) / 22.0);
                h[x][z] = (int) Math.round(hills.sample(x, z, 34) * 10 * f);
                fill(x, Y_MIN, z, x, h[x][z] - 1, z, "minecraft:dirt");
                set(x, h[x][z], z, "minecraft:grass_block");
                double r = rnd.nextDouble();
                if (r < 0.32) set(x, h[x][z] + 1, z, "minecraft:grass");
                else if (r < 0.335) set(x, h[x][z] + 1, z, pick("minecraft:dandelion", "minecraft:oxeye_daisy", "minecraft:azure_bluet", "minecraft:cornflower"));
            }
        }
        // Cielo pintado: nubes en el techo y en las paredes
        for (int a = 0; a < L; a++) {
            for (int b = 0; b < L; b++) {
                if (clouds.sample(a, b, 18) > 0.66) set(a, height + 1, b, CLOUD);
            }
            for (int y = 12; y <= height; y++) {
                for (int[] p : new int[][]{{a, 0}, {a, L - 1}, {0, a}, {L - 1, a}}) {
                    if (clouds.sample(p[0] + p[1] * 0.7, y * 3, 14) > 0.7) set(p[0], y, p[1], CLOUD);
                }
            }
        }
        // Linea de postes de luz cruzando el campo
        for (int x = 10; x < L - 10; x += 14) {
            int z = 36 + (int) (Math.sin(x / 20.0) * 6);
            stamp("inf_grass/utility_pole", x, h[x][z] + 1, z, 0);
        }
        // Arboles: abedules sueltos
        for (int i = 0, tries = 0; i < 14 && tries < 200; tries++) {
            int x = 12 + rnd.nextInt(L - 24), z = 12 + rnd.nextInt(L - 24);
            if (get(x, h[x][z] + 1, z) != null && !isAir(x, h[x][z] + 1, z)) continue;
            tree(x, h[x][z] + 1, z);
            i++;
        }
        // Dos casitas blancas y una puerta sola en medio del campo
        house(28, 82, h);
        house(84, 26, h);
        loneDoor(64, 64, h);
        for (int i = 0; i < 3; i++) {
            int x = 15 + rnd.nextInt(L - 30), z = 15 + rnd.nextInt(L - 30);
            stamp("inf_grass/feature3", x, h[x][z] + 1, z, rnd.nextInt(4));
        }
        // Luz de dia: fuentes invisibles por encima del suelo
        for (int x = 3; x < L - 2; x += 7) {
            for (int z = 3; z < L - 2; z += 7) {
                light(x, h[x][z] + 6, z, 15);
            }
        }
        updateSurface();
        collectSpots(6);
    }

    @Override
    void updateSurface() {
        computeSurface(30);
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    private String pick(String... options) {
        return options[rnd.nextInt(options.length)];
    }

    private void tree(int x, int y, int z) {
        int tall = 5 + rnd.nextInt(3);
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dy = tall - 3; dy <= tall + 1; dy++) {
                    int r = dy > tall - 1 ? 1 : 2;
                    if (Math.abs(dx) <= r && Math.abs(dz) <= r && !(Math.abs(dx) == 2 && Math.abs(dz) == 2))
                        set(x + dx, y + dy, z + dz, "minecraft:birch_leaves[persistent=true]");
                }
        fill(x, y, z, x, y + tall - 1, z, "minecraft:birch_log[axis=y]");
    }

    private void house(int x0, int z0, int[][] h) {
        int base = 0;
        for (int x = x0; x < x0 + 9; x++) for (int z = z0; z < z0 + 7; z++) base = Math.max(base, h[x][z]);
        for (int x = x0; x < x0 + 9; x++) {
            for (int z = z0; z < z0 + 7; z++) {
                fill(x, Y_MIN, z, x, base, z, "minecraft:white_concrete");
                fill(x, base + 1, z, x, base + 5, z, null);
                boolean edge = x == x0 || z == z0 || x == x0 + 8 || z == z0 + 6;
                if (edge) fill(x, base + 1, z, x, base + 4, z, "minecraft:white_concrete");
                set(x, base + 5, z, "minecraft:smooth_quartz");
            }
        }
        // Ventanas y puerta
        set(x0 + 2, base + 2, z0, "minecraft:glass");
        set(x0 + 6, base + 2, z0, "minecraft:glass");
        set(x0 + 2, base + 2, z0 + 6, "minecraft:glass");
        set(x0 + 4, base + 1, z0 + 6, "sa_decor:cream_paneled_door[half=lower,hinge=left,open=false]|minecraft:birch_door[half=lower]", 2);
        set(x0 + 4, base + 2, z0 + 6, "sa_decor:cream_paneled_door[half=upper,hinge=left,open=false]|minecraft:birch_door[half=upper]", 2);
        for (int dz = 7; dz <= 9; dz++) for (int y = base + 1; y <= base + 3; y++) if (z0 + dz < L - 1) set(x0 + 4, y, z0 + dz, null);
        set(x0 + 4, base + 4, z0 + 3, "minecraft:light[level=13]");
        set(x0 + 1, base + 1, z0 + 1, "doomsday_decoration:sofa|minecraft:white_wool", 2);
    }

    private void loneDoor(int x, int z, int[][] h) {
        int y = h[x][z] + 1;
        fill(x - 1, y, z, x - 1, y + 2, z, "minecraft:white_concrete");
        fill(x + 1, y, z, x + 1, y + 2, z, "minecraft:white_concrete");
        set(x, y + 2, z, "minecraft:white_concrete");
        set(x, y, z, "sa_decor:mint_paneled_door[half=lower,hinge=left,open=false]|minecraft:birch_door[half=lower]", 2);
        set(x, y + 1, z, "sa_decor:mint_paneled_door[half=upper,hinge=left,open=false]|minecraft:birch_door[half=upper]", 2);
    }
}
