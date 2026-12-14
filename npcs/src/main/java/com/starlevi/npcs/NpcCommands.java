package com.starlevi.npcs;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.starlevi.arena.game.Game;
import com.starlevi.arena.world.ArenaBuilder;
import com.starlevi.arena.world.ArenaData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;

/**
 * /npc agregar <cantidad>      entran NPCs de a uno, como jugadores
 * /npc quitar                  saca a todos los NPCs
 * /npc pausar | reanudar       los congela o los vuelve a activar
 * /npc letal <true|false>      si pueden matar a jugadores reales
 * /npc prueba [cantidad]       partida de prueba: los NPCs juegan en duos (vos jugas o miras en creativo)
 * /npc lista                   quienes son NPCs y que estan haciendo
 */
public final class NpcCommands {
    private NpcCommands() {
    }

    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("npc").requires(s -> s.hasPermission(2))
                .then(Commands.literal("agregar")
                        .then(Commands.argument("cantidad", IntegerArgumentType.integer(1, 40))
                                .executes(c -> {
                                    int n = IntegerArgumentType.getInteger(c, "cantidad");
                                    Bots.add(c.getSource().getServer(), n, 30);
                                    ok(c, "Entrando " + n + " NPCs de a uno.");
                                    return n;
                                })))
                .then(Commands.literal("quitar").executes(c -> {
                    int n = Bots.removeAll(c.getSource().getServer());
                    ok(c, "Se fueron " + n + " NPCs.");
                    return n;
                }))
                .then(Commands.literal("pausar").executes(c -> {
                    Bots.paused = true;
                    ok(c, "NPCs en pausa: quedan quietos.");
                    return 1;
                }))
                .then(Commands.literal("reanudar").executes(c -> {
                    Bots.paused = false;
                    ok(c, "NPCs activos.");
                    return 1;
                }))
                .then(Commands.literal("letal")
                        .then(Commands.argument("activo", BoolArgumentType.bool())
                                .executes(c -> {
                                    boolean on = BoolArgumentType.getBool(c, "activo");
                                    NpcConfig.LETHAL.set(on);
                                    ok(c, on ? "Los NPCs pueden matar a jugadores reales." : "Los NPCs ya no pueden matar a jugadores reales.");
                                    return 1;
                                })))
                .then(Commands.literal("prueba")
                        .executes(c -> test(c, 13))
                        .then(Commands.argument("cantidad", IntegerArgumentType.integer(1, 31))
                                .executes(c -> test(c, IntegerArgumentType.getInteger(c, "cantidad")))))
                .then(Commands.literal("lista").executes(NpcCommands::list)));
    }

    private static void ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), true);
    }

    private static int test(CommandContext<CommandSourceStack> c, int count) {
        MinecraftServer server = c.getSource().getServer();
        ServerLevel arena = server.getLevel(ArenaBuilder.DIMENSION);
        if (arena == null || !ArenaData.get(arena).generated) {
            c.getSource().sendFailure(Component.literal("Primero genera la arena con /arena generar"));
            return 0;
        }
        if (Game.state == Game.State.INTRO || Game.state == Game.State.RUNNING) {
            c.getSource().sendFailure(Component.literal("Ya hay una partida en curso: termina con /arena terminar"));
            return 0;
        }
        Game.withNpcs = true;
        int missing = Math.max(0, count - Bots.BOTS.size());
        Bots.add(server, missing, 4);
        int wait = missing * 4 + 60;
        CommandSourceStack src = c.getSource();
        Bots.later(server, wait, () -> {
            String err = Game.gather(arena);
            if (err != null) src.sendFailure(Component.literal(err));
            else src.sendSuccess(() -> Component.literal("Todos a la sala de espera. Empieza en 5 segundos."), true);
        });
        Bots.later(server, wait + 100, () -> {
            String err = Game.start(arena);
            if (err != null) src.sendFailure(Component.literal(err));
        });
        ok(c, "Partida de prueba con " + count + " NPCs. Si estas en creativo o espectador, miras; si no, jugas.");
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        MinecraftServer server = c.getSource().getServer();
        if (Bots.BOTS.isEmpty()) {
            ok(c, "No hay NPCs.");
            return 0;
        }
        StringBuilder sb = new StringBuilder("NPCs (" + Bots.BOTS.size() + (Bots.paused ? ", en pausa" : "") + "):");
        for (Bot b : Bots.BOTS.values()) {
            ServerPlayer p = server.getPlayerList().getPlayer(b.id);
            if (p == null) continue;
            sb.append("\n ").append(p.getGameProfile().getName()).append(": ")
                    .append(p.isSpectator() ? "eliminado" : b.mode.name().toLowerCase())
                    .append(" (").append((int) p.getHealth()).append(" de vida)");
        }
        String text = sb.toString();
        c.getSource().sendSuccess(() -> Component.literal(text).withStyle(ChatFormatting.GRAY), false);
        return Bots.BOTS.size();
    }
}
