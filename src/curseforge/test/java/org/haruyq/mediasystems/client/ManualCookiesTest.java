package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManualCookiesTest {
    @Test
    void onlyTheUserPlacedFileIsPassedThroughAndRetained(@TempDir Path folder) throws Exception {
        Path dir = Files.createDirectory(folder.resolve("cookie"));
        Files.createFile(folder.resolve("youtube-cookies.txt"));
        assertThrows(IOException.class, () -> ToolDistribution.openSession(dir));
        Path file = dir.resolve("cookies.txt");
        Files.writeString(file, "original");
        YouTubeSession session = ToolDistribution.openSession(dir);
        assertEquals("account.ready", session.state());
        session.use(path -> {
            assertEquals(file, path);
            Files.writeString(path, "updated by fake player");
            return "";
        });
        assertEquals("updated by fake player", Files.readString(file));
        Files.delete(file);
        assertEquals("account.missing", session.state());
        assertThrows(IOException.class, () -> session.use(path -> "missing"));
        Files.writeString(file, "replacement");
        session.close();
        assertEquals("replacement", Files.readString(file));
    }
}
