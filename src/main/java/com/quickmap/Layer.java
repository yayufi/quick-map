package com.quickmap;

import java.util.function.Predicate;
import lombok.*;

/** Icon groups, in order of precedence when icons overlap. The key lists their kinds under their titles. */
@RequiredArgsConstructor
enum Layer {
    DUNGEONS("Dungeons & paths", -0.5, QuickMapConfig::dungeons),
    TRANSPORTS("Transport", Double.NEGATIVE_INFINITY, QuickMapConfig::transport),
    TELEPORTS("Teleports", -2.5, QuickMapConfig::teleports),
    SAILING("Sailing", -1.5, QuickMapConfig::sailing),
    SKILLING("Skilling", 1.5, QuickMapConfig::skilling),
    ACTIVITIES("Minigames", -1, QuickMapConfig::minigames),
    SERVICES("Services", 1, QuickMapConfig::services),
    SHOPS("Shops", Double.NEGATIVE_INFINITY, QuickMapConfig::shops),
    QUESTS("Quests", Double.NEGATIVE_INFINITY, QuickMapConfig::quests),
    GAME_ICONS("Other icons", Double.NEGATIVE_INFINITY, QuickMapConfig::otherIcons);

    final String title;
    /** Hidden below this zoom, so the zoomed-out map stays readable. */
    final double minZoom;
    /** Its box under Filters in the settings. */
    final Predicate<QuickMapConfig> shown;
}
