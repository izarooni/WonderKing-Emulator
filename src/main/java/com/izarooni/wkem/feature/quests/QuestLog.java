package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.feature.quests.QuestDefinition.Stack;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * Active and completed quests of one player. Its lock is never held while calling anything else.
 */
class QuestLog {

    // [00565E60] the client has room for 10
    static final int MaxActive = 10;

    static class Entry {
        final int questID;
        /**
         * in the order of {@link QuestDefinition#kills}
         */
        private final int[] kills;
        private final Map<Integer, Integer> missionKills = new HashMap<>();
        private boolean missionCleared;
        // milliseconds in game before 'since'
        private long elapsed;
        private long since = System.nanoTime();

        Entry(int questID, int[] kills) {
            this.questID = questID;
            this.kills = Arrays.copyOf(kills, 8);
        }

        private long elapsed() {
            return elapsed + (System.nanoTime() - since) / 1000000;
        }
    }

    /**
     * Copy of an active quest
     */
    static class State {
        final int questID;
        final int[] kills;
        final boolean missionCleared;
        final long elapsed;

        State(Entry e) {
            questID = e.questID;
            kills = e.kills.clone();
            missionCleared = e.missionCleared;
            elapsed = e.elapsed();
        }
    }

    private final Map<Integer, Entry> active = new LinkedHashMap<>();
    private final Set<Integer> completed = new TreeSet<>();

    synchronized boolean isCompleted(int questID) {
        return completed.contains(questID);
    }

    synchronized int[] getCompleted() {
        return completed.stream().mapToInt(i -> i).toArray();
    }

    synchronized List<State> getActive() {
        List<State> states = new ArrayList<>(active.size());
        for (Entry e : active.values()) states.add(new State(e));
        return states;
    }

    /**
     * @return null if the quest isn't active
     */
    synchronized State get(int questID) {
        Entry e = active.get(questID);
        return e == null ? null : new State(e);
    }

    synchronized boolean start(int questID) {
        if (active.size() >= MaxActive || active.containsKey(questID) || completed.contains(questID)) return false;
        active.put(questID, new Entry(questID, new int[8]));
        return true;
    }

    synchronized boolean abandon(int questID) {
        return active.remove(questID) != null;
    }

    synchronized boolean complete(int questID) {
        return active.remove(questID) != null && completed.add(questID);
    }

    synchronized void reset(int questID) {
        active.remove(questID);
        completed.remove(questID);
    }

    /**
     * @return the new count, or 0 if nothing changed
     */
    synchronized int addKill(QuestDefinition q, int npcID) {
        Entry e = active.get(q.id);
        if (e == null) return 0;
        for (int i = 0; i < q.kills.length; i++) {
            if (q.kills[i].id == npcID && e.kills[i] < q.kills[i].count) return ++e.kills[i];
        }
        return 0;
    }

    /**
     * @return true if this kill was the last one needed to clear the mission
     */
    synchronized boolean addMissionKill(QuestDefinition q, Stack[] required, int npcID) {
        Entry e = active.get(q.id);
        if (e == null || e.missionCleared) return false;
        e.missionKills.merge(npcID, 1, Integer::sum);
        for (Stack kill : required) {
            if (e.missionKills.getOrDefault(kill.id, 0) < kill.count) return false;
        }
        return e.missionCleared = true;
    }

    synchronized boolean clearMission(int questID) {
        Entry e = active.get(questID);
        if (e == null || e.missionCleared) return false;
        return e.missionCleared = true;
    }

    /**
     * The client counts the time from when it's told the state of the quests
     */
    synchronized void resumeTime() {
        for (Entry e : active.values()) e.since = System.nanoTime();
    }

    synchronized void load(Connection con, int playerID) throws SQLException {
        active.clear();
        completed.clear();
        try (PreparedStatement ps = con.prepareStatement("select * from quest_progress where player_id = ? order by quest_id")) {
            ps.setInt(1, playerID);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int questID = rs.getInt("quest_id");
                    if (rs.getBoolean("completed")) {
                        completed.add(questID);
                        continue;
                    }
                    String kills = rs.getString("kills");
                    Entry e = new Entry(questID, Arrays.stream(kills.split(",")).mapToInt(Integer::parseInt).toArray());
                    e.missionCleared = rs.getBoolean("mission_cleared");
                    e.elapsed = rs.getLong("elapsed");
                    active.put(questID, e);
                }
            }
        }
    }

    synchronized void save(Connection con, int playerID) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("delete from quest_progress where player_id = ?")) {
            ps.setInt(1, playerID);
            ps.executeUpdate();
        }
        if (active.isEmpty() && completed.isEmpty()) return;
        try (PreparedStatement ps = con.prepareStatement("insert into quest_progress " +
                "(player_id, quest_id, completed, kills, mission_cleared, elapsed) values (?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, playerID);
            for (int questID : completed) {
                ps.setInt(2, questID);
                ps.setBoolean(3, true);
                ps.setString(4, "");
                ps.setBoolean(5, false);
                ps.setLong(6, 0);
                ps.addBatch();
            }
            for (Entry e : active.values()) {
                StringJoiner kills = new StringJoiner(",");
                for (int count : e.kills) kills.add(Integer.toString(count));
                ps.setInt(2, e.questID);
                ps.setBoolean(3, false);
                ps.setString(4, kills.toString());
                ps.setBoolean(5, e.missionCleared);
                ps.setLong(6, e.elapsed());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
