package com.izarooni.wkem.event;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.portals.MapPackets;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.life.Player;

/**
 * [00647820] portals, [006413C0] portals that need an item
 *
 * @author izarooni
 */
public class PlayerMapTransferRequest extends PacketRequest {

    private int mapID;

    @Override
    public boolean process(EndianReader reader) {
        mapID = reader.readShort() & 0xFFFF;
        return true;
    }

    @Override
    public void run() {
        User user = getUser();
        Player player = user.getPlayer();

        if (player == null) return;
        if (!MapTransfers.usePortal(player, mapID)) {
            user.sendPacket(MapPackets.getFailed(PacketOperations.Map_Transfer));
        }
    }
}
