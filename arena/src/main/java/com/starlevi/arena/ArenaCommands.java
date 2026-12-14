package com.starlevi.arena;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.starlevi.arena.world.ArenaBuilder;
import com.starlevi.arena.world.ArenaData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;

/**
 * /arena generar [semilla]  construye la arena (borra la anterior)
 * /arena ir                 lleva al centro
 * /arena spawn <n>          lleva a un punto de aparicion
 * /arena loot               vuelve a llenar todos los contenedores
 * /arena info               semilla y cantidades
 * /arena sala               todos a la sala de espera
 * /arena empezar            arma los duos, caida inicial y cada duo a su aparicion
 * /arena terminar           termina la partida
 * /duo invitar|aceptar|salir   (cualquier jugador) armar el duo
 * /arena zonas              las 9 casillas numeradas
 * /arena apagon | encender  apaga o prende todas las luces de todas las salas
 * /arena luces apagar|encender <0-9>   apagon o luces por casilla (0 = todas)
 * /arena luces parpadeo <true|false>   parpadeos sueltos con sonido
 */
public final class ArenaCommands {
    private ArenaCommands() {
    }

    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        registerDuo(d);
        d.register(Commands.literal("arena").requires(s -> s.hasPermission(2))
                .then(Commands.literal("generar")
                        .executes(c -> generate(c, System.currentTimeMillis()))
                        .then(Commands.argument("semilla", LongArgumentType.longArg())
                                .executes(c -> generate(c, LongArgumentType.getLong(c, "semilla")))))
                .then(Commands.literal("ir").executes(ArenaCommands::goCenter))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("numero", IntegerArgumentType.integer(1, 32))
                                .executes(c -> goSpawn(c, IntegerArgumentType.getInteger(c, "numero")))))
                .then(Commands.literal("loot").executes(ArenaCommands::refill))
                .then(Commands.literal("info").executes(ArenaCommands::info))
                .then(Commands.literal("zonas").executes(ArenaCommands::zones))
                .then(Commands.literal("sala").executes(c -> result(c, com.starlevi.arena.game.Game.gather(arena(c)), "Todos a la sala de espera.")))
                .then(Commands.literal("empezar").executes(c -> result(c, com.starlevi.arena.game.Game.start(arena(c)), "¡Empieza la partida!")))
                .then(Commands.literal("terminar").executes(c -> {
                    com.starlevi.arena.game.Game.stop(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal("Partida terminada."), true);
                    return 1;
                }))
                .then(Commands.literal("apagon").executes(c -> lights(c, 0, false)))
                .then(Commands.literal("encender").executes(c -> lights(c, 0, true)))
                .then(Commands.literal("luces")
                        .then(Commands.literal("apagar")
                                .then(Commands.argument("zona", IntegerArgumentType.integer(0, 9))
                                        .executes(c -> lights(c, IntegerArgumentType.getInteger(c, "zona"), false))))
                        .then(Commands.literal("encender")
                                .then(Commands.argument("zona", IntegerArgumentType.integer(0, 9))
                                        .executes(c -> lights(c, IntegerArgumentType.getInteger(c, "zona"), true))))
                        .then(Commands.literal("parpadeo")
                                .then(Commands.argument("activo", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .executes(c -> {
                                            com.starlevi.arena.world.LightEvents.flicker = com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "activo");
                                            c.getSource().sendSuccess(() -> Component.literal("Parpadeo de luces: "
                                                    + (com.starlevi.arena.world.LightEvents.flicker ? "activado" : "desactivado")), true);
                                            return 1;
                                        })))));
    }

    private static ServerLevel arena(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getServer().getLevel(ArenaBuilder.DIMENSION);
        if (level == null) {
            c.getSource().sendFailure(Component.literal(
                    "No se encontro la dimension de la arena. Proba con un mundo nuevo."));
        }
        return level;
    }

    private static int generate(CommandContext<CommandSourceStack> c, long seed) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        if (ArenaBuilder.busy()) {
            c.getSource().sendFailure(Component.literal("Ya se esta construyendo la arena."));
            return 0;
        }
        CommandSourceStack source = c.getSource();
        ArenaBuilder.start(level, seed, msg -> source.sendSuccess(() -> msg, true));
        return 1;
    }

    private static int goCenter(CommandContext<CommandSourceStack> c) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        ArenaData data = ArenaData.get(level);
        if (!data.generated) {
            c.getSource().sendFailure(Component.literal("Primero genera la arena con /arena generar"));
            return 0;
        }
        return teleport(c, level, data.center);
    }

    private static int goSpawn(CommandContext<CommandSourceStack> c, int n) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        ArenaData data = ArenaData.get(level);
        if (data.spawns.size() < n) {
            c.getSource().sendFailure(Component.literal("Primero genera la arena con /arena generar"));
            return 0;
        }
        return teleport(c, level, data.spawns.get(n - 1));
    }

    private static int teleport(CommandContext<CommandSourceStack> c, ServerLevel level, BlockPos pos) {
        ServerPlayer player = c.getSource().getPlayer();
        if (player == null) return 0;
        player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player.getYRot(), 0);
        return 1;
    }

    private static int refill(CommandContext<CommandSourceStack> c) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        int n = ArenaBuilder.refill(level);
        c.getSource().sendSuccess(() -> Component.literal("Loot renovado en " + n + " contenedores."), true);
        return 1;
    }

    private static int result(CommandContext<CommandSourceStack> c, String error, String ok) {
        if (error != null) {
            c.getSource().sendFailure(Component.literal(error));
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal(ok), true);
        return 1;
    }

    private static void registerDuo(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("duo")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    java.util.UUID other = com.starlevi.arena.game.Game.partner(p.getUUID());
                    ServerPlayer mate = other == null ? null : c.getSource().getServer().getPlayerList().getPlayer(other);
                    String text = other == null ? "No tenes compañero. Usa /duo invitar <jugador>."
                            : "Tu compañero: " + (mate != null ? mate.getGameProfile().getName() : "(desconectado)");
                    c.getSource().sendSuccess(() -> Component.literal(text), false);
                    return 1;
                })
                .then(Commands.literal("invitar")
                        .then(Commands.argument("jugador", net.minecraft.commands.arguments.EntityArgument.player())
                                .executes(c -> result(c, com.starlevi.arena.game.Game.invite(c.getSource().getPlayerOrException(),
                                        net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "jugador")), "Invitacion enviada."))))
                .then(Commands.literal("aceptar")
                        .executes(c -> result(c, com.starlevi.arena.game.Game.accept(c.getSource().getPlayerOrException()), "Ahora son un duo.")))
                .then(Commands.literal("salir")
                        .executes(c -> {
                            com.starlevi.arena.game.Game.leave(c.getSource().getPlayerOrException());
                            c.getSource().sendSuccess(() -> Component.literal("Dejaste el duo."), false);
                            return 1;
                        })));
    }

    private static int zones(CommandContext<CommandSourceStack> c) {
        StringBuilder sb = new StringBuilder("Casillas (0 = todas):");
        for (int i = 0; i < 9; i++) {
            sb.append("\n ").append(i + 1).append(". ").append(com.starlevi.arena.plan.ArenaMap.ZONE_NAMES[i])
                    .append(com.starlevi.arena.world.LightEvents.isDark(i) ? " (apagada)" : "");
        }
        String text = sb.toString();
        c.getSource().sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int lights(CommandContext<CommandSourceStack> c, int zone, boolean on) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        for (int i = 0; i < 9; i++) {
            if (zone == 0 || zone == i + 1) com.starlevi.arena.world.LightEvents.setZone(level, i, on);
        }
        String what = zone == 0 ? "todo el mapa" : com.starlevi.arena.plan.ArenaMap.ZONE_NAMES[zone - 1];
        c.getSource().sendSuccess(() -> Component.literal((on ? "Luces encendidas en " : "Apagon en ") + what), true);
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> c) {
        ServerLevel level = arena(c);
        if (level == null) return 0;
        ArenaData data = ArenaData.get(level);
        c.getSource().sendSuccess(() -> Component.literal(data.generated
                ? "Arena: semilla " + data.seed + ", " + data.chests.size() + " contenedores, " + data.spawns.size() + " apariciones."
                : "La arena todavia no se genero."), false);
        return 1;
    }
}
