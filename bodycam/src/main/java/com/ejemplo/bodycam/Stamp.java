package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Sello de fecha, hora y camara en la esquina, como en las grabaciones reales. */
@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class Stamp {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm:ss");

    @SubscribeEvent
    public static void draw(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientKeys.enabled || !BodycamConfig.STAMP.get() || mc.player == null || Broadcast.active() && !"full".equals(Broadcast.mode())) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        String id = "BODYCAM  " + mc.player.getGameProfile().getName().toUpperCase(Locale.ROOT);
        String time = LocalDateTime.now().format(FORMAT);
        int right = g.guiWidth() - 8;
        g.drawString(font, id, right - font.width(id), 8, 0xE6FFFFFF, true);
        g.drawString(font, time, right - font.width(time), 19, 0xE6FFFFFF, true);
    }
}
