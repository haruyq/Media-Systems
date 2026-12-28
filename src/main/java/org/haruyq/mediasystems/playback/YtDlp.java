package org.haruyq.mediasystems.playback;

import org.haruyq.mediasystems.platform.MsMath;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.haruyq.mediasystems.client.ClientConfig;
import org.haruyq.mediasystems.client.ExternalTools;
import org.haruyq.mediasystems.client.ToolSetup;
import org.haruyq.mediasystems.client.YouTubeSession;
import org.haruyq.mediasystems.stream.ProviderUrls;
import org.haruyq.mediasystems.stream.Streams;

import org.jetbrains.annotations.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Resolves origin media through the local yt-dlp installation, preferring HLS when available. */
public final class YtDlp {
    /**
     * HLS, else plain HTTPS MP4 video with M4A audio, else a single HTTPS file, else whatever there is;
     * {@code %s} is the height cap. yt-dlp leaves out formats it has no URL for, which SABR-only ones are.
     */
    private static final String FORMAT = "bv*%1$s[protocol^=m3u8]+ba[protocol^=m3u8]/b%1$s[protocol^=m3u8]"
            + "/%2$s+%3$s/%4$s/bv*%1$s+ba/b%1$s/b";
    /** Separate video and audio files played on one timeline (see prepare); {@code %s} is the height cap. */
    static final String SEPARATE_VIDEO = "bv*%s[ext=mp4][protocol=https]";
    static final String SEPARATE_AUDIO = "ba[ext=m4a][protocol=https]";
    /** One plain HTTPS file with both; {@code %s} is the height cap. */
    static final String SINGLE_FILE = "b%s[protocol=https]";
    private static final long TIMEOUT_SECONDS = 120;

    private YtDlp() {
    }

    /** Title and optional finite duration (seconds) returned by client-side metadata lookup. */
    public record Metadata(@Nullable String title, @Nullable Double duration) {
    }

