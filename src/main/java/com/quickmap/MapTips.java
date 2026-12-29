package com.quickmap;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.util.ImageUtil;

/**
 * What RuneLite's World Map plugin knows about the map's icons: the fish, rocks and creatures at each spot, the levels
 * needed, where a boat goes, and the teleports and altars that the game's own map leaves out.
 */
final class MapTips {
    /** Our own pictures use element ids that the game never reaches. */
    static final int PICTURES = 1 << 20;
    private static final int CELL = 15, COLUMNS = 12;
    /** A few tips aren't on a known landmark. The game's icon can be this far from them. */
    private static final int REACH = 3;

    static final class Tip {
        final int category, x, y;
        final String name, detail;
        final Needs needs;
        /** The icon where a boat, cart or carpet arrives, or null. */
        final WorldPoint target;
        /** One of our own pictures, or -1. */
        final int element;
        /** What a teleport spell takes, as item, count, item, count. */
        final int[] runes;

        private Tip(int category, String x, String y, String name, String detail, String level, String target,
            String picture, String runes) {
            this.category = category;
            this.x = Integer.parseInt(x);
            this.y = Integer.parseInt(y);
            this.name = name;
            this.detail = detail;
            needs = level.isEmpty() ? Needs.NONE : new Needs(level, "", "", "");
            String[] to = target.split(" ");
            this.target = to.length < 2 ? null : new WorldPoint(Integer.parseInt(to[0]), Integer.parseInt(to[1]), 0);
            element = picture.isEmpty() ? -1 : PICTURES + Integer.parseInt(picture);
            this.runes = runes.isEmpty() ? new int[0] : Arrays.stream(runes.split(" ")).mapToInt(Integer::parseInt).toArray();
        }
    }

    private final Map<List<Integer>, Tip> landmarks = new HashMap<>();
    private final List<Tip> loose = new ArrayList<>();

    MapTips() {
        read("map-tips.tsv", row -> {
            int map = Integer.parseInt(row[0]);
            var tip = new Tip(Integer.parseInt(row[3]), row[1], row[2], row[4], row[5], row[6], row[7], row[8], "");
            if (map < 0) loose.add(tip);
            else landmarks.put(List.of(map, tip.x, tip.y, tip.category), tip);
        });
    }

    /** For a row of the landmark index, before the map is projected. */
    Tip landmark(int map, int x, int y, int category) {
        return landmarks.get(List.of(map, x, y, category));
    }

    /** For an icon that only the game knows, by where the map draws it or where it is. */
    Tip near(int category, WorldPoint... places) {
        for (Tip tip : loose) {
            for (WorldPoint at : places) {
                if (tip.category == category && Math.max(Math.abs(at.getX() - tip.x), Math.abs(at.getY() - tip.y)) <= REACH) {
                    return tip;
                }
            }
        }
        return null;
    }

    /** Icons that the game's map doesn't have, each with its kind. */
    static void icons(BiConsumer<String, Tip> each) {
        read("map-icons.tsv", row -> each.accept(row[2], new Tip(-1, row[0], row[1], row[3], row[4], row[5], "", row[6],
            row.length > 7 ? row[7] : "")));
    }

    private static void read(String file, Consumer<String[]> row) {
        try {
            MapRows.rows(MapTips.class.getResourceAsStream("data/" + file), -1, row);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** RuneLite's teleport, altar and rooftop course icons, side by side. */
    private static final class Sheet {
        static final BufferedImage ALL = ImageUtil.loadImageResource(MapTips.class, "teleports.png");
    }

    static BufferedImage picture(int element) {
        int cell = element - PICTURES;
        return Sheet.ALL.getSubimage(cell % COLUMNS * CELL, cell / COLUMNS * CELL, CELL, CELL);
    }
}
