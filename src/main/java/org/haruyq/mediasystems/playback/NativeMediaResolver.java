package org.haruyq.mediasystems.playback;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import org.haruyq.mediasystems.stream.ProviderUrls;

import org.jetbrains.annotations.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;

/** Resolves media per-client (built-in TVer/CCTV resolvers and local yt-dlp). */
final class NativeMediaResolver {
    /** The client's HTTP client for resolving, caching, and bounded subtitle downloads. */
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final int PROBE_LIMIT = 2 * 1024 * 1024;
    /**
     * How long a resolution is reused: walking in and out of a jukebox's range, a restart, or another jukebox playing
     * the same disc then skip resolution. A failed playback also drops it (see forget).
     */
    static final long CACHE_NANOS = 3 * 60 * 1_000_000_000L;
    // ponytail: expired entries go only when their key is asked for again; sweep them in resolve if that grows.
    private static final Map<Key, Cached> CACHE = new ConcurrentHashMap<>();
    /**
     * {@code download}: the headers to fetch {@code uri} with, when it is a record's whole audio in one file.
     * {@code duration}: the length in seconds, when the resolver knows it is a video on demand that long (yt-dlp);
     * 0 leaves the player to tell once it opens it (see NativeAudio#classifyLive).
     */
    record Prepared(URI uri, @Nullable URI audio, List<URI> subtitles, Map<String, String> headers, boolean live,
                    @Nullable Map<String, String> download, double duration, int maxHeight, double startSeconds,
                    int bufferMillis) {
        Prepared {
            subtitles = List.copyOf(subtitles);
            headers = Map.copyOf(headers);
            download = download == null ? null : Map.copyOf(download);
            if (!Double.isFinite(duration) || duration < 0 || !Double.isFinite(startSeconds) || startSeconds < 0
                    || maxHeight < 0 || bufferMillis < 0) {
                throw new IllegalArgumentException("Invalid playback settings");
            }
            NativeMedia.checkHeaders(headers);
        }

        Prepared(URI uri, boolean live) {
            this(uri, null, List.of(), Map.of(), live, null, 0, 0, 0, 1000);
        }

        static Prepared of(URI uri, boolean live, @Nullable Map<String, String> download, double duration,
                           Map<String, String> headers) {
            return new Prepared(uri, null, List.of(), headers, live, download, duration, 0, 0, 1000);
        }

        static Prepared rtsp(URI uri) {
            return new Prepared(uri, true).buffer(200);
        }

        Prepared audio(@Nullable URI value) {
            return new Prepared(uri, value, subtitles, headers, live, download, duration, maxHeight, startSeconds, bufferMillis);
        }

        Prepared subtitles(List<URI> value) {
            return new Prepared(uri, audio, value, headers, live, download, duration, maxHeight, startSeconds, bufferMillis);
        }

        Prepared height(int value) {
            return new Prepared(uri, audio, subtitles, headers, live, download, duration, value, startSeconds, bufferMillis);
        }

        Prepared start(double value) {
            return new Prepared(uri, audio, subtitles, headers, live, download, duration, maxHeight, value, bufferMillis);
        }

        Prepared buffer(int value) {
            return new Prepared(uri, audio, subtitles, headers, live, download, duration, maxHeight, startSeconds, value);
        }
    }
    private record Key(URI source, boolean audioOnly, int maxHeight) {}
    private record Cached(CompletableFuture<Prepared> prepared, long expiresAt) {}
    private NativeMediaResolver() {}

    /**
     * {@code source}'s media, resolved by this client in the last few minutes or now; callers asking while it is
     * being resolved wait for that one resolution. {@code audioOnly} (a record) leaves out the video track and captions;
     * a video is at most {@code maxHeight} tall (0 for any).
     */
    static Prepared resolve(URI source, boolean audioOnly, int maxHeight) {
        Key key = new Key(source, audioOnly, maxHeight);
        CompletableFuture<Prepared> mine = new CompletableFuture<>();
        long now = System.nanoTime();
        Cached cached = CACHE.compute(key, (k, old) -> old != null && now - old.expiresAt() < 0 ? old
                : new Cached(mine, now + CACHE_NANOS));
        if (cached.prepared() != mine) {
            try {
                return cached.prepared().join();
            } catch (CompletionException failed) {
                throw failed.getCause() instanceof RuntimeException cause ? cause : failed;
            }
        }
        try {
            Prepared prepared = fetch(source, audioOnly, maxHeight);
            mine.complete(prepared);
            return prepared;
        } catch (RuntimeException failed) {
            CACHE.remove(key, cached);
            mine.completeExceptionally(failed);
            throw failed;
        }
    }

    /** Forgets what {@code source} resolved to, so the next play resolves it again. */
    static void forget(URI source) {
        CACHE.keySet().removeIf(key -> key.source().equals(source));
    }

