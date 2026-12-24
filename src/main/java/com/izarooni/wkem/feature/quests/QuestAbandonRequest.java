package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Also sent by the client when time runs out or the hit limit is reached
 */
public class QuestAbandonRequest extends PacketRequest {

    private int questID;

    // [004E2D40]
    @Override
    public boolean process(EndianReader reader) {
        questID = reader.readShort() & 0xFFFF;
        return true;
    }

    @Override
    public void run() {
        QuestProgress.abandon(getUser().getPlayer(), questID);
    }
}
