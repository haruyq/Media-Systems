package org.haruyq.mediasystems.client;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.haruyq.mediasystems.MediaSystems;
import org.haruyq.mediasystems.platform.MsClientEvents;
import org.haruyq.mediasystems.platform.MsThreads;

import org.jetbrains.annotations.Nullable;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public final class ToolSetup {
    static final String YT = "yt-dlp";
    static final String DENO = "deno";
    private static final Path DEPS = ClientFiles.DIR.resolve("deps");
    private static final Path VERSION = ClientFiles.DIR.resolve(".yt-dlp-version");
    private static volatile Tool yt = Tool.MISSING;
    private static volatile Tool deno = Tool.MISSING;
    private static volatile String latest = "";
    private static volatile Component status = Component.empty();
    private static volatile boolean busy;
    private static boolean started;
    private static boolean prompted;
    private static boolean checkedPlayback;
    private static long nextScan;

    private ToolSetup() {
    }

    public static void register() {
        MsClientEvents.onClientTickPost(ToolSetup::tick);
        MsClientEvents.onClientLoggingOut(YouTubeSession::stop);
        MsClientEvents.onRegisterClientCommands(dispatcher -> {
            for (String root : List.of(MediaSystems.COMMAND, MediaSystems.LEGACY_COMMAND)) {
                dispatcher.register(Commands.literal(root).then(Commands.literal("tools").executes(context -> {
                    Minecraft.getInstance().tell(() -> open(null));
                    return 1;
                })));
            }
        });
    }

    public static void open(@Nullable Screen parent) {
        Minecraft.getInstance().setScreen(ToolSetupScreen.settings(parent));
        rescan();
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientConfig.isLoaded()) return;
        YouTubeSession.update(mc.player != null, autoReceive(), () -> ToolDistribution.openSession(YouTubeSession.directory()));
        if (mc.getOverlay() != null) return;
        if (!started && (mc.screen instanceof TitleScreen || mc.player != null)) {
            started = true;
            prompted = mc.player != null;
            run(() -> {
                try {
                    Files.createDirectories(DEPS);
                    if (!ToolDistribution.AUTOMATIC) YouTubeSession.directory();
                } catch (IOException failed) {
                    status = text("folder_error");
                }
                yt = Tool.MISSING.detect(YT, false);
                deno = Tool.MISSING.detect(DENO, false);
                if (yt.file() != null && automaticUpdates() && !prompted) {
                    update();
                } else if (!suppressed() && !yt.version().isEmpty() && !yt.version().equals("?") && deno.file() != null) {
                    latest = ToolVersions.latest();
                }
                if (providerEnabled() && !ToolDistribution.providerInstalled()) installProvider();
            });
        }
        if (!started || busy) return;
        if (ExternalTools.used && !checkedPlayback) {
            checkedPlayback = true;
            if (yt.version().equals("?") && !suppressed()) {
                run(() -> yt = Tool.MISSING.detect(YT, true));
                return;
            }
        }
        if (!prompted && mc.screen instanceof TitleScreen title) {
            prompted = true;
            if (!suppressed()) {
                if (yt.file() == null || deno.file() == null) {
                    mc.setScreen(ToolSetupScreen.prompt(title));
                } else if (newer() && !latest.equals(ClientConfig.SKIPPED_YT_DLP_VERSION.get())) {
                    mc.setScreen(ToolSetupScreen.update(title));
                }
            }
        }
        if (mc.screen instanceof ToolSetupScreen screen && screen.settings() && System.nanoTime() - nextScan >= 0) {
            nextScan = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            run(ToolSetup::scan);
        }
    }

    private record Tool(@Nullable Path file, long modified, String version, boolean managed) {
        static final Tool MISSING = new Tool(null, 0, "", false);

        Tool detect(String name, boolean probe) throws InterruptedException {
            String configured = configured(name);
            Path path = ExternalTools.locate(name, configured);
            if (path == null) return MISSING;
            long time = path.toFile().lastModified();
            boolean own = ToolDistribution.AUTOMATIC && name.equals(YT) && configured.isBlank();
            if (path.equals(file) && time == modified && (own || !managed)) return this;
            String version = probe ? ToolVersions.read(name, path) : "?";
            if (name.equals(YT)) {
                if (probe) ToolVersions.remember(VERSION, path, version);
                else version = ToolVersions.cached(VERSION, path);
            }
            return new Tool(path, time, version, own && ToolDistribution.managed(path));
        }
    }

    private static String configured(String tool) {
        return ExternalTools.override(tool, (tool.equals(YT) ? ClientConfig.YT_DLP_PATH : ClientConfig.DENO_PATH).get());
    }

    private static void scan() throws InterruptedException {
        yt = yt.detect(YT, true);
        deno = deno.detect(DENO, true);
    }

    static void rescan() {
        run(() -> {
            status = text("checking");
            yt = Tool.MISSING.detect(YT, true);
            deno = Tool.MISSING.detect(DENO, true);
            status = Component.empty();
        });
    }

    static void install(boolean autoUpdates) {
        if (ToolDistribution.AUTOMATIC) {
            run(() -> {
                Component failure = null;
                for (String tool : List.of(YT, DENO)) {
                    String override = configured(tool);
                    if (ExternalTools.locate(tool, override) != null) continue;
                    if (!override.isBlank() || filename(tool).isEmpty()) {
                        failure = text("manual", tool);
                        continue;
                    }
                    status = text("installing", tool);
                    try {
                        ToolDistribution.install(tool, filename(tool));
                    } catch (IOException | RuntimeException failed) {
                        failure = text("failed", tool);
                    }
                }
                yt = Tool.MISSING.detect(YT, true);
                deno = Tool.MISSING.detect(DENO, true);
                if (managed()) Minecraft.getInstance().execute(() -> automaticUpdates(autoUpdates));
                status = failure == null ? text("installed") : failure;
            });
        }
    }

    private static void update() throws InterruptedException {
        if (ToolDistribution.AUTOMATIC && ExternalTools.USE.writeLock().tryLock()) {
            try {
                Path stamp = DEPS.resolve(".yt-dlp-check");
                if (!ToolVersions.due(stamp, System.currentTimeMillis()) || !configured(YT).isBlank()
                        || !automaticUpdates() || !ToolDistribution.managed(yt.file())) return;
                status = text("updating");
                Files.move(Files.createTempFile(DEPS, ".yt-dlp-check-", ".tmp"), stamp, StandardCopyOption.REPLACE_EXISTING);
                ToolDistribution.update(yt.file());
                yt = Tool.MISSING.detect(YT, true);
                status = Component.empty();
            } catch (IOException | RuntimeException failed) {
                status = text("failed", YT);
                latest = ToolVersions.latest();
            } finally {
                ExternalTools.USE.writeLock().unlock();
            }
        }
    }

    @FunctionalInterface
    private interface Work {
        void perform() throws InterruptedException;
    }

    private static void run(Work work) {
        if (busy) return;
        busy = true;
        MsThreads.startDaemon("CMS video tools", () -> {
            try {
                work.perform();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException failed) {
                status = text("failed", YT);
            } finally {
                busy = false;
            }
        });
    }

    static void openFolder(boolean cookies) {
        try {
            Path folder = cookies ? YouTubeSession.directory() : Files.createDirectories(DEPS);
            Util.getPlatform().openFile(folder.toFile());
        } catch (IOException | RuntimeException unavailable) {
            status = text("folder_error");
        }
    }

    static boolean autoReceive() {
        return ToolDistribution.AUTOMATIC && ClientConfig.AUTO_RECEIVE_YOUTUBE_COOKIES.getAsBoolean();
    }

    static void toggleReceiver() {
        if (!ToolDistribution.AUTOMATIC) return;
        boolean enabled = !autoReceive();
        if (!enabled) YouTubeSession.stop();
        ClientConfig.AUTO_RECEIVE_YOUTUBE_COOKIES.set(enabled);
        ClientConfig.AUTO_RECEIVE_YOUTUBE_COOKIES.save();
    }

    static void sessionError() {
        status = text("account.error");
    }

    static boolean providerEnabled() {
        return ToolDistribution.AUTOMATIC && ClientConfig.PO_TOKEN_PROVIDER.getAsBoolean();
    }

    static void toggleProvider() {
        if (!ToolDistribution.AUTOMATIC) return;
        if (providerEnabled()) setProvider(false);
        else run(ToolSetup::installProvider);
    }

    private static void installProvider() throws InterruptedException {
        status = text("installing", "PO Token Provider");
        try {
            ToolDistribution.installProvider();
            Minecraft.getInstance().execute(() -> setProvider(true));
        } catch (IOException | RuntimeException failed) {
            status = text("failed", "PO Token Provider");
        }
    }

    private static void setProvider(boolean enabled) {
        ClientConfig.PO_TOKEN_PROVIDER.set(enabled);
        ClientConfig.PO_TOKEN_PROVIDER.save();
        status = Component.empty();
    }

    public static void configureProvider(URI page, List<String> command) {
        if (ToolDistribution.AUTOMATIC && YouTubeSession.video(page) && providerEnabled()
                && !ToolDistribution.configureProvider(command)) {
            status = text("failed", "PO Token Provider");
        }
    }

    static void openReleases(String tool) {
        URI page = URI.create(tool.equals(YT) ? "https://github.com/yt-dlp/yt-dlp/releases/latest"
                : "https://github.com/denoland/deno/releases/latest");
        Util.getPlatform().openUri(page);
    }

    static String platform() {
        return ExternalTools.platform();
    }

    static String filename(String tool) {
        return ExternalTools.filename(tool, platform());
    }

    static String version(String tool) {
        return (tool.equals(YT) ? yt : deno).version();
    }

    static boolean managed() {
        return yt.managed();
    }

    static String latest() {
        return latest;
    }

    static boolean newer() {
        return ToolVersions.newer(yt.version(), latest);
    }

    static boolean suppressed() {
        return !ClientConfig.VIDEO_TOOLS_PROMPT.getAsBoolean();
    }

    static void never() {
        ClientConfig.VIDEO_TOOLS_PROMPT.set(false);
        ClientConfig.VIDEO_TOOLS_PROMPT.save();
    }

    static void enablePrompt() {
        ClientConfig.VIDEO_TOOLS_PROMPT.set(true);
        ClientConfig.VIDEO_TOOLS_PROMPT.save();
    }

    static void skip() {
        ClientConfig.SKIPPED_YT_DLP_VERSION.set(latest);
        ClientConfig.SKIPPED_YT_DLP_VERSION.save();
    }

    static boolean automaticUpdates() {
        return ToolDistribution.AUTOMATIC && managed() && ClientConfig.AUTO_UPDATE_YT_DLP.getAsBoolean();
    }

    static void automaticUpdates(boolean enabled) {
        if (ToolDistribution.AUTOMATIC && managed()) {
            ClientConfig.AUTO_UPDATE_YT_DLP.set(enabled);
            ClientConfig.AUTO_UPDATE_YT_DLP.save();
        }
    }

    static boolean busy() {
        return busy;
    }

    static Component status() {
        return status;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("media_systems.tools." + key, args);
    }
}
