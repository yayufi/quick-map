package com.quickmap;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.BiConsumer;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

import static java.awt.event.MouseEvent.*;
import static org.junit.Assert.*;

public class RouteArrowTest {
    private static final WorldPoint HERE = new WorldPoint(3200, 3200, 0);
    private static final WorldPoint EAST = new WorldPoint(3400, 3200, 0);

    private static void onMap(BiConsumer<MapView, RoutePreview> run) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(null, new QuickMapConfig() {});
            try {
                var view = screen.view;
                view.setSize(600, 350);
                view.setMaps(new BaseMaps(List.of(
                    new BaseMap(0, "Surface", 2700, 2700, 3800, 3800, 3200, 3200, 0),
                    new BaseMap(900, "Cave", 3400, 8900, 3600, 9200, 3500, 9000, 900))));
                view.setPlayer(HERE);
                view.jumpToPlayer();
                view.router = point -> fail("Unexpected new route");
                view.routeClear = () -> fail("Unexpected clear");
                run.accept(view, new RoutePreview());
            } finally {
                screen.stop();
            }
        });
    }

    private static BufferedImage paint(MapView view, RoutePreview preview) {
        var image = new BufferedImage(view.width(), view.height(), BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            preview.paint(g, view);
            preview.paintAbove(g, view);
            view.paintPlayer(g);
            view.paintPins(g);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static Point destination(MapView view, RoutePreview preview, WorldPoint goal) {
        preview.set(goal, new ShortestPathBridge.Line(List.of(HERE, goal), 0, true));
        var frame = paint(view, preview);
        var arrow = view.routeArrow;
        assertNotNull(arrow);
        assertEquals(goal, arrow.location);
        var bounds = arrow.shape.getBounds();
        Point middle = new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
        assertSame(arrow, view.control(middle));
        int red = 0;
        for (int x = Math.max(0, bounds.x); x < Math.min(frame.getWidth(), bounds.getMaxX()); x++) {
            for (int y = Math.max(0, bounds.y); y < Math.min(frame.getHeight(), bounds.getMaxY()); y++) {
                if (frame.getRGB(x, y) == 0xffe53c31) red++;
            }
        }
        assertTrue("Missing red destination", red > 20);
        return middle;
    }

    private static void left(MapView view, int event, Point p) {
        view.dispatchEvent(new MouseEvent(view, event, 100, event == MOUSE_PRESSED ? BUTTON1_DOWN_MASK : 0,
            p.x, p.y, 1, false, BUTTON1));
    }

    /** Icons come from an overlay that is added after the route. */
    @Test public void iconsNeverCoverTheRouteArrowTheFlagOrYou() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var v = new MapView(null, new QuickMapConfig() {}) {
                @Override void paintTiles(Graphics2D g) { }
            };
            v.setSize(600, 350);
            v.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface", 2700, 2700, 3800, 3800, 3200, 3200, 0))));
            v.setPlayer(HERE);
            v.jumpToPlayer();
            var route = new RoutePreview();
            v.addOverlay(route);
            for (var goal : new WorldPoint[]{HERE.dy(-200), HERE.dx(25)}) {
                route.set(goal, new ShortestPathBridge.Line(List.of(HERE, goal), 0, true));
                var alone = whole(v);
                MapView.Overlay icons = (g, view) -> {
                    g.setColor(java.awt.Color.CYAN);
                    g.fillRect(0, 0, view.width(), view.height());
                };
                v.addOverlay(icons);
                var covered = whole(v);
                v.overlays.remove(icons);
                int red = 0, yellow = 0;
                for (int x = 0; x < alone.getWidth(); x++) {
                    for (int y = 0; y < alone.getHeight(); y++) {
                        int color = alone.getRGB(x, y);
                        if (color != 0xffe53c31 && color != 0xffdb352b && color != PlayerMarker.YELLOW.getRGB()) continue;
                        assertEquals(color, covered.getRGB(x, y));
                        if (color == PlayerMarker.YELLOW.getRGB()) yellow++;
                        else red++;
                    }
                }
                assertTrue("red " + red + ", yellow " + yellow, red > 20 && yellow > 20);
            }
            v.stop();
        });
    }

    private static BufferedImage whole(MapView view) {
        var image = new BufferedImage(view.width(), view.height(), BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        view.paintComponent(g);
        g.dispose();
        return image;
    }

    @Test public void offscreenArrowFollowsTheDestinationAndFocusRestoresTheFlag() throws Exception {
        onMap((v, route) -> {
            assertTrue(destination(v, route, HERE.dy(200)).y < 70);
            assertTrue(destination(v, route, HERE.dy(-200)).y > 280);
            assertTrue(destination(v, route, HERE.dx(-200)).x < 70);
            var point = destination(v, route, EAST);
            assertTrue(point.x > 530);
            left(v, MOUSE_PRESSED, point);
            left(v, MOUSE_RELEASED, point);
            assertFalse(v.following);
            assertEquals(3400.5, v.centerX, 0);
            assertEquals(3200.5, v.centerY, 0);
            var image = paint(v, route);
            assertNull(v.routeArrow);
            assertEquals(0xffe53c31, image.getRGB(300, 155));
        });
    }

    @Test public void differentFloorOrChartOffersAFlagThatOpensTheActualDestination() throws Exception {
        for (var goal : List.of(new WorldPoint(3205, 3208, 1), new WorldPoint(3501, 9003, 0))) {
            onMap((v, route) -> {
                var point = destination(v, route, goal);
                assertTrue(point.y > 280);
                left(v, MOUSE_PRESSED, point);
                left(v, MOUSE_RELEASED, point);
                assertSame(v.mapOf(goal), v.map);
                assertEquals(goal.getPlane(), v.plane);
                assertEquals(goal.getX() + .5, v.centerX, 0);
                assertEquals(goal.getY() + .5, v.centerY, 0);
                paint(v, route);
                assertNull(v.routeArrow);
            });
        }
    }

    @Test public void playerAndRouteRemainIndependentlyClickableOnTheSameEdge() throws Exception {
        onMap((v, route) -> {
            v.setFollowing(false);
            v.jumpOrAnimate(true, 2950.5, 3200.5, 3);
            destination(v, route, EAST);
            assertNotNull(v.playerArrow);
            assertFalse(v.playerArrow.shape.getBounds().intersects(v.routeArrow.shape.getBounds()));
            assertSame(v.playerArrow, v.control(new Point((int) v.playerArrow.shape.getCenterX(),
                (int) v.playerArrow.shape.getCenterY())));
        });
    }

    @Test public void releasingAfterClearCannotFocusAnOldDestination() throws Exception {
        onMap((v, route) -> {
            var point = destination(v, route, EAST);
            left(v, MOUSE_PRESSED, point);
            route.set(null, ShortestPathBridge.Line.EMPTY);
            paint(v, route);
            left(v, MOUSE_RELEASED, point);
            assertNull(v.routeArrow);
            assertNull(v.control(point));
            assertTrue(v.following);
            assertEquals(3200.5, v.centerX, 0);
        });
    }
}
