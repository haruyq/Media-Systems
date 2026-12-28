package org.haruyq.mediasystems.lighting.floodlight.client;

import static org.haruyq.mediasystems.client.PonderScenes.plate;
import static org.haruyq.mediasystems.client.PonderScenes.say;

import org.haruyq.mediasystems.client.PonderScenes;
import org.haruyq.mediasystems.lighting.ConsoleLayout;
import org.haruyq.mediasystems.lighting.LightingConsoleBlock;
import org.haruyq.mediasystems.lighting.LightingFeature;
import org.haruyq.mediasystems.lighting.floodlight.Aim;
import org.haruyq.mediasystems.lighting.floodlight.FloodlightBlock;
import org.haruyq.mediasystems.lighting.floodlight.Floodlights;
import org.haruyq.mediasystems.lighting.floodlight.StreetLightBlock;
import org.haruyq.mediasystems.platform.MsClientEvents;

import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

public final class FloodlightClient {
    private FloodlightClient() {
    }

    public static void register() {
        MsClientEvents.onClientSetup(() -> {
            FloodlightOptics.register();
            FloodlightPage.register();
        });
        MsClientEvents.onRegisterRenderers(reg -> reg.registerBlockEntity(Floodlights.FLOODLIGHT_ENTITY.get(),
                FloodlightRenderer::new));
        FloodlightAiming.register();
        LightMeter.register();
        LightFieldUpdates.register();
        GpuProjectionLifecycle.register();
    }

    public static void registerPonder(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        helper.forComponents(Floodlights.FLOODLIGHT.getId(), Floodlights.STADIUM_LIGHT.getId())
                .addStoryBoard(PonderScenes.PLATE_7X7, FloodlightClient::floodlights);
        helper.forComponents(Floodlights.STREET_LIGHT.getId(), Floodlights.LIGHT_POLE.getId(),
                        Floodlights.LIGHT_METER.getId())
                .addStoryBoard(PonderScenes.PLATE_7X7, FloodlightClient::streetLights);
    }

    private static void floodlights(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "floodlights", "Aiming and linking floodlights", 7);
        BlockPos regular = util.grid().at(1, 3, 1);
        BlockPos stadium = util.grid().at(1, 3, 3);
        BlockPos target = util.grid().at(5, 0, 3);
        scene.world().setBlock(regular, Floodlights.FLOODLIGHT.get().defaultBlockState()
                .setValue(FloodlightBlock.FACING, Direction.EAST), false);
        scene.world().setBlock(stadium, Floodlights.STADIUM_LIGHT.get().defaultBlockState()
                .setValue(FloodlightBlock.FACING, Direction.EAST), false);
        for (BlockPos lamp : new BlockPos[]{regular, stadium}) {
            scene.world().setBlock(lamp.west(), Blocks.IRON_BLOCK.defaultBlockState(), false);
            scene.world().showSection(util.select().fromTo(lamp.west(), lamp), Direction.DOWN);
            scene.world().modifyBlockEntity(lamp, FloodlightBlock.Entity.class, light -> {
                light.yaw = Direction.EAST.toYRot();
                light.pitch = 0;
            });
        }
        scene.idle(15);
        scene.world().setBlock(stadium.west(), Blocks.REDSTONE_BLOCK.defaultBlockState(), false);
        scene.world().modifyBlock(stadium, state -> state.setValue(FloodlightBlock.POWER, 15), false);
        scene.world().modifyBlockEntity(stadium, FloodlightBlock.Entity.class, light ->
                light.setBlockState(light.getLevel().getBlockState(stadium)));
        say(scene, 95, util.vector().topOf(stadium), "An unlinked Floodlight turns on with redstone. A larger Stadium Light reaches farther.");
        scene.overlay().showControls(util.vector().topOf(stadium), Pointing.DOWN, 45).rightClick();
        scene.idle(10);
        scene.world().modifyBlockEntity(stadium, FloodlightBlock.Entity.class, light -> light.spread = 3);
        say(scene, 95, util.vector().topOf(stadium), "Right-click with an empty hand to change the beam width.");
        scene.overlay().showControls(util.vector().topOf(stadium), Pointing.DOWN, 45).rightClick().whileSneaking();
        say(scene, 95, util.vector().topOf(stadium), "Sneak-right-click with an empty hand to start aiming.");
        scene.overlay().showControls(util.vector().topOf(target), Pointing.DOWN, 45).rightClick();
        scene.idle(10);
        scene.world().modifyBlockEntity(stadium, FloodlightBlock.Entity.class, light -> {
            float[] aim = Aim.toward(util.vector().topOf(target).subtract(stadium.getCenter()), light.yaw);
            light.yaw = aim[0];
            light.pitch = aim[1];
        });
        scene.overlay().chaseBoundingBoxOutline(PonderPalette.GREEN, target, new AABB(target), 90);
        say(scene, 95, util.vector().topOf(target), "Right-click the target to set the direction. Click the Floodlight again to cancel.");

