package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * 25 bytes [0050B0F0]
 */
public class PartyInviteRequest extends PacketRequest {

    private int targetID, lootMode, payment;
    private String username;

    @Override
    public boolean process(EndianReader reader) {
        reader.readByte(); // 0 - always 0
        targetID = reader.readShort() & 0xFFFF; // 1
        username = readName(reader); // 3
        lootMode = reader.readByte(); // 23 - only matters for a new party
        payment = reader.readByte(); // 24
        return getUser().getPlayer() != null && isOption(lootMode) && isOption(payment);
    }

    @Override
    public void run() {
        Parties.invite(getUser().getPlayer(), Features.getOnlinePlayer(targetID), username, false, lootMode, payment);
    }

    static boolean isOption(int value) {
        return value == 0 || value == 1;
    }

    /**
     * @return a string of 20 bytes, up to the first 0
     */
    static String readName(EndianReader reader) {
        String s = reader.readAsciiString(20);
        int end = s.indexOf('\0');
        return end < 0 ? s : s.substring(0, end);
    }
}
