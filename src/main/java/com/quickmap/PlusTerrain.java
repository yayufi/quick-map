package com.quickmap;

import com.quickmap.plus.map.MapCatalog;
import com.quickmap.plus.map.MapInfo;
import com.quickmap.plus.render.MapRenderer;
import com.quickmap.plus.tiles.TileSource;
import com.quickmap.plus.view.ViewTransform;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import lombok.extern.slf4j.Slf4j;

/**
 * World Map Plus tile loader and renderer hosted inside this map's panel. Every picture is drawn from the game's own
 * files as it comes into view, so it always shows the game as it is now.
 */
@Slf4j
final class PlusTerrain implements TileSource {
    /** A quarter of this many pixels per tile. */
    private static final int ZOOM = 2;

    private final LocalScene scene;
    private final MapCatalog maps;
    private final com.quickmap.plus.tiles.TileCache cache;
    private final MapRenderer renderer;
    private final WholeMap whole;
    private final Timer settled;
    private final Timer refresh;
    /** Asks again for squares that the game itself was still downloading. */
    private final Timer again;
    /** A closed map lets go of its pictures, about 40 MB. Reopening within a minute stays instant. */
    final Timer unused;
    /** Squares with nothing on them, by floor. */
    private final Set<Integer> blank = ConcurrentHashMap.newKeySet();
    private final Set<Integer> waiting = ConcurrentHashMap.newKeySet();
    private int lastX, lastY, lastMap = -1, lastLevel, lastPlane, lastWidth, lastHeight;
    private int seenMap = -1, seenLeft, seenRight, seenBottom, seenTop;
    private volatile boolean closed;

    PlusTerrain(LocalScene scene, Executor executor, Runnable repaint) {
        this.scene = scene;
        maps = scene.index.charts;
        cache = new com.quickmap.plus.tiles.TileCache(this, executor, 32L << 20);
        renderer = new MapRenderer(cache);
        whole = new WholeMap(maps.byId(BaseMap.SURFACE), this, executor, repaint);
        // The upstream renderer normally gets a client frame continuously.
        // Swing only needs a refresh while waiting and one idle prefetch trigger.
        refresh = new Timer(16, e -> { if (!closed) repaint.run(); });
        refresh.setRepeats(false);
        settled = new Timer(180, e -> { if (!closed) repaint.run(); });
        settled.setRepeats(false);
        again = new Timer(1200, e -> {
            for (int square : waiting) {
                int id = square >> 16, x = square >> 8 & 255, y = square & 255;
                cache.retry(id, x, y);
                if (id % FLOOR_STRIDE == BaseMap.SURFACE) whole.again(x, y);
            }
            waiting.clear();
            if (!closed) repaint.run();
        });
        again.setRepeats(false);
        unused = new Timer(60_000, e -> {
            cache.clear();
            whole.release();
            TileCache.execute(executor, scene::release);
        });
        unused.setRepeats(false);
    }

    /** The game's own small picture of the surface, to show until the squares are drawn. */
    BufferedImage small() {
        return scene.small(BaseMap.SURFACE);
    }

    /** Every file is here: the picture of the whole map can be made before anyone asks for it. */
    void gathered() {
        whole.prepare();
    }

    long heldBytes() {
        return cache.heldBytes();
    }

    private static int square(int id, int x, int y) {
        return id << 16 | x << 8 | y;
    }

    @Override public boolean exists(int id, int x, int y) {
        if (((x | y) & ~255) != 0) return false;
        return scene.index.squares().contains(square(id % FLOOR_STRIDE, x, y)) && !blank.contains(square(id, x, y));
    }

    boolean ready(int x, int y) {
        return scene.ready(square(BaseMap.SURFACE, x, y));
    }

    @Override public BufferedImage load(int id, int x, int y) {
        if (closed) return null;
        int floor = id / FLOOR_STRIDE;
        try {
            var result = scene.render(new TileCache.Key(id % FLOOR_STRIDE, ZOOM, floor, x, y), Color.BLACK);
            boolean empty = result.image == null || floor > 0 && clear(result.image);
            if (result.complete) {
                if (empty) blank.add(square(id, x, y));
            } else {
                later(id, x, y);
            }
            return empty ? null : result.image;
        } catch (InterruptedException stopped) {
            return null;
        } catch (TimeoutException slow) {
            // The game has nothing to draw with yet.
            later(id, x, y);
            return null;
        } catch (Exception failure) {
            log.warn("Cannot draw map square {} / {} / {}", id, x, y, failure);
            return null;
        }
    }

