package com.quickmap;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexDataBase;

/**
 * The files of every square of the game's map, kept small in memory. The client reads them a few at a time between two
 * frames: first what the map is about to show, then the rest. Once all are here, no picture waits for the game again.
 */
@RequiredArgsConstructor
final class RegionFiles implements BooleanSupplier {
    /** The time that one frame can give: in the background, with the map waiting, and before logging in. */
    private static final long QUIET = 1_000_000L, WAITED = 3_000_000L, IDLE = 4_000_000L;
    /** Files read and not yet made small. Past this, only the map's own wishes are read. */
    private static final int BACKLOG = 48;
    private static final long AGAIN = TimeUnit.SECONDS.toNanos(1);
    private static final Object GAP = new Object();

    /** The ground and the scenery of one region, as the game has them. */
    @RequiredArgsConstructor
    static final class Files {
        final byte[] ground, scenery;
    }

    /** The same, made small. */
    @RequiredArgsConstructor
    private static final class Small {
        final byte[] bytes;
        final int ground, scenery;
    }

    private final Client client;
    private final BooleanSupplier stopped;
    private final Executor worker;
    /** Called on a worker once every file that the game has is here, and again after late ones, at most once a second. */
    private final Runnable finished;

    /** What is known of a region: its {@link Files}, {@link Small} ones, or a {@link #GAP} in the game's map. */
    private final Map<Integer, Object> regions = new ConcurrentHashMap<>();
    /** Everything that is drawn for an object, by its id. */
    final Map<Integer, LocalScenery.Definition> objects = new ConcurrentHashMap<>();
    /** Objects without a definition, so they are asked for only once. */
    private final Set<Integer> unknown = ConcurrentHashMap.newKeySet();
    private final Queue<Integer> fresh = new ConcurrentLinkedQueue<>();
    /** Files that the game itself still has to download, and when to look again. */
    private final Map<Integer, Long> late = new ConcurrentHashMap<>();
    private volatile Deque<Integer> first = new ConcurrentLinkedDeque<>();
    private volatile Deque<Integer> rest = new ConcurrentLinkedDeque<>();
    private final Semaphore packing = new Semaphore(1);
    private boolean reading;
    private volatile boolean complete;
    /** Late files that nobody was told of yet, and when that was last done. Client thread. */
    private boolean arrived;
    private long told;

    // The region being read. Client thread.
    private int current = -1;
    private Files files;
    private Iterator<Integer> definitions;

    /** Everything that the maps can show, in the order to read it. Returns true if the client has to be asked to read. */
    synchronized boolean all(Collection<Integer> ids) {
        rest = new ConcurrentLinkedDeque<>(ids);
        complete = false;
        return start();
    }

    /** What is needed now, the most important first. It takes the place of earlier wishes. */
    synchronized boolean first(Collection<Integer> ids) {
        var wishes = new ConcurrentLinkedDeque<Integer>();
        for (int id : ids) if (!regions.containsKey(id)) wishes.add(id);
        first = wishes;
        return !wishes.isEmpty() && start();
    }

    /** Before anything else, without dropping the other wishes. */
    synchronized boolean also(List<Integer> ids) {
        for (int i = ids.size() - 1; i >= 0; i--) if (!regions.containsKey(ids.get(i))) first.addFirst(ids.get(i));
        return start();
    }

    private boolean start() {
        if (reading) return false;
        return reading = true;
    }

    boolean complete() {
        return complete;
    }

    boolean has(int id) {
        return regions.containsKey(id);
    }

    boolean missing(int id) {
        return regions.get(id) == GAP;
    }

    /** Null for a gap in the map, and for files that are not here yet. */
    Files get(int id) {
        Object known = regions.get(id);
        if (known instanceof Files) return (Files) known;
        return known instanceof Small ? large((Small) known) : null;
    }

