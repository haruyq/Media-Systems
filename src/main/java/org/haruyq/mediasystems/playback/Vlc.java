package org.haruyq.mediasystems.playback;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.jetbrains.annotations.Nullable;

import com.mojang.logging.LogUtils;
import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

/** The locally installed libvlc 3, bound with JNA. */
final class Vlc {
    /** The VLC options every player shares; each media adds its own (see NativeMediaResolver.Prepared). */
    private static final String[] ARGS = {
            "--quiet", "--no-video-title-show", "--no-snapshot-preview", "--no-osd", "--no-stats",
            "--no-metadata-network-access", "--http-reconnect"};
    /** Set once VLC is loaded; read {@link #missing} first. */
    @Nullable
    static volatile Lib LIB;
    @Nullable
    static volatile Pointer INSTANCE;
    @Nullable
    private static volatile String missing;

    static {
        tryLoad();
    }

    private Vlc() {
    }

    /** A VLC instance of its own, with every player's options and {@code extra}; null without VLC, or if it won't start. */
    @Nullable
    static Pointer instance(String... extra) {
        String[] args = java.util.stream.Stream.concat(java.util.Arrays.stream(ARGS), java.util.Arrays.stream(extra))
                .toArray(String[]::new);
        return LIB == null ? null : LIB.libvlc_new(args.length, args);
    }

    static void preload() {
    }

    @Nullable
    static String missing() {
        return missing;
    }

    private static void tryLoad() {
        try {
            Lib lib = load();
            // The computer's own VLC may be VLC 4, whose calls differ from these.
            String version = lib.libvlc_get_version();
            if (version == null || !version.startsWith("3.")) {
                LogUtils.getLogger().warn("VLC {} is installed, not VLC 3", version);
                missing = "CMS needs VLC 3, not VLC " + version + " (videolan.org)";
                return;
            }
            Pointer instance = lib.libvlc_new(ARGS.length, ARGS);
            if (instance == null) {
                missing = "VLC could not start";
                return;
            }
            LIB = lib;
            INSTANCE = instance;
            missing = null;
            LogUtils.getLogger().info("VLC is ready");
        } catch (RuntimeException | LinkageError e) {
            LogUtils.getLogger().warn("VLC could not be loaded; discs and displays can't play media", e);
            missing = "Install VLC 3 (videolan.org) and restart Minecraft to play media";
        }
    }

    private static Lib load() {
        Map<String, Object> options = Map.of(Library.OPTION_STRING_ENCODING, StandardCharsets.UTF_8.name());
        if (Platform.isWindows()) {
            String root = System.getenv("ProgramFiles");
            Path dir = Path.of(root == null ? "C:\\Program Files" : root, "VideoLAN", "VLC");
            // libvlc.dll needs libvlccore.dll; VLC finds its plugins next to it.
            NativeLibrary.getInstance(dir.resolve("libvlccore.dll").toString());
            return Native.load(dir.resolve("libvlc.dll").toString(), Lib.class, options);
        }
        if (Platform.isMac()) {
            Path existing = existingMacVlc();
            if (existing != null) {
                return loadMacFrom(existing.resolve("lib"), existing.resolve("plugins"), options);
            }
        }
        return Native.load("vlc", Lib.class, options);
    }

    @Nullable
    private static Path existingMacVlc() {
        String home = System.getProperty("user.home", "");
        for (Path base : java.util.List.of(Path.of("/Applications/VLC.app/Contents/MacOS"),
                Path.of(home, "Applications/VLC.app/Contents/MacOS"))) {
            if (Files.isRegularFile(base.resolve("lib/libvlc.dylib"))
                    && Files.isDirectory(base.resolve("plugins"))) {
                return base;
            }
        }
        return null;
    }

    private static Lib loadMacFrom(Path libDir, Path pluginsDir, Map<String, Object> options) {
        if (Files.isDirectory(pluginsDir)) {
            Native.load("c", LibC.class).setenv("VLC_PLUGIN_PATH", pluginsDir.toAbsolutePath().toString(), 1);
        }
        NativeLibrary.getInstance(libDir.resolve("libvlccore.dylib").toAbsolutePath().toString());
        return Native.load(libDir.resolve("libvlc.dylib").toAbsolutePath().toString(), Lib.class, options);
    }

    private interface LibC extends Library {
        int setenv(String name, String value, int overwrite);
    }

    /** The libvlc 3 calls CMS uses (libvlc.h, libvlc_media.h, libvlc_media_player.h). */
    interface Lib extends Library {
        /** libvlc_state_t */
        int PLAYING = 3, PAUSED = 4, STOPPED = 5, ENDED = 6, ERROR = 7;

        /** "3.0.24 Vetinari" and the like. */
        String libvlc_get_version();

        Pointer libvlc_new(int argc, String[] argv);

        /** Microseconds, on the clock VLC stamps audio with. */
        long libvlc_clock();

        Pointer libvlc_media_new_location(Pointer instance, String mrl);

        void libvlc_media_add_option(Pointer media, String option);

        void libvlc_media_release(Pointer media);

        Pointer libvlc_media_player_new_from_media(Pointer media);

        void libvlc_media_player_release(Pointer player);

        int libvlc_media_player_play(Pointer player);

        void libvlc_media_player_set_pause(Pointer player, int pause);

        void libvlc_media_player_stop(Pointer player);

        int libvlc_media_player_get_state(Pointer player);

        long libvlc_media_player_get_length(Pointer player);

        void libvlc_media_player_set_time(Pointer player, long millis);

        long libvlc_media_player_get_time(Pointer player);

        int libvlc_media_player_is_seekable(Pointer player);

        int libvlc_media_player_can_pause(Pointer player);

        void libvlc_audio_set_callbacks(Pointer player, AudioPlay play, @Nullable AudioPts pause,
                                        @Nullable AudioPts resume, AudioPts flush, @Nullable Callback drain,
                                        @Nullable Pointer opaque);

        void libvlc_audio_set_format(Pointer player, String format, int rate, int channels);

        void libvlc_video_set_callbacks(Pointer player, VideoLock lock, VideoUnlock unlock,
                                        @Nullable VideoDisplay display, @Nullable Pointer opaque);

        void libvlc_video_set_format_callbacks(Pointer player, VideoSetup setup, @Nullable Callback cleanup);

        /** The picture's own size; 0 if it has one. */
        int libvlc_video_get_size(Pointer player, int video, IntByReference width, IntByReference height);
    }

    interface AudioPlay extends Callback {
        void invoke(Pointer opaque, Pointer samples, int count, long pts);
    }

    interface AudioPts extends Callback {
        void invoke(Pointer opaque, long pts);
    }

    interface VideoLock extends Callback {
        Pointer invoke(Pointer opaque, Pointer planes);
    }

    interface VideoUnlock extends Callback {
        void invoke(Pointer opaque, Pointer picture, Pointer planes);
    }

    interface VideoDisplay extends Callback {
        void invoke(Pointer opaque, Pointer picture);
    }

    /** unsigned (*)(void **opaque, char *chroma, unsigned *width, unsigned *height, unsigned *pitches, unsigned *lines) */
    interface VideoSetup extends Callback {
        int invoke(Pointer opaque, Pointer chroma, Pointer width, Pointer height, Pointer pitches, Pointer lines);
    }
}
