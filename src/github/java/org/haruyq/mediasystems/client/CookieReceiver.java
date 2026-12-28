package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.haruyq.mediasystems.platform.MsThreads;

import org.jetbrains.annotations.Nullable;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A VRCVideoCacher Cookies Exporter session, local to this world while automatic reception is enabled. */
final class CookieReceiver extends YouTubeSession {
    private static final String PATH = "/api/youtube-cookies";
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    final HttpServer server;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2), MsThreads.daemonFactory("CMS YouTube import"));
    private volatile String state = "account.waiting";
    private String origin;

    private CookieReceiver(Path file, HttpServer server) {
        super(file);
        this.server = server;
    }

    static CookieReceiver listen(Path directory, int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 4);
        try {
            Path file = Files.createTempFile(directory, ".youtube-", ".txt");
            file.toFile().deleteOnExit();
            CookieReceiver receiver = new CookieReceiver(file, server);
            server.createContext(PATH, receiver::handle);
            server.setExecutor(receiver.worker);
            try {
                MsThreads.startDaemon("CMS YouTube receiver", server::start).join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                receiver.close();
                throw new IOException("YouTube receiver startup interrupted");
            }
            return receiver;
        } catch (IOException | RuntimeException failed) {
            server.stop(0);
            throw failed;
        }
    }

    @Override
    boolean ready() {
        return state.equals("account.ready") && super.ready();
    }

    @Override
    String state() {
        return state.equals("account.ready") ? super.state() : state;
    }

    @Override
    void close() {
        super.close();
        server.stop(0);
        worker.shutdownNow();
        if (ACCESS.tryLock()) {
            try {
                clear();
            } finally {
                ACCESS.unlock();
            }
        } else {
            MsThreads.startDaemon("CMS YouTube cleanup", () -> {
                ACCESS.lock();
                try {
                    clear();
                } finally {
                    ACCESS.unlock();
                }
            });
        }
    }

    private void clear() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException failed) {
            ToolSetup.sessionError();
        }
    }

    static boolean exporter(@Nullable String origin) {
        // Firefox assigns a different extension UUID in each profile.
        return "chrome-extension://kfgelknbegappcajiflgfbjbdpbpokge".equals(origin)
                || origin != null && origin.matches("moz-extension://[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders();
            String from = headers.getFirst("Origin");
            String type = headers.getFirst("Content-Type");
            String host = "127.0.0.1:" + server.getAddress().getPort();
            if (!exchange.getRequestMethod().equals("POST") || !PATH.equals(exchange.getRequestURI().toString())
                    || !host.equals(headers.getFirst("Host")) || !exporter(from) || origin != null && !origin.equals(from)
                    || type == null || !type.split(";", 2)[0].equals("text/plain")) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            String cookies = body.length > MAX_BODY_BYTES ? null : youtubeOnly(new String(body, StandardCharsets.UTF_8));
            if (cookies == null) {
                exchange.sendResponseHeaders(body.length > MAX_BODY_BYTES ? 413 : 400, -1);
                return;
            }
            try {
                save(cookies);
                origin = from;
            } catch (IOException failed) {
                state = "account.error";
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            exchange.sendResponseHeaders(200, -1);
        }
    }

    private void save(String cookies) throws IOException {
        ACCESS.lock();
        try {
            if (closed || !writable(file)) throw new IOException("YouTube session unavailable");
            Path temp = Files.createTempFile(file.getParent(), ".youtube-", ".part");
            try {
                Files.writeString(temp, cookies);
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                state = "account.ready";
            } finally {
                Files.deleteIfExists(temp);
            }
        } finally {
            ACCESS.unlock();
        }
    }

    @Nullable
    static String youtubeOnly(String text) {
        if (!text.startsWith("# Netscape HTTP Cookie File") || text.indexOf('\0') >= 0) return null;
        StringBuilder out = new StringBuilder("# Netscape HTTP Cookie File\n");
        int kept = 0;
        for (String line : text.split("\\R")) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = line.split("\t", -1);
            if (fields.length != 7 || !fields[2].startsWith("/") || !fields[4].matches("[0-9]+")
                    || fields[5].isEmpty()) return null;
            if (fields[0].toLowerCase(Locale.ROOT).matches("\\.?(?:[a-z0-9-]+\\.)*youtube\\.com")) {
                out.append(line).append('\n');
                kept++;
            }
        }
        return kept == 0 ? null : out.toString();
    }
}
