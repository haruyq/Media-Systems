package org.haruyq.mediasystems.client;

import java.util.ArrayList;
import java.util.List;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class ToolSetupScreen extends Screen {
    private enum Page {
        PROMPT, SETTINGS, UPDATE
    }

    private record Text(Component value, int top, int color) {
    }

    private record Control(AbstractWidget widget, int top, boolean idle) {
    }

    @Nullable
    private final Screen parent;
    private final Page page;
    private final List<Text> lines = new ArrayList<>();
    private final List<Control> controls = new ArrayList<>();
    private boolean autoUpdates;
    private int scroll;
    private int contentHeight;
    private String state = "";
    private Button rescan;
    private Checkbox updates;
    private Button proceed;

    static ToolSetupScreen prompt(Screen parent) {
        return new ToolSetupScreen(parent, Page.PROMPT);
    }

    static ToolSetupScreen settings(@Nullable Screen parent) {
        return new ToolSetupScreen(parent, Page.SETTINGS);
    }

    static ToolSetupScreen update(Screen parent) {
        return new ToolSetupScreen(parent, Page.UPDATE);
    }

    private ToolSetupScreen(@Nullable Screen parent, Page page) {
        super(Component.translatable("media_systems.tools.title"));
        this.parent = parent;
        this.page = page;
        autoUpdates = ToolSetup.automaticUpdates();
    }

    boolean settings() {
        return page == Page.SETTINGS;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("media_systems.tools." + key, args);
    }

    private int wide() {
        return Math.min(360, width - 32);
    }

    private int left() {
        return (width - wide()) / 2;
    }

    private int top() {
        return page == Page.SETTINGS ? 60 : 36;
    }

    private int bottom() {
        return height - (page == Page.SETTINGS ? 64 : 82);
    }

    @Override
    protected void init() {
        lines.clear();
        controls.clear();
        rescan = null;
        updates = null;
        proceed = null;
        int y = 0;
        if (page == Page.PROMPT) {
            y = line(text(ToolDistribution.AUTOMATIC ? "prompt.github" : "prompt.manual"), y, 0xFFFFFF) + 8;
            y = line(text("disclaimer"), y, 0xAAAAAA) + 8;
            if (ToolDistribution.AUTOMATIC) {
                toggle(y, false);
                y += 26;
            }
            int half = (wide() - 6) / 2;
            proceed = addRenderableWidget(Button.builder(CommonComponents.GUI_YES, b -> {
                ToolSetupScreen next = settings(parent);
                next.autoUpdates = autoUpdates;
                minecraft.setScreen(next);
                if (ToolDistribution.AUTOMATIC) ToolSetup.install(autoUpdates);
                else ToolSetup.rescan();
            }).bounds(left(), height - 72, half, 20).build());
            addRenderableWidget(Button.builder(CommonComponents.GUI_NO, b -> onClose())
                    .bounds(left() + half + 6, height - 72, wide() - half - 6, 20).build());
            addRenderableWidget(Button.builder(text("never"), b -> {
                ToolSetup.never();
                onClose();
            }).bounds(left(), height - 46, wide(), 20).build());
        } else if (page == Page.SETTINGS) {
            String platform = ToolSetup.platform();
            y = line(platform.isEmpty() ? text("unsupported") : text("platform", platform), y, 0xAAAAAA) + 8;
            y = tool(ToolSetup.YT, y);
            y = tool(ToolSetup.DENO, y);
            if (ToolDistribution.AUTOMATIC) {
                if (ToolSetup.version(ToolSetup.YT).isEmpty() || ToolSetup.version(ToolSetup.DENO).isEmpty()) {
                    action(text("install"), y, b -> ToolSetup.install(autoUpdates), true);
                    y += 26;
                }
                toggle(y, true);
                y += 26;
            }
            y = line(text("instructions"), y, 0xAAAAAA) + 6;
            y = line(text("disclaimer"), y, 0xAAAAAA) + 8;
            if (ToolDistribution.AUTOMATIC) {
                y = line(text("provider.help"), y, 0xAAAAAA) + 6;
                action(text(ToolSetup.providerEnabled() ? "provider.disable"
                        : ToolDistribution.providerInstalled() ? "provider.enable" : "provider.install"),
                        y, b -> ToolSetup.toggleProvider(), true);
                y += 28;
            } else {
                y = line(text("account.manual"), y, 0xAAAAAA) + 6;
                action(text("account.folder"), y, b -> ToolSetup.openFolder(true), false);
                y += 28;
            }
            if (minecraft.player != null) {
                if (ToolDistribution.AUTOMATIC) y = line(text("account.extension"), y, 0xAAAAAA) + 6;
                y = line(text("account.warning"), y, 0xFFAA55) + 6;
                String account = YouTubeSession.status();
                if (!account.isEmpty()) y = line(text(account), y, account.equals("account.ready") ? 0xAAFFAA : 0xFFAA55) + 4;
                String enable = ToolDistribution.AUTOMATIC ? "account.receive" : "account.enable";
                String disable = ToolDistribution.AUTOMATIC ? "account.stop" : "account.disable";
                action(text(YouTubeSession.enabled() ? disable : enable), y, b -> ToolSetup.toggleSession(), false);
                y += 28;
            }
            if (ToolSetup.suppressed()) {
                action(text("enable_prompt"), y, b -> ToolSetup.enablePrompt(), false);
                y += 26;
            }
            int half = (wide() - 6) / 2;
            addRenderableWidget(Button.builder(text("folder"), b -> ToolSetup.openFolder(false))
                    .bounds(left(), height - 54, half, 20).build());
            rescan = addRenderableWidget(Button.builder(text("rescan"), b -> ToolSetup.rescan())
                    .bounds(left() + half + 6, height - 54, wide() - half - 6, 20).build());
            addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                    .bounds(left(), height - 28, wide(), 20).build());
        } else {
            y = line(text("new_version", ToolSetup.version(ToolSetup.YT), ToolSetup.latest()), y, 0xFFFFFF) + 8;
            y = line(text("update_help"), y, 0xAAAAAA) + 8;
            action(text("official", ToolSetup.YT), y, b -> ToolSetup.openReleases(ToolSetup.YT), false);
            y += 26;
            int half = (wide() - 6) / 2;
            addRenderableWidget(Button.builder(text("later"), b -> onClose())
                    .bounds(left(), height - 72, half, 20).build());
            addRenderableWidget(Button.builder(text("skip_version"), b -> {
                ToolSetup.skip();
                onClose();
            }).bounds(left() + half + 6, height - 72, wide() - half - 6, 20).build());
            addRenderableWidget(Button.builder(text("settings"), b -> ToolSetup.open(parent))
                    .bounds(left(), height - 46, wide(), 20).build());
        }
        contentHeight = y;
        state = state();
        position();
        updateButtons();
    }

    private int tool(String name, int y) {
        String version = ToolSetup.version(name);
        Component status = version.isEmpty() ? text("missing") : version.equals("?") ? text("detected") : Component.literal(version);
        y = line(Component.literal(name + "  ").append(status), y, version.isEmpty() ? 0xFFAA55 : 0xAAFFAA) + 3;
        String filename = ToolSetup.filename(name);
        y = line(filename.isEmpty() ? text("unsupported") : text("recommended", filename), y, 0xAAAAAA) + 4;
        action(text("official", name), y, b -> ToolSetup.openReleases(name), false);
        return y + 28;
    }

    private int line(Component value, int y, int color) {
        if (value.getString().isEmpty()) return y;
        lines.add(new Text(value, y, color));
        return y + font.split(value, wide()).size() * font.lineHeight;
    }

    private void action(Component label, int y, Button.OnPress click, boolean idle) {
        Button button = addRenderableWidget(Button.builder(label, click).bounds(left(), y + top(), wide(), 20).build());
        controls.add(new Control(button, y, idle));
    }

    private void toggle(int y, boolean save) {
        boolean allowed = ToolSetup.managed() || ToolSetup.version(ToolSetup.YT).isEmpty();
        //? if >=1.21 {
        updates = addRenderableWidget(Checkbox.builder(text("updates"), font).pos(left(), y + top())
                .maxWidth(wide() - 21).selected(autoUpdates).onValueChange((checkbox, selected) -> {
                    autoUpdates = selected;
                    if (save && ToolSetup.managed()) ToolSetup.automaticUpdates(selected);
                }).build());
        //? } else {
        /*updates = addRenderableWidget(new Checkbox(left(), y + top(), wide(), 20, text("updates"), autoUpdates) {
            @Override
            public void onPress() {
                super.onPress();
                autoUpdates = selected();
                if (save && ToolSetup.managed()) ToolSetup.automaticUpdates(autoUpdates);
            }
        });
        *///? }
        updates.setTooltip(Tooltip.create(text(allowed ? "updates_help" : "updates_external")));
        controls.add(new Control(updates, y, true));
        updates.active = allowed;
    }

    private String state() {
        return ToolSetup.version(ToolSetup.YT) + "\n" + ToolSetup.version(ToolSetup.DENO) + "\n"
                + ToolSetup.status().getString() + "\n" + ToolSetup.managed() + ToolSetup.suppressed()
                + ToolSetup.providerEnabled() + YouTubeSession.status();
    }

    private void position() {
        scroll = Mth.clamp(scroll, 0, Math.max(0, contentHeight - (bottom() - top())));
        for (Control control : controls) {
            int y = top() + control.top() - scroll;
            control.widget().setY(y);
            control.widget().visible = y >= top() && y + control.widget().getHeight() <= bottom();
        }
    }

    @Override
    public void tick() {
        if (!state().equals(state)) rebuildWidgets();
        updateButtons();
    }

    private void updateButtons() {
        if (rescan != null) rescan.active = !ToolSetup.busy();
        if (proceed != null && ToolDistribution.AUTOMATIC) proceed.active = !ToolSetup.busy();
        for (Control control : controls) {
            if (control.idle()) control.widget().active = !ToolSetup.busy();
        }
        if (updates != null) {
            updates.active = !ToolSetup.busy() && (ToolSetup.managed()
                    || ToolSetup.version(ToolSetup.YT).isEmpty());
        }
    }

    //? if >=1.21 {
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
    //? } else {
    /*@Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
    *///? }
        if (mouseY >= top() && mouseY < bottom() && contentHeight > bottom() - top() && scrollY != 0) {
            scroll -= (int) (scrollY * 24);
            position();
            return true;
        }
        //? if >=1.21 {
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        //? } else {
        /*return super.mouseScrolled(mouseX, mouseY, scrollY);
        *///? }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_PAGE_UP || keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
            scroll += (keyCode == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * Math.max(24, bottom() - top() - 12);
            position();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        //? if <1.21 {
        /*renderBackground(graphics);
        *///? }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (page == Page.SETTINGS) {
            var status = font.split(ToolSetup.status(), wide());
            for (int i = 0; i < Math.min(2, status.size()); i++) {
                graphics.drawString(font, status.get(i), left(), 28 + i * font.lineHeight, 0xFFFFFF);
            }
        }
        graphics.drawCenteredString(font, title, width / 2, 14, 0xFFFFFF);
        graphics.enableScissor(left(), top(), left() + wide(), bottom());
        for (Text line : lines) {
            graphics.drawWordWrap(font, line.value(), left(), top() + line.top() - scroll, wide(), line.color());
        }
        graphics.disableScissor();
        int space = bottom() - top();
        if (contentHeight > space) {
            int thumb = Math.max(12, space * space / contentHeight);
            int y = top() + (space - thumb) * scroll / (contentHeight - space);
            graphics.fill(left() + wide() + 4, top(), left() + wide() + 6, bottom(), 0xFF404040);
            graphics.fill(left() + wide() + 4, y, left() + wide() + 6, y + thumb, 0xFFAAAAAA);
        }
    }
}
