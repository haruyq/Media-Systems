package org.haruyq.mediasystems.lighting.floodlight;

import org.haruyq.mediasystems.platform.MsNetwork;
import org.haruyq.mediasystems.platform.MsPacket;
import org.haruyq.mediasystems.platform.PacketCodec;
import org.haruyq.mediasystems.platform.PacketCodecs;
import org.haruyq.mediasystems.platform.PacketType;

import io.netty.buffer.ByteBuf;
import net.minecraft.resources.ResourceLocation;

public record LightFieldPacket(ResourceLocation dimension, long section, byte[] values) implements MsPacket {
    public static final PacketType<LightFieldPacket> TYPE = PacketType.of(Floodlights.id("light_field"), LightFieldPacket.class);
    public static final PacketCodec<ByteBuf, LightFieldPacket> CODEC = PacketCodec.composite(
            PacketCodecs.RESOURCE_LOCATION, LightFieldPacket::dimension, PacketCodecs.VAR_LONG, LightFieldPacket::section,
            PacketCodecs.byteArray(2048), LightFieldPacket::values, LightFieldPacket::new);

    @Override
    public PacketType<LightFieldPacket> packetType() {
        return TYPE;
    }

    public static void register(MsNetwork.Registrar registrar) {
        registrar.playToClient(TYPE, CODEC, (packet, context) -> context.enqueueWork(() -> {
            if (context.player() == null) {
                return;
            }
            var level = context.player().level();
            if (level.dimension().location().equals(packet.dimension)
                    && (packet.values.length == 0 || packet.values.length == 2048)) {
                LightFieldNetwork.receive(level, packet.section, packet.values);
            }
        }));
        registrar.playToServer(Request.TYPE, Request.CODEC, (packet, context) -> context.enqueueWork(() ->
                LightFieldNetwork.request(context.player(), packet.section)));
        registrar.playToClient(Hint.TYPE, Hint.CODEC, (packet, context) -> context.enqueueWork(() -> {
            if (context.player() == null) {
                return;
            }
            var level = context.player().level();
            if (level.dimension().location().equals(packet.dimension)) {
                LightFieldNetwork.hint(level, packet.chunk, packet.active);
            }
        }));
        LightFieldNetwork.register();
    }

    public record Hint(ResourceLocation dimension, long chunk, boolean active) implements MsPacket {
        public static final PacketType<Hint> TYPE = PacketType.of(Floodlights.id("light_field_hint"), Hint.class);
        public static final PacketCodec<ByteBuf, Hint> CODEC = PacketCodec.composite(
                PacketCodecs.RESOURCE_LOCATION, Hint::dimension, PacketCodecs.VAR_LONG, Hint::chunk,
                PacketCodecs.BOOL, Hint::active, Hint::new);

        @Override
        public PacketType<Hint> packetType() {
            return TYPE;
        }
    }

    public record Request(long section) implements MsPacket {
        public static final PacketType<Request> TYPE = PacketType.of(Floodlights.id("light_field_request"), Request.class);
        public static final PacketCodec<ByteBuf, Request> CODEC = PacketCodecs.VAR_LONG.map(Request::new, Request::section);

        @Override
        public PacketType<Request> packetType() {
            return TYPE;
        }
    }
}
