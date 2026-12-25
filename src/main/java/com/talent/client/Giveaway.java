package com.talent.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;

/** Free-to-enter giveaway games run from YouTube live chat. */
final class Giveaway {
    enum Game {
        RAFFLE("Raffle", "One random winner."),
        FIVE("5 Winners", "Five random winners."),
        ELIMINATE("Elimination", "Half the players drop each round until one is left."),
        DICE("Dice Roll", "Everyone rolls 1 to 10000. Highest wins."),
        COIN("Coin Flip", "Chat types !h or !t. Wrong side is out each round."),
        COLORS("Color Pick", "Chat types !red !blue or !green. One color survives each round."),
        GUESS("Number Guess", "Chat types !guess 1-1000. Closest wins."),
        LOWEST("Lowest Unique", "Chat types !guess 1-100. Lowest number nobody else picked wins."),
        MATH("Math Race", "First player to answer the sum wins."),
        SCRAMBLE("Word Scramble", "First player to unscramble the word wins."),
        TYPE("Type Race", "First player to type the code wins."),
        TRIVIA("Trivia", "First correct answer wins.");

        final String label;
        final String desc;

        Game(String label, String desc) {
            this.label = label;
            this.desc = desc;
        }
    }

    private enum Stage { IDLE, JOINING, PLAYING, DONE }

    private static final int[] LIMITS = {1000, 500, 100, 50, 10};
    private static final Pattern VIDEO_ID =
            Pattern.compile("(?:v=|youtu\\.be/|/live/|/video/)([A-Za-z0-9_-]{11})");
    private static final Pattern JOIN =
            Pattern.compile("^!join\\s+(\\.?[A-Za-z0-9_]{3,16})$", Pattern.CASE_INSENSITIVE);
    private static final String[] WORDS = {"obsidian", "netherite", "spawner", "elytra", "totem", "crystal",
            "shulker", "diamond", "creeper", "villager", "emerald", "trident"};
    private static final String[][] TRIVIA = {
            {"Which mob drops ender pearls?", "enderman"}, {"What block do you need for a nether portal?", "obsidian"},
            {"What item saves you from death?", "totem"}, {"Which mob drops blaze rods?", "blaze"},
            {"What do creepers drop?", "gunpowder"}, {"What tool mines obsidian fastest?", "pickaxe"}};

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final Random RANDOM = new Random();

    // players: YouTube channel id -> Minecraft name (one entry per channel and per name)
    private static final Map<String, String> players = new LinkedHashMap<>();
    private static final List<String> alive = new ArrayList<>();       // channel ids still in
    private static final Map<String, String> picks = new LinkedHashMap<>();
    private static final List<String> winners = new ArrayList<>();

    private static String apiKey = "";
    private static String videoId = "";
    private static String chatId = "";
    private static String pageToken = "";
    private static String status = "";
    private static String question = "";
    private static String answer = "";
    private static Game game = Game.RAFFLE;
    private static Stage stage = Stage.IDLE;
    private static Instant listenFrom = Instant.now();
    private static long nextPoll;
    private static long roundEnds;
    private static boolean waiting;
    private static int limitPick;
    private static int payIndex;
    private static int minutes = 1;      // join timer, 1 to 6
    private static long joinEnds;
    private static String shownStatus = "";
    private static long statusSince;

    private static final int[] SLICES = {0xFF8B5CF6, 0xFFEC4899, 0xFFF59E0B, 0xFF10B981, 0xFF3B82F6, 0xFFEF4444};
    private static final long SPIN = 6000;
    private static final List<String> wheel = new ArrayList<>();
    private static String twitchName = "";
    private static volatile Socket twitch;
    private static boolean test;
    private static long revealAt;
    private static long playStart;
    private static double wheelEnd;
    private static int lastTick;

    private Giveaway() {
    }

    static void say(String text) {
        status = text;
    }

    static boolean busy() {
        return stage == Stage.JOINING || stage == Stage.PLAYING;
    }

