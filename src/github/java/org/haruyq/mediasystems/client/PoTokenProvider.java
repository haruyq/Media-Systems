package org.haruyq.mediasystems.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.haruyq.mediasystems.client.ToolDistribution.Asset;

public final class PoTokenProvider {
    private static final String VERSION = "0.8.1";
    private static final URI RELEASE = URI.create("https://github.com/jim60105/bgutil-ytdlp-pot-provider-rs/releases/download/v" + VERSION + "/");
    private static final Asset PLUGIN = new Asset(RELEASE.resolve("bgutil-ytdlp-pot-provider-rs.zip"), 6253,
            "99fd83b98fa93b193d6a3b69dc74410d76e7a2b889868c54d16121cac9060344");
    private static final Set<String> MODULES = Set.of("yt_dlp_plugins/extractor/getpot_bgutil.py",
            "yt_dlp_plugins/extractor/getpot_bgutil_cli.py");

    private PoTokenProvider() {
    }

    static Asset executable(String platform) throws IOException {
        return switch (platform) {
            case "windows-x86_64", "windows-aarch64" -> new Asset(RELEASE.resolve("bgutil-pot-windows-x86_64.exe"), 45795328,
                    "25d6b05c79176aa792454c3d1727922ca47e56cf11cb1e866615d751819b14a0");
            case "linux-x86_64" -> new Asset(RELEASE.resolve("bgutil-pot-linux-x86_64"), 50990856,
                    "e7c264a574fa2705b6e5dc62283a8a4e80130f27b9d7e9df44e6b09aa6151a87");
            case "linux-aarch64" -> new Asset(RELEASE.resolve("bgutil-pot-linux-aarch64"), 54147304,
                    "4f4a1f681dba45e695e1c14d314517da180a1fd374afd09d634fd80ef6d0284b");
            case "macos-x86_64" -> new Asset(RELEASE.resolve("bgutil-pot-macos-x86_64"), 46407960,
                    "0391175fa938c7fabbb8b40a40bd43182ef75af97e1dd3fab56eb23b4ac3e113");
            case "macos-aarch64" -> new Asset(RELEASE.resolve("bgutil-pot-macos-aarch64"), 43353024,
                    "34b83baf0a557fecaa6d67a8177e53e169c2ccf987182883a4bae289a7176883");
            default -> throw new IOException("No PO Token Provider for this platform");
        };
    }

    private static Path directory() throws IOException {
        Path deps = ToolDistribution.dependencies();
        if (Files.isSymbolicLink(deps.getParent())) throw new IOException("Invalid media directory");
        return deps.resolve("bgutil-pot-" + VERSION);
    }

    private static Path binary(Path dir) {
        return dir.resolve(System.getProperty("os.name", "").startsWith("Windows") ? "bgutil-pot.exe" : "bgutil-pot");
    }

    // The extractor arguments and plugin interpret separators and environment variables in paths.
    private static boolean supported(Path dir) {
        return !dir.toString().matches("(?s).*[;,$%\\r\\n].*");
    }

    public static boolean installed() {
        try {
            Path dir = directory();
            return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(binary(dir), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(dir.resolve("provider.zip"), LinkOption.NOFOLLOW_LINKS)
                    && Files.isDirectory(dir.resolve("plugins"), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(dir.resolve("plugins/cli.zip"), LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    public static synchronized void install() throws IOException, InterruptedException {
        Asset tool = executable(ExternalTools.platform());
        Path dir = directory();
        if (!supported(dir)) throw new IOException("Unsupported provider path");
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            if (verified(dir, tool, PLUGIN)) return;
            throw new IOException("The existing PO Token Provider failed verification");
        }
        Files.createDirectories(dir.getParent());
        Path stage = Files.createTempDirectory(dir.getParent(), ".cms-provider-");
        try {
            tool.downloadTo(binary(stage));
            PLUGIN.downloadTo(stage.resolve("provider.zip"));
            if (!binary(stage).toFile().setExecutable(true, true) || !Files.isExecutable(binary(stage))) {
                throw new IOException("Could not make the provider executable");
            }
            Path plugins = Files.createDirectory(stage.resolve("plugins"));
            Files.write(plugins.resolve("cli.zip"), cliPlugin(stage.resolve("provider.zip")));
            Files.move(stage, directory());
        } finally {
            Files.deleteIfExists(stage.resolve("plugins/cli.zip"));
            Files.deleteIfExists(stage.resolve("plugins"));
            Files.deleteIfExists(stage.resolve("provider.zip"));
            Files.deleteIfExists(binary(stage));
            Files.deleteIfExists(stage);
        }
    }

    // The upstream ZIP also registers an HTTP provider that trusts any service listening on a fixed local port.
    static byte[] cliPlugin(Path archive) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int count = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(archive));
             ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                if (!MODULES.contains(entry.getName())) continue;
                byte[] data = in.readAllBytes();
                CRC32 crc = new CRC32();
                crc.update(data);
                ZipEntry module = new ZipEntry(entry.getName());
                module.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                module.setMethod(ZipEntry.STORED);
                module.setSize(data.length);
                module.setCrc(crc.getValue());
                out.putNextEntry(module);
                out.write(data);
                out.closeEntry();
                count++;
            }
        }
        if (count != MODULES.size()) throw new IOException("Incomplete PO Token Provider plugin");
        return bytes.toByteArray();
    }

    static boolean verified(Path dir, Asset tool, Asset plugin) throws IOException {
        Path plugins = dir.resolve("plugins");
        Path cli = plugins.resolve("cli.zip");
        Path archive = dir.resolve("provider.zip");
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(plugins, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(cli, LinkOption.NOFOLLOW_LINKS) || !plugin.matches(archive)
                || !Files.isExecutable(binary(dir)) || !tool.matches(binary(dir))) return false;
        try (var files = Files.list(plugins)) {
            if (!files.allMatch(cli::equals)) return false;
        }
        byte[] expected = cliPlugin(archive);
        return Files.size(cli) == expected.length && Arrays.equals(expected, Files.readAllBytes(cli));
    }

    public static boolean configure(List<String> command) {
        try {
            return configure(command, directory(), executable(ExternalTools.platform()), PLUGIN);
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean configure(List<String> command, Path dir, Asset tool, Asset plugin) throws IOException {
        if (!supported(dir) || !verified(dir, tool, plugin)) return false;
        String path = binary(dir).toString();
        command.addAll(List.of("--no-plugin-dirs", "--plugin-dirs", dir.resolve("plugins").toString(),
                "--extractor-args", "youtubepot-bgutilcli:cli_path=" + path));
        return true;
    }
}
