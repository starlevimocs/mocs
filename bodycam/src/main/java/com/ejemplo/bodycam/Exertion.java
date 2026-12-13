package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Cansancio de 0 a 1: sube al correr y baja al descansar. */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class Exertion {
    public static float level;

    public static float breathPhase() {
        return (System.nanoTime() % 3_600_000_000_000L) / 1.0e9f * 3.8f;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (event.phase != TickEvent.Phase.END || mc.isPaused()) {
            return;
        }
        if (player == null || !player.isAlive() || player.isCreative() || player.isSpectator()) {
            level = 0;
            return;
        }
        boolean moving = player.getDeltaMovement().horizontalDistance() > 0.03;
        // 8 segundos corriendo para llegar al maximo; parado se recupera mas rapido
        float change = player.isSprinting() ? 1f / 160 : moving ? -1f / 240 : -1f / 140;
        level = Mth.clamp(level + change, 0, 1);
    }
}