    static boolean chatReady() {
        return !chatId.isEmpty() || twitch != null;
    }

    static void listenNow() {
        listenFrom = Instant.now();
        pageToken = "";
        nextPoll = 0;
    }

    static String statusLine() {
        return status;
    }

    // ---------- menu buttons ----------
    static void addButtons() {
        TalentClient.button("Giveaway", "tw_name", "Paste Twitch Name",
                "Copy your Twitch username, then click. No key needed.");
        TalentClient.button("Giveaway", "tw_connect", "Connect Twitch", "Reads your Twitch chat. Click again to stop.");
        TalentClient.button("Giveaway", "yt_key", "1. Paste API Key",
                "Copy your YouTube API key, then click. Never show it on stream.");
        TalentClient.button("Giveaway", "yt_link", "2. Paste Live Link",
                "Copy the link of your live stream, then click.");
        TalentClient.button("Giveaway", "yt_connect", "3. Connect", "Links the mod to your live chat.");
        TalentClient.button("Giveaway", "g_go", "START GIVEAWAY",
                "Starts the timer for the picked game. Viewers type !join username");
        for (Game g : Game.values()) {
            TalentClient.button("Giveaway", "g_" + g.name(), g.label,
                    g.desc + " Click to pick it, then press Start.");
        }
        TalentClient.button("Giveaway", "g_timer", "Timer",
                "How long people can join: 1 to 6 minutes. Set it before opening a game.");
        TalentClient.button("Giveaway", "g_start", "Close Entries Now", "Stops the timer early and starts the game.");
        TalentClient.button("Giveaway", "g_test", "Add Test Players",
                "Adds 20 fake players. Press Start first.");
        TalentClient.button("Giveaway", "g_reroll", "Reroll Winner", "Picks someone else if the winner is gone.");
        TalentClient.button("Giveaway", "g_pay", "Pay Winner", "Types /pay winner. You add the amount.");
        TalentClient.button("Giveaway", "g_limit", "Max Players", "Change the player limit.");
        TalentClient.button("Giveaway", "g_cancel", "Stop / Clear", "Ends the game and clears the screen.");
    }

    static String label(String id, String fallback) {
        if (id.equals("g_go")) return "START: " + game.label;
        if (id.equals("g_" + game.name())) return fallback + " (picked)";
        if (id.equals("g_limit")) return "Max Players: " + LIMITS[limitPick];
        if (id.equals("g_timer")) return "Timer: " + minutes + " min";
        if (id.equals("tw_name")) return twitchName.isEmpty() ? fallback : "Twitch: " + twitchName;
        if (id.equals("tw_connect")) return twitch == null ? fallback : "Disconnect Twitch";
        if (id.equals("yt_key")) return apiKey.isEmpty() ? fallback : "API Key: saved";
        if (id.equals("yt_link")) return videoId.isEmpty() ? fallback : "Live Link: saved";
        if (id.equals("yt_connect")) return chatId.isEmpty() ? fallback : "YouTube: linked";
        return fallback;
    }

