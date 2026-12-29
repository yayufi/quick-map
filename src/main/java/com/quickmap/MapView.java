package com.quickmap;


import static java.awt.Cursor.*;
import static com.quickmap.IconLayer.*;
import static java.lang.System.*;
import static java.awt.Color.*;
import static com.quickmap.WorldMapMoves.*;
import static com.quickmap.BaseMap.FULL;
import static com.quickmap.BaseMap.SURFACE;
import static java.awt.BasicStroke.*;
import static com.quickmap.PoiType.*;
import static java.awt.RenderingHints.*;
import static com.quickmap.HouseCoordinates.*;
import static com.quickmap.TileCache.*;
import static java.lang.Math.*;

import java.util.concurrent.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import java.util.stream.*;
import javax.swing.*;
import javax.swing.Timer;
import lombok.*;
import lombok.experimental.Accessors;
import com.quickmap.TileCache.Key;
import net.runelite.api.coords.*;
import net.runelite.client.util.Text;

/** The map: tiles, icons, transport lines and the player. x grows east, y north, one unit per tile; zoom is log2 pixels per tile. */
@Getter
@Accessors(fluent = true)
class MapView extends JComponent {
    interface Overlay {
        void paint(Graphics2D g, MapView projection);

        /** What no icon may cover. */
        default void paintAbove(Graphics2D g, MapView projection) {
        }
    }

    interface Widget {
        void paint(Graphics2D g, int width, int height, int bottom, Clicks clicks);
    }

    interface Clicks {
        void add(RoundRectangle2D shape, WorldPoint location, String tooltip);

        /** Another plugin's icon, ringed and named like the map's own while hovered. */
        default void add(RoundRectangle2D shape, WorldPoint location, String label, BufferedImage icon, int times) {
            add(shape, location, label);
        }

        boolean hovered(RoundRectangle2D shape);
    }

    /** Clickable icons drawn by others (the game's); asked only when none of ours is under the mouse. */
    interface HitLayer {
        Poi hit(Point point, MapView projection);

        default Point2D labelAnchor(Poi poi, MapView projection) {
            return null;
        }

        default Point2D iconCenter(Poi poi, MapView projection) {
            return null;
        }

        /** The icon to ring on arriving at a place, the place itself where none stands, or null while its icon is hidden. */
        default Poi arrival(Poi place, boolean known, MapView projection) {
            return null;
        }
    }

    @RequiredArgsConstructor
    static class Control {
        final RoundRectangle2D shape;
        final Runnable action;
        final WorldPoint location;
        final String tooltip;
        /** Paints the ring and name of another plugin's icon while it's hovered, or null. */
        Consumer<Graphics2D> hover;
    }

    static final Color CONTROL_EDGE = new Color(255, 255, 255, 45);
    static final Font CONTROL_FONT = GameSkin.BOLD;

    static final int MARGIN = 12;

    static final double MIN_ZOOM = -5, MAX_ZOOM = 5;
    static final Color BACKGROUND = new Color(10, 12, 16), LABEL_BACKGROUND = new Color(41, 35, 29, 235);
    static final Color LABEL_DETAIL = new Color(0xD2C7AE), LABEL_LOCKED = new Color(0xFF7060);
    /** Longer lists of fish and ores wrap about here. */
    static final int LABEL_LENGTH = 34;
    static final Font LABEL_FONT = GameSkin.BOLD, SMALL_FONT = GameSkin.SMALL;
    static final Color NOTICE_TEXT = new Color(200, 200, 200);
    static final BasicStroke THIN = new BasicStroke(1f);
    static final Font REGION_FONT = GameSkin.BOLD;
    static final Color REGION_COLOR = new Color(255, 236, 190);
    /** The game's own colour of its oceans' names; its seas' are lighter here, unlike towns'. */
    static final Color OCEAN_COLOR = new Color(0x1de0e0), SEA_COLOR = new Color(170, 225, 240);
    /** The game's own colour of a floor's name ("Upper level") on a map drawing floors side by side. */
    static final Color FLOOR_COLOR = new Color(0xffff00);
    /** The game's small places ("Altar" in the Ourania Cave), in the game's small size. */
    static final Font SMALL_PLACE_FONT = GameSkin.BODY;

    @RequiredArgsConstructor
    static class Drawn {
        final Poi poi;
        final double x, y, radius;
    }

    final TileCache tiles;
    final QuickMapConfig config;

    BaseMaps maps;
    BaseMap map;
    int plane;
    /** Volatile: the route's extras thread reads them while Swing sets them. */
    volatile List<Poi> pois = List.of();
    Set<Poi> hidden = Set.of();
    List<Poi> searchExtras = List.of();
    List<MapData.Place> labels = List.of();
    volatile Unlocks unlocks;
    Poi selected;
    Poi hovered;
    WorldPoint player;
    WorldPoint outside;
    // The player's location is independent of the official chart being browsed.
    MapContext context;
    boolean waitingForLocation;
    Runnable stateChanged = () -> { };

    boolean noticeVisible() {
        return following && context != null;
    }

    boolean hasEntrance() {
        return context != null && maps != null && context.anchor != null && context.anchorMap >= 0
            && maps.byId(context.anchorMap) != null;
    }

    /** The player is in a house, shown where it stands. */
    boolean following;
    double centerX = 3222, centerY = 3218;
    double zoom = 1;
    double targetX = centerX, targetY = centerY;
    double targetZoom = zoom;
    static final int STEP_MS = 15;
    final Timer animator = new Timer(STEP_MS, e -> step());
    long lastStep;
    /** The animator's step repaints. */
    boolean stepping;

    List<Drawn> drawn = new ArrayList<>();
    List<Control> controls = new ArrayList<>();
    final List<Widget> widgets = new CopyOnWriteArrayList<>();
    /** Kinds whose destination lines are hidden. */
    Set<PoiType> linesOff = EnumSet.noneOf(PoiType.class);
    /** Kinds of icons that the filters in the settings hide. */
    volatile Set<String> iconsOff = Set.of();
    volatile boolean mapUnavailable;
    Control pressedControl, hoveredControl, playerArrow, routeArrow;
    Rectangle routeFlag;
    Runnable centerAction = this::recenter;
    Point pressed, lastDrag;
    // A native context click can report its popup trigger on either press or release.
    // Decide the gesture only after a possible pan has ended.
    boolean rightPressed;
    int pressedButton;
    // The doorway just used looks hovered until the mouse visits it or the view moves on. It is not
    // a selection, which would also paint links.
    WorldPoint entrance;
    /** What was gone to: an icon's own place, or one made for the spot, which is ringed itself without an icon there. */
    private Poi arrival;
    /** The icon there or the arrival, found again every frame since filters can hide it; null when none is shown. */
    private Poi entranceIcon;
    private boolean entranceVisited;
    /** The spot itself is a listed place, such as a raid, so its icon needs no link of its own. */
    private boolean entranceKnown;

    Poi entranceIcon() {
        return entranceIcon;
    }

    void findEntrance() {
        var at = entrance;
        entranceIcon = at == null || !showsLandmarks() || at.getPlane() != plane ? null
            : fromLayers(layer -> layer.arrival(arrival, entranceKnown, this));
    }

    /** After moving the view, which clears the last one. */
    private void highlightEntrance(WorldPoint at, boolean known, String name) {
        highlight(new Poi(MAP_LINK, name, at, map, null, Needs.NONE, null, null, null), at);
        entranceKnown = known;
    }

    /** {@code at} is where this map draws the place. */
    void highlight(Poi place, WorldPoint at) {
        arrival = place;
        entrance = at;
        entranceIcon = null;
        entranceVisited = false;
        repaint();
    }

    /** On a ringed spot without an icon, as large as an icon there would be. */
    private boolean onArrival(Point p) {
        if (entranceIcon == null || entranceIcon != arrival) return false;
        var center = fromLayers(layer -> layer.iconCenter(arrival, this));
        return center != null && center.distance(p) <= IconLayer.drawnSize(zoom, iconPixels()) / 2 + 1;
    }

    /** Hovering it and moving off ends the highlight, just as it ends a real hover. */
    private void visitEntrance(Poi under) {
        if (entrance == null || entranceIcon == null) return;
        if (under == entranceIcon) entranceVisited = true;
        else if (entranceVisited) {
            entrance = null;
            repaint();
        }
    }

    void setLookup(boolean on) {
        if (lookup == on) return;
        lookup = on;
        repaint();
    }

    boolean canAscend() {
        return maps != null && maps.byId(SURFACE) != null
            && (noticeVisible() || map != null && map.id > SURFACE);
    }

    boolean dragging;
    /** Animating or dragged: tiles scaled the fast way. */
    boolean moving;
    final List<Overlay> overlays = new ArrayList<>();
    final ScaledTiles scaled = new ScaledTiles();
    /** Which of our icons the game's own icon stands for (drawn by IconLayer), so no badge is drawn; once a frame. */
    Function<MapView, Predicate<Poi>> badgeCover;
    /** The game's sprite drawn for a place (IconLayer's), else null. */
    Function<Poi, BufferedImage> gameSprite = poi -> null;
    /** The window over the game, when this is its map. */
    BigWindow windowControls;
    final TextSprites text = new TextSprites();
    /** Shortest Path is optional. Both actions belong to the current map session. */
    Consumer<WorldPoint> router;
    Runnable routeClear;
    /** The Wiki button under the minimap is selected, so a click on an icon opens its page. */
    private boolean lookup;
    /** Ends the lookup, with the icon clicked or null. */
    Consumer<Poi> wiki = poi -> {};
    final List<HitLayer> hitLayers = new ArrayList<>();

    public int width() {
        return getWidth();
    }

    public int height() {
        return getHeight();
    }

    public boolean shows(WorldPoint point) {
        // One's house: on the surface map, at its edge.
        return point != null && maps != null && map != null && (HouseCoordinates.contains(point.getX(), point.getY())
            ? map.id == SURFACE || map.id == FULL : map.id == FULL
            ? maps.find(point.getX(), point.getY()) != null
            : toDrawn(map.id, point) != null || maps.drawsGame(map, point));
    }

    WorldPoint gamePoint(WorldPoint drawn) {
        if (map == null) {
            return drawn;
        }
        if (HouseCoordinates.contains(drawn.getX() - DRAWN_X + X, drawn.getY() - DRAWN_Y + Y)) {
            return drawn.dx(X - DRAWN_X).dy(Y - DRAWN_Y);
        }
        var game = map.id == FULL ? drawn : WorldMapMoves.toWorld(map.id, drawn);
        // Ground the map draws on another floor than it is walked on (the region table's floor lines): that floor.
        return maps == null ? game : maps.gameFloor(map, game, drawn.getPlane(), ground);
    }

    /** Whether a game point is ground one stands on (the route data's), to tell which floor a click on the map means. */
    volatile Predicate<WorldPoint> ground;

    public WorldPoint shown(WorldPoint game) {
        return shownOn(map, game);
    }

    static WorldPoint shownOn(BaseMap on, WorldPoint game) {
        if (game == null || on == null) {
            return game;
        }
        if (HouseCoordinates.contains(game.getX(), game.getY())) {
            return game.dx(DRAWN_X - X).dy(DRAWN_Y - Y);
        }
        var drawn = on.id == FULL ? game : Objects.requireNonNullElse(toDrawn(on.id, game), game);
        // Ground the map draws on another floor than it is walked on (the region table's floor lines).
        int floor = on.maps == null ? -1 : on.maps.drawnFloor(on, game);
        return floor < 0 || floor == drawn.getPlane() ? drawn : new WorldPoint(drawn.getX(), drawn.getY(), floor);
    }

