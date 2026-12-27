package org.haruyq.mediasystems.lighting.floodlight;

import static org.haruyq.mediasystems.MediaSystems.BLOCKS;
import static org.haruyq.mediasystems.MediaSystems.BLOCK_ENTITIES;
import static org.haruyq.mediasystems.MediaSystems.ITEMS;

import java.util.List;
import java.util.function.Supplier;

import org.haruyq.mediasystems.MediaSystems;
import org.haruyq.mediasystems.platform.BlockEntry;
import org.haruyq.mediasystems.platform.ItemEntry;
import org.haruyq.mediasystems.platform.MsCompat;
import org.haruyq.mediasystems.platform.MsNetwork;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class Floodlights {
    /** Stored by existing consoles in both FixtureFamilies and Extras. */
    public static final String FAMILY = "create_large_lights";

    public static final BlockEntry<FloodlightBlock> FLOODLIGHT = BLOCKS.register("floodlight",
            () -> new FloodlightBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3).noOcclusion(),
                    FloodlightKind.FLOODLIGHT));
    public static final ItemEntry<BlockItem> FLOODLIGHT_ITEM = ITEMS.registerSimpleBlockItem("floodlight", FLOODLIGHT);
    public static final BlockEntry<FloodlightBlock> STADIUM_LIGHT = BLOCKS.register("stadium_light",
            () -> new FloodlightBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(4).noOcclusion(),
                    FloodlightKind.STADIUM_LIGHT));
    public static final ItemEntry<BlockItem> STADIUM_LIGHT_ITEM =
            ITEMS.registerSimpleBlockItem("stadium_light", STADIUM_LIGHT);
    public static final BlockEntry<LightPoleBlock> LIGHT_POLE = BLOCKS.register("light_pole",
            () -> new LightPoleBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BARS).strength(3).noOcclusion()));
    public static final ItemEntry<BlockItem> LIGHT_POLE_ITEM = ITEMS.registerSimpleBlockItem("light_pole", LIGHT_POLE);
    public static final BlockEntry<StreetLightBlock> STREET_LIGHT = BLOCKS.register("street_light",
            () -> new StreetLightBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3).noOcclusion()));
    public static final ItemEntry<BlockItem> STREET_LIGHT_ITEM = ITEMS.registerSimpleBlockItem("street_light", STREET_LIGHT);
    public static final Supplier<BlockEntityType<StreetLightBlock.Entity>> STREET_LIGHT_ENTITY = BLOCK_ENTITIES.register(
            "street_light", () -> BlockEntityType.Builder.of(StreetLightBlock.Entity::new, STREET_LIGHT.get()).build(null));
    public static final ItemEntry<Item> LIGHT_METER = ITEMS.register("light_meter",
            () -> new Item(new Item.Properties().stacksTo(1)));
    public static final Supplier<BlockEntityType<FloodlightBlock.Entity>> FLOODLIGHT_ENTITY = BLOCK_ENTITIES.register(
            "floodlight", () -> BlockEntityType.Builder.of(FloodlightBlock.Entity::new, FLOODLIGHT.get(),
                    STADIUM_LIGHT.get()).build(null));

    private Floodlights() {
    }

    public static ResourceLocation id(String path) {
        return MediaSystems.id(path);
    }

    public static void register() {
        for (var block : List.of(FLOODLIGHT, STADIUM_LIGHT, LIGHT_POLE, STREET_LIGHT)) {
            ResourceLocation target = block.getId();
            ResourceLocation legacy = MsCompat.id(FAMILY, target.getPath());
            BLOCKS.addAlias(legacy, target);
            ITEMS.addAlias(legacy, target);
        }
        ITEMS.addAlias(MsCompat.id(FAMILY, "light_meter"), LIGHT_METER.getId());
        BLOCK_ENTITIES.addAlias(MsCompat.id(FAMILY, "floodlight"), FLOODLIGHT.getId());
        BLOCK_ENTITIES.addAlias(MsCompat.id(FAMILY, "street_light"), STREET_LIGHT.getId());
        RealLight.register();
        SceneFades.register();
    }

    public static void registerPayloads(MsNetwork.Registrar registrar) {
        AimPacket.register(registrar);
        ConsolePacket.register(registrar);
        LightFieldPacket.register(registrar);
    }
}
