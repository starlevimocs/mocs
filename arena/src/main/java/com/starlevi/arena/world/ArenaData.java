package com.starlevi.arena.world;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;

/** Lo que hace falta recordar de la arena generada: contenedores, apariciones y semilla. */
public class ArenaData extends SavedData {
    public record Chest(BlockPos pos, ResourceLocation table) {
    }

    public long seed;
    public boolean generated;
    /** Altura mas alta usada, para borrar todo al regenerar. */
    public int top = -8;
    public final List<Chest> chests = new ArrayList<>();
    public final List<BlockPos> spawns = new ArrayList<>();
    public BlockPos center = BlockPos.ZERO;
    public BlockPos lobby = BlockPos.ZERO;
    /** Luces del mapa: posicion, casilla (0 a 8) y nivel original (para las luces invisibles). */
    public long[] lightPos = new long[0];
    public byte[] lightZone = new byte[0];
    public byte[] lightLevel = new byte[0];

    public static ArenaData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(ArenaData::load, ArenaData::new, "arena");
    }

    private static ArenaData load(CompoundTag tag) {
        ArenaData data = new ArenaData();
        data.seed = tag.getLong("seed");
        data.generated = tag.getBoolean("generated");
        data.top = tag.contains("top") ? tag.getInt("top") : 96;
        data.center = NbtUtils.readBlockPos(tag.getCompound("center"));
        data.lobby = NbtUtils.readBlockPos(tag.getCompound("lobby"));
        for (Tag t : tag.getList("chests", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            data.chests.add(new Chest(NbtUtils.readBlockPos(c.getCompound("pos")), new ResourceLocation(c.getString("table"))));
        }
        data.lightPos = tag.getLongArray("lightPos");
        data.lightZone = tag.getByteArray("lightZone");
        data.lightLevel = tag.getByteArray("lightLevel");
        for (Tag t : tag.getList("spawns", Tag.TAG_COMPOUND)) {
            data.spawns.add(NbtUtils.readBlockPos((CompoundTag) t));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putLong("seed", seed);
        tag.putBoolean("generated", generated);
        tag.putInt("top", top);
        tag.put("center", NbtUtils.writeBlockPos(center));
        tag.put("lobby", NbtUtils.writeBlockPos(lobby));
        ListTag list = new ListTag();
        for (Chest chest : chests) {
            CompoundTag c = new CompoundTag();
            c.put("pos", NbtUtils.writeBlockPos(chest.pos()));
            c.putString("table", chest.table().toString());
            list.add(c);
        }
        tag.put("chests", list);
        ListTag spawnList = new ListTag();
        for (BlockPos pos : spawns) {
            spawnList.add(NbtUtils.writeBlockPos(pos));
        }
        tag.put("spawns", spawnList);
        tag.putLongArray("lightPos", lightPos);
        tag.putByteArray("lightZone", lightZone);
        tag.putByteArray("lightLevel", lightLevel);
        return tag;
    }
}
