package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

import org.jetbrains.annotations.Nullable;

import com.sun.jna.Library;
import com.sun.jna.Native;

/** Extracts only the libraries needed on this client. Each build has its own immutable directory. */
public final class NativeLibraries {
    private static final Map<String, Path> READY = new HashMap<>();
    private static final String PLATFORM = platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));

    private NativeLibraries() {
    }

    @Nullable
    public static String platform(String osName, String osArch) {
        String os = osName.toLowerCase(Locale.ROOT);
        String system = os.startsWith("windows") ? "windows" : os.startsWith("mac") ? "macos"
                : os.startsWith("linux") ? "linux" : null;
        String arch = switch (osArch.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "aarch64";
            default -> null;
        };
        return system == null || arch == null ? null : system + "-" + arch;
    }

    public static <T extends Library> T load(String group, String name, Class<T> type) throws IOException {
        Path file = directory(group).resolve(System.mapLibraryName(name));
        try {
            return Native.load(file.toString(), type, Map.of(Library.OPTION_STRING_ENCODING, StandardCharsets.UTF_8.name()));
        } catch (LinkageError | RuntimeException failed) {
            throw new IOException("Could not load " + file, failed);
        }
    }

    public static synchronized Path directory(String group) throws IOException {
        Path ready = READY.get(group);
        if (ready != null) return ready;
        if (PLATFORM == null) throw new IOException("Unsupported media platform");
        String prefix = "/media_systems/natives/" + PLATFORM + "/" + group + "/";
        byte[] manifest;
        try (InputStream in = resource(prefix + "SHA256SUMS")) {
            manifest = in.readAllBytes();
        }
        Path root = ClientFiles.DIR.toAbsolutePath().normalize().resolve("natives").resolve(PLATFORM)
                .resolve(HexFormat.of().formatHex(digest().digest(manifest), 0, 16)).resolve(group);
        for (String line : new String(manifest, StandardCharsets.UTF_8).lines().toList()) {
            if (line.length() <= 66 || !line.startsWith("  ", 64)) throw new IOException("Invalid media library index");
            String name = line.substring(66);
            Path target = root.resolve(name).normalize();
            if (!target.startsWith(root) || name.contains("\\") || name.contains("..")) throw new IOException("Invalid library path");
            String hash = line.substring(0, 64);
            if (matches(target, hash)) continue;
            Files.createDirectories(target.getParent());
            Path temp = Files.createTempFile(target.getParent(), "cms", ".part");
            try (InputStream in = resource(prefix + name)) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                if (!matches(temp, hash)) throw new IOException("Incorrect checksum for " + name);
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException busy) {
                    if (!matches(target, hash)) throw busy;
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        READY.put(group, root);
        return root;
    }

    private static InputStream resource(String path) throws IOException {
        InputStream in = NativeLibraries.class.getResourceAsStream(path);
        if (in == null) throw new IOException("Missing bundled library resource " + path);
        return in;
    }

    private static boolean matches(Path file, String hash) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        MessageDigest digest = digest();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest()).equals(hash);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError(unavailable);
        }
    }
}
