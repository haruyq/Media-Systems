package org.haruyq.mediasystems.platform.neoforge.mixin;

import org.haruyq.mediasystems.platform.neoforge.LegacyLightingConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

@Mixin(value = ServerLifecycleHooks.class, remap = false)
abstract class ServerConfigMixin {
    // ServerAboutToStartEvent fires after the loader has already written the defaults.
    @Inject(method = "handleServerAboutToStart", at = @At("HEAD"))
    private static void mediaSystems$migrateLighting(MinecraftServer server, CallbackInfo ci) {
        LegacyLightingConfig.migrate(FMLPaths.CONFIGDIR.get(), server.getWorldPath(LevelResource.ROOT).resolve("serverconfig"));
    }
}
