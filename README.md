# <img src="icon.png" alt="" width="48" height="32"> Quick Map

**A fast, intuitive world map.** (Seriously, try it out. It's the fastest, cleanest map out there.)

**Future-proof.** It draws the map straight from the map files already in the game, so new areas and icons show up the day they come out.

<p><img src="docs/Map.png" alt="Quick Map open in the game on Catherby, with a Shortest Path route from you to the red flag" width="820"></p>

<br>

## Quick highlights

**One-click Highlight** to see every bank ever.

<p><img src="docs/Banks.png" alt="The whole world map with every bank ringed and named, and the list of icons open on the left" width="765"></p>

<br>

## Intuitive

**Right-click** to go back out of a dungeon or down a floor, until you're on the surface again.

**Shift + click** to set a route with the [Shortest Path](https://runelite.net/plugin-hub/show/shortest-path) plugin. **Shift + click** again to clear it.

<p><img src="docs/Fixed.png" alt="Quick Map in fixed mode, filling the game view above the chat" width="765"></p>

<br>

## Compatible

Works with native OSRS functions, including the default **Wiki button** to search places and landmarks.

<p><img src="docs/Wiki.png" alt="The Wiki button under the minimap, pressed, and an arrow to Edgeville Dungeon on the map, which says Click to open the wiki" width="765"></p>

<br>

## Feedback and support

Found a bug or have an idea? Message **yayufi** on Discord or **Yayufi** in game.

Enjoying Quick Map? [Support the project](https://ko-fi.com/yayufi).

<details>
<summary>Build and run locally</summary>

Use JDK 17 or 21. On Windows, run **Launch-Quick-Map.cmd** to open the development client or **Test-Quick-Map.cmd** to build and test without logging in. If files stay locked, close the development client and run **Stop-Gradle.cmd**.

On Linux or macOS, run these from the project folder:

```sh
./gradlew -PruneLiteVersion=1.13.10 clean build
./gradlew -PruneLiteVersion=1.13.10 run
```

</details>

<br>

## Credits and license

Quick Map builds on [Reimagined World Map](https://runelite.net/plugin-hub/show/reimagined-world-map) by maiz and [World Map Plus](https://runelite.net/plugin-hub/show/world-map-plus) by KingKj52. The map is drawn from the game files that your client already has. Some names and places come from the [OSRS Wiki](https://oldschool.runescape.wiki/).

Its source code is licensed under the [BSD 2-Clause license](LICENSE).

> Created using intellectual property belonging to Jagex Limited under the terms of Jagex's Fan Content Policy. This content is not endorsed by or affiliated with Jagex.

<details>
<summary>License notices</summary>

- Reimagined World Map: [license](src/main/resources/META-INF/LICENSE-Reimagined-World-Map.txt).
- World Map Plus: [license](src/main/resources/META-INF/LICENSE-World-Map-Plus.txt), [credits and data sources](src/main/resources/META-INF/NOTICE-World-Map-Plus.txt). These describe the original plugin. Quick Map includes none of its map pictures.
- Game artwork belongs to Jagex Limited. See the [data notice](src/main/resources/com/quickmap/plus/DATA-LICENCE.txt).
- [Third-party notices](src/main/resources/META-INF/map-notices.md) cover RuneLite, Shortest Path ([license](src/main/resources/META-INF/LICENSE-shortest-path)), Jagex and OSRS Wiki materials.
- The Gradle wrapper has its own [license](gradle/GRADLE-LICENSE.txt) and [notice](gradle/GRADLE-NOTICE.txt).

</details>
