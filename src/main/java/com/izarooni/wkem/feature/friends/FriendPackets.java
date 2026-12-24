package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.Collection;

class FriendPackets {

    // results of Buddy_Response [004C7040]; the text of the client is in quotes
    static final int Accepted = 0; // "is now your friend."
    static final int RefusesAll = 1; // "refuses to be friends with anyone."
    static final int Refused = 2; // "has refused to be your friend."
    static final int NotConnected = 3; // "is in another zone or is not connected."
    static final int AlreadyFriend = 4; // "is already your friend."
    static final int ListFull = 5; // "Your friends list is full."

    // results of Player_Whisper [004C60C0] and Talk_To [004C7710]
    static final int Delivered = 0;
    static final int Offline = 1; // "Not connected"
    static final int RefusesWhispers = 2; // "Refusing to listen to whispers"

    static final int NameLength = 20;
    /**
     * The client copies the text of a whisper into a buffer of 128 bytes without checking its length
     */
    static final int MaxTextLength = 127;

    private FriendPackets() {
    }

    static String readName(EndianReader reader) {
        return cut(reader.readAsciiString(NameLength)).trim();
    }

    /**
     * Whatever is left in a buffer of the client follows the null byte
     */
    static String cut(String text) {
        int end = text.indexOf('\0');
        return end < 0 ? text : text.substring(0, end);
    }

    static String cleanText(String text, int maxLength) {
        text = cut(text).replaceAll("\\p{Cntrl}", "");
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }

    private static EndianWriter create(PacketOperations op, int size) {
        EndianWriter w = new EndianWriter(2 + size);
        w.writeShort(op.Id);
        return w;
    }

    // [004C6FA0]
    static EndianWriter getRequest(String name) {
        EndianWriter w = create(PacketOperations.Buddy_Request, 20);
        w.writeAsciiString(name, NameLength);
        return w;
    }

    // [004C7040]
    static EndianWriter getResult(int result, String name) {
        EndianWriter w = create(PacketOperations.Buddy_Response, 21);
        w.write(result); // 0
        w.writeAsciiString(name, NameLength); // 1
        return w;
    }

    /**
     * Replaces the first rows of the client's list. Class, level and map of a row stay what they were, see
     * {@link #getInfo}; rows after the last one stay as well, so removing a friend needs {@link #getDelete}.
     */
    // [004C7260]
    static EndianWriter getList(Collection<Friend> friends) {
        EndianWriter w = create(PacketOperations.Buddy_List, 1 + 23 * friends.size());
        w.write(friends.size());
        for (Friend f : friends) {
            w.write(f.slot); // 0
            w.write(f.info.online ? 1 : 0); // 1
            w.write(f.info.channelID); // 2
            w.writeAsciiString(f.info.name, NameLength); // 3
        }
        return w;
    }

    /**
     * Also says "has been deleted from your friends list."
     */
    // [004C7390]
    static EndianWriter getDelete(int slot) {
        EndianWriter w = create(PacketOperations.Buddy_Delete, 1);
        w.write(slot);
        return w;
    }

    /**
     * Also says "Your friend ... has logged in." or "... out."
     */
    // [004C74D0]
    static EndianWriter getStatus(FriendInfo friend) {
        EndianWriter w = create(PacketOperations.Unk0x00AA, 22);
        w.writeAsciiString(friend.name, NameLength); // 0
        w.write(friend.online ? 1 : 0); // 20
        w.write(friend.channelID); // 21
        return w;
    }

    /**
     * Updates a row without any message
     */
    // [004C7680]
    static EndianWriter getInfo(int slot, FriendInfo friend) {
        EndianWriter w = create(PacketOperations.Unk0x00AB, 9);
        w.write(slot); // 0
        w.write(friend.online ? 1 : 0); // 1
        w.write(friend.channelID); // 2
        w.write(friend.job); // 3
        w.write(0); // 4 - stored but never used by the client
        w.writeShort(friend.level); // 5
        w.writeShort(friend.mapID); // 7
        return w;
    }

    // [004C60C0]
    static EndianWriter getWhisper(String sender, String text) {
        EndianWriter w = create(PacketOperations.Player_Whisper, 22 + text.length());
        w.write(Delivered); // 0
        w.writeAsciiString(sender, NameLength); // 1
        w.write(text.length()); // 21
        w.writeAsciiString(text); // 22
        return w;
    }

    // [004C7710]
    static EndianWriter getTalk(String sender, String text, int kind) {
        EndianWriter w = create(PacketOperations.Talk_To, 23 + text.length());
        w.write(Delivered); // 0
        w.writeAsciiString(sender, NameLength); // 1
        w.write(text.length()); // 21
        w.writeAsciiString(text); // 22
        w.write(kind); // 22 + length
        return w;
    }

    static EndianWriter getUndelivered(PacketOperations op, int result, String name) {
        EndianWriter w = create(op, 21);
        w.write(result); // 0
        w.writeAsciiString(name, NameLength); // 1
        return w;
    }

    // [004C4310]
    static EndianWriter getGameOptions(byte[] options) {
        EndianWriter w = create(PacketOperations.Game_Options, GameOptions.Size);
        w.write(options);
        return w;
    }
}
