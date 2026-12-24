package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

// [0050B0F0] case 10
public class FriendAnswerRequest extends PacketRequest {

    private boolean accepted;
    private String name;

    @Override
    public boolean process(EndianReader reader) {
        // 21 bytes
        accepted = reader.readByte() == 0; // 0 - 0: accept, 1: refuse
        name = FriendPackets.readName(reader); // 1
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Friends.answer(getUser().getPlayer(), name, accepted);
    }
}
