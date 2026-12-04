package clientchronicle;

import clientchronicle.Config.Cat;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Every packet, both ways, on the network thread. Each packet class belongs to one category; the
 * line type is the class name in snake case ("set_entity_data"), and "dir" says in (from the server)
 * or out (from you). A few packets get a cleaner shape; all others are written field by field.
 */
public final class Net {

    private static final Map<String, Cat> CATS = new HashMap<>();
    private static final Map<Integer, Double> lastMove = new ConcurrentHashMap<>();
    private static volatile double lastMyMove;
    private static volatile long particleSecond;
    private static final AtomicLong particlesThisSecond = new AtomicLong();
    private static final AtomicLong particlesSkipped = new AtomicLong();
    /** Packets thinned out (movement, particles), per type, for the summary. */
    static final Map<String, AtomicLong> THINNED = new ConcurrentHashMap<>();

    static {
        put(Cat.GUI, "OpenScreen ContainerSetContent ContainerSetSlot ContainerSetData ContainerClose:in SetCursorItem SetPlayerInventory"
            + " MerchantOffers OpenBook OpenSignEditor MountScreenOpen PlaceGhostRecipe ShowDialog ClearDialog");
        put(Cat.MY_CLICKS, "ContainerClick ContainerClose:out ContainerButtonClick ContainerSlotStateChanged PlaceRecipe RenameItem"
            + " SelectTrade SelectBundleItem SetBeacon SignUpdate EditBook CustomClickAction");
        put(Cat.MY_ACTIONS, "Attack Interact UseItem UseItemOn PlayerAction Swing SetCarriedItem PlayerCommand PlayerInput ChatCommand"
            + " ChatCommandSigned Chat PickItemFromBlock PickItemFromEntity ClientCommand PlayerAbilities:out TeleportToEntity"
            + " SpectatorAction MoveVehicle:out PaddleBoat SetCreativeModeSlot ChangeGameMode CommandSuggestion");
        put(Cat.MY_MOVEMENT, "MovePlayer");
        put(Cat.SELF_STATE, "SetHealth SetExperience SetHeldSlot PlayerAbilities:in");
        put(Cat.CHAT, "SystemChat PlayerChat DisguisedChat DeleteChat CustomChatCompletions CommandSuggestions");
        put(Cat.TITLES, "SetTitleText SetSubtitleText SetActionBarText ClearTitles SetTitlesAnimation");
        put(Cat.SOUNDS, "Sound SoundEntity StopSound");
        put(Cat.PARTICLES, "LevelParticles");
        put(Cat.ENTITY_SPAWN, "AddEntity RemoveEntities");
        put(Cat.ENTITY_MOVE, "MoveEntity EntityPositionSync TeleportEntity RotateHead SetEntityMotion MoveMinecart MoveVehicle:in");
        put(Cat.ENTITY_DATA, "SetEntityData UpdateAttributes SetEquipment SetPassengers SetEntityLink ProjectilePower UpdateMobEffect RemoveMobEffect");
        put(Cat.ENTITY_EVENTS, "Animate HurtAnimation DamageEvent EntityEvent TakeItemEntity PlayerCombatEnter PlayerCombatEnd PlayerCombatKill");
        put(Cat.PLAYERS, "PlayerInfoUpdate PlayerInfoRemove TabList");
        put(Cat.BLOCKS, "BlockUpdate SectionBlocksUpdate BlockEvent BlockDestruction LevelEvent BlockEntityData");
        put(Cat.WORLD, "Login Respawn SetTime GameEvent InitializeBorder SetBorderCenter SetBorderLerpSize SetBorderSize"
            + " SetBorderWarningDelay SetBorderWarningDistance Explode SetDefaultSpawnPosition LevelChunkWithLight ForgetLevelChunk"
            + " ChunksBiomes SetChunkCacheCenter SetChunkCacheRadius SetSimulationDistance ChangeDifficulty TickingState TickingStep"
            + " SetCamera GameRuleValues TrackedWaypoint MapItemData");
        put(Cat.TELEPORTS, "PlayerPosition PlayerRotation PlayerLookAt AcceptTeleportation");
        put(Cat.SCOREBOARD, "SetObjective SetScore ResetScore SetDisplayObjective SetPlayerTeam");
        put(Cat.BOSSBARS, "BossEvent");
        put(Cat.ADVANCEMENTS, "UpdateAdvancements SelectAdvancementsTab AwardStats RecipeBookAdd RecipeBookRemove RecipeBookSettings"
            + " UpdateRecipes Cooldown SeenAdvancements RecipeBookSeenRecipe RecipeBookChangeSettings");
        put(Cat.SERVER_INFO, "ServerData ServerLinks ResourcePackPush ResourcePackPop CustomPayload Commands UpdateTags Disconnect"
            + " Transfer StoreCookie CustomReportDetails StartConfiguration ClientInformation ResourcePack LowDiskSpaceWarning");
        put(Cat.NETWORK, "KeepAlive Ping Pong PongResponse PingRequest ChunkBatchStart ChunkBatchFinished ChunkBatchReceived"
            + " BundleDelimiter LightUpdate BlockChangedAck ClientTickEnd ChatAck ChatSessionUpdate ConfigurationAcknowledged"
            + " PlayerLoaded DebugSample DebugChunkValue DebugEntityValue DebugBlockValue DebugEvent DebugSubscriptionRequest");
    }

