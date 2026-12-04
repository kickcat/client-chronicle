package clientchronicle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Turns anything (a packet, an item, a component...) into JSON. Packets are read field by field
 * with reflection, so every packet, even ones this mod knows nothing about, is written with all of
 * its data. Fields that hold an entity id are written as an entity reference (id, type, name).
 * Never throws.
 */
public final class Ser {

    private static final int MAX_DEPTH = 5;
    private static final int MAX_LIST = 256;
    private static final int MAX_STRING = 8000;
    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();
    /** Field names that hold entity ids. */
    private static final Pattern ENTITY_FIELD = Pattern.compile(
        "(?i)^(id|entityId|entity|attackerId|sourceCauseId|sourceDirectId|sourceId|playerId|itemId|vehicle|passengers"
            + "|killerId|cameraId|ownerId|targetId|collectorId|collectedId|shooterId|duringEntityId|fromEntityId|toEntityId|sourceEntityId|destId)$");

    private Ser() {
    }

    static RegistryAccess registries() {
        ClientPacketListener c = Minecraft.getInstance().getConnection();
        return c == null ? null : c.registryAccess();
    }

    // ---------------------------------------------------------------- specific types

    public static String itemId(ItemStack s) {
        return String.valueOf(BuiltInRegistries.ITEM.getKey(s.getItem()));
    }

