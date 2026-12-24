package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.life.Player;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The client only lets an npc be hit again after a few frames [0044ACB0] but a skill can hit many npcs at once
 */
class HitLimiter {

    static final int MaxPerSecond = 100;

    private static class Window {
        long start;
        int count;
    }

    private static final Map<Player, Window> windows = Collections.synchronizedMap(new WeakHashMap<>());

    private HitLimiter() {
    }

    static boolean allow(Player player) {
        Window w = windows.computeIfAbsent(player, p -> new Window());
        long now = System.currentTimeMillis();
        synchronized (w) {
            if (now - w.start >= 1000) {
                w.start = now;
                w.count = 0;
            }
            return ++w.count <= MaxPerSecond;
        }
    }
}
