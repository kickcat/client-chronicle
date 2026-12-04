package clientchronicle;

import clientchronicle.Config.Cat;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Game-thread recording, once per client tick: your state and inventory, your keys, screens and
 * crosshair, the entities around you, big jumps (teleports seen client side) and the world dump.
 */
public final class Ticker {

    private static String lastSelf;
    private static final ItemStack[] inv = new ItemStack[64];
    private static ItemStack lastCursor = ItemStack.EMPTY;
    private static final Map<String, Boolean> keys = new HashMap<>();
    private static String lastScreen = "";
    private static String lastCrosshair = "";
    private static Vec3 lastPos;
    private static String lastDim;
    private static JsonObject lastNear;
    private static long tick;

    private Ticker() {
    }

    private static Config cfg() {
        return Chronicle.config;
    }

    static void tick(Minecraft mc) {
        tick++;
        Log.clientTick = tick;
        if (!cfg().recording) {
            return;
        }
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            lastPos = null;
            return;
        }
        if (cfg().on(Cat.SELF_STATE)) {
            if (tick % Math.max(1, cfg().selfEveryTicks) == 0) {
                self(mc, p);
            }
            inventory(p);
        }
        if (cfg().on(Cat.INPUTS)) {
            inputs(mc);
        }
        String dim = mc.level.dimension().identifier().toString();
        Vec3 pos = p.position();
        if (cfg().on(Cat.TELEPORTS) && lastPos != null && (!dim.equals(lastDim) || lastPos.distanceTo(pos) > 8)) {
            JsonObject o = new JsonObject();
            o.addProperty("fromDim", lastDim);
            o.addProperty("toDim", dim);
            o.add("from", Ser.vec(lastPos));
            o.add("to", Ser.vec(pos));
            o.addProperty("distance", Ser.r2(dim.equals(lastDim) ? lastPos.distanceTo(pos) : -1));
            if (lastNear != null) {
                o.add("aroundFrom", lastNear);
            }
            Log.ev(Cat.TELEPORTS, "jump", o);
        }
        lastPos = pos;
        lastDim = dim;
        if (cfg().on(Cat.TELEPORTS)) {
            // What stands around you now: if the next tick is a jump, this is the gate or pad that did it.
            lastNear = around(mc, p);
        }
        if (cfg().on(Cat.ENTITY_DATA) || cfg().on(Cat.ENTITY_SPAWN) || cfg().on(Cat.ENTITY_EVENTS)) {
            if (cfg().nearbyEveryTicks > 0 && tick % cfg().nearbyEveryTicks == 0) {
                nearby(mc, p);
            }
        }
        World.tick(mc);
    }

    private static void self(Minecraft mc, LocalPlayer p) {
        JsonObject o = new JsonObject();
        o.addProperty("dim", mc.level.dimension().identifier().toString());
        o.add("pos", Ser.vec(p.position()));
        o.addProperty("yaw", Ser.r2(p.getYRot()));
        o.addProperty("pitch", Ser.r2(p.getXRot()));
        o.addProperty("onGround", p.onGround());
        o.addProperty("sprinting", p.isSprinting());
        o.addProperty("sneaking", p.isShiftKeyDown());
        o.addProperty("health", Ser.r2(p.getHealth()));
        o.addProperty("maxHealth", Ser.r2(p.getMaxHealth()));
        o.addProperty("absorption", Ser.r2(p.getAbsorptionAmount()));
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("saturation", Ser.r2(p.getFoodData().getSaturationLevel()));
        o.addProperty("xpLevel", p.experienceLevel);
        o.addProperty("xpProgress", Ser.r3(p.experienceProgress));
        o.addProperty("armor", p.getArmorValue());
        o.addProperty("air", p.getAirSupply());
        o.addProperty("slot", p.getInventory().getSelectedSlot());
        o.addProperty("mainHand", Ser.itemShort(p.getMainHandItem()));
        o.addProperty("offHand", Ser.itemShort(p.getOffhandItem()));
        if (mc.gameMode != null) {
            o.addProperty("gameMode", mc.gameMode.getPlayerMode().name());
        }
        JsonArray eff = new JsonArray();
        for (MobEffectInstance e : p.getActiveEffects()) {
            eff.add(e.getEffect().getRegisteredName() + " " + (e.getAmplifier() + 1));
        }
        o.add("effects", eff);
        String sig = o.toString();
        if (sig.equals(lastSelf)) {
            return;
        }
        lastSelf = sig;
        Log.ev(Cat.SELF_STATE, "self", o);
    }

    private static void inventory(LocalPlayer p) {
        var items = p.getInventory();
        int n = Math.min(items.getContainerSize(), inv.length);
        for (int i = 0; i < n; i++) {
            ItemStack now = items.getItem(i);
            ItemStack before = inv[i] == null ? ItemStack.EMPTY : inv[i];
            if (!ItemStack.matches(now, before)) {
                JsonObject o = new JsonObject();
                o.addProperty("slot", i);
                o.add("before", Ser.item(before));
                o.add("after", Ser.item(now));
                if (inv[i] != null) { // not on the first look
                    Log.ev(Cat.SELF_STATE, "inventory_slot", o);
                }
                inv[i] = now.copy();
            }
        }
        ItemStack cursor = p.containerMenu == null ? ItemStack.EMPTY : p.containerMenu.getCarried();
        if (!ItemStack.matches(cursor, lastCursor)) {
            JsonObject o = new JsonObject();
            o.add("before", Ser.item(lastCursor));
            o.add("after", Ser.item(cursor));
            Log.ev(Cat.SELF_STATE, "cursor_item", o);
            lastCursor = cursor.copy();
        }
    }

    private static void inputs(Minecraft mc) {
        for (KeyMapping k : mc.options.keyMappings) {
            boolean down = k.isDown();
            Boolean was = keys.put(k.getName(), down);
            if (was != null && was != down) {
                JsonObject o = new JsonObject();
                o.addProperty("key", k.getName());
                o.addProperty("bound", k.getTranslatedKeyMessage().getString());
                o.addProperty("down", down);
                Log.ev(Cat.INPUTS, "key", o);
            }
        }
        var screen = mc.gui.screen();
        String s = screen == null ? "" : Ser.shortClass(screen.getClass()) + "|" + screen.getTitle().getString();
        if (!s.equals(lastScreen)) {
            JsonObject o = new JsonObject();
            o.addProperty("screen", screen == null ? null : Ser.shortClass(screen.getClass()));
            o.addProperty("title", screen == null ? null : screen.getTitle().getString());
            o.addProperty("previous", lastScreen.isEmpty() ? null : lastScreen);
            Log.ev(Cat.INPUTS, "screen", o);
            lastScreen = s;
        }
        HitResult hit = mc.hitResult;
        JsonObject o = new JsonObject();
        String sig;
        if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos bp = b.getBlockPos();
            String state = BlockStateParser.serialize(mc.level.getBlockState(bp));
            sig = "b" + bp.asLong() + state;
            o.addProperty("kind", "block");
            o.add("pos", Ser.pos(bp));
            o.addProperty("face", b.getDirection().name());
            o.addProperty("block", state);
        } else if (hit instanceof EntityHitResult e && hit.getType() == HitResult.Type.ENTITY) {
            sig = "e" + e.getEntity().getId();
            Ents.fromLevel(e.getEntity());
            o.addProperty("kind", "entity");
            o.add("entity", Ents.ref(e.getEntity().getId()));
            Ents.living(o, e.getEntity());
        } else {
            sig = "";
            o.addProperty("kind", "none");
        }
        if (!sig.equals(lastCrosshair)) {
            lastCrosshair = sig;
            Log.ev(Cat.INPUTS, "crosshair", o);
        }
    }

    private static void nearby(Minecraft mc, LocalPlayer p) {
        JsonArray list = new JsonArray();
        int r = cfg().nearbyRadius;
        for (Entity e : mc.level.getEntities(p, new AABB(p.position(), p.position()).inflate(r), x -> true)) {
            Ents.fromLevel(e);
            JsonObject o = new JsonObject();
            o.add("entity", Ents.ref(e.getId()));
            o.add("pos", Ser.vec(e.position()));
            o.addProperty("dist", Ser.r2(e.distanceTo(p)));
            Ents.living(o, e);
            list.add(o);
        }
        JsonObject o = new JsonObject();
        o.addProperty("radius", r);
        o.addProperty("count", list.size());
        o.add("entities", list);
        Log.ev(Cat.ENTITY_DATA, "nearby", o);
    }

    /** Blocks (not air) and entities right around the player's feet. */
    private static JsonObject around(Minecraft mc, LocalPlayer p) {
        JsonObject o = new JsonObject();
        BlockPos feet = p.blockPosition();
        JsonArray blocks = new JsonArray();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dy = -1; dy <= 3; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    m.set(feet.getX() + dx, feet.getY() + dy, feet.getZ() + dz);
                    var s = mc.level.getBlockState(m);
                    if (!s.isAir()) {
                        blocks.add(dx + "," + dy + "," + dz + " " + BlockStateParser.serialize(s));
                    }
                }
            }
        }
        o.add("feet", Ser.pos(feet));
        o.add("blocks", blocks);
        JsonArray ents = new JsonArray();
        for (Entity e : mc.level.getEntities(p, p.getBoundingBox().inflate(5), x -> !(x instanceof Player))) {
            JsonObject eo = new JsonObject();
            eo.addProperty("type", EntityType.getKey(e.getType()).toString());
            eo.add("pos", Ser.vec(e.position()));
            String n = Ents.name(e);
            if (n != null) {
                eo.addProperty("name", n);
            }
            ents.add(eo);
        }
        o.add("entities", ents);
        return o;
    }
}
