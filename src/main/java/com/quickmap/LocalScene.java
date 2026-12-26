package com.quickmap;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexDataBase;
import com.quickmap.plus.map.MapCatalog;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;

/**
 * Draws the map from what the client already has of the game: its maps, its floors and its scenery.
 * Only the bounded callbacks on the client's own thread touch the game.
 */
final class LocalScene {
    private final Client client;
    private final ClientThread thread;
    private final BooleanSupplier stopped;
    private final Consumer<Markers> onMarkers;
    private final com.google.gson.Gson gson;

    LocalTerrain terrain;
    LocalMapIndex index;
    private final RegionFiles files;
    private Map<Integer, BufferedImage> scenes;
    private volatile Map<Integer, byte[]> pictures = Map.of();
    private BufferedImage picture;
    private int pictured = -1;
    private volatile boolean replaced;
    private Color background = MapView.BACKGROUND;

    /**
     * @param worker runs what follows the game's files, away from the client's thread
     * @param gathered called once, when all files that the game has are here
     */
    LocalScene(Client client, ClientThread thread, BooleanSupplier stopped, Consumer<Markers> onMarkers,
               com.google.gson.Gson gson, Executor worker, Runnable gathered) {
        this.client = client;
        this.thread = thread;
        this.stopped = stopped;
        this.onMarkers = onMarkers;
        this.gson = gson;
        files = new RegionFiles(client, () -> replaced || stopped.getAsBoolean(), worker, new Runnable() {
            private final AtomicBoolean first = new AtomicBoolean(true);

            @Override public void run() {
                if (first.getAndSet(false) && !replaced) gathered.run();
                markers();
            }
        });
    }

