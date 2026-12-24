package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Entering and leaving the Item Mall
 */
// [0059D6F0] [0059AD00]
public class CashShopTransferRequest extends PacketRequest {

    private short mapID;

    @Override
    public boolean process(EndianReader reader) {
        mapID = reader.readShort();
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (mapID == CashShop.MAP_ID) {
            CashShop.enter(player);
        } else if (CashShop.isInside(player)) {
            // the client names the map it came from, but the server remembers that
            CashShop.leave(player);
        } else {
            getLogger().info("'{}' asked for unsupported map {}", player.getUsername(), mapID);
            getUser().sendPacket(CashPacketCreator.getMapTransferDenied());
        }
    }
}
