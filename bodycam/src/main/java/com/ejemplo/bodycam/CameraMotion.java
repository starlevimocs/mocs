package com.ejemplo.bodycam;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class CameraMotion {
    private static final ImprovedNoise NOISE = new ImprovedNoise(RandomSource.create());

    private static long lastNanos;
    private static double noiseTime;
    private static float motion, lastYaw, lastPitch, lagYaw, lagPitch, turnRoll, strafeRoll;
    private static float lastFinalYaw, lastFinalPitch;
    /** Velocidad de giro de la camara en grados por segundo; la usa el desenfoque. */
    static float yawSpeed, pitchSpeed;

    // LOWEST: corre despues del retroceso de TACZ, que mueve la rotacion real del jugador
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (!ClientKeys.enabled || player == null || mc.getCameraEntity() != player) {
            lastNanos = 0;
            yawSpeed = pitchSpeed = 0;
            FreeAim.reset();
            return;
        }

        Camera camera = event.getCamera();
        float partial = (float) event.getPartialTick();
        // Puntería real: es la que usa el servidor para las balas
        float aimYaw = player.getViewYRot(partial);
        float aimPitch = player.getViewXRot(partial);
        // Lo que otros mods (animaciones de TACZ) sumaron a la camara
        float animYaw = event.getYaw() - camera.getYRot();
        float animPitch = event.getPitch() - camera.getXRot();
        float animRoll = event.getRoll();

        long now = System.nanoTime();
        if (lastNanos == 0) { // primer cuadro: evita un salto de camara
            lastYaw = aimYaw;
            lastPitch = aimPitch;
            lagYaw = lagPitch = turnRoll = strafeRoll = motion = yawSpeed = pitchSpeed = 0;
            lastFinalYaw = event.getYaw();
            lastFinalPitch = event.getPitch();
            lastNanos = now;
        }
        float dt = mc.isPaused() ? 0 : Math.min((now - lastNanos) / 1.0e9f, 0.1f);
        lastNanos = now;

        float ads = TaczCompat.aimingProgress(player, partial);
        boolean free = FreeAim.canUse(camera, player);
        if (free) {
            free = FreeAim.updateWeapon(FreeAim.holdsWeapon(player), dt) > 0;
        }

        Vec3 v = player.getDeltaMovement();
        float speed = (float) Math.min(v.horizontalDistance() / 0.15, 1.5);
        motion = Mth.lerp(smooth(6, dt), motion, speed);

        // Temblor: ruido suave, mas fuerte y rapido al moverse, menor al apuntar
        noiseTime += dt * (1.2 + 5.0 * motion);
        float amp = (float) (BodycamConfig.SHAKE.get() * (0.35 + 1.4 * motion)) * (1 - 0.7f * ads);
        float shakeYaw = amp * (float) NOISE.noise(noiseTime, 0.5, 0.5);
        float shakePitch = amp * (float) NOISE.noise(noiseTime, 17.5, 0.5);
        float shakeRoll = amp * (float) NOISE.noise(noiseTime, 41.5, 0.5);

        float dYaw = Mth.wrapDegrees(aimYaw - lastYaw);
        float dPitch = aimPitch - lastPitch;
        lastYaw = aimYaw;
        lastPitch = aimPitch;

        float baseYaw, basePitch;
        if (free) {
            float[] cam = FreeAim.follow(aimYaw, aimPitch, dt, ads);
            baseYaw = cam[0];
            basePitch = cam[1];
            lagYaw = lagPitch = 0;
        } else {
            FreeAim.reset();
            // Sin punteria libre: la camara queda un poco atras del mouse
            float lag = BodycamConfig.LAG.get().floatValue();
            float decay = 1 - smooth(14, dt);
            lagYaw = Mth.clamp((lagYaw - dYaw * lag) * decay, -12, 12);
            lagPitch = Mth.clamp((lagPitch - dPitch * lag) * decay, -8, 8);
            baseYaw = event.getYaw() + lagYaw;
            basePitch = event.getPitch() + lagPitch;
            animYaw = animPitch = 0; // ya estan incluidos en event.getYaw()
        }

        // Inclinacion al girar y al caminar de costado
        if (dt > 0) {
            float targetTurn = Mth.clamp(dYaw / dt * 0.015f, -6, 6);
            turnRoll = Mth.lerp(smooth(8, dt), turnRoll, targetTurn);

            float rad = aimYaw * Mth.DEG_TO_RAD;
            float sideways = (float) (v.x * -Mth.cos(rad) + v.z * -Mth.sin(rad));
            strafeRoll = Mth.lerp(smooth(8, dt), strafeRoll, sideways * 20);
        }
        float roll = BodycamConfig.ROLL.get().floatValue() * (turnRoll + strafeRoll) * (1 - 0.6f * ads) + shakeRoll;

        // La camara sube y baja con la respiracion agitada
        float breathing = Exertion.level * 0.5f * Mth.sin(Exertion.breathPhase()) * (1 - 0.6f * ads);

        float camYaw = baseYaw + shakeYaw;
        float camPitch = Mth.clamp(basePitch + shakePitch + breathing, -90, 90);
        float finalYaw = camYaw + animYaw;
        float finalPitch = Mth.clamp(camPitch + animPitch, -90, 90);
        float finalRoll = animRoll + roll;

        if (dt > 0) {
            float k = 1 - (float) Math.exp(-25 * dt);
            yawSpeed = Mth.lerp(k, yawSpeed, Mth.wrapDegrees(finalYaw - lastFinalYaw) / dt);
            pitchSpeed = Mth.lerp(k, pitchSpeed, (finalPitch - lastFinalPitch) / dt);
        }
        lastFinalYaw = finalYaw;
        lastFinalPitch = finalPitch;

        event.setYaw(finalYaw);
        event.setPitch(finalPitch);
        event.setRoll(finalRoll);

        FreeAim.frame(free, aimYaw, aimPitch, camYaw, camPitch, roll, finalYaw, finalPitch, finalRoll);
    }

    /** Suavizado independiente de los FPS */
    private static float smooth(float speed, float dt) {
        return 1 - (float) Math.exp(-speed * dt);
    }
}
