package com.izarooni.wkem.feature.friends;

/**
 * A row in the friend list of an online player
 */
class Friend {

    /**
     * What the client calls this friend. It never changes and isn't reused soon: the client may ask to delete a row
     * while another one is being removed.
     */
    final int slot;
    FriendInfo info;

    Friend(int slot, FriendInfo info) {
        this.slot = slot;
        this.info = info;
    }
}
