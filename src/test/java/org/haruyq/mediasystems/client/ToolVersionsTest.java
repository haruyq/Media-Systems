package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolVersionsTest {
    @Test
    void recommendsTheOfficialReleaseAssets() {
        String[][] names = {
                {"windows-x86_64", "yt-dlp.exe", "deno-x86_64-pc-windows-msvc.zip"},
                {"windows-aarch64", "yt-dlp_arm64.exe", "deno-aarch64-pc-windows-msvc.zip"},
                {"linux-x86_64", "yt-dlp_linux", "deno-x86_64-unknown-linux-gnu.zip"},
                {"linux-aarch64", "yt-dlp_linux_aarch64", "deno-aarch64-unknown-linux-gnu.zip"},
                {"macos-x86_64", "yt-dlp_macos", "deno-x86_64-apple-darwin.zip"},
                {"macos-aarch64", "yt-dlp_macos", "deno-aarch64-apple-darwin.zip"}
        };
        for (String[] row : names) {
            assertEquals(row[1], ExternalTools.filename("yt-dlp", row[0]));
            assertEquals(row[2], ExternalTools.filename("deno", row[0]));
        }
        assertTrue(ExternalTools.filename("deno", "windows-x86").isEmpty());
        assertTrue(ExternalTools.filename("yt-dlp", "").isEmpty());
    }

    @Test
    void readsOnlyTheVersionAndDoesNotOfferDowngrades() {
        assertEquals("2.8.3", ToolVersions.parse("deno", "deno 2.8.3 (stable, release, x86_64-pc-windows-msvc)\nv8 13.0"));
        assertEquals("2026.03.01", ToolVersions.parse("yt-dlp", "2026.03.01\r\n"));
        assertEquals("?", ToolVersions.parse("yt-dlp", "<html>"));
        assertTrue(ToolVersions.newer("2026.03.01", "2026.03.02"));
        assertTrue(ToolVersions.newer("2026.03.01.2", "2026.03.01.10"));
        assertFalse(ToolVersions.newer("2026.03.01", "2026.03.01"));
        assertFalse(ToolVersions.newer("2026.03.01.210000", "2026.03.01"));
        assertFalse(ToolVersions.newer("?", "2026.03.01"));
        assertFalse(ToolVersions.newer("2026.03.01", ""));
    }

    @Test
    void recognizesDefaultNamesAndInvalidatesManuallyReplacedVersions(@TempDir Path dir) throws Exception {
        assertEquals("", ExternalTools.override("yt-dlp", "yt-dlp"));
        assertEquals("", ExternalTools.override("deno", "deno"));
        assertEquals("/custom/path", ExternalTools.override("yt-dlp", "/custom/path"));
        Path cache = dir.resolve("version");
        Path file = Files.writeString(dir.resolve("yt-dlp"), "first");
        assertEquals("?", ToolVersions.cached(cache, file));
        ToolVersions.remember(cache, file, "2026.10.20");
        assertEquals("2026.10.20", ToolVersions.cached(cache, file));
        Files.writeString(file, "replacement");
        assertEquals("?", ToolVersions.cached(cache, file));
    }

    @Test
    void waitsAFullDayBetweenUpdateAttempts(@TempDir Path dir) throws Exception {
        Path stamp = dir.resolve("stamp");
        assertTrue(ToolVersions.due(stamp, System.currentTimeMillis()));
        long first = Files.getLastModifiedTime(Files.createFile(stamp)).toMillis();
        long tomorrow = first + Duration.ofDays(1).toMillis();
        assertFalse(ToolVersions.due(stamp, first));
        assertFalse(ToolVersions.due(stamp, tomorrow - 1));
        assertTrue(ToolVersions.due(stamp, tomorrow));
    }
}
