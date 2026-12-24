package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

// [004FCE20]
public class FriendDeleteRequest extends PacketRequest {

    private int slot;

    @Override
    public boolean process(EndianReader reader) {
        slot = reader.readByte() & 0xFF;
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Friends.delete(getUser().getPlayer(), slot);
    }
}
