package com.quickmap;

import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JComponent;
import javax.swing.JLayer;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.config.Keybind;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Use the real Swing controls and host with a simulated game canvas and native window. */
public class OnDemandWindowTest {
    static final class Preferences implements QuickMapConfig {
        boolean preferFull;
        String modern = "";
        @Override public String mapModernBounds() { return modern; }
        @Override public boolean fullScreenDefault() { return preferFull; }
        int zoom = 5;
        @Override public int defaultZoom() { return zoom; }
        @Override public Keybind mapHotkey() { return new Keybind(KeyEvent.VK_M, KeyEvent.CTRL_DOWN_MASK); }
    }

    static final class Desktop implements AutoCloseable {
        final Preferences prefs = new Preferences();
        final Client client = mock(Client.class);
        final Frame owner = mock(Frame.class);
        final Canvas canvas = mock(Canvas.class);
        final JWindow map = mock(JWindow.class);
        final MapScreen screen = new MapScreen(null, prefs);
        final BigWindow host = new BigWindow(client, screen);
        final BigWindow.FirstClick handler = host.new FirstClick();
        final JLayer<JComponent> layer = new JLayer<>(host.frame(), handler);
        final Rectangle view = new Rectangle(-1680, 35, 1560, 970);
        /** The game's own space for floating windows. */
        final Rectangle area = new Rectangle(4, 6, 1320, 800);
        final Rectangle shown = new Rectangle();
        boolean showing, mini, mapFocused;
        Desktop() {
            when(client.getCanvas()).thenReturn(canvas);
            when(canvas.getParent()).thenReturn(owner);
            when(canvas.isShowing()).thenReturn(true);
            when(canvas.getSize()).thenAnswer(i -> view.getSize());
            when(canvas.getLocationOnScreen()).thenAnswer(i -> view.getLocation());
            when(owner.isShowing()).thenReturn(true);
            when(owner.isActive()).thenReturn(true);
            when(owner.getExtendedState()).thenAnswer(i -> mini ? Frame.ICONIFIED : Frame.NORMAL);
            when(map.getOwner()).thenReturn(owner);
            when(map.getBounds()).thenAnswer(i -> new Rectangle(shown));
            when(map.isVisible()).thenAnswer(i -> showing);
            when(map.isShowing()).thenAnswer(i -> showing);
            when(map.isFocused()).thenAnswer(i -> mapFocused);
            doAnswer(i -> { showing = i.getArgument(0); return null; }).when(map).setVisible(anyBoolean());
            doAnswer(i -> {
                shown.setBounds((Rectangle) i.getArgument(0));
                layer.setSize(shown.getSize());
                layer.doLayout();
                layer.getView().doLayout();
                screen.doLayout();
                return null;
            }).when(map).setBounds(any(Rectangle.class));
            host.window = map;
        }
        void browse() {
            var v = screen.view;
            v.setFollowing(false);
            v.setPlayer(new WorldPoint(3200, 3240, 1));
            v.choosePlane(2);
            v.jumpOrAnimate(true, 3000.5, 9550.5, 0);
            assertFalse(v.following);
        }
        void checkTracking() {
            var v = screen.view;
            assertTrue(v.following);
            assertEquals(3200.5, v.centerX, 0);
            assertEquals(3240.5, v.centerY, 0);
            assertEquals(1, v.plane);
            assertEquals(v.playerZoom(), v.zoom, 0);
            assertNull(v.selected());
        }
        void sync() {
            host.sync(MapLayout.resizable(view.width, view.height, area));
        }
        void fixed() {
            host.sync(MapLayout.fixed(765, 503, null));
        }
        void check(boolean ready, boolean visible, boolean expanded) {
            assertEquals(ready, host.canOpen);
            assertEquals(visible, host.visible);
            assertEquals(visible, host.isOpen());
            assertEquals(expanded, host.opened);
            if (visible) assertEquals(host.floating
                ? MapPlacement.physical(host.layout.area, host.layout.canvas, view) : view, shown);
        }
        @Override public void close() {
            host.dispose();
            screen.stop();
        }
    }