    private void later(int id, int x, int y) {
        waiting.add(square(id, x, y));
        SwingUtilities.invokeLater(() -> { if (!closed && !again.isRunning()) again.start(); });
    }

    private static boolean clear(BufferedImage image) {
        int[] pixels = (int[]) image.getRaster().getDataElements(0, 0, image.getWidth(), image.getHeight(), null);
        for (int pixel : pixels) if (pixel >>> 24 != 0) return false;
        return true;
    }

    /** Only the surface is large enough to need one. */
    @Override public BufferedImage overview(int id) {
        return id % FLOOR_STRIDE == BaseMap.SURFACE && id / FLOOR_STRIDE <= MAX_FLOOR ? whole.floor(id / FLOOR_STRIDE) : null;
    }

    boolean handles(BaseMap map) {
        if (closed || map == null || map.id < 0) return false;
        var match = maps.byId(map.id);
        return match != null && map.name.equals(match.getName());
    }

    boolean paint(Graphics2D g, MapView view) {
        var m = maps.byId(view.map.id);
        if (m == null) return false;
        int x = (int)Math.floor(view.centerX), y = (int)Math.floor(view.centerY);
        unused.stop();
        var state = new ViewTransform(view.centerX, view.centerY, view.scale(), 0, 0, view.width(), view.height());
        whole.look(view.centerX, view.centerY);
        if (!scene.complete()) expect(m, state);
        renderer.paint(g, state, m, view.plane);
        view.drawnTiles = renderer.imagesDrawn();
        view.whole = renderer.complete() && !view.moving && view.zoom == view.targetZoom;
        if (!renderer.complete() && !refresh.isRunning()) refresh.start();
        int z = (int)Math.round(view.zoom * 1000);
        if (view.moving || x != lastX || y != lastY || lastLevel != z || view.map.id != lastMap
            || lastPlane != view.plane || view.width() != lastWidth || view.height() != lastHeight) {
            lastMap = view.map.id;
            lastX = x;
            lastY = y;
            lastLevel = z;
            lastPlane = view.plane;
            lastWidth = view.width();
            lastHeight = view.height();
            settled.restart();
        }
        return true;
    }

    /** The game's files for what is in view come before all others, those in the middle first. */
    private void expect(MapInfo map, ViewTransform view) {
        int left = Math.max(map.firstSquareX(), (int) Math.floor(view.minWorldX() / TILE_SIZE));
        int right = Math.min(map.lastSquareX(), (int) Math.floor(view.maxWorldX() / TILE_SIZE));
        int bottom = Math.max(map.firstSquareY(), (int) Math.floor(view.minWorldY() / TILE_SIZE));
        int top = Math.min(map.lastSquareY(), (int) Math.floor(view.maxWorldY() / TILE_SIZE));
        if (seenMap == map.getId() && seenLeft == left && seenRight == right && seenBottom == bottom && seenTop == top) return;
        seenMap = map.getId();
        seenLeft = left;
        seenRight = right;
        seenBottom = bottom;
        seenTop = top;
        double midX = (left + right) / 2.0, midY = (bottom + top) / 2.0;
        var squares = new ArrayList<Integer>();
        for (int x = left; x <= right; x++) for (int y = bottom; y <= top; y++) squares.add(square(map.getId(), x, y));
        squares.sort(Comparator.comparingDouble(square ->
            Math.hypot((square >> 8 & 255) - midX, (square & 255) - midY)));
        scene.expect(squares);
    }

    void hide() {
        refresh.stop();
        settled.stop();
        cache.endView();
        lastMap = seenMap = -1;
        if (!closed && !unused.isRunning()) unused.start();
    }

    void close() {
        closed = true;
        whole.close();
        hide();
        again.stop();
        unused.stop();
        cache.clear();
    }
}
