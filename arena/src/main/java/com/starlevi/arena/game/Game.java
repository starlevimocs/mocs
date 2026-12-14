package com.starlevi.arena.game;

import com.starlevi.arena.world.ArenaBuilder;
import com.starlevi.arena.world.ArenaData;
import com.starlevi.arena.world.LightEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * La partida: sala de espera, duos, caida inicial, eliminaciones y ganador.
 *
 * Participan todos los jugadores conectados que no esten en creativo ni en espectador (el
 * organizador puede quedarse afuera poniendose en creativo).
 */
@Mod.EventBusSubscriber(modid = "arena")
public final class Game {
    public enum State { IDLE, LOBBY, INTRO, RUNNING, ENDED }

    private static final int FALL_MS = 7000;
    private static final int INTRO_TICKS = 155; // caida + un poco de negro

    public static State state = State.IDLE;
    /** Partida de prueba: los NPCs (etiqueta "npc") juegan en duos como cualquier jugador. */
    public static boolean withNpcs;
    public static final String NPC_TAG = "npc";
    private static final Map<UUID, UUID> partners = new HashMap<>();
    private static final Map<UUID, UUID> invites = new HashMap<>(); // invitado -> quien invita
    /** Duos de la partida en curso: numero de duo -> integrantes. */
    private static final Map<Integer, List<UUID>> duos = new LinkedHashMap<>();
    private static final Map<UUID, BlockPos> assigned = new HashMap<>();
    private static final Set<UUID> alive = new HashSet<>();
    private static int timer;

    private Game() {
    }

    // ---------------------------------------------------------------- duos

    public static UUID partner(UUID id) {
        return partners.get(id);
    }

    public static String invite(ServerPlayer from, ServerPlayer to) {
        if (from == to) return "No te podes invitar a vos mismo.";
        if (partners.containsKey(from.getUUID())) return "Ya tenes compañero. Usa /duo salir para cambiar.";
        if (partners.containsKey(to.getUUID())) return to.getGameProfile().getName() + " ya tiene compañero.";
        invites.put(to.getUUID(), from.getUUID());
        Component accept = Component.literal(" [Aceptar]").withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/duo aceptar")));
        to.sendSystemMessage(Component.literal(from.getGameProfile().getName() + " te invito a su duo.").append(accept));
        return null;
    }

    public static String accept(ServerPlayer player) {
        UUID from = invites.remove(player.getUUID());
        if (from == null) return "No tenes invitaciones.";
        if (partners.containsKey(from) || partners.containsKey(player.getUUID())) return "Alguno de los dos ya tiene compañero.";
        partners.put(from, player.getUUID());
        partners.put(player.getUUID(), from);
        ServerPlayer other = player.server.getPlayerList().getPlayer(from);
        if (other != null) other.sendSystemMessage(Component.literal(player.getGameProfile().getName() + " acepto: ahora son un duo.").withStyle(ChatFormatting.GREEN));
        return null;
    }

    public static void leave(ServerPlayer player) {
        UUID other = partners.remove(player.getUUID());
        if (other != null) {
            partners.remove(other);
            ServerPlayer p = player.server.getPlayerList().getPlayer(other);
            if (p != null) p.sendSystemMessage(Component.literal(player.getGameProfile().getName() + " dejo el duo."));
        }
    }

    // ---------------------------------------------------------------- etapas

    /** Lleva a todos los participantes a la sala de espera. */
    public static String gather(ServerLevel arena) {
        if (arena == null) return "Falta la dimension de la arena.";
        ArenaData data = ArenaData.get(arena);
        if (!data.generated) return "Primero genera la arena con /arena generar";
        for (ServerPlayer p : arena.getServer().getPlayerList().getPlayers()) {
            if (!participates(p)) continue;
            reset(p);
            p.setGameMode(GameType.ADVENTURE);
            p.teleportTo(arena, data.lobby.getX() + 0.5, data.lobby.getY(), data.lobby.getZ() + 0.5, 0, 0);
            p.sendSystemMessage(Component.literal("Sala de espera. Elegí compañero con /duo invitar <jugador>; los que queden solos se emparejan al azar.").withStyle(ChatFormatting.YELLOW));
        }
        state = State.LOBBY;
        return null;
    }

    public static String start(ServerLevel arena) {
        if (arena == null) return "Falta la dimension de la arena.";
        ArenaData data = ArenaData.get(arena);
        if (!data.generated) return "Primero genera la arena con /arena generar";
        if (state == State.INTRO || state == State.RUNNING) return "Ya hay una partida en curso.";
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer p : arena.getServer().getPlayerList().getPlayers()) if (participates(p)) players.add(p);
        if (players.size() < 2) return "Hacen falta al menos 2 jugadores (los que estan en creativo o espectador no juegan).";

