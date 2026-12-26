package com.quickmap;

import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import net.runelite.api.Point;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import org.junit.Test;
import static org.junit.Assert.*;

/** Markers and messages use the true bounds of the terrain beside the controls. */
public class MapPointerTest {
    private static void onMap(int width, int height, Consumer<MapScreen> check) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = new MapScreen(null, new QuickMapConfig() {});
            new BigWindow(null, screen);
            try {
                MapView view = screen.view;
                screen.opened();
                screen.setRouteClear(() -> fail("Route changed while viewing a marker"));
                screen.setSize(width, height);
                screen.doLayout();
                assertTrue(screen.bar.clearRoute.isVisible());
                assertFalse(view.getBounds().intersects(screen.bar.getBounds()));
                view.map = new BaseMap(BaseMap.SURFACE, "Test", 2900, 2900, 3600, 3600, 3200, 3200, BaseMap.SURFACE);
                view.maps = new BaseMaps(List.of(view.map));
                view.setFollowing(false);
                view.centerX = view.centerY = 3200.5;
                view.zoom = 1;
                check.accept(screen);
            } finally {
                screen.stop();
            }
        });
    }

    private static void assertClear(MapScreen screen, Rectangle2D box) {
        // A bearing projected exactly onto the frame can differ by a fraction of a pixel.
        double epsilon = 1e-8;
        assertTrue(box.toString(), new Rectangle2D.Double(-epsilon, -epsilon,
            screen.view.getWidth() + 2 * epsilon, screen.view.getHeight() + 2 * epsilon).contains(box));
    }

    @Test public void edgeTargetsKeepTheirSizeAndInteriorPointsDoNotMove() throws Exception {
        onMap(828, 348, screen -> {
            for (int x : new int[]{-600, 55, 250, 450, 1200}) {
                for (int y : new int[]{-500, 20, 200, 320, 1000}) {
                    var spot = screen.view.edge(x, y, 27, 27);
                    assertClear(screen, new Rectangle2D.Double(spot.getX() - 27, spot.getY() - 27, 54, 54));
                }
            }
            assertEquals(0, screen.view.edge(440, 210, 27, 27).distance(440, 210), 0);
            var bottomRight = screen.view.edge(10000, 10000, 18, 31);
            assertClear(screen, new Rectangle2D.Double(bottomRight.getX() - 18, bottomRight.getY() - 31, 36, 62));
        });
    }

    private static void assertVisible(MapScreen screen, Consumer<Graphics2D> paint) {
        // Leave a transparent gutter around the terrain so accidental clipping fails the test.
        int pad = 32, w = screen.view.getWidth(), h = screen.view.getHeight();
        Rectangle terrain = new Rectangle(pad, pad, w, h);
        BufferedImage image = new BufferedImage(w + 2 * pad, h + 2 * pad, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.translate(pad, pad);
            paint.accept(g);
        } finally {
            g.dispose();
        }
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == 0) continue;
                assertTrue(terrain.contains(x, y));
                count++;
            }
        }
        assertTrue(count > 100);
    }

    @Test public void playerAndOffscreenPointerAreBothVisible() throws Exception {
        onMap(828, 348, screen -> {
            screen.view.setPlayer(new WorldPoint(3300, 3250, 0));
            assertVisible(screen, screen.view::paintPlayer);
            screen.view.setPlayer(new WorldPoint(3500, 3000, 0));
            assertVisible(screen, screen.view::paintPlayer);
        });
    }

    @Test public void wideToastIsClippedToTheNarrowTerrain() throws Exception {
        onMap(306, 182, screen -> {
            screen.view.showToast("Waiting for your location before calculating your route across the map.");
            assertVisible(screen, screen.view::paintToast);
        });
    }
}
