package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.haruyq.mediasystems.client.ToolDistribution.Asset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PoTokenProviderTest {
    private static final String BASE = "yt_dlp_plugins/extractor/getpot_bgutil";

    @TempDir
    Path folder;

    @Test
    void pinsTheExecutableForEachSupportedPlatform() throws Exception {
        for (String os : List.of("windows", "linux", "macos")) {
            for (String arch : List.of("x86_64", "aarch64")) {
                Asset asset = PoTokenProvider.executable(os + "-" + arch);
                String name = os.equals("windows") ? "windows-x86_64.exe" : os + "-" + arch;
                assertEquals("https://github.com/jim60105/bgutil-ytdlp-pot-provider-rs/releases/download/v0.8.1/bgutil-pot-"
                        + name, asset.uri().toString());
                assertTrue(asset.size() > 0 && asset.hash().matches("[a-f0-9]{64}"));
            }
        }
        assertThrows(IOException.class, () -> PoTokenProvider.executable("linux-armv7"));
    }

    @Test
    void enablesOnlyTheVerifiedCliAndRejectsAnyOtherPlugin() throws Exception {
        Path tool = Files.writeString(folder.resolve(System.getProperty("os.name").startsWith("Windows")
                ? "bgutil-pot.exe" : "bgutil-pot"), "synthetic executable");
        assertTrue(tool.toFile().setExecutable(true, true));
        Path archive = archive(BASE + ".py", BASE + "_cli.py", BASE + "_http.py", "../unrelated.py");
        Asset binary = asset(tool);
        Asset plugin = asset(archive);
        Path plugins = Files.createDirectory(folder.resolve("plugins"));
        Path cli = Files.write(plugins.resolve("cli.zip"), PoTokenProvider.cliPlugin(archive));
        try (ZipFile zip = new ZipFile(cli.toFile())) {
            assertEquals(List.of(BASE + ".py", BASE + "_cli.py"), zip.stream().map(ZipEntry::getName).toList());
        }
        var command = new ArrayList<String>();
        assertTrue(PoTokenProvider.configure(command, folder, binary, plugin));
        assertEquals(List.of("--no-plugin-dirs", "--plugin-dirs", plugins.toString(),
                "--extractor-args", "youtubepot-bgutilcli:cli_path=" + tool), command);
        command.clear();

        Path extra = Files.createFile(plugins.resolve("other.zip"));
        assertFalse(PoTokenProvider.configure(command, folder, binary, plugin));
        Files.delete(extra);
        byte[] data = Files.readAllBytes(cli);
        data[0] ^= 1;
        Files.write(cli, data);
        assertFalse(PoTokenProvider.configure(command, folder, binary, plugin));
        Files.write(cli, PoTokenProvider.cliPlugin(archive));
        Files.writeString(tool, "different executable");
        assertFalse(PoTokenProvider.configure(command, folder, binary, plugin));
        Files.writeString(tool, "synthetic executable");
        Files.writeString(archive, "different provider");
        assertFalse(PoTokenProvider.configure(command, folder, binary, plugin));
        assertTrue(command.isEmpty());
    }

    @Test
    void rejectsAnIncompleteUpstreamPlugin() throws Exception {
        Path archive = archive(BASE + ".py", BASE + "_http.py");
        assertThrows(IOException.class, () -> PoTokenProvider.cliPlugin(archive));
    }

    private Asset asset(Path file) throws IOException {
        return new Asset(file.toUri(), Files.size(file), ToolDistribution.hash(file));
    }

    private Path archive(String... names) throws IOException {
        Path file = folder.resolve("provider.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(1);
                zip.closeEntry();
            }
        }
        return file;
    }
}
