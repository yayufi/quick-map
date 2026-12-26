package com.quickmap;

import com.google.inject.Guice;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** The plugin with a real event bus. Only the map's own window is replaced. */
public class QuickMapPluginTest {
    private final EventBus bus = new EventBus();
    private final Client client = mock(Client.class);
    private final QuickMapConfig config = mock(QuickMapConfig.class, CALLS_REAL_METHODS);
    private final AtlasService map = mock(AtlasService.class);
    private final List<MapLayout> shown = new ArrayList<>();
    private final QuickMapPlugin plugin = new QuickMapPlugin() {
        @Override AtlasService openMap() {
            return map;
        }
    };

    @Before public void start() throws Exception {
        doAnswer(i -> shown.add(i.getArgument(0))).when(map).sync(any());
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.isResized()).thenReturn(true);
        when(client.getTopLevelInterfaceId()).thenReturn(InterfaceID.TOPLEVEL_PRE_EOC);
        when(client.getCanvasWidth()).thenReturn(1600);
        when(client.getCanvasHeight()).thenReturn(1000);
        Guice.createInjector(b -> {
            b.bind(EventBus.class).toInstance(bus);
            b.bind(Client.class).toProvider(() -> client);
            b.bind(QuickMapConfig.class).toInstance(config);
            b.bind(ConfigManager.class).toProvider(() -> mock(ConfigManager.class));
        }).injectMembers(plugin);
        EventQueue.invokeAndWait(plugin::startUp);
        bus.register(plugin);
        render();
    }

    @After public void stop() throws Exception {
        bus.unregister(plugin);
        EventQueue.invokeAndWait(plugin::shutDown);
        verify(map).stop();
    }

    private void render() throws Exception {
        plugin.onBeforeRender(new BeforeRender());
        EventQueue.invokeAndWait(() -> { });
    }

    private MapLayout last() {
        return shown.get(shown.size() - 1);
    }

    private void floater(int id, Rectangle bounds) {
        Widget widget = mock(Widget.class);
        when(widget.getBounds()).thenReturn(bounds);
        when(client.getWidget(id)).thenReturn(widget);
    }

    @Test public void theMapFillsTheGamesOwnFloatingSpace() throws Exception {
        MapLayout first = last();
        assertTrue(first.movable);
        // Nothing has loaded yet. Leave the usual room for chat, the minimap and the inventory.
        assertEquals(new Rectangle(1385, 835), first.area);
        Rectangle space = new Rectangle(0, 0, 1360, 830);
        floater(InterfaceID.ToplevelPreEoc.FLOATER, space);
        render();
        assertEquals(space, last().area);
        assertEquals(new Dimension(1600, 1000), last().canvas);

        when(client.getTopLevelInterfaceId()).thenReturn(InterfaceID.TOPLEVEL_OSRS_STRETCH);
        Rectangle classic = new Rectangle(0, 0, 1350, 820);
        floater(InterfaceID.ToplevelOsrsStretch.FLOATER, classic);
        render();
        assertEquals(classic, last().area);
        int count = shown.size();
        for (int i = 0; i < 20; i++) render();
        assertEquals("An unchanged layout never reaches Swing", count, shown.size());

        when(client.isResized()).thenReturn(false);
        when(client.getTopLevelInterfaceId()).thenReturn(InterfaceID.TOPLEVEL);
        when(client.getCanvasWidth()).thenReturn(765);
        when(client.getCanvasHeight()).thenReturn(503);
        render();
        assertEquals(new Rectangle(4, 4, 512, 334), last().area);
        assertFalse(last().movable);
        // Another plugin can enlarge the canvas and move the game on it. The widget moves with it.
        when(client.getCanvasWidth()).thenReturn(1165);
        Rectangle moved = new Rectangle(404, 4, 512, 334);
        floater(InterfaceID.Toplevel.VIEWPORT, moved);
        render();
        assertEquals(moved, last().area);
    }

    @Test public void loadingKeepsTheMapButLeavingTheGameHidesIt() throws Exception {
        int count = shown.size();
        when(client.getGameState()).thenReturn(GameState.LOADING);
        when(client.getCanvasWidth()).thenReturn(900);
        render();
        assertEquals(count, shown.size());
        for (GameState state : new GameState[]{GameState.HOPPING, GameState.LOGIN_SCREEN, GameState.CONNECTION_LOST}) {
            when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
            render();
            assertNotNull(last());
            when(client.getGameState()).thenReturn(state);
            GameStateChanged event = new GameStateChanged();
            event.setGameState(state);
            bus.post(event);
            render();
            assertNull(last());
        }
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getTopLevelInterfaceId()).thenReturn(-1);
        render();
        assertNull(last());
    }
}
