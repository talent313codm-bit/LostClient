package com.lost.fps;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import org.lwjgl.glfw.GLFW;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** K opens the menu. Turning FPS Boost off puts your old video settings back. */
public class LostFps implements ClientModInitializer {
    public static boolean boost;
    public static boolean noParticles;
    static boolean counter = true;
    private static final int BLUE = 0xFF6EC3FF;
    private final Properties saved = new Properties();
    private Path file;

    @Override
    public void onInitializeClient() {
        file = FabricLoader.getInstance().getConfigDir().resolve("lostfps.properties");
        load();

        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("lostfps", "main"));
        KeyMapping key = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("Open Lost FPS menu", GLFW.GLFW_KEY_K, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (key.consumeClick()) mc.setScreen(new MenuScreen(this));
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("lostfps", "fps"), (graphics, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!counter) return;
            String text = mc.getFps() + " FPS" + (boost ? "  BOOST" : "");
            graphics.drawString(mc.font, text, 4, 4, BLUE, true);
        });
    }

    void toggle(Minecraft mc) {
        Options o = mc.options;
        if (!boost) {
            saved.setProperty("render", String.valueOf(o.renderDistance().get()));
            saved.setProperty("simulation", String.valueOf(o.simulationDistance().get()));
            saved.setProperty("entityDistance", String.valueOf(o.entityDistanceScaling().get()));
            saved.setProperty("biomeBlend", String.valueOf(o.biomeBlendRadius().get()));
            saved.setProperty("maxFps", String.valueOf(o.framerateLimit().get()));
            saved.setProperty("vsync", String.valueOf(o.enableVsync().get()));
            saved.setProperty("shadows", String.valueOf(o.entityShadows().get()));
            saved.setProperty("particles", o.particles().get().name());
            saved.setProperty("clouds", o.cloudStatus().get().name());
            saved.setProperty("bob", String.valueOf(o.bobView().get()));
            saved.setProperty("screenFx", String.valueOf(o.screenEffectScale().get()));
            saved.setProperty("fovFx", String.valueOf(o.fovEffectScale().get()));
            saved.setProperty("smooth", String.valueOf(o.ambientOcclusion().get()));
            saved.setProperty("blur", String.valueOf(o.menuBackgroundBlurriness().get()));

            o.renderDistance().set(Math.min(6, o.renderDistance().get()));
            o.simulationDistance().set(5);
            o.entityDistanceScaling().set(0.5);
            o.biomeBlendRadius().set(0);
            o.framerateLimit().set(260);
            o.enableVsync().set(false);
            o.entityShadows().set(false);
            o.particles().set(ParticleStatus.MINIMAL);
            o.cloudStatus().set(CloudStatus.OFF);
            o.bobView().set(false);
            o.screenEffectScale().set(0.0);
            o.fovEffectScale().set(0.0);
            o.ambientOcclusion().set(false);
            o.menuBackgroundBlurriness().set(0);
            boost = true;
            noParticles = true;
        } else {
            o.renderDistance().set(Integer.parseInt(saved.getProperty("render", "12")));
            o.simulationDistance().set(Integer.parseInt(saved.getProperty("simulation", "12")));
            o.entityDistanceScaling().set(Double.parseDouble(saved.getProperty("entityDistance", "1.0")));
            o.biomeBlendRadius().set(Integer.parseInt(saved.getProperty("biomeBlend", "2")));
            o.framerateLimit().set(Integer.parseInt(saved.getProperty("maxFps", "120")));
            o.enableVsync().set(Boolean.parseBoolean(saved.getProperty("vsync", "true")));
            o.entityShadows().set(Boolean.parseBoolean(saved.getProperty("shadows", "true")));
            o.particles().set(ParticleStatus.valueOf(saved.getProperty("particles", "ALL")));
            o.cloudStatus().set(CloudStatus.valueOf(saved.getProperty("clouds", "FANCY")));
            o.bobView().set(Boolean.parseBoolean(saved.getProperty("bob", "true")));
            o.screenEffectScale().set(Double.parseDouble(saved.getProperty("screenFx", "1.0")));
            o.fovEffectScale().set(Double.parseDouble(saved.getProperty("fovFx", "1.0")));
            o.ambientOcclusion().set(Boolean.parseBoolean(saved.getProperty("smooth", "true")));
            o.menuBackgroundBlurriness().set(Integer.parseInt(saved.getProperty("blur", "5")));
            boost = false;
            noParticles = false;
        }
        o.save();
        save();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(
                    "[Lost FPS] FPS Boost " + (boost ? "ON" : "OFF")).withColor(BLUE), true);
        }
    }

    private void load() {
        if (!Files.exists(file)) return;
        try (Reader in = Files.newBufferedReader(file)) {
            saved.load(in);
            boost = Boolean.parseBoolean(saved.getProperty("boost", "false"));
            noParticles = Boolean.parseBoolean(saved.getProperty("noParticles", "false"));
            counter = Boolean.parseBoolean(saved.getProperty("counter", "true"));
        } catch (Exception ignored) {
        }
    }

    void save() {
        saved.setProperty("noParticles", String.valueOf(noParticles));
        saved.setProperty("counter", String.valueOf(counter));
        saved.setProperty("boost", String.valueOf(boost));
        try (Writer out = Files.newBufferedWriter(file)) {
            saved.store(out, "Lost FPS");
        } catch (Exception ignored) {
        }
    }
}