        BlockPos console = util.grid().at(5, 1, 5);
        for (var part : ConsoleLayout.parts(console, Direction.NORTH)) {
            scene.world().setBlock(part.pos(), ConsoleLayout.state(part,
                    LightingFeature.LIGHTING_CONSOLE.get().defaultBlockState(),
                    LightingFeature.LIGHTING_MONITOR.get().defaultBlockState(), Direction.NORTH, true), false);
            if (!part.monitor()) {
                scene.world().modifyBlockEntity(part.pos(), LightingConsoleBlock.Entity.class, entity -> {
                    entity.setBlockState(entity.getLevel().getBlockState(entity.getBlockPos()));
                    entity.formed = true;
                });
            }
            scene.world().showSection(util.select().position(part.pos()), Direction.DOWN);
        }
        scene.idle(20);
        var link = PonderScenes.tuningWrench();
        scene.overlay().showControls(util.vector().topOf(console), Pointing.DOWN, 45).rightClick().withItem(link);
        say(scene, 95, util.vector().topOf(console), "Use the Tuning Wrench on a formed Lighting Console to select it.");
        scene.overlay().showControls(util.vector().topOf(stadium), Pointing.DOWN, 45).rightClick().withItem(link);
        scene.idle(10);
        scene.world().modifyBlockEntity(console, LightingConsoleBlock.Entity.class, desk -> {
            desk.formed = true;
            desk.settings.enabled = false;
            if (desk.getLevel().getBlockEntity(stadium) instanceof FloodlightBlock.Entity light) desk.bind(light, 0);
        });
        say(scene, 95, util.vector().topOf(stadium), "Use it on the Floodlight to link it to the selected group.");
        scene.world().modifyBlockEntity(console, LightingConsoleBlock.Entity.class, desk -> desk.settings.enabled = true);
        say(scene, 95, util.vector().topOf(console), "On the floodlight page, turn on Lighting output and raise both the master and group faders.");
    }

    private static void streetLights(SceneBuilder builder, SceneBuildingUtil util) {
        SceneBuilder scene = plate(builder, "street_lights", "Street Lights and the Light Meter", 7);
        BlockPos base = util.grid().at(3, 1, 3);
        BlockPos lamp = base.above(3);
        for (int y = 0; y < 3; y++) {
            BlockPos pole = base.above(y);
            scene.world().setBlock(pole, Floodlights.LIGHT_POLE.get().defaultBlockState(), false);
            scene.world().showSection(util.select().position(pole), Direction.DOWN);
            scene.idle(5);
        }
        scene.world().setBlock(lamp, Floodlights.STREET_LIGHT.get().defaultBlockState()
                .setValue(StreetLightBlock.FACING, Direction.NORTH).setValue(StreetLightBlock.LIT, true), false);
        scene.world().showSection(util.select().position(lamp), Direction.DOWN);
        say(scene, 95, util.vector().topOf(lamp), "Stack Light Poles and place a Street Light on top. It turns on automatically when it gets dark.");
        scene.overlay().showControls(util.vector().topOf(lamp), Pointing.DOWN, 45).rightClick().withItem(PonderScenes.tuningWrench());
        scene.idle(10);
        scene.world().modifyBlock(lamp, state -> state.setValue(StreetLightBlock.AUTO, false)
                .setValue(StreetLightBlock.LIT, false), false);
        say(scene, 95, util.vector().topOf(lamp), "Right-click with the Tuning Wrench to switch between automatic and redstone-only operation.");
        scene.overlay().showControls(util.vector().centerOf(base.north(2)), Pointing.DOWN, 45)
                .withItem(new ItemStack(Floodlights.LIGHT_METER.get()));
        say(scene, 95, util.vector().topOf(base.north(2).below()), "Hold the Light Meter to inspect block light and find nearby dark spots.");
    }
}
