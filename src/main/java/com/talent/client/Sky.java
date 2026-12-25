package com.talent.client;

import java.util.Random;

import net.minecraft.client.gui.GuiGraphics;

/** Animated skies drawn behind the menu. */
final class Sky {
    static final String[] NAMES = {"Midnight Sky", "Milky Way", "Galaxy", "Night Forest", "Off"};
    static int pick;

    private Sky() {
    }

    static void draw(GuiGraphics g, int width, int height) {
        double time = System.currentTimeMillis() / 1000.0;
        switch (pick) {
            case 0 -> midnight(g, width, height, time);
            case 1 -> milkyWay(g, width, height, time);
            case 2 -> galaxy(g, width, height, time);
            case 3 -> forest(g, width, height, time);
            default -> { }
        }
    }

    private static int argb(int alpha, int color) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }

    private static void gradient(GuiGraphics g, int width, int height, int top, int bottom) {
        for (int y = 0; y < height; y += 3) {
            float t = y / (float) height;
            int r = (int) (((top >> 16) & 255) * (1 - t) + ((bottom >> 16) & 255) * t);
            int green = (int) (((top >> 8) & 255) * (1 - t) + ((bottom >> 8) & 255) * t);
            int b = (int) ((top & 255) * (1 - t) + (bottom & 255) * t);
            g.fill(0, y, width, y + 3, 0xFF000000 | r << 16 | green << 8 | b);
        }
    }

    private static void stars(GuiGraphics g, int width, int height, double time, int count, long seed) {
        Random random = new Random(seed); // same seed, so stars stay in place
        for (int i = 0; i < count; i++) {
            int x = random.nextInt(width);
            int y = random.nextInt(height);
            int glow = (int) (150 + 100 * Math.sin(time * (1 + random.nextDouble() * 2) + i));
            int size = i % 17 == 0 ? 2 : 1;
            g.fill(x, y, x + size, y + size, argb(glow, 0xF4F6FF));
        }
    }

    private static void shootingStar(GuiGraphics g, int width, int height, double time) {
        double t = time % 6;
        if (t > 0.9) return;
        int lap = (int) (time / 6);
        int x = (int) (width * (0.15 + (lap * 37 % 50) / 100.0) + t * 220);
        int y = (int) (height * (0.05 + (lap * 23 % 30) / 100.0) + t * 90);
        for (int i = 0; i < 18; i++) {
            g.fill(x - i * 3, y - i, x - i * 3 + 3, y - i + 1, argb(230 - i * 12, 0xFFFFFF));
        }
    }

    private static void disc(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = (int) Math.sqrt(r * r - dy * dy);
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    private static void midnight(GuiGraphics g, int width, int height, double time) {
        gradient(g, width, height, 0x02040F, 0x152A5C);
        stars(g, width, height, time, 160, 11);
        int cx = width - 44;
        int cy = 34;
        disc(g, cx, cy, 22, 0x18E8EEFF);
        disc(g, cx, cy, 13, 0xFFEDEFF8);
        disc(g, cx + 6, cy - 4, 11, 0xFF060C22); // the bite that makes a crescent
        shootingStar(g, width, height, time);
    }

    private static void milkyWay(GuiGraphics g, int width, int height, double time) {
        gradient(g, width, height, 0x03030A, 0x0C1028);
        stars(g, width, height, time, 130, 23);
        Random random = new Random(41);
        for (int i = 0; i < 750; i++) {
            double along = random.nextDouble();
            // most dots sit close to the middle of the band
            double off = random.nextGaussian() * height * 0.085;
            int x = (int) (along * width + off * 0.35);
            int y = (int) (height * 0.92 - along * height * 0.84 + off);
            int color = i % 9 == 0 ? 0xFFE6C8 : i % 7 == 0 ? 0xBFD4FF : 0xFFFFFF;
            if (i % 25 == 0) g.fill(x - 4, y - 3, x + 5, y + 4, argb(16, 0xD8DCFF));
            g.fill(x, y, x + 1, y + 1, argb(70 + random.nextInt(170), color));
        }
        shootingStar(g, width, height, time + 3);
    }

    private static void galaxy(GuiGraphics g, int width, int height, double time) {
        gradient(g, width, height, 0x0A0318, 0x1C0A38);
        stars(g, width, height, time, 90, 5);
        int cx = width / 2;
        int cy = height / 2;
        double spread = Math.max(width, height) * 0.55;
        Random random = new Random(77);
        for (int i = 0; i < 800; i++) {
            double far = Math.sqrt(random.nextDouble());
            // three spiral arms that turn slowly
            double angle = (i % 3) * Math.PI * 2 / 3 + far * 4.2 + random.nextGaussian() * 0.22 + time * 0.06;
            int x = (int) (cx + Math.cos(angle) * far * spread);
            int y = (int) (cy + Math.sin(angle) * far * spread * 0.55);
            int color = far < 0.25 ? 0xFFE9F6 : far < 0.55 ? 0xE879F9 : i % 2 == 0 ? 0x8B5CF6 : 0x38BDF8;
            if (i % 14 == 0) g.fill(x - 5, y - 4, x + 6, y + 5, argb(22, color));
            g.fill(x, y, x + 2, y + 2, argb(220 - (int) (far * 100), color));
        }
        disc(g, cx, cy, 22, 0x28FFD6F5);
        disc(g, cx, cy, 10, 0x80FFF0FA);
    }

    private static void forest(GuiGraphics g, int width, int height, double time) {
        gradient(g, width, height, 0x0A0820, 0x221848);
        stars(g, width, height / 2, time, 70, 3);
        for (int i = 0, x = 0; x < width + 20; i++, x += 17) {
            int tall = 30 + (i * 37 % 34);
            for (int row = 0; row < tall; row += 3) {
                int half = 2 + row * 11 / tall - (row % 12 == 9 ? 3 : 0);
                g.fill(x - half, height - tall + row, x + half, height - tall + row + 3, 0xFF07030F);
            }
        }
        for (int i = 0; i < 36; i++) {
            int x = (int) ((i * 97 + 31) % Math.max(1, width) + Math.sin(time * 0.5 + i) * 14);
            int y = (int) (height - 8 - (i * 53 % Math.max(1, height - 16)) + Math.cos(time * 0.7 + i * 2) * 9);
            int glow = (int) (110 + 100 * Math.sin(time * 2 + i * 1.7));
            g.fill(x - 1, y - 1, x + 3, y + 3, argb(glow / 5, 0xFFD36E));
            g.fill(x, y, x + 2, y + 2, argb(glow, 0xFFD36E));
        }
    }
}