    /**
     * Resolves {@code source} entirely on this client: built-in TVer/CCTV live resolvers where matched, else local
     * yt-dlp. Never contacts an external CMS-API server.
     */
    private static Prepared fetch(URI source, boolean audioOnly, int maxHeight) {
        URI canonical = ProviderUrls.canonical(source);
        try {
            if (TverResolver.matches(canonical)) {
                return TverResolver.resolve(canonical, audioOnly ? 0 : maxHeight);
            }
            if (CctvLiveResolver.matches(canonical)) {
                return CctvLiveResolver.resolve(canonical, audioOnly ? 0 : maxHeight);
            }
            return audioOnly ? YtDlp.resolveAudio(canonical) : YtDlp.resolve(canonical, maxHeight);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native media loading was interrupted");
        } catch (IOException | RuntimeException failed) {
            // A page, signed media URL or exception may contain credentials. Do not attach it to log output.
            LogUtils.getLogger().warn("Could not resolve {}: {}", canonical.getHost(), failed.getMessage());
            throw new IllegalStateException("Native media could not be resolved; check origin availability");
        }
    }

    static Prepared prepare(JsonObject response, boolean audioOnly) throws IOException, InterruptedException {
        boolean hasManifest = response.has("manifest") && !response.get("manifest").isJsonNull();
        if (audioOnly && !hasManifest && response.has("video") && !response.get("video").isJsonNull()
                && !NativeMedia.text(response.getAsJsonObject("video"), "kind", "").equals("muxed")
                && response.has("audio") && !response.getAsJsonArray("audio").isEmpty()) {
            // A record plays no video, and only the chosen language (the API lists it first): one audio track opens
            // directly, and can be kept (see AudioCache).
            response = response.deepCopy();
            response.remove("video");
            JsonArray chosen = new JsonArray();
            chosen.add(response.getAsJsonArray("audio").get(0));
            response.add("audio", chosen);
        }
        if (response.has("available_at")) awaitAvailable(response.get("available_at").getAsDouble());
        List<JsonObject> tracks = NativeMedia.tracks(response);
        Map<String, String> headers = NativeMedia.httpHeaders(tracks);
        boolean live = response.has("live") && response.get("live").getAsBoolean();
        URI media;
        URI audio = null;
        Map<String, String> download = null;
        if (hasManifest) {
            JsonObject manifest = response.getAsJsonObject("manifest");
            if (!NativeMedia.text(manifest, "type", "").equals("hls")) throw new IOException("Unsupported native manifest");
            String content = NativeMedia.text(manifest, "content", "");
            checkManifest(content);
            media = manifest(live ? LivePlaylists.serve(content, NativeMedia.httpHeaders(tracks)) : content, ".m3u8");
        } else if (tracks.size() == 1 || tracks.stream().anyMatch(t -> NativeMedia.text(t, "kind", "").equals("muxed"))) {
            if (tracks.isEmpty()) throw new IOException("The source has no playable tracks");
            media = NativeMedia.origin(tracks.get(0));
            if (audioOnly && !live && NativeMedia.text(tracks.get(0), "kind", "").equals("audio")) {
                download = NativeMedia.httpHeaders(tracks);
            }
        } else {
            if (tracks.isEmpty()) throw new IOException("The source has no playable tracks");
            media = NativeMedia.origin(tracks.get(0));
            if (!NativeMedia.text(tracks.get(0), "kind", "").equals("audio")) {
                audio = NativeMedia.origin(tracks.get(1));
            }
        }
        double duration = !live && response.has("duration") && response.get("duration").isJsonPrimitive()
                ? response.get("duration").getAsDouble() : 0;
        return Prepared.of(media, live, download, Double.isFinite(duration) && duration > 0 ? duration : 0, headers)
                .audio(audio).subtitles(audioOnly ? List.of() : subtitles(response));
    }

    /**
     * Waits until {@code availableAt} (Unix seconds; 0 for now): YouTube serves a page's media only once its pre-roll
     * ad would have played. Within what the server waits for
     * its listeners to load a track (see Streams#MAX_LOAD_TICKS), leaving room to open it.
     */
    static void awaitAvailable(double availableAt) throws IOException, InterruptedException {
        long waitMillis = Math.round(availableAt * 1000) - System.currentTimeMillis();
        if (waitMillis > 60_000) throw new IOException("The origin stream is not available yet");
        if (waitMillis > 0) Thread.sleep(waitMillis);
    }

    private static URI manifest(String content, String suffix) throws IOException {
        if (content.length() > 1_048_576) throw new IOException("Native manifest is too large");
        Path file = Files.createTempFile("media_systems-native-", suffix);
        file.toFile().deleteOnExit();
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file.toUri();
    }

