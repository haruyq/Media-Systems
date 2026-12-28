package org.haruyq.mediasystems.blocks.soundproof.client;

import org.haruyq.mediasystems.client.PonderScenes;

import static org.haruyq.mediasystems.client.PonderScenes.notes;
import static org.haruyq.mediasystems.client.PonderScenes.plate;
import static org.haruyq.mediasystems.client.PonderScenes.say;

import org.haruyq.mediasystems.blocks.audio.AudioFeature;
import org.haruyq.mediasystems.blocks.soundproof.AcousticPanelBlock;
import org.haruyq.mediasystems.blocks.soundproof.SoundproofFeature;


import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The soundproofing Ponder scenes: walls (insulation sheets and acoustic panels), and the four doors. */
public final class SoundproofPonder {
    private SoundproofPonder() {
    }

    static void register(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        helper.forComponents(SoundproofFeature.SHEET.getId(), SoundproofFeature.PANEL_ITEM.getId())
                .addStoryBoard(PonderScenes.PLATE_5X8, SoundproofPonder::walls);
        helper.forComponents(SoundproofFeature.DOOR_ITEM.getId(), SoundproofFeature.GLASS_DOOR_ITEM.getId(),
                        SoundproofFeature.SLIDING_DOOR_ITEM.getId(), SoundproofFeature.DOUBLE_DOOR_ITEM.getId())
                .addStoryBoard(PonderScenes.PLATE_5X8, SoundproofPonder::doors);
    }

