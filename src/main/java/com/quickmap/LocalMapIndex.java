package com.quickmap;

import com.quickmap.WorldMapMoves.Move;
import com.quickmap.plus.map.MapCatalog;
import com.quickmap.plus.map.MapInfo;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.*;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.SpriteID;

import static com.quickmap.BaseMap.FULL;
import static com.quickmap.BaseMap.SURFACE;

/**
 * A local atlas made from copies of JS5 files, with no client calls during decoding or painting.
 * In OSRS 238+ the composite map describes a projection of ordinary game terrain. Underground
 * squares can be moved, split into 8x8 chunks, or start on a higher floor. Index both coordinate
 * systems once so player tracking, searches, clicks and paints use exactly the same projection.
 */
@Slf4j
final class LocalMapIndex {
    private static final Charset CP1252 = Charset.forName("windows-1252");
    private static final int LIMIT = 1 << 14;
    // The world-map key is a category -> name enum, independent of the map element and sprite IDs.
    private static final int WORLD_MAP_KEY = 1713;
    private static final int MINING_SITE = 1058;
    static final String SURFACE_VIA = "Surface via ";
    private final Map<Integer, String> names;
    private final Map<Integer, Area> areas = new HashMap<>();
    private final Map<Integer, Move[]> display = new HashMap<>();
    private final Map<Integer, Move[]> world = new HashMap<>();
    private final Set<Long> seen = new HashSet<>();
    /** The icons from the plugin's own list, by {@link #key}, until the game has confirmed them. */
    final Map<Long, MapData.Icon> listed = new HashMap<>();
    private boolean listing;
    /** Icons in the game's map files themselves. All its others stand on scenery. */
    private final Set<Long> placed = new HashSet<>();
    private final Map<Integer, List<MapData.Place>> towns = new HashMap<>();
    // Unmapped instances can have a useful local name without becoming browsable charts.
    private final Map<Integer, MapInfo> areaNames = new HashMap<>();
    final BaseMaps maps;
    /** Names of places, from World Map Plus. */
    final MapCatalog catalog;
    /** The game's own maps and the squares that they have. */
    final MapCatalog charts;
    final DungeonArtwork artwork;
    private final MapTips tips = new MapTips();
    final MapData data = new MapData(List.of(), Set.of(), new ArrayList<>(), new ArrayList<>(),
        new ArrayList<>(), new KindIndex(List.of()), new SearchIndex(new ArrayList<>()));

    /** Copy the native key once on the client thread. Never retain the client's enum arrays. */
    static Map<Integer, String> keyNames(Client client) {
        var key = Safely.get("map key", () -> client.getEnum(WORLD_MAP_KEY), null);
        if (key == null) return Map.of();
        int[] categories = key.getKeys();
        String[] names = key.getStringVals();
        if (categories == null || names == null) return Map.of();
        int length = Math.min(categories.length, names.length);
        var copy = new HashMap<Integer, String>(length * 2);
        for (int i = 0; i < length; i++) {
            if (hasName(names[i])) copy.put(categories[i], names[i]);
        }
        return copy;
    }

    private static boolean hasName(String name) {
        return name != null && !name.isBlank() && !"null".equalsIgnoreCase(name);
    }

    /** Called off-thread with snapshots of archives 19:0, 19:1 and 2:35, respectively. */
    static LocalMapIndex decode(Map<Integer, byte[]> details, Map<Integer, byte[]> composites,
                                Map<Integer, byte[]> areas) {
        return decode(details, composites, areas, Map.of());
    }

    static LocalMapIndex decode(Map<Integer, byte[]> details, Map<Integer, byte[]> composites,
                                Map<Integer, byte[]> areas, Map<Integer, String> names) {
        return decode(details, composites, areas, names, new MapCatalog("", List.of()));
    }

    static LocalMapIndex decode(Map<Integer, byte[]> details, Map<Integer, byte[]> composites,
                                Map<Integer, byte[]> areas, Map<Integer, String> names, MapCatalog catalog) {
        return decode(new MapFiles(details, composites, areas, names), () -> MapFiles.NONE, catalog);
    }

    /** Whatever cannot be read in {@code game}, such as a map in a new format, comes from {@code spare}. */
    static LocalMapIndex decode(MapFiles game, Supplier<MapFiles> spare, MapCatalog catalog) {
        var charts = new TreeMap<Integer, Chart>();
        var areas = new HashMap<Integer, Area>();
        var unread = new TreeSet<Integer>();
        var partial = new TreeSet<Integer>();
        for (int id : game.details.keySet()) {
            Chart chart = id < 0 || id >= MapInfo.FIRST_EXTRA ? null : chart(id, game);
            if (chart == null) unread.add(id);
            else charts.put(id, chart);
        }
        game.areas.forEach((id, bytes) -> {
            var area = new Area(bytes);
            areas.put(id, area);
            if (!area.whole) partial.add(id);
        });
        Map<Integer, String> names = game.names;
        if (!unread.isEmpty() || !partial.isEmpty() || names.isEmpty()) {
            var older = spare.get();
            for (int id : unread) {
                Chart chart = older.details.containsKey(id) ? chart(id, older) : null;
                if (chart != null) charts.put(id, chart);
            }
            for (int id : partial) if (older.areas.containsKey(id)) areas.put(id, new Area(older.areas.get(id)));
            if (names.isEmpty()) names = older.names;
            if (unread.size() + partial.size() > 0) {
                log.warn("The game changed maps {} and map elements {}. Using older ones", unread, partial);
            }
        }
        if (!charts.containsKey(SURFACE) || areas.isEmpty()) {
            throw new IllegalArgumentException("Incomplete game map files");
        }
        return new LocalMapIndex(charts, areas, names, catalog);
    }

