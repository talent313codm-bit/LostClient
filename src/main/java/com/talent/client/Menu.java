package com.talent.client;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.talent.client.TalentClient.Feature;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

/** One window: search on top, categories on the left, cards in the middle, your player on the right. */
final class Menu extends Screen {
    private static final int[] CARD_HEIGHTS = {36, 46, 26};
    private static final int[] DIMS = {0x40000000, 0xA0000000, 0x00000000};
    private static final String[] TABS = {"For You", "Giveaway", "Auction", "Goal", "Profit", "Payments",
            "Pay Warnings", "Reminders", "Layout", "Style"};

    static int rowSize;
    static int dim;

    private static String tab = "Giveaway";
    private static String query = "";
    private static final Set<String> folded = new HashSet<>();

    // something on screen that can be clicked
    private record Spot(int x, int y, int w, int h, Feature f, String section) { }

    private final List<Spot> spots = new ArrayList<>();
    private EditBox search;
    private Feature binding;
    private int scroll;
    private int maxScroll;

    // the layout, worked out from the screen size
    private int left;
    private int top;
    private int wide;
    private int tall;
    private int sideW;
    private int playerW;
    private Feature detail;          // the full page for one feature
    private long lastFrame = System.currentTimeMillis();
    private long openedAt = System.currentTimeMillis();
    private long changedAt = System.currentTimeMillis();
    private float shownScroll;
    private float pillY = -1;
    private float ease;              // how far to move things this frame
    private final Map<Feature, Float> hovers = new HashMap<>();

    Menu() {
        super(Component.literal("Lost Client"));
    }

    private void layout() {
        wide = Math.min(width - 8, 540);
        tall = Math.min(height - 8, 320);
        left = (width - wide) / 2;
        top = (height - tall) / 2;
        sideW = wide >= 380 ? 92 : 76;
        playerW = wide >= 400 ? 92 : 0;
    }

    private int barWidth() {
        return wide - (playerW > 0 ? playerW + 6 : 0);
    }

    private static ItemStack icon(String name) {
        return new ItemStack(switch (name) {
            case "Auction" -> Items.GOLD_INGOT;
            case "Goal" -> Items.NETHER_STAR;
            case "Profit" -> Items.EMERALD;
            case "Payments" -> Items.PAPER;
            case "Pay Warnings" -> Items.BELL;
            case "Reminders" -> Items.CLOCK;
            case "Layout" -> Items.COMPASS;
            case "Giveaway" -> Items.CAKE;
            case "Style" -> Items.BRUSH;
            default -> Items.NETHER_STAR;
        });
    }

    private static String text(Feature f) {
        return switch (f.id) {
            case "color" -> "Color: " + TalentClient.COLOR_NAMES[TalentClient.colorIndex];
            case "back" -> "Back: " + TalentClient.DARK_NAMES[TalentClient.darkIndex];
            case "pheight" -> "Card Size: " + new String[] {"Normal", "Big", "Small"}[rowSize];
            case "sky" -> "Sky: " + Sky.NAMES[Sky.pick];
            case "pdim" -> "Dim: " + new String[] {"Soft", "Dark", "Off"}[dim];
            default -> f.panel.equals("Giveaway") ? Giveaway.label(f.id, f.label) : Extras.label(f.id, f.label);
        };
    }

    private static String keyName(int key) {
        if (key <= 0) return "None";
        if (key >= GLFW.GLFW_KEY_F1 && key <= GLFW.GLFW_KEY_F12) return "F" + (key - GLFW.GLFW_KEY_F1 + 1);
        String name = GLFW.glfwGetKeyName(key, 0);
        return name == null ? "Key " + key : name.toUpperCase();
    }

