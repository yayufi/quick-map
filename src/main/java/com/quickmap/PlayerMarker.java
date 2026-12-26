package com.quickmap;

import static java.awt.BasicStroke.*;
import static java.lang.Math.*;

import java.awt.*;
import java.awt.geom.*;

/** A flat arrow that points down at the local player, or from the view's edge towards one out of sight. */
class PlayerMarker {
    static final Color YELLOW = new Color(255, 214, 64);
    static final Font FONT = GameSkin.BOLD;
    private static final FontMetrics METRICS = new Canvas().getFontMetrics(FONT);

    /** {@code otherFloor}: drawn fainter. */
    static void paint(Graphics2D g, TextSprites text, double x, double y, double zoom, boolean otherFloor, int viewWidth) {
        // Larger where the whole world is in view. The border's tip touches the player's tile.
        fill(g, arrow(x, y - 3, PI / 2, zoom < 1 ? 11 : 9), otherFloor ? new Color(0xa89a68) : YELLOW);
        label(g, text, name(otherFloor), labelX(x, otherFloor, viewWidth), y + 8);
    }

    private static String name(boolean otherFloor) {
        return otherFloor ? "You (other floor)" : "You";
    }

    /** The room that the arrow and its label take. */
    static Rectangle2D box(double x, double y, boolean otherFloor, int viewWidth) {
        int width = METRICS.stringWidth(name(otherFloor)) + 4;
        var box = new Rectangle2D.Double(x - 13, y - 31, 26, 49);
        box.add(new Rectangle2D.Double(labelX(x, otherFloor, viewWidth) - width / 2.0, y + 4, width, 14));
        return box;
    }

    /** The words stay whole beside the view's edges. */
    private static double labelX(double x, boolean otherFloor, int viewWidth) {
        double half = METRICS.stringWidth(name(otherFloor)) / 2.0 + 3;
        return max(half, min(viewWidth - half, x));
    }

    private static void fill(Graphics2D source, Shape shape, Color color) {
        var g = (Graphics2D) source.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(4f, CAP_BUTT, JOIN_MITER, 3f));
        g.draw(shape);
        g.setColor(color);
        g.fill(shape);
        g.dispose();
    }

    /** Radius {@code r} round {@code (x, y)}; the party's markers and the route's ends draw with it too. */
    static Ellipse2D circle(double x, double y, double r) {
        return new Ellipse2D.Double(x - r, y - r, r * 2, r * 2);
    }

    /** Its tip at {@code (x, y)}, its head {@code half} wide to each side. */
    private static Shape arrow(double x, double y, double angle, int half) {
        int head = -half - 1, tail = -2 * half - 4, shaft = half / 2;
        var arrow = new Path2D.Double();
        arrow.moveTo(0, 0);
        arrow.lineTo(head, -half);
        arrow.lineTo(head, -shaft);
        arrow.lineTo(tail, -shaft);
        arrow.lineTo(tail, shaft);
        arrow.lineTo(head, shaft);
        arrow.lineTo(head, half);
        arrow.closePath();
        var at = AffineTransform.getTranslateInstance(x, y);
        at.rotate(angle);
        return at.createTransformedShape(arrow);
    }

    /** An arrow in the middle of its spot that points at a place, with its label behind it. */
    static final class Pointer {
        final double x, y;
        private final String label;
        private final double angle, labelX, labelY;

        Pointer(String label, double x, double y, double toX, double toY) {
            this.label = label;
            this.x = x;
            this.y = y;
            angle = atan2(toY - y, toX - x);
            labelX = x - cos(angle) * 24;
            labelY = y - sin(angle) * 24 + 4;
        }

        private Shape shape() {
            return arrow(x + cos(angle) * 13, y + sin(angle) * 13, angle, 9);
        }

        /** With a few spare pixels round the arrow and its label, for a comfortable click. */
        private RoundRectangle2D hit() {
            double width = METRICS.stringWidth(label);
            Rectangle2D bounds = shape().getBounds2D();
            bounds.add(new Rectangle2D.Double(labelX - width / 2, labelY - METRICS.getAscent() / 2.0, width, METRICS.getHeight()));
            return new RoundRectangle2D.Double(bounds.getX() - 4, bounds.getY() - 4,
                bounds.getWidth() + 8, bounds.getHeight() + 8, 8, 8);
        }

        Rectangle bounds() {
            return hit().getBounds();
        }

        RoundRectangle2D paint(Graphics2D g, TextSprites text, Color color) {
            fill(g, shape(), color);
            PlayerMarker.label(g, text, label, labelX, labelY);
            return hit();
        }
    }

    static void label(Graphics2D g, TextSprites text, String label, double cx, double top) {
        g.setFont(FONT);
        var metrics = g.getFontMetrics();
        text.draw(g, label, FONT, (float) (cx - metrics.stringWidth(label) / 2.0), (float) (top + metrics.getAscent() / 2.0),
            YELLOW);
    }
}