    private static Chart chart(int id, MapFiles files) {
        try {
            return new Chart(id, files);
        } catch (BufferUnderflowException | IllegalArgumentException | IndexOutOfBoundsException malformed) {
            return null;
        }
    }

    /** One of the game's maps as its files describe it, read completely before any of it is used. */
    private static final class Chart {
        final String name;
        final int origin;
        final List<Move> moves = new ArrayList<>();
        /** Element id and packed position. */
        final List<int[]> markers = new ArrayList<>();
        int minX = LIMIT, minY = LIMIT, maxX = 0, maxY = 0;

        Chart(int id, MapFiles files) {
            ByteBuffer header = buffer(files.details.get(id));
            string(header); // Internal name
            name = string(header);
            origin = header.getInt();
            ByteBuffer in = buffer(files.composites.get(id));
            // Map squares first, then the more specific chunk placement records.
            for (int type = 0; type <= 1; type++) {
                int count = u16(in);
                for (int j = 0; j < count; j++) {
                    Move move = readMove(id, type, in);
                    moves.add(move);
                    minX = Math.min(minX, move.x & ~63);
                    minY = Math.min(minY, move.y & ~63);
                    maxX = Math.max(maxX, (move.x & ~63) + 64);
                    maxY = Math.max(maxY, (move.y & ~63) + 64);
                }
            }
            if (name.isBlank() || moves.isEmpty()) throw new IllegalArgumentException("Empty game map");
            int count = u16(in);
            for (int i = 0; i < count; i++) {
                markers.add(new int[]{smart(in), in.getInt()});
                u8(in); // members flag, world map labels are useful in either mode
            }
            if (in.hasRemaining()) throw new IllegalArgumentException("Trailing map elements");
        }
    }

    private LocalMapIndex(Map<Integer, Chart> charts, Map<Integer, Area> definitions, Map<Integer, String> names,
                          MapCatalog pack) {
        this.names = Map.copyOf(names);
        areas.putAll(definitions);
        var entries = new ArrayList<BaseMap>();
        for (var entry : charts.entrySet()) {
            int id = entry.getKey();
            Chart chart = entry.getValue();
            String name = chart.name;
            int minX = chart.minX, minY = chart.minY, maxX = chart.maxX, maxY = chart.maxY;
            chart.moves.forEach(this::register);
            var at = WorldPoint.fromCoord(chart.origin);
            Move part = gameMove(at.getX(), at.getY(), at.getPlane());
            if (part != null && part.map == id) at = WorldMapMoves.drawnBy(part, at);
            int centerX = at.getX(), centerY = at.getY();
            if (centerX < minX || centerX >= maxX || centerY < minY || centerY >= maxY) {
                centerX = (minX + maxX) / 2;
                centerY = (minY + maxY) / 2;
            }
            if (displayMove(id, centerX, centerY) == null) {
                // The game can name a place outside its own map.
                MapInfo packed = pack.byId(id);
                if (packed != null && packed.getName().equals(name)
                    && displayMove(id, packed.getCenterX(), packed.getCenterY()) != null) {
                    centerX = packed.getCenterX();
                    centerY = packed.getCenterY();
                }
            }
            entries.add(new BaseMap(id, name, minX, minY, maxX, maxY, centerX, centerY, id));
        }
        // Only combine matching catalogues. A different map numbering scheme must never put
        // someone in the wrong dungeon. The game remains usable on its own without the table.
        boolean matching = pack.byId(SURFACE) != null &&
            entries.stream().anyMatch(m -> m.id == SURFACE && m.name.equals(pack.byId(SURFACE).getName()));
        maps = new BaseMaps(entries);
        maps.local = this;
        maps.version = "local";
        this.charts = shown();
        artwork = new DungeonArtwork(this, pack);
        catalog = artwork.catalog(pack);
        if (matching) indexAreaNames();
        var links = new ArrayList<Runnable>();
        for (var map : entries) {
            // The native name differs from the wording in some clues.
            String words = map.name.equals("Asgarnia Ice Cave") ? map.name + " Asgarnian Ice Dungeon" : map.name;
            data.search.hits.add(new SearchIndex.Hit(SearchIndex.Type.MAP, map.name, words, null, map, null, null));
            addMarkers(map, charts.get(map.id).markers, links);
        }
        // Placement and settlement names must be complete before the landmarks are indexed.
        // Named links take precedence over the same unnamed game markers at identical positions.
        if (matching) {
            listing = true;
            addLandmarks();
            listing = false;
            maps.quickSearch.entrances(this);
            maps.entrances.finish();
        }
        links.forEach(Runnable::run);
        if (matching) MapTips.icons(this::addOwn);
        // Every place in the list of maps can be typed too, also where the game's own label differs.
        maps.quickSearch.entries.forEach((name, target) -> {
            if (data.search.find(name, 1, hit -> true).isEmpty()) {
                data.search.hits.add(new SearchIndex.Hit(SearchIndex.Type.MAP, name, name, null, target, null, null));
            }
        });
    }

    private void indexAreaNames() {
        for (MapInfo info : catalog.getMaps()) {
            if (info.isStandard() || !valid(info.getMinX(), info.getMinY())
                    || !valid(info.getMaxX() - 1, info.getMaxY() - 1)) continue;
            for (int x = info.getMinX(); x < info.getMaxX(); x += 64) {
                for (int y = info.getMinY(); y < info.getMaxY(); y += 64) {
                    if (info.contains(x, y)) {
                        areaNames.merge(RegionTable.regionId(x, y), info,
                            (a, b) -> a.area() <= b.area() ? a : b);
                    }
                }
            }
        }
    }

