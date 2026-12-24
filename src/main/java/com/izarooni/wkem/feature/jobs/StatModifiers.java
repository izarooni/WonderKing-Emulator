package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Lets other features change calculated stats, e.g. buffs and passive skills.
 * Runs at the end of every {@link Player#recalculate()}
 */
public class StatModifiers {

    private static final List<BiConsumer<Player, DynamicStats>> modifiers = new CopyOnWriteArrayList<>();

    private StatModifiers() {
    }

    public static void register(BiConsumer<Player, DynamicStats> modifier) {
        modifiers.add(modifier);
    }

    static void apply(Player player, DynamicStats stats) {
        for (BiConsumer<Player, DynamicStats> m : modifiers) m.accept(player, stats);
    }
}
