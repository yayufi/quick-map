package com.quickmap;

import com.quickmap.plus.map.MapInfo;
import com.quickmap.plus.render.MapRenderer;
import com.quickmap.plus.tiles.TileSource;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The whole surface in one small picture for each floor, for far out. It is made square by square, beginning with what
 * is being looked at, and shows what it has so far. A finished one is kept small in memory while the map is closed.
 */
final class WholeMap {
    /** Pixels for each square, an eighth of the detailed pictures. */
    static final int SIDE = 32;
    private static final int LEVEL = 3, BATCH = 4;

    private final MapInfo map;
    private final PlusTerrain squares;
    private final Executor worker;
    private final Runnable repaint;
    private final int columns, rows;
    private final Floor[] floors = new Floor[TileSource.MAX_FLOOR + 1];
    private volatile double focusX, focusY;
    private volatile boolean closed;
    /** The map is closed: only the small copies are needed. */
    private boolean released;

    private static final class Floor {
        BufferedImage picture;
        /** Squares still to draw, as x << 8 | y. */
        final Set<Integer> left = new LinkedHashSet<>();
        byte[] kept;
        boolean running;
    }

    WholeMap(MapInfo map, PlusTerrain squares, Executor worker, Runnable repaint) {
        this.map = map;
        this.squares = squares;
        this.worker = worker;
        this.repaint = repaint;
        columns = map == null ? 0 : map.lastSquareX() - map.firstSquareX() + 1;
        rows = map == null ? 0 : map.lastSquareY() - map.firstSquareY() + 1;
        focusX = map == null ? 0 : map.getCenterX();
        focusY = map == null ? 0 : map.getCenterY();
        for (int i = 0; i < floors.length; i++) floors[i] = new Floor();
    }

    void look(double x, double y) {
        focusX = x;
        focusY = y;
    }

    void prepare() {
        if (floor(0) != null) release();
    }

    /** What there is of a floor so far. The rest follows by itself. */
    synchronized BufferedImage floor(int number) {
        if (map == null || closed) return null;
        released = false;
        var floor = floors[number];
        if (floor.picture == null) {
            floor.picture = new BufferedImage(columns * SIDE, rows * SIDE, BufferedImage.TYPE_INT_RGB);
            if (floor.kept != null) {
                unpack(floor);
            } else {
                int[] empty = new int[columns * SIDE * SIDE];
                Arrays.fill(empty, MapRenderer.BACKGROUND.getRGB());
                for (int row = 0; row < rows; row++) {
                    floor.picture.getRaster().setDataElements(0, row * SIDE, columns * SIDE, SIDE, empty);
                }
                for (int x = map.firstSquareX(); x <= map.lastSquareX(); x++) {
                    for (int y = map.firstSquareY(); y <= map.lastSquareY(); y++) {
                        if (map.contains(x * 64, y * 64)) floor.left.add(x << 8 | y);
                    }
                }
                rough(floor, number);
            }
        }
        go(number);
        return floor.picture;
    }

    /** Drawing every square takes a few seconds after starting. Until then, the game's own small picture is there. */
    private void rough(Floor floor, int number) {
        var small = squares.small();
        if (small == null) return;
        int side = small.getWidth() / columns;
        var g = floor.picture.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        for (int square : floor.left) {
            int column = (square >> 8) - map.firstSquareX(), row = map.lastSquareY() - (square & 255);
            g.drawImage(small, column * SIDE, row * SIDE, (column + 1) * SIDE, (row + 1) * SIDE,
                column * side, row * side, (column + 1) * side, (row + 1) * side, null);
            if (number > 0) {
                g.setColor(MapRenderer.WASH);
                g.fillRect(column * SIDE, row * SIDE, SIDE, SIDE);
            }
        }
        g.dispose();
    }

    /** The game did not have everything of a square when it was drawn. */
    synchronized void again(int x, int y) {
        for (var floor : floors) {
            if (floor.picture == null && floor.kept == null) continue;
            if (floor.picture == null) {
                // Without the small copy, the picture is made anew when it is next needed.
                floor.kept = null;
            } else {
                floor.left.add(x << 8 | y);
                floor.kept = null;
            }
        }
    }

    private void go(int number) {
        var floor = floors[number];
        if (floor.running || floor.left.isEmpty() || closed) return;
        floor.running = TileCache.execute(worker, () -> some(number));
    }

