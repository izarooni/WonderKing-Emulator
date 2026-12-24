package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Asks another player to trade or answers them
 */
// [00604A50] [00632100] [004E1BA0] [00523950]
public class TradeRequest extends PacketRequest {

    private byte type, answer;
    private int requesterID, targetID;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 5) return false;
        type = reader.readByte(); // 0 - 0: request, 1: answer
        if (type == 1) {
            if (reader.available() < 5) return false;
            answer = reader.readByte(); // 1 - 0: accepted, 1: refused
        }
        requesterID = reader.readShort() & 0xFFFF; // 1, or 2 in an answer
        targetID = reader.readShort() & 0xFFFF; // 3, or 4 in an answer
        return type == 0 || type == 1;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null || player.getId() != (type == 0 ? requesterID : targetID)) return;
        if (type == 0) Trades.request(player, targetID);
        else Trades.answer(player, requesterID, answer == 0);
    }
}
