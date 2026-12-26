package com.quickmap;

import com.quickmap.plus.map.MapCatalog;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** What a game or RuneLite update can change under the plugin, with the maps of the game's December 2026 version. */
public class GameUpdateTest {
    private static final MapCatalog PACK = MapCatalog.load(new com.google.gson.Gson());

    private static void whole(LocalMapIndex index) {
        assertEquals(52, index.maps.sorted.size());
        assertEquals("Gielinor Surface", index.maps.surface().name);
        assertEquals(BaseMap.SURFACE, index.gameMove(3222, 3218, 0).map);
        assertTrue(index.data.icons.size() > 3900);
        assertTrue(index.data.icons.stream().anyMatch(icon -> "Bank".equals(icon.kind)));
        assertFalse(index.data.search.find("Varrock", 5, hit -> true).isEmpty());
        assertTrue(index.maps.quickSearch.entries.size() > 100);
    }

    private static Map<Integer, byte[]> changed(Map<Integer, byte[]> files, int extra, int last) {
        var copy = new HashMap<Integer, byte[]>();
        files.forEach((id, bytes) -> {
            byte[] longer = Arrays.copyOf(bytes, bytes.length + extra);
            longer[bytes.length - 1] = (byte) last;
            copy.put(id, longer);
        });
        return copy;
    }

