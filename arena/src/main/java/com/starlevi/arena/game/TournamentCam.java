package com.starlevi.arena.game;

import com.starlevi.arena.ArenaMod;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Camara de torneo (solo administradores): el admin queda en espectador y el servidor lo mantiene
 * cerca de quien esta mirando, asi su juego tiene cargado lo que pasa alrededor. La camara en si
 * (planos, movimientos, carteles) la arma su juego.
 */
@Mod.EventBusSubscriber(modid = ArenaMod.ID)
public final class TournamentCam {
    private static final class Session {
        GameType before;
        ResourceKey<Level> dim;
        Vec3 pos;
        float yaw, pitch;
        UUID target;
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    /** Ultimo momento de accion (disparo o herida) de cada jugador, para el director automatico. */
    private static final Map<UUID, Long> ACTION = new HashMap<>();
    /** Con quien esta peleando cada uno (id de entidad y momento), para el plano de duelo. */
    private static final Map<UUID, long[]> RIVAL = new HashMap<>();

    private TournamentCam() {
    }

    static void handle(ServerPlayer admin, ArenaNet.CamAction a) {
        if (!admin.hasPermissions(2)) {
            admin.sendSystemMessage(Component.literal("La camara de torneo es solo para administradores.").withStyle(ChatFormatting.RED));
            return;
        }
        switch (a.action()) {
            case ArenaNet.CamAction.START -> {
                if (!SESSIONS.containsKey(admin.getUUID())) {
                    Session s = new Session();
                    s.before = admin.gameMode.getGameModeForPlayer();
                    s.dim = admin.level().dimension();
                    s.pos = admin.position();
                    s.yaw = admin.getYRot();
                    s.pitch = admin.getXRot();
                    SESSIONS.put(admin.getUUID(), s);
                }
                admin.setGameMode(GameType.SPECTATOR);
                send(admin, true);
            }
            case ArenaNet.CamAction.STOP -> {
                Session s = SESSIONS.remove(admin.getUUID());
                if (s != null) {
                    ServerLevel back = admin.server.getLevel(s.dim);
                    if (back != null) admin.teleportTo(back, s.pos.x, s.pos.y, s.pos.z, s.yaw, s.pitch);
                    admin.setGameMode(s.before);
                }
                send(admin, false);
            }
            case ArenaNet.CamAction.FOLLOW -> {
                Session s = SESSIONS.get(admin.getUUID());
                if (s == null) return;
                ServerPlayer t = byId(admin.server, a.target());
                if (a.target() < 0) s.target = null; // camara libre: el admin vuela solo
                if (t != null) {
                    s.target = t.getUUID();
                    keepNear(admin, t, true);
                }
            }
            default -> {
            }
        }
    }

    private static ServerPlayer byId(MinecraftServer server, int id) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (p.getId() == id) return p;
        return null;
    }

    /** El admin (invisible) queda justo debajo del jugador: asi le llega todo lo que pasa cerca. */
    private static void keepNear(ServerPlayer admin, ServerPlayer t, boolean force) {
        ServerLevel level = t.serverLevel();
        if (!force && admin.level() == level && admin.distanceToSqr(t) < 12 * 12) return;
        admin.teleportTo(level, t.getX(), t.getY() - 2.5, t.getZ(), admin.getYRot(), admin.getXRot());
    }

    private static boolean watchable(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isCreative() && !SESSIONS.containsKey(p.getUUID());
    }

    private static void send(ServerPlayer admin, boolean active) {
        List<ArenaNet.CamEntry> list = new ArrayList<>();
        long now = admin.server.getTickCount();
        if (active) {
            for (ServerPlayer p : admin.server.getPlayerList().getPlayers()) {
                if (!watchable(p)) continue;
                if (Game.state == Game.State.RUNNING && Game.isAssigned(p.getUUID()) && !Game.isAlive(p.getUUID())) continue;
                Long last = ACTION.get(p.getUUID());
                float heat = last == null ? 0 : Math.max(0, 1 - (now - last) / 200f);
                Integer color = p.getTeam() != null ? p.getTeam().getColor().getColor() : null;
                long[] rv = RIVAL.get(p.getUUID());
                int rival = rv != null && now - rv[1] < 120 ? (int) rv[0] : -1;
                list.add(new ArenaNet.CamEntry(p.getId(), p.getGameProfile().getName(), color == null ? 0xFFFFFF : color,
                        heat, p.getHealth(), p.getMaxHealth(), rival));
            }
        }
        ArenaNet.CHANNEL.send(PacketDistributor.PLAYER.with(() -> admin),
                new ArenaNet.CamState(active, Game.duosLeft(), Game.playersLeft(), list));
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || SESSIONS.isEmpty()) return;
        MinecraftServer server = event.getServer();
        boolean report = server.getTickCount() % 10 == 0;
        for (Map.Entry<UUID, Session> e : new ArrayList<>(SESSIONS.entrySet())) {
            ServerPlayer admin = server.getPlayerList().getPlayer(e.getKey());
            if (admin == null) {
                SESSIONS.remove(e.getKey());
                continue;
            }
            if (!admin.isSpectator()) admin.setGameMode(GameType.SPECTATOR);
            UUID target = e.getValue().target;
            ServerPlayer t = target == null ? null : server.getPlayerList().getPlayer(target);
            if (t != null && server.getTickCount() % 5 == 0) keepNear(admin, t, false);
            if (report) send(admin, true);
        }
    }

    private static void mark(Entity e, long now) {
        if (e instanceof ServerPlayer p) ACTION.put(p.getUUID(), now);
    }

    @SubscribeEvent
    public static void onHurt(LivingHurtEvent event) {
        if (SESSIONS.isEmpty() || !(event.getEntity() instanceof ServerPlayer victim)) return;
        long now = victim.server.getTickCount();
        mark(victim, now);
        mark(event.getSource().getEntity(), now);
        if (event.getSource().getEntity() instanceof ServerPlayer attacker && attacker != victim) {
            RIVAL.put(victim.getUUID(), new long[]{attacker.getId(), now});
            RIVAL.put(attacker.getUUID(), new long[]{victim.getId(), now});
        }
    }

    @SubscribeEvent
    public static void onShot(EntityJoinLevelEvent event) {
        if (SESSIONS.isEmpty() || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile proj)) return;
        var key = ForgeRegistries.ENTITY_TYPES.getKey(proj.getType());
        if (key == null || !key.getNamespace().equals("tacz")) return;
        if (proj.getOwner() instanceof LivingEntity shooter && event.getLevel().getServer() != null) {
            mark(shooter, event.getLevel().getServer().getTickCount());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }
}
