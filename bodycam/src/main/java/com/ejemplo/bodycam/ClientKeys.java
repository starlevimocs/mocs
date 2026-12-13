package com.ejemplo.bodycam;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

public class ClientKeys {
    public static boolean enabled = true;

    private static final KeyMapping TOGGLE = new KeyMapping("key.bodycam.toggle",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, "key.categories.bodycam");

    @Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static class Setup {
        @SubscribeEvent
        public static void keys(RegisterKeyMappingsEvent event) {
            event.register(TOGGLE);
        }

        @SubscribeEvent
        public static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> LensFilter.reset());
        }
    }

    @Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
    public static class Input {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                while (TOGGLE.consumeClick()) {
                    enabled = !enabled;
                }
            }
        }
    }
}
