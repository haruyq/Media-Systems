package org.haruyq.mediasystems.playback;

import org.haruyq.mediasystems.platform.MsThreads;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.haruyq.mediasystems.client.ClientConfig;

import org.jetbrains.annotations.Nullable;

import com.sun.jna.Pointer;

/**
 * A track kept on this computer (see VideoCache), decoded ahead as fast as it can, its sound and pictures
 * offered to a tap with their own times: so what follows it (the stage lights) can know it from its first frame,
 * rather than as it plays.
 */
public final class CachedDecoder {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2), MsThreads.daemonFactory("CMS cached decoder"));
    /** Pictures offered (see MediaTap#picture): small and few, which is all a tap of their colours needs. */
    private static final int WIDTH = 96;
    private static final int HEIGHT = 54;
    /** Pictures it offers a second: each stands till the next. */
    public static final int FPS = 10;

    private CachedDecoder() {
    }

    /**
     * Decodes the copy of {@code track} kept here for a disc playing at most {@code discHeight} lines tall through at
     * most its first {@code maxMillis}, offering {@code tap} its stereo sound and its pictures; the result is then
     * {@code done}'s. Null if no copy is kept, or it is live or longer than {@code maxMillis}. Cancelling the result
     * stops the decoding.
     */
    @Nullable
    public static <T> CompletableFuture<T> decode(String track, int discHeight, long maxMillis, MediaTap tap,
                                                  Supplier<T> done) {
        NativeMediaResolver.Prepared cached = VideoCache.get().lookup(URI.create(track), ClientConfig.maxHeight(discHeight));
        if (cached == null || cached.live() || cached.duration() > maxMillis / 1000.0) {
            return null;
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            validate(cached);
            WORKER.execute(() -> {
                try {
                    decode(cached, new Span(maxMillis), tap, result::isCancelled);
                    result.complete(done.get());
                } catch (Throwable failed) {
                    result.completeExceptionally(failed);
                }
            });
        } catch (RuntimeException failed) {
            result.completeExceptionally(failed);
        }
        return result;
    }

    static void validate(NativeMediaResolver.Prepared prepared) {
        local(prepared.uri());
        if (prepared.live()) {
            throw new IllegalArgumentException("Live media cannot be decoded ahead");
        }
        if (prepared.audio() != null) {
            local(prepared.audio());
        }
    }

    private static void local(URI uri) {
        if (!"file".equalsIgnoreCase(uri.getScheme()) || uri.getAuthority() != null
                || !Files.isRegularFile(Path.of(uri))) {
            throw new IllegalArgumentException("Decoding ahead requires an existing local cache file");
        }
    }

    static void decode(NativeMediaResolver.Prepared prepared, Span span, MediaTap tap,
                       BooleanSupplier cancelled) throws IOException {
        check(cancelled);
        try (AvDecoder input = new AvDecoder()) {
            input.open(prepared, true, true);
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(15);
            long next = 0;
            int kind;
            while ((kind = input.next()) != 0) {
                long pts = input.pts();
                AvDecoder.Picture picture = kind == 2 ? input.picture(pts) : null;
                try {
                    check(cancelled);
                    if (System.nanoTime() > deadline) {
                        throw new IOException("Cached decode timed out");
                    }
                    if (span.beyond(pts)) {
                        break;
                    }
                    if (picture == null) {
                        tap.sound(input.pcm(), input.count(), 2, pts);
                    } else if (pts >= next) {
                        Pointer data = input.draw(picture, WIDTH, HEIGHT);
                        tap.picture(WIDTH, HEIGHT, index -> {
                            long at = (long) index * 4;
                            return (data.getByte(at) & 255) << 16 | (data.getByte(at + 1) & 255) << 8
                                    | data.getByte(at + 2) & 255;
                        }, pts);
                        next = (pts / (1_000_000 / FPS) + 1) * (1_000_000 / FPS);
                    }
                } finally {
                    if (picture != null) {
                        input.drop(picture);
                    }
                }
            }
        }
        check(cancelled);
    }

    private static void check(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
            throw new CancellationException("Cached decode cancelled");
        }
    }

    /** How far into its media a decode goes: through {@code maxMillis} from its first timestamp. */
    static final class Span {
        private final long maxMicros;
        private long origin = Long.MAX_VALUE;

        Span(long maxMillis) {
            maxMicros = maxMillis * 1000;
        }

        /** Whether {@code pts} (µs) is past it. */
        synchronized boolean beyond(long pts) {
            origin = Math.min(origin, pts);
            return pts - origin >= maxMicros;
        }
    }
}
