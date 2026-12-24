package com.izarooni.wkem.feature;

import com.izarooni.wkem.life.Player;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * A self-contained part of the game. Features are listed in {@link Features}; what they need from each other is connected
 * in {@link FeatureLinks}.
 */
public interface Feature {

    /**
     * Load data files and assign packet handlers. Called once before any socket is bound.
     */
    void init() throws Exception;

    /**
     * @return classpath resources of idempotent SQL scripts, e.g. "db/quests.sql"
     */
    default String[] migrations() {
        return new String[0];
    }

    default void load(Connection con, Player player) throws SQLException {
    }

    /**
     * Runs inside the transaction of {@link Player#save(Connection)}; do not commit or roll back
     */
    default void save(Connection con, Player player) throws SQLException {
    }

    /**
     * Called after the player is added to their first map
     */
    default void onGameEnter(Player player) {
    }

    /**
     * Called once when the player quits or the connection ends, before the player is saved for the last time. The user
     * is locked by the calling thread, so never wait for the lock of another user here.
     */
    default void onGameLeave(Player player) {
    }
}
