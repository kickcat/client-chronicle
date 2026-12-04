package clientchronicle;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Settings in config/client-chronicle.json. Saved on every change in the settings screen. */
public final class Config {

    /** What can be recorded. Each one is a switch in the settings screen and a "cat" in the log. */
    public enum Cat {
        GUI("GUI windows", true, "Windows the server opens: title, every slot (name, lore, full item data), slot changes, closing"),
        MY_CLICKS("My clicks in windows", true, "Every click you send in a window: slot, button, what was in the slot"),
        MY_ACTIONS("My actions", true, "Attack, use / right click, mine, place, drop, swap hands, held slot, swing, sneak/sprint, commands, chat you send"),
        MY_MOVEMENT("My movement packets", true, "Position and rotation you send to the server (thinned, see Movement every)"),
        SELF_STATE("My state", true, "Your position, health, food, XP, armor, effects, held item and every inventory change"),
        INPUTS("My keys and mouse", true, "Every key binding pressed or released, screens you open, what the crosshair points at"),
        CHAT("Chat", true, "System chat, player chat, deleted messages"),
        TITLES("Titles and action bar", true, "Title, subtitle, action bar text, clears and timings"),
        SOUNDS("Sounds", true, "Every sound the server plays, with position and source"),
        PARTICLES("Particles", true, "Every particle packet from the server: type, position, spread, count"),
        ENTITY_SPAWN("Entities appear / go", true, "Entity spawn (type, uuid, position) and removal"),
        ENTITY_MOVE("Entity movement", true, "Entity moves, teleports, rotation, velocity (thinned per entity, see Entity move every)"),
        ENTITY_DATA("Entity data", true, "Names, custom data, poses, health attributes, equipment, riders, effects on entities"),
        ENTITY_EVENTS("Entity events (who did what)", true, "Swings, hurt and damage (with attacker), deaths, item pickups, entity events, combat"),
        PLAYERS("Player list", true, "Tab list players (name, uuid, game mode, ping), joins and leaves, tab header"),
        BLOCKS("Block changes", true, "Block updates, multi-block updates, block events (chests opening), mining progress, level events, block entity data"),
        WORLD("World and level", true, "Login, respawn, dimension, time, weather and game events, border, explosions, spawn point, chunk loads"),
        TELEPORTS("Teleports", true, "Server teleports of you (position packets), rotations, look-at, plus big jumps seen client side"),
        SCOREBOARD("Scoreboard", true, "Sidebar objectives, scores, teams (dungeon timers often live here)"),
        BOSSBARS("Boss bars", true, "Boss bar add, progress, name, style, remove"),
        ADVANCEMENTS("Advancements, stats, recipes", true, "Advancement updates, stats, recipe book, cooldowns"),
        SERVER_INFO("Server info", true, "Server data, links, resource packs, custom payload channel names, dialogs, transfers"),
        WORLD_BLOCKS("World block dump", true, "A copy of every chunk's blocks (see World dump mode and heights) in world.jsonl"),
        NETWORK("Network noise", false, "Keep-alive, ping, chunk batches, tick ends, light updates and other packets with no game meaning"),
        OTHER("Any other packet", true, "Anything not covered above, written with all its fields, so nothing is missed");

        public final String label;
        public final boolean def;
        public final String tip;

        Cat(String label, boolean def, String tip) {
            this.label = label;
            this.def = def;
            this.tip = tip;
        }

        public String key() {
            return name().toLowerCase();
        }
    }

    public enum WorldMode { OFF, DUNGEON, ALWAYS }

    /** Master switch: off pauses all recording. */
    public boolean recording = true;
    public Map<String, Boolean> categories = new LinkedHashMap<>();
    /** Minimum gap between movement lines of the same entity. 0 = every packet. */
    public int entityMoveMs = 200;
    /** Your own position and state: one line every N ticks (only when something changed). */
    public int selfEveryTicks = 2;
    /** Your movement packets: at most one line every N ms. 0 = every packet. */
    public int myMoveMs = 100;
    /** A list of all entities near you every N ticks (0 = never). */
    public int nearbyEveryTicks = 20;
    public int nearbyRadius = 64;
    /** At most this many particle lines a second; the rest are counted. */
    public int particlesPerSecond = 3000;
    /** Where the world dump runs. DUNGEON: dimensions whose id contains dungeonDimension. */
    public WorldMode worldMode = WorldMode.DUNGEON;
    public String dungeonDimension = "dungeon";
    public int worldMinY = 40;
    public int worldMaxY = 140;
    /** Start a new events file after this many MB. */
    public int segmentMb = 64;
    /** A screenshot saved next to the log when you press the marker key. */
    public boolean screenshotOnMark = true;

    private static Path file;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public boolean on(Cat c) {
        if (!recording) {
            return false;
        }
        Boolean b = categories.get(c.key());
        return b == null ? c.def : b;
    }

    public void set(Cat c, boolean v) {
        categories.put(c.key(), v);
    }

    public static Config load(Path configDir) {
        file = configDir.resolve("client-chronicle.json");
        Config c = null;
        try {
            if (Files.exists(file)) {
                c = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Config.class);
            }
        } catch (Exception e) {
            Chronicle.LOG.error("client-chronicle: bad config {}, using defaults", file, e);
        }
        if (c == null) {
            c = new Config();
        }
        if (c.categories == null) {
            c.categories = new LinkedHashMap<>();
        }
        for (Cat cat : Cat.values()) {
            c.categories.putIfAbsent(cat.key(), cat.def);
        }
        if (c.worldMode == null) {
            c.worldMode = WorldMode.DUNGEON;
        }
        if (c.dungeonDimension == null) {
            c.dungeonDimension = "dungeon";
        }
        if (c.worldMaxY <= c.worldMinY) {
            c.worldMinY = 40;
            c.worldMaxY = 140;
        }
        c.save();
        return c;
    }

    public void save() {
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Chronicle.LOG.error("client-chronicle: cannot save config", e);
        }
    }
}
