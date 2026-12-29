package com.quickmap;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import net.runelite.client.util.ImageUtil;

/** The row of runes that a teleport spell takes, in its name box. */
final class SpellRunes {
    /** The size of our rune pictures, and the room after a picture and after its count. */
    static final int SIZE = 15, GAP = 3, SPACE = 9;

    private SpellRunes() {
    }

    static int width(FontMetrics metrics, int[] runes) {
        int width = 0;
        for (int i = 0; i < runes.length; i += 2) {
            width += (i == 0 ? 0 : SPACE) + SIZE + GAP + metrics.stringWidth("" + runes[i + 1]);
        }
        return width;
    }

    /** A picture and a count for each, side by side. {@code top} is the row's, and {@code height} its height. */
    static void paint(Graphics2D g, int[] runes, double left, double top, int height) {
        var metrics = g.getFontMetrics();
        int x = (int) Math.round(left), y = (int) Math.round(top);
        for (int i = 0; i < runes.length; i += 2) {
            var picture = PoiIcons.picture(runes[i]);
            if (picture != null) {
                var small = small(picture);
                g.drawImage(small, x + (SIZE - small.getWidth()) / 2, y + (height - small.getHeight()) / 2, null);
            }
            String count = "" + runes[i + 1];
            MapView.text(g, count, x + SIZE + GAP, y + (height - metrics.getHeight()) / 2.0 + metrics.getAscent());
            x += SIZE + GAP + metrics.stringWidth(count) + SPACE;
        }
    }

    /** The game's picture of an item we have none of our own for, without its empty border. */
    private static BufferedImage small(BufferedImage picture) {
        if (picture.getWidth() <= SIZE && picture.getHeight() <= SIZE) return picture;
        int x0 = picture.getWidth(), y0 = picture.getHeight(), x1 = -1, y1 = -1;
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                if (picture.getRGB(x, y) >>> 24 == 0) continue;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
        }
        if (x1 < 0) return picture.getSubimage(0, 0, 1, 1);
        int width = x1 - x0 + 1, height = y1 - y0 + 1;
        double scale = Math.min(1, (double) SIZE / Math.max(width, height));
        return ImageUtil.resizeImage(picture.getSubimage(x0, y0, width, height),
            Math.max(1, (int) (width * scale)), Math.max(1, (int) (height * scale)));
    }
}
