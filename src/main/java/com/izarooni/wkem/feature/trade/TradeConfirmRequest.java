package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Confirms or cancels a trade
 */
// [00520CD0] [00524630]; [0051A0D0] cancels when the npc shop is closed
public class TradeConfirmRequest extends PacketRequest {

    private boolean confirmed;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 1) return false;
        confirmed = reader.readByte() == 0; // 0
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        if (confirmed) Trades.confirm(player);
        else Trades.close(player);
    }
}
