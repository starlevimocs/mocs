package com.starlevi.arena.world;

import com.starlevi.arena.plan.ArenaMap;
import com.starlevi.arena.plan.Template;
import com.starlevi.arena.plan.Zone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/** Construye el mapa por etapas, unas columnas por tick, para no trabar el servidor. */
@Mod.EventBusSubscriber(modid = "arena")
public final class ArenaBuilder {
    public static final ResourceKey<Level> DIMENSION =
            ResourceKey.create(Registries.DIMENSION, new ResourceLocation("arena", "arena"));
    /** Esquina noroeste del mapa: el centro queda en x = 0, z = 0. */
    public static final BlockPos ORIGIN = new BlockPos(-ArenaMap.SIZE / 2, 64, -ArenaMap.SIZE / 2);
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int BUDGET = 120_000;

    private static Job job;

    private ArenaBuilder() {
    }

    public static boolean busy() {
        return job != null;
    }

    public static void start(ServerLevel level, long seed, Consumer<Component> report) {
        report.accept(Component.literal("Planificando el mapa (semilla " + seed + ")..."));
        ArenaMap map = new ArenaMap(seed);
        job = new Job(level, map, report);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || job == null) return;
        try {
            if (job.step()) job = null;
        } catch (RuntimeException e) {
            job.report.accept(Component.literal("Error construyendo la arena: " + e));
            job = null;
            throw e;
        }
    }

    private static final class Job {
        final ServerLevel level;
        final ArenaMap map;
        final Consumer<Component> report;
        final ArenaData data;
        final int clearTop;
        final Map<String, BlockState> states = new HashMap<>();
        int zone, column, lastPercent = -1;
        final java.util.List<long[]> lights = new java.util.ArrayList<>();

        Job(ServerLevel level, ArenaMap map, Consumer<Component> report) {
            this.level = level;
            this.map = map;
            this.report = report;
            this.data = ArenaData.get(level);
            this.clearTop = Math.max(Zone.Y_MAX, data.top);
        }

        /** Devuelve true al terminar. */
        boolean step() {
            int work = 0;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            while (zone < 10 && work < BUDGET) {
                Zone z = zone < 9 ? map.zones[zone] : map.lobby;
                int lx = column / Zone.L, lz = column % Zone.L;
                int[] m = ArenaMap.toMap(z, lx, lz);
                for (int y = Zone.Y_MIN; y <= clearTop; y++) {
                    BlockState want = y <= Zone.Y_MAX ? state(z, lx, y, lz) : null;
                    pos.set(ORIGIN.getX() + m[0], ORIGIN.getY() + y, ORIGIN.getZ() + m[1]);
                    BlockState have = level.getBlockState(pos);
                    if (want == null) {
                        if (!have.isAir()) level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), FLAGS);
                    } else if (have != want) {
                        level.setBlock(pos, want, FLAGS);
                    }
                    if (want != null && isLight(want)) {
                        int original = want.getBlock() == net.minecraft.world.level.block.Blocks.LIGHT
                                ? want.getValue(net.minecraft.world.level.block.LightBlock.LEVEL) : 0;
                        if (original > 0 || want.getBlock() != net.minecraft.world.level.block.Blocks.LIGHT) {
                            lights.add(new long[]{pos.asLong(), zoneIndex(z), original});
                        }
                    }
                    work++;
                }
                column++;
                if (column >= Zone.L * Zone.L) {
                    column = 0;
                    zone++;
                }
            }
            int percent = (zone * Zone.L * Zone.L + column) * 100 / (10 * Zone.L * Zone.L);
            if (percent / 10 != lastPercent / 10) {
                lastPercent = percent;
                report.accept(Component.literal("Construyendo la arena: " + percent + "%"));
            }
            if (zone < 10) return false;
            finish();
            return true;
        }

        private BlockState state(Zone z, int x, int y, int lz) {
            String spec = z.get(x, y, lz);
            if (spec == null) return null;
            int facing = z.facing(x, y, lz);
            String key = spec + '#' + z.rotation + '#' + facing;
            return states.computeIfAbsent(key, k -> {
                BlockState s = Palette.parse(Template.rotate(spec, z.rotation));
                if (facing >= 0) s = Palette.with(s, "facing", Palette.direction(facing + z.rotation).getSerializedName());
                if (s.isAir() && !spec.startsWith("minecraft:air")) {
                    // bloque de un mod que no esta instalado: se deja aire
                    return null;
                }
                return s.isAir() ? null : s;
            });
        }

        private void finish() {
            data.chests.clear();
            data.spawns.clear();
            Random rnd = new Random(map.seed ^ 0x5DEECE66DL);
            int placed = 0;
            for (Zone z : map.zones) {
                for (Zone.Chest c : z.chests) {
                    int[] m = ArenaMap.toMap(z, c.x(), c.z());
                    BlockPos at = ORIGIN.offset(m[0], c.y(), m[1]);
                    BlockState s = Palette.parse(c.spec());
                    if (s.isAir()) continue;
                    s = Palette.with(s, "facing", Palette.direction(c.facing() + z.rotation).getSerializedName());
                    s = Palette.with(Palette.with(s, "empty", "false"), "open", "false");
                    level.setBlock(at, s, FLAGS);
                    ResourceLocation table = new ResourceLocation("arena", kindName(c.kind()) + "_" + ArenaMap.TIER_NAMES[c.tier()]);
                    if (fill(level, at, table, rnd.nextLong())) {
                        data.chests.add(new ArenaData.Chest(at, table));
                        placed++;
                    }
                }
            }
            for (int[] s : map.spawns) data.spawns.add(ORIGIN.offset(s[0], s[1], s[2]));
            data.center = ORIGIN.offset(ArenaMap.SIZE / 2, 1, ArenaMap.SIZE / 2);
            int[] lc = map.lobby.center();
            int[] lm = ArenaMap.toMap(map.lobby, lc[0], lc[2]);
            data.lobby = ORIGIN.offset(lm[0], lc[1], lm[1]);
            data.lightPos = new long[lights.size()];
            data.lightZone = new byte[lights.size()];
            data.lightLevel = new byte[lights.size()];
            for (int i = 0; i < lights.size(); i++) {
                data.lightPos[i] = lights.get(i)[0];
                data.lightZone[i] = (byte) lights.get(i)[1];
                data.lightLevel[i] = (byte) lights.get(i)[2];
            }
            data.seed = map.seed;
            data.generated = true;
            data.top = Zone.Y_MAX;
            data.setDirty();
            int total = placed;
            LightEvents.reset();
            report.accept(Component.literal("Arena lista: " + total + " contenedores, " + data.spawns.size()
                    + " apariciones y " + data.lightPos.length + " luces. Usa /arena ir o /arena spawn <n>."));
        }
    }

    /** Luces que se pueden apagar: las del mod (con apagon) y las invisibles con nivel. */
    public static boolean isLight(BlockState s) {
        if (s.getBlock() == net.minecraft.world.level.block.Blocks.LIGHT) return true;
        for (net.minecraft.world.level.block.state.properties.Property<?> p : s.getProperties()) {
            if (p.getName().equals("blackout")) return true;
        }
        return false;
    }

    private static int zoneIndex(Zone z) {
        if (z.originZ < 0) return 9;
        return (z.originZ / Zone.L) * 3 + z.originX / Zone.L;
    }

    /** Casilla del mapa (0 a 8) de una posicion, o -1 si esta afuera. */
    public static int zoneAt(BlockPos pos) {
        int x = pos.getX() - ORIGIN.getX(), z = pos.getZ() - ORIGIN.getZ();
        if (x < 0 || z < 0 || x >= ArenaMap.SIZE || z >= ArenaMap.SIZE) return -1;
        return (z / Zone.L) * 3 + x / Zone.L;
    }

    private static String kindName(int kind) {
        return switch (kind) {
            case Zone.WEAPON -> "arma";
            case Zone.AMMO -> "municion";
            case Zone.MEDICAL -> "medico";
            case Zone.FOOD -> "comida";
            default -> "varios";
        };
    }

    /** Vacia los contenedores y les asigna loot nuevo. */
    public static int refill(ServerLevel level) {
        ArenaData data = ArenaData.get(level);
        Random rnd = new Random();
        int done = 0;
        for (ArenaData.Chest chest : data.chests) {
            if (fill(level, chest.pos(), chest.table(), rnd.nextLong())) done++;
        }
        return done;
    }

    private static boolean fill(ServerLevel level, BlockPos pos, ResourceLocation table, long seed) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) container.clearContent();
        if (be instanceof RandomizableContainerBlockEntity randomizable) {
            randomizable.setLootTable(table, seed);
            randomizable.setChanged();
            return true;
        }
        return false;
    }
}
