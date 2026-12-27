package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolDistributionTest {
    @TempDir
    Path folder;

    private JsonObject release() {
        return JsonParser.parseString("""
                {"tag_name":"2026.12.27", "draft":false, "prerelease":false, "assets":[{
                    "name":"yt-dlp.exe", "size":10,
                    "browser_download_url":"https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.27/yt-dlp.exe",
                    "digest":"sha256:0000000000000000000000000000000000000000000000000000000000000000"
                }]}
                """).getAsJsonObject();
    }

    @Test
    void acceptsOnlyVerifiedAssetsFromTheOfficialStableRelease() throws Exception {
        var chosen = ToolDistribution.asset(release(), "yt-dlp/yt-dlp", "yt-dlp.exe");
        assertEquals(10, chosen.size());
        assertEquals("0".repeat(64), chosen.hash());
        assertThrows(IOException.class, () -> ToolDistribution.asset(release(), "someone/yt-dlp", "yt-dlp.exe"));
        assertThrows(IOException.class, () -> ToolDistribution.asset(release(), "yt-dlp/yt-dlp", "other.exe"));
        JsonObject changed = release();
        changed.addProperty("prerelease", true);
        assertThrows(IOException.class, () -> ToolDistribution.asset(changed, "yt-dlp/yt-dlp", "yt-dlp.exe"));
    }

    @Test
    void rejectsUntrustedLocationsAndMissingOrInvalidDigests() {
        for (String url : new String[]{"http://github.com/yt-dlp/yt-dlp/releases/download/2026.12.27/yt-dlp.exe",
                "https://example.org/yt-dlp.exe", "https://github.com/another/yt-dlp/releases/download/2026.12.27/yt-dlp.exe"}) {
            JsonObject changed = release();
            changed.getAsJsonArray("assets").get(0).getAsJsonObject().addProperty("browser_download_url", url);
            assertThrows(IOException.class, () -> ToolDistribution.asset(changed, "yt-dlp/yt-dlp", "yt-dlp.exe"));
        }
        for (String digest : new String[]{"", "md5:" + "0".repeat(32), "sha256:bad"}) {
            JsonObject changed = release();
            changed.getAsJsonArray("assets").get(0).getAsJsonObject().addProperty("digest", digest);
            assertThrows(IOException.class, () -> ToolDistribution.asset(changed, "yt-dlp/yt-dlp", "yt-dlp.exe"));
        }
        JsonObject missing = release();
        missing.getAsJsonArray("assets").get(0).getAsJsonObject().remove("digest");
        assertThrows(IOException.class, () -> ToolDistribution.asset(missing, "yt-dlp/yt-dlp", "yt-dlp.exe"));
    }

    @Test
    void rejectsAssetsLargerThanTheDownloadLimit() {
        for (long size : new long[]{0, -1, 256L * 1024 * 1024 + 1}) {
            JsonObject changed = release();
            changed.getAsJsonArray("assets").get(0).getAsJsonObject().addProperty("size", size);
            assertThrows(IOException.class, () -> ToolDistribution.asset(changed, "yt-dlp/yt-dlp", "yt-dlp.exe"));
        }
    }

    @Test
    void acceptsOnlyTheSingleExpectedExecutableFromTheDenoArchive() throws Exception {
        Path archive = archive("deno.exe");
        Path output = folder.resolve("unpacked");
        ToolDistribution.unpack(archive, output, "deno.exe");
        assertEquals("synthetic executable", Files.readString(output));
        for (String name : new String[]{"../deno.exe", "/deno.exe", "nested/deno.exe", "deno.exe/", "other.exe"}) {
            Path invalid = archive(name);
            assertThrows(IOException.class, () -> ToolDistribution.unpack(invalid, output, "deno.exe"));
        }
        assertThrows(IOException.class, () -> ToolDistribution.unpack(archive("deno.exe", "other.txt"), output, "deno.exe"));
    }

    @Test
    void recognizesOnlyTheUnchangedManagedFileInTheDependencyFolder() throws Exception {
        String filename = System.getProperty("os.name", "").startsWith("Windows") ? "yt-dlp.exe" : "yt-dlp";
        Path tool = Files.writeString(folder.resolve(filename), "synthetic executable");
        assertFalse(ToolDistribution.managed(tool, folder));
        Files.writeString(folder.resolve(".cms-managed-yt-dlp"), ToolDistribution.hash(tool) + "\n");
        assertTrue(ToolDistribution.managed(tool, folder));
        Path other = Files.createDirectories(folder.resolve("manual")).resolve(filename);
        Files.copy(tool, other);
        assertFalse(ToolDistribution.managed(other, folder));
        Files.writeString(tool, "manually replaced executable");
        assertFalse(ToolDistribution.managed(tool, folder));
        Files.delete(tool);
        assertFalse(ToolDistribution.managed(tool, folder));
    }

    private Path archive(String... names) throws IOException {
        Path file = Files.createTempFile(folder, "deno-", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("synthetic executable".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file;
    }
}
