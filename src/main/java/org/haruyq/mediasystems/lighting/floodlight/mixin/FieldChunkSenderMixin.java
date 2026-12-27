package org.haruyq.mediasystems.lighting.floodlight.mixin;

import org.haruyq.mediasystems.lighting.floodlight.LightFieldNetwork;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
//? if >=1.21 {
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
//?} else {
/*import net.minecraft.network.protocol.Packet;*/
//?}

//? if >=1.21 {
@Mixin(PlayerChunkSender.class)
abstract class FieldChunkSenderMixin {
    @Inject(method = "sendChunk", at = @At("RETURN"))
    private static void mediaSystems$sent(ServerGamePacketListenerImpl connection, ServerLevel level,
                                          LevelChunk chunk, CallbackInfo ci) {
        LightFieldNetwork.sent(connection.player, chunk);
    }

    @Inject(method = "dropChunk", at = @At("HEAD"))
    private void mediaSystems$unwatch(ServerPlayer player, ChunkPos pos, CallbackInfo ci) {
        LightFieldNetwork.unwatch(player, pos);
    }
}
//?} else {
/*@Mixin(ServerPlayer.class)
abstract class FieldChunkSenderMixin {
    @Inject(method = "trackChunk", at = @At("RETURN"))
    private void mediaSystems$sent(ChunkPos pos, Packet<?> packet, CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        var chunk = player.serverLevel().getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk != null) {
            LightFieldNetwork.sent(player, chunk);
        }
    }

    @Inject(method = "untrackChunk", at = @At("HEAD"))
    private void mediaSystems$unwatch(ChunkPos pos, CallbackInfo ci) {
        LightFieldNetwork.unwatch((ServerPlayer) (Object) this, pos);
    }
}*/
//?}
