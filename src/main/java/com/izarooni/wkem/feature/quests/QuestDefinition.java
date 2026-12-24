package com.izarooni.wkem.feature.quests;

import java.util.HashSet;
import java.util.Set;

/**
 * A quest as defined by the client data, see {@link QuestFactory}
 */
public class QuestDefinition {

    public static class Stack {
        public final int id, count;

        Stack(int id, int count) {
            this.id = id;
            this.count = count;
        }

        @Override
        public String toString() {
            return id + "x" + count;
        }
    }

    public int id;
    public String title;

    // requirements
    public int minLevel;
    /**
     * 0 for any
     */
    public int job;
    public int[] prerequisites;
    /**
     * must be held, but isn't taken
     */
    public int requiredItem;

    // start and end
    public int startMap, startNpc;
    /**
     * Given when the quest is accepted, taken when it's completed
     */
    public int deliverItem;
    /**
     * Where the client has dialogue to finish or to ask about the quest, see {@link #place(int, int)}
     */
    public final Set<Integer> completeAt = new HashSet<>(), progressAt = new HashSet<>();
    /**
     * Can be completed in the quest window, without any npc
     */
    public boolean remote;

    // objectives
    public Stack[] items, kills;
    /**
     * Map of a mission which has to be cleared, or 0
     */
    public int mission;
    /**
     * Shown and counted by the client, which abandons the quest when it's reached
     */
    public int hitLimit;
    /**
     * Seconds, or 0
     */
    public int time;
    /**
     * The time has to pass before the quest can be completed, instead of being a limit
     */
    public boolean waits;

    // rewards
    public int zed, exp, skillPoints;
    /**
     * 1 or 2 if the quest leads to a job advancement
     */
    public int advancement;
    public Stack[] rewards, choices;

    public static int place(int mapID, int npcID) {
        return mapID << 16 | npcID;
    }

    @Override
    public String toString() {
        return String.format("Quest{id=%d, title='%s'}", id, title);
    }
}
