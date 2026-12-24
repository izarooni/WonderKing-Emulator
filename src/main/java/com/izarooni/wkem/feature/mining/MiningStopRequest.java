package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Sent without a body, also when the player moves, gets hit or runs out of pickaxes
 */
// [005B2D20] [005B3CE0]
public class MiningStopRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player != null) Mining.stop(player);
    }
}