        // Duos: los elegidos, y los que quedaron solos se juntan al azar
        duos.clear();
        assigned.clear();
        alive.clear();
        Set<UUID> placed = new HashSet<>();
        List<ServerPlayer> singles = new ArrayList<>();
        int n = 0;
        for (ServerPlayer p : players) {
            if (placed.contains(p.getUUID())) continue;
            UUID other = partners.get(p.getUUID());
            ServerPlayer mate = other == null ? null : arena.getServer().getPlayerList().getPlayer(other);
            if (mate != null && players.contains(mate)) {
                duos.put(++n, List.of(p.getUUID(), mate.getUUID()));
                placed.add(p.getUUID());
                placed.add(mate.getUUID());
            } else {
                singles.add(p);
            }
        }
        Collections.shuffle(singles);
        for (int i = 0; i < singles.size(); i += 2) {
            List<UUID> d = new ArrayList<>();
            d.add(singles.get(i).getUUID());
            if (i + 1 < singles.size()) d.add(singles.get(i + 1).getUUID());
            duos.put(++n, d);
        }
        if (duos.size() > data.spawns.size()) return "Hay " + duos.size() + " duos y solo " + data.spawns.size() + " apariciones.";

        // Equipos: sin nombres para los rivales, con fuego amigo
        ServerScoreboard board = arena.getServer().getScoreboard();
        for (PlayerTeam t : new ArrayList<>(board.getPlayerTeams())) if (t.getName().startsWith("arena_")) board.removePlayerTeam(t);
        List<BlockPos> spawns = new ArrayList<>(data.spawns);
        Collections.shuffle(spawns);
        ChatFormatting[] colors = {ChatFormatting.RED, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.GOLD, ChatFormatting.AQUA,
                ChatFormatting.LIGHT_PURPLE, ChatFormatting.YELLOW, ChatFormatting.DARK_AQUA};
        int i = 0;
        for (Map.Entry<Integer, List<UUID>> e : duos.entrySet()) {
            PlayerTeam team = board.addPlayerTeam("arena_" + e.getKey());
            team.setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
            team.setAllowFriendlyFire(true);
            team.setSeeFriendlyInvisibles(true);
            team.setColor(colors[e.getKey() % colors.length]);
            BlockPos spawn = spawns.get(i++);
            for (UUID id : e.getValue()) {
                ServerPlayer p = arena.getServer().getPlayerList().getPlayer(id);
                if (p == null) continue;
                board.addPlayerToTeam(p.getScoreboardName(), team);
                assigned.put(id, spawn);
                alive.add(id);
            }
        }

