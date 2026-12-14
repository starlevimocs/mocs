package com.ejemplo.bodycam;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Efectos de camara, todos en un solo filtro de pantalla (sin Oculus):
 * lente, aberracion, nitidez, desenfoque al girar, aire cargado por distancia,
 * resplandor de luces, color de camara, grano y vineta.
 */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class LensFilter {
    private static final ResourceLocation POST = new ResourceLocation(BodycamMod.ID, "shaders/post/bodycam.json");
    private static PostChain chain;
    private static List<PostPass> passes = List.of();
    private static int width, height;
    private static boolean failed;
    /** Deformacion aplicada en este cuadro (0 si el filtro no corre). La usa la mira. */
    public static float currentDistortion;
    private static float underwater;

    private static boolean shouldRun() {
        Minecraft mc = Minecraft.getInstance();
        return ClientKeys.enabled && BodycamConfig.SHADER.get() && !failed && mc.level != null && !Broadcast.filterOff();
    }

    /** Crea la cadena de efectos o la adapta al tamano de la ventana. */
    private static boolean prepare(RenderTarget main) {
        Minecraft mc = Minecraft.getInstance();
        try {
            if (chain == null) {
                chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), main, POST);
                passes = findPasses(chain);
                width = height = 0;
            }
            if (width != main.width || height != main.height) {
                width = main.width;
                height = main.height;
                chain.resize(width, height);
            }
            return true;
        } catch (Exception e) {
            fail(e);
            return false;
        }
    }

    /**
     * Guarda la profundidad del mundo antes de que se dibuje la mano, porque Minecraft la borra.
     * Sirve para la niebla y para no desenfocar el arma.
     */
    @SubscribeEvent
    public static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !shouldRun()) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (!prepare(main)) {
            return;
        }
        RenderTarget depth = chain.getTempTarget("worlddepth");
        if (depth != null) {
            depth.copyDepthFrom(main);
            main.bindWrite(false);
        }
    }

    @SubscribeEvent
    public static void beforeHud(RenderGuiEvent.Pre event) {
        apply(event.getPartialTick());
    }

    // Con F1 el HUD no se dibuja, asi que se aplica al final del cuadro
    @SubscribeEvent
    public static void onRenderEnd(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.phase == TickEvent.Phase.END && mc.options.hideGui && mc.screen == null) {
            apply(event.renderTickTime);
        }
    }

    private static void apply(float partialTick) {
        currentDistortion = 0;
        if (!shouldRun()) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (!prepare(main)) {
            return;
        }
        try {
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.resetTextureMatrix();
            setUniforms();
            chain.process(partialTick);
        } catch (Exception e) {
            fail(e);
        }
        main.bindWrite(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private static void setUniforms() {
        Minecraft mc = Minecraft.getInstance();
        // La imagen se distorsiona mas cuanto mas agitado esta el jugador
        float e = Exertion.level;
        float pulse = 0.5f + 0.5f * Mth.sin(Exertion.breathPhase());
        currentDistortion = 0.35f + 0.08f * e * pulse;

        // Desenfoque al girar: cuanto se movio la imagen durante un "obturador" de 1/60 s
        float shutter = BodycamConfig.MOTION_BLUR.get().floatValue() / 60f;
        Window window = mc.getWindow();
        float aspect = (float) window.getWidth() / Math.max(1, window.getHeight());
        float tanHalf = (float) Math.tan(Math.toRadians(FreeAim.fov()) / 2);
        float vx = (float) Math.tan(Math.toRadians(Mth.clamp(CameraMotion.yawSpeed * shutter, -30, 30))) / (tanHalf * aspect) * 0.5f;
        float vy = (float) Math.tan(Math.toRadians(Mth.clamp(CameraMotion.pitchSpeed * shutter, -30, 30))) / tanHalf * 0.5f;
        boolean clean = Broadcast.clean();
        if (clean) vx = vy = 0;
        float grain = clean ? 0f : (0.07f + 0.06f * e) * BodycamConfig.GRAIN.get().floatValue();
        float lines = clean ? 0f : BodycamConfig.LINES.get().floatValue();
        float len = (float) Math.sqrt(vx * vx + vy * vy);
        if (len < 0.0008f) {
            vx = vy = 0;
        } else if (len > 0.05f) {
            vx *= 0.05f / len;
            vy *= 0.05f / len;
        }

        float exposure = AutoExposure.update();
        boolean wet = BodycamConfig.WATER.get()
                && mc.gameRenderer.getMainCamera().getFluidInCamera() == net.minecraft.world.level.material.FogType.WATER;
        underwater += ((wet ? 1f : 0f) - underwater) * 0.15f;
        for (PostPass pass : passes) {
            var effect = pass.getEffect();
            effect.safeGetUniform("Distortion").set(currentDistortion);
            effect.safeGetUniform("Aberration").set(0.004f + 0.014f * e * pulse);
            effect.safeGetUniform("Grain").set(grain);
            effect.safeGetUniform("Vignette").set(0.55f + 0.3f * e);
            effect.safeGetUniform("Far").set(mc.gameRenderer.getDepthFar());
            effect.safeGetUniform("Fog").set(BodycamConfig.FOG.get().floatValue());
            effect.safeGetUniform("Bloom").set(BodycamConfig.BLOOM.get().floatValue());
            effect.safeGetUniform("Sharpen").set(BodycamConfig.SHARPEN.get().floatValue());
            effect.safeGetUniform("BlurVelocity").set(vx, vy);
            effect.safeGetUniform("Exposure").set(exposure);
            effect.safeGetUniform("Ao").set(BodycamConfig.AO.get().floatValue());
            effect.safeGetUniform("Lines").set(lines);
            effect.safeGetUniform("Underwater").set(underwater);
            effect.safeGetUniform("TanHalfFov").set(tanHalf);
        }
    }

    /** PostChain no expone sus pasadas: se buscan por tipo para no depender de nombres internos. */
    private static List<PostPass> findPasses(PostChain target) throws IllegalAccessException {
        List<PostPass> found = new ArrayList<>();
        for (Field field : PostChain.class.getDeclaredFields()) {
            if (!List.class.isAssignableFrom(field.getType())) {
                continue;
            }
            field.setAccessible(true);
            for (Object item : (List<?>) field.get(target)) {
                if (item instanceof PostPass pass) {
                    found.add(pass);
                }
            }
        }
        return found;
    }

    private static void fail(Exception e) {
        failed = true;
        currentDistortion = 0;
        LogUtils.getLogger().error("Bodycam: no se pudo aplicar el shader", e);
    }

    /** Se llama al recargar recursos (F3+T) */
    public static void reset() {
        if (chain != null) {
            chain.close();
            chain = null;
        }
        passes = List.of();
        failed = false;
    }
}
