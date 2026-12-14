package com.starlevi.npcs;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Nombres que parecen de jugadores reales. */
final class Names {
    private static final String[] BASES = {
            "Nahue", "Facu", "Mati", "Tomi", "Lauti", "Santi", "Juli", "Agus", "Benja", "Fran", "Lucho", "Nico",
            "Joaco", "Valen", "Thiago", "Bauti", "Mili", "Sofi", "Cami", "Pato", "Gonza", "Ema", "Leo", "Rodri",
            "Seba", "Fede", "Maxi", "Dante", "Kevin", "Brian", "Alex", "Uriel", "Ian", "Lucas", "Bruno", "Gaston",
            "Shadow", "Dark", "Wolf", "Ghost", "Pixel", "Toxic", "Neo", "Zero", "Frost", "Blaze", "Venom", "Nova",
            "Kira", "Ruso", "Pibe", "Tano", "Chino", "Negro", "Flaco", "Gordo", "Rata", "Pollo", "Tigre", "Zorro"};
    private static final String[] TAILS = {"YT", "MC", "pro", "gg", "uwu", "OP", "xd", "TV", "ok", "arg", "ttv", "real"};

    private Names() {
    }

    static String next(MinecraftServer server, RandomSource rnd, Set<String> taken) {
        Set<String> used = new HashSet<>(taken);
        for (var p : server.getPlayerList().getPlayers()) used.add(p.getGameProfile().getName().toLowerCase());
        List<? extends String> custom = NpcConfig.NAMES.get();
        for (int tries = 0; tries < 200; tries++) {
            String name;
            if (!custom.isEmpty() && tries < 100) {
                name = custom.get(rnd.nextInt(custom.size()));
            } else {
                name = make(rnd);
            }
            if (name.length() >= 3 && name.length() <= 16 && !used.contains(name.toLowerCase())) return name;
        }
        return "Player" + (1000 + rnd.nextInt(9000));
    }

    private static String make(RandomSource rnd) {
        String a = BASES[rnd.nextInt(BASES.length)];
        String b = BASES[rnd.nextInt(BASES.length)];
        String num = String.valueOf(rnd.nextInt(10) < 6 ? rnd.nextInt(100) : 2000 + rnd.nextInt(14));
        return switch (rnd.nextInt(9)) {
            case 0 -> a + num;
            case 1 -> "x" + a + "x";
            case 2 -> a + "_" + TAILS[rnd.nextInt(TAILS.length)];
            case 3 -> a.toLowerCase() + num;
            case 4 -> a + b;
            case 5 -> a + "_" + b.toLowerCase();
            case 6 -> "El" + a + num;
            case 7 -> a + "Gamer" + (rnd.nextBoolean() ? num : "");
            default -> a.toLowerCase() + "_" + num;
        };
    }
}