        // Todo listo: loot nuevo, luces encendidas y la caida
        ArenaBuilder.refill(arena);
        for (int z = 0; z < 9; z++) if (LightEvents.isDark(z)) LightEvents.setZone(arena, z, true);
        BlockPos c = data.center;
        for (UUID id : alive) {
            ServerPlayer p = arena.getServer().getPlayerList().getPlayer(id);
            if (p == null) continue;
            reset(p);
            p.setGameMode(GameType.SPECTATOR);
            double top = c.getY() + 150;
            p.teleportTo(arena, c.getX() + 0.5, top, c.getZ() + 0.5, 0, 80);
            ArenaNet.sendFall(p, new ArenaNet.Fall(c.getX() + 0.5, top, c.getY() + 2, c.getZ() + 0.5, FALL_MS));
        }
        state = State.INTRO;
        timer = INTRO_TICKS;
        return null;
    }

    public static void stop(MinecraftServer server) {
        state = State.IDLE;
        withNpcs = false;
        alive.clear();
        assigned.clear();
        ServerScoreboard board = server.getScoreboard();
        for (PlayerTeam t : new ArrayList<>(board.getPlayerTeams())) if (t.getName().startsWith("arena_")) board.removePlayerTeam(t);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || state != State.INTRO) return;
        if (--timer > 0) return;
        ServerLevel arena = event.getServer().getLevel(ArenaBuilder.DIMENSION);
        if (arena == null) return;
        for (UUID id : alive) {
            ServerPlayer p = event.getServer().getPlayerList().getPlayer(id);
            BlockPos spawn = assigned.get(id);
            if (p == null || spawn == null) continue;
            p.setGameMode(GameType.ADVENTURE);
            p.teleportTo(arena, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, p.getRandom().nextFloat() * 360, 0);
            giveFlashlight(p);
            title(p, Component.literal(zoneName(spawn)).withStyle(ChatFormatting.WHITE), Component.literal("Que sobreviva un solo duo").withStyle(ChatFormatting.GRAY));
        }
        state = State.RUNNING;
    }

    // ---------------------------------------------------------------- eliminaciones

    // LOWEST: despues de Visceral, que cancela la muerte cuando deja al jugador tirado "muriendose"
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (state == State.RUNNING && event.getEntity() instanceof ServerPlayer dead && dead.level().dimension() == ArenaBuilder.DIMENSION) {
            announceDeath(dead);
        }
        if (state != State.RUNNING || !(event.getEntity() instanceof ServerPlayer p) || !alive.remove(p.getUUID())) return;
        // Solo lo ven los que ya no juegan: a los que siguen vivos no les dice si murio un jugador o un NPC
        Component msg = Component.literal(p.getGameProfile().getName() + " fue eliminado. Quedan "
                + aliveDuos().size() + " duos.").withStyle(ChatFormatting.RED);
        for (ServerPlayer o : p.server.getPlayerList().getPlayers()) if (!alive.contains(o.getUUID())) o.sendSystemMessage(msg);
        checkWinner(p.server);
    }

    /** Cada muerte se nota: un cañonazo a lo lejos y todas las luces parpadean. */
    private static void announceDeath(ServerPlayer dead) {
        ServerLevel level = dead.serverLevel();
        com.starlevi.arena.world.LightEvents.deathFlash(level);
        for (ServerPlayer o : dead.server.getPlayerList().getPlayers()) {
            o.playNotifySound(net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE, net.minecraft.sounds.SoundSource.MASTER, 0.55f, 0.45f);
            if (o.level() == level) o.playNotifySound(com.starlevi.arena.ArenaSounds.LIGHTS_OUT.get(), net.minecraft.sounds.SoundSource.AMBIENT, 0.6f, 1.2f);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if ((state == State.RUNNING || state == State.ENDED) && assigned.containsKey(p.getUUID()) && !alive.contains(p.getUUID())) {
            spectate(p);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (state == State.RUNNING && event.getEntity() instanceof ServerPlayer p && alive.remove(p.getUUID())) checkWinner(p.server);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if ((state == State.RUNNING || state == State.INTRO) && event.getEntity() instanceof ServerPlayer p && !alive.contains(p.getUUID())
                && !p.getTags().contains(NPC_TAG)) {
            spectate(p);
        }
    }

    private static void spectate(ServerPlayer p) {
        ServerLevel arena = p.server.getLevel(ArenaBuilder.DIMENSION);
        if (arena == null) return;
        BlockPos c = ArenaData.get(arena).center;
        p.setGameMode(GameType.SPECTATOR);
        p.teleportTo(arena, c.getX() + 0.5, c.getY() + 3, c.getZ() + 0.5, 0, 0);
    }

    public static int duosLeft() {
        return state == State.RUNNING || state == State.ENDED ? aliveDuos().size() : 0;
    }

    public static int playersLeft() {
        return state == State.RUNNING || state == State.ENDED ? alive.size() : 0;
    }

    private static Set<Integer> aliveDuos() {
        Set<Integer> left = new HashSet<>();
        for (Map.Entry<Integer, List<UUID>> e : duos.entrySet())
            for (UUID id : e.getValue()) if (alive.contains(id)) left.add(e.getKey());
        return left;
    }

    private static void checkWinner(MinecraftServer server) {
        Set<Integer> left = aliveDuos();
        if (left.size() > 1) return;
        state = State.ENDED;
        String names = "nadie";
        if (left.size() == 1) {
            List<String> n = new ArrayList<>();
            for (UUID id : duos.get(left.iterator().next())) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                n.add(p != null ? p.getGameProfile().getName() : "?");
            }
            names = String.join(" y ", n);
        }
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            title(p, Component.literal("Ganaron " + names).withStyle(ChatFormatting.GOLD), Component.literal("Fin de la partida").withStyle(ChatFormatting.GRAY));
        }
        server.getPlayerList().broadcastSystemMessage(Component.literal("¡Ganaron " + names + "!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
    }

    // ---------------------------------------------------------------- utilidades

    /** Sigue vivo en la partida en curso. */
    public static boolean isAlive(UUID id) {
        return alive.contains(id);
    }

    /** Jugo (o juega) la partida en curso. */
    public static boolean isAssigned(UUID id) {
        return assigned.containsKey(id);
    }

    private static boolean participates(ServerPlayer p) {
        if (p.getTags().contains(NPC_TAG) && !withNpcs) return false;
        return !p.isCreative() && !p.isSpectator() || (state == State.LOBBY && p.isSpectator());
    }

    private static void reset(ServerPlayer p) {
        p.getInventory().clearContent();
        p.removeAllEffects();
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(5);
        p.setExperienceLevels(0);
        p.setExperiencePoints(0);
        p.clearFire();
    }

    /** Todos arrancan con la misma linterna de Survivor Arsenal, con la bateria llena. */
    private static void giveFlashlight(ServerPlayer p) {
        net.minecraft.world.item.Item item = net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(
                new net.minecraft.resources.ResourceLocation("sa_combat", "flashlight"));
        if (item == null || item == net.minecraft.world.item.Items.AIR) return;
        net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(item);
        stack.getOrCreateTag().putInt("FlashlightBattery", 24000);
        p.getInventory().add(stack);
    }

    private static void title(ServerPlayer p, Component title, Component subtitle) {
        p.connection.send(new ClientboundSetTitlesAnimationPacket(10, 70, 20));
        p.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        p.connection.send(new ClientboundSetTitleTextPacket(title));
    }

    private static String zoneName(BlockPos pos) {
        int z = ArenaBuilder.zoneAt(pos);
        return z < 0 ? "" : com.starlevi.arena.plan.ArenaMap.ZONE_NAMES[z].replaceAll(" \\(.*\\)", "");
    }
}
