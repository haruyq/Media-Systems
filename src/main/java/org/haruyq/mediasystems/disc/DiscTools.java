package org.haruyq.mediasystems.disc;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.haruyq.mediasystems.client.ExternalTools;

public final class DiscTools {
    public record Installed(String ffmpeg, String ffprobe) {}

    private DiscTools() {
    }

    public static Installed ensure(Path directory, String ffmpeg, String ffprobe, Runnable downloading) throws IOException {
        return new Installed(ffmpeg(directory, ffmpeg), tool(directory, "ffprobe", ffprobe));
    }

    public static String ffmpeg(Path directory, String configured) throws IOException {
        return tool(directory, "ffmpeg", configured);
    }

    private static String tool(Path directory, String name, String configured) throws IOException {
        try {
            if (Path.of(configured).toAbsolutePath().normalize().startsWith(directory.toAbsolutePath().normalize())) {
                configured = name;
            }
        } catch (InvalidPathException invalid) {
            throw new IOException("Invalid path for " + name, invalid);
        }
        return ExternalTools.require(name, configured, "ffmpeg.org").toString();
    }
}
