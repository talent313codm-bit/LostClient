package com.talent.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the overlay boxes around. Esc to finish. */
final class MoveScreen extends Screen {
    private int held = -1;
    private double grabX;
    private double grabY;

    MoveScreen() {
        super(Component.literal("Move Overlays"));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, 0x60000000);
        g.drawString(font, "Drag the boxes. Press Esc when done.", width / 2 - 90, 8, 0xFFFFFFFF, true);
        for (int i = 0; i < Extras.pos.length; i++) {
            int x = Extras.pos[i][0];
            int y = Extras.pos[i][1];
            g.fill(x, y, x + Extras.size[i][0], y + Extras.size[i][1], i == held ? 0xD0503C8C : 0xB0181240);
            g.fill(x, y, x + Extras.size[i][0], y + 1, TalentClient.accent());
            g.drawString(font, Extras.OVERLAYS[i], x + 6, y + 6, 0xFFFFFFFF, true);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        for (int i = Extras.pos.length - 1; i >= 0; i--) {
            int x = Extras.pos[i][0];
            int y = Extras.pos[i][1];
            if (event.x() >= x && event.x() < x + Extras.size[i][0]
                    && event.y() >= y && event.y() < y + Extras.size[i][1]) {
                held = i;
                grabX = event.x() - x;
                grabY = event.y() - y;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (held < 0) return false;
        Extras.pos[held][0] = (int) Math.max(0, Math.min(width - Extras.size[held][0], event.x() - grabX));
        Extras.pos[held][1] = (int) Math.max(0, Math.min(height - Extras.size[held][1], event.y() - grabY));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        held = -1;
        return true;
    }

    @Override
    public void removed() {
        Extras.save();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
