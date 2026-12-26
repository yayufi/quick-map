package com.quickmap;

import com.quickmap.OnDemandWindowTest.Desktop;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.*;

/** Drive the real frame handles on a client whose desktop origin may be negative. */
public class ModernWindowTest {
    private static void modern(Desktop d) {
        modern(d, d.view.getSize(), null);
    }

    private static void modern(Desktop d, Dimension canvas, Rectangle area) {
        d.host.sync(MapLayout.resizable(canvas.width, canvas.height, area));
    }

    private static Rectangle local(Desktop d) {
        Rectangle r = new Rectangle(d.shown);
        r.translate(-d.view.x, -d.view.y);
        return r;
    }

    private static void drag(Desktop d, int x, int y, int dx, int dy) {
        Component frame = d.layer.getView();
        assertSame(frame, SwingUtilities.getDeepestComponentAt(frame, x, y));
        int sx = d.shown.x + x, sy = d.shown.y + y;
        String before = d.prefs.modern;
        frame.dispatchEvent(new MouseEvent(frame, MouseEvent.MOUSE_PRESSED, 1, MouseEvent.BUTTON1_DOWN_MASK,
            x, y, sx, sy, 1, false, MouseEvent.BUTTON1));
        frame.dispatchEvent(new MouseEvent(frame, MouseEvent.MOUSE_DRAGGED, 2, MouseEvent.BUTTON1_DOWN_MASK,
            x + dx, y + dy, sx + dx, sy + dy, 0, false, MouseEvent.NOBUTTON));
        assertEquals("Save only on release", before, d.prefs.modern);
        frame.dispatchEvent(new MouseEvent(frame, MouseEvent.MOUSE_RELEASED, 3, 0,
            sx + dx - d.shown.x, sy + dy - d.shown.y, sx + dx, sy + dy, 1, false, MouseEvent.BUTTON1));
    }

    @Test public void theMapRemembersMovesAndResizesAcrossFullscreenAndReopening() throws Exception {
        SwingUtilities.invokeAndWait(ModernWindowTest::checkMoves);
    }

    private static void checkMoves() {
        Rectangle expected;
        String saved;
        Dimension canvas = new Dimension(1600, 1000);
        Rectangle nativeArea = new Rectangle(4, 6, 1360, 820);
        try (Desktop d = new Desktop()) {
            d.host.resize.save = (key, value) -> {
                assertEquals(QuickMapConfig.FLOATING_BOUNDS, key);
                d.prefs.modern = value;
            };
            d.view.setSize(canvas);
            modern(d, canvas, null);
            d.host.openDefault();
            assertTrue(d.host.isOpen());
            assertTrue(d.host.floating);
            assertTrue(d.host.resize.canEdit());
            assertEquals(new Rectangle(1385, 835), local(d));
            modern(d, canvas, nativeArea);
            assertEquals(nativeArea, local(d));
            assertTrue(d.prefs.modern.isEmpty());

            expected = local(d);
            drag(d, expected.width - 2, expected.height - 2, 90, 45);
            expected.setSize(expected.width + 90, expected.height + 45);
            assertEquals(expected, local(d));
            drag(d, expected.width / 2, 4, 60, 20);
            expected.translate(60, 20);
            assertEquals(expected, local(d));
            saved = d.prefs.modern;
            assertEquals(expected, MapResize.decode(saved));
            d.screen.bar.window.doClick(0);
            assertEquals(d.view, d.shown);
            assertFalse(d.host.resize.canEdit());
            d.screen.bar.window.doClick(0);
            assertEquals(expected, local(d));
            assertTrue(d.host.resize.canEdit());
            assertEquals(saved, d.prefs.modern);
            d.screen.closeCorner.doClick(0);
            assertFalse(d.host.isOpen());
            d.host.openFloating();
            assertEquals(expected, local(d));
        }
        try (Desktop d = new Desktop()) {
            d.prefs.modern = saved;
            d.view.setBounds(123, -100, 1600, 1000);
            modern(d, canvas, null);
            d.host.openDefault();
            assertEquals(expected, local(d));
            d.host.escape();
            d.prefs.preferFull = true;
            d.host.openDefault();
            assertEquals(d.view, d.shown);
            d.screen.bar.window.doClick(0);
            assertFalse(d.host.isOpen());
            assertEquals(saved, d.prefs.modern);
        }
    }

