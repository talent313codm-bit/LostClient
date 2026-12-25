package com.talent.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.sounds.SoundEvents;

/** Auction, goal, profit, payments, pay warnings, reminders and the movable overlays. */
final class Extras {
    private static final Pattern GOT = Pattern.compile(
            "^([A-Za-z0-9_.]{1,17}) paid you \\$ ?([0-9][0-9.,]*[KMBT]?)\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENT = Pattern.compile(
            "^You paid ([A-Za-z0-9_.]{1,17}) \\$ ?([0-9][0-9.,]*[KMBT]?)\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BID = Pattern.compile(
            "^!bid\\s+\\$?([0-9]{1,9}(?:\\.[0-9]{1,2})?[kmb]?)(?:\\s+(\\.?[a-z0-9_]{3,16}))?$",
            Pattern.CASE_INSENSITIVE);

    private static final int[] SECONDS = {15, 30, 60, 120, 180};
    private static final long[] MIN_BIDS = {0, 10_000, 100_000, 1_000_000, 10_000_000};
    private static final long[] GOALS = {1_000_000, 10_000_000, 50_000_000, 100_000_000, 500_000_000, 1_000_000_000};
    private static final long[] WARN_AT = {1_000_000, 10_000_000, 100_000_000};
    private static final int[] REMIND = {0, 15, 30, 60};

    private static int secondsPick = 2;
    private static int minPick;
    private static int goalPick = 1;
    private static int warnPick;
    private static int remindPick;

    // auction
    private static boolean selling;
    private static long auctionEnds;
    private static long shownUntil;
    private static long topBid;
    private static String topName = "";
    private static String item = "";
    private static String result = "";
    private static int bids;
    private static final Map<String, String> names = new HashMap<>();   // chat account -> Minecraft name

    // money, this session
    private static double received;
    private static double paid;
    private static final List<String> history = new ArrayList<>();

    private static long remindAt;
    private static String heldCommand = "";
    private static long heldUntil;

    // overlays: goal, profit, payments, auction
    static final String[] OVERLAYS = {"Goal", "Profit", "Payments", "Auction"};
    static final int[][] DEFAULTS = {{4, 28}, {4, 62}, {4, 108}, {4, 172}};
    static final int[][] pos = {{4, 28}, {4, 62}, {4, 108}, {4, 172}};
    static final int[][] size = {{130, 28}, {130, 40}, {130, 62}, {150, 50}};

    private Extras() {
    }

    static void addButtons() {
        TalentClient.button("Auction", "au_start", "Start Auction",
                "Hold the item, then click. Viewers type !bid 500k YourMinecraftName");
        TalentClient.button("Auction", "au_stop", "End Auction Now", "Sells to the highest bidder right away.");
        TalentClient.button("Auction", "au_time", "Auction Timer", "15, 30, 60, 120 or 180 seconds.");
        TalentClient.button("Auction", "au_min", "Min Bid", "Lower bids are ignored.");
        TalentClient.toggle("Auction", "au_extend", "Extend on Bid", "Adds 10 seconds for each new top bid.");
        TalentClient.button("Auction", "au_pay", "Show /pay Command",
                "Tells you what the winner should type to pay you.");

        TalentClient.toggle("Goal", "hud_goal", "Goal Bar", "Progress bar of money received this session.");
        TalentClient.button("Goal", "goal_amount", "Goal Amount", "Click to change your goal.");

        TalentClient.toggle("Profit", "hud_profit", "Profit Box", "Money in, money out and profit this session.");
        TalentClient.button("Profit", "money_reset", "Reset Session", "Sets the money numbers back to zero.");

        TalentClient.toggle("Payments", "hud_payments", "Payments Box", "Your last 4 payments on screen.");
        TalentClient.button("Payments", "pay_last", "Pay Back Last",
                "Types /pay for the last person who paid you. You add the amount.");

        TalentClient.toggle("Pay Warnings", "pay_warn", "Big Pay Warning",
                "Big /pay commands must be sent twice within 10 seconds.");
        TalentClient.button("Pay Warnings", "warn_at", "Warn At", "How big a payment has to be.");

        TalentClient.button("Reminders", "remind", "Remind Me", "Repeats a chime: off, 15, 30 or 60 minutes.");

        TalentClient.button("Layout", "move", "Move Overlays", "Drag your boxes where you want them.");
        TalentClient.button("Layout", "move_reset", "Reset Positions", "Puts every box back.");
    }

    static String label(String id, String fallback) {
        return switch (id) {
            case "au_time" -> "Timer: " + SECONDS[secondsPick] + "s";
            case "au_min" -> "Min Bid: " + (MIN_BIDS[minPick] == 0 ? "none" : "$" + money(MIN_BIDS[minPick]));
            case "goal_amount" -> "Goal: $" + money(GOALS[goalPick]);
            case "warn_at" -> "Warn At: $" + money(WARN_AT[warnPick]);
            case "remind" -> REMIND[remindPick] == 0 ? "Reminder: off" : "Every " + REMIND[remindPick] + " min";
            default -> fallback;
        };
    }

