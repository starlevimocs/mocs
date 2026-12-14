package com.starlevi.arena.world;

import com.starlevi.arena.plan.Layout;
import com.starlevi.arena.plan.Piece;
import com.starlevi.arena.plan.Placement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Random;

/** Coloca el plano en la dimension de la arena. */
public final class ArenaBuilder {
    public static final ResourceKey<Level> DIMENSION =
            ResourceKey.create(Registries.DIMENSION, new ResourceLocation("arena", "arena"));
    /** Esquina noroeste del piso: asi el centro de la arena queda en x = 0, z = 0. */
    public static final BlockPos ORIGIN = new BlockPos(-(Layout.SIZE / 2), 64, -(Layout.SIZE / 2));
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private ArenaBuilder() {
    }

    public static int build(ServerLevel level, long seed) {
        Layout layout = new Layout(seed);
        ArenaData data = ArenaData.get(level);
        clear(level);
        data.chests.clear();
        data.spawns.clear();
        Random rnd = new Random(seed ^ 0x5DEECE66DL);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // Estructura: piso, techo, paredes y puertas
        for (int x = 0; x < Layout.SIZE; x++) {
            for (int z = 0; z < Layout.SIZE; z++) {
                int theme = Layout.themeAt(x, z);
                set(level, pos, x, 0, z, Palette.floor(theme, rnd.nextFloat() < 0.18f));
                set(level, pos, x, Layout.HEIGHT + 1, z, Palette.ceiling(theme, rnd.nextFloat() < 0.08f));
                int tile = layout.tiles[x][z];
                if (tile == Layout.WALL) {
                    for (int y = 1; y <= Layout.HEIGHT; y++) {
                        set(level, pos, x, y, z, Palette.wall(theme, rnd.nextFloat() < 0.15f));
                    }
                } else if (tile == Layout.DOOR_X || tile == Layout.DOOR_Z) {
                    placeDoor(level, pos, x, z, theme, tile == Layout.DOOR_X ? Direction.EAST : Direction.SOUTH, rnd.nextBoolean());
                    for (int y = 3; y <= Layout.HEIGHT; y++) {
                        set(level, pos, x, y, z, Palette.wall(theme, false));
                    }
                }
            }
        }

        // Muebles, cobertura, luces y detalles
        for (Placement p : layout.placements) {
            BlockState state = Palette.piece(p);
            if (state == null) {
                continue;
            }
            set(level, pos, p.x(), p.y(), p.z(), state);
            if (p.piece() == Piece.CONTAINER) {
                ResourceLocation table = Palette.lootTable(p.variant(), p.tier());
                BlockPos at = pos.immutable();
                fill(level, at, table, rnd.nextLong());
                data.chests.add(new ArenaData.Chest(at, table));
            }
        }

        for (int[] s : layout.spawns) {
            data.spawns.add(ORIGIN.offset(s[0], 1, s[1]));
        }
        data.center = ORIGIN.offset(Layout.SIZE / 2, 1, Layout.SIZE / 2);
        data.seed = seed;
        data.generated = true;
        data.setDirty();
        return data.chests.size();
    }

    /** Vacia los contenedores y les asigna loot nuevo. */
    public static int refill(ServerLevel level) {
        ArenaData data = ArenaData.get(level);
        Random rnd = new Random();
        int done = 0;
        for (ArenaData.Chest chest : data.chests) {
            if (fill(level, chest.pos(), chest.table(), rnd.nextLong())) {
                done++;
            }
        }
        return done;
    }

    private static boolean fill(ServerLevel level, BlockPos pos, ResourceLocation table, long seed) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            container.clearContent();
        }
        if (be instanceof RandomizableContainerBlockEntity randomizable) {
            // El loot se genera al abrirlo por primera vez
            randomizable.setLootTable(table, seed);
            randomizable.setChanged();
            return true;
        }
        return false;
    }

    private static void placeDoor(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int z, int theme,
                                  Direction facing, boolean hinge) {
        BlockState door = Palette.door(theme);
        door = Palette.with(door, "facing", facing.getSerializedName());
        door = Palette.with(door, "hinge", hinge ? "left" : "right");
        door = Palette.with(door, "open", "false");
        set(level, pos, x, 1, z, Palette.with(door, "half", "lower"));
        set(level, pos, x, 2, z, Palette.with(door, "half", "upper"));
    }

    private static void clear(ServerLevel level) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int x = -1; x <= Layout.SIZE; x++) {
            for (int z = -1; z <= Layout.SIZE; z++) {
                for (int y = -1; y <= Layout.HEIGHT + 2; y++) {
                    pos.set(ORIGIN.getX() + x, ORIGIN.getY() + y, ORIGIN.getZ() + z);
                    if (!level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, air, FLAGS);
                    }
                }
            }
        }
    }

    private static void set(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z, BlockState state) {
        pos.set(ORIGIN.getX() + x, ORIGIN.getY() + y, ORIGIN.getZ() + z);
        level.setBlock(pos, state, FLAGS);
    }
}
