package com.quickmap;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import net.runelite.client.ui.FontManager;
import static java.lang.Math.*;

/** The row of controls below the map. */
final class MapBar extends JPanel {
    static final int HEIGHT = 36;
    private static final int GAP = 4, MARGIN = 5, TILE = 28, SMALL = 30;
    /** Center Map and Clear route: their height on the bar, then above it, and the narrowest that shows the words. */
    private static final int RAISED = 30, FLOATING = 36, WORDS = 104;
    static final Color GOLD = GameSkin.ORANGE, INK = new Color(0x201b16), BRONZE = new Color(0x897b64);
    static final Color SKY = new Color(0x9cd9fa);
    static final Color PAPER = GameSkin.WHITE, SHADE = new Color(0x493e33);
    static final Font LABEL = FontManager.getRunescapeBoldFont();

    final MapScreen screen;
    final MapView view;
    final Timer clock = new Timer(240, e -> sync());
    final Tile icons = new Tile(0) {
        @Override void content(Graphics2D g, int w, int y) {
            for (int i = 0; i < 4; i++) {
                int x = 9 + i % 2 * 7, top = y - 6 + i / 2 * 7;
                g.setColor(GameSkin.EDGE);
                g.fillRect(x + 1, top + 1, 5, 5);
                g.setColor(hot() ? GameSkin.LIT : GameSkin.BRASS);
                g.fillRect(x, top, 5, 5);
            }
            if (w >= 90) words(g, "Highlight", 31, y);
        }
    };
    /** The map in view. It opens the list of maps. */
    final Tile region = new Tile(0) {
        @Override void content(Graphics2D g, int w, int y) {
            int arrow = w - 13;
            if (w >= 60) {
                words(g, GameSkin.shorten(getText(), g.getFontMetrics(), w - 38), 9, y);
                GameSkin.split(g, w - 27, TILE);
            }
            g.setColor(GameSkin.EDGE);
            for (int i = 0; i < 6; i++) g.fillRect(arrow - 6 + i, y - 3 + i, 12 - 2 * i, 2);
            g.setColor(hot() ? GameSkin.LIT : GameSkin.BRASS);
            for (int i = 0; i < 5; i++) g.fillRect(arrow - 5 + i, y - 3 + i, 10 - 2 * i, 1);
        }
    };
    final Tile down = new Tile(-1, "FLOOR_DOWN"), up = new Tile(1, "FLOOR_UP");
    final Tile zoomOut = new Tile(-1, "MINUS"), zoomIn = new Tile(1, "PLUS");
    final Tile window = new Tile(0) {
        @Override void content(Graphics2D g, int w, int y) {
            boolean words = w > SMALL;
            GameSkin.windowCorners(g, words ? 8 : 6, y - 9, 18, 18, 6, large(), hot());
            if (words) words(g, "Exit Fullscreen", 34, y);
        }
    };
    /** In place of the floor and zoom while a notice covers the map. */
    final RuneButton browse = new RuneButton("View Gielinor", "BROWSE");
    /** These two stand out. They float above the bar where it has no room for their words. */
    final RuneButton centre = new RuneButton("Center Map", "CENTRE");
    final RuneButton clearRoute = new RuneButton("Clear route", "CLOSE");

