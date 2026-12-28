package org.haruyq.mediasystems.playback;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PreparedMediaTest {
    @Test void rtspUsesSmallTimeBuffer() {
        var prepared = NativeMediaResolver.Prepared.rtsp(URI.create("rtsp://camera.test:8554/main"));
        assertTrue(prepared.live());
        assertEquals(200, prepared.bufferMillis());
        assertEquals(1000, new NativeMediaResolver.Prepared(URI.create("https://cdn.test/v.mp4"), false).bufferMillis());
    }

    @Test void recordOpensTheAudioTrackAloneWithoutProbingVideoOrCaptions() throws Exception {
        var response = com.google.gson.JsonParser.parseString("""
                {"mode": "native",
                 "video": {"kind": "video", "url": "https://video.invalid/v.mp4"},
                 "audio": [{"kind": "audio", "url": "https://audio.invalid/a.m4a",
                            "headers": {"Referer": "https://www.bilibili.com/"}}],
                 "subtitles": [{"format": "vtt", "url": "https://captions.invalid/c.vtt"}]}
                """).getAsJsonObject();
        var prepared = NativeMediaResolver.prepare(response, true);
        assertEquals(URI.create("https://audio.invalid/a.m4a"), prepared.uri());
        assertEquals(Map.of("referer", "https://www.bilibili.com/"), prepared.download(), "kept on this computer");
        assertEquals(Map.of("referer", "https://www.bilibili.com/"), prepared.headers());
        assertNull(prepared.audio());
        assertTrue(prepared.subtitles().isEmpty());
        assertTrue(response.has("video"), "the API's reply is left as it was");
    }

    @Test void separatedVideoAndAudioDoNotRequireIndexRequests() throws Exception {
        var response = com.google.gson.JsonParser.parseString("""
                {"duration": 120,
                 "video": {"kind": "video", "url": "https://video.invalid/v.mp4"},
                 "audio": [{"kind": "audio", "url": "https://audio.invalid/a.m4a"}]}
                """).getAsJsonObject();
        var prepared = NativeMediaResolver.prepare(response, false);
        assertEquals(URI.create("https://video.invalid/v.mp4"), prepared.uri());
        assertEquals(URI.create("https://audio.invalid/a.m4a"), prepared.audio());
        assertEquals(120, prepared.duration());
        assertFalse(response.getAsJsonObject("video").has("segment_list"));
    }

    @Test void generatedManifestsOnlyReferToHttpMedia() throws Exception {
        NativeMediaResolver.checkManifest("#EXTM3U\n#EXT-X-MAP:URI=\"https://cdn.test/init.mp4\"\nhttps://cdn.test/segment.ts\n");
        for (String link : List.of("file:///tmp/local.ts", "pipe:0", "concat:http://cdn.test/a|file:///secret", "relative.ts",
                "https://name:password@cdn.test/a")) {
            assertThrows(java.io.IOException.class, () -> NativeMediaResolver.checkManifest("#EXTM3U\n" + link + "\n"));
            assertThrows(java.io.IOException.class,
                    () -> NativeMediaResolver.checkManifest("#EXTM3U\n#EXT-X-MAP:URI=\"" + link + "\"\n"));
        }
        assertThrows(java.io.IOException.class, () -> NativeMediaResolver.checkManifest("#EXTM3U\n#EXT-X-MAP:URI=file:///tmp/a\n"));
    }

    @Test void settingsRejectControlCharactersAndInvalidTimes() {
        URI media = URI.create("https://cdn.test/v.mp4");
        assertThrows(IllegalArgumentException.class,
                () -> NativeMediaResolver.Prepared.of(media, false, null, 0, Map.of("referer", "https://site.test/\r\nCookie: secret")));
        assertThrows(IllegalArgumentException.class,
                () -> NativeMediaResolver.Prepared.of(media, false, null, 0, Map.of("authorization", "secret")));
        assertThrows(IllegalArgumentException.class, () -> new NativeMediaResolver.Prepared(media, false).start(Double.NaN));
    }

    @Test
    @SuppressWarnings("deprecation")
    void customOpenersKeepTheirLegacySettings() {
        URI media = URI.create("http://127.0.0.1/disc.m3u8");
        var opened = new MediaSources.Opened(media, 180, List.of(":network-caching=2000", ":start-time=42.5"));
        assertEquals(media, opened.media());
        assertEquals(180, opened.duration());
        assertEquals(2000, opened.bufferMillis());
        assertEquals(42.5, opened.startSeconds());
        assertEquals(List.of(":network-caching=2000", ":start-time=42.5"), opened.options());
    }

    @Test void remoteCaptionsAreDownloadedAndTtmlConvertedBeforeNativePlayback() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/captions.ttml", exchange -> {
            byte[] body = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><p begin=\"1s\" dur=\"2s\">caption</p></body></tt>"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            boolean allowed = "https://site.test/".equals(exchange.getRequestHeaders().getFirst("Referer"));
            exchange.sendResponseHeaders(allowed ? 200 : 403, allowed ? body.length : -1);
            if (allowed) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI source = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/captions.ttml");
            var subtitles = NativeMediaResolver.localSubtitles(List.of(source), Map.of("referer", "https://site.test/"));
            assertEquals(1, subtitles.size());
            assertEquals("file", subtitles.get(0).getScheme());
            assertTrue(subtitles.get(0).getPath().endsWith(".ass"));
            String converted = java.nio.file.Files.readString(java.nio.file.Path.of(subtitles.get(0)));
            assertTrue(converted.contains("Dialogue: 0,0:00:01.00,0:00:03.00"));
            assertTrue(converted.contains("caption"));
        } finally {
            server.stop(0);
        }
    }
}
