package com.quickmap;

import java.util.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.coords.WorldPoint;
import static com.quickmap.BaseMap.SURFACE;

/**
 * An entrance is directed from outside to inside. Some maps combine several
 * unrelated dungeons, so we keep the two ends of every doorway in display
 * coordinates. A map number or raw game plane alone cannot describe a floor.
 */
final class DungeonEntrances {
    @RequiredArgsConstructor
    static final class Door {
        final BaseMap outside, inside;
        WorldPoint landing, entrance;
        Poi icon;
        double cost = Double.POSITIVE_INFINITY;
    }

    private final Map<BaseMap, List<Door>> incoming = new HashMap<>();
    private final List<Door> interior = new ArrayList<>();

    void add(BaseMap outside, WorldPoint entrance, BaseMap inside, WorldPoint landing, Poi icon) {
        if (outside == null || inside == null || outside.id < 0 || inside.id <= SURFACE || outside == inside) return;
        Door d = new Door(outside, inside);
        d.landing = landing;
        d.entrance = entrance;
        d.icon = icon;
        incoming.computeIfAbsent(inside, k -> new ArrayList<>()).add(d);
        if (outside.id == SURFACE) d.cost = 1;
        else interior.add(d);
    }

    /** Run once while indexing. A positive cost for each doorway prevents reversal loops.
     * Distance chooses the relevant room on composite charts. It is not a walking route.
     */
    void finish() {
        for (int pass = 0; pass < interior.size(); pass++) {
            boolean changed = false;
            for (Door d : interior) {
                for (Door parent : incoming.getOrDefault(d.outside, List.of())) {
                    double cost = parent.cost + distance(parent, d.entrance.getX() + .5,
                        d.entrance.getY() + .5, d.entrance.getPlane()) + 1;
                    if (cost < d.cost) {
                        d.cost = cost;
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }
        for (List<Door> doors : incoming.values()) doors.removeIf(d -> !Double.isFinite(d.cost));
        interior.clear();
    }

    /** The game has an entrance's icon somewhere else now. */
    void moved(MapData.Icon from, MapData.Icon to) {
        for (List<Door> doors : incoming.values()) {
            for (Door door : doors) {
                if (door.icon == from.poi && to.map == door.outside) {
                    door.icon = to.poi;
                    door.entrance = to.drawn;
                }
                // The way back up, seen from inside.
                if (to.map == door.inside && from.map == door.inside && from.drawn.equals(door.landing)) door.landing = to.drawn;
            }
        }
    }

    private static double distance(Door door, double x, double y, int plane) {
        return Math.hypot(x - (door.landing.getX() + .5), y - (door.landing.getY() + .5))
            + 64 * Math.abs(plane - door.landing.getPlane());
    }

    Door nearest(BaseMap current, double centerX, double centerY, int plane) {
        Door best = null;
        double score = Double.POSITIVE_INFINITY;
        for (Door door : incoming.getOrDefault(current, List.of())) {
            double candidate = door.cost + distance(door, centerX, centerY, plane);
            if (candidate < score) {
                best = door;
                score = candidate;
            }
        }
        return best;
    }
}
