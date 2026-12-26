package com.quickmap;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Exercise Swing's actual validation queue. Forcing recursive layouts between clicks
 * can hide stale bounds when a control belongs to a nested JScrollPane.
 */
public class IconInteractionTest {
    private static final class Fixture {
        final MapScreen screen = new MapScreen(mock(TileCache.class), new QuickMapConfig() {});
        final BigWindow host = new BigWindow(null, screen);
        final Window desktop = mock(Window.class);
        boolean mounted;
        // Only the native window is simulated. Swing walks up to a displayable
        // Window before it queues a validate root, even on a headless test machine.
        final JPanel root = new JPanel(new BorderLayout()) {
            @Override public boolean isValidateRoot() { return true; }
            @Override public Container getParent() {
                return mounted ? desktop : super.getParent();
            }
        };

        Fixture(boolean full) {
            when(desktop.isDisplayable()).thenReturn(true);
            when(desktop.isVisible()).thenReturn(true);
            when(desktop.getLocationOnScreen()).thenReturn(new Point());
            when(desktop.getLocation()).thenReturn(new Point());
            host.opened = full;
            BufferedImage image = new BufferedImage(14, 14, BufferedImage.TYPE_INT_ARGB);
            for (Layer group : Layer.values()) screen.icons.add(group, group.name(), () -> image);
            screen.icons.add(Layer.SHOPS, "Candle shop", () -> image);
            root.add(host.frame(), BorderLayout.CENTER);
            root.setSize(full ? 1421 : 842, full ? 559 : 358);
            root.addNotify();
            // Its accessibility support asks where it is on the screen, which this window has no answer to.
            for (var listener : screen.search.getComponentListeners()) screen.search.removeComponentListener(listener);
            mounted = true;
            screen.opened();
            root.validate();
        }

        void close() {
            mounted = false;
            root.removeNotify();
            screen.stop();
        }

        AbstractButton find(Container parent, String text) {
            for (Component c : parent.getComponents()) {
                if (c instanceof AbstractButton && text.equals(((AbstractButton)c).getText())) {
                    return (AbstractButton)c;
                }
                if (c instanceof Container) {
                    AbstractButton child = find((Container)c, text);
                    if (child != null) return child;
                }
            }
            return null;
        }

        void click(AbstractButton button) {
            assertNotNull(button);
            int x = button.getWidth()/2, y = button.getHeight()/2;
            assertTrue(button.getText(), x > 0 && y > 0);
            Point at = SwingUtilities.convertPoint(button, x, y, root);
            assertSame(button.getText(), button, SwingUtilities.getDeepestComponentAt(root, at.x, at.y));
            for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED}) {
                button.dispatchEvent(new MouseEvent(button, id, System.currentTimeMillis(),
                    id == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0,
                    x, y, at.x, at.y, 1, false, MouseEvent.BUTTON1));
            }
        }
    }

    private static void run(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
        // Let pending Swing events and validation callbacks run. No manual resize or layout.
        SwingUtilities.invokeAndWait(() -> {});
        SwingUtilities.invokeAndWait(() -> {});
    }

    @Test public void panelNavigationWithoutManualLayout() throws Exception {
        verifyNavigation(false);
    }

    @Test public void fullscreenNavigationWithoutManualLayout() throws Exception {
        verifyNavigation(true);
    }

    private void verifyNavigation(boolean full) throws Exception {
        AtomicReference<Fixture> holder = new AtomicReference<>();
        run(() -> holder.set(new Fixture(full)));
        Fixture ui = holder.get();
        MapScreen s = ui.screen;
        try {
            run(() -> ui.click(s.bar.icons));
            run(() -> {
                assertTrue(s.icons.isShowing());
                assertEquals(IconPanel.WIDTH, s.view.getX());
                ui.click(ui.find(s.icons.list, "DUNGEONS"));
            });
            run(() -> {
                assertEquals("DUNGEONS", s.icons.chosen);
                ui.click(ui.find(s.icons.list, "TRANSPORTS"));
            });
            run(() -> {
                assertEquals("TRANSPORTS", s.icons.chosen);
                ui.click(ui.find(s.icons.list, "TRANSPORTS"));
            });
            run(() -> {
                assertNull(s.icons.chosen);
                ui.click(s.bar.icons);
            });
            run(() -> {
                assertFalse(s.icons.isVisible());
                assertEquals(0, s.view.getX());
                ui.click(s.closeCorner);
            });
            run(() -> assertFalse(ui.host.opened));
        } finally {
            run(ui::close);
        }
    }
}
