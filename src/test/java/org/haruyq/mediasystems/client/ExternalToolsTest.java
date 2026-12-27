package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class ExternalToolsTest {
    @Test
    void onlySearchesAbsolutePathEntriesAndHonorsExplicitOverrides() {
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        String path = "." + File.pathSeparator + java.getParent();
        assertEquals(java, ExternalTools.find("java", "", path));
        assertEquals(java, ExternalTools.find("java", java.toString(), null));
        assertNull(ExternalTools.find("java", "./java", path));
        assertNull(ExternalTools.find("java", "", "."));
        assertNull(ExternalTools.find("java", "", null));
    }

    @Test
    void installedHelpersTakePrecedenceOverPathOnlyForPagePlayback(@org.junit.jupiter.api.io.TempDir Path deps)
            throws java.io.IOException {
        Path override = Path.of(ProcessHandle.current().info().command().orElseThrow());
        for (String name : new String[]{"yt-dlp", "deno", "ffmpeg"}) {
            Path file = deps.resolve(File.separatorChar == '\\' ? name + ".exe" : name);
            java.nio.file.Files.createFile(file);
            assertTrue(file.toFile().setExecutable(true));
            assertEquals(name.equals("ffmpeg") ? null : file, ExternalTools.find(name, "", null, deps));
            assertEquals(override, ExternalTools.find(name, override.toString(), null, deps));
            assertNull(ExternalTools.find(name, "./missing", null, deps));
        }
    }
}
