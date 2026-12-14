package com.starlevi.arena.world;

import com.starlevi.arena.plan.Layout;
import com.starlevi.arena.plan.Placement;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashMap;
import java.util.Map;

/**
 * Traduce las piezas del plano a bloques reales, distintos en cada zona.
 * Cada opcion es "mod:bloque[prop=valor]" con alternativas separadas por "|": si un mod falta
 * se usa la siguiente, y al final siempre hay un bloque de Minecraft.
 */
public final class Palette {
    private static final Map<String, BlockState> CACHE = new HashMap<>();

    //                                     OFICINAS / HOSPITAL / DEPOSITO / ESTACIONAMIENTO / CENTRO
    private static final String[] FLOOR = {
            "sa_decor:mustard_commercial_floor|minecraft:yellow_terracotta",
            "sa_decor:cracked_white_tiles|minecraft:white_concrete",
            "sa_decor:polished_concrete|minecraft:smooth_stone",
            "sa_decor:asphalt|minecraft:black_concrete",
            "doomsday_decoration:marble|minecraft:polished_diorite"};
    private static final String[] FLOOR_ALT = {
            "sa_decor:black_commercial_floor|minecraft:brown_terracotta",
            "doomsday_decoration:floortiles|minecraft:white_concrete",
            "sa_decor:cracked_polished_concrete|minecraft:andesite",
            "sa_decor:cracked_asphalt|minecraft:gray_concrete",
            "doomsday_decoration:marble|minecraft:polished_diorite"};
    private static final String[] WALL = {
            "sa_decor:beige_commercial_wall|minecraft:sandstone",
            "minecraft:white_concrete",
            "sa_decor:cinder_block|minecraft:stone_bricks",
            "sa_decor:polished_concrete|minecraft:light_gray_concrete",
            "sa_decor:dark_brick_wall|minecraft:bricks"};
    private static final String[] WALL_ALT = {
            "sa_decor:dirty_beige_commercial_wall|minecraft:sandstone",
            "sa_decor:cracked_white_tiles|minecraft:white_concrete",
            "sa_decor:broken_cinder_block[variant=0]|minecraft:cracked_stone_bricks",
            "sa_decor:cracked_polished_concrete|minecraft:light_gray_concrete",
            "sa_decor:damaged_dark_brick_wall[variant=1]|minecraft:bricks"};
    private static final String[] CEILING = {
            "sa_decor:ceiling_tile[facing=north]|minecraft:smooth_quartz",
            "sa_decor:ceiling_tile[facing=north]|minecraft:smooth_quartz",
            "sa_decor:polished_concrete|minecraft:gray_concrete",
            "sa_decor:polished_concrete|minecraft:gray_concrete",
            "sa_decor:ceiling_tile[facing=north]|minecraft:smooth_quartz"};
    private static final String[] CEILING_ALT = {
            "sa_decor:broken_ceiling_tile[facing=north]|minecraft:smooth_quartz",
            "sa_decor:broken_ceiling_tile[facing=north]|minecraft:smooth_quartz",
            "sa_decor:cracked_polished_concrete|minecraft:gray_concrete",
            "sa_decor:cracked_polished_concrete|minecraft:gray_concrete",
            "sa_decor:broken_ceiling_tile[facing=north]|minecraft:smooth_quartz"};
    private static final String[] DOOR = {
            "sa_decor:cream_paneled_door|minecraft:spruce_door",
            "sa_decor:mint_paneled_door|minecraft:birch_door",
            "sa_decor:blue_industrial_door|minecraft:spruce_door",
            "sa_decor:gray_steel_door|minecraft:dark_oak_door",
            "sa_decor:security_door|minecraft:dark_oak_door"};
    private static final String[][] COVER = {
            {"doomsday_decoration:officepartitiondesk", "doomsday_decoration:sofa", "doomsday_decoration:lockers", "doomsday_decoration:officepartitiondesk"},
            {"doomsday_decoration:lockers", "doomsday_decoration:goodsshelves", "doomsday_decoration:officepartitiondesk", "doomsday_decoration:sofa"},
            {"sa_decor:sand_bag[type=double]", "sa_decor:oil_barrel", "sa_decor:oil_barrel_blue", "doomsday_decoration:goodsshelves"},
            {"sa_decor:concrete_barrier_small[shape=straight]", "sa_decor:oil_barrel_red", "sa_decor:oil_barrel_yellow", "sa_decor:sand_bag[type=double]"},
            {"sa_decor:sand_bag[type=double]", "sa_decor:concrete_barrier_small[shape=straight]", "sa_decor:oil_barrel", "sa_decor:sand_bag[type=double]"}};
    private static final String[] COVER_FALLBACK = {"minecraft:barrel", "minecraft:bookshelf", "minecraft:barrel", "minecraft:polished_andesite", "minecraft:barrel"};
    private static final String[] ROW = {
            "doomsday_decoration:officepartitiondesk|minecraft:spruce_planks",
            "doomsday_decoration:lockers|minecraft:iron_block",
            "doomsday_decoration:goodsshelves|minecraft:bookshelf",
            "sa_decor:concrete_barrier_small[shape=straight]|minecraft:polished_andesite",
            "sa_decor:sand_bag[type=double]|minecraft:mud_bricks"};
    /** Contenedores: [zona][tipo] con tipo = arma, municion, medico, comida, varios. */
    private static final String[][] CONTAINER = {
            {"sa_decor:safe", "sa_decor:ammo_box", "sa_decor:medicinal_cabinet", "sa_decor:counter_cabinet", "sa_decor:cardboard_box"},
            {"sa_decor:handgun_case", "sa_decor:ammo_box", "sa_decor:hospital_cabinet", "sa_decor:counter_cabinet", "sa_decor:counter_cabinet"},
            {"sa_decor:military_crate", "sa_decor:ammo_box", "sa_decor:medicinal_crate", "sa_decor:food_crate", "sa_decor:oak_supply_crate"},
            {"sa_decor:military_crate", "sa_decor:ammo_box", "sa_decor:medicinal_crate", "sa_decor:food_crate", "sa_decor:tool_storage"},
            {"sa_decor:military_crate", "sa_decor:ammo_box", "sa_decor:medicinal_crate", "sa_decor:food_crate", "sa_decor:oak_supply_crate"}};
    private static final String[][] DECAL = {
            {"sa_decor:paper_props", "doomsday_decoration:blood", "sa_decor:dirty_props", "doomsday_decoration:glassshards"},
            {"sa_decor:medical_props", "doomsday_decoration:blood", "doomsday_decoration:blood_2", "sa_decor:blood_props"},
            {"sa_decor:ammo_props", "sa_decor:dirty_props", "doomsday_decoration:blood", "sa_decor:garbage_props"},
            {"sa_decor:garbage_props", "doomsday_decoration:glassshards", "sa_decor:dirty_props", "doomsday_decoration:caution_wet_floor"},
            {"sa_decor:blood_props", "sa_decor:ammo_props", "doomsday_decoration:blood_2", "doomsday_decoration:glassshards"}};
    private static final String[] WALL_DECOR = {"doomsday_decoration:fire_extinguisher", "doomsday_decoration:bullethole"};
    private static final String[] LAMP = {"doomsday_decoration:fluorescentlamp_1", "doomsday_decoration:fluorescentlamp_3", "doomsday_decoration:fluorescentlamp_2"};
    private static final String SIGN = "sa_decor:exit_sign[lit=true]|doomsday_decoration:exit|minecraft:air";