    MapBar(MapScreen screen) {
        super(null);
        this.screen = screen;
        view = screen.view;
        view.centerAction = () -> {
            clearPlaceSearch();
            view.recenter();
        };
        on(icons, "Highlight", () -> screen.showIcons(!screen.icons.isVisible()));
        on(region, "Quick search", () -> {
            screen.typing.stop();
            if (screen.resultsShown()) screen.results.setVisible(false);
            screen.showMapPicker();
        });
        on(down, "Floor down", () -> view.choosePlane(view.plane - 1));
        on(up, "Floor up", () -> view.choosePlane(view.plane + 1));
        on(zoomOut, "Zoom out", () -> view.zoomBy(-1));
        on(zoomIn, "Zoom in", () -> view.zoomBy(1));
        on(window, "Fullscreen", () -> {
            BigWindow host = view.windowControls;
            if (host == null) return;
            if (!large()) host.expandFromMap();
            else if (host.returnToMap) host.openFloating();
            else host.escape();
        });
        on(browse, "View Gielinor", () -> {
            if (!view.noticeVisible() || !view.canAscend()) return;
            clearPlaceSearch();
            view.viewEntrance();
        });
        browse.setForeground(SKY);
        on(centre, "Center Map", () -> view.centerAction.run());
        on(clearRoute, "Clear route", () -> {
            if (view.routeClear != null) view.routeClear.run();
        });
        clearRoute.setToolTipText("Clear route (Shift + click anywhere on the map)");

        HintField search = screen.search;
        search.setFont(GameSkin.BODY);
        search.setForeground(PAPER);
        search.setCaretColor(GOLD);
        search.setBackground(GameSkin.TILE);
        search.setBorder(new CompoundBorder(
            new CompoundBorder(new LineBorder(GameSkin.TILE_EDGE), new LineBorder(GameSkin.TILE_RIM)),
            new EmptyBorder(0, 6 + HintField.GLYPH_SPACE, 0, 1 + HintField.GLYPH_SPACE)));
        search.putClientProperty("html.disable", true);
        for (var control : new JComponent[]{icons, search, region, down, up, zoomOut, zoomIn, browse, window}) {
            add(control);
        }
        view.stateChanged = this::sync;
        // Only a map that shows needs live controls.
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) {
                sync();
                clock.start();
            } else {
                clock.stop();
            }
        });
        sync();
    }

    private void on(RuneButton button, String tip, Runnable action) {
        button.describe(tip);
        button.addActionListener(e -> {
            action.run();
            sync();
        });
    }

    private void clearPlaceSearch() {
        screen.search.setText("");
        screen.clearSearch();
        releaseSearch();
    }

    void releaseSearch() {
        screen.typing.stop();
        if (screen.resultsShown()) screen.results.setVisible(false);
        if (view.windowControls != null) SwingUtilities.invokeLater(view.windowControls::giveKeysBack);
    }

    void sync() {
        boolean notice = view.noticeVisible(), door = view.hasEntrance();
        String name = notice || view.map == null ? "Choose a map" : view.map.name;
        if (!name.equals(region.getText())) region.setText(name);
        icons.setSelected(screen.icons.isVisible() || screen.icons.chosen != null);
        var here = view.context == null ? view.shown(view.player()) : null;
        String floor = notice ? "" : " (on floor " + view.plane
            + (here == null || here.getPlane() == view.plane ? ")" : ", you are on " + here.getPlane() + ")");
        down.setEnabled(!notice && view.plane > 0);
        down.describe("Floor down" + floor);
        up.setEnabled(!notice && view.plane < 3);
        up.describe("Floor up" + floor);
        // Use the destination so the buttons react to the wheel at once, even mid-animation.
        zoomIn.setEnabled(!notice && view.targetZoom < MapView.MAX_ZOOM);
        zoomOut.setEnabled(!notice && view.targetZoom > view.minZoom());
        browse.setEnabled(notice && view.canAscend());
        browse.setText(door ? "View Entrance" : "View Gielinor");
        browse.describe(door ? "Show the entrance on the map" : "Browse the surface of Gielinor");
        // Opened directly, leaving fullscreen closes the map, as Esc does.
        window.describe(!large() ? "Fullscreen" : view.windowControls.returnToMap ? "Return to map" : "Exit Fullscreen (Esc)");

        screen.syncMarked();
        boolean away = view.canCenter(), route = view.routeClear != null;
        if (notice != browse.isVisible() || away != centre.isVisible() || route != clearRoute.isVisible()) {
            browse.setVisible(notice);
            for (var tile : new Tile[]{down, up, zoomOut, zoomIn}) tile.setVisible(!notice);
            centre.setVisible(away);
            clearRoute.setVisible(route);
            // One that is hidden under the mouse never hears it leave.
            for (var button : new RuneButton[]{browse, centre, clearRoute}) {
                if (!button.isVisible()) button.getModel().setRollover(false);
            }
            screen.revalidate();
            screen.repaint();
        }
    }

    boolean large() {
        return view.windowControls != null && view.windowControls.opened && !view.windowControls.floating;
    }

    /** Also places Center Map and Clear route, which belong to the screen as they can leave the bar. */
    @Override public void doLayout() {
        int w = getWidth(), top = (HEIGHT - TILE) / 2 + 1;
        boolean wide = w > 700, notice = browse.isVisible();
        int key = wide ? 100 : SMALL, exit = large() && w >= 600 ? 134 : SMALL, half = wide ? 32 : 29;
        int middle = notice ? wide ? 170 : 130 : 4 * half + GAP;
        int search = wide ? 180 : 140, name = wide ? 160 : 146;
        int free = w - 2 * MARGIN - key - middle - exit - 4 * GAP;
        if (search + name > free) {
            name = free * 51 / 100;
            if (name < 70) name = 26;
            search = max(0, free - name);
        }
        int x = MARGIN;
        icons.setBounds(x, top, key, TILE);
        screen.search.setBounds(x += key + GAP, top, search, TILE);
        region.setBounds(x += search + GAP, top, name, TILE);
        x += name + GAP;
        int right = w - MARGIN - exit;
        window.setBounds(right, top, exit, TILE);
        right -= GAP;
        // In the middle of the window where there is room, else beside the map's name.
        x = max(x, min((w - middle) / 2, right - middle));
        browse.setBounds(x, top, middle, TILE);
        down.setBounds(x, top, half, TILE);
        up.setBounds(x + half, top, half, TILE);
        zoomOut.setBounds(x + 2 * half + GAP, top, half, TILE);
        zoomIn.setBounds(x + 3 * half + GAP, top, half, TILE);
        placeRaised(x + middle + 3 * GAP, right - GAP);
    }

    private void placeRaised(int left, int right) {
        boolean both = centre.isVisible() && clearRoute.isVisible();
        int width = min(150, both ? (right - left - 6) / 2 : right - left);
        if (width >= WORDS) {
            int x = (left + right - (both ? 2 * width + 6 : width)) / 2, y = getY() + (HEIGHT - RAISED) / 2 + 1;
            centre.setBounds(x, y, width, RAISED);
            clearRoute.setBounds(both ? x + width + 6 : x, y, width, RAISED);
            return;
        }
        Rectangle map = view.getBounds();
        int y = getY() - FLOATING - 8, middle = map.x + map.width / 2;
        int big = max(0, min(132, map.width - 12)), clear = min(112, big);
        // Clear route keeps the corner under the X. Center Map moves aside, or above it on a tiny map.
        int corner = map.x + map.width - clear - 5, x = middle - big / 2;
        clearRoute.setBounds(corner, y, clear, FLOATING);
        if (both && x + big + 6 > corner) {
            if (corner - big - 12 >= map.x) x = corner - big - 6;
            else y -= FLOATING + 4;
        }
        centre.setBounds(x, y, big, FLOATING);
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setPaint(GameSkin.PANEL);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setColor(INK);
        g.fillRect(0, 0, getWidth(), 1);
        g.setColor(BRONZE.darker());
        g.fillRect(0, 1, getWidth(), 1);
        g.dispose();
    }

    static void decorate(JPopupMenu menu) {
        menu.setBackground(SHADE);
        menu.setBorder(new CompoundBorder(new LineBorder(INK), new LineBorder(BRONZE)));
        for (Component c : menu.getComponents()) {
            if (c instanceof JMenuItem) {
                GameSkin.styleMenuItem((JMenuItem) c);
                if (c instanceof JMenu) decorate(((JMenu) c).getPopupMenu());
            }
        }
    }

    /** The one look of every ordinary control. A left (-1) and a right (1) half join into one tile. */
    static class Tile extends RuneButton {
        private final int side;

        Tile(int side) {
            this(side, null);
        }

        Tile(int side, String glyph) {
            super("", glyph);
            this.side = side;
            setFont(GameSkin.BODY);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            int w = getWidth(), h = getHeight();
            // The other half is drawn too, outside this one's bounds.
            GameSkin.tile(g, side > 0 ? -w : 0, side == 0 ? w : 2 * w, h, isSelected(), hot(), down());
            if (side != 0) GameSkin.split(g, side < 0 ? w - 1 : -1, h);
            g.setFont(getFont());
            content(g, w, h / 2 + (down() ? 1 : 0));
            g.dispose();
        }

        void content(Graphics2D g, int w, int y) {
            GameSkin.symbol(g, glyph, w / 2, y, isEnabled(), hot(), 24);
        }

        void words(Graphics2D g, String text, int x, int y) {
            GameSkin.text(g, text, x, y, hot() ? Color.YELLOW : PAPER);
        }
    }
}
