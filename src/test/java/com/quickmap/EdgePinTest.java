package com.quickmap;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.Test;
import static java.awt.event.MouseEvent.*;
import static org.junit.Assert.*;

public class EdgePinTest {
    private static void onMap(Consumer<MapScreen> exercise) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = new MapScreen(null, new QuickMapConfig() {
                @Override public int defaultZoom() { return 5; }
            });
            try {
                var v = screen.view;
                size(screen, 600, 320);
                v.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface",
                    2500, 2500, 3900, 3900, 3200, 3200, 0))));
                v.setFollowing(false);
                v.jumpOrAnimate(true, 3200.5, 3200.5, 3);
                exercise.accept(screen);
            } finally { screen.stop(); }
        });
    }

    /** The map itself gets this size, with the bar below it. */
    private static void size(MapScreen screen, int w, int h) {
        screen.setSize(w, h + MapBar.HEIGHT);
        screen.doLayout();
        assertEquals(w, screen.view.getWidth());
        assertEquals(h, screen.view.getHeight());
    }

    private static void render(MapView v) {
        Graphics2D g = new BufferedImage(v.width(), v.height(), BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            v.paintPlayer(g);
            v.paintPins(g);
        } finally { g.dispose(); }
    }

    private static void mouse(MapView v, int event, Point p, int button, int flags) {
        v.dispatchEvent(new MouseEvent(v, event, 23, flags, p.x, p.y, 1, false, button));
    }

    private static void left(MapView v, Point p, int flags) {
        mouse(v, MOUSE_PRESSED, p, BUTTON1, flags | BUTTON1_DOWN_MASK);
        mouse(v, MOUSE_RELEASED, p, BUTTON1, flags);
    }

    private static void wheel(MapView v, int x, int y, double turns) {
        v.dispatchEvent(new MouseWheelEvent(v, MOUSE_WHEEL, 23, 0, x, y, x, y,
            0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, (int) turns, turns));
    }

    private static void finishZoom(MapView v, double expected) {
        assertEquals(expected, v.targetZoom, 0);
        double x = v.centerX, y = v.centerY;
        for (int i = 0; v.animator.isRunning() && i < 60; i++) {
            v.lastStep = 0; // Advance a full animation period without relying on the wall clock.
            v.step();
            assertEquals(x, v.centerX, 0);
            assertEquals(y, v.centerY, 0);
        }
        assertFalse(v.animator.isRunning());
        assertEquals(expected, v.zoom, 0);
    }

    @Test public void offCenterWheelInBothDirectionsKeepsThePlayerOrThePannedLocationCentered() throws Exception {
        onMap(s -> {
            var v = s.view;
            v.setPlayer(new WorldPoint(3200, 3200, 0));
            for (int[] size : new int[][]{{600, 320}, {281, 481}, {1101, 701}}) {
                v.setSize(size[0], size[1]);
                v.jumpToPlayer();
                wheel(v, size[0] - 12, 15, 2);
                finishZoom(v, 1);
                wheel(v, 8, size[1] - 12, -2);
                finishZoom(v, 2);
                assertTrue(v.following);
                assertEquals(3200.5, v.centerX, 0);
                assertEquals(3200.5, v.centerY, 0);

                v.panBy(43, -18);
                v.finishPan();
                wheel(v, 5, 7, -.25);
                finishZoom(v, 2.125);
                wheel(v, size[0] - 7, 15, .25);
                finishZoom(v, 2);
                assertFalse(v.following);
            }
        });
    }

    @Test public void wheelPreservesAnInFlightFollowDestinationAndIgnoresMapNotices() throws Exception {
        onMap(s -> {
            var v = s.view;
            v.setPlayer(new WorldPoint(3200, 3200, 0));
            v.jumpToPlayer();
            // Emulate an active follow animation in a headless view.
            v.targetX += 1;
            v.targetY -= 2;
            wheel(v, 530, 45, 1);
            v.step();
            assertEquals(3201.5, v.targetX, 0);
            assertEquals(3198.5, v.targetY, 0);
            assertTrue(v.following);
            v.setPlayer(MapNoticeTest.RAID, MapNoticeTest.CHAMBERS);
            double before = v.targetZoom;
            wheel(v, 5, 7, -1);
            assertEquals(before, v.targetZoom, 0);
            v.resetLocation();
            wheel(v, 40, 260, 1);
            assertEquals(before, v.targetZoom, 0);
        });
    }

    @Test public void centerButtonOverTheMapRestoresTrackingSearchAndFloor() throws Exception {
        onMap(s -> {
            var v = s.view;
            var centre = s.bar.centre;
            s.setRouteClear(() -> fail("Center Map must preserve the route"));
            v.router = point -> fail("Center Map must not route to the terrain below it");
            for (int[] size : new int[][]{{600, 320}, {306, 480}}) {
                for (int flags : new int[]{0, SHIFT_DOWN_MASK}) {
                    size(s, size[0], size[1]);
                    v.setPlayer(new WorldPoint(3200, 3200, 1));
                    v.jumpToPlayer();
                    assertFalse(centre.isVisible());
                    v.choosePlane(0);
                    v.panBy(700, 0);
                    v.finishPan();
                    s.search.setText("Lumbridge");
                    s.doLayout();
                    assertTrue(centre.isVisible());
                    var bounds = centre.getBounds();
                    if (size[0] == 600) assertEquals(300, bounds.getCenterX(), 1);
                    assertTrue(v.getBounds().contains(bounds.union(s.bar.clearRoute.getBounds())));
                    assertFalse(bounds.intersects(s.bar.clearRoute.getBounds()));
                    assertEquals(size[1] - 8, bounds.getMaxY(), 0);
                    assertSame(centre, SwingUtilities.getDeepestComponentAt(s, (int) bounds.getCenterX(), (int) bounds.getCenterY()));
                    for (int id : new int[]{MOUSE_PRESSED, MOUSE_RELEASED}) {
                        centre.dispatchEvent(new MouseEvent(centre, id, 23, flags | (id == MOUSE_PRESSED ? BUTTON1_DOWN_MASK : 0),
                            20, 20, 1, false, BUTTON1));
                    }
                    assertTrue(v.following);
                    assertEquals(3200.5, v.centerX, 0);
                    assertEquals(3200.5, v.centerY, 0);
                    assertEquals(1, v.plane);
                    assertEquals(v.playerZoom(), v.zoom, 0);
                    assertEquals("", s.search.getText());
                    assertTrue(s.bar.clearRoute.isVisible());
                    assertFalse(centre.isVisible());
                }
            }
        });
    }

    @Test public void resizingKeepsCenterAvailableEvenIfPlayerComesIntoView() throws Exception {
        onMap(s -> {
            var v = s.view;
            assertFalse("No player yet", s.bar.centre.isVisible());
            v.setPlayer(new WorldPoint(3200, 3200, 0));
            v.jumpToPlayer();
            size(s, 306, 320);
            v.panBy(175, 0);
            v.finishPan();
            render(v);
            assertNotNull(v.playerArrow);
            assertTrue(s.bar.centre.isVisible());
            size(s, 540, 320);
            render(v);
            assertNull(v.playerArrow);
            assertTrue(s.bar.centre.isVisible());
            assertEquals(270, s.bar.centre.getBounds().getCenterX(), .5);
        });
    }

    @Test public void smallPanNearbySearchAndFloorChangeOfferTheSameCenterButton() throws Exception {
        onMap(s -> {
            var v = s.view;
            var centre = s.bar.centre;
            var player = new WorldPoint(3200, 3200, 1);
            v.setPlayer(player);
            v.jumpToPlayer();
            for (Runnable leave : new Runnable[]{() -> v.panBy(5, -4), () -> v.focus(player.dx(1)), () -> v.choosePlane(2)}) {
                assertFalse(centre.isVisible());
                leave.run();
                render(v);
                assertNull(v.playerArrow);
                s.bar.sync();
                assertTrue(centre.isVisible());
                centre.doClick(0);
                assertTrue(v.following);
                assertEquals(1, v.plane);
            }
            assertFalse(centre.isVisible());
        });
    }

    @Test public void centerButtonStaysAboveSouthPointersEvenInShortPanels() throws Exception {
        onMap(s -> {
            var v = s.view;
            for (int[] size : new int[][]{{600, 320}, {306, 170}, {320, 140}}) {
                v.setPlayer(new WorldPoint(3200, 2800, 0));
                size(s, size[0], size[1]);
                render(v);
                assertNotNull(v.playerArrow);
                s.bar.sync();
                s.doLayout();
                var button = s.bar.centre.getBounds();
                assertTrue(v.getBounds().contains(button));
                assertTrue(v.playerArrow.shape.intersects(button));
                assertSame(s.bar.centre, SwingUtilities.getDeepestComponentAt(s, (int) button.getCenterX(), (int) button.getCenterY()));
            }
        });
    }

    @Test public void arrowAndLabelRestoreThePlayerFloorAtTheSameZoomInEveryDirection() throws Exception {
        onMap(s -> {
            var v = s.view;
            s.setRouteClear(() -> fail("Recentering must preserve the route"));
            for (int[] size : new int[][]{{600, 320}, {280, 480}}) {
                size(s, Math.max(306, size[0]), size[1]);
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) {
                    if (dx == 0 && dy == 0) continue;
                    var who = new WorldPoint(3200 + dx * 350, 3200 + dy * 350, 1);
                    for (boolean label : new boolean[]{false, true}) {
                        v.setFollowing(false);
                        v.setPlayer(who);
                        v.choosePlane(0);
                        v.jumpOrAnimate(true, 3200.5, 3200.5, 3);
                        s.search.setText("Karamja");
                        render(v);
                        assertNotNull(v.playerArrow);
                        // The label is behind the arrow, on the side of the map's middle.
                        var hit = v.playerArrow.shape;
                        int side = label ? -8 : 8;
                        Point at = new Point((int) hit.getCenterX() + side * dx, (int) hit.getCenterY() + side * dy);
                        assertSame(v.playerArrow, v.control(at));
                        left(v, at, 0);
                        assertEquals("", s.search.getText());
                        assertEquals(who.getX() + .5, v.centerX, 0);
                        assertEquals(who.getY() + .5, v.centerY, 0);
                        assertEquals(1, v.plane);
                        assertTrue(v.following);
                        assertEquals("The zoom in use", 3, v.zoom, 0);
                        assertTrue(s.bar.clearRoute.isVisible());
                        render(v);
                        assertNull(v.playerArrow);
                        assertNull(v.control(at));
                    }
                }
            }
        });
    }

    @Test public void dragFromArrowPansWithoutRecentering() throws Exception {
        onMap(s -> {
            MapView v = s.view;
            v.setPlayer(new WorldPoint(3600, 3200, 0));
            render(v);
            Point from = new Point(578, 160), to = new Point(538, 160);
            assertSame(v.playerArrow, v.control(from));
            for (int button : new int[]{BUTTON1, BUTTON2, BUTTON3}) {
                double before = v.centerX;
                mouse(v, MOUSE_PRESSED, from, button, getMaskForButton(button));
                mouse(v, MOUSE_DRAGGED, to, NOBUTTON, getMaskForButton(button));
                mouse(v, MOUSE_RELEASED, to, button, 0);
                assertEquals(before + 5, v.centerX, 0);
                assertFalse(v.following);
            }
        });
    }

    @Test public void overlappingPinsKeepSeparateClickableTargetsAndLeaveYouFree() throws Exception {
        onMap(s -> {
            var v = s.view;
            var service = new AtlasService();
            service.worldMapPoints = new WorldMapPointManager();
            v.addWidget((g, w, h, bottom, clicks) -> service.paintMarks(v, g, clicks));
            v.setPlayer(new WorldPoint(3700, 3200, 0));
            var routed = new ArrayList<WorldPoint>();
            v.router = routed::add;
            List<WorldPoint> desired = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                WorldPoint at = new WorldPoint(3510 + i, 3200, 0);
                WorldPoint jump = i == 0 ? new WorldPoint(3630, 3221, 2) : null;
                desired.add(jump == null ? at : jump);
                service.worldMapPoints.add(WorldMapPoint.builder().worldPoint(at).target(jump)
                    .image(new BufferedImage(24, 30, BufferedImage.TYPE_INT_ARGB)).snapToEdge(true).build());
            }
            service.updateMarks();
            render(v);
            assertEquals(4, v.controls.size());
            for (var c : v.controls) {
                for (var other : v.controls) if (c != other) {
                    assertFalse(c.shape.getBounds().intersects(other.shape.getBounds()));
                }
                if (c == v.playerArrow) continue;
                var p = new Point((int)c.shape.getCenterX(), (int)c.shape.getCenterY());
                assertTrue(v.contains(p));
                assertSame(c, v.control(p));
                left(v, p, SHIFT_DOWN_MASK);
            }
            assertEquals(desired, routed);
            assertEquals(3200.5, v.centerX, 0);
            assertEquals(3200.5, v.centerY, 0);
        });
    }

    /** Clear route, the button of a marked kind, and the map at four pixels a tile. */
    private static AtlasService crowded(MapScreen s, int w, int h) {
        var service = new AtlasService();
        service.worldMapPoints = new WorldMapPointManager();
        s.view.addWidget((g, width, height, bottom, clicks) -> service.paintMarks(s.view, g, clicks));
        s.view.pins = () -> service.fixedMarks(s.view);
        s.icons.add(Layer.SERVICES, "Bank", () -> PIN);
        s.choose("Bank");
        s.setRouteClear(() -> {});
        s.view.windowControls = null;
        size(s, w, h);
        s.view.setFollowing(false);
        return service;
    }

    private static final BufferedImage PIN = new BufferedImage(24, 30, BufferedImage.TYPE_INT_ARGB);

    private static void pin(AtlasService service, WorldPoint at) {
        service.worldMapPoints.add(WorldMapPoint.builder().worldPoint(at).image(PIN).snapToEdge(true).build());
    }

    private static void render(MapView v, RoutePreview route) {
        var g = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB).createGraphics();
        v.routeArrow = null;
        v.routeFlag = null;
        route.paint(g, v);
        route.paintAbove(g, v);
        g.dispose();
        render(v);
    }

    @Test public void aPinThatMakesRoomForAButtonLeavesTheOnesInPlaceFree() throws Exception {
        WorldPoint under = new WorldPoint(3258, 3169, 0), above = new WorldPoint(3258, 3178, 0);
        for (var order : List.of(List.of(under, above), List.of(above, under))) {
            onMap(s -> {
                var v = s.view;
                var service = crowded(s, 500, 300);
                v.setPlayer(new WorldPoint(3200, 3200, 0));
                v.jumpOrAnimate(true, 3200.5, 3200.5, 2);
                for (var at : order) pin(service, at);
                service.updateMarks();
                render(v);
                assertEquals(2, v.controls.size());
                for (var c : v.controls) {
                    assertSame(c, v.control(new Point((int) c.shape.getCenterX(), (int) c.shape.getCenterY())));
                    if (c.location.equals(above)) assertEquals("In place", (int) v.screenX(3258.5) - 12, c.shape.getX(), 1);
                }
                assertFalse(v.controls.get(0).shape.getBounds().intersects(v.controls.get(1).shape.getBounds()));
            });
        }
    }

    @Test public void aPinNeverTakesTheClickOfTheRouteOrOfYou() throws Exception {
        onMap(s -> {
            var v = s.view;
            var service = crowded(s, 512, 334);
            var random = new java.util.Random(5);
            int near = 0;
            for (int i = 0; i < 3000; i++) {
                service.worldMapPoints.removeIf(p -> true);
                var center = new WorldPoint(3222, 3218, 0);
                v.jumpOrAnimate(true, 3222.5, 3218.5, 2);
                v.setPlayer(i % 2 == 0 ? center : center.dx(random.nextInt(400) - 200).dy(random.nextInt(400) - 200));
                v.setFollowing(false);
                v.jumpOrAnimate(true, 3222.5, 3218.5, 2);
                var goal = i == 0 ? new WorldPoint(3330, 3278, 0) : center.dx(random.nextInt(500) - 250).dy(random.nextInt(500) - 250);
                if (i == 0) pin(service, new WorldPoint(3267, 3245, 0));
                else for (int n = 0; n < 3; n++) pin(service, center.dx(random.nextInt(128) - 64).dy(random.nextInt(82) - 41));
                service.updateMarks();
                var route = new RoutePreview();
                route.set(goal, new ShortestPathBridge.Line(List.of(center, goal), 0, true));
                render(v, route);
                for (var arrow : new MapView.Control[]{v.routeArrow, v.playerArrow}) {
                    if (arrow == null) continue;
                    var box = arrow.shape.getBounds();
                    assertSame(i + " " + box, arrow, v.control(new Point((int) box.getCenterX(), (int) box.getCenterY())));
                    assertTrue(i + " " + box, new java.awt.Rectangle(0, 0, 512, 334).contains(box));
                    for (var button : v.covers.get()) assertFalse(i + " " + box, box.intersects(button));
                    for (var c : v.controls) if (c != arrow) assertFalse(i + " " + box, c.shape.getBounds().intersects(box));
                    near++;
                }
            }
            assertTrue(near + " arrows", near > 2000);
        });
    }

    /** Beside a button, an arrow can point away from the edge, with its label at the outer end. */
    @Test public void theLabelOfAnArrowIsNeverCutOff() throws Exception {
        onMap(s -> {
            var v = s.view;
            crowded(s, 480, 284);
            s.showIcons(true);
            s.doLayout();
            var terrain = new java.awt.Rectangle(0, 0, v.getWidth(), v.getHeight());
            for (int dx = -90; dx <= 90; dx += 3) for (int dy = -60; dy <= 60; dy += 3) for (boolean two : new boolean[]{false, true}) {
                var goal = dx == 0 && dy == 0 ? new WorldPoint(3193, 3233, 0) : new WorldPoint(3222 + dx, 3218 + dy, 0);
                v.setPlayer(two ? goal.dx(17).dy(2) : new WorldPoint(3222, 3218, 0));
                v.setFollowing(false);
                v.jumpOrAnimate(true, 3222.5, 3218.5, 2);
                var route = new RoutePreview();
                route.set(goal, new ShortestPathBridge.Line(List.of(new WorldPoint(3222, 3218, 0), goal), 0, true));
                render(v, route);
                for (var arrow : new MapView.Control[]{v.routeArrow, v.playerArrow}) {
                    if (arrow == null) continue;
                    var box = arrow.shape.getBounds();
                    assertTrue(goal + " " + two + " " + box + " in " + terrain, terrain.contains(box));
                    for (var button : v.covers.get()) assertFalse(goal + " " + box, box.intersects(button));
                }
            }
        });
    }

    /** The player, the route's end and another plugin's clue all round the map, in and out of view. */
    @Test public void nothingThatCanBeClickedHidesUnderAButton() throws Exception {
        onMap(s -> {
            var v = s.view;
            var service = new AtlasService();
            service.worldMapPoints = new WorldMapPointManager();
            v.addWidget((g, w, h, bottom, clicks) -> service.paintMarks(v, g, clicks));
            var icon = new BufferedImage(24, 30, BufferedImage.TYPE_INT_ARGB);
            s.icons.add(Layer.SERVICES, "Bank", () -> icon);
            s.choose("Bank");
            s.setRouteClear(() -> {});
            v.windowControls = null;
            int[] moved = {0};
            for (int[] size : new int[][]{{502, 280}, {306, 300}, {900, 560}, {1400, 800}}) for (boolean key : new boolean[]{false, true}) {
                s.showIcons(key);
                s.setSize(size[0], size[1] + MapBar.HEIGHT);
                s.doLayout();
                int w = v.getWidth(), h = v.getHeight();
                if (w < 250) continue;
                var buttons = v.covers.get();
                assertEquals(w < 700 ? 3 : 2, buttons.size());
                for (int who = 0; who < 3; who++) for (double far : new double[]{.6, .8, .93, 1.02, 3}) for (int turn = 0; turn < 72; turn++) {
                    double a = Math.toRadians(turn * 5), cx = Math.cos(a), cy = Math.sin(a);
                    double reach = far * Math.min(w / 2. / Math.max(.001, Math.abs(cx)), h / 2. / Math.max(.001, Math.abs(cy)));
                    var goal = new WorldPoint((int) (3200 + cx * reach / 8), (int) (3200 - cy * reach / 8), 0);
                    v.setPlayer(who == 0 ? goal : new WorldPoint(3200, 3200, 0));
                    v.setFollowing(false);
                    v.jumpOrAnimate(true, 3200.5, 3200.5, 3);
                    v.routeArrow = null;
                    v.routeFlag = null;
                    var route = new RoutePreview();
                    service.worldMapPoints.removeIf(p -> true);
                    if (who == 1) route.set(goal, new ShortestPathBridge.Line(List.of(new WorldPoint(3200, 3200, 0), goal), 0, true));
                    if (who == 2) service.worldMapPoints.add(WorldMapPoint.builder().worldPoint(goal).image(icon).snapToEdge(true).build());
                    service.updateMarks();
                    var g = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB).createGraphics();
                    route.paint(g, v);
                    route.paintAbove(g, v);
                    render(v);
                    g.dispose();
                    var shape = who == 0 ? v.playerBox : who == 1 ? v.routeFlag != null ? v.routeFlag : v.routeArrow.shape
                        : v.controls.get(v.controls.size() - 1).shape;
                    String at = who + " " + w + "x" + h + " " + goal + " " + shape.getBounds();
                    for (var button : buttons) assertFalse(at + " under " + button, shape.intersects(button));
                    var middle = new Point((int) shape.getCenterX(), (int) shape.getCenterY());
                    assertTrue(at, v.contains(middle));
                    var top = SwingUtilities.getDeepestComponentAt(s, middle.x + v.getX(), middle.y);
                    assertTrue(at + " " + top, top == v || top == s.bar.centre);
                    if (v.playerArrow != null || v.routeArrow != null || who == 2) {
                        assertNotNull(at, v.control(middle));
                        double wide = Math.abs(middle.x - w / 2. - cx * reach), high = Math.abs(middle.y - h / 2. - cy * reach);
                        if (far < 1 && Math.max(wide, high) > 40) moved[0]++;
                    }
                }
            }
            assertTrue("Some would have been under one", moved[0] > 0);
        });
    }

    @Test public void pinsUseTheAdjacentEdgeWhenTheRightEdgeIsFull() {
        var pin = new java.awt.Rectangle(271, 147, 32, 32);
        var occupied = List.of(new java.awt.Rectangle(270, 0, 36, 36),
            new java.awt.Rectangle(270, 146, 36, 36), new java.awt.Rectangle(255, 38, 51, 105));
        AtlasService.separatePins(pin, occupied, 306, 182);
        assertEquals(147, pin.y);
        for (var other : occupied) assertFalse(pin.intersects(other));
    }
}
