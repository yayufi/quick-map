package com.quickmap;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.*;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

/** The key of icons and the marks that it puts on the map. */
public class IconPanelTest {
    private static final BaseMap SURFACE = new BaseMap(0, "Gielinor Surface", 2500, 2500, 3900, 3900, 3200, 3200, 0);

    private static final class Profile implements QuickMapConfig {
        boolean quests = true, done = true;
        @Override public boolean quests() { return quests; }
        @Override public boolean completedQuests() { return done; }
    }

    private static Poi quest(String name, int x, int y, int floor) {
        return new Poi(PoiType.QUEST_START, name, new WorldPoint(x, y, floor), SURFACE, null, Needs.NONE, null, null, null);
    }

    private static Poi bank() {
        return new Poi(PoiType.BANK, "Bank", new WorldPoint(3205, 3205, 0), SURFACE, null, Needs.NONE, null, null, null);
    }

    private static MapData data(List<Poi> pois) {
        return new MapData(pois, Set.of(), List.of(), List.of(), List.of(), new KindIndex(List.of()), new SearchIndex(List.of()));
    }

    private static void onMap(List<Poi> pois, QuickMapConfig config, Consumer<MapScreen> test) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(mock(TileCache.class), config);
            new BigWindow(null, screen);
            try {
                screen.setSize(828, 440);
                screen.setData(new BaseMaps(List.of(SURFACE)), data(pois));
                screen.view.setPlayer(new WorldPoint(3200, 3200, 0));
                screen.view.jumpOrAnimate(true, 3200.5, 3200.5, 2);
                layout(screen);
                test.accept(screen);
            } finally {
                screen.view.windowControls.dispose();
                screen.stop();
            }
        });
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) if (child instanceof Container) layout((Container) child);
    }

    private static void paint(MapScreen screen) {
        var image = new BufferedImage(screen.getWidth(), screen.getHeight(), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try { screen.view.paint(g); } finally { g.dispose(); }
    }

    private static List<IconPanel.Row> rows(IconPanel key) {
        var rows = new ArrayList<IconPanel.Row>();
        for (var c : key.list.getComponents()) if (c instanceof IconPanel.Row) rows.add((IconPanel.Row) c);
        return rows;
    }

    private static IconPanel.Row row(MapScreen screen, String name) {
        return rows(screen.icons).stream().filter(r -> r.getText().equals(name)).findFirst().orElseThrow();
    }

    private static Set<String> marked(MapScreen screen) {
        paint(screen);
        return screen.view.marks.stream().map(m -> m.poi.name).collect(Collectors.toSet());
    }

    @Test public void choosingAKindMarksAllOfItUntilItIsClickedAgain() throws Exception {
        onMap(List.of(quest("One", 3190, 3200, 0), quest("Two", 3210, 3200, 0), quest("Above", 3200, 3190, 1), bank()),
            new Profile(), screen -> {
                assertEquals(0, screen.view.getX());
                assertTrue(marked(screen).isEmpty());
                screen.bar.icons.doClick(0);
                layout(screen);
                assertEquals(new Rectangle(0, 0, 172, 404), screen.icons.getBounds());
                assertEquals(172, screen.view.getX());
                row(screen, "Quest start").doClick(0);
                assertEquals(Set.of("One", "Two", "Above"), marked(screen));
                assertNull("Nothing is selected in yellow", screen.view.selected());
                // It stays while the key is closed, and its button tells so.
                screen.bar.icons.doClick(0);
                layout(screen);
                assertFalse(screen.icons.isVisible());
                assertTrue(screen.bar.icons.isSelected());
                assertEquals(3, marked(screen).size());
                screen.view.jumpOrAnimate(true, 3200.5, 3200.5, -4);
                assertEquals("Also far out, where the map would drop some", 3, marked(screen).size());
                screen.bar.icons.doClick(0);
                row(screen, "Quest start").doClick(0);
                assertTrue(marked(screen).isEmpty());
                screen.bar.icons.doClick(0);
                assertFalse(screen.bar.icons.isSelected());
            });
    }

    @Test public void aLabelOnTheMapUnmarksInOneClickAndClosingTheMapDoesToo() throws Exception {
        onMap(List.of(quest("One", 3190, 3200, 0), bank()), new Profile(), screen -> {
            var label = screen.marked;
            var host = screen.view.windowControls;
            assertFalse(label.isVisible());
            for (int[] size : new int[][]{{502, 316}, {306, 176}, {1200, 700}}) {
                host.opened = true;
                screen.setSize(size[0], size[1]);
                screen.setRouteClear(() -> {});
                screen.view.panBy(40, 0);
                screen.showIcons(true);
                row(screen, "Quest start").doClick(0);
                screen.showIcons(false);
                layout(screen);
                assertTrue(label.isVisible());
                assertEquals("Quest start", label.getText());
                for (var other : new RuneButton[]{screen.closeCorner, screen.bar.centre, screen.bar.clearRoute}) {
                    assertFalse(other.isVisible() && other.getBounds().intersects(label.getBounds()));
                }
                assertEquals("The tips move below it", 36, screen.view.tipsTop);
                assertSame(label, SwingUtilities.getDeepestComponentAt(screen, label.getX() + 9, label.getY() + 9));
                label.doClick(0);
                assertFalse(label.isVisible());
                assertNull(screen.icons.chosen);
                assertTrue(marked(screen).isEmpty());
                assertFalse(screen.bar.icons.isSelected());
                assertEquals(0, screen.view.tipsTop);
            }
            screen.showIcons(true);
            row(screen, "Bank").doClick(0);
            assertEquals("Bank", label.getText());
            host.escape();
            assertNull(screen.icons.chosen);
            assertFalse(label.isVisible());
            assertTrue(marked(screen).isEmpty());
        });
    }

    @Test public void marksFollowNewMapDataAndOnlyOneKindIsMarked() throws Exception {
        var bank = bank();
        onMap(List.of(quest("One", 3190, 3200, 0), bank), new Profile(), screen -> {
            screen.showIcons(true);
            row(screen, "Quest start").doClick(0);
            row(screen, "Bank").doClick(0);
            assertEquals(Set.of("Bank"), marked(screen));
            row(screen, "Quest start").doClick(0);
            screen.setData(new BaseMaps(List.of(SURFACE)), data(List.of(quest("Newer", 3192, 3200, 0))));
            screen.view.jumpOrAnimate(true, 3200.5, 3200.5, 2);
            assertEquals(Set.of("Newer"), marked(screen));
        });
    }

    @Test public void zoomedOutToTheWorldOnlyTheMarkedKindStays() throws Exception {
        onMap(List.of(quest("One", 2700, 3200, 0), quest("Two", 3700, 3600, 2), bank()), new Profile(), screen -> {
            var view = screen.view;
            org.mockito.Mockito.when(view.tiles.hasPictures(SURFACE)).thenReturn(true);
            view.jumpOrAnimate(true, 3200.5, 3200.5, -1);
            assertEquals(-1, view.zoom, 0);
            assertTrue(marked(screen).isEmpty());
            assertTrue(view.drawn.isEmpty());
            screen.showIcons(true);
            layout(screen);
            row(screen, "Quest start").doClick(0);
            assertEquals(Set.of("One", "Two"), marked(screen));
            assertEquals("No bank", 2, view.drawn.size());
            for (var mark : view.marks) assertSame(mark.poi, view.iconAt(new Point((int) mark.x, (int) mark.y)));
            row(screen, "Quest start").doClick(0);
            assertTrue(marked(screen).isEmpty());
            assertTrue(view.drawn.isEmpty());
        });
    }

    @Test public void namesNeverCoverEachOtherOrAMarkedIconAndStayAsTheMapMoves() throws Exception {
        var pois = new ArrayList<Poi>();
        for (int i = 0; i < 40; i++) pois.add(quest("Quest " + i, 3130 + i * 37 % 140, 3155 + i * 53 % 90, 0));
        onMap(pois, new Profile(), screen -> {
            screen.showIcons(true);
            row(screen, "Quest start").doClick(0);
            layout(screen);
            paint(screen);
            var view = screen.view;
            var boxes = view.nameBoxes;
            assertNotNull(view.playerBox);
            for (var a : boxes.values()) assertFalse("You stay in sight", a.intersects(view.playerBox));
            assertTrue("" + boxes.size(), boxes.size() >= 6 && boxes.size() < 40);
            for (var a : boxes.values()) {
                for (var b : boxes.values()) assertTrue(a == b || !a.intersects(b));
                for (var m : view.marks) assertFalse(a.intersects(m.x - m.radius, m.y - m.radius, 2 * m.radius, 2 * m.radius));
            }
            var before = new ArrayList<>(boxes.keySet());
            view.panBy(6, 3);
            paint(screen);
            assertTrue("A small move swaps no names", view.nameBoxes.keySet().containsAll(before));
        });
    }

    @Test public void theFiltersHideAGroupFromTheMapAndTheKey() throws Exception {
        var profile = new Profile();
        onMap(List.of(quest("One", 3190, 3200, 0)), profile, screen -> {
            screen.showIcons(true);
            row(screen, "Quest start").doClick(0);
            assertEquals(1, marked(screen).size());
            profile.quests = false;
            screen.applyFilters();
            assertTrue(marked(screen).isEmpty());
            assertTrue(rows(screen.icons).isEmpty());
            assertFalse(screen.marked.isVisible());
            assertTrue(screen.view.drawn.isEmpty());
            profile.quests = true;
            screen.applyFilters();
            assertEquals(1, marked(screen).size());
            assertEquals(1, rows(screen.icons).size());
            assertTrue(screen.marked.isVisible());
        });
    }

    @Test public void everyGroupHasItsOwnFilterThatIsOnByDefault() {
        var config = new QuickMapConfig() {};
        for (Layer group : Layer.values()) assertTrue(group.title, group.shown.test(config));
        assertTrue(config.completedQuests());
    }

    @Test public void theListScrollsAndCutsLongNamesInsteadOfScrollingSideways() throws Exception {
        onMap(List.of(), new Profile(), screen -> {
            var sprite = new BufferedImage(14, 14, BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < 60; i++) screen.icons.add(Layer.SHOPS, "A shop with a very long name number " + i, () -> sprite);
            screen.showIcons(true);
            layout(screen);
            var scroll = screen.icons.scroll;
            assertTrue(scroll.getVerticalScrollBar().isVisible());
            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            var last = rows(screen.icons).get(59);
            assertEquals(last.getText(), last.getToolTipText());
            last.scrollRectToVisible(new Rectangle(last.getSize()));
            Point hit = SwingUtilities.convertPoint(last, last.getWidth() / 2, 8, screen);
            assertSame(last, SwingUtilities.getDeepestComponentAt(screen, hit.x, hit.y));
        });
    }

    @Test public void picturesKeepTheirShapeAndArriveLate() throws Exception {
        onMap(List.of(), new Profile(), screen -> {
            var small = new BufferedImage(14, 12, BufferedImage.TYPE_INT_ARGB);
            var arrived = new BufferedImage[]{small};
            screen.icons.add(Layer.SHOPS, "Armour", () -> arrived[0]);
            screen.icons.add(Layer.SHOPS, "Bow", () -> new BufferedImage(30, 15, BufferedImage.TYPE_INT_ARGB));
            screen.icons.add(Layer.SHOPS, "Cape", () -> new BufferedImage(15, 30, BufferedImage.TYPE_INT_ARGB));
            screen.showIcons(true);
            var rows = rows(screen.icons);
            assertSame(small, rows.get(0).picture().getImage());
            assertEquals(15, rows.get(1).picture().getIconWidth());
            assertEquals(7, rows.get(1).picture().getIconHeight());
            assertEquals(7, rows.get(2).picture().getIconWidth());
            arrived[0] = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
            screen.icons.refreshPictures();
            assertSame(arrived[0], rows.get(0).picture().getImage());
        });
    }

    @Test public void theGamesOwnIconsAreMarkedToo() throws Exception {
        onMap(List.of(), new Profile(), screen -> {
            var icon = new MapData.Icon();
            icon.element = Integer.MAX_VALUE;
            icon.toggle = "Altar";
            icon.group = Layer.SERVICES;
            icon.poi = new Poi(PoiType.GAME_ICON, "Altar", new WorldPoint(3200, 3210, 0), SURFACE, null, Needs.NONE, null, null, null);
            icon.location = icon.drawn = icon.poi.location;
            icon.map = SURFACE;
            var layer = new IconLayer(screen.view, () -> 18);
            screen.view.addOverlay(layer);
            var all = new MapData(List.of(), Set.of(), List.of(), List.of(icon), List.of(), new KindIndex(List.of()), new SearchIndex(List.of()));
            GameIcons.ELEMENT_SPRITES.put(icon.element, new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB));
            try {
                layer.setIcons(all.icons);
                screen.setData(new BaseMaps(List.of(SURFACE)), all);
                screen.view.jumpOrAnimate(true, 3200.5, 3200.5, 2);
                screen.showIcons(true);
                layout(screen);
                assertTrue(marked(screen).isEmpty());
                row(screen, "Altar").doClick(0);
                assertEquals(Set.of("Altar"), marked(screen));
                org.mockito.Mockito.when(screen.view.tiles.hasPictures(SURFACE)).thenReturn(true);
                screen.view.jumpOrAnimate(true, 3200.5, 3200.5, -1);
                assertEquals(Set.of("Altar"), marked(screen));
                assertTrue(layer.shows(icon, screen.view));
                row(screen, "Altar").doClick(0);
                assertFalse("Zoomed out, it goes with its mark", layer.shows(icon, screen.view));
            } finally {
                GameIcons.ELEMENT_SPRITES.remove(icon.element);
            }
        });
    }
}
