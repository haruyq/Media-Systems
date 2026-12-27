package org.haruyq.mediasystems.lighting.floodlight.client;

import org.haruyq.mediasystems.api.sublevel.SubLevels;
import org.haruyq.mediasystems.api.client.WorldChanges;
import org.haruyq.mediasystems.platform.MsClientEvents;
import org.haruyq.mediasystems.platform.MsNetwork;
import org.jetbrains.annotations.Nullable;

import org.haruyq.mediasystems.lighting.floodlight.AimPacket;
import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Aiming a floodlight from afar: sneak-use it with a wrench or an empty hand, then use wherever it should light (up to 256
 * blocks off, or the sky). Using the floodlight itself again stops.
 */
public final class FloodlightAiming {
    /** How long the aim waits for its target, in ticks. */
    private static final int TIMEOUT = 600;
    /** Held, use repeats every 4 ticks: the floodlight used again this soon is the same press. */
    private static final int REPEAT = 8;
    private static final double PICK_REACH = 256;

    @Nullable
    private static BlockPos aiming;
    private static long started;

    private FloodlightAiming() {
    }

    public static void register() {
        MsClientEvents.onInteractionKeyMapping(FloodlightAiming::onInteract);
        MsClientEvents.onClientTickPost(FloodlightAiming::tick);
        WorldChanges.onLevelChanged(() -> aiming = null);
    }

    public static boolean active() {
        return aiming != null;
    }

    public static void start(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        if (pos.equals(aiming)) {
            if (mc.level.getGameTime() - started > REPEAT) {
                stop("media_systems.message.aim_cancelled");
            }
            return;
        }
        aiming = pos.immutable();
        started = mc.level.getGameTime();
        mc.player.displayClientMessage(Component.translatable("media_systems.message.aiming"), true);
    }

    private static void stop(String message) {
        aiming = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && message != null) {
            mc.player.displayClientMessage(Component.translatable(message), true);
        }
    }

    static void onInteract(MsClientEvents.InteractionTriggerContext event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isUseItem() || mc.player == null || mc.level == null) {
            return;
        }
        if (aiming == null) {
            // Sneaking with an item can bypass the block's use handler.
            if (mc.player.isShiftKeyDown() && mc.player.mayBuild() && !mc.player.isSpectator()
                    && FloodlightBlock.createWrench(mc.player.getMainHandItem())
                    && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                    && mc.level.getBlockEntity(hit.getBlockPos()) instanceof FloodlightBlock.Entity
                    && SubLevels.mayInteract(mc.level, mc.player, hit.getBlockPos())) {
                event.cancel(false);
                start(hit.getBlockPos());
            }
            return;
        }
        event.cancel(false);
        HitResult hit = mc.player.pick(PICK_REACH, 1, false);
        if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                && block.getBlockPos().equals(aiming)) {
            if (mc.level.getGameTime() - started > REPEAT) {
                stop("media_systems.message.aim_cancelled");
            }
            return;
        }
        MsNetwork.sendToServer(new AimPacket(aiming, hit.getLocation()));
        aiming = null;
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (aiming == null) {
            return;
        }
        if (mc.level == null || mc.player == null) {
            aiming = null;
            return;
        }
        long elapsed = mc.level.getGameTime() - started;
        if (elapsed > TIMEOUT || elapsed < 0 || !(mc.level.getBlockEntity(aiming) instanceof FloodlightBlock.Entity)
                || mc.player.distanceToSqr(SubLevels.toWorld(mc.level, aiming, net.minecraft.world.phys.Vec3.atCenterOf(aiming)))
                > AimPacket.PLAYER_REACH * AimPacket.PLAYER_REACH) {
            stop("media_systems.message.aim_cancelled");
        } else if (elapsed % 20 == 0) {
            mc.player.displayClientMessage(Component.translatable("media_systems.message.aiming"), true);
        }
    }
}
