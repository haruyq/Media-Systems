package org.haruyq.mediasystems.pedalboard.client;

import org.haruyq.mediasystems.client.PonderScenes;

import static org.haruyq.mediasystems.client.PonderScenes.holder;
import static org.haruyq.mediasystems.client.PonderScenes.notes;
import static org.haruyq.mediasystems.client.PonderScenes.plate;
import static org.haruyq.mediasystems.client.PonderScenes.say;

import java.util.ArrayList;
import java.util.List;
import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Rotations;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.haruyq.mediasystems.blocks.audio.AudioFeature;
import org.haruyq.mediasystems.blocks.audio.SpeakerBlock;
import org.haruyq.mediasystems.items.instrument.InstrumentFeature;
import org.haruyq.mediasystems.pedalboard.CableColor;
import org.haruyq.mediasystems.pedalboard.PedalCableItem;
import org.haruyq.mediasystems.pedalboard.PedalRegistry;
import org.haruyq.mediasystems.pedalboard.PedalboardBlock;
import org.haruyq.mediasystems.pedalboard.PedalboardBlockEntity;
import org.haruyq.mediasystems.pedalboard.PedalboardContents;
import org.haruyq.mediasystems.pedalboard.PedalboardFeature;

/**
 * Close-up, two-part Ponder guide for the Pedalboard system:
 * 1) {@code pedalboard_layout}: sizes, finishes, free/angled placement, risers, underside PSU, controls & wrench pickup.
 * 2) {@code pedalboard_wiring}: color-coded jack indicators, 9V DC power, patch cables & under-slat routing, 15m guitar shields & speaker output.
 */
public final class PedalboardPonder {
    private PedalboardPonder() {
    }

    public static void register(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        List<ResourceLocation> items = new ArrayList<>();
        PedalboardFeature.BOARD_ITEMS.forEach(i -> items.add(i.getId()));
        PedalboardFeature.PEDAL_ITEMS.forEach(i -> items.add(i.getId()));
        PedalboardFeature.CABLE_ITEMS.forEach(i -> items.add(i.getId()));
        helper.forComponents(items)
                .addStoryBoard(PonderScenes.PLATE_5X5, PedalboardPonder::layout)
                .addStoryBoard(PonderScenes.PLATE_5X5, PedalboardPonder::wiring);
    }

    private static void layout(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "pedalboard_layout", "Building and Laying Out a Pedalboard", 5);
        scene.scaleSceneView(1.65f);
        scene.setSceneOffsetY(-0.35f);

        // Facing NORTH toward the camera: PART_X=0 is at x=2 (east/left), PART_X=1 is at x=1 (west/right).
        BlockPos root = util.grid().at(2, 1, 2);
        BlockPos right = util.grid().at(1, 1, 2);
        scene.world().setBlock(root, PedalboardFeature.BOARD_MEDIUM.get().defaultBlockState()
                .setValue(PedalboardBlock.FACING, Direction.NORTH), false);
        scene.world().setBlock(right, PedalboardFeature.BOARD_MEDIUM.get().defaultBlockState()
                .setValue(PedalboardBlock.FACING, Direction.NORTH).setValue(PedalboardBlock.PART_X, 1), false);
        scene.world().showSection(util.select().fromTo(right, root), Direction.DOWN);
        scene.idle(15);

        Vec3 boardCenter = util.vector().of(2.0, 1.25, 2.5);
        scene.overlay().chaseBoundingBoxOutline(PonderPalette.WHITE, "board", new AABB(1, 1, 2, 3, 1.35, 3), 90);
        say(scene, 140, boardCenter, "Place an empty Pedalboard on the floor (S, M, L, or XL). Craft it with black dye, an iron ingot, dark oak planks, leather, or wheat to switch between slatted and hardcase finishes.");

