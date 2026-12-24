package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * 26 bytes. This client only sends it to accept an invitation; closing the dialog tells nobody [0050B0F0]
 */
public class PartyAnswerRequest extends PacketRequest {

    private int result, inviterID;

    @Override
    public boolean process(EndianReader reader) {
        reader.readByte(); // 0 - always 1
        result = reader.readByte(); // 1 - always 0
        inviterID = reader.readShort() & 0xFFFF; // 2
        // 4 - name of the inviter, 24 - the options of the invitation
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player inviter = Features.getOnlinePlayer(inviterID);
        if (inviter != null) Parties.answer(getUser().getPlayer(), inviter, false, result == PartyPackets.Joined);
    }
}
