package com.quickmap;

import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

import static java.awt.event.MouseEvent.*;
import static org.junit.Assert.*;

public class MapRouteGestureTest {
    private static void onMap(Consumer<MapScreen> check) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(null, new QuickMapConfig() {});
            try {
                var view = screen.view;
                view.setSize(600, 350);
                view.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface",
                    2700, 2700, 3700, 3700, 3200, 3200, 0))));
                view.jumpOrAnimate(true, 3200.5, 3200.5, 3);
                check.accept(screen);
            } finally { screen.stop(); }
        });
    }

    private static void event(MapView v, int id, int button, int mod, int x, int count, boolean popup) {
        v.dispatchEvent(new MouseEvent(v, id, 120, mod, x, 175, count, popup, button));
    }

    private static void click(MapView v, int button, int mod, int x, int count) {
        event(v, MOUSE_PRESSED, button, mod, x, count, false);
        event(v, MOUSE_RELEASED, button, mod, x, count, false);
    }

    @Test public void shiftClickTogglesEvenOnAnotherTileAndTheClearButtonStaysInSync() throws Exception {
        onMap(s -> {
            var v = s.view;
            var targets = new ArrayList<WorldPoint>();
            int[] cleared = {0};
            v.router = tile -> {
                targets.add(tile);
                s.setRouteClear(() -> cleared[0]++);
            };
            click(v, BUTTON1, SHIFT_DOWN_MASK, 300, 1);
            assertEquals(List.of(new WorldPoint(3200, 3200, 0)), targets);
            assertTrue(s.bar.clearRoute.isVisible());
            click(v, BUTTON1, SHIFT_DOWN_MASK, 340, 2);
            assertEquals(1, cleared[0]);
            assertEquals(1, targets.size());
            assertFalse(s.bar.clearRoute.isVisible());
            click(v, BUTTON1, SHIFT_DOWN_MASK, 340, 1);
            assertEquals(new WorldPoint(3205, 3200, 0), targets.get(1));
            s.bar.clearRoute.doClick(0);
            assertEquals(2, cleared[0]);
            assertFalse(s.bar.clearRoute.isVisible());
        });
    }

    @Test public void shiftWithAnyMainButtonSetsOrClearsTheRoute() throws Exception {
        onMap(s -> {
            var v = s.view;
            int[] calls = new int[2];
            v.router = tile -> {
                calls[0]++;
                s.setRouteClear(() -> calls[1]++);
            };
            int expected = 0;
            for (int button : new int[]{BUTTON1, BUTTON2, BUTTON3}) {
                click(v, button, SHIFT_DOWN_MASK, 300, 1);
                assertEquals("Button " + button, ++expected, calls[0]);
                assertTrue(s.bar.clearRoute.isVisible());
                click(v, button, SHIFT_DOWN_MASK, 340, 1);
                assertEquals("Button " + button, expected, calls[1]);
                assertFalse(s.bar.clearRoute.isVisible());
            }
        });
    }

    @Test public void shiftRightClickRoutesInADungeonAndGoesOutWithoutShortestPath() throws Exception {
        onMap(s -> {
            var v = s.view;
            var surface = v.maps().byId(0);
            var dungeon = new BaseMap(1, "Dungeon", 2700, 9000, 3700, 10000, 3200, 9600, 0);
            v.setMaps(new BaseMaps(List.of(surface, dungeon)));
            v.showMap(dungeon, new WorldPoint(3200, 9600, 0), 3);
            v.jumpOrAnimate(true, 3200.5, 9600.5, 3);
            int[] routes = {0};
            v.router = tile -> routes[0]++;
            click(v, BUTTON3, SHIFT_DOWN_MASK, 300, 1);
            assertEquals(1, routes[0]);
            assertSame(dungeon, v.map);
            v.router = null;
            click(v, BUTTON3, SHIFT_DOWN_MASK, 300, 1);
            assertEquals(1, routes[0]);
            assertSame(surface, v.map);
        });
    }

    @Test public void theRouteTipNeedsShortestPathAndTheRightClickTipAWayOut() throws Exception {
        onMap(s -> {
            var v = s.view;
            assertNull(v.routeTip());
            assertNull("Nowhere to go out to", v.outwardTip());
            v.choosePlane(1);
            assertEquals("Right-click to go out", v.outwardTip());
            v.choosePlane(0);
            v.router = tile -> {};
            assertEquals("Shift + click to set route", v.routeTip());
            s.setRouteClear(() -> {});
            assertEquals("Shift + click to clear route", v.routeTip());
            var dungeon = new BaseMap(1, "Dungeon", 2700, 9000, 3700, 10000, 3200, 9600, 0);
            v.setMaps(new BaseMaps(List.of(v.maps().byId(0), dungeon)));
            v.showMap(dungeon, new WorldPoint(3200, 9600, 0), 3);
            v.router = null;
            assertNull(v.routeTip());
            assertEquals("Right-click to go out", v.outwardTip());
        });
    }

    @Test public void aRightClickGoesDownFromUpperFloorsAndStopsAtTheGround() throws Exception {
        onMap(s -> {
            var v = s.view;
            var surface = v.map;
            v.setPlane(2);
            for (int floor : new int[]{1, 0, 0}) {
                click(v, BUTTON3, 0, 300, 1);
                assertEquals(floor, v.plane);
                assertSame(surface, v.map);
            }
        });
    }

    @Test public void middleClicksNeverRouteAndPanningWithAnyButtonDoesNotClear() throws Exception {
        onMap(s -> {
            var v = s.view;
            v.router = tile -> fail("Unexpected route to " + tile);
            click(v, BUTTON2, 0, 300, 1);
            s.setRouteClear(() -> fail("Cancelled a route while panning"));
            click(v, BUTTON2, 0, 300, 1);
            for (int button : new int[]{BUTTON2, BUTTON3, BUTTON1}) {
                int mods = getMaskForButton(button) | (button == BUTTON1 ? SHIFT_DOWN_MASK : 0);
                double start = v.centerX;
                event(v, MOUSE_PRESSED, button, mods, 300, 1, button == BUTTON3);
                event(v, MOUSE_DRAGGED, NOBUTTON, mods, 332, 0, false);
                event(v, MOUSE_RELEASED, button, mods, 332, 1, false);
                assertEquals(start - 4, v.centerX, 0);
            }
            assertTrue(s.bar.clearRoute.isVisible());
        });
    }

    @Test public void noSurfacePopupOnEitherPlatformAndNoDoubleClickZoom() throws Exception {
        onMap(s -> {
            var v = s.view;
            v.router = tile -> fail("Unexpected route to " + tile);
            for (boolean popupOnPress : new boolean[]{false, true}) {
                event(v, MOUSE_PRESSED, BUTTON3, BUTTON3_DOWN_MASK, 310, 1, popupOnPress);
                event(v, MOUSE_RELEASED, BUTTON3, 0, 310, 1, !popupOnPress);
                assertNull(v.getComponentPopupMenu());
            }
            click(v, BUTTON1, 0, 360, 1);
            click(v, BUTTON1, 0, 360, 2);
            assertEquals(3, v.targetZoom, 0);
            assertEquals(3200.5, v.centerX, 0);
            v.dispatchEvent(new MouseWheelEvent(v, MOUSE_WHEEL, 121, 0, 300, 175, 0, false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1));
            assertEquals(2.5, v.targetZoom, 0);
        });
    }

    @Test public void disconnectedProviderAndReleaseBeyondEdgeIgnoreShiftClick() throws Exception {
        onMap(s -> {
            var v = s.view;
            click(v, BUTTON1, SHIFT_DOWN_MASK, 320, 1);
            assertFalse(s.bar.clearRoute.isVisible());
            v.router = tile -> fail("Release landed outside the map");
            event(v, MOUSE_PRESSED, BUTTON1, SHIFT_DOWN_MASK, 599, 1, false);
            event(v, MOUSE_RELEASED, BUTTON1, SHIFT_DOWN_MASK, 600, 1, false);
        });
    }
}
