package com.quickmap;

import com.google.gson.Gson;
import com.quickmap.plus.map.MapCatalog;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.swing.SwingUtilities;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.Test;

import static java.awt.event.MouseEvent.*;
import static org.junit.Assert.*;

public class MapTipsTest {
    private static final WorldPoint ARDOUGNE = new WorldPoint(2723, 3304, 0), PLATFORM = new WorldPoint(2780, 3271, 0);

    private static LocalMapIndex index() {
        // The whole surface, with every region where it is in the world.
        var surface = new ArrayList<int[]>();
        for (int x = 15; x < 64; x++) for (int y = 31; y < 65; y++) surface.add(new int[]{x, y, x, y});
        return LocalMapIndex.decode(
            Map.of(0, LocalMapIndexTest.title("Gielinor Surface", LocalMapIndexTest.packed(3222, 3218, 0)),
                4, LocalMapIndexTest.title("Braindeath Island", LocalMapIndexTest.packed(2144, 5101, 0))),
            Map.of(0, LocalMapIndexTest.squares(surface.toArray(new int[0][])),
                4, LocalMapIndexTest.squares(new int[]{33, 79, 33, 79})),
            Map.of(20, LocalMapIndexTest.icon(1104, 1504), 21, LocalMapIndexTest.icon(1077, 1474)),
            Map.of(), MapCatalog.load(new Gson()));
    }

    private static MapData.Icon at(LocalMapIndex index, WorldPoint point) {
        return index.data.icons.stream().filter(i -> point.equals(i.drawn)).findFirst().orElseThrow();
    }

    private static List<MapData.Icon> kind(LocalMapIndex index, String kind) {
        return index.data.icons.stream().filter(i -> kind.equals(i.toggle)).collect(Collectors.toList());
    }

    @Test public void fishingSpotsNameTheirFishAndCanBeSearchedByThem() {
        var index = index();
        var spot = at(index, new WorldPoint(2789, 3273, 0));
        assertEquals(List.of(spot.poi.name, "Shrimp, Anchovies, Sardine, Herring"), MapView.labelLines(spot.poi));
        assertFalse(index.data.search.find("anchovies", 5, h -> true).isEmpty());
    }

    @Test public void aLongListWrapsAndTheLevelComesLast() {
        var poi = new Poi(PoiType.GAME_ICON, "Hunter area", null, null, null, new Needs("41 Hunter", "", "", ""), null,
            null, "Horned graahk (41), Tropical wagtail (19), Wild kebbit (23)");
        assertEquals(List.of("Hunter area", "Horned graahk (41),", "Tropical wagtail (19),", "Wild kebbit (23)",
            "Level 41 Hunter"), MapView.labelLines(poi));
        var pipe = new Poi(PoiType.GAME_ICON, "Pipe (70 Agility)", null, null, null, new Needs("70 Agility", "", "", ""),
            null, null, "");
        assertEquals(List.of("Pipe (70 Agility)"), MapView.labelLines(pipe));
    }

    @Test public void teleportsAndAltarsAreOnTheMapWithTheirOwnPictures() {
        var index = index();
        var teleports = kind(index, "Standard spells");
        var varrock = teleports.stream().filter(i -> i.poi.name.equals("Varrock teleport")).findFirst().orElseThrow();
        assertEquals("25 Magic", varrock.poi.needs.skills);
        assertEquals(Layer.TELEPORTS, varrock.group);
        assertTrue(index.data.search.find("varrock teleport", 9, h -> true).stream().noneMatch(h -> h.label.startsWith("Varrock teleport")));
        // Three more are underground.
        assertEquals(13, kind(index, PoiType.RUNECRAFT_ALTAR.displayName).size());
        var pictures = new HashSet<Integer>();
        for (var icon : index.data.icons) if (icon.element >= MapTips.PICTURES) pictures.add(icon.element);
        for (int element : pictures) {
            var picture = MapTips.picture(element);
            assertEquals(15, picture.getWidth());
            assertTrue(Arrays.stream(picture.getRGB(0, 0, 15, 15, null, 0, 15)).anyMatch(pixel -> pixel >>> 24 != 0));
        }
    }

    /** Every place that a boat, cart or carpet goes to has an icon there to ring. */
    @Test public void everyDestinationIsAnIcon() {
        var index = index();
        int trips = 0;
        var missing = new TreeSet<String>();
        for (var icon : index.data.icons) {
            if (icon.poi.type != PoiType.TRANSPORT || icon.poi.links.isEmpty()) continue;
            trips++;
            var to = icon.poi.links.get(0);
            var end = MapView.shownOn(to.map, to.point);
            boolean found = index.data.icons.stream().anyMatch(i -> i.map == to.map
                && i.drawn.getX() == end.getX() && i.drawn.getY() == end.getY());
            if (!found) missing.add(icon.poi.name);
        }
        // Only the running game has these icons.
        assertEquals(Set.of("Ship to Ape Atoll", "Ship to Crandor", "Ship to Port Khazard", "Rowboat to Meiyerditch"),
            missing);
        assertTrue("trips: " + trips, trips >= 50);
    }

