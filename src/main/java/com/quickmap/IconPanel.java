package com.quickmap;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.*;

/** The map's key: every kind of icon under its group. Choosing a kind marks all of its places. Swing thread. */
final class IconPanel extends JPanel {
    static final int WIDTH = 172;
    private static final int TITLE = 28, ROW = 17, PICTURE = 15;

    private final QuickMapConfig config;
    private final Consumer<String> choose;
    /** Each group's kinds on the map, by name, with a picture to know them by. */
    final Map<Layer, Map<String, Supplier<BufferedImage>>> kinds = new EnumMap<>(Layer.class);
    final Page list = new Page();
    final JScrollPane scroll = MapScreen.scroll(list);
    /** The kind marked on the map, or null. */
    String chosen;
    /** Rows are made when the key first shows. */
    private boolean stale = true;

    IconPanel(QuickMapConfig config, Consumer<String> choose) {
        super(new BorderLayout());
        this.config = config;
        this.choose = choose;
        setVisible(false);
        setBorder(BorderFactory.createEmptyBorder(TITLE, 2, 2, 4));
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        for (var see : new JComponent[]{list, scroll, scroll.getViewport()}) see.setOpaque(false);
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setPreferredSize(new Dimension(13, 0));
        add(scroll);
    }

    /** As wide as the panel, with names cut to fit. */
    static final class Page extends JPanel implements Scrollable {
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return ROW; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(ROW, visible.height - ROW);
        }
    }

    void setData(MapData data) {
        kinds.clear();
        for (var poi : Poi.flatten(data.pois)) {
            for (var member : data.hidden.contains(poi) ? Collections.<Poi>emptyList() : poi.members()) {
                add(member.type.layer, member.toggle(), () -> {
                    var picture = PoiIcons.picture(member.picture);
                    return picture != null ? picture : PoiIcons.image(member.type, null, false, PICTURE);
                });
            }
        }
        // A single kind can occur at thousands of locations. Look up each distinct element just once per row.
        var elements = new TreeMap<String, Set<Integer>>(String.CASE_INSENSITIVE_ORDER);
        for (var icon : data.icons) {
            add(icon.group, icon.toggle, () -> PoiIcons.image(icon.poi.type, null, false, 14));
            if (icon.element >= 0) {
                elements.computeIfAbsent(icon.toggle, key -> new LinkedHashSet<>()).add(icon.element);
            }
        }
        for (var group : kinds.values()) {
            group.replaceAll((name, fallback) -> {
                var ids = elements.get(name);
                if (ids == null) {
                    return fallback;
                }
                return () -> {
                    for (int id : ids) {
                        var sprite = GameIcons.element(id);
                        if (sprite != null) {
                            return sprite;
                        }
                    }
                    return fallback.get();
                };
            });
        }
        IconFilters.mergeDuplicates(kinds);
        rebuild();
    }

    void add(Layer group, String name, Supplier<BufferedImage> picture) {
        kinds.computeIfAbsent(group, k -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)).putIfAbsent(name, picture);
    }

    /** After new map data, or a group turned on or off in the settings. */
    void rebuild() {
        stale = true;
        if (isVisible()) fill();
    }

    @Override public void setVisible(boolean show) {
        super.setVisible(show);
        if (show && stale) fill();
    }

    private void fill() {
        stale = false;
        list.removeAll();
        kinds.forEach((group, names) -> {
            if (!group.shown.test(config)) return;
            var heading = GameSkin.caption(group.title, GameSkin.WHITE, GameSkin.BODY, SwingConstants.CENTER);
            sized(heading, ROW + 2);
            list.add(heading);
            names.forEach((name, picture) -> list.add(new Row(name, picture)));
            list.add(Box.createVerticalStrut(6));
        });
        list.revalidate();
        list.repaint();
    }

    /** The game's sprites can arrive after the rows. */
    void refreshPictures() {
        for (var row : list.getComponents()) if (row instanceof Row) ((Row) row).shown = null;
        list.repaint();
    }

    /** What the rows show for this kind, or null for one that has no row. */
    ImageIcon picture(String kind) {
        for (var row : list.getComponents()) {
            if (row instanceof Row && ((Row) row).getText().equals(kind)) return ((Row) row).picture();
        }
        return null;
    }

    void setChosen(String kind) {
        chosen = kind;
        list.repaint();
    }

    private static void sized(JComponent row, int height) {
        row.setAlignmentX(LEFT_ALIGNMENT);
        row.setPreferredSize(new Dimension(1, height));
        row.setMinimumSize(row.getPreferredSize());
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        int w = getWidth(), h = getHeight();
        g.setPaint(GameSkin.PANEL);
        g.fillRect(0, 0, w, h);
        g.setColor(MapBar.INK);
        g.fillRect(w - 1, 0, 1, h);
        g.fillRect(4, TITLE - 3, w - 10, 1);
        g.setColor(MapBar.BRONZE.darker());
        g.fillRect(w - 2, 0, 1, h);
        g.fillRect(4, TITLE - 2, w - 10, 1);
        g.setFont(MapBar.LABEL);
        GameSkin.text(g, "Highlight", (w - 4 - g.getFontMetrics().stringWidth("Highlight")) / 2, 13, MapBar.GOLD);
        g.dispose();
    }

    final class Row extends RuneButton {
        private final Supplier<BufferedImage> picture;
        ImageIcon shown;

        Row(String name, Supplier<BufferedImage> picture) {
            super(name, null);
            this.picture = picture;
            setFont(GameSkin.BODY);
            sized(this, ROW);
            if (getFontMetrics(getFont()).stringWidth(name) > WIDTH - 46) setToolTipText(name);
            addActionListener(e -> choose.accept(name.equalsIgnoreCase(chosen) ? null : name));
        }

        ImageIcon picture() {
            if (shown == null) {
                var image = picture.get();
                boolean wide = image.getWidth() >= image.getHeight();
                shown = new ImageIcon(Math.max(image.getWidth(), image.getHeight()) <= PICTURE ? image
                    : image.getScaledInstance(wide ? PICTURE : -1, wide ? -1 : PICTURE, Image.SCALE_AREA_AVERAGING));
            }
            return shown;
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            int w = getWidth(), h = getHeight();
            boolean on = getText().equalsIgnoreCase(chosen);
            if (on || hot()) {
                g.setColor(on ? GameSkin.TILE_RIM : GameSkin.TILE);
                g.fillRect(1, 0, w - 2, h);
            }
            var icon = picture();
            icon.paintIcon(this, g, 11 - icon.getIconWidth() / 2, (h - icon.getIconHeight()) / 2);
            g.setFont(getFont());
            GameSkin.text(g, GameSkin.shorten(getText(), g.getFontMetrics(), w - 24), 22, h / 2,
                on || hot() ? GameSkin.WHITE : MapBar.GOLD);
            g.dispose();
        }
    }
}