    /** An item: id, count, name, lore lines, and the full component data. */
    public static JsonElement item(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return JsonNull.INSTANCE;
        }
        JsonObject o = new JsonObject();
        try {
            o.addProperty("id", itemId(s));
            o.addProperty("count", s.getCount());
            o.addProperty("name", s.getHoverName().getString());
            ItemLore lore = s.get(DataComponents.LORE);
            if (lore != null && !lore.lines().isEmpty()) {
                JsonArray arr = new JsonArray();
                for (Component line : lore.lines()) {
                    arr.add(line.getString());
                }
                o.add("lore", arr);
            }
            RegistryAccess ra = registries();
            if (ra != null && !s.getComponentsPatch().isEmpty()) {
                ItemStack.CODEC.encodeStart(ra.createSerializationContext(JsonOps.INSTANCE), s)
                    .result().ifPresent(j -> {
                        if (j.isJsonObject() && j.getAsJsonObject().has("components")) {
                            o.add("components", j.getAsJsonObject().get("components"));
                        }
                    });
            }
        } catch (Throwable t) {
            o.addProperty("error", String.valueOf(t));
        }
        return o;
    }

    /** Short form of an item, for state lines: "id xcount name". */
    public static String itemShort(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return itemId(s) + " x" + s.getCount() + " " + s.getHoverName().getString();
    }

    /** A text component as plain text, plus its JSON (colours, fonts) when it has any styling. */
    public static JsonElement text(Component c) {
        if (c == null) {
            return JsonNull.INSTANCE;
        }
        try {
            String plain = c.getString();
            if (c.getSiblings().isEmpty() && c.getStyle().isEmpty()) {
                return new JsonPrimitive(plain);
            }
            JsonObject o = new JsonObject();
            o.addProperty("plain", plain);
            RegistryAccess ra = registries();
            if (ra != null) {
                net.minecraft.network.chat.ComponentSerialization.CODEC
                    .encodeStart(ra.createSerializationContext(JsonOps.INSTANCE), c).result().ifPresent(j -> o.add("json", j));
            }
            return o;
        } catch (Throwable t) {
            return new JsonPrimitive(String.valueOf(c));
        }
    }

    public static JsonArray pos(BlockPos p) {
        JsonArray a = new JsonArray();
        a.add(p.getX());
        a.add(p.getY());
        a.add(p.getZ());
        return a;
    }

    public static JsonArray vec(Vec3 v) {
        JsonArray a = new JsonArray();
        a.add(r3(v.x));
        a.add(r3(v.y));
        a.add(r3(v.z));
        return a;
    }

    public static double r3(double d) {
        return Math.round(d * 1000.0) / 1000.0;
    }

    public static double r2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }

    public static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...(" + s.length() + " chars)";
    }

    // ---------------------------------------------------------------- generic

    /** Every field of a packet (or any object), as a JSON object. */
    public static JsonObject fields(Object o) {
        JsonElement e = value(o, 0, null);
        if (e.isJsonObject()) {
            return e.getAsJsonObject();
        }
        JsonObject w = new JsonObject();
        w.add("value", e);
        return w;
    }

    public static JsonElement value(Object v, int depth, String fieldName) {
        try {
            return value0(v, depth, fieldName);
        } catch (Throwable t) {
            return new JsonPrimitive("<" + t.getClass().getSimpleName() + ">");
        }
    }

    private static JsonElement value0(Object v, int depth, String fieldName) {
        if (v == null) {
            return JsonNull.INSTANCE;
        }
        boolean entityField = fieldName != null && ENTITY_FIELD.matcher(fieldName).matches();
        if (v instanceof Integer i && entityField) {
            return Ents.ref(i);
        }
        if (v instanceof int[] ids && entityField) {
            JsonArray a = new JsonArray();
            for (int i = 0; i < Math.min(ids.length, MAX_LIST); i++) {
                a.add(Ents.ref(ids[i]));
            }
            return a;
        }
        if (v instanceof it.unimi.dsi.fastutil.ints.IntList ids && entityField) {
            JsonArray a = new JsonArray();
            for (int i = 0; i < Math.min(ids.size(), MAX_LIST); i++) {
                a.add(Ents.ref(ids.getInt(i)));
            }
            return a;
        }
        if (v instanceof Boolean b) {
            return new JsonPrimitive(b);
        }
        if (v instanceof Float f) {
            return new JsonPrimitive(r3(f));
        }
        if (v instanceof Double d) {
            return new JsonPrimitive(r3(d));
        }
        if (v instanceof Number n) {
            return new JsonPrimitive(n);
        }
        if (v instanceof Character c) {
            return new JsonPrimitive(c.toString());
        }
        if (v instanceof CharSequence s) {
            return new JsonPrimitive(truncate(s.toString(), MAX_STRING));
        }
        if (v instanceof Enum<?> e) {
            return new JsonPrimitive(e.name());
        }
        if (v instanceof UUID u) {
            JsonPrimitive p = new JsonPrimitive(u.toString());
            String name = Ents.playerName(u);
            if (name == null) {
                return p;
            }
            JsonObject o = new JsonObject();
            o.addProperty("uuid", u.toString());
            o.addProperty("player", name);
            return o;
        }
        if (v instanceof Component c) {
            return text(c);
        }
        if (v instanceof ItemStack s) {
            return item(s);
        }
        if (v instanceof BlockState s) {
            return new JsonPrimitive(BlockStateParser.serialize(s));
        }
        if (v instanceof Block b) {
            return new JsonPrimitive(String.valueOf(BuiltInRegistries.BLOCK.getKey(b)));
        }
        if (v instanceof Item i) {
            return new JsonPrimitive(String.valueOf(BuiltInRegistries.ITEM.getKey(i)));
        }
        if (v instanceof EntityType<?> t) {
            return new JsonPrimitive(EntityType.getKey(t).toString());
        }
        if (v instanceof SoundEvent s) {
            return new JsonPrimitive(s.location().toString());
        }
        if (v instanceof ParticleOptions p) {
            JsonObject o = new JsonObject();
            o.addProperty("type", String.valueOf(BuiltInRegistries.PARTICLE_TYPE.getKey(p.getType())));
            if (depth < MAX_DEPTH) {
                JsonObject f = reflect(p, depth + 1);
                if (!f.isEmpty()) {
                    o.add("options", f);
                }
            }
            return o;
        }
        if (v instanceof Holder<?> h) {
            try {
                return new JsonPrimitive(h.getRegisteredName());
            } catch (Throwable t) {
                return value(h.value(), depth + 1, null);
            }
        }
        if (v instanceof ResourceKey<?> k) {
            return new JsonPrimitive(k.identifier().toString());
        }
        if (v instanceof Identifier id) {
            return new JsonPrimitive(id.toString());
        }
        if (v instanceof BlockPos p) {
            return pos(p);
        }
        if (v instanceof Vec3 p) {
            return vec(p);
        }
        if (v instanceof ChunkPos p) {
            JsonArray a = new JsonArray();
            a.add(p.x());
            a.add(p.z());
            return a;
        }
        if (v instanceof SectionPos p) {
            JsonArray a = new JsonArray();
            a.add(p.x());
            a.add(p.y());
            a.add(p.z());
            return a;
        }
        if (v instanceof Optional<?> o) {
            return o.isPresent() ? value(o.get(), depth, fieldName) : JsonNull.INSTANCE;
        }
        if (v instanceof OptionalInt o) {
            return o.isPresent() ? new JsonPrimitive(o.getAsInt()) : JsonNull.INSTANCE;
        }
        if (v instanceof io.netty.buffer.ByteBuf b) {
            JsonObject o = new JsonObject();
            o.addProperty("bytes", b.readableBytes());
            return o;
        }
        if (depth >= MAX_DEPTH) {
            return new JsonPrimitive(truncate(String.valueOf(v), 300));
        }
        if (v instanceof Map<?, ?> m) {
            JsonObject o = new JsonObject();
            int n = 0;
            for (var e : m.entrySet()) {
                if (n++ >= MAX_LIST) {
                    o.addProperty("_more", m.size() - MAX_LIST);
                    break;
                }
                o.add(String.valueOf(keyString(e.getKey())), value(e.getValue(), depth + 1, null));
            }
            return o;
        }
        if (v instanceof Collection<?> c) {
            return list(new ArrayList<>(c), depth, fieldName);
        }
        if (v instanceof Iterable<?> it) {
            List<Object> l = new ArrayList<>();
            for (Object x : it) {
                l.add(x);
                if (l.size() > MAX_LIST) {
                    break;
                }
            }
            return list(l, depth, fieldName);
        }
        if (v.getClass().isArray()) {
            int len = Array.getLength(v);
            Class<?> ct = v.getClass().getComponentType();
            if (ct.isPrimitive() && len > 64) {
                JsonObject o = new JsonObject();
                o.addProperty("array", ct.getName());
                o.addProperty("length", len);
                return o;
            }
            List<Object> l = new ArrayList<>();
            for (int i = 0; i < Math.min(len, MAX_LIST + 1); i++) {
                l.add(Array.get(v, i));
            }
            JsonElement e = list(l, depth, fieldName);
            return e;
        }
        String cn = v.getClass().getName();
        if (v instanceof Record || cn.startsWith("net.minecraft.") || cn.startsWith("com.mojang.")) {
            JsonObject o = reflect(v, depth + 1);
            if (o.isEmpty()) {
                return new JsonPrimitive(shortClass(v.getClass()));
            }
            // Say which kind it is when the field's type is an interface with many implementations.
            if (!(v instanceof Record) || v.getClass().isMemberClass()) {
                o.addProperty("_class", shortClass(v.getClass()));
            }
            return o;
        }
        return new JsonPrimitive(truncate(String.valueOf(v), 300));
    }

    private static Object keyString(Object k) {
        if (k instanceof Holder<?> h) {
            try {
                return h.getRegisteredName();
            } catch (Throwable ignored) {
            }
        }
        if (k instanceof ResourceKey<?> rk) {
            return rk.identifier();
        }
        return k;
    }

    private static JsonArray list(List<?> l, int depth, String fieldName) {
        JsonArray a = new JsonArray();
        for (int i = 0; i < Math.min(l.size(), MAX_LIST); i++) {
            a.add(value(l.get(i), depth + 1, fieldName != null && ENTITY_FIELD.matcher(fieldName).matches() ? fieldName : null));
        }
        if (l.size() > MAX_LIST) {
            a.add("...more");
        }
        return a;
    }

    /** Object fields by reflection: record components, else every non-static field up the class chain. */
    static JsonObject reflect(Object v, int depth) {
        JsonObject o = new JsonObject();
        Class<?> c = v.getClass();
        if (c.isRecord()) {
            for (RecordComponent rc : c.getRecordComponents()) {
                try {
                    var acc = rc.getAccessor();
                    acc.setAccessible(true);
                    o.add(rc.getName(), value(acc.invoke(v), depth, rc.getName()));
                } catch (Throwable t) {
                    o.addProperty(rc.getName(), "<unreadable>");
                }
            }
            return o;
        }
        for (Field f : fieldsOf(c)) {
            try {
                o.add(f.getName(), value(f.get(v), depth, f.getName()));
            } catch (Throwable t) {
                o.addProperty(f.getName(), "<unreadable>");
            }
        }
        return o;
    }

    private static List<Field> fieldsOf(Class<?> c) {
        return FIELDS.computeIfAbsent(c, k -> {
            List<Field> out = new ArrayList<>();
            for (Class<?> x = k; x != null && x != Object.class; x = x.getSuperclass()) {
                for (Field f : x.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                        continue;
                    }
                    try {
                        f.setAccessible(true);
                        out.add(f);
                    } catch (Throwable ignored) {
                        // a JDK class we may not open: skip the field
                    }
                }
            }
            return out;
        });
    }

    /** "ClientboundMoveEntityPacket$Pos" style name without the package. */
    public static String shortClass(Class<?> c) {
        String n = c.getName();
        return n.substring(n.lastIndexOf('.') + 1);
    }

    /** ClientboundSetEntityDataPacket -> set_entity_data, ClientboundMoveEntityPacket$Pos -> move_entity.pos */
    public static String typeName(Class<?> c) {
        String n = shortClass(c);
        n = n.replaceFirst("^(Clientbound|Serverbound)", "").replace("Packet$", ".").replace("Packet", "");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (Character.isUpperCase(ch)) {
                if (i > 0 && n.charAt(i - 1) != '.') {
                    b.append('_');
                }
                b.append(Character.toLowerCase(ch));
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }
}
