package com.starlevi.arena.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.starlevi.arena.ArenaMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GlassBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Bloques de Minecraft Found Footage (SpacePotato, GPL-3.0), portados a Forge.
 * Son irrompibles: la arena no se puede romper.
 */
public final class ArenaBlocks {
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ArenaMod.ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ArenaMod.ID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ArenaMod.ID);
    private static final List<RegistryObject<Item>> ALL_ITEMS = new ArrayList<>();

    static {
        JsonObject shapes = read("/assets/arena/shapes.json").getAsJsonObject();
        for (JsonElement e : read("/assets/arena/ff_blocks.json").getAsJsonArray()) {
            JsonObject spec = e.getAsJsonObject();
            String name = spec.get("name").getAsString();
            String cls = spec.get("cls").getAsString();
            String copy = spec.get("copy").isJsonNull() ? "STONE" : spec.get("copy").getAsString();
            boolean full = spec.get("full").getAsBoolean();
            JsonObject shape = shapes.has(name) ? shapes.getAsJsonObject(name) : null;
            RegistryObject<Block> block = BLOCKS.register(name, () -> create(name, cls, copy, full, shape));
            ALL_ITEMS.add(ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties())));
        }
        TABS.register("arena", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.arena"))
                .icon(() -> new ItemStack(ALL_ITEMS.get(1).get()))
                .displayItems((params, output) -> ALL_ITEMS.forEach(i -> output.accept(i.get())))
                .build());
    }

    private ArenaBlocks() {
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TABS.register(modBus);
    }

    private static Block create(String name, String cls, String copy, boolean full, JsonObject shape) {
        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
                .strength(-1.0F, 3600000.0F)
                .noLootTable()
                .sound(sound(copy))
                .lightLevel(state -> light(cls, state));
        boolean seeThrough = !full || copy.equals("GLASS") || name.equals("pool_sky") || name.equals("window");
        if (seeThrough) {
            props = props.noOcclusion().isViewBlocking((s, l, p) -> false).isSuffocating((s, l, p) -> false);
        }
        if (cls.equals("SlabBlock")) {
            return new SlabBlock(props);
        }
        if (cls.equals("GlassBlock")) {
            return new GlassBlock(props);
        }
        FFBlock.pending = properties(name, cls);
        try {
            return new FFBlock(props, shape);
        } finally {
            FFBlock.pending = List.of();
        }
    }

    /**
     * En el mod original las luces iluminan con Veil (shaders). Aca dan luz comun de Minecraft,
     * salvo que esten en apagon (blackout).
     */
    private static int light(String cls, BlockState state) {
        int level = switch (cls) {
            case "FluorescentLightBlock", "CeilingLight" -> 15;
            case "ThinFluorescentLightBlock", "LampBlock" -> 14;
            case "TinyFluorescentLightBlock" -> 12;
            case "EmergencyLightBlock" -> 8;
            default -> 0;
        };
        if (level > 0) {
            for (Property<?> p : state.getProperties()) {
                if (p.getName().equals("blackout") && (Boolean) state.getValue(p)) return 0;
            }
        }
        return level;
    }

    private static List<Property<?>> properties(String name, String cls) {
        List<Property<?>> p = new ArrayList<>();
        switch (cls) {
            case "WallBlock" -> p.add(BooleanProperty.create("bottom_wall"));
            case "FluorescentLightBlock", "TinyFluorescentLightBlock" -> lights(p);
            case "ThinFluorescentLightBlock" -> {
                p.add(BlockStateProperties.ATTACH_FACE);
                p.add(BlockStateProperties.FACING);
                lights(p);
            }
            case "EmergencyLightBlock" -> {
                p.add(BooleanProperty.create("red_light"));
                p.add(BlockStateProperties.ATTACH_FACE);
                p.add(BlockStateProperties.HORIZONTAL_FACING);
            }
            case "CeilingLight" -> p.add(BooleanProperty.create("stopped"));
            case "WallText", "ChainFence", "NewStairs", "LampBlock", "PillarBlock", "RedMetalCasingBlock", "WindowBlock" ->
                    p.add(BlockStateProperties.HORIZONTAL_FACING);
            case "DrawingMarker" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(BooleanProperty.create("type"));
            }
            case "BottomTrim" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(IntegerProperty.create("sides", 1, 4));
            }
            case "ThinPipe" -> {
                p.add(BlockStateProperties.ATTACH_FACE);
                p.add(BlockStateProperties.FACING);
            }
            case "ThinPipeCorner" -> {
                p.add(BlockStateProperties.FACING);
                p.add(IntegerProperty.create("type", 0, 1));
            }
            case "Pipe" -> p.add(BlockStateProperties.FACING);
            case "PipeCorner" -> {
                p.add(BlockStateProperties.FACING);
                p.add(IntegerProperty.create("type", 0, 2));
            }
            case "SmallPipeSet" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(IntegerProperty.create("type", 0, 6));
            }
            case "PoolTileWall" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(IntegerProperty.create("type", 0, 1));
            }
            case "PoolTileSlopeBlock" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(BlockStateProperties.HALF);
                p.add(BlockStateProperties.WATERLOGGED);
            }
            case "DoubleSidedShelfBlock", "ShelfBlock" -> {
                p.add(BlockStateProperties.HORIZONTAL_FACING);
                p.add(IntegerProperty.create("stuff", 0, name.equals("one_sided_shelf") ? 5 : 4));
            }
            default -> {
            }
        }
        return p;
    }

    private static void lights(List<Property<?>> p) {
        p.add(BooleanProperty.create("on"));
        p.add(BooleanProperty.create("copy"));
        p.add(BooleanProperty.create("blackout"));
    }

    private static SoundType sound(String copy) {
        return switch (copy) {
            case "OAK_PLANKS" -> SoundType.WOOD;
            case "WHITE_WOOL" -> SoundType.WOOL;
            case "GLASS" -> SoundType.GLASS;
            case "IRON_BLOCK" -> SoundType.METAL;
            case "GRASS_BLOCK" -> SoundType.GRASS;
            default -> SoundType.STONE;
        };
    }

    private static JsonElement read(String path) {
        try (InputStream in = ArenaBlocks.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Falta " + path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
