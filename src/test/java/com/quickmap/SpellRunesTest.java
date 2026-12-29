package com.quickmap;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import org.junit.Test;

import static org.junit.Assert.*;

public class SpellRunesTest {
    private static final int LAW = 563, AIR = 556, SOUL = 566, FIRE = 554, WATER = 555, BANANA = 1963;

    @Test public void everyTeleportSpellHasItsRunes() {
        var runes = new HashMap<String, int[]>();
        MapTips.icons((kind, tip) -> {
            if (kind.endsWith(" spells")) runes.put(kind + ": " + tip.name, tip.runes);
            else assertEquals(kind, 0, tip.runes.length);
        });
        assertEquals(40, runes.size());
        runes.forEach((name, items) -> {
            assertTrue(name, items.length >= 4 && items.length % 2 == 0);
            assertEquals(name, LAW, items[0]);
            for (int i = 1; i < items.length; i += 2) assertTrue(name, items[i] > 0);
        });
        assertArrayEquals(new int[]{LAW, 1, AIR, 5}, runes.get("Standard spells: Camelot teleport"));
        assertArrayEquals(new int[]{LAW, 2, WATER, 2, FIRE, 2, BANANA, 1}, runes.get("Standard spells: Ape Atoll teleport"));
        assertArrayEquals(new int[]{LAW, 2, SOUL, 2, 565, 2}, runes.get("Arceuus spells: Ape Atoll teleport"));
    }

    @Test public void theMapsTeleportsKeepTheirRunes() {
        var teleport = MapTipsTest.kind(MapTipsTest.index(), "Standard spells").stream()
            .filter(icon -> icon.poi.name.equals("Camelot teleport")).findFirst().orElseThrow();
        assertArrayEquals(new int[]{LAW, 1, AIR, 5}, teleport.poi.runes);
    }

    @Test public void theRowDrawsAPictureAndACountForEachRune() {
        var image = new BufferedImage(200, 30, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        g.setFont(MapView.LABEL_FONT);
        g.setColor(Color.WHITE);
        int[] runes = {LAW, 1, AIR, 5};
        SpellRunes.paint(g, runes, 5, 5, 19);
        int width = SpellRunes.width(g.getFontMetrics(), runes);
        g.dispose();
        int second = 5 + SpellRunes.width(image.createGraphics().getFontMetrics(MapView.LABEL_FONT), new int[]{LAW, 1})
            + SpellRunes.SPACE;
        assertArrayEquals(pixels(PoiIcons.picture(LAW), 0, 0), pixels(image, 5, 7));
        assertArrayEquals(pixels(PoiIcons.picture(AIR), 0, 0), pixels(image, second, 7));
        for (int y = 0; y < 30; y++) for (int x = 5 + width; x < 200; x++) assertEquals(0, image.getRGB(x, y));
    }

    private static int[] pixels(BufferedImage image, int x, int y) {
        return Arrays.stream(image.getRGB(x, y, SpellRunes.SIZE, SpellRunes.SIZE, null, 0, SpellRunes.SIZE))
            .map(pixel -> pixel >>> 24 == 0 ? 0 : pixel).toArray();
    }
}
