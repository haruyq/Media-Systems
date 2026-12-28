package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.haruyq.mediasystems.platform.MsConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManualCookiesTest {
    @Test
    void onlyTheUserPlacedFileIsPassedThroughAndRetained(@TempDir Path folder) throws Exception {
        Path dir = Files.createDirectory(folder.resolve("cookie"));
        Files.createFile(folder.resolve("youtube-cookies.txt"));
        YouTubeSession session = ToolDistribution.openSession(dir);
        assertFalse(session.ready());
        Path file = dir.resolve("cookies.txt");
        Files.writeString(file, "original");
        assertEquals("account.ready", session.state());
        session.use(path -> {
            assertEquals(file, path);
            Files.writeString(path, "updated by fake player");
            return "";
        });
        assertEquals("updated by fake player", Files.readString(file));
        Files.delete(file);
        assertFalse(session.ready());
        assertThrows(IOException.class, () -> session.use(path -> "missing"));
        Files.writeString(file, "replacement");
        session.close();
        assertEquals("replacement", Files.readString(file));
    }

    @Test
    void placingAndRemovingTheFileTakesEffectWithoutOpeningSettings(@TempDir Path dir) throws Exception {
        URI video = URI.create("https://www.youtube.com/watch?v=abcdefghijk");
        Path file = dir.resolve("cookies.txt");
        YouTubeSession.Opener open = () -> ToolDistribution.openSession(dir);
        try {
            YouTubeSession.update(true, false, open);
            assertNull(YouTubeSession.forPlayback(video));
            assertEquals("", YouTubeSession.status());
            Files.writeString(file, "user file");
            YouTubeSession first = YouTubeSession.forPlayback(video);
            assertNotNull(first);
            assertNull(YouTubeSession.forPlayback(URI.create("https://example.com")));
            YouTubeSession.update(true, false, open);
            assertSame(first, YouTubeSession.forPlayback(video));
            Files.delete(file);
            assertNull(YouTubeSession.forPlayback(video));
            Files.writeString(file, "new file");
            YouTubeSession.update(false, false, open);
            assertNull(YouTubeSession.forPlayback(video));
            assertTrue(first.closed);
            YouTubeSession.update(true, false, open);
            assertNotNull(YouTubeSession.forPlayback(video));
            assertNotSame(first, YouTubeSession.forPlayback(video));
        } finally {
            YouTubeSession.stop();
        }
        assertEquals("new file", Files.readString(file));
    }

    @Test
    void automaticReceptionIsAbsentInCurseForgeEdition() {
        assertNull(ClientConfig.AUTO_RECEIVE_YOUTUBE_COOKIES);
        MsConfig.Builder builder = (MsConfig.Builder) Proxy.newProxyInstance(
                MsConfig.Builder.class.getClassLoader(),
                new Class<?>[] { MsConfig.Builder.class },
                (proxy, method, args) -> {
                    throw new AssertionError("Unexpected config definition: " + method.getName());
                });
        assertNull(ClientConfig.defineAutoReceive(builder));
    }
}
