package com.quickmap;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.*;

public class LocalSceneTest {
    private static final int LUMBRIDGE = 50 << 8 | 50;

    private static TileCache.Key square(int map, int x, int y) {
        return new TileCache.Key(map, 2, 0, x, y);
    }

    /** One of the game's own small pictures of the surface, all in one colour. */
    private static byte[] small(LocalScene scene, int rgb) throws Exception {
        var map = scene.index.charts.byId(BaseMap.SURFACE);
        var image = new BufferedImage((map.lastSquareX() - map.firstSquareX() + 1) * 16,
            (map.lastSquareY() - map.firstSquareY() + 1) * 16, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < image.getWidth(); x++) for (int y = 0; y < image.getHeight(); y++) image.setRGB(x, y, rgb);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test public void aMapOnAnUpperFloorShowsThatFloorAsItIsStored() throws Exception {
        var game = new TestGame();
        var scene = game.scene();
        // Any square whose ground is the game's first floor up.
        int raised = scene.index.squares().stream().filter(square -> {
            var move = scene.index.displayMove(square >>> 16, (square >> 8 & 255) * 64, (square & 255) * 64);
            return move != null && move.plane == 1 && move.width == 64;
        }).findFirst().orElseThrow(AssertionError::new);
        int[] from = scene.index.source(raised >>> 16, (raised >> 8 & 255) * 64, (raised & 255) * 64, 0);
        // The first floor up is a bridge that belongs to the floor below, and has another above it.
        game.land(from[0] >> 6 << 8 | from[1] >> 6,
            TestGame.ground(new int[][]{{82}, {2, 1, 49 + 2 + 8, 83}, {57, 82}, {}}), new byte[]{0});
        scene.gather();
        var image = scene.render(square(raised >>> 16, raised >> 8 & 255, raised & 255)).image;
        assertEquals(TestGame.PATH, image.getRGB(130, 130));
    }

    @Test public void unreadableOrLateLandShowsTheGamesOwnSmallMap() throws Exception {
        var game = new TestGame().world();
        game.put(19, 2, Map.of(0, small(game.scene(), 0x123456)));
        game.land(LUMBRIDGE, new byte[]{9, 9, 9}, new byte[]{0});
        game.land(LUMBRIDGE + 3, null, null);
        var scene = game.scene();
        scene.gather();
        var changed = scene.render(square(0, 50, 50));
        assertTrue(changed.complete);
        assertEquals(0xff123456, changed.image.getRGB(128, 128));
        var late = scene.render(square(0, 50, 53));
        assertFalse(late.complete);
        assertEquals(0xff123456, late.image.getRGB(128, 128));
        assertEquals("Its neighbours are as ever", TestGame.DARK, scene.render(square(0, 51, 50)).image.getRGB(128, 128));

        // A small map of another size is not trusted, and neither is one that cannot be read.
        var other = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), "png", other);
        for (byte[] picture : new byte[][]{other.toByteArray(), {1, 2, 3}}) {
            game.put(19, 2, Map.of(0, picture));
            scene = game.scene();
            scene.gather();
            assertNull(scene.render(square(0, 50, 50)).image);
        }
    }
}