    /** The map showing a game point (one drawing it elsewhere first), or null. */
    BaseMap mapOf(WorldPoint game) {
        return maps == null || game == null ? null : maps.find(game);
    }

    MapView(TileCache tiles, QuickMapConfig config) {
        this.tiles = tiles;
        this.config = config;
        setLinesOff(config.linesOff());
        following = true;
        filter = new Filter();
        setOpaque(true);
        // Never takes focus, so typing goes to the game.
        setFocusable(false);
        setPreferredSize(new Dimension(225, 300));
        setMinimumSize(new Dimension(120, 120));
        var mouse = new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                pressedButton = e.getButton();
                rightPressed = pressedButton == MouseEvent.BUTTON3
                    || (pressedButton == MouseEvent.BUTTON1 && e.isPopupTrigger());
                pressedControl = control(e.getPoint());
                pressed = lastDrag = e.getPoint();
                dragging = false;
                if (rightPressed) e.consume();
            }

            public void mouseDragged(MouseEvent e) {
                if (pressed == null || noticeVisible() || waitingForLocation && following) {
                    return;
                }
                if (!dragging && pressed.distance(e.getPoint()) > 3) {
                    dragging = true;
                    setCursor(getPredefinedCursor(MOVE_CURSOR));
                }
                if (dragging) {
                    panBy(e.getX() - lastDrag.x, e.getY() - lastDrag.y);
                    lastDrag = e.getPoint();
                }
            }

            public void mouseReleased(MouseEvent e) {
                boolean right = rightPressed || (e.getButton() == MouseEvent.BUTTON1 && e.isPopupTrigger());
                if (right) e.consume();
                if (pressedButton == e.getButton() && clicked(e)) {
                    boolean left = e.getButton() == MouseEvent.BUTTON1;
                    if (MapResize.resets(e)) {
                        if (windowControls != null) windowControls.resize.reset();
                    } else if (noticeVisible()) {
                        if (right && canAscend()) viewEntrance();
                    } else if (waitingForLocation && following) {
                        // No stale target during instance rebuilds.
                    } else if (e.isShiftDown() && router != null && e.getButton() <= MouseEvent.BUTTON3) {
                        // Any main button. Drags and plain wheel clicks never change a route.
                        toggleRoute(e.getPoint(), pressedControl);
                    } else if (right) {
                        if (canAscend()) ascend();
                        else if (plane > 0) choosePlane(plane - 1);
                    } else if (left && !e.isShiftDown() && e.getClickCount() <= 1) {
                        if (pressedControl != null) {
                            if (pressedControl.shape.contains(e.getPoint())) pressedControl.action.run();
                        } else {
                            Poi hit = iconAt(e.getPoint());
                            var inside = mapBelow(hit);
                            if (lookup) {
                                // An empty spot cancels, as in the game.
                                setLookup(false);
                                wiki.accept(hit == null && onArrival(e.getPoint()) ? arrival : hit);
                            } else if (inside != null && hit.type == TRANSPORT) travel(inside, hit.name);
                            else if (inside != null) goIn(inside, arrivalName(hit, map));
                            else select(hit);
                        }
                    }
                }
                rightPressed = false;
                pressedButton = MouseEvent.NOBUTTON;
                pressedControl = null;
                pressed = null;
                if (dragging) finishPan();
                dragging = false;
                updateHover(e.getPoint());
            }

            private boolean clicked(MouseEvent e) {
                return !dragging && pressed != null && pressed.distance(e.getPoint()) <= 3
                    && contains(e.getPoint());
            }

            public void mouseMoved(MouseEvent e) {
                updateHover(e.getPoint());
            }

            public void mouseExited(MouseEvent e) {
                visitEntrance(null);
                if (hovered != null || hoveredControl != null) {
                    hovered = null;
                    hoveredControl = null;
                    // Else a control's tooltip would show anywhere over the map afterwards.
                    setToolTipText(null);
                    repaint();
                }
            }