    static void click(String id) {
        Minecraft mc = Minecraft.getInstance();
        switch (id) {
            case "tw_name" -> {
                String text = mc.keyboardHandler.getClipboard().trim().toLowerCase();
                if (text.matches("[a-z0-9_]{3,25}")) {
                    closeTwitch();
                    twitchName = text;
                    status = "Twitch name saved.";
                    save();
                } else {
                    status = "Copy just your Twitch username first.";
                }
            }
            case "tw_connect" -> {
                if (twitch != null) {
                    closeTwitch();
                    status = "Twitch disconnected.";
                } else {
                    connectTwitch();
                }
            }
            case "g_test" -> addTestPlayers();
            case "g_reroll" -> reroll();
            case "yt_key" -> {
                String text = mc.keyboardHandler.getClipboard().trim();
                if (text.length() < 30 || text.contains(" ")) {
                    status = "That is not an API key. Copy it first.";
                } else {
                    apiKey = text;
                    chatId = "";
                    status = "API key saved.";
                    save();
                }
            }
            case "yt_link" -> {
                Matcher match = VIDEO_ID.matcher(mc.keyboardHandler.getClipboard());
                if (match.find()) {
                    videoId = match.group(1);
                    chatId = "";
                    status = "Live link saved.";
                    save();
                } else {
                    status = "No YouTube video link copied.";
                }
            }
            case "yt_connect" -> connect();
            case "g_timer" -> {
                minutes = minutes % 6 + 1;
                save();
            }
            case "g_start" -> start();
            case "g_go" -> open(game);
            case "g_limit" -> limitPick = (limitPick + 1) % LIMITS.length;
            case "g_pay" -> {
                if (test) {
                    status = "That was a test. Nobody to pay.";
                } else if (!winners.isEmpty()) {
                    String name = winners.get(payIndex++ % winners.size());
                    mc.setScreen(new ChatScreen("/pay " + name + " ", false));
                }
            }
            case "g_cancel" -> {
                reset();
                status = "";
            }
            default -> {
                if (!id.startsWith("g_")) return;
                if (busy()) {
                    status = "Stop the current game first.";
                } else {
                    reset();
                    game = Game.valueOf(id.substring(2));
                    status = "Picked " + game.label + ". Press START.";
                }
            }
        }
    }

    private static void reset() {
        stage = Stage.IDLE;
        players.clear();
        alive.clear();
        picks.clear();
        winners.clear();
        question = "";
        answer = "";
        payIndex = 0;
        test = false;
        revealAt = 0;
        wheel.clear();
    }

    private static void open(Game chosen) {
        if (busy() || Extras.selling()) {
            status = "Finish the current game or auction first.";
            return;
        }
        if (chatId.isEmpty() && twitch == null) {
            status = "Connect Twitch or YouTube first.";
            return;
        }
        reset();
        game = chosen;
        stage = Stage.JOINING;
        joinEnds = System.currentTimeMillis() + minutes * 60_000L;
        listenFrom = Instant.now();
        pageToken = "";
        nextPoll = 0;
        status = "";
    }

    private static void start() {
        if (stage != Stage.JOINING || players.isEmpty()) {
            status = "Open a game and wait for players first.";
            return;
        }
        status = "";
        alive.addAll(players.keySet());
        stage = Stage.PLAYING;
        listenFrom = Instant.now();
        playStart = System.currentTimeMillis();
        roundEnds = playStart + 60000;
        switch (game) {
            case RAFFLE -> drawRandom(1);
            case FIVE -> drawRandom(5);
            case ELIMINATE -> roundEnds = System.currentTimeMillis() + 3000;
            case DICE -> dice();
            case COIN -> question = "Type !h or !t";
            case COLORS -> question = "Type !red !blue or !green";
            case GUESS -> question = "Type !guess 1-1000";
            case LOWEST -> question = "Type !guess 1-100 (lowest unique wins)";
            case MATH -> {
                int a = 12 + RANDOM.nextInt(80);
                int b = 3 + RANDOM.nextInt(9);
                int c = 1 + RANDOM.nextInt(50);
                question = a + " x " + b + " + " + c + " = ?";
                answer = String.valueOf(a * b + c);
            }
            case SCRAMBLE -> {
                answer = WORDS[RANDOM.nextInt(WORDS.length)];
                List<Character> letters = new ArrayList<>();
                for (char ch : answer.toCharArray()) letters.add(ch);
                Collections.shuffle(letters, RANDOM);
                StringBuilder mixed = new StringBuilder("Unscramble: ");
                for (char ch : letters) mixed.append(ch);
                question = mixed.toString();
            }
            case TYPE -> {
                StringBuilder code = new StringBuilder();
                for (int i = 0; i < 6; i++) code.append("abcdefghjkmnpqrstuvwxyz23456789".charAt(RANDOM.nextInt(31)));
                answer = code.toString();
                question = "Type: " + answer;
            }
            case TRIVIA -> {
                String[] pick = TRIVIA[RANDOM.nextInt(TRIVIA.length)];
                question = pick[0];
                answer = pick[1];
            }
        }
    }

