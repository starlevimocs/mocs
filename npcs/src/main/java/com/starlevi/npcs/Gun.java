package com.starlevi.npcs;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.function.Supplier;

/** Acceso a TACZ por reflexion: disparar, recargar, apuntar y sacar el arma como lo hace un jugador. */
final class Gun {
    private static boolean ready, failed;
    private static Method from, initialData, draw, reload, aim, shoot;

    private Gun() {
    }

    private static boolean init() {
        if (ready) return true;
        if (failed) return false;
        try {
            Class<?> op = Class.forName("com.tacz.guns.api.entity.IGunOperator");
            from = op.getMethod("fromLivingEntity", LivingEntity.class);
            initialData = op.getMethod("initialData");
            draw = op.getMethod("draw", Supplier.class);
            reload = op.getMethod("reload");
            aim = op.getMethod("aim", boolean.class);
            shoot = op.getMethod("shoot", Supplier.class, Supplier.class);
            ready = true;
        } catch (Exception e) {
            failed = true;
            LogUtils.getLogger().warn("NPCs: TACZ no disponible, los NPCs no van a disparar", e);
        }
        return ready;
    }

    static boolean isGun(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains("GunId");
    }

    static int ammo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return 0;
        return tag.getInt("GunCurrentAmmoCount") + (tag.getBoolean("HasBulletInBarrel") ? 1 : 0);
    }

    static boolean isAuto(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && "AUTO".equals(tag.getString("GunFireMode"));
    }

    private static Object call(Method m, LivingEntity e, Object... args) {
        if (!init()) return null;
        try {
            return m.invoke(from.invoke(null, e), args);
        } catch (Exception ex) {
            return null;
        }
    }

    static void initialData(LivingEntity e) {
        call(initialData, e);
    }

    static void draw(LivingEntity e) {
        Supplier<ItemStack> held = e::getMainHandItem;
        call(draw, e, held);
    }

    static void reload(LivingEntity e) {
        call(reload, e);
    }

    static void aim(LivingEntity e, boolean on) {
        call(aim, e, on);
    }

    /** Dispara hacia donde mira la entidad. Devuelve el resultado de TACZ (SUCCESS, NO_AMMO, COOL_DOWN...). */
    static String shoot(LivingEntity e) {
        Supplier<Float> pitch = e::getXRot;
        Supplier<Float> yaw = e::getYRot;
        Object r = call(shoot, e, pitch, yaw);
        return r == null ? "FAIL" : r.toString();
    }
}
