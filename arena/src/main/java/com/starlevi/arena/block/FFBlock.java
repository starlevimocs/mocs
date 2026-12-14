package com.starlevi.arena.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bloque generico para los bloques portados de Minecraft Found Footage. Las propiedades vienen de la
 * clase original y la forma de colision se calcula de su modelo (assets/arena/shapes.json).
 */
public class FFBlock extends Block implements SimpleWaterloggedBlock {
    /** Propiedades del proximo bloque a construir (Block las pide dentro del constructor). */
    static List<Property<?>> pending = List.of();

    private final JsonObject shapeDef;
    private final Map<BlockState, VoxelShape> shapes = new ConcurrentHashMap<>();

    FFBlock(Properties properties, JsonObject shapeDef) {
        super(properties);
        this.shapeDef = shapeDef;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(pending.toArray(new Property<?>[0]));
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.computeIfAbsent(state, s -> {
            try {
                return computeShape(s);
            } catch (RuntimeException e) {
                // Nunca romper la carga del juego por una forma: cubo completo
                return Shapes.block();
            }
        });
    }

    @Override
    public FluidState getFluidState(BlockState state) {
        if (state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED)) {
            return Fluids.WATER.getSource(false);
        }
        return super.getFluidState(state);
    }

    private VoxelShape computeShape(BlockState state) {
        if (shapeDef == null) {
            return Shapes.block();
        }
        if (shapeDef.has("variants")) {
            JsonObject variants = shapeDef.getAsJsonObject("variants");
            for (Map.Entry<String, JsonElement> e : variants.entrySet()) {
                if (matchesKey(state, e.getKey())) {
                    return toShape(e.getValue());
                }
            }
            return Shapes.block();
        }
        VoxelShape shape = Shapes.empty();
        for (JsonElement p : shapeDef.getAsJsonArray("parts")) {
            JsonObject part = p.getAsJsonObject();
            if (matchesWhen(state, part.getAsJsonObject("when"))) {
                shape = Shapes.or(shape, toShape(part.get("boxes")));
            }
        }
        return shape.isEmpty() ? Shapes.block() : shape;
    }

    private static VoxelShape toShape(JsonElement boxes) {
        if (boxes.isJsonPrimitive()) {
            return Shapes.block();
        }
        VoxelShape shape = Shapes.empty();
        for (JsonElement b : boxes.getAsJsonArray()) {
            JsonArray a = b.getAsJsonArray();
            double[] v = new double[6];
            for (int i = 0; i < 6; i++) v[i] = Math.max(0, Math.min(16, a.get(i).getAsDouble()));
            // Piezas del modelo fuera del bloque o invertidas: se ordenan y se descartan si no tienen volumen
            boolean empty = false;
            for (int i = 0; i < 3; i++) {
                if (v[i] > v[i + 3]) {
                    double t = v[i];
                    v[i] = v[i + 3];
                    v[i + 3] = t;
                }
                if (v[i + 3] - v[i] < 0.01) empty = true;
            }
            if (empty) continue;
            shape = Shapes.or(shape, Block.box(v[0], v[1], v[2], v[3], v[4], v[5]));
        }
        return shape.isEmpty() ? Shapes.block() : shape.optimize();
    }

    /** "facing=north,half=top": todas las propiedades nombradas tienen que coincidir. */
    private static boolean matchesKey(BlockState state, String key) {
        if (key.isEmpty()) return true;
        for (String kv : key.split(",")) {
            int eq = kv.indexOf('=');
            if (eq < 0 || !valueIs(state, kv.substring(0, eq), kv.substring(eq + 1))) return false;
        }
        return true;
    }

    private static boolean matchesWhen(BlockState state, JsonObject when) {
        if (when == null || when.size() == 0) return true;
        if (when.has("OR")) {
            for (JsonElement option : when.getAsJsonArray("OR")) {
                if (matchesWhen(state, option.getAsJsonObject())) return true;
            }
            return false;
        }
        for (Map.Entry<String, JsonElement> e : when.entrySet()) {
            boolean any = false;
            for (String v : e.getValue().getAsString().split("\\|")) {
                any |= valueIs(state, e.getKey(), v);
            }
            if (!any) return false;
        }
        return true;
    }

    private static boolean valueIs(BlockState state, String name, String value) {
        for (Property<?> p : state.getProperties()) {
            if (p.getName().equals(name)) {
                return name(state, p).equals(value);
            }
        }
        return false;
    }

    private static <T extends Comparable<T>> String name(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }
}