    @Test public void stretchedNativeAreaSurvivesGlobeReopenAndModeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.view.setSize(1600, 1000);
                Dimension logical = new Dimension(1280, 800);
                Rectangle nativeArea = new Rectangle(4, 6, 1065, 635);
                modern(d, logical, nativeArea);
                d.host.openFloating();
                assertEquals(MapPlacement.physical(nativeArea, logical, d.view), d.shown);
                d.screen.closeCorner.doClick(0);
                d.host.openDefault();
                d.screen.bar.window.doClick(0);
                assertEquals(d.view, d.shown);
                assertTrue(d.screen.closeCorner.isVisible());
                d.screen.closeCorner.doClick(0);
                assertFalse(d.host.visible);
                d.host.openFloating();
                assertEquals(MapPlacement.physical(nativeArea, logical, d.view), d.shown);
            }
        });
    }

    @Test public void aSmallerGameAndFullscreenKeepThePreferredFloatingBounds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.prefs.modern = "208:100:930:640";
                d.prefs.preferFull = true;
                d.host.resize.save = (key, value) -> fail("Unexpected bounds write " + key);
                modern(d);
                d.host.openDefault();
                assertEquals(d.view, d.shown);
                assertFalse(d.host.resize.canEdit());
                drag(d, 2, 2, 100, 60);
                assertEquals(d.view, d.shown);
                d.host.openFloating();
                Rectangle preferred = MapResize.decode(d.prefs.modern);
                assertEquals(preferred, local(d));
                d.view.setSize(765, 503);
                modern(d);
                assertEquals("too small for it: beside the chat and the inventory", new Dimension(550, 338), d.shown.getSize());
                d.view.setBounds(20, 40, 1530, 970);
                modern(d);
                assertEquals(preferred, local(d));
                d.screen.bar.window.doClick(0);
                assertEquals(d.view, d.shown);
                assertFalse(d.host.resize.canEdit());
                d.host.openFloating();
                assertEquals(preferred, local(d));
            }
        });
    }

    @Test public void fixedModeAndBackKeepsTheSavedWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.prefs.modern = "88:64:810:530";
                d.host.resize.save = (key, value) -> fail("Changing layouts saved " + key);
                modern(d);
                d.host.openFloating();
                assertEquals(MapResize.decode(d.prefs.modern), local(d));
                assertTrue(d.host.resize.canEdit());
                d.fixed();
                assertEquals(MapPlacement.physical(new Rectangle(4, 4, 512, 334), new Dimension(765, 503), d.view), d.shown);
                assertFalse(d.host.resize.canEdit());
                modern(d);
                assertEquals(MapResize.decode(d.prefs.modern), local(d));
            }
        });
    }

    @Test public void aStaleOrMissingNativeAreaStillLeavesTheChatAndInventoryClear() {
        for (Rectangle area : new Rectangle[]{null, new Rectangle(), new Rectangle(1280, 800), new Rectangle(0, 0, 1300, 600)}) {
            assertEquals(new Rectangle(1065, 635), MapLayout.resizable(1280, 800, area).area);
        }
        assertEquals(new Rectangle(4, 4, 512, 334), MapLayout.fixed(765, 503, null).area);
        // Another plugin can move the game on the canvas.
        assertEquals(new Rectangle(304, 64, 512, 334), MapLayout.fixed(1400, 900, new Rectangle(304, 64, 512, 334)).area);
    }
}
