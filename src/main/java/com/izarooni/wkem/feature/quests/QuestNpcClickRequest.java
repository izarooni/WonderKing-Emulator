package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Right click on an npc that gives something for a quest. Loa in the tutorial is the only one
 */
public class QuestNpcClickRequest extends PacketRequest {

    private int npcID;

    // [00490000]
    @Override
    public boolean process(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF;
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        QuestProgress.onNpcClicked(getUser().getPlayer(), npcID);
    }
}
