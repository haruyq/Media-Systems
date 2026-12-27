package org.haruyq.mediasystems.playback;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;

import org.haruyq.mediasystems.platform.MsThreads;
import org.haruyq.mediasystems.stream.Streams;
import org.haruyq.mediasystems.stream.Tone;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.sounds.AudioStream;

/** One decoder per shared playback. Audio is queued ahead, pictures stay in their native format until due. */
final class AvPlayer implements NativeAudio.Backend {
    private static final long AUDIO_LEAD = 450_000;
    private static final long MAX_PIXELS = 96_000_000;
    private final MediaTaps taps = new MediaTaps(AvPlayer::now);
    private final PlaybackAudio audio = new PlaybackAudio(taps);
    @Nullable
    private final VideoFrame frame;
    private final int maxHeight;
    private final double startSeconds;
    private final ArrayDeque<AvDecoder.Picture> pictures = new ArrayDeque<>();
    private long pixels;
    private volatile NativeAudio.Status status = NativeAudio.Status.WAITING;
    private volatile double duration;
    private volatile long origin;
    private volatile long through;
    private volatile boolean released;
    private volatile long seek = -1;
    private volatile AvDecoder decoder;
    private boolean resumed;
    private boolean finishing;
    private volatile long generation;

    AvPlayer(@Nullable Streams.Video video, double startSeconds) {
        this(video != null, startSeconds, video == null ? 0 : MediaSources.height(video));
    }

    AvPlayer(boolean video, double startSeconds) {
        this(video, startSeconds, 0);
    }

    private AvPlayer(boolean video, double startSeconds, int maxHeight) {
        frame = video ? new VideoFrame(taps) : null;
        this.startSeconds = startSeconds;
        this.maxHeight = maxHeight;
    }

    private static long now() {
        return System.nanoTime() / 1000;
    }

    @Override
    public AudioStream tap(Streams.Channel channel) {
        return audio.open(channel);
    }

    @Override
    public boolean drained(AudioStream tap) {
        return PlaybackAudio.drained(tap);
    }

    @Override
    @Nullable
    public VideoFrame frame() {
        return frame;
    }

    @Override
    public void equalize(Tone tone) {
        audio.equalizer.set(tone.bands(), tone.width());
    }

    @Override
    public MediaTaps taps() {
        return taps;
    }

    @Override
    public void start(URI source, @Nullable DoubleSupplier opensAt) throws IOException {
        NativeMediaResolver.Prepared media = MediaSources.resolve(source, frame != null, maxHeight, startSeconds);
        start(opensAt == null || media.live() ? media : media.start(Math.max(0, opensAt.getAsDouble())));
    }

    void start(NativeMediaResolver.Prepared media) {
        MsThreads.startDaemon("CMS media decoder", () -> run(media));
    }

    private void run(NativeMediaResolver.Prepared media) {
        try (AvDecoder input = new AvDecoder()) {
            decoder = input;
            if (released) {
                return;
            }
            input.open(media, frame != null, false);
            boolean live = media.live() || media.duration() <= 0
                    && NativeAudio.classifyLive(false, true, input.duration / 1000, input.seekable);
            duration = live ? 0 : media.duration() > 0 ? media.duration() : input.duration / 1e6;
            boolean seekable = !live && input.seekable;
            long start = seekable ? Math.round(media.startSeconds() * 1e6) : 0;
            if (start > 0) {
                input.seek(start);
            }
            synchronized (this) {
                status = new NativeAudio.Status(true, live, seekable, false, false);
                while (!released && !resumed) {
                    wait();
                }
            }
            if (released) {
                return;
            }
            Thread presenter = input.video ? MsThreads.startDaemon("CMS video", () -> present(input)) : null;
            try {
                decode(input, start, media.bufferMillis());
            } finally {
                synchronized (this) {
                    finishing = true;
                    notifyAll();
                }
                if (presenter != null) {
                    while (presenter.isAlive()) {
                        try {
                            presenter.join();
                        } catch (InterruptedException interrupted) {
                            presenter.interrupt();
                            status = NativeAudio.Status.BROKEN;
                        }
                    }
                }
                synchronized (this) {
                    clearPictures(input);
                }
            }
            if (!released && !status.broken()) {
                status = new NativeAudio.Status(true, live, seekable, true, false);
            }
        } catch (IOException | RuntimeException | LinkageError failed) {
            status = NativeAudio.Status.BROKEN;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            status = NativeAudio.Status.BROKEN;
        } finally {
            decoder = null;
            if (released) {
                clear();
            }
        }
    }

