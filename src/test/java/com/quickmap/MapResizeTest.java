package com.quickmap;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import net.runelite.client.events.ConfigChanged;
import org.junit.Test;
import static org.junit.Assert.*;

public class MapResizeTest {
    @Test public void freeBoundsSurviveClampingAndMalformedProfiles() {
        for (String s : new String[]{null, "", ":1:2:3", "x", "-1:4:550:432", "1:3:4:0",
                "1:1:2:3:4", "0:0:3000000000:90", "1:".repeat(50)}) {
            assertNull(MapResize.decode(s));
        }
        Rectangle huge = MapResize.decode("0:2147483647:2147483647:10");
        Rectangle canvas = new Rectangle(-1000, 0, 900, 400);
        assertEquals(new Rectangle(0, 120, 900, 280), MapResize.fit(canvas, huge));
        Rectangle wanted = new Rectangle(15, 20, 580, 470);
        assertEquals(new Rectangle(15, 0, 580, 400), MapResize.fit(canvas, wanted));
        canvas.height = 800;
        assertEquals(wanted, MapResize.fit(canvas, wanted));
    }

    @Test public void everyEdgeAndCornerKeepsItsOppositeEdgeFixed() {
        Random rnd = new Random(946);
        for (int i = 0; i < 500; i++) {
            Rectangle canvas = new Rectangle(-20, -40, 480 + rnd.nextInt(2000), 280 + rnd.nextInt(1500));
            Rectangle box = MapResize.fit(canvas, new Rectangle(rnd.nextInt(900), rnd.nextInt(650),
                rnd.nextInt(1000), rnd.nextInt(700)));
            for (int x = -1; x <= 1; ++x) for (int y = -1; y <= 1; ++y) {
                Rectangle r = MapResize.drag(canvas, box, new Point(x, y), rnd.nextInt(6000) - 3000,
                    rnd.nextInt(6000) - 3000);
                assertTrue(new Rectangle(canvas.getSize()).contains(r));
                assertTrue(r.width >= 480 && r.height >= 280);
                if (x == 0 && y == 0) {
                    assertEquals(box.getSize(), r.getSize());
                } else {
                    if (x >= 0) assertEquals(box.x, r.x);
                    if (y >= 0) assertEquals(box.y, r.y);
                    if (x <= 0) assertEquals(box.x + box.width, r.x + r.width);
                    if (y <= 0) assertEquals(box.y + box.height, r.y + r.height);
                }
            }
        }
    }

    private static final class Preferences implements QuickMapConfig {
        String bounds = "";
        @Override public String mapModernBounds() { return bounds; }
    }

    /** Only the native window is replaced. Mouse events go to the component under the cursor. */
    private static final class Fixture implements AutoCloseable {
        final Preferences prefs = new Preferences();
        final MapScreen screen = new MapScreen(null, prefs);
        final Rectangle view = new Rectangle(-1920, -100, 1920, 1300);
        final Rectangle area = new Rectangle(550, 360, 765, 503);
        final BigWindow host;
        final JPanel frame;
        Rectangle shown;
        int saves;
        Fixture() {
            host = new BigWindow(null, screen) {
                @Override void place() {
                    layout = MapLayout.resizable(view.width, view.height, area);
                    if (floating) {
                        shown = resize.place(view, MapPlacement.physical(area, view.getSize(), view));
                    } else {
                        resize.clear();
                        shown = new Rectangle(view);
                    }
                    frame.setSize(shown.getSize());
                    frame.doLayout();
                    screen.doLayout();
                }
            };
            host.resize.save = (key, value) -> {
                assertEquals(QuickMapConfig.FLOATING_BOUNDS, key);
                prefs.bounds = value;
                saves++;
            };
            frame = host.frame();
            screen.opened();
            host.openFloating();
        }
        void event(Component c, int type, Point p, int dx, int dy, int button) {
            Point local = SwingUtilities.convertPoint(frame, p, c);
            c.dispatchEvent(new MouseEvent(c, type, 10, MouseEvent.BUTTON1_DOWN_MASK,
                local.x, local.y, p.x + 500 + dx, p.y + 500 + dy, 1, false, button));
        }
        void drag(int x, int y, int dx, int dy) {
            Point p = new Point(x, y);
            Component c = SwingUtilities.getDeepestComponentAt(frame, x, y);
            int before = saves;
            event(c, MouseEvent.MOUSE_PRESSED, p, 0, 0, MouseEvent.BUTTON1);
            event(c, MouseEvent.MOUSE_DRAGGED, p, dx, dy, MouseEvent.NOBUTTON);
            assertEquals(before, saves);
            event(c, MouseEvent.MOUSE_RELEASED, p, dx, dy, MouseEvent.BUTTON1);
        }
        @Override public void close() {
            host.dispose();
            screen.stop();
        }
    }