    @Test public void explicitFullscreenGlobeFromRegularMapStillClosesDirectly() throws Exception {
        AtomicReference<Desktop> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Desktop d = new Desktop();
            ref.set(d);
            d.sync();
            d.host.openDefault();
            assertTrue(d.host.floating);
            d.browse();
            clickGlobe(d, "Fullscreen World Map");
        });
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = ref.get()) {
                d.check(true, true, true);
                assertFalse(d.host.floating);
                assertEquals("Exit Fullscreen (Esc)", d.screen.bar.window.getToolTipText());
                d.screen.bar.window.doClick(0);
                d.check(true, false, false);
                d.checkTracking();
            }
        });
    }

    private static void clickGlobe(Desktop d, String option) {
        boolean direct = option.equals("World Map");
        MapShortcuts keys = new MapShortcuts(d.client, d.prefs, d.host);
        MenuEntry entry = mock(MenuEntry.class);
        when(entry.getParam1()).thenReturn(InterfaceID.Orbs.WORLDMAP);
        when(entry.getType()).thenReturn(MenuAction.CC_OP);
        when(entry.getOption()).thenReturn(option);
        if (!direct) keys.onMenuOpened(new MenuOpened());
        keys.mousePressed(new MouseEvent(d.canvas, MouseEvent.MOUSE_PRESSED, 0,
            MouseEvent.BUTTON1_DOWN_MASK, 1, 1, 1, false, MouseEvent.BUTTON1));
        var click = new MenuOptionClicked(entry);
        keys.onMenuOptionClicked(click);
        assertTrue(click.isConsumed());
    }

    @Test public void hiddenMapFollowsClientAndReopensWithRouteAfterCloseButtonOrEscape() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                d.check(true, false, false);
                assertSame(d.canvas, d.host.watchedCanvas);
                assertSame(d.owner, d.host.watchedFrame);
                verify(d.map, never()).setVisible(true);
                d.host.expand();
                d.host.expand();
                d.check(true, true, true);
                d.screen.setRouteClear(() -> fail("Closing the map must not clear a route"));
                d.browse();
                d.screen.closeCorner.doClick(0);
                d.checkTracking();
                d.check(true, false, false);
                d.view.translate(1680, -25);
                d.host.place();
                d.check(true, false, false);
                d.host.expand();
                d.check(true, true, true);
                assertTrue(d.screen.bar.clearRoute.isVisible());
                d.screen.search.setText("Falador");
                KeyEvent escape = new KeyEvent(d.screen.search, KeyEvent.KEY_PRESSED, 0, 0, KeyEvent.VK_ESCAPE,
                    KeyEvent.CHAR_UNDEFINED);
                d.handler.eventDispatched(escape, d.layer);
                assertTrue(escape.isConsumed());
                assertEquals("", d.screen.search.getText());
                assertTrue(d.screen.bar.clearRoute.isVisible());
                d.check(true, false, false);
            }
        });
    }

    @Test public void escapeClosesTheMapOnceThenLeavesGameInputAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                d.check(true, false, false);
                var keys = new MapShortcuts(d.client, d.prefs, d.host);
                d.host.expand();
                d.check(true, true, true);
                d.browse();
                KeyEvent close = new KeyEvent(d.canvas, KeyEvent.KEY_PRESSED, 1, 0,
                    KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED);
                keys.keyPressed(close);
                assertTrue(close.isConsumed());
                d.checkTracking();
                keys.keyReleased(new KeyEvent(d.canvas, KeyEvent.KEY_RELEASED, 2, 0,
                    KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED));
                d.check(true, false, false);

                KeyEvent gameplay = new KeyEvent(d.canvas, KeyEvent.KEY_PRESSED, 3, 0,
                    KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED);
                keys.keyPressed(gameplay);
                assertFalse(gameplay.isConsumed());
                d.check(true, false, false);
            }
        });
    }

    @Test public void theMapOpensUntilTheCanvasBecomesTooSmall() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.view.setSize(765, 503);
                d.area.setBounds(0, 0, 550, 338);
                d.sync();
                d.check(true, false, false);
                d.host.expand();
                d.check(true, true, true);
                d.host.escape();
                d.check(true, false, false);
                for (Dimension tiny : new Dimension[]{new Dimension(319, 503), new Dimension(765, 199)}) {
                    d.view.setSize(tiny);
                    d.host.place();
                    d.host.expand();
                    d.check(false, false, false);
                }
                d.view.setSize(1400, 950);
                d.sync();
                d.check(true, false, false);
            }
        });
    }

    @Test public void minimiseAndLogoutSuppressDelayedOpenAndDoNotReopenNextSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                when(d.client.getCanvas()).thenReturn(null);
                d.sync();
                d.host.place();
                d.check(false, false, false);
                when(d.client.getCanvas()).thenReturn(d.canvas);
                d.sync();
                d.check(true, false, false);
                d.mini = true;
                d.host.gameFocus.windowIconified(null);
                d.host.expand();
                d.check(false, false, false);
                d.mini = false;
                d.host.place();
                d.host.expand();
                d.check(true, true, true);
                d.mini = true;
                d.host.place();
                d.check(false, false, true);
                d.mini = false;
                d.host.place();
                d.check(true, true, true);
                d.host.sync(null);
                d.host.expand();
                d.host.place();
                d.check(false, false, false);
                d.sync();
                d.check(true, false, false);
                d.host.expand();
                d.host.dispose();
                d.host.expand();
                d.sync();
                d.check(false, false, false);
                assertNull(d.host.watchedFrame);
                assertNull(d.host.watchedCanvas);
            }
        });
    }

    @Test public void sameShortcutOpensFromGameThenClosesFromMapLayer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                MapShortcuts keys = new MapShortcuts(d.client, d.prefs, d.host);
                d.sync();
                for (int i = 0; i < 2; i++) {
                    KeyEvent press = new KeyEvent(d.canvas, KeyEvent.KEY_PRESSED, 0,
                        KeyEvent.CTRL_DOWN_MASK, KeyEvent.VK_M, 'm');
                    keys.keyPressed(press);
                    assertTrue(press.isConsumed());
                    d.check(true, true, true);
                    assertTrue(d.host.floating);
                    keys.keyReleased(new KeyEvent(d.canvas, KeyEvent.KEY_RELEASED, 1, 0, KeyEvent.VK_M, 'm'));
                    d.browse();
                    d.screen.search.setText("Camelot");
                    KeyEvent close = new KeyEvent(d.screen.search, KeyEvent.KEY_PRESSED, 2,
                        KeyEvent.CTRL_DOWN_MASK, KeyEvent.VK_M, 'm');
                    d.handler.eventDispatched(close, d.layer);
                    assertTrue(close.isConsumed());
                    d.check(true, false, false);
                    d.checkTracking();
                    keys.keyReleased(new KeyEvent(d.canvas, KeyEvent.KEY_RELEASED, 3, 0, KeyEvent.VK_M, 'm'));
                }
            }
        });
    }

    @Test public void hidingFocusedSearchReturnsKeysToTheActiveGame() throws Exception {
        AtomicReference<Desktop> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Desktop d = new Desktop();
            ref.set(d);
            d.sync();
            d.host.expand();
            d.mapFocused = true;
            d.screen.search.setText("Lumbridge");
            d.host.escape();
        });
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = ref.get()) {
                d.check(true, false, false);
                verify(d.map).setFocusableWindowState(false);
                verify(d.canvas).requestFocusInWindow();
            }
        });
    }

    @Test public void floatingFollowsTheClientAndEndsAtLogout() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                d.host.openFloating();
                d.view.translate(83, 46);
                d.host.place();
                d.check(true, true, true);
                d.mini = true;
                d.host.place();
                d.check(false, false, true);
                d.mini = false;
                d.host.place();
                d.check(true, true, true);
                assertSame(d.screen, d.screen.view.getParent());
                assertTrue(d.screen.closeCorner.isVisible());
                d.host.sync(null);
                d.check(false, false, false);
                assertFalse(d.host.floating);
                d.sync();
                d.check(true, false, false);
            }
        });
    }

    @Test public void cornerButtonGoesFullscreenAndBackWithoutMovingTheMap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                d.host.openDefault();
                d.screen.doLayout();
                assertTrue(d.screen.closeCorner.isVisible());
                var corner = d.screen.bar.window;
                assertEquals("Fullscreen", corner.getToolTipText());
                assertEquals(d.screen.getWidth() - 5, corner.getX() + corner.getWidth());
                d.screen.setRouteClear(() -> fail("Changing the map surface must keep the route"));
                d.browse();
                double zoom = d.screen.view.zoom;
                d.screen.bar.window.doClick(0);
                d.check(true, true, true);
                assertFalse(d.host.floating);
                assertTrue(d.screen.closeCorner.isVisible());
                assertEquals("Return to map", corner.getToolTipText());
                d.screen.bar.window.doClick(0);
                d.check(true, true, true);
                assertTrue(d.host.floating);
                assertEquals("Fullscreen", corner.getToolTipText());
                assertEquals(3000.5, d.screen.view.centerX, 0);
                assertEquals(9550.5, d.screen.view.centerY, 0);
                assertEquals(zoom, d.screen.view.zoom, 0);
                assertTrue(d.screen.bar.clearRoute.isVisible());
                d.screen.closeCorner.doClick(0);
                d.check(true, false, false);
                d.checkTracking();
            }
        });
    }

    @Test public void fullscreenOnlyReturnsToTheFloatingMapThatItCameFrom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.sync();
                MapShortcuts keys = new MapShortcuts(d.client, d.prefs, d.host);
                for (int code : new int[]{KeyEvent.VK_UNDEFINED, KeyEvent.VK_ESCAPE, KeyEvent.VK_M}) {
                    d.host.openFloating();
                    d.browse();
                    d.screen.bar.window.doClick(0);
                    assertEquals("Return to map", d.screen.bar.window.getToolTipText());
                    d.screen.bar.window.doClick(0);
                    d.check(true, true, true);
                    assertTrue(d.host.floating);
                    d.screen.bar.window.doClick(0);
                    if (code == KeyEvent.VK_UNDEFINED) {
                        d.screen.closeCorner.doClick(0);
                    } else {
                        int mods = code == KeyEvent.VK_M ? KeyEvent.CTRL_DOWN_MASK : 0;
                        var press = new KeyEvent(d.canvas, KeyEvent.KEY_PRESSED, 0, mods, code, KeyEvent.CHAR_UNDEFINED);
                        keys.keyPressed(press);
                        assertTrue(press.isConsumed());
                        keys.keyReleased(new KeyEvent(d.canvas, KeyEvent.KEY_RELEASED, 1, 0, code, KeyEvent.CHAR_UNDEFINED));
                    }
                    d.check(true, false, false);
                    d.checkTracking();
                    d.prefs.preferFull = true;
                    d.host.openDefault();
                    d.screen.doLayout();
                    assertEquals("Exit Fullscreen (Esc)", d.screen.bar.window.getToolTipText());
                    d.screen.bar.window.doClick(0);
                    d.check(true, false, false);
                    // The hotkey opens and closes a fullscreen map without a stop at the floating one.
                    d.host.openDefault();
                    d.check(true, true, true);
                    assertFalse(d.host.floating);
                    d.host.escape();
                    d.check(true, false, false);
                }
            }
        });
    }

    private static void checkFixedMap(Desktop d, boolean full, boolean fromMap) {
        d.check(true, true, true);
        assertEquals(!full, d.host.floating);
        assertFalse(d.host.resize.canEdit());
        if (!full) assertEquals(MapPlacement.physical(new Rectangle(4, 4, 512, 334), new Dimension(765, 503), d.view), d.shown);
        var corner = d.screen.bar.window;
        assertEquals(fromMap ? "Return to map" : full ? "Exit Fullscreen (Esc)" : "Fullscreen", corner.getToolTipText());
        for (var button : new JComponent[]{corner, d.screen.closeCorner}) {
            var at = SwingUtilities.convertPoint(button, button.getWidth() / 2, button.getHeight() / 2, d.screen);
            assertSame(button, SwingUtilities.getDeepestComponentAt(d.screen, at.x, at.y));
        }
    }

    @Test public void fixedRespectsFullscreenDefaultAndCanExpandFromTheScene() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.prefs.preferFull = true;
                d.view.setSize(765, 503);
                d.fixed();
                d.check(true, false, false);
                d.host.openDefault();
                checkFixedMap(d, true, false);
                d.screen.doLayout();
                checkFixedMap(d, true, false);
                d.screen.closeCorner.doClick(0);
                d.check(true, false, false);
                d.host.openFloating();
                checkFixedMap(d, false, false);
                d.screen.bar.window.doClick(0);
                checkFixedMap(d, true, true);
                d.screen.doLayout();
                d.screen.bar.icons.doClick(0);
                d.screen.doLayout();
                assertTrue(d.screen.icons.isVisible());
                checkFixedMap(d, true, true);
                assertTrue(d.host.escape());
                d.check(true, false, false);
                assertTrue(d.prefs.preferFull);
            }
        });
    }

    @Test public void fixedGlobeEntriesChooseSceneOrFrameAndExitDirectly() throws Exception {
        for (String option : new String[]{"World Map", "Floating World Map", "Fullscreen World Map"}) {
            AtomicReference<Desktop> ref = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                Desktop d = new Desktop();
                ref.set(d);
                d.prefs.preferFull = option.equals("Floating World Map");
                d.view.setSize(765, 503);
                d.fixed();
                clickGlobe(d, option);
            });
            SwingUtilities.invokeAndWait(() -> {
                try (Desktop d = ref.get()) {
                    checkFixedMap(d, option.startsWith("Fullscreen"), false);
                    d.screen.closeCorner.doClick(0);
                    d.check(true, false, false);
                }
            });
        }
    }

    @Test public void fixedSceneFollowsStretchedCanvasUntilExpanded() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = new Desktop()) {
                d.fixed();
                d.host.openDefault();
                checkFixedMap(d, false, false);
                d.browse();
                d.view.setBounds(81, 37, 956, 629);
                d.host.place();
                checkFixedMap(d, false, false);
                d.screen.bar.window.doClick(0);
                checkFixedMap(d, true, true);
                assertEquals(3000.5, d.screen.view.centerX, 0);
                assertEquals(9550.5, d.screen.view.centerY, 0);
                d.screen.bar.window.doClick(0);
                checkFixedMap(d, false, false);
                assertEquals(3000.5, d.screen.view.centerX, 0);
                assertEquals(9550.5, d.screen.view.centerY, 0);
                d.screen.closeCorner.doClick(0);
                d.check(true, false, false);
                d.host.openDefault();
                checkFixedMap(d, false, false);
            }
        });
    }

    @Test public void aNewDefaultZoomShowsAtTheNextOpeningButNeverMovesAnOpenMap() throws Exception {
        AtomicReference<Desktop> ref = new AtomicReference<>();
        var service = new AtlasService();
        var changed = new net.runelite.client.events.ConfigChanged();
        changed.setGroup(QuickMapConfig.GROUP);
        changed.setKey("defaultZoom");
        SwingUtilities.invokeAndWait(() -> {
            Desktop d = new Desktop();
            ref.set(d);
            service.screen = d.screen;
            service.fullMap = d.host;
            d.sync();
            d.screen.view.setMaps(new BaseMaps(java.util.List.of(new BaseMap(0, "Surface", 0, 0, 6400, 6400, 3200, 3200, 0))));
            d.screen.view.setPlayer(new WorldPoint(3200, 3240, 0));
            d.host.openFloating();
            assertEquals(2, d.screen.view.zoom, 0);
            d.prefs.zoom = 9;
        });
        service.onConfigChanged(changed);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(2, ref.get().screen.view.zoom, 0);
            ref.get().host.escape();
            ref.get().prefs.zoom = 8;
        });
        service.onConfigChanged(changed);
        SwingUtilities.invokeAndWait(() -> {
            try (Desktop d = ref.get()) {
                d.host.openFloating();
                assertEquals(d.screen.view.playerZoom(), d.screen.view.zoom, 0);
                assertTrue(d.screen.view.zoom > 3);
                assertTrue(d.screen.view.following);
            }
        });
    }
}