    static boolean selling() {
        return selling;
    }

    static void click(String id) {
        Minecraft mc = Minecraft.getInstance();
        switch (id) {
            case "au_start" -> startAuction();
            case "au_stop" -> {
                if (selling) sell();
            }
            case "au_time" -> secondsPick = (secondsPick + 1) % SECONDS.length;
            case "au_min" -> minPick = (minPick + 1) % MIN_BIDS.length;
            case "au_pay" -> Giveaway.say(topName.isEmpty() || selling ? "Finish an auction first."
                    : topName + " types: /pay " + mc.player.getName().getString() + " " + money(topBid));
            case "goal_amount" -> goalPick = (goalPick + 1) % GOALS.length;
            case "money_reset" -> {
                received = 0;
                paid = 0;
                history.clear();
            }
            case "pay_last" -> {
                for (int i = history.size() - 1; i >= 0; i--) {
                    if (!history.get(i).startsWith("+")) continue;
                    mc.setScreen(new ChatScreen("/pay " + history.get(i).split(" ")[1] + " ", false));
                    return;
                }
                Giveaway.say("Nobody has paid you yet.");
            }
            case "warn_at" -> warnPick = (warnPick + 1) % WARN_AT.length;
            case "remind" -> {
                remindPick = (remindPick + 1) % REMIND.length;
                remindAt = System.currentTimeMillis() + REMIND[remindPick] * 60_000L;
            }
            case "move" -> mc.setScreen(new MoveScreen());
            case "move_reset" -> {
                for (int i = 0; i < pos.length; i++) pos[i] = DEFAULTS[i].clone();
            }
            default -> { }
        }
        save();
    }

