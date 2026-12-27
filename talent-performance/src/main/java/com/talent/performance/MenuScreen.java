package com.talent.performance;

import net.minecraft.client.CloudStatus;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Talent Performance menu (press K). */
public class MenuScreen extends Screen {
    private static final int W = 240;
    private static final int H = 190;
    private final TalentPerformance mod;

    MenuScreen(TalentPerformance mod) {
        super(Component.literal("Talent Performance"));
        this.mod = mod;
    }

    @Override
    protected void init() {
        Options o = minecraft.options;
        int left = width / 2 - W / 2 + 10;
        int right = width / 2 + 3;
        int top = height / 2 - H / 2 + 28;
        int half = W / 2 - 13;

        button("FPS Boost: " + onOff(TalentPerformance.boost), left, top, W - 20, () -> mod.toggle(minecraft));
        button("Particles: " + onOff(!TalentPerformance.noParticles), left, top + 26, half,
                () -> TalentPerformance.noParticles = !TalentPerformance.noParticles);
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
        button("FPS counter: " + onOff(TalentPerformance.counter), left, top + 98, W - 20,
                () -> TalentPerformance.counter = !TalentPerformance.counter);
        button("Done", left, top + 130, W - 20, this::onClose);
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
        g.drawCenteredString(font, "Talent Performance", width / 2, y + 7, 0xFF6EC3FF);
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
