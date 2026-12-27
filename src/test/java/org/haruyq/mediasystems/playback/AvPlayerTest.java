package org.haruyq.mediasystems.playback;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntUnaryOperator;

import javax.imageio.ImageIO;

import org.haruyq.mediasystems.stream.Streams;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfEnvironmentVariable(named = "CMS_NATIVE_TEST", matches = "1")
class AvPlayerTest {
    @TempDir
    Path directory;

    private NativeMediaResolver.Prepared clip() throws IOException {
        int size = 44100 * 2;
        var data = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46464952).putInt(36 + size).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        data.putShort((short) 1).putShort((short) 1).putInt(44100).putInt(88200).putShort((short) 2).putShort((short) 16);
        data.putInt(0x61746164).putInt(size);
        while (data.hasRemaining()) {
            data.putShort((short) 1000);
        }
        Path file = Files.write(directory.resolve("音声.clip"), data.array());
        return new NativeMediaResolver.Prepared(file.toUri(), false);
    }

    @Test
    void resamplesAClipAndDrainsTheTail() throws Exception {
        var count = new AtomicInteger();
        CachedDecoder.decode(clip(), new CachedDecoder.Span(2000), new MediaTap() {
            @Override
            public void sound(byte[] pcm, int frames, int channels, long pts) {
                assertEquals(2, channels);
                assertEquals(frames * 4, pcm.length);
                assertEquals(count.getAndAdd(frames) * 1_000_000L / Pcm.RATE, pts, 25);
            }

            @Override
            public void clear() {
            }
        }, () -> false);
        assertEquals(Pcm.RATE, count.get());
    }

    @Test
    void analyzesSeparatePicturesAndAudioOnTheSameTimeline() throws Exception {
        var image = new BufferedImage(128, 72, BufferedImage.TYPE_INT_RGB);
        var pixels = new int[128 * 72];
        java.util.Arrays.fill(pixels, 0xe02020);
        image.setRGB(0, 0, 128, 72, pixels, 0, 128);
        var jpeg = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "jpeg", jpeg));
        Path video = directory.resolve("pictures.mjpeg");
        try (var output = Files.newOutputStream(video)) {
            for (int i = 0; i < 25; i++) {
                jpeg.writeTo(output);
            }
        }
        var media = new NativeMediaResolver.Prepared(video.toUri(), false).audio(clip().uri());
        var pictures = new AtomicInteger();
        var samples = new AtomicInteger();
        CachedDecoder.decode(media, new CachedDecoder.Span(1000), new MediaTap() {
            @Override
            public void sound(byte[] pcm, int count, int channels, long pts) {
                samples.addAndGet(count);
            }

            @Override
            public void picture(int width, int height, IntUnaryOperator pixel, long pts) {
                assertEquals(96, width);
                assertEquals(54, height);
                assertTrue((pixel.applyAsInt(0) >> 16) > 200);
                assertEquals(pictures.getAndIncrement(), pts / 100_000);
            }

            @Override
            public void clear() {
            }
        }, () -> false);
        assertEquals(10, pictures.get());
        assertEquals(Pcm.RATE, samples.get());
    }

    @Test
    void waitsForResumeAndSeeksBeforeDeliveringAudio() throws Exception {
        AvPlayer player = new AvPlayer(false, 0);
        CountDownLatch played = new CountDownLatch(1);
        AtomicInteger samples = new AtomicInteger();
        try (var stream = player.tap(Streams.Channel.LEFT)) {
            player.taps().keyed(this, () -> new MediaTap() {
                @Override
                public void sound(byte[] pcm, int count, int channels, long pts) {
                    samples.addAndGet(count);
                    played.countDown();
                }

                @Override
                public void clear() {
                }
            });
            player.start(clip());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!player.status().ready() && System.nanoTime() < deadline) {
                assertFalse(player.status().broken());
                Thread.sleep(10);
            }
            assertTrue(player.status().seekable());
            assertFalse(player.status().live());
            assertEquals(1, player.seconds(), 0.001);
            assertEquals(0, samples.get());
            player.seek(500);
            player.resume();
            assertTrue(played.await(2, TimeUnit.SECONDS));
            while (!player.status().ended() && System.nanoTime() < deadline) {
                assertFalse(player.status().broken());
                Thread.sleep(10);
            }
            assertTrue(player.status().ended());
            assertEquals(Pcm.RATE / 2, samples.get(), 2);
        } finally {
            player.release();
            player.release();
        }
    }
}