    // ---------- auction ----------
    private static void startAuction() {
        Minecraft mc = Minecraft.getInstance();
        if (selling || Giveaway.busy()) {
            Giveaway.say("Finish the current game or auction first.");
            return;
        }
        if (!Giveaway.chatReady()) {
            Giveaway.say("Connect Twitch or YouTube first.");
            return;
        }
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) {
            Giveaway.say("Hold the item you want to sell.");
            return;
        }
        item = mc.player.getMainHandItem().getCount() + "x " + mc.player.getMainHandItem().getHoverName().getString();
        selling = true;
        topBid = 0;
        topName = "";
        result = "";
        bids = 0;
        names.clear();
        auctionEnds = System.currentTimeMillis() + SECONDS[secondsPick] * 1000L;
        Giveaway.listenNow();
        Giveaway.say("Auction started: " + item);
    }

    static void chat(String account, String text) {
        if (!selling) return;
        Matcher match = BID.matcher(text);
        if (!match.matches()) return;
        if (match.group(2) != null) names.put(account, match.group(2));
        String name = names.get(account);
        long amount = Math.round(amount(match.group(1)));
        if (name == null || amount <= topBid || amount < Math.max(1, MIN_BIDS[minPick])) return;
        topBid = amount;
        topName = name;
        bids++;
        if (TalentClient.on("au_extend")) auctionEnds += 10_000;
        chime();
    }

    private static void sell() {
        selling = false;
        shownUntil = System.currentTimeMillis() + 60_000;
        result = topName.isEmpty() ? "No bids" : "SOLD to " + topName + " for $" + money(topBid);
        Giveaway.say(result);
        chime();
    }

    // ---------- money ----------
    static void gameMessage(String line) {
        Matcher got = GOT.matcher(line);
        if (got.matches()) {
            double value = amount(got.group(2));
            received += value;
            remember("+ " + got.group(1) + " $" + money(value));
            // 1% slack because the server shortens big numbers
            if (!selling && got.group(1).equalsIgnoreCase(topName) && value >= topBid * 0.99) {
                result = "PAID by " + topName;
                Giveaway.say(result);
            }
            return;
        }
        Matcher sent = SENT.matcher(line);
        if (sent.matches()) {
            double value = amount(sent.group(2));
            paid += value;
            remember("- " + sent.group(1) + " $" + money(value));
        }
    }

    private static void remember(String entry) {
        history.add(entry);
        if (history.size() > 4) history.remove(0);
    }

    // returns false to hold a command back
    static boolean allowCommand(String command) {
        if (!TalentClient.on("pay_warn")) return true;
        String[] parts = command.trim().split("\\s+");
        if (parts.length != 3 || !parts[0].equalsIgnoreCase("pay")) return true;
        if (amount(parts[2]) < WARN_AT[warnPick]) return true;
        long now = System.currentTimeMillis();
        if (command.equals(heldCommand) && now < heldUntil) {
            heldCommand = "";
            return true;
        }
        heldCommand = command;
        heldUntil = now + 10_000;
        Giveaway.say("Big payment! Send it again within 10s to confirm.");
        chime();
        return false;
    }

    static double amount(String text) {
        String s = text.replace(",", "").toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return 0;
        double times = switch (s.charAt(s.length() - 1)) {
            case 'k' -> 1e3;
            case 'm' -> 1e6;
            case 'b' -> 1e9;
            case 't' -> 1e12;
            default -> 1;
        };
        if (times > 1) s = s.substring(0, s.length() - 1);
        try {
            return Double.parseDouble(s) * times;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String money(double value) {
        double a = Math.abs(value);
        String unit = a >= 1e12 ? "T" : a >= 1e9 ? "B" : a >= 1e6 ? "M" : a >= 1e3 ? "K" : "";
        double shown = a >= 1e12 ? value / 1e12 : a >= 1e9 ? value / 1e9 : a >= 1e6 ? value / 1e6
                : a >= 1e3 ? value / 1e3 : value;
        String text = String.format(Locale.ROOT, "%.2f", shown);
        return text.replaceAll("\\.?0+$", "") + unit;
    }

    private static void chime() {
        Minecraft mc = Minecraft.getInstance();
        if (TalentClient.on("sounds") && mc.player != null) {
            mc.player.playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.0f, 1.4f);
        }
    }

    // ---------- every tick ----------
    static void tick() {
        long now = System.currentTimeMillis();
        if (selling && now >= auctionEnds) sell();
        if (REMIND[remindPick] > 0 && now >= remindAt) {
            remindAt = now + REMIND[remindPick] * 60_000L;
            Giveaway.say("Reminder!");
            chime();
        }
    }

    // ---------- overlays ----------
    static void draw(GuiGraphics g) {
        long now = System.currentTimeMillis();
        if (TalentClient.on("hud_goal")) {
            box(g, 0, "Goal $" + money(received) + " / $" + money(GOALS[goalPick]));
            int w = size[0][0] - 10;
            int x = pos[0][0] + 5;
            int y = pos[0][1] + 17;
            g.fill(x, y, x + w, y + 6, 0x60FFFFFF);
            g.fill(x, y, x + (int) (w * Math.min(1.0, received / GOALS[goalPick])), y + 6, TalentClient.accent());
        }
        if (TalentClient.on("hud_profit")) {
            box(g, 1, "In  $" + money(received), "Out  $" + money(paid), "Profit  $" + money(received - paid));
        }
        if (TalentClient.on("hud_payments")) {
            List<String> lines = new ArrayList<>(history);
            lines.add(0, history.isEmpty() ? "No payments yet" : "Payments");
            box(g, 2, lines.toArray(new String[0]));
        }
        if (selling) {
            long left = Math.max(0, (auctionEnds - now + 999) / 1000);
            box(g, 3, "AUCTION  " + item, "Type !bid 500k YourName",
                    topName.isEmpty() ? "No bids yet" : "$" + money(topBid) + "  " + topName + "  (" + bids + ")",
                    left + "s left");
        } else if (now < shownUntil) {
            box(g, 3, "AUCTION  " + item, result);
        }
    }

    private static void box(GuiGraphics g, int which, String... lines) {
        Minecraft mc = Minecraft.getInstance();
        int x = pos[which][0];
        int y = pos[which][1];
        int w = size[which][0];
        for (String line : lines) w = Math.max(w, mc.font.width(line) + 10);
        g.fill(x, y, x + w, y + size[which][1], TalentClient.DARKS[TalentClient.darkIndex]);
        g.fill(x, y, x + 2, y + size[which][1], TalentClient.accent());
        for (int i = 0; i < lines.length; i++) {
            g.drawString(mc.font, lines[i], x + 6, y + 5 + i * 11, i == 0 ? TalentClient.accent() : 0xFFFFFFFF, true);
        }
    }

    // ---------- saving ----------
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("lostclient-extras.txt");
    }

    static void load() {
        try {
            if (!Files.exists(file())) return;
            String[] v = String.join(" ", Files.readAllLines(file())).trim().split("\\s+");
            secondsPick = Integer.parseInt(v[0]) % SECONDS.length;
            minPick = Integer.parseInt(v[1]) % MIN_BIDS.length;
            goalPick = Integer.parseInt(v[2]) % GOALS.length;
            warnPick = Integer.parseInt(v[3]) % WARN_AT.length;
            for (int i = 0; i < pos.length; i++) {
                pos[i][0] = Integer.parseInt(v[4 + i * 2]);
                pos[i][1] = Integer.parseInt(v[5 + i * 2]);
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Lost Client could not load extras: " + e);
        }
    }

    static void save() {
        StringBuilder text = new StringBuilder(secondsPick + " " + minPick + " " + goalPick + " " + warnPick);
        for (int[] p : pos) text.append(' ').append(p[0]).append(' ').append(p[1]);
        try {
            Files.writeString(file(), text.toString());
        } catch (IOException e) {
            System.err.println("Lost Client could not save extras: " + e);
        }
    }
}
