package org.haruyq.mediasystems;

import org.haruyq.mediasystems.lighting.LightingFeature;
import org.haruyq.mediasystems.blocks.video.VideoFeature;
import java.util.ArrayList;
import java.util.List;

import org.haruyq.mediasystems.api.lighting.ConsoleSetting;
import org.haruyq.mediasystems.api.lighting.ConsoleView;
import org.haruyq.mediasystems.api.lighting.GroupView;
import org.haruyq.mediasystems.lighting.ConsoleLayout;
import org.haruyq.mediasystems.lighting.LightingConsoleBlock;
import org.haruyq.mediasystems.lighting.LightingLinkItem;
import org.haruyq.mediasystems.lighting.StageLightBlock;
import org.haruyq.mediasystems.lighting.floodlight.ConsoleSettings;
import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;
import org.haruyq.mediasystems.lighting.floodlight.Floodlights;
import org.haruyq.mediasystems.lighting.floodlight.LightField;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(MediaSystems.MOD_ID)
@PrefixGameTestTemplate(false)
public class LightingLinkGameTests {
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void legacyLinksReloadAndReplacementBlocksDoNotInheritThem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 2));
        console(level, origin);
        BlockPos fixture = origin.east(4);
        BlockPos media = fixture.north();
        level.setBlockAndUpdate(fixture, LightingFeature.STAGE_LIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(media, VideoFeature.VIDEO_PLAYER.get().defaultBlockState());
        LightingConsoleBlock.Entity root = (LightingConsoleBlock.Entity) level.getBlockEntity(origin);
        root.bind((StageLightBlock.Entity) level.getBlockEntity(fixture), 2);
        root.setAudioSource(media);
        root.setVideoSource(media);
        root.settings.groups[2].colors[0] = 0x123456;
        CompoundTag savedRoot = root.saveWithFullMetadata(level.registryAccess());
        savedRoot.remove("Identity");
        savedRoot.remove("FixtureIds");
        savedRoot.remove("AudioId");
        savedRoot.remove("VideoId");
        CompoundTag savedLight = level.getBlockEntity(fixture).saveWithFullMetadata(level.registryAccess());
        savedLight.remove("ConsoleId");
        root = (LightingConsoleBlock.Entity) reload(level, origin, savedRoot);
        StageLightBlock.Entity light = (StageLightBlock.Entity) reload(level, fixture, savedLight);
        root.refreshLinks();
        helper.assertTrue(light.controller() == root, "legacy position links upgrade after reload");
        helper.assertTrue(root.audioSource().equals(media) && root.videoSource().equals(media), "legacy media links upgrade");
        helper.assertTrue(root.settings.groups[2].colors[0] == 0x123456, "reload preserves palette");
        root = (LightingConsoleBlock.Entity) reload(level, origin, root.saveWithFullMetadata(level.registryAccess()));
        light = (StageLightBlock.Entity) reload(level, fixture, light.saveWithFullMetadata(level.registryAccess()));
        root.refreshLinks();
        helper.assertTrue(light.controller() == root, "identity links survive block-entity reload");

        level.setBlockAndUpdate(media, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(media, VideoFeature.VIDEO_PLAYER.get().defaultBlockState());
        root.refreshLinks();
        helper.assertTrue(root.audioSource() == null && root.videoSource() == null, "replacement media does not inherit links");
        ItemStack link = new ItemStack(LightingFeature.LIGHTING_LINK.get());
        link.set(LightingFeature.LIGHTING_TARGET.get(), GlobalPos.of(level.dimension(), origin));
        link.set(LightingFeature.LIGHTING_SOURCE.get(), root.identity());
        Player operator = helper.makeMockPlayer(GameType.CREATIVE);
        operator.setItemInHand(InteractionHand.MAIN_HAND, link);
        level.setBlockAndUpdate(origin, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(origin, LightingFeature.LIGHTING_CONSOLE.get().defaultBlockState()
                .setValue(LightingConsoleBlock.FACING, Direction.SOUTH));
        LightingConsoleBlock.Entity replacement = (LightingConsoleBlock.Entity) level.getBlockEntity(origin);
        replacement.updateStructure();
        replacement.refreshLinks();
        helper.assertTrue(light.controller() == null, "replacement console does not inherit fixture links");
        helper.assertTrue(LightingLinkItem.selected(operator) == null, "selection does not follow a replacement console");
        helper.assertTrue(replacement.fixtures().isEmpty(), "replacement console starts unlinked");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void consoleFormsAndBreaksUpOnTheNextTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 2));
        BlockPos monitor = ConsoleLayout.at(origin, Direction.SOUTH, 3, 1, 1);
        build(level, origin);
        level.setBlockAndUpdate(monitor, Blocks.AIR.defaultBlockState());
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(!level.getBlockState(origin).getValue(LightingConsoleBlock.FORMED), "incomplete console stays apart");
            level.setBlockAndUpdate(monitor, LightingFeature.LIGHTING_MONITOR.get().defaultBlockState()
                    .setValue(LightingConsoleBlock.FACING, Direction.SOUTH));
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(((LightingConsoleBlock.Entity) level.getBlockEntity(origin)).formed, "last monitor forms the console");
                level.setBlockAndUpdate(ConsoleLayout.at(origin, Direction.SOUTH, 2, 0, 1), Blocks.AIR.defaultBlockState());
                helper.runAfterDelay(2, () -> {
                    helper.assertTrue(!level.getBlockState(origin).getValue(LightingConsoleBlock.FORMED)
                            && !level.getBlockState(monitor).getValue(LightingConsoleBlock.FORMED), "a missing desk breaks it up");
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void aModRunsTheShowFromTheServerThroughAnyPartOfTheConsole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 2));
        console(level, origin);
        BlockPos fixture = origin.east(4);
        level.setBlockAndUpdate(fixture, LightingFeature.STRIP_LIGHT.get().defaultBlockState());
        LightingConsoleBlock.Entity root = (LightingConsoleBlock.Entity) level.getBlockEntity(origin);
        helper.assertTrue(root.bind((StageLightBlock.Entity) level.getBlockEntity(fixture), 2), "a strip light joins a group");
        // Not the root, and no player near: as a mod on the server has it.
        ConsoleView part = (ConsoleView) level.getBlockEntity(ConsoleLayout.at(origin, Direction.SOUTH, 3, 0, 1));
        part.set(ConsoleSetting.STROBE, 2, 0, 4, 0);
        part.set(ConsoleSetting.PATTERN, 2, 0, GroupView.Pattern.WASH.ordinal(), 0);
        part.set(ConsoleSetting.STROBE, 3, 0, 99, 0);
        part.set(ConsoleSetting.STROBE, 9, 0, 4, 0);
        java.util.UUID performer = java.util.UUID.randomUUID();
        part.track(2, performer);
        GroupView group = part.controller().groupSettings(2);
        helper.assertTrue(group.strobe() == 4 && group.pattern() == GroupView.Pattern.WASH, "settings reach the root");
        helper.assertTrue(performer.equals(root.settings.groups[2].target), "the group follows whom it is told to");
        helper.assertTrue(root.settings.groups[3].strobe == 10, "a setting out of bounds is brought within them");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void largeLightsIdsAndMixedConsoleSurviveReload(GameTestHelper helper) {
        for (String path : List.of("floodlight", "stadium_light", "street_light", "light_pole", "light_meter")) {
            ResourceLocation old = ResourceLocation.fromNamespaceAndPath(Floodlights.FAMILY, path);
            ResourceLocation id = MediaSystems.id(path);
            helper.assertTrue(BuiltInRegistries.ITEM.get(old) == BuiltInRegistries.ITEM.get(id), "legacy item " + path);
            if (!path.equals("light_meter")) {
                helper.assertTrue(BuiltInRegistries.BLOCK.get(old) == BuiltInRegistries.BLOCK.get(id), "legacy block " + path);
            }
            if (path.equals("floodlight") || path.equals("street_light")) {
                helper.assertTrue(BuiltInRegistries.BLOCK_ENTITY_TYPE.get(old) == BuiltInRegistries.BLOCK_ENTITY_TYPE.get(id),
                        "legacy block entity " + path);
            }
        }
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 2));
        console(level, origin);
        BlockPos stage = origin.east(4);
        BlockPos fixture = stage.north();
        level.setBlockAndUpdate(stage, LightingFeature.STAGE_LIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(fixture, Floodlights.STADIUM_LIGHT.get().defaultBlockState());
        var root = (LightingConsoleBlock.Entity) level.getBlockEntity(origin);
        var light = (FloodlightBlock.Entity) level.getBlockEntity(fixture);
        helper.assertTrue(root.bind((StageLightBlock.Entity) level.getBlockEntity(stage), 0), "stage light linked");
        helper.assertTrue(!root.bind(light, 0) && root.bind(light, 1), "separate groups use separate pages");
        ConsoleSettings.setSpread(root, 1, 28);
        ConsoleSettings.setMaxLevel(root, 1, 9);
        root.settings.groups[1].brightness = 0.5f;
        ConsoleSettings.saveScene(root, 2);
        CompoundTag saved = root.saveWithFullMetadata(level.registryAccess());
        saved.getList("FixtureFamilies", Tag.TAG_STRING).set(0, StringTag.valueOf(MediaSystems.LEGACY_CREATE_ID));
        light = (FloodlightBlock.Entity) reload(level, fixture, light.saveWithFullMetadata(level.registryAccess()));
        root = (LightingConsoleBlock.Entity) reload(level, origin, saved);
        helper.assertTrue(StageLightBlock.Entity.DEFAULT_FAMILY.equals(root.family(0)), "legacy stage light normalized");
        helper.assertTrue(Floodlights.FAMILY.equals(root.family(1)) && light.controller() == root, "floodlight still linked");
        helper.assertTrue(ConsoleSettings.spread(root, 1) == 28 && ConsoleSettings.maxLevel(root, 1) == 9
                && ConsoleSettings.scene(root, 2)[1] == 0.5f, "console keeps optics and scenes");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void floodlightIlluminatesAirAndClearsOnRemoval(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos lamp = helper.absolutePos(new BlockPos(2, 4, 2));
        BlockPos sample = lamp.below(3);
        int before = level.getBrightness(LightLayer.BLOCK, sample);
        level.setBlockAndUpdate(lamp, Floodlights.FLOODLIGHT.get().defaultBlockState());
        ((FloodlightBlock.Entity) level.getBlockEntity(lamp)).aim(0, 90);
        level.setBlockAndUpdate(lamp.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        helper.runAfterDelay(15, () -> {
            int field = LightField.sample(level, sample);
            helper.assertTrue(level.isEmptyBlock(sample) && field > before, "beam lights air without placing light blocks");
            helper.assertTrue(level.getBrightness(LightLayer.BLOCK, sample) == field, "block light includes the beam");
            level.removeBlock(lamp, false);
            helper.assertTrue(LightField.sample(level, sample) == 0 && level.getBrightness(LightLayer.BLOCK, sample) == before,
                    "removing the fixture clears the beam");
            helper.succeed();
        });
    }

    static List<BlockPos> console(ServerLevel level, BlockPos origin) {
        List<BlockPos> blocks = build(level, origin);
        ((LightingConsoleBlock.Entity) level.getBlockEntity(origin)).updateStructure();
        return blocks;
    }

    private static List<BlockPos> build(ServerLevel level, BlockPos origin) {
        return new ArrayList<>(ConsoleLayout.place(level, origin, Direction.SOUTH, Block.UPDATE_ALL));
    }

    private static BlockEntity reload(ServerLevel level, BlockPos pos, CompoundTag tag) {
        var state = level.getBlockState(pos);
        level.removeBlockEntity(pos);
        BlockEntity entity = BlockEntity.loadStatic(pos, state, tag, level.registryAccess());
        level.setBlockEntity(entity);
        return entity;
    }
}