    // ---------- drawing ----------
    // a rounded shape; small things get small corners, panels get big soft ones
    private static void round(GuiGraphics g, int x, int y, int w, int h, int color) {
        int r = Math.max(0, Math.min(9, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            double up = r - i - 0.5;
            int in = (int) Math.round(r - Math.sqrt(r * r - up * up));
            g.fill(x + in, y + i, x + w - in, y + i + 1, color);
            g.fill(x + in, y + h - 1 - i, x + w - in, y + h - i, color);
        }
        g.fill(x, y + r, x + w, y + h - r, color);
    }

    private static int fade(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private String cut(String text, int room) {
        return font.width(text) <= room ? text : font.plainSubstrByWidth(text, room - font.width("..")) + "..";
    }

    // text split into at most "most" lines that fit
    private List<String> wrap(String text, int room, int most) {
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String word : text.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (font.width(next) > room && !line.isEmpty()) {
                lines.add(line);
                line = word;
            } else {
                line = next;
            }
        }
        lines.add(line);
        if (lines.size() > most) {
            String last = lines.get(most - 1) + " " + lines.get(most);
            lines = new ArrayList<>(lines.subList(0, most));
            lines.set(most - 1, cut(last, room));
        }
        return lines;
    }

    private void glass(GuiGraphics g, int x, int y, int w, int h) {
        round(g, x - 1, y - 1, w + 2, h + 2, 0x608FA8FF);
        round(g, x, y, w, h, TalentClient.DARKS[TalentClient.darkIndex]);
        // shine along the top, with a bright drop that drifts across
        g.fill(x + 9, y + 1, x + w - 9, y + 2, 0x50FFFFFF);
        g.fill(x + 7, y + 2, x + w - 7, y + 4, 0x16FFFFFF);
        double time = System.currentTimeMillis() / 2600.0 + y * 0.03;
        int glint = x + 12 + (int) ((Math.sin(time) + 1) / 2 * Math.max(1, w - 50));
        g.fill(glint, y + 1, glint + 24, y + 2, 0x90D6E4FF);
        g.fill(glint + 6, y + 2, glint + 18, y + 3, 0x50C9B8FF);
    }

    // section title -> the cards under it
    private List<String> sections() {
        if (!query.isEmpty()) return List.of("RESULTS");
        if (tab.equals("Giveaway")) return List.of("CONTROLS", "GAMES", "CONNECT CHAT");
        return List.of(tab.equals("For You") ? "YOUR FAVORITES" : "OPTIONS");
    }

    private List<Feature> cards(String section) {
        List<Feature> list = new ArrayList<>();
        String find = query.toLowerCase();
        for (Feature f : TalentClient.features) {
            boolean control = List.of("g_go", "g_timer", "g_start", "g_test", "g_reroll", "g_pay", "g_limit", "g_cancel").contains(f.id);
            boolean connect = f.id.startsWith("tw_") || f.id.startsWith("yt_");
            boolean match = switch (section) {
                case "RESULTS" -> (text(f) + " " + f.desc + " " + f.panel).toLowerCase().contains(find);
                case "YOUR FAVORITES" -> f.fav;
                case "CONTROLS" -> control;
                case "CONNECT CHAT" -> connect;
                case "GAMES" -> f.panel.equals("Giveaway") && !control && !connect;
                default -> f.panel.equals(tab);
            };
            if (match) list.add(f);
        }
        return list;
    }

    private String subtitle() {
        if (!Giveaway.statusLine().isEmpty() && query.isEmpty()) return Giveaway.statusLine();
        return switch (query.isEmpty() ? tab : "") {
            case "For You" -> "Your most used buttons, in one place.";
            case "Giveaway" -> "Pick a game, then press START.";
            case "Auction" -> "Highest !bid wins. Hand over the item after they pay.";
            case "Goal" -> "A money goal your viewers can see.";
            case "Profit" -> "What came in and went out.";
            case "Payments" -> "Who paid you, and who you paid.";
            case "Pay Warnings" -> "Stops accidental big payments.";
            case "Reminders" -> "A chime so you don't forget.";
            case "Layout" -> "Move your overlays.";
            case "Style" -> "Make the menu yours.";
            default -> "Everything that matches your search.";
        };
    }

    // ---------- drawing ----------
    @Override
    protected void init() {
        layout();
        search = new EditBox(font, left + 26, top + 8, barWidth() - 36, 12, Component.literal("Search"));
        search.setBordered(false);
        search.setTextColor(0xFFFFFFFF);
        search.setHint(Component.literal("Search for any feature"));
        search.setValue(query);
        search.setResponder(value -> {
            query = value.trim();
            show(null);
        });
        addRenderableWidget(search);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        layout();
        spots.clear();
        long now = System.currentTimeMillis();
        ease = 1f - (float) Math.exp(-(now - lastFrame) / 55.0);
        lastFrame = now;
        shownScroll += (scroll - shownScroll) * ease;
        if (Math.abs(scroll - shownScroll) < 0.6f) shownScroll = scroll;
        int accent = TalentClient.accent();
        g.fill(0, 0, width, height, DIMS[dim]);
        Sky.draw(g, width, height);

        top += (int) (easeOut(now - openedAt, 280f) * 40);
        search.setY(top + 8);
        g.nextStratum();
        glass(g, left, top, barWidth(), 24);
        // magnifying glass
        round(g, left + 9, top + 7, 8, 8, 0xFFB8A8D8);
        g.fill(left + 11, top + 9, left + 15, top + 13, 0xFF241A36);
        g.fill(left + 15, top + 14, left + 18, top + 17, 0xFFB8A8D8);

        drawSidebar(g, mouseX, mouseY);
        String hover = drawContent(g, mouseX, mouseY, accent);
        if (playerW > 0) drawPlayer(g, mouseX, mouseY, accent);
        super.render(g, mouseX, mouseY, delta);

        g.nextStratum();
        if (hover != null) tooltip(g, hover, mouseX, mouseY);
    }

    private void drawSidebar(GuiGraphics g, int mouseX, int mouseY) {
        int y = top + 30;
        int h = tall - 30;
        glass(g, left, y, sideW, h);
        Logo.small(g, left + 7, y + 5);
        g.drawString(font, cut("Lost Client", sideW - 30), left + 27, y + 9, 0xFFB8A8D8, false);
        int each = Math.min(24, (h - 28) / TABS.length);
        int ty = y + 25;
        int index = java.util.Arrays.asList(TABS).indexOf(tab);
        float target = index * each;
        pillY = pillY < 0 ? target : pillY + (target - pillY) * ease;
        if (query.isEmpty()) {
            round(g, left + 4, ty + Math.round(pillY), sideW - 8, each - 2, fade(TalentClient.accent(), 0xB0));
            g.fill(left + 12, ty + Math.round(pillY) + 1, left + sideW - 12, ty + Math.round(pillY) + 2, 0x60FFFFFF);
        }
        for (String name : TABS) {
            boolean picked = query.isEmpty() && tab.equals(name);
            if (!picked && inside(mouseX, mouseY, left + 4, ty, sideW - 8, each - 2)) {
                round(g, left + 4, ty, sideW - 8, each - 2, 0x28FFFFFF);
            }
            g.renderItem(icon(name), left + 8, ty + (each - 2 - 16) / 2);
            g.drawString(font, name, left + 28, ty + (each - 10) / 2, picked ? 0xFFFFFFFF : 0xFFC0B8D0, false);
            spots.add(new Spot(left + 4, ty, sideW - 8, each - 2, null, "tab:" + name));
            ty += each;
        }
    }

    // returns the description to show as a tooltip
    private String drawContent(GuiGraphics g, int mouseX, int mouseY, int accent) {
        int x = left + sideW + 6;
        int y = top + 30;
        int w = barWidth() - sideW - 6;
        int h = tall - 30;
        glass(g, x, y, w, h);
        x += (int) (easeOut(System.currentTimeMillis() - changedAt, 260f) * 30);
        if (detail != null) {
            drawDetail(g, mouseX, mouseY, x, y, w, h);
            return null;
        }
        g.drawString(font, (query.isEmpty() ? tab : "Search").toUpperCase(), x + 10, y + 8, accent, false);
        g.drawString(font, cut(subtitle(), w - 20), x + 10, y + 19, 0xFFD8D0E8, false);

        int viewTop = y + 31;
        int viewBottom = y + h - 4;
        int columns = w >= 250 ? 2 : 1;
        int cardW = (w - 16 - (columns - 1) * 6) / columns;
        int cardH = CARD_HEIGHTS[rowSize];
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        int cy = viewTop - (int) shownScroll;
        String hover = null;

        g.enableScissor(x, viewTop, x + w, viewBottom);
        for (String section : sections()) {
            List<Feature> list = cards(section);
            boolean shut = folded.contains(section);
            g.drawString(font, (shut ? "+ " : "- ") + section, x + 10, cy + 3, 0xFFEDE6FF, false);
            int line = x + 16 + font.width("- " + section);
            g.fill(line, cy + 7, x + w - 10, cy + 8, 0x40D8C8FF);
            if (cy + 14 > viewTop && cy < viewBottom) spots.add(new Spot(x + 6, cy, w - 12, 14, null, section));
            cy += 16;
            if (shut) continue;
            if (list.isEmpty()) {
                String none = section.equals("YOUR FAVORITES") ? "Right click a card to favorite it." : "Nothing found.";
                g.drawString(font, cut(none, w - 20), x + 10, cy + 2, 0xFF9A90AE, false);
                cy += 14;
            }
            for (int i = 0; i < list.size(); i++) {
                Feature f = list.get(i);
                int bx = x + 8 + (i % columns) * (cardW + 6);
                int by = cy + (i / columns) * (cardH + 5);
                if (by + cardH < viewTop || by > viewBottom) continue;
                boolean over = inside(mouseX, mouseY, bx, by, cardW, cardH)
                        && mouseY >= viewTop && mouseY < viewBottom;
                int color = TalentClient.colorOf(f);
                // cards swell a little under the mouse
                float lift = hovers.getOrDefault(f, 0f);
                lift += ((over ? 1f : 0f) - lift) * ease;
                hovers.put(f, lift);
                int grow = Math.round(lift * 2);
                round(g, bx - grow, by - grow / 2, cardW + grow * 2, cardH + grow, 0x408FA8FF);
                round(g, bx - grow + 1, by - grow / 2 + 1, cardW + grow * 2 - 2, cardH + grow - 2, 0x70181240);
                g.fill(bx + 8, by - grow / 2 + 1, bx + cardW - 8, by - grow / 2 + 2, 0x38FFFFFF);
                round(g, bx, by, cardW, cardH, f.on ? fade(color, over ? 0x60 : 0x45) : over ? 0x38FFFFFF : 0x1CFFFFFF);
                int room = cardW - 40;
                int most = rowSize == 2 ? 1 : rowSize == 1 ? 3 : 2;
                g.drawString(font, cut(text(f), room), bx + 8, by + 5, 0xFFFFFFFF, false);
                List<String> lines = wrap(f.desc, room, most);
                for (int n = 0; n < lines.size(); n++) {
                    g.drawString(font, lines.get(n), bx + 8, by + 16 + n * 9, 0xFFB4AAC8, false);
                }
                if (f.isButton) {
                    g.drawString(font, ">", bx + cardW - 16, by + cardH / 2 - 4, 0xFFD8D0E8, false);
                } else {
                    // on = an amethyst block sits in the slot, off = empty slot
                    int sx = bx + cardW - 28;
                    int sy = by + cardH / 2 - 10;
                    round(g, sx, sy, 20, 20, f.on ? 0xFFC9A0FF : 0xFF4A4458);
                    round(g, sx + 1, sy + 1, 18, 18, 0xFF181240);
                    if (f.on) g.renderItem(new ItemStack(Items.AMETHYST_BLOCK), sx + 2, sy + 2);
                }
                if (over) hover = f.desc;
                int visibleTop = Math.max(by, viewTop);
                spots.add(new Spot(bx, visibleTop, cardW, Math.min(by + cardH, viewBottom) - visibleTop, f, null));
            }
            cy += ((list.size() + columns - 1) / columns) * (cardH + 5) + 3;
        }
        g.disableScissor();

        int total = cy + (int) shownScroll - viewTop;
        int view = viewBottom - viewTop;
        maxScroll = Math.max(0, total - view);
        if (maxScroll > 0) {
            int bar = Math.max(14, view * view / total);
            int by = viewTop + (view - bar) * Math.min(scroll, maxScroll) / maxScroll;
            g.fill(x + w - 4, by, x + w - 2, by + bar, 0x90D8C8FF);
        }
        return hover;
    }

    private void drawPlayer(GuiGraphics g, int mouseX, int mouseY, int accent) {
        if (minecraft.player == null) return;
        int x = left + wide - playerW;
        glass(g, x, top, playerW, tall);
        int hour = LocalTime.now().getHour();
        String hello = hour < 5 ? "Up late?" : hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
        g.drawString(font, hello, x + (playerW - font.width(hello)) / 2, top + 8, 0xFFB4AAC8, false);
        String me = cut(minecraft.player.getName().getString(), playerW - 8);
        g.drawString(font, me, x + (playerW - font.width(me)) / 2, top + 19, 0xFFFFFFFF, false);

        int bottom = top + tall - 40;
        int size = Math.max(24, Math.min(46, (bottom - top - 40) / 3));
        InventoryScreen.renderEntityInInventoryFollowsMouse(g, x + 6, top + 34, x + playerW - 6, bottom, size,
                0.0625f, mouseX, mouseY, minecraft.player);
        g.drawString(font, "FPS " + minecraft.getFps(), x + 6, bottom + 17, 0xFFD8D0E8, false);
        g.fill(x + 6, bottom + 29, x + playerW - 6, bottom + 30, accent);
    }

    // the full page for one feature: everything you can change about it
    private void drawDetail(GuiGraphics g, int mouseX, int mouseY, int x, int y, int w, int h) {
        Feature f = detail;
        int color = TalentClient.colorOf(f);
        chip(g, mouseX, mouseY, x + 10, y + 8, "< Back", false, "d:back");
        g.drawString(font, cut(text(f), w - 80), x + 62, y + 12, 0xFFFFFFFF, false);
        g.fill(x + 10, y + 27, x + w - 10, y + 28, fade(color, 0xA0));

        int viewTop = y + 32;
        int viewBottom = y + h - 6;
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        int cy = viewTop - (int) shownScroll;
        g.enableScissor(x, viewTop, x + w, viewBottom);
        for (String line : wrap(f.desc, w - 24, 6)) {
            g.drawString(font, line, x + 12, cy + 2, 0xFFC4CCF0, false);
            cy += 10;
        }
        cy += 8;
        int cx = x + 12;
        if (f.isButton) {
            chip(g, mouseX, mouseY, cx, cy, "Use it now", true, "d:run");
        } else {
            chip(g, mouseX, mouseY, cx, cy, f.on ? "Turned ON" : "Turned OFF", f.on, "d:run");
            if (f.on) g.renderItem(new ItemStack(Items.AMETHYST_BLOCK), cx + 84, cy);
        }
        cy += 24;

        cy = heading(g, x, cy, w, "SHORTCUT KEY");
        chip(g, mouseX, mouseY, cx, cy, binding == f ? "Press a key..." : "Key: " + keyName(f.bind), binding == f, "d:key");
        cy += 22;
        cy = heading(g, x, cy, w, "FAVORITE");
        chip(g, mouseX, mouseY, cx, cy, f.fav ? "In Favorites" : "Add to Favorites", f.fav, "d:fav");
        cy += 22;

        cy = heading(g, x, cy, w, "COLOR");
        int sx = cx;
        for (int i = 0; i <= TalentClient.COLOR_NAMES.length; i++) {
            if (sx + 16 > x + w - 8) {
                sx = cx;
                cy += 19;
            }
            int shade = i == 0 ? TalentClient.accent() : i - 1 < TalentClient.COLORS.length ? TalentClient.COLORS[i - 1]
                    : 0xFF000000 | java.awt.Color.HSBtoRGB((System.currentTimeMillis() % 4000) / 4000f, 0.55f, 1f);
            if (f.color == i) round(g, sx - 2, cy - 2, 20, 20, 0xFFFFFFFF);
            round(g, sx, cy, 16, 16, shade);
            if (i == 0) g.drawString(font, "T", sx + 5, cy + 4, 0xFF101030, false);
            spot(sx, cy, 16, 16, "d:color:" + i);
            sx += 21;
        }
        cy += 24;

        if (f.limits != null && f.limits.length > 1) {
            cy = heading(g, x, cy, w, f.id.equals("dot") ? "SIZE" : "WARN ME AT");
            int lx = cx;
            for (int i = 0; i < f.limits.length; i++) {
                String value = String.valueOf(f.limits[i]);
                chip(g, mouseX, mouseY, lx, cy, value, f.choice % f.limits.length == i, "d:limit:" + i);
                lx += font.width(value) + 20;
            }
            cy += 22;
        }
        if (f.test != null) {
            cy = heading(g, x, cy, w, "WARNING SOUND");
            chip(g, mouseX, mouseY, cx, cy, f.sound ? "Sound ON" : "Sound OFF", f.sound, "d:sound");
            cy += 22;
        }
        cy += 6;
        chip(g, mouseX, mouseY, cx, cy, "Reset this feature", false, "d:reset");
        cy += 22;
        g.disableScissor();

        int total = cy + (int) shownScroll - viewTop;
        maxScroll = Math.max(0, total - (viewBottom - viewTop));
    }

    private int heading(GuiGraphics g, int x, int y, int w, String title) {
        g.drawString(font, title, x + 12, y + 1, 0xFF8FA8FF, false);
        g.fill(x + 18 + font.width(title), y + 5, x + w - 12, y + 6, 0x308FA8FF);
        return y + 13;
    }

    private void chip(GuiGraphics g, int mouseX, int mouseY, int x, int y, String label, boolean lit, String action) {
        int w = font.width(label) + 14;
        boolean over = inside(mouseX, mouseY, x, y, w, 16);
        round(g, x, y, w, 16, lit ? fade(TalentClient.accent(), over ? 0xE0 : 0xB0) : over ? 0x50FFFFFF : 0x28FFFFFF);
        g.fill(x + 6, y + 1, x + w - 6, y + 2, 0x40FFFFFF);
        g.drawString(font, label, x + 7, y + 4, 0xFFFFFFFF, false);
        spot(x, y, w, 16, action);
    }

    // only things you can actually see can be clicked
    private void spot(int x, int y, int w, int h, String action) {
        if (action.equals("d:back") || (y >= top + 60 && y + h <= top + tall)) {
            spots.add(new Spot(x, y, w, h, null, action));
        }
    }

    private void press(String action) {
        Feature f = detail;
        String[] parts = action.split(":");
        switch (parts[1]) {
            case "back" -> show(null);
            case "run" -> TalentClient.click(f);
            case "key" -> binding = binding == f ? null : f;
            case "fav" -> f.fav = !f.fav;
            case "sound" -> f.sound = !f.sound;
            case "color" -> f.color = Integer.parseInt(parts[2]);
            case "limit" -> f.choice = Integer.parseInt(parts[2]);
            default -> {
                f.color = 0;
                f.choice = 0;
                f.sound = false;
                f.bind = 0;
            }
        }
        TalentClient.save();
    }

    // switch pages with a fresh slide-in
    private void show(Feature f) {
        detail = f;
        binding = null;
        scroll = 0;
        shownScroll = 0;
        maxScroll = 0;
        changedAt = System.currentTimeMillis();
    }

    private static float easeOut(long since, float time) {
        float left = 1f - Math.min(1f, since / time);
        return left * left * left;
    }

    private void tooltip(GuiGraphics g, String desc, int mouseX, int mouseY) {
        List<String> lines = wrap(desc, 150, 6);
        int x = Math.max(0, Math.min(mouseX + 10, width - 162));
        int y = Math.max(0, Math.min(mouseY + 12, height - lines.size() * 10 - 8));
        round(g, x - 1, y - 1, 162, lines.size() * 10 + 8, TalentClient.accent());
        round(g, x, y, 160, lines.size() * 10 + 6, 0xFA181240);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), x + 5, y + 4 + i * 10, 0xFFFFFFFF, false);
        }
    }

    // ---------- input ----------
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        int button = event.button();
        if (super.mouseClicked(event, doubleClick)) return true;
        setFocused(null);
        for (Spot spot : spots) {
            if (!inside(mx, my, spot.x(), spot.y(), spot.w(), spot.h())) continue;
            if (spot.f() != null) {
                if (button == 0) {
                    TalentClient.click(spot.f());
                } else {
                    Feature chosen = spot.f();
                    show(chosen);
                    if (button == 2) binding = chosen;
                }
            } else if (spot.section().startsWith("d:")) {
                press(spot.section());
            } else if (spot.section().startsWith("tab:")) {
                tab = spot.section().substring(4);
                show(null);
                search.setValue("");
            } else if (!folded.remove(spot.section())) {
                folded.add(spot.section());
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (binding != null) {
            boolean clear = key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_DELETE
                    || key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_RIGHT_SHIFT;
            binding.bind = clear ? 0 : key;
            binding.wasDown = true;
            binding = null;
            TalentClient.save();
            return true;
        }
        if (detail != null && key == GLFW.GLFW_KEY_ESCAPE) {
            show(null);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (scrollY * 28)));
        return true;
    }

    @Override
    public void removed() {
        TalentClient.save();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