    private static void drawRandom(int howMany) {
        List<String> pool = new ArrayList<>(alive);
        Collections.shuffle(pool, RANDOM);
        for (int i = 0; i < Math.min(howMany, pool.size()); i++) winners.add(players.get(pool.get(i)));
        stage = Stage.DONE;
        spin();
    }

    private static void finish(String id) {
        if (id != null) winners.add(players.get(id));
        else status = "Nobody won this time.";
        stage = Stage.DONE;
        spin();
    }

    private static void dice() {
        String best = null;
        int top = 0;
        for (String id : alive) {
            int roll = 1 + RANDOM.nextInt(10000);
            if (roll > top) {
                top = roll;
                best = id;
            }
        }
        question = "Highest roll: " + top;
        finish(best);
    }

    // ---------- runs every game tick ----------
    static void tick() {
        long now = System.currentTimeMillis();
        // time is up: close entries and play the game
        if (stage == Stage.JOINING && now >= joinEnds) {
            if (players.isEmpty()) {
                stage = Stage.IDLE;
                status = "Time is up. Nobody joined.";
            } else {
                start();
            }
        }
        boolean needsChat = Extras.selling() || stage == Stage.JOINING || (stage == Stage.PLAYING && game != Game.ELIMINATE);
        spinSound(now);
        // only read chat while a game needs it, to save your daily YouTube quota
        if (needsChat && !chatId.isEmpty() && !waiting && now >= nextPoll) poll();
        if (test && stage == Stage.PLAYING && picks.isEmpty() && now - playStart > 3000) testAnswers();
        if (stage != Stage.PLAYING || now < roundEnds) return;

        switch (game) {
            case ELIMINATE -> {
                Collections.shuffle(alive, RANDOM);
                int keep = Math.max(1, alive.size() / 2);
                while (alive.size() > keep) alive.remove(alive.size() - 1);
                question = alive.size() + " players left";
                if (alive.size() == 1) finish(alive.get(0));
                roundEnds = now + 3000;
            }
            case COIN -> endRound(RANDOM.nextBoolean() ? "h" : "t");
            case COLORS -> endRound(new String[] {"red", "blue", "green"}[RANDOM.nextInt(3)]);
            case GUESS -> {
                int target = 1 + RANDOM.nextInt(1000);
                question = "The number was " + target;
                String best = null;
                int gap = Integer.MAX_VALUE;
                for (Map.Entry<String, String> pick : picks.entrySet()) {
                    int distance = Math.abs(Integer.parseInt(pick.getValue()) - target);
                    if (distance < gap) {
                        gap = distance;
                        best = pick.getKey();
                    }
                }
                finish(best);
            }
            case LOWEST -> {
                String best = null;
                int low = Integer.MAX_VALUE;
                for (Map.Entry<String, String> pick : picks.entrySet()) {
                    int value = Integer.parseInt(pick.getValue());
                    if (value < low && Collections.frequency(picks.values(), pick.getValue()) == 1) {
                        low = value;
                        best = pick.getKey();
                    }
                }
                finish(best);
            }
            // races: time ran out with no correct answer
            default -> finish(null);
        }
    }

    private static void endRound(String result) {
        if (picks.isEmpty()) {
            finish(null);
            return;
        }
        List<String> survivors = new ArrayList<>();
        for (String id : alive) {
            if (result.equals(picks.get(id))) survivors.add(id);
        }
        picks.clear();
        // if nobody picked right, everyone plays the round again
        if (!survivors.isEmpty()) {
            alive.clear();
            alive.addAll(survivors);
        }
        question = "It was " + result + "! " + alive.size() + " left. Pick again";
        if (alive.size() == 1) finish(alive.get(0));
        roundEnds = System.currentTimeMillis() + 60000;
        listenFrom = Instant.now();
    }

