package com.starlevi.arena.client;

import com.starlevi.arena.ArenaMod;
import com.starlevi.arena.ArenaSounds;
import com.starlevi.arena.game.ArenaNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * La caida del inicio, como la de Backrooms Found Footage: la camara cae de muy alto atravesando
 * los techos mientras gira y se inclina, y termina en negro. Despues el servidor lleva a cada uno
 * a su lugar.
 */
@Mod.EventBusSubscriber(modid = ArenaMod.ID, value = Dist.CLIENT)
public final class FallCutscene {
    private static ArenaNet.Fall fall;
    private static long start;
    private static boolean glitched;
    /** Despues de la caida la pantalla queda en negro un momento mientras llega el teletransporte. */
    private static final int BLACK_AFTER = 1300, FADE_IN = 900;

    private FallCutscene() {
    }

    public static void start(ArenaNet.Fall f) {
        fall = f;
        start = System.currentTimeMillis();
        glitched = false;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(ArenaSounds.FALLING.get(), 1f, 1f));
    }

    private static float t() {
        return fall == null ? 1 : (System.currentTimeMillis() - start) / (float) fall.ms();
    }

    private static boolean falling() {
        return fall != null && t() < 1;
    }

    private static double easeInSine(double t) {
        return 1 - Math.cos(t * Math.PI / 2);
    }

    private static double easeInOut(double t) {
        return -(Math.cos(Math.PI * t) - 1) / 2;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || fall == null) return;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        long elapsed = System.currentTimeMillis() - start;
        if (elapsed > fall.ms() + BLACK_AFTER + FADE_IN) {
            fall = null;
            return;
        }
        if (falling()) {
            double y = Mth.lerp(easeInSine(t()), fall.fromY(), fall.toY());
            player.setPos(fall.x(), y, fall.z());
            player.setDeltaMovement(0, 0, 0);
        } else if (!glitched) {
            glitched = true;
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(ArenaSounds.GLITCH.get(), 1f, 1f));
        }
    }

    // HIGHEST: los efectos de camara del bodycam se suman despues
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onCamera(ViewportEvent.ComputeCameraAngles event) {
        if (!falling()) return;
        double t = t();
        double pitch = t < 0.5 ? Mth.lerp(easeInOut(t * 2), 80, 60) : Mth.lerp(easeInOut((t - 0.5) * 2), 60, 90);
        double roll = t < 0.5 ? Mth.lerp(easeInOut(t * 2), 20, -20) : Mth.lerp(easeInOut((t - 0.5) * 2), -20, 0);
        event.setPitch((float) pitch);
        event.setYaw((float) (120 * t));
        event.setRoll((float) roll);
    }

    /** Sin HUD durante la caida. */
    @SubscribeEvent
    public static void hideHud(RenderGuiOverlayEvent.Pre event) {
        if (fall != null) event.setCanceled(true);
    }

    /** Negro al final de la caida y aparicion gradual. */
    @SubscribeEvent
    public static void black(RenderGuiEvent.Post event) {
        if (fall == null) return;
        long elapsed = System.currentTimeMillis() - start;
        float alpha;
        if (elapsed < fall.ms() - 600) alpha = 0;
        else if (elapsed < fall.ms()) alpha = (elapsed - (fall.ms() - 600)) / 600f;
        else if (elapsed < fall.ms() + BLACK_AFTER) alpha = 1;
        else alpha = 1 - (elapsed - fall.ms() - BLACK_AFTER) / (float) FADE_IN;
        alpha = Mth.clamp(alpha, 0, 1);
        if (alpha > 0) {
            int a = (int) (alpha * 255) << 24;
            event.getGuiGraphics().fill(0, 0, event.getGuiGraphics().guiWidth(), event.getGuiGraphics().guiHeight(), a);
        }
    }
}
