package com.talent.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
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
import net.minecraft.world.level.Level;
import org.lwjgl.glfw.GLFW;

public class TalentClient implements ClientModInitializer {
    private static class Feature {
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

    private static final String[] PANELS = {"HUD", "Items", "Alerts", "Commands", "Visual", "Boost", "Money",
            "Giveaway", "Style"};
    private static final String[] COLOR_NAMES = {"White", "Sky", "Pink", "Purple", "Green", "Gold", "Red", "Rainbow"};
    private static final int[] COLORS = {0xFFFFFFFF, 0xFF6FC3FF, 0xFFFF7EC8, 0xFFB38CFF, 0xFF5CE68A, 0xFFFFC940,
            0xFFFF5C5C};
    private static final String[] DARK_NAMES = {"Light", "Medium", "Solid"};
    private static final int[] DARKS = {0x70101014, 0xC0101014, 0xF0101014};
    private static final Pattern PAID = Pattern.compile(
            "^([A-Za-z0-9_.]{1,17}) paid you \\$ ?([0-9][0-9.,]*[KMBT]?)\\.?$", Pattern.CASE_INSENSITIVE);
    // fallback when the name is not in the player list: the word right before !join
    private static final Pattern NAME_BEFORE_JOIN = Pattern.compile(
            "([A-Za-z0-9_.]{3,17})[^A-Za-z0-9_!]*!join", Pattern.CASE_INSENSITIVE);

    private static final List<Feature> features = new ArrayList<>();
    private static final Set<String> entries = new LinkedHashSet<>();
    private static final List<Long> clicks = new ArrayList<>();
    private static final int[][] spots = new int[PANELS.length][]; // x, y, folded, scroll
    private static final long started = System.currentTimeMillis();
    private static int colorIndex = 1;
    private static int darkIndex = 1;
    private static String winner = "";
    // menu layout choices you can change in the Style panel
    private static final int[] WIDTHS = {100, 120, 84};
    private static final int[] ROW_COUNTS = {8, 12, 16, 5};
    private static final int[] ROW_HEIGHTS = {13, 16, 11};
    private static final int[] DIMS = {0x60000000, 0xB0000000, 0x00000000};
    private static final String[] SIZE_NAMES = {"Normal", "Big", "Small"};
    private static final String[] DIM_NAMES = {"Soft", "Dark", "Off"};
    private static int widthPick;
    private static int rowsPick;
    private static int heightPick;
    private static int dimPick;
    private static String lastPayer = "";
    private static String popup = "";
    private static long popupTime;
    private static double earned;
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
        Feature f = add("Items", id, label, desc);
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

    private static void command(String id, String label, String desc, String command) {
        Feature f = add("Commands", id, label, desc);
        f.command = command;
        f.isButton = true;
    }

    private static void toggle(String panel, String id, String label, String desc) {
        Feature f = add(panel, id, label, desc);
        if (id.equals("dot")) f.limits = new int[] {1, 2, 3};
    }

    private static void button(String panel, String id, String label, String desc) {
        add(panel, id, label, desc).isButton = true;
    }

