package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

import org.jetbrains.annotations.Nullable;

public class YouTubeSession {
    private static final Set<String> HOSTS = Set.of("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com");
    static final ReentrantLock ACCESS = new ReentrantLock(true);
    private static volatile YouTubeSession active;
    private static String failure = "";
    final Path file;
    volatile boolean closed;
    private Thread running;

    YouTubeSession(Path file) {
        this.file = file;
    }

    static Path directory() throws IOException {
        Path root = ClientFiles.DIR.toAbsolutePath().normalize();
        Path folder = root.resolve("cookie");
        if (Files.isSymbolicLink(root) || Files.isSymbolicLink(folder)) throw new IOException("Invalid cookie folder");
        return Files.createDirectories(folder);
    }

    static boolean writable(Path file) {
        return !Files.isSymbolicLink(file.getParent()) && !Files.isSymbolicLink(file.getParent().getParent())
                && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.isReadable(file) && Files.isWritable(file);
    }

    @FunctionalInterface
    interface Opener {
        YouTubeSession open() throws IOException;
    }

    static void update(boolean inWorld, boolean receive, Opener opener) {
        if (!inWorld || ToolDistribution.AUTOMATIC && !receive) {
            if (active != null || !failure.isEmpty()) stop();
        } else if (active == null && failure.isEmpty()) {
            try {
                active = opener.open();
            } catch (IOException | RuntimeException failed) {
                failure = ToolDistribution.AUTOMATIC ? "account.port" : "folder_error";
            }
        }
    }

    static void stop() {
        YouTubeSession session = active;
        active = null;
        failure = "";
        if (session != null) session.close();
    }

    static String status() {
        YouTubeSession session = active;
        return session == null ? failure : session.state();
    }

    boolean ready() {
        return !closed && writable(file);
    }

    String state() {
        if (!ToolDistribution.AUTOMATIC && Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return "";
        return ready() ? "account.ready" : "account.missing";
    }

    @Nullable
    public static YouTubeSession forPlayback(URI page) {
        YouTubeSession session = active;
        return session != null && video(page) && session.ready() ? session : null;
    }

    public static boolean video(URI page) {
        if (!"https".equalsIgnoreCase(page.getScheme()) || page.getHost() == null || page.getRawUserInfo() != null
                || page.getPort() != -1 && page.getPort() != 443) return false;
        String host = page.getHost().toLowerCase(Locale.ROOT);
        String path = page.getRawPath();
        if (host.equals("youtu.be")) return path.matches("/[a-zA-Z0-9_-]{11}/?");
        if (!HOSTS.contains(host)) return false;
        if (path.matches("/(?:shorts|live|embed)/[a-zA-Z0-9_-]{11}/?")) return true;
        if (!path.equals("/watch") || page.getRawQuery() == null) return false;
        for (String parameter : page.getRawQuery().split("&")) {
            if (parameter.matches("v=[a-zA-Z0-9_-]{11}")) return true;
        }
        return false;
    }

    @FunctionalInterface
    public interface Playback {
        String run(Path file) throws IOException, InterruptedException;
    }

    /** Serialize writeback even when the same file is reopened immediately after leaving a world. */
    public final String use(Playback playback) throws IOException, InterruptedException {
        ACCESS.lockInterruptibly();
        try {
            synchronized (this) {
                if (!ready()) throw new IOException("YouTube session unavailable");
                running = Thread.currentThread();
            }
            String result = playback.run(file);
            if (closed) throw new IOException("YouTube session ended");
            return result;
        } finally {
            synchronized (this) {
                running = null;
            }
            ACCESS.unlock();
        }
    }

    synchronized void close() {
        closed = true;
        if (running != null) running.interrupt();
    }
}
