# <img src="icon.png" alt="" width="40" height="40"> Quick Map

**A fast, intuitive world map.**

<p><img src="docs/Map.png" alt="Quick Map open in the game on Catherby, with a Shortest Path route from you to the red flag" width="820"></p>

- **Right-click to go back.** Out of a dungeon or down a floor, one click at a time, until you're on the surface again.
- **Works with [Shortest Path](https://github.com/Skretzo/shortest-path).** Shift + click the map to set a route, and again to clear it.
- **Works with the default Wiki button.** Click it, then any icon on the map, to look it up.
- **Highlights what you're looking for.** Ring every bank, shop or quest start in the world at once.
- **Stays up to date.** The map and its icons come from your own game files, so they change when the game does.

Click the default globe to open it, or set a hotkey. Special maps, such as the Gauntlet, still open the game's own map.

## Look inside dungeons

<p><img src="docs/Dungeon.png" alt="Varrock Sewers with a yellow arrow showing where you are, and a tip in the corner saying Right-click to go out" width="765"></p>

Click an entrance to go in. **Right-click** to come back out.

## Find anything

<p><img src="docs/Banks.png" alt="The whole world map with every bank ringed and named, and the list of icons open on the left" width="765"></p>

Click **Highlight** and pick a kind to ring every one of them, or type a place into the search box. The list beside it has every official OSRS map.

## Fits your screen

<p><img src="docs/Fixed.png" alt="Quick Map in fixed mode, filling the game view above the chat" width="765"></p>

It works in fixed and resizable modes. In resizable, drag it by the dots at the top, pull its sides to resize it, or fill the whole screen with the arrows in the bottom right corner.

**Alt + right-click** the map to put it back in its usual spot, just like a RuneLite overlay.

## Settings

| Setting | What it does | Default |
| --- | --- | --- |
| **Map hotkey** | Opens and closes the map | Not set |
| **Use OSRS globe** | Left-clicking the globe opens Quick Map | On |
| **Open in fullscreen** | Covers the whole game when it opens | Off |
| **Default zoom** | How close the map opens, from 1 to 9 | 5 |
| **Large icons** | Shows the map's icons at twice the size | Off |
| **Filters** | Hides groups of icons you don't want to see | All shown |

## Feedback

Message `yayufi` on Discord or **Yayufi** in game.

<details>
<summary>Build and run locally</summary>

Use JDK 17 or 21. On Windows, run `Launch-Quick-Map.cmd` to open the development client or `Test-Quick-Map.cmd` to build and test without logging in. If files stay locked, close the development client and run `Stop-Gradle.cmd`.

On Linux or macOS, run these from the project folder:

```sh
./gradlew -PruneLiteVersion=1.13.10 clean build
./gradlew -PruneLiteVersion=1.13.10 run
```

</details>

## Credits and license

Quick Map builds on [Reimagined World Map](https://github.com/Maiz19/reimagined-world-map/tree/17ef7b27a812875a75614397d653dafba6990b11) by maiz and [World Map Plus](https://github.com/KingKj52/world-map-plus/tree/76908ed45f5e619fd5f1dd44f00c7f0c69404cb6) by KingKj52. The map is drawn from the game files that your client already has. Some names and places come from the [OSRS Wiki](https://oldschool.runescape.wiki/).

Its source code is licensed under the [BSD 2-Clause license](LICENSE).

> Created using intellectual property belonging to Jagex Limited under the terms of Jagex's Fan Content Policy. This content is not endorsed by or affiliated with Jagex.

<details>
<summary>License notices</summary>

- Reimagined World Map: [license](src/main/resources/META-INF/LICENSE-Reimagined-World-Map.txt).
- World Map Plus: [license](src/main/resources/META-INF/LICENSE-World-Map-Plus.txt), [credits and data sources](src/main/resources/META-INF/NOTICE-World-Map-Plus.txt). These describe the original plugin. Quick Map includes none of its map pictures.
- Game artwork belongs to Jagex Limited. See the [data notice](src/main/resources/com/quickmap/plus/DATA-LICENCE.txt).
- [Third-party notices](src/main/resources/META-INF/map-notices.md) cover RuneLite, [Shortest Path](src/main/resources/META-INF/LICENSE-shortest-path), Jagex and OSRS Wiki materials.
- The Gradle wrapper has its own [license](gradle/GRADLE-LICENSE.txt) and [notice](gradle/GRADLE-NOTICE.txt).

</details>