    public static final String[] TIER_NAMES = {"bajo", "medio", "alto", "elite"};
    private static final String[] KIND_NAMES = {"arma", "municion", "medico", "comida", "varios"};

    private Palette() {
    }

    public static BlockState floor(int theme, boolean alt) {
        return parse(alt ? FLOOR_ALT[theme] : FLOOR[theme]);
    }

    public static BlockState wall(int theme, boolean alt) {
        return parse(alt ? WALL_ALT[theme] : WALL[theme]);
    }

    public static BlockState ceiling(int theme, boolean alt) {
        return parse(alt ? CEILING_ALT[theme] : CEILING[theme]);
    }

    public static BlockState door(int theme) {
        return parse(DOOR[theme]);
    }

    public static ResourceLocation lootTable(int kind, int tier) {
        return new ResourceLocation("arena", KIND_NAMES[kind] + "_" + TIER_NAMES[tier]);
    }

    /** Bloque de una pieza del plano, ya girado. Null si no se coloca nada. */
    public static BlockState piece(Placement p) {
        int theme = Layout.themeAt(p.x(), p.z());
        BlockState state = switch (p.piece()) {
            case LAMP -> parse(LAMP[p.variant()] + "|minecraft:air");
            case LIGHT -> Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, p.variant());
            case COVER -> parse(COVER[theme][p.variant() & 3] + "|" + COVER_FALLBACK[theme]);
            case ROW -> parse(ROW[theme]);
            case CONTAINER -> with(parse(CONTAINER[theme][p.variant()] + "|minecraft:barrel"), "empty", "false");
            case DECAL -> with(parse(DECAL[theme][p.variant() & 3] + "|minecraft:air"), "variant", String.valueOf(p.variant()));
            case WALL_DECOR -> parse(WALL_DECOR[p.variant()] + "|minecraft:air");
            case SIGN -> parse(SIGN);
        };
        if (state.isAir()) {
            return null;
        }
        return with(with(state, "facing", direction(p.facing()).getSerializedName()), "open", "false");
    }

    public static Direction direction(int facing) {
        return switch (facing & 3) {
            case 0 -> Direction.NORTH;
            case 1 -> Direction.EAST;
            case 2 -> Direction.SOUTH;
            default -> Direction.WEST;
        };
    }

    /** Lee "mod:bloque[a=b,c=d]|alternativa". Devuelve aire si no existe ninguna. */
    public static BlockState parse(String spec) {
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
                if (rl == null || !ForgeRegistries.BLOCKS.containsKey(rl)) {
                    continue;
                }
                Block block = ForgeRegistries.BLOCKS.getValue(rl);
                BlockState state = block.defaultBlockState();
                for (String kv : props.split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq > 0) {
                        state = with(state, kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                    }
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
