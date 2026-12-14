package com.starlevi.arena.client;

import com.starlevi.arena.ArenaMod;
import com.starlevi.arena.game.ArenaNet;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Camara de torneo para transmitir: sigue a los jugadores con planos de transmision (primera persona,
 * hombro, orbita, dron y tripode), un director automatico que busca la accion y carteles de TV.
 *
 * Teclas (se cambian en Controles, categoria "Camara de torneo"):
 *   K activar/salir · flechas izquierda/derecha cambiar de jugador · C cambiar de plano
 *   R director automatico · V efectos del bodycam (limpio, sin efectos, completo) · H carteles
 */
@Mod.EventBusSubscriber(modid = ArenaMod.ID, value = Dist.CLIENT)
public final class TourneyCam {
    enum Shot {
        POV("Primera persona"), SHOULDER("Hombro"), ORBIT("Orbita"), DRONE("Dron"), TRIPOD("Tripode"),
        FRONT("Frente"), SIDE("Lateral"), TOP("Cenital"), DUEL("Duelo"), FREE("Camara libre");
        final String label;

        Shot(String label) {
            this.label = label;
        }
    }

    private static final String CATEGORY = "Camara de torneo";
    static final KeyMapping TOGGLE = new KeyMapping("Activar camara de torneo", GLFW.GLFW_KEY_K, CATEGORY);
    static final KeyMapping NEXT = new KeyMapping("Siguiente jugador", GLFW.GLFW_KEY_RIGHT, CATEGORY);
    static final KeyMapping PREV = new KeyMapping("Jugador anterior", GLFW.GLFW_KEY_LEFT, CATEGORY);
    static final KeyMapping SHOT = new KeyMapping("Cambiar plano", GLFW.GLFW_KEY_C, CATEGORY);
    static final KeyMapping DIRECTOR = new KeyMapping("Director automatico", GLFW.GLFW_KEY_R, CATEGORY);
    static final KeyMapping EFFECTS = new KeyMapping("Efectos del bodycam", GLFW.GLFW_KEY_V, CATEGORY);
    static final KeyMapping HUD = new KeyMapping("Carteles", GLFW.GLFW_KEY_H, CATEGORY);
    static final KeyMapping FREE_KEY = new KeyMapping("Camara libre", GLFW.GLFW_KEY_F, CATEGORY);
    static final KeyMapping OUTLINE = new KeyMapping("Contornos de jugadores", GLFW.GLFW_KEY_O, CATEGORY);

    private static final String[] EFFECT_MODES = {"clean", "off", "full"};
    private static final String[] EFFECT_LABELS = {"Limpio", "Sin efectos", "Bodycam completo"};

    private static boolean active, requested;
    private static ArenaNet.CamState state;
    private static int targetId = -1;
    private static Shot shot = Shot.SHOULDER;
    private static boolean director = true, hud = true, outlines;
    private static int effects;
    private static Marker eye;
    private static CameraType savedType;
    private static final RandomSource RND = RandomSource.create();

    // Movimiento de la camara (suavizado)
    private static Vec3 camPos;
    private static float camYaw, camPitch, camRoll, fov = 70, wantFov = 70;
    private static float orbit;
    private static Vec3 tripod;
    private static int shotTicks, directorWait = 160, fade, tripodCheck;
    private static int pendingTarget = -1;
    private static Shot pendingShot;

    private TourneyCam() {
    }

    @Mod.EventBusSubscriber(modid = ArenaMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Keys {
        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent event) {
            for (KeyMapping k : new KeyMapping[]{TOGGLE, NEXT, PREV, SHOT, DIRECTOR, EFFECTS, HUD, FREE_KEY, OUTLINE}) event.register(k);
        }
    }

    // ------------------------------------------------------------------ red

    public static void onState(ArenaNet.CamState s) {
        Minecraft mc = Minecraft.getInstance();
        if (!s.active()) {
            stop(false);
            return;
        }
        state = s;
        if (!active && requested) start();
        if (active && find(targetId) == null && !s.entries().isEmpty() && pendingTarget < 0) {
            cut(s.entries().get(RND.nextInt(s.entries().size())).id(), shot);
        }
    }

