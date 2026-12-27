package org.haruyq.mediasystems.playback;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;

import org.haruyq.mediasystems.client.NativeLibraries;

import org.jetbrains.annotations.Nullable;

import com.sun.jna.Library;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

/** One decoder. PCM is borrowed until the next read. Each returned picture is owned until drop. */
final class AvDecoder implements AutoCloseable {
    private interface Media extends Library {
        Pointer cms_player_create();

        int cms_player_open(Pointer player, String main, String audio, String[] subtitles, String agent,
                            String referer, int height, int flags, int bufferMillis, long[] duration);

        int cms_player_seek(Pointer player, long micros);

        int cms_player_next(Pointer player, long[] info, PointerByReference data);

        Pointer cms_player_draw(Pointer player, Pointer picture, int width, int height);

        void cms_player_drop(Pointer picture);

        void cms_player_cancel(Pointer player);

        void cms_player_release(Pointer player);
    }

    private final Media media;
    private final Pointer player;
    private final long[] info = new long[3];
    private final PointerByReference data = new PointerByReference();
    private boolean closed;
    boolean seekable;
    boolean video;
    boolean audio;
    long duration;

    AvDecoder() throws IOException {
        media = NativeLibraries.load("ffmpeg", "cms-media", Media.class);
        player = media.cms_player_create();
        if (player == null) {
            throw new IOException("Could not allocate a media player");
        }
    }

    void open(NativeMediaResolver.Prepared source, boolean pictures, boolean scan) throws IOException {
        URI second = pictures ? source.audio() : null;
        URI main = !pictures && source.audio() != null ? source.audio() : source.uri();
        boolean manifest = !scan && "file".equalsIgnoreCase(main.getScheme())
                && main.getPath().toLowerCase(Locale.ROOT).matches(".*\\.(m3u8|mpd)");
        String[] subtitles = !pictures || scan ? null : source.subtitles().stream()
                .filter(uri -> "file".equalsIgnoreCase(uri.getScheme()) && uri.getAuthority() == null)
                .map(uri -> Path.of(uri).toString()).toArray(String[]::new);
        int flags = (pictures ? 1 : 0) | (scan ? 2 : 0) | (manifest ? 4 : 0);
        int result = media.cms_player_open(player, location(main), location(second), subtitles,
                source.headers().get("user-agent"), source.headers().get("referer"), source.maxHeight(),
                flags, source.bufferMillis(), info);
        if (result < 0) {
            throw new IOException("Could not open the media stream");
        }
        duration = info[0];
        seekable = (result & 1) != 0;
        video = (result & 2) != 0;
        audio = (result & 4) != 0;
    }

    @Nullable
    private static String location(@Nullable URI uri) throws IOException {
        if (uri == null) {
            return null;
        }
        if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getAuthority() == null) {
            return Path.of(uri).toString();
        }
        if (uri.getHost() != null && uri.getRawUserInfo() == null && ("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme()) || "rtsp".equalsIgnoreCase(uri.getScheme()))) {
            return uri.toASCIIString();
        }
        throw new IOException("Invalid media location");
    }

    void seek(long micros) throws IOException {
        if (media.cms_player_seek(player, micros) < 0) {
            throw new IOException("Media seek failed");
        }
    }

    int next() throws IOException {
        int result = media.cms_player_next(player, info, data);
        if (result < 0) {
            throw new IOException("Could not decode the media stream");
        }
        return result;
    }

    long pts() {
        return info[0];
    }

    int count() {
        return Math.toIntExact(info[1]);
    }

    byte[] pcm() {
        return data.getValue().getByteArray(0, Math.multiplyExact(count(), 4));
    }

    record Picture(Pointer data, int width, int height, long due) {
    }

    Picture picture(long due) {
        return new Picture(data.getValue(), count(), Math.toIntExact(info[2]), due);
    }

    Pointer draw(Picture picture, int width, int height) throws IOException {
        Pointer pixels = media.cms_player_draw(player, picture.data(), width, height);
        if (pixels == null) {
            throw new IOException("Could not convert the video frame");
        }
        return pixels;
    }

    void drop(Picture picture) {
        media.cms_player_drop(picture.data());
    }

    synchronized void cancel() {
        if (!closed) {
            media.cms_player_cancel(player);
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        media.cms_player_release(player);
    }
}
