package org.haruyq.mediasystems.lighting.floodlight;

import org.haruyq.mediasystems.api.sublevel.SubLevels;
import org.haruyq.mediasystems.platform.MsNetwork;
import org.haruyq.mediasystems.platform.MsPacket;
import org.haruyq.mediasystems.platform.PacketCodec;
import org.haruyq.mediasystems.platform.PacketType;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Turns the floodlight at {@code light} to face {@code target}, a point in the world the player pointed at. */
public record AimPacket(BlockPos light, Vec3 target) implements MsPacket {
    public static final PacketType<AimPacket> TYPE = PacketType.of(Floodlights.id("floodlight_aim"), AimPacket.class);
    public static final PacketCodec<FriendlyByteBuf, AimPacket> CODEC = PacketCodec.of(
            (buf, packet) -> {
                buf.writeBlockPos(packet.light);
                buf.writeDouble(packet.target.x);
                buf.writeDouble(packet.target.y);
                buf.writeDouble(packet.target.z);
            },
            buf -> new AimPacket(buf.readBlockPos(), new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())));
    /** How far a player may be from the floodlight they aim (they may step back to see where it should go). */
    public static final double PLAYER_REACH = 96;
    /** How far from the floodlight its target may be. */
    public static final double TARGET_REACH = 320;

    @Override
    public PacketType<AimPacket> packetType() {
        return TYPE;
    }

    public static void register(MsNetwork.Registrar registrar) {
        registrar.playToServer(TYPE, CODEC, (packet, context) -> context.enqueueWork(() -> handle(packet, context)));
    }

    private static void handle(AimPacket packet, MsNetwork.ServerContext context) {
        Player player = context.player();
        if (player.isSpectator() || !player.mayBuild()) {
            return;
        }
        var level = player.level();
        if (!level.isLoaded(packet.light) || !(level.getBlockEntity(packet.light) instanceof FloodlightBlock.Entity light)) {
            return;
        }
        Vec3 center = SubLevels.toWorld(level, packet.light, Vec3.atCenterOf(packet.light));
        if (player.distanceToSqr(center) > PLAYER_REACH * PLAYER_REACH
                || center.distanceToSqr(packet.target) > TARGET_REACH * TARGET_REACH
                || !SubLevels.mayInteract(level, player, packet.light)
                || !Double.isFinite(packet.target.x + packet.target.y + packet.target.z)) {
            return;
        }
        // In the floodlight's own block space, so a light on a moving Sable structure aims as it sits there.
        Vec3 toward = SubLevels.toBlockSpace(level, packet.light, packet.target).subtract(Vec3.atCenterOf(packet.light));
        if (toward.lengthSqr() < 0.25) {
            return;
        }
        float[] aim = Aim.toward(toward, light.yaw);
        light.aim(aim[0], aim[1]);
        player.displayClientMessage(Component.translatable("media_systems.message.aimed"), true);
    }
}
