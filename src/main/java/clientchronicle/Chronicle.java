package clientchronicle;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Entry point: starts the session folder, keys, ticks and commands. */
public final class Chronicle implements ClientModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("client-chronicle");
    public static Config config;
    private static KeyMapping configKey;
    private static KeyMapping markKey;
    private static KeyMapping toggleKey;
    private static int openConfigIn = -1;
    private static int markNo;

    @Override
    public void onInitializeClient() {
        Minecraft mc = Minecraft.getInstance();
        config = Config.load(FabricLoader.getInstance().getConfigDir());
        Log.start(mc.gameDirectory.toPath());
        Docs.writeFormat();
        JsonObject start = new JsonObject();
        start.addProperty("mod", version());
        start.addProperty("minecraft", net.minecraft.SharedConstants.getCurrentVersion().name());
        start.add("config", new com.google.gson.Gson().toJsonTree(config));
        Log.ev("session", "start", start);

        configKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.clientchronicle.config",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, KeyMapping.Category.MISC));
        markKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.clientchronicle.mark",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I, KeyMapping.Category.MISC));
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.clientchronicle.toggle",
            InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (configKey.consumeClick()) {
                client.gui.setScreen(new ConfigScreen(client.gui.screen()));
            }
            while (markKey.consumeClick()) {
                mark(client, null);
            }
            while (toggleKey.consumeClick()) {
                setRecording(client, !config.recording);
            }
            if (openConfigIn > 0 && --openConfigIn == 0) {
                client.gui.setScreen(new ConfigScreen(null));
            }
            try {
                Ticker.tick(client);
            } catch (Throwable t) {
                LOG.warn("client-chronicle: tick failed", t);
            }
            if (Log.clientTick % 1200 == 0) {
                Docs.writeSummary();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> {
            Log.ev("session", "stop", new JsonObject());
            Docs.writeSummary();
        });

        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(ClientCommands.literal("chronicle")
            .then(ClientCommands.literal("mark")
                .executes(c -> {
                    mark(Minecraft.getInstance(), null);
                    return 1;
                })
                .then(ClientCommands.argument("note", StringArgumentType.greedyString()).executes(c -> {
                    mark(Minecraft.getInstance(), StringArgumentType.getString(c, "note"));
                    return 1;
                })))
            .then(ClientCommands.literal("pause").executes(c -> {
                setRecording(Minecraft.getInstance(), false);
                return 1;
            }))
            .then(ClientCommands.literal("resume").executes(c -> {
                setRecording(Minecraft.getInstance(), true);
                return 1;
            }))
            .then(ClientCommands.literal("config").executes(c -> {
                openConfigIn = 2;
                return 1;
            }))
            .then(ClientCommands.literal("folder").executes(c -> {
                openFolder();
                return 1;
            }))
            .then(ClientCommands.literal("status").executes(c -> {
                c.getSource().sendFeedback(Component.literal("Client Chronicle: " + (config.recording ? "recording" : "paused")
                    + ", " + Log.lines() + " lines, " + Ents.BY_ID.size() + " entities, folder " + Log.dir()));
                return 1;
            }))));
        LOG.info("client-chronicle: recording to {}", Log.dir());
    }

    static String version() {
        return FabricLoader.getInstance().getModContainer("client-chronicle")
            .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    static void openFolder() {
        if (Log.dir() != null) {
            Util.getPlatform().openPath(Log.dir());
        }
    }

    static void setRecording(Minecraft mc, boolean on) {
        if (!on) {
            Log.ev("session", "pause", new JsonObject());
        }
        config.recording = on;
        config.save();
        if (on) {
            Log.ev("session", "resume", new JsonObject());
        }
        if (mc.player != null) {
            mc.player.sendOverlayMessage(Component.literal("§6Client Chronicle§r " + (on ? "§arecording" : "§cpaused")));
        }
    }

    static void mark(Minecraft mc, String note) {
        markNo++;
        JsonObject o = new JsonObject();
        o.addProperty("number", markNo);
        if (note != null) {
            o.addProperty("note", note);
        }
        if (mc.player != null) {
            o.add("pos", Ser.vec(mc.player.position()));
            o.addProperty("dim", mc.level == null ? null : mc.level.dimension().identifier().toString());
        }
        Log.ev("marker", "mark", o);
        String line = "#" + markNo + " at t=" + Math.round(Log.now()) + " ms" + (note == null ? "" : ": " + note);
        synchronized (Docs.MARKERS) {
            Docs.MARKERS.add(line);
        }
        if (config.screenshotOnMark && Log.dir() != null) {
            try {
                Screenshot.grab(Log.dir().toFile(), "mark-" + markNo + ".png", mc.gameRenderer.mainRenderTarget(), 1, msg -> {
                });
            } catch (Throwable t) {
                LOG.warn("client-chronicle: screenshot failed", t);
            }
        }
        if (mc.player != null) {
            mc.player.sendOverlayMessage(Component.literal("§6Client Chronicle§r marker #" + markNo + (note == null ? "" : ": " + note)));
        }
    }

    static void settingsChanged() {
        config.save();
        Log.ev("session", "settings", new com.google.gson.Gson().toJsonTree(config).getAsJsonObject());
        Docs.writeFormat();
    }
}
