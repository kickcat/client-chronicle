package clientchronicle;

import clientchronicle.Config.Cat;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

/** FORMAT.md (how to read the session), summary.md and entities.json. */
public final class Docs {

    static final List<String> MARKERS = new ArrayList<>();

    private Docs() {
    }

    static void writeFormat() {
        Config c = Chronicle.config;
        StringBuilder b = new StringBuilder();
        b.append("# Client Chronicle session\n\n");
        b.append("Recorded by Client Chronicle ").append(Chronicle.version()).append(", a Minecraft 26.2 client mod. Started ")
            .append(Instant.ofEpochMilli(Log.startedEpoch())).append(" (UTC).\n\n");
        b.append("This folder is a full record of one game session as the client saw it. Read this file first.\n\n");
        b.append("## Files\n\n");
        b.append("| File | What it holds |\n|---|---|\n");
        b.append("| `events-NNNN.jsonl` | Every event, one JSON object per line, in order. A new file starts every ")
            .append(c.segmentMb).append(" MB; read them in number order. |\n");
        b.append("| `world.jsonl` | Block dump: one line per chunk copy (see below). Only when the world dump ran. |\n");
        b.append("| `entities.json` | Every entity seen: network id, type, uuid, name or player name, first/last time and position. |\n");
        b.append("| `summary.md` | Counts per event type, thinned packets, markers. Rewritten every minute and at the end. |\n");
        b.append("| `screenshots/` | Screenshots taken at markers, named by marker number. |\n\n");
        b.append("## Event lines\n\n");
        b.append("Common fields on every line:\n\n");
        b.append("- `n`: sequence number (strictly increasing, the true order of events)\n");
        b.append("- `t`: milliseconds since the game started (monotonic clock, fractional). Network events are stamped on the network thread, as soon as the packet arrives or is sent.\n");
        b.append("- `tick`: client tick count (20 per second) when the line was made\n");
        b.append("- `cat`: category (below), `type`: what happened\n");
        b.append("- `dir`: on packet lines, `in` = sent by the server, `out` = sent by this client (the player)\n\n");
        b.append("Packet lines: `type` is the packet class in snake case without Clientbound/Serverbound/Packet, e.g. `set_entity_data`, ");
        b.append("`move_entity.pos`. The packet's own fields are under `packet`, read field by field, so even packets this mod does not know are complete. ");
        b.append("Field names are Mojang's (the game's own source names).\n\n");
        b.append("Entity references: a field that holds an entity id is written as `{\"id\":123,\"type\":\"zombie\",\"name\":\"...\"}` ");
        b.append("(`player` instead of `name` for players, `self: true` for the recording player). A bare number means the entity was unknown at that moment; ");
        b.append("look it up in `entities.json`.\n\n");
        b.append("Items: `{\"id\",\"count\",\"name\",\"lore\":[...],\"components\":{...}}`, components are the full item data. Text: a plain string, ");
        b.append("or `{\"plain\",\"json\"}` when it has colours or styles. Positions: `[x, y, z]`. Block states: `minecraft:stone_bricks[...]`.\n\n");
        b.append("Thinning: entity movement lines are at most one per entity every ").append(c.entityMoveMs)
            .append(" ms, your movement packets one every ").append(c.myMoveMs)
            .append(" ms, particles at most ").append(c.particlesPerSecond)
            .append(" per second. What was left out is counted in `summary.md` (Thinned).\n\n");
        b.append("## Categories\n\n| cat | Recorded this session | What it covers |\n|---|---|---|\n");
        for (Cat cat : Cat.values()) {
            b.append("| `").append(cat.key()).append("` | ").append(c.categories.getOrDefault(cat.key(), cat.def) ? "yes" : "**no**")
                .append(" | ").append(cat.tip).append(" |\n");
        }
        b.append("\n## Lines made by the mod (not packets)\n\n");
        b.append("- `self_state/self`: your position, rotation, health, food, XP, armor, air, held items, effects, game mode. Written when any of it changes (checked every ")
            .append(c.selfEveryTicks).append(" ticks).\n");
        b.append("- `self_state/inventory_slot`: one inventory slot changed (`slot` 0-8 hotbar, 9-35 main, 36-39 armor, 40 off hand), with `before` and `after`.\n");
        b.append("- `self_state/cursor_item`: the item held on the mouse cursor in a window changed.\n");
        b.append("- `inputs/key`: a key binding went down or up (`key` is the binding id like `key.attack`, `key.use`, `key.forward`; `bound` is the physical key).\n");
        b.append("- `inputs/screen`: a screen opened or closed on the client (chat, inventory, a server window, pause menu).\n");
        b.append("- `inputs/crosshair`: what the crosshair points at changed: a block (pos, face, state) or an entity (with health).\n");
        b.append("- `entity_data/nearby`: every entity within ").append(c.nearbyRadius).append(" blocks, every ")
            .append(c.nearbyEveryTicks).append(" ticks: reference, position, distance, health.\n");
        b.append("- `teleports/jump`: you moved more than 8 blocks in one tick or changed dimension. `aroundFrom` lists the blocks and entities that stood around your feet on the tick before: this identifies portals, warp gates and pads.\n");
        b.append("- `world/chunk_load`: the server sent a chunk (x, z in chunk coordinates). `world_blocks/chunk_copied`: the chunk was copied to world.jsonl.\n");
        b.append("- `marker/mark`: the player pressed the marker key or ran `/chronicle mark <note>`; use these to find the moments they care about.\n");
        b.append("- `session/...`: start, pause, resume, settings changes.\n\n");
        b.append("## world.jsonl\n\n");
        b.append("One line per chunk copy: `t`, `dim`, `x`, `z` (chunk coordinates), `yMin`, `yMax`, `palette` (block states), and `data`: ");
        b.append("base64 of zlib-deflated little-endian uint16 palette indices, index = ((y - yMin) * 16 + localZ) * 16 + localX. ");
        b.append("`allAir: true` instead of `data` when the band is empty. `blockEntities`: position, type and NBT (signs, chests, spawners...). ");
        b.append("Heights ").append(c.worldMinY).append("..").append(c.worldMaxY).append(", mode ").append(c.worldMode)
            .append(c.worldMode == Config.WorldMode.DUNGEON ? " (dimensions whose id contains \"" + c.dungeonDimension + "\")" : "").append(".\n\n");
        b.append("Python, to read one chunk:\n\n```python\nimport base64, json, struct, zlib\nfor line in open('world.jsonl'):\n");
        b.append("    c = json.loads(line)\n    if 'data' not in c: continue\n    raw = zlib.decompress(base64.b64decode(c['data']))\n");
        b.append("    ids = struct.unpack('<%dH' % (len(raw) // 2), raw)\n    def block(x, y, z):  # world coordinates inside this chunk\n");
        b.append("        return c['palette'][ids[((y - c['yMin']) * 16 + (z & 15)) * 16 + (x & 15)]]\n```\n\n");
        b.append("## Reading tips\n\n");
        b.append("- Files are big. Search instead of reading whole: `grep '\"type\":\"system_chat\"' events-*.jsonl`, or with jq: ");
        b.append("`jq -c 'select(.cat==\"entity_events\")' events-0001.jsonl`.\n");
        b.append("- Who hit whom: `damage_event` (`packet.entityId` is the victim, `sourceCauseId`/`sourceDirectId` the attacker and the projectile), `animate` (swings), `entity_event` (status like death), `hurt_animation`.\n");
        b.append("- What the player did: `cat` = `my_actions`, `my_clicks`, `inputs`. What the server did to the player: `dir: in` lines, `self_state`, `teleports`.\n");
        b.append("- `set_entity_data` values: `index` is the synched data slot, `field` the game's name for it (e.g. `LivingEntity.DATA_HEALTH_ID`, `Entity.DATA_CUSTOM_NAME`, `Display$TextDisplay.DATA_TEXT_ID`) when the entity was known.\n");
        b.append("- GUI: `open_screen` then `container_set_content` (all slots), then `container_set_slot` changes, `container_close`.\n");
        b.append("- Scoreboard sidebars often carry timers and stage names: `cat` = `scoreboard`.\n");
        Log.file("FORMAT.md", b.toString());
    }

