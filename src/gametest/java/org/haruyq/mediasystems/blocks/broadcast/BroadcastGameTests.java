package org.haruyq.mediasystems.blocks.broadcast;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.haruyq.mediasystems.MediaSystems;
import org.haruyq.mediasystems.blocks.audio.AudioFeature;
import org.haruyq.mediasystems.blocks.audio.DiscReaderBlock;
import org.haruyq.mediasystems.stream.DiscUrl;
import org.haruyq.mediasystems.stream.Streams;

@GameTestHolder(MediaSystems.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BroadcastGameTests {
    private static boolean relaying(BroadcastTowerBlock.Tower tower, BlockPos sourcePos) {
        return Streams.relays().stream().anyMatch(r -> r.sound() != null
                && r.sound().profile() == tower.profile() && r.sound().source().equals(sourcePos));
    }

    private static DiscReaderBlock.Entity playingSource(GameTestHelper h, BlockPos pos) {
        var level = h.getLevel();
        level.setBlockAndUpdate(pos, AudioFeature.DISC_READER.get().defaultBlockState());
        var source = (DiscReaderBlock.Entity) level.getBlockEntity(pos);
        var disc = new ItemStack(AudioFeature.CUSTOM_DISC.get());
        disc.set(AudioFeature.URL.get(), new DiscUrl(UUID.randomUUID(), UUID.randomUUID()).toString());
        source.insert(disc, null);
        return source;
    }

    @GameTest(batch = "launcher", template = "empty")
    public static void soundPassesAroundAMastAndAContinuousWallStillMufflesIt(GameTestHelper h) {
        var level = h.getLevel();
        var foot = h.absolutePos(new BlockPos(1, 2, 1));
        var mast = foot.above();
        var head = foot.above(2);
        level.setBlockAndUpdate(foot, BroadcastFeature.MAST.get().defaultBlockState());
        level.setBlockAndUpdate(mast, BroadcastFeature.MAST.get().defaultBlockState());
        level.setBlockAndUpdate(head, BroadcastFeature.ARRAY.get().defaultBlockState());
        var listener = h.makeMockPlayer(GameType.SURVIVAL);
        var ear = foot.below().getCenter();
        var mouth = MovingBroadcastPackets.Frame.mouth(head);
        h.assertTrue(!BroadcastOcclusion.obstructed(listener, ear, mouth), "The mast leaves clear paths around the pole");
        level.setBlockAndUpdate(mast.east(), Blocks.STONE.defaultBlockState());
        h.assertTrue(!BroadcastOcclusion.obstructed(listener, ear, mouth), "The other side can still carry sound");
        level.setBlockAndUpdate(mast.west(), Blocks.STONE.defaultBlockState());
        h.assertTrue(BroadcastOcclusion.obstructed(listener, ear, mouth), "A barrier covering both sides muffles the sound");
        h.succeed();
    }

    @GameTest(batch = "launcher", template = "empty", timeoutTicks = 90)
    public static void broadcastHeadRelaysWithoutPowerBaseOrMast(GameTestHelper h) {
        var level = h.getLevel();
        var headPos = h.absolutePos(new BlockPos(1, 2, 1));
        var sourcePos = headPos.east();
        level.setBlockAndUpdate(headPos, BroadcastFeature.HORN.get().defaultBlockState());
        var tower = (BroadcastTowerBlock.Tower) level.getBlockEntity(headPos);
        var source = playingSource(h, sourcePos);
        tower.configure(level, sourcePos, 1, Streams.Channel.MIX);
        h.runAfterDelay(5, () -> {
            tower.relay(level);
            h.assertTrue(relaying(tower, sourcePos), "A linked broadcast head relays immediately without a power base");
            tower.configure(level, sourcePos, 0, Streams.Channel.MIX);
            h.assertTrue(!relaying(tower, sourcePos) && source.nowPlaying() != null,
                    "Muting silences the head while its linked source keeps playing");
            tower.configure(level, sourcePos, 1, Streams.Channel.MIX);
            h.assertTrue(relaying(tower, sourcePos), "Raising volume resumes the broadcast");
            tower.configure(level, null, 1, Streams.Channel.MIX);
            h.assertTrue(!relaying(tower, sourcePos) && source.nowPlaying() != null,
                    "Unlinking silences the head while its linked source keeps playing");
            h.succeed();
        });
    }

    @GameTest(batch = "launcher", template = "empty")
    public static void aMastUsedOnATowerGoesOnTopAndKeepsTheHeadLink(GameTestHelper h) {
        var level = h.getLevel();
        var foot = h.absolutePos(new BlockPos(1, 2, 1));
        var sourcePos = foot.east();
        level.setBlockAndUpdate(foot, BroadcastFeature.MAST.get().defaultBlockState());
        playingSource(h, sourcePos);

        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var footHit = new BlockHitResult(foot.getCenter(), Direction.NORTH, foot, false);

        // 1. Right-clicking a mast with another mast stacks it on top.
        var masts = new ItemStack(BroadcastFeature.MAST_ITEM.get(), 5);
        player.setItemInHand(InteractionHand.MAIN_HAND, masts);
        var stacked = level.getBlockState(foot).useItemOn(masts, level, player, InteractionHand.MAIN_HAND, footHit);
        h.assertTrue(stacked.consumesAction() && level.getBlockState(foot.above()).is(BroadcastFeature.MAST.get())
                && masts.getCount() == 4, "A mast used on an unfinished tower goes on its top");

        // 2. Right-clicking any mast with a broadcast head places the head on top.
        var horn = new ItemStack(BroadcastFeature.HORN_ITEM.get(), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, horn);
        var topped = level.getBlockState(foot).useItemOn(horn, level, player, InteractionHand.MAIN_HAND, footHit);
        h.assertTrue(topped.consumesAction() && level.getBlockState(foot.above(2)).is(BroadcastFeature.HORN.get())
                && horn.isEmpty(), "A broadcast head used on a mast goes on top of the column");

        // Link the head and verify it broadcasts.
        var tower = (BroadcastTowerBlock.Tower) level.getBlockEntity(foot.above(2));
        tower.configure(level, sourcePos, 0.75f, Streams.Channel.LEFT);
        h.assertTrue(relaying(tower, sourcePos), "The linked head relays before extension");

        // 3. Using a mast on the bottom mast lifts the head up one block and preserves its link, volume, and channel.
        player.setItemInHand(InteractionHand.MAIN_HAND, masts);
        var extended = level.getBlockState(foot).useItemOn(masts, level, player, InteractionHand.MAIN_HAND, footHit);
        var moved = (BroadcastTowerBlock.Tower) level.getBlockEntity(foot.above(3));
        h.assertTrue(extended.consumesAction()
                && level.getBlockState(foot.above(2)).is(BroadcastFeature.MAST.get())
                && level.getBlockState(foot.above(3)).is(BroadcastFeature.HORN.get())
                && masts.getCount() == 3
                && moved != null
                && moved.source().filter(sourcePos::equals).isPresent()
                && Math.abs(moved.volume() - 0.75f) < 1e-4f
                && moved.channel() == Streams.Channel.LEFT
                && relaying(moved, sourcePos),
                "A mast used on a finished tower goes under its head and preserves its link and relay");

        // 4. Using a mast directly on the head itself also lifts the head up one block.
        var headPos = foot.above(3);
        var headHit = new BlockHitResult(headPos.getCenter(), Direction.NORTH, headPos, false);
        var extendedFromHead = level.getBlockState(headPos).useItemOn(masts, level, player, InteractionHand.MAIN_HAND, headHit);
        var liftedAgain = (BroadcastTowerBlock.Tower) level.getBlockEntity(foot.above(4));
        h.assertTrue(extendedFromHead.consumesAction()
                && level.getBlockState(foot.above(3)).is(BroadcastFeature.MAST.get())
                && level.getBlockState(foot.above(4)).is(BroadcastFeature.HORN.get())
                && masts.getCount() == 2
                && liftedAgain != null
                && liftedAgain.source().filter(sourcePos::equals).isPresent()
                && Math.abs(liftedAgain.volume() - 0.75f) < 1e-4f
                && liftedAgain.channel() == Streams.Channel.LEFT
                && relaying(liftedAgain, sourcePos),
                "A mast used directly on the head also lifts it and preserves its link");

        // 5. Using another head on a finished tower passes without overwriting the existing head.
        var digitalHorn = new ItemStack(BroadcastFeature.DIGITAL_HORN_ITEM.get(), 1);
        player.setItemInHand(InteractionHand.MAIN_HAND, digitalHorn);
        var headOnFinished = level.getBlockState(foot).useItemOn(digitalHorn, level, player, InteractionHand.MAIN_HAND, footHit);
        h.assertTrue(headOnFinished == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
                && level.getBlockState(foot.above(4)).is(BroadcastFeature.HORN.get())
                && digitalHorn.getCount() == 1,
                "A head item does not overwrite an existing head on a finished tower");

        // 6. An obstruction above the head blocks extension without consuming a mast.
        player.setItemInHand(InteractionHand.MAIN_HAND, masts);
        level.setBlockAndUpdate(foot.above(5), Blocks.STONE.defaultBlockState());
        var blocked = level.getBlockState(foot).useItemOn(masts, level, player, InteractionHand.MAIN_HAND, footHit);
        h.assertTrue(blocked == ItemInteractionResult.FAIL
                && level.getBlockState(foot.above(4)).is(BroadcastFeature.HORN.get())
                && masts.getCount() == 2,
                "An obstructed top blocks extending the tower");

        // 7. Sneaking passes so players can place blocks normally against the mast.
        level.setBlockAndUpdate(foot.above(5), Blocks.AIR.defaultBlockState());
        player.setShiftKeyDown(true);
        var sneaking = level.getBlockState(foot).useItemOn(masts, level, player, InteractionHand.MAIN_HAND, footHit);
        h.assertTrue(sneaking == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
                && level.getBlockState(foot.above(4)).is(BroadcastFeature.HORN.get())
                && masts.getCount() == 2,
                "Sneaking bypasses automatic tower extension");

        h.succeed();
    }
}
