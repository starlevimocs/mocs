package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

/**
 * Exposicion automatica como la de una camara real: mide la luz donde estan los ojos y se adapta
 * despacio. Al entrar a la luz la imagen se quema un momento; al entrar a la oscuridad queda negra
 * y se va aclarando.
 */
final class AutoExposure {
    private static float adapted = -1;
    private static long last;

    private AutoExposure() {
    }

    static float update() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !BodycamConfig.EXPOSURE.get()) {
            adapted = -1;
            return 1;
        }
        BlockPos eye = BlockPos.containing(mc.player.getEyePosition());
        float light = mc.level.getMaxLocalRawBrightness(eye) / 15f;
        float lum = 0.06f + 0.94f * light * light;
        long now = System.nanoTime();
        float dt = adapted < 0 ? 0 : Math.min((now - last) / 1.0e9f, 0.2f);
        last = now;
        if (adapted < 0) adapted = lum;
        // Se adapta en un segundo y medio; mas rapido hacia la luz que hacia la oscuridad, como el ojo
        float speed = lum > adapted ? 1.6f : 0.9f;
        adapted += (lum - adapted) * (1 - (float) Math.exp(-speed * dt));
        float ratio = lum / Math.max(adapted, 0.02f);
        return Mth.clamp((float) Math.pow(ratio, 0.75), 0.35f, 2.4f);
    }
}
