package com.quickmap;

import java.awt.Dimension;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

public class NoticeControlsTest {
    @Test public void aNoticeSwapsFloorAndZoomForItsButtonAndBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (Dimension size : new Dimension[]{new Dimension(1210, 726), new Dimension(502, 316), new Dimension(338, 485)}) {
                var screen = new MapScreen(null, new QuickMapConfig() {});
                var host = new BigWindow(null, screen);
                var bar = screen.bar;
                screen.setSize(size);
                // Use real Swing validation. Forcing layout of every child hides stale bounds.
                screen.addNotify();
                try {
                    screen.opened();
                    screen.validate();
                    var field = screen.search.getBounds();
                    var region = bar.region.getBounds();
                    var plus = bar.zoomIn.getBounds();
                    assertTrue(field.width > 60);
                    screen.view.setPlayer(new WorldPoint(3279, 5238, 0),
                        new MapContext("Chambers of Xeric", null, false, false, -1, null, null));
                    screen.validate();
                    assertTrue(bar.browse.isShowing());
                    assertFalse(bar.up.isShowing() || bar.zoomIn.isShowing());
                    assertTrue(bar.browse.getWidth() >= 130 && bar.browse.getX() + 130 <= bar.window.getX());
                    screen.view.setPlayer(new WorldPoint(3200, 3200, 0));
                    screen.validate();
                    assertTrue(bar.up.isShowing() && bar.zoomIn.isShowing());
                    assertFalse(bar.browse.isShowing());
                    assertEquals(field, screen.search.getBounds());
                    assertEquals(region, bar.region.getBounds());
                    assertEquals(plus, bar.zoomIn.getBounds());
                } finally {
                    screen.removeNotify();
                    host.dispose();
                    screen.stop();
                }
            }
        });
    }
}
