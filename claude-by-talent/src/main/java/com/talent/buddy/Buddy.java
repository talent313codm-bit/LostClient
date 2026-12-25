package com.talent.buddy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Claude By Talent: /talk C <message>, or hold G and speak. Only you see and hear the replies. */
public class Buddy implements ClientModInitializer {
    private static final int ORANGE = 0xFF8C1A;
    private static final String MODEL = "claude-haiku-5-5";
    private static final String SYSTEM = "You are Claude, talking with a player inside Minecraft Java "
            + "on the DonutSMP server. You cannot see the screen or control the character; you only get "
            + "what they say and the short game status given to you. Reply in plain text, at most three "
            + "short sentences, because replies are shown in chat and read aloud. Do not help break server rules.";

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final List<JsonObject> history = new ArrayList<>();
    private final Mic mic = new Mic();
    private boolean busy;

    @Override
    public void onInitializeClient() {
        keyFile();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("talk").then(branch("C")).then(branch("c"))));

        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("claudebuddy", "main"));
        KeyMapping talkKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("Hold to talk to Claude", GLFW.GLFW_KEY_G, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            boolean down = talkKey.isDown() && mc.player != null && mc.screen == null;
            if (down && !mic.recording() && !busy) {
                if (mic.start()) show("Listening... let go of the key when done.");
                else show("Could not open your microphone.");
            } else if (!down && mic.recording()) {
                heard(mic.stop());
            }
        });
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> branch(String name) {
        return ClientCommandManager.literal(name).then(
                ClientCommandManager.argument("message", StringArgumentType.greedyString()).executes(context -> {
                    ask(StringArgumentType.getString(context, "message"));
                    return 1;
                }));
    }

    private void heard(byte[] audio) {
        if (audio.length < 16000) return; // under half a second
        busy = true;
        show("Working out what you said...");
        Thread thread = new Thread(() -> {
            String text = Speech.listen(audio);
            Minecraft.getInstance().execute(() -> {
                busy = false;
                if (text.isEmpty()) {
                    show("I couldn't make that out. Try again, or type /talk C");
                } else {
                    show("You said: " + text);
                    ask(text);
                }
            });
        });
        thread.setDaemon(true);
        thread.start();
    }

    private void ask(String text) {
        if (busy) {
            show("Still answering, one moment.");
            return;
        }
        String key = readKey();
        if (key.isEmpty()) {
            show("Put your API key in " + keyFile() + " first.");
            return;
        }
        busy = true;

        JsonObject question = message("user", text);
        JsonArray messages = new JsonArray();
        history.forEach(messages::add);
        messages.add(question);

        JsonObject body = new JsonObject();
        body.addProperty("model", MODEL);
        body.addProperty("max_tokens", 2000);
        body.addProperty("system", SYSTEM + status());
        body.add("messages", messages);

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/messages"))
                    .timeout(Duration.ofSeconds(60))
                    .header("x-api-key", key)
                    .header("anthropic-version", "2023-06-01")
                    .header("content-type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            busy = false;
            show("That API key has characters that can't be used. Paste it again.");
            return;
        }

        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .whenComplete((response, error) -> Minecraft.getInstance().execute(() -> {
                    busy = false;
                    if (error != null) {
                        show("Could not reach Claude.");
                        return;
                    }
                    if (response.statusCode() != 200) {
                        show("Claude error " + response.statusCode()
                                + (response.statusCode() == 401 ? " (check your API key)" : " (check your API credit)"));
                        return;
                    }
                    String reply = replyText(response.body());
                    if (reply.isEmpty()) {
                        show("Claude sent no answer. Try again.");
                        return;
                    }
                    history.add(question);
                    history.add(message("assistant", reply));
                    while (history.size() > 12) history.remove(0);
                    show(reply);
                    Speech.say(reply);
                }));
    }

    private static String replyText(String json) {
        try {
            StringBuilder out = new StringBuilder();
            for (JsonElement element : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("content")) {
                JsonObject block = element.getAsJsonObject();
                if ("text".equals(block.get("type").getAsString())) out.append(block.get("text").getAsString());
            }
            return out.toString().trim();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static JsonObject message(String role, String content) {
        JsonObject object = new JsonObject();
        object.addProperty("role", role);
        object.addProperty("content", content);
        return object;
    }

    // coordinates are left out on purpose so they can't show up on a stream
    private static String status() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return "";
        return " Game status now: health " + Math.round(mc.player.getHealth()) + "/20, food "
                + mc.player.getFoodData().getFoodLevel() + "/20, holding "
                + mc.player.getMainHandItem().getHoverName().getString() + ".";
    }

    private static void show(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[Claude By Talent] ").withColor(ORANGE)
                    .append(Component.literal(text).withColor(0xFFFFFF)), false);
    }

    private static Path keyFile() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("claudebuddy-key.txt");
        try {
            if (!Files.exists(file)) Files.writeString(file, "");
        } catch (Exception ignored) {
        }
        return file;
    }

    private static String readKey() {
        try {
            return Files.readString(keyFile()).trim();
        } catch (Exception e) {
            return "";
        }
    }
}
