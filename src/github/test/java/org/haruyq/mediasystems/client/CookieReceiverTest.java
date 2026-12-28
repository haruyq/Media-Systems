package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;

import org.haruyq.mediasystems.platform.MsConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CookieReceiverTest {
    private static final String EXTENSION = "chrome-extension://kfgelknbegappcajiflgfbjbdpbpokge";
    private static final String SAMPLE = "# Netscape HTTP Cookie File\n"
            + ".youtube.com\tTRUE\t/\tTRUE\t0\tfixture\ttest\n"
            + ".notyoutube.com\tTRUE\t/\tTRUE\t0\tother\tignored\n";

    @Test
    void validatesExportsAndExtensionOrigins() {
        assertTrue(CookieReceiver.exporter(EXTENSION));
        assertTrue(CookieReceiver.exporter("moz-extension://12345678-abcd-abcd-abcd-abcdef012345"));
        assertFalse(CookieReceiver.exporter(null));
        assertFalse(CookieReceiver.exporter(EXTENSION + ".example.com"));
        assertFalse(CookieReceiver.exporter("moz-extension://not-an-id"));
        assertNull(CookieReceiver.youtubeOnly(SAMPLE.replace(".youtube.com", ".youtube.com.test")));
        assertNull(CookieReceiver.youtubeOnly(SAMPLE + "invalid\n"));
        assertNull(CookieReceiver.youtubeOnly("<html/>"));
    }

    @Test
    void automaticReceptionIsEnabledByDefaultInGitHubEdition() {
        assertNotNull(ClientConfig.AUTO_RECEIVE_YOUTUBE_COOKIES);
        var defined = new HashMap<String, Boolean>();
        MsConfig.Builder builder = (MsConfig.Builder) Proxy.newProxyInstance(
                MsConfig.Builder.class.getClassLoader(),
                new Class<?>[] { MsConfig.Builder.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "comment" -> proxy;
                    case "define" -> {
                        defined.put((String) args[0], (Boolean) args[1]);
                        yield new MsConfig.BooleanValue() {
                            private boolean value = (Boolean) args[1];

                            @Override
                            public Boolean get() {
                                return value;
                            }

                            @Override
                            public boolean getAsBoolean() {
                                return value;
                            }

                            @Override
                            public void set(Boolean next) {
                                value = next;
                            }

                            @Override
                            public void save() {
                            }
                        };
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        MsConfig.BooleanValue value = ClientConfig.defineAutoReceive(builder);
        assertNotNull(value);
        assertEquals(Boolean.TRUE, defined.get("autoReceiveYouTubeCookies"));
        assertTrue(value.getAsBoolean());
    }

    @Test
    void rememberedReceptionRestartsWithAFreshSessionOnJoin(@TempDir Path folder) throws Exception {
        var receivers = new java.util.ArrayList<CookieReceiver>();
        YouTubeSession.Opener open = () -> {
            CookieReceiver receiver = CookieReceiver.listen(folder, 0);
            receivers.add(receiver);
            return receiver;
        };
        try {
            YouTubeSession.update(false, true, open);
            YouTubeSession.update(true, false, open);
            assertTrue(receivers.isEmpty());
            YouTubeSession.update(true, true, open);
            YouTubeSession.update(true, true, open);
            assertEquals(1, receivers.size());
            CookieReceiver first = receivers.get(0);
            assertEquals(200, post(first.server.getAddress().getPort(), EXTENSION, SAMPLE));
            assertEquals("account.ready", YouTubeSession.status());
            YouTubeSession.stop();
            assertFalse(Files.exists(first.file));
            YouTubeSession.update(true, true, open);
            assertEquals(2, receivers.size());
            assertEquals("account.waiting", YouTubeSession.status());
            YouTubeSession.update(true, false, open);
            assertFalse(Files.exists(receivers.get(1).file));
        } finally {
            YouTubeSession.stop();
        }
    }

    @Test
    void importsOnlyWhileEnabledAndLeavesManualFilesAlone(@TempDir Path folder) throws Exception {
        Path manual = Files.writeString(folder.resolve("cookies.txt"), "manual");
        CookieReceiver receiver = CookieReceiver.listen(folder, 0);
        try {
            int port = receiver.server.getAddress().getPort();
            assertTrue(receiver.server.getAddress().getAddress().isLoopbackAddress());
            assertThrows(IOException.class, () -> CookieReceiver.listen(folder, port));
            assertEquals("account.waiting", receiver.state());
            assertEquals(403, post(port, "https://example.com", SAMPLE));
            assertEquals(400, post(port, EXTENSION, "bad format"));
            assertEquals(413, post(port, EXTENSION, "x".repeat(1024 * 1024 + 1)));
            assertEquals(200, post(port, EXTENSION, SAMPLE));
            assertEquals("account.ready", receiver.state());
            assertEquals("# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t0\tfixture\ttest\n",
                    Files.readString(receiver.file));
            assertEquals(200, post(port, EXTENSION, SAMPLE.replace("fixture", "updated")));
            assertTrue(Files.readString(receiver.file).contains("updated"));
        } finally {
            receiver.close();
        }
        assertFalse(Files.exists(receiver.file));
        assertEquals("manual", Files.readString(manual));
    }

    private static int post(int port, String origin, String text) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + port + "/api/youtube-cookies");
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                .header("Origin", origin).header("Content-Type", "text/plain;charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(text)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
