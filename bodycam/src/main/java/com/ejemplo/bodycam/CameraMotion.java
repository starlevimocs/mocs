package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class CameraMotion {
    private static final ImprovedNoise NOISE = new ImprovedNoise(RandomSource.create());

    private static long lastNanos;
    private static double noiseTime;
    private static float motion, lastYaw, lastPitch, lagYaw, lagPitch, turnRoll, strafeRoll;

    @SubscribeEvent
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (!ClientKeys.enabled || player == null || mc.getCameraEntity() != player) {
            lastNanos = 0;
            return;
        }

        long now = System.nanoTime();
        float yaw = event.getYaw();
        float pitch = event.getPitch();

        if (lastNanos == 0) { // primer cuadro: evita un salto de camara
            lastYaw = yaw;
            lastPitch = pitch;
            lagYaw = lagPitch = turnRoll = strafeRoll = motion = 0;
            lastNanos = now;
        }

        float dt = mc.isPaused() ? 0 : Math.min((now - lastNanos) / 1.0e9f, 0.1f);
        lastNanos = now;

        Vec3 v = player.getDeltaMovement();
        float speed = (float) Math.min(v.horizontalDistance() / 0.15, 1.5);
        motion = Mth.lerp(smooth(6, dt), motion, speed);

        // Temblor: ruido suave, mas fuerte y rapido al moverse
        noiseTime += dt * (1.2 + 5.0 * motion);
        float amp = (float) (BodycamConfig.SHAKE.get() * (0.35 + 1.4 * motion));
        float shakeYaw = amp * (float) NOISE.noise(noiseTime, 0.5, 0.5);
        float shakePitch = amp * (float) NOISE.noise(noiseTime, 17.5, 0.5);
        float shakeRoll = amp * (float) NOISE.noise(noiseTime, 41.5, 0.5);

        // Retraso: la camara queda un poco atras del mouse y despues alcanza
        float dYaw = Mth.wrapDegrees(yaw - lastYaw);
        float dPitch = pitch - lastPitch;
        lastYaw = yaw;
        lastPitch = pitch;
        float lag = BodycamConfig.LAG.get().floatValue();
        float decay = 1 - smooth(14, dt);
        lagYaw = Mth.clamp((lagYaw - dYaw * lag) * decay, -12, 12);
        lagPitch = Mth.clamp((lagPitch - dPitch * lag) * decay, -8, 8);

        // Inclinacion al girar y al caminar de costado
        if (dt > 0) {
            float targetTurn = Mth.clamp(dYaw / dt * 0.015f, -6, 6);
            turnRoll = Mth.lerp(smooth(8, dt), turnRoll, targetTurn);

            float rad = yaw * Mth.DEG_TO_RAD;
            float sideways = (float) (v.x * -Mth.cos(rad) + v.z * -Mth.sin(rad));
            strafeRoll = Mth.lerp(smooth(8, dt), strafeRoll, sideways * 20);
        }
        float roll = BodycamConfig.ROLL.get().floatValue() * (turnRoll + strafeRoll);

        event.setYaw(yaw + lagYaw + shakeYaw);
        // La camara sube y baja con la respiracion agitada
        float breathing = Exertion.level * 0.5f * Mth.sin(Exertion.breathPhase());
        event.setPitch(pitch + lagPitch + shakePitch + breathing);
        event.setRoll(event.getRoll() + roll + shakeRoll);
    }

    /** Suavizado independiente de los FPS */
    private static float smooth(float speed, float dt) {
        return 1 - (float) Math.exp(-speed * dt);
    }
}
