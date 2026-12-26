package com.quickmap;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.*;
import net.runelite.api.*;
import net.runelite.client.util.ImageUtil;

/** The runes that the map's teleport spells take, as the game's own spellbooks have them. */
final class SpellRunes {
    /** The kinds of teleport spells, in the order of the game's spellbooks. */
    private static final List<String> BOOKS =
        List.of("Standard spells", "Ancient spells", "Lunar spells", "Arceuus spells");
    /** Where a spell keeps an item it takes, and how many. RuneLite names only its other values. */
    private static final int[][] COSTS = {{365, 366}, {367, 368}, {369, 370}, {606, 607}};
    private static final int[] NONE = {};
    /** The size of our rune pictures, and the room after a picture and after its count. */
    static final int SIZE = 15, GAP = 3, SPACE = 9;

    private SpellRunes() {
    }

    /** Client thread only. A spell that the game no longer has just shows no runes. */
    static void read(Client client, Collection<MapData.Icon> icons) {
        var books = new ArrayList<Map<String, int[]>>();
        for (var icon : icons) {
            int book = BOOKS.indexOf(icon.kind);
            if (book < 0) continue;
            if (books.isEmpty()) {
                for (int spells : client.getEnum(EnumID.SPELLBOOKS).getIntVals()) books.add(book(client, spells));
            }
            if (book < books.size()) icon.poi.runes = runes(books.get(book), icon.poi.name);
        }
    }

    /** Each teleport in a spellbook with its items and counts. Home teleports take none. */
    private static Map<String, int[]> book(Client client, int spells) {
        var book = new HashMap<String, int[]>();
        for (int id : client.getEnum(spells).getIntVals()) {
            var spell = client.getItemDefinition(id);
            String name = spell.getStringValue(ParamID.SPELL_NAME);
            if (name == null || !name.contains("Teleport")) continue;
            var costs = new ArrayList<Integer>();
            for (int[] cost : COSTS) {
                int item = spell.getIntValue(cost[0]), count = spell.getIntValue(cost[1]);
                if (item > 0 && count > 0) Collections.addAll(costs, item, count);
            }
            if (!costs.isEmpty()) book.put(name, costs.stream().mapToInt(i -> i).toArray());
        }
        return book;
    }

    /** By the first word, as one spell can have two places: "Varrock GE teleport" is the game's "Varrock Teleport". */
    private static int[] runes(Map<String, int[]> book, String name) {
        String place = name.substring(0, name.indexOf(' ') + 1);
        return book.entrySet().stream().filter(e -> e.getKey().startsWith(place)).map(Map.Entry::getValue)
            .findFirst().orElse(NONE);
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
