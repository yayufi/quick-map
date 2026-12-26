package com.quickmap;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.Objects;

/** Where a floating map belongs on the game canvas. */
final class MapLayout {
    private static final Rectangle FIXED_VIEW = new Rectangle(4, 4, 512, 334);

    final Dimension canvas;
    final Rectangle area;
    /** Only Resizable modes keep a position that the player picked. */
    final boolean movable;

    private MapLayout(Dimension canvas, Rectangle area, boolean movable) {
        this.canvas = canvas;
        this.area = area;
        this.movable = movable;
    }

    /** Fixed Mode covers just the 3D view. */
    static MapLayout fixed(int width, int height, Rectangle view) {
        return new MapLayout(new Dimension(width, height), usable(width, height, view) ? view : FIXED_VIEW, false);
    }

    /**
     * The game's own space for floating windows, above the chat and beside the minimap and inventory.
     * A missing or stale widget during a layout switch still leaves those clear.
     */
    static MapLayout resizable(int width, int height, Rectangle floater) {
        Rectangle area = usable(width, height, floater) ? floater
            : new Rectangle(Math.max(1, width - 215), Math.max(1, height - 165));
        return new MapLayout(new Dimension(width, height), area, true);
    }

    private static boolean usable(int width, int height, Rectangle area) {
        Rectangle canvas = new Rectangle(width, height);
        return area != null && !area.isEmpty() && canvas.contains(area) && !canvas.equals(area);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof MapLayout)) return false;
        MapLayout that = (MapLayout) other;
        return movable == that.movable && canvas.equals(that.canvas) && area.equals(that.area);
    }

    @Override public int hashCode() {
        return Objects.hash(canvas, area);
    }
}
