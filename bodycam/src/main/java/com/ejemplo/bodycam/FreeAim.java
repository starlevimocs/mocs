package com.ejemplo.bodycam;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Punteria libre, pensada para multijugador.
 *
 * El mouse sigue moviendo la rotacion real del jugador, que es la que el servidor usa para las balas
 * de TACZ, los golpes y la cabeza que ven los demas. Este mod solo cambia lo que se ve en esta
 * pantalla: la camara se queda atras dentro de una zona, y el arma y la mira se dibujan apuntando
 * a la rotacion real. No envia nada por red ni toca el disparo.
 */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class FreeAim {
    private static boolean initialized, active, crosshairPushed;
    private static float camYaw, camPitch, lastAimYaw, lastAimPitch;
    private static float weapon;
    private static float aimYaw, aimPitch;
    private static float handYaw, handPitch, handRoll;
    private static float viewYaw, viewPitch, viewRoll;
    private static float worldFov = 70, handFov = 70;
    private static long frame, handFrame = -1;
    private static PoseStack.Pose handPose;

    static float fov() {
        return worldFov;
    }

    static boolean canUse(Camera camera, LocalPlayer player) {
        return BodycamConfig.FREE_AIM.get() && !camera.isDetached() && !player.isSleeping() && !player.isSpectator();
    }

    /** Armas de TACZ en la mano principal, o arco o ballesta en cualquier mano. */
    static boolean holdsWeapon(LocalPlayer player) {
        return TaczCompat.isGun(player.getMainHandItem()) || isBow(player.getMainHandItem()) || isBow(player.getOffhandItem());
    }

    private static boolean isBow(ItemStack stack) {
        return stack.getItem() instanceof ProjectileWeaponItem;
    }

    static void reset() {
        initialized = false;
        active = false;
        weapon = 0;
    }

    /** Pasa de 0 a 1 al sacar un arma y vuelve a 0 al guardarla, para que la camara no salte. */
    static float updateWeapon(boolean holding, float dt) {
        float target = holding ? 1 : 0;
        weapon += (target - weapon) * (1 - (float) Math.exp(-6 * dt));
        if (!holding && weapon < 0.02f) {
            weapon = 0;
        }
        return weapon;
    }

    /** Mueve la camara siguiendo a la punteria real, que puede moverse libre dentro de la zona. */
    static float[] follow(float aimYaw, float aimPitch, float dt, float ads) {
        float dy = initialized ? Mth.wrapDegrees(aimYaw - camYaw) : 0;
        float dp = aimPitch - camPitch;
        // Primer cuadro, teletransporte o reaparicion: la camara salta a la punteria
        if (!initialized || Math.abs(dy) > 60 || Math.abs(dp) > 60) {
            camYaw = aimYaw;
            camPitch = aimPitch;
            lastAimYaw = aimYaw;
            lastAimPitch = aimPitch;
            initialized = true;
            return new float[]{camYaw, camPitch};
        }
        // La camara acompana una parte del movimiento del arma, aun dentro de la zona
        float follow = BodycamConfig.FOLLOW.get().floatValue();
        float moveYaw = Mth.wrapDegrees(aimYaw - lastAimYaw);
        float movePitch = aimPitch - lastAimPitch;
        lastAimYaw = aimYaw;
        lastAimPitch = aimPitch;
        dy -= moveYaw * follow;
        dp -= movePitch * follow;
        // Al apuntar con la mira la zona se cierra; sin arma tambien, de a poco
        float zoneYaw = BodycamConfig.AIM_ZONE.get().floatValue() * (1 - ads) * weapon;
        float zonePitch = zoneYaw * 0.6f;
        if (zoneYaw < 0.05f) {
            dy = dp = 0;
        } else {
            float n = (float) Math.sqrt((dy / zoneYaw) * (dy / zoneYaw) + (dp / zonePitch) * (dp / zonePitch));
            if (n > 1) { // el arma llego al borde: la camara la sigue
                dy /= n;
                dp /= n;
            }
            float rate = BodycamConfig.RECENTER.get().floatValue() + 12 * ads;
            float keep = (float) Math.exp(-rate * dt);
            dy *= keep;
            dp *= keep;
        }
        camYaw = aimYaw - dy;
        camPitch = aimPitch - dp;
        return new float[]{camYaw, camPitch};
    }

    static void frame(boolean free, float aimY, float aimP, float handY, float handP, float handR,
                      float viewY, float viewP, float viewR) {
        active = free;
        aimYaw = aimY;
        aimPitch = aimP;
        handYaw = handY;
        handPitch = handP;
        handRoll = handR;
        viewYaw = viewY;
        viewPitch = viewP;
        viewRoll = viewR;
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            frame++;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFov(ViewportEvent.ComputeFov event) {
        if (event.usedConfiguredFov()) {
            worldFov = (float) event.getFOV();
        } else {
            handFov = (float) event.getFOV();
        }
    }

    /**
     * Direccion de la punteria real vista desde una camara, en el espacio de la vista
     * (x a la derecha, y arriba, en unidades de tangente). Null si queda detras.
     */
    private static float[] relative(float cameraYaw, float cameraPitch) {
        Vec3 dir = Vec3.directionFromRotation(aimPitch, aimYaw);
        Vector3f v = new Vector3f((float) dir.x, (float) dir.y, (float) dir.z);
        // Misma rotacion que usa Minecraft para la vista: X(pitch) y despues Y(yaw + 180)
        new Quaternionf().rotationX(cameraPitch * Mth.DEG_TO_RAD)
                .rotateY((cameraYaw + 180) * Mth.DEG_TO_RAD).transform(v);
        if (v.z > -0.05f) {
            return null;
        }
        return new float[]{v.x / -v.z, v.y / -v.z};
    }

    private static float tanHalf(float fovDegrees) {
        return (float) Math.tan(Math.toRadians(fovDegrees) / 2);
    }

    /** Gira las manos y el arma hacia la punteria real, una sola vez por pasada de render. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderHand(RenderHandEvent event) {
        if (!active) {
            return;
        }
        PoseStack stack = event.getPoseStack();
        if (stack.last() == handPose && frame == handFrame) {
            return; // ya se giro para la otra mano en esta misma pasada
        }
        handPose = stack.last();
        handFrame = frame;

        float[] r = relative(handYaw, handPitch);
        if (r == null) {
            return;
        }
        // Las manos usan otro FOV: se corrige para que el cano apunte al mismo punto que la mira
        float k = tanHalf(handFov) / tanHalf(worldFov);
        Vector3f d = new Vector3f(r[0] * k, r[1] * k, -1).normalize();
        stack.mulPose(Axis.ZP.rotationDegrees(handRoll));
        stack.mulPose(new Quaternionf().rotationTo(0, 0, -1, d.x, d.y, d.z));
    }

    /** Mueve la mira (de Minecraft o de TACZ) al punto donde apunta el arma, o la oculta. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onCrosshairPre(RenderGuiOverlayEvent.Pre event) {
        if (!active || !event.getOverlay().id().equals(VanillaGuiOverlay.CROSSHAIR.id())) {
            return;
        }
        float dx = -100000, dy = -100000; // fuera de la pantalla
        float[] r = relative(viewYaw, viewPitch);
        if (BodycamConfig.CROSSHAIR.get() && r != null) {
            float cos = Mth.cos(viewRoll * Mth.DEG_TO_RAD), sin = Mth.sin(viewRoll * Mth.DEG_TO_RAD);
            float x = r[0] * cos - r[1] * sin;
            float y = r[0] * sin + r[1] * cos;
            Window window = Minecraft.getInstance().getWindow();
            float aspect = (float) window.getWidth() / Math.max(1, window.getHeight());
            float t = tanHalf(worldFov);
            float qx = x / (t * aspect), qy = y / t;
            // Inversa de la deformacion del lente del filtro
            float strength = LensFilter.currentDistortion;
            float px = qx, py = qy;
            for (int i = 0; i < 8; i++) {
                float f = (1 + strength) / (1 + strength * (px * px + py * py) * 0.5f);
                px = qx * f;
                py = qy * f;
            }
            dx = px * window.getGuiScaledWidth() / 2f;
            dy = -py * window.getGuiScaledHeight() / 2f;
        } else {
            event.setCanceled(true); // mira de Minecraft; la de TACZ se dibuja igual, pero fuera de pantalla
        }
        event.getGuiGraphics().pose().pushPose();
        event.getGuiGraphics().pose().translate(dx, dy, 0);
        crosshairPushed = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onCrosshairEnd(RenderGuiOverlayEvent.Pre event) {
        if (crosshairPushed && event.getOverlay().id().equals(VanillaGuiOverlay.CROSSHAIR.id())) {
            event.getGuiGraphics().pose().popPose();
            crosshairPushed = false;
        }
    }
}
