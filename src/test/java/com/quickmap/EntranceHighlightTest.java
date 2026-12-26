package com.quickmap;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

import static org.junit.Assert.*;

public class EntranceHighlightTest {
    private static int[] render(MapView view, IconLayer icons) {
        var canvas = new BufferedImage(view.width(), view.height(), BufferedImage.TYPE_INT_ARGB);
        var g = canvas.createGraphics();
        try {
            view.findEntrance();
            icons.paint(g, view);
        } finally { g.dispose(); }
        return canvas.getRGB(0, 0, view.width(), view.height(), null, 0, view.width());
    }

    private interface Check {
        void run(MapView view, IconLayer layer, MapData.Icon icon, Point center) throws Exception;
    }

    /** Leaves the Tombs of Amascut for its entrance on the pyramid. */
    private static void atTheEntrance(Check check) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE,
                com.quickmap.plus.map.MapCatalog.load(new com.google.gson.Gson()));
            var view = new MapView(null, new QuickMapConfig() {});
            var layer = new IconLayer(view, () -> 15);
            view.addOverlay(layer);
            view.hitLayers.add(layer);
            var anchor = new WorldPoint(3358, 2711, 1);
            var icon = index.data.icons.stream().filter(i -> i.drawn.equals(anchor)).findFirst().orElseThrow();
            var sprite = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
            for (int x = 4; x < 11; x++) for (int y = 4; y < 11; y++) sprite.setRGB(x, y, 0xffbfbfbf);
            var old = GameIcons.ELEMENT_SPRITES.put(icon.element, sprite);
            try {
                view.setMaps(index.maps);
                view.setSize(500, 300);
                layer.setIcons(List.of(icon));
                var raid = new WorldPoint(3936, 5408, 0);
                view.setPlayer(raid, MapContext.resolve(index.maps, raid, null));
                view.viewEntrance();
                var at = IconLayer.center(icon, view);
                check.run(view, layer, icon, new Point((int) at.getX(), (int) at.getY()));
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                if (old == null) GameIcons.ELEMENT_SPRITES.remove(icon.element);
                else GameIcons.ELEMENT_SPRITES.put(icon.element, old);
                view.stop();
            }
        });
    }

    @Test public void theEntranceLooksExactlyLikeAHoverAndHonorsFilters() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            var marked = render(view, layer);
            assertSame(icon.poi, view.entranceIcon());
            assertNull(view.selected());
            view.setIconsOff(java.util.Set.of(icon.toggle));
            for (int pixel : render(view, layer)) assertEquals(0, pixel);
            assertNull(view.entranceIcon());
            view.setIconsOff(java.util.Set.of());
            view.select(null);
            var normal = render(view, layer);
            assertNull(view.entranceIcon());
            assertFalse(java.util.Arrays.equals(normal, marked));
            view.hovered = icon.poi;
            assertArrayEquals(render(view, layer), marked);
        });
    }

    @Test public void hoveringItAndMovingOffEndsTheHighlight() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            render(view, layer);
            var away = new Point(5, 150);
            view.updateHover(away);
            assertNotNull("Moving elsewhere first keeps it", view.entrance);
            view.updateHover(center);
            assertSame(icon.poi, view.hovered);
            assertNotNull(view.entrance);
            view.updateHover(away);
            assertNull(view.entrance);
            assertNull(view.hovered);
        });
    }

    @Test public void anIconAFewTilesFromTheWayOutIsFoundButNotAFartherOne() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            assertSame(icon.poi, layer.entranceNear(icon.drawn.dx(3), false, view));
            assertNull(layer.entranceNear(icon.drawn.dx(9), false, view));
        });
    }

    @Test public void aSpotWithoutAnIconIsRingedAndNamedLikeOne() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            var marked = render(view, layer);
            layer.setIcons(List.of());
            view.showLocation(icon.map, icon.drawn, "Tombs of Amascut");
            var ring = render(view, layer);
            assertEquals("Tombs of Amascut", view.entranceIcon().name);
            assertEquals(center.x, layer.iconCenter(view.entranceIcon(), view).getX(), 1);
            assertTrue("The label stands where an icon's does", layer.labelAnchor(view.entranceIcon(), view).getY() > center.y);
            int pixels = 0;
            for (int pixel : ring) if (pixel != 0) pixels++;
            assertTrue("A ring and nothing else, not " + pixels, pixels > 40 && pixels < 400);
            assertEquals("The spot itself stays clear", 0, ring[center.y * view.width() + center.x]);
            assertNotEquals(0, marked[center.y * view.width() + center.x]);
            // It ends like any other highlight.
            view.updateHover(center);
            assertNotNull(view.entrance);
            assertNull("There is nothing to click", view.hovered);
            view.updateHover(new Point(5, 150));
            assertNull(view.entrance);
        });
    }

    @Test public void aSearchedPlaceIsRingedEvenWhileItsIconIsHidden() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            view.highlight(icon.poi, icon.drawn);
            var shown = render(view, layer);
            assertSame(icon.poi, view.entranceIcon());
            view.setIconsOff(java.util.Set.of(icon.toggle));
            view.highlight(icon.poi, icon.drawn);
            var hidden = render(view, layer);
            assertSame(icon.poi, view.entranceIcon());
            assertFalse(java.util.Arrays.equals(shown, hidden));
            assertEquals(0, hidden[center.y * view.width() + center.x]);
        });
    }

    @Test public void aRingedSpotIsNamedAfterTheDungeon() {
        var surface = new BaseMap(BaseMap.SURFACE, "Gielinor Surface", 0, 0, 1, 1, 0, 0, BaseMap.SURFACE);
        var moles = new BaseMap(13, "Mole Hole", 0, 0, 1, 1, 0, 0, 13);
        var at = new WorldPoint(1, 1, 0);
        java.util.function.BiFunction<String, BaseMap, Poi> door = (name, to) ->
            new Poi(PoiType.MAP_LINK, name, at, null, null, Needs.NONE, null, to, null);
        assertEquals("Mole Hole", MapView.arrivalName(door.apply("Mole Hole", moles), surface));
        assertEquals("Mole Hole", MapView.arrivalName(door.apply("Gielinor Surface", surface), moles));
        assertEquals("Crypt", MapView.arrivalName(door.apply("Surface via Crypt", surface), moles));
        assertEquals("Crypt", MapView.arrivalName(door.apply("Crypt (Mole Hole)", moles), surface));
        assertEquals("Mole Hole", MapView.arrivalName(null, moles));
    }

    /** White Knights' Castle Crypt has an exit on a water source. */
    @Test public void anotherIconOnTheWayOutIsNotAnEntrance() throws Exception {
        atTheEntrance((view, layer, icon, center) -> {
            var water = new MapData.Icon();
            water.element = icon.element;
            water.location = icon.location;
            water.drawn = icon.drawn;
            water.map = icon.map;
            water.kind = water.toggle = "Water source";
            water.group = icon.group;
            water.poi = new Poi(PoiType.GAME_ICON, "Water source", icon.location, icon.map, null, Needs.NONE, null, null, null);
            layer.setIcons(List.of(water));
            assertNull(layer.entranceNear(icon.drawn, false, view));
            assertSame("A listed place is marked by its own icon", water.poi, layer.entranceNear(icon.drawn, true, view));
            layer.setIcons(List.of(water, icon));
            assertSame(icon.poi, layer.entranceNear(icon.drawn, false, view));
        });
    }

    @Test public void theNameStaysReadableAtTheSidesThenLeavesWithItsIcon() {
        assertEquals(195, MapView.labelLeft(250, 100, 500), 0);
        assertEquals("Held in view", 2, MapView.labelLeft(5, 100, 500), 0);
        assertEquals(388, MapView.labelLeft(495, 100, 500), 0);
        double previous = 2;
        for (int x = 0; x >= -115; x--) {
            double left = MapView.labelLeft(x, 100, 500);
            assertTrue("No jumps", Math.abs(left - previous) <= 1);
            previous = left;
        }
        assertTrue(MapView.labelLeft(-115, 100, 500) + 110 < 0);
        assertEquals(388, MapView.labelLeft(500, 100, 500), 0);
        assertTrue(MapView.labelLeft(615, 100, 500) > 500);
    }
}
