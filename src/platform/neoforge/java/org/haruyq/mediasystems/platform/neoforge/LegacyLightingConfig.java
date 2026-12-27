package org.haruyq.mediasystems.platform.neoforge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.haruyq.mediasystems.ServerConfig;

import com.electronwill.nightconfig.toml.TomlFormat;
import com.mojang.logging.LogUtils;

public final class LegacyLightingConfig {
    private static final String LEGACY = "create_large_lights-server.toml";

    private LegacyLightingConfig() {
    }

    public static void migrate(Path global, Path world) {
        Path shared = global.resolve(ServerConfig.FILE);
        Path local = world.resolve(ServerConfig.FILE);
        Path legacy = global.resolve(LEGACY);
        Path override = world.resolve(LEGACY);
        if (Files.isRegularFile(override)) {
            migrateFile(override, local, shared);
        } else if (Files.isRegularFile(local)) {
            migrateFile(legacy, local, local);
        }
        migrateFile(legacy, shared, shared);
    }

    private static void migrateFile(Path legacy, Path target, Path fallback) {
        if (!Files.isRegularFile(legacy)) {
            return;
        }
        try {
            var parser = TomlFormat.instance().createParser();
            Path source = Files.isRegularFile(target) ? target : fallback;
            String contents = Files.isRegularFile(source) ? Files.readString(source) : "";
            var config = parser.parse(contents);
            if (source.equals(target) && config.contains("realLight")) {
                return;
            }
            if (!(parser.parse(Files.readString(legacy)).get("realLight") instanceof Boolean enabled)) {
                return;
            }
            config.set("realLight", enabled);
            Path temp = Files.createTempFile(target.getParent(), "cms-server-", ".tmp");
            try {
                Files.writeString(temp, TomlFormat.instance().createWriter().writeToString(config));
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException e) {
            LogUtils.getLogger().warn("Could not import realLight from {}", legacy, e);
        }
    }
}
