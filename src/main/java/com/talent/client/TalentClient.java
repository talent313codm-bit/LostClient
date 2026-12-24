package com.talent.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;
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
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.lwjgl.glfw.GLFW;

public class TalentClient implements ClientModInitializer {
    static class Feature {
        final String panel;
        final String id;
        final String label;
        final String desc;
        boolean on;
        boolean isButton;
        int color;      // 0 = theme color
        int choice;     // which limit or size is picked
        boolean sound;
        boolean active; // alert is showing right now
        int[] limits;
        Function<Minecraft, String> info;
        Item item;
        BiPredicate<Minecraft, Integer> test;
        String warning;
        String command;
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

    static final String[] PANELS = {"HUD", "PvP", "Alerts", "Boost", "Money", "Giveaway", "Style"};
    static final String[] COLOR_NAMES = {"White", "Sky", "Pink", "Purple", "Green", "Gold", "Red", "Forest", "Rainbow"};
    private static final int[] COLORS = {0xFFFFFFFF, 0xFF6FC3FF, 0xFFFF7EC8, 0xFFB38CFF, 0xFF5CE68A, 0xFFFFC940,
            0xFFFF5C5C, 0xFF7BD88F};
    static final String[] DARK_NAMES = {"Light", "Medium", "Solid"};
    static final int[] DARKS = {0x70140E22, 0xD0140E22, 0xF4140E22};
    private static final Pattern PAID = Pattern.compile(
            "^([A-Za-z0-9_.]{1,17}) paid you \\$ ?([0-9][0-9.,]*[KMBT]?)\\.?$", Pattern.CASE_INSENSITIVE);
    static final List<Feature> features = new ArrayList<>();
    private static final List<Long> clicks = new ArrayList<>();
    private static final long started = System.currentTimeMillis();
    static int colorIndex = 3;
    static int darkIndex = 1;
    private record Toast(String text, boolean good, long time) { }

    private static final List<Toast> toasts = new ArrayList<>();
    private static String lastPayer = "";
    private static String popup = "";
    private static long popupTime;
    static double earned;
    private static double biggest;
    private static int payments;
    private static double speed;
    private static double lastX;
    private static double lastZ;
    private static boolean attackWasDown;

    // ---------- the list of everything in the menu ----------
    private static Feature add(String panel, String id, String label, String desc) {
        Feature f = new Feature(panel, id, label, desc);
        features.add(f);
        return f;
    }

    private static void info(String id, String label, String desc, Function<Minecraft, String> text) {
        add("HUD", id, label, desc).info = text;
    }

    private static void moneyInfo(String id, String label, String desc, Function<Minecraft, String> text) {
        add("Money", id, label, desc).info = text;
    }

    private static void counter(String id, String label, String desc, Item item) {
        Feature f = add("PvP", id, label, desc);
        f.item = item;
        f.limits = new int[] {0, 2, 8, 16, 64};
    }

    private static void alert(String id, String label, String desc, int[] limits,
            BiPredicate<Minecraft, Integer> test, String warning) {
        Feature f = add("Alerts", id, label, desc);
        f.limits = limits;
        f.test = test;
        f.warning = warning;
    }

    private static void toggle(String panel, String id, String label, String desc) {
        Feature f = add(panel, id, label, desc);
        if (id.equals("dot")) f.limits = new int[] {1, 2, 3};
    }

    static void button(String panel, String id, String label, String desc) {
        add(panel, id, label, desc).isButton = true;
    }

