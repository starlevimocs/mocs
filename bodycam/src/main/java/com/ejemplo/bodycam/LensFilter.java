package com.ejemplo.bodycam;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Field;
import java.util.List;

/** Aplica el shader sobre la imagen del mundo (y la mano), antes de dibujar el HUD. */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class LensFilter {
    private static final ResourceLocation POST = new ResourceLocation(BodycamMod.ID, "shaders/post/bodycam.json");
    private static PostChain chain;
    private static int width, height;
    private static boolean failed;
    /** Deformacion aplicada en este cuadro (0 si el filtro no corre). La usa la mira. */
    public static float currentDistortion;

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
        Minecraft mc = Minecraft.getInstance();
        currentDistortion = 0;
        if (!ClientKeys.enabled || !BodycamConfig.SHADER.get() || failed || mc.level == null) {
            return;
        }
        RenderTarget main = mc.getMainRenderTarget();
        try {
            if (chain == null) {
                chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), main, POST);
                width = height = 0;
            }
            if (width != main.width || height != main.height) {
                width = main.width;
                height = main.height;
                chain.resize(width, height);
            }
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.resetTextureMatrix();
            applyExertion(chain);
            chain.process(partialTick);
        } catch (Exception e) {
            failed = true;
            currentDistortion = 0;
            LogUtils.getLogger().error("Bodycam: no se pudo aplicar el shader", e);
        }
        main.bindWrite(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    /** La imagen se distorsiona mas cuanto mas agitado esta el jugador */
    private static void applyExertion(PostChain target) throws IllegalAccessException {
        float e = Exertion.level;
        float pulse = 0.5f + 0.5f * Mth.sin(Exertion.breathPhase());
        currentDistortion = 0.35f + 0.08f * e * pulse;
        // PostChain no expone sus pasadas: se buscan por tipo para no depender de nombres internos
        for (Field field : PostChain.class.getDeclaredFields()) {
            if (!List.class.isAssignableFrom(field.getType())) {
                continue;
            }
            field.setAccessible(true);
            for (Object item : (List<?>) field.get(target)) {
                if (item instanceof PostPass pass) {
                    pass.getEffect().safeGetUniform("Distortion").set(currentDistortion);
                    pass.getEffect().safeGetUniform("Aberration").set(0.004f + 0.014f * e * pulse);
                    pass.getEffect().safeGetUniform("Grain").set(0.09f + 0.06f * e);
                    pass.getEffect().safeGetUniform("Vignette").set(0.55f + 0.3f * e);
                }
            }
        }
    }

    /** Se llama al recargar recursos (F3+T) */
    public static void reset() {
        if (chain != null) {
            chain.close();
            chain = null;
        }
        failed = false;
    }
}