    private void decode(AvDecoder input, long position, int bufferMillis) throws IOException, InterruptedException {
        long lead = input.audio ? AUDIO_LEAD : Math.min(AUDIO_LEAD, bufferMillis * 1000L);
        long ahead = Math.max(lead + 150_000, Math.min(700_000L, bufferMillis * 1000L));
        long previous = -1;
        while (!released && !status.broken()) {
            if (seek >= 0) {
                long target;
                synchronized (this) {
                    target = seek;
                    seek = -1;
                    clearPictures(input);
                    if (frame != null) {
                        frame.lastPicture = 0;
                    }
                    through = target;
                    origin = 0;
                }
                audio.clear();
                if (position != target || previous >= 0) {
                    input.seek(target);
                }
                position = target;
                previous = -1;
            }
            int kind = input.next();
            if (kind == 0) {
                return;
            }
            long pts = input.pts();
            AvDecoder.Picture pending = kind == 2 ? input.picture(0) : null;
            try {
                if (released || seek >= 0) {
                    continue;
                }
                long clock = now();
                if (previous < 0 || Math.abs(pts - previous) > 10_000_000 || clock - (origin + pts) > 750_000) {
                    long base = previous < 0 && Math.abs(pts - position) < 1_000_000 ? position : pts;
                    origin = clock + lead - base;
                    if (previous >= 0) {
                        synchronized (this) {
                            generation++;
                            clearPictures(input);
                        }
                        audio.clear();
                    }
                }
                previous = pts;
                long due = origin + pts;
                synchronized (this) {
                    long wait;
                    while (!released && seek < 0 && !status.broken() && (wait = due - now() - ahead) > 0) {
                        TimeUnit.MICROSECONDS.timedWait(this, wait);
                    }
                    if (released || seek >= 0 || status.broken()) {
                        continue;
                    }
                    through = Math.max(through, pts + (kind == 1 ? input.count() * 1_000_000L / Pcm.RATE : 0));
                    if (pending != null) {
                        long size = (long) pending.width() * pending.height();
                        long budget = Math.min(96, Math.max(2, MAX_PIXELS / size));
                        if (pictures.isEmpty() || (pixels + size <= MAX_PIXELS && pictures.size() < 96
                                && due - pictures.getLast().due() >= ahead / budget - 1_000)) {
                            pictures.addLast(input.picture(due));
                            pixels += size;
                            pending = null;
                            notifyAll();
                        }
                    }
                }
                if (kind == 1) {
                    audio.play(input.pcm(), input.count(), due);
                }
            } finally {
                if (pending != null) {
                    input.drop(pending);
                }
            }
        }
    }

    private void present(AvDecoder input) {
        try {
            while (!released) {
                AvDecoder.Picture picture;
                long serial;
                synchronized (this) {
                    while (!released && pictures.isEmpty() && !finishing) {
                        wait();
                    }
                    if (released || pictures.isEmpty()) {
                        return;
                    }
                    long delay = pictures.getFirst().due() - now();
                    if (delay > 0) {
                        TimeUnit.MICROSECONDS.timedWait(this, delay);
                        continue;
                    }
                    picture = removePicture();
                    while (!pictures.isEmpty() && pictures.getFirst().due() <= now()) {
                        input.drop(picture);
                        picture = removePicture();
                    }
                    serial = generation;
                }
                try {
                    var rgba = input.draw(picture, picture.width(), picture.height());
                    if (!released && seek < 0 && generation == serial) {
                        frame.put(rgba, picture.width(), picture.height());
                    }
                } finally {
                    input.drop(picture);
                }
            }
        } catch (IOException | RuntimeException | LinkageError failed) {
            status = NativeAudio.Status.BROKEN;
            input.cancel();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            status = NativeAudio.Status.BROKEN;
            input.cancel();
        }
    }

    private AvDecoder.Picture removePicture() {
        AvDecoder.Picture picture = pictures.removeFirst();
        pixels -= (long) picture.width() * picture.height();
        return picture;
    }

    private void clearPictures(AvDecoder input) {
        while (!pictures.isEmpty()) {
            input.drop(removePicture());
        }
        notifyAll();
    }

    @Override
    public void failed(URI source) {
        MediaSources.forget(source);
    }

    @Override
    public double seconds() {
        return duration;
    }

    @Override
    public boolean recentMedia(long now) {
        return !released && (recent(audio.lastSamples, now) || frame != null && recent(frame.lastPicture, now));
    }

    private static boolean recent(long at, long now) {
        return at != 0 && now - at >= 0 && now - at < 2_000_000_000L;
    }

    @Override
    public NativeAudio.Status status() {
        return status;
    }

    @Override
    public synchronized void seek(long millis) {
        if (status.seekable() && !released) {
            seek = Math.max(0, millis) * 1000;
            generation++;
            notifyAll();
        }
    }

    @Override
    public long time() {
        long base = origin;
        return base == 0 ? -1 : Math.max(0, Math.min(through, now() - base)) / 1000;
    }

    @Override
    public synchronized void resume() {
        resumed = true;
        notifyAll();
    }

    @Override
    public void release() {
        AvDecoder input;
        synchronized (this) {
            if (released) {
                return;
            }
            released = true;
            input = decoder;
            notifyAll();
        }
        if (input != null) {
            input.cancel();
        } else {
            clear();
        }
    }

    private void clear() {
        audio.clear();
        if (frame != null) {
            frame.close();
        }
    }
}
