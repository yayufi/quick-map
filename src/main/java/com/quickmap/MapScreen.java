package com.quickmap;


import static com.quickmap.PoiType.t;
import static javax.swing.BorderFactory.*;
import static com.quickmap.MapView.*;
import static com.quickmap.PoiIcons.*;
import static com.quickmap.SearchResults.*;

import static com.quickmap.SearchIndex.Type.*;
import static java.lang.Math.*;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import javax.swing.*;
import javax.swing.Timer;
import net.runelite.api.coords.WorldPoint;
import com.quickmap.MapData.Place;

/** The map, the bar of controls below it and the key that opens on its left. */
class MapScreen extends JPanel {
    static final int MAX_RESULTS = 20;

    final MapView view;
    final RuneButton closeCorner = new RuneButton("", "CLOSE");
    final HintField search = new HintField(() -> "Search places...");
    final QuickMapConfig config;

    final IconPanel icons;
    final MapBar bar;
    /** Names the kind that is marked, over the map's corner. A click unmarks it, whether or not the key is open. */
    final MapBar.Tile marked = new MapBar.Tile(0) {
        @Override void content(Graphics2D g, int w, int y) {
            var picture = icons.picture(getText());
            if (picture != null) picture.paintIcon(this, g, 13 - picture.getIconWidth() / 2, y - picture.getIconHeight() / 2);
            words(g, GameSkin.shorten(getText(), g.getFontMetrics(), w - 56), 25, y);
            g.setColor(GameSkin.TILE_EDGE);
            g.fillRect(w - 26, 2, 1, getHeight() - 4);
            g.setColor(new Color(hot() ? 0xa3302a : 0x7d1f1b));
            g.fillRect(w - 25, 2, 23, getHeight() - 4);
            GameSkin.symbol(g, "CLOSE", w - 14, y, true, hot(), 24);
        }
    };
    private Runnable clearAction;

