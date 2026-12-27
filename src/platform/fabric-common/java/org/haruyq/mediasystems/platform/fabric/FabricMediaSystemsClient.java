package org.haruyq.mediasystems.platform.fabric;

import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;
import org.haruyq.mediasystems.lighting.floodlight.LightField;
import org.haruyq.mediasystems.mod.MediaSystemsClient;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientBlockEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;

public final class FabricMediaSystemsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        MediaSystemsClient.init();
        FabricClientPlatformServices.initializeClient();
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> LightField.unloadChunk(level, chunk.getPos()));
        ClientBlockEntityEvents.BLOCK_ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof FloodlightBlock.Entity light) {
                light.onLoad();
            }
        });
    }
}
