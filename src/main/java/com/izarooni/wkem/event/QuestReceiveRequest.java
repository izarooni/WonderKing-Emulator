package com.izarooni.wkem.event;

import com.izarooni.wkem.feature.quests.QuestProgress;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * @author izarooni
 */
public class QuestReceiveRequest extends PacketRequest {

    private int npcID, questID;
    private int objectID;

    /**
     * @param status 0 - error message, 1 - accepted, 100 - refused without message
     * @param slot   where the client puts one of the item, in the inventory of StorageType.Item
     * @param itemID 0 for none
     */
    // [004D8070]
    public static EndianWriter getQuestReceive(short npcID, short questID, byte status, int slot, int itemID) {
        EndianWriter w = GamePacketCreator.getQuestStatus(PacketOperations.Quest_Receive, npcID, questID, status);
        w.write(slot); // 5
        w.writeShort(itemID); // 6
        return w;
    }

    // [004E1C60]
    @Override
    public boolean process(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF;
        questID = reader.readShort() & 0xFFFF;
        objectID = reader.readShort() & 0xFFFF;
        return true;
    }

    @Override
    public void run() {
        QuestProgress.accept(getUser().getPlayer(), npcID, questID, objectID);
    }
}
