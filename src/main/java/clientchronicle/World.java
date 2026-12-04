package clientchronicle;

import clientchronicle.Config.Cat;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Deflater;

/**
 * World block dump: every chunk the client receives (in the chosen dimensions and heights) is
 * written once to world.jsonl, again if it is unloaded and received later. Block changes after
 * that are in the events (cat "blocks").
 */
public final class World {

    private static final int PER_TICK = 4;
    private static final Set<Long> copied = ConcurrentHashMap.newKeySet();
    private static String dim;

    private World() {
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    /** The server dropped a chunk: copy it again if it comes back (it may have changed). */
    static void forget(int x, int z) {
        copied.remove(key(x, z));
    }

    static boolean wanted(Config c, String dimension) {
        if (!c.on(Cat.WORLD_BLOCKS)) {
            return false;
        }
        return switch (c.worldMode) {
            case OFF -> false;
            case ALWAYS -> true;
            case DUNGEON -> !c.dungeonDimension.isEmpty() && dimension.contains(c.dungeonDimension);
        };
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            return;
        }
        Config c = Chronicle.config;
        String d = mc.level.dimension().identifier().toString();
        if (!d.equals(dim)) {
            dim = d;
            copied.clear();
        }
        if (!wanted(c, d)) {
            return;
        }
        int r = mc.options.getEffectiveRenderDistance() + 1;
        int pcx = mc.player.blockPosition().getX() >> 4;
        int pcz = mc.player.blockPosition().getZ() >> 4;
        int done = 0;
        for (int ring = 0; ring <= r && done < PER_TICK; ring++) {
            for (int dx = -ring; dx <= ring && done < PER_TICK; dx++) {
                for (int dz = -ring; dz <= ring && done < PER_TICK; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    if (copied.contains(key(cx, cz))) {
                        continue;
                    }
                    LevelChunk chunk = mc.level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                    if (chunk == null) {
                        continue;
                    }
                    copied.add(key(cx, cz));
                    copy(mc.level, chunk, cx, cz, c);
                    done++;
                }
            }
        }
    }

    private static void copy(Level level, LevelChunk chunk, int cx, int cz, Config c) {
        int y0 = Math.max(c.worldMinY, level.getMinY());
        int y1 = Math.min(c.worldMaxY, level.getMaxY());
        if (y1 < y0) {
            return;
        }
        int ny = y1 - y0 + 1;
        Map<String, Integer> palette = new LinkedHashMap<>();
        byte[] raw = new byte[ny * 256 * 2];
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int k = 0;
        boolean any = false;
        for (int y = 0; y < ny; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    m.set((cx << 4) + x, y0 + y, (cz << 4) + z);
                    BlockState s = chunk.getBlockState(m);
                    if (!s.isAir()) {
                        any = true;
                    }
                    int id = palette.computeIfAbsent(BlockStateParser.serialize(s), q -> palette.size());
                    raw[k++] = (byte) id;
                    raw[k++] = (byte) (id >> 8);
                }
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("t", Ser.r2(Log.now()));
        o.addProperty("dim", dim);
        o.addProperty("x", cx);
        o.addProperty("z", cz);
        o.addProperty("yMin", y0);
        o.addProperty("yMax", y1);
        JsonArray pal = new JsonArray();
        palette.keySet().forEach(pal::add);
        o.add("palette", pal);
        if (any) {
            o.addProperty("data", Base64.getEncoder().encodeToString(deflate(raw)));
        } else {
            o.addProperty("allAir", true);
        }
        JsonArray bes = new JsonArray();
        var ra = Ser.registries();
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            JsonObject b = new JsonObject();
            b.add("pos", Ser.pos(be.getBlockPos()));
            b.addProperty("type", String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType())));
            try {
                if (ra != null) {
                    b.addProperty("nbt", Ser.truncate(be.saveWithoutMetadata(ra).toString(), 20000));
                }
            } catch (Throwable t) {
                b.addProperty("nbtError", String.valueOf(t));
            }
            bes.add(b);
        }
        if (!bes.isEmpty()) {
            o.add("blockEntities", bes);
        }
        Log.world(o.toString());
        JsonObject ev = new JsonObject();
        ev.addProperty("x", cx);
        ev.addProperty("z", cz);
        ev.addProperty("blockEntities", bes.size());
        Log.ev(Cat.WORLD_BLOCKS, "chunk_copied", ev);
    }

    private static byte[] deflate(byte[] in) {
        Deflater d = new Deflater(6);
        d.setInput(in);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length / 8 + 64);
        byte[] buf = new byte[65536];
        while (!d.finished()) {
            int n = d.deflate(buf);
            out.write(buf, 0, n);
        }
        d.end();
        return out.toByteArray();
    }
}
