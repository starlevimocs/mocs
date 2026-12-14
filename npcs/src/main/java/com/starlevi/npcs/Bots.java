package com.starlevi.npcs;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.logging.LogUtils;
import com.starlevi.arena.game.Game;
import com.starlevi.arena.world.ArenaBuilder;
import com.starlevi.arena.world.ArenaData;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Los NPCs: entran como jugadores, se manejan solos y salen. */
@Mod.EventBusSubscriber(modid = NpcsMod.ID)
public final class Bots {
    public static final String TAG = Game.NPC_TAG;
    static final Map<UUID, Bot> BOTS = new LinkedHashMap<>();
    static boolean paused;
    private static final RandomSource RND = RandomSource.create();
    private static final Set<String> joining = new HashSet<>();
    private static final List<Task> tasks = new ArrayList<>();
    private static final Map<UUID, Long> lastBotHit = new HashMap<>();
    private static final Map<UUID, Long> lastRealHit = new HashMap<>();
    private static Game.State lastState = Game.State.IDLE;
    private static int port = 50000;
    private static boolean warned;

    private record Task(long at, Runnable run) {
    }

    private Bots() {
    }

    static boolean isBot(Entity e) {
        return e instanceof ServerPlayer sp && sp.getTags().contains(TAG);
    }

    static void later(MinecraftServer server, int ticks, Runnable r) {
        tasks.add(new Task(server.getTickCount() + ticks, r));
    }

    // ------------------------------------------------------------------ entrar y salir

    /** Agrega NPCs de a uno, con pausas como gente que entra al servidor. */
    static void add(MinecraftServer server, int count, int spacing) {
        int delay = 0;
        for (int i = 0; i < count; i++) {
            later(server, delay, () -> join(server));
            delay += spacing <= 0 ? 1 : spacing / 2 + RND.nextInt(spacing);
        }
    }

    private static void join(MinecraftServer server) {
        Set<String> taken = new HashSet<>();
        for (String s : joining) taken.add(s.toLowerCase());
        String name = Names.next(server, RND, taken);
        joining.add(name);
        List<? extends String> skins = NpcConfig.SKINS.get();
        String skinFrom = skins.isEmpty() ? name : skins.get(RND.nextInt(skins.size()));
        CompletableFuture.supplyAsync(() -> skin(server, skinFrom), Util.backgroundExecutor())
                .exceptionally(e -> Optional.empty())
                .thenAcceptAsync(prop -> spawn(server, name, prop), server);
    }

