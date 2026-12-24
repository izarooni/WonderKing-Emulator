package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

// [004E1F60] [004FD580] [0050B0F0]
public class FriendAddRequest extends PacketRequest {

    private String name;

    @Override
    public boolean process(EndianReader reader) {
        name = FriendPackets.readName(reader);
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Friends.request(getUser().getPlayer(), name);
    }
}
