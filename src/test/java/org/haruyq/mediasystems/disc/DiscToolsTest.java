package org.haruyq.mediasystems.disc;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiscToolsTest {
    @Test
    void usesInstalledToolsOnly(@TempDir Path root) throws Exception {
        Path directory = root.resolve("managed");
        String java = ProcessHandle.current().info().command().orElseThrow();
        var tools = DiscTools.ensure(directory, java, java, () -> fail("Unexpected download"));
        assertEquals(new DiscTools.Installed(java, java), tools);
        assertThrows(IOException.class, () -> DiscTools.ffmpeg(directory, root.resolve("missing").toString()));
        assertFalse(Files.exists(directory));
    }
}
