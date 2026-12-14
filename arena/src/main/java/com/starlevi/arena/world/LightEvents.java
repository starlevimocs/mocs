package com.starlevi.arena.world;

import com.starlevi.arena.ArenaSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;

/**
 * Eventos de luces como en Found Footage: parpadeos sueltos con su sonido y apagones por casilla.
 * Los apagones son la base de la zona que se achica: se cortan las luces de un nivel y hay que irse.
 */
@Mod.EventBusSubscriber(modid = "arena")
public final class LightEvents {
    private static final int PER_TICK = 600;
    private static final Random RND = new Random();

    /** Casillas apagadas. */
    private static final boolean[] dark = new boolean[10];
    public static boolean flicker = true;
    private static long tick;
    private static final PriorityQueue<long[]> scheduled = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
    private static final ArrayDeque<int[]> batch = new ArrayDeque<>();

    private LightEvents() {
    }

    static void reset() {
        java.util.Arrays.fill(dark, false);
        scheduled.clear();
        batch.clear();
    }

    public static boolean isDark(int zone) {
        return dark[zone];
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ServerLevel level = event.getServer().getLevel(ArenaBuilder.DIMENSION);
        if (level == null || ArenaBuilder.busy()) return;
        ArenaData data = ArenaData.get(level);
        if (!data.generated || data.lightPos.length == 0) return;
        tick++;

        // Cambios en tandas, para no trabar el servidor
        for (int i = 0; i < PER_TICK && !batch.isEmpty(); i++) {
            int[] b = batch.poll();
            set(level, data, b[0], b[1] == 1);
        }
        while (!scheduled.isEmpty() && scheduled.peek()[0] <= tick) {
            long[] s = scheduled.poll();
            int i = (int) s[1];
            if (!dark[data.lightZone[i]]) set(level, data, i, s[2] == 1);
        }

        // Parpadeo suelto cada 2 segundos, solo si hay jugadores cerca
        if (flicker && tick % 40 == 0 && !level.players().isEmpty()) {
            ServerPlayer player = level.players().get(RND.nextInt(level.players().size()));
            int i = nearbyLight(data, player.blockPosition(), 24);
            if (i >= 0 && !dark[data.lightZone[i]]) {
                int cycles = 1 + RND.nextInt(3);
                long t = tick;
                for (int c = 0; c < cycles; c++) {
                    scheduled.add(new long[]{t, i, 0});
                    t += 2 + RND.nextInt(5);
                    scheduled.add(new long[]{t, i, 1});
                    t += 2 + RND.nextInt(6);
                }
                play(level, BlockPos.of(data.lightPos[i]), ArenaSounds.LIGHT_BLINK.get(), 0.8f);
            }
        }
    }

    /** Apaga o enciende todas las luces de una casilla (0 a 8). */
    /** Aviso de muerte: las luces cerca de los jugadores parpadean dos veces, un poco desparejas. */
    public static void deathFlash(ServerLevel level) {
        ArenaData data = ArenaData.get(level);
        if (!data.generated) return;
        java.util.List<ServerPlayer> players = level.players();
        for (int i = 0; i < data.lightPos.length; i++) {
            if (dark[data.lightZone[i]]) continue;
            BlockPos pos = BlockPos.of(data.lightPos[i]);
            boolean near = false;
            for (ServerPlayer p : players) {
                if (p.blockPosition().distSqr(pos) < 48 * 48) {
                    near = true;
                    break;
                }
            }
            if (!near) continue;
            long t = tick + RND.nextInt(3);
            scheduled.add(new long[]{t, i, 0});
            scheduled.add(new long[]{t + 4, i, 1});
            scheduled.add(new long[]{t + 8, i, 0});
            scheduled.add(new long[]{t + 13 + RND.nextInt(3), i, 1});
        }
    }

    public static void setZone(ServerLevel level, int zone, boolean on) {
        ArenaData data = ArenaData.get(level);
        dark[zone] = !on;
        for (int i = 0; i < data.lightPos.length; i++) {
            if (data.lightZone[i] == zone) batch.add(new int[]{i, on ? 1 : 0});
        }
        for (ServerPlayer p : level.players()) {
            if (ArenaBuilder.zoneAt(p.blockPosition()) == zone) {
                p.playNotifySound(on ? ArenaSounds.LIGHTS_ON.get() : ArenaSounds.LIGHTS_OUT.get(), SoundSource.AMBIENT, 1f, 1f);
                if (!on) p.playNotifySound(ArenaSounds.EMERGENCY_ALARM.get(), SoundSource.AMBIENT, 0.7f, 1f);
            }
        }
    }

    private static int nearbyLight(ArenaData data, BlockPos near, int radius) {
        List<Integer> found = new ArrayList<>();
        long r2 = (long) radius * radius;
        for (int i = 0; i < data.lightPos.length && found.size() < 40; i++) {
            BlockPos p = BlockPos.of(data.lightPos[i]);
            if (p.distSqr(near) <= r2 && data.lightLevel[i] == 0) found.add(i);
        }
        return found.isEmpty() ? -1 : found.get(RND.nextInt(found.size()));
    }

    private static void set(ServerLevel level, ArenaData data, int i, boolean on) {
        BlockPos pos = BlockPos.of(data.lightPos[i]);
        BlockState state = level.getBlockState(pos);
        BlockState next = state;
        if (state.getBlock() == Blocks.LIGHT) {
            next = state.setValue(LightBlock.LEVEL, on ? (int) data.lightLevel[i] : 0);
        } else {
            for (Property<?> p : state.getProperties()) {
                if (p.getName().equals("blackout") && p instanceof BooleanProperty b) next = state.setValue(b, !on);
            }
        }
        if (next != state) level.setBlock(pos, next, Block.UPDATE_CLIENTS);
    }

    private static void play(ServerLevel level, BlockPos pos, SoundEvent sound, float volume) {
        level.playSound(null, pos, sound, SoundSource.BLOCKS, volume, 0.9f + RND.nextFloat() * 0.2f);
    }
}
