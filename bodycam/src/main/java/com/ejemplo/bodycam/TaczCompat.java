package com.ejemplo.bodycam;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;

/** Lee si el jugador apunta con la mira de un arma de TACZ. Sin TACZ devuelve 0. */
final class TaczCompat {
    private static Method fromPlayer, aimingProgress;
    private static boolean tried, available;
    private static Class<?> gunItem;
    private static boolean gunTried;

    /** true si el objeto es un arma de TACZ. */
    static boolean isGun(ItemStack stack) {
        if (!gunTried) {
            gunTried = true;
            try {
                gunItem = Class.forName("com.tacz.guns.api.item.IGun", false, TaczCompat.class.getClassLoader());
            } catch (Throwable ignored) {
                gunItem = null;
            }
        }
        return gunItem != null && !stack.isEmpty() && gunItem.isInstance(stack.getItem());
    }

    static float aimingProgress(LocalPlayer player, float partialTick) {
        if (!tried) {
            tried = true;
            try {
                Class<?> operator = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator",
                        false, TaczCompat.class.getClassLoader());
                fromPlayer = operator.getMethod("fromLocalPlayer", LocalPlayer.class);
                aimingProgress = operator.getMethod("getClientAimingProgress", float.class);
                available = true;
            } catch (Throwable ignored) {
                available = false;
            }
        }
        if (!available) {
            return 0;
        }
        try {
            Object operator = fromPlayer.invoke(null, player);
            return Mth.clamp((Float) aimingProgress.invoke(operator, partialTick), 0, 1);
        } catch (Throwable e) {
            available = false;
            return 0;
        }
    }
}
