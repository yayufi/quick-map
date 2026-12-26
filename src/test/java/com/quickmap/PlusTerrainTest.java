package com.quickmap;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.*;

public class PlusTerrainTest {
    private static BaseMap surface(LocalScene scene) {
        return scene.index.maps.surface();
    }

    @Test public void theMapIsDrawnFromTheGamesFilesAtEveryZoom() throws Exception {
        var scene = new TestGame().world().scene();
        scene.gather();
        assertTrue(scene.complete());
        SwingUtilities.invokeAndWait(() -> {
            var terrain = new PlusTerrain(scene, Runnable::run, () -> {});
            var view = new MapView(null, new QuickMapConfig() {});
            var canvas = new BufferedImage(768, 544, BufferedImage.TYPE_INT_RGB);
            var g = canvas.createGraphics();
            try {
                view.setMaps(scene.index.maps);
                view.setSize(768, 544);
                assertTrue(terrain.handles(surface(scene)));
                assertFalse(terrain.handles(new BaseMap(0, "Different", 0, 0, 1, 1, 0, 0, 0)));
                assertNull("Only the surface needs a picture of all of it", terrain.overview(23));
                for (int zoom : new int[]{-2, 0, 3}) {
                    view.centerX = 3232;
                    view.centerY = 3232;
                    view.zoom = view.targetZoom = zoom;
                    view.whole = false;
                    for (int i = 0; i < 12; i++) {
                        assertTrue(terrain.paint(g, view));
                        if (view.whole && view.drawnTiles > 0) break;
                    }
                    assertTrue(view.whole);
                    assertTrue(view.drawnTiles > 0);
                    // The middle of the view is the middle of Lumbridge's square.
                    assertEquals(TestGame.LIGHT, canvas.getRGB(384, 272));
                    assertEquals(zoom >= 0, view.showsLandmarks());
                    if (zoom < 0) {
                        view.hitLayers.add((p, v) -> { throw new AssertionError("Invisible icon hit"); });
                        assertNull(view.iconAt(new Point(145, 201)));
                    }
                }
                // Closing keeps the pictures for a quick return, then lets go of them.
                assertTrue(terrain.heldBytes() > 0);
                terrain.hide();
                assertTrue(terrain.unused.isRunning());
                assertTrue(terrain.heldBytes() > 0);
                assertTrue(terrain.paint(g, view));
                assertFalse("An open map keeps its pictures", terrain.unused.isRunning());
                terrain.hide();
                for (var release : terrain.unused.getActionListeners()) release.actionPerformed(null);
                assertEquals(0, terrain.heldBytes());
                view.whole = false;
                for (int i = 0; i < 12 && !view.whole; i++) assertTrue(terrain.paint(g, view));
                assertTrue(view.whole);
            } finally {
                g.dispose();
                terrain.close();
                view.stop();
            }
            assertFalse(terrain.handles(view.map));
            assertFalse(terrain.unused.isRunning());
            assertEquals(0, terrain.heldBytes());
        });
    }

    @Test public void theGamesSmallPictureIsThereUntilTheSquaresAreDrawn() throws Exception {
        var game = new TestGame().world();
        var plain = game.scene();
        var surface = plain.index.charts.byId(BaseMap.SURFACE);
        int columns = surface.lastSquareX() - surface.firstSquareX() + 1, rows = surface.lastSquareY() - surface.firstSquareY() + 1;
        var small = new BufferedImage(columns * 4, rows * 4, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < small.getWidth(); x++) for (int y = 0; y < small.getHeight(); y++) small.setRGB(x, y, 0x3366CC);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(small, "png", bytes);
        game.put(19, 2, Map.of(BaseMap.SURFACE, bytes.toByteArray()));
        var scene = game.scene();
        scene.gather();
        SwingUtilities.invokeAndWait(() -> {
            var work = new ArrayList<Runnable>();
            var terrain = new PlusTerrain(scene, work::add, () -> {});
            var whole = new WholeMap(surface, terrain, work::add, () -> {});
            int x = (50 - surface.firstSquareX()) * WholeMap.SIDE + 16, y = (surface.lastSquareY() - 50) * WholeMap.SIDE + 16;
            assertEquals(0xFF3366CC, whole.floor(0).getRGB(x, y));
            int above = whole.floor(1).getRGB(x, y);
            assertTrue("the ground below a floor is darker", (above & 255) < 0xCC && (above & 255) > 0);
            while (!work.isEmpty()) work.remove(0).run();
            assertNotEquals(0xFF3366CC, whole.floor(0).getRGB(x, y));
            terrain.close();
            whole.close();
        });
    }

    @Test public void theWholeMapSurvivesBeingPutAwayAndLearnsOfLateSquares() throws Exception {
        var game = new TestGame().world();
        game.land(50 << 8 | 50, null, null);
        var scene = game.scene();
        scene.gather();
        SwingUtilities.invokeAndWait(() -> {
            var terrain = new PlusTerrain(scene, Runnable::run, () -> {});
            var whole = new WholeMap(scene.index.charts.byId(BaseMap.SURFACE), terrain, Runnable::run, () -> {});
            int first = scene.index.charts.byId(BaseMap.SURFACE).firstSquareX();
            int last = scene.index.charts.byId(BaseMap.SURFACE).lastSquareY();
            int x = (50 - first) * WholeMap.SIDE + 16, y = (last - 50) * WholeMap.SIDE + 16;
            var image = whole.floor(0);
            assertEquals(TestGame.DARK, image.getRGB(x + WholeMap.SIDE, y));
            assertNotEquals(TestGame.LIGHT, image.getRGB(x, y));
            whole.release();
            var back = whole.floor(0);
            assertNotSame(image, back);
            for (int px = 0; px < image.getWidth(); px += 7) {
                for (int py = 0; py < image.getHeight(); py += 5) assertEquals(image.getRGB(px, py), back.getRGB(px, py));
            }
            game.land(50 << 8 | 50, TestGame.plain(true), new byte[]{0});
            scene.expect(List.of(50 << 8 | 50));
            whole.again(50, 50);
            assertNotNull(whole.floor(0));
            terrain.close();
            whole.close();
            assertNull(whole.floor(0));
        });
    }
}
