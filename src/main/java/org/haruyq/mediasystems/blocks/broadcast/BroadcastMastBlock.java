package org.haruyq.mediasystems.blocks.broadcast;

import java.util.function.Predicate;

import org.haruyq.mediasystems.platform.MsCompat;
import org.jetbrains.annotations.Nullable;

import net.createmod.catnip.placement.IPlacementHelper;
import net.createmod.catnip.placement.PlacementHelpers;
import net.createmod.catnip.placement.PlacementOffset;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
//? if >=1.21 {
import net.minecraft.world.ItemInteractionResult;
//?} else {
/*import net.minecraft.world.InteractionResult;*/
//?}
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A broadcast tower's mast: mast blocks stack into a column, and a broadcast head tops it. Right-clicking any block of
 * a tower with a mast or a head in hand puts it on top, like a radio tower; a mast goes under a head already there.
 */
public final class BroadcastMastBlock extends Block {
    private static final int EXTEND = PlacementHelpers.register(new Extend());
    private static final VoxelShape POLE = box(6, 0, 6, 10, 16, 10);

    public BroadcastMastBlock(Properties properties) {
        super(properties);
    }

    /** The first block above the masts stacked from {@code pos} up: where the tower's head is, or goes. */
    static BlockPos top(BlockGetter level, BlockPos pos) {
        BlockPos.MutableBlockPos at = pos.mutable();
        while (level.getBlockState(at).is(BroadcastFeature.MAST.get())) {
            at.move(Direction.UP);
        }
        return at.immutable();
    }

    /** The broadcast head of the tower {@code pos} is a part of (a mast of it, or the head itself); null without one. */
    @Nullable
    static BlockPos head(BlockGetter level, BlockPos pos) {
        BlockPos top = top(level, pos);
        return level.getBlockState(top).getBlock() instanceof BroadcastTowerBlock ? top : null;
    }

    static boolean isHeadItem(ItemStack stack) {
        return stack.is(BroadcastFeature.HORN_ITEM.get())
                || stack.is(BroadcastFeature.DIGITAL_HORN_ITEM.get())
                || stack.is(BroadcastFeature.ARRAY_ITEM.get());
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return POLE;
    }

    //? if >=1.21 {
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        return extend(stack, state, level, pos, player, hand, hit);
    }

    static ItemInteractionResult extend(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        IPlacementHelper helper = PlacementHelpers.get(EXTEND);
        if (!helper.matchesItem(stack) || player.isShiftKeyDown() || !player.mayBuild()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        BlockPos head = head(level, pos);
        if (head == null) {
            return helper.getOffset(player, level, state, pos, hit).placeInWorld(level, (BlockItem) stack.getItem(), player, hand, hit);
        }
        // The tower is finished: a mast goes under its head, which moves up one.
        if (!stack.is(BroadcastFeature.MAST_ITEM.get())) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        BlockPos above = head.above();
        if (level.isOutsideBuildHeight(above) || !level.getBlockState(above).canBeReplaced()) {
            return ItemInteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            liftHead((ServerLevel) level, head, above, player, stack);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }
    //?} else {
    /*@Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        return extend(state, level, pos, player, hand, hit);
    }

    static InteractionResult extend(BlockState state, Level level, BlockPos pos, Player player,
                                    InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        IPlacementHelper helper = PlacementHelpers.get(EXTEND);
        if (!helper.matchesItem(stack) || player.isShiftKeyDown() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        BlockPos head = head(level, pos);
        if (head == null) {
            return helper.getOffset(player, level, state, pos, hit).placeInWorld(level, (BlockItem) stack.getItem(), player, hand, hit);
        }
        if (!stack.is(BroadcastFeature.MAST_ITEM.get())) {
            return InteractionResult.PASS;
        }
        BlockPos above = head.above();
        if (level.isOutsideBuildHeight(above) || !level.getBlockState(above).canBeReplaced()) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            liftHead((ServerLevel) level, head, above, player, stack);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }*/
    //?}

    private static void liftHead(ServerLevel level, BlockPos head, BlockPos above, Player player, ItemStack stack) {
        BlockState headState = level.getBlockState(head);
        BroadcastTowerBlock.Tower previous = level.getBlockEntity(head) instanceof BroadcastTowerBlock.Tower tower ? tower : null;
        BlockState mastState = BroadcastFeature.MAST.get().defaultBlockState();
        level.setBlockAndUpdate(above, headState);
        level.setBlockAndUpdate(head, mastState);
        if (previous != null && level.getBlockEntity(above) instanceof BroadcastTowerBlock.Tower moved) {
            moved.copyFrom(level, previous);
        }
        SoundType sound = mastState.getSoundType();
        level.playSound(null, head, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2, sound.getPitch() * .8f);
        MsCompat.consume(stack, 1, player);
    }

    /** Placement assist for the tower: it shows and places the next block on top, however tall the tower is. */
    private static final class Extend implements IPlacementHelper {
        @Override
        public Predicate<ItemStack> getItemPredicate() {
            return stack -> stack.is(BroadcastFeature.MAST_ITEM.get()) || isHeadItem(stack);
        }

        @Override
        public Predicate<BlockState> getStatePredicate() {
            return state -> state.getBlock() instanceof BroadcastMastBlock || state.getBlock() instanceof BroadcastTowerBlock;
        }

        @Override
        public PlacementOffset getOffset(Player player, Level level, BlockState state, BlockPos pos, BlockHitResult ray) {
            BlockPos top = top(level, pos);
            // Under a head the mast goes in by useItemOn; the ghost shows where the tower's top will be.
            if (level.getBlockState(top).getBlock() instanceof BroadcastTowerBlock && player.isHolding(BroadcastFeature.MAST_ITEM.get())) {
                top = top.above();
            }
            return !level.isOutsideBuildHeight(top) && level.getBlockState(top).canBeReplaced() ? PlacementOffset.success(top)
                    : PlacementOffset.fail();
        }
    }
}
