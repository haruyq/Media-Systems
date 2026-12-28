package org.haruyq.mediasystems.blocks.broadcast;

import org.haruyq.mediasystems.platform.MsNetwork;

import static org.haruyq.mediasystems.MediaSystems.BLOCKS;
import static org.haruyq.mediasystems.MediaSystems.BLOCK_ENTITIES;
import static org.haruyq.mediasystems.MediaSystems.ITEMS;

import java.util.function.Supplier;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.haruyq.mediasystems.MediaSystems;
import org.haruyq.mediasystems.platform.MsCompat;
import org.haruyq.mediasystems.platform.MsEvents;
import org.haruyq.mediasystems.platform.BlockEntry;
import org.haruyq.mediasystems.platform.ItemEntry;
import org.haruyq.mediasystems.Feature;

public final class BroadcastFeature implements Feature {
    public static final BlockEntry<BroadcastMastBlock> MAST = BLOCKS.register("broadcast_mast",
            () -> new BroadcastMastBlock(metal()));
    public static final BlockEntry<BroadcastTowerBlock> HORN = BLOCKS.register("broadcast_horn",
            () -> new BroadcastTowerBlock(metal(), BroadcastProfile.HORN));
    public static final BlockEntry<BroadcastTowerBlock> ARRAY = BLOCKS.register("broadcast_array",
            () -> new BroadcastTowerBlock(metal(), BroadcastProfile.ARRAY));
    public static final BlockEntry<BroadcastTowerBlock> DIGITAL_HORN = BLOCKS.register("broadcast_digital_horn",
            () -> new BroadcastTowerBlock(metal(), BroadcastProfile.DIGITAL_HORN));

    public static final ItemEntry<BlockItem> MAST_ITEM = ITEMS.registerSimpleBlockItem(MAST);
    public static final ItemEntry<BlockItem> HORN_ITEM = ITEMS.registerSimpleBlockItem(HORN);
    public static final ItemEntry<BlockItem> ARRAY_ITEM = ITEMS.registerSimpleBlockItem(ARRAY);
    public static final ItemEntry<BlockItem> DIGITAL_HORN_ITEM = ITEMS.registerSimpleBlockItem(DIGITAL_HORN);

    public static final Supplier<BlockEntityType<BroadcastTowerBlock.Tower>> TOWER_ENTITY = BLOCK_ENTITIES.register("broadcast_tower",
            () -> BlockEntityType.Builder.of(BroadcastTowerBlock.Tower::new, HORN.get(), DIGITAL_HORN.get(), ARRAY.get()).build(null));

    private static BlockBehaviour.Properties metal() {
        return BlockBehaviour.Properties.of().strength(2.5f, 6).sound(SoundType.METAL).noOcclusion().requiresCorrectToolForDrops();
    }


    @Override
    public void register() {
        // Existing worlds that placed a Broadcast Power Base keep a mast under their tower instead of a gap.
        BLOCKS.addAlias(MediaSystems.id("broadcast_base"), MAST.getId());
        ITEMS.addAlias(MediaSystems.id("broadcast_base"), MAST_ITEM.getId());
        for (String legacyNs : MediaSystems.LEGACY_IDS) {
            ResourceLocation legacy = MsCompat.id(legacyNs, "broadcast_base");
            BLOCKS.addAlias(legacy, MAST.getId());
            ITEMS.addAlias(legacy, MAST_ITEM.getId());
        }
        MsEvents.onLevelTickPre(BroadcastCoverage::tick);
    }

    @Override
    public void registerPayloads(MsNetwork.Registrar registrar) {
        MovingBroadcastPackets.register(registrar);
    }
}
