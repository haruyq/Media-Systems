package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

final class ToolDistribution {
    static final boolean AUTOMATIC = false;

    private ToolDistribution() {
    }

    static YouTubeSession openSession(Path directory) throws IOException {
        Path file = directory.resolve("cookies.txt");
        if (!YouTubeSession.writable(file)) throw new IOException("Missing writable cookies.txt");
        return new YouTubeSession(file);
    }

    static boolean providerInstalled() {
        return false;
    }

    static void installProvider() throws IOException, InterruptedException {
        throw new UnsupportedOperationException();
    }

    static boolean configureProvider(List<String> command) {
        return false;
    }

    static boolean managed(Path file) {
        return false;
    }

    static void install(String tool, String filename) throws IOException, InterruptedException {
        throw new UnsupportedOperationException();
    }

    static void update(Path file) throws IOException, InterruptedException {
        throw new UnsupportedOperationException();
    }
}