    @Test public void theBundledMapsAreComplete() {
        var index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, PACK);
        whole(index);
        for (String name : index.maps.quickSearch.entries.keySet()) {
            assertFalse("Every name in the list of maps can be typed: " + name,
                index.data.search.find(name, 1, hit -> true).isEmpty());
        }
    }

    @Test public void onlyWhatChangedComesFromTheBundledMaps() {
        var now = MapFiles.bundled();
        // Every element ends in something new. What comes before it is still read.
        whole(LocalMapIndex.decode(new MapFiles(now.details, now.composites, changed(now.areas, 3, 99), now.names),
            () -> MapFiles.NONE, PACK));
        // One map in a new format, one numbered past ours, and no names for the icons.
        var composites = new HashMap<>(now.composites);
        composites.put(12, new byte[]{9, 9, 9});
        var details = new HashMap<>(now.details);
        details.put(12000, now.details.get(12));
        whole(LocalMapIndex.decode(new MapFiles(details, composites, now.areas, Map.of()), MapFiles::bundled, PACK));
        // Every map in a new format.
        whole(LocalMapIndex.decode(new MapFiles(now.details, changed(now.composites, 1, 0), now.areas, now.names),
            MapFiles::bundled, PACK));
        // A map that the game removed does not come back.
        composites = new HashMap<>(now.composites);
        details = new HashMap<>(now.details);
        composites.remove(12);
        details.remove(12);
        assertEquals(51, LocalMapIndex.decode(new MapFiles(details, composites, now.areas, now.names), MapFiles::bundled, PACK)
            .maps.sorted.size());
    }

    @Test public void damagedFilesNeverStopTheMap() {
        var now = MapFiles.bundled();
        var random = new Random(11);
        for (int n = 0; n < 40; n++) {
            var parts = List.<Map<Integer, byte[]>>of(new HashMap<>(now.details), new HashMap<>(now.composites),
                new HashMap<>(now.areas));
            for (var part : parts) {
                var ids = new ArrayList<>(part.keySet());
                for (int i = 0; i < 8; i++) {
                    int id = ids.get(random.nextInt(ids.size()));
                    byte[] bytes = part.get(id).clone();
                    if (random.nextBoolean()) bytes[random.nextInt(bytes.length)] = (byte) random.nextInt();
                    else bytes = Arrays.copyOf(bytes, random.nextInt(bytes.length));
                    part.put(id, bytes);
                }
            }
            var index = LocalMapIndex.decode(new MapFiles(parts.get(0), parts.get(1), parts.get(2), now.names),
                MapFiles::bundled, PACK);
            assertEquals(52, index.maps.sorted.size());
            assertEquals(BaseMap.SURFACE, index.gameMove(3222, 3218, 0).map);
        }
    }

    /** Callbacks run again until they say that they are done, as on the client's own thread. */
    private static ClientThread clientThread(ScheduledExecutorService game) {
        var thread = mock(ClientThread.class);
        doAnswer(call -> {
            BooleanSupplier task = call.getArgument(0);
            game.execute(new Runnable() {
                public void run() {
                    if (!task.getAsBoolean()) game.schedule(this, 5, TimeUnit.MILLISECONDS);
                }
            });
            return null;
        }).when(thread).invokeLater(any(BooleanSupplier.class));
        return thread;
    }

    private static IndexDataBase archive(Map<Integer, Map<Integer, byte[]>> groups) {
        var archive = mock(IndexDataBase.class);
        groups.forEach((group, files) -> {
            when(archive.getFileIds(group)).thenReturn(files.keySet().stream().mapToInt(i -> i).toArray());
            files.forEach((id, bytes) -> when(archive.loadData(group, id)).thenReturn(bytes));
        });
        return archive;
    }

    @Test public void aSlowStartWaitsAndASlowDownloadShowsTheBundledMapsFirst() throws Exception {
        var game = Executors.newSingleThreadScheduledExecutor();
        var io = Executors.newFixedThreadPool(2);
        var state = new AtomicReference<>(GameState.STARTING);
        var client = mock(Client.class);
        when(client.getGameState()).thenAnswer(i -> state.get());
        // The game's thread keeps asking, so what it gets changes here and not by stubbing the client again.
        var files = new AtomicReference<>(Map.<Integer, IndexDataBase>of());
        when(client.getIndex(anyInt())).thenAnswer(i -> files.get().get(i.<Integer>getArgument(0)));
        var found = new LinkedBlockingQueue<LocalMapIndex>();
        var tiles = new TileCache(client, clientThread(game), io, () -> { }, new com.google.gson.Gson());
        tiles.setErrorListener(() -> fail("The map gave up"));
        int patience = LocalScene.patience;
        LocalScene.patience = 100;
        try {
            SwingUtilities.invokeAndWait(() -> tiles.start(found::add));
            assertNull("Nothing times out while the client is starting", found.poll(600, TimeUnit.MILLISECONDS));
            // Logged in with none of the game's files there yet.
            state.set(GameState.LOGGED_IN);
            var first = found.poll(10, TimeUnit.SECONDS);
            assertNotNull(first);
            whole(first);
            // The files arrive. The next try is five seconds after the first.
            var now = MapFiles.bundled();
            var maps = archive(Map.of(0, now.details, 1, now.composites));
            var configs = archive(Map.of(35, now.areas));
            files.set(Map.of(19, maps, 2, configs));
            LocalScene.patience = 5000;
            var second = found.poll(20, TimeUnit.SECONDS);
            assertNotNull(second);
            assertNotSame(first, second);
            whole(second);
            assertNull("And then it is done", found.poll(300, TimeUnit.MILLISECONDS));
        } finally {
            LocalScene.patience = patience;
            SwingUtilities.invokeAndWait(tiles::clear);
            io.shutdownNow();
            game.shutdownNow();
        }
    }

    @Test public void missingFlagsAndFailingPluginsLeaveTrackingAndRoutesRunning() throws Exception {
        var client = mock(Client.class);
        var atlas = new AtlasService();
        atlas.client = client;
        atlas.worldMapPoints = mock(WorldMapPointManager.class);
        doThrow(new IllegalStateException("another plugin")).when(atlas.worldMapPoints).removeIf(any());
        atlas.routes = mock(ShortestPathBridge.class);
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getVarbitValue(anyInt())).thenThrow(new IndexOutOfBoundsException("Varbit doesn't exist"));
        when(client.getVarpValue(anyInt())).thenThrow(new ArrayIndexOutOfBoundsException());
        Player player = mock(Player.class);
        WorldView world = mock(WorldView.class);
        when(client.getLocalPlayer()).thenReturn(player);
        when(client.getTopLevelWorldView()).thenReturn(world);
        when(client.getWorldView(0)).thenReturn(world);
        when(player.getWorldView()).thenReturn(world);
        when(world.isTopLevel()).thenReturn(true);
        when(world.getBaseX()).thenReturn(3200);
        when(world.getBaseY()).thenReturn(3200);
        when(player.getLocalLocation()).thenReturn(new LocalPoint(22 * 128, 18 * 128, 0));
        atlas.onGameTick(new GameTick());
        verify(atlas.routes).tick(new WorldPoint(3222, 3218, 0));
        assertEquals(new WorldPoint(3222, 3218, 0), atlas.lastPlayer);
        atlas.checkGrave();
        assertNull(MapContext.globeAction(client));
    }

    @Test public void oneFailingLayerLeavesTheRestOfTheMap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var screen = new MapScreen(mock(TileCache.class), new QuickMapConfig() { });
            try {
                boolean[] painted = new boolean[2];
                screen.view.addOverlay((g, view) -> { throw new NoSuchMethodError("gone"); });
                screen.view.addOverlay((g, view) -> painted[0] = true);
                screen.view.addWidget((g, w, h, bottom, clicks) -> { throw new IllegalStateException(); });
                screen.view.addWidget((g, w, h, bottom, clicks) -> painted[1] = true);
                var index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, PACK);
                screen.setSize(700, 500);
                screen.setData(index.maps, index.data);
                screen.view.setPlayer(new WorldPoint(3222, 3218, 0));
                screen.opened();
                screen.doLayout();
                Graphics2D g = new BufferedImage(700, 500, BufferedImage.TYPE_INT_RGB).createGraphics();
                screen.view.paint(g);
                g.dispose();
                assertTrue(painted[0] && painted[1]);
            } finally {
                screen.stop();
            }
        });
    }
}
