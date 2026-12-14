package com.starlevi.npcs;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;

/**
 * Conexion de mentira para un NPC: no hay ningun cliente del otro lado, todo lo que el servidor
 * le manda se descarta.
 */
final class FakeConnection extends Connection {
    private final EmbeddedChannel fake;
    private final SocketAddress address;

    FakeConnection(int port) {
        super(PacketFlow.SERVERBOUND);
        // Cualquier cosa que llegue a escribirse en el canal se tira: asi no se acumula nada
        fake = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
            @Override
            public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                ReferenceCountUtil.release(msg);
                promise.setSuccess();
            }
        });
        address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        // Los campos privados se buscan por tipo (sus nombres cambian en el juego compilado)
        for (Field f : Connection.class.getDeclaredFields()) {
            try {
                if (f.getType() == Channel.class) {
                    f.setAccessible(true);
                    f.set(this, fake);
                } else if (f.getType() == SocketAddress.class) {
                    f.setAccessible(true);
                    f.set(this, address);
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void send(Packet<?> packet) {
    }

    @Override
    public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public boolean isConnecting() {
        return false;
    }

    @Override
    public void disconnect(Component reason) {
    }

    @Override
    public SocketAddress getRemoteAddress() {
        return address;
    }

    @Override
    public Channel channel() {
        return fake;
    }

    @Override
    public void setReadOnly() {
    }

    @Override
    public void handleDisconnection() {
    }

    @Override
    public void tick() {
    }
}
