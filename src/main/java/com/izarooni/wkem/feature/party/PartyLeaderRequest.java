package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * The leader wants to appoint another member
 */
public class PartyLeaderRequest extends PacketRequest {

    private int playerID;

    // [004E2160] [0050BE20]
    @Override
    public boolean process(EndianReader reader) {
        playerID = reader.readShort() & 0xFFFF;
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Parties.offerLeader(getUser().getPlayer(), playerID);
    }

    public static class Answer extends PacketRequest {

        private boolean accepted;

        // [0050B0F0]
        @Override
        public boolean process(EndianReader reader) {
            accepted = reader.readByte() == 0;
            return getUser().getPlayer() != null;
        }

        @Override
        public void run() {
            Parties.answerLeaderOffer(getUser().getPlayer(), accepted);
        }
    }
}
