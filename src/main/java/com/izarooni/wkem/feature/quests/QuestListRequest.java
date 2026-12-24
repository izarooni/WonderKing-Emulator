package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Sent by the client when it enters the game and after quests change
 */
public class QuestListRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        return true;
    }

    @Override
    public void run() {
        QuestProgress.sendList(getUser().getPlayer());
    }
}