    MapInfo areaName(WorldPoint point) {
        var info = areaNames.get(point.getRegionID());
        return info != null && info.contains(point.getX(), point.getY()) ? info : null;
    }

    private static Move readMove(int id, int type, ByteBuffer in) {
        boolean chunk = type == 1;
        if (u8(in) != type) throw new IllegalArgumentException("Unknown map section");
        Move move = new Move();
        move.map = id;
        move.plane = u8(in);
        move.planes = Math.min(4 - move.plane, u8(in));
        int sourceX = u16(in) * 64, sourceY = u16(in) * 64;
        if (chunk) {
            sourceX += chunkOffset(in);
            sourceY += chunkOffset(in);
        }
        move.x = u16(in) * 64;
        move.y = u16(in) * 64;
        if (chunk) {
            move.x += chunkOffset(in);
            move.y += chunkOffset(in);
        }
        if (move.planes < 1 || !valid(sourceX, sourceY) || !valid(move.x, move.y)) {
            throw new IllegalArgumentException("Invalid map section");
        }
        move.dx = sourceX - move.x;
        move.dy = sourceY - move.y;
        move.width = move.height = chunk ? 8 : 64;
        return move;
    }

    private static int chunkOffset(ByteBuffer in) {
        int value = u8(in);
        if (value > 7) throw new IllegalArgumentException("Invalid map chunk");
        return value * 8;
    }

    private static boolean valid(int x, int y) {
        return x >= 0 && y >= 0 && x < LIMIT && y < LIMIT;
    }

    private static int zone(int x, int y) {
        return ((x & 63) >> 3) * 8 + ((y & 63) >> 3);
    }

    private void register(Move move) {
        int region = RegionTable.regionId(move.x, move.y);
        int fromX = move.x + move.dx, fromY = move.y + move.dy;
        Move[] drawn = display.computeIfAbsent((move.map << 16) | region, k -> new Move[64]);
        Move[] game = world.computeIfAbsent(RegionTable.regionId(fromX, fromY), k -> new Move[256]);
        int count = move.width == 64 ? 64 : 1;
        int a = zone(move.x, move.y);
        Arrays.fill(drawn, a, a + count, move);
        for (int i = 0; i < move.planes; i++) {
            int b = zone(fromX, fromY) + 64 * (move.plane + i);
            Arrays.fill(game, b, b + count, move);
        }
    }

    Move displayMove(int id, int x, int y) {
        if (id < 0 || !valid(x, y)) return null;
        Move[] cells = display.get((id << 16) | RegionTable.regionId(x, y));
        return cells == null ? null : cells[zone(x, y)];
    }

    Move gameMove(int x, int y, int plane) {
        if (plane < 0 || plane > 3 || !valid(x, y)) return null;
        Move[] cells = world.get(RegionTable.regionId(x, y));
        return cells == null ? null : cells[plane * 64 + zone(x, y)];
    }

    int mapIdForZone(int gameX, int gameY, int plane) {
        Move move = gameMove(gameX, gameY, plane);
        return move == null ? FULL : move.map;
    }

    /** Terrain sampling only for a chunk and plane on a native map. */
    int[] source(int mapId, int displayX, int displayY, int plane) {
        if (plane < 0 || plane > 3 || !valid(displayX, displayY)) return null;
        Move move = displayMove(mapId, displayX, displayY);
        if (move == null || plane >= move.planes) return null;
        return new int[]{displayX + move.dx, displayY + move.dy, plane + move.plane};
    }

    /** Every square that a chart has something on: chart << 16 | square X << 8 | square Y. */
    Set<Integer> squares() {
        return display.keySet();
    }

    private MapCatalog shown() {
        var squares = new HashMap<Integer, List<Integer>>();
        for (int key : display.keySet()) {
            squares.computeIfAbsent(key >>> 16, id -> new ArrayList<>()).add((key >> 8 & 255) << 16 | key & 255);
        }
        var charts = new ArrayList<MapInfo>();
        for (var map : maps.sorted) {
            var own = squares.get(map.id);
            if (own == null) continue;
            int left = 256, bottom = 256, right = 0, top = 0;
            for (int square : own) {
                left = Math.min(left, square >> 16);
                right = Math.max(right, (square >> 16) + 1);
                bottom = Math.min(bottom, square & 255);
                top = Math.max(top, (square & 255) + 1);
            }
            charts.add(new MapInfo(map.id, map.name, left * 64, bottom * 64, right * 64, top * 64, map.centerX, map.centerY)
                .withSquares(own.stream().mapToInt(Integer::intValue).toArray()));
        }
        return new MapCatalog("game", charts);
    }