    /** Lightweight client-side metadata lookup (title and duration) without resolving full media streams. */
    @Nullable
    public static Metadata metadata(URI page) throws IOException, InterruptedException {
        URI canonical = ProviderUrls.canonical(page);
        if (TverResolver.matches(canonical)) {
            return TverResolver.metadata(canonical);
        }
        if (CctvLiveResolver.matches(canonical)) {
            String title = CctvLiveResolver.title(canonical);
            return title == null ? null : new Metadata(title, null);
        }
        String printed = run(canonical, 60, "--skip-download", "--print", "%(title)s\t%(duration)s");
        String first = printed.lines().filter(line -> !line.isBlank()).findFirst().orElse("");
        if (first.isEmpty()) {
            return null;
        }
        String[] parts = first.split("\t", 2);
        String title = parts[0].strip();
        if (title.isEmpty() || "NA".equals(title)) {
            title = null;
        }
        Double duration = null;
        if (parts.length > 1) {
            String raw = parts[1].strip();
            if (!raw.isEmpty() && !"NA".equals(raw)) {
                try {
                    double d = Double.parseDouble(raw);
                    if (Double.isFinite(d) && d > 0) {
                        duration = d;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return title == null && duration == null ? null : new Metadata(title, duration);
    }

    static NativeMediaResolver.Prepared resolve(URI page, boolean audioOnly, int maxHeight, @Nullable YouTubeSession session)
            throws IOException, InterruptedException {
        String height = height(maxHeight);
        String format = audioOnly ? "ba[protocol^=m3u8]/ba[protocol=https]/ba/b"
                : String.format(Locale.ROOT, FORMAT, height, String.format(Locale.ROOT, SEPARATE_VIDEO, height),
                        SEPARATE_AUDIO, String.format(Locale.ROOT, SINGLE_FILE, height));
        String out = session == null ? playback(page, format, null)
                : session.use(file -> playback(page, format, file));
        JsonObject info = JsonParser.parseString(out).getAsJsonObject();
        if (session == null) foundTitle(page, info);
        awaitAvailable(info);
        if (session != null && session != YouTubeSession.forPlayback(page)) throw new IOException("YouTube session ended");
        return audioOnly ? audio(info) : prepare(info, maxHeight);
    }

    private static String playback(URI page, String format, @Nullable Path file) throws IOException, InterruptedException {
        List<String> options = playbackOptions(page, format, file);
        ToolSetup.configureProvider(page, options);
        return run(page, TIMEOUT_SECONDS, options.toArray(String[]::new));
    }

    static List<String> playbackOptions(URI page, String format, @Nullable Path file) throws IOException {
        List<String> options = new ArrayList<>(List.of("-J", "-f", format));
        if (file != null) {
            if (!YouTubeSession.video(page)) throw new IOException("Unsupported account playback URL");
            options.addAll(List.of("--cookies", file.toString()));
        }
        return options;
    }

    /** Waits out the pre-roll ad (see NativeMediaResolver#awaitAvailable): on each picked format when it picks two. */
    private static void awaitAvailable(JsonObject info) throws IOException, InterruptedException {
        List<JsonObject> parts = new ArrayList<>(List.of(info));
        if (info.has("requested_formats") && !info.get("requested_formats").isJsonNull()) {
            info.getAsJsonArray("requested_formats").forEach(part -> parts.add(part.getAsJsonObject()));
        }
        NativeMediaResolver.awaitAvailable(parts.stream().mapToDouble(part -> part.has("available_at")
                && part.get("available_at").isJsonPrimitive() ? part.get("available_at").getAsDouble() : 0).max().orElse(0));
    }

    private static void foundTitle(URI page, JsonObject info) {
        JsonElement title = info.get("title");
        boolean live = info.has("is_live") && !info.get("is_live").isJsonNull() && info.get("is_live").getAsBoolean();
        Double duration = !live && info.has("duration") && info.get("duration").isJsonPrimitive()
                ? info.get("duration").getAsDouble() : null;
        if (duration != null && (!Double.isFinite(duration) || duration <= 0)) {
            duration = null;
        }
        Streams.foundTitle(page.toString(), title == null || !title.isJsonPrimitive() ? null : title.getAsString(), duration);
    }

    /** What the player opens for the one format yt-dlp's {@code -J} output picked as a page's audio: that format itself. */
    static NativeMediaResolver.Prepared audio(JsonObject info) {
        boolean live = info.has("is_live") && !info.get("is_live").isJsonNull() && info.get("is_live").getAsBoolean();
        double duration = live || !info.has("duration") || info.get("duration").isJsonNull() ? 0
                : info.get("duration").getAsDouble();
        JsonObject track = track(info, "audio");
        Map<String, String> download = !live && protocol(info).equals("https")
                ? NativeMedia.httpHeaders(List.of(track)) : null;
        return NativeMediaResolver.Prepared.of(NativeMedia.origin(track), live, download, Double.isFinite(duration) && duration > 0 ? duration : 0,
                NativeMedia.httpHeaders(List.of(track)));
    }

    /**
     * Whether {@code url} is a YouTube link with a playlist in it ({@code list=}: a playlist page, a video in a
     * playlist, a mix), which a disc's playlist screen expands.
     */
    public static boolean isPlaylist(String url) {
        try {
            URI uri = new URI(url.strip());
            return ProviderUrls.youtube(uri) && uri.getRawQuery() != null
                    && uri.getRawQuery().matches("(.*&)?list=[^&]+.*");
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    /**
     * The first {@code max} (at least 1) video links of the playlist at {@code page}, whose titles it passes on (see
     * Streams#foundTitle); fails with yt-dlp's reason.
     */
    public static List<String> playlist(String page, int max) throws IOException, InterruptedException {
        // --yes-playlist overrides run's --no-playlist, so a video in a playlist gives the playlist, not the video.
        return videos(run(URI.create(page.strip()), TIMEOUT_SECONDS, "--yes-playlist", "--flat-playlist", "--print",
                "%(url)s\t%(title)s", "--playlist-items", "1:" + Math.max(1, max)));
    }

    /** The links in what playlist has yt-dlp print (a link and its title or NA, a line each); titles passed on. */
    static List<String> videos(String printed) {
        List<String> links = new ArrayList<>();
        for (String line : printed.lines().toList()) {
            String[] video = line.split("\t", 2);
            if (!video[0].isBlank()) {
                links.add(video[0].strip());
                Streams.foundTitle(video[0], video.length < 2 || video[1].strip().equals("NA") ? null : video[1]);
            }
        }
        return links;
    }

    /**
     * The non-empty {@code rows}, each playlist in {@code videos} replaced by its videos: as many as fit in
     * {@code capacity}, room for the other rows kept.
     */
    public static List<String> fill(List<String> rows, Map<String, List<String>> videos, int capacity) {
        List<String> kept = rows.stream().map(String::strip).filter(row -> !row.isEmpty()).toList();
        int room = capacity - (int) kept.stream().filter(row -> !videos.containsKey(row)).count();
        List<String> out = new ArrayList<>();
        for (String row : kept) {
            List<String> list = videos.get(row);
            if (list == null) {
                out.add(row);
            } else {
                List<String> taken = list.subList(0, MsMath.clamp(room, 0, list.size()));
                out.addAll(taken);
                room -= taken.size();
            }
        }
        return out;
    }

    /** Runs the player's yt-dlp with an isolated configuration and a time limit. */
    static String run(URI page, long timeoutSeconds, String... options) throws IOException, InterruptedException {
        return run(page, timeoutSeconds, line -> { }, options);
    }

    /** {@link #run}, giving {@code lines} each line yt-dlp writes, from either of its threads, as it writes it. */
    static String run(URI page, long timeoutSeconds, Consumer<String> lines, String... options)
            throws IOException, InterruptedException {
        var lock = ExternalTools.playbackLock();
        lock.lockInterruptibly();
        try {
            return execute(page, timeoutSeconds, lines, options);
        } finally {
            lock.unlock();
        }
    }

    private static String execute(URI page, long timeoutSeconds, Consumer<String> lines, String... options)
            throws IOException, InterruptedException {
        var ytDlp = ExternalTools.require("yt-dlp", ClientConfig.YT_DLP_PATH.get(), "github.com/yt-dlp/yt-dlp/releases");
        List<String> command = new ArrayList<>(List.of(ytDlp.toString(), "--ignore-config", "--no-plugin-dirs",
                "--no-remote-components", "--no-warnings", "--no-playlist", "--encoding", "utf-8"));
        var deno = ExternalTools.locate("deno", ClientConfig.DENO_PATH.get());
        command.add("--no-js-runtimes");
        if (deno != null) {
            command.addAll(List.of("--js-runtimes", "deno:" + deno));
        }
        command.addAll(List.of(options));
        command.add("--");
        command.add(page.toString());
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        builder.environment().put("PYTHONUTF8", "1");
        Process process = builder.start();
        ExternalTools.playingVideoPage();
        CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> readLines(process.getInputStream(), lines));
        CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> readLines(process.getErrorStream(), lines));
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("yt-dlp took too long");
            }
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor();
            }
        }
        if (process.exitValue() != 0) {
            throw new IOException(reason(err.join()));
        }
        return out.join();
    }

    /** yt-dlp's format filter for videos at most {@code maxHeight} tall; empty for any (0). */
    static String height(int maxHeight) {
        return maxHeight > 0 ? "[height<=?" + maxHeight + "]" : "";
    }

    private static String readLines(InputStream in, Consumer<String> each) {
        StringBuilder all = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                each.accept(line);
                all.append(line).append('\n');
            }
        } catch (IOException e) {
            // what was read so far
        }
        return all.toString();
    }

    /** yt-dlp's last error line, which names the problem (bot check, private video) but no signed URL. */
    static String reason(String stderr) {
        String reason = "yt-dlp could not resolve this page";
        for (String line : stderr.split("\\R")) {
            if (line.startsWith("ERROR:")) {
                reason = line.substring(6).trim();
            }
        }
        return reason.length() > 300 ? reason.substring(0, 300) : reason;
    }

    /**
     * What the player opens for yt-dlp's {@code -J} output (see the class comment); a master playlist plays no variant taller
     * than {@code maxHeight} (0 for any).
     */
    static NativeMediaResolver.Prepared prepare(JsonObject info, int maxHeight) throws IOException, InterruptedException {
        boolean live = info.has("is_live") && !info.get("is_live").isJsonNull() && info.get("is_live").getAsBoolean();
        double duration = live || !info.has("duration") || info.get("duration").isJsonNull() ? 0
                : info.get("duration").getAsDouble();
        List<JsonObject> parts = new ArrayList<>();
        if (info.has("requested_formats") && !info.get("requested_formats").isJsonNull()) {
            info.getAsJsonArray("requested_formats").forEach(part -> parts.add(part.getAsJsonObject()));
        } else {
            parts.add(info);
        }
        JsonObject video = parts.stream().filter(part -> !"none".equals(NativeMedia.text(part, "vcodec", "none")))
                .findFirst().orElse(parts.get(0));
        JsonObject audio = parts.size() > 1 ? parts.stream().filter(part -> part != video).findFirst().orElseThrow()
                : null;
        List<JsonObject> tracks = new ArrayList<>(List.of(track(video, "video")));
        if (audio != null) {
            tracks.add(track(audio, "audio"));
        }
        Map<String, String> headers = NativeMedia.httpHeaders(tracks);
        URI media;
        if (protocol(video).startsWith("m3u8")) {
            media = NativeMedia.origin(trackFromUrl(video, NativeMedia.text(video, "manifest_url", NativeMedia.text(video, "url", ""))));
        } else {
            media = NativeMedia.origin(tracks.get(0));
        }
        return NativeMediaResolver.Prepared.of(media, live, null,
                Double.isFinite(duration) && duration > 0 ? duration : 0, headers).height(maxHeight)
                .audio(!protocol(video).startsWith("m3u8") && audio != null ? NativeMedia.origin(tracks.get(1)) : null);
    }

    private static JsonObject trackFromUrl(JsonObject format, String url) {
        JsonObject result = track(format, "video");
        result.addProperty("url", url);
        return result;
    }

    private static String protocol(JsonObject format) {
        return NativeMedia.text(format, "protocol", "");
    }

    /**
     * A track in the API's shape (see CMS-API's /resolve), which NativeMediaResolver plays; only the origin headers
     * requests may forward (User-Agent, Referer) are kept.
     */
    private static JsonObject track(JsonObject format, String kind) {
        JsonObject track = new JsonObject();
        track.addProperty("kind", kind);
        track.addProperty("url", NativeMedia.text(format, "url", ""));
        JsonObject headers = new JsonObject();
        JsonObject given = format.has("http_headers") && format.get("http_headers").isJsonObject()
                ? format.getAsJsonObject("http_headers") : new JsonObject();
        for (var header : given.entrySet()) {
            if (NativeMedia.forwarded(header.getKey())) {
                headers.add(header.getKey(), header.getValue());
            }
        }
        track.add("headers", headers);
        track.addProperty("mime", kind.equals("audio") ? "audio/mp4" : "video/mp4");
        copy(format, kind.equals("audio") ? "acodec" : "vcodec", track, "codec");
        copy(format, "width", track, "width");
        copy(format, "height", track, "height");
        copy(format, "language", track, "language");
        @Nullable JsonElement tbr = format.get("tbr");
        if (tbr != null && !tbr.isJsonNull()) {
            track.addProperty("bandwidth", Math.round(tbr.getAsDouble() * 1000));
        }
        return track;
    }

    private static void copy(JsonObject from, String name, JsonObject to, String as) {
        JsonElement value = from.get(name);
        if (value != null && !value.isJsonNull()) {
            to.add(as, value);
        }
    }
}
