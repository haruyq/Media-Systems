package org.haruyq.mediasystems.lighting.floodlight.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Terrain section recycling and renderer reloads must retain loaded off-screen fixtures. */
@Mixin(LevelRenderer.class)
abstract class FloodlightGlobalRendererMixin {
    @Shadow @Final private Set<BlockEntity> globalBlockEntities;
    @Shadow private ClientLevel level;
    @Unique private Collection<BlockEntity> mediaSystems$reload = List.of();

    @Inject(method = "allChanged", at = @At("HEAD"))
    private void mediaSystems$beforeReload(CallbackInfo ci) {
        var retained = new ArrayList<BlockEntity>();
        synchronized (globalBlockEntities) {
            for (BlockEntity entity : globalBlockEntities) {
                if (mediaSystems$loaded(entity)) retained.add(entity);
            }
        }
        mediaSystems$reload = retained;
    }

    @Inject(method = "allChanged", at = @At("RETURN"))
    private void mediaSystems$afterReload(CallbackInfo ci) {
        synchronized (globalBlockEntities) {
            for (BlockEntity entity : mediaSystems$reload) {
                if (mediaSystems$loaded(entity)) globalBlockEntities.add(entity);
            }
        }
        mediaSystems$reload = List.of();
    }

    @ModifyVariable(method = "updateGlobalBlockEntities", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Collection<BlockEntity> mediaSystems$keepLoaded(Collection<BlockEntity> removing) {
        for (BlockEntity entity : removing) {
            if (mediaSystems$loaded(entity)) {
                var filtered = new ArrayList<BlockEntity>(removing.size());
                for (BlockEntity candidate : removing) {
                    if (!mediaSystems$loaded(candidate)) filtered.add(candidate);
                }
                return filtered;
            }
        }
        return removing;
    }

    @Inject(method = "updateGlobalBlockEntities", at = @At("RETURN"))
    private void mediaSystems$discardRemoved(Collection<BlockEntity> removing, Collection<BlockEntity> adding,
                                                   CallbackInfo ci) {
        synchronized (globalBlockEntities) {
            for (BlockEntity entity : adding) {
                if (entity instanceof FloodlightBlock.Entity && !mediaSystems$loaded(entity)) {
                    globalBlockEntities.remove(entity);
                }
            }
        }
    }

    @Unique
    private boolean mediaSystems$loaded(BlockEntity entity) {
        if (!(entity instanceof FloodlightBlock.Entity) || entity.isRemoved()) return false;
        var world = entity.getLevel();
        return world != null && world.isClientSide && world == level;
    }
}
