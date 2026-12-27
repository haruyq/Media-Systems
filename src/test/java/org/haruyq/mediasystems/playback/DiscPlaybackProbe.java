package org.haruyq.mediasystems.playback;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.haruyq.mediasystems.stream.Streams;

import net.minecraft.client.sounds.AudioStream;

public final class DiscPlaybackProbe {
    private static final class Output implements MediaTap {
        final AvPlayer player;
        final VideoFrame frame;
        final AudioStream audio;
        volatile long samples, gap, end;
        int height;

        Output(AvPlayer player) throws Exception {
            this.player = player;
            frame = player.frame();
            assertNotNull(frame);
            audio = player.tap(Streams.Channel.LEFT);
            player.taps().keyed(this, () -> this);
        }

        @Override
        public void sound(byte[] pcm, int count, int channels, long pts) {
            if (end > 0) {
                gap = Math.max(gap, pts - end);
            }
            end = pts + count * 1_000_000L / Pcm.RATE;
            samples += count;
        }

        @Override
        public void clear() {
            end = 0;
        }

        void read() {
            player.taps().keyed(this, () -> this);
            var picture = frame.beginRead();
            if (picture != null) {
                try {
                    height = picture.height();
                    assertTrue(picture.pixels().size() >= (long) picture.width() * height * 4);
                } finally {
                    frame.endRead();
                }
            }
        }
    }

    public static void play(URI... uris) throws Exception {
        AvPlayer[] players = new AvPlayer[uris.length];
        Output[] outputs = new Output[uris.length];
        StringBuilder trace = new StringBuilder();
        try {
            for (int i = 0; i < uris.length; i++) {
                AvPlayer player = players[i] = new AvPlayer(true, 0);
                outputs[i] = new Output(player);
                player.start(new NativeMediaResolver.Prepared(uris[i], false));
            }
            long deadline = System.nanoTime() + 30_000_000_000L;
            for (AvPlayer player : players) {
                while (!player.status().ready() && System.nanoTime() < deadline) {
                    assertFalse(player.status().broken());
                    Thread.sleep(50);
                }
                assertTrue(player.status().ready());
                assertTrue(player.status().seekable());
                player.seek(8000);
            }
            for (AvPlayer player : players) {
                player.resume();
            }
            long started = System.nanoTime(), next = started;
            while (System.nanoTime() - started < 18_000_000_000L) {
                for (Output output : outputs) {
                    output.read();
                }
                if (System.nanoTime() >= next) {
                    trace.append((System.nanoTime() - started) / 1_000_000);
                    for (int i = 0; i < players.length; i++) {
                        trace.append(" | ").append(players[i].time())
                                .append(" ms, ").append(outputs[i].height).append("p, gap ")
                                .append(outputs[i].gap).append(" us, samples ").append(outputs[i].samples);
                    }
                    trace.append('\n');
                    next += 1_000_000_000L;
                }
                Thread.sleep(25);
            }
            long host = players[0].time();
            long viewer = players[1].time();
            trace.append("Final host/viewer ms: ").append(host).append('/').append(viewer).append('\n');
            assertTrue(host >= 20000 && viewer >= 20000, trace.toString());
            assertTrue(Math.abs(host - viewer) < 700, trace.toString());
            for (Output output : outputs) {
                assertTrue(output.height > 0 && output.height <= 512, trace.toString());
                assertTrue(output.samples > Pcm.RATE, trace.toString());
                assertTrue(output.gap < 100_000, trace.toString());
            }
        } finally {
            Files.writeString(Path.of("build", "disc-av-result.txt"), trace);
            for (Output output : outputs) {
                if (output != null) {
                    output.audio.close();
                }
            }
            for (AvPlayer player : players) {
                if (player != null) {
                    player.release();
                }
            }
        }
    }
}
