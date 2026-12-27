package org.haruyq.mediasystems.screen;

import org.haruyq.mediasystems.platform.MsMath;
import org.haruyq.mediasystems.platform.MsThreads;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

import org.haruyq.mediasystems.client.NativeLibraries;
import org.jetbrains.annotations.Nullable;

import com.mojang.logging.LogUtils;
import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

/**
 * A screen share's sound: cms-screen-audio (tools/screen-audio) takes each source — an app's (its process tree),
 * the whole PC's excluding this game, or a microphone — as 16-bit 48 kHz stereo, and mixes them into 10 ms chunks.
 */
final class ScreenSound implements AutoCloseable {
    /** 10 ms of 48 kHz stereo, 16-bit. */
    static final int CHUNK = 480 * 4;
    /** Chunks a source may get ahead of the mix before its oldest go: its clock and ours drift apart. */
    private static final int MAX_QUEUED = 6;

    /** A microphone or other capture device, as the OS lists it. */
    record Device(String id, String name) {
    }

    private volatile boolean stopped;
    private final List<ArrayDeque<byte[]>> queues = new ArrayList<>();
    /** How loud the mix goes out, in percent: 100 as heard, up to 200. */
    private final IntSupplier volume;
    private final ScheduledExecutorService mixer = Executors.newSingleThreadScheduledExecutor(
            MsThreads.daemonFactory("CMS screen sound"));
    /** The loudest sample of the last chunk, 0..1, for the preview's meter. */
    volatile float level;

    private interface Output extends Callback {
        int write(Pointer data, int bytes);
    }

    private interface Capture extends Library {
        int cms_audio(String mode, String target, Output out, byte[] error, int size);
    }

    private static Capture library() throws IOException {
        return NativeLibraries.load("audio", "cms-screen-audio", Capture.class);
    }

    ScreenSound(List<List<String>> sources, IntSupplier volume, Consumer<byte[]> out) throws IOException {
        this.volume = volume;
        Capture capture = library();
        for (List<String> source : sources) {
            ArrayDeque<byte[]> queue = new ArrayDeque<>();
            queues.add(queue);
            MsThreads.startDaemon("CMS screen sound source", () -> read(capture, source, queue));
        }
        mixer.scheduleAtFixedRate(() -> out.accept(mix()), 10, 10, TimeUnit.MILLISECONDS);
    }

    private void read(Capture capture, List<String> source, ArrayDeque<byte[]> queue) {
        byte[] error = new byte[512];
        int result = capture.cms_audio(source.get(0), source.get(1), new Output() {
            private byte[] chunk = new byte[CHUNK];
            private int used;

            @Override
            public int write(Pointer data, int bytes) {
                for (int offset = 0; offset < bytes && !stopped;) {
                    int n = Math.min(bytes - offset, CHUNK - used);
                    data.read(offset, chunk, used, n);
                    offset += n;
                    used += n;
                    if (used == CHUNK) {
                        synchronized (queue) {
                            queue.addLast(chunk);
                            while (queue.size() > MAX_QUEUED) queue.removeFirst();
                        }
                        used = 0;
                        chunk = new byte[CHUNK];
                    }
                }
                return stopped ? 0 : 1;
            }
        }, error, error.length);
        if (result < 0 && !stopped) {
            LogUtils.getLogger().warn("Screen share sound source stopped: {}", Native.toString(error, StandardCharsets.UTF_8));
        }
    }

    private byte[] mix() {
        int[] sum = new int[CHUNK / 2];
        for (ArrayDeque<byte[]> queue : queues) {
            byte[] chunk;
            synchronized (queue) {
                chunk = queue.pollFirst();
            }
            if (chunk != null) {
                for (int i = 0; i < sum.length; i++) {
                    sum[i] += (short) (chunk[i * 2] & 0xff | chunk[i * 2 + 1] << 8);
                }
            }
        }
        byte[] out = new byte[CHUNK];
        int peak = 0;
        int gain = volume.getAsInt();
        for (int i = 0; i < sum.length; i++) {
            int sample = MsMath.clamp(sum[i] * gain / 100, Short.MIN_VALUE, Short.MAX_VALUE);
            peak = Math.max(peak, Math.abs(sample));
            out[i * 2] = (byte) sample;
            out[i * 2 + 1] = (byte) (sample >> 8);
        }
        level = peak / 32768f;
        return out;
    }

    @Override
    public void close() {
        stopped = true;
        mixer.shutdownNow();
    }

    static List<Device> devices() throws IOException {
        List<Device> devices = new ArrayList<>();
        byte[] error = new byte[512];
        int result = library().cms_audio("list", "", (data, bytes) -> {
            String line = new String(data.getByteArray(0, bytes), StandardCharsets.UTF_8).stripTrailing();
            int tab = line.indexOf('\t');
            if (tab > 0) devices.add(new Device(line.substring(0, tab), line.substring(tab + 1)));
            return 1;
        }, error, error.length);
        if (result < 0) throw new IOException(Native.toString(error, StandardCharsets.UTF_8));
        return devices;
    }

    static int windowPid(long windowId) throws IOException {
        byte[] error = new byte[512];
        return Math.max(0, library().cms_audio("window-pid", Long.toUnsignedString(windowId), (data, bytes) -> 1,
                error, error.length));
    }

    @Nullable
    static String platform(String osName, String osArch) {
        return NativeLibraries.platform(osName, osArch);
    }

    static boolean supported() {
        return platform(System.getProperty("os.name", ""), System.getProperty("os.arch", "")) != null;
    }
}
