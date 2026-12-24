package com.talent.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

public class TalentClient implements ClientModInitializer {
    enum Feature {
        ENABLED_LIST("HUD", "Enabled List"), FPS("HUD", "FPS"), CPS("HUD", "CPS"), PING("HUD", "Ping"),
        COORDS("HUD", "Coordinates"), KEYS("HUD", "Keystrokes"), SESSION("HUD", "Play Time"),
        ARMOR("PvP Info", "Armor"), TOTEMS("PvP Info", "Totem Count"), CRYSTALS("PvP Info", "Crystal Count"),
        POTIONS("PvP Info", "Potion Timers"),
        CROSSHAIR("Visual", "Dot Crosshair"), NO_SCOREBOARD("Visual", "Hide Scoreboard"),
        PAYMENTS("Money", "Pay Popups"), EARNED("Money", "Money Earned"),
        POTATO("Boost", "Potato Graphics"), NO_RAIN("Boost", "No Rain"), SPRINT("Boost", "Toggle Sprint"),
        COLLECT("Giveaway", "Collect Entries"), DRAW("Giveaway", "Draw Winner"),
        PAY_WINNER("Giveaway", "Pay Winner"), CLEAR("Giveaway", "Clear Entries");

        final String panel;
        final String label;
        boolean on;

        Feature(String panel, String label) {
            this.panel = panel;
            this.label = label;
        }
    }

    private static final String[] PANELS = {"HUD", "PvP Info", "Visual", "Money", "Boost", "Giveaway"};
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DARK = 0xC0101014;
    private static final Pattern PAID = Pattern.compile(
            "^([A-Za-z0-9_.]{1,17}) paid you \\$ ?([0-9][0-9.,]*[KMBT]?)\\.?$", Pattern.CASE_INSENSITIVE);

    private final List<Long> clicks = new ArrayList<>();
    private boolean attackWasDown;
    private String payText = "";
    private long payTime;
    private double earned;
    // a player types !join in chat to enter, for example "Steve: !join"
    private static final Pattern JOIN = Pattern.compile(
            "(?:^|\\s)([A-Za-z0-9_.]{3,17})\\s*[:\u00bb>]\\s*!join$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> entries = new LinkedHashSet<>();
    private static String winner = "";
    private final long started = System.currentTimeMillis();

    @Override
    public void onInitializeClient() {
        load();
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("talentclient", "main"));
        KeyMapping menuKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.talentclient.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menuKey.consumeClick()) {
                mc.setScreen(new Menu());
            }
            boolean down = mc.options.keyAttack.isDown();
            if (down && !attackWasDown) {
                clicks.add(System.currentTimeMillis());
            }
            attackWasDown = down;
            clicks.removeIf(time -> System.currentTimeMillis() - time > 1000);

