package com.starlevi.npcs;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

/** Equipo de los NPCs: armas y cosas de nivel bajo, para que no sean un botin demasiado bueno. */
final class Loadout {
    private static final String[] LOW_GUNS = {"glock_17", "m1911", "m9a4", "p320", "cz75", "tec_9", "uzi", "db_short"};
    private static final String[] MID_GUNS = {"hk_mp5a5", "ump45", "m870", "m1897", "hk_mp7a1", "rhino357"};
    static final String[] LOW_MELEE = {"sa_combat:kitchen_knife", "sa_combat:pipe", "sa_combat:police_baton", "sa_combat:plank",
            "sa_combat:rolling_pin", "sa_combat:scrap_knife", "sa_combat:golf_stick", "sa_combat:nailed_plank"};
    private static final String[][] LIGHT_ARMOR = {
            {"sa_combat:scrap_helmet"}, {"sa_combat:scrap_boots", "sa_combat:scrap_leggings"},
            {"sa_combat:improvised_hazmat_helmet"}, {"sa_combat:firefighter_boots"}, {"sa_combat:rpd_police_pants"}};
    private static final String[][] MID_ARMOR = {
            {"sa_combat:police_vest"}, {"sa_combat:firefighter_helmet", "sa_combat:scrap_chestplate"},
            {"sa_combat:firefighter_jacket", "sa_combat:firefighter_pants"}};

    private Loadout() {
    }

    static ItemStack item(String id) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id));
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    static List<ItemStack> roll(ServerLevel level, String table) {
        LootTable t = level.getServer().getLootData().getLootTable(new ResourceLocation(table));
        return t.getRandomItems(new LootParams.Builder(level).create(LootContextParamSets.EMPTY));
    }

    /** Equipo inicial de un NPC "que ya looteo algo": pistola o subfusil, vendas, algo de comida y a veces armadura. */
    static void give(ServerPlayer p, RandomSource rnd) {
        ServerLevel level = p.serverLevel();
        String gun = rnd.nextFloat() < 0.7f ? LOW_GUNS[rnd.nextInt(LOW_GUNS.length)] : MID_GUNS[rnd.nextInt(MID_GUNS.length)];
        for (ItemStack s : roll(level, "arena:kit/" + gun)) add(p, s);
        for (ItemStack s : roll(level, "arena:medico_bajo")) add(p, s);
        if (rnd.nextBoolean()) for (ItemStack s : roll(level, "arena:comida_bajo")) add(p, s);
        float a = rnd.nextFloat();
        String[][] pool = a < 0.45f ? null : a < 0.8f ? LIGHT_ARMOR : MID_ARMOR;
        if (pool != null) for (String id : pool[rnd.nextInt(pool.length)]) add(p, item(id));
        if (rnd.nextFloat() < 0.45f) add(p, item(LOW_MELEE[rnd.nextInt(LOW_MELEE.length)]));
        if (rnd.nextFloat() < 0.6f) {
            ItemStack light = item("sa_combat:flashlight");
            if (!light.isEmpty()) {
                light.getOrCreateTag().putInt("FlashlightBattery", 6000 + rnd.nextInt(18000));
                add(p, light);
            }
        }
        organize(p);
    }

    static void add(ServerPlayer p, ItemStack s) {
        if (s.isEmpty()) return;
        if (equip(p, s)) return;
        if (!p.getInventory().add(s)) p.drop(s, false);
    }

    /** Se pone la armadura si ese lugar esta libre. */
    static boolean equip(ServerPlayer p, ItemStack s) {
        if (!(s.getItem() instanceof ArmorItem armor)) return false;
        EquipmentSlot slot = armor.getEquipmentSlot();
        if (!p.getItemBySlot(slot).isEmpty()) return false;
        p.setItemSlot(slot, s.copy());
        s.setCount(0);
        return true;
    }

    /** Como ordena un jugador: el arma en la primera ranura y en la mano. */
    static void organize(ServerPlayer p) {
        Inventory inv = p.getInventory();
        int gun = findGun(p);
        if (gun > 0 && gun < Inventory.getSelectionSize()) {
            ItemStack a = inv.getItem(0);
            inv.setItem(0, inv.getItem(gun));
            inv.setItem(gun, a);
        } else if (gun >= Inventory.getSelectionSize()) {
            ItemStack a = inv.getItem(0);
            inv.setItem(0, inv.getItem(gun));
            inv.setItem(gun, a);
        }
        inv.selected = 0;
    }

    /** Ranura del arma con mas balas (o la primera), -1 si no tiene. */
    static int findGun(ServerPlayer p) {
        Inventory inv = p.getInventory();
        int best = -1, bestAmmo = -1;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (Gun.isGun(s) && Gun.ammo(s) > bestAmmo) {
                best = i;
                bestAmmo = Gun.ammo(s);
            }
        }
        return best;
    }

    static int find(ServerPlayer p, java.util.function.Predicate<ItemStack> what) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.items.size(); i++) if (what.test(inv.items.get(i))) return i;
        return -1;
    }

    static String id(ItemStack s) {
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(s.getItem());
        return key == null ? "" : key.toString();
    }

    static boolean isHealing(ItemStack s) {
        String id = id(s);
        return id.equals("visceral:bandage") || id.contains("bandage") || id.contains("first_aid") || id.contains("medkit");
    }

    static boolean isFood(ItemStack s) {
        return s.isEdible();
    }

    /** Arma cuerpo a cuerpo: lo que pega bastante mas que la mano. */
    static boolean isMelee(ItemStack s) {
        if (s.isEmpty() || Gun.isGun(s)) return false;
        double dmg = 0;
        for (var m : s.getAttributeModifiers(EquipmentSlot.MAINHAND).get(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) {
            dmg += m.getAmount();
        }
        return dmg >= 2.5;
    }

    static int findMelee(ServerPlayer p) {
        Inventory inv = p.getInventory();
        int best = -1;
        double bestDmg = 0;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (!isMelee(s)) continue;
            double dmg = 0;
            for (var m : s.getAttributeModifiers(EquipmentSlot.MAINHAND).get(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) dmg += m.getAmount();
            if (dmg > bestDmg) {
                bestDmg = dmg;
                best = i;
            }
        }
        return best;
    }

    static boolean isAmmo(ItemStack s) {
        String id = id(s);
        return id.startsWith("tacz:ammo");
    }
}
