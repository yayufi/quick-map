package com.quickmap;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import lombok.RequiredArgsConstructor;

/** The files that describe the game's world maps: the game's own, or the copy of them that Quick Map carries. */
@RequiredArgsConstructor
final class MapFiles {
    static final MapFiles NONE = new MapFiles(Map.of(), Map.of(), Map.of(), Map.of());

    /** Archives 19:0, 19:1 and 2:35 of the game's cache. */
    final Map<Integer, byte[]> details, composites, areas;
    /** What the game calls each kind of icon. */
    final Map<Integer, String> names;

    /** From when this version was made. A map that is a little old beats no map after an unusual game update. */
    static MapFiles bundled() {
        try (var file = MapFiles.class.getResourceAsStream("data/maps.dat")) {
            return file == null ? NONE : read(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static MapFiles read(InputStream file) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(file)));
        var details = files(in);
        var composites = files(in);
        var areas = files(in);
        var names = new HashMap<Integer, String>();
        for (int left = in.readInt(); left > 0; left--) names.put(in.readInt(), in.readUTF());
        return new MapFiles(details, composites, areas, names);
    }

    private static Map<Integer, byte[]> files(DataInputStream in) throws IOException {
        var files = new HashMap<Integer, byte[]>();
        for (int left = in.readInt(); left > 0; left--) {
            int id = in.readInt();
            files.put(id, in.readNBytes(in.readInt()));
        }
        return files;
    }
}
