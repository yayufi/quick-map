package com.quickmap;

import static com.quickmap.MapBar.*;
import java.awt.*;
import javax.swing.*;
import javax.swing.plaf.basic.*;

/** The scroll bars of the map's key and search results. */
final class ScrollSkin {
    private static final Color WOOD = new Color(0x594f3e);
    private static final Color LIP = new Color(0x897c63), EDGE = new Color(0x15120e);

    /** One-pixel bevels leave enough room even on the small stepper arrows. */
    private static void bevel(Graphics g, int w, int h, boolean inset, boolean hot) {
        g.setColor(EDGE);
        g.drawRect(0, 0, w - 1, h - 1);
        g.setColor(inset ? INK : hot ? BRONZE : LIP);
        g.drawLine(1, 1, w - 2, 1);
        g.drawLine(1, 1, 1, h - 2);
        g.setColor(inset ? hot ? BRONZE : LIP : INK);
        g.drawLine(1, h - 2, w - 2, h - 2);
        g.drawLine(w - 2, 1, w - 2, h - 2);
        g.setColor(inset ? hot ? SHADE : INK : hot ? LIP : WOOD);
        g.fillRect(2, 2, w - 4, h - 4);
    }

    private static JButton arrow(int direction) {
        var arrow = new BasicArrowButton(direction) {
            @Override public void paint(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    int w = getWidth(), h = getHeight();
                    GameSkin.crisp(g);
                    var model = getModel();
                    boolean down = model.isPressed() && model.isArmed();
                    int offset = down ? 1 : 0;
                    bevel(g, w, h, down, model.isRollover());
                    g.translate(w / 2 + offset, h / 2 + offset);
                    // Start with the downward arrow used by the game's dropdown, then turn it as needed.
                    g.rotate((getDirection() - SOUTH) * Math.PI / 4);
                    int r = Math.max(1, Math.min(5, (Math.min(w, h) - 4) / 2));
                    g.setColor(!model.isEnabled() ? SHADE : down ? GOLD : EDGE);
                    g.fillRect(-1, -r, 3, r + 1);
                    for (int i = 0; i <= r; i++) {
                        g.drawLine(i - r, i, r - i, i);
                    }
                } finally {
                    g.dispose();
                }
            }
        };
        arrow.setRolloverEnabled(true);
        return arrow;
    }

    static void scrollBar(JScrollBar bar) {
        bar.setUI(new BasicScrollBarUI() {
            @Override protected JButton createDecreaseButton(int direction) { return arrow(direction); }
            @Override protected JButton createIncreaseButton(int direction) { return arrow(direction); }

            @Override protected void configureScrollBarColors() {
                trackColor = INK;
                trackHighlightColor = SHADE;
                thumbColor = WOOD;
                thumbDarkShadowColor = SHADE;
                thumbHighlightColor = BRONZE;
                thumbLightShadowColor = WOOD;
            }
        });
        bar.setUnitIncrement(16);
    }
}
