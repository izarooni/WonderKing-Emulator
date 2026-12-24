package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Sent when a friend is selected in the list
 */
// [004FD580]
public class FriendInfoRequest extends PacketRequest {

    private int slot;

    @Override
    public boolean process(EndianReader reader) {
        slot = reader.readByte() & 0xFF;
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Friends.sendInfo(getUser().getPlayer(), slot);
    }
}