    private static void register() {
        info("fps", "FPS", "Shows your frames per second.", mc -> "FPS " + mc.getFps());
        info("cps", "CPS", "Shows your left clicks per second.", mc -> "CPS " + clicks.size());
        info("ping", "Ping", "Shows your delay to the server.", mc -> ping(mc));
        info("xyz", "Coordinates", "Shows where you are.", mc -> "XYZ " + mc.player.getBlockX() + " " + mc.player.getBlockY() + " " + mc.player.getBlockZ());
        info("clock", "Clock", "Real time from your computer.", mc -> "Time " + LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")));
        counter("n_totem_of_undying", "Totems", "Counts your totems. Right click: set a low warning.", Items.TOTEM_OF_UNDYING);
        counter("n_end_crystal", "Crystals", "Counts your crystals. Right click: set a low warning.", Items.END_CRYSTAL);
        counter("n_obsidian", "Obsidian", "Counts your obsidian. Right click: set a low warning.", Items.OBSIDIAN);
        counter("n_respawn_anchor", "Anchors", "Counts your anchors. Right click: set a low warning.", Items.RESPAWN_ANCHOR);
        counter("n_glowstone", "Glowstone", "Counts your glowstone. Right click: set a low warning.", Items.GLOWSTONE);
        counter("n_ender_pearl", "Pearls", "Counts your pearls. Right click: set a low warning.", Items.ENDER_PEARL);
        counter("n_golden_apple", "Gapples", "Counts your gapples. Right click: set a low warning.", Items.GOLDEN_APPLE);
        counter("n_experience_bottle", "XP Bottles", "Counts your xp bottles. Right click: set a low warning.", Items.EXPERIENCE_BOTTLE);
        alert("lowhp", "Low Health", "Warns when health is low.", new int[] {8, 6, 10, 14}, (mc, n) -> mc.player.getHealth() <= n, "LOW HEALTH");
        alert("nototem", "No Totem", "Warns when your offhand has no totem.", new int[] {0}, (mc, n) -> !mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "NO TOTEM IN OFFHAND");
        alert("lowtotem", "Low Totems", "Warns when totems are running out.", new int[] {2, 1, 4, 8}, (mc, n) -> count(mc, Items.TOTEM_OF_UNDYING) < n, "LOW TOTEMS");
        toggle("HUD", "watermark", "Watermark", "Shows the Owl V1 logo on screen.");
        toggle("HUD", "list", "Enabled List", "Shows everything you have switched on.");
        toggle("HUD", "keys", "Keystrokes", "Shows your movement keys.");
        toggle("PvP", "armorhud", "Armor Display", "Shows the gear you are wearing and holding.");
        toggle("PvP", "potions", "Potion Timers", "Time left on your effects.");
        toggle("HUD", "dot", "Dot Crosshair", "Adds a dot. Right click: size.");
        toggle("HUD", "h_score", "Hide Scoreboard", "Hides the side scoreboard.");
        toggle("Boost", "potato", "Potato Graphics", "Lowest common settings for more FPS.");
        toggle("Boost", "norain", "No Rain", "Hides rain and storms on your screen.");
        toggle("Boost", "sprint", "Toggle Sprint", "Press sprint once to keep running.");
        toggle("Boost", "particles", "Few Particles", "Fewer particles.");
        toggle("Boost", "clouds", "No Clouds", "Turns clouds off.");
        toggle("Boost", "shadows", "No Entity Shadows", "Removes shadows under mobs.");
        toggle("Boost", "maxfps", "Unlimited FPS", "Removes the FPS cap.");
        toggle("Boost", "bob", "No View Bobbing", "Stops the camera bouncing.");
        toggle("Boost", "tilt", "No Hurt Shake", "Stops the camera tilting when hit.");
        toggle("Money", "popups", "Pay Popups", "Shows when someone pays you.");
        moneyInfo("earned", "Money Earned", "Money received since the game started.", mc -> "Earned $" + money(earned));
        moneyInfo("lastpay", "Last Payer", "Who paid you last.", mc -> lastPayer.isEmpty() ? null : "Last from " + lastPayer);
        moneyInfo("rate", "Money Per Hour", "Earnings per hour this session.", mc -> "Per hour $" + money(earned * 3600000.0 / Math.max(60000, System.currentTimeMillis() - started)));
        Giveaway.addButtons();
        toggle("Style", "fireflies", "Night Menu", "Night forest behind the menu.");
        toggle("Style", "toasts", "Pop Messages", "Shows ON or OFF when you switch something.");
        toggle("Style", "sounds", "Click Sounds", "A soft tick when you use something.");
        button("Style", "color", "Color", "Changes the theme color.");
        button("Style", "back", "Background", "Changes how see-through boxes are.");
        toggle("Style", "shadow", "Text Shadow", "Adds a shadow behind text.");
        toggle("Style", "swap", "Swap HUD Sides", "Moves info right and the list left.");
        button("Style", "prows", "Window Rows", "How many rows each window shows.");
        button("Style", "pheight", "Row Size", "Makes menu rows taller or shorter.");
        button("Style", "pdim", "Menu Dim", "How dark the game gets behind the menu.");
        button("Style", "foldall", "Close Windows", "Closes every category window.");
        button("Style", "alloff", "Turn All Off", "Switches every HUD, item and alert entry off.");
        button("Style", "reset", "Reset Layout", "Puts the menu windows back.");
        toggle("PvP", "tracker", "Practice Tracker", "Counts your totem pops and clicks per second.");
        button("PvP", "resetstats", "Reset Tracker", "Starts your practice numbers from zero.");
    }

    static boolean on(String id) {
        for (Feature f : features) {
            if (f.id.equals(id)) return f.on;
        }
        return false;
    }

    // ---------- start up ----------
    @Override
    public void onInitializeClient() {
        register();
        load();
        Giveaway.load();
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("talentclient", "main"));
        KeyMapping menuKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.talentclient.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menuKey.consumeClick()) {
                mc.setScreen(new Menu());
            }
            boolean down = mc.options.keyAttack.isDown();
            if (down && !attackWasDown) clicks.add(System.currentTimeMillis());
            attackWasDown = down;
            clicks.removeIf(time -> System.currentTimeMillis() - time > 1000);
            if (mc.player == null || mc.level == null) return;
            Giveaway.tick();
            keybinds(mc);
            track(mc);

