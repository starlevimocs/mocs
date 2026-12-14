package com.starlevi.arena;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/** Sonidos de luces de Minecraft Found Footage. */
public final class ArenaSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, ArenaMod.ID);

    public static final RegistryObject<SoundEvent> LIGHT_BLINK = register("light_blink");
    public static final RegistryObject<SoundEvent> LIGHTS_OUT = register("lights_out");
    public static final RegistryObject<SoundEvent> LIGHTS_ON = register("lights_on");
    public static final RegistryObject<SoundEvent> EMERGENCY_ALARM = register("emergency_alarm");
    public static final RegistryObject<SoundEvent> FALLING = register("falling");
    public static final RegistryObject<SoundEvent> GLITCH = register("glitch");

    private ArenaSounds() {
    }

    private static RegistryObject<SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(ArenaMod.ID, name)));
    }

    public static void register(IEventBus bus) {
        SOUNDS.register(bus);
    }
}
