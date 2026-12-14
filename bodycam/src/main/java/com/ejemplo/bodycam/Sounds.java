package com.ejemplo.bodycam;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.function.Supplier;

@Mod.EventBusSubscriber(modid = BodycamMod.ID, value = Dist.CLIENT)
public class Sounds {

    /** Sonido continuo cuyo volumen cambia en cada tick. No se registra: el mod es solo de cliente. */
    private static class Loop extends AbstractTickableSoundInstance {
        private final Supplier<Float> target;

        Loop(String name, SoundSource source, Supplier<Float> target) {
            super(SoundEvent.createVariableRangeEvent(new ResourceLocation(BodycamMod.ID, name)),
                    source, SoundInstance.createUnseededRandom());
            this.target = target;
            this.looping = true;
            this.delay = 0;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.volume = 0.001f;
        }

        @Override
        public void tick() {
            if (!ClientKeys.enabled || Minecraft.getInstance().player == null || Broadcast.active()) {
                stop();
                return;
            }
            volume = Mth.lerp(0.15f, volume, target.get());
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }
    }

    private static Loop breath, wind, ambience;
    private static int retry;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.phase != TickEvent.Phase.END || mc.player == null || !ClientKeys.enabled || Broadcast.active() || --retry > 0) {
            return;
        }
        retry = 20;
        breath = keepPlaying(breath, "breath", SoundSource.PLAYERS, Sounds::breathVolume);
        wind = keepPlaying(wind, "wind", SoundSource.PLAYERS, Sounds::windVolume);
        ambience = keepPlaying(ambience, "ambience", SoundSource.AMBIENT,
                () -> BodycamConfig.AMBIENCE.get().floatValue());
    }

    private static Loop keepPlaying(Loop loop, String name, SoundSource source, Supplier<Float> volume) {
        if (loop != null && !loop.isStopped() && Minecraft.getInstance().getSoundManager().isActive(loop)) {
            return loop;
        }
        Loop next = new Loop(name, source, volume);
        Minecraft.getInstance().getSoundManager().play(next);
        return next;
    }

    private static float breathVolume() {
        float tired = Mth.clamp((Exertion.level - 0.25f) / 0.6f, 0, 1);
        return tired * BodycamConfig.BREATH.get().floatValue();
    }

    private static float windVolume() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return 0;
        }
        float speed = (float) player.getDeltaMovement().length();
        return Mth.clamp((speed - 0.12f) / 0.15f, 0, 1) * BodycamConfig.WIND.get().floatValue();
    }

    /** Reemplaza los pasos de los jugadores sobre alfombra y piedra o concreto. */
    @SubscribeEvent
    public static void footsteps(PlaySoundEvent event) {
        SoundInstance original = event.getSound();
        Minecraft mc = Minecraft.getInstance();
        if (!ClientKeys.enabled || original == null || mc.level == null
                || original.getSource() != SoundSource.PLAYERS) {
            return;
        }
        String path = original.getLocation().getPath();
        if (!path.endsWith(".step")) {
            return;
        }
        String material;
        if (path.contains("wool") || path.contains("carpet")) {
            material = "carpet";
        } else if (path.contains("stone") || path.contains("deepslate") || path.contains("tuff")
                || path.contains("brick")) {
            material = "concrete";
        } else {
            return;
        }
        Player walker = mc.level.getNearestPlayer(original.getX(), original.getY(), original.getZ(), 3, false);
        String mode = walker != null && walker.isSprinting() ? "run" : "walk";
        float volume = BodycamConfig.STEPS.get().floatValue() * (mode.equals("run") ? 1.0f : 0.6f);
        event.setSound(new SimpleSoundInstance(
                new ResourceLocation(BodycamMod.ID, "step." + material + "_" + mode),
                SoundSource.PLAYERS, volume, 0.95f + (float) Math.random() * 0.1f,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.LINEAR,
                original.getX(), original.getY(), original.getZ(), false));
    }
}