            public void mouseWheelMoved(MouseWheelEvent e) {
                zoomBy(-e.getPreciseWheelRotation() * 0.5);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
                // Its window closed: the copies go, the tile cache keeps a few, and the next opening reads from disk.
                scaled.clear();
                if (tiles != null) tiles.closed(this);
                drawnTiles = 0;
            }
        });
        addComponentListener(new ComponentAdapter() {
            public void componentResized(ComponentEvent e) {
                double z = clampZoom(targetZoom);
                if (z != targetZoom) {
                    zoom = targetZoom = z;
                }
                clampCenter();
                if (!animator.isRunning()) {
                    targetHere();
                }
                repaint();
            }
        });
    }

    void addOverlay(Overlay overlay) {
        overlays.add(overlay);
        repaint();
    }

    boolean linesShown(PoiType type) {
        return !linesOff.contains(type);
    }

    /** Setting format: "FAIRY_RING,SPIRIT_TREE". */
    void setLinesOff(String value) {
        var off = EnumSet.noneOf(PoiType.class);
        for (String name : value == null ? new String[0] : value.split(",")) {
            var type = MapData.value(PoiType.class, name.trim());
            if (type != null) {
                off.add(type);
            }
        }
        linesOff = off;
        repaint();
    }

    void setIconsOff(Set<String> kinds) {
        iconsOff = kinds;
        repaint();
    }

    /** Every place of the kind chosen in the key: ringed as the hovered icon is, with its name where there is room. */
    Set<Poi> marked = Set.of();
    /** Those drawn this frame, and the names of those shown in the last one. */
    final List<Drawn> marks = new ArrayList<>();
    private final Map<Poi, List<String>> markNames = new IdentityHashMap<>();
    final Map<Poi, Rectangle2D> nameBoxes = new IdentityHashMap<>();

    void setMarked(Set<Poi> places) {
        marked = places;
        markNames.clear();
        nameBoxes.clear();
        repaint();
    }

    /** Names that would cover another or a marked icon wait for a hover. The nearest to the middle come first. */
    private void paintMarkNames(Graphics2D g) {
        if (marks.isEmpty()) {
            nameBoxes.clear();
            return;
        }
        double cx = getWidth() / 2.0, cy = getHeight() / 2.0;
        marks.removeIf(m -> m.x < 0 || m.y < 0 || m.x > getWidth() || m.y > getHeight());
        marks.sort(Comparator.comparingDouble(m -> hypot(m.x - cx, m.y - cy)));
        // Kept while they fit, so names don't jump about as the map moves.
        marks.sort(Comparator.comparing(m -> !nameBoxes.containsKey(m.poi)));
        nameBoxes.clear();
        g.setFont(LABEL_FONT);
        var metrics = g.getFontMetrics();
        var taken = new ArrayList<Rectangle2D>();
        if (playerBox != null) taken.add(playerBox);
        taken.addAll(covers.get());
        for (var m : marks) taken.add(new Rectangle2D.Double(m.x - m.radius, m.y - m.radius, 2 * m.radius, 2 * m.radius));
        for (var m : marks) {
            var lines = markNames.computeIfAbsent(m.poi, MapView::labelLines);
            var at = labelAt(m.poi);
            var box = labelBox(metrics, lines, m.poi.runes, at.getX(), at.getY(), m.y, false);
            if (taken.stream().anyMatch(box::intersects)) continue;
            taken.add(box);
            nameBoxes.put(m.poi, box);
            // These two are drawn on top of everything, below.
            if (m.poi != hovered && m.poi != selected) paintLabel(g, m.poi, false);
        }
    }

    /** Whether the filters show its kind: of a stack of teleports, any one's. */
    boolean kindShown(Poi poi) {
        return poi.members().stream().anyMatch(member -> !iconsOff.contains(member.toggle()));
    }

    /** Of a stack, the picture of the first whose kind shows; 0 none. */
    int picture(Poi poi) {
        return poi.members().stream().filter(m -> !iconsOff.contains(m.toggle())).mapToInt(m -> m.picture).findFirst().orElse(0);
    }

    /** A place's icon as the map draws it, for the card and lists: the game's for it, else its picture, else its type's. */
    BufferedImage image(Poi poi, int size) {
        var game = gameSprite.apply(poi);
        int picture = picture(poi);
        return PoiIcons.image(poi.type, game != null ? game : PoiIcons.picture(picture), game != null || picture < 0, size);
    }

    void addWidget(Widget widget) {
        widgets.add(widget);
        repaint();
    }

    void setMaps(BaseMaps maps) {
        boolean first = map == null;
        if (this.maps != maps) entrance = null;
        this.maps = maps;
        var current = map == null ? null : maps.byId(map.id);
        map = current != null ? current : maps.surface();
        shownCache.clear();
        labelsFor = null;
        if (first && following && player != null) {
            // Opened before any map was had: placed as opening does.
            jumpToPlayer();
            if (windowControls != null && windowControls.opened) browseOnExpand();
        }
        if (noticeVisible()) stateChanged.run();
        repaint();
    }

    /**
     * Ordered so the most useful icons win when they overlap; {@code hidden} icons are not drawn but still serve routes
     * and search.
     */
    void setPois(List<Poi> pois, Set<Poi> hidden) {
        var ordered = new ArrayList<>(pois);
        ordered.sort(Comparator.comparingInt((Poi p) -> p.type.layer.ordinal()));
        this.pois = ordered;
        this.hidden = hidden;
        shownCache.clear();
        repaint();
    }

    void setLabels(List<MapData.Place> labels) {
        this.labels = labels;
        repaint();
    }

    void setUnlocks(Unlocks unlocks) {
        this.unlocks = unlocks;
        repaint();
    }

    static boolean visible(Poi poi, Filter filter) {
        // An icon also stands for what is at the same place (a teleport landing there).
        return filter.shows(poi) || poi.nearby().stream().anyMatch(filter::shows);
    }

    boolean usable(Poi poi) {
        var known = unlocks;
        if (known == null) {
            return true;
        }
        // A loop, not a stream: asked for every game icon in view each frame.
        for (var member : poi.members()) {
            if (known.usable(member.needs)) {
                return true;
            }
        }
        return false;
    }

    /** Gets the game's sign for what one cannot use: a shortcut, mooring or resource whose needs are certainly unmet. */
    boolean locked(Poi poi) {
        return LOCKABLE.contains(poi.type) && !usable(poi);
    }

    static final Set<PoiType> LOCKABLE = EnumSet.of(AGILITY_SHORTCUT, MOORING, SALVAGE, GAME_ICON);

    void setFollowing(boolean following) {
        if (context != null && this.following && !following) setToolTipText(null);
        if (this.following == following) {
            return;
        }
        this.following = following;
        stateChanged.run();
        if (following) entrance = null;
        if (following && player != null) {
            follow();
        }
    }

    void setPlane(int plane) {
        if (plane != this.plane) entrance = null;
        this.plane = max(0, min(3, plane));
        repaint();
    }

    /** A floor the user chose: off the character's floor, following would take the view back at their next step. */
    void choosePlane(int plane) {
        int chosen = max(0, min(3, plane));
        if (following && player != null && shown(player).getPlane() != chosen) {
            setFollowing(false);
        }
        setPlane(chosen);
    }

    void showMap(BaseMap map, WorldPoint focus, double zoomLevel) {
        entrance = null;
        boolean changed = map != this.map;
        this.map = map;
        if (focus != null) {
            plane = max(0, min(3, focus.getPlane()));
        }
        jumpOrAnimate(changed, focus != null ? focus.getX() + 0.5 : map.centerX, focus != null ? focus.getY() + 0.5
            : map.centerY, zoomLevel);
    }

    void focus(Poi poi) {
        setFollowing(false);
        lookAt(poi.map != null && !poi.isOn(map) ? poi.map : null, poi.drawn());
        select(poi);
    }

    void focus(WorldPoint point) {
        var target = mapOf(point);
        if (target == null && maps != null && maps.local != null) return;
        setFollowing(false);
        lookAt(target != map ? target : null, point);
    }

    void lookAt(BaseMap other, WorldPoint game) {
        if (other == null) {
            other = map;
        }
        showMap(other, shownOn(other, game), max(targetZoom, 1));
    }

    void select(Poi poi) {
        if (poi == selected && entrance == null) return;
        entrance = null;
        selected = poi;
        repaint();
    }

    /** Both the terrain and the pan pad use screen-pixel deltas. */
    void panBy(double dx, double dy) {
        if (noticeVisible() || (waitingForLocation && following) || dx == 0 && dy == 0) return;
        animator.stop();
        centerX -= dx / scale();
        centerY += dy / scale();
        if (map != null) clampCenter();
        targetHere();
        boolean interruptedZoom = zoom != targetZoom;
        targetZoom = zoom;
        setFollowing(false);
        if (interruptedZoom) stateChanged.run();
        moving = true;
        repaint();
    }

    void finishPan() {
        moving = animator.isRunning();
        repaint();
    }

    void setPlayer(WorldPoint player) {
        setPlayer(player, null);
    }

    void setPlayer(WorldPoint next, MapContext nextContext) {
        boolean changed = !Objects.equals(context, nextContext);
        if (!changed && Objects.equals(player, next)) return;
        // The chart can be ready before the first player position. Start at the
        // configured zoom in either load order, just as after an instance change.
        boolean resume = waitingForLocation || player == null;
        player = next;
        context = nextContext;
        waitingForLocation = next == null;
        if (following && (changed || waitingForLocation || resume)) {
            clearPresentation();
            if (next != null) {
                jumpToPlayer();
                // If the map was opened before the cache or player was ready, finish that request now.
                if (windowControls != null && windowControls.opened) browseOnExpand();
            }
        } else if (following) {
            if (nextContext == null) follow();
        } else {
            repaint();
        }
        if (changed || waitingForLocation || resume) stateChanged.run();
    }

    void resetLocation() {
        following = true;
        waitingForLocation = true;
        player = null;
        context = null;
        clearPresentation();
        stateChanged.run();
    }

    private void clearPresentation() {
        animator.stop();
        moving = dragging = rightPressed = false;
        pressed = lastDrag = null;
        pressedButton = MouseEvent.NOBUTTON;
        pressedControl = hoveredControl = playerArrow = routeArrow = null;
        routeFlag = null;
        hovered = selected = null;
        entrance = null;
        drawn = new ArrayList<>();
        controls = List.of();
        setToolTipText(null);
        setCursor(getPredefinedCursor(DEFAULT_CURSOR));
        toast = null;
        toastTimer.stop();
        repaint();
    }

    /** The side menu and ordinary right-click both step out to the known parent, if any. */
    void viewEntrance() {
        if (!noticeVisible() || !canAscend()) return;
        if (!hasEntrance()) {
            browseOnExpand();
            return;
        }
        showLocation(maps.byId(context.anchorMap), context.anchor, context.name);
    }

    /** Jump to the projected tile without moving the player or changing the route. A null name rings nothing there. */
    void showLocation(BaseMap destination, WorldPoint position, String name) {
        clearPresentation();
        setFollowing(false);
        plane = position.getPlane();
        map = destination;
        jumpOrAnimate(true, position.getX() + .5, position.getY() + .5, getWidth() >= 1050 ? 3 : 2);
        if (name != null) highlightEntrance(position, true, name);
        stateChanged.run();
    }

    /** Expand always offers an ordinary interactive surface map from an illustration.
     * Searching or panning first keeps the user's chosen location instead. */
    void browseOnExpand() {
        if (!noticeVisible() || maps == null || maps.byId(SURFACE) == null) return;
        clearPresentation();
        map = maps.byId(SURFACE);
        WorldPoint at = context.surface;
        plane = 0;
        setFollowing(false);
        if (at != null && map.contains(at.getX(), at.getY())) {
            jumpOrAnimate(true, at.getX() + .5, at.getY() + .5, 2);
        } else {
            jumpOrAnimate(true, (map.minX + map.maxX) / 2., (map.minY + map.maxY) / 2.,
                fit(map, max(1, getWidth()), max(1, getHeight())));
        }
        stateChanged.run();
    }

    /** Where "nearest" counts from: the player, in one's house its portal outside. */
    WorldPoint near() {
        return player != null && HouseCoordinates.contains(player.getX(), player.getY()) ? outside : player;
    }

    /** The default zoom on the player: two to the third pixels a tile, setting 6. */
    static final double PLAYER_ZOOM = 3;

    /** Keep 6 at eight pixels per square and use the full 1–5 range below it. */
    double playerZoom() {
        int step = config.defaultZoom() - 6;
        return clampZoom(PLAYER_ZOOM + (step < 0 ? step : step * (MAX_ZOOM - PLAYER_ZOOM) / 3));
    }

    void centerOnPlayer() {
        // Restore live tracking and the default zoom immediately, including after a map search.
        select(null);
        jumpToPlayer();
    }

    /** Center Map: back to the player's map and floor, at the zoom that is in use. */
    void recenter() {
        select(null);
        jumpToPlayer(targetZoom);
    }

    void jumpToPlayer() {
        jumpToPlayer(Double.NaN);
    }

    /** With NaN for the zoom, the default one of the map that the player is on. */
    private void jumpToPlayer(double wanted) {
        entrance = null;
        if (context != null) {
            following = true;
            clearPresentation();
            stateChanged.run();
            return;
        }
        if (player == null) {
            setFollowing(true);
            return;
        }
        var containing = mapOf(player);

        if (containing != null) {
            map = containing;
        }
        var at = shown(player);
        plane = at.getPlane();
        jumpOrAnimate(true, at.getX() + 0.5, at.getY() + 0.5, Double.isNaN(wanted) ? playerZoom() : wanted);
        following = true;
        stateChanged.run();
    }

    void follow() {
        if (noticeVisible()) { repaint(); return; }
        var who = player;
        var containing = mapOf(who);
        if (containing != null && containing != map) {
            var area = areaOf(containing, who);
            showMap(containing, shownOn(containing, who), area != null ? fitZoom(area) : targetZoom);
            return;
        }
        var at = shown(who);
        plane = at.getPlane();
        animateTo(at.getX() + 0.5, at.getY() + 0.5, targetZoom);
    }

    double scale() {
        return pow(2, zoom);
    }

    public double margin() {
        return 0;
    }

    /** The map is always north-up. */
    Point2D asTurned(double x, double y) {
        return new Point2D.Double(x, y);
    }

    /**
     * Turns {@code g} back round a spot of the turned map, so what is drawn there next stays upright: the transform to
     * put back, null when {@code g} is not turned. Set exactly upright: turned back by a rotation a trace of the turn
     * stayed (1e-16), so text and icons were drawn as turned pictures, their pixels jumping as the camera turned. On whole
     * pixels at the screen's own scale too: a scale of 0.9999999999999999 and half pixels had every icon resampled each
     * frame (the fast way while turning), rows of its pixels dropped or doubled, so icons jumped and looked lighter.
     */
    static AffineTransform upright(Graphics2D g, double x, double y) {
        var before = g.getTransform();
        if (before.getShearX() == 0 && before.getShearY() == 0 && before.getScaleX() > 0 && before.getScaleY() > 0) {
            return null;
        }
        double sx = rint(hypot(before.getScaleX(), before.getShearY()) * 1000) / 1000;
        double sy = rint(hypot(before.getShearX(), before.getScaleY()) * 1000) / 1000;
        var at = before.transform(new Point2D.Double(x, y), null);
        g.setTransform(new AffineTransform(sx, 0, 0, sy, rint(at.getX() - sx * x), rint(at.getY() - sy * y)));
        return before;
    }

    /** Draws upright round a spot of the turned map ({@link #upright(Graphics2D, double, double)}), then turns back. */
    static void upright(Graphics2D g, double x, double y, Runnable draw) {
        var back = upright(g, x, y);
        draw.run();
        if (back != null) {
            g.setTransform(back);
        }
    }

    public double screenX(double worldX) {
        return getWidth() / 2.0 + (worldX - centerX) * scale();
    }

    public double screenY(double worldY) {
        return getHeight() / 2.0 - (worldY - centerY) * scale();
    }

    Point2D toWorld(Point p) {
        double scale = scale();
        return new Point2D.Double(centerX + (p.x - getWidth() / 2.0) / scale, centerY - (p.y - getHeight() / 2.0) / scale);
    }

    void jumpOrAnimate(boolean jump, double x, double y, double z) {
        if (jump) {
            animator.stop();
            moving = false;
            centerX = x;
            centerY = y;
            zoom = targetZoom = clampZoom(z);
            clampCenter();
            targetHere();
            repaint();
        } else {
            animateTo(x, y, z);
        }
    }

    void animateTo(double x, double y, double z) {
        targetZoom = clampZoom(z);
        double scale = pow(2, targetZoom);
        boolean sized = map != null && getWidth() > 0 && getHeight() > 0;
        targetX = sized ? clampAxis(x, map.minX, map.maxX) : x;
        targetY = sized ? clampAxis(y, map.minY, map.maxY) : y;
        double pixels = hypot(targetX - centerX, targetY - centerY) * scale;
        if (!isShowing() || getWidth() > 0 && pixels > 3 * max(getWidth(), getHeight())) {
            // Closed (following the player), or far away: flying would load every tile on the way; jump.
            jumpOrAnimate(true, x, y, targetZoom);
            return;
        }
        moving = true;
        animator.start();
    }

    /** Change only the scale. Keep the browsed centre or the player's latest follow destination. */
    void zoomBy(double delta) {
        if (noticeVisible() || waitingForLocation && following) return;
        double next = clampZoom(targetZoom + delta);
        if (next == targetZoom) {
            return;
        }
        targetZoom = next;
        moving = true;
        animator.start();
        stateChanged.run();
    }

    double clampZoom(double z) {
        if (!Double.isFinite(z)) {
            // A NaN zoom (broken map bounds) would blank the view for good.
            return Double.isFinite(targetZoom) ? targetZoom : 1;
        }
        return max(minZoom(), min(MAX_ZOOM, z));
    }

    /** The whole map just fits the view, so it never shrinks to a small picture in a black field. */
    double minZoom() {
        return map == null || getWidth() <= 0 || getHeight() <= 0 ? MIN_ZOOM
            : max(tiles != null && tiles.hasPictures(map) ? MIN_ZOOM : 0, min(1, fit(map, getWidth(), getHeight())));
    }

    /** Log2 of the scale at which a map's bounds just fit {@code width} by {@code height}. */
    static double fit(BaseMap map, double width, double height) {
        return log(min(width / max(1, map.maxX - map.minX), height / max(1, map.maxY - map.minY))) / log(2);
    }

    /** Once the view has a size, its centre stays on the map. */
    void clampCenter() {
        if (map == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        centerX = clampAxis(centerX, map.minX, map.maxX);
        centerY = clampAxis(centerY, map.minY, map.maxY);
    }

    /** The view stays where it is now. */
    void targetHere() {
        targetX = centerX;
        targetY = centerY;
    }

    /** The map's edge may come as far as the middle of the view: room to look past it, also on a small dungeon map. */
    static double clampAxis(double center, double min, double max) {
        return max(min, min(max, center));
    }

    /**
     * The share of the way left a step covers, {@code steps} animator periods after the last: a late step (after a slow
     * frame) catches up rather than slowing the animation down. A first step, or one after a long stall, counts as one.
     * One period covers 0.28 of the way.
     */
    static double ease(double steps) {
        return 1 - pow(1 - 0.28, steps > 0 && steps <= 4 ? steps : 1);
    }

    void step() {
        long now = nanoTime();
        double ease = ease((now - lastStep) / (STEP_MS * 1e6));
        lastStep = now;
        double dz = targetZoom - zoom;
        boolean done = !(abs(dz) > 0.002);
        zoom = done ? targetZoom : zoom + dz * ease;
        double dx = targetX - centerX, dy = targetY - centerY;
        if (hypot(dx, dy) * scale() > 0.3) {
            centerX += dx * ease;
            centerY += dy * ease;
            done = false;
        } else {
            centerX = targetX;
            centerY = targetY;
        }
        clampCenter();
        if (done) {
            targetHere();
            animator.stop();
            moving = false;
        }
        stepping = true;
        repaint();
        stepping = false;
    }

    /**
     * While the view animates, its next step (within 15 ms) paints it whole: other repaints, a tile arriving, only added
     * frames, two or three a step zooming out.
     */
    public void repaint(long tm, int x, int y, int width, int height) {
        if (stepping || animator == null || !animator.isRunning()) {
            super.repaint(tm, x, y, width, height);
        }
    }

    void stop() {
        router = null;
        routeClear = null;
        entrance = null;
        animator.stop();
        toastTimer.stop();
        scaled.clear();
        shownCache.clear();
    }

    protected void paintComponent(Graphics graphics) {
        var g = (Graphics2D) graphics.create();
        // Drawn from a centre on whole screen pixels, so all of the map moves by the same whole pixels: the tiles are
        // placed rounded down and the icons rounded to the nearest, and from a centre between pixels the icons came a
        // frame after the tiles while the map followed a walking player.
        double realX = centerX, realY = centerY, scale = scale();
        centerX = rint(centerX * scale) / scale;
        centerY = rint(centerY * scale) / scale;
        try {
            g.setColor(BACKGROUND);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (noticeVisible()) {
                MapNotice.paint(g, getWidth(), getHeight(), context);
                return;
            }
            if (map == null || waitingForLocation && following) {
                paintNoMap(g);
                return;
            }
            filter = new Filter();
            findEntrance();
            var screen = g;
            g = (Graphics2D) g.create();
            paintTiles(g);
            g.setRenderingHint(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);
            g.setRenderingHint(KEY_STROKE_CONTROL, VALUE_STROKE_PURE);
            g.setRenderingHint(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_OFF);
            paintPlaceNames(g);
            paintLinks(g);
            marks.clear();
            paintIcons(g);
            routeArrow = null;
            routeFlag = null;
            paintOverlays(g, Overlay::paint);
            paintSpecial(g);
            paintOverlays(g, Overlay::paintAbove);
            paintPlayer(g);
            paintPins(screen);
            // Names go over other plugins' icons.
            // One name at a time: a real hover takes over from the entrance's.
            paintMarkNames(g);
            var named = hovered != null ? hovered : entranceIcon;
            if (named != null && named != selected) {
                paintLabel(g, named, lookup);
            }
            if (selected != null && selected.isOn(map) && (showsLandmarks() || marked.contains(selected))) {
                paintLabel(g, selected, lookup);
            }
            g.dispose();
            g = screen;
            paintTips(g);
        } finally {
            g.dispose();
            centerX = realX;
            centerY = realY;
        }
    }

    private interface Pass {
        void paint(Overlay overlay, Graphics2D g, MapView view);
    }

    private void paintOverlays(Graphics2D g, Pass pass) {
        for (Overlay overlay : new ArrayList<>(overlays)) {
            var layer = (Graphics2D) g.create();
            try {
                Safely.run(overlay.getClass().getSimpleName(), () -> pass.paint(overlay, layer, this));
            } finally {
                layer.dispose();
            }
        }
    }

    /** {x0, x1, y0, y1}: the tiles of a level in a view centred on a world point, {@code scale} pixels a game tile. */
    int[] tilesInView(int level, double x, double y, double scale) {
        double w = (getWidth() / 2.0 + margin()) / scale, h = (getHeight() / 2.0 + margin()) / scale;
        // Another map's tiles draw beyond the bounds: cut at the edges of the tiles of zoom 1, not at those of the level
        // drawn, or each zoom would end it at another line (Dorgesh-Kaan South Dungeon's agility course).
        int edge = map.tiles != map.id ? (int) worldPerTile(1) : 1;
        return new int[]{max(tileIndex(x - w, level), tileIndex(snap(map.minX, edge), level)),
            min(tileIndex(x + w, level), tileIndex(snap(map.maxX + edge - 1, edge) - 1, level)),
            max(tileIndex(y - h, level), tileIndex(snap(map.minY, edge), level)),
            min(tileIndex(y + h, level), tileIndex(snap(map.maxY + edge - 1, edge) - 1, level))};
    }

    static int snap(int v, int edge) {
        return floorDiv(v, edge) * edge;
    }

    /** A range's tiles, the farthest from its middle first: queued in this order, the middle loads first. */
    static List<int[]> middleLast(int[] range) {
        var order = new ArrayList<int[]>();
        for (int ty = range[2]; ty <= range[3]; ty++) {
            for (int tx = range[0]; tx <= range[1]; tx++) {
                order.add(new int[]{tx, ty});
            }
        }
        double midX = (range[0] + range[1]) / 2.0, midY = (range[2] + range[3]) / 2.0;
        order.sort(Comparator.comparingDouble((int[] t) -> -hypot(t[0] - midX, t[1] - midY)));
        return order;
    }

    /** An upper floor shows the ground floor under it: two tiles a spot. */
    int count(int[] range) {
        return max(0, range[1] - range[0] + 1) * max(0, range[3] - range[2] + 1) * (plane > 0 ? 2 : 1);
    }

    void paintTiles(Graphics2D g) {
        if (tiles.version == null) {
            whole = false;
            notice(g, "Loading map…", getHeight() / 2);
            return;
        }
        if (tiles.hasPictures(map)) {
            if (tiles.paintPictures(g, this)) return;
        }
        int level = tileLevel(zoom);
        double scale = scale();
        var range = tilesInView(level, centerX, centerY, scale);
        // Past the memory cap (a 4K window's upper floor), a coarser level: a quarter of the tiles.
        while (level > TileCache.MIN_ZOOM && !tiles.fits(this, count(range))) {
            range = tilesInView(--level, centerX, centerY, scale);
        }
        // Zooming out, the tiles the zoom ends on load first and stand in for the levels on the way, which are drawn only
        // from memory: loading those too (hundreds of tiles, each shown a few frames) made zooming out stutter, and it
        // flashed black where nothing stood in yet.
        int[] end = null;
        endLevel = level;
        if (targetZoom < zoom && animator.isRunning()) {
            double endScale = pow(2, targetZoom);
            double x = clampAxis(targetX, map.minX, map.maxX);
            double y = clampAxis(targetY, map.minY, map.maxY);
            endLevel = min(level, tileLevel(targetZoom));
            end = tilesInView(endLevel, x, y, endScale);
            while (endLevel > TileCache.MIN_ZOOM && !tiles.fits(this, count(end))) {
                end = tilesInView(--endLevel, x, y, endScale);
            }
        }
        // Not under an upper floor: the ground floor below it has no stand-ins.
        passing = endLevel < level && plane == 0;
        double span = worldPerTile(level);
        int visible = count(range);
        tiles.beginFrame(this, end == null ? visible : max(visible, count(end)));
        drawnTiles = 0;
        whole = end == null && zoom == targetZoom && !moving;
        scaled.beginFrame(need(visible));
        boolean settled = zoom == targetZoom;
        // Past the most detailed tiles, crisp squares: smoothing blurred them and cost a copy of each.
        boolean smooth = scale * span <= TILE_SIZE * 1.01;
        // Smooth scaling is costly on large windows and invisible while moving.
        g.setRenderingHint(KEY_INTERPOLATION, moving || !smooth
            ? VALUE_INTERPOLATION_NEAREST_NEIGHBOR : VALUE_INTERPOLATION_BILINEAR);
        var order = middleLast(range);
        for (int i = 0; i < order.size(); i++) {
            var t = order.get(i);
            int tx = t[0], ty = t[1], left = (int) floor(screenX(tx * span));
            int right = (int) floor(screenX((tx + 1) * span)), top = (int) floor(screenY((ty + 1) * span));
            int bottom = (int) floor(screenY(ty * span));
            if (plane > 0) {
                paintGroundBelow(g, level, tx, ty, left, top, right, bottom, settled, smooth);
            }
            var key = new Key(map.tiles, level, plane, tx, ty);
            BufferedImage image = passing ? tiles.peek(key) : tiles.get(key);
            // A tile with no local terrain (the sea, void around a map) never comes: else a turned map drew its picture
            // again every frame.
            whole &= image != null || tiles.isMissing(key);
            if (image != null) {
                drawnTiles++;
                scaled.draw(g, key, image, 0, 0, TILE_SIZE, left, top, right - left, bottom - top, settled, smooth);
            } else if (paintFallback(g, key, left, top, right, bottom, settled, smooth)) {
                drawnTiles++;
            }
        }
        if (end != null) {
            for (var t : middleLast(end)) {
                var key = new Key(map.tiles, endLevel, plane, t[0], t[1]);
                // Where nothing stands in yet, it is asked for last below: loaded first.
                if (!standIns.contains(key)) {
                    tiles.get(key);
                }
            }
        }
        // Reuse existing lower-detail pages during zooming. Requesting extra
        // unseen areas just to create fallback tiles slows local cache reads.
        standIns.clear();
        tiles.endFrame();
        // Scaled copies are made a few a frame, so the end of a zoom has no hitch: paint again until all are there.
        if (scaled.endFrame()) {
            whole = false;
            repaint();
        }
    }

    /**
     * Under an upper floor the ground floor, dimmed, as the game's own map draws upper floors: our tiles of a floor hold
     * only what is on it.
     */
    void paintGroundBelow(Graphics2D g, int level, int tx, int ty, int left, int top, int right, int bottom,
        boolean settled, boolean smooth) {
        var ground = new Key(map.tiles, level, 0, tx, ty);
        BufferedImage below = tiles.get(ground);
        if (below != null) {
            scaled.draw(g, ground, below, 0, 0, TILE_SIZE, left, top, right - left, bottom - top, settled, smooth);
            g.setColor(BELOW_SHADE);
            g.fillRect(left, top, right - left, bottom - top);
        }
    }

    static final Color BELOW_SHADE = new Color(0, 0, 0, 150);


    static final int UNDERGROUND_Y = 4800;

    /** True when a coarser or finer tile stood in. */
    boolean paintFallback(Graphics2D g, Key key, int left, int top, int right, int bottom, boolean settled, boolean smooth) {
        int level = key.zoom, tx = key.x, ty = key.y;
        boolean drawn = false;
        int standInLevel = passing ? max(TileCache.MIN_ZOOM, min(endLevel, level - 2)) : level - 2;
        int span = 1 << (level - standInLevel);
        var standIn = new Key(map.tiles, standInLevel, plane, floorDiv(tx, span), floorDiv(ty, span));
        if (standInLevel >= TileCache.MIN_ZOOM) {
            standIns.add(standIn);
        }
        for (int coarser = level - 1; coarser >= TileCache.MIN_ZOOM; coarser--) {
            int factor = 1 << (level - coarser), px = floorDiv(tx, factor), py = floorDiv(ty, factor);
            BufferedImage parent = tiles.peek(new Key(map.tiles, coarser, plane, px, py));
            if (parent != null) {
                int part = TILE_SIZE / factor, sx = (tx - px * factor) * part;
                int sy = (factor - 1 - (ty - py * factor)) * part;
                // Through the scaled copies as a tile of its own: scaling the piece smoothly every frame took 12 ms a
                // frame while the tiles were still rendering.
                scaled.draw(g, key, parent, sx, sy, part, left, top, right - left, bottom - top, settled, smooth);
                drawn = true;
                if (coarser >= standInLevel) {
                    standIns.remove(standIn);
                }
                break;
            }
        }
        // Zooming out, the finer tiles of the level before are usually still loaded: drawn over, so nothing flashes.
        if (level < TileCache.MAX_ZOOM) {
            int midX = (left + right) / 2, midY = (top + bottom) / 2;
            for (int dy = 0; dy < 2; dy++) {
                for (int dx = 0; dx < 2; dx++) {
                    BufferedImage child = tiles.peek(new Key(map.tiles, level + 1, plane, tx * 2 + dx, ty * 2 + dy));
                    if (child != null) {
                        int x0 = dx == 0 ? left : midX, x1 = dx == 0 ? midX : right;
                        // Tile rows grow northwards, screen rows southwards.
                        int y0 = dy == 0 ? midY : top, y1 = dy == 0 ? bottom : midY;
                        g.drawImage(child, x0, y0, x1 - x0, y1 - y0, null);
                        drawn = true;
                    }
                }
            }
        }
        return drawn;
    }

    final LinkedHashSet<Key> standIns = new LinkedHashSet<>();
    int drawnTiles;
    /** The last tiles drawn are all there as they will stay: no stand-in, no copy still to smooth, not moving. */
    boolean whole;
    /** Zooming out, the level the zoom ends on: its tiles stand in for those of the levels passed. */
    int endLevel;
    /** Zooming out through this frame's level: its tiles are drawn only from memory. */
    boolean passing;

    static final Layer[] LAYERS = Layer.values();

    /** This frame's filter, made as the frame starts; before the first frame, the view's first. */
    Filter filter;

    /** Which layers show at the zoom and the icon settings, read once per frame rather than per icon. */
    class Filter {
        final boolean[] layers = new boolean[LAYERS.length];
        final boolean shortcuts, hideCompleted = !config.completedQuests();

        Filter() {
            // Hidden below a zoom level each, so the zoomed-out map stays readable.
            for (Layer layer : LAYERS) {
                layers[layer.ordinal()] = targetZoom >= layer.minZoom;
            }
            shortcuts = targetZoom >= 2;
        }

        boolean shows(Poi poi) {
            return (poi.type == AGILITY_SHORTCUT && poi.type.layer == Layer.SKILLING ? shortcuts
                : layers[poi.type.layer.ordinal()]) && kindShown(poi);
        }
    }

    boolean inGroup(Poi poi) {
        return selected != null && selected.type == TELEPORT && poi != selected && selected.group != null
            && poi.hasGroup(selected.group);
    }

    /** Lines from the selected icon to where it leads: one path per style, stroked together (fairy rings have 50+). */
    void paintLinks(Graphics2D g) {
        if (selected == null || !selected.isOn(map) || !linesShown(selected.type)) {
            return;
        }
        var from = shown(selected.drawn());
        var icon = fromLayers(layer -> layer.iconCenter(selected, this));
        double sx = icon != null ? icon.getX() : screenX(from.getX() + 0.5);
        double sy = icon != null ? icon.getY() : screenY(from.getY() + 0.5);
        Color color = selected.type.color;
        var links = selected.links();
        float width = links.size() > 12 ? 1.6f : 2.4f;
        Path2D usableLines = new Path2D.Double(), lockedLines = new Path2D.Double();
        var ends = new ArrayList<double[]>();
        for (var link : links) {
            boolean usable = unlocks == null || unlocks.usable(link.needs);
            if (!onThisMap(link.map)) {
                continue;
            }
            var to = shown(link.point);
            double dx = screenX(to.getX() + 0.5), dy = screenY(to.getY() + 0.5);
            if (hypot(dx - sx, dy - sy) < 2) {
                continue;
            }
            double mx = (sx + dx) / 2 - (dy - sy) * 0.18, my = (sy + dy) / 2 + (dx - sx) * 0.18;
            if (max(sx, max(dx, mx)) < -8 || min(sx, min(dx, mx)) > getWidth() + 8
                || max(sy, max(dy, my)) < -8 || min(sy, min(dy, my)) > getHeight() + 8) {
                continue;
            }
            var into = usable ? usableLines : lockedLines;
            into.moveTo(sx, sy);
            into.quadTo(mx, my, dx, dy);
            if (dx > -8 && dy > -8 && dx < getWidth() + 8 && dy < getHeight() + 8) {
                ends.add(new double[]{dx, dy, usable ? 1 : 0});
            }
        }
        // Each stroke costs about 80 ns a pixel of line (fairy rings: 2.4-6.4 ms): no shadow while dragged or zoomed by
        // hand. Following the player keeps it, or it would blink each tick.
        boolean shadow = !dragging && zoom == targetZoom;
        // Dashed: a random destination, or a locked one (grey).
        stroke(g, lockedLines, LOCKED_LINK, width, LINK_DASH, shadow);
        stroke(g, usableLines, color, width, selected.type.isRandomDestination() ? LINK_DASH : null, shadow);
        for (var end : ends) {
            PoiIcons.paintDot(g, end[0], end[1], (end[2] > 0 ? color : LOCKED_LINK).darker());
        }
    }

    /** The first hit layer's answer, or null. */
    <T> T fromLayers(Function<HitLayer, T> ask) {
        for (var layer : hitLayers) {
            T at = ask.apply(layer);
            if (at != null) {
                return at;
            }
        }
        return null;
    }

    static final Color LOCKED_LINK = new Color(150, 150, 150);
    static final float[] LINK_DASH = {6f, 5f};
    static final Color LINK_SHADOW = new Color(0, 0, 0, 120);

    static void stroke(Graphics2D g, Path2D lines, Color color, float width, float[] dash, boolean shadow) {
        if (lines.getCurrentPoint() == null) {
            return;
        }
        // Wide antialiased curves are costly: one dark stroke under the colored one, butt caps.
        if (shadow) {
            g.setStroke(linkStroke(width + 2.2f, dash));
            g.setColor(LINK_SHADOW);
            g.draw(lines);
        }
        g.setStroke(linkStroke(width, dash));
        g.setColor(LINK_COLORS.computeIfAbsent(color, c -> new Color(c.getRed(), c.getGreen(), c.getBlue(), 220)));
        g.draw(lines);
    }

    static final Map<String, BasicStroke> LINK_STROKES = new ConcurrentHashMap<>();
    static final Map<Color, Color> LINK_COLORS = new ConcurrentHashMap<>();

    static BasicStroke linkStroke(float width, float[] dash) {
        return LINK_STROKES.computeIfAbsent(width + (dash == null ? "" : Arrays.toString(dash)),
            key -> new BasicStroke(width, CAP_BUTT, JOIN_ROUND, 10f, dash, 0f));
    }

    boolean onThisMap(BaseMap other) {
        return other != null && (map.id == FULL || other == map);
    }

    /** The overview keeps the player, navigation and area names readable at sub-pixel scales. */
    boolean showsLandmarks() {
        return zoom >= 0;
    }

    /** A kind that is marked stays at any zoom: the whole world is where to see all of it. */
    boolean showsIcons() {
        return showsLandmarks() || !marked.isEmpty();
    }

    void paintIcons(Graphics2D g) {
        if (!showsIcons()) {
            drawn = List.of();
            special = List.of();
            hovered = null;
            return;
        }
        double size = iconSize(zoom);
        // Pixel art, as large as the game's icons are drawn.
        double pixel = drawnSize(zoom, iconPixels());
        // Zoomed out, icons need more room. Which make way is decided on a world-fixed grid, in half-zoom steps of the
        // target zoom, so dragging or zoom animation never makes icons blink.
        double step = floor(targetZoom * 2) / 2;
        double cellWorld = iconSize(step) * (step < -1 ? 1.5 : step < 1 ? 1.15 : 0.9) / pow(2, step);
        occupied.clear();
        Predicate<Poi> covered = badgeCover != null ? badgeCover.apply(this) : poi -> false;
        var frame = new ArrayList<Drawn>();
        var last = new ArrayList<Poi>();
        Composite normal = g.getComposite();
        int w = getWidth(), h = getHeight();
        double scale = scale();
        // Farther out of view an icon shares no cell with one in it: skipped before anything else.
        double reach = size + cellWorld * scale;
        var shown = candidates();
        // A hovered place of the map's list that the filter hides is added here, not in the candidates: a hover would
        // make those anew over every place. A game icon's own place (not in the list) is not: the game's sprite is
        // drawn and ringed in the icon layer, and a badge as well drew a second ring beside it.
        if (hovered != null && !hidden.contains(hovered) && hovered.isOn(map) && shownCached(hovered) != null
            && !shown.contains(hovered) && pois.contains(hovered)) {
            shown = new ArrayList<>(shown);
            shown.add(hovered);
        }
        for (var poi : shown) {
            if (!showsLandmarks() && !marked.contains(poi)) continue;
            var at = shownCached(poi);
            double x = w / 2.0 + (at.getX() + 0.5 - centerX) * scale, y = h / 2.0 - (at.getY() + 0.5 - centerY) * scale;
            if (x < -reach || y < -reach || x > w + reach || y > h + reach) {
                continue;
            }
            boolean special = poi == selected || poi == hovered || inGroup(poi) || poi == grave || marked.contains(poi);
            // Every icon claims its cell, even hovered or just out of view, so no neighbour pops up in its place.
            boolean free = occupied.add(cellKey(at.getX() + 0.5, at.getY() + 0.5, cellWorld));
            // Where the game's icon is drawn, that acts as this one: no second icon on top, also when selected.
            if (x < -size || y < -size || x > w + size || y > h + size || covered.test(poi)) {
                continue;
            }
            if (special) {
                // The grave under the other emphasised icons.
                last.add(poi == grave ? 0 : last.size(), poi);
            } else if (free) {
                g.setComposite(at.getPlane() == plane ? normal : FADED);
                PoiIcons.paintCached(g, poi.type, picture(poi), x, y, pixel, 0, locked(poi));
                frame.add(new Drawn(poi, x, y, pixel / 2 + 2));
            }
        }
        g.setComposite(normal);
        special = last;
        drawn = frame;
    }

    /** The places a frame may draw (not hidden, on this map and floor, shown by the filter, or selected or of the
     * selected's group), once per change of those rather than for every place every frame. */
    List<Poi> candidates = List.of();
    List<Object> candidatesFor;

    List<Poi> candidates() {
        var on = mapOf(graveAt);
        if (grave == null || grave.map != on) {
            grave = on == null ? null : new Poi(GRAVE, "Your grave", graveAt, on, null, Needs.NONE, "Grave", null, null);
        }
        var key = Arrays.asList(pois, hidden, unlocks, iconsOff, map, plane, targetZoom, selected, grave, marked);
        if (!key.equals(candidatesFor)) {
            candidatesFor = key;
            candidates = new ArrayList<>();
            for (var poi : pois) {
                var at = hidden.contains(poi) && poi != selected || !poi.isOn(map) ? null : shownCached(poi);
                if (at != null && (poi == selected || inGroup(poi)
                    // Other floors' icons show (faded) above ground when zoomed in, and where the game's map draws a
                    // place's floors flat (Keldagrim's houses); elsewhere underground, floors on one spot are different
                    // places. Further out they crowd the floor in view, unless their kind is marked.
                    || (visible(poi, filter) || marked.contains(poi) && kindShown(poi))
                    && (at.getPlane() == plane || (targetZoom >= 2 || marked.contains(poi)) && (at.getY() < UNDERGROUND_Y
                    || at.getPlane() < floorsDrawnFlat(poi.map.id, at.getX(), at.getY()))))) {
                    candidates.add(poi);
                }
            }
            // Whatever the filters hide, on any floor.
            if (grave != null && grave.isOn(map)) {
                candidates.add(grave);
            }
        }
        return candidates;
    }

    /** One's grave while it stands (else null), and its place made once the map list knows its map, again for a new list. */
    WorldPoint graveAt;
    Poi grave;

    void setGrave(WorldPoint at) {
        if (!Objects.equals(at, graveAt)) {
            if (grave != null && selected == grave) {
                select(null);
            }
            graveAt = at;
            grave = null;
            repaint();
        }
    }

    /** The selected, hovered and group icons, in a second pass over the overlays (the game's icons) so none covers them. */
    List<Poi> special = List.of();

    void paintSpecial(Graphics2D g) {
        double pixel = drawnSize(zoom, iconPixels());
        for (var poi : special) {
            var at = shownCached(poi);
            double x = screenX(at.getX() + 0.5), y = screenY(at.getY() + 0.5);
            double size = poi != grave ? pixel : iconSize(zoom) * (poi == selected ? 1.25 : 1.1);
            int state = poi == selected ? 1 : poi == grave ? 0 : 2;
            PoiIcons.paintCached(g, poi.type, picture(poi), x, y, size, state, locked(poi));
            var icon = new Drawn(poi, x, y, size / 2 + 2);
            drawn.add(icon);
            if (marked.contains(poi)) marks.add(icon);
        }
    }

    final Set<Long> occupied = new HashSet<>();
    /** Icons of other floors: one instance, so a run of them keeps the composite set. */
    static final Composite FADED = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.55f);
    final Map<Poi, WorldPoint> shownCache = new IdentityHashMap<>();
    BaseMap shownCacheMap;

    WorldPoint shownCached(Poi poi) {
        if (shownCacheMap != map) {
            shownCache.clear();
            shownCacheMap = map;
        }
        return shownCache.computeIfAbsent(poi, p -> shown(p.drawn()));
    }

    static long cellKey(double worldX, double worldY, double cellWorld) {
        return ((long) (int) floor(worldX / cellWorld) << 32) | ((int) floor(worldY / cellWorld) & 0xffffffffL);
    }

    /** Before the zoom's scale. 30 is drawn at twice the game's 15 pixels, so its pixel art stays even. */
    int iconPixels() {
        return config.largeIcons() ? 30 : 18;
    }

    double iconSize(double z) {
        return iconPixels() * iconScale(z);
    }

    /** Icon scale at a zoom, smooth so icons never jump: smaller far out, full from zoom 0, growing past the finest tiles. */
    static double iconScale(double z) {
        return z <= -3 ? 0.75 : z < 0 ? 0.75 + (z + 3) / 3 * 0.25 : z > 3 ? min(3, pow(2, z - 3)) : 1.0;
    }

    /** A label of the game's map on the map in view, where that map draws it. */
    @RequiredArgsConstructor
    static class DrawnLabel {
        final MapData.Place place;
        final WorldPoint at;
        final int pass;
        final Color color;
        /** In its pass's font, measured when first shown. */
        int width = -1;
    }

    List<DrawnLabel> labelsOnMap = List.of();
    BaseMap labelsFor;
    List<MapData.Place> labelsFrom;

    /** The labels on the map in view, found once per map and label list. */
    List<DrawnLabel> labelsOnMap() {
        if (labelsFor != map || labelsFrom != labels) {
            labelsOnMap = labelsOn(maps, map, labels);
            labelsFor = map;
            labelsFrom = labels;
        }
        return labelsOnMap;
    }

    /**
     * The game's labels a map shows, where it draws them: a dungeon map those of its own part of the game (the Ourania
     * Altar's "Altar"), the surface and the map of everything all within their bounds.
     */
    static List<DrawnLabel> labelsOn(BaseMaps maps, BaseMap map, List<MapData.Place> labels) {
        var found = new ArrayList<DrawnLabel>();
        if (map == null) {
            return found;
        }
        for (var place : labels) {
            var at = place.point;
            boolean shown = map.id == FULL || map.id == SURFACE ? map.contains(at.getX(), at.getY())
                : toDrawn(map.id, at) != null || maps != null && maps.drawsGame(map, at);
            if (shown) {
                int kind = KINDS.indexOf(place.kind);
                var drawn = shownOn(map, at);
                // Some cache revisions extend a dungeon beyond the current picture pack.
                var bounds = maps == null || maps.local == null ? null : maps.local.charts.byId(map.id);
                if (bounds != null && bounds.getName().equals(map.name)
                        && !bounds.contains(drawn.getX(), drawn.getY())) continue;
                found.add(new DrawnLabel(place, drawn, labelPass(place.kind), kind < 0 ? WHITE : KIND_COLORS[kind]));
            }
        }
        return found;
    }

    void paintPlaceNames(Graphics2D g) {
        var taken = tips();
        int w = getWidth(), h = getHeight();
        double scale = scale();
        // As the game's map: kingdoms and oceans far out, seas between, towns close in, the small places closer still.
        for (int pass = 0; pass < 4; pass++) {
            double z = targetZoom;
            if (!(pass == 0 ? z < -0.5 : pass == 1 ? z >= -2 && z < 2.5 : pass == 2 ? z >= -1.2 && z < 3.5
                // Small places from about three pixels a tile (zoom 1.5): the game's map shows them zoomed in too.
                : z >= 1.5)) {
                continue;
            }
            Font font = pass == 0 ? REGION_FONT : pass == 3 ? SMALL_PLACE_FONT : LABEL_FONT;
            g.setFont(font);
            var metrics = g.getFontMetrics();
            places:
            for (var label : labelsOnMap()) {
                if (label.pass != pass) {
                    continue;
                }
                if (label.width < 0) {
                    label.width = metrics.stringWidth(label.place.name);
                }
                double x = w / 2.0 + (label.at.getX() + 0.5 - centerX) * scale;
                double top = h / 2.0 - (label.at.getY() + 0.5 - centerY) * scale - metrics.getAscent();
                // Most are off screen when zoomed in: no box for them.
                double m = margin();
                if (top > h + m || top + metrics.getHeight() < -m || abs(x - w / 2.0) > (w + label.width) / 2.0 + 3 + m) {
                    continue;
                }
                var box = new Rectangle2D.Double(x - label.width / 2.0 - 3, top, label.width + 6, metrics.getHeight());
                for (var other : taken) {
                    if (other.intersects(box)) {
                        continue places;
                    }
                }
                taken.add(box);
                upright(g, x, top + metrics.getHeight() / 2.0, () -> text.draw(g, label.place.name, font,
                    (float) (x - label.width / 2.0), (float) (top + metrics.getAscent()), label.color));
            }
        }
    }

    /** 0 kingdoms and oceans, 1 seas, 2 towns and floors ("Upper level"), 3 small places ("Altar"); -1 a kind not drawn. */
    static int labelPass(String kind) {
        int at = KINDS.indexOf(kind);
        return at < 0 ? -1 : KIND_PASSES[at];
    }

    /** The label kinds; their passes and colours by index. Not List.of: a label without a kind is -1, no throw. */
    static final List<String> KINDS = Arrays.asList("region", "ocean", "sea", "settlement", "floor", "place");
    static final int[] KIND_PASSES = {0, 0, 1, 2, 2, 3};
    static final Color[] KIND_COLORS = {REGION_COLOR, OCEAN_COLOR, SEA_COLOR, WHITE, FLOOR_COLOR, WHITE};

    /** Where the player's marker is. The names of marked icons keep off it. */
    Rectangle2D playerBox;

    void paintPlayer(Graphics2D g) {
        playerArrow = null;
        playerBox = null;
        if (context != null || !onThisMap(mapOf(player))) {
            return;
        }
        var at = shown(player);
        double x = screenX(at.getX() + 0.5), y = screenY(at.getY() + 0.5);
        var pointer = playerPointer();
        if (pointer == null) {
            // Upright on a turned map: "You" stays under it.
            playerBox = PlayerMarker.box(x, y, at.getPlane() != plane, getWidth());
            upright(g, x, y, () -> PlayerMarker.paint(g, text, x, y, zoom, at.getPlane() != plane, getWidth()));
            return;
        }
        var button = pointer.paint(g, text, PlayerMarker.YELLOW);
        playerArrow = new Control(button, centerAction, null, "Center Map");
        playerBox = button.getBounds2D();
    }

    /** The buttons that lie over the map. A marker under one of them could not be seen or clicked. */
    Supplier<List<Rectangle>> covers = List::of;

    /** Other plugins' markers that stay in place. The pointers keep off them, or one could take the other's click. */
    Supplier<List<Rectangle>> pins = List::of;

    private List<Rectangle> taken() {
        var taken = new ArrayList<>(covers.get());
        taken.addAll(pins.get());
        return taken;
    }

    boolean covered(Rectangle2D shape) {
        return covers.get().stream().anyMatch(shape::intersects);
    }

    /** What points to the player from the view's edge, or null while the player can be seen. */
    private PlayerMarker.Pointer playerPointer() {
        if (context != null || !onThisMap(mapOf(player))) return null;
        var at = shown(player);
        double x = screenX(at.getX() + 0.5), y = screenY(at.getY() + 0.5);
        var box = PlayerMarker.box(x, y, at.getPlane() != plane, getWidth()).getBounds();
        return edge(x, y, 22, 32).distanceSq(x, y) >= 0.01 || covered(box) ? pointer("You", x, y, box, taken()) : null;
    }

    /** The pointer to the route's end. It leaves the buttons and the player's own pointer free. */
    PlayerMarker.Pointer routePointer(double x, double y, Rectangle box) {
        return pointer("Route", x, y, box, besidePlayer());
    }

    List<Rectangle> besidePlayer() {
        var taken = taken();
        var you = playerPointer();
        if (you != null) taken.add(you.bounds());
        return taken;
    }

    /**
     * Points at a place that is out of view or under a button, from the nearest free spot along the edge. {@code box} is
     * what would be drawn at the place itself.
     */
    private PlayerMarker.Pointer pointer(String label, double x, double y, Rectangle box, List<Rectangle> taken) {
        var at = edge(x, y, 24, 32);
        if (at.distanceSq(x, y) < 0.01) {
            AtlasService.separatePins(box, taken, getWidth(), getHeight());
            at = edge(box.getCenterX(), box.getCenterY(), 24, 32);
        }
        var pointer = new PlayerMarker.Pointer(label, at.getX(), at.getY(), x, y);
        // Moved, it turns towards the place, which can bring its label over something again.
        for (int i = 0; i < 8; i++) {
            Rectangle from = pointer.bounds(), to = new Rectangle(from);
            // Pointing away from the edge, its label is the outer end.
            to.x = max(2, min(getWidth() - to.width - 2, to.x));
            to.y = max(2, min(getHeight() - to.height - 2, to.y));
            AtlasService.separatePins(to, taken, getWidth(), getHeight());
            if (to.equals(from)) break;
            pointer = new PlayerMarker.Pointer(label, pointer.x + to.x - from.x, pointer.y + to.y - from.y, x, y);
        }
        return pointer;
    }

    /** Keep the entire marker inside the terrain while preserving its bearing from the center. */
    Point2D edge(double x, double y, double rx, double ry) {
        double cx = getWidth() / 2.0, cy = getHeight() / 2.0, dx = x - cx, dy = y - cy;
        double t = max(0, min(1, min(dx == 0 ? 1 : (cx - rx) / abs(dx), dy == 0 ? 1 : (cy - ry) / abs(dy))));
        return new Point2D.Double(cx + dx * t, cy + dy * t);
    }

    /** Keeps a name readable at the sides while its icon is in view, then slides it off with the icon. */
    static double labelLeft(double x, int width, int viewWidth) {
        double past = x < 0 ? x : max(0, x - viewWidth);
        return past + max(2, min(viewWidth - width - 12, x - past - width / 2.0 - 5));
    }

    /** The middle of the top of an icon's name box. */
    private Point2D labelAt(Poi poi) {
        var anchor = fromLayers(layer -> layer.labelAnchor(poi, this));
        if (anchor != null) return anchor;
        var at = shown(poi.drawn());
        return new Point2D.Double(screenX(at.getX() + 0.5), screenY(at.getY() + 0.5) + iconSize(zoom) * 0.62 + 4);
    }

    void paintLabel(Graphics2D g, Poi poi, boolean wiki) {
        if (!poi.isOn(map)) {
            return;
        }
        var at = labelAt(poi);
        double x = at.getX(), y = at.getY();
        double middle = y - iconSize(zoom) * 0.62 - 4;
        var back = upright(g, x, middle);
        var lines = labelLines(poi);
        if (wiki) lines.add(1, "Click to open the wiki");
        boolean locked = !poi.needs.isEmpty() && unlocks != null && !unlocks.usable(poi.needs);
        paintLabel(g, lines, poi.runes, poi.type.color, locked, x, y, middle, back != null);
        if (back != null) {
            g.setTransform(back);
        }
    }

    /** The name, what is there, then the level it needs. */
    static List<String> labelLines(Poi poi) {
        var lines = new ArrayList<>(List.of(poi.name));
        var line = new StringBuilder();
        for (String part : poi.note == null || poi.note.isEmpty() ? new String[0] : poi.note.split(", ")) {
            if (line.length() > 0 && line.length() + part.length() > LABEL_LENGTH) {
                lines.add(line.append(",").toString());
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : ", ").append(part);
        }
        if (line.length() > 0) lines.add(line.toString());
        // Many shortcuts have theirs in the name: "Pipe (70 Agility)".
        if (!poi.needs.skills.isEmpty() && !poi.name.contains(poi.needs.skills)) lines.add("Level " + poi.needs.skills);
        return lines;
    }

    /**
     * A name box under an icon, or above it where the view ends or a button is. {@code locked} marks the last line as a level not
     * reached yet, {@code runes} go in a row of their own under it, and {@code middle} is the icon's own height on screen.
     */
    void paintLabel(Graphics2D g, List<String> lines, int[] runes, Color edge, boolean locked, double x, double y,
        double middle, boolean turned) {
        g.setFont(LABEL_FONT);
        var metrics = g.getFontMetrics();
        var bounds = labelBox(metrics, lines, runes, x, y, middle, turned);
        double left = bounds.getX();
        var box = new RoundRectangle2D.Double(left, bounds.getY(), bounds.getWidth(), bounds.getHeight(), 8, 8);
        g.setColor(LABEL_BACKGROUND);
        g.fill(box);
        g.setColor(edge);
        g.setStroke(THIN);
        g.draw(box);
        double line = bounds.getY() + 2 + metrics.getAscent();
        for (int i = 0; i < lines.size(); i++) {
            g.setColor(i == 0 ? WHITE : locked && i == lines.size() - 1 ? LABEL_LOCKED : LABEL_DETAIL);
            text(g, lines.get(i), left + 5, line);
            line += metrics.getHeight();
        }
        g.setColor(LABEL_DETAIL);
        SpellRunes.paint(g, runes, left + 5, line - metrics.getAscent(), RUNE_ROW);
    }

    /** The height of the row of runes in a name box. */
    private static final int RUNE_ROW = SpellRunes.SIZE + 4;

    private Rectangle2D labelBox(FontMetrics metrics, List<String> lines, int[] runes, double x, double y, double middle,
        boolean turned) {
        int width = max(SpellRunes.width(metrics, runes), lines.stream().mapToInt(metrics::stringWidth).max().orElse(0));
        int height = metrics.getHeight() * lines.size() + 4 + (runes.length == 0 ? 0 : RUNE_ROW);
        double left = turned ? x - width / 2.0 - 5 : labelLeft(x, width, getWidth());
        var below = new Rectangle2D.Double(left, y, width + 10, height);
        if (turned || middle >= getHeight()) return below;
        double top = 2 * middle - y - height;
        for (var cover : covers.get()) {
            if (cover.intersects(left, top, width + 10, height + 1)) top = cover.y - height - 2;
        }
        boolean blocked = covered(new Rectangle2D.Double(left - 1, y, width + 12, height + 1));
        return y + height > getHeight() || blocked && top >= 2
            ? new Rectangle2D.Double(left, max(2, top), width + 10, height) : below;
    }

    /** The icon a click here would take (tests use it as a click). */
    Poi iconAt(Point at) {
        if (!showsIcons()) return null;
        var p = at;
        var frame = drawn;
        for (int i = frame.size() - 1; i >= 0; i--) {
            var d = frame.get(i);
            if (hypot(d.x - p.x, d.y - p.y) <= d.radius) {
                if (mapBelow(d.poi) == null) {
                    // One of ours on the game's map link: the click goes where the link does.
                    for (var layer : hitLayers) {
                        var under = layer.hit(p, this);
                        if (under != null && mapBelow(under) != null) {
                            return under;
                        }
                    }
                }
                return d.poi;
            }
        }
        return fromLayers(layer -> layer.hit(p, this));
    }

    /** Painted after the other controls, so those win a click where they overlap. */
    void paintWidgets(Graphics2D g, List<Control> painted, int bottom) {
        var clicks = new Clicks() {
            public void add(RoundRectangle2D shape, WorldPoint location, String tooltip) {
                painted.add(new Control(shape, () -> focus(location), location, tooltip));
            }

            public void add(RoundRectangle2D shape, WorldPoint location, String label, BufferedImage icon, int times) {
                var pin = new Control(shape, () -> focus(location), location, null);
                pin.hover = over -> {
                    double x = shape.getCenterX(), y = shape.getCenterY();
                    PoiIcons.pixels(over, PoiIcons.outline(icon, PoiIcons.RINGS[2], times), x, y, times);
                    // RuneLite tooltips use HTML-like line breaks and colors.
                    var lines = label == null ? List.<String>of() : Arrays.stream(label.split("<br/?>|\\R"))
                        .map(line -> Text.removeTags(line).trim()).filter(line -> !line.isEmpty())
                        .collect(Collectors.toList());
                    if (!lines.isEmpty()) {
                        paintLabel(over, lines, new int[0], GAME_ICON.color, false, x, shape.getMaxY() + 5, y, false);
                    }
                };
                painted.add(pin);
            }

            public boolean hovered(RoundRectangle2D shape) {
                return isHovered(shape);
            }
        };
        for (Widget widget : widgets) {
            Safely.run("pins", () -> widget.paint(g, getWidth(), getHeight(), bottom, clicks));
        }
        // Only the top one of a pile, which is also the one that a click takes.
        for (int i = painted.size() - 1; i >= 0; i--) {
            var pin = painted.get(i);
            if (!isHovered(pin.shape)) continue;
            if (pin.hover != null) pin.hover.accept(g);
            break;
        }
    }

    Control control(Point p) {
        // Hit-test from the last painted marker toward the background.
        for (int i = controls.size() - 1; i >= 0; i--) {
            if (controls.get(i).shape.contains(p)) return controls.get(i);
        }
        return null;
    }

    void paintPins(Graphics2D g) {
        var painted = new ArrayList<Control>();
        if (routeArrow != null) painted.add(routeArrow);
        if (playerArrow != null) painted.add(playerArrow);
        paintToast(g);
        paintWidgets(g, painted, getHeight() - MARGIN);
        controls = painted;
    }

    /** Tracking can be paused even while the player is still in view. */
    boolean canCenter() {
        return !following && player != null && map != null && !noticeVisible();
    }

    /** What the mouse can do here, for those who have not found out yet: null where it would do nothing. */
    String outwardTip() {
        return canAscend() || plane > 0 ? "Right-click to go out" : null;
    }

    String routeTip() {
        return router == null ? null : routeClear == null ? "Shift + click to set route" : "Shift + click to clear route";
    }

    /** Room above the tips, for the button that unmarks. */
    int tipsTop;

    private void paintTips(Graphics2D g) {
        GameSkin.crisp(g);
        g.setFont(GameSkin.BODY);
        String out = outwardTip(), route = routeTip();
        if (out != null) TextSprites.outlined(g, out, 9, tipsTop + 20, GameSkin.ORANGE);
        if (route != null) {
            TextSprites.outlined(g, route, 9, tipsTop + (out == null ? 20 : 38), routeClear == null ? SET_ROUTE : CLEAR_ROUTE);
        }
    }

    /** Where the tips are. No place name goes under them. */
    private List<Rectangle2D> tips() {
        var tips = new ArrayList<Rectangle2D>();
        var metrics = getFontMetrics(GameSkin.BODY);
        for (String tip : new String[]{outwardTip(), routeTip()}) {
            if (tip != null) tips.add(new Rectangle(6, tipsTop + 6 + 18 * tips.size(), metrics.stringWidth(tip) + 6, 18));
        }
        return tips;
    }

    static final Color SET_ROUTE = new Color(0x5fdc5f), CLEAR_ROUTE = new Color(0xff6a55);

    void setMapUnavailable(boolean unavailable) {
        mapUnavailable = unavailable;
        repaint();
    }

    void paintNoMap(Graphics2D g) {
        playerArrow = routeArrow = null;
        routeFlag = null;
        controls = List.of();
        g.setRenderingHint(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_OFF);
        int cy = getHeight() / 2;
        if (!mapUnavailable) {
            notice(g, "Loading map...", cy);
            return;
        }
        String headline = "Map data unavailable";
        String recovery = "Turn Quick Map off and on to retry.";
        var metrics = g.getFontMetrics(LABEL_FONT);
        boolean compact = getWidth() < metrics.stringWidth(headline) + 6;
        boolean detail = getHeight() >= 50 && getWidth() >= metrics.stringWidth(recovery) + 6;
        notice(g, compact ? "No map data" : headline, detail ? cy - 6 : cy);
        if (detail) notice(g, recovery, cy + 13);
    }

    /** A line of grey text across the middle, its baseline at {@code y}. */
    void notice(Graphics2D g, String text, int y) {
        g.setColor(NOTICE_TEXT);
        g.setFont(LABEL_FONT);
        g.drawString(text, max(2, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2), y);
    }

    /** Short-lived feedback on the map. */
    String toast;
    long toastUntil;
    final Timer toastTimer = new Timer(3000, e -> repaint());

    void showToast(String text) {
        toast = text;
        toastUntil = currentTimeMillis() + 2800;
        toastTimer.setRepeats(false);
        toastTimer.restart();
        repaint();
    }

    void paintToast(Graphics2D g) {
        String text = toast;
        if (text == null || currentTimeMillis() > toastUntil) {
            return;
        }
        g.setFont(CONTROL_FONT);
        var metrics = g.getFontMetrics();
        int width = min(metrics.stringWidth(text) + 24, getWidth() - 8);
        if (width < 36 || getHeight() <= MARGIN + 26) return;
        if (metrics.stringWidth(text) + 24 > width) {
            while (!text.isEmpty() && metrics.stringWidth(text + "...") + 24 > width) {
                text = text.substring(0, text.length() - 1);
            }
            text += "...";
        }
        // Above the row that Center Map and Clear route can take.
        double x = (getWidth() - width) / 2.0, y = max(2, getHeight() - MARGIN - 26 - 40);
        var box = new RoundRectangle2D.Double(x, y, width, 26, 10, 10);
        g.setColor(new Color(51, 43, 36, 240));
        g.fill(box);
        g.setColor(CONTROL_EDGE);
        g.draw(box);
        g.setColor(WHITE);
        text(g, text, x + 12, y + 13 + (metrics.getAscent() - metrics.getDescent()) / 2.0);
    }

    boolean isHovered(RoundRectangle2D shape) {
        return hoveredControl != null && hoveredControl.shape.equals(shape);
    }

    /** A rounded box with a soft shadow, as the map's controls and widgets are drawn. */
    static void box(Graphics2D g, RoundRectangle2D shape, Color fill, Color edge) {
        g.setColor(BOX_SHADOW);
        g.fill(new RoundRectangle2D.Double(shape.getX() + 1, shape.getY() + 2, shape.getWidth(), shape.getHeight(), 10, 10));
        g.setColor(fill);
        g.fill(shape);
        g.setColor(edge);
        g.setStroke(THIN);
        g.draw(shape);
    }

    static final Color BOX_SHADOW = new Color(0, 0, 0, 70);

    /** Draws text at a point given in doubles. */
    static void text(Graphics2D g, String text, double x, double y) {
        g.drawString(text, (float) x, (float) y);
    }

    static void text(Graphics2D g, String text, Control control, FontMetrics metrics) {
        GameSkin.text(g, text, (int) round(control.shape.getCenterX() - metrics.stringWidth(text) / 2.0),
            (int) round(control.shape.getCenterY()), GameSkin.WHITE);
    }

    static float middle(double cy, FontMetrics metrics) {
        return (float) (cy + metrics.getAscent() / 2.0 - 2);
    }

    /** A glyph of {@code poi_glyphs.txt} round a control's centre. */
    static void glyph(Graphics2D g, String name, Control on) {
        PoiIcons.glyph(g, name, on.shape.getCenterX(), on.shape.getCenterY());
    }

    /** Repaints only when what is highlighted changes: a full repaint per mouse move is expensive. */
    void updateHover(Point p) {
        if (noticeVisible() || waitingForLocation && following) {
            setToolTipText(noticeVisible() && canAscend() ? hasEntrance()
                ? "Right-click to view the entrance" : "Right-click to view Gielinor" : null);
            return;
        }
        Control overControl = control(p);
        // Controls are made anew every paint: the same button has the same shape.
        boolean full = overControl == null ? hoveredControl != null : !isHovered(overControl.shape);
        if (overControl != hoveredControl) {
            hoveredControl = overControl;
            setToolTipText(overControl == null ? null : overControl.tooltip);
        }
        var hit = overControl == null ? iconAt(p) : null;
        visitEntrance(hit == null && overControl == null && onArrival(p) ? arrival : hit);
        if (hit != hovered) {
            hovered = hit;
            full = true;
        }
        if (overControl != null || !dragging) {
            var cursor = getPredefinedCursor(overControl != null || hit != null ? HAND_CURSOR : DEFAULT_CURSOR);
            // Set only when it changes: each set goes to the window system.
            if (getCursor() != cursor) {
                setCursor(cursor);
            }
        }
        if (full) {
            repaint();
        }
    }

    void toWorld(BaseMap world) {
        setFollowing(false);
        var me = context == null && player != null && world == mapOf(player) ? shownOn(world, player) : null;
        showMap(world, me, me != null ? playerZoom() : min(targetZoom, 1));
    }

    /** Always move outward from the visible room, independently of the player's location or search history. */
    private void ascend() {
        if (!canAscend()) return;
        var door = maps.entrances.nearest(map, centerX, centerY, plane);
        setFollowing(false);
        select(null);
        hovered = null;
        drawn = new ArrayList<>();
        if (door == null) {
            // Some quest scenes and instances have no reliable entrance. Never invent one.
            var surface = maps.byId(SURFACE);
            plane = 0;
            showMap(surface, new WorldPoint((surface.minX + surface.maxX) / 2,
                (surface.minY + surface.maxY) / 2, 0), fit(surface, max(1, getWidth()), max(1, getHeight())));
            showToast("No mapped entrance");
            return;
        }
        // A consistent neighbourhood view leaves room to recognise the approach.
        String left = arrivalName(door.icon, map);
        showMap(door.outside, door.entrance, getWidth() >= 1050 ? 3 : 2);
        highlightEntrance(door.entrance, false, left);
    }

    /** Pan to where a boat, cart or carpet arrives, and ring the icon there. */
    private void travel(Poi.Link to, String name) {
        leave();
        var landing = shownOn(to.map, to.point);
        showMap(to.map, landing, targetZoom);
        highlightEntrance(landing, true, name);
    }

    private void leave() {
        select(null);
        hovered = null;
        drawn = new ArrayList<>();
        setFollowing(false);
    }

    /** What to call the far end of a doorway without an icon: the dungeon, whichever way one goes. */
    static String arrivalName(Poi door, BaseMap from) {
        if (door == null || from.id != SURFACE && door.target != null && door.name.equals(door.target.name)) return from.name;
        String name = door.name.startsWith(LocalMapIndex.SURFACE_VIA)
            ? door.name.substring(LocalMapIndex.SURFACE_VIA.length()) : door.name;
        return door.target == null ? name : name.replace(" (" + door.target.name + ")", "");
    }

    void goIn(Poi.Link inside, String name) {
        if (map == null || inside == null || inside.map == null || inside.point == null) return;
        leave();
        var landing = shownOn(inside.map, inside.point);
        var area = areaOf(inside.map, inside.point);
        if (area != null) {
            showMap(inside.map, new WorldPoint((area[0] + area[2]) / 2, (area[1] + area[3]) / 2,
                landing.getPlane()), fitZoom(area));
        } else {
            showMap(inside.map, landing, max(targetZoom, playerZoom()));
        }
        highlightEntrance(landing, false, name);
    }

    /** Walkable area around a point as {minX, minY, maxX, maxY}; null when unknown or too large. Set by the route feature. */
    Function<WorldPoint, int[]> areaBounds = p -> null;

    int[] areaOf(BaseMap on, WorldPoint point) {
        if (on == null || on.id == SURFACE || on.id == FULL) {
            return null;
        }
        var area = areaBounds.apply(point);
        var drawn = shownOn(on, point);
        if (area == null || drawn == point) {
            return area;
        }
        int dx = drawn.getX() - point.getX(), dy = drawn.getY() - point.getY();
        return new int[]{area[0] + dx, area[1] + dy, area[2] + dx, area[3] + dy};
    }

    double fitZoom(int[] area) {
        double w = max(100, getWidth() - 80), h = max(100, getHeight() - 80);
        double fit = min(w / (area[2] - area[0] + 8), h / (area[3] - area[1] + 8));
        return clampZoom(min(playerZoom(), log(fit) / log(2)));
    }

    /** Where an icon leads when that is another map or another dungeon floor; null otherwise. */
    static Poi.Link mapBelow(Poi poi) {
        if (poi == null || poi.target == null && poi.type != DUNGEON_ENTRANCE && poi.type != MAP_EXIT && poi.type != MAP_LINK) {
            return null;
        }
        for (var link : poi.links()) {
            boolean elsewhere = link.map != poi.map || poi.location.getY() >= UNDERGROUND_Y
                && link.point.getPlane() != poi.location.getPlane()
                // The game's map links jump within one map too (Keldagrim's tunnel and city).
                || poi.type == TRANSPORT || poi.type == MAP_LINK && (link.point.getPlane() != poi.location.getPlane()
                    || max(abs(link.point.getX() - poi.location.getX()), abs(link.point.getY() - poi.location.getY())) > 12);
            // Also into the map of everything: it draws the ground no other map shows.
            if (link.map != null && elsewhere && (poi.target == null || link.map == poi.target)) {
                return link;
            }
        }
        return null;
    }

    /** Clear the current route before interpreting a new target. Even
     * a second click on empty terrain or a different icon should cancel it. */
    private void toggleRoute(Point at, Control marker) {
        if (router == null) return;
        if (routeClear != null) {
            routeClear.run();
        } else if (map == null) {
            showToast("Map is still loading");
        } else if (marker != null) {
            // A clue can be pinned to the screen edge, far from its actual tile.
            if (marker.location != null) router.accept(marker.location);
        } else {
            Poi hit = iconAt(at);
            var world = toWorld(at);
            if (hit != null) router.accept(hit.location);
            else if (map.contains((int) floor(world.getX()), (int) floor(world.getY()))) {
                router.accept(gamePoint(new WorldPoint((int) floor(world.getX()), (int) floor(world.getY()), plane)));
            } else showToast("Choose a destination on the map");
        }
    }
}
