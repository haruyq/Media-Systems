package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.jetbrains.annotations.Nullable;

import com.google.gson.JsonParser;

final class ToolVersions {
    private static final Pattern RELEASE = Pattern.compile("[0-9]{4}\\.[0-9]{2}\\.[0-9]{2}(?:\\.[0-9]{1,10})?");
    private static final Pattern DENO = Pattern.compile("deno ([0-9]+\\.[0-9]+\\.[0-9]+)\\b.*");
    private static final String LATEST = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest";

    private ToolVersions() {
    }

    private static String stamp(Path file) throws IOException {
        return file.toAbsolutePath().normalize().hashCode() + " " + Files.size(file) + " " + Files.getLastModifiedTime(file);
    }

    // A title-screen update check must not start an arbitrary program found on PATH.
    static String cached(Path cache, Path file) {
        try {
            if (Files.isRegularFile(cache, LinkOption.NOFOLLOW_LINKS) && Files.size(cache) <= 256) {
                List<String> lines = Files.readAllLines(cache);
                if (lines.size() == 2 && lines.get(0).equals(stamp(file))) return parse("yt-dlp", lines.get(1));
            }
        } catch (IOException ignored) {
        }
        return "?";
    }

    static void remember(Path cache, Path file, String version) {
        if (!RELEASE.matcher(version).matches()) return;
        try {
            Files.writeString(cache, stamp(file) + "\n" + version, LinkOption.NOFOLLOW_LINKS,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException ignored) {
        }
    }

    static String read(String tool, @Nullable Path file) throws InterruptedException {
        if (file == null) return "";
        ProcessBuilder command = new ProcessBuilder(file.toString());
        if (tool.equals("yt-dlp")) {
            command.command().addAll(List.of("--ignore-config", "--no-plugin-dirs", "--no-remote-components"));
        } else {
            command.environment().put("DENO_NO_UPDATE_CHECK", "1");
        }
        command.command().add("--version");
        try {
            Process process = command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try (var output = process.getInputStream()) {
                if (!process.waitFor(6, TimeUnit.SECONDS) || process.exitValue() != 0) return "?";
                return parse(tool, new String(output.readNBytes(512), StandardCharsets.UTF_8));
            } finally {
                if (process.isAlive()) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
            }
        } catch (IOException unavailable) {
            return "?";
        }
    }

    static String parse(String tool, String output) {
        String line = output.lines().findFirst().orElse("").strip();
        if (tool.equals("yt-dlp")) return RELEASE.matcher(line).matches() ? line : "?";
        var deno = DENO.matcher(line);
        return deno.matches() ? deno.group(1) : "?";
    }

    static boolean newer(String installed, String latest) {
        if (!RELEASE.matcher(installed).matches() || !RELEASE.matcher(latest).matches()) return false;
        String[] a = installed.split("\\."), b = latest.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            long current = i < a.length ? Long.parseLong(a[i]) : 0;
            long offered = i < b.length ? Long.parseLong(b[i]) : 0;
            if (current != offered) return offered > current;
        }
        return false;
    }

    static String latest() {
        try {
            HttpURLConnection request = (HttpURLConnection) URI.create(LATEST).toURL().openConnection();
            request.setInstanceFollowRedirects(false);
            request.setRequestProperty("User-Agent", "Media-Systems");
            request.setConnectTimeout(5000);
            request.setReadTimeout(5000);
            try {
                if (request.getResponseCode() != 200) return "";
                try (var in = request.getInputStream()) {
                    String json = new String(in.readNBytes(1024 * 1024), StandardCharsets.UTF_8);
                    String tag = JsonParser.parseString(json).getAsJsonObject().get("tag_name").getAsString();
                    return RELEASE.matcher(tag).matches() ? tag : "";
                }
            } finally {
                request.disconnect();
            }
        } catch (IOException | RuntimeException unavailable) {
            return "";
        }
    }

    static boolean due(Path stamp, long now) throws IOException {
        return !Files.exists(stamp) || now - Files.getLastModifiedTime(stamp).toMillis() >= Duration.ofDays(1).toMillis();
    }
}