    // ---------- chat messages ----------
    private static void message(String channel, String text) {
        Extras.chat(channel, text);
        if (stage == Stage.JOINING) {
            Matcher match = JOIN.matcher(text);
            if (test || !match.matches() || players.size() >= LIMITS[limitPick] || players.containsKey(channel)) return;
            String name = match.group(1);
            for (String taken : players.values()) {
                if (taken.equalsIgnoreCase(name)) return;
            }
            players.put(channel, name);
            return;
        }
        if (stage != Stage.PLAYING || !alive.contains(channel)) return;
        String low = text.toLowerCase();
        switch (game) {
            case COIN -> {
                if (low.equals("!h") || low.equals("!t")) picks.putIfAbsent(channel, low.substring(1));
            }
            case COLORS -> {
                if (low.equals("!red") || low.equals("!blue") || low.equals("!green")) {
                    picks.putIfAbsent(channel, low.substring(1));
                }
            }
            case GUESS, LOWEST -> {
                Matcher match = Pattern.compile("^!guess\\s+(\\d{1,4})$").matcher(low);
                if (!match.matches()) return;
                int value = Integer.parseInt(match.group(1));
                if (value >= 1 && value <= (game == Game.GUESS ? 1000 : 100)) {
                    picks.putIfAbsent(channel, String.valueOf(value));
                }
            }
            case MATH, SCRAMBLE, TYPE, TRIVIA -> {
                if (low.equals(answer)) finish(channel);
            }
            default -> { }
        }
    }

    // ---------- YouTube ----------
    private static HttpRequest request(String url) {
        // the key goes in a header so it never appears in a web address
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("X-Goog-Api-Key", apiKey).GET().build();
    }

    private static void connect() {
        if (apiKey.isEmpty() || videoId.isEmpty()) {
            status = "Do steps 1 and 2 first.";
            return;
        }
        status = "Connecting...";
        String url = "https://www.googleapis.com/youtube/v3/videos?part=liveStreamingDetails&id=" + videoId;
        send(url, json -> {
            chatId = "";
            for (JsonElement item : json.getAsJsonArray("items")) {
                JsonObject live = item.getAsJsonObject().getAsJsonObject("liveStreamingDetails");
                if (live != null && live.has("activeLiveChatId")) chatId = live.get("activeLiveChatId").getAsString();
            }
            status = chatId.isEmpty() ? "That stream is not live right now." : "Linked to your live chat!";
        });
    }