    @Test public void clickingABoatGoesToWhereItLeadsAndRingsTheIconThere() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var index = index();
            var view = untiled();
            var layer = new IconLayer(view, () -> 15);
            view.addOverlay(layer);
            view.hitLayers.add(layer);
            var boat = at(index, ARDOUGNE);
            var sprite = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < 225; i++) sprite.setRGB(i % 15, i / 15, 0xffbfbfbf);
            var old = GameIcons.ELEMENT_SPRITES.put(boat.element, sprite);
            try {
                assertEquals("Ship to Fishing Platform", boat.poi.name);
                view.setMaps(index.maps);
                view.setSize(500, 300);
                layer.setIcons(List.of(boat, at(index, PLATFORM)));
                view.showMap(index.maps.surface(), ARDOUGNE, 4);
                paint(view);
                var center = IconLayer.center(boat, view);
                var p = new Point((int) center.getX(), (int) center.getY());
                assertSame(boat.poi, view.iconAt(p));
                view.dispatchEvent(new MouseEvent(view, MOUSE_PRESSED, 1, BUTTON1_DOWN_MASK, p.x, p.y, 1, false, BUTTON1));
                view.dispatchEvent(new MouseEvent(view, MOUSE_RELEASED, 1, 0, p.x, p.y, 1, false, BUTTON1));
                assertEquals(PLATFORM.getX() + .5, view.targetX, 1);
                assertEquals(PLATFORM.getY() + .5, view.targetY, 1);
                assertEquals(4, view.targetZoom, 0);
                assertFalse(view.following());
                view.jumpOrAnimate(true, view.targetX, view.targetY, 4);
                paint(view);
                assertSame(at(index, PLATFORM).poi, view.entranceIcon());
            } finally {
                if (old == null) GameIcons.ELEMENT_SPRITES.remove(boat.element);
                else GameIcons.ELEMENT_SPRITES.put(boat.element, old);
                view.stop();
            }
        });
    }

    @Test public void anotherPluginsIconGetsTheRingAndNameInsteadOfATooltip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = untiled();
            var service = new AtlasService();
            service.config = new QuickMapConfig() {};
            service.worldMapPoints = new WorldMapPointManager();
            view.addWidget((g, w, h, bottom, clicks) -> service.paintMarks(view, g, clicks));
            try {
                view.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface", 2500, 2500, 3900, 3900, 3200, 3200, 0))));
                view.setSize(500, 300);
                view.showMap(view.map, new WorldPoint(3200, 3200, 0), 4);
                var icon = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
                for (int i = 0; i < 225; i++) icon.setRGB(i % 15, i / 15, Color.ORANGE.getRGB());
                service.worldMapPoints.add(WorldMapPoint.builder().worldPoint(new WorldPoint(3200, 3200, 0)).image(icon)
                    .tooltip("Charting spot<br><col=ff9040>Weather</col>").build());
                service.updateMarks();
                var plain = paint(view);
                var pin = view.controls.get(0);
                var p = new Point((int) pin.shape.getCenterX(), (int) pin.shape.getCenterY());
                view.dispatchEvent(new MouseEvent(view, MOUSE_MOVED, 1, 0, p.x, p.y, 0, false, NOBUTTON));
                var hovered = paint(view);
                assertNull(view.getToolTipText());
                var at = pin.shape.getBounds();
                assertTrue("ring", changed(plain, hovered, at.x - 3, at.y, 3, at.height) > 10);
                assertTrue("name", changed(plain, hovered, at.x, at.y + at.height + 5, at.width, 20) > 100);
            } finally {
                view.stop();
            }
        });
    }

    @Test public void noPlaceNameGoesUnderTheTips() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = untiled();
            view.setMaps(new BaseMaps(List.of(new BaseMap(0, "Surface", 2500, 2500, 3900, 3900, 3200, 3200, 0))));
            view.setSize(500, 300);
            view.showMap(view.map, new WorldPoint(3200, 3200, 0), 2);
            // At (70, 22) and, well below the tip, at (70, 82).
            var names = List.of(new MapData.Place(new WorldPoint(3155, 3232, 0), "Camelot Castle", "settlement"),
                new MapData.Place(new WorldPoint(3155, 3217, 0), "Camelot Castle", "settlement"));
            var plain = paint(view);
            view.setLabels(names);
            var named = paint(view);
            assertTrue(changed(plain, named, 0, 0, 180, 45) > 100);
            assertTrue(changed(plain, named, 0, 60, 180, 45) > 100);
            view.setLabels(List.of());
            view.router = point -> { };
            var tip = paint(view);
            assertTrue(changed(plain, tip, 0, 0, 180, 45) > 100);
            view.setLabels(names);
            var both = paint(view);
            assertEquals(0, changed(tip, both, 0, 0, 180, 45));
            assertTrue(changed(tip, both, 0, 60, 180, 45) > 100);
            view.stop();
        });
    }

    private static int changed(BufferedImage before, BufferedImage after, int left, int top, int w, int h) {
        int count = 0;
        for (int x = left; x < left + w; x++) {
            for (int y = top; y < top + h; y++) if (before.getRGB(x, y) != after.getRGB(x, y)) count++;
        }
        return count;
    }

    private static MapView untiled() {
        return new MapView(null, new QuickMapConfig() {}) {
            @Override void paintTiles(Graphics2D g) { }
        };
    }

    private static BufferedImage paint(MapView view) {
        var image = new BufferedImage(view.width(), view.height(), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            view.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }
}