    MapScreen(TileCache tiles, QuickMapConfig config) {
        super(null);
        this.config = config;
        setOpaque(false);
        view = new MapView(tiles, config);
        search.setToolTipText("Type a place name and press Enter to center the map.");
        search.getAccessibleContext().setAccessibleName("Search places");
        BigWindow.typable(search);
        search.addActionListener(e -> chooseFirst());
        search.cleared = this::clearSearch;
        // The arrow keys move through the suggestions; Escape closes them, then clears what was typed.
        HintField.bind(search, KeyEvent.VK_DOWN, "down", () -> move(1), () -> true);
        HintField.bind(search, KeyEvent.VK_UP, "up", () -> move(-1), () -> true);
        HintField.bind(search, KeyEvent.VK_ESCAPE, "leave", () -> {
            if (resultsShown()) {
                results.setVisible(false);
                highlighted = -1;
            } else {
                search.setText("");
            }
        }, () -> resultsShown() || !search.getText().isEmpty());
        // Clicked again: what the field holds shows at once, not only after more typing.
        search.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                typing.stop();
                if (!resultsShown()) {
                    showResults();
                }
            }
        });
        HintField.onEdit(search, typing::restart);
        typing.setRepeats(false);
        icons = new IconPanel(config, this::choose);
        bar = new MapBar(this);
        closeCorner.setToolTipText("Exit Map (Esc)");
        closeCorner.getAccessibleContext().setAccessibleName("Exit Map");
        closeCorner.addActionListener(e -> {
            if (view.windowControls != null) view.windowControls.escape();
        });
        marked.addActionListener(e -> choose((String) null));
        // The first is on top. A click on one of these buttons never reaches the map below it.
        for (var button : new RuneButton[]{closeCorner, bar.centre, bar.clearRoute, marked}) {
            add(button);
            button.addMouseWheelListener(e -> view.dispatchEvent(SwingUtilities.convertMouseEvent(button, e, view)));
        }
        add(bar);
        add(icons);
        add(view);
        // Center Map is not one of these: it hides only what a click on it brings back.
        view.covers = () -> {
            var covers = new ArrayList<Rectangle>();
            for (var button : new RuneButton[]{closeCorner, marked, bar.clearRoute}) {
                var at = button.getBounds();
                if (button.isVisible() && at.intersects(view.getBounds())) {
                    at.translate(-view.getX(), -view.getY());
                    covers.add(at);
                }
            }
            return covers;
        };
    }

    /** The route planner runs its UI callbacks on the Swing thread. */
    void setRouteClear(Runnable clear) {
        if (clearAction == clear) return;
        clearAction = clear;
        view.routeClear = clear == null ? null : () -> {
            setRouteClear(null);
            clear.run();
        };
        bar.sync();
    }

    @Override public boolean isOptimizedDrawingEnabled() {
        return false; // The buttons are siblings painted over the map and the bar.
    }

    @Override public void doLayout() {
        int w = getWidth(), h = max(0, getHeight() - MapBar.HEIGHT);
        int key = icons.isVisible() ? min(IconPanel.WIDTH, w / 2) : 0;
        icons.setBounds(0, 0, key, h);
        view.setBounds(key, 0, w - key, h);
        closeCorner.setBounds(w - 34, 5, 29, 29);
        int words = marked.getFontMetrics(marked.getFont()).stringWidth(marked.getText());
        marked.setBounds(key + 6, 6, max(0, min(words + 58, w - key - 46)), 26);
        bar.setBounds(0, h, w, MapBar.HEIGHT);
        // It also places buttons of this panel, and Swing skips it when only its position changes.
        bar.doLayout();
    }

    void clearSearch() {
        typing.stop();
        highlighted = -1;
        if (results != null) {
            results.setVisible(false);
            results = null;
        }
    }

    /** Avoid a delayed suggestion popup after navigation. Leave any active route intact. */
    private void finishSearch() {
        view.select(null);
        search.setText("");
        clearSearch();
        bar.releaseSearch();
    }

    void showIcons(boolean show) {
        icons.setVisible(show);
        bar.sync();
        revalidate();
        repaint();
    }

    /** Marks every place of a kind on the map, or none for null. */
    void choose(String kind) {
        icons.setChosen(kind);
        markChosen();
        bar.sync();
    }

    /** Shown while there is something to unmark. */
    void syncMarked() {
        String kind = icons.chosen;
        boolean show = kind != null && !view.iconsOff.contains(kind) && !view.noticeVisible();
        view.tipsTop = show ? 36 : 0;
        if (show == marked.isVisible() && (!show || kind.equals(marked.getText()))) return;
        if (show) {
            marked.setText(kind);
            marked.describe("Unselect " + kind);
        } else {
            marked.getModel().setRollover(false);
        }
        marked.setVisible(show);
        revalidate();
        repaint();
    }

    private void markChosen() {
        Set<Poi> places = Collections.newSetFromMap(new IdentityHashMap<>());
        if (icons.chosen != null && data != null) {
            for (var poi : data.pois) {
                if (poi.members().stream().anyMatch(m -> icons.chosen.equalsIgnoreCase(m.toggle()))) places.add(poi);
            }
            for (var icon : data.icons) if (icons.chosen.equalsIgnoreCase(icon.toggle)) places.add(icon.poi);
        }
        view.setMarked(places);
    }

    /** After a group is turned on or off in the settings. */
    void applyFilters() {
        view.setIconsOff(IconFilters.hidden(icons.kinds, config));
        icons.rebuild();
        syncMarked();
    }

    /** Scenery can add icons after the map loads. */
    void iconsChanged() {
        icons.setData(data);
        view.setIconsOff(IconFilters.hidden(icons.kinds, config));
        markChosen();
    }

    static JScrollPane scroll(JComponent content) {
        var scroll = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(createEmptyBorder());
        scroll.setBackground(MapBar.SHADE);
        scroll.getViewport().setBackground(MapBar.SHADE);
        ScrollSkin.scrollBar(scroll.getVerticalScrollBar());
        ScrollSkin.scrollBar(scroll.getHorizontalScrollBar());
        return scroll;
    }

    void showMapPicker() {
        JPopupMenu menu = quickSearch(view.maps());
        if (menu.getComponentCount() == 0) return;
        menu.show(bar.region, 0, -menu.getPreferredSize().height);
    }

    JPopupMenu quickSearch(BaseMaps maps) {
        var menu = new JPopupMenu();
        if (maps == null) return menu;
        for (String range : t("msRanges").split(" ")) {
            var sub = new JMenu(range);
            char from = range.charAt(0), to = range.charAt(range.length() - 1);
            for (var entry : maps.quickSearch.entries.entrySet()) {
                String name = entry.getKey();
                char first = name.isEmpty() ? ' ' : Character.toUpperCase(name.charAt(0));
                if (first >= from && first <= to || to == 'Z' && (first < 'A' || first > 'Z')) {
                    sub.add(mapItem(name, entry.getValue()));
                }
            }
            if (sub.getItemCount() > 0) {
                menu.add(sub);
            }
        }
        MapBar.decorate(menu);
        return menu;
    }

    private JMenuItem mapItem(String label, QuickSearch.Target target) {
        var item = plainItem(label);
        item.addActionListener(e -> open(label, target));
        return item;
    }

    private void open(String label, QuickSearch.Target target) {
        if (target.map.maps != view.maps()) return; // The atlas reloaded while the menu was open.
        if (target.position == null) {
            openMap(target.map);
        } else {
            finishSearch();
            view.showLocation(target.map, target.position, target.highlight ? label : null);
        }
    }

    void opened() {
        view.jumpToPlayer();
        if (view.windowControls != null && view.windowControls.opened) view.browseOnExpand();
        bar.sync();
    }

    /** What {@link #setData} gave, with the place search and the kinds of places. */
    MapData data;

    void setData(BaseMaps baseMaps, MapData data) {
        var previous = view.selected();
        view.setMaps(baseMaps);
        view.setPois(data.pois, data.hidden);
        view.setLabels(data.labels);
        view.select(previous == null ? null : data.pois.stream()
            .filter(poi -> poi.type == previous.type && poi.location.equals(previous.location)).findFirst().orElse(null));
        this.data = data;
        iconsChanged();
        // Results on screen belong to the maps before, or say that places are loading.
        if (resultsShown()) showResults();
    }

    void setUnlocks(Unlocks unlocks) {
        view.setUnlocks(unlocks);
    }

    /** A kind of place by its label, from the data shown: never waits for the search index. */
    KindIndex.Kind kind(String label) {
        return data == null ? null : data.kinds.all().stream().filter(kind -> kind.label.equalsIgnoreCase(label))
            .findFirst().orElse(null);
    }

    void stop() {
        typing.stop();
        bar.clock.stop();
        view.stop();
        clearSearch();
    }

    BaseMap myMap() {
        return view.context == null ? view.mapOf(view.player()) : null;
    }

    void openMap(BaseMap map) {
        finishSearch();
        view.setFollowing(false);
        boolean mine = myMap() == map;
        if (!mine) view.setPlane(0);
        if (!mine && view.tiles != null && view.tiles.hasPictures(map) && map.maps != null && map.maps.local != null) {
            var image = map.maps.local.charts.byId(map.id);
            if (image != null) {
                // Fit the actual picture. Some native map rectangles include large empty extensions.
                double fit = min(max(80, view.getWidth() - 20) / (double) max(1, image.getMaxX() - image.getMinX()),
                    max(80, view.getHeight() - 20) / (double) max(1, image.getMaxY() - image.getMinY()));
                var center = new WorldPoint((image.getMinX() + image.getMaxX()) / 2,
                    (image.getMinY() + image.getMaxY()) / 2, 0);
                // Sparse charts may have an empty centre, so retain the known in-bounds focus.
                if (!image.contains(center.getX(), center.getY())) center = new WorldPoint(map.centerX, map.centerY, 0);
                view.showMap(map, center, min(2, Math.log(fit) / Math.log(2)));
                return;
            }
        }
        view.showMap(map, mine ? shownOn(map, view.player()) : null, mine ? view.playerZoom() : fitZoom(map));
    }

    double fitZoom(BaseMap map) {
        // Broken bounds must not make the zoom infinite or NaN.
        double zoom = MapView.fit(map, max(100, view.getWidth()), max(100, view.getHeight()));
        return Double.isFinite(zoom) ? max(MIN_ZOOM, min(2, zoom)) : view.playerZoom();
    }

    /** Results while typing only after a short pause. */
    final Timer typing = new Timer(250, e -> showResults());
    SearchPopup results;
    /** What the results are for. */
    private String searched = "";

    /** Enter and the arrow keys never act on the results of what was typed before. */
    private void updateResults() {
        typing.stop();
        if (!resultsShown() || !searched.equals(search.getText().trim())) showResults();
    }

    void showResults() {
        String typed = search.getText().trim();
        searched = typed;
        if (results != null) {
            results.setVisible(false);
            results = null;
        }
        if (typed.length() < 2 || !search.isShowing()) {
            return;
        }
        var found = placeResults(typed, MAX_RESULTS);
        if (found.isEmpty()) found.add(disabled(data == null ? "Loading places..." : "No places found"));
        var menu = new SearchPopup(found);
        highlighted = -1;
        Canvas canvas = view.windowControls == null ? null : view.windowControls.watchedCanvas;
        if (menu.open(search, canvas)) results = menu;
    }

    boolean resultsShown() {
        return results != null && results.isVisible();
    }

    /** The suggestion the arrow keys moved to, lit in the popup; -1 for none. */
    int highlighted = -1;

    /** Ignore the disabled status row when navigating by keyboard. */
    List<JMenuItem> choosable() {
        var items = new ArrayList<JMenuItem>();
        if (resultsShown()) {
            for (Component item : results.getComponents()) {
                if (item instanceof JMenuItem && item.isEnabled()) {
                    items.add((JMenuItem) item);
                }
            }
        }
        return items;
    }

    /** Lights the suggestion {@code by} places on from the lit one, round the ends. */
    void move(int by) {
        updateResults();
        var items = choosable();
        if (items.isEmpty()) {
            return;
        }
        if (highlighted < 0 || !items.get(highlighted).isVisible()) {
            highlighted = by > 0 ? results.firstVisible() : Math.floorMod(results.firstVisible() - 1, items.size());
        } else {
            highlighted = Math.floorMod(highlighted + by, items.size());
        }
        results.reveal(highlighted);
        for (int i = 0; i < items.size(); i++) {
            items.get(i).setArmed(i == highlighted);
        }
    }

    /** Enter: the suggestion lit by the arrow keys, else the first that can be chosen. */
    void chooseFirst() {
        updateResults();
        var menu = results;
        var items = choosable();
        if (menu == null || items.isEmpty()) {
            return;
        }
        var chosen = items.get(highlighted >= 0 && highlighted < items.size() && items.get(highlighted).isVisible()
            ? highlighted : menu.firstVisible());
        menu.setVisible(false);
        chosen.doClick(0);
    }

    List<JMenuItem> placeResults(String query, int max) {
        var menu = new ArrayList<JMenuItem>();
        if (data == null) return menu;
        // Keep the game's own named locations, including labels such as the Wyverns area.
        var hits = data.search.find(query, MAX_RESULTS * 2, hit -> hit.type != ICON
            || ((Poi) hit.target).map != null);
        int shown = 0, shownGameIcons = 0;
        for (var hit : hits) {
            // At most 8 game icons.
            if (shown >= max || hit.type == GAME_ICON && ++shownGameIcons > 8) {
                continue;
            }
            shown++;
            var item = plainItem(hit.label);
            if (hit.icon != null) {
                // As the map draws it; a kind of the game's icons ("Task board") as its first place.
                var poi = hit.target instanceof Poi ? (Poi) hit.target
                    : hit.icon == PoiType.GAME_ICON ? ((KindIndex.Kind) hit.target).entries.get(0).poi : null;
                item.setIcon(new ImageIcon(poi != null ? view.image(poi, 14) : image(hit.icon, null, false, 14)));
            } else if (hit.type == KIND || hit.type == KIND_PLACE) {
                item.setIcon(new ImageIcon(dotIcon()));
            }
            item.addActionListener(e -> choose(hit));
            menu.add(item);
        }
        return menu;
    }

    static JMenuItem disabled(String text) {
        var item = new JMenuItem(text);
        item.setEnabled(false);
        return item;
    }

    void choose(SearchIndex.Hit hit) {
        if (hit.type == MAP) {
            if (hit.target instanceof QuickSearch.Target) open(hit.label, (QuickSearch.Target) hit.target);
            else openMap((BaseMap) hit.target);
            return;
        }
        finishSearch();
        if (hit.type == PLACE) {
            view.focus(((Place) hit.target).point);
        } else if (hit.type == KIND_PLACE && hit.point != null) {
            // A named result is exact, even when a closer example exists.
            view.focus(hit.point);
        } else if (hit.type == KIND || hit.type == KIND_PLACE) {
            var kind = (KindIndex.Kind) hit.target;
            var groups = new ArrayList<>(kind.groups);
            if (groups.isEmpty()) {
                for (var entry : kind.entries) {
                    if (entry.point != null) groups.add(new KindIndex.Group(List.of(entry.point)));
                }
            }
            if (!nearest(groups)) view.showToast("No mapped location found");
        } else {
            goTo((Poi) hit.target);
        }
    }

    private void goTo(Poi poi) {
        // Center on the entrance or icon and ring it, without selecting it or opening a card.
        view.setFollowing(false);
        view.lookAt(poi.map != null && !poi.isOn(view.map) ? poi.map : null, poi.drawn());
        view.highlight(poi, shownOn(view.map, poi.drawn()));
    }

    /** Broad queries use the closest mapped example. No second chooser or automatic route. */
    private boolean nearest(List<KindIndex.Group> groups) {
        var maps = view.maps();
        var candidates = new ArrayList<KindIndex.Group>();
        for (var group : groups) if (!group.points.isEmpty()) candidates.add(group);
        for (var group : nearestFirst(candidates, view.near())) {
            var map = SearchResults.mapOf(group, maps, Collections.emptyMap(), view.ground());
            if (map == null) continue;
            var point = standing(group.center(), view.ground());
            view.setFollowing(false);
            view.showMap(map, shownOn(map, point), max(view.targetZoom(), 2));
            return true;
        }
        return false;
    }

    String placeName(WorldPoint point) {
        return placeName(view.maps(), view.labels(), point);
    }

    static String placeName(BaseMaps baseMaps, List<Place> labels, WorldPoint point) {
        var map = baseMaps == null ? null : baseMaps.find(point);
        return map != null && map.id != BaseMap.SURFACE && map.id != BaseMap.FULL ? map.name
            : MapData.settlement(labels, point);
    }

    /** The direction of {@code to} from {@code from}: "north", "south-east", ... */
    static String compass(WorldPoint from, WorldPoint to) {
        double angle = toDegrees(atan2(to.getY() - from.getY(), to.getX() - from.getX()));
        String[] names = {"east", "north-east", "north", "north-west", "west", "south-west", "south", "south-east"};
        return names[floorMod(round(angle / 45), 8)];
    }
}
