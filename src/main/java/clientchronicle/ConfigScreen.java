package clientchronicle;

import clientchronicle.Config.Cat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Settings: O, /chronicle config, or Mod Menu. Page 1-2: what to record. Page 3: amounts and the world dump. */
public final class ConfigScreen extends Screen {

    private static final int PER_PAGE = 14;
    private final Screen parent;
    private int page;

    public ConfigScreen(Screen parent) {
        this(parent, 0);
    }

    private ConfigScreen(Screen parent, int page) {
        super(Component.literal("Client Chronicle"));
        this.parent = parent;
        this.page = page;
    }

    private int pages() {
        return (Cat.values().length + PER_PAGE - 1) / PER_PAGE + 1;
    }

    @Override
    protected void init() {
        Config c = Chronicle.config;
        int w = 330;
        int x = (width - w) / 2;
        int gap = 22;
        int half = (w - 4) / 2;
        int x2 = x + half + 4;
        int y = Math.max(4, (height - 11 * gap) / 2);

        addRenderableWidget(Button.builder(Component.literal("Recording: " + (c.recording ? "§aON" : "§cPAUSED")), b -> {
            Chronicle.setRecording(Minecraft.getInstance(), !c.recording);
            rebuild();
        }).bounds(x, y, half, 20).tooltip(Tooltip.create(Component.literal("Master switch for everything below"))).build());
        Button title = Button.builder(Component.literal("Page " + (page + 1) + "/" + pages()), b -> {
        }).bounds(x2, y, half, 20).build();
        title.active = false;
        addRenderableWidget(title);
        y += gap;

        int catPages = pages() - 1;
        if (page < catPages) {
            Cat[] all = Cat.values();
            int from = page * PER_PAGE;
            for (int k = 0; k < PER_PAGE && from + k < all.length; k++) {
                Cat cat = all[from + k];
                int bx = k % 2 == 0 ? x : x2;
                toggle(bx, y, half, cat.label, () -> c.on(cat) || (!c.recording && c.categories.getOrDefault(cat.key(), cat.def)),
                    v -> c.set(cat, v), cat.tip);
                if (k % 2 == 1) {
                    y += gap;
                }
            }
            if (PER_PAGE % 2 == 1 || (all.length - from) % 2 == 1) {
                y += gap;
            }
            addRenderableWidget(Button.builder(Component.literal("All on"), b -> {
                for (Cat cat : Cat.values()) {
                    c.set(cat, true);
                }
                Chronicle.settingsChanged();
                rebuild();
            }).bounds(x, y, half, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Defaults"), b -> {
                for (Cat cat : Cat.values()) {
                    c.set(cat, cat.def);
                }
                Chronicle.settingsChanged();
                rebuild();
            }).bounds(x2, y, half, 20).build());
            y += gap;
        } else {
            stepper(x, y, half, "Entity move every", 50, 0, 5000, () -> (double) c.entityMoveMs, v -> c.entityMoveMs = (int) (double) v, "ms",
                "Least time between movement lines of the same entity (0 = every packet)");
            stepper(x2, y, half, "My move every", 50, 0, 2000, () -> (double) c.myMoveMs, v -> c.myMoveMs = (int) (double) v, "ms",
                "Least time between your movement packet lines (0 = every packet)");
            y += gap;
            stepper(x, y, half, "My state every", 1, 1, 100, () -> (double) c.selfEveryTicks, v -> c.selfEveryTicks = (int) (double) v, "ticks",
                "How often your state is checked (written only when it changed)");
            stepper(x2, y, half, "Nearby list every", 5, 0, 400, () -> (double) c.nearbyEveryTicks, v -> c.nearbyEveryTicks = (int) (double) v, "ticks",
                "List of all entities around you (0 = never)");
            y += gap;
            stepper(x, y, half, "Nearby radius", 8, 8, 256, () -> (double) c.nearbyRadius, v -> c.nearbyRadius = (int) (double) v, "",
                "Blocks around you for the nearby list");
            stepper(x2, y, half, "Particles / s", 500, 0, 50000, () -> (double) c.particlesPerSecond, v -> c.particlesPerSecond = (int) (double) v, "",
                "At most this many particle lines a second; the rest are counted");
            y += gap;
            addRenderableWidget(Button.builder(Component.literal("World dump: §e" + c.worldMode), b -> {
                c.worldMode = Config.WorldMode.values()[(c.worldMode.ordinal() + 1) % Config.WorldMode.values().length];
                Chronicle.settingsChanged();
                rebuild();
            }).bounds(x, y, half, 20).tooltip(Tooltip.create(Component.literal(
                "Copy chunk blocks to world.jsonl. DUNGEON: only in dimensions whose id contains \"" + c.dungeonDimension
                    + "\". ALWAYS: everywhere (big). OFF: never"))).build());
            toggle(x2, y, half, "Screenshot at marker", () -> c.screenshotOnMark, v -> c.screenshotOnMark = v,
                "Save a screenshot in the session folder when you set a marker");
            y += gap;
            stepper(x, y, half, "World min Y", 8, -64, 320, () -> (double) c.worldMinY, v -> c.worldMinY = (int) (double) v, "",
                "Lowest height copied by the world dump");
            stepper(x2, y, half, "World max Y", 8, -64, 320, () -> (double) c.worldMaxY, v -> c.worldMaxY = (int) (double) v, "",
                "Highest height copied by the world dump");
            y += gap;
            stepper(x, y, half, "New file every", 16, 16, 1024, () -> (double) c.segmentMb, v -> c.segmentMb = (int) (double) v, "MB",
                "Size of each events-NNNN.jsonl file");
            addRenderableWidget(Button.builder(Component.literal("Open session folder"), b -> Chronicle.openFolder())
                .bounds(x2, y, half, 20).build());
            y += gap;
            addRenderableWidget(Button.builder(Component.literal("Controls (keys)..."), b -> {
                Minecraft mc = Minecraft.getInstance();
                mc.gui.setScreen(new KeyBindsScreen(this, mc.options));
            }).bounds(x, y, half, 20).build());
            y += gap;
        }
        addRenderableWidget(Button.builder(Component.literal("< Page"), b -> {
            page = (page + pages() - 1) % pages();
            rebuild();
        }).bounds(x, y, 80, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Page >"), b -> {
            page = (page + 1) % pages();
            rebuild();
        }).bounds(x + 84, y, 80, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x2, y, half, 20).build());
    }

    private void rebuild() {
        Minecraft.getInstance().gui.setScreen(new ConfigScreen(parent, page));
    }

    private void toggle(int x, int y, int w, String name, Supplier<Boolean> get, Consumer<Boolean> set, String tip) {
        addRenderableWidget(Button.builder(text(name, get.get()), b -> {
            set.accept(!get.get());
            Chronicle.settingsChanged();
            b.setMessage(text(name, get.get()));
        }).bounds(x, y, w, 20).tooltip(Tooltip.create(Component.literal(tip))).build());
    }

    private static Component text(String name, boolean on) {
        return Component.literal(name + ": " + (on ? "§aON" : "§cOFF"));
    }

    private void stepper(int x, int y, int w, String name, double step, double min, double max,
                         Supplier<Double> get, Consumer<Double> set, String unit, String tip) {
        Button label = Button.builder(Component.literal(label(name, get.get(), unit)), b -> {
        }).bounds(x + 22, y, w - 44, 20).tooltip(Tooltip.create(Component.literal(tip))).build();
        label.active = false;
        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            set.accept(Math.max(min, get.get() - step));
            Chronicle.settingsChanged();
            label.setMessage(Component.literal(label(name, get.get(), unit)));
        }).bounds(x, y, 20, 20).build());
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            set.accept(Math.min(max, get.get() + step));
            Chronicle.settingsChanged();
            label.setMessage(Component.literal(label(name, get.get(), unit)));
        }).bounds(x + w - 20, y, 20, 20).build());
    }

    private static String label(String name, double v, String unit) {
        return name + ": " + String.format("%.0f", v) + (unit.isEmpty() ? "" : " " + unit);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(parent);
    }
}