        // Mount front-row pedals + diagonal MT-2
        ItemStack mt2 = new ItemStack(PedalboardFeature.METAL_ZONE_ITEM.get());
        scene.overlay().showControls(boardCenter, Pointing.DOWN, 55).rightClick().withItem(mt2);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.mountPedal(PedalRegistry.get(PedalRegistry.TUNER_ID).defaultState(), 27.0f, 10.5f, 0f, false);
            b.mountPedal(PedalRegistry.get(PedalRegistry.METAL_ZONE_ID).defaultState(), 20.0f, 10.5f, 15f, false);
            b.mountPedal(PedalRegistry.get(PedalRegistry.CHORUS_ID).defaultState(), 13.0f, 10.5f, 0f, false);
        });
        scene.idle(15);
        say(scene, 130, util.vector().of(1.75, 1.35, 2.35), PonderPalette.GREEN,
                "Hold any pedal and aim at the board to see a translucent placement preview. Hold Sneak and scroll to rotate in 15° steps (add Ctrl for 5°), then right-click to mount.");

        // Place Riser + Wah on top (u=5.5 -> x=2.66)
        ItemStack riser = new ItemStack(PedalboardFeature.RISER_ITEM.get());
        Vec3 riserSpot = util.vector().of(2.65, 1.38, 2.40);
        scene.overlay().showControls(riserSpot, Pointing.DOWN, 45).rightClick().withItem(riser);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.mountPedal(PedalRegistry.get(PedalRegistry.RISER_ID).defaultState(), 5.5f, 9.5f, 0f, false);
        });
        scene.idle(12);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.mountPedal(PedalRegistry.get(PedalRegistry.WAH_ID).defaultState(), 5.5f, 9.5f, 0f, false);
        });
        say(scene, 115, riserSpot, "Place a Pedal Riser to elevate a second row of pedals cleanly above the front row. Floor-placed pedals stay full size and need no DC power.");

        // Rotate camera to the rear (south) to show the tall underside of the slatted board + mount Power Supply underneath!
        scene.rotateCameraY(155);
        scene.idle(25);
        Vec3 underSpot = util.vector().of(2.0, 1.10, 2.75);
        ItemStack psu = new ItemStack(PedalboardFeature.POWER_SUPPLY_ITEM.get());
        scene.overlay().showControls(underSpot, Pointing.DOWN, 55).rightClick().withItem(psu);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.mountPedal(PedalRegistry.get(PedalRegistry.POWER_SUPPLY_ID).defaultState(), 16.0f, 3.75f, 0f, true);
        });
        scene.idle(15);
        say(scene, 135, underSpot, PonderPalette.OUTPUT,
                "Power Supplies (5, 8, or 12 isolated 9V DC outputs) can mount on top or underneath slatted boards—press Ctrl to toggle underside mount. Crafted with a Battery Pack, no external power mod is needed.");

        // Rotate back to front & show knob dragging + stomp + unmount + Tuning Wrench pickup
        scene.rotateCameraY(-155);
        scene.idle(25);
        Vec3 mt2Knob = util.vector().of(1.75, 1.38, 2.45);
        scene.overlay().showControls(mt2Knob, Pointing.DOWN, 55).rightClick();
        for (int v = 55; v <= 95; v += 8) {
            int val = v;
            scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> b.setControl(2, 5, val));
            scene.idle(3);
        }
        say(scene, 140, mt2Knob, "Right-click a pedal with an empty hand to open its top-down close-up: drag or scroll knobs (right-click to reset), and click the footswitch to toggle bypass. Sneak-right-click to unmount it.");

        ItemStack wrench = PonderScenes.tuningWrench();
        scene.overlay().showControls(boardCenter, Pointing.DOWN, 55).rightClick().whileSneaking().withItem(wrench);
        say(scene, 120, boardCenter, PonderPalette.GREEN,
                "Break the board or Sneak-right-click it with a Tuning Wrench to pick up the entire rig as one item, keeping every pedal, angle, knob setting, and internal cable intact.");
    }

    public static void wiring(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "pedalboard_wiring", "Wiring, DC Power and Guitar Hookup", 5);
        scene.scaleSceneView(1.45f);
        scene.setSceneOffsetY(-0.30f);

        BlockPos root = util.grid().at(2, 1, 2);
        BlockPos right = util.grid().at(1, 1, 2);
        BlockPos speaker = util.grid().at(3, 1, 3);

        scene.world().setBlock(root, PedalboardFeature.BOARD_MEDIUM.get().defaultBlockState()
                .setValue(PedalboardBlock.FACING, Direction.NORTH), false);
        scene.world().setBlock(right, PedalboardFeature.BOARD_MEDIUM.get().defaultBlockState()
                .setValue(PedalboardBlock.FACING, Direction.NORTH).setValue(PedalboardBlock.PART_X, 1), false);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.mountPedal(PedalRegistry.get(PedalRegistry.TUNER_ID).defaultState(), 26.5f, 10.0f, 0f, false);
            b.mountPedal(PedalRegistry.get(PedalRegistry.METAL_ZONE_ID).defaultState(), 19.0f, 10.0f, 0f, false);
            b.mountPedal(PedalRegistry.get(PedalRegistry.CHORUS_ID).defaultState(), 11.5f, 10.0f, 0f, false);
            b.mountPedal(PedalRegistry.get(PedalRegistry.POWER_SUPPLY_ID).defaultState(), 16.0f, 3.75f, 0f, true);
        });
        scene.world().showSection(util.select().fromTo(right, root), Direction.DOWN);
        scene.idle(15);

        Vec3 boardCenter = util.vector().of(2.0, 1.30, 2.5);
        say(scene, 125, boardCenter, "Hold any cable or an electric guitar to highlight all connectable ports in color: Cyan for IN, Orange for OUT, Yellow for 9V DC, and Green for valid targets.");

        // 1. Wire 9V DC Power Cables -> LEDs light up!
        ItemStack dcCable = new ItemStack(PedalboardFeature.DC_CABLE.get());
        Vec3 dcSpot = util.vector().of(2.0, 1.35, 2.75);
        scene.overlay().showControls(dcSpot, Pointing.DOWN, 55).rightClick().withItem(dcCable);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.connectInternal(PedalboardContents.CableKind.DC, CableColor.BLACK, 4, "dc_1", 1, "dc", List.of());
            b.connectInternal(PedalboardContents.CableKind.DC, CableColor.BLACK, 4, "dc_2", 2, "dc", List.of());
            b.connectInternal(PedalboardContents.CableKind.DC, CableColor.BLACK, 4, "dc_3", 3, "dc", List.of());
        });
        scene.idle(15);
        say(scene, 130, dcSpot, PonderPalette.OUTPUT,
                "First, wire 9V DC Power Cables (max 2.5m) from the Power Supply's DC outputs to each pedal's rear 9V DC jack. Board-mounted pedals need DC power to light up and pass signal.");

        // 2. Wire Patch Cables OUT -> IN (direct + under-slat waypoint!)
        ItemStack redPatch = PedalCableItem.withColor(new ItemStack(PedalboardFeature.PATCH_CABLE.get()), CableColor.RED);
        Vec3 patchSpot = util.vector().of(1.85, 1.30, 2.40);
        scene.overlay().showControls(patchSpot, Pointing.DOWN, 55).rightClick().withItem(redPatch);
        scene.world().modifyBlockEntity(root, PedalboardBlockEntity.class, b -> {
            b.connectInternal(PedalboardContents.CableKind.PATCH, CableColor.RED, 1, "out", 2, "in", List.of());
            b.connectInternal(PedalboardContents.CableKind.PATCH, CableColor.TWEED, 2, "out", 3, "in",
                    List.of(new PedalboardContents.Waypoint(15.25f, 6.25f, true)));
        });
        scene.idle(15);
        say(scene, 145, patchSpot, PonderPalette.GREEN,
                "Connect OUT to IN with short Patch Cables (max 2.5m, dyeable in 9 colors including Vintage Tweed). Click empty rails mid-route for bends, or slat gaps for under-board routing. Sneak-right-click a jack to unplug.");

        // 3. Connect last pedal OUT -> Speaker (facing NORTH toward the camera!) with Shield Cable!
        scene.world().setBlock(speaker, AudioFeature.SPEAKER.get().defaultBlockState()
                .setValue(SpeakerBlock.FACING, Direction.NORTH), false);
        scene.world().showSection(util.select().position(speaker), Direction.DOWN);
        scene.idle(12);

        Vec3 lastOut = util.vector().of(2.42, 1.25, 2.40);
        Vec3 speakerCenter = util.vector().of(3.5, 1.45, 3.5);
        ItemStack shield = PedalCableItem.withColor(new ItemStack(PedalboardFeature.SHIELD_CABLE.get()), CableColor.TWEED);
        scene.overlay().showControls(speakerCenter, Pointing.DOWN, 55).rightClick().withItem(shield);
        scene.overlay().showBigLine(PonderPalette.OUTPUT, lastOut, speakerCenter, 90);
        say(scene, 125, speakerCenter, "Run a Shield Cable (up to 15m) from the final pedal's OUT jack to a guitar amp, Speaker, or Line Mixer. Without an output device connected, electric audio stays silent.");

        // 4. Plug Electric Guitar into the first IN jack (max 15m) + sound from Speaker!
        ItemStack guitar = new ItemStack(InstrumentFeature.CORAL_RED.get());
        Vec3 playerAt = util.vector().of(0.65, 1, 1.55);
        holder(scene, playerAt, -55, guitar,
                new Rotations(-35, 0, 0), new Rotations(-25, 0, 0));
        scene.idle(12);

        Vec3 firstIn = util.vector().of(1.18, 1.25, 2.40);
        Vec3 guitarBody = playerAt.add(0.15, 1.05, 0.15);
        scene.overlay().showControls(firstIn, Pointing.DOWN, 60).rightClick().withItem(guitar);
        scene.overlay().showBigLine(PonderPalette.GREEN, guitarBody.add(0, -0.35, 0), firstIn, 120);
        notes(scene, SpeakerBlock.mouth(speaker, Direction.NORTH), 80);
        say(scene, 145, firstIn, PonderPalette.GREEN,
                "Hold your Stratocaster (with a Shield Cable in your inventory) and right-click the glowing IN port to plug in directly—or drop a Shield Cable's loose plug on the floor first and click it later.");

        say(scene, 130, guitarBody,
                "Walking past 15m, stowing the guitar, or Sneak-right-clicking leaves the shield plug waiting on the floor for one-click reconnection.");
    }
}