    /** Busca la skin de una cuenta real (si el servidor tiene internet). */
    private static Optional<Property> skin(MinecraftServer server, String account) {
        try {
            var cache = server.getProfileCache();
            if (cache == null) return Optional.empty();
            Optional<GameProfile> found = cache.get(account);
            if (found.isEmpty()) return Optional.empty();
            GameProfile full = server.getSessionService().fillProfileProperties(found.get(), true);
            return full.getProperties().get("textures").stream().findFirst();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static void spawn(MinecraftServer server, String name, Optional<Property> skin) {
        joining.remove(name);
        if (server.getPlayerList().getPlayerByName(name) != null) return;
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        skin.ifPresent(prop -> profile.getProperties().put("textures", prop));
        ServerLevel level = server.overworld();
        ServerPlayer p = new ServerPlayer(server, level, profile);
        p.addTag(TAG);
        try {
            server.getPlayerList().placeNewPlayer(new FakeConnection(port++), p);
        } catch (Exception e) {
            LogUtils.getLogger().error("NPCs: no se pudo agregar a " + name, e);
            return;
        }
        p.latency = 20 + RND.nextInt(70);
        Bot bot = new Bot(p.getUUID(), p);
        BOTS.put(p.getUUID(), bot);
        Gun.initialData(p);
        placeOnJoin(server, p);
    }

    /** Al entrar: a la sala de espera, o directo a la arena si la partida ya empezo. */
    private static void placeOnJoin(MinecraftServer server, ServerPlayer p) {
        ServerLevel arena = server.getLevel(ArenaBuilder.DIMENSION);
        if (arena == null) return;
        ArenaData data = ArenaData.get(arena);
        if (!data.generated) return;
        if (Game.state == Game.State.RUNNING) {
            if (Game.withNpcs) {
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(arena, data.center.getX() + 0.5, data.center.getY() + 3, data.center.getZ() + 0.5, 0, 0);
            } else {
                dropIn(arena, p);
                Loadout.give(p, RND);
                makeTeams(server);
            }
        } else {
            toLobby(arena, p);
        }
    }

    static void toLobby(ServerLevel arena, ServerPlayer p) {
        BlockPos l = ArenaData.get(arena).lobby;
        reset(p);
        p.setGameMode(GameType.ADVENTURE);
        p.teleportTo(arena, l.getX() + 0.5 + RND.nextInt(9) - 4, l.getY(), l.getZ() + 0.5 + RND.nextInt(9) - 4, RND.nextFloat() * 360, 0);
    }

    /** Pone al NPC en un lugar al azar de la arena, lejos de los jugadores reales. */
    static void dropIn(ServerLevel arena, ServerPlayer p) {
        ArenaData data = ArenaData.get(arena);
        reset(p);
        p.setGameMode(GameType.ADVENTURE);
        BlockPos spot = null;
        for (int tries = 0; tries < 60 && spot == null; tries++) {
            if (data.chests.isEmpty()) break;
            BlockPos c = data.chests.get(RND.nextInt(data.chests.size())).pos();
            BlockPos s = standable(arena, c);
            if (s == null) continue;
            boolean far = true;
            for (ServerPlayer o : arena.players()) {
                if (o != p && !isBot(o) && !o.isSpectator() && o.distanceToSqr(s.getX(), s.getY(), s.getZ()) < 22 * 22) far = false;
            }
            if (far || tries > 50) spot = s;
        }
        if (spot == null) spot = data.center;
        p.teleportTo(arena, spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, RND.nextFloat() * 360, 0);
    }

    private static BlockPos standable(ServerLevel level, BlockPos near) {
        for (int r = 1; r <= 3; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        BlockPos q = near.offset(dx, dy, dz);
                        if (level.getBlockState(q.below()).isFaceSturdy(level, q.below(), net.minecraft.core.Direction.UP)
                                && level.getBlockState(q).getCollisionShape(level, q).isEmpty()
                                && level.getBlockState(q.above()).getCollisionShape(level, q.above()).isEmpty()
                                && level.getFluidState(q).isEmpty()) {
                            return q;
                        }
                    }
                }
            }
        }
        return null;
    }

    static void reset(ServerPlayer p) {
        p.getInventory().clearContent();
        p.removeAllEffects();
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        p.clearFire();
    }

    /** Saca a todos los NPCs del servidor (como si se desconectaran). */
    static int removeAll(MinecraftServer server) {
        int n = 0;
        for (Bot b : new ArrayList<>(BOTS.values())) {
            ServerPlayer p = server.getPlayerList().getPlayer(b.id);
            if (p != null) {
                p.connection.onDisconnect(Component.translatable("multiplayer.disconnect.generic"));
                n++;
            }
        }
        BOTS.clear();
        tasks.clear();
        return n;
    }

    // ------------------------------------------------------------------ equipos

    private static final ChatFormatting[] COLORS = {ChatFormatting.RED, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.GOLD,
            ChatFormatting.AQUA, ChatFormatting.LIGHT_PURPLE, ChatFormatting.YELLOW, ChatFormatting.DARK_AQUA};

    /** Fuera de la prueba, los NPCs andan de a dos en equipos propios (sin nombre visible para los demas, como todos). */
    static void makeTeams(MinecraftServer server) {
        ServerScoreboard board = server.getScoreboard();
        List<ServerPlayer> loose = new ArrayList<>();
        for (Bot b : BOTS.values()) {
            ServerPlayer p = server.getPlayerList().getPlayer(b.id);
            if (p != null && p.getTeam() == null && !p.isSpectator()) loose.add(p);
        }
        int k = 0;
        while (board.getPlayerTeam("arena_b" + k) != null) k++;
        for (int i = 0; i < loose.size(); i += 2) {
            PlayerTeam team = board.addPlayerTeam("arena_b" + k);
            team.setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
            team.setAllowFriendlyFire(true);
            team.setSeeFriendlyInvisibles(true);
            team.setColor(COLORS[RND.nextInt(COLORS.length)]);
            board.addPlayerToTeam(loose.get(i).getScoreboardName(), team);
            if (i + 1 < loose.size()) board.addPlayerToTeam(loose.get(i + 1).getScoreboardName(), team);
            while (board.getPlayerTeam("arena_b" + ++k) != null) k++;
        }
    }

    static ServerPlayer mateOf(ServerPlayer p) {
        if (p.getTeam() == null) return null;
        for (String name : p.getTeam().getPlayers()) {
            if (name.equals(p.getScoreboardName())) continue;
            ServerPlayer o = p.server.getPlayerList().getPlayerByName(name);
            if (o != null && !o.isSpectator() && o.isAlive()) return o;
        }
        return null;
    }

    static boolean hasFlashlightOn(LivingEntity e) {
        for (ItemStack s : new ItemStack[]{e.getMainHandItem(), e.getOffhandItem()}) {
            if (s.hasTag() && s.getTag().getBoolean("FlashlightOn")) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ cada tick

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        MinecraftServer server = event.getServer();
        long now = server.getTickCount();
        for (Iterator<Task> it = tasks.iterator(); it.hasNext(); ) {
            Task t = it.next();
            if (t.at <= now) {
                it.remove();
                try {
                    t.run.run();
                } catch (Exception e) {
                    LogUtils.getLogger().error("NPCs: tarea fallida", e);
                }
                break; // las demas en el proximo tick (la lista pudo cambiar)
            }
        }
        if (BOTS.isEmpty()) {
            lastState = Game.state;
            return;
        }
        stateChange(server);
        for (Iterator<Bot> it = BOTS.values().iterator(); it.hasNext(); ) {
            Bot b = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(b.id);
            if (p == null) {
                it.remove();
                continue;
            }
            b.p = p;
            if (p.isDeadOrDying()) {
                if (b.respawnAt < 0) b.respawnAt = now + 25 + RND.nextInt(40);
                if (now >= b.respawnAt) respawn(server, b);
                continue;
            }
            b.respawnAt = -1;
            // Tirado por Visceral: no se mueve ni dispara, y al ratito "elige reaparecer"
            if (Visceral.isDying(p)) {
                if (b.giveUpAt < 0) b.giveUpAt = now + 15 + RND.nextInt(25);
                p.zza = 0;
                p.xxa = 0;
                p.setJumping(false);
                p.setSprinting(false);
                p.setShiftKeyDown(false);
                if (now >= b.giveUpAt) Visceral.giveUp(p);
                try {
                    p.doTick();
                } catch (Exception ignored) {
                }
                continue;
            }
            b.giveUpAt = -1;
            // Volteado por un golpe: quieto en el piso, y despues espera a que termine la animacion de levantarse
            // (unos 2 segundos en Visceral) antes de volver a moverse o disparar
            boolean down = Visceral.isDowned(p);
            if (down) b.recoverUntil = now + 34 + RND.nextInt(16);
            if (down || now < b.recoverUntil) {
                p.zza = 0;
                p.xxa = 0;
                p.setJumping(false);
                p.setSprinting(false);
                p.setShiftKeyDown(false);
                try {
                    p.resetLastActionTime();
                    p.doTick();
                } catch (Exception ignored) {
                }
                continue;
            }
            try {
                if (!paused) {
                    b.tick(now);
                } else {
                    p.zza = 0;
                    p.xxa = 0;
                    p.setJumping(false);
                    p.setSprinting(false);
                }
                p.resetLastActionTime();
                p.doTick();
            } catch (Exception e) {
                if (!warned) {
                    warned = true;
                    LogUtils.getLogger().error("NPCs: error en " + p.getGameProfile().getName(), e);
                }
            }
        }
    }

    private static void respawn(MinecraftServer server, Bot b) {
        ServerPlayer old = b.p;
        ServerPlayer fresh = server.getPlayerList().respawn(old, false);
        fresh.connection.player = fresh;
        fresh.addTag(TAG);
        b.p = fresh;
        b.respawnAt = -1;
        b.target = null;
        b.mode = Bot.Mode.IDLE;
        ServerLevel arena = server.getLevel(ArenaBuilder.DIMENSION);
        if (arena == null) return;
        ArenaData data = ArenaData.get(arena);
        if (Game.isAssigned(fresh.getUUID())) return; // la arena ya lo manda a mirar
        if (Game.state == Game.State.RUNNING || Game.state == Game.State.ENDED) {
            fresh.setGameMode(GameType.SPECTATOR);
            fresh.teleportTo(arena, data.center.getX() + 0.5, data.center.getY() + 3, data.center.getZ() + 0.5, 0, 0);
        } else if (data.generated) {
            toLobby(arena, fresh);
        }
    }

    /** Sigue a la partida: sala de espera, inicio y fin. */
    private static void stateChange(MinecraftServer server) {
        Game.State s = Game.state;
        if (s == lastState) return;
        ServerLevel arena = server.getLevel(ArenaBuilder.DIMENSION);
        Game.State before = lastState;
        lastState = s;
        if (arena == null) return;
        if (s == Game.State.LOBBY && !Game.withNpcs) {
            for (Bot b : BOTS.values()) {
                ServerPlayer p = server.getPlayerList().getPlayer(b.id);
                if (p != null && !p.isDeadOrDying()) toLobby(arena, p);
            }
        }
        if (s == Game.State.RUNNING && before != Game.State.RUNNING) {
            for (Bot b : BOTS.values()) {
                ServerPlayer p = server.getPlayerList().getPlayer(b.id);
                if (p == null || p.isDeadOrDying()) continue;
                b.mode = Bot.Mode.IDLE;
                b.target = null;
                if (Game.isAssigned(p.getUUID())) continue; // en la prueba juegan como uno mas: arrancan sin nada
                dropIn(arena, p);
                Loadout.give(p, RND);
            }
            makeTeams(server);
        }
    }

    // ------------------------------------------------------------------ eventos

    /** Los NPCs escuchan los disparos: cada bala de TACZ que aparece es un tiro. */
    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (BOTS.isEmpty() || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile proj)) return;
        var key = ForgeRegistries.ENTITY_TYPES.getKey(proj.getType());
        if (key == null || !key.getNamespace().equals("tacz")) return;
        if (!(proj.getOwner() instanceof LivingEntity shooter)) return;
        long now = event.getLevel().getServer() != null ? event.getLevel().getServer().getTickCount() : 0;
        for (Bot b : BOTS.values()) {
            if (b.p != null && b.p.level() == proj.level()) b.hear(shooter, now);
        }
    }

    @SubscribeEvent
    public static void onHurt(LivingHurtEvent event) {
        if (BOTS.isEmpty() || !(event.getEntity() instanceof ServerPlayer victim)) return;
        Entity src = event.getSource().getEntity();
        if (!(src instanceof LivingEntity attacker)) return;
        long now = victim.server.getTickCount();
        Bot b = BOTS.get(victim.getUUID());
        if (b != null) {
            b.hurtBy(attacker, now, true);
            // El compañero tambien reacciona
            ServerPlayer mate = mateOf(victim);
            if (mate != null) {
                Bot m = BOTS.get(mate.getUUID());
                if (m != null) m.hurtBy(attacker, now, false);
            }
        }
    }

    /** Sin letalidad: un NPC nunca baja a un jugador real de cierta vida. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim) || isBot(victim)) return;
        Entity src = event.getSource().getEntity();
        long now = victim.server.getTickCount();
        if (src instanceof Player && !isBot(src)) {
            lastRealHit.put(victim.getUUID(), now);
            return;
        }
        if (!isBot(src)) return;
        lastBotHit.put(victim.getUUID(), now);
        if (NpcConfig.LETHAL.get()) return;
        float floor = NpcConfig.MIN_HEALTH.get().floatValue();
        float room = victim.getHealth() - floor;
        if (room <= 0.05f) {
            event.setCanceled(true);
        } else if (event.getAmount() > room) {
            event.setAmount(room);
        }
    }

    /** Red de seguridad: si igual iba a morir por un NPC (sangrado, tiro a la cabeza), se salva. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim) || isBot(victim) || NpcConfig.LETHAL.get()) return;
        long now = victim.server.getTickCount();
        Long bot = lastBotHit.get(victim.getUUID());
        if (bot == null || now - bot > 400) return;
        Long real = lastRealHit.get(victim.getUUID());
        if (real != null && real > bot) return;
        event.setCanceled(true);
        victim.setHealth(NpcConfig.MIN_HEALTH.get().floatValue());
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (event.getOriginal().getTags().contains(TAG)) event.getEntity().addTag(TAG);
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        removeAll(event.getServer());
    }
}
