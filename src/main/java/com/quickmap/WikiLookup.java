package com.quickmap;

import java.util.regex.Pattern;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.util.LinkBrowser;
import okhttp3.HttpUrl;

/** The Wiki button under the minimap also works on the map's icons, as it does on anything else in the game. */
final class WikiLookup {
    private static final HttpUrl WIKI = HttpUrl.get("https://oldschool.runescape.wiki/");
    private static final Pattern NOTE = Pattern.compile(" \\([^()]*\\)$");
    /** "Yew/Jatoba trees" are looked up by the first. */
    private static final Pattern SEVERAL = Pattern.compile("/.* (tree|patch)(es|s)?$");

    private WikiLookup() {}

    /** Whether the next click looks something up: RuneLite's button, or the game's own. Client thread. */
    static boolean selected(Client client) {
        if (!client.isWidgetSelected()) return false;
        Widget button = client.getSelectedWidget();
        // Nothing else among the orbs is used on something else.
        return button != null && MapShortcuts.orbs(button.getId());
    }

    static void open(Poi poi) {
        LinkBrowser.browse(url(poi));
    }

    /** One click looks up one thing, as in the game. Client thread. */
    static void finish(Client client, EventBus bus) {
        if (!selected(client)) return;
        int id = client.getSelectedWidget().getId();
        boolean own = id == InterfaceID.Orbs.WIKI_ICON || id == InterfaceID.OrbsNomap.WIKI_ICON;
        if (!own) {
            // RuneLite's Wiki plugin keeps its own note of the selection and would take the next click in the game.
            // It puts its button back, unselected, when one of its settings changes. No setting is changed here.
            var refresh = new ConfigChanged();
            refresh.setGroup("wiki");
            refresh.setKey("showWikiMinimapButton");
            bus.post(refresh);
            if (id == InterfaceID.Orbs.WIKI || id == InterfaceID.OrbsNomap.WIKI) return;
        }
        client.setWidgetSelected(false);
        if (!own) return;
        Widget picture = client.getWidget(id == InterfaceID.Orbs.WIKI_ICON
            ? InterfaceID.Orbs.WIKI_ICON_GRAPHIC : InterfaceID.OrbsNomap.WIKI_ICON_GRAPHIC);
        if (picture != null) picture.setSpriteId(SpriteID.WikiIcon.DESELECTED);
    }

    /** The search opens the page of that name, or lists the closest ones. */
    static String url(Poi poi) {
        return WIKI.newBuilder().addQueryParameter("search", subject(poi))
            .addQueryParameter("utm_source", "runelite").build().toString();
    }

    /** The label without what only tells this one from the others: "Fairy ring: AIS", "Games Necklace - Barbarian Outpost". */
    static String subject(Poi poi) {
        String name = poi.name;
        if (poi.wikiQuery != null) return poi.wikiQuery;
        if (poi.type == PoiType.QUEST_START) return name;
        if (poi.type == PoiType.AGILITY_SHORTCUT || name.endsWith(" Agility)")) return "Agility shortcuts";
        if (name.startsWith(LocalMapIndex.SURFACE_VIA)) name = name.substring(LocalMapIndex.SURFACE_VIA.length());
        // "Ship to Ardougne" has no page, but Ardougne does.
        if (poi.type == PoiType.TRANSPORT) name = name.substring(name.indexOf(" to ") < 0 ? 0 : name.indexOf(" to ") + 4);
        if (poi.type == PoiType.TELEPORT || poi.type == PoiType.SHOP) name = name.split(" - ")[0];
        name = name.split(": ")[0];
        name = NOTE.matcher(name).replaceFirst("");
        name = SEVERAL.matcher(name).replaceFirst(" $1");
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }
}
