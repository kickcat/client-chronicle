package clientchronicle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every entity seen this session, by network id, so log lines can say "zombie 'Itarim Guard'"
 * instead of a bare number. Filled from spawn packets (network thread) and from the level (game
 * thread, which knows names, display text and health).
 */
public final class Ents {

    public static final class Info {
        public final int id;
        public volatile String type;
        public volatile String uuid;
        public volatile String name;
        public volatile String player;
        public final double firstSeen = Log.now();
        public volatile double lastSeen = Log.now();
        public volatile boolean removed;
        public volatile double[] firstPos;
        public volatile double[] lastPos;

        Info(int id) {
            this.id = id;
        }
    }

    static final Map<Integer, Info> BY_ID = new ConcurrentHashMap<>();
    static final Map<UUID, String> PLAYER_NAMES = new ConcurrentHashMap<>();

    private Ents() {
    }

    public static Info get(int id) {
        return BY_ID.computeIfAbsent(id, Info::new);
    }

    public static String playerName(UUID u) {
        return PLAYER_NAMES.get(u);
    }

    public static void spawned(int id, EntityType<?> type, UUID uuid, double x, double y, double z) {
        Info i = new Info(id);
        i.type = EntityType.getKey(type).toString();
        i.uuid = uuid == null ? null : uuid.toString();
        if (uuid != null) {
            i.player = PLAYER_NAMES.get(uuid);
        }
        i.firstPos = new double[] {x, y, z};
        i.lastPos = i.firstPos;
        BY_ID.put(id, i);
    }

    public static void removed(int id) {
        Info i = BY_ID.get(id);
        if (i != null) {
            i.removed = true;
            i.lastSeen = Log.now();
        }
    }

    /** Fill in what only the level knows. Game thread. */
    public static void fromLevel(Entity e) {
        Info i = get(e.getId());
        if (i.type == null) {
            i.type = EntityType.getKey(e.getType()).toString();
        }
        if (i.uuid == null) {
            i.uuid = e.getUUID().toString();
        }
        String n = name(e);
        if (n != null) {
            i.name = n;
        }
        if (e instanceof Player p) {
            i.player = p.getGameProfile().name();
        }
        i.lastSeen = Log.now();
        i.lastPos = new double[] {Ser.r2(e.getX()), Ser.r2(e.getY()), Ser.r2(e.getZ())};
        if (i.firstPos == null) {
            i.firstPos = i.lastPos;
        }
    }

    /** The name an entity shows: custom name, text display text, item name, or player name. */
    public static String name(Entity e) {
        try {
            if (e instanceof Display.TextDisplay td) {
                var rs = td.textRenderState();
                if (rs != null && rs.text() != null) {
                    return rs.text().getString();
                }
            }
            if (e.hasCustomName() && e.getCustomName() != null) {
                return e.getCustomName().getString();
            }
            if (e instanceof ItemEntity it) {
                return Ser.itemShort(it.getItem());
            }
            if (e instanceof Player p) {
                return p.getGameProfile().name();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** A reference for log lines: {"id", "type", "name"/"player", "self"}; a bare number if unknown. */
    public static JsonElement ref(int id) {
        Info i = BY_ID.get(id);
        var me = Minecraft.getInstance().player;
        boolean self = me != null && me.getId() == id;
        if (i == null && !self) {
            return new JsonPrimitive(id);
        }
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        if (self) {
            o.addProperty("self", true);
        }
        if (i != null) {
            if (i.type != null) {
                o.addProperty("type", i.type.replace("minecraft:", ""));
            }
            if (i.player != null) {
                o.addProperty("player", i.player);
            } else if (i.name != null) {
                o.addProperty("name", Ser.truncate(i.name, 80));
            }
        }
        return o;
    }

    /** Extra state of a living entity, for snapshots. */
    public static void living(JsonObject o, Entity e) {
        if (e instanceof LivingEntity le) {
            o.addProperty("health", Ser.r2(le.getHealth()));
            o.addProperty("maxHealth", Ser.r2(le.getMaxHealth()));
            if (le.isDeadOrDying()) {
                o.addProperty("dead", true);
            }
        }
    }

    /** All entities ever seen, for entities.json. */
    public static JsonArray all() {
        JsonArray a = new JsonArray();
        BY_ID.values().stream().sorted((x, y) -> Double.compare(x.firstSeen, y.firstSeen)).forEach(i -> {
            JsonObject o = new JsonObject();
            o.addProperty("id", i.id);
            o.addProperty("type", i.type);
            o.addProperty("uuid", i.uuid);
            if (i.player != null) {
                o.addProperty("player", i.player);
            }
            if (i.name != null) {
                o.addProperty("name", i.name);
            }
            o.addProperty("firstSeen", Ser.r2(i.firstSeen));
            o.addProperty("lastSeen", Ser.r2(i.lastSeen));
            o.addProperty("removed", i.removed);
            if (i.firstPos != null) {
                o.add("firstPos", arr(i.firstPos));
            }
            if (i.lastPos != null) {
                o.add("lastPos", arr(i.lastPos));
            }
            a.add(o);
        });
        return a;
    }

    private static JsonArray arr(double[] d) {
        JsonArray a = new JsonArray();
        for (double x : d) {
            a.add(Ser.r2(x));
        }
        return a;
    }
}