    /** A few squares at a time, so that the detailed pictures in view come first. */
    private void some(int number) {
        var floor = floors[number];
        List<Integer> next;
        synchronized (this) {
            next = new ArrayList<>(floor.left);
        }
        double x = focusX / 64 - .5, y = focusY / 64 - .5;
        next.sort(Comparator.comparingDouble(square -> Math.hypot((square >> 8) - x, (square & 255) - y)));
        int done = 0;
        for (int square : next) {
            if (closed || done == BATCH) break;
            if (!squares.ready(square >> 8, square & 255)) continue;
            draw(floor, number, square >> 8, square & 255);
            done++;
        }
        synchronized (this) {
            floor.running = false;
            if (floor.left.isEmpty()) pack(floor);
            // With nothing ready, the next repaint of the map tries again.
            else if (done > 0) go(number);
        }
        if (done > 0 && !closed) repaint.run();
    }

    private void draw(Floor floor, int number, int x, int y) {
        var square = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        var g = square.createGraphics();
        try {
            for (int level : number == 0 ? new int[]{0} : new int[]{0, number}) {
                if (level > 0) {
                    g.setColor(MapRenderer.WASH);
                    g.fillRect(0, 0, SIDE, SIDE);
                }
                int id = TileSource.tileMapId(BaseMap.SURFACE, level);
                var image = squares.exists(id, x, y) ? squares.load(id, x, y) : null;
                if (image != null) {
                    g.drawImage(com.quickmap.plus.tiles.TileCache.shrink(image, LEVEL), 0, 0, null);
                }
            }
        } finally {
            g.dispose();
        }
        int[] pixels = (int[]) square.getRaster().getDataElements(0, 0, SIDE, SIDE, null);
        synchronized (this) {
            if (floor.left.remove(x << 8 | y) && floor.picture != null) {
                floor.picture.getRaster().setDataElements((x - map.firstSquareX()) * SIDE,
                    (map.lastSquareY() - y) * SIDE, SIDE, SIDE, pixels);
            }
        }
    }

    private void pack(Floor floor) {
        if (floor.kept != null || floor.picture == null) return;
        int[] pixels = (int[]) floor.picture.getRaster().getDataElements(0, 0, columns * SIDE, rows * SIDE, null);
        // Colour by colour, each as the step from the pixel before: far smaller.
        byte[] bytes = new byte[pixels.length * 3];
        for (int i = 0, before = 0; i < pixels.length; before = pixels[i++]) {
            for (int part = 0; part < 3; part++) {
                bytes[part * pixels.length + i] = (byte) ((pixels[i] >> part * 8) - (before >> part * 8));
            }
        }
        var deflater = new Deflater(Deflater.BEST_SPEED);
        deflater.setInput(bytes);
        deflater.finish();
        byte[] out = new byte[bytes.length + 1024];
        int length = 0;
        while (!deflater.finished()) length += deflater.deflate(out, length, out.length - length);
        deflater.end();
        floor.kept = Arrays.copyOf(out, length);
        if (released) floor.picture = null;
    }

    private void unpack(Floor floor) {
        int[] pixels = new int[columns * rows * SIDE * SIDE];
        byte[] bytes = new byte[pixels.length * 3];
        var inflater = new Inflater();
        try {
            inflater.setInput(floor.kept);
            for (int at = 0, n; at < bytes.length && (n = inflater.inflate(bytes, at, bytes.length - at)) > 0; ) at += n;
        } catch (DataFormatException impossible) {
            throw new IllegalStateException(impossible);
        } finally {
            inflater.end();
        }
        for (int part = 0; part < 3; part++) {
            int value = 0;
            for (int i = 0; i < pixels.length; i++) {
                value = value + bytes[part * pixels.length + i] & 255;
                pixels[i] |= value << part * 8;
            }
        }
        floor.picture.getRaster().setDataElements(0, 0, columns * SIDE, rows * SIDE, pixels);
    }

    /** Nobody is looking. Finished pictures stay small, and an unfinished one follows when it is done. */
    synchronized void release() {
        released = true;
        for (var floor : floors) if (floor.left.isEmpty()) floor.picture = null;
    }

    void close() {
        closed = true;
    }
}
