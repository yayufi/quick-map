package com.quickmap;

import com.quickmap.plus.map.MapCatalog;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.runelite.api.coords.WorldPoint;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** A game update that adds, moves or removes icons, seen from the scenery that has them. */
public class IconConfirmTest {
    private static final MapCatalog PACK = MapCatalog.load(new com.google.gson.Gson());
    private LocalMapIndex index;
    private List<LocalScene.Marker> game;

    @Before public void everyIconIsInTheGame() {
        index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, PACK);
        // Some icons have a picture of ours, so go by their kind.
        var elements = new HashMap<Integer, Integer>();
        for (int id : MapFiles.bundled().areas.keySet()) if (index.spriteId(id) >= 0) elements.put(index.category(id), id);
        game = index.listed.entrySet().stream().map(entry -> new LocalScene.Marker(entry.getValue().location,
            elements.get((int) (entry.getKey() >> 32)), null)).collect(Collectors.toList());
    }

    private static final Set<Integer> REGIONS = IntStream.range(0, 1 << 16).boxed().collect(Collectors.toSet());

    private LocalScene.Markers all() {
        return new LocalScene.Markers(game, REGIONS, Set.of());
    }

    /** One region is in a format that cannot be read. */
    private LocalScene.Markers unread(int region) {
        var read = new HashSet<>(REGIONS);
        read.remove(region);
        return new LocalScene.Markers(game, read, Set.of());
    }

    /** Some regions still have to be downloaded. */
    private LocalScene.Markers without(Set<Integer> late) {
        var read = new HashSet<>(REGIONS);
        read.removeAll(late);
        return new LocalScene.Markers(game.stream().filter(marker -> !late.contains(marker.point.getRegionID()))
            .collect(Collectors.toList()), read, late);
    }

    /** All that a player can see or search for. */
    private List<String> state() {
        var state = new ArrayList<String>();
        for (var icon : index.data.icons) {
            state.add(icon.location + " " + icon.element + " " + icon.kind + " " + icon.poi.name + " " + icon.poi.links.stream()
                .map(link -> link.label + link.point).collect(Collectors.toList()));
        }
        for (var hit : index.data.search.hits) if (hit.target instanceof Poi) state.add("hit " + hit.label);
        index.maps.quickSearch.entries.forEach((name, target) -> state.add(name + " " + target.position));
        Collections.sort(state);
        return state;
    }

    private MapData.Icon icon(String name) {
        return index.data.icons.stream().filter(icon -> icon.poi.name.equals(name)).findFirst().orElse(null);
    }

    private boolean found(String name) {
        return index.data.search.find(name, 20, hit -> hit.target instanceof Poi).stream()
            .anyMatch(hit -> ((Poi) hit.target).name.equals(name));
    }

    private void leaves(MapData.Icon icon) {
        assertTrue(game.removeIf(marker -> marker.point.equals(icon.location)));
    }

    @Test public void nothingChangesWhenTheGameHasThemAll() {
        var before = new ArrayList<>(index.data.icons);
        assertFalse(index.confirm(all()));
        assertEquals(before, index.data.icons);
    }

    @Test public void anIconThatTheGameRemovedIsGoneFromTheMapAndTheSearch() {
        var quest = icon("The Restless Ghost");
        int icons = index.data.icons.size();
        assertTrue(found("The Restless Ghost"));
        leaves(quest);
        assertTrue(index.confirm(all()));
        assertNull(icon("The Restless Ghost"));
        assertFalse(found("The Restless Ghost"));
        assertFalse(index.data.gameIcons.contains(quest.poi));
        assertEquals(icons - 1, index.data.icons.size());
        assertNotNull("Teleports are ours, and stay", index.data.icons.stream()
            .filter(icon -> icon.poi.type == PoiType.TELEPORT).findFirst().orElse(null));
    }

    @Test public void aMovedEntranceKeepsItsNameAndItsWayInAndOut() {
        var maps = index.maps;
        var sewers = index.data.icons.stream().filter(icon -> {
            if (!icon.poi.name.equals("Varrock Sewers") || icon.poi.links.isEmpty()) return false;
            var landing = MapView.shownOn(icon.poi.links.get(0).map, icon.poi.links.get(0).point);
            return maps.entrances.nearest(icon.poi.links.get(0).map, landing.getX(), landing.getY(), 0).icon == icon.poi;
        }).findFirst().orElseThrow(AssertionError::new);
        var link = sewers.poi.links.get(0);
        leaves(sewers);
        WorldPoint to = sewers.location.dx(5).dy(-3);
        game.add(new LocalScene.Marker(to, sewers.element, "Manhole"));
        assertTrue(index.confirm(all()));
        var moved = index.data.icons.stream().filter(icon -> icon.location.equals(to)).findFirst()
            .orElseThrow(AssertionError::new);
        assertEquals("Varrock Sewers", moved.poi.name);
        assertEquals(sewers.kind, moved.kind);
        assertEquals(link.point, moved.poi.links.get(0).point);
        var landing = MapView.shownOn(link.map, link.point);
        var out = maps.entrances.nearest(link.map, landing.getX(), landing.getY(), 0);
        assertEquals(moved.drawn, out.entrance);
        assertSame(moved.poi, out.icon);
        assertTrue(found("Varrock Sewers"));
    }

    @Test public void aNewIconFarFromALostOneIsItsOwn() {
        var quest = icon("The Restless Ghost");
        leaves(quest);
        var place = quest.location.dx(40);
        game.add(new LocalScene.Marker(place, quest.element, null));
        assertTrue(index.confirm(all()));
        assertNull(icon("The Restless Ghost"));
        assertTrue(index.data.icons.stream().anyMatch(icon -> icon.location.equals(place)));
    }

    @Test public void unreadSceneryAndANewWayToGiveIconsRemoveNothing() {
        var quest = icon("The Restless Ghost");
        leaves(quest);
        int region = quest.location.getRegionID();
        index.confirm(unread(region));
        assertSame(quest, icon("The Restless Ghost"));

        everyIconIsInTheGame();
        int icons = index.data.icons.size();
        assertFalse(index.confirm(new LocalScene.Markers(List.of(), REGIONS, Set.of())));
        assertEquals(icons, index.data.icons.size());
    }

    @Test public void aLateRegionEndsTheSameAsOneThatWasThereAtOnce() {
        var random = new Random(12);
        for (int round = 0; round < 12; round++) {
            everyIconIsInTheGame();
            // Some icons move, some go and some are new, a few of them across the border of a region.
            var changed = new HashSet<Integer>();
            for (int i = 0; i < 60; i++) {
                int at = random.nextInt(game.size());
                var marker = game.get(at);
                if (!changed.add(at)) continue;
                var place = marker.point.dx(random.nextInt(13) - 6).dy(random.nextInt(13) - 6);
                if (i % 3 != 0) game.set(at, new LocalScene.Marker(place, marker.element, null));
                else if (i % 2 == 0) game.add(new LocalScene.Marker(marker.point.dx(30), marker.element, "New"));
                else game.set(at, new LocalScene.Marker(marker.point.dx(4000), marker.element, null));
            }
            var before = new ArrayList<>(game);
            index.confirm(all());
            var atOnce = state();

            index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, PACK);
            game = before;
            var late = new HashSet<Integer>();
            for (var marker : game) if (random.nextInt(3) == 0) late.add(marker.point.getRegionID());
            while (!late.isEmpty()) {
                index.confirm(without(late));
                late.removeIf(id -> random.nextInt(3) == 0);
            }
            index.confirm(all());
            assertEquals(atOnce, state());
            assertFalse("Nothing left to do", index.confirm(all()));
        }
    }

    @Test public void anIconBesideALateRegionWaitsForIt() {
        var quest = icon("The Restless Ghost");
        leaves(quest);
        // The region that it may have moved to never comes.
        var late = new HashSet<Integer>();
        for (int dx = -12; dx <= 12; dx += 24) late.add(quest.location.dx(dx).getRegionID());
        late.remove(quest.location.getRegionID());
        if (late.isEmpty()) late.add(quest.location.getRegionID());
        index.confirm(without(late));
        assertSame(quest, icon("The Restless Ghost"));
        index.confirm(all());
        assertNull(icon("The Restless Ghost"));
    }

    @Test public void aMovedPlaceIsTheSameHoweverOneGetsThere() {
        for (String name : List.of("Guardians of the Rift", "Tears of Guthix cave", "The Corrupted Gauntlet")) {
            everyIconIsInTheGame();
            var target = index.maps.quickSearch.entries.get(name);
            var place = target.position;
            var icon = index.data.icons.stream().filter(i -> i.drawn.equals(place) && i.map == target.map
                && index.listed.containsValue(i)).findFirst().orElseThrow(AssertionError::new);
            leaves(icon);
            int element = icon.element;
            game.add(new LocalScene.Marker(icon.location.dx(4), element, null));
            assertTrue(index.confirm(all()));
            assertEquals(name, place.dx(4), index.maps.quickSearch.entries.get(name).position);
            var typed = index.data.search.find(name, 1, hit -> true).get(0).target;
            if (typed instanceof QuickSearch.Target) assertEquals(name, place.dx(4), ((QuickSearch.Target) typed).position);
            else assertEquals(name, place.dx(4), ((Poi) typed).drawn());
        }
    }

    @Test public void theWayBackLeadsToAnEntranceThatMoved() {
        var sewers = index.data.icons.stream().filter(icon -> icon.location.equals(new WorldPoint(3237, 3458, 0)))
            .findFirst().orElseThrow(AssertionError::new);
        var up = index.data.icons.stream().filter(icon -> icon.poi.links.stream()
            .anyMatch(link -> sewers.location.equals(link.point))).findFirst().orElseThrow(AssertionError::new);
        assertEquals("Surface via Varrock Sewers", up.poi.name);
        leaves(sewers);
        var to = sewers.location.dx(4);
        game.add(new LocalScene.Marker(to, sewers.element, null));
        index.confirm(all());
        assertEquals(to, up.poi.links.get(0).point);
        assertSame(sewers.map, up.poi.links.get(0).map);
    }
}
