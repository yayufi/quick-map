# Rebuilding the bundled data

Everything needed to build Quick Map is in src. The developer tools in this directory are optional. They do not run when building or using the plugin.

- The [original code](https://github.com/KingKj52/world-map-plus/tree/76908ed45f5e619fd5f1dd44f00c7f0c69404cb6) comes from KingKj52's World Map Plus. The renderer, map classes and tile cache are adapted to pictures drawn from the player's game files and to Swing's repaint cycle. See the [API notes](https://github.com/KingKj52/world-map-plus/blob/76908ed45f5e619fd5f1dd44f00c7f0c69404cb6/docs/COMPAT.md) and [upstream map hosting](https://github.com/KingKj52/world-map-plus/blob/76908ed45f5e619fd5f1dd44f00c7f0c69404cb6/docs/MAP-HOSTING.md).

Quick Map ships no map pictures. `RegionFiles` reads the land and scenery of every map square from the player's own game client, a few at a time, and `LocalScene` draws them. Until a square can be read, the small picture of each map that the game itself keeps stands in for it.

For landmarks, run tools/build_landmarks.py with the upstream resources and decompressed map elements from the same cache revision (OpenRS2 snapshot 2807). See the first lines of that script. It derives only the marker index and fixes the doorways listed there as CORRECTIONS. The game key supplies additional names. The [Shortest Path message handler](https://github.com/Skretzo/shortest-path/blob/3db1ae8cfb91b4a4eea0dfa1eee48df3eb10b6f9/src/main/java/shortestpath/api/PluginMessageHandler.java) is a separate optional integration.

For the names on icons, compile tools/DumpWorldMapPlugin.java against a RuneLite client, run it, then run tools/build_map_tips.py on its output. The first lines of both files explain how.

World Map Plus places some landmarks where its own pictures showed them. `DungeonArtwork` moves those of ten squares to where the game draws them, when the game still reports the expected native locations. The table lists each world square, its place in those pictures and its native chart destination. Recheck the table and both directions of the eight associated doors when updating the landmarks.

One more file comes from a checkout of [abextm/osrs-cache](https://github.com/abextm/osrs-cache), read with RuneLite's cache module. `BundleMaps.java` writes `data/maps.dat`, a recent copy of the game's map definitions that stands in when the game's own cannot be read.

Quick Map uses the game's map definitions to decide which charts can be opened. Additional area names can still appear on the illustrated panels.

Quick Search uses the outside end of selected [supplementary entrances](entrances.md) in `extra-entrances.tsv` when the game maps the parent tile and floor. The inner destination supplies a name only. It never becomes a chart or a navigation link. Ordinary entrance links still come from the game’s map definitions and the landmark index.

Retain the [map notices](../../src/main/resources/META-INF/map-notices.md) and related upstream licenses. Game artwork belongs to Jagex Limited. The source code license does not cover it, nor the data from the Old School RuneScape Wiki.
