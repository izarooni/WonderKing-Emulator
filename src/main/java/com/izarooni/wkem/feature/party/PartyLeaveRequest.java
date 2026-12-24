package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * 2 bytes [0050BE20] [004E1DD0]
 */
public class PartyLeaveRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        // 0 - player id. The menu of another member sends the id of that member for the same button; expelling needs a
        // vote, so it can only mean the sender
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (Parties.get(player) != null) Parties.leave(player, false);
        else Parties.send(player, PartyPackets.getMemberLeft(player.getId(), player.getId())); // the client thinks it has one
    }
}