    // LRU retained only while this map service is alive.
    private static <V> Map<Integer,V> bounded(int limit) {
        return new LinkedHashMap<Integer,V>(limit, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer,V> e) {
                return size() > limit;
            }
        };
    }
    private final Map<Integer, LocalTerrain.Region> ground = bounded(GROUNDS);
    private final Map<Integer, Map<Integer,List<LocalScenery.Location>>> props = bounded(SCENERIES);

    /** How long the client can take to give files once it is ready, in milliseconds. */
    static volatile int patience = 20_000;

    /** Each client callback yields after its slice. The rendering worker alone waits. */
    private void capture(BooleanSupplier slice) throws Exception {
        if (stopped.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        CompletableFuture<Void> done = new CompletableFuture<>();
        var ready = new CountDownLatch(1);
        thread.invokeLater(() -> {
            if (done.isDone() || stopped.getAsBoolean()) {
                done.cancel(false);
                ready.countDown();
                return true;
            }
            try {
                // The game has no files to give before this. Starting up can take it minutes.
                if (client.getGameState().getState() < GameState.LOGIN_SCREEN.getState()) return false;
                ready.countDown();
                if (!slice.getAsBoolean()) return false;
                done.complete(null);
            } catch (RuntimeException failure) {
                done.completeExceptionally(failure);
                ready.countDown();
            }
            return true;
        });
        try {
            ready.await();
            done.get(patience, TimeUnit.MILLISECONDS);
        } finally {
            done.cancel(false);
        }
    }

    private static final long SLICE_NANOS = 1_600_000L;
    private static final int STARTUP_FILES = 600;

    @RequiredArgsConstructor
    private static final class Group {
        final int archive, group;
        final Map<Integer,byte[]> data = new HashMap<>();
        int[] ids;
        int next;
    }

    /** One resumable client task shares its time and file budget across all groups. */
    private final class Startup implements BooleanSupplier {
        final Group underlays = new Group(2, 1), overlays = new Group(2, 4), textures = new Group(9, 0);
        final Group details = new Group(19, 0), composites = new Group(19, 1), areas = new Group(2, 35);
        /** The game's own small picture of each map. */
        final Group pictures = new Group(19, 2);
        final Group[] groups;
        Startup(boolean fallback) {
            groups = fallback ? new Group[]{underlays, overlays, textures, pictures} : new Group[]{details, composites, areas};
            if (!fallback) nextSprite = -1;
            else names = Map.of();
        }
        final Map<Integer,BufferedImage> sprites = new HashMap<>();
        Map<Integer,String> names;
        int nextSprite, nextGroup;

        @Override public boolean getAsBoolean() {
            long until = System.nanoTime() + SLICE_NANOS;
            int budget = STARTUP_FILES;
            if (names == null) {
                names = LocalMapIndex.keyNames(client);
                if (System.nanoTime() >= until) return false;
            }
            if (nextSprite >= 0) {
                var source = client.getMapScene();
                if (source == null || source.length == 0) return false;
                while (nextSprite < source.length) {
                    if (budget == 0 || System.nanoTime() >= until) return false;
                    int first = nextSprite;
                    nextSprite = Math.min(source.length, first + Math.min(8, budget));
                    var batch = LocalScenery.snapshot(Arrays.copyOfRange(source, first, nextSprite));
                    batch.forEach((id, image) -> sprites.put(first + id, image));
                    budget -= nextSprite - first;
                }
                nextSprite = -1;
            }
            while (nextGroup < groups.length) {
                if (budget == 0 || System.nanoTime() >= until) return false;
                Group item = groups[nextGroup];
                IndexDataBase db = client.getIndex(item.archive);
                if (item.ids == null && db != null) item.ids = db.getFileIds(item.group);
                if (db == null || item.ids == null || item.ids.length == 0) {
                    // Floors have fallback swatches, and the pictures only stand in for them.
                    if (item != textures && item != pictures) {
                        item.ids = null;
                        return false;
                    }
                } else {
                    while (item.next < item.ids.length) {
                        if (budget == 0 || System.nanoTime() >= until) return false;
                        int id = item.ids[item.next];
                        byte[] bytes = db.loadData(item.group, id);
                        if (item == textures) {
                            if (bytes != null && bytes.length >= 4) item.data.put(id, Arrays.copyOf(bytes, 4));
                        } else if (item == pictures) {
                            if (bytes != null) item.data.put(id, bytes.clone());
                        } else {
                            if (bytes == null) return false;
                            item.data.put(id, bytes.clone());
                        }
                        item.next++;
                        budget--;
                    }
                }
                nextGroup++;
            }
            return true;
        }
    }

    void open() throws Exception {
        var startup = new Startup(false);
        capture(startup);
        index = LocalMapIndex.decode(new MapFiles(startup.details.data, startup.composites.data, startup.areas.data,
            startup.names), MapFiles::bundled, MapCatalog.load(gson));
    }

    /** The maps as they were when this version was made. */
    void openBundled() {
        index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, MapCatalog.load(gson));
    }

    @RequiredArgsConstructor
    static final class Marker {
        final WorldPoint point;
        final int element;
        final String name;
    }

    @RequiredArgsConstructor
    private static final class Zone {
        final int x, y, worldX, worldY, plane;
        /** Whether the map has an upper floor of the game as its ground. */
        final boolean raised;
        int id() { return ((worldX >> 6) << 8) | (worldY >> 6); }
        int chunk() { return ((worldX >> 3) & 7) * 8 + ((worldY >> 3) & 7); }
    }

    /** Starts reading every square of the game's map, the middle of the surface first, and then the colours. */
    void gather() {
        int x = index.maps.surface().centerX, y = index.maps.surface().centerY;
        var squares = new ArrayList<>(index.squares());
        squares.sort(Comparator.comparingInt((Integer square) -> square >>> 16).thenComparingInt(square ->
            sq((square >> 8 & 255) - (x >> 6)) + sq((square & 255) - (y >> 6))));
        var ids = new LinkedHashSet<Integer>();
        for (int square : squares) index.regions(square, ids);
        if (files.all(ids)) thread.invokeLater(files);
        try {
            colours();
        } catch (Exception later) {
            // The first picture asks again.
        }
    }

    private static int sq(int value) {
        return value * value;
    }

    /** These squares are about to be drawn, the first one soonest. */
    void expect(Collection<Integer> squares) {
        if (files.complete()) return;
        var ids = new LinkedHashSet<Integer>();
        for (int square : squares) index.regions(square, ids);
        if (files.first(ids)) thread.invokeLater(files);
    }

    /** Whether a square can be drawn without waiting for the game. */
    boolean ready(int square) {
        if (files.complete()) return true;
        var ids = new HashSet<Integer>();
        index.regions(square, ids);
        return ids.stream().allMatch(files::has);
    }

    boolean complete() {
        return files.complete();
    }

    /** Every icon on the game's scenery so far, and what is known of the regions that it stands in. */
    @RequiredArgsConstructor
    static final class Markers {
        final List<Marker> all;
        /** Regions with every icon known, and those that the game still has to download. Neither has a region in a new format. */
        final Set<Integer> read, late;

        /** Whether the game would have said by now that an icon is still here, or no more than some tiles away. */
        boolean settled(WorldPoint point, int tiles) {
            if (!read.contains(point.getRegionID())) return false;
            for (int dx = -tiles; dx <= tiles; dx += 2 * tiles) {
                for (int dy = -tiles; dy <= tiles; dy += 2 * tiles) {
                    if (late.contains(point.dx(dx).dy(dy).getRegionID())) return false;
                }
            }
            return true;
        }
    }

    /** The icons of every region that was looked at, always in the same order. */
    private final Map<Integer, List<Marker>> looked = new TreeMap<>();
    private final Set<Integer> whole = new HashSet<>();

    /**
     * Every icon on the game's scenery, also new ones such as those of a holiday event. Looks only at regions that came
     * since the last time.
     */
    void markers() {
        synchronized (looked) {
            if (index == null || replaced) return;
            var late = new HashSet<Integer>();
            for (int square : index.squares()) index.regions(square, late);
            late.removeIf(id -> looked.containsKey(id) || look(id));
            var all = looked.values().stream().flatMap(List::stream).collect(Collectors.toList());
            var found = new Markers(all, new HashSet<>(whole), late);
            SwingUtilities.invokeLater(() -> {
                if (!stopped.getAsBoolean() && !replaced) onMarkers.accept(found);
            });
        }
    }

    /** False while the game does not have the region yet. */
    private boolean look(int id) {
        var known = files.get(id);
        if (known == null) {
            if (!files.missing(id)) return false;
            looked.put(id, List.of());
            whole.add(id);
            return true;
        }
        var markers = new ArrayList<Marker>();
        looked.put(id, markers);
        var scenery = Safely.get("some scenery", () -> LocalScenery.decode(known.scenery), null);
        if (scenery == null) return true;
        boolean all = true;
        for (var chunk : scenery.values()) {
            for (var p : chunk) {
                var def = files.objects.get(p.id);
                all &= def != null || !LocalScenery.mapped(p.type);
                if (def == null || def.element < 0) continue;
                markers.add(new Marker(new WorldPoint((id >> 8) * 64 + p.x, (id & 255) * 64 + p.y, p.plane),
                    def.element, def.name));
            }
        }
        if (all) whole.add(id);
        return true;
    }

    /** Newer files have taken its place, so it stops reading. */
    void replaced() {
        replaced = true;
    }

    /** Lets go of all decoded ground and scenery, about 15 MB. A later page decodes what it needs again. */
    synchronized void release() {
        ground.clear();
        props.clear();
        picture = null;
        pictured = -1;
    }

    /** At most this many regions keep their ground, and their scenery. */
    private static final int GROUNDS = 100, SCENERIES = 40;

    private void load(Set<Integer> ids, Set<Integer> detailed) throws Exception {
        var remaining = new ArrayList<Integer>();
        for (int id : ids) {
            // Touch both, or one could fall out while the others are added.
            boolean floor = ground.get(id) != null;
            boolean scenery = !detailed.contains(id) || props.get(id) != null;
            if (!floor || !scenery) remaining.add(id);
        }
        if (remaining.isEmpty()) return;
        if (!files.complete()) {
            if (remaining.stream().anyMatch(id -> !files.has(id)) && files.also(remaining)) thread.invokeLater(files);
            files.await(remaining, patience);
        }
        for (int id : remaining) {
            var known = files.get(id);
            if (known == null) continue;
            if (!ground.containsKey(id)) {
                var region = Safely.get("some map squares", () -> LocalTerrain.decode(known.ground), null);
                if (region != null) ground.put(id, region);
            }
            if (detailed.contains(id) && !props.containsKey(id)) {
                var scenery = Safely.get("some scenery", () -> LocalScenery.decode(known.scenery), null);
                props.put(id, scenery == null ? Map.of() : scenery);
            }
        }
    }

    @RequiredArgsConstructor
    static final class Result {
        final BufferedImage image;
        final boolean complete;
    }

    @RequiredArgsConstructor
    private static final class Page {
        final TileCache.Key key;
        final List<Zone> zones = new ArrayList<>();
        final Set<Integer> ids = new LinkedHashSet<>();
        final Set<Integer> detailed = new LinkedHashSet<>();
    }

    private Page plan(TileCache.Key key) {
        int width = TileCache.TILE_SIZE >> key.zoom;
        int originX = key.x * width, originY = key.y * width;
        Page page = new Page(key);
        for (int x = -8; x < width + 8; x += 8) {
            for (int y = -8; y < width + 8; y += 8) {
                int[] src = index.source(key.map, originX+x, originY+y, key.plane);
                if (src == null || src[2] > 3) continue;
                var zone = new Zone(x, y, src[0], src[1], src[2], key.plane == 0 && src[2] > 0);
                page.ids.add(zone.id());
                if (x < width && y >= 0) {
                    page.zones.add(zone);
                    if (key.zoom >= 1) page.detailed.add(zone.id());
                }
            }
        }
        return page;
    }

    Result render(TileCache.Key key) throws Exception {
        return render(key, MapView.BACKGROUND);
    }

    synchronized Result render(TileCache.Key key, Color behind) throws Exception {
        background = behind;
        return renderBatch(Collections.singletonList(key)).get(0);
    }

    /** Reads the colours of the ground and the small pictures of the scenery, once. */
    private synchronized void colours() throws Exception {
        if (terrain != null) return;
        var palette = new Startup(true);
        capture(palette);
        scenes = palette.sprites;
        pictures = palette.pictures.data;
        terrain = LocalTerrain.palette(palette.underlays.data, palette.overlays.data, palette.textures.data);
    }

    /** Batch the union of actual page footprints, never the rectangle between them. */
    synchronized List<Result> renderBatch(List<TileCache.Key> keys) throws Exception {
        colours();
        List<Result> results = new ArrayList<>(keys.size());
        var pages = new ArrayList<Page>();
        var ids = new LinkedHashSet<Integer>();
        var detailed = new LinkedHashSet<Integer>();
        for (var key : keys) {
            if (stopped.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
            var page = plan(key);
            // Keep scattered requests below the LRU limits, even if callers mix zoom levels.
            if (!pages.isEmpty() && (pages.size() == 12 || ids.size() + page.ids.size() > 96
                    || detailed.size() + page.detailed.size() > 40)) {
                renderPages(pages, ids, detailed, results);
                pages.clear();
                ids.clear();
                detailed.clear();
            }
            pages.add(page);
            if (!page.zones.isEmpty()) {
                ids.addAll(page.ids);
                detailed.addAll(page.detailed);
            }
        }
        if (!pages.isEmpty()) renderPages(pages, ids, detailed, results);
        return results;
    }

    private void renderPages(List<Page> pages, Set<Integer> ids, Set<Integer> detailed,
                             List<Result> results) throws Exception {
        load(ids, detailed);
        for (Page page : pages) {
            if (stopped.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
            results.add(paint(page));
        }
    }

    private Result paint(Page page) {
        List<Zone> zones = page.zones;
        if (zones.isEmpty()) return new Result(null, true);
        var key = page.key;
        int factor = 1 << key.zoom;
        int width = TileCache.TILE_SIZE / factor;
        // An unresolved file affects only pages that need it, never the other results.
        boolean complete = true;
        for (int id : page.ids) {
            if (!files.has(id)) {
                complete = false;
                break;
            }
        }
        var image = new BufferedImage(256, 256,
            key.plane == 0 ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        boolean hasGround = false;
        try {
            if (key.plane == 0) {
                g.setColor(background);
                g.fillRect(0, 0, 256, 256);
            }
            if (key.plane == 0 && zones.stream().anyMatch(zone -> zone.x >= 0 && zone.y < width
                    && ground.get(zone.id()) == null && !files.missing(zone.id()))) {
                hasGround = rough(g, key, width);
            }
            for (Zone zone : zones) {
                if (zone.x < 0 || zone.y >= width || ground.get(zone.id()) == null) continue;
                hasGround = true;
                for (int x = 0; x < 8; x++) {
                    for (int y = 0; y < 8; y++) {
                        terrain.paint(image, (zone.x+x)*factor, 256-(zone.y+y+1)*factor, factor,
                            zone.worldX+x, zone.worldY+y, zone.plane, zone.raised, ground);
                    }
                }
            }
            if (!page.detailed.isEmpty() && hasGround) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                for (Zone zone : zones) objects(g, zone, factor, false);
                for (Zone zone : zones) objects(g, zone, factor, true);
            }
        } finally {
            g.dispose();
        }
        return new Result(hasGround ? image : null, complete);
    }

    /**
     * The same part of the game's own small picture, for ground that is still being downloaded or that an update has put
     * in a new format.
     */
    private boolean rough(Graphics2D g, TileCache.Key key, int width) {
        if (pictured != key.map) {
            pictured = key.map;
            picture = small(key.map);
        }
        if (picture == null) return false;
        var map = index.charts.byId(key.map);
        double scale = picture.getWidth() / (map.lastSquareX() - map.firstSquareX() + 1) / 64., x = key.x * width - map.firstSquareX() * 64;
        double y = (map.lastSquareY() + 1) * 64 - (key.y + 1) * width;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(picture, 0, 0, 256, 256, (int) (x * scale), (int) (y * scale),
            (int) ((x + width) * scale), (int) ((y + width) * scale), null);
        return true;
    }

    /** The game's own small picture of a whole map, all of its squares equally large. Null if there is no such picture. */
    BufferedImage small(int id) {
        byte[] bytes = pictures.get(id);
        var map = index.charts.byId(id);
        if (bytes == null || map == null) return null;
        try {
            var image = ImageIO.read(new ByteArrayInputStream(bytes));
            int columns = map.lastSquareX() - map.firstSquareX() + 1, rows = map.lastSquareY() - map.firstSquareY() + 1;
            int side = image == null ? 0 : image.getWidth() / columns;
            // A picture of another part of the world would put things in the wrong place.
            return side == 0 || image.getWidth() != side * columns || image.getHeight() != side * rows ? null : image;
        } catch (IOException | RuntimeException changed) {
            return null;
        }
    }

    private void objects(Graphics2D g, Zone zone, int factor, boolean decorations) {
        var region = ground.get(zone.id());
        var groups = props.get(zone.id());
        if (region == null || groups == null) return;
        var items = groups.get(zone.chunk());
        if (items == null) return;
        for (var p : items) {
            var def = files.objects.get(p.id);
            if (def == null || !LocalScenery.draws(p, zone.plane, zone.raised, region)) continue;
            int x = (zone.x + (p.x & 7)) * factor;
            int y = 256 - (zone.y + (p.y & 7) + 1) * factor;
            LocalScenery.draw(g, p, def, scenes, x, y, factor, decorations);
        }
    }
}