    /** A speaker west of a three-high stone wall (x 2), a listener east of it. */
    private static void walls(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "soundproofing", "Soundproofing a Wall");
        BlockPos speaker = util.grid().at(0, 1, 2);
        scene.world().setBlock(speaker, AudioFeature.SPEAKER.get().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.EAST), false);
        scene.world().setBlocks(util.select().fromTo(2, 1, 0, 2, 3, 4), Blocks.STONE.defaultBlockState(), false);
        scene.world().showSection(util.select().position(speaker), Direction.DOWN);
        scene.idle(10);
        scene.world().showSection(util.select().fromTo(2, 1, 0, 2, 3, 4), Direction.DOWN);
        scene.idle(15);
        Vec3 mouth = util.vector().centerOf(speaker).add(.5, 0, 0);
        BlockPos wall = util.grid().at(2, 1, 2);
        Vec3 face = util.vector().blockSurface(wall, Direction.WEST);

        notes(scene, mouth, 120);
        say(scene, 120, face, "Sound from this mod's speakers, instruments, and players drops sharply for each soundproofing layer between it and the listener—much more than an ordinary wall.");

        ItemStack sheet = new ItemStack(SoundproofFeature.SHEET.get());
        scene.overlay().showControls(face, Pointing.LEFT, 40).rightClick().withItem(sheet);
        scene.idle(10);
        scene.overlay().chaseBoundingBoxOutline(PonderPalette.OUTPUT, wall,
                org.haruyq.mediasystems.platform.MsCompat.encapsulatingFullBlocks(util.grid().at(2, 1, 0), util.grid().at(2, 3, 4)), 120);
        say(scene, 130, face, "Right-click a full block with a Sound Insulation Sheet to embed it inside. The block looks the same, while adding a heavy soundproofing layer that blocks sound and dampens echoes.");
        say(scene, 120, face, "Holding a sheet outlines the blocks nearby that have one. Right-click such a block with a sheet to take it out again; breaking the block drops it.");

        BlockState panel = SoundproofFeature.PANEL.get().against(Direction.EAST);
        for (int y = 1; y <= 3; y++) {
            for (int z = 0; z <= 4; z++) {
                BlockPos at = util.grid().at(1, y, z);
                scene.world().setBlock(at, panel.setValue(AcousticPanelBlock.CROSS, (y + z & 1) == 1), false);
            }
        }
        scene.world().showSection(util.select().fromTo(1, 1, 0, 1, 3, 4), Direction.EAST);
        scene.idle(15);
        say(scene, 130, face, "An Acoustic Foam Panel goes on a wall, floor, or ceiling, adding another soundproofing layer and absorbing echoes. Layers stack when you combine panels with sheeted blocks.");

        BlockPos turned = util.grid().at(1, 2, 2);
        Vec3 front = util.vector().of(turned.getX() + 13 / 16.0, turned.getY() + 0.5, turned.getZ() + 0.5);
        scene.overlay().showControls(front, Pointing.LEFT, 40).rightClick().withItem(PonderScenes.tuningWrench());
        scene.idle(10);
        scene.world().modifyBlock(turned, state -> state.cycle(AcousticPanelBlock.CROSS), false);
        say(scene, 110, front, "Panels put side by side alternate their wedges. Right-click one with a Tuning Wrench to turn its wedges the other way.");

        notes(scene, mouth, 100);
        say(scene, 110, face, PonderPalette.GREEN, "Sound that leaks around a soundproofed wall through an opening or an untreated block still gets through: seal every path.");
    }

    /** Doors in a white wall along z 2, seen from the north, their leaves on that side. */
    private static void doors(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "soundproof_doors", "Soundproof Doors");
        scene.world().setBlocks(util.select().fromTo(0, 1, 2, 4, 3, 2), Blocks.WHITE_CONCRETE.defaultBlockState(), false);
        BlockPos normal = util.grid().at(1, 1, 2);
        BlockPos glass = util.grid().at(3, 1, 2);
        door(scene, normal, SoundproofFeature.DOOR.get(), DoorHingeSide.LEFT);
        door(scene, glass, SoundproofFeature.GLASS_DOOR.get(), DoorHingeSide.RIGHT);
        scene.world().showSection(util.select().fromTo(0, 1, 2, 4, 3, 2), Direction.DOWN);
        scene.idle(20);

        Vec3 normalFront = util.vector().blockSurface(normal.above(), Direction.NORTH);
        Vec3 glassFront = util.vector().blockSurface(glass.above(), Direction.NORTH);
        say(scene, 120, normalFront, "Soundproof doors act as a heavy soundproofing layer while closed, strongly blocking this mod's sounds. Open, they let sound pass straight through.");

        scene.overlay().showControls(normalFront, Pointing.DOWN, 30).rightClick();
        scene.idle(10);
        open(scene, normal, true);
        open(scene, glass, true);
        say(scene, 100, normalFront, "They open and close like an iron door does by redstone, and by hand as well.");
        open(scene, normal, false);
        open(scene, glass, false);
        scene.idle(20);
        say(scene, 100, glassFront, "The Soundproof Glass Door has a large frosted pane to see through, and soundproofs the same.");

        // The sliding door at x 0, running east before x 1; the double door at x 3 and 4, its hinges outside.
        scene.world().hideSection(util.select().fromTo(0, 1, 2, 4, 3, 2), Direction.UP);
        scene.idle(15);
        scene.world().setBlocks(util.select().fromTo(0, 1, 2, 4, 3, 2), Blocks.WHITE_CONCRETE.defaultBlockState(), false);
        BlockPos sliding = util.grid().at(0, 1, 2);
        BlockPos left = util.grid().at(4, 1, 2);
        BlockPos right = util.grid().at(3, 1, 2);
        door(scene, sliding, SoundproofFeature.SLIDING_DOOR.get(), DoorHingeSide.LEFT);
        door(scene, left, SoundproofFeature.DOUBLE_DOOR.get(), DoorHingeSide.LEFT);
        door(scene, right, SoundproofFeature.DOUBLE_DOOR.get(), DoorHingeSide.RIGHT);
        scene.world().showSection(util.select().fromTo(0, 1, 2, 4, 3, 2), Direction.DOWN);
        scene.idle(20);

        Vec3 slidingFront = util.vector().blockSurface(sliding.above(), Direction.NORTH);
        open(scene, sliding, true);
        scene.idle(10);
        scene.overlay().chaseBoundingBoxOutline(PonderPalette.OUTPUT, sliding, new AABB(util.grid().at(1, 1, 1)).expandTowards(0, 1, 0), 120);
        say(scene, 125, slidingFront, "A Soundproof Sliding Door hangs on a rail in front of its wall and slides sideways in front of the adjacent block depending on placement. Keep the space in front of that block clear.");
        open(scene, sliding, false);
        scene.idle(15);

        Vec3 meeting = util.vector().blockSurface(right.above(), Direction.NORTH).add(.4, 0, 0);
        scene.overlay().showControls(meeting, Pointing.DOWN, 30).rightClick();
        scene.idle(10);
        openPair(scene, left, right, true);
        say(scene, 120, meeting, "A Soundproof Double Door puts both its leaves at once, and needs room for the second beside the first. Opening either leaf opens both.");
        openPair(scene, left, right, false);
        scene.idle(20);
        say(scene, 120, slidingFront, PonderPalette.GREEN, "A door keeps sound in only as well as its wall does: sound still leaks through untreated blocks beside it. Put Sound Insulation Sheets into them.");
    }

    private static void door(SceneBuilder scene, BlockPos pos, Block block, DoorHingeSide hinge) {
        BlockState state = block.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH).setValue(DoorBlock.HINGE, hinge);
        scene.world().setBlock(pos, state, false);
        scene.world().setBlock(pos.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), false);
    }

    private static void open(SceneBuilder scene, BlockPos pos, boolean open) {
        setOpen(scene, pos, open);
        scene.idle(20);
    }

    private static void openPair(SceneBuilder scene, BlockPos first, BlockPos second, boolean open) {
        setOpen(scene, first, open);
        setOpen(scene, second, open);
        scene.idle(20);
    }

    private static void setOpen(SceneBuilder scene, BlockPos pos, boolean open) {
        scene.world().modifyBlock(pos, state -> state.setValue(DoorBlock.OPEN, open), false);
        scene.world().modifyBlock(pos.above(), state -> state.setValue(DoorBlock.OPEN, open), false);
    }
}
