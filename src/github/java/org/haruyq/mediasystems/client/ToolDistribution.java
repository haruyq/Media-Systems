package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

final class ToolDistribution {
    static final boolean AUTOMATIC = true;
    private static final long MAX_DOWNLOAD = 256L * 1024 * 1024;
    private static final String MARKER = ".cms-managed-yt-dlp";

    private ToolDistribution() {
    }

    static YouTubeSession openSession(Path directory) throws IOException {
        return CookieReceiver.listen(directory, 9696);
    }

    static boolean providerInstalled() {
        return PoTokenProvider.installed();
    }

    static void installProvider() throws IOException, InterruptedException {
        PoTokenProvider.install();
    }

    static boolean configureProvider(List<String> command) {
        return PoTokenProvider.configure(command);
    }

    static void install(String tool, String filename) throws IOException, InterruptedException {
        String repo = repository(tool);
        if (!filename.matches("[a-zA-Z0-9_.-]+") || !filename.startsWith(tool)) {
            throw new IOException("Invalid tool asset");
        }
        Path deps = dependencies();
        Files.createDirectories(deps);
        Path target = deps.resolve(binary(tool));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The tool already exists");
        }
        Path metadata = Files.createTempFile(deps, ".cms-release-", ".json");
        Path archive = Files.createTempFile(deps, ".cms-download-", ".part");
        Path ready = Files.createTempFile(deps, ".cms-tool-", ".part");
        try {
            download(URI.create("https://api.github.com/repos/" + repo + "/releases/latest"), metadata, 4 * 1024 * 1024);
            Asset asset = asset(JsonParser.parseString(Files.readString(metadata)).getAsJsonObject(), repo, filename);
            asset.downloadTo(archive);
            if (tool.equals("deno")) {
                unpack(archive, ready, binary(tool));
            } else {
                Files.copy(archive, ready, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!ready.toFile().setExecutable(true, true) || !Files.isExecutable(ready)) {
                throw new IOException("Could not make the tool executable");
            }
            dependencies();
            Files.move(ready, target);
            if (tool.equals("yt-dlp")) mark(target, deps);
        } finally {
            Files.deleteIfExists(metadata);
            Files.deleteIfExists(archive);
            Files.deleteIfExists(ready);
        }
    }