            // only changes what you see, not the server's weather
            if (Feature.NO_RAIN.on && mc.level != null) {
                mc.level.setRainLevel(0);
                mc.level.setThunderLevel(0);
            }
        });

        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) ->
                enter(message.getString()));

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) enter(message.getString());
            Matcher match = PAID.matcher(message.getString().replaceAll("\u00a7.", "").trim());
            if (!overlay && match.matches()) {
                payText = "+$" + match.group(2) + " from " + match.group(1);
                payTime = System.currentTimeMillis();
                earned += amount(match.group(2));
            }
        });

        HudElementRegistry.replaceElement(VanillaHudElements.SCOREBOARD, original -> (graphics, delta) -> {
            if (!Feature.NO_SCOREBOARD.on) {
                original.render(graphics, delta);
            }
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("talentclient", "hud"),
                (graphics, delta) -> drawHud(graphics));
    }

    private static void enter(String line) {
        if (!Feature.COLLECT.on) return;
        Matcher match = JOIN.matcher(line.replaceAll("\u00a7.", "").trim());
        if (!match.find()) return;
        var player = Minecraft.getInstance().player;
        if (player == null || !match.group(1).equalsIgnoreCase(player.getName().getString())) {
            entries.add(match.group(1));
        }
    }

    // the Giveaway buttons. Returns true if the click was a button, not an on/off switch
    private static boolean button(Feature f) {
        Minecraft mc = Minecraft.getInstance();
        if (f == Feature.DRAW) {
            if (!entries.isEmpty()) {
                List<String> names = new ArrayList<>(entries);
                winner = names.get(new Random().nextInt(names.size()));
                entries.remove(winner);
            }
        } else if (f == Feature.PAY_WINNER) {
            // only fills in the command: you type the amount and press Enter
            if (!winner.isEmpty()) mc.setScreen(new ChatScreen("/pay " + winner + " ", false));
        } else if (f == Feature.CLEAR) {
            entries.clear();
            winner = "";
        } else {
            return false;
        }
        return true;
    }

    private void drawHud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        int y = 6;
        if (Feature.FPS.on) y = line(g, "FPS " + mc.getFps(), y);
        if (Feature.CPS.on) y = line(g, "CPS " + clicks.size(), y);
        if (Feature.PING.on && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
            if (info != null) y = line(g, "Ping " + info.getLatency() + " ms", y);
        }
        if (Feature.COORDS.on) {
            y = line(g, "XYZ " + (int) Math.floor(mc.player.getX()) + " " + (int) Math.floor(mc.player.getY())
                    + " " + (int) Math.floor(mc.player.getZ()), y);
        }
        if (Feature.TOTEMS.on) y = line(g, "Totems " + count(mc, Items.TOTEM_OF_UNDYING), y);
        if (Feature.CRYSTALS.on) y = line(g, "Crystals " + count(mc, Items.END_CRYSTAL), y);
        if (Feature.POTIONS.on) {
            for (MobEffectInstance effect : mc.player.getActiveEffects()) {
                String name = effect.getEffect().value().getDisplayName().getString();
                String time = effect.isInfiniteDuration() ? "**"
                        : String.format("%d:%02d", effect.getDuration() / 1200, effect.getDuration() / 20 % 60);
                y = line(g, name + " " + (effect.getAmplifier() + 1) + "  " + time, y);
            }
        }
        if (Feature.SESSION.on) {
            long secs = (System.currentTimeMillis() - started) / 1000;
            y = line(g, String.format("Played %d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60), y);
        }
        if (Feature.EARNED.on) y = line(g, "Earned $" + String.format("%,.0f", earned), y);
        if (Feature.COLLECT.on) y = line(g, "Giveaway: type !join (" + entries.size() + " in)", y);
        if (!winner.isEmpty()) y = line(g, "Winner: " + winner, y);
        if (Feature.KEYS.on) {
            key(g, "W", mc.options.keyUp.isDown(), 26, y + 2);
            key(g, "A", mc.options.keyLeft.isDown(), 6, y + 22);
            key(g, "S", mc.options.keyDown.isDown(), 26, y + 22);
            key(g, "D", mc.options.keyRight.isDown(), 46, y + 22);
        }

        // list of everything that is turned on, top right
        if (Feature.ENABLED_LIST.on) {
            int listY = 6;
            for (Feature feature : Feature.values()) {
                if (feature.on && feature != Feature.ENABLED_LIST) {
                    int x = g.guiWidth() - mc.font.width(feature.label) - 8;
                    g.fill(x - 4, listY, g.guiWidth() - 2, listY + 11, DARK);
                    g.fill(g.guiWidth() - 2, listY, g.guiWidth(), listY + 11, WHITE);
                    g.drawString(mc.font, feature.label, x, listY + 2, WHITE, true);
                    listY += 11;
                }
            }
        }

        // armor and held items, above the hotbar on the right
        if (Feature.ARMOR.on) {
            int x = g.guiWidth() / 2 + 96;
            for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                    EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND}) {
                ItemStack stack = mc.player.getItemBySlot(slot);
                if (!stack.isEmpty()) {
                    g.renderItem(stack, x, g.guiHeight() - 20);
                    g.renderItemDecorations(mc.font, stack, x, g.guiHeight() - 20);
                    x += 18;
                }
            }
        }

        if (Feature.CROSSHAIR.on) {
            int cx = g.guiWidth() / 2;
            int cy = g.guiHeight() / 2;
            g.fill(cx - 1, cy - 1, cx + 1, cy + 1, WHITE);
        }

        if (Feature.PAYMENTS.on && System.currentTimeMillis() - payTime < 8000) {
            int x = (g.guiWidth() - mc.font.width(payText)) / 2;
            g.fill(x - 5, 20, x + mc.font.width(payText) + 5, 34, DARK);
            g.drawString(mc.font, payText, x, 23, 0xFF55FF55, true);
        }
    }

    // turns "2.5M" or "1,500" into a number
    private static double amount(String text) {
        String t = text.replace(",", "").toUpperCase();
        double times = 1;
        if (t.endsWith("K")) times = 1e3;
        else if (t.endsWith("M")) times = 1e6;
        else if (t.endsWith("B")) times = 1e9;
        else if (t.endsWith("T")) times = 1e12;
        if (times > 1) t = t.substring(0, t.length() - 1);
        try {
            return Double.parseDouble(t) * times;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // runs when a setting that changes game options is clicked
    private static void apply(Feature f) {
        var options = Minecraft.getInstance().options;
        if (f == Feature.SPRINT) {
            options.toggleSprint().set(f.on);
        } else if (f == Feature.POTATO) {
            options.particles().set(f.on ? ParticleStatus.MINIMAL : ParticleStatus.ALL);
            options.cloudStatus().set(f.on ? CloudStatus.OFF : CloudStatus.FANCY);
            options.entityShadows().set(!f.on);
            options.ambientOcclusion().set(!f.on);
            options.biomeBlendRadius().set(f.on ? 0 : 2);
            options.renderDistance().set(f.on ? 6 : 12);
            options.simulationDistance().set(f.on ? 5 : 12);
            if (f.on) options.enableVsync().set(false);
        } else {
            return;
        }
        options.save();
    }

    private int line(GuiGraphics g, String text, int y) {
        Minecraft mc = Minecraft.getInstance();
        g.fill(4, y, 10 + mc.font.width(text), y + 11, DARK);
        g.drawString(mc.font, text, 7, y + 2, WHITE, true);
        return y + 12;
    }

    private void key(GuiGraphics g, String name, boolean down, int x, int y) {
        g.fill(x, y, x + 18, y + 18, down ? WHITE : DARK);
        g.drawString(Minecraft.getInstance().font, name, x + 6, y + 5, down ? 0xFF000000 : WHITE, false);
    }

    private int count(Minecraft mc, Item item) {
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static Path saveFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("talentclient.txt");
    }

    private static void load() {
        try {
            if (Files.exists(saveFile())) {
                List<String> names = Files.readAllLines(saveFile());
                for (Feature f : Feature.values()) f.on = names.contains(f.name());
            } else {
                Feature.ENABLED_LIST.on = true;
                Feature.FPS.on = true;
            }
        } catch (IOException e) {
            System.err.println("Lost Client could not load settings: " + e);
        }
    }

    private static void save() {
        List<String> names = new ArrayList<>();
        for (Feature f : Feature.values()) {
            if (f.on) names.add(f.name());
        }
        try {
            Files.write(saveFile(), names);
        } catch (IOException e) {
            System.err.println("Lost Client could not save settings: " + e);
        }
    }

    // The dropdown menu: left click a feature to toggle it, click a panel title to fold it
    static class Menu extends Screen {
        private static final boolean[] closed = new boolean[PANELS.length];

        Menu() {
            super(Component.literal("Lost Client"));
        }

        private int columns() {
            return Math.max(1, Math.min(PANELS.length, (width - 6) / 90));
        }

        private int panelX(int p) {
            return 6 + (p % columns()) * 90;
        }

        private int panelY(int p) {
            return 8 + (p / columns()) * 134;
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            g.drawString(font, "Lost Client", 6, height - 14, WHITE, true);
            for (int p = 0; p < PANELS.length; p++) {
                int x = panelX(p);
                int y = panelY(p);
                g.fill(x, y, x + 86, y + 16, 0xFFF4F6FA);
                g.drawString(font, PANELS[p], x + 5, y + 4, 0xFF101014, false);
                if (closed[p]) continue;
                y += 16;
                for (Feature f : Feature.values()) {
                    if (!f.panel.equals(PANELS[p])) continue;
                    boolean hover = mouseX >= x && mouseX < x + 86 && mouseY >= y && mouseY < y + 14;
                    g.fill(x, y, x + 86, y + 14, hover ? 0xE0303038 : DARK);
                    if (f.on) g.fill(x, y, x + 2, y + 14, WHITE);
                    g.drawString(font, f.label, x + 6, y + 3, f.on ? WHITE : 0xFF888890, false);
                    y += 14;
                }
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            double mx = event.x();
            double my = event.y();
            for (int p = 0; p < PANELS.length; p++) {
                int x = panelX(p);
                int y = panelY(p);
                if (mx < x || mx >= x + 86) continue;
                if (my >= y && my < y + 16) {
                    closed[p] = !closed[p];
                    return true;
                }
                if (closed[p]) continue;
                y += 16;
                for (Feature f : Feature.values()) {
                    if (!f.panel.equals(PANELS[p])) continue;
                    if (my >= y && my < y + 14) {
                        if (!button(f)) {
                            f.on = !f.on;
                            apply(f);
                            save();
                        }
                        return true;
                    }
                    y += 14;
                }
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
