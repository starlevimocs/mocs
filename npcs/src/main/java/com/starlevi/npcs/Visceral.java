package com.starlevi.npcs;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Method;

/**
 * Visceral deja a los jugadores "muriendose" (tirados como ragdoll) hasta que eligen reaparecer.
 * El ragdoll de un jugador lo mueve su propio juego y se lo pasa a los demas; un NPC no tiene juego,
 * asi que cada uno veia un cuerpo distinto. Por eso el NPC "elige reaparecer" enseguida: la muerte
 * pasa a ser real y el cuerpo queda como uno comun, que mueve el juego de quien lo mato.
 */
final class Visceral {
    private static boolean ready, failed;
    private static Method isDying, chooseRespawn, isDowned;

    private Visceral() {
    }

    private static boolean init() {
        if (ready) return true;
        if (failed) return false;
        try {
            Class<?> c = Class.forName("dev.tomer.visceral.hit.Dying");
            isDying = c.getMethod("isDying", Entity.class);
            chooseRespawn = c.getMethod("chooseRespawn", ServerPlayer.class);
            isDowned = Class.forName("dev.tomer.visceral.hit.Knockdowns").getMethod("isDowned", Entity.class);
            ready = true;
        } catch (Exception e) {
            failed = true;
        }
        return ready;
    }

    static boolean isDying(Entity e) {
        if (!init()) return false;
        try {
            return (boolean) isDying.invoke(null, e);
        } catch (Exception ex) {
            return false;
        }
    }

    /** Tirado por un golpe fuerte (no muriendose): esta en el piso como ragdoll y despues se levanta. */
    static boolean isDowned(Entity e) {
        if (!init()) return false;
        try {
            return (boolean) isDowned.invoke(null, e);
        } catch (Exception ex) {
            return false;
        }
    }

    static void giveUp(ServerPlayer p) {
        if (!init()) return;
        try {
            chooseRespawn.invoke(null, p);
        } catch (Exception ignored) {
        }
    }
}
