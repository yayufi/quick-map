package com.quickmap;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import javax.swing.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Headless checks for the actual map painters without relying on pixel snapshots of a particular OS. */
public class GameSkinTest {
    private static BufferedImage render(JComponent control) {
        var image = new BufferedImage(control.getWidth(), control.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            control.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static int[] pixels(BufferedImage image, int x, int width) {
        return image.getRGB(x, 0, width, image.getHeight(), null, 0, width);
    }

    @Test
    public void floorButtonHasDistinctStatesAndHonorsDisabledInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var button = new MapBar.Tile(1, "FLOOR_UP");
            button.setSize(30, 26);
            int[] clicks = {0};
            button.addActionListener(e -> clicks[0]++);
            int[] normal = pixels(render(button), 0, 30);
            button.getModel().setRollover(true);
            int[] hover = pixels(render(button), 0, 30);
            button.getModel().setArmed(true);
            button.getModel().setPressed(true);
            int[] pressed = pixels(render(button), 0, 30);
            assertFalse(Arrays.equals(normal, hover));
            assertFalse(Arrays.equals(hover, pressed));
            button.getModel().setPressed(false);
            button.getModel().setArmed(false);
            button.getModel().setRollover(false);
            assertArrayEquals(normal, pixels(render(button), 0, 30));
            assertEquals(1, clicks[0]);
            button.setEnabled(false);
            assertFalse(Arrays.equals(normal, pixels(render(button), 0, 30)));
            button.doClick(0);
            assertEquals(1, clicks[0]);
        });
    }

    @Test
    public void frameLeavesEveryTerrainPixelUntouched() {
        int side = BigWindow.EDGE, top = BigWindow.TOP, bottom = BigWindow.BOTTOM;
        for (Dimension size : new Dimension[]{new Dimension(840, 340), new Dimension(340, 540)}) {
            int w = size.width, h = size.height;
            var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                GameSkin.frame(g, w, h, side, top, bottom);
            } finally {
                g.dispose();
            }
            assertTrue(Arrays.stream(image.getRGB(0, 0, w, top, null, 0, w)).allMatch(p -> p >>> 24 == 255));
            int[] terrain = image.getRGB(side, top, w - 2 * side, h - top - bottom, null, 0, w - 2 * side);
            assertTrue(Arrays.stream(terrain).allMatch(p -> p == 0));
        }
    }

    @Test
    public void openTileLooksPickedAndTwoHalvesJoin() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var left = new MapBar.Tile(-1, "MINUS");
            var right = new MapBar.Tile(1, "PLUS");
            left.setSize(30, 28);
            right.setSize(30, 28);
            int[] normal = pixels(render(left), 0, 30);
            left.setSelected(true);
            assertFalse(Arrays.equals(normal, pixels(render(left), 0, 30)));
            // Only the outer corners are cut.
            assertEquals(0, render(left).getRGB(0, 0) >>> 24);
            assertEquals(255, render(left).getRGB(29, 0) >>> 24);
            assertEquals(255, render(right).getRGB(0, 0) >>> 24);
            assertEquals(0, render(right).getRGB(29, 0) >>> 24);
        });
    }
}
