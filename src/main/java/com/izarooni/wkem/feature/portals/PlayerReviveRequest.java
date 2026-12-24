package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Sent when the death timer runs out or its window is closed [00457620], [005E88E0]
 */
public class PlayerReviveRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        reader.readShort(); // town of the current map; the server has the same data
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player != null && !MapTransfers.revive(player)) {
            getUser().sendPacket(MapPackets.getFailed(PacketOperations.Player_Revive));
        }
    }
}