    static void writeSummary() {
        StringBuilder b = new StringBuilder();
        b.append("# Summary\n\n");
        double secs = Log.now() / 1000.0;
        b.append("- Written at ").append(Instant.now()).append(", ").append(String.format("%.0f", secs)).append(" s after start\n");
        b.append("- Event lines: ").append(Log.lines()).append(" in ").append(Log.segment()).append(" file(s); lines dropped (queue full): ")
            .append(Log.dropped()).append("\n");
        b.append("- Entities seen: ").append(Ents.BY_ID.size()).append(", players named: ").append(Ents.PLAYER_NAMES.size()).append("\n\n");
        if (!MARKERS.isEmpty()) {
            b.append("## Markers\n\n");
            synchronized (MARKERS) {
                MARKERS.forEach(m -> b.append("- ").append(m).append("\n"));
            }
            b.append("\n");
        }
        b.append("## Lines per category / type\n\n| cat/type | lines |\n|---|---|\n");
        Map<String, Long> sorted = new TreeMap<>();
        Log.COUNTS.forEach((k, v) -> sorted.put(k, v.get()));
        sorted.forEach((k, v) -> b.append("| ").append(k).append(" | ").append(v).append(" |\n"));
        if (!Net.THINNED.isEmpty()) {
            b.append("\n## Thinned (seen but not written)\n\n| type | packets |\n|---|---|\n");
            new TreeMap<>(Net.THINNED).forEach((k, v) -> b.append("| ").append(k).append(" | ").append(((AtomicLong) v).get()).append(" |\n"));
        }
        Map<String, Integer> types = new TreeMap<>();
        Ents.BY_ID.values().forEach(i -> types.merge(String.valueOf(i.type), 1, Integer::sum));
        b.append("\n## Entity types seen\n\n| type | count |\n|---|---|\n");
        types.forEach((k, v) -> b.append("| ").append(k).append(" | ").append(v).append(" |\n"));
        Log.file("summary.md", b.toString());
        Log.file("entities.json", new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(Ents.all()));
    }

    static void session(String type, JsonObject o) {
        Log.ev("session", type, o);
    }
}
