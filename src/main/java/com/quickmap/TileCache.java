package com.quickmap;

import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;

/** In-memory map pages. A single producer paints the viewport centre first. */
@Slf4j
class TileCache {
    static final int TILE_SIZE = 256, MIN_ZOOM = 0, MAX_ZOOM = 3;
    static final int MAX_TILES = 384;
    /** Tries again for the game's own maps after 5, 10, 20, 40, 80 and 160 seconds. */
    private static final int RETRIES = 6;

    @RequiredArgsConstructor @EqualsAndHashCode
    static class Key {
        final int map, zoom, plane, x, y;
    }

    /** Replaced when the game's own maps arrive after the bundled ones were shown. */
    private volatile LocalScene renderer;
    private final Supplier<LocalScene> scenes;
    private PlusTerrain pictures;

    boolean hasPictures(BaseMap map) {
        return pictures != null && pictures.handles(map);
    }

    boolean paintPictures(java.awt.Graphics2D g, MapView view) {
        return pictures != null && pictures.paint(g, view);
    }
    private final ExecutorService worker;
    private final Runnable repaint;
    private final Map<Key,BufferedImage> memory = new LinkedHashMap<>(128, .75f, true);
    private final Set<Key> blank = new HashSet<>();
    private final Map<Key,Long> incomplete = new HashMap<>();
    private final Deque<Key> pending = new ArrayDeque<>();
    private final Map<Object,Integer> views = new IdentityHashMap<>();
    private final Timer retry;
    private Timer openingRetry;
    private boolean running;
    private Key painting;
    private int capacity = 64;
    private Runnable icons = () -> {};
    private Runnable error = () -> {};
    private volatile boolean stopped;
    volatile String version;

    TileCache(Client client, ClientThread thread, ExecutorService worker, Runnable repaint, com.google.gson.Gson gson) {
        this.worker = worker;
        this.repaint = repaint;
        scenes = () -> new LocalScene(client, thread, () -> stopped, this::markers, gson, worker, this::gathered);
        retry = new Timer(1250, e -> { if (!stopped) repaint.run(); });
        retry.setRepeats(false);
    }

    void setIconListener(Runnable r) { icons = r; }
    void setErrorListener(Runnable r) { error = r; }

    void start(Consumer<LocalMapIndex> ready) {
        start(ready, 0);
    }

    private void start(Consumer<LocalMapIndex> ready, int attempt) {
        execute(worker, () -> {
            var scene = scenes.get();
            boolean later = false;
            try {
                scene.open();
            } catch (InterruptedException closed) {
                return;
            } catch (Exception ex) {
                if (stopped) return;
                // The game can still be downloading its maps after an update. A map that it changed stays changed.
                later = ex instanceof TimeoutException && attempt < RETRIES;
                if (renderer == null) {
                    log.warn("Could not read the game's maps, using the bundled ones", ex);
                    try {
                        scene.openBundled();
                    } catch (RuntimeException broken) {
                        log.warn("Could not read the bundled maps", broken);
                    }
                }
            }
            boolean again = later;
            SwingUtilities.invokeLater(() -> {
                if (stopped) return;
                if (scene.index != null) show(scene, ready);
                else if (renderer == null && !again) error.run();
                if (again) {
                    openingRetry = new Timer(5000 << attempt, event -> {
                        if (!stopped) start(ready, attempt + 1);
                    });
                    openingRetry.setRepeats(false);
                    openingRetry.start();
                }
            });
        });
    }

    private void show(LocalScene scene, Consumer<LocalMapIndex> ready) {
        synchronized (this) {
            if (renderer != null) renderer.replaced();
            renderer = scene;
            pending.clear();
            memory.clear();
            blank.clear();
            incomplete.clear();
        }
        if (pictures != null) pictures.close();
        pictures = new PlusTerrain(scene, worker, repaint);
        execute(worker, scene::gather);
        version = "local";
        ready.accept(scene.index);
    }

    /** Every file of the game's map is in memory. */
    private void gathered() {
        SwingUtilities.invokeLater(() -> { if (!stopped && pictures != null) pictures.gathered(); });
    }

    private void markers(LocalScene.Markers found) {
        if (renderer.index.confirm(found)) icons.run();
    }

    static int tileIndex(double world, int zoom) { return (int) Math.floor(world / worldPerTile(zoom)); }
    static double worldPerTile(int zoom) { return TILE_SIZE / Math.pow(2, zoom); }
    static int need(int count) { return count + count / 2 + 16; }
    synchronized boolean fits(Object view, int count) { return need(count) <= MAX_TILES; }

    synchronized void beginFrame(Object view, int count) {
        views.put(view, need(count));
        capacity = Math.min(MAX_TILES, Math.max(64, views.values().stream().mapToInt(Integer::intValue).sum()));
        pending.clear();
    }

    synchronized void closed(Object view) {
        views.remove(view);
        if (views.isEmpty()) {
            pending.clear();
            capacity = 64;
            if (pictures != null) pictures.hide();
            trim();
        }
    }

    private void trim() {
        while (memory.size() > capacity) memory.remove(memory.keySet().iterator().next());
        if (blank.size() > 4096) blank.clear();
        if (incomplete.size() > 512) incomplete.clear();
    }

    synchronized BufferedImage peek(Key key) { return memory.get(key); }
    synchronized boolean isMissing(Key key) { return blank.contains(key); }

    synchronized BufferedImage get(Key key) {
        var image = memory.get(key);
        if (stopped || version == null || blank.contains(key) || key.equals(painting)) return image;
        Long at = incomplete.get(key);
        if (at != null && System.nanoTime() < at) {
            if (!retry.isRunning()) retry.start();
        } else if ((image == null || at != null) && !pending.contains(key)) {
            pending.addFirst(key);
        }
        return image;
    }

    synchronized void endFrame() {
        if (!running && !pending.isEmpty() && !stopped) {
            running = true;
            execute(worker, this::drain);
        }
    }

    private void drain() {
        for (;;) {
            Key key;
            synchronized (this) {
                if (stopped || pending.isEmpty()) {
                    running = false;
                    return;
                }
                painting = key = pending.removeFirst();
            }
            LocalScene.Result result;
            try {
                result = renderer.render(key);
            } catch (Exception failure) {
                if (!stopped) log.debug("Waiting for local map data", failure);
                result = new LocalScene.Result(null, false);
            }
            synchronized (this) {
                painting = null;
                if (stopped) return;
                if (result.image != null) memory.put(key, result.image);
                if (result.complete) {
                    incomplete.remove(key);
                    if (result.image == null) blank.add(key);
                } else {
                    incomplete.put(key, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
                }
                trim();
            }
            repaint.run();
        }
    }

    synchronized void clear() {
        stopped = true;
        version = null;
        if (pictures != null) {
            pictures.close();
            pictures = null;
        }
        retry.stop();
        if (openingRetry != null) openingRetry.stop();
        pending.clear();
        views.clear();
        memory.clear();
        blank.clear();
        incomplete.clear();
    }

    static boolean execute(Executor executor, Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException stopped) {
            return false;
        }
    }
}
