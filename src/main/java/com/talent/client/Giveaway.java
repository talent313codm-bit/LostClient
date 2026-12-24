package com.talent.client;

import java.io.IOException;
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
    private static String shownStatus = "";
    private static long statusSince;

    private Giveaway() {
    }

    static String statusLine() {
        return status;
    }

    // ---------- menu buttons ----------
    static void addButtons() {
        TalentClient.button("Giveaway", "yt_key", "1. Paste API Key",
                "Copy your YouTube API key, then click. Never show it on stream.");
        TalentClient.button("Giveaway", "yt_link", "2. Paste Live Link",
                "Copy the link of your live stream, then click.");
        TalentClient.button("Giveaway", "yt_connect", "3. Connect", "Links the mod to your live chat.");
        for (Game g : Game.values()) {
            TalentClient.button("Giveaway", "g_" + g.name(), g.label,
                    g.desc + " Click to open joining: !join username");
        }
        TalentClient.button("Giveaway", "g_start", "Start Game", "Closes joining and starts the game.");
        TalentClient.button("Giveaway", "g_pay", "Pay Winner", "Types /pay winner. You add the amount.");
        TalentClient.button("Giveaway", "g_limit", "Max Players", "Change the player limit.");
        TalentClient.button("Giveaway", "g_cancel", "Stop / Clear", "Ends the game and clears the screen.");
    }

    static String label(String id, String fallback) {
        if (id.equals("g_limit")) return "Max Players: " + LIMITS[limitPick];
        if (id.equals("yt_key")) return apiKey.isEmpty() ? fallback : "API Key: saved";
        if (id.equals("yt_link")) return videoId.isEmpty() ? fallback : "Live Link: saved";
        if (id.equals("yt_connect")) return chatId.isEmpty() ? fallback : "YouTube: linked";
        return fallback;
    }

    static void click(String id) {
        Minecraft mc = Minecraft.getInstance();
        switch (id) {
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
            case "g_start" -> start();
            case "g_limit" -> limitPick = (limitPick + 1) % LIMITS.length;
            case "g_pay" -> {
                if (!winners.isEmpty()) {
                    String name = winners.get(payIndex++ % winners.size());
                    mc.setScreen(new ChatScreen("/pay " + name + " ", false));
                }
            }
            case "g_cancel" -> {
                reset();
                status = "";
            }
            default -> {
                if (id.startsWith("g_")) open(Game.valueOf(id.substring(2)));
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
    }

    private static void open(Game chosen) {
        if (chatId.isEmpty()) {
            status = "Link YouTube first (steps 1, 2, 3).";
            return;
        }
        reset();
        game = chosen;
        stage = Stage.JOINING;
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
        roundEnds = System.currentTimeMillis() + 60000;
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
    }

    private static void finish(String id) {
        if (id != null) winners.add(players.get(id));
        else status = "Nobody won this time.";
        stage = Stage.DONE;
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
        boolean needsChat = stage == Stage.JOINING || (stage == Stage.PLAYING && game != Game.ELIMINATE);
        // only read chat while a game needs it, to save your daily YouTube quota
        if (needsChat && !waiting && now >= nextPoll) poll();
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
        if (stage == Stage.JOINING) {
            Matcher match = JOIN.matcher(text);
            if (!match.matches() || players.size() >= LIMITS[limitPick] || players.containsKey(channel)) return;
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
        int width = 0;
        for (String line : lines) width = Math.max(width, mc.font.width(line));
        int left = (g.guiWidth() - width) / 2 - 8;
        g.fill(left, 36, left + width + 16, 42 + lines.size() * 11, 0xD0101014);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(mc.font, lines.get(i), (g.guiWidth() - mc.font.width(lines.get(i))) / 2, 40 + i * 11,
                    i == 0 ? 0xFF6FC3FF : 0xFFFFFFFF, true);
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
        } catch (IOException e) {
            status = "Could not load YouTube settings.";
        }
    }

    private static void save() {
        try {
            Files.write(file(), List.of(apiKey, videoId));
        } catch (IOException e) {
            status = "Could not save YouTube settings.";
        }
    }
}