    private static void poll() {
        waiting = true;
        nextPoll = System.currentTimeMillis() + 6000;
        String url = "https://www.googleapis.com/youtube/v3/liveChat/messages?part=snippet&maxResults=2000&liveChatId="
                + URLEncoder.encode(chatId, StandardCharsets.UTF_8)
                + (pageToken.isEmpty() ? "" : "&pageToken=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8));
        send(url, json -> {
            if (json.has("nextPageToken")) pageToken = json.get("nextPageToken").getAsString();
            if (json.has("pollingIntervalMillis")) {
                nextPoll = System.currentTimeMillis() + Math.max(6000, json.get("pollingIntervalMillis").getAsLong());
            }
            // messages arrive oldest first, so the fastest correct answer wins
            for (JsonElement item : json.getAsJsonArray("items")) {
                JsonObject snippet = item.getAsJsonObject().getAsJsonObject("snippet");
                if (!snippet.has("displayMessage") || !snippet.has("authorChannelId")) continue;
                if (Instant.parse(snippet.get("publishedAt").getAsString()).isBefore(listenFrom.minusSeconds(10))) continue;
                message(snippet.get("authorChannelId").getAsString(),
                        snippet.get("displayMessage").getAsString().trim());
            }
        });
    }

    private interface Handler {
        void accept(JsonObject json);
    }

    private static void send(String url, Handler handler) {
        HTTP.sendAsync(request(url), HttpResponse.BodyHandlers.ofString())
                .whenComplete((response, error) -> Minecraft.getInstance().execute(() -> {
                    waiting = false;
                    if (error != null) {
                        status = "Could not reach YouTube.";
                        return;
                    }
                    if (response.statusCode() != 200) {
                        status = "YouTube error " + response.statusCode()
                                + (response.statusCode() == 403 ? " (check key or daily limit)" : "");
                        nextPoll = System.currentTimeMillis() + 30000;
                        return;
                    }
                    try {
                        handler.accept(JsonParser.parseString(response.body()).getAsJsonObject());
                    } catch (RuntimeException e) {
                        status = "Could not read YouTube's reply.";
                    }
                }));
    }

    // ---------- screen ----------
    static void draw(GuiGraphics g) {
        if (!status.equals(shownStatus)) {
            shownStatus = status;
            statusSince = System.currentTimeMillis();
        }
        if (stage == Stage.IDLE && System.currentTimeMillis() - statusSince > 10000) status = "";

        List<String> lines = new ArrayList<>();
        if (stage != Stage.IDLE) lines.add(game.label.toUpperCase());
        if (stage == Stage.JOINING) {
            lines.add("Type  !join YourMinecraftName");
            long left = Math.max(0, (joinEnds - System.currentTimeMillis() + 999) / 1000);
            lines.add(String.format("Entries close in %d:%02d", left / 60, left % 60));
            lines.add(players.size() + " / " + LIMITS[limitPick] + " players");
        }
        if (stage != Stage.IDLE && !question.isEmpty()) lines.add(question);
        if (stage == Stage.PLAYING && game != Game.ELIMINATE) {
            lines.add(Math.max(0, (roundEnds - System.currentTimeMillis()) / 1000) + "s left");
        }
        if (stage == Stage.DONE && !winners.isEmpty()) lines.add("WINNER: " + String.join(", ", winners));
        if (!status.isEmpty()) lines.add(status);
        if (lines.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        long since = System.currentTimeMillis() - revealAt;
        // while the wheel spins, hide the winner so it stays a surprise
        if (stage == Stage.DONE && !wheel.isEmpty() && since < SPIN + 6000) {
            drawWheel(g, mc, since);
            return;
        }
        int width = 0;
        for (String line : lines) width = Math.max(width, mc.font.width(line));
        int left = (g.guiWidth() - width) / 2 - 8;
        g.fill(left, 36, left + width + 16, 42 + lines.size() * 11, 0xD0101014);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(mc.font, lines.get(i), (g.guiWidth() - mc.font.width(lines.get(i))) / 2, 40 + i * 11,
                    i == 0 ? 0xFF6FC3FF : 0xFFFFFFFF, true);
        }
    }

    // ---------- the prize wheel ----------
    private static void spin() {
        wheel.clear();
        if (winners.isEmpty()) return;
        String winner = winners.get(0);
        List<String> others = new ArrayList<>(players.values());
        others.remove(winner);
        Collections.shuffle(others, RANDOM);
        wheel.addAll(others.subList(0, Math.min(11, others.size())));
        int spot = RANDOM.nextInt(wheel.size() + 1);
        wheel.add(spot, winner);
        double slice = Math.PI * 2 / wheel.size();
        // six full turns, then stop with the winner under the pointer
        wheelEnd = Math.PI * 2 * 6 - (spot + 0.2 + RANDOM.nextDouble() * 0.6) * slice;
        revealAt = System.currentTimeMillis();
        lastTick = 0;
    }

    private static double turned(long since) {
        double left = 1 - Math.min(1.0, since / (double) SPIN);
        return wheelEnd * (1 - left * left * left);
    }

    // which slice sits under the pointer at the top
    private static int pointed(double turn) {
        double at = (Math.PI * 2 - turn % (Math.PI * 2)) % (Math.PI * 2);
        return (int) (at / (Math.PI * 2 / wheel.size())) % wheel.size();
    }

    private static void spinSound(long now) {
        Minecraft mc = Minecraft.getInstance();
        if (wheel.isEmpty() || now - revealAt > SPIN || mc.player == null) return;
        int passed = (int) (turned(now - revealAt) / (Math.PI * 2 / wheel.size()));
        if (passed != lastTick) {
            lastTick = passed;
            mc.player.playSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_HAT.value(), 0.6f, 1.5f);
        }
    }