    private static void register() {
        info("fps", "FPS", "Shows your frames per second.", mc -> "FPS " + mc.getFps());
        info("cps", "CPS", "Shows your left clicks per second.", mc -> "CPS " + clicks.size());
        info("ping", "Ping", "Shows your delay to the server.", mc -> ping(mc));
        info("xyz", "Coordinates", "Shows where you are.", mc -> "XYZ " + mc.player.getBlockX() + " " + mc.player.getBlockY() + " " + mc.player.getBlockZ());
        info("nether", "Nether Coords", "Converts your position between Nether and Overworld.", mc -> netherCoords(mc));
        info("facing", "Facing", "Which way you are looking.", mc -> "Facing " + mc.player.getDirection().getName());
        info("yaw", "Yaw", "Your left and right look angle.", mc -> String.format("Yaw %.1f", net.minecraft.util.Mth.wrapDegrees(mc.player.getYRot())));
        info("pitch", "Pitch", "Your up and down look angle.", mc -> String.format("Pitch %.1f", mc.player.getXRot()));
        info("chunk", "Chunk", "Which chunk you are in.", mc -> "Chunk " + (mc.player.getBlockX() >> 4) + " " + (mc.player.getBlockZ() >> 4));
        info("inchunk", "Spot In Chunk", "Your block position inside the chunk.", mc -> "In chunk " + (mc.player.getBlockX() & 15) + " " + (mc.player.getBlockZ() & 15));
        info("biome", "Biome", "The biome you are standing in.", mc -> "Biome " + mc.level.getBiome(mc.player.blockPosition()).getRegisteredName().replace("minecraft:", ""));
        info("light", "Light Level", "Light where you stand.", mc -> "Light " + mc.level.getMaxLocalRawBrightness(mc.player.blockPosition()));
        info("speed", "Speed", "Blocks per second.", mc -> String.format("Speed %.1f b/s", speed));
        info("clock", "Clock", "Real time from your computer.", mc -> "Time " + LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")));
        info("date", "Date", "Today's date.", mc -> LocalDate.now().toString());
        info("played", "Play Time", "How long the game has been open.", mc -> "Played " + span(System.currentTimeMillis() - started));
        info("day", "World Day", "Which in-game day it is.", mc -> "Day " + (mc.level.getDayTime() / 24000));
        info("mctime", "Game Time", "The time inside Minecraft.", mc -> gameTime(mc));
        info("memory", "Memory", "How much memory the game is using.", mc -> memory());
        info("online", "Players Online", "How many players the server lists.", mc -> mc.getConnection() == null ? null : "Online " + mc.getConnection().getOnlinePlayers().size());
        info("server", "Server", "The server you are on.", mc -> mc.getCurrentServer() == null ? "Singleplayer" : mc.getCurrentServer().ip);
        info("health", "Health", "Your health as a number.", mc -> String.format("Health %.1f", mc.player.getHealth()));
        info("absorb", "Absorption", "Your extra yellow health.", mc -> String.format("Absorption %.1f", mc.player.getAbsorptionAmount()));
        info("food", "Food", "Your hunger as a number.", mc -> "Food " + mc.player.getFoodData().getFoodLevel());
        info("sat", "Saturation", "Hidden hunger that drains first.", mc -> String.format("Saturation %.1f", mc.player.getFoodData().getSaturationLevel()));
        info("armorpts", "Armor Points", "Your total armor value.", mc -> "Armor " + mc.player.getArmorValue());
        info("level", "XP Level", "Your experience level.", mc -> "Level " + mc.player.experienceLevel);
        info("slots", "Free Slots", "Empty spaces in your inventory.", mc -> "Free slots " + freeSlots(mc));
        info("held", "Held Item", "Name of the item in your hand.", mc -> mc.player.getMainHandItem().isEmpty() ? null : mc.player.getMainHandItem().getHoverName().getString());
        info("helddur", "Held Durability", "Uses left on your held item.", mc -> durability("Held", mc.player.getMainHandItem()));
        info("durhead", "Helmet Durability", "Uses left on your helmet.", mc -> durability("Helmet", mc.player.getItemBySlot(EquipmentSlot.HEAD)));
        info("durchest", "Chestplate Durability", "Uses left on your chestplate.", mc -> durability("Chestplate", mc.player.getItemBySlot(EquipmentSlot.CHEST)));
        info("durlegs", "Leggings Durability", "Uses left on your leggings.", mc -> durability("Leggings", mc.player.getItemBySlot(EquipmentSlot.LEGS)));
        info("durfeet", "Boots Durability", "Uses left on your boots.", mc -> durability("Boots", mc.player.getItemBySlot(EquipmentSlot.FEET)));
        info("duroffhand", "Offhand Durability", "Uses left on your offhand.", mc -> durability("Offhand", mc.player.getItemBySlot(EquipmentSlot.OFFHAND)));
        counter("n_totem_of_undying", "Totems", "Counts your totems. Right click: set a low warning.", Items.TOTEM_OF_UNDYING);
        counter("n_end_crystal", "Crystals", "Counts your crystals. Right click: set a low warning.", Items.END_CRYSTAL);
        counter("n_obsidian", "Obsidian", "Counts your obsidian. Right click: set a low warning.", Items.OBSIDIAN);
        counter("n_respawn_anchor", "Anchors", "Counts your anchors. Right click: set a low warning.", Items.RESPAWN_ANCHOR);
        counter("n_glowstone", "Glowstone", "Counts your glowstone. Right click: set a low warning.", Items.GLOWSTONE);
        counter("n_ender_pearl", "Pearls", "Counts your pearls. Right click: set a low warning.", Items.ENDER_PEARL);
        counter("n_golden_apple", "Gapples", "Counts your gapples. Right click: set a low warning.", Items.GOLDEN_APPLE);
        counter("n_enchanted_golden_apple", "God Apples", "Counts your god apples. Right click: set a low warning.", Items.ENCHANTED_GOLDEN_APPLE);
        counter("n_experience_bottle", "XP Bottles", "Counts your xp bottles. Right click: set a low warning.", Items.EXPERIENCE_BOTTLE);
        counter("n_arrow", "Arrows", "Counts your arrows. Right click: set a low warning.", Items.ARROW);
        counter("n_cobweb", "Cobwebs", "Counts your cobwebs. Right click: set a low warning.", Items.COBWEB);
        counter("n_water_bucket", "Water", "Counts your water. Right click: set a low warning.", Items.WATER_BUCKET);
        counter("n_lava_bucket", "Lava", "Counts your lava. Right click: set a low warning.", Items.LAVA_BUCKET);
        counter("n_firework_rocket", "Rockets", "Counts your rockets. Right click: set a low warning.", Items.FIREWORK_ROCKET);
        counter("n_elytra", "Elytras", "Counts your elytras. Right click: set a low warning.", Items.ELYTRA);
        counter("n_shield", "Shields", "Counts your shields. Right click: set a low warning.", Items.SHIELD);
        counter("n_cooked_beef", "Steak", "Counts your steak. Right click: set a low warning.", Items.COOKED_BEEF);
        counter("n_golden_carrot", "Gold Carrots", "Counts your gold carrots. Right click: set a low warning.", Items.GOLDEN_CARROT);
        counter("n_bread", "Bread", "Counts your bread. Right click: set a low warning.", Items.BREAD);
        counter("n_diamond", "Diamonds", "Counts your diamonds. Right click: set a low warning.", Items.DIAMOND);
        counter("n_diamond_block", "Diamond Blocks", "Counts your diamond blocks. Right click: set a low warning.", Items.DIAMOND_BLOCK);
        counter("n_netherite_ingot", "Netherite", "Counts your netherite. Right click: set a low warning.", Items.NETHERITE_INGOT);
        counter("n_netherite_scrap", "Scrap", "Counts your scrap. Right click: set a low warning.", Items.NETHERITE_SCRAP);
        counter("n_ancient_debris", "Debris", "Counts your debris. Right click: set a low warning.", Items.ANCIENT_DEBRIS);
        counter("n_emerald", "Emeralds", "Counts your emeralds. Right click: set a low warning.", Items.EMERALD);
        counter("n_emerald_block", "Emerald Blocks", "Counts your emerald blocks. Right click: set a low warning.", Items.EMERALD_BLOCK);
        counter("n_gold_ingot", "Gold", "Counts your gold. Right click: set a low warning.", Items.GOLD_INGOT);
        counter("n_iron_ingot", "Iron", "Counts your iron. Right click: set a low warning.", Items.IRON_INGOT);
        counter("n_coal", "Coal", "Counts your coal. Right click: set a low warning.", Items.COAL);
        counter("n_redstone", "Redstone", "Counts your redstone. Right click: set a low warning.", Items.REDSTONE);
        counter("n_lapis_lazuli", "Lapis", "Counts your lapis. Right click: set a low warning.", Items.LAPIS_LAZULI);
        counter("n_quartz", "Quartz", "Counts your quartz. Right click: set a low warning.", Items.QUARTZ);
        counter("n_amethyst_shard", "Amethyst", "Counts your amethyst. Right click: set a low warning.", Items.AMETHYST_SHARD);
        counter("n_shulker_box", "Plain Shulkers", "Counts your plain shulkers. Right click: set a low warning.", Items.SHULKER_BOX);
        counter("n_ender_chest", "Ender Chests", "Counts your ender chests. Right click: set a low warning.", Items.ENDER_CHEST);
        counter("n_chest", "Chests", "Counts your chests. Right click: set a low warning.", Items.CHEST);
        counter("n_hopper", "Hoppers", "Counts your hoppers. Right click: set a low warning.", Items.HOPPER);
        counter("n_spawner", "Spawners", "Counts your spawners. Right click: set a low warning.", Items.SPAWNER);
        counter("n_tnt", "TNT", "Counts your tnt. Right click: set a low warning.", Items.TNT);
        counter("n_gunpowder", "Gunpowder", "Counts your gunpowder. Right click: set a low warning.", Items.GUNPOWDER);
        counter("n_blaze_rod", "Blaze Rods", "Counts your blaze rods. Right click: set a low warning.", Items.BLAZE_ROD);
        counter("n_ender_eye", "Eyes of Ender", "Counts your eyes of ender. Right click: set a low warning.", Items.ENDER_EYE);
        counter("n_slime_ball", "Slime", "Counts your slime. Right click: set a low warning.", Items.SLIME_BALL);
        counter("n_string", "String", "Counts your string. Right click: set a low warning.", Items.STRING);
        counter("n_bone", "Bones", "Counts your bones. Right click: set a low warning.", Items.BONE);
        counter("n_rotten_flesh", "Rotten Flesh", "Counts your rotten flesh. Right click: set a low warning.", Items.ROTTEN_FLESH);
        counter("n_sugar_cane", "Sugar Cane", "Counts your sugar cane. Right click: set a low warning.", Items.SUGAR_CANE);
        counter("n_cactus", "Cactus", "Counts your cactus. Right click: set a low warning.", Items.CACTUS);
        counter("n_kelp", "Kelp", "Counts your kelp. Right click: set a low warning.", Items.KELP);
        counter("n_bamboo", "Bamboo", "Counts your bamboo. Right click: set a low warning.", Items.BAMBOO);
        counter("n_pumpkin", "Pumpkins", "Counts your pumpkins. Right click: set a low warning.", Items.PUMPKIN);
        counter("n_melon_slice", "Melons", "Counts your melons. Right click: set a low warning.", Items.MELON_SLICE);
        counter("n_wheat", "Wheat", "Counts your wheat. Right click: set a low warning.", Items.WHEAT);
        counter("n_carrot", "Carrots", "Counts your carrots. Right click: set a low warning.", Items.CARROT);
        counter("n_potato", "Potatoes", "Counts your potatoes. Right click: set a low warning.", Items.POTATO);
        counter("n_nether_wart", "Nether Wart", "Counts your nether wart. Right click: set a low warning.", Items.NETHER_WART);
        counter("n_oak_log", "Oak Logs", "Counts your oak logs. Right click: set a low warning.", Items.OAK_LOG);
        counter("n_cobblestone", "Cobblestone", "Counts your cobblestone. Right click: set a low warning.", Items.COBBLESTONE);
        counter("n_trident", "Tridents", "Counts your tridents. Right click: set a low warning.", Items.TRIDENT);
        counter("n_mace", "Maces", "Counts your maces. Right click: set a low warning.", Items.MACE);
        counter("n_nether_star", "Nether Stars", "Counts your nether stars. Right click: set a low warning.", Items.NETHER_STAR);
        counter("n_dragon_head", "Dragon Heads", "Counts your dragon heads. Right click: set a low warning.", Items.DRAGON_HEAD);
        alert("lowhp", "Low Health", "Warns when health is low.", new int[] {8, 6, 10, 14}, (mc, n) -> mc.player.getHealth() <= n, "LOW HEALTH");
        alert("lowfood", "Low Food", "Warns when hunger is low.", new int[] {6, 10, 14}, (mc, n) -> mc.player.getFoodData().getFoodLevel() <= n, "EAT SOMETHING");
        alert("nototem", "No Totem", "Warns when your offhand has no totem.", new int[] {0}, (mc, n) -> !mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "NO TOTEM IN OFFHAND");
        alert("lowtotem", "Low Totems", "Warns when totems are running out.", new int[] {2, 1, 4, 8}, (mc, n) -> count(mc, Items.TOTEM_OF_UNDYING) < n, "LOW TOTEMS");
        alert("lowpearl", "Low Pearls", "Warns when pearls are running out.", new int[] {4, 8, 16}, (mc, n) -> count(mc, Items.ENDER_PEARL) < n, "LOW PEARLS");
        alert("lowcrystal", "Low Crystals", "Warns when crystals are running out.", new int[] {16, 32, 64}, (mc, n) -> count(mc, Items.END_CRYSTAL) < n, "LOW CRYSTALS");
        alert("lowobby", "Low Obsidian", "Warns when obsidian is running out.", new int[] {16, 32, 64}, (mc, n) -> count(mc, Items.OBSIDIAN) < n, "LOW OBSIDIAN");
        alert("lowgap", "Low Gapples", "Warns when golden apples are running out.", new int[] {8, 16, 32}, (mc, n) -> count(mc, Items.GOLDEN_APPLE) < n, "LOW GAPPLES");
        alert("lowxp", "Low XP Bottles", "Warns when XP bottles are running out.", new int[] {16, 32, 64}, (mc, n) -> count(mc, Items.EXPERIENCE_BOTTLE) < n, "LOW XP BOTTLES");
        alert("lowrocket", "Low Rockets", "Warns when rockets are running out.", new int[] {8, 16, 64}, (mc, n) -> count(mc, Items.FIREWORK_ROCKET) < n, "LOW ROCKETS");
        alert("lowarrow", "Low Arrows", "Warns when arrows are running out.", new int[] {8, 16, 64}, (mc, n) -> count(mc, Items.ARROW) < n, "LOW ARROWS");
        alert("brkhead", "Helmet Breaking", "Warns when your helmet is nearly broken (percent).", new int[] {20, 10, 35, 50}, (mc, n) -> worn(mc.player.getItemBySlot(EquipmentSlot.HEAD)) < n, "HELMET ALMOST BROKEN");
        alert("brkchest", "Chestplate Breaking", "Warns when your chestplate is nearly broken (percent).", new int[] {20, 10, 35, 50}, (mc, n) -> worn(mc.player.getItemBySlot(EquipmentSlot.CHEST)) < n, "CHESTPLATE ALMOST BROKEN");
        alert("brklegs", "Leggings Breaking", "Warns when your leggings is nearly broken (percent).", new int[] {20, 10, 35, 50}, (mc, n) -> worn(mc.player.getItemBySlot(EquipmentSlot.LEGS)) < n, "LEGGINGS ALMOST BROKEN");
        alert("brkfeet", "Boots Breaking", "Warns when your boots is nearly broken (percent).", new int[] {20, 10, 35, 50}, (mc, n) -> worn(mc.player.getItemBySlot(EquipmentSlot.FEET)) < n, "BOOTS ALMOST BROKEN");
        alert("brkmainhand", "Held Item Breaking", "Warns when your held item is nearly broken (percent).", new int[] {20, 10, 35, 50}, (mc, n) -> worn(mc.player.getItemBySlot(EquipmentSlot.MAINHAND)) < n, "HELD ITEM ALMOST BROKEN");
        alert("full", "Inventory Full", "Warns when you have no empty slot.", new int[] {0}, (mc, n) -> freeSlots(mc) == 0, "INVENTORY FULL");
        alert("fire", "On Fire", "Warns when you are burning.", new int[] {0}, (mc, n) -> mc.player.isOnFire(), "YOU ARE ON FIRE");
        alert("air", "Low Air", "Warns when you are drowning.", new int[] {0}, (mc, n) -> mc.player.getAirSupply() < 80, "LOW AIR");
        alert("lowy", "Near Void", "Warns when you are very low down.", new int[] {-60, -50, 0}, (mc, n) -> mc.player.getBlockY() <= n, "VERY LOW Y LEVEL");
        command("c_ah", "Auction House", "Open the auction house. Types /ah in chat; press Enter to send.", "/ah");
        command("c_ahs", "Sell On AH", "List your held item. Add the price. Types /ah sell in chat; press Enter to send.", "/ah sell ");
        command("c_orders", "Orders", "Open buy orders. Types /orders in chat; press Enter to send.", "/orders");
        command("c_sell", "Sell", "Open the sell menu. Types /sell in chat; press Enter to send.", "/sell");
        command("c_rtp", "Random TP", "Teleport somewhere random. Types /rtp in chat; press Enter to send.", "/rtp");
        command("c_spawn", "Spawn", "Go to spawn. Types /spawn in chat; press Enter to send.", "/spawn");
        command("c_home", "Home", "Go to your home. Types /home in chat; press Enter to send.", "/home");
        command("c_sethome", "Set Home", "Save a home here. Types /sethome in chat; press Enter to send.", "/sethome");
        command("c_tpa", "TPA", "Ask to teleport to a player. Types /tpa in chat; press Enter to send.", "/tpa ");
        command("c_tpahere", "TPA Here", "Ask a player to come to you. Types /tpahere in chat; press Enter to send.", "/tpahere ");
        command("c_pay", "Pay", "Send money. Add name and amount. Types /pay in chat; press Enter to send.", "/pay ");
        command("c_bal", "Balance", "Check your money. Types /bal in chat; press Enter to send.", "/bal");
        command("c_baltop", "Richest", "See the richest players. Types /baltop in chat; press Enter to send.", "/baltop");
        command("c_bounty", "Bounties", "See bounties. Types /bounty in chat; press Enter to send.", "/bounty");
        command("c_team", "Team", "Team commands. Types /team in chat; press Enter to send.", "/team ");
        command("c_settings", "Server Settings", "Open server settings. Types /settings in chat; press Enter to send.", "/settings");
        command("c_rules", "Rules", "Read the server rules. Types /rules in chat; press Enter to send.", "/rules");
        toggle("Visual", "list", "Enabled List", "Shows everything you have switched on.");
        toggle("Visual", "keys", "Keystrokes", "Shows your movement keys.");
        toggle("Visual", "armorhud", "Armor Display", "Shows the gear you are wearing and holding.");
        toggle("Visual", "potions", "Potion Timers", "Time left on your effects.");
        toggle("Visual", "dot", "Dot Crosshair", "Adds a dot. Right click: size.");
        toggle("Visual", "h_cross", "Hide Crosshair", "Hides the normal crosshair.");
        toggle("Visual", "h_score", "Hide Scoreboard", "Hides the side scoreboard.");
        toggle("Visual", "h_boss", "Hide Boss Bar", "Hides bars at the top.");
        toggle("Visual", "h_effects", "Hide Effect Icons", "Hides potion icons.");
        toggle("Visual", "h_title", "Hide Titles", "Hides big screen messages.");
        toggle("Visual", "h_held", "Hide Item Name", "Hides the name above the hotbar.");
        toggle("Boost", "potato", "Potato Graphics", "Lowest common settings for more FPS.");
        toggle("Boost", "norain", "No Rain", "Hides rain and storms on your screen.");
        toggle("Boost", "sprint", "Toggle Sprint", "Press sprint once to keep running.");
        toggle("Boost", "sneak", "Toggle Sneak", "Press sneak once to stay sneaking.");
        toggle("Boost", "particles", "Few Particles", "Fewer particles.");
        toggle("Boost", "clouds", "No Clouds", "Turns clouds off.");
        toggle("Boost", "shadows", "No Entity Shadows", "Removes shadows under mobs.");
        toggle("Boost", "smooth", "No Smooth Light", "Turns smooth lighting off.");
        toggle("Boost", "short", "Short View", "Render distance 6.");
        toggle("Boost", "vsync", "VSync Off", "Stops your screen limiting FPS.");
        toggle("Boost", "maxfps", "Unlimited FPS", "Removes the FPS cap.");
        toggle("Boost", "bob", "No View Bobbing", "Stops the camera bouncing.");
        toggle("Boost", "nausea", "No Screen Wobble", "Stops nausea and portal wobble.");
        toggle("Boost", "fovfx", "Steady FOV", "Stops FOV changing with speed.");
        toggle("Boost", "tilt", "No Hurt Shake", "Stops the camera tilting when hit.");
        toggle("Money", "popups", "Pay Popups", "Shows when someone pays you.");
        moneyInfo("earned", "Money Earned", "Money received since the game started.", mc -> "Earned $" + money(earned));
        moneyInfo("paycount", "Payments Got", "How many payments you received.", mc -> "Payments " + payments);
        moneyInfo("bigpay", "Biggest Payment", "Your biggest payment this session.", mc -> "Biggest $" + money(biggest));
        moneyInfo("lastpay", "Last Payer", "Who paid you last.", mc -> lastPayer.isEmpty() ? null : "Last from " + lastPayer);
        moneyInfo("rate", "Money Per Hour", "Earnings per hour this session.", mc -> "Per hour $" + money(earned * 3600000.0 / Math.max(60000, System.currentTimeMillis() - started)));
        toggle("Giveaway", "collect", "Collect Entries", "Players who type !join in chat are entered.");
        button("Giveaway", "draw", "Draw Winner", "Picks one entry at random.");
        button("Giveaway", "paywin", "Pay Winner", "Types /pay winner. You add the amount and press Enter.");
        button("Giveaway", "clear", "Clear Entries", "Empties the list for a new giveaway.");
        button("Style", "color", "Color", "Changes the theme color.");
        button("Style", "back", "Background", "Changes how see-through boxes are.");
        toggle("Style", "shadow", "Text Shadow", "Adds a shadow behind text.");
        toggle("Style", "swap", "Swap HUD Sides", "Moves info right and the list left.");
        button("Style", "pwidth", "Panel Width", "Makes menu panels wider or narrower.");
        button("Style", "prows", "Rows Shown", "How many entries each panel shows.");
        button("Style", "pheight", "Row Size", "Makes menu rows taller or shorter.");
        button("Style", "pdim", "Menu Dim", "How dark the game gets behind the menu.");
        button("Style", "foldall", "Fold All", "Folds or opens every panel.");
        button("Style", "alloff", "Turn All Off", "Switches every HUD, item and alert entry off.");
        button("Style", "reset", "Reset Panels", "Puts the menu panels back.");
    }

    private static boolean on(String id) {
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

        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) ->
                enter(message.getString(), sender == null ? null : sender.name()));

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
            } else {
                enter(line, null);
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

    // ---------- giveaway ----------
    private static void enter(String raw, String sender) {
        if (!on("collect")) return;
        String line = raw.replaceAll("\u00a7.", "");
        int join = line.toLowerCase().indexOf("!join");
        Minecraft mc = Minecraft.getInstance();
        if (join < 0 || mc.player == null) return;

        String name = sender;
        if (name == null && mc.getConnection() != null) {
            // find which online player's name appears first before !join
            String before = " " + line.substring(0, join) + " ";
            int best = Integer.MAX_VALUE;
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                String candidate = info.getProfile().name();
                if (candidate.length() < 3) continue;
                Matcher found = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(candidate)
                        + "(?![A-Za-z0-9_])").matcher(before);
                if (found.find() && found.start() < best) {
                    best = found.start();
                    name = candidate;
                }
            }
        }
        if (name == null) {
            Matcher match = NAME_BEFORE_JOIN.matcher(line);
            if (match.find()) name = match.group(1);
        }
        if (name != null && !name.equalsIgnoreCase(mc.player.getName().getString())) entries.add(name);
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

