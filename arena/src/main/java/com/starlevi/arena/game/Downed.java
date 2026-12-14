package com.starlevi.arena.game;

import com.starlevi.arena.ArenaMod;
import com.starlevi.arena.world.ArenaBuilder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Method;

/**
 * Los caidos de Visceral en los Hunger Games:
 * - a un jugador tirado "muriendose" se lo puede rematar: cualquier tiro o golpe lo mata de verdad;
 * - si todo su duo esta tirado (nadie lo puede revivir), muere de verdad, asi la partida termina.
 */
@Mod.EventBusSubscriber(modid = ArenaMod.ID)
public final class Downed {
    private static boolean ready, failed;
    private static Method isDying, die, isDowned;

    private Downed() {
    }

    private static boolean init() {
        if (ready) return true;
        if (failed) return false;
        try {
            Class<?> c = Class.forName("dev.tomer.visceral.hit.Dying");
            isDying = c.getMethod("isDying", Entity.class);
            die = c.getMethod("die", ServerPlayer.class);
            isDowned = Class.forName("dev.tomer.visceral.hit.Knockdowns").getMethod("isDowned", Entity.class);
            ready = true;
        } catch (Exception e) {
            failed = true;
        }
        return ready;
    }

    public static boolean isDying(Entity e) {
        if (!init()) return false;
        try {
            return (boolean) isDying.invoke(null, e);
        } catch (Exception ex) {
            return false;
        }
    }

    public static boolean isDowned(Entity e) {
        if (!init()) return false;
        try {
            return (boolean) isDowned.invoke(null, e);
        } catch (Exception ex) {
            return false;
        }
    }

    static void kill(ServerPlayer p) {
        if (!init()) return;
        try {
            die.invoke(null, p);
        } catch (Exception ignored) {
        }
    }

    /** Rematar: un golpe o un tiro a alguien tirado lo mata (Visceral los hace invulnerables). */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onAttack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim) || !isDying(victim)) return;
        if (!(event.getSource().getEntity() instanceof LivingEntity attacker) || attacker == victim) return;
        // Los NPCs no rematan a jugadores reales (esa regla la maneja el mod de NPCs)
        if (attacker.getTags().contains(Game.NPC_TAG) && !victim.getTags().contains(Game.NPC_TAG)) return;
        event.setCanceled(true);
        kill(victim);
    }

    /** Si nadie de su equipo puede levantarlo, el caido muere de verdad. */
    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 20 != 0) return;
        if (Game.state != Game.State.RUNNING || !init()) return;
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            if (p.level().dimension() != ArenaBuilder.DIMENSION || !isDying(p)) continue;
            if (!anyMateStanding(p)) kill(p);
        }
    }

    private static boolean anyMateStanding(ServerPlayer p) {
        Team team = p.getTeam();
        if (team == null) return false;
        for (String name : team.getPlayers()) {
            if (name.equals(p.getScoreboardName())) continue;
            ServerPlayer o = p.server.getPlayerList().getPlayerByName(name);
            if (o != null && o.isAlive() && !o.isSpectator() && !isDying(o) && o.level() == p.level()) return true;
        }
        return false;
    }
}