    private static void put(Cat cat, String names) {
        for (String n : names.split(" ")) {
            CATS.put(n, cat);
        }
    }

    private Net() {
    }

    private static Config cfg() {
        return Chronicle.config;
    }

    public static void inbound(Packet<?> packet) {
        if (!cfg().recording) {
            return;
        }
        try {
            if (packet instanceof BundlePacket<?> b) {
                for (Packet<?> sub : b.subPackets()) {
                    handle(sub, true);
                }
            } else {
                handle(packet, true);
            }
        } catch (Throwable t) {
            Chronicle.LOG.warn("client-chronicle: cannot record {}", packet.getClass().getName(), t);
        }
    }

    public static void outbound(Packet<?> packet) {
        if (!cfg().recording) {
            return;
        }
        try {
            handle(packet, false);
        } catch (Throwable t) {
            Chronicle.LOG.warn("client-chronicle: cannot record {}", packet.getClass().getName(), t);
        }
    }

    /** The category of a packet class: by base name, with :in / :out for names used both ways. */
    static Cat category(Class<?> c, boolean in) {
        String base = Ser.shortClass(c).replaceFirst("^(Clientbound|Serverbound)", "");
        int dollar = base.indexOf('$');
        if (dollar >= 0) {
            base = base.substring(0, dollar);
        }
        base = base.replaceFirst("Packet$", "");
        Cat cat = CATS.get(base + (in ? ":in" : ":out"));
        if (cat == null) {
            cat = CATS.get(base);
        }
        return cat == null ? Cat.OTHER : cat;
    }

