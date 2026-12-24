package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.Trunk;

import java.sql.Connection;
import java.sql.SQLException;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;

/**
 * Opening the gift box or another page of it
 */
// [0059FAA0]
public class CashGiftPageRequest extends PacketRequest {

    private int page;

    @Override
    public boolean process(EndianReader reader) {
        page = Short.toUnsignedInt(reader.readShort());
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        try (Connection con = Trunk.getConnection()) {
            getUser().sendPacket(CashPacketCreator.getGiftPage(page, CashGift.getPage(con, getUser().getPlayer().getId(), page)));
        } catch (SQLException e) {
            getLogger().error("Failed to load gifts", e);
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Gift_Box, Error));
        }
    }
}
