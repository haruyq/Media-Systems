package org.haruyq.mediasystems.client;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.jetbrains.annotations.Nullable;

public final class ExternalTools {
    private ExternalTools() {
    }

    public static Path require(String name, String configured, String source) throws IOException {
        Path file = find(name, configured, System.getenv("PATH"));
        if (file == null) {
            throw new IOException("Install " + name + " from " + source + " and check its path");
        }
        return file;
    }

    @Nullable
    static Path find(String name, String configured, @Nullable String path) {
        if (!configured.isBlank() && !configured.equals(name)) {
            try {
                Path file = Path.of(configured);
                return available(file) ? file : null;
            } catch (InvalidPathException invalid) {
                return null;
            }
        }
        if (path != null) {
            String binary = File.separatorChar == '\\' ? name + ".exe" : name;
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

    private static boolean available(Path file) {
        return file.isAbsolute() && Files.isRegularFile(file) && Files.isExecutable(file);
    }
}
