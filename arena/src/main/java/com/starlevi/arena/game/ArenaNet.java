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
        CHANNEL.messageBuilder(CamAction.class, 1, NetworkDirection.PLAY_TO_SERVER)
                .encoder(CamAction::write)
                .decoder(CamAction::read)
                .consumerMainThread(CamAction::handle)
                .add();
        CHANNEL.messageBuilder(CamState.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(CamState::write)
                .decoder(CamState::read)
                .consumerMainThread(CamState::handle)
                .add();
    }

    /** Pedido de la camara de torneo: 0 empezar, 1 terminar, 2 seguir a una entidad. */
    public record CamAction(byte action, int target) {
        public static final byte START = 0, STOP = 1, FOLLOW = 2;

        void write(FriendlyByteBuf buf) {
            buf.writeByte(action);
            buf.writeVarInt(target);
        }

        static CamAction read(FriendlyByteBuf buf) {
            return new CamAction(buf.readByte(), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null) TournamentCam.handle(sender, this);
        }
    }

    /** Un jugador para la camara: id de entidad, nombre, color de equipo, accion reciente (0 a 1) y vida. */
    public record CamEntry(int id, String name, int color, float heat, float health, float maxHealth, int rival) {
    }

    /** Estado para la camara de torneo del administrador. */
    public record CamState(boolean active, int duos, int players, java.util.List<CamEntry> entries) {
        void write(FriendlyByteBuf buf) {
            buf.writeBoolean(active);
            buf.writeVarInt(duos);
            buf.writeVarInt(players);
            buf.writeVarInt(entries.size());
            for (CamEntry e : entries) {
                buf.writeVarInt(e.id());
                buf.writeUtf(e.name(), 64);
                buf.writeInt(e.color());
                buf.writeFloat(e.heat());
                buf.writeFloat(e.health());
                buf.writeFloat(e.maxHealth());
                buf.writeVarInt(e.rival() + 1);
            }
        }

        static CamState read(FriendlyByteBuf buf) {
            boolean active = buf.readBoolean();
            int duos = buf.readVarInt(), players = buf.readVarInt(), n = buf.readVarInt();
            java.util.List<CamEntry> list = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                list.add(new CamEntry(buf.readVarInt(), buf.readUtf(64), buf.readInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readVarInt() - 1));
            }
            return new CamState(active, duos, players, list);
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.starlevi.arena.client.TourneyCam.onState(this));
        }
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