    static boolean managed(Path ytDlp) {
        try {
            return managed(ytDlp, dependencies());
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean managed(Path ytDlp, Path deps) throws IOException {
        Path marker = deps.resolve(MARKER);
        return ytDlp.toAbsolutePath().normalize().equals(deps.resolve(binary("yt-dlp")))
                && Files.isRegularFile(ytDlp, LinkOption.NOFOLLOW_LINKS)
                && !Files.isSymbolicLink(deps)
                && Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                && Files.size(marker) <= 66 && Files.readString(marker).strip().equals(hash(ytDlp));
    }

    static void update(Path ytDlp) throws IOException, InterruptedException {
        Path deps = dependencies();
        if (!managed(ytDlp, deps)) throw new IOException("The tool is not managed by Media Systems");
        Path backup = Files.createTempFile(deps, ".cms-yt-dlp-", ".backup");
        boolean changed = false;
        Process process = null;
        try {
            Files.copy(ytDlp, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            if (!managed(ytDlp, deps)) throw new IOException("The tool changed before updating");
            ProcessBuilder command = new ProcessBuilder(ytDlp.toString(), "--ignore-config", "--no-plugin-dirs",
                    "--no-remote-components", "-U");
            command.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            process = command.start();
            changed = true;
            if (!process.waitFor(180, TimeUnit.SECONDS)) {
                stop(process);
                throw new IOException("The tool update took too long");
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(ytDlp, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isExecutable(ytDlp)) {
                throw new IOException("The tool update failed");
            }
            mark(ytDlp, deps);
            changed = false;
        } finally {
            if (process != null && process.isAlive()) stop(process);
            if (changed) Files.move(backup, ytDlp, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(backup);
        }
    }

    private static void stop(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        boolean interrupted = false;
        while (process.isAlive()) {
            try {
                process.waitFor();
            } catch (InterruptedException stopping) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    static Path dependencies() throws IOException {
        Path deps = ClientFiles.DIR.resolve("deps").toAbsolutePath().normalize();
        if (Files.isSymbolicLink(deps)) throw new IOException("The tools directory is a symbolic link");
        return deps;
    }

    private static String binary(String tool) {
        return tool + (System.getProperty("os.name", "").startsWith("Windows") ? ".exe" : "");
    }

    private static String repository(String tool) throws IOException {
        return switch (tool) {
            case "yt-dlp" -> "yt-dlp/yt-dlp";
            case "deno" -> "denoland/deno";
            default -> throw new IOException("Unknown external tool");
        };
    }

    record Asset(URI uri, long size, String hash) {
        boolean matches(Path file) throws IOException {
            return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == size
                    && ToolDistribution.hash(file).equals(hash);
        }

        void downloadTo(Path file) throws IOException, InterruptedException {
            download(uri, file, size);
            if (!matches(file)) throw new IOException("The downloaded tool failed verification");
        }
    }

    static Asset asset(JsonObject release, String repo, String filename) throws IOException {
        try {
            return releaseAsset(release, repo, filename);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid tool release metadata", invalid);
        }
    }

    private static Asset releaseAsset(JsonObject release, String repo, String filename) throws IOException {
        if (!repo.equals("yt-dlp/yt-dlp") && !repo.equals("denoland/deno")) {
            throw new IOException("Unknown tool repository");
        }
        String tag = release.get("tag_name").getAsString();
        if (release.get("draft").getAsBoolean() || release.get("prerelease").getAsBoolean()) {
            throw new IOException("The tool release is not stable");
        }
        for (var value : release.getAsJsonArray("assets")) {
            JsonObject item = value.getAsJsonObject();
            if (!filename.equals(item.get("name").getAsString())) continue;
            URI uri = URI.create(item.get("browser_download_url").getAsString());
            String digest = item.get("digest").getAsString();
            long size = item.get("size").getAsLong();
            if (!uri.toString().equals("https://github.com/" + repo + "/releases/download/" + tag + "/" + filename)
                    || !digest.matches("sha256:[a-f0-9]{64}") || size <= 0 || size > MAX_DOWNLOAD) {
                throw new IOException("Invalid tool release asset");
            }
            return new Asset(uri, size, digest.substring(7));
        }
        throw new IOException("No tool release is available for this platform");
    }

    private static void download(URI source, Path output, long limit) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        URI uri = source;
        for (int redirects = 0; redirects < 6; redirects++) {
            if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getPort() != -1
                    || !Set.of("github.com", "api.github.com", "release-assets.githubusercontent.com",
                            "objects.githubusercontent.com").contains(uri.getHost())) {
                throw new IOException("Invalid tool download location");
            }
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Media-Systems/2.0.0");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing tool download redirect");
                    uri = uri.resolve(location);
                    continue;
                }
                if (status != 200 || connection.getContentLengthLong() > limit) {
                    throw new IOException("The tool download was unavailable");
                }
                try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(output)) {
                    transfer(in, out, limit, deadline);
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many tool download redirects");
    }

    static void unpack(Path archive, Path output, String name) throws IOException, InterruptedException {
        boolean found = false;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().equals(name) || entry.isDirectory()) {
                    throw new IOException("Unexpected file in the tool archive");
                }
                if (found) throw new IOException("Duplicate tool in the archive");
                try (OutputStream out = Files.newOutputStream(output)) {
                    transfer(zip, out, MAX_DOWNLOAD, System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
                }
                found = true;
            }
        }
        if (!found || Files.size(output) == 0) throw new IOException("The tool archive is empty");
    }

    private static void transfer(InputStream in, OutputStream out, long limit, long deadline)
            throws IOException, InterruptedException {
        byte[] buffer = new byte[65536];
        long total = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            total += n;
            if (total > limit || System.nanoTime() > deadline) throw new IOException("The tool download exceeded its limit");
            out.write(buffer, 0, n);
        }
    }

    private static void mark(Path tool, Path deps) throws IOException {
        Path temp = Files.createTempFile(deps, ".cms-owner-", ".part");
        try {
            Files.writeString(temp, hash(tool) + "\n", StandardCharsets.US_ASCII);
            Files.move(temp, deps.resolve(MARKER), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static String hash(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError(unavailable);
        }
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = input.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
