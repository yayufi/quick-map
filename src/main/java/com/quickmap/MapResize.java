package com.quickmap;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Objects;
import java.util.function.BiConsumer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import static java.lang.Math.*;

/** Moves and resizes the floating window on the EDT. */
final class MapResize extends MouseAdapter {
    private static final int GRIP_HALF = 45;
    private static final Point MOVE = new Point();
    // Keep room for the right-hand controls and a usable map beside them.
    private static final int MIN_WIDTH = 480, MIN_HEIGHT = 280;

    private final BigWindow host;
    private JPanel frame;
    private boolean editable, overGrip;

    // Only the canvas and the pointer use desktop coordinates. All other bounds are relative
    // to the canvas, so a saved map follows RuneLite across monitors and negative origins.
    private Rectangle canvas, current, initial, preview;
    private String saved;
    private Point start, direction;
    BiConsumer<String, String> save = (key, value) -> {};

    MapResize(BigWindow host) {
        this.host = host;
    }

    private String stored() {
        return host.screen.config.mapModernBounds();
    }

    static Rectangle decode(String text) {
        if (text == null || text.isEmpty() || text.length() > 43) return null;
        String[] fields = text.split(":", -1);
        if (fields.length != 4) return null;
        try {
            Rectangle r = new Rectangle(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]),
                Integer.parseInt(fields[2]), Integer.parseInt(fields[3]));
            return r.x < 0 || r.y < 0 || r.isEmpty() ? null : r;
        } catch (NumberFormatException ignored) {
            // A malformed profile must not prevent the rest of the map from opening.
            return null;
        }
    }

    private static int clamp(int value, int minimum, int maximum) {
        return min(maximum, max(minimum, value));
    }

    /** Large enough to use, and inside the canvas. */
    static Rectangle fit(Rectangle canvas, Rectangle wanted) {
        int w = clamp(wanted.width, MIN_WIDTH, canvas.width);
        int h = clamp(wanted.height, MIN_HEIGHT, canvas.height);
        return new Rectangle(clamp(wanted.x, 0, canvas.width - w), clamp(wanted.y, 0, canvas.height - h), w, h);
    }

    /** Keep each opposite edge fixed while dragging. The zero vector represents the move grip. */
    static Rectangle drag(Rectangle canvas, Rectangle box, Point handle, int dx, int dy) {
        if (handle.equals(MOVE)) {
            return new Rectangle(clamp(box.x + dx, 0, canvas.width - box.width),
                clamp(box.y + dy, 0, canvas.height - box.height), box.width, box.height);
        }
        int left = box.x, top = box.y, right = left + box.width, bottom = top + box.height;
        if (handle.x < 0) left = clamp(left + dx, 0, max(0, right - MIN_WIDTH));
        if (handle.x > 0) right = clamp(right + dx, left + MIN_WIDTH, canvas.width);
        if (handle.y < 0) top = clamp(top + dy, 0, max(0, bottom - MIN_HEIGHT));
        if (handle.y > 0) bottom = clamp(bottom + dy, top + MIN_HEIGHT, canvas.height);
        return new Rectangle(left, top, right - left, bottom - top);
    }

    /** The window's bounds on the desktop: where the player left it if that fits, or else the game's space for one. */
    Rectangle place(Rectangle view, Rectangle base) {
        if (!editable || !view.equals(canvas)) {
            cancel();
            canvas = new Rectangle(view);
            if (!editable) {
                editable = true;
                listen(true);
            }
        }
        String text = stored();
        if (!Objects.equals(saved, text)) {
            cancel();
            saved = text;
        }
        Rectangle wanted = preview != null ? preview : decode(saved);
        // A spot that no longer fits is kept for when the game is that large again.
        if (wanted == null || !new Rectangle(view.getSize()).contains(wanted)) {
            wanted = new Rectangle(base.x - view.x, base.y - view.y, base.width, base.height);
        }
        current = fit(view, wanted);
        return new Rectangle(view.x + current.x, view.y + current.y, current.width, current.height);
    }

    boolean canEdit() {
        return editable && host.movable() && Objects.equals(saved, stored());
    }

    private void hoverGrip(boolean over) {
        if (overGrip == over) return;
        overGrip = over;
        if (frame != null) frame.repaint(0, 0, frame.getWidth(), BigWindow.TOP);
    }

    private void cancel() {
        start = null;
        hoverGrip(false);
        preview = null;
        if (frame != null) {
            frame.setCursor(null);
            frame.setToolTipText(null);
        }
    }

    void clear() {
        cancel();
        if (editable) listen(false);
        editable = false;
        current = null;
    }

    void attach(JPanel root) {
        if (frame != null) listen(false);
        cancel();
        frame = root;
        if (editable) listen(true);
    }

    /** Only the outer frame participates. The map keeps its normal pan and click behavior. */
    private void listen(boolean on) {
        if (frame == null) return;
        if (on) {
            frame.addMouseListener(this);
            frame.addMouseMotionListener(this);
        } else {
            frame.removeMouseListener(this);
            frame.removeMouseMotionListener(this);
        }
        frame.revalidate();
        frame.repaint();
    }

    private Point handle(MouseEvent event) {
        if (!canEdit() || frame == null || event.getComponent() != frame) return null;
        int x = event.getX(), y = event.getY(), w = frame.getWidth(), h = frame.getHeight();
        if (x < 0 || y < 0 || x >= w || y >= h) return null;
        if (y < BigWindow.TOP && abs(x - w / 2) <= GRIP_HALF) return MOVE;
        int dx = x < BigWindow.EDGE ? -1 : x >= w - BigWindow.EDGE ? 1 : 0;
        int dy = y < BigWindow.TOP ? -1 : y >= h - BigWindow.BOTTOM ? 1 : 0;
        return dx == 0 && dy == 0 ? null : new Point(dx, dy);
    }

    private static int cursor(Point p) {
        if (p.equals(MOVE)) return Cursor.MOVE_CURSOR;
        if (p.x == 0) return p.y < 0 ? Cursor.N_RESIZE_CURSOR : Cursor.S_RESIZE_CURSOR;
        if (p.y == 0) return p.x < 0 ? Cursor.W_RESIZE_CURSOR : Cursor.E_RESIZE_CURSOR;
        if (p.x < 0) return p.y < 0 ? Cursor.NW_RESIZE_CURSOR : Cursor.SW_RESIZE_CURSOR;
        return p.y < 0 ? Cursor.NE_RESIZE_CURSOR : Cursor.SE_RESIZE_CURSOR;
    }

    @Override public void mouseEntered(MouseEvent e) {
        if (start == null) mouseMoved(e);
    }

    @Override public void mouseMoved(MouseEvent e) {
        Point p = handle(e);
        hoverGrip(MOVE.equals(p));
        frame.setCursor(p == null ? null : Cursor.getPredefinedCursor(cursor(p)));
        frame.setToolTipText(p == null ? null
            : p.equals(MOVE) ? "Drag to move, Alt + right-click to reset" : "Drag to resize map");
    }

    @Override public void mouseExited(MouseEvent e) {
        if (start == null) {
            hoverGrip(false);
            e.getComponent().setCursor(null);
        }
    }

    /** Back to the game's own space for a map, which follows the game's size again until the next drag. */
    void reset() {
        if (!canEdit()) return;
        cancel();
        save.accept(QuickMapConfig.FLOATING_BOUNDS, "");
        host.place();
    }

    /** RuneLite's own gesture for putting an overlay back. */
    static boolean resets(MouseEvent e) {
        return e.getButton() == MouseEvent.BUTTON3 && e.isAltDown();
    }

    @Override public void mousePressed(MouseEvent e) {
        if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) return;
        Point p = handle(e);
        if (p == null || current == null) return;
        start = e.getLocationOnScreen();
        direction = p;
        initial = current;
        frame.setToolTipText(null);
    }

    @Override public void mouseDragged(MouseEvent e) {
        if (start == null) return;
        if (canEdit()) {
            int dx = e.getXOnScreen() - start.x, dy = e.getYOnScreen() - start.y;
            preview = drag(canvas, initial, direction, dx, dy);
        } else {
            cancel();
        }
        host.place();
    }

    @Override public void mouseReleased(MouseEvent e) {
        if (start == null && resets(e) && handle(e) != null) reset();
        if (start == null || !SwingUtilities.isLeftMouseButton(e)) return;
        Rectangle result = canEdit() && !e.isPopupTrigger() ? preview : null;
        cancel();
        if (result != null && !result.equals(initial)) {
            save.accept(QuickMapConfig.FLOATING_BOUNDS, result.x + ":" + result.y + ":" + result.width + ":" + result.height);
        }
        host.place();
    }

    void paint(Graphics graphics, int w) {
        if (!editable) return;
        int center = w / 2;
        graphics.setColor(MapBar.INK);
        graphics.fillRoundRect(center - GRIP_HALF, 1, GRIP_HALF * 2, 7, 5, 5);
        graphics.setColor(overGrip ? GameSkin.LIT : MapBar.BRONZE);
        graphics.drawRoundRect(center - GRIP_HALF, 1, GRIP_HALF * 2, 6, 5, 5);
        graphics.setColor(overGrip ? GameSkin.LIT : new Color(0xc6b48d));
        for (int i = -39; i <= 39; i += 6) {
            graphics.fillRect(center + i - 1, 3, 2, 3);
        }
    }
}
