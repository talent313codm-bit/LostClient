package com.lost.fps;

import net.minecraft.client.CloudStatus;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Lost FPS menu (press K). */
public class MenuScreen extends Screen {
    private static final int W = 240;
    private static final int H = 240;
    private final LostFps mod;

    MenuScreen(LostFps mod) {
        super(Component.literal("Lost FPS"));
        this.mod = mod;
    }

    @Override
    protected void init() {
        Options o = minecraft.options;
        int left = width / 2 - W / 2 + 10;
        int right = width / 2 + 3;
        int top = height / 2 - H / 2 + 28;
        int half = W / 2 - 13;

        button("FPS Boost: " + onOff(LostFps.boost), left, top, W - 20, () -> mod.toggle(minecraft));
        button("Particles: " + onOff(!LostFps.noParticles), left, top + 26, half,
                () -> LostFps.noParticles = !LostFps.noParticles);
        button("Shadows: " + onOff(o.entityShadows().get()), right, top + 26, half,
                () -> o.entityShadows().set(!o.entityShadows().get()));
        button("Clouds: " + onOff(o.cloudStatus().get() != CloudStatus.OFF), left, top + 50, half,
                () -> o.cloudStatus().set(o.cloudStatus().get() == CloudStatus.OFF ? CloudStatus.FANCY : CloudStatus.OFF));
        button("VSync: " + onOff(o.enableVsync().get()), right, top + 50, half,
                () -> o.enableVsync().set(!o.enableVsync().get()));
        button("View distance -", left, top + 74, half,
                () -> o.renderDistance().set(Math.max(2, o.renderDistance().get() - 1)));
        button("View distance +", right, top + 74, half,
                () -> o.renderDistance().set(Math.min(16, o.renderDistance().get() + 1)));
        button("FPS counter: " + onOff(LostFps.counter), left, top + 98, W - 20,
                () -> LostFps.counter = !LostFps.counter);
        button("View bobbing: " + onOff(o.bobView().get()), left, top + 122, half,
                () -> o.bobView().set(!o.bobView().get()));
        button("Smooth light: " + onOff(o.ambientOcclusion().get()), right, top + 122, half,
                () -> o.ambientOcclusion().set(!o.ambientOcclusion().get()));
        button("Screen FX: " + onOff(o.screenEffectScale().get() > 0), left, top + 146, half,
                () -> o.screenEffectScale().set(o.screenEffectScale().get() > 0 ? 0.0 : 1.0));
        button("Speed FOV: " + onOff(o.fovEffectScale().get() > 0), right, top + 146, half,
                () -> o.fovEffectScale().set(o.fovEffectScale().get() > 0 ? 0.0 : 1.0));
        button("Entity range: " + Math.round(o.entityDistanceScaling().get() * 100) + "%", left, top + 170, half,
                () -> o.entityDistanceScaling().set(o.entityDistanceScaling().get() > 0.75 ? 0.5 : 1.0));
        button("Max FPS: unlimited", right, top + 170, half, () -> o.framerateLimit().set(260));
        button("Done", left, top + 188 + 6, W - 20, this::onClose);
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            if (minecraft.screen == this) rebuildWidgets(); // refresh the labels
        }).bounds(x, y, w, 20).build());
    }

    private static String onOff(boolean on) {
        return on ? "ON" : "OFF";
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        int x = width / 2 - W / 2;
        int y = height / 2 - H / 2;
        g.fill(x - 2, y - 2, x + W + 2, y + H + 2, 0xFF6EC3FF);
        g.fill(x, y, x + W, y + H, 0xF0101C36);
        g.drawCenteredString(font, "Lost FPS", width / 2, y + 7, 0xFF6EC3FF);
        g.drawCenteredString(font, minecraft.getFps() + " FPS  |  view distance "
                + minecraft.options.renderDistance().get(), width / 2, y + 17, 0xFFFFFFFF);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.options.save();
        mod.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
