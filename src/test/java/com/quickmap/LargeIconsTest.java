package com.quickmap;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LargeIconsTest {
    private static double drawn(boolean large, double zoom) {
        var view = new MapView(null, new QuickMapConfig() {
            @Override
            public boolean largeIcons() {
                return large;
            }
        });
        return IconLayer.drawnSize(zoom, view.iconPixels());
    }

    @Test
    public void largeIconsAreTwiceTheSizeAtEveryUsualZoom() {
        for (double zoom = -3; zoom <= 4; zoom++) {
            assertEquals("zoom " + zoom, 2 * drawn(false, zoom), drawn(true, zoom), 0);
        }
        assertEquals(15, drawn(false, 2), 0);
    }
}
