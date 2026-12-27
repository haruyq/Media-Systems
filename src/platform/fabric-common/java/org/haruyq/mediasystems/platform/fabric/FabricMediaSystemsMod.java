package org.haruyq.mediasystems.platform.fabric;

import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;
import org.haruyq.mediasystems.lighting.floodlight.StreetLightBlock;
import org.haruyq.mediasystems.mod.MediaSystemsMod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents;

public final class FabricMediaSystemsMod implements ModInitializer {
    @Override
    public void onInitialize() {
        FabricPlatformServices.ensureServerTracking();
        MediaSystemsMod.init();
        FabricEvents.registerBuiltinCallbacks();
        ServerBlockEntityEvents.BLOCK_ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof FloodlightBlock.Entity light) {
                light.onLoad();
            } else if (entity instanceof StreetLightBlock.Entity street) {
                street.onLoad();
            }
        });
    }
}
