package com.quickmap;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.api.GameState;
import org.junit.Test;

import static org.junit.Assert.*;

public class RegionFilesTest {
    private final TestGame game = new TestGame();
    private final AtomicInteger finished = new AtomicInteger();
    private final RegionFiles files = new RegionFiles(game.client, () -> false, Runnable::run, finished::incrementAndGet);

    private void frames(int count) {
        for (int i = 0; i < count; i++) files.getAsBoolean();
    }

    @Test public void everyFileIsKeptSmallAndComesBackTheSame() {
        byte[] ground = TestGame.ground(new int[][]{{82, 51}, {3, 1, 83}, {}, {90}});
        byte[] scenery = {5, (byte) 0xa2, 0x47, 42, 3, 91, 0, 0};
        for (int id = 1; id <= 40; id++) game.land(id, ground, scenery);
        var ids = new ArrayList<Integer>();
        for (int id = 0; id <= 41; id++) ids.add(id);
        assertTrue(files.all(ids));
        assertFalse("One client task reads for everyone", files.first(List.of(3)) || files.also(List.of(4)));
        frames(200);
        assertTrue(files.complete());
        assertEquals(1, finished.get());
        assertTrue("0 and 41 are gaps", files.missing(0) && files.missing(41) && files.get(41) == null);
        assertTrue(files.heldBytes() + " bytes", files.heldBytes() < 40 * 2000);
        var known = files.get(17);
        assertArrayEquals(scenery, known.scenery);
        assertTrue(known.ground.length < ground.length);
        var before = LocalTerrain.decode(ground);
        var after = LocalTerrain.decode(known.ground);
        for (int plane = 0; plane < 4; plane++) {
            for (int x = 0; x < 64; x++) assertEquals(before.settings(x, 63 - x, plane), after.settings(x, 63 - x, plane));
        }
    }

    @Test public void whatIsInViewComesFirst() {
        for (int id = 1; id <= 30; id++) game.land(id, TestGame.plain(true), new byte[]{0});
        var ids = new ArrayList<Integer>();
        for (int id = 1; id <= 30; id++) ids.add(id);
        files.all(ids);
        files.first(List.of(20, 9));
        files.also(List.of(25, 26));
        frames(100);
        assertEquals(List.of(25, 26, 20, 9, 1, 2), game.read.subList(0, 6));
        assertEquals("Nothing is read twice", 30, game.read.size());
    }

    @Test public void nothingIsReadBeforeTheGameIsReady() {
        game.land(1, TestGame.plain(true), new byte[]{0});
        game.state = GameState.STARTING;
        files.all(List.of(1));
        assertFalse(files.getAsBoolean());
        assertFalse(files.has(1));
        game.state = GameState.LOGIN_SCREEN;
        frames(5);
        assertTrue(files.complete() && files.has(1));
    }

    @Test public void aFileThatTheGameStillDownloadsHoldsNothingUp() throws Exception {
        game.land(1, null, null);
        game.land(2, TestGame.plain(true), new byte[]{0});
        files.all(List.of(1, 2));
        frames(5);
        assertTrue(files.complete() && files.has(2));
        assertFalse(files.has(1) || files.missing(1));
        long start = System.nanoTime();
        files.await(List.of(1), 5000);
        assertTrue("Known to be late", System.nanoTime() - start < 1_000_000_000L);
        game.land(1, TestGame.plain(true), new byte[]{0});
        boolean done = false;
        for (int i = 0; i < 300 && !done; i++) {
            done = files.getAsBoolean();
            Thread.sleep(10);
        }
        assertTrue(done && files.has(1));
        assertEquals("Told once for all that was there, and once for the late one", 2, finished.get());
    }

    @Test public void manyLateFilesAreToldOfTogether() throws Exception {
        for (int id = 1; id <= 60; id++) game.land(id, null, null);
        var ids = new ArrayList<Integer>();
        for (int id = 1; id <= 60; id++) ids.add(id);
        files.all(ids);
        frames(20);
        assertEquals(1, finished.get());
        // They come one by one, except the last, which never does.
        boolean done = false;
        for (int i = 1; i < 60; i++) {
            game.land(i, TestGame.plain(true), new byte[]{0});
            files.getAsBoolean();
            Thread.sleep(25);
        }
        long end = System.nanoTime() + 2_600_000_000L;
        while (System.nanoTime() < end) {
            done |= files.getAsBoolean();
            Thread.sleep(10);
        }
        assertFalse("One is still late", done);
        for (int id = 1; id < 60; id++) assertTrue(files.has(id));
        assertTrue(finished.get() + " times", finished.get() >= 2 && finished.get() <= 6);
    }

    @Test public void landInANewFormatIsStillKept() {
        game.land(1, new byte[]{9, 9, 9}, new byte[]{1, (byte) 0xc0, 1, 0, 0, 0});
        files.all(List.of(1));
        frames(5);
        assertArrayEquals(new byte[]{9, 9, 9}, files.get(1).ground);
    }
}
