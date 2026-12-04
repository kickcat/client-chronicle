package clientchronicle;

import com.google.gson.JsonObject;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The session folder and its writer thread. Lines go into events-NNNN.jsonl (a new file every
 * {@link Config#segmentMb} MB) and world.jsonl; nothing waits on the disk.
 */
public final class Log {

    private static final long T0 = System.nanoTime();
    private static final LinkedBlockingQueue<String[]> QUEUE = new LinkedBlockingQueue<>(1_000_000);
    private static Path dir;
    private static volatile boolean started;
    private static final AtomicLong dropped = new AtomicLong();
    private static final AtomicLong lines = new AtomicLong();
    private static final AtomicLong seq = new AtomicLong();
    /** Lines per "cat/type", for the summary. */
    static final Map<String, AtomicLong> COUNTS = new ConcurrentHashMap<>();
    static volatile long clientTick;
    private static volatile int segment = 1;
    private static final long STARTED_EPOCH = System.currentTimeMillis();

    private Log() {
    }

    public static synchronized void start(Path gameDir) {
        if (started) {
            return;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        dir = gameDir.resolve("client-chronicle").resolve(stamp);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            Chronicle.LOG.error("client-chronicle: cannot create {}", dir, e);
            return;
        }
        Thread writer = new Thread(Log::writeLoop, "client-chronicle-writer");
        writer.setDaemon(true);
        writer.start();
        started = true;
        Runtime.getRuntime().addShutdownHook(new Thread(Log::drain, "client-chronicle-flush"));
    }

    public static Path dir() {
        return dir;
    }

    public static long startedEpoch() {
        return STARTED_EPOCH;
    }

    /** Milliseconds since the game started, fractional. All "t" values use this clock. */
    public static double now() {
        return (System.nanoTime() - T0) / 1_000_000.0;
    }

    public static long lines() {
        return lines.get();
    }

    public static long dropped() {
        return dropped.get();
    }

    public static int segment() {
        return segment;
    }

    /** One event. Fields of {@code o} follow the common ones. */
    public static void ev(Config.Cat cat, String type, JsonObject o) {
        ev(cat.key(), type, o);
    }

    /** For lines outside the categories ("session", "marker"): always written. */
    public static void ev(String cat, String type, JsonObject o) {
        if (!started) {
            return;
        }
        JsonObject line = new JsonObject();
        line.addProperty("n", seq.incrementAndGet());
        line.addProperty("t", Math.round(now() * 100.0) / 100.0);
        line.addProperty("tick", clientTick);
        line.addProperty("cat", cat);
        line.addProperty("type", type);
        for (var e : o.entrySet()) {
            line.add(e.getKey(), e.getValue());
        }
        COUNTS.computeIfAbsent(cat + "/" + type, k -> new AtomicLong()).incrementAndGet();
        if (!QUEUE.offer(new String[] {"e", line.toString()})) {
            dropped.incrementAndGet();
        }
    }

    /** A line for world.jsonl. */
    public static void world(String json) {
        if (started && !QUEUE.offer(new String[] {"w", json})) {
            dropped.incrementAndGet();
        }
    }

    /** Write a whole file in the session folder (on the writer thread, in order with the lines). */
    public static void file(String name, String content) {
        if (started) {
            QUEUE.offer(new String[] {"f", name, content});
        }
    }

    private static void writeLoop() {
        BufferedWriter events = null;
        BufferedWriter world = null;
        long bytes = 0;
        long lastFlush = System.currentTimeMillis();
        try {
            events = open(segName(segment));
            while (true) {
                String[] item = QUEUE.poll(250, TimeUnit.MILLISECONDS);
                if (item != null) {
                    switch (item[0]) {
                        case "e" -> {
                            long limit = (long) Math.max(1, Chronicle.config.segmentMb) * 1024 * 1024;
                            if (bytes > limit) {
                                events.close();
                                segment++;
                                events = open(segName(segment));
                                bytes = 0;
                            }
                            events.write(item[1]);
                            events.write('\n');
                            bytes += item[1].length() + 1;
                            lines.incrementAndGet();
                        }
                        case "w" -> {
                            if (world == null) {
                                world = open("world.jsonl");
                            }
                            world.write(item[1]);
                            world.write('\n');
                        }
                        case "f" -> Files.writeString(dir.resolve(item[1]), item[2], StandardCharsets.UTF_8);
                        default -> {
                        }
                    }
                }
                if (System.currentTimeMillis() - lastFlush > 500 || QUEUE.isEmpty()) {
                    events.flush();
                    if (world != null) {
                        world.flush();
                    }
                    lastFlush = System.currentTimeMillis();
                }
            }
        } catch (IOException | InterruptedException e) {
            Chronicle.LOG.error("client-chronicle: writer stopped", e);
        }
    }

    static String segName(int n) {
        return String.format("events-%04d.jsonl", n);
    }

    private static BufferedWriter open(String name) throws IOException {
        return Files.newBufferedWriter(dir.resolve(name), StandardCharsets.UTF_8);
    }

    private static void drain() {
        for (int i = 0; i < 40 && !QUEUE.isEmpty(); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
