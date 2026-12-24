package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

// [005B3C00]
public class MiningStartRequest extends PacketRequest {

    private int playerID;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 6) return false;
        playerID = reader.readShort() & 0xFFFF; // 0
        reader.readInt(); // 2 - movement flags with the kind of pickaxe, which the server finds out itself
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player != null && player.getId() == playerID) Mining.start(player, System.currentTimeMillis());
    }
}
