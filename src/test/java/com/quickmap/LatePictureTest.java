package com.quickmap;

import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.SpritePixels;
import net.runelite.api.worldmap.MapElementConfig;
import net.runelite.client.callback.ClientThread;
import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** The game can know an icon before it has its picture. */
public class LatePictureTest {
    private final Client client = mock(Client.class);
    private final Map<Integer, AtomicInteger> asked = new HashMap<>();
    private volatile GameState state = GameState.LOGIN_SCREEN;

    public LatePictureTest() {
        GameIcons.clear();
        var picture = mock(SpritePixels.class);
        when(picture.toBufferedImage()).thenReturn(new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB));
        when(client.getGameState()).thenAnswer(call -> state);
        when(client.getMapElementConfig(anyInt())).thenAnswer(call -> {
            int id = call.getArgument(0);
            var config = mock(MapElementConfig.class);
            // 5 comes the second time, and 6 never does.
            when(config.getMapIcon(false)).thenAnswer(again -> {
                int times = asked.computeIfAbsent(id, key -> new AtomicInteger()).incrementAndGet();
                return id == 6 || id == 5 && times == 1 ? null : picture;
            });
            return config;
        });
    }

    @After public void clear() {
        GameIcons.clear();
    }

    @Test public void aMissingPictureHoldsNoOtherUp() {
        var ids = new LinkedHashSet<>(List.of(5, 6, 7));
        var late = new ArrayList<Integer>();
        assertTrue(GameIcons.loadElements(client, ids, late));
        assertEquals(List.of(5, 6), late);
        assertNotNull(GameIcons.element(7));
        assertNull(GameIcons.element(5));
    }

    @Test public void aLatePictureIsAskedForAgainAndAMissingOneNotForever() throws Exception {
        var service = new AtlasService();
        service.client = client;
        service.clientThread = mock(ClientThread.class);
        doAnswer(call -> {
            BooleanSupplier task = call.getArgument(0);
            for (int i = 0; i < 100 && !task.getAsBoolean(); i++) { }
            return null;
        }).when(service.clientThread).invokeLater(any(BooleanSupplier.class));
        int life = service.life.get();
        service.loadPictures(life, new LinkedHashSet<>(List.of(5, 6, 7)), 0);
        assertNull(GameIcons.element(5));
        for (int i = 0; i < 300 && GameIcons.element(5) == null; i++) Thread.sleep(10);
        assertNotNull(GameIcons.element(5));
        assertEquals(2, asked.get(5).get());
        assertEquals("Only what is missing", 1, asked.get(7).get());

        state = GameState.LOGGED_IN;
        service.loadPictures(life, new LinkedHashSet<>(List.of(6)), AtlasService.PICTURE_TRIES);
        // What was still waiting ends with the service.
        service.life.incrementAndGet();
        int times = asked.get(6).get();
        Thread.sleep(2300);
        assertEquals(times, asked.get(6).get());
    }
}
