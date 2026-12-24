package com.talent.client;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

/** Click GUI: a category list, one draggable window per category, and settings that open under each row. */
final class Menu extends Screen {
    private static final int W = 116;
    private static final int HEAD = 20;
    private static final int[] ROW_SIZES = {16, 19, 14};
    private static final int[] ROW_COUNTS = {10, 14, 7};
    private static final int[] DIMS = {0x40000000, 0xA0000000, 0x00000000};

    // window name -> x, y, open, folded
    static final Map<String, int[]> windows = new LinkedHashMap<>();
    static int rowSize;
    static int rowCount;
    static int dim;

    private static final Map<String, Integer> scrolls = new LinkedHashMap<>();
    private static String query = "";

    private record Row(Feature f, String setting) { }

    private EditBox search;
    private Feature expanded;
    private Feature binding;
    private String dragging;
    private int grabX;
    private int grabY;
    private final Map<String, Long> appeared = new LinkedHashMap<>();

    Menu() {
        super(Component.literal("Owl V1"));
    }

    static void resetLayout() {
        windows.clear();
        scrolls.clear();
    }

    static void closeAll() {
        for (Map.Entry<String, int[]> entry : windows.entrySet()) {
            if (!entry.getKey().equals("Main") && !entry.getKey().equals("Style")) entry.getValue()[2] = 0;
        }
    }

    private static List<String> names() {
        List<String> names = new ArrayList<>();
        names.add("Favorites");
        names.addAll(List.of(TalentClient.PANELS));
        names.add("Player");
        return names;
    }

    private static ItemStack icon(String name) {
        return new ItemStack(switch (name) {
            case "Favorites" -> Items.NETHER_STAR;
            case "HUD" -> Items.COMPASS;
            case "PvP" -> Items.END_CRYSTAL;
            case "Alerts" -> Items.BELL;
            case "Commands" -> Items.WRITABLE_BOOK;
            case "Visual" -> Items.SPYGLASS;
            case "Boost" -> Items.FIREWORK_ROCKET;
            case "Money" -> Items.EMERALD;
            case "Giveaway" -> Items.CAKE;
            case "Style" -> Items.BRUSH;
            case "Player" -> Items.ARMOR_STAND;
            default -> Items.ENDER_PEARL;
        });
    }

    private int[] window(String name) {
        int[] at = windows.get(name);
        if (at == null) {
            if (name.equals("Main")) {
                at = new int[] {6, 30, 1, 0};
            } else if (name.equals("Player")) {
                at = new int[] {width - 102, 30, width >= 470 ? 1 : 0, 0};
            } else if (name.equals("Search")) {
                at = new int[] {width / 2 - W / 2, 30, 1, 0};
            } else {
                int column = name.equals("Giveaway") ? 2 : 1;
                boolean start = name.equals("Favorites") || name.equals("Giveaway");
                at = new int[] {6 + column * (W + 6), 30, start ? 1 : 0, 0};
            }
            windows.put(name, at);
        }
        at[0] = Math.max(0, Math.min(at[0], width - 40));
        at[1] = Math.max(0, Math.min(at[1], height - HEAD));
        return at;
    }

