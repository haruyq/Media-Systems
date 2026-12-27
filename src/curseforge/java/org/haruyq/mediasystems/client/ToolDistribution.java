package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.nio.file.Path;

final class ToolDistribution {
    static final boolean AUTOMATIC = false;

    private ToolDistribution() {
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