    private static void handle(Packet<?> p, boolean in) {
        Cat cat = category(p.getClass(), in);
        String type = Ser.typeName(p.getClass());

        // Keep the entity table right even when the categories are off.
        if (p instanceof ClientboundAddEntityPacket a) {
            Ents.spawned(a.getId(), a.getType(), a.getUUID(), a.getX(), a.getY(), a.getZ());
        }
        if (p instanceof ClientboundPlayerInfoUpdatePacket u) {
            for (var e : u.entries()) {
                if (e.profile() != null && e.profile().name() != null) {
                    Ents.PLAYER_NAMES.put(e.profileId(), e.profile().name());
                }
            }
        }
        if (p instanceof ClientboundForgetLevelChunkPacket f) {
            World.forget(f.pos().x(), f.pos().z());
        }
        // Effects on you are your state; on others, entity data.
        if (p instanceof ClientboundUpdateMobEffectPacket m && isSelf(m.getEntityId())) {
            cat = Cat.SELF_STATE;
        }
        if (p instanceof ClientboundRemoveMobEffectPacket m && isSelf(m.entityId())) {
            cat = Cat.SELF_STATE;
        }
        if (p instanceof ClientboundSystemChatPacket s && s.overlay()) {
            cat = Cat.TITLES;
        }

        if (!cfg().on(cat)) {
            if (p instanceof ClientboundRemoveEntitiesPacket r) {
                r.getEntityIds().forEach(Ents::removed);
            }
            return;
        }
        JsonObject o = new JsonObject();
        o.addProperty("dir", in ? "in" : "out");

        if (cat == Cat.ENTITY_MOVE) {
            int id = entityId(p);
            double now = Log.now();
            Double last = lastMove.get(id);
            if (cfg().entityMoveMs > 0 && last != null && now - last < cfg().entityMoveMs) {
                THINNED.computeIfAbsent(type, k -> new AtomicLong()).incrementAndGet();
                return;
            }
            lastMove.put(id, now);
            o.add("entity", Ents.ref(id));
            Entity e = levelEntity(id);
            if (e != null) {
                o.add("pos", Ser.vec(e.position()));
            }
            o.add("packet", Ser.fields(p));
            Log.ev(cat, type, o);
            return;
        }
        if (cat == Cat.MY_MOVEMENT) {
            double now = Log.now();
            if (cfg().myMoveMs > 0 && now - lastMyMove < cfg().myMoveMs) {
                THINNED.computeIfAbsent(type, k -> new AtomicLong()).incrementAndGet();
                return;
            }
            lastMyMove = now;
        }
        if (p instanceof ClientboundLevelParticlesPacket lp) {
            long sec = (long) (Log.now() / 1000);
            if (sec != particleSecond) {
                particleSecond = sec;
                particlesThisSecond.set(0);
            }
            if (particlesThisSecond.incrementAndGet() > cfg().particlesPerSecond) {
                particlesSkipped.incrementAndGet();
                THINNED.computeIfAbsent(type, k -> new AtomicLong()).incrementAndGet();
                return;
            }
            o.addProperty("particle", String.valueOf(BuiltInRegistries.PARTICLE_TYPE.getKey(lp.getParticle().getType())));
            JsonArray at = new JsonArray();
            at.add(Ser.r3(lp.getX()));
            at.add(Ser.r3(lp.getY()));
            at.add(Ser.r3(lp.getZ()));
            o.add("pos", at);
            JsonArray spread = new JsonArray();
            spread.add(Ser.r3(lp.getXDist()));
            spread.add(Ser.r3(lp.getYDist()));
            spread.add(Ser.r3(lp.getZDist()));
            o.add("spread", spread);
            o.addProperty("speed", Ser.r3(lp.getMaxSpeed()));
            o.addProperty("count", lp.getCount());
            o.add("options", Ser.value(lp.getParticle(), 0, null));
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundLevelChunkWithLightPacket c) {
            o.addProperty("x", c.getX());
            o.addProperty("z", c.getZ());
            Log.ev(cat, "chunk_load", o);
            return;
        }
        if (p instanceof ClientboundCommandsPacket) {
            o.addProperty("note", "command tree received (not written: very large)");
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundUpdateTagsPacket) {
            o.addProperty("note", "registry tags received (not written: very large)");
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundRemoveEntitiesPacket r) {
            JsonArray a = new JsonArray();
            r.getEntityIds().forEach(id -> {
                a.add(Ents.ref(id));
                Ents.removed(id);
            });
            o.add("entities", a);
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundSetEntityDataPacket d) {
            o.add("entity", Ents.ref(d.id()));
            JsonArray vals = new JsonArray();
            Entity ent = levelEntity(d.id());
            Map<Integer, String> names = ent == null ? Map.of() : dataNames(ent.getClass());
            for (SynchedEntityData.DataValue<?> v : d.packedItems()) {
                JsonObject vo = new JsonObject();
                vo.addProperty("index", v.id());
                String fname = names.get(v.id());
                if (fname != null) {
                    vo.addProperty("field", fname);
                }
                vo.add("value", Ser.value(v.value(), 1, null));
                vals.add(vo);
            }
            o.add("values", vals);
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundOpenScreenPacket s) {
            o.addProperty("containerId", s.getContainerId());
            o.addProperty("menu", String.valueOf(BuiltInRegistries.MENU.getKey(s.getType())));
            o.add("title", Ser.text(s.getTitle()));
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ClientboundContainerSetContentPacket s) {
            o.addProperty("containerId", s.containerId());
            o.addProperty("stateId", s.stateId());
            JsonArray items = new JsonArray();
            for (int i = 0; i < s.items().size(); i++) {
                var it = s.items().get(i);
                if (!it.isEmpty()) {
                    JsonObject io = new JsonObject();
                    io.addProperty("slot", i);
                    io.add("item", Ser.item(it));
                    items.add(io);
                }
            }
            o.addProperty("size", s.items().size());
            o.add("items", items);
            o.add("carried", Ser.item(s.carriedItem()));
            Log.ev(cat, type, o);
            return;
        }
        if (p instanceof ServerboundContainerClickPacket c) {
            o.add("packet", Ser.fields(p));
            // What was in the clicked slot, as you saw it.
            var mc = Minecraft.getInstance();
            var player = mc.player;
            if (player != null) {
                AbstractContainerMenu menu = player.containerMenu;
                if (menu != null && menu.containerId == c.containerId() && c.slotNum() >= 0 && c.slotNum() < menu.slots.size()) {
                    o.add("slotItem", Ser.item(menu.slots.get(c.slotNum()).getItem()));
                }
                if (mc.gui.screen() != null) {
                    o.addProperty("window", mc.gui.screen().getTitle().getString());
                }
            }
            Log.ev(cat, type, o);
            return;
        }
        o.add("packet", Ser.fields(p));
        Log.ev(cat, type, o);
    }

