package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Friends of an online player. Guarded by the lock of {@link Friends}.
 */
class FriendList {

    /**
     * "Up to 30 friends"; the client has no room for more [004FC400]
     */
    static final int MaxFriends = 30;

    static class Request {
        final FriendList sender;
        final long expiresAt;

        Request(FriendList sender, long expiresAt) {
            this.sender = sender;
            this.expiresAt = expiresAt;
        }
    }

    final Player player;
    // in the order of the client's rows
    private final LinkedHashMap<Integer, Friend> friends = new LinkedHashMap<>();
    /**
     * Requests of others that this player has not answered, by player id
     */
    final Map<Integer, Request> requests = new HashMap<>();
    private int lastSlot;

    FriendList(Player player) {
        this.player = player;
    }

    Friend add(FriendInfo info) {
        do {
            lastSlot = lastSlot % 255 + 1; // one byte; the client's unused rows have 0
        } while (findSlot(lastSlot) != null);
        Friend friend = new Friend(lastSlot, info);
        friends.put(info.id, friend);
        return friend;
    }

    Friend remove(int playerID) {
        return friends.remove(playerID);
    }

    Friend get(int playerID) {
        return friends.get(playerID);
    }

    Friend findSlot(int slot) {
        for (Friend f : friends.values()) {
            if (f.slot == slot) return f;
        }
        return null;
    }

    Collection<Friend> getFriends() {
        return friends.values();
    }

    boolean isFull() {
        return friends.size() >= MaxFriends;
    }

    void send(EndianWriter w) {
        player.getUser().sendPacket(w);
    }
}
