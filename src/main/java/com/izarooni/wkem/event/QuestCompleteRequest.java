package com.izarooni.wkem.event;

import com.izarooni.wkem.feature.quests.QuestProgress;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * @author izarooni
 */
public class QuestCompleteRequest extends PacketRequest {

    private int npcID, questID;
    private int choice;
    private int objectID;

    /**
     * @param status 0 - error message, 3 - completed
     */
    // [004D8220]
    public static EndianWriter getQuestComplete(short npcID, short questID, byte status) {
        return GamePacketCreator.getQuestStatus(PacketOperations.Quest_Complete, npcID, questID, status);
    }

    // [004E1CC0]
    @Override
    public boolean process(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF;
        questID = reader.readShort() & 0xFFFF;
        choice = reader.readByte() & 0xFF; // 100 from the quest window, 255 if nothing is selected
        objectID = reader.readShort() & 0xFFFF;
        return true;
    }

    @Override
    public void run() {
        QuestProgress.complete(getUser().getPlayer(), npcID, questID, objectID, choice);
    }
}
