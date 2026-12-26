package com.quickmap;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.*;

public class IconFiltersTest {
    @Test
    public void sharedTypesAppearOnlyUnderTheirSpecificCategories() {
        Map<Layer, Map<String, String>> kinds = new EnumMap<>(Layer.class);
        Map<String, String> other = new TreeMap<>();
        kinds.put(Layer.GAME_ICONS, other);
        other.put("Raid", "raid");
        for (var type : List.of(PoiType.MINIGAME, PoiType.AGILITY_SHORTCUT, PoiType.FARMING_PATCH, PoiType.FAIRY_RING)) {
            other.put(type.displayName, "generic");
            kinds.computeIfAbsent(type.layer, k -> new TreeMap<>()).put(type.displayName, "specific");
        }
        IconFilters.mergeDuplicates(kinds);
        assertEquals(Set.of("Raid"), other.keySet());
        assertEquals("specific", kinds.get(Layer.TRANSPORTS).get("Fairy ring"));
        assertEquals("specific", kinds.get(Layer.ACTIVITIES).get("Minigame"));
        assertEquals(Set.of("Agility shortcut", "Farming patch"), kinds.get(Layer.SKILLING).keySet());
        other.remove("Raid");
        other.put("FAIRY RING", "alternative spelling");
        IconFilters.mergeDuplicates(kinds);
        assertFalse(kinds.containsKey(Layer.GAME_ICONS));
    }

    @Test
    public void aGroupTurnedOffHidesItsTypesWhateverTheirSpelling() {
        Map<Layer, Map<String, String>> kinds = new EnumMap<>(Layer.class);
        kinds.put(Layer.TRANSPORTS, new TreeMap<>(Map.of("Fairy ring", "", "Boat", "")));
        kinds.put(Layer.SHOPS, new TreeMap<>(Map.of("Axe shop", "")));
        assertTrue(IconFilters.hidden(kinds, new QuickMapConfig() {}).isEmpty());
        var off = IconFilters.hidden(kinds, new QuickMapConfig() {
            @Override public boolean transport() { return false; }
        });
        assertEquals(2, off.size());
        assertTrue(off.contains("FAIRY RING"));
        assertFalse(off.contains("Axe shop"));
    }

    @Test
    public void oneFilterControlsNativeAndPluginLocationsIncludingStackedIcons() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapView view = new MapView(null, new QuickMapConfig() {});
            try {
                var nativeLayer = new IconLayer(view, () -> 18);
                var nativeRing = new MapData.Icon();
                nativeRing.toggle = "Fairy ring";
                nativeRing.group = Layer.GAME_ICONS;
                nativeRing.poi = poi(PoiType.GAME_ICON, 0);
                var ring = poi(PoiType.FAIRY_RING, 7);
                var stack = poi(PoiType.TELEPORT, 0);
                stack.members.add(ring);
                stack.members.add(poi(PoiType.SPIRIT_TREE, 11));
                view.setIconsOff(Set.of("Raid"));
                assertFalse(nativeLayer.hidden(nativeRing));
                assertTrue(view.kindShown(ring));
                assertEquals(7, view.picture(stack));
                view.setIconsOff(Set.of("Raid", "Fairy ring"));
                assertTrue(nativeLayer.hidden(nativeRing));
                assertFalse(view.kindShown(ring));
                assertTrue(view.kindShown(stack));
                assertEquals(11, view.picture(stack));
                view.setIconsOff(Set.of("Fairy ring", "Spirit tree"));
                assertFalse(view.kindShown(stack));
                assertEquals(0, view.picture(stack));
                view.setIconsOff(Set.of());
                assertFalse(nativeLayer.hidden(nativeRing));
                assertTrue(view.kindShown(ring));
            } finally {
                view.stop();
            }
        });
    }

    private static Poi poi(PoiType type, int picture) {
        Poi result = new Poi(type, type.displayName, null, null, null, Needs.NONE, null, null, null);
        result.picture = picture;
        return result;
    }
}
