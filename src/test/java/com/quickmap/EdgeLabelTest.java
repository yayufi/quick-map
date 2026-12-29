package com.quickmap;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

/** What is drawn beside the view's edges stays whole. */
public class EdgeLabelTest {
    private static final int W = 500, H = 300;

    /** The bounds of what {@code paint} draws, on a canvas with room round the view. */
    private static Rectangle drawn(java.util.function.Consumer<Graphics2D> paint) {
        var image = new BufferedImage(W + 200, H + 200, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        g.translate(100, 100);
        paint.accept(g);
        g.dispose();
        Rectangle bounds = null;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) >>> 24 == 0) continue;
                if (bounds == null) bounds = new Rectangle(x - 100, y - 100, 1, 1);
                else bounds.add(new Rectangle(x - 100, y - 100, 1, 1));
            }
        }
        return bounds;
    }

    @Test public void yourMarkerIsWholeWhereverYouAre() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(mock(TileCache.class), new QuickMapConfig() { });
            try {
                screen.setSize(W, H + MapBar.HEIGHT);
                screen.doLayout();
                var view = screen.view;
                view.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface", 0, 0, 6400, 6400, 3200, 3200, 0))));
                view.setPlayer(new WorldPoint(3200, 3200, 1));
                view.setFollowing(false);
                view.jumpOrAnimate(true, 3200.5, 3200.5, 2);
                for (int floor = 0; floor < 2; floor++) {
                    view.plane = floor;
                    for (int x = -20; x <= W + 20; x += 6) {
                        for (int y = -20; y <= H + 20; y += 5) {
                            if (x > 80 && x < W - 80 && y > 60 && y < H - 60) continue;
                            view.centerX = 3200.5 + (W / 2.0 - x) / view.scale();
                            view.centerY = 3200.5 - (H / 2.0 - y) / view.scale();
                            var bounds = drawn(view::paintPlayer);
                            assertTrue(x + " " + y + " " + bounds, new Rectangle(W, H).contains(bounds));
                        }
                    }
                }
            } finally {
                screen.stop();
            }
        });
    }

    @Test public void aNameFlipsAboveAnIconAtTheBottom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(mock(TileCache.class), new QuickMapConfig() { });
            try {
                screen.setSize(W, H + MapBar.HEIGHT);
                screen.doLayout();
                for (var lines : List.of(List.of("Bank"), List.of("Bank", "Click to open the wiki"))) {
                    for (int middle = 40; middle < H; middle++) {
                        int y = middle;
                        var bounds = drawn(g -> screen.view.paintLabel(g, lines, new int[0],
                            Color.WHITE, false, 250, y + 16, y, false));
                        assertTrue(y + " " + bounds, bounds.y >= 0 && bounds.getMaxY() <= H + 1);
                    }
                }
            } finally {
                screen.stop();
            }
        });
    }

    @Test public void aNameGoesAboveItsIconWhereAButtonIsBelowIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(mock(TileCache.class), new QuickMapConfig() { });
            try {
                screen.setSize(W, H + MapBar.HEIGHT);
                screen.doLayout();
                screen.setRouteClear(() -> { });
                screen.doLayout();
                var buttons = screen.view.covers.get();
                int flipped = 0;
                for (int middle = 60; middle < H; middle++) {
                    int y = middle;
                    var bounds = drawn(g -> screen.view.paintLabel(g, List.of("Bank: Lumbridge Castle"), new int[0],
                        Color.WHITE, false,
                        W - 58, y + 16, y, false));
                    if (buttons.stream().anyMatch(button -> button.contains(W - 58, y))) continue;
                    for (var button : buttons) assertFalse(y + " " + bounds + button, bounds.intersects(button));
                    if (bounds.y < y && y + 40 < H) flipped++;
                }
                assertTrue(flipped > 0);
            } finally {
                screen.stop();
            }
        });
    }
}
