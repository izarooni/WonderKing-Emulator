package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.Trunk;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.UnknownPlayer;

/**
 * Checks the name of who will receive a gift
 */
// [0058E7E0]
public class CashGiftNameRequest extends PacketRequest {

    private String recipient;

    @Override
    public boolean process(EndianReader reader) {
        recipient = readName(reader);
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status;
        try (Connection con = Trunk.getConnection()) {
            status = Recipient.find(con, recipient) == null ? UnknownPlayer : Ok;
        } catch (SQLException e) {
            getLogger().error("Failed to find '{}'", recipient, e);
            status = Error;
        }
        getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Unk0x0114, status)); // [004CCFA0]
    }

    /**
     * 20 bytes, of which any after the first zero are garbage
     */
    static String readName(EndianReader reader) {
        String name = reader.readAsciiString(20);
        int end = name.indexOf('\0');
        return end < 0 ? name : name.substring(0, end);
    }

    static class Recipient {
        final int playerID;
        final byte gender;

        private Recipient(int playerID, byte gender) {
            this.playerID = playerID;
            this.gender = gender;
        }

        static Recipient find(Connection con, String name) throws SQLException {
            try (PreparedStatement ps = con.prepareStatement("select id, gender from players where username = ?")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? new Recipient(rs.getInt("id"), rs.getByte("gender")) : null;
                }
            }
        }
    }
}