            double dx = mc.player.getX() - lastX;
            double dz = mc.player.getZ() - lastZ;
            speed = Math.min(200, Math.sqrt(dx * dx + dz * dz) * 20);
            lastX = mc.player.getX();
            lastZ = mc.player.getZ();

            if (on("norain")) {
                mc.level.setRainLevel(0);
                mc.level.setThunderLevel(0);
            }
            for (Feature f : features) {
                if (f.test == null) continue;
                boolean now = f.on && f.test.test(mc, f.limit());
                if (now && !f.active && f.sound) {
                    mc.player.playSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.0f);
                }
                f.active = now;
            }
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            String line = message.getString().replaceAll("\u00a7.", "").trim();
            Matcher match = PAID.matcher(line);
            if (match.matches()) {
                double value = amount(match.group(2));
                earned += value;
                biggest = Math.max(biggest, value);
                payments++;
                lastPayer = match.group(1);
                popup = "+$" + match.group(2) + " from " + lastPayer;
                popupTime = System.currentTimeMillis();
            }
        });

        hide(VanillaHudElements.SCOREBOARD, "h_score");
        hide(VanillaHudElements.BOSS_BAR, "h_boss");
        hide(VanillaHudElements.STATUS_EFFECTS, "h_effects");
        hide(VanillaHudElements.TITLE_AND_SUBTITLE, "h_title");
        hide(VanillaHudElements.HELD_ITEM_TOOLTIP, "h_held");
        hide(VanillaHudElements.CROSSHAIR, "h_cross");

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("talentclient", "hud"),
                (graphics, delta) -> drawHud(graphics));
    }

    private static void hide(Identifier element, String id) {
        HudElementRegistry.replaceElement(element, original -> (graphics, delta) -> {
            if (!on(id)) original.render(graphics, delta);
        });
    }

    // ---------- helpers used by the features ----------
    private static int count(Minecraft mc, Item item) {
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static int freeSlots(Minecraft mc) {
        int free = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) free++;
        }
        return free;
    }

    // percent of durability left, 100 if it cannot break
    private static int worn(ItemStack stack) {
        if (stack.isEmpty() || stack.getMaxDamage() <= 0) return 100;
        return (stack.getMaxDamage() - stack.getDamageValue()) * 100 / stack.getMaxDamage();
    }

    private static String durability(String name, ItemStack stack) {
        if (stack.isEmpty() || stack.getMaxDamage() <= 0) return null;
        return name + " " + (stack.getMaxDamage() - stack.getDamageValue()) + " (" + worn(stack) + "%)";
    }

    private static String ping(Minecraft mc) {
        if (mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        return info == null ? null : "Ping " + info.getLatency() + " ms";
    }

    private static String netherCoords(Minecraft mc) {
        int x = mc.player.getBlockX();
        int z = mc.player.getBlockZ();
        if (mc.level.dimension() == Level.NETHER) return "Overworld " + (x * 8) + " " + (z * 8);
        if (mc.level.dimension() == Level.OVERWORLD) return "Nether " + Math.floorDiv(x, 8) + " " + Math.floorDiv(z, 8);
        return null;
    }

    private static String gameTime(Minecraft mc) {
        long ticks = (mc.level.getDayTime() + 6000) % 24000;
        return String.format("Game %02d:%02d", ticks / 1000, ticks % 1000 * 60 / 1000);
    }

    private static String memory() {
        Runtime run = Runtime.getRuntime();
        return "Memory " + (run.totalMemory() - run.freeMemory()) / 1048576 + " / " + run.maxMemory() / 1048576 + " MB";
    }

    private static String span(long millis) {
        long secs = millis / 1000;
        return String.format("%d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60);
    }

    private static String money(double value) {
        return String.format("%,.0f", value);
    }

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

    static int accent() {
        if (colorIndex < COLORS.length) return COLORS[colorIndex];
        float hue = (System.currentTimeMillis() % 4000) / 4000f;
        return 0xFF000000 | java.awt.Color.HSBtoRGB(hue, 0.55f, 1f);
    }

    static int colorOf(Feature f) {
        if (f.color == 0) return accent();
        return f.color - 1 < COLORS.length ? COLORS[f.color - 1] : accent();
    }

    // ---------- the on-screen display ----------
    private static void box(GuiGraphics g, String text, int x, int y, int color) {
        Minecraft mc = Minecraft.getInstance();
        g.fill(x, y, x + mc.font.width(text) + 6, y + 11, DARKS[darkIndex]);
        g.drawString(mc.font, text, x + 3, y + 2, color, on("shadow"));
    }

    private static void drawHud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        boolean swap = on("swap");

        // info lines and item counts, wrapping into more columns when the screen is full
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        for (Feature f : features) {
            if (!f.on) continue;
            String text = null;
            int color = colorOf(f);
            if (f.info != null) {
                text = f.info.apply(mc);
            } else if (f.item != null) {
                int have = count(mc, f.item);
                text = f.label + " " + have;
                if (have < f.limit()) color = 0xFFFF5555;
            }
            if (text != null) {
                lines.add(text);
                colors.add(color);
            }
        }
        int top = 4;
        if (on("watermark")) {
            int w = mc.font.width("Owl V1") + 26;
            int x = swap ? g.guiWidth() - w - 4 : 4;
            g.fill(x, 4, x + w, 22, DARKS[darkIndex]);
            g.fill(x, 22, x + w, 23, accent());
            Logo.small(g, x + 2, 5);
            g.drawString(mc.font, "Owl V1", x + 22, 9, accent(), true);
            top = 26;
        }
        int column = 4;
        int widest = 0;
        int y = top;
        for (int i = 0; i < lines.size(); i++) {
            if (y > g.guiHeight() - 80) {
                column += widest + 4;
                widest = 0;
                y = top;
            }
            int width = mc.font.width(lines.get(i)) + 6;
            widest = Math.max(widest, width);
            box(g, lines.get(i), swap ? g.guiWidth() - column - width : column, y, colors.get(i));
            y += 12;
        }

        if (on("tracker")) {
            String stats = "Pops " + pops + "  |  Left " + clicks.size() + " (best " + bestLeft + ")  |  Right "
                    + useClicks.size() + " (best " + bestRight + ")";
            box(g, stats, (g.guiWidth() - mc.font.width(stats)) / 2 - 3, g.guiHeight() - 68, accent());
        }

        if (on("potions")) {
            int py = g.guiHeight() / 2;
            for (MobEffectInstance effect : mc.player.getActiveEffects()) {
                String name = effect.getEffect().value().getDisplayName().getString();
                String time = effect.isInfiniteDuration() ? "**"
                        : String.format("%d:%02d", effect.getDuration() / 1200, effect.getDuration() / 20 % 60);
                box(g, name + " " + (effect.getAmplifier() + 1) + "  " + time, 4, py, accent());
                py += 12;
            }
        }

        if (on("keys")) {
            int x = swap ? g.guiWidth() - 64 : 6;
            int ky = g.guiHeight() - 60;
            key(g, "W", mc.options.keyUp.isDown(), x + 20, ky);
            key(g, "A", mc.options.keyLeft.isDown(), x, ky + 20);
            key(g, "S", mc.options.keyDown.isDown(), x + 20, ky + 20);
            key(g, "D", mc.options.keyRight.isDown(), x + 40, ky + 20);
        }

        if (on("list")) {
            List<Feature> shown = new ArrayList<>();
            for (Feature f : features) {
                if (f.on && !f.id.equals("list") && !f.panel.equals("Style")) shown.add(f);
            }
            shown.sort((one, two) -> mc.font.width(two.label) - mc.font.width(one.label));
            int ly = 4;
            for (Feature f : shown) {
                if (ly > g.guiHeight() - 40) break;
                int width = mc.font.width(f.label) + 6;
                box(g, f.label, swap ? 2 : g.guiWidth() - width - 2, ly, colorOf(f));
                ly += 11;
            }
        }

        if (on("armorhud")) {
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

        int wy = g.guiHeight() / 2 + 14;
        for (Feature f : features) {
            if (f.test == null || !f.on || !f.active) continue;
            int x = (g.guiWidth() - mc.font.width(f.warning)) / 2 - 3;
            box(g, f.warning, x, wy, f.color == 0 ? 0xFFFF5555 : colorOf(f));
            wy += 12;
        }

        for (Feature f : features) {
            if (f.id.equals("dot") && f.on) {
                int cx = g.guiWidth() / 2;
                int cy = g.guiHeight() / 2;
                int r = f.limit();
                g.fill(cx - r, cy - r, cx + r, cy + r, colorOf(f));
            }
        }

        Giveaway.draw(g);

        toasts.removeIf(toast -> System.currentTimeMillis() - toast.time() > 1800);
        int ty = g.guiHeight() - 56;
        for (Toast toast : toasts) {
            int w = mc.font.width(toast.text()) + 6;
            box(g, toast.text(), g.guiWidth() - w - 4, ty, toast.good() ? accent() : 0xFFFF7777);
            ty -= 13;
        }

        if (on("popups") && System.currentTimeMillis() - popupTime < 8000) {
            box(g, popup, (g.guiWidth() - mc.font.width(popup)) / 2 - 3, 20, 0xFF55FF55);
        }
    }

    private static void key(GuiGraphics g, String name, boolean down, int x, int y) {
        g.fill(x, y, x + 18, y + 18, down ? accent() : DARKS[darkIndex]);
        g.drawString(Minecraft.getInstance().font, name, x + 6, y + 5, down ? 0xFF000000 : accent(), false);
    }

    // your own keys for any entry, only while no screen is open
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

    // ---------- practice tracker ----------
    private static final List<Long> useClicks = new ArrayList<>();
    private static boolean useWasDown;
    private static boolean heldTotem;
    private static long totemGone;
    private static int pops;
    private static int bestLeft;
    private static int bestRight;

    private static void track(Minecraft mc) {
        long now = System.currentTimeMillis();
        boolean down = mc.options.keyUse.isDown();
        if (down && !useWasDown) useClicks.add(now);
        useWasDown = down;
        useClicks.removeIf(time -> now - time > 1000);
        bestLeft = Math.max(bestLeft, clicks.size());
        bestRight = Math.max(bestRight, useClicks.size());

        // a pop = a totem leaves your hand and the totem's effects show up
        boolean holding = mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)
                || mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (heldTotem && !holding) totemGone = now;
        heldTotem = holding;
        MobEffectInstance regen = mc.player.getEffect(MobEffects.REGENERATION);
        if (totemGone > 0 && now - totemGone < 700 && regen != null && regen.getAmplifier() >= 1) {
            pops++;
            totemGone = 0;
        }
    }

    // ---------- what happens when something is clicked ----------
    static void click(Feature f) {
        Minecraft mc = Minecraft.getInstance();
        if (f.command != null) {
            mc.setScreen(new ChatScreen(f.command, false));
            return;
        }
        if (f.isButton) {
            switch (f.id) {
                case "color" -> colorIndex = (colorIndex + 1) % COLOR_NAMES.length;
                case "back" -> darkIndex = (darkIndex + 1) % DARKS.length;
                case "reset" -> Menu.resetLayout();
                case "prows" -> Menu.rowCount = (Menu.rowCount + 1) % 3;
                case "pheight" -> Menu.rowSize = (Menu.rowSize + 1) % 3;
                case "pdim" -> Menu.dim = (Menu.dim + 1) % 3;
                case "foldall" -> Menu.closeAll();
                case "alloff" -> {
                    for (Feature other : features) {
                        if (other.panel.equals("HUD") || other.panel.equals("PvP") || other.panel.equals("Alerts")) {
                            other.on = false;
                        }
                    }
                }
                case "resetstats" -> {
                    pops = 0;
                    bestLeft = 0;
                    bestRight = 0;
                }
                default -> Giveaway.click(f.id);
            }
        } else {
            f.on = !f.on;
            apply(f);
            if (on("toasts")) {
                toasts.add(new Toast(f.label + (f.on ? "  ON" : "  OFF"), f.on, System.currentTimeMillis()));
                if (toasts.size() > 4) toasts.remove(0);
            }
        }
        if (on("sounds") && mc.player != null) {
            mc.player.playSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_HAT.value(), 0.5f, f.on ? 1.7f : 1.2f);
        }
        save();
    }

    private static void apply(Feature f) {
        var options = Minecraft.getInstance().options;
        boolean on = f.on;
        switch (f.id) {
            case "sprint" -> options.toggleSprint().set(on);
            case "sneak" -> options.toggleCrouch().set(on);
            case "particles" -> options.particles().set(on ? ParticleStatus.MINIMAL : ParticleStatus.ALL);
            case "clouds" -> options.cloudStatus().set(on ? CloudStatus.OFF : CloudStatus.FANCY);
            case "shadows" -> options.entityShadows().set(!on);
            case "smooth" -> options.ambientOcclusion().set(!on);
            case "short" -> options.renderDistance().set(on ? 6 : 12);
            case "vsync" -> options.enableVsync().set(!on);
            case "maxfps" -> options.framerateLimit().set(on ? 260 : 120);
            case "bob" -> options.bobView().set(!on);
            case "nausea" -> options.screenEffectScale().set(on ? 0.0 : 1.0);
            case "fovfx" -> options.fovEffectScale().set(on ? 0.0 : 1.0);
            case "tilt" -> options.damageTiltStrength().set(on ? 0.0 : 1.0);
            case "potato" -> {
                options.particles().set(on ? ParticleStatus.MINIMAL : ParticleStatus.ALL);
                options.cloudStatus().set(on ? CloudStatus.OFF : CloudStatus.FANCY);
                options.entityShadows().set(!on);
                options.ambientOcclusion().set(!on);
                options.biomeBlendRadius().set(on ? 0 : 2);
                options.renderDistance().set(on ? 6 : 12);
                options.simulationDistance().set(on ? 5 : 12);
            }
            default -> {
                return;
            }
        }
        options.save();
    }

    // ---------- saving ----------
    private static Path saveFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("owlv1.txt");
    }

    private static void load() {
        for (Feature f : features) {
            f.on = List.of("watermark", "toasts", "sounds", "fireflies", "tracker").contains(f.id) || f.id.equals("list") || f.id.equals("fps") || f.id.equals("shadow") || f.id.equals("popups");
            f.fav = List.of("fps", "popups", "potato", "yt_connect", "g_RAFFLE", "g_start", "tracker").contains(f.id);
        }
        try {
            if (!Files.exists(saveFile())) return;
            for (String text : Files.readAllLines(saveFile())) {
                String[] parts = text.split(" ");
                if (parts[0].equals("theme2")) {
                    colorIndex = Integer.parseInt(parts[1]) % COLOR_NAMES.length;
                    darkIndex = Integer.parseInt(parts[2]) % DARKS.length;
                } else if (parts[0].equals("ui")) {
                    Menu.rowSize = Integer.parseInt(parts[1]) % 3;
                    Menu.rowCount = Integer.parseInt(parts[2]) % 3;
                    Menu.dim = Integer.parseInt(parts[3]) % 3;
                } else if (parts[0].equals("win")) {
                    Menu.windows.put(parts[1], new int[] {Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                            Integer.parseInt(parts[4]), Integer.parseInt(parts[5])});
                } else {
                    for (Feature f : features) {
                        if (!f.id.equals(parts[0])) continue;
                        f.on = parts[1].equals("1");
                        f.color = Integer.parseInt(parts[2]);
                        f.choice = Integer.parseInt(parts[3]);
                        f.sound = parts[4].equals("1");
                        if (parts.length > 6) {
                            f.bind = Integer.parseInt(parts[5]);
                            f.fav = parts[6].equals("1");
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Owl V1 could not load settings: " + e);
        }
    }

    static void save() {
        List<String> lines = new ArrayList<>();
        lines.add("theme2 " + colorIndex + " " + darkIndex);
        lines.add("ui " + Menu.rowSize + " " + Menu.rowCount + " " + Menu.dim);
        Menu.windows.forEach((name, at) -> lines.add("win " + name + " " + at[0] + " " + at[1] + " " + at[2] + " " + at[3]));
        for (Feature f : features) {
            lines.add(f.id + " " + (f.on ? 1 : 0) + " " + f.color + " " + f.choice + " " + (f.sound ? 1 : 0)
                    + " " + f.bind + " " + (f.fav ? 1 : 0));
        }
        try {
            Files.write(saveFile(), lines);
        } catch (IOException e) {
            System.err.println("Owl V1 could not save settings: " + e);
        }
    }
}
