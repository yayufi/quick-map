package com.quickmap;

import com.google.inject.Provides;
import java.awt.EventQueue;
import java.awt.Rectangle;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@PluginDescriptor(name = QuickMapPlugin.NAME, internalName = "quick-map",
    description = "A fast, intuitive world map",
    tags = {"world", "map", "worldmap", "quick", "fast", "floating", "fullscreen", "search", "find", "location",
        "place", "icons", "dungeon", "underground", "teleport", "zoom", "atlas", "gielinor", "navigation", "wiki",
        "quickmap", "route", "path", "shortest", "quest", "clue", "scroll", "marker", "pin", "landmark", "optimized"})
public class QuickMapPlugin extends Plugin {
    static final String NAME = "Quick Map";
    @Inject private Client client;
    private volatile AtlasService map;
    private volatile MapLayout current;
    private final AtomicBoolean pending = new AtomicBoolean();

    @Provides QuickMapConfig provideConfig(ConfigManager manager) {
        return manager.getConfig(QuickMapConfig.class);
    }

    AtlasService openMap() {
        AtlasService service = getInjector().getInstance(AtlasService.class);
        try {
            service.start();
            return service;
        } catch (RuntimeException | LinkageError failure) {
            service.stop();
            throw failure;
        }
    }

    @Override protected void startUp() {
        map = openMap();
    }

    @Override protected void shutDown() {
        AtlasService active = map;
        map = null;
        current = null;
        if (active != null) active.stop();
    }

    private void show(MapLayout next) {
        if (Objects.equals(next, current)) return;
        current = next;
        if (EventQueue.isDispatchThread()) {
            apply();
        } else if (pending.compareAndSet(false, true)) {
            EventQueue.invokeLater(() -> {
                pending.set(false);
                apply();
            });
        }
    }

    private void apply() {
        AtlasService active = map;
        if (active != null) active.sync(current);
    }

    // Only the client thread can read OSRS widget bounds.
    private MapLayout layout() {
        int width = client.getCanvasWidth(), height = client.getCanvasHeight();
        if (width <= 0 || height <= 0) return null;
        int id = client.getTopLevelInterfaceId();
        // The welcome screen, and none yet.
        if (id == InterfaceID.TOPLEVEL_DISPLAY || id <= 0) return null;
        if (!client.isResized()) {
            return MapLayout.fixed(width, height, id == InterfaceID.TOPLEVEL ? bounds(InterfaceID.Toplevel.VIEWPORT) : null);
        }
        // A layout that the game adds later still has its chat, minimap and inventory in the usual places.
        return MapLayout.resizable(width, height, id == InterfaceID.TOPLEVEL_PRE_EOC ? bounds(InterfaceID.ToplevelPreEoc.FLOATER)
            : id == InterfaceID.TOPLEVEL_OSRS_STRETCH ? bounds(InterfaceID.ToplevelOsrsStretch.FLOATER) : null);
    }

    private Rectangle bounds(int id) {
        Widget widget = client.getWidget(id);
        return widget == null ? null : widget.getBounds();
    }

    @Subscribe public void onBeforeRender(BeforeRender event) {
        if (map == null || client.getGameState() == GameState.LOADING) return;
        show(client.getGameState() == GameState.LOGGED_IN ? Safely.get("the window layout", this::layout, current) : null);
    }

    @Subscribe public void onGameStateChanged(GameStateChanged event) {
        if (event.getGameState() != GameState.LOADING && event.getGameState() != GameState.LOGGED_IN) show(null);
    }
}
