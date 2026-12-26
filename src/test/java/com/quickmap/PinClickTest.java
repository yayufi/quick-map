package com.quickmap;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.Test;

import static org.junit.Assert.*;

/** Use the real window layout and the map's mouse listeners, without a game or a tile service. */
public class PinClickTest {
    private static final int PIXEL = 0xff3399cc;

    @Test public void bottomRightQuestIconCanBeClickedInEitherView() throws Exception {
        exercise(false);
    }

    @Test public void offscreenClueArrowIsClickableAtTheBottomRightEdge() throws Exception {
        exercise(true);
    }

    private static void exercise(boolean offscreen) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapScreen screen = new MapScreen(null, new QuickMapConfig() {});
            BigWindow host = new BigWindow(null, screen);
            try {
                JPanel frame = host.frame();
                MapView view = screen.view;
                view.setMaps(new BaseMaps(List.of(new BaseMap(BaseMap.SURFACE, "Surface",
                    2700, 2700, 3700, 3700, 3200, 3200, BaseMap.SURFACE))));
                AtlasService service = new AtlasService();
                service.worldMapPoints = new WorldMapPointManager();
                view.addWidget((g, w, h, bottom, clicks) -> service.paintMarks(view, g, clicks));
                screen.opened();
                host.opened = true;
                for (Dimension size : new Dimension[]{new Dimension(480, 280), new Dimension(842, 366)}) {
                    host.floating = true;
                    frame.setSize(size);
                    layout(frame);
                    checkWithAndWithoutKey(frame, screen, service, offscreen);
                }
                host.floating = false;
                frame.setSize(1421, 559);
                layout(frame);
                checkWithAndWithoutKey(frame, screen, service, offscreen);
                assertTrue("A marker click must not exit full screen", host.opened);
            } finally {
                screen.stop();
            }
        });
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) {
            if (child instanceof Container) layout((Container) child);
        }
    }

    private static void checkWithAndWithoutKey(JPanel frame, MapScreen screen, AtlasService service, boolean offscreen) {
        Rectangle before = screen.view.getBounds();
        for (boolean key : new boolean[]{false, true}) {
            assertEquals(key, screen.icons.isVisible());
            clickMarker(frame, screen, service, offscreen, false);
            clickMarker(frame, screen, service, offscreen, true);
            screen.showIcons(!key);
            layout(frame);
        }
        assertEquals(before, screen.view.getBounds());
    }

    private static void clickMarker(JPanel frame, MapScreen screen, AtlasService service, boolean offscreen,
                                    boolean upperLeft) {
        MapView view = screen.view;
        int w = view.getWidth(), h = view.getHeight();
        assertFalse(screen.bar.clearRoute.isVisible());
        Rectangle terrain = SwingUtilities.convertRectangle(view.getParent(), view.getBounds(), frame);
        for (Component c : new Component[]{screen.bar, screen.icons}) {
            if (!c.isVisible()) continue;
            assertFalse("Control covers terrain at " + frame.getSize(),
                terrain.intersects(SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), frame)));
        }

        // At zoom 3 there are eight pixels per tile. A quest icon is just inside the corner.
        // The clue lies well beyond both edges, with the tip of its arrow anchored at the tile.
        view.jumpOrAnimate(true, 3200.5, 3200.5, 3);
        int dx = offscreen ? w / 8 : (w / 2 - 20) / 8;
        int dy = offscreen ? h / 8 : (h / 2 - 20) / 8;
        WorldPoint point = upperLeft ? new WorldPoint(3200 - dx, 3200 + dy, 0)
            : new WorldPoint(3200 + dx, 3200 - dy, 0);
        BufferedImage icon = new BufferedImage(21, offscreen ? 35 : 21, BufferedImage.TYPE_INT_ARGB);
        icon.setRGB(10, icon.getHeight() / 2, PIXEL);
        WorldMapPoint mark = new WorldMapPoint(point, icon);
        mark.setSnapToEdge(upperLeft || offscreen);
        if (offscreen) mark.setImagePoint(new net.runelite.api.Point(10, 35));
        service.worldMapPoints.add(mark);
        service.updateMarks();
        // The map must snapshot markers without mutating or removing them.
        int[] seen = {0};
        service.worldMapPoints.removeIf(p -> { if (p == mark) seen[0]++; return false; });
        assertEquals(1, seen[0]);
        service.worldMapPoints.remove(mark);

        BufferedImage layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = layer.createGraphics();
        try {
            view.paintPins(graphics);
        } finally {
            graphics.dispose();
        }
        assertEquals(1, view.controls.size());
        Rectangle hit = view.controls.get(0).shape.getBounds();
        assertTrue(new Rectangle(w, h).contains(hit));
        if (upperLeft) assertTrue(hit.x < w / 2 && hit.y < h / 2);
        else assertTrue(hit.x > w / 2 && hit.y > h / 2);
        Point center = new Point((int) hit.getCenterX(), (int) hit.getCenterY());
        assertEquals(PIXEL, layer.getRGB(center.x, center.y));
        Point onFrame = SwingUtilities.convertPoint(view, center, frame);
        Component recipient = SwingUtilities.getDeepestComponentAt(frame, onFrame.x, onFrame.y);
        assertSame("Marker intercepted at " + onFrame, view, recipient);
        // Shift-click must send the original quest or clue tile, even when pinned at the edge.
        WorldPoint[] routed = {null};
        view.router = tile -> routed[0] = tile;
        for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) {
            recipient.dispatchEvent(new MouseEvent(recipient, id, 1, MouseEvent.SHIFT_DOWN_MASK,
                center.x, center.y, onFrame.x, onFrame.y, 1, false, MouseEvent.BUTTON1));
        }
        assertEquals(point, routed[0]);
        assertEquals(3200.5, view.centerX, 0);
        assertEquals(3200.5, view.centerY, 0);
        view.router = null;
        for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) {
            int modifiers = id == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0;
            recipient.dispatchEvent(new MouseEvent(recipient, id, System.currentTimeMillis(), modifiers,
                center.x, center.y, onFrame.x, onFrame.y, 1, false, MouseEvent.BUTTON1));
        }
        assertEquals(point.getX() + .5, view.centerX, 0);
        assertEquals(point.getY() + .5, view.centerY, 0);
        assertFalse(screen.bar.clearRoute.isVisible());
    }
}
