package com.quickmap;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;

/**
 * Keeps one thing that a game or RuneLite update broke from taking the rest of the map with it. Most of these run many
 * times a second, so each problem is logged once.
 */
@Slf4j
final class Safely {
    private static final Set<String> KNOWN = ConcurrentHashMap.newKeySet();

    private Safely() {}

    static void run(String what, Runnable task) {
        get(what, () -> {
            task.run();
            return null;
        }, null);
    }

    static <T> T get(String what, Supplier<T> read, T otherwise) {
        try {
            return read.get();
        } catch (RuntimeException | LinkageError failure) {
            if (KNOWN.add(what)) log.warn("Quick Map goes on without: {}", what, failure);
            return otherwise;
        }
    }

    /** 0, the game's own default, for a varbit that no longer exists. Client thread. */
    static int varbit(Client client, int id) {
        try {
            return client.getVarbitValue(id);
        } catch (RuntimeException gone) {
            return 0;
        }
    }

    static int varp(Client client, int id) {
        try {
            return client.getVarpValue(id);
        } catch (RuntimeException gone) {
            return 0;
        }
    }
}
