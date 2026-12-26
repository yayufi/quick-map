package com.quickmap;

import com.google.gson.Gson;
import com.quickmap.plus.map.MapCatalog;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexDataBase;
import net.runelite.api.IndexedSprite;
import net.runelite.client.callback.ClientThread;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** A client with files of its own: the game's real maps on a land of plain squares, each region in one of two colours. */
final class TestGame {
    private static final MapCatalog PACK = MapCatalog.load(new Gson());
    static final int LIGHT = 0xffb4b4b4, DARK = 0xff505050, PATH = 0xff474747;
    /** Archive, group and file. A file that is null is one that the game still has to download. */
    final Map<Integer, Map<Integer, Map<Integer, byte[]>>> files = new HashMap<>();
    final Client client = mock(Client.class, withSettings().stubOnly());
    final List<Integer> read = Collections.synchronizedList(new ArrayList<>());
    private final ClientThread thread = mock(ClientThread.class, withSettings().stubOnly());
    volatile GameState state = GameState.LOGGED_IN;

    TestGame() {
        when(client.getGameState()).thenAnswer(call -> state);
        when(client.getIndex(anyInt())).thenAnswer(call -> archive(call.getArgument(0)));
        when(client.getMapScene()).thenReturn(new IndexedSprite[1]);
        doAnswer(call -> {
            BooleanSupplier task = call.getArgument(0);
            for (int i = 0; i < 10_000 && !task.getAsBoolean(); i++) { }
            return null;
        }).when(thread).invokeLater(any(BooleanSupplier.class));
        var maps = MapFiles.bundled();
        put(19, 0, maps.details);
        put(19, 1, maps.composites);
        put(2, 35, maps.areas);
        put(2, 1, Map.of(0, new byte[]{1, 80, 80, 80, 0}, 1, new byte[]{1, (byte) 180, (byte) 180, (byte) 180, 0}));
        put(2, 4, Map.of(0, new byte[]{1, 80, 80, 80, 0}));
    }

    void put(int archive, int group, Map<Integer, byte[]> content) {
        files.computeIfAbsent(archive, id -> new HashMap<>()).put(group, new TreeMap<>(content));
    }

    /** A region with one colour on its lowest floor. */
    void land(int region, byte[] ground, byte[] scenery) {
        var parts = new HashMap<Integer, byte[]>();
        parts.put(0, ground);
        parts.put(1, scenery);
        put(5, region, parts);
    }

    static byte[] plain(boolean light) {
        return ground(new int[][]{{82 + (light ? 1 : 0)}, {}, {}, {}});
    }

    /** The same attributes on every tile of a floor, and a height, as real land has. */
    static byte[] ground(int[][] floors) {
        var out = ByteBuffer.allocate(4 * 4096 * 20);
        for (int[] floor : floors) {
            for (int tile = 0; tile < 4096; tile++) {
                for (int attribute : floor) out.putShort((short) attribute);
                out.putShort((short) 1).put((byte) (tile & 63));
            }
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    /** Land wherever the game's maps have a square. */
    TestGame world() {
        var index = LocalMapIndex.decode(MapFiles.bundled(), () -> MapFiles.NONE, PACK);
        var regions = new HashSet<Integer>();
        for (int square : index.squares()) index.regions(square, regions);
        byte[] light = plain(true), dark = plain(false), nothing = {0};
        for (int id : regions) land(id, ((id >> 8) + id & 1) == 0 ? light : dark, nothing);
        return this;
    }

    LocalScene scene() throws Exception {
        var scene = new LocalScene(client, thread, () -> false, markers -> { }, new Gson(), Runnable::run, () -> { });
        scene.open();
        return scene;
    }

    private IndexDataBase archive(int number) {
        var groups = files.get(number);
        return groups == null ? null : new IndexDataBase() {
            @Override public boolean isOverlayOutdated() {
                return false;
            }

            @Override public int[] getFileIds(int group) {
                var parts = groups.get(group);
                return parts == null ? null : parts.keySet().stream().mapToInt(id -> id).toArray();
            }

            @Override public byte[] loadData(int group, int file) {
                if (number == 5 && file == 0) read.add(group);
                return groups.get(group).get(file);
            }
        };
    }
}