    private static int accent() {
        if (colorIndex < COLORS.length) return COLORS[colorIndex];
        float hue = (System.currentTimeMillis() % 4000) / 4000f;
        return 0xFF000000 | java.awt.Color.HSBtoRGB(hue, 0.55f, 1f);
    }

    private static int colorOf(Feature f) {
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
        if (on("collect")) {
            lines.add("Giveaway: type !join (" + entries.size() + " in)");
            colors.add(accent());
        }
        if (!winner.isEmpty()) {
            lines.add("Winner: " + winner);
            colors.add(accent());
        }
        int column = 4;
        int widest = 0;
        int y = 4;
        for (int i = 0; i < lines.size(); i++) {
            if (y > g.guiHeight() - 80) {
                column += widest + 4;
                widest = 0;
                y = 4;
            }
            int width = mc.font.width(lines.get(i)) + 6;
            widest = Math.max(widest, width);
            box(g, lines.get(i), swap ? g.guiWidth() - column - width : column, y, colors.get(i));
            y += 12;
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

        if (on("popups") && System.currentTimeMillis() - popupTime < 8000) {
            box(g, popup, (g.guiWidth() - mc.font.width(popup)) / 2 - 3, 20, 0xFF55FF55);
        }
    }

    private static void key(GuiGraphics g, String name, boolean down, int x, int y) {
        g.fill(x, y, x + 18, y + 18, down ? accent() : DARKS[darkIndex]);
        g.drawString(Minecraft.getInstance().font, name, x + 6, y + 5, down ? 0xFF000000 : accent(), false);
    }

    // ---------- what happens when something is clicked ----------
    private static void click(Feature f) {
        Minecraft mc = Minecraft.getInstance();
        if (f.command != null) {
            mc.setScreen(new ChatScreen(f.command, false));
            return;
        }
        if (f.isButton) {
            switch (f.id) {
                case "draw" -> {
                    if (!entries.isEmpty()) {
                        List<String> names = new ArrayList<>(entries);
                        winner = names.get(new Random().nextInt(names.size()));
                        entries.remove(winner);
                    }
                }
                case "paywin" -> {
                    if (!winner.isEmpty()) mc.setScreen(new ChatScreen("/pay " + winner + " ", false));
                }
                case "clear" -> {
                    entries.clear();
                    winner = "";
                }
                case "color" -> colorIndex = (colorIndex + 1) % COLOR_NAMES.length;
                case "back" -> darkIndex = (darkIndex + 1) % DARKS.length;
                case "reset" -> java.util.Arrays.fill(spots, null);
                case "pwidth" -> {
                    widthPick = (widthPick + 1) % WIDTHS.length;
                    java.util.Arrays.fill(spots, null);
                }
                case "prows" -> {
                    rowsPick = (rowsPick + 1) % ROW_COUNTS.length;
                    java.util.Arrays.fill(spots, null);
                }
                case "pheight" -> {
                    heightPick = (heightPick + 1) % ROW_HEIGHTS.length;
                    java.util.Arrays.fill(spots, null);
                }
                case "pdim" -> dimPick = (dimPick + 1) % DIMS.length;
                case "foldall" -> {
                    boolean anyOpen = false;
                    for (int[] spot : spots) {
                        if (spot != null && spot[2] == 0) anyOpen = true;
                    }
                    for (int i = 0; i < spots.length; i++) {
                        // never fold the Style panel, so this button stays reachable
                        if (spots[i] != null && !PANELS[i].equals("Style")) spots[i][2] = anyOpen ? 1 : 0;
                    }
                }
                case "alloff" -> {
                    for (Feature other : features) {
                        if (other.panel.equals("HUD") || other.panel.equals("Items") || other.panel.equals("Alerts")) {
                            other.on = false;
                        }
                    }
                }
                default -> { }
            }
        } else {
            f.on = !f.on;
            apply(f);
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
        return FabricLoader.getInstance().getConfigDir().resolve("lostclient.txt");
    }

    private static void load() {
        for (Feature f : features) {
            f.on = f.id.equals("list") || f.id.equals("fps") || f.id.equals("shadow") || f.id.equals("popups");
        }
        try {
            if (!Files.exists(saveFile())) return;
            for (String text : Files.readAllLines(saveFile())) {
                String[] parts = text.split(" ");
                if (parts[0].equals("theme")) {
                    colorIndex = Integer.parseInt(parts[1]) % COLOR_NAMES.length;
                    darkIndex = Integer.parseInt(parts[2]) % DARKS.length;
                } else if (parts[0].equals("layout")) {
                    widthPick = Integer.parseInt(parts[1]) % WIDTHS.length;
                    rowsPick = Integer.parseInt(parts[2]) % ROW_COUNTS.length;
                    heightPick = Integer.parseInt(parts[3]) % ROW_HEIGHTS.length;
                    dimPick = Integer.parseInt(parts[4]) % DIMS.length;
                } else if (parts[0].equals("panel")) {
                    spots[Integer.parseInt(parts[1])] = new int[] {Integer.parseInt(parts[2]),
                            Integer.parseInt(parts[3]), Integer.parseInt(parts[4]), 0};
                } else {
                    for (Feature f : features) {
                        if (!f.id.equals(parts[0])) continue;
                        f.on = parts[1].equals("1");
                        f.color = Integer.parseInt(parts[2]);
                        f.choice = Integer.parseInt(parts[3]);
                        f.sound = parts[4].equals("1");
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Talent's DonutSmp Mod could not load settings: " + e);
        }
    }

    private static void save() {
        List<String> lines = new ArrayList<>();
        lines.add("theme " + colorIndex + " " + darkIndex);
        lines.add("layout " + widthPick + " " + rowsPick + " " + heightPick + " " + dimPick);
        for (int p = 0; p < PANELS.length; p++) {
            if (spots[p] != null) lines.add("panel " + p + " " + spots[p][0] + " " + spots[p][1] + " " + spots[p][2]);
        }
        for (Feature f : features) {
            lines.add(f.id + " " + (f.on ? 1 : 0) + " " + f.color + " " + f.choice + " " + (f.sound ? 1 : 0));
        }
        try {
            Files.write(saveFile(), lines);
        } catch (IOException e) {
            System.err.println("Talent's DonutSmp Mod could not save settings: " + e);
        }
    }

    // ---------- the menu ----------
    static class Menu extends Screen {
        private int dragging = -1;
        private int grabX;
        private int grabY;
        private Feature editing; // settings window is open for this one
        private int editX;
        private int editY;

        Menu() {
            super(Component.literal("Talent's DonutSmp Mod"));
        }

        private int[] spot(int p) {
            if (spots[p] == null) {
                int columns = Math.max(1, Math.min(PANELS.length, (width - 8) / (WIDTHS[widthPick] + 4)));
                spots[p] = new int[] {6 + (p % columns) * (WIDTHS[widthPick] + 4), 6 + (p / columns) * (24 + ROW_COUNTS[rowsPick] * ROW_HEIGHTS[heightPick]), 0, 0};
            }
            spots[p][0] = Math.max(0, Math.min(spots[p][0], width - WIDTHS[widthPick]));
            spots[p][1] = Math.max(0, Math.min(spots[p][1], height - 16));
            return spots[p];
        }

        private static List<Feature> inPanel(int p) {
            List<Feature> list = new ArrayList<>();
            for (Feature f : features) {
                if (f.panel.equals(PANELS[p])) list.add(f);
            }
            return list;
        }

        private static String text(Feature f) {
            if (f.id.equals("color")) return "Color: " + COLOR_NAMES[colorIndex];
            if (f.id.equals("back")) return "Back: " + DARK_NAMES[darkIndex];
            if (f.id.equals("pwidth")) return "Width: " + SIZE_NAMES[widthPick];
            if (f.id.equals("prows")) return "Rows: " + ROW_COUNTS[rowsPick];
            if (f.id.equals("pheight")) return "Row Size: " + SIZE_NAMES[heightPick];
            if (f.id.equals("pdim")) return "Dim: " + DIM_NAMES[dimPick];
            return f.label;
        }

        // the feature under the mouse, or null
        private Feature featureAt(double mx, double my) {
            for (int p = PANELS.length - 1; p >= 0; p--) {
                int[] at = spot(p);
                if (mx < at[0] || mx >= at[0] + WIDTHS[widthPick] || my < at[1]) continue;
                List<Feature> list = inPanel(p);
                int rows = at[2] == 1 ? 0 : Math.min(ROW_COUNTS[rowsPick], list.size());
                if (my >= at[1] + 16 + rows * ROW_HEIGHTS[heightPick]) continue;
                if (my < at[1] + 16) return null;
                int index = at[3] + (int) ((my - at[1] - 16) / ROW_HEIGHTS[heightPick]);
                return index < list.size() ? list.get(index) : null;
            }
            return null;
        }

        private List<String> settingRows() {
            List<String> rows = new ArrayList<>();
            rows.add("Color: " + (editing.color == 0 ? "Theme" : COLOR_NAMES[editing.color - 1]));
            if (editing.limits != null && editing.limits.length > 1) {
                String name = editing.id.equals("dot") ? "Size: " : "Warn at: ";
                rows.add(name + editing.limit());
            }
            if (editing.test != null) rows.add("Sound: " + (editing.sound ? "On" : "Off"));
            rows.add(editing.isButton ? "Run" : (editing.on ? "Turn off" : "Turn on"));
            rows.add("Close");
            return rows;
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            g.fill(0, 0, width, height, DIMS[dimPick]);
            for (int p = 0; p < PANELS.length; p++) {
                int[] at = spot(p);
                List<Feature> list = inPanel(p);
                int x = at[0];
                int y = at[1];
                g.fill(x, y, x + WIDTHS[widthPick], y + 16, accent());
                g.drawString(font, PANELS[p] + " (" + list.size() + ")", x + 5, y + 4, 0xFF101014, false);
                if (at[2] == 1) continue;
                y += 16;
                for (int i = at[3]; i < list.size() && i < at[3] + ROW_COUNTS[rowsPick]; i++) {
                    Feature f = list.get(i);
                    boolean hover = editing == null && mouseX >= x && mouseX < x + WIDTHS[widthPick] && mouseY >= y && mouseY < y + ROW_HEIGHTS[heightPick];
                    g.fill(x, y, x + WIDTHS[widthPick], y + ROW_HEIGHTS[heightPick], DARKS[darkIndex]);
                    if (f.on) g.fill(x, y, x + 2, y + ROW_HEIGHTS[heightPick], colorOf(f));
                    if (hover) g.fill(x, y, x + WIDTHS[widthPick], y + ROW_HEIGHTS[heightPick], 0x30FFFFFF);
                    g.drawString(font, text(f), x + 5, y + 3, f.on ? colorOf(f) : 0xFFC0C0C8, false);
                    y += ROW_HEIGHTS[heightPick];
                }
                g.fill(x, y, x + WIDTHS[widthPick], y + 2, accent());
            }
            g.drawString(font, "Talent's DonutSmp Mod | right click: settings | scroll: more | drag titles", 6, height - 11,
                    accent(), true);

            if (editing != null) {
                List<String> rows = settingRows();
                g.fill(editX - 1, editY - 1, editX + 121, editY + 15 + rows.size() * 14, accent());
                g.fill(editX, editY, editX + 120, editY + 14 + rows.size() * 14, 0xF8101014);
                g.drawString(font, editing.label, editX + 5, editY + 3, accent(), false);
                for (int i = 0; i < rows.size(); i++) {
                    int y = editY + 14 + i * 14;
                    if (mouseX >= editX && mouseX < editX + 120 && mouseY >= y && mouseY < y + 14) {
                        g.fill(editX, y, editX + 120, y + 14, 0x30FFFFFF);
                    }
                    g.drawString(font, rows.get(i), editX + 8, y + 3, 0xFFFFFFFF, false);
                }
            } else {
                Feature over = featureAt(mouseX, mouseY);
                if (over != null) tooltip(g, over.desc, mouseX, mouseY);
            }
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
            int x = Math.max(0, Math.min(mouseX + 10, width - 160));
            int y = Math.max(0, Math.min(mouseY + 10, height - lines.size() * 10 - 6));
            g.fill(x - 1, y - 1, x + 159, y + lines.size() * 10 + 5, accent());
            g.fill(x, y, x + 158, y + lines.size() * 10 + 4, 0xF8101014);
            for (int i = 0; i < lines.size(); i++) {
                g.drawString(font, lines.get(i), x + 4, y + 3 + i * 10, 0xFFFFFFFF, false);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            double mx = event.x();
            double my = event.y();
            if (editing != null) {
                List<String> rows = settingRows();
                int index = my >= editY + 14 ? (int) ((my - editY - 14) / 14) : -1;
                if (mx < editX || mx >= editX + 120 || my < editY || index >= rows.size()) {
                    editing = null;
                } else if (index >= 0) {
                    String row = rows.get(index);
                    if (row.startsWith("Color")) editing.color = (editing.color + 1) % (COLOR_NAMES.length + 1);
                    else if (row.startsWith("Warn") || row.startsWith("Size")) editing.choice++;
                    else if (row.startsWith("Sound")) editing.sound = !editing.sound;
                    else if (row.equals("Close")) editing = null;
                    else click(editing);
                    save();
                }
                return true;
            }
            for (int p = PANELS.length - 1; p >= 0; p--) {
                int[] at = spot(p);
                if (mx >= at[0] && mx < at[0] + WIDTHS[widthPick] && my >= at[1] && my < at[1] + 16) {
                    if (event.button() == 1) {
                        at[2] = 1 - at[2];
                        save();
                    } else {
                        dragging = p;
                        grabX = (int) mx - at[0];
                        grabY = (int) my - at[1];
                    }
                    return true;
                }
            }
            Feature f = featureAt(mx, my);
            if (f != null) {
                if (event.button() == 1) {
                    editing = f;
                    editX = (int) Math.min(mx, width - 122);
                    editY = (int) Math.max(0, Math.min(my, height - 90));
                } else {
                    click(f);
                }
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
            for (int p = PANELS.length - 1; p >= 0; p--) {
                int[] at = spot(p);
                if (mx >= at[0] && mx < at[0] + WIDTHS[widthPick] && my >= at[1] && my < at[1] + 16 + ROW_COUNTS[rowsPick] * ROW_HEIGHTS[heightPick]) {
                    int max = Math.max(0, inPanel(p).size() - ROW_COUNTS[rowsPick]);
                    at[3] = Math.max(0, Math.min(max, at[3] - (int) Math.signum(scrollY) * 2));
                    return true;
                }
            }
            return super.mouseScrolled(mx, my, scrollX, scrollY);
        }

        @Override
        public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
            if (dragging >= 0) {
                spots[dragging][0] = (int) event.x() - grabX;
                spots[dragging][1] = (int) event.y() - grabY;
                return true;
            }
            return super.mouseDragged(event, dragX, dragY);
        }

        @Override
        public boolean mouseReleased(MouseButtonEvent event) {
            if (dragging >= 0) {
                dragging = -1;
                save();
                return true;
            }
            return super.mouseReleased(event);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