    @Test public void gripPicksUpWindowAndRemembersPositionAfterMonitorMoveAndFullscreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture f = new Fixture()) {
                assertEquals(f.view.y + f.area.y, f.shown.y);
                Rectangle original = new Rectangle(f.shown);
                f.drag(f.frame.getWidth() / 2, 4, -120, -270);
                original.translate(-120, -270);
                assertEquals(original, f.shown);
                assertEquals(1, f.saves);
                f.host.expand();
                assertEquals(f.view, f.shown);
                f.drag(f.frame.getWidth() / 2, 4, 100, 100);
                assertEquals(1, f.saves);
                f.host.openFloating();
                assertEquals(original, f.shown);
                f.view.translate(1920, 220);
                original.translate(1920, 220);
                f.host.place();
                assertEquals(original, f.shown);
                f.drag(f.frame.getWidth() / 2, 4, 20000, -20000);
                assertEquals(f.view.x + f.view.width, f.shown.x + f.shown.width);
                assertEquals(f.view.y, f.shown.y);
                assertEquals(2, f.saves);
            }
        });
    }

    @Test public void allFourRimsAndCornersReceiveRealDrags() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture f = new Fixture()) {
                String stored = "400:300:750:560";
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) {
                    f.prefs.bounds = stored;
                    f.host.place();
                    // All eight rectangular handles plus the centered grip on the upper edge.
                    int x = dx < 0 ? 2 : dx > 0 ? 748 : dy == 0 ? 375 : 110;
                    int y = dy < 0 ? 2 : dy > 0 ? 557 : dx == 0 ? 4 : 240;
                    assertSame(f.frame, SwingUtilities.getDeepestComponentAt(f.frame, x, y));
                    Rectangle wanted = MapResize.drag(f.view, MapResize.decode(stored),
                        new Point(dx, dy), 35, 25);
                    wanted.translate(f.view.x, f.view.y);
                    f.drag(x, y, 35, 25);
                    assertEquals("handle=" + dx + "," + dy, wanted, f.shown);
                }
                assertEquals(9, f.saves);
            }
        });
    }

    /** Alt + right-click, as RuneLite's overlays are put back. */
    private static void altRightClick(Fixture f, Component c, int x, int y) {
        for (int type : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) {
            c.dispatchEvent(new MouseEvent(c, type, 10, MouseEvent.ALT_DOWN_MASK, x, y, x, y, 1, false, MouseEvent.BUTTON3));
        }
    }

    @Test public void altRightClickBringsBackTheGamesOwnSpaceFromTheMapAndItsFrame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var f = new Fixture()) {
                var usual = new Rectangle(f.shown);
                for (Component on : new Component[]{f.screen.view, f.frame}) {
                    f.saves = 0;
                    f.drag(f.frame.getWidth() / 2, 3, -200, -150);
                    f.drag(f.frame.getWidth() - 1, f.frame.getHeight() / 2, 90, 0);
                    assertNotEquals(usual, f.shown);
                    assertEquals(2, f.saves);
                    altRightClick(f, on, on == f.frame ? f.frame.getWidth() / 2 : 90, on == f.frame ? 3 : 90);
                    assertEquals(usual, f.shown);
                    assertEquals("", f.prefs.bounds);
                    assertEquals(3, f.saves);
                }
                f.area.setBounds(300, 200, 800, 600);
                f.host.place();
                assertEquals("it follows the game again", new Rectangle(-1620, 100, 800, 600), f.shown);
                f.host.expand();
                altRightClick(f, f.screen.view, 90, 90);
                assertEquals("not in fullscreen", 3, f.saves);
            }
        });
    }

    @Test public void aSpotThatNoLongerFitsWaitsForARoomierGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var f = new Fixture()) {
                f.prefs.bounds = "1100:450:760:800";
                f.host.place();
                assertEquals(new Rectangle(1100 - 1920, 450 - 100, 760, 800), f.shown);
                f.view.width = 1700;
                f.host.place();
                assertEquals("the game's own space", new Rectangle(550 - 1920, 360 - 100, 765, 503), f.shown);
                assertEquals("1100:450:760:800", f.prefs.bounds);
                assertEquals(0, f.saves);
                f.view.width = 1920;
                f.host.place();
                assertEquals(new Rectangle(1100 - 1920, 450 - 100, 760, 800), f.shown);
                f.view.width = 1700;
                f.host.place();
                f.drag(764, 240, -60, 0);
                assertEquals("a new spot replaces it", "550:360:705:503", f.prefs.bounds);
            }
        });
    }

    @Test public void anotherProfileOrFixedModeCancelsAnUnfinishedEdit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean fixed : new boolean[]{false, true}) {
                try (Fixture f = new Fixture()) {
                    Point p = new Point(1, 4);
                    f.event(f.frame, MouseEvent.MOUSE_MOVED, p, 0, 0, MouseEvent.NOBUTTON);
                    assertEquals(Cursor.NW_RESIZE_CURSOR, f.frame.getCursor().getType());
                    f.event(f.frame, MouseEvent.MOUSE_PRESSED, p, 0, 0, MouseEvent.BUTTON1);
                    f.event(f.frame, MouseEvent.MOUSE_DRAGGED, p, 70, 45, MouseEvent.NOBUTTON);
                    if (fixed) f.host.layout = MapLayout.fixed(765, 503, null);
                    else f.prefs.bounds = "10:20:600:400";
                    f.event(f.frame, MouseEvent.MOUSE_RELEASED, p, 70, 45, MouseEvent.BUTTON1);
                    assertEquals(Cursor.DEFAULT_CURSOR, f.frame.getCursor().getType());
                    assertEquals(0, f.saves);
                }
            }
        });
    }

    @Test public void onlySavedPositionsTriggerPlacement() throws Exception {
        Preferences config = new Preferences();
        AtlasService service = new AtlasService();
        AtomicInteger calls = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            service.screen = new MapScreen(null, config);
            service.fullMap = new BigWindow(null, service.screen) {
                @Override void place() {
                    assertTrue(SwingUtilities.isEventDispatchThread());
                    calls.incrementAndGet();
                }
            };
        });
        try {
            for (String key : new String[]{"defaultZoom", "mapHorizontalBounds", QuickMapConfig.FLOATING_BOUNDS}) {
                ConfigChanged event = new ConfigChanged();
                event.setGroup(QuickMapConfig.GROUP);
                event.setKey(key);
                service.onConfigChanged(event);
            }
            SwingUtilities.invokeAndWait(() -> assertEquals(1, calls.get()));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                service.fullMap.dispose();
                service.screen.stop();
            });
        }
    }
}
