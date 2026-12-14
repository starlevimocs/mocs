package com.starlevi.arena.world;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashMap;
import java.util.Map;

/** Convierte "mod:bloque[prop=valor]|alternativa" en un estado de bloque real. */
public final class Palette {
    private static final Map<String, BlockState> CACHE = new HashMap<>();

    private Palette() {
    }

    public static Direction direction(int facing) {
        return switch (facing & 3) {
            case 0 -> Direction.NORTH;
            case 1 -> Direction.EAST;
            case 2 -> Direction.SOUTH;
            default -> Direction.WEST;
        };
    }

    /** Devuelve aire si no existe ninguna de las opciones. */
    public static BlockState parse(String spec) {
        if (spec == null) return Blocks.AIR.defaultBlockState();
        return CACHE.computeIfAbsent(spec, s -> {
            for (String option : s.split("\\|")) {
                String id = option;
                String props = "";
                int bracket = option.indexOf('[');
                if (bracket >= 0) {
                    id = option.substring(0, bracket);
                    props = option.substring(bracket + 1, option.length() - 1);
                }
                ResourceLocation rl = ResourceLocation.tryParse(id);
                if (rl == null || !ForgeRegistries.BLOCKS.containsKey(rl)) continue;
                Block block = ForgeRegistries.BLOCKS.getValue(rl);
                BlockState state = block.defaultBlockState();
                for (String kv : props.split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq > 0) state = with(state, kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                }
                return state;
            }
            return Blocks.AIR.defaultBlockState();
        });
    }

    /** Cambia una propiedad por nombre si el bloque la tiene. */
    public static BlockState with(BlockState state, String name, String value) {
        Property<?> property = state.getBlock().getStateDefinition().getProperty(name);
        return property == null ? state : set(state, property, value);
    }

    private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }
}