    private static void drawWheel(GuiGraphics g, Minecraft mc, long since) {
        double turn = turned(since);
        int r = Math.max(36, Math.min(80, g.guiHeight() / 4));
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2 - 10;
        double slice = Math.PI * 2 / wheel.size();
        for (int dy = -r - 3; dy <= r + 3; dy++) {
            int half = (int) Math.sqrt((r + 3) * (r + 3) - dy * dy);
            int start = -half;
            int current = 0;
            for (int dx = -half; dx <= half + 1; dx++) {
                int color = 0;
                if (dx <= half) {
                    if (dx * dx + dy * dy > r * r) {
                        color = 0xFFFFE8A0;
                    } else {
                        double angle = Math.atan2(dx, -dy) - turn;
                        angle = ((angle % (Math.PI * 2)) + Math.PI * 2) % (Math.PI * 2);
                        int index = (int) (angle / slice) % wheel.size();
                        // the last slice never matches the first one's colour
                        int shade = index == wheel.size() - 1 && index % SLICES.length == 0 ? 2 : index % SLICES.length;
                        color = SLICES[shade];
                    }
                }
                if (color != current) {
                    if (current != 0) g.fill(cx + start, cy + dy, cx + dx, cy + dy + 1, current);
                    start = dx;
                    current = color;
                }
            }
        }
        g.fill(cx - 8, cy - 8, cx + 8, cy + 8, 0xFF140E22);
        Logo.small(g, cx - 8, cy - 8);
        for (int i = 0; i < 9; i++) g.fill(cx - 8 + i, cy - r - 10 + i, cx + 9 - i, cy - r - 9 + i, 0xFFFFFFFF);

        String name = wheel.get(pointed(turn));
        boolean landed = since >= SPIN;
        String text = landed ? "WINNER: " + String.join(", ", winners) + (test ? "  (test)" : "") : name;
        int w = mc.font.width(text) + 16;
        int y = cy + r + 10;
        g.fill(cx - w / 2, y, cx + w / 2, y + 17, 0xF0140E22);
        g.drawString(mc.font, text, cx - mc.font.width(text) / 2, y + 5, landed ? 0xFFFFD36E : 0xFFFFFFFF, true);
        if (!landed) return;
        // confetti
        double t = (since - SPIN) / 1000.0;
        for (int i = 0; i < 120; i++) {
            int x = (int) ((i * 131 % Math.max(1, g.guiWidth())) + Math.sin(t * 3 + i) * 8);
            int fall = (int) (t * (35 + i * 17 % 50) - i * 29 % 90);
            if (fall > 0 && fall < g.guiHeight()) g.fill(x, fall, x + 3, fall + 4, SLICES[i % SLICES.length]);
        }
    }

    // ---------- test players and rerolls ----------
    private static void addTestPlayers() {
        if (stage != Stage.JOINING) {
            status = "Press Start first.";
            return;
        }
        if (!players.isEmpty() && !test) {
            status = "Real players joined. No test players.";
            return;
        }
        test = true;
        for (int i = 1; i <= 20; i++) players.put("test" + i, "TestPlayer" + i);
    }

