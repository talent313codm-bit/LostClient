package com.talent.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

/** Lost Client: livestream giveaways. Right Shift opens the menu. */
public class TalentClient implements ClientModInitializer {
    static class Feature {
        final String panel;
        final String id;
        final String label;
        final String desc;
        boolean on;
        boolean isButton;
        int color;      // 0 = theme color
        int choice;
        boolean sound;
        int[] limits;
        BiPredicate<Minecraft, Integer> test;
        int bind;       // keyboard key, 0 = none
        boolean fav;
        boolean wasDown;
        float anim;

        Feature(String panel, String id, String label, String desc) {
            this.panel = panel;
            this.id = id;
            this.label = label;
            this.desc = desc;
        }

        int limit() {
            return limits == null ? 0 : limits[choice % limits.length];
        }
    }

    static final String[] COLOR_NAMES = {"White", "Sky", "Pink", "Purple", "Green", "Gold", "Red", "Aurora"};
    static final int[] COLORS = {0xFFFFFFFF, 0xFF6FC3FF, 0xFFFF7EC8, 0xFFB38CFF, 0xFF5CE68A, 0xFFFFC940,
            0xFFFF5C5C, 0xFF7C8CFF};
    static final String[] DARK_NAMES = {"Light", "Medium", "Solid"};
    static final int[] DARKS = {0x70181240, 0xB8181240, 0xEE181240};
    static final List<Feature> features = new ArrayList<>();
    static int colorIndex = 7;
    static int darkIndex = 1;

    static void button(String panel, String id, String label, String desc) {
        Feature f = new Feature(panel, id, label, desc);
        f.isButton = true;
        features.add(f);
    }

    static void toggle(String panel, String id, String label, String desc) {
        Feature f = new Feature(panel, id, label, desc);
        f.on = true;
        features.add(f);
    }

    static boolean on(String id) {
        for (Feature f : features) {
            if (f.id.equals(id)) return f.on;
        }
        return false;
    }

    @Override
    public void onInitializeClient() {
        Giveaway.addButtons();
        Extras.addButtons();
        toggle("Style", "watermark", "Watermark", "Shows the Lost Client logo on screen.");
        toggle("Style", "sounds", "Click Sounds", "A chime when you use something.");
        button("Style", "sky", "Sky Theme", "Midnight Sky, Milky Way, Galaxy, Night Forest or off.");
        button("Style", "color", "Color", "Changes the theme color.");
        button("Style", "back", "Background", "Changes how see-through boxes are.");
        button("Style", "pheight", "Card Size", "Makes menu cards taller or shorter.");
        button("Style", "pdim", "Menu Dim", "How dark the game gets when the sky is off.");
        Sky.pick = 3;
        load();
        Giveaway.load();
        Extras.load();

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) Extras.gameMessage(message.getString().replaceAll("\u00a7.", "").trim());
        });
        ClientSendMessageEvents.ALLOW_COMMAND.register(Extras::allowCommand);

        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("talentclient", "main"));
        KeyMapping menuKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.talentclient.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menuKey.consumeClick()) {
                mc.setScreen(new Menu());
            }
            if (mc.player == null || mc.level == null) return;
            Giveaway.tick();
            Extras.tick();
            keybinds(mc);
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("talentclient", "hud"),
                (graphics, delta) -> drawHud(graphics));
    }

    // your own keys for any card, only while no screen is open
    private static void keybinds(Minecraft mc) {
        long window = GLFW.glfwGetCurrentContext();
        for (Feature f : features) {
            if (f.bind <= 0) continue;
            boolean down = GLFW.glfwGetKey(window, f.bind) == GLFW.GLFW_PRESS;
            boolean pressed = down && !f.wasDown;
            f.wasDown = down;
            if (pressed && mc.screen == null) click(f);
        }
    }

    static void click(Feature f) {
        Minecraft mc = Minecraft.getInstance();
        if (f.isButton) {
            switch (f.id) {
                case "color" -> colorIndex = (colorIndex + 1) % COLOR_NAMES.length;
                case "back" -> darkIndex = (darkIndex + 1) % DARKS.length;
                case "sky" -> Sky.pick = (Sky.pick + 1) % Sky.NAMES.length;
                case "pheight" -> Menu.rowSize = (Menu.rowSize + 1) % 3;
                case "pdim" -> Menu.dim = (Menu.dim + 1) % 3;
                default -> {
                    if (f.panel.equals("Giveaway")) Giveaway.click(f.id);
                    else Extras.click(f.id);
                }
            }
        } else {
            f.on = !f.on;
        }
        if (on("sounds") && mc.player != null) {
            mc.player.playSound(net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME, 1.0f, 1.1f);
        }
        save();
    }

    static int accent() {
        if (colorIndex == 7) { // Aurora drifts between blue and purple
            float wave = (float) (Math.sin(System.currentTimeMillis() / 900.0) + 1) / 2;
            int r = (int) (0x4F + (0xA6 - 0x4F) * wave);
            int g = (int) (0x9D + (0x6B - 0x9D) * wave);
            return 0xFF0000FF | r << 16 | g << 8;
        }
        return COLORS[colorIndex];
    }

    static int colorOf(Feature f) {
        return f.color == 0 ? accent() : COLORS[(f.color - 1) % COLORS.length];
    }

    private static void drawHud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (on("watermark")) {
            int w = mc.font.width("Lost Client") + 26;
            g.fill(4, 4, 4 + w, 22, DARKS[darkIndex]);
            g.fill(4, 22, 4 + w, 23, accent());
            Logo.small(g, 6, 5);
            g.drawString(mc.font, "Lost Client", 26, 9, accent(), true);
        }
        Extras.draw(g);
        Giveaway.draw(g);
    }

    private static Path saveFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("lostclient-giveaway.txt");
    }

    private static void load() {
        for (Feature f : features) {
            f.fav = List.of("g_go", "au_start", "tw_connect", "g_timer", "g_start", "au_stop", "move").contains(f.id);
        }
        try {
            if (!Files.exists(saveFile())) return;
            for (String text : Files.readAllLines(saveFile())) {
                String[] parts = text.split(" ");
                if (parts[0].equals("theme")) {
                    colorIndex = Integer.parseInt(parts[1]) % COLOR_NAMES.length;
                    darkIndex = Integer.parseInt(parts[2]) % DARKS.length;
                } else if (parts[0].equals("ui")) {
                    Menu.rowSize = Integer.parseInt(parts[1]) % 3;
                    Sky.pick = Integer.parseInt(parts[2]) % Sky.NAMES.length;
                    Menu.dim = Integer.parseInt(parts[3]) % 3;
                } else {
                    for (Feature f : features) {
                        if (!f.id.equals(parts[0])) continue;
                        f.on = parts[1].equals("1");
                        f.color = Integer.parseInt(parts[2]);
                        f.bind = Integer.parseInt(parts[3]);
                        f.fav = parts[4].equals("1");
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Lost Client could not load settings: " + e);
        }
    }

    static void save() {
        List<String> lines = new ArrayList<>();
        lines.add("theme " + colorIndex + " " + darkIndex);
        lines.add("ui " + Menu.rowSize + " " + Sky.pick + " " + Menu.dim);
        for (Feature f : features) {
            lines.add(f.id + " " + (f.on ? 1 : 0) + " " + f.color + " " + f.bind + " " + (f.fav ? 1 : 0));
        }
        try {
            Files.write(saveFile(), lines);
        } catch (IOException e) {
            System.err.println("Lost Client could not save settings: " + e);
        }
    }
}
