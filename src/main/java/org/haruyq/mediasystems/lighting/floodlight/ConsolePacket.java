package org.haruyq.mediasystems.lighting.floodlight;

import org.haruyq.mediasystems.Reach;
import org.haruyq.mediasystems.api.sublevel.SubLevels;
import org.haruyq.mediasystems.lighting.LightingConsoleBlock;
import org.haruyq.mediasystems.lighting.LightingSettings;
import org.haruyq.mediasystems.platform.MsNetwork;
import org.haruyq.mediasystems.platform.MsPacket;
import org.haruyq.mediasystems.platform.PacketCodec;
import org.haruyq.mediasystems.platform.PacketType;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

/** A change from the floodlight page to a console's ConsoleSettings, or a scene recalled or saved. */
public record ConsolePacket(BlockPos console, int group, Action action, int index, float value)
        implements MsPacket {
    public enum Action {
        SPREAD, REAL_LIGHT, MAX_LEVEL, FADE, RECALL, SAVE, TIMERS_ON, TIMER_ON, TIMER_TIME, TIMER_SCENE
    }

    public static final PacketType<ConsolePacket> TYPE = PacketType.of(Floodlights.id("floodlight_console"), ConsolePacket.class);
    public static final PacketCodec<FriendlyByteBuf, ConsolePacket> CODEC = PacketCodec.of(
            (buf, packet) -> {
                buf.writeBlockPos(packet.console);
                buf.writeVarInt(packet.group);
                buf.writeEnum(packet.action);
                buf.writeVarInt(packet.index);
                buf.writeFloat(packet.value);
            },
            buf -> new ConsolePacket(buf.readBlockPos(), buf.readVarInt(), buf.readEnum(Action.class), buf.readVarInt(),
                    buf.readFloat()));

    @Override
    public PacketType<ConsolePacket> packetType() {
        return TYPE;
    }

    public static void register(MsNetwork.Registrar registrar) {
        registrar.playToServer(TYPE, CODEC, (packet, context) -> context.enqueueWork(() -> handle(packet, context)));
    }

    /** Whether the packet asks for something possible, before anything is looked up. */
    public boolean valid() {
        if (group < 0 || group >= LightingSettings.GROUPS || index < 0
                || index >= Math.max(ConsoleSettings.SCENES, ConsoleSettings.TIMERS) || !Float.isFinite(value)
                || action == null) {
            return false;
        }
        return switch (action) {
            case SPREAD -> value >= 1 && value <= ConsoleSettings.MAX_SPREAD;
            case MAX_LEVEL -> value >= 1 && value <= 15;
            case FADE -> value >= 0 && value <= ConsoleSettings.MAX_FADE;
            case REAL_LIGHT, TIMERS_ON, TIMER_ON -> value == 0 || value == 1;
            case TIMER_TIME -> value >= 0 && value < ConsoleSettings.DAY;
            case TIMER_SCENE -> value >= 0 && value < ConsoleSettings.SCENES;
            case RECALL, SAVE -> true;
        };
    }

    private static void handle(ConsolePacket packet, MsNetwork.ServerContext context) {
        Player player = context.player();
        if (player.isSpectator() || !player.mayBuild() || !packet.valid()) {
            return;
        }
        LightingConsoleBlock.Entity part = Reach.blockEntity(player, packet.console, Reach.HAND,
                LightingConsoleBlock.Entity.class);
        LightingConsoleBlock.Entity console = part == null ? null : part.controller();
        if (console == null || !console.formed || !Floodlights.FAMILY.equals(console.family(packet.group))
                || !SubLevels.mayInteract(player.level(), player, console.getBlockPos())) {
            return;
        }
        apply(console, packet);
        console.changed();
    }

    public static void apply(LightingConsoleBlock.Entity console, ConsolePacket packet) {
        switch (packet.action) {
            case SPREAD -> ConsoleSettings.setSpread(console, packet.group, packet.value);
            case REAL_LIGHT -> ConsoleSettings.setRealLight(console, packet.group, packet.value != 0);
            case MAX_LEVEL -> ConsoleSettings.setMaxLevel(console, packet.group, Math.round(packet.value));
            case FADE -> ConsoleSettings.setFade(console, packet.value);
            case RECALL -> {
                ConsoleSettings.setScene(console, packet.index);
                SceneFades.start(console, ConsoleSettings.scene(console, packet.index));
            }
            case SAVE -> ConsoleSettings.saveScene(console, packet.index);
            case TIMERS_ON -> ConsoleSettings.setTimersOn(console, packet.value != 0);
            case TIMER_ON -> ConsoleSettings.setTimer(console, packet.index, packet.value != 0, null, null);
            case TIMER_TIME -> ConsoleSettings.setTimer(console, packet.index, null, Math.round(packet.value), null);
            case TIMER_SCENE -> ConsoleSettings.setTimer(console, packet.index, null, null, Math.round(packet.value));
        }
    }
}