    /** Waits for files that the client is reading. Not for those that the game itself does not have yet. */
    synchronized void await(Collection<Integer> ids, long millis) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        for (int id : ids) {
            while (!regions.containsKey(id) && !late.containsKey(id)) {
                long left = until - System.nanoTime();
                if (left <= 0 || stopped.getAsBoolean()) return;
                // The view may have moved on, and with it the wishes. This one still stands.
                if (!first.contains(id)) first.addFirst(id);
                TimeUnit.NANOSECONDS.timedWait(this, Math.min(left, 100_000_000L) + 1);
            }
        }
    }

    /** One frame's worth of reading. True once there is nothing left to do. */
    @Override public boolean getAsBoolean() {
        if (stopped.getAsBoolean()) return true;
        var state = client.getGameState();
        var archive = state.getState() < GameState.LOGIN_SCREEN.getState() ? null : client.getIndex(5);
        if (archive == null) return false;
        long now = System.nanoTime();
        long until = now + (state.getState() < GameState.LOGGED_IN.getState() ? IDLE : first.isEmpty() ? QUIET : WAITED);
        do {
            if (current < 0) {
                current = next(now);
                if (current < 0) return done();
            }
            if (read(archive, until)) {
                current = -1;
                files = null;
                definitions = null;
            }
            now = System.nanoTime();
        } while (now < until);
        return false;
    }

    private int next(long now) {
        Integer id;
        while ((id = first.poll()) != null) if (wanted(id, now)) return id;
        if (fresh.size() >= BACKLOG) return -1;
        while ((id = rest.poll()) != null) if (wanted(id, now)) return id;
        for (var waiting : late.entrySet()) if (now - waiting.getValue() >= 0) return waiting.getKey();
        return -1;
    }

    private boolean wanted(int id, long now) {
        Long at = late.get(id);
        return !regions.containsKey(id) && (at == null || now - at >= 0);
    }

    /** Resumes where the last frame stopped. True when the region is here with all it needs. */
    private boolean read(IndexDataBase archive, long until) {
        int id = current;
        if (files == null) {
            int[] parts;
            try {
                parts = archive.getFileIds(id);
            } catch (IndexOutOfBoundsException | NullPointerException gap) {
                parts = null; // The map's index is sparse.
            }
            if (parts == null || parts.length == 0) {
                keep(id, GAP);
                return true;
            }
            byte[] ground = archive.loadData(id, 0);
            byte[] scenery = parts.length > 1 ? archive.loadData(id, 1) : new byte[]{0};
            if (ground == null || scenery == null) {
                late.put(id, System.nanoTime() + AGAIN);
                synchronized (this) {
                    notifyAll();
                }
                return true;
            }
            files = new Files(ground, scenery);
            var ids = Safely.get("some scenery", () -> LocalScenery.objects(scenery), Set.<Integer>of());
            definitions = ids.iterator();
        }
        for (int n = 1; definitions.hasNext(); n++) {
            int object = definitions.next();
            if (objects.containsKey(object) || unknown.contains(object)) continue;
            Safely.run("some objects", () -> {
                var definition = client.getObjectDefinition(object);
                if (definition != null) objects.put(object, new LocalScenery.Definition(definition));
            });
            if (!objects.containsKey(object)) unknown.add(object);
            if (n % 8 == 0 && System.nanoTime() >= until) return false;
        }
        keep(id, files);
        fresh.add(id);
        if (fresh.size() >= 8) pack();
        return true;
    }

    private void keep(int id, Object known) {
        regions.put(id, known);
        late.remove(id);
        arrived = true;
        synchronized (this) {
            notifyAll();
        }
    }

    private boolean done() {
        boolean again, begun;
        synchronized (this) {
            if (!first.isEmpty() || !rest.isEmpty()) return false;
            again = !late.isEmpty();
            reading = again;
            begun = complete;
            complete = true;
        }
        long now = System.nanoTime();
        if (begun && (!arrived || again && now - told < AGAIN)) return !again;
        arrived = false;
        told = now;
        pack();
        TileCache.execute(worker, finished);
        return !again;
    }

    /** Short tasks, so that a picture never waits for more than a few regions. */
    private void pack() {
        if (packing.tryAcquire() && !TileCache.execute(worker, this::packSome)) packing.release();
    }

    private void packSome() {
        try {
            for (int n = 0; n < 8; n++) {
                Integer id = fresh.poll();
                if (id == null) break;
                var known = regions.get(id);
                if (known instanceof Files) regions.replace(id, known, small((Files) known));
            }
        } finally {
            packing.release();
        }
        if (!stopped.getAsBoolean() && (fresh.size() >= 8 || complete && !fresh.isEmpty())) pack();
    }

    private static Small small(Files files) {
        byte[] ground = LocalTerrain.flat(files.ground);
        byte[] all = Arrays.copyOf(ground, ground.length + files.scenery.length);
        System.arraycopy(files.scenery, 0, all, ground.length, files.scenery.length);
        var deflater = new Deflater(Deflater.BEST_SPEED, true);
        try {
            deflater.setInput(all);
            deflater.finish();
            byte[] out = new byte[all.length + 64];
            int length = 0;
            while (!deflater.finished()) {
                if (length == out.length) out = Arrays.copyOf(out, length * 2);
                length += deflater.deflate(out, length, out.length - length);
            }
            return new Small(Arrays.copyOf(out, length), ground.length, files.scenery.length);
        } finally {
            deflater.end();
        }
    }

    private static Files large(Small small) {
        var inflater = new Inflater(true);
        try {
            inflater.setInput(small.bytes);
            byte[] ground = new byte[small.ground], scenery = new byte[small.scenery];
            fill(inflater, ground);
            fill(inflater, scenery);
            return new Files(ground, scenery);
        } catch (DataFormatException impossible) {
            throw new IllegalStateException(impossible);
        } finally {
            inflater.end();
        }
    }

    private static void fill(Inflater inflater, byte[] out) throws DataFormatException {
        for (int at = 0; at < out.length; ) {
            int count = inflater.inflate(out, at, out.length - at);
            if (count == 0) throw new DataFormatException();
            at += count;
        }
    }

    /** Bytes held for the regions, for tests. */
    long heldBytes() {
        return regions.values().stream().mapToLong(known -> known instanceof Small ? ((Small) known).bytes.length
            : known instanceof Files ? ((Files) known).ground.length + ((Files) known).scenery.length : 0).sum();
    }
}
