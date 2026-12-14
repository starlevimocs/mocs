package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** En la arena el agua de las piletas es clara: bajo el agua se ve mucho mas lejos. */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public final class WaterFog {
    private WaterFog() {
    }

    @SubscribeEvent
    public static void onFog(ViewportEvent.RenderFog event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getType() != FogType.WATER || !BodycamConfig.WATER.get() || mc.level == null
                || !mc.level.dimension().location().getNamespace().equals("arena")) {
            return;
        }
        event.setNearPlaneDistance(-4f);
        event.setFarPlaneDistance(Math.max(event.getFarPlaneDistance(), 56f));
        event.setCanceled(true);
    }
}