    /** The regions of the game that a square shows, and those that its edges blend into. */
    void regions(int square, Collection<Integer> into) {
        Move[] zones = display.get(square);
        if (zones == null) return;
        Move last = null;
        var own = new LinkedHashSet<Integer>();
        int x = (square >> 8 & 255) * 64, y = (square & 255) * 64;
        for (int zone = 0; zone < 64; zone++) {
            Move move = zones[zone];
            if (move == null || move == last && move.width == 64) continue;
            last = move;
            int fromX = x + (zone >> 3) * 8 + move.dx, fromY = y + (zone & 7) * 8 + move.dy;
            own.add(RegionTable.regionId(fromX, fromY));
        }
        into.addAll(own);
        for (int region : own) {
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) into.add(region + dx * 256 + dy);
        }
    }

    /** Publish only on the Swing thread after checking that the loading session is still current. */
    void activate() { WorldMapMoves.local = this; }
    static void deactivate() { WorldMapMoves.local = null; }

    private void addMarkers(BaseMap map, List<int[]> markers, List<Runnable> links) {
        for (int[] marker : markers) {
            int id = marker[0], position = marker[1];
            Area area = areas.get(id);
            int x = (position >>> 14) & 0x3fff, y = position & 0x3fff;
            Move move = displayMove(map.id, x, y);
            if (area == null || move == null) continue;
            // The map's text sits at the base plane of the projected piece.
            WorldPoint point = new WorldPoint(x + move.dx, y + move.dy, move.plane);
            if (area.name != null && !area.name.isBlank()) {
                var label = new MapData.Place(point, area.name, area.kind());
                data.labels.add(label);
                maps.quickSearch.label(map, label.name, new WorldPoint(x, y, 0));
                if ("settlement".equals(label.kind)) {
                    towns.computeIfAbsent(point.getRegionID(), k -> new ArrayList<>()).add(label);
                }
                data.search.hits.add(new SearchIndex.Hit(SearchIndex.Type.PLACE, label.name, label.name,
                    null, label, point, null));
            }
            if (area.sprite >= 0) {
                MapInfo packed = catalog.byId(map.id);
                if (packed == null || !packed.getName().equals(map.name) || packed.contains(x, y)) {
                    links.add(() -> {
                        placed.add(key(id, area, point));
                        addIcon(point, id, area.name);
                    });
                }
            }
        }
    }

    /** Its place in the game's key, or -1. */
    int category(int element) {
        Area area = areas.get(element);
        return area == null ? -1 : area.category;
    }

    int spriteId(int element) {
        Area area = areas.get(element);
        return area == null ? -1 : area.sprite;
    }

    /**
     * World Map Plus metadata only. The picture comes from the user's live cache. Many game
     * elements share the same category and sprite (notably all quest starts), so resolve just
     * one real element per picture. Never use a WMP atlas offset as a RuneLite element ID.
     */
    private void addLandmarks() {
        var elements = new HashMap<Long, Integer>();
        areas.forEach((id, area) -> {
            if (area.category >= 0 && area.sprite >= 0) {
                elements.merge(picture(area.category, area.sprite), id, Math::min);
            }
        });
        // Reserve another *real* transport element for the existing fairy ring artwork.
        // Sharing the same element would replace every boat and cart with that sprite.
        final int transport = elements.getOrDefault(picture(1104, 1504), -1);
        int ring = areas.entrySet().stream().filter(e -> e.getKey() != transport &&
            e.getValue().category == 1104 && e.getValue().sprite == 1504)
            .mapToInt(Map.Entry::getKey).min().orElse(-1);
        Integer up = elements.get(picture(1063, 1535));
        var in = LocalMapIndex.class.getResourceAsStream("data/landmarks.tsv");
        if (in == null) return;
        try {
            MapRows.rows(in, -1, row -> {
                int map = Integer.parseInt(row[0]);
                // WMP records a picture's centre half a tile west and half a tile north of
                // its native marker. This map draws the game's offset from that marker itself.
                int x = Integer.parseInt(row[1]) + 1, y = Integer.parseInt(row[2]), floor = Integer.parseInt(row[3]);
                int category = Integer.parseInt(row[4]), sprite = Integer.parseInt(row[5]);
                Integer id = elements.get(picture(category, sprite));
                var tip = tips.landmark(map, x, y, category);
                var marker = map == SURFACE ? null : artwork.marker(map, x, y);
                if (marker != null) {
                    map = marker.map;
                    x = marker.x;
                    y = marker.y;
                }
                WorldPoint point = landmark(map, x, y, floor);
                if (point == null || id == null) return;
                Move move = displayMove(map, x, y);
                if (move == null) {
                    // A chart-only position has no confirmed live transform. Use its chart
                    // location for this marker without changing any player's world lookup.
                    move = new Move();
                    move.map = map;
                    move.planes = 1;
                }
                Poi.Link exit = null;
                WorldPoint landing = null;
                var door = map == SURFACE && row.length == 11 ? artwork.entrance(point) : null;
                if (row.length == 11) {
                    int target = Integer.parseInt(row[8]), tx = Integer.parseInt(row[9]), ty = Integer.parseInt(row[10]);
                    if (door != null) {
                        target = door.map;
                        tx = door.x;
                        ty = door.y;
                    }
                    landing = new WorldPoint(tx, ty, 0);
                    WorldPoint at = landmark(target, tx, ty, 0);
                    if (at != null) {
                        BaseMap destination = maps.byId(target);
                        exit = new Poi.Link(destination.name, at, destination, Needs.NONE);
                    }
                }
                String label = row[6].equals(row[7]) ? null : row[7];
                if (exit != null) {
                    // Some WMP doorway titles describe the room being left. Always identify the
                    // destination and retain the local entrance's name when it adds information.
                    if (label == null || label.equals(maps.byId(map).name) || label.equals(exit.map.name)) {
                        label = exit.map.name;
                    } else if (exit.map.id == SURFACE) {
                        label = SURFACE_VIA + label;
                    } else if (!exit.map.name.endsWith(" Underground") && !label.contains(exit.map.name)) {
                        label += " (" + exit.map.name + ")";
                    }
                }
                boolean fairy = id == transport && ring >= 0 && label != null && label.startsWith("Fairy ring:");
                var icon = addIcon(point, fairy ? ring : id, label, move, fairy ? "Fairy ring" : row[6], exit, tip);
                if (icon != null) maps.quickSearch.landmark(row[6], row[7], icon, exit, landing);
                if (exit != null && exit.map.id != SURFACE && icon != null) {
                    maps.entrances.add(icon.map, icon.drawn, exit.map, landing, icon.poi);
                    // Index the return link before the unlinked map symbol at this tile.
                    // The entrance's true floor matters for the Tombs of Amascut pyramid.
                    if (door != null && up != null) {
                        var back = new Poi.Link(icon.map.name, point, icon.map, Needs.NONE);
                        addIcon(exit.point, up, SURFACE_VIA + row[7],
                            displayMove(door.map, door.x, door.y), "Map link", back, null);
                    }
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private WorldPoint landmark(int id, int x, int y, int floor) {
        var map = maps.byId(id);
        var expected = catalog.byId(id);
        if (map == null || expected == null || !map.name.equals(expected.getName())) return null;
        Move move = displayMove(id, x, y);
        if (move != null && floor < move.planes) {
            return new WorldPoint(x + move.dx, y + move.dy, move.plane + floor);
        }
        // A chart-only entry is navigable by its own map position but never registers
        // itself as the live owner of the corresponding world square.
        return move == null && expected.contains(x, y) ? new WorldPoint(x, y, floor) : null;
    }

    private static long picture(int category, int sprite) {
        return ((long) category << 32) | Integer.toUnsignedLong(sprite);
    }

    private static long key(int element, Area area, WorldPoint point) {
        int role = area.category >= 0 ? area.category : ~element;
        return ((long) role << 32) | Integer.toUnsignedLong(RegionTable.tileKey(point.getX(), point.getY(), point.getPlane()));
    }

    /** An icon this near one that is gone, and of the same kind, is that one after a move. */
    private static final int MOVED = 12;

    /** Icons that only the game has, by the same keys. One of them can still turn out to be one of ours, moved. */
    private final Map<Long, MapData.Icon> extra = new HashMap<>();
    /** How many icons the plugin's list has, and how many of them the game no longer does. */
    private int listedOnce, lost;

    /**
     * Lets the game decide which icons there are. The plugin's own list only adds names and links to them. Called again
     * with all that is known when more of the game's scenery is read. EDT only after publication.
     *
     * @return whether anything changed
     */
    boolean confirm(LocalScene.Markers found) {
        listedOnce = Math.max(listedOnce, listed.size());
        var present = new HashSet<>(placed);
        for (var marker : found.all) {
            Area area = areas.get(marker.element);
            if (area != null) present.add(key(marker.element, area, marker.point));
        }
        listed.keySet().removeAll(present);
        var gone = new HashMap<Long, MapData.Icon>();
        listed.forEach((key, icon) -> {
            if (found.settled(icon.location, MOVED)) gone.put(key, icon);
        });
        lost += gone.size();
        if (lost > listedOnce / 4) {
            // So many cannot have left at once. More likely, the client gives its icons in a new way.
            if (!gone.isEmpty()) log.warn("The game no longer has {} of {} icons. Keeping the rest", lost, listedOnce);
            gone.clear();
            listed.clear();
        }
        listed.keySet().removeAll(gone.keySet());
        boolean changed = !gone.isEmpty();
        for (var marker : found.all) {
            Area area = areas.get(marker.element);
            if (area == null) continue;
            long key = key(marker.element, area, marker.point);
            var alone = extra.get(key);
            if (seen.contains(key) && (alone == null || gone.isEmpty())) continue;
            var before = gone.isEmpty() ? null : gone.entrySet().stream()
                .filter(old -> old.getKey() >> 32 == key >> 32 && old.getValue().location.distanceTo(marker.point) <= MOVED)
                .min(Comparator.comparingInt(old -> old.getValue().location.distanceTo(marker.point))).orElse(null);
            if (before == null) {
                var icon = alone == null ? addIcon(marker.point, marker.element, marker.name) : null;
                if (icon != null) extra.put(key, icon);
                changed |= icon != null;
                continue;
            }
            if (alone != null) remove(key, alone, null);
            extra.remove(key);
            var old = before.getValue();
            // Fairy rings have a picture of their own.
            int element = category(old.element) == area.category ? old.element : marker.element;
            var icon = addIcon(marker.point, element, old.poi.name,
                gameMove(marker.point.getX(), marker.point.getY(), marker.point.getPlane()), old.kind,
                old.poi.links.isEmpty() ? null : old.poi.links.get(0), null);
            if (icon != null) {
                gone.remove(before.getKey());
                remove(before.getKey(), old, icon);
            }
        }
        gone.forEach((key, icon) -> remove(key, icon, null));
        return changed;
    }

    private void remove(long key, MapData.Icon icon, MapData.Icon after) {
        seen.remove(key);
        data.icons.remove(icon);
        data.gameIcons.remove(icon.poi);
        data.search.hits.removeIf(hit -> hit.target == icon.poi);
        // One that is only gone leaves the way out, and the place in the list of maps, where they were.
        if (after == null) return;
        maps.entrances.moved(icon, after);
        maps.quickSearch.moved(icon, after);
        // The other end of a doorway leads to where this one is now.
        for (var other : data.icons) {
            other.poi.links.replaceAll(link -> link.map == icon.map && icon.location.equals(link.point)
                ? new Poi.Link(link.label, after.location, after.map, link.needs) : link);
        }
    }

    /** EDT only after publication. Repeated tiles and zoom levels must not duplicate search hits. */
    MapData.Icon addIcon(WorldPoint point, int element, String objectName) {
        if (point == null) return null;
        return addIcon(point, element, objectName, gameMove(point.getX(), point.getY(), point.getPlane()),
            null, null, null);
    }

    private MapData.Icon addIcon(WorldPoint point, int element, String objectName, Move move,
            String fallback, Poi.Link exit, MapTips.Tip known) {
        int sprite = spriteId(element);
        if (move == null || sprite < 0 || point == null || !valid(point.getX(), point.getY()) ||
                point.getPlane() < 0 || point.getPlane() > 3) return null;
        Area area = areas.get(element);
        // A quest and an object can refer to two different element IDs for the same map symbol.
        // Match the native category at the actual game tile, independently of the chosen picture.
        long key = key(element, area, point);
        if (!seen.add(key)) return null;
        MapData.Icon icon = new MapData.Icon();
        if (listing) listed.put(key, icon);
        icon.element = element;
        icon.location = point;
        icon.flat = move.planes > 1;
        icon.drawn = WorldMapMoves.drawnBy(move, point);
        icon.map = maps.byId(move.map);
        String kind = names.get(area.category);
        if (!hasName(kind)) kind = fallback == null ? keyName(sprite) : fallback;
        var type = PoiType.GAME_ICON;
        for (PoiType candidate : PoiType.values()) {
            if (candidate.element == element) {
                type = candidate;
                break;
            }
        }
        // Preserve the more precise roles and filter names of link and quest sprites. For example,
        // a downstairs map link shares the "Dungeon" category with ordinary dungeon entrances.
        if ("Fairy ring".equals(fallback)) {
            type = PoiType.FAIRY_RING;
            kind = type.displayName;
        } else if (sprite == SpriteID.Mapfunction.QUEST_START) {
            type = PoiType.QUEST_START;
            kind = type.displayName;
        } else if (sprite == SpriteID.Mapfunction.MAP_LINK_DOWNSTAIRS ||
                   sprite == SpriteID.Mapfunction.MAP_LINK_UPSTAIRS) {
            type = PoiType.MAP_LINK;
            kind = type.displayName;
        } else if (kind != null && (kind.endsWith(" shop") || kind.endsWith(" trader") ||
                kind.equals("General store") || kind.equals("Garden supplier") ||
                kind.equals("Herbalist") || kind.equals("Apothecary"))) {
            type = PoiType.SHOP;
        } else if (area.category == 2505) {
            type = PoiType.AGILITY_SHORTCUT; // one-way shortcut
        } else if (area.category == 1070) {
            type = PoiType.ALTAR; // multiple elements share this key
        }
        String label = hasName(objectName) ? objectName : hasName(area.name) ? area.name : null;
        var tip = known != null ? known : tips.near(area.category, icon.drawn, point);
        String detail = "";
        Needs needs = Needs.NONE;
        if (tip != null) {
            if (!tip.name.isEmpty()) label = tip.name;
            detail = tip.detail;
            needs = tip.needs;
            if (tip.element >= 0) icon.element = tip.element;
            if (tip.target != null && exit == null) {
                // Braindeath Island has a map of its own.
                Move landing = gameMove(tip.target.getX(), tip.target.getY(), 0);
                var there = maps.byId(landing == null ? SURFACE : landing.map);
                if (there == null) there = maps.byId(SURFACE);
                exit = new Poi.Link(there.name, tip.target, there, Needs.NONE);
                type = PoiType.TRANSPORT;
            }
        }
        if (kind == null) kind = type == PoiType.GAME_ICON && label != null ? label : type.displayName;
        icon.kind = kind;
        String[] group = PoiType.key(kind);
        icon.toggle = group != null && !group[1].isEmpty() ? group[1] : kind;
        icon.group = group != null ? Layer.valueOf(group[2]) : type.layer;
        add(icon, type, label == null ? kind : label, needs, exit, detail, type != PoiType.MAP_LINK || label != null);
        return icon;
    }

    /** A teleport or altar, which the game's map doesn't have, or one of its few missing mining sites. */
    private void addOwn(String kind, MapTips.Tip tip) {
        var point = new WorldPoint(tip.x, tip.y, 0);
        Move move = gameMove(tip.x, tip.y, 0);
        if (move == null) return;
        if (tip.element < 0) {
            areas.entrySet().stream().filter(e -> e.getValue().category == MINING_SITE && e.getValue().sprite >= 0)
                .mapToInt(Map.Entry::getKey).min()
                .ifPresent(id -> addIcon(point, id, null, move, kind, null, tip));
            return;
        }
        var icon = new MapData.Icon();
        icon.element = tip.element;
        icon.location = point;
        icon.drawn = WorldMapMoves.drawnBy(move, point);
        icon.map = maps.byId(move.map);
        icon.kind = icon.toggle = kind;
        var type = PoiType.TELEPORT;
        if (kind.equals(PoiType.RUNECRAFT_ALTAR.displayName)) type = PoiType.RUNECRAFT_ALTAR;
        icon.group = type.layer;
        // Teleports are named after places, so they would only push those down in the search.
        add(icon, type, tip.name, tip.needs, null, tip.detail, type != PoiType.TELEPORT);
        icon.poi.runes = tip.runes;
    }

    private void add(MapData.Icon icon, PoiType type, String name, Needs needs, Poi.Link exit, String detail,
            boolean searchable) {
        var point = icon.location;
        String kind = icon.kind;
        Poi poi = new Poi(type, name, point, icon.map, null, needs, null, exit == null ? null : exit.map, detail);
        if (exit != null) poi.links.add(exit);
        icon.poi = poi;
        data.gameIcons.add(poi);
        data.icons.add(icon);
        // Keep local search useful for nearby shops and services. Qualify common names with a nearby town.
        if (searchable) {
            String town = nearbyTown(point);
            String text = town == null ? name : name + " – " + town;
            data.search.hits.add(new SearchIndex.Hit(SearchIndex.Type.GAME_ICON, text, name + " " + kind + " " + detail,
                town, poi, point, type));
        }
    }

    private String nearbyTown(WorldPoint point) {
        MapData.Place nearest = null;
        int distance = 64;
        int region = point.getRegionID();
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                List<MapData.Place> nearby = towns.get(region + 256 * x + y);
                if (nearby == null) continue;
                for (MapData.Place label : nearby) {
                    if (label.point.getPlane() != point.getPlane()) continue;
                    int d = point.distanceTo2D(label.point);
                    if (d < distance) {
                        distance = d;
                        nearest = label;
                    }
                }
            }
        }
        return nearest == null ? null : nearest.name;
    }

    private static ByteBuffer buffer(byte[] b) {
        if (b == null || b.length == 0) throw new IllegalArgumentException("Missing game map file");
        return ByteBuffer.wrap(b);
    }

    private static int u8(ByteBuffer in) { return in.get() & 255; }
    private static int u16(ByteBuffer in) { return in.getShort() & 65535; }
    private static int smart(ByteBuffer in) {
        return in.get(in.position()) < 0 ? in.getInt() & Integer.MAX_VALUE : u16(in);
    }

    private static String string(ByteBuffer in) {
        int start = in.position();
        while (in.get() != 0) { /* terminated CP-1252 */ }
        return new String(in.array(), start, in.position() - start - 1, CP1252);
    }

    private static final class Area {
        int sprite = -1, category = -1, color, scale;
        String name;
        /** False if a game update added something unknown. What was read before it still counts. */
        final boolean whole;

        Area(byte[] bytes) {
            boolean read = false;
            try {
                read(buffer(bytes));
                read = true;
            } catch (BufferUnderflowException | IllegalArgumentException | IndexOutOfBoundsException unknown) {
                // Tags are in ascending order, so the picture and name come first.
            }
            whole = read;
        }

        private void read(ByteBuffer in) {
            int tag;
            while ((tag = u8(in)) != 0) {
                switch (tag) {
                    case 1: sprite = smart(in); break;
                    case 2: case 18: case 25: smart(in); break;
                    case 3: name = string(in).replace("<br>", " ").trim().replaceAll("\\s+", " "); break;
                    case 4: color = (u8(in) << 16) | u16(in); break;
                    case 5: case 23: skip(in, 3); break;
                    case 6: scale = u8(in); break;
                    case 7: case 8: case 28: case 29: case 30: u8(in); break;
                    case 10: case 11: case 12: case 13: case 14: case 17: string(in); break;
                    case 15:
                        int n = u8(in);
                        skip(in, 4 * n + 4);
                        skip(in, u8(in) * 4 + n);
                        break;
                    case 16: break;
                    case 19: category = u16(in); break;
                    case 21: case 22: case 24: in.getInt(); break;
                    default: throw new IllegalArgumentException("Unsupported map element tag " + tag);
                }
            }
        }

        private static void skip(ByteBuffer in, int n) {
            in.position(in.position() + n);
        }

        String kind() {
            if (color == 0x1de0e0) return "ocean";
            if (color == 0xffff00) return "floor";
            if (scale == 2) return "region";
            if (scale == 1) return name.endsWith(" Sea") || name.endsWith(" Basin") ? "sea" : "settlement";
            return "place";
        }
    }

    // Fallback for older caches without a category or a native key entry.
    private static String keyName(int sprite) {
        switch (sprite) {
            case SpriteID.Mapfunction.GENERAL_STORE: return "General store";
            case SpriteID.Mapfunction.SWORD_SHOP: return "Sword shop";
            case SpriteID.Mapfunction.MAGIC_SHOP: return "Magic shop";
            case SpriteID.Mapfunction.AXE_SHOP: return "Axe shop";
            case SpriteID.Mapfunction.HELMET_SHOP: return "Helmet shop";
            case SpriteID.Mapfunction.BANK: return "Bank";
            case SpriteID.Mapfunction.QUEST_START: return "Quest start";
            case SpriteID.Mapfunction.AMULET_SHOP: return "Amulet shop";
            case SpriteID.Mapfunction.MINING_SITE: return "Mining site";
            case SpriteID.Mapfunction.FURNACE: return "Furnace";
            case SpriteID.Mapfunction.ANVIL: return "Anvil";
            case SpriteID.Mapfunction.COMBAT_TRAINING: return "Combat training";
            case SpriteID.Mapfunction.DUNGEON: return "Dungeon";
            case SpriteID.Mapfunction.STAFF_SHOP: return "Staff shop";
            case SpriteID.Mapfunction.PLATEBODY_SHOP: return "Platebody shop";
            case SpriteID.Mapfunction.PLATELEGS_SHOP: return "Platelegs shop";
            case SpriteID.Mapfunction.SCIMITAR_SHOP: return "Scimitar shop";
            case SpriteID.Mapfunction.ARCHERY_SHOP: return "Archery shop";
            case SpriteID.Mapfunction.SHIELD_SHOP: return "Shield shop";
            case SpriteID.Mapfunction.ALTAR: return "Altar";
            case SpriteID.Mapfunction.HERBALIST: return "Herbalist";
            case SpriteID.Mapfunction.JEWELLERY_SHOP: return "Jewellery shop";
            case SpriteID.Mapfunction.GEM_SHOP: return "Gem shop";
            case SpriteID.Mapfunction.CRAFTING_SHOP: return "Crafting shop";
            case SpriteID.Mapfunction.CANDLE_SHOP: return "Candle shop";
            case SpriteID.Mapfunction.FISHING_SHOP: return "Fishing shop";
            case SpriteID.Mapfunction.FISHING_SPOT: return "Fishing spot";
            case SpriteID.Mapfunction.CLOTHES_SHOP: return "Clothes shop";
            case SpriteID.Mapfunction.APOTHECARY: return "Apothecary";
            case SpriteID.Mapfunction.SILK_TRADER: return "Silk trader";
            case SpriteID.Mapfunction.FOOD_SHOP_KEBAB: return "Food shop";
            case SpriteID.Mapfunction.PUB: return "Pub";
            case SpriteID.Mapfunction.MACE_SHOP: return "Mace shop";
            case SpriteID.Mapfunction.TANNERY: return "Tannery";
            case SpriteID.Mapfunction.RARE_TREES: return "Rare trees";
            case SpriteID.Mapfunction.SPINNING_WHEEL: return "Spinning wheel";
            case SpriteID.Mapfunction.FOOD_SHOP: return "Food shop";
            case SpriteID.Mapfunction.FOOD_SHOP_CUTLERY: return "Food shop";
            case SpriteID.Mapfunction.MINIGAME: return "Minigame";
            case SpriteID.Mapfunction.WATER_SOURCE: return "Water source";
            case SpriteID.Mapfunction.COOKING_RANGE: return "Cooking range";
            case SpriteID.Mapfunction.PLATESKIRT_SHOP: return "Plateskirt shop";
            case SpriteID.Mapfunction.POTTERY_WHEEL: return "Pottery wheel";
            case SpriteID.Mapfunction.WINDMILL: return "Windmill";
            case SpriteID.Mapfunction.MINING_SHOP: return "Mining shop";
            case SpriteID.Mapfunction.CHAINMAIL_SHOP: return "Chainmail shop";
            case SpriteID.Mapfunction.SILVER_SHOP: return "Silver shop";
            case SpriteID.Mapfunction.FUR_TRADER: return "Fur trader";
            case SpriteID.Mapfunction.SPICE_SHOP: return "Spice shop";
            case SpriteID.Mapfunction.AGILITY_TRAINING: return "Agility training";
            case SpriteID.Mapfunction.FOOD_SHOP_FRUIT: return "Food shop";
            case SpriteID.Mapfunction.SLAYER_MASTER: return "Slayer Master";
            case SpriteID.Mapfunction.HAIRDRESSER: return "Hairdresser";
            case SpriteID.Mapfunction.FARMING_PATCH: return "Farming patch";
            case SpriteID.Mapfunction.MAKEOVER_MAGE: return "Makeover Mage";
            case SpriteID.Mapfunction.GUIDE: return "Guide";
            case SpriteID.Mapfunction.TRANSPORTATION: return "Transportation";
            case SpriteID.Mapfunction.HOUSE_PORTAL: return "House portal";
            case SpriteID.Mapfunction.FARMING_SHOP: return "Farming shop";
            case SpriteID.Mapfunction.LOOM: return "Loom";
            case SpriteID.Mapfunction.BREWERY: return "Brewery";
            case SpriteID.Mapfunction.DAIRY_CHURN: return "Dairy churn";
            case SpriteID.Mapfunction.STAGNANT_WATER_SOURCE: return "Stagnant water source";
            case SpriteID.Mapfunction.HUNTER_TRAINING: return "Hunter training";
            case SpriteID.Mapfunction.POLL_BOOTH: return "Poll booth";
            case SpriteID.Mapfunction.HUNTER_SHOP: return "Hunter shop";
            case SpriteID.Mapfunction.ESTATE_AGENT: return "Estate Agent";
            case SpriteID.Mapfunction.SAWMILL: return "Sawmill";
            case SpriteID.Mapfunction.STONEMASON: return "Stonemason";
            case SpriteID.Mapfunction.AGILITY_SHORT_CUT: return "Agility shortcut";
            case SpriteID.Mapfunction.WOODCUTTING_STUMP: return "Woodcutting stump";
            case SpriteID.Mapfunction.HOLIDAY_EVENT: return "Holiday event";
            case SpriteID.Mapfunction.SANDPIT: return "Sandpit";
            case SpriteID.Mapfunction.TASK_MASTER: return "Task Master";
            case SpriteID.Mapfunction.PET_SHOP: return "Pet shop";
            case SpriteID.Mapfunction.BOUNTY_HUNTER_TRADER: return "Bounty Hunter trader";
            case SpriteID.Mapfunction.IRON_MAN_TUTORS: return "Iron man tutors";
            case SpriteID.Mapfunction.PRICING_EXPERT_WEAPONS_AND_ARMOUR: return "Pricing expert";
            case SpriteID.Mapfunction.PRICING_EXPERT_LOGS: return "Pricing expert";
            case SpriteID.Mapfunction.PRICING_EXPERT_HERBS: return "Pricing expert";
            case SpriteID.Mapfunction.PRICING_EXPERT_RUNES: return "Pricing expert";
            case SpriteID.Mapfunction.PRICING_EXPERT_ORES_AND_BARS: return "Pricing expert";
            case SpriteID.Mapfunction.GRAND_EXCHANGE: return "Grand Exchange";
            case SpriteID.Mapfunction.KOUREND_TASK: return "Kourend task";
            case SpriteID.Mapfunction.RAIDS_LOBBY: return "Raids lobby";
            case SpriteID.Mapfunction.MAP_LINK_DOWNSTAIRS: return "Map link";
            case SpriteID.Mapfunction.MAP_LINK_UPSTAIRS: return "Map link";

            default: return null;
        }
    }
}