    private static void testAnswers() {
        if (game == Game.MATH || game == Game.SCRAMBLE || game == Game.TYPE || game == Game.TRIVIA) {
            finish(alive.get(RANDOM.nextInt(alive.size())));
            return;
        }
        for (String id : alive) {
            String pick = switch (game) {
                case COIN -> RANDOM.nextBoolean() ? "h" : "t";
                case COLORS -> new String[] {"red", "blue", "green"}[RANDOM.nextInt(3)];
                case GUESS -> String.valueOf(1 + RANDOM.nextInt(1000));
                case LOWEST -> String.valueOf(1 + RANDOM.nextInt(100));
                default -> "";
            };
            picks.put(id, pick);
        }
    }

    private static void reroll() {
        if (stage != Stage.DONE || winners.isEmpty()) {
            status = "Finish a game first.";
            return;
        }
        List<String> pool = new ArrayList<>(players.values());
        pool.removeAll(winners);
        if (pool.isEmpty()) {
            status = "Nobody else to pick.";
            return;
        }
        winners.set(0, pool.get(RANDOM.nextInt(pool.size())));
        payIndex = 0;
        spin();
    }

    // ---------- Twitch chat (read only, no key or password) ----------
    private static void connectTwitch() {
        if (twitchName.isEmpty()) {
            status = "Paste your Twitch name first.";
            return;
        }
        String channel = twitchName;
        status = "Connecting to Twitch...";
        Socket socket = new Socket();
        twitch = socket;
        Thread reader = new Thread(() -> readTwitch(socket, channel), "lostclient-twitch");
        reader.setDaemon(true);
        reader.start();
    }

    private static void readTwitch(Socket socket, String channel) {
        Minecraft mc = Minecraft.getInstance();
        String host = "irc.chat.twitch.tv";
        try (socket) {
            socket.connect(new java.net.InetSocketAddress(host, 6697), 10000);
            SSLSocket secure = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(socket, host, 6697, true);
            SSLParameters checks = secure.getSSLParameters();
            checks.setEndpointIdentificationAlgorithm("HTTPS"); // make sure it really is Twitch
            secure.setSSLParameters(checks);
            OutputStream out = secure.getOutputStream();
            // "justinfan" names are Twitch's anonymous read-only logins
            out.write(("NICK justinfan" + (10000 + RANDOM.nextInt(80000)) + "\r\nJOIN #" + channel + "\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(secure.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("PING")) {
                    out.write("PONG :tmi.twitch.tv\r\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    continue;
                }
                if (line.contains(" 366 ")) mc.execute(() -> status = "Reading Twitch chat: " + channel);
                int bang = line.indexOf('!');
                int mark = line.indexOf(" PRIVMSG #");
                if (!line.startsWith(":") || bang < 0 || mark < 0) continue;
                int colon = line.indexOf(" :", mark);
                if (colon < 0) continue;
                String user = "tw:" + line.substring(1, bang);
                String text = line.substring(colon + 2).trim();
                mc.execute(() -> message(user, text));
            }
        } catch (IOException e) {
            // closing the socket ends the loop this way too
        }
        mc.execute(() -> {
            if (twitch == socket) {
                twitch = null;
                status = "Twitch connection lost. Connect again.";
            }
        });
    }

    private static void closeTwitch() {
        Socket socket = twitch;
        twitch = null;
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException e) {
            status = "Could not close Twitch.";
        }
    }

    // ---------- saving your key and link (stays on your computer) ----------
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("talent-youtube.txt");
    }

    static void load() {
        try {
            if (!Files.exists(file())) return;
            List<String> lines = Files.readAllLines(file());
            if (lines.size() > 0) apiKey = lines.get(0);
            if (lines.size() > 1) videoId = lines.get(1);
            if (lines.size() > 2) twitchName = lines.get(2);
            if (lines.size() > 3 && lines.get(3).matches("[1-6]")) minutes = Integer.parseInt(lines.get(3));
        } catch (IOException e) {
            status = "Could not load YouTube settings.";
        }
    }

    private static void save() {
        try {
            Files.write(file(), List.of(apiKey, videoId, twitchName, String.valueOf(minutes)));
        } catch (IOException e) {
            status = "Could not save YouTube settings.";
        }
    }
}
