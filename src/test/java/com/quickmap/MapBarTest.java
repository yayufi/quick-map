package com.quickmap;

import com.google.gson.Gson;
import com.quickmap.plus.map.MapCatalog;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.*;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real Swing layout and actions. No tile service, game session or external window. */
public class MapBarTest {
    private static MapScreen create() {
        MapScreen screen = new MapScreen(null, new QuickMapConfig() {});
        new BigWindow(null, screen);
        screen.view.setMaps(new BaseMaps(List.of(new BaseMap(0, "Gielinor Surface",
            2500, 2500, 3900, 3900, 3200, 3200, 0))));
        screen.view.setPlayer(new WorldPoint(3200, 3200, 0));
        screen.view.jumpToPlayer();
        return screen;
    }

    private static void onMap(java.util.function.Consumer<MapScreen> test) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = create();
            try {
                test.accept(screen);
            } finally {
                screen.view.windowControls.dispose();
                screen.stop();
            }
        });
    }

    /** As Swing does it: only the screen's own layout, and that of a child whose size changed. */
    private static void layout(MapScreen screen) {
        screen.doLayout();
    }

    private static Rectangle assertClickable(JComponent button, MapScreen screen) {
        assertTrue(button.isVisible());
        Rectangle hit = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), screen);
        assertTrue(hit.toString(), hit.width >= 22 && hit.height >= 22 && new Rectangle(screen.getSize()).contains(hit));
        for (int x : new int[]{hit.x + 4, hit.x + hit.width - 5}) {
            for (int y : new int[]{hit.y + 4, hit.y + hit.height - 5}) {
                assertSame(hit.toString(), button, SwingUtilities.getDeepestComponentAt(screen, x, y));
            }
        }
        return hit;
    }

    private static void state(MapScreen screen, boolean away, boolean route, boolean full, boolean key) {
        if (away) screen.view.panBy(40, 0); else screen.view.jumpToPlayer();
        screen.setRouteClear(route ? () -> fail("Unexpected route clear") : null);
        screen.view.windowControls.opened = true;
        screen.view.windowControls.floating = !full;
        if (screen.icons.isVisible() != key) screen.bar.icons.doClick(0);
        screen.bar.sync();
        layout(screen);
    }

    @Test public void everyControlIsReachableAndNothingOverlapsAtAnySize() throws Exception {
        onMap(screen -> {
            MapBar bar = screen.bar;
            for (int[] size : new int[][]{{306, 176}, {364, 530}, {466, 262}, {502, 316}, {701, 400}, {765, 503},
                {808, 482}, {1200, 700}, {1415, 834}, {2550, 1310}}) {
                for (int mask = 0; mask < 16; mask++) {
                    boolean away = (mask & 1) > 0, route = (mask & 2) > 0, full = (mask & 4) > 0, key = (mask & 8) > 0;
                    screen.setSize(size[0], size[1]);
                    state(screen, away, route, full, key);
                    var row = new JComponent[]{bar.icons, screen.search, bar.region, bar.down, bar.up, bar.zoomOut,
                        bar.zoomIn, bar.window};
                    int x = 0;
                    for (var control : row) {
                        Rectangle hit = assertClickable(control, screen);
                        assertTrue("In order from left to right at " + size[0], hit.x >= x);
                        assertTrue(bar.getBounds().contains(hit));
                        assertEquals(28, hit.height);
                        x = hit.x + hit.width;
                    }
                    assertEquals(screen.getWidth() - 5, x);
                    assertEquals(new Rectangle(0, size[1] - 36, size[0], 36), bar.getBounds());
                    assertEquals("The map fills the rest", new Rectangle(0, 0, size[0], size[1] - 36),
                        screen.icons.isVisible() ? screen.icons.getBounds().union(screen.view.getBounds()) : screen.view.getBounds());
                    assertFalse(screen.icons.isVisible() && screen.icons.getBounds().intersects(screen.view.getBounds()));
                    Rectangle close = assertClickable(screen.closeCorner, screen);
                    assertEquals(new Rectangle(size[0] - 34, 5, 29, 29), close);
                    assertEquals(away, bar.centre.isVisible());
                    assertEquals(route, bar.clearRoute.isVisible());
                    Rectangle last = null;
                    for (var raised : new RuneButton[]{bar.centre, bar.clearRoute}) {
                        if (!raised.isVisible()) continue;
                        Rectangle hit = assertClickable(raised, screen);
                        boolean inside = bar.getBounds().contains(hit);
                        assertTrue("On the bar or over the map", inside || screen.view.getBounds().contains(hit));
                        assertTrue("The words fit", hit.width >= raised.getFontMetrics(raised.getFont())
                            .stringWidth(raised.getText()) + 31);
                        if (last != null) assertFalse(last.intersects(hit));
                        if (!inside && raised == bar.clearRoute) {
                            assertEquals("In the corner, under the X", close.getMaxX(), hit.getMaxX(), 0);
                            assertEquals(bar.getY() - 8, hit.getMaxY(), 0);
                        }
                        last = hit;
                    }
                }
            }
        });
    }

    @Test public void floorAndZoomSitInTheMiddleAndRaisedButtonsJoinTheBarWhereTheyFit() throws Exception {
        onMap(screen -> {
            MapBar bar = screen.bar;
            screen.setSize(1401, 820);
            state(screen, true, true, true, false);
            assertEquals(1401 / 2., (bar.down.getX() + bar.zoomIn.getX() + bar.zoomIn.getWidth()) / 2., 1);
            assertTrue(bar.getBounds().contains(bar.centre.getBounds()) && bar.getBounds().contains(bar.clearRoute.getBounds()));
            assertEquals(134, bar.window.getWidth());
            screen.setSize(502, 316);
            state(screen, true, true, false, false);
            assertTrue(screen.view.getBounds().contains(bar.centre.getBounds().union(bar.clearRoute.getBounds())));
            assertEquals(30, bar.window.getWidth());
            state(screen, true, false, false, true);
            assertEquals("Over the middle of the map, not of the key", screen.view.getBounds().getCenterX(),
                bar.centre.getBounds().getCenterX(), 1);
        });
    }

    /** Swing lays the bar itself out again only when its size changes, which moving it does not do. */
    @Test public void theButtonsOutsideTheBarFollowEveryResize() throws Exception {
        onMap(screen -> {
            screen.setSize(560, 480);
            state(screen, true, true, false, false);
            var close = screen.closeCorner.getBounds();
            var centre = screen.bar.centre.getBounds();
            for (int[] size : new int[][]{{640, 480}, {517, 480}, {517, 300}, {600, 700}, {560, 480}}) {
                screen.setSize(size[0], size[1]);
                screen.doLayout();
                assertEquals(close.x + size[0] - 560, screen.closeCorner.getX());
                assertEquals(centre.y + size[1] - 480, screen.bar.centre.getY());
                assertEquals(size[0] / 2., screen.bar.centre.getBounds().getCenterX(), 1);
            }
            assertEquals(centre, screen.bar.centre.getBounds());
        });
    }

    @Test public void centerMapRestoresPlayerAndFloorAndKeepsTheZoomAndTheRoute() throws Exception {
        onMap(screen -> {
            MapView view = screen.view;
            screen.setSize(828, 338);
            state(screen, false, true, false, false);
            assertFalse(screen.bar.centre.isVisible());
            view.panBy(120, 30);
            assertTrue("As soon as the map moves", screen.bar.centre.isVisible());
            screen.bar.up.doClick(0);
            view.jumpOrAnimate(true, 3400, 3400, 1);
            screen.search.setText("Lumbridge");
            screen.bar.centre.getModel().setRollover(true);
            screen.bar.centre.doClick(0);
            assertTrue(view.following);
            assertEquals(3200.5, view.centerX, 0);
            assertEquals(0, view.plane);
            assertEquals("At the zoom in use", 1, view.zoom, 0);
            assertEquals("", screen.search.getText());
            assertFalse(screen.bar.centre.isVisible());
            assertFalse("Not still lit when it comes back", screen.bar.centre.getModel().isRollover());
            assertTrue(screen.bar.clearRoute.isVisible());
        });
    }

    @Test public void clearRouteRunsOnceAndLeaves() throws Exception {
        onMap(screen -> {
            int[] cleared = {0};
            screen.setSize(502, 316);
            screen.setRouteClear(() -> cleared[0]++);
            layout(screen);
            assertClickable(screen.bar.clearRoute, screen);
            screen.bar.clearRoute.doClick(0);
            assertEquals(1, cleared[0]);
            assertFalse(screen.bar.clearRoute.isVisible());
        });
    }

    @Test public void theWheelZoomsTheMapUnderAFloatingButton() throws Exception {
        onMap(screen -> {
            screen.setSize(502, 316);
            state(screen, true, false, false, false);
            double before = screen.view.targetZoom;
            var button = screen.bar.centre;
            button.dispatchEvent(new MouseWheelEvent(button, MouseEvent.MOUSE_WHEEL, 1, 0, 9, 9, 0, false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1));
            assertTrue(screen.view.targetZoom < before);
        });
    }

    @Test public void floorAndZoomStopAtTheirEndsAndTellTheFloor() throws Exception {
        onMap(screen -> {
            MapBar bar = screen.bar;
            assertFalse(bar.down.isEnabled());
            assertEquals("Floor up (on floor 0)", bar.up.getToolTipText());
            for (int floor = 1; floor <= 3; floor++) {
                assertTrue(bar.up.isEnabled());
                bar.up.doClick(0);
                assertEquals(floor, screen.view.plane);
                assertTrue(bar.down.isEnabled());
            }
            assertFalse(bar.up.isEnabled());
            assertEquals("Floor down (on floor 3, you are on 0)", bar.down.getToolTipText());
            assertTrue(screen.view.targetZoom > screen.view.minZoom());
            for (int i = 0; i < 40; i++) bar.zoomOut.doClick(0);
            assertFalse(bar.zoomOut.isEnabled());
            for (int i = 0; i < 60; i++) bar.zoomIn.doClick(0);
            assertFalse(bar.zoomIn.isEnabled());
            assertTrue(bar.zoomOut.isEnabled());
        });
    }

    @Test public void theMapNameIsShownAndCutBeforeTheArrow() throws Exception {
        onMap(screen -> {
            var region = screen.bar.region;
            screen.bar.sync();
            assertEquals("Gielinor Surface", region.getText());
            for (int width : new int[]{110, 160}) {
                region.setSize(width, 28);
                region.setText("");
                var blank = paint(region);
                region.setText("A very long dungeon name beneath the Kingdom of Asgarnia");
                var named = paint(region);
                int left = 0, arrow = 0;
                for (int y = 0; y < 28; y++) for (int x = 0; x < width; x++) {
                    if (blank.getRGB(x, y) == named.getRGB(x, y)) continue;
                    if (x < width - 27) left++; else arrow++;
                }
                assertTrue(left > 50);
                assertEquals(0, arrow);
            }
        });
    }

    private static BufferedImage paint(JComponent control) {
        var image = new BufferedImage(control.getWidth(), control.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try { control.paint(g); } finally { g.dispose(); }
        return image;
    }

    @Test public void theMouseAndTheMapAgreeAtEverySizeWithAndWithoutTheKey() throws Exception {
        onMap(screen -> {
            MapView v = screen.view;
            for (int h : new int[]{182, 535}) for (boolean key : new boolean[]{false, true}) {
                screen.setSize(506, h);
                state(screen, true, false, false, key);
                assertEquals(v.getWidth() / 2, (int) v.screenX(v.centerX));
                assertEquals(v.getHeight() / 2, (int) v.screenY(v.centerY));
                for (Point point : new Point[]{new Point(20, h - 60), new Point(285, 130)}) {
                    var at = v.toWorld(point);
                    assertEquals(point.x, v.screenX(at.getX()), 0.0001);
                    assertEquals(point.y, v.screenY(at.getY()), 0.0001);
                }
            }
        });
    }

    @Test public void theWindowButtonGoesFullscreenAndBack() throws Exception {
        onMap(screen -> {
            BigWindow host = screen.view.windowControls;
            var window = screen.bar.window;
            host.openFloating();
            screen.setSize(828, 340);
            layout(screen);
            assertEquals("Fullscreen", window.getToolTipText());
            assertEquals(30, assertClickable(window, screen).width);
            window.doClick(0);
            assertTrue(host.opened && !host.floating);
            screen.setSize(1210, 726);
            layout(screen);
            assertEquals("Return to map", window.getToolTipText());
            assertEquals(134, assertClickable(window, screen).width);
            window.doClick(0);
            assertTrue(host.floating);
        });
    }

    @Test
    public void magnifierIsPaintedInsideTheFieldAndDoesNotClearTyping() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = create();
            try {
                screen.opened();
                HintField field = screen.search;
                for (Dimension size : new Dimension[]{new Dimension(466, 262), new Dimension(828, 338)}) {
                    screen.setSize(size);
                    layout(screen);
                    Rectangle bounds = assertClickable(field, screen);
                    Rectangle dropdown = assertClickable(screen.bar.region, screen);
                    assertTrue(bounds.getMaxX() < dropdown.x);
                    assertTrue(field.isFocusable());
                    assertSame(field, SwingUtilities.getDeepestComponentAt(screen,
                        bounds.x + 12, bounds.y + bounds.height / 2));
                    field.setText("Asgarnian Ice Dungeon");
                    BufferedImage painted = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = painted.createGraphics();
                    field.printAll(g);
                    g.dispose();
                    int lit = 0;
                    for (int x = 6; x < field.getInsets().left - 3; x++) {
                        for (int y = 3; y < bounds.height - 3; y++) {
                            if (new Color(painted.getRGB(x, y)).getGreen() > 125) lit++;
                        }
                    }
                    assertTrue("Visible magnifier in the leading padding", lit > 10);
                    pressField(field, 12);
                    assertEquals("Asgarnian Ice Dungeon", field.getText());
                    assertFalse(screen.typing.isRunning());
                    pressField(field, field.getWidth() - 12);
                    assertTrue(field.getText().isEmpty());
                }
            } finally {
                screen.stop();
            }
        });
    }

    private static void pressField(HintField field, int x) {
        for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED}) {
            int modifiers = id == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0;
            field.dispatchEvent(new MouseEvent(field, id, 0L, modifiers, x, field.getHeight() / 2, 1,
                false, MouseEvent.BUTTON1));
        }
    }

    @Test public void quickSearchFromRaidOpensCorrectedLobbyAndRetainsCenterMap() throws Exception {
        var index = LocalMapIndexTest.dungeons(MapCatalog.load(new Gson()), 144);
        SwingUtilities.invokeAndWait(() -> {
            var screen = create();
            try {
                screen.setData(index.maps, index.data);
                screen.setSize(750, 320);
                screen.setRouteClear(() -> fail("Quick Search must not clear a route"));
                var raid = new WorldPoint(3936, 5408, 0);
                var view = screen.view;
                view.setPlayer(raid, MapContext.resolve(index.maps, raid, null));
                assertTrue(view.noticeVisible());
                var picker = screen.quickSearch(index.maps);
                var items = new java.util.TreeMap<String, JMenuItem>(String.CASE_INSENSITIVE_ORDER);
                for (var c : picker.getComponents()) {
                    var group = (JMenu)c;
                    for (int i = 0; i < group.getItemCount(); i++) {
                        var item = group.getItem(i);
                        assertNull(items.put(item.getText(), item));
                    }
                }
                assertEquals(index.maps.quickSearch.entries.keySet(), items.keySet());
                var tombs = items.get("Tombs of Amascut");
                screen.search.setText("Tombs");
                tombs.doClick(0);
                assertFalse(view.noticeVisible());
                assertFalse(view.following);
                assertNull(view.selected());
                assertEquals(42, view.map.id);
                assertEquals(3359.5, view.centerX, 0);
                assertEquals(9257.5, view.centerY, 0);
                assertEquals(0, view.plane);
                assertEquals("", screen.search.getText());
                assertFalse(screen.typing.isRunning());
                assertEquals(raid, view.player());
                view.centerOnPlayer();
                assertTrue(view.noticeVisible());
                // Stale menu actions cannot jump into a previously loaded atlas.
                var replacement = LocalMapIndexTest.chartIndex();
                screen.setData(replacement.maps, replacement.data);
                tombs.doClick(0);
                assertTrue(view.noticeVisible());
            } finally {
                screen.stop();
            }
        });
    }

    @Test
    public void quickSearchGroupsEveryOfficialMapOnceAndExcludesFullMap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = create();
            try {
                var maps = new java.util.ArrayList<BaseMap>();
                String[] names = {"Full Map","Gielinor Surface","Ardougne","Castle","Beneath","Zulrah","Lumbridge","Surface","Troll Stronghold"};
                for (int i=0; i<names.length; i++) {
                    maps.add(new BaseMap(i-1,names[i],0,0,1,1,0,0,0));
                }
                var picker = screen.quickSearch(new BaseMaps(maps));
                var actual = new java.util.ArrayList<String>();
                for (Component c : picker.getComponents()) {
                    assertTrue(c instanceof JMenu);
                    JMenu range=(JMenu)c;
                    assertTrue(range.getText().matches("[A-Z](–[A-Z])?"));
                    for (int i=0; i<range.getItemCount();i++) {
                        String name=range.getItem(i).getText();
                        assertTrue(name.charAt(0) >= range.getText().charAt(0) && name.charAt(0) <= range.getText().charAt(range.getText().length()-1));
                        actual.add(name);
                    }
                }
                assertFalse(actual.contains("Full Map"));
                assertEquals(java.util.List.of("Ardougne", "Beneath", "Castle", "Gielinor Surface", "Lumbridge", "Surface", "Troll Stronghold", "Zulrah"), actual);
                assertEquals(0,screen.quickSearch(null).getComponentCount());
            } finally {
                screen.stop();
            }
        });
    }
}
