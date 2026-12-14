package com.starlevi.arena.game;

import com.starlevi.arena.ArenaMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/** Mensajes del servidor al cliente: la animacion de caida al empezar. */
public final class ArenaNet {
    private static final String VERSION = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ArenaMod.ID, "main"), () -> VERSION, VERSION::equals, VERSION::equals);

    private ArenaNet() {
    }

    public static void register() {
        CHANNEL.messageBuilder(Fall.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Fall::write)
                .decoder(Fall::read)
                .consumerMainThread(Fall::handle)
                .add();
    }

    public static void sendFall(ServerPlayer player, Fall fall) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), fall);
    }

    /** Caida desde (x, fromY, z) hasta toY en ms milisegundos. */
    public record Fall(double x, double fromY, double toY, double z, int ms) {
        void write(FriendlyByteBuf buf) {
            buf.writeDouble(x);
            buf.writeDouble(fromY);
            buf.writeDouble(toY);
            buf.writeDouble(z);
            buf.writeVarInt(ms);
        }

        static Fall read(FriendlyByteBuf buf) {
            return new Fall(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.starlevi.arena.client.FallCutscene.start(this));
        }
    }
}