    private static ArenaNet.CamEntry find(int id) {
        if (state == null) return null;
        for (ArenaNet.CamEntry e : state.entries()) if (e.id() == id) return e;
        return null;
    }

    private static void send(byte action, int target) {
        ArenaNet.CHANNEL.sendToServer(new ArenaNet.CamAction(action, target));
    }

    // ------------------------------------------------------------------ encender y apagar

    private static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        active = true;
        requested = false;
        savedType = mc.options.getCameraType();
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        eye = new Marker(EntityType.MARKER, mc.level);
        camPos = mc.player.getEyePosition();
        eye.setPos(camPos);
        camYaw = mc.player.getYRot();
        camPitch = mc.player.getXRot();
        mc.setCameraEntity(eye);
        System.setProperty("bodycam.cam", EFFECT_MODES[effects]);
        fade = 10;
    }

    private static void stop(boolean tellServer) {
        Minecraft mc = Minecraft.getInstance();
        if (tellServer) send(ArenaNet.CamAction.STOP, 0);
        if (!active) {
            requested = false;
            return;
        }
        active = false;
        requested = false;
        System.clearProperty("bodycam.cam");
        if (mc.player != null) mc.setCameraEntity(mc.player);
        if (savedType != null) mc.options.setCameraType(savedType);
        mc.options.keySpectatorOutlines.setDown(false);
        shot = Shot.SHOULDER;
        eye = null;
        targetId = -1;
        state = null;
    }

    // ------------------------------------------------------------------ cada tick

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        while (TOGGLE.consumeClick()) {
            if (active) {
                stop(true);
            } else {
                requested = true;
                send(ArenaNet.CamAction.START, 0);
            }
        }
        if (!active) return;
        while (NEXT.consumeClick()) step(1);
        while (PREV.consumeClick()) step(-1);
        while (SHOT.consumeClick()) {
            Shot next = Shot.values()[(shot.ordinal() + 1) % Shot.values().length];
            if (next == Shot.FREE) next = Shot.POV;
            cut(targetId, next);
        }
        while (FREE_KEY.consumeClick()) {
            if (shot == Shot.FREE) {
                cut(targetId, Shot.SHOULDER);
            } else {
                shot = Shot.FREE;
                director = false;
                send(ArenaNet.CamAction.FOLLOW, -1);
                mc.setCameraEntity(mc.player);
                mc.player.displayClientMessage(Component.literal("Camara libre: volas con WASD, espacio y shift"), true);
            }
        }
        while (OUTLINE.consumeClick()) outlines = !outlines;
        mc.options.keySpectatorOutlines.setDown(shot == Shot.FREE || outlines);
        while (DIRECTOR.consumeClick()) {
            director = !director;
            mc.player.displayClientMessage(Component.literal("Director automatico: " + (director ? "si" : "no")), true);
        }
        while (EFFECTS.consumeClick()) {
            effects = (effects + 1) % EFFECT_MODES.length;
            System.setProperty("bodycam.cam", EFFECT_MODES[effects]);
            mc.player.displayClientMessage(Component.literal("Efectos: " + EFFECT_LABELS[effects]), true);
        }
        while (HUD.consumeClick()) hud = !hud;
        if (shot == Shot.FREE && pendingTarget < 0) {
            if (mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
            return;
        }
        if (mc.getCameraEntity() != eye) mc.setCameraEntity(eye);
        if (mc.options.getCameraType() != CameraType.FIRST_PERSON) mc.options.setCameraType(CameraType.FIRST_PERSON);

        // Corte con fundido a negro
        if (fade > 0) fade--;
        if (pendingTarget >= 0 && fade == 4) {
            targetId = pendingTarget;
            shot = pendingShot;
            pendingTarget = -1;
            shotTicks = 0;
            tripod = null;
            orbit = RND.nextFloat() * 360;
            send(ArenaNet.CamAction.FOLLOW, targetId);
            LivingEntity t = target();
            if (t != null) snap(t);
        }
        shotTicks++;
        if (director) direct();
        move();
    }

    private static void step(int dir) {
        if (state == null || state.entries().isEmpty()) return;
        List<ArenaNet.CamEntry> list = state.entries();
        int i = 0;
        for (int k = 0; k < list.size(); k++) if (list.get(k).id() == targetId) i = k;
        int next = Math.floorMod(i + dir, list.size());
        cut(list.get(next).id(), shot == Shot.FREE ? Shot.SHOULDER : shot);
        directorWait = 400; // si lo elegis a mano, el director espera un rato
    }

    private static void cut(int id, Shot s) {
        if (s == Shot.FREE) s = Shot.SHOULDER;
        pendingTarget = id;
        pendingShot = s;
        fade = 8;
    }

    static LivingEntity target() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        Entity e = mc.level.getEntity(targetId);
        return e instanceof LivingEntity l ? l : null;
    }

    /** Director automatico: va a donde hay accion y cambia de plano cada tanto. */
    private static void direct() {
        if (state == null || state.entries().isEmpty() || pendingTarget >= 0) return;
        if (directorWait > 0) directorWait--;
        ArenaNet.CamEntry cur = find(targetId);
        ArenaNet.CamEntry hot = null;
        for (ArenaNet.CamEntry e : state.entries()) if (hot == null || e.heat() > hot.heat()) hot = e;
        boolean lost = cur == null;
        boolean better = hot != null && cur != null && hot.id() != cur.id() && hot.heat() > 0.6f && cur.heat() < 0.2f && shotTicks > 60;
        if (lost || better || directorWait <= 0) {
            ArenaNet.CamEntry pick = pickWeighted();
            boolean action = pick != null && pick.heat() > 0.4f;
            Shot s;
            float r = RND.nextFloat();
            boolean duel = pick != null && pick.rival() >= 0 && Minecraft.getInstance().level.getEntity(pick.rival()) != null;
            if (duel && r < 0.4f) s = Shot.DUEL;
            else if (action) s = r < 0.55f ? Shot.SHOULDER : r < 0.7f ? Shot.POV : r < 0.82f ? Shot.TRIPOD : r < 0.92f ? Shot.SIDE : Shot.FRONT;
            else s = r < 0.22f ? Shot.ORBIT : r < 0.42f ? Shot.DRONE : r < 0.6f ? Shot.TRIPOD : r < 0.72f ? Shot.TOP : r < 0.86f ? Shot.SIDE : Shot.FRONT;
            // A veces solo cambia el plano y se queda con el mismo jugador
            int id = pick == null ? targetId : (cur != null && !lost && RND.nextFloat() < 0.3f ? cur.id() : pick.id());
            cut(id, s);
            directorWait = 140 + RND.nextInt(160);
        }
    }

    private static ArenaNet.CamEntry pickWeighted() {
        float total = 0;
        for (ArenaNet.CamEntry e : state.entries()) total += e.heat() * e.heat() + 0.08f;
        float r = RND.nextFloat() * total;
        for (ArenaNet.CamEntry e : state.entries()) {
            r -= e.heat() * e.heat() + 0.08f;
            if (r <= 0) return e;
        }
        return state.entries().get(0);
    }

    // ------------------------------------------------------------------ planos

    private static void snap(LivingEntity t) {
        Target want = desired(t, 1f);
        if (want == null) return;
        camPos = want.pos;
        camYaw = want.yaw;
        camPitch = want.pitch;
        fov = wantFov = want.fov;
    }

    private record Target(Vec3 pos, float yaw, float pitch, float fov, float smooth, float roll) {
    }

    private static Target desired(LivingEntity t, float partial) {
        Vec3 eyePos = t.getEyePosition(partial);
        float tYaw = t.getViewYRot(partial);
        float tPitch = t.getViewXRot(partial);
        Vec3 look = Vec3.directionFromRotation(Mth.clamp(tPitch, -40, 40), tYaw);
        Vec3 right = new Vec3(-look.z, 0, look.x).normalize();
        Vec3 chest = t.position().add(0, t.getBbHeight() * 0.65, 0);
        switch (shot) {
            case POV -> {
                return new Target(eyePos, tYaw, tPitch, 78, 0.6f, 0);
            }
            case SHOULDER -> {
                Vec3 pos = clip(eyePos, eyePos.subtract(look.scale(2.3)).add(right.scale(0.75)).add(0, 0.2, 0));
                Vec3 aim = eyePos.add(Vec3.directionFromRotation(tPitch, tYaw).scale(25));
                return lookAt(pos, aim, 68, 0.35f, 0);
            }
            case ORBIT -> {
                orbit += 0.45f;
                double r = 4.6;
                Vec3 pos = clip(chest, chest.add(Math.cos(Math.toRadians(orbit)) * r, 1.1, Math.sin(Math.toRadians(orbit)) * r));
                return lookAt(pos, chest, 60, 0.25f, 0);
            }
            case DRONE -> {
                Vec3 back = new Vec3(look.x, 0, look.z).normalize();
                Vec3 pos = clip(chest, chest.subtract(back.scale(6)).add(right.scale(1.5)).add(0, 3.2, 0));
                return lookAt(pos, chest, 64, 0.07f, 0);
            }
            case FRONT -> {
                Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
                Vec3 pos = clip(eyePos, eyePos.add(flat.scale(2.7)).add(right.scale(0.4)).add(0, -0.15, 0));
                return lookAt(pos, eyePos.add(0, -0.15, 0), 62, 0.3f, 0);
            }
            case SIDE -> {
                Vec3 pos = clip(chest, chest.add(right.scale(4.2)).add(0, 0.5, 0));
                return lookAt(pos, chest.add(look.scale(0.8)), 58, 0.18f, 0);
            }
            case TOP -> {
                Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
                Vec3 pos = clip(chest, chest.add(0, 9, 0).subtract(flat.scale(1.5)));
                return lookAt(pos, chest, 62, 0.15f, 0);
            }
            case DUEL -> {
                ArenaNet.CamEntry me = find(targetId);
                Entity rival = me != null && me.rival() >= 0 ? Minecraft.getInstance().level.getEntity(me.rival()) : null;
                if (rival == null) {
                    Vec3 pos = clip(eyePos, eyePos.subtract(look.scale(2.3)).add(right.scale(0.75)).add(0, 0.2, 0));
                    return lookAt(pos, eyePos.add(Vec3.directionFromRotation(tPitch, tYaw).scale(25)), 68, 0.35f, 0);
                }
                Vec3 other = rival.position().add(0, rival.getBbHeight() * 0.65, 0);
                Vec3 mid = chest.add(other).scale(0.5);
                Vec3 dir = other.subtract(chest);
                double dist = dir.length();
                Vec3 perp = new Vec3(-dir.z, 0, dir.x).normalize();
                double back = Math.max(4.5, dist * 0.85);
                Vec3 pos = clip(mid, mid.add(perp.scale(back)).add(0, 1.6, 0));
                float zoom = (float) Mth.clamp(Math.toDegrees(2 * Math.atan((dist / 2 + 1.8) / Math.max(pos.distanceTo(mid), 1))), 40, 85);
                return lookAt(pos, mid, zoom, 0.12f, 0);
            }
            case FREE -> {
                return null;
            }
            case TRIPOD -> {
                if (tripod == null || --tripodCheck <= 0) {
                    tripodCheck = 20;
                    if (tripod == null || tripod.distanceTo(chest) > 16 || !sees(tripod, chest)) tripod = findTripod(t, chest);
                }
                Vec3 pos = tripod != null ? tripod : chest.add(4, 2, 4);
                double d = pos.distanceTo(chest);
                float zoom = (float) Mth.clamp(Math.toDegrees(2 * Math.atan(2.6 / Math.max(d, 1))), 22, 70);
                return lookAt(pos, chest, zoom, 1f, 0);
            }
        }
        return null;
    }

    private static Target lookAt(Vec3 pos, Vec3 at, float f, float smooth, float roll) {
        Vec3 d = at.subtract(pos);
        float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG);
        return new Target(pos, yaw, pitch, f, smooth, roll);
    }

    /** La camara no atraviesa paredes: se acerca si hay algo en el medio. */
    private static Vec3 clip(Vec3 from, Vec3 to) {
        Minecraft mc = Minecraft.getInstance();
        var hit = mc.level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, eye));
        if (hit.getType() == HitResult.Type.MISS) return to;
        Vec3 dir = to.subtract(from);
        double len = dir.length();
        double keep = Math.max(0.3, hit.getLocation().distanceTo(from) - 0.3);
        return from.add(dir.scale(keep / Math.max(len, 0.001)));
    }

    private static boolean sees(Vec3 from, Vec3 to) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, eye)).getType() == HitResult.Type.MISS;
    }

    /** Busca un lugar fijo a unos metros, con vista libre, para un plano de tripode. */
    private static Vec3 findTripod(LivingEntity t, Vec3 chest) {
        Vec3 best = null;
        double bestScore = -1;
        for (int i = 0; i < 16; i++) {
            double a = RND.nextDouble() * Math.PI * 2;
            double r = 5 + RND.nextDouble() * 7;
            Vec3 p = chest.add(Math.cos(a) * r, 0.6 + RND.nextDouble() * 2.2, Math.sin(a) * r);
            Vec3 c = clip(chest, p);
            double dist = c.distanceTo(chest);
            if (dist < 3.5) continue;
            double score = dist + RND.nextDouble() * 2;
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private static void move() {
        LivingEntity t = target();
        if (t == null || eye == null) return;
        Target want = desired(t, 1f);
        if (want == null) return;
        float k = want.smooth;
        camPos = camPos == null ? want.pos : camPos.lerp(want.pos, k);
        camYaw += Mth.wrapDegrees(want.yaw - camYaw) * Math.min(1, k * 1.4f);
        camPitch += (want.pitch - camPitch) * Math.min(1, k * 1.4f);
        wantFov = want.fov;
        // Una inclinacion leve en los planos en movimiento, como camara en mano
        float targetRoll = shot == Shot.DRONE ? Mth.clamp(Mth.wrapDegrees(want.yaw - camYaw) * 0.3f, -6, 6)
                : shot == Shot.ORBIT ? -3 : 0;
        camRoll += (targetRoll - camRoll) * 0.08f;
        eye.setOldPosAndRot();
        eye.setPos(camPos.x, camPos.y, camPos.z);
        eye.setYRot(camYaw);
        eye.setXRot(Mth.clamp(camPitch, -89, 89));
    }

    // ------------------------------------------------------------------ vista

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void angles(ViewportEvent.ComputeCameraAngles event) {
        if (!active) return;
        event.setRoll(camRoll);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFov(ViewportEvent.ComputeFov event) {
        if (!active || !event.usedConfiguredFov()) return;
        fov += (wantFov - fov) * 0.08f;
        event.setFOV(fov);
    }

    /** No se dibuja el propio admin, ni el jugador en primera persona (la camara esta en su cabeza). */
    @SubscribeEvent
    public static void hidePlayers(RenderPlayerEvent.Pre event) {
        if (!active) return;
        Player p = event.getEntity();
        Minecraft mc = Minecraft.getInstance();
        if (p == mc.player || (shot == Shot.POV && p.getId() == targetId)) event.setCanceled(true);
    }

    /** Sin la interfaz del admin: solo el chat y los carteles de la transmision. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHud(RenderGuiOverlayEvent.Pre event) {
        if (active && event.getOverlay() != VanillaGuiOverlay.CHAT_PANEL.type()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        stop(false);
    }

    // ------------------------------------------------------------------ carteles

    @SubscribeEvent
    public static void overlay(RenderGuiEvent.Post event) {
        if (!active) return;
        Minecraft mc = Minecraft.getInstance();
        GuiGraphics g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        if (fade > 0) {
            float a = fade > 4 ? (8 - fade) / 4f : fade / 4f;
            g.fill(0, 0, w, h, ((int) (Mth.clamp(a, 0, 1) * 255) << 24));
        }
        if (!hud || mc.options.hideGui) return;
        Font font = mc.font;
        long time = System.currentTimeMillis();

        // Arriba a la izquierda: en vivo y plano
        if ((time / 600) % 2 == 0) g.fill(10, 10, 16, 16, 0xFFE02020);
        if (shot == Shot.FREE) g.drawString(font, "F: volver · O: contornos", 10, 33, 0x88FFFFFF, true);
        g.drawString(font, "EN VIVO", 20, 9, 0xFFFFFFFF, true);
        g.drawString(font, shot.label.toUpperCase() + (director ? " · DIRECTOR" : ""), 10, 21, 0xAAFFFFFF, true);

        // Arriba a la derecha: cuantos quedan
        if (state != null && state.duos() > 0) {
            String left = "QUEDAN " + state.duos() + " DUOS · " + state.players() + " JUGADORES";
            int lw = font.width(left);
            g.fill(w - lw - 18, 6, w - 6, 20, 0xAA000000);
            g.drawString(font, left, w - lw - 12, 9, 0xFFFFFFFF, false);
        }

        // Abajo a la izquierda: el jugador en pantalla
        ArenaNet.CamEntry cur = find(targetId);
        LivingEntity t = target();
        if (cur != null) {
            int x = 14, y = h - 58;
            String name = cur.name();
            float health = t != null ? t.getHealth() : cur.health();
            float max = t != null ? t.getMaxHealth() : cur.maxHealth();
            int boxW = Math.max(150, font.width(name) * 2 + 24);
            g.fill(x, y, x + boxW, y + 44, 0xB0000000);
            g.fill(x, y, x + 4, y + 44, 0xFF000000 | cur.color());
            g.pose().pushPose();
            g.pose().translate(x + 10, y + 6, 0);
            g.pose().scale(1.6f, 1.6f, 1);
            g.drawString(font, name, 0, 0, 0xFFFFFFFF, false);
            g.pose().popPose();
            float frac = Mth.clamp(health / Math.max(1, max), 0, 1);
            int barW = boxW - 20;
            g.fill(x + 10, y + 24, x + 10 + barW, y + 28, 0xFF303030);
            int col = frac > 0.5f ? 0xFF4CD964 : frac > 0.25f ? 0xFFFFC107 : 0xFFE53935;
            g.fill(x + 10, y + 24, x + 10 + (int) (barW * frac), y + 28, col);
            if (t != null) {
                ItemStack held = t.getMainHandItem();
                if (!held.isEmpty()) {
                    g.renderItem(held, x + 10, y + 30);
                    g.drawString(font, held.getHoverName().getString(), x + 30, y + 34, 0xFFDDDDDD, false);
                }
            }
        }

        // A la derecha: la lista de jugadores
        if (state != null) {
            int y = 34;
            List<ArenaNet.CamEntry> list = new ArrayList<>(state.entries());
            for (ArenaNet.CamEntry e : list) {
                if (y > h - 70) break;
                String n = e.name();
                int nw = font.width(n);
                boolean on = e.id() == targetId;
                g.fill(w - nw - 22, y - 2, w - 6, y + 10, on ? 0xCC202020 : 0x80000000);
                g.fill(w - nw - 22, y - 2, w - nw - 20, y + 10, 0xFF000000 | e.color());
                if (e.heat() > 0.3f) g.fill(w - 12, y + 2, w - 8, y + 6, 0xFFE02020);
                g.drawString(font, n, w - nw - 16, y, on ? 0xFFFFFFFF : 0xFFBBBBBB, false);
                y += 13;
            }
        }
        if (t == null && cur != null) g.drawCenteredString(font, "Buscando a " + cur.name() + "...", w / 2, h / 2, 0xFFFFFFFF);
    }
}
