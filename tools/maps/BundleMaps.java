import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.runelite.cache.definitions.loaders.EnumLoader;
import net.runelite.cache.fs.*;
import net.runelite.cache.fs.flat.FlatStorage;

/**
 * Writes data/maps.dat, the copy of the game's map definitions that Quick Map falls back on, from a checkout of
 * https://github.com/abextm/osrs-cache. Needs RuneLite's cache module on the classpath. Arguments: cache folder, output.
 */
public class BundleMaps {
    public static void main(String[] args) throws Exception {
        try (var store = new Store(new FlatStorage(new File(args[0])));
             var file = Files.newOutputStream(Path.of(args[1]));
             var out = new DataOutputStream(new DeflaterOutputStream(file, new Deflater(Deflater.BEST_COMPRESSION)))) {
            store.load();
            for (int[] group : new int[][]{{19, 0}, {19, 1}, {2, 35}}) {
                var files = files(store, group[0], group[1]);
                out.writeInt(files.size());
                for (var entry : files.entrySet()) {
                    out.writeInt(entry.getKey());
                    out.writeInt(entry.getValue().length);
                    out.write(entry.getValue());
                }
            }
            // What the world map's key calls each kind of icon.
            var key = new EnumLoader().load(1713, files(store, 2, 8).get(1713));
            var names = new TreeMap<Integer, String>();
            for (int i = 0; i < key.getSize(); i++) names.put(key.getKeys()[i], key.getStringVals()[i]);
            out.writeInt(names.size());
            for (var name : names.entrySet()) {
                out.writeInt(name.getKey());
                out.writeUTF(name.getValue());
            }
        }
    }

    private static Map<Integer, byte[]> files(Store store, int index, int group) throws IOException {
        var archive = store.getIndexes().stream().filter(i -> i.getId() == index).findFirst().orElseThrow().getArchive(group);
        var files = new TreeMap<Integer, byte[]>();
        for (var file : archive.getFiles(store.getStorage().loadArchive(archive)).getFiles()) {
            files.put(file.getFileId(), file.getContents());
        }
        return files;
    }
}