    static void checkManifest(String content) throws IOException {
        if (content.length() > 1_048_576 || !content.startsWith("#EXTM3U")) {
            throw new IOException("Invalid native HLS manifest");
        }
        Pattern references = Pattern.compile("\\bURI=\"([^\"]*)\"");
        for (String line : content.split("\\r?\\n")) {
            if (line.isBlank()) continue;
            if (!line.startsWith("#")) {
                mediaReference(line.strip());
            } else {
                var matcher = references.matcher(line);
                while (matcher.find()) mediaReference(matcher.group(1));
                if (Pattern.compile("(?i)\\bURI\\s*=").matcher(matcher.replaceAll("")).find()) {
                    throw new IOException("Invalid native HLS reference");
                }
            }
        }
    }

    private static void mediaReference(String link) throws IOException {
        try {
            URI uri = URI.create(link);
            if (uri.getHost() == null || uri.getRawUserInfo() != null
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                throw new IOException("Invalid native HLS reference");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid native HLS reference");
        }
    }

    private static List<URI> subtitles(JsonObject response) throws IOException, InterruptedException {
        return subtitles(response, System.nanoTime() + 5_000_000_000L);
    }

    private static List<URI> subtitles(JsonObject response, long deadline) throws IOException, InterruptedException {
        if (!response.has("subtitles")) return List.of();
        List<URI> subtitles = new ArrayList<>();
        int attempts = 0;
        for (var entry : response.getAsJsonArray("subtitles")) {
            if (++attempts > 8 || System.nanoTime() >= deadline) break;
            try {
                JsonObject subtitle = entry.getAsJsonObject();
                String format = NativeMedia.text(subtitle,"format", "");
                String suffix = switch (format) { case "bilibili_json" -> ".vtt"; case "ttml" -> ".ass"; case "vtt", "srt", "ass", "ssa" -> "." + format; default -> null; };
                if (suffix == null) continue;
                HttpRequest.Builder request = HttpRequest.newBuilder(NativeMedia.origin(subtitle))
                        .timeout(Duration.ofMillis(Math.max(1,Math.min(2000,(deadline-System.nanoTime())/1_000_000))));
                if (subtitle.has("headers")) subtitle.getAsJsonObject("headers").entrySet().forEach(header -> {
                    if (NativeMedia.forwarded(header.getKey()))
                        request.header(header.getKey(), header.getValue().getAsString());
                });
                byte[] body = probe(request.build(), 200);
                if (body.length >= PROBE_LIMIT) continue;
                String content = new String(body, StandardCharsets.UTF_8);
                if (format.equals("bilibili_json")) content = NativeMedia.bilibiliVtt(content);
                if (format.equals("ttml")) content = NativeMedia.ttmlAss(content);
                subtitles.add(manifest(content, suffix));
            } catch (IOException | RuntimeException failure) {
                // Missing optional captions must not restart or interrupt the video.
            }
        }
        return subtitles;
    }

    static List<URI> localSubtitles(List<URI> sources, Map<String, String> headers) throws IOException {
        List<URI> local = new ArrayList<>();
        long deadline = System.nanoTime() + 5_000_000_000L;
        for (URI source : sources.stream().limit(8).toList()) {
            if (System.nanoTime() >= deadline) break;
            String path = source.getPath() == null ? "" : source.getPath().toLowerCase(Locale.ROOT);
            String format = path.substring(path.lastIndexOf('.') + 1);
            if ("file".equalsIgnoreCase(source.getScheme()) && source.getAuthority() == null) {
                try {
                    if (!Files.isRegularFile(Path.of(source))) continue;
                    if (format.equals("ttml")) {
                        try (InputStream input = Files.newInputStream(Path.of(source))) {
                            byte[] bytes = input.readNBytes(PROBE_LIMIT);
                            if (bytes.length < PROBE_LIMIT) {
                                local.add(manifest(NativeMedia.ttmlAss(new String(bytes, StandardCharsets.UTF_8)), ".ass"));
                            }
                        }
                    } else {
                        local.add(source);
                    }
                } catch (IOException | IllegalArgumentException invalid) {
                }
            } else {
                JsonObject response = new JsonObject();
                JsonArray remote = new JsonArray();
                JsonObject subtitle = new JsonObject();
                subtitle.addProperty("url", source.toASCIIString());
                subtitle.addProperty("format", format);
                JsonObject forwarded = new JsonObject();
                headers.forEach(forwarded::addProperty);
                subtitle.add("headers", forwarded);
                remote.add(subtitle);
                response.add("subtitles", remote);
                try {
                    local.addAll(subtitles(response, deadline));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Caption loading was interrupted");
                }
            }
        }
        return List.copyOf(local);
    }

    /**
     * At most {@link #PROBE_LIMIT} bytes of {@code request}'s body, which must come with one of {@code ok}. Closing
     * the body cancels the rest, so even a server ignoring Range cannot make a probe download the full movie.
     */
    private static byte[] probe(HttpRequest request, int... ok) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            if (Arrays.stream(ok).noneMatch(status -> status == response.statusCode())) {
                throw new IOException("Origin request failed (HTTP " + response.statusCode() + ")");
            }
            return in.readNBytes(PROBE_LIMIT);
        }
    }
}
