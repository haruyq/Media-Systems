package org.haruyq.mediasystems.amp.client;

import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.haruyq.mediasystems.amp.AmpBlock;
import org.haruyq.mediasystems.amp.AmpFeature;
import org.haruyq.mediasystems.client.PonderScenes;
import org.haruyq.mediasystems.items.instrument.InstrumentFeature;
import org.haruyq.mediasystems.pedalboard.PedalBlock;
import org.haruyq.mediasystems.pedalboard.PedalboardFeature;

/** Ponder guides for Guitar Combo Amps, Head + 4x12 Stacks, Speaker Cables, and FX Loops. */
public final class AmpPonder {
    private AmpPonder() {
    }

    public static void register(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        helper.forComponents(AmpFeature.ROLAND_JC_120_ITEM.getId(), AmpFeature.FENDER_TWIN_REVERB_ITEM.getId())
                .addStoryBoard(PonderScenes.PLATE_5X5, AmpPonder::comboScene);
        helper.forComponents(
                        AmpFeature.MARSHALL_JCM800_ITEM.getId(),
                        AmpFeature.MARSHALL_1960A_ITEM.getId(),
                        AmpFeature.MESA_DUAL_RECTIFIER_ITEM.getId(),
                        AmpFeature.MESA_RECTIFIER_4X12_ITEM.getId(),
                        AmpFeature.EVH_5150III_ITEM.getId(),
                        AmpFeature.EVH_5150III_4X12_ITEM.getId(),
                        AmpFeature.SPEAKER_CABLE.getId())
                .addStoryBoard(PonderScenes.PLATE_5X5, AmpPonder::stackScene);
    }

    private static void comboScene(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = PonderScenes.plate(builder, "guitar_combo_amp", "Guitar Combo Amps", 5);
        scene.scaleSceneView(1.05f);
        scene.setSceneOffsetY(-0.5f);

        BlockPos comboPos = util.grid().at(2, 1, 2);
        Vec3 front = util.vector().blockSurface(comboPos, Direction.NORTH);
        scene.world().setBlock(comboPos,
                AmpFeature.ROLAND_JC_120.get().defaultBlockState().setValue(AmpBlock.FACING, Direction.NORTH), false);
        scene.world().showSection(util.select().position(comboPos), Direction.DOWN);
        scene.idle(15);

        PonderScenes.say(scene, 100, front,
                "Combo amplifiers have a built-in speaker and amp modeling, so they are ready to play as soon as you place them.");

        Vec3 playerAt = new Vec3(0.85, 1.0, 1.35);
        PonderScenes.holder(scene, playerAt, -65f, new ItemStack(InstrumentFeature.SUNBURST.get()));
        scene.idle(12);
        Vec3 guitarOut = playerAt.add(0.25, 1.0, 0.2);
        Vec3 ampIn = front.add(0.32, 0.20, 0.22);
        scene.overlay().showControls(ampIn, Pointing.DOWN, 50).rightClick()
                .withItem(new ItemStack(PedalboardFeature.SHIELD_CABLE.get()));
        scene.overlay().showBigLine(PonderPalette.GREEN, guitarOut, ampIn, 120);
        PonderScenes.notes(scene, util.vector().topOf(comboPos).add(0, 0.2, 0), 90);
        PonderScenes.say(scene, 125, front, PonderPalette.GREEN,
                "Connect an electric guitar or Pedalboard to the front input with a Shield Cable (up to 15m). You can also connect an external cabinet to rear EXT SPEAKER with a Speaker Cable.");

        scene.overlay().showControls(front.add(0, 0.2, 0), Pointing.DOWN, 45).rightClick();
        PonderScenes.say(scene, 105, front, PonderPalette.BLUE,
                "Right-click the amp with an empty hand to open its front-panel close-up and adjust knobs, switches, and channels.");
        scene.idle(15);
    }

    private static void stackScene(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = PonderScenes.plate(builder, "guitar_amp_stack", "Amp Heads, Cabinets & FX Loops", 5);
        scene.scaleSceneView(1.0f);
        scene.setSceneOffsetY(-0.6f);

        BlockPos cabPos = util.grid().at(2, 1, 2);
        BlockPos headPos = util.grid().at(2, 2, 2);
        BlockPos delayPos = util.grid().at(3, 1, 1);

        scene.world().setBlock(cabPos,
                AmpFeature.MARSHALL_1960A.get().defaultBlockState().setValue(AmpBlock.FACING, Direction.NORTH), false);
        scene.world().showSection(util.select().position(cabPos), Direction.DOWN);
        scene.idle(12);
        scene.world().setBlock(headPos,
                AmpFeature.MARSHALL_JCM800.get().defaultBlockState().setValue(AmpBlock.FACING, Direction.NORTH), false);
        scene.world().showSection(util.select().position(headPos), Direction.DOWN);
        scene.idle(15);

        scene.rotateCameraY(160f);
        scene.idle(20);
        Vec3 headRearOut = util.vector().of(2.34, 2.13, 2.72);
        Vec3 cabRearIn = util.vector().of(2.59, 1.49, 2.78);
        scene.overlay().showControls(headRearOut, Pointing.RIGHT, 50).rightClick()
                .withItem(new ItemStack(AmpFeature.SPEAKER_CABLE.get()));
        scene.overlay().showBigLine(PonderPalette.RED, headRearOut, cabRearIn, 120);
        PonderScenes.say(scene, 120, headRearOut,
                "Place an Amp Head on a 4x12 Cabinet, then connect rear SPEAKER OUT to SPEAKER IN with a Speaker Cable (up to 6m).");

        scene.rotateCameraY(-160f);
        scene.idle(20);
        Vec3 headFront = util.vector().blockSurface(headPos, Direction.NORTH);
        scene.overlay().showControls(headFront, Pointing.DOWN, 45).rightClick();
        PonderScenes.say(scene, 120, headFront, PonderPalette.GREEN,
                "Amp Heads stay silent without a Cabinet (or Line Out) and follow POWER, STANDBY, and channel switches. Right-click with an empty hand to open the front panel.");

        scene.world().setBlock(delayPos,
                PedalboardFeature.DIGITAL_DELAY.get().defaultBlockState().setValue(PedalBlock.FACING, Direction.NORTH), false);
        scene.world().showSection(util.select().position(delayPos), Direction.DOWN);
        scene.idle(12);
        Vec3 delayTop = util.vector().of(3.5, 1.32, 1.5);
        Vec3 fxSend = util.vector().of(2.78, 2.13, 2.70);
        Vec3 fxReturn = util.vector().of(2.64, 2.13, 2.70);
        Vec3 delayIn = util.vector().of(3.32, 1.18, 1.50);
        Vec3 delayOut = util.vector().of(3.68, 1.18, 1.50);
        scene.overlay().showControls(delayTop, Pointing.DOWN, 50).rightClick()
                .withItem(new ItemStack(PedalboardFeature.SHIELD_CABLE.get()));
        scene.overlay().showBigLine(PonderPalette.BLUE, fxSend, delayIn, 110);
        scene.overlay().showBigLine(PonderPalette.BLUE, delayOut, fxReturn, 110);
        PonderScenes.notes(scene, util.vector().topOf(headPos).add(0, 0.2, 0), 90);
        PonderScenes.say(scene, 115, delayTop, PonderPalette.BLUE,
                "Patch rear FX SEND through Delay or Reverb pedals and back into FX RETURN to place time-based effects after amp distortion.");
        scene.idle(15);
    }
}
