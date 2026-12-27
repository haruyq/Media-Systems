package org.haruyq.mediasystems.client;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;

import org.jetbrains.annotations.Nullable;

public final class ExternalTools {
    static final ReentrantReadWriteLock USE = new ReentrantReadWriteLock();
    static volatile boolean used;

    private ExternalTools() {
    }

    public static Lock playbackLock() {
        return USE.readLock();
    }

    public static void playingVideoPage() {
        used = true;
    }

    static String override(String tool, String configured) {
        return configured.equals(tool) ? "" : configured;
    }

    public static Path require(String name, String configured, String source) throws IOException {
        Path file = locate(name, configured);
        if (file == null) {
            throw new IOException("Install " + name + " from " + source + " in media_systems/deps or on PATH");
        }
        return file;
    }

    @Nullable
    public static Path locate(String name, String configured) {
        Path deps = name.equals("yt-dlp") || name.equals("deno") ? ClientFiles.DIR.resolve("deps").toAbsolutePath() : null;
        return find(name, configured, System.getenv("PATH"), deps);
    }

    @Nullable
    static Path find(String name, String configured, @Nullable String path) {
        return find(name, configured, path, null);
    }

    @Nullable
    static Path find(String name, String configured, @Nullable String path, @Nullable Path deps) {
        if (!override(name, configured).isBlank()) {
            try {
                Path file = Path.of(configured);
                return available(file) ? file : null;
            } catch (InvalidPathException invalid) {
                return null;
            }
        }
        String binary = File.separatorChar == '\\' ? name + ".exe" : name;
        if (deps != null && (name.equals("yt-dlp") || name.equals("deno"))) {
            Path file = deps.resolve(binary);
            if (available(file)) return file;
            if (name.equals("yt-dlp")) {
                String standalone = filename(name, platform());
                if (!standalone.isEmpty() && available(deps.resolve(standalone))) return deps.resolve(standalone);
            }
        }
        if (path != null) {
            for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
                try {
                    Path file = Path.of(entry).resolve(binary);
                    if (available(file)) {
                        return file;
                    }
                } catch (InvalidPathException ignored) {
                }
            }
        }
        return null;
    }

    static String platform() {
        String platform = NativeLibraries.platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        return platform == null ? "" : platform;
    }

    static String filename(String name, String platform) {
        if (name.equals("deno")) {
            return switch (platform) {
                case "windows-x86_64", "windows-aarch64" -> "deno-" + platform.substring(8) + "-pc-windows-msvc.zip";
                case "macos-x86_64", "macos-aarch64" -> "deno-" + platform.substring(6) + "-apple-darwin.zip";
                case "linux-x86_64", "linux-aarch64" -> "deno-" + platform.substring(6) + "-unknown-linux-gnu.zip";
                default -> "";
            };
        }
        if (!name.equals("yt-dlp")) return "";
        return switch (platform) {
            case "windows-x86_64" -> "yt-dlp.exe";
            case "windows-aarch64" -> "yt-dlp_arm64.exe";
            case "macos-x86_64", "macos-aarch64" -> "yt-dlp_macos";
            case "linux-x86_64" -> "yt-dlp_linux";
            case "linux-aarch64" -> "yt-dlp_linux_aarch64";
            default -> "";
        };
    }

    private static boolean available(Path file) {
        return file.isAbsolute() && Files.isRegularFile(file) && Files.isExecutable(file);
    }
}
