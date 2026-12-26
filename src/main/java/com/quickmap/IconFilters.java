package com.quickmap;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The native map and the plugin both identify an icon type by its toggle name. */
final class IconFilters {
    private IconFilters() {}

    /**
     * A type belongs to one group, even when the map data files some of its locations as "Other".
     * Layer order gives named categories priority over GAME_ICONS. Only the key is deduplicated:
     * keep every location and its original visibility, zoom and sprite rules on the map.
     */
    static <V> void mergeDuplicates(Map<Layer, Map<String, V>> kinds) {
        var seen = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (Layer layer : Layer.values()) {
            Map<String, V> group = kinds.get(layer);
            if (group != null) {
                group.keySet().removeIf(name -> !seen.add(name));
                if (group.isEmpty()) {
                    kinds.remove(layer);
                }
            }
        }
    }

    /** The kinds in groups that the settings turn off. */
    static Set<String> hidden(Map<Layer, ? extends Map<String, ?>> kinds, QuickMapConfig config) {
        var result = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        kinds.forEach((group, names) -> {
            if (!group.shown.test(config)) result.addAll(names.keySet());
        });
        return result;
    }
}
