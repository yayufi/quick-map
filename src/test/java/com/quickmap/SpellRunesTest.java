package com.quickmap;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.EnumID;
import net.runelite.api.ItemComposition;
import net.runelite.api.ParamID;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

public class SpellRunesTest {
    private static final int LAW = 563, AIR = 556, SOUL = 566, FIRE = 554, WATER = 555, BANANA = 1963;
    private final Client client = mock(Client.class);

    private void list(int id, int... values) {
        var list = mock(EnumComposition.class);
        when(list.getIntVals()).thenReturn(values);
        when(client.getEnum(id)).thenReturn(list);
    }

    private void spell(int id, String name, Map<Integer, Integer> values) {
        var spell = mock(ItemComposition.class);
        when(spell.getStringValue(ParamID.SPELL_NAME)).thenReturn(name);
        when(spell.getIntValue(anyInt())).thenAnswer(call -> values.getOrDefault(call.<Integer>getArgument(0), -1));
        when(client.getItemDefinition(id)).thenReturn(spell);
    }

    private static MapData.Icon icon(String kind, String name) {
        var icon = new MapData.Icon();
        icon.kind = kind;
        icon.poi = new Poi(PoiType.TELEPORT, name, null, null, null, new Needs("45 Magic", "", "", ""), null, null, "");
        return icon;
    }

    @Test public void eachTeleportHasTheRunesOfItsOwnSpellbook() {
        list(EnumID.SPELLBOOKS, 1, 2, 3, 4);
        list(1, 11, 12, 13, 14);
        list(2);
        list(3);
        list(4, 41);
        spell(11, "Camelot Home Teleport", Map.of());
        spell(12, "Camelot Teleport", Map.of(365, LAW, 366, 1, 367, AIR, 368, 5));
        spell(13, "Teleother Camelot", Map.of(365, SOUL, 366, 2));
        spell(14, "Ape Atoll Teleport",
            Map.of(365, LAW, 366, 2, 367, WATER, 368, 2, 369, FIRE, 370, 2, 606, BANANA, 607, 1));
        spell(41, "Ape Atoll Teleport", Map.of(365, LAW, 366, 2, 367, SOUL, 368, 2));
        var camelot = icon("Standard spells", "Camelot teleport");
        var bank = icon("Standard spells", "Camelot Bank teleport");
        var ape = icon("Standard spells", "Ape Atoll teleport");
        var other = icon("Arceuus spells", "Ape Atoll teleport");
        var gone = icon("Lunar spells", "Khazard teleport");
        var ring = icon("Fairy ring", "Fairy ring: DKR");
        SpellRunes.read(client, List.of(camelot, bank, ape, other, gone, ring));
        assertArrayEquals(new int[]{LAW, 1, AIR, 5}, camelot.poi.runes);
        assertArrayEquals(camelot.poi.runes, bank.poi.runes);
        assertArrayEquals(new int[]{LAW, 2, WATER, 2, FIRE, 2, BANANA, 1}, ape.poi.runes);
        assertArrayEquals(new int[]{LAW, 2, SOUL, 2}, other.poi.runes);
        assertEquals(0, gone.poi.runes.length);
        assertEquals(0, ring.poi.runes.length);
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