    // windows on screen, back to front
    private List<String> visible() {
        window("Main");
        for (String name : names()) window(name);
        if (!query.isEmpty()) return List.of("Search");
        List<String> shown = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : windows.entrySet()) {
            if (entry.getValue()[2] == 1 && !entry.getKey().equals("Search")) shown.add(entry.getKey());
        }
        return shown;
    }

    private void toFront(String name) {
        int[] at = windows.remove(name);
        if (at != null) windows.put(name, at);
    }

    private void open(String name) {
        int[] at = window(name);
        appeared.remove(name);
        at[2] = 1 - at[2];
        if (at[2] == 0) return;
        // put a newly opened window in the first free column
        for (int x = 6 + W + 6; x + W <= width; x += W + 6) {
            boolean free = true;
            for (Map.Entry<String, int[]> other : windows.entrySet()) {
                int[] o = other.getValue();
                if (!other.getKey().equals(name) && o[2] == 1 && Math.abs(o[0] - x) < W && o[1] < 60) free = false;
            }
            if (free) {
                at[0] = x;
                at[1] = 30;
                break;
            }
        }
        toFront(name);
    }

    private List<Feature> modules(String name) {
        List<Feature> list = new ArrayList<>();
        String find = query.toLowerCase();
        for (Feature f : TalentClient.features) {
            boolean match = switch (name) {
                case "Favorites" -> f.fav;
                case "Search" -> (text(f) + " " + f.desc + " " + f.panel).toLowerCase().contains(find);
                default -> f.panel.equals(name);
            };
            if (match) list.add(f);
        }
        return list;
    }

    private List<Row> rows(String name) {
        List<Row> rows = new ArrayList<>();
        for (Feature f : modules(name)) {
            rows.add(new Row(f, null));
            if (f != expanded) continue;
            rows.add(new Row(f, "bind"));
            rows.add(new Row(f, "fav"));
            rows.add(new Row(f, "color"));
            if (f.limits != null && f.limits.length > 1) rows.add(new Row(f, "limit"));
            if (f.test != null) rows.add(new Row(f, "sound"));
        }
        return rows;
    }

    private int bodyRows(String name, int size) {
        int[] at = window(name);
        int fit = Math.max(1, (height - at[1] - HEAD - 16) / ROW_SIZES[rowSize]);
        return Math.min(size, Math.min(ROW_COUNTS[rowCount], fit));
    }

    private int bodyHeight(String name) {
        int[] at = window(name);
        if (at[3] == 1) return 0;
        if (name.equals("Player")) return 150;
        if (name.equals("Main")) return names().size() * ROW_SIZES[rowSize] + 3 + (bannerFits(at[1]) ? 38 : 0);
        int shown = bodyRows(name, rows(name).size());
        int footer = name.equals("Giveaway") && !Giveaway.statusLine().isEmpty() ? 12 : 0;
        return Math.max(1, shown) * ROW_SIZES[rowSize] + 3 + footer;
    }

    private int widthOf(String name) {
        return name.equals("Player") ? 96 : W;
    }

    private static String text(Feature f) {
        return switch (f.id) {
            case "color" -> "Color: " + TalentClient.COLOR_NAMES[TalentClient.colorIndex];
            case "back" -> "Back: " + TalentClient.DARK_NAMES[TalentClient.darkIndex];
            case "pheight" -> "Row Size: " + new String[] {"Normal", "Big", "Small"}[rowSize];
            case "prows" -> "Window Rows: " + ROW_COUNTS[rowCount];
            case "pdim" -> "Dim: " + new String[] {"Soft", "Dark", "Off"}[dim];
            default -> Giveaway.label(f.id, f.label);
        };
    }

    private static String keyName(int key) {
        if (key <= 0) return "None";
        if (key >= GLFW.GLFW_KEY_F1 && key <= GLFW.GLFW_KEY_F12) return "F" + (key - GLFW.GLFW_KEY_F1 + 1);
        String name = GLFW.glfwGetKeyName(key, 0);
        return name == null ? "Key " + key : name.toUpperCase();
    }

    // ---------- drawing ----------
    private static void round(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 3, y, x + w - 3, y + 1, color);
        g.fill(x + 1, y + 1, x + w - 1, y + 3, color);
        g.fill(x, y + 3, x + w, y + h - 3, color);
        g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, color);
        g.fill(x + 3, y + h - 1, x + w - 3, y + h, color);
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

    @Override
    protected void init() {
        int w = Math.min(220, width - 20);
        search = new EditBox(font, width / 2 - w / 2 + 8, 11, w - 16, 12, Component.literal("Search"));
        search.setBordered(false);
        search.setTextColor(0xFFFFFFFF);
        search.setHint(Component.literal("Search for anything..."));
        search.setValue(query);
        search.setResponder(value -> {
            query = value.trim();
            scrolls.remove("Search");
            expanded = null;
        });
        addRenderableWidget(search);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, DIMS[dim]);
        if (TalentClient.on("fireflies")) forest(g);
        int accent = TalentClient.accent();
        Feature hovered = null;

        for (String name : visible()) {
            g.nextStratum();
            int[] at = window(name);
            // each window glides in when it first appears
            long born = appeared.computeIfAbsent(name, key -> System.currentTimeMillis());
            float left = 1f - Math.min(1f, (System.currentTimeMillis() - born) / 180f);
            int x = at[0];
            int y = at[1] + (int) (left * left * 24);
            int w = widthOf(name);
            int body = bodyHeight(name);
            round(g, x - 1, y - 1, w + 2, HEAD + body + 2, fade(accent, 0x55));
            round(g, x, y, w, HEAD + body, TalentClient.DARKS[TalentClient.darkIndex]);
            if (name.equals("Main")) Logo.small(g, x + 3, y + 2);
            else g.renderItem(icon(name), x + 3, y + 2);
            g.drawString(font, name.equals("Main") ? "Owl V1" : name, x + 23, y + 6, 0xFFFFFFFF, false);
            g.fill(x + 6, y + HEAD - 1, x + w - 6, y + HEAD, accent);
            if (at[3] == 1) continue;
            y += HEAD + 1;
            if (name.equals("Main")) {
                drawMain(g, x, y, mouseX, mouseY);
            } else if (name.equals("Player")) {
                drawPlayer(g, x, y, w, mouseX, mouseY);
            } else {
                Feature over = drawModules(g, name, x, y, mouseX, mouseY);
                if (over != null) hovered = over;
            }
        }

        g.nextStratum();
        int barW = Math.min(220, width - 20);
        round(g, width / 2 - barW / 2 - 1, 5, barW + 2, 20, fade(accent, 0x77));
        round(g, width / 2 - barW / 2, 6, barW, 18, 0xF4140E22);
        super.render(g, mouseX, mouseY, delta);
        g.drawString(font, "Left: use | Right: settings | Middle: set key", 6, height - 11, fade(accent, 0xFF), true);

        if (hovered != null && binding == null) {
            g.nextStratum();
            tooltip(g, hovered.desc, mouseX, mouseY);
        }
    }

    private void drawMain(GuiGraphics g, int x, int y, int mouseX, int mouseY) {
        int h = ROW_SIZES[rowSize];
        for (String name : names()) {
            boolean on = window(name)[2] == 1;
            if (on) round(g, x + 3, y, W - 6, h - 1, fade(TalentClient.accent(), 0x55));
            if (inside(mouseX, mouseY, x, y, W, h)) g.fill(x + 3, y, x + W - 3, y + h - 1, 0x20FFFFFF);
            g.drawString(font, name, x + 9, y + (h - 8) / 2, on ? 0xFFFFFFFF : 0xFF9A9AA6, false);
            g.drawString(font, on ? "-" : "+", x + W - 14, y + (h - 8) / 2, 0xFF9A9AA6, false);
            y += h;
        }
        if (bannerFits(window("Main")[1])) Logo.big(g, x + (W - 32) / 2, y + 4);
    }

    private boolean bannerFits(int top) {
        return top + HEAD + names().size() * ROW_SIZES[rowSize] + 41 <= height - 12;
    }

    // pine trees along the bottom and drifting fireflies
    private void forest(GuiGraphics g) {
        for (int i = 0, x = 0; x < width + 20; i++, x += 17) {
            int tall = 26 + (i * 37 % 29);
            for (int row = 0; row < tall; row += 3) {
                int half = 2 + row * 11 / tall - (row % 12 == 9 ? 3 : 0);
                g.fill(x - half, height - tall + row, x + half, height - tall + row + 3, 0xB0120A26);
            }
        }
        double time = System.currentTimeMillis() / 1000.0;
        for (int i = 0; i < 36; i++) {
            int x = (int) ((i * 97 + 31) % Math.max(1, width) + Math.sin(time * 0.5 + i) * 14);
            int y = (int) (height - 8 - (i * 53 % Math.max(1, height - 16)) + Math.cos(time * 0.7 + i * 2) * 9);
            int glow = (int) (110 + 100 * Math.sin(time * 2 + i * 1.7));
            g.fill(x - 1, y - 1, x + 3, y + 3, fade(0xFFFFD36E, glow / 5));
            g.fill(x, y, x + 2, y + 2, fade(0xFFFFD36E, Math.max(0, glow)));
        }
    }

    private void drawPlayer(GuiGraphics g, int x, int y, int w, int mouseX, int mouseY) {
        if (minecraft.player == null) return;
        int hour = LocalTime.now().getHour();
        String hello = hour < 5 ? "Up late?" : hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
        g.drawString(font, hello, x + (w - font.width(hello)) / 2, y + 3, 0xFF9A9AA6, false);
        String me = cut(minecraft.player.getName().getString(), w - 6);
        g.drawString(font, me, x + (w - font.width(me)) / 2, y + 13, TalentClient.accent(), false);
        InventoryScreen.renderEntityInInventoryFollowsMouse(g, x + 6, y + 24, x + w - 6, y + 124, 40, 0.0625f,
                mouseX, mouseY, minecraft.player);
        String money = "Earned $" + String.format("%,.0f", TalentClient.earned);
        String fps = "FPS " + minecraft.getFps();
        g.drawString(font, cut(money, w - 6), x + 4, y + 128, 0xFF5CE68A, false);
        g.drawString(font, fps, x + 4, y + 138, 0xFFC0C0C8, false);
    }

    private Feature drawModules(GuiGraphics g, String name, int x, int y, int mouseX, int mouseY) {
        List<Row> rows = rows(name);
        int h = ROW_SIZES[rowSize];
        int shown = bodyRows(name, rows.size());
        int scroll = Math.max(0, Math.min(scrolls.getOrDefault(name, 0), rows.size() - shown));
        scrolls.put(name, scroll);
        Feature hovered = null;
        if (rows.isEmpty()) {
            g.drawString(font, name.equals("Favorites") ? "Right click > Fav" : "Nothing found", x + 8, y + 4, 0xFF9A9AA6, false);
        }
        for (int i = scroll; i < scroll + shown; i++) {
            Row row = rows.get(i);
            Feature f = row.f();
            boolean over = inside(mouseX, mouseY, x, y, W, h);
            int color = TalentClient.colorOf(f);
            int textY = y + (h - 8) / 2;
            if (row.setting() == null) {
                if (f.on) round(g, x + 3, y, W - 6, h - 1, fade(color, 0x40));
                if (over) {
                    g.fill(x + 3, y, x + W - 3, y + h - 1, 0x20FFFFFF);
                    hovered = f;
                }
                g.drawString(font, cut(text(f), W - 36), x + 8, textY, f.on ? 0xFFFFFFFF : 0xFFB0B0BA, false);
                if (f.isButton) {
                    g.drawString(font, ">", x + W - 13, textY, color, false);
                } else {
                    // switch with a sliding knob
                    f.anim += ((f.on ? 1f : 0f) - f.anim) * 0.3f;
                    int sx = x + W - 24;
                    int sy = y + (h - 8) / 2;
                    round(g, sx, sy, 18, 8, f.on ? color : 0xFF44444E);
                    round(g, sx + 1 + Math.round(f.anim * 9), sy + 1, 7, 6, 0xFFFFFFFF);
                }
            } else {
                g.fill(x + 3, y, x + W - 3, y + h - 1, over ? 0x40FFFFFF : 0x30000000);
                g.fill(x + 6, y, x + 7, y + h - 1, color);
                String label = switch (row.setting()) {
                    case "bind" -> binding == f ? "Press a key..." : "Key: " + keyName(f.bind);
                    case "fav" -> "Favorite: " + (f.fav ? "Yes" : "No");
                    case "color" -> "Color: " + (f.color == 0 ? "Theme" : TalentClient.COLOR_NAMES[f.color - 1]);
                    case "limit" -> (f.id.equals("dot") ? "Size: " : "Warn at: ") + f.limit();
                    default -> "Sound: " + (f.sound ? "On" : "Off");
                };
                g.drawString(font, label, x + 12, textY, 0xFFC0C0C8, false);
            }
            y += h;
        }
        if (name.equals("Giveaway") && !Giveaway.statusLine().isEmpty()) {
            g.drawString(font, cut(Giveaway.statusLine(), W - 10), x + 6, y + Math.max(0, shown == 0 ? h : 0) + 3,
                    0xFFFFC940, false);
        }
        if (rows.size() > shown) {
            int track = shown * h;
            int bar = Math.max(8, track * shown / rows.size());
            int top = y - track + (track - bar) * scroll / (rows.size() - shown);
            g.fill(x + W - 2, top, x + W - 1, top + bar, TalentClient.accent());
        }
        return hovered;
    }

    private void tooltip(GuiGraphics g, String desc, int mouseX, int mouseY) {
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String word : desc.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (font.width(next) > 150 && !line.isEmpty()) {
                lines.add(line);
                line = word;
            } else {
                line = next;
            }
        }
        lines.add(line);
        int x = Math.max(0, Math.min(mouseX + 10, width - 162));
        int y = Math.max(0, Math.min(mouseY + 10, height - lines.size() * 10 - 8));
        round(g, x - 1, y - 1, 162, lines.size() * 10 + 8, TalentClient.accent());
        round(g, x, y, 160, lines.size() * 10 + 6, 0xFA140E22);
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
        List<String> shown = visible();
        for (int n = shown.size() - 1; n >= 0; n--) {
            String name = shown.get(n);
            int[] at = window(name);
            int w = widthOf(name);
            if (!inside(mx, my, at[0], at[1], w, HEAD + bodyHeight(name))) continue;
            toFront(name);
            if (my < at[1] + HEAD) {
                if (button == 1) {
                    at[3] = 1 - at[3];
                } else {
                    dragging = name;
                    grabX = (int) mx - at[0];
                    grabY = (int) my - at[1];
                }
                return true;
            }
            int index = (int) ((my - at[1] - HEAD - 1) / ROW_SIZES[rowSize]);
            if (name.equals("Main")) {
                if (index >= 0 && index < names().size()) open(names().get(index));
                TalentClient.save();
            } else if (!name.equals("Player")) {
                List<Row> rows = rows(name);
                if (index >= 0 && index < bodyRows(name, rows.size())) {
                    press(rows.get(scrolls.getOrDefault(name, 0) + index), button);
                }
            }
            return true;
        }
        binding = null;
        return false;
    }

    private void press(Row row, int button) {
        Feature f = row.f();
        if (row.setting() == null) {
            if (button == 1) {
                expanded = expanded == f ? null : f;
            } else if (button == 2) {
                expanded = f;
                binding = f;
            } else {
                TalentClient.click(f);
            }
            return;
        }
        switch (row.setting()) {
            case "bind" -> binding = binding == f ? null : f;
            case "fav" -> f.fav = !f.fav;
            case "color" -> f.color = (f.color + 1) % (TalentClient.COLOR_NAMES.length + 1);
            case "limit" -> f.choice++;
            default -> f.sound = !f.sound;
        }
        TalentClient.save();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (binding != null) {
            int key = event.key();
            boolean clear = key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_DELETE
                    || key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_RIGHT_SHIFT;
            binding.bind = clear ? 0 : key;
            binding.wasDown = true;
            binding = null;
            TalentClient.save();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        List<String> shown = visible();
        for (int n = shown.size() - 1; n >= 0; n--) {
            String name = shown.get(n);
            int[] at = window(name);
            if (!inside(mx, my, at[0], at[1], widthOf(name), HEAD + bodyHeight(name))) continue;
            scrolls.merge(name, -(int) Math.signum(scrollY), Integer::sum);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragging != null) {
            int[] at = window(dragging);
            at[0] = (int) event.x() - grabX;
            at[1] = (int) event.y() - grabY;
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging != null) {
            dragging = null;
            TalentClient.save();
            return true;
        }
        return super.mouseReleased(event);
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
