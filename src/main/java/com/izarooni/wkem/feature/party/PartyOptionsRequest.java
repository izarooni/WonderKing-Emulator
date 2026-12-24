package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * 2 bytes [004EE050]
 */
public class PartyOptionsRequest extends PacketRequest {

    private int lootMode, payment;

    @Override
    public boolean process(EndianReader reader) {
        lootMode = reader.readByte(); // 0
        payment = reader.readByte() == 0 ? Party.PayZed : Party.PayExp; // 1
        return getUser().getPlayer() != null && PartyInviteRequest.isOption(lootMode);
    }

    @Override
    public void run() {
        Parties.setOptions(getUser().getPlayer(), lootMode, payment);
    }
}
