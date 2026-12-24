package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.feature.quests.QuestLog.State;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

class QuestPacketCreator {

    // status in Quest_List and Quest_State
    static final int InProgress = 1, Completable = 2, Complete = 3;

    private QuestPacketCreator() {
    }

    /**
     * Replaces everything the client knows about quests [00435910]
     */
    static EndianWriter getQuestState(int[] completed, List<State> active, boolean[] completable) {
        // 2 + 9 * count bytes
        EndianWriter w = new EndianWriter(4 + 9 * (completed.length + active.size()));
        w.writeShort(PacketOperations.Unk0x0053.Id); // 83
        w.writeShort(completed.length + active.size());
        for (int i = 0; i < active.size(); i++) {
            State s = active.get(i);
            w.write(completable[i] ? Completable : InProgress); // 0
            w.writeShort(s.questID); // 1
            w.writeShort(0); // 3 - hits taken, only the client counts them
            w.writeInt((int) Math.min(Integer.MAX_VALUE, s.elapsed / 1000)); // 5 - seconds
        }
        for (int questID : completed) {
            w.write(Complete);
            w.writeShort(questID);
            w.writeShort(0);
            w.writeInt(0);
        }
        return w;
    }

    /**
     * Progress of the active quests, at most 10 [00565E60]
     */
    static EndianWriter getQuestList(List<State> active, boolean[] completable, int[][] items) {
        // 1 + 24 * count bytes
        EndianWriter w = new EndianWriter(3 + 24 * active.size());
        w.writeShort(PacketOperations.QuestList.Id);
        w.write(active.size());
        for (int i = 0; i < active.size(); i++) {
            State s = active.get(i);
            w.writeShort(s.questID); // 0
            w.write(completable[i] ? Completable : InProgress); // 2
            w.skip(3); // 3 - unknown
            for (int n = 0; n < 8; n++) w.write(n < items[i].length ? Math.min(255, items[i][n]) : 0); // 6 - items held
            for (int n = 0; n < 8; n++) w.write(s.kills[n]); // 14
            w.skip(2); // 22 - not used by the client
        }
        return w;
    }

    /**
     * Decides which icon npcs have above their head, at most 10 quests [00435A90] [00437F60]
     */
    static EndianWriter getQuestMarks(List<State> active, boolean[] killsDone) {
        // 1 + 4 * count bytes
        EndianWriter w = new EndianWriter(3 + 4 * active.size());
        w.writeShort(PacketOperations.Quest_Data.Id);
        w.write(active.size());
        for (int i = 0; i < active.size(); i++) {
            w.writeShort(active.get(i).questID); // 0
            w.write(killsDone[i] ? 1 : 0); // 2
            w.write(active.get(i).missionCleared ? 1 : 0); // 3
        }
        return w;
    }

    // [00565990]
    static EndianWriter getQuestKill(int questID, int npcID, int count) {
        // 5 bytes
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Unk0x009D.Id); // 157
        w.writeShort(questID); // 0
        w.writeShort(npcID); // 2
        w.write(count); // 4
        return w;
    }

    // [004C4BA0]
    static EndianWriter getQuestAbandon(int questID, boolean success) {
        // 3 bytes
        EndianWriter w = new EndianWriter(5);
        w.writeShort(PacketOperations.Unk0x0058.Id); // 88
        w.write(success ? 0 : 1); // 0
        w.writeShort(questID); // 1
        return w;
    }
}
