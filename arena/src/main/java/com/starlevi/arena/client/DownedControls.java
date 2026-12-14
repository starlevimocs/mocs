package com.starlevi.arena.client;

import com.starlevi.arena.ArenaMod;
import com.starlevi.arena.game.Downed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Tirado en el piso (volteado o "muriendose" en Visceral): no te moves y no podes sacar un arma,
 * porque las animaciones de TACZ se rompen. Al levantarte vuelve el arma que tenias.
 */
@Mod.EventBusSubscriber(modid = ArenaMod.ID, value = Dist.CLIENT)
public final class DownedControls {
    private static int savedSlot = -1;

    private DownedControls() {
    }

    private static boolean down(LocalPlayer p) {
        return Downed.isDowned(p) || Downed.isDying(p);
    }

    private static boolean isGun(ItemStack s) {
        return s.hasTag() && s.getTag().contains("GunId");
    }

    @SubscribeEvent
    public static void onInput(MovementInputUpdateEvent event) {
        if (!(event.getEntity() instanceof LocalPlayer p) || !down(p)) return;
        var in = event.getInput();
        in.forwardImpulse = 0;
        in.leftImpulse = 0;
        in.up = in.down = in.left = in.right = false;
        in.jumping = false;
        in.shiftKeyDown = false;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.isSpectator()) return;
        Inventory inv = p.getInventory();
        if (down(p)) {
            if (isGun(inv.getSelected())) {
                if (savedSlot < 0) savedSlot = inv.selected;
                int free = -1;
                for (int i = 0; i < Inventory.getSelectionSize() && free < 0; i++) if (inv.getItem(i).isEmpty()) free = i;
                for (int i = 0; i < Inventory.getSelectionSize() && free < 0; i++) if (!isGun(inv.getItem(i))) free = i;
                if (free >= 0) inv.selected = free;
            }
        } else if (savedSlot >= 0) {
            inv.selected = savedSlot;
            savedSlot = -1;
        }
    }
}
