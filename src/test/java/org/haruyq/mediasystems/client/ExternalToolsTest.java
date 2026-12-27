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
}