    static boolean isSelf(int id) {
        var me = Minecraft.getInstance().player;
        return me != null && me.getId() == id;
    }

    private static Entity levelEntity(int id) {
        try {
            var level = Minecraft.getInstance().level;
            return level == null ? null : level.getEntity(id);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final Map<Class<?>, Map<Integer, String>> DATA_NAMES = new ConcurrentHashMap<>();

    /** Synched data index -> the game's field name (DATA_HEALTH_ID...), from the entity's class chain. */
    static Map<Integer, String> dataNames(Class<?> c) {
        return DATA_NAMES.computeIfAbsent(c, k -> {
            Map<Integer, String> m = new HashMap<>();
            for (Class<?> x = k; x != null && x != Object.class; x = x.getSuperclass()) {
                for (Field f : x.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        || !net.minecraft.network.syncher.EntityDataAccessor.class.isAssignableFrom(f.getType())) {
                        continue;
                    }
                    try {
                        f.setAccessible(true);
                        var acc = (net.minecraft.network.syncher.EntityDataAccessor<?>) f.get(null);
                        m.putIfAbsent(acc.id(), Ser.shortClass(x) + "." + f.getName());
                    } catch (Throwable ignored) {
                    }
                }
            }
            return m;
        });
    }

    private static final Map<Class<?>, Object> ID_ACCESS = new ConcurrentHashMap<>();

    /** The entity id of a movement packet, whatever the field or method is called. */
    static int entityId(Object p) {
        Object acc = ID_ACCESS.computeIfAbsent(p.getClass(), c -> {
            for (String m : new String[] {"id", "getId", "getEntityId", "entityId"}) {
                try {
                    Method mm = c.getMethod(m);
                    if (mm.getReturnType() == int.class) {
                        return mm;
                    }
                } catch (NoSuchMethodException ignored) {
                }
            }
            for (Class<?> x = c; x != null; x = x.getSuperclass()) {
                for (String f : new String[] {"entityId", "id"}) {
                    try {
                        Field ff = x.getDeclaredField(f);
                        if (ff.getType() == int.class) {
                            ff.setAccessible(true);
                            return ff;
                        }
                    } catch (NoSuchFieldException ignored) {
                    }
                }
            }
            return Boolean.FALSE;
        });
        try {
            if (acc instanceof Method m) {
                return (int) m.invoke(p);
            }
            if (acc instanceof Field f) {
                return f.getInt(p);
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    static long particlesSkipped() {
        return particlesSkipped.get();
    }
}
