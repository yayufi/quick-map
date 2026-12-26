package com.quickmap;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.Plugin;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class WikiLookupTest {
    private static Poi poi(PoiType type, String name) {
        return new Poi(type, name, new WorldPoint(3200, 3200, 0), null, null, Needs.NONE, null, null, null);
    }

    private static void subject(String expected, PoiType type, String name) {
        assertEquals(expected, WikiLookup.subject(poi(type, name)));
    }

    @Test public void labelsBecomeThePagePeopleExpect() {
        subject("Estate Agent", PoiType.GAME_ICON, "Estate Agent");
        subject("Yew tree", PoiType.GAME_ICON, "Yew tree");
        subject("Yew tree", PoiType.GAME_ICON, "Yew/Jatoba trees");
        subject("Bush patch", PoiType.GAME_ICON, "Bush/Flower patches");
        subject("Celastrus patch", PoiType.GAME_ICON, "Celastrus/Fruit Tree patch");
        subject("Varrock Sewers", PoiType.MAP_LINK, "Varrock Sewers");
        subject("Varrock Sewers", PoiType.MAP_LINK, "Surface via Varrock Sewers");
        subject("Revenant Caves", PoiType.MAP_LINK, "Revenant Caves (Wilderness Dungeons)");
        subject("Fairy ring", PoiType.FAIRY_RING, "Fairy ring: AIS");
        subject("Bank", PoiType.GAME_ICON, "Bank: Warriors' Guild");
        subject("Games Necklace", PoiType.TELEPORT, "Games Necklace - Wintertodt Camp");
        subject("Al Kharid", PoiType.TRANSPORT, "Ferry to Al Kharid");
        subject("Agility shortcuts", PoiType.GAME_ICON, "Stepping stone (31 Agility)");
        subject("Agility shortcuts", PoiType.AGILITY_SHORTCUT, "Rocks");
        subject("Wayne's Chains!", PoiType.SHOP, "Wayne's Chains! - Chainmail specialist.");
        subject("Between a Rock...", PoiType.QUEST_START, "Between a Rock...");
        subject("Desert Treasure II - The Fallen Empire", PoiType.QUEST_START, "Desert Treasure II - The Fallen Empire");
        assertEquals("https://oldschool.runescape.wiki/?search=Cook%27s%20Assistant&utm_source=runelite",
            WikiLookup.url(poi(PoiType.QUEST_START, "Cook's Assistant")).replace("'", "%27"));
    }

    @Test public void onlyTheWikiButtonStartsALookup() {
        Client client = mock(Client.class);
        Widget selected = mock(Widget.class);
        when(client.getSelectedWidget()).thenReturn(selected);
        when(selected.getId()).thenReturn(InterfaceID.Orbs.WIKI);
        assertFalse(WikiLookup.selected(client));
        when(client.isWidgetSelected()).thenReturn(true);
        assertTrue(WikiLookup.selected(client));
        when(selected.getId()).thenReturn(InterfaceID.Orbs.WIKI_ICON);
        assertTrue(WikiLookup.selected(client));
        when(selected.getId()).thenReturn(InterfaceID.MagicSpellbook.VARROCK_TELEPORT);
        assertFalse(WikiLookup.selected(client));
        when(client.getSelectedWidget()).thenReturn(null);
        assertFalse(WikiLookup.selected(client));
    }

    private static void set(Object target, String field, Object value) throws Exception {
        var f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** RuneLite's own Wiki plugin, so an update that breaks this is noticed. */
    @Test public void aLookupSwitchesRuneLitesButtonOffAndLeavesTheNextGameClickAlone() throws Exception {
        Client client = mock(Client.class);
        ClientThread thread = mock(ClientThread.class);
        doAnswer(i -> {
            i.<Runnable>getArgument(0).run();
            return null;
        }).when(thread).invokeLater(any(Runnable.class));
        Widget parent = mock(Widget.class), button = mock(Widget.class);
        when(client.getWidget(InterfaceID.Orbs.WIKI)).thenReturn(parent);
        when(parent.createChild(0, WidgetType.GRAPHIC)).thenReturn(button);
        when(parent.getChildren()).thenReturn(new Widget[]{button});
        when(button.getId()).thenReturn(InterfaceID.Orbs.WIKI);
        when(client.getSelectedWidget()).thenReturn(button);
        boolean[] selected = {true};
        when(client.isWidgetSelected()).thenAnswer(i -> selected[0]);
        doAnswer(i -> selected[0] = i.getArgument(0)).when(client).setWidgetSelected(anyBoolean());

        var type = Class.forName("net.runelite.client.plugins.wiki.WikiPlugin").getDeclaredConstructor();
        type.setAccessible(true);
        var plugin = (Plugin) type.newInstance();
        var config = Class.forName("net.runelite.client.plugins.wiki.WikiConfig");
        set(plugin, "config", mock(config, i -> i.getMethod().getReturnType() == boolean.class ? true : null));
        set(plugin, "client", client);
        set(plugin, "clientThread", thread);
        set(plugin, "wikiDpsManager", mock(Class.forName("net.runelite.client.plugins.wiki.WikiDpsManager")));
        var start = plugin.getClass().getDeclaredMethod("startUp");
        start.setAccessible(true);
        start.invoke(plugin);
        var enter = ArgumentCaptor.forClass(Object.class);
        verify(button).setOnTargetEnterListener(enter.capture());
        ((JavaScriptCallback) enter.getValue()).run(null);

        var bus = new EventBus();
        bus.register(plugin);
        WikiLookup.finish(client, bus);
        assertFalse(selected[0]);
        verify(client).setAllWidgetsAreOpTargetable(false);
        MenuEntry walk = mock(MenuEntry.class);
        when(walk.getType()).thenReturn(MenuAction.WALK);
        var next = new MenuOptionClicked(walk);
        bus.post(next);
        assertFalse("The Wiki plugin took the next click", next.isConsumed());
    }

    @Test public void theGamesOwnButtonIsSwitchedOffToo() {
        Client client = mock(Client.class);
        Widget button = mock(Widget.class), picture = mock(Widget.class);
        when(client.isWidgetSelected()).thenReturn(true);
        when(client.getSelectedWidget()).thenReturn(button);
        when(button.getId()).thenReturn(InterfaceID.Orbs.WIKI_ICON);
        when(client.getWidget(InterfaceID.Orbs.WIKI_ICON_GRAPHIC)).thenReturn(picture);
        WikiLookup.finish(client, new EventBus());
        verify(client).setWidgetSelected(false);
        verify(picture).setSpriteId(SpriteID.WikiIcon.DESELECTED);
    }

    private static void click(MapView view, int button) {
        for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) {
            view.dispatchEvent(new MouseEvent(view, id, 1, 0, 300, 175, 1, false, button));
        }
    }

    @Test public void aLookupOpensThePageInsteadOfTheDungeon() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(null, new QuickMapConfig() {});
            try {
                var view = screen.view;
                var surface = new BaseMap(0, "Surface", 2700, 2700, 3700, 3700, 3200, 3200, 0);
                var dungeon = new BaseMap(1, "Dungeon", 2700, 9000, 3700, 10000, 3200, 9600, 0);
                view.setSize(600, 350);
                view.setMaps(new BaseMaps(List.of(surface, dungeon)));
                view.jumpOrAnimate(true, 3200.5, 3200.5, 3);
                var door = new Poi(PoiType.MAP_LINK, "Varrock Sewers", new WorldPoint(3200, 3200, 0), surface, null,
                    Needs.NONE, null, dungeon, null);
                door.links.add(new Poi.Link("Dungeon", new WorldPoint(3200, 9600, 0), dungeon, Needs.NONE));
                view.hitLayers.add((point, projection) -> view.map == surface ? door : null);
                var opened = new ArrayList<Poi>();
                view.wiki = opened::add;
                view.setLookup(true);
                click(view, MouseEvent.BUTTON1);
                assertEquals(List.of(door), opened);
                assertSame(surface, view.map);
                // One click, one lookup.
                click(view, MouseEvent.BUTTON1);
                assertEquals(1, opened.size());
                assertSame(dungeon, view.map);
                // Right-click still goes out during a lookup.
                view.setLookup(true);
                click(view, MouseEvent.BUTTON3);
                assertSame(surface, view.map);
                assertEquals(1, opened.size());
                // An empty spot cancels.
                view.hitLayers.clear();
                click(view, MouseEvent.BUTTON1);
                assertEquals(2, opened.size());
                assertNull(opened.get(1));
            } finally {
                screen.stop();
            }
        });
    }
}
