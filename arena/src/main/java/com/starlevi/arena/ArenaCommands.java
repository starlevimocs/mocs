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
 * /arena spawn <1-16>       lleva a un punto de aparicion
 * /arena loot               vuelve a llenar todos los contenedores
 * /arena info               semilla y cantidades
 */
public final class ArenaCommands {
    private ArenaCommands() {
    }

    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("arena").requires(s -> s.hasPermission(2))
                .then(Commands.literal("generar")
                        .executes(c -> generate(c, System.currentTimeMillis()))
                        .then(Commands.argument("semilla", LongArgumentType.longArg())
                                .executes(c -> generate(c, LongArgumentType.getLong(c, "semilla")))))
                .then(Commands.literal("ir").executes(ArenaCommands::goCenter))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("numero", IntegerArgumentType.integer(1, 16))
                                .executes(c -> goSpawn(c, IntegerArgumentType.getInteger(c, "numero")))))
                .then(Commands.literal("loot").executes(ArenaCommands::refill))
                .then(Commands.literal("info").executes(ArenaCommands::info)));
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
        c.getSource().sendSuccess(() -> Component.literal("Generando la arena (semilla " + seed + ")..."), true);
        long start = System.currentTimeMillis();
        int chests = ArenaBuilder.build(level, seed);
        long ms = System.currentTimeMillis() - start;
        c.getSource().sendSuccess(() -> Component.literal(
                "Arena lista en " + ms / 1000.0 + " s: " + chests + " contenedores. Usa /arena ir para entrar."), true);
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
