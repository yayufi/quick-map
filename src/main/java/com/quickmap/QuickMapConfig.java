package com.quickmap;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Keybind;
import net.runelite.client.config.Range;

@ConfigGroup(QuickMapConfig.GROUP)
public interface QuickMapConfig extends Config {
    String GROUP = "quickmap";
    String FLOATING_BOUNDS = "mapModernBounds";

    @ConfigItem(position = 0, keyName = "mapHotkey", name = "Map hotkey",
        description = "Open or close the map.<br>"
            + "OSRS keeps Ctrl+M for special maps when enabled in game.")
    default Keybind mapHotkey() {
        return Keybind.NOT_SET;
    }

    @ConfigItem(position = 1, keyName = "globeExpands", name = "Use OSRS globe",
        description = "Left-click the OSRS globe to open this map.<br>"
            + "Right-click it to choose the floating or fullscreen map.<br>"
            + "Special maps such as the Gauntlet stay with OSRS.")
    default boolean globeExpands() {
        return true;
    }

    @ConfigItem(position = 2, keyName = "fullScreenDefault", name = "Open in fullscreen",
        description = "Cover the whole game, including chat and inventory.<br>"
            + "Leave off to open above the chat and beside the minimap and inventory.")
    default boolean fullScreenDefault() {
        return false;
    }

    @Range(min = 1, max = 9)
    @ConfigItem(position = 3, keyName = "defaultZoom", name = "Default zoom",
        description = "Zoom the map opens with.<br>1 is far out and 9 is close up.")
    default int defaultZoom() {
        return 5;
    }

    @ConfigItem(position = 4, keyName = "largeIcons", name = "Large icons",
        description = "Show the icons on the map at twice the size.")
    default boolean largeIcons() {
        return false;
    }

    // Void and a null default leave profiles untouched.
    @ConfigItem(position = 5, keyName = "routeNote", description = "",
        name = "<html>&nbsp;<br><font color='#FFFFFF'>If using "
            + "<font color='#FF981F'>Shortest Path Plugin</font>,<br>"
            + "Shift + click to set<br>or clear a route.</font></html>")
    default Void routeNote() {
        return null;
    }

    @ConfigItem(keyName = FLOATING_BOUNDS, name = "", description = "", hidden = true)
    default String mapModernBounds() {
        return "";
    }

    @ConfigSection(position = 6, name = "Filters", description = "Which icons the map shows", closedByDefault = true)
    String FILTERS = "filters";

    @ConfigItem(position = 0, keyName = "filterDungeons", name = "Dungeons & paths", section = FILTERS,
        description = "Dungeon entrances, exits, stairs and other passages.")
    default boolean dungeons() {
        return true;
    }

    @ConfigItem(position = 1, keyName = "filterTransport", name = "Transport", section = FILTERS,
        description = "Boats, carts, gliders and other ways to travel.")
    default boolean transport() {
        return true;
    }

    @ConfigItem(position = 2, keyName = "filterTeleports", name = "Teleports", section = FILTERS,
        description = "Where teleport spells, jewelry and other items land.")
    default boolean teleports() {
        return true;
    }

    @ConfigItem(position = 3, keyName = "filterSailing", name = "Sailing", section = FILTERS,
        description = "Docks, charting spots and other places at sea.")
    default boolean sailing() {
        return true;
    }

    @ConfigItem(position = 4, keyName = "filterSkilling", name = "Skilling", section = FILTERS,
        description = "Trees, rocks, fishing spots, shortcuts and training places.")
    default boolean skilling() {
        return true;
    }

    @ConfigItem(position = 5, keyName = "filterMinigames", name = "Minigames", section = FILTERS,
        description = "Minigames and other activities.")
    default boolean minigames() {
        return true;
    }

    @ConfigItem(position = 6, keyName = "filterServices", name = "Services", section = FILTERS,
        description = "Banks, anvils, altars and other places to use.")
    default boolean services() {
        return true;
    }

    @ConfigItem(position = 7, keyName = "filterShops", name = "Shops", section = FILTERS,
        description = "Every kind of shop.")
    default boolean shops() {
        return true;
    }

    @ConfigItem(position = 8, keyName = "filterQuests", name = "Quests", section = FILTERS,
        description = "Quest starts and diaries.")
    default boolean quests() {
        return true;
    }

    @ConfigItem(position = 9, keyName = "filterCompletedQuests", name = "Completed quests", section = FILTERS,
        description = "Quest starts for quests you have finished.")
    default boolean completedQuests() {
        return true;
    }

    @ConfigItem(position = 10, keyName = "filterOtherIcons", name = "Other icons", section = FILTERS,
        description = "The rest of the icons on the game's map.")
    default boolean otherIcons() {
        return true;
    }

    /** Icon kinds whose destination lines are hidden. */
    @ConfigItem(keyName = "linesOff", name = "", description = "", hidden = true)
    default String linesOff() {
        return "FAIRY_RING";
    }
}
