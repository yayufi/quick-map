package com.quickmap;

import java.awt.Dimension;
import java.awt.Rectangle;
import static java.lang.Math.round;

/** Convert between RuneLite game coordinates and the Swing map window's AWT desktop coordinates. */
final class MapPlacement {
    static final int MIN_WIDTH = 320, MIN_HEIGHT = 200;

    private MapPlacement() {}

    /** Round both endpoints with the same transform, including fractional scaling and negative monitor origins. */
    static Rectangle physical(Rectangle game, Dimension logical, Rectangle view) {
        if (game == null || game.isEmpty() || logical == null || logical.width < 1 || logical.height < 1
            || view == null || view.isEmpty() || !new Rectangle(logical).contains(game)) {
            return null;
        }
        double sx = (double) view.width / logical.width;
        double sy = (double) view.height / logical.height;
        int x = (int) round(game.x * sx);
        int y = (int) round(game.y * sy);
        int w = (int) round(game.getMaxX() * sx) - x;
        int h = (int) round(game.getMaxY() * sy) - y;
        return w <= 0 || h <= 0 ? null : new Rectangle(view.x + x, view.y + y, w, h);
    }
}
