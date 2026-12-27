package org.haruyq.mediasystems.lighting.floodlight.mixin;

import org.haruyq.mediasystems.lighting.floodlight.client.GpuProjectionLifecycle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.LevelRenderer;

@Mixin(LevelRenderer.class)
abstract class GpuFrameMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void media_systems$beginProjection(CallbackInfo ci) {
        GpuProjectionLifecycle.beginFrame();
    }
}
