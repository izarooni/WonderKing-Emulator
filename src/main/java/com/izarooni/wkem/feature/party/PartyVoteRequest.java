package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.event.PlayerQuitRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Starts or answers a vote. The client also sends this opcode without a body when the program ends [00407930]
 */
public class PartyVoteRequest extends PacketRequest {

    private PlayerQuitRequest quit;
    private boolean answer, yes;
    private int kind;
    private String username = "";

    // [004E1EE0] [004E8180] [0050B0F0]
    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() == 0) {
            quit = new PlayerQuitRequest();
            quit.setUser(getUser());
            return getUser().getPlayer() != null && quit.process(reader);
        }
        // to start: 0, kind, name of the member to expel
        // to answer: 1, kind, 0 for yes, name of the member to expel
        answer = reader.readByte() == 1;
        kind = reader.readByte();
        if (kind < PartyPackets.Expel || kind > PartyPackets.PayExp) return false;
        if (answer) yes = reader.readByte() == 0;
        if (kind == PartyPackets.Expel && reader.available() >= 20) {
            username = PartyInviteRequest.readName(reader);
        } else if (kind == PartyPackets.Expel && answer) {
            // refusing to pay is sent without saying what for
            kind = PartyPackets.AnyPayment;
            if (yes) return false;
        }
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (quit != null) quit.run();
        else if (answer) Parties.vote(player, kind, username, yes);
        else Parties.startVote(player, kind, username);
    }
}
