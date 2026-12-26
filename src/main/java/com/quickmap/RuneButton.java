package com.quickmap;

import java.awt.*;
import javax.swing.*;

import static java.lang.Math.min;

/** A raised stone button in the game's style. The native Swing button model owns all input. */
class RuneButton extends JButton {
    private static final int BROWSE_ICON_SPACE = 34;
    String glyph;

    RuneButton(String text, String glyph) {
        super(text);
        putClientProperty("html.disable", true);
        this.glyph = glyph;
        setFont(GameSkin.BOLD);
        setFocusable(false);
        setBorderPainted(false);
        setContentAreaFilled(false);
        setOpaque(false);
        setRolloverEnabled(true);
        setForeground(GameSkin.WHITE);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    void describe(String tip) {
        if (tip.equals(getToolTipText())) return;
        setToolTipText(tip);
        getAccessibleContext().setAccessibleName(tip);
    }

    boolean hot() {
        return getModel().isRollover() && isEnabled();
    }

    boolean down() {
        return getModel().isPressed() && isEnabled();
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        int w = getWidth(), h = getHeight(), y = h / 2 + (down() ? 1 : 0);
        GameSkin.button(g, w, h, "CLOSE".equals(glyph), hot(), down(), isEnabled());
        GameSkin.crisp(g);
        Color front = !isEnabled() ? GameSkin.UNAVAILABLE : hot() ? Color.YELLOW : getForeground();
        g.setFont(getFont());
        FontMetrics fm = g.getFontMetrics();
        boolean wide = "BROWSE".equals(glyph);
        int extra = getText().isEmpty() ? 0 : wide ? BROWSE_ICON_SPACE : 22;
        String label = GameSkin.shorten(getText(), fm, w - extra - 8);
        int x = (w - fm.stringWidth(label) - extra) / 2;
        g.setColor(isEnabled() ? hot() ? GameSkin.LIT : GameSkin.BRASS : front);
        GameSkin.symbol(g, glyph, label.isEmpty() ? w / 2 : x + (wide ? 13 : 9), y, isEnabled(), hot(), min(w, h));
        GameSkin.text(g, label, x + extra, y, front);
        g.dispose();
    }
}
