package org.haruyq.mediasystems.disc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.haruyq.mediasystems.client.NativeLibraries;
import org.haruyq.mediasystems.playback.MediaTap;
import org.haruyq.mediasystems.playback.Pcm;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

/** Synchronous calls on the reader or capture thread. No pointers or callbacks outlive the call. */
public final class LibAv {
    private static final int PROBE = 0, ENCODE = 1, SCAN = 2, CHECK_ENCODER = 3;
    private static final DiscSource.Quality UNUSED = new DiscSource.Quality(0, 0, 0);

    private LibAv() {
    }

    private interface Output extends Callback {
        int write(int kind, Pointer data, int bytes);
    }

    private interface Media extends Library {
        int cms_disc(int operation, String root, int title, byte[] data, int length, String encoder, int height,
                     int fps, int kbps, int audio, int subtitle, int start, double seconds, int preroll, int trim,
                     int threads, Output send, byte[] error, int size);

        void cms_eject(String device);

        int cms_screen(String filters, int width, int height, Output send, byte[] error, int size);
    }

    private static Media library() throws IOException {
        return NativeLibraries.load("ffmpeg", "cms-media", Media.class);
    }

    static void eject(String device) throws IOException {
        library().cms_eject(device);
    }

    public static void screen(String filters, int width, int height, BooleanSupplier active, Consumer<Pointer> frame)
            throws IOException {
        byte[] error = new byte[1024];
        int status = library().cms_screen(filters, width, height, (kind, data, size) -> {
            if (!active.getAsBoolean()) return 0;
            if (kind == 1) frame.accept(data);
            return 1;
        }, error, error.length);
        if (status < 0) throw new IOException(Native.toString(error, StandardCharsets.UTF_8));
    }

    @FunctionalInterface
    interface Sink {
        void accept(int kind, byte[] bytes) throws IOException, InterruptedException;
    }

    private static void run(int operation, DiscSource disc, byte[] input, DiscSource.Quality quality, String encoder,
                            int subtitle, int start, double seconds, int preroll, int trim, int threads,
                            BooleanSupplier cancelled, Sink sink) throws IOException {
        byte[] error = new byte[1024];
        IOException[] failure = {null};
        Output send = (kind, data, size) -> {
            if (failure[0] != null || cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) return 0;
            try {
                if (kind != 0) sink.accept(kind, data.getByteArray(0, size));
                return 1;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure[0] = new IOException("Disc reading cancelled", interrupted);
            } catch (IOException | RuntimeException failed) {
                failure[0] = new IOException("Could not consume disc output", failed);
            }
            return 0;
        };
        int status = library().cms_disc(operation, disc.root().toString(), disc.title(), input.length == 0 ? null : input,
                input.length, encoder, quality.height(), quality.fps(), quality.kbps(), disc.tracks().audio(), subtitle,
                start, seconds, preroll, trim, threads, send, error, error.length);
        if (failure[0] != null) throw failure[0];
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new IOException("Disc reading cancelled");
        if (status < 0) {
            String message = Native.toString(error, StandardCharsets.UTF_8);
            if (encoder.startsWith("h264_") && message.contains(encoder)) throw new DiscSource.EncoderFailed(message);
            throw new IOException(message);
        }
    }

    static void checkEncoder(DiscSource disc, String encoder) throws IOException {
        run(CHECK_ENCODER, disc, new byte[0], new DiscSource.Quality(1080, 60, 8000), encoder, -1, 0, 0, 0,
                -1, 4, () -> false, (kind, bytes) -> { });
    }

    static byte[] probe(DiscSource disc) throws IOException {
        return collect(PROBE, disc, disc.stdin(), UNUSED, "", -1, 0, 0, 0, -1);
    }

    static byte[] encode(DiscSource disc, byte[] data, DiscSource.Quality quality, String encoder, int subtitle,
                         int segment, double seconds, int preroll, int trim) throws IOException {
        return collect(ENCODE, disc, data, quality, encoder, subtitle, segment * DiscSource.SEGMENT_SECONDS,
                seconds, preroll, trim);
    }

    private static byte[] collect(int operation, DiscSource disc, byte[] data, DiscSource.Quality quality, String encoder,
                                  int subtitle, int start, double seconds, int preroll, int trim) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(operation == PROBE ? 60 : 30);
        int limit = operation == PROBE ? 256 * 1024 : DiscSource.MAX_SEGMENT_BYTES;
        run(operation, disc, data, quality, encoder, subtitle, start, seconds, preroll, trim, 4,
                () -> System.nanoTime() >= until, (kind, bytes) -> {
                    if (out.size() + bytes.length > limit) throw new IOException("Disc reader exceeded its output limit");
                    out.writeBytes(bytes);
                });
        if (out.size() == 0) throw new IOException("No disc data");
        return out.toByteArray();
    }

    static void continuous(DiscSource disc, int first, DiscSource.Quality quality, String encoder, Sink sink)
            throws IOException {
        int start = first * DiscSource.SEGMENT_SECONDS;
        run(ENCODE, disc, new byte[0], quality, encoder, disc.tracks().subtitle(), start, disc.duration() - start,
                0, -1, 4, () -> false, sink);
    }

    static void scan(DiscSource disc, MediaTap tap, int threads, CompletableFuture<Void> result) throws IOException {
        run(SCAN, disc, disc.stdin(), UNUSED, "", -1, 0, disc.duration(), 0, -1, threads, result::isDone, new Sink() {
            private long samples, frame;

            @Override
            public void accept(int kind, byte[] bytes) {
                if (kind == 2) {
                    tap.sound(bytes, bytes.length / 4, 2, samples * 1_000_000 / Pcm.RATE);
                    samples += bytes.length / 4;
                } else if (kind == 3) {
                    tap.picture(DiscScan.WIDTH, DiscScan.HEIGHT, index -> (bytes[index * 3] & 255) << 16
                            | (bytes[index * 3 + 1] & 255) << 8 | bytes[index * 3 + 2] & 255,
                            frame++ * 1_000_000 / DiscScan.FPS);
                }
            }
        });
    }
}
