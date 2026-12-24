package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

class PartyPackets {

    /** results of an invitation [004D1000] */
    static final int Joined = 0, Refusing = 1, Refused = 2, NotInMap = 3, InParty = 4, Full = 5, LevelDifference = 7;

    /** votes */
    static final int Expel = 0, PayZed = 1, PayExp = 2;
    /** never sent; the client doesn't say which payment is refused */
    static final int AnyPayment = -1;

    /** results of asking someone to become the leader [004CB200] */
    static final int LeaderChanged = 0, LeaderRefused = 1, LeaderError = 2;

    /** the message is copied to 128 bytes on the client's stack without checking the length [00442C90] */
    static final int MaxChatLength = 127;
    /** higher ids are taken for an invalid index */
    private static final int MaxPickupMessageItem = 500;

    private PartyPackets() {
    }

    static EndianWriter packet(PacketOperations op, int bodySize) {
        EndianWriter w = new EndianWriter(2 + bodySize);
        w.writeShort(op.Id);
        return w;
    }

    private static void writeHealth(EndianWriter w, int hp, int maxHp, int mp, int maxMp) {
        // 8 bytes; the client divides by the maximums [004ED4F0]
        w.writeShort(hp);
        w.writeShort(Math.max(1, maxHp));
        w.writeShort(mp);
        w.writeShort(Math.max(1, maxMp));
    }

    // [004C55E0]
    static EndianWriter getInvitation(Player inviter, int lootMode, int payment) {
        // 25 bytes
        EndianWriter w = packet(PacketOperations.Party_Request, 25);
        w.write(0); // 0 - anything else is ignored
        w.writeShort(inviter.getId()); // 1
        w.writeAsciiString(inviter.getUsername(), 20); // 3
        w.write(lootMode); // 23
        w.write(payment); // 24
        return w;
    }

    /**
     * Ends the waiting of whoever sent an invitation, whatever the result is. The client answers {@link #Joined} with
     * a Party_Option_Change
     */
    // [004D1000]
    static EndianWriter getInvitationResult(int result, String username, int lootMode, int payment) {
        // 24 bytes
        EndianWriter w = packet(PacketOperations.Party_Request_Response, 24);
        w.write(0); // 0 - overwritten by the client
        w.write(result); // 1
        w.writeAsciiString(username, 20); // 2
        w.write(lootMode); // 22 - only read if joined
        w.write(payment); // 23
        return w;
    }

    // [004C56D0]
    static EndianWriter getMembers(Party party) {
        // 5 + 39 * count bytes
        EndianWriter w = packet(PacketOperations.Party_List, 5 + party.members.size() * 39);
        w.writeShort(party.getLeader().getId()); // 0
        w.writeShort(0); // 2 - not used by the client
        w.write(party.members.size()); // 4
        for (Party.Member m : party.members) writeMember(w, m); // 5
        return w;
    }

    // [00508B60] [004ED090]
    static void writeMember(EndianWriter w, Party.Member m) {
        writeMember(w, m.player.getId(), m.player.getUsername(), m.jobs, m.level, m.mapID, m.hp, m.maxHp, m.mp, m.maxMp);
    }

    static void writeMember(EndianWriter w, int id, String name, int jobs, int level, int mapID, int hp, int maxHp, int mp, int maxMp) {
        // 39 bytes
        w.writeShort(id); // 0
        w.write(jobs); // 2
        w.writeShort(level); // 3 - an entry with level 0 doesn't exist
        w.writeShort(mapID); // 5
        w.writeAsciiString(name, 20); // 7
        w.write(jobs >> 8); // 27
        w.write(jobs >> 16); // 28
        w.write(jobs >> 24); // 29
        writeHealth(w, hp, maxHp, mp, maxMp); // 30
        w.write(0); // 38 - not used by the client
    }

    /**
     * The client removes the player from its list, or clears it if the player is itself or there were only two members
     *
     * @param leader after this
     */
    // [004C5780]
    static EndianWriter getMemberLeft(int leaderID, int playerID) {
        // 5 bytes
        EndianWriter w = packet(PacketOperations.Unk0x0081, 5); // 129
        w.writeShort(leaderID); // 0
        w.write(0); // 2 - not used by the client
        w.writeShort(playerID); // 3
        return w;
    }

    // [004C5D10]
    static EndianWriter getLevel(Party.Member m) {
        // 12 bytes
        EndianWriter w = packet(PacketOperations.Unk0x0082, 12); // 130
        w.writeShort(m.player.getId()); // 0
        w.writeShort(m.level); // 2
        writeHealth(w, m.hp, m.maxHp, m.mp, m.maxMp); // 4
        return w;
    }

    // [004C5D90]
    static EndianWriter getMap(Party.Member m) {
        // 12 bytes
        EndianWriter w = packet(PacketOperations.Unk0x0083, 12); // 131
        w.writeShort(m.player.getId()); // 0
        w.writeShort(m.mapID); // 2
        writeHealth(w, m.hp, m.maxHp, m.mp, m.maxMp); // 4
        return w;
    }

    // [004C7A90]
    static EndianWriter getHealth(Party.Member m) {
        // 10 bytes
        EndianWriter w = packet(PacketOperations.Party_Update_HP_MP, 10);
        w.writeShort(m.player.getId()); // 0
        writeHealth(w, m.hp, m.maxHp, m.mp, m.maxMp); // 2
        return w;
    }

    // [004D889B]
    static EndianWriter getPoints(int points) {
        EndianWriter w = packet(PacketOperations.Unk0x008C, 4); // 140
        w.writeInt(points);
        return w;
    }

    private static EndianWriter getVote(int step, int kind, String username) {
        // 22 bytes
        EndianWriter w = packet(PacketOperations.Player_Quit, 22); // 152
        w.write(step); // 0
        w.write(kind); // 1
        w.writeAsciiString(username, 20); // 2 - only read for Expel
        return w;
    }

    /**
     * Shows the dialog to vote
     *
     * @param username who would be expelled
     */
    // [004C6980]
    static EndianWriter getVoteStart(int kind, String username) {
        return getVote(0, kind, username);
    }

    /**
     * "has been expelled" or "It's been paid", which also sets the points to 0
     */
    static EndianWriter getVoteAccepted(int kind, String username) {
        return getVote(1, kind, username);
    }

    /**
     * "cannot be expelled" or "Unable to pay"
     */
    static EndianWriter getVoteRejected(int kind, String username) {
        return getVote(2, kind, username);
    }

    /**
     * Asks the receiver to become the leader
     */
    // [004CB1A0]
    static EndianWriter getLeaderOffer() {
        return packet(PacketOperations.Party_Change_Leader_Request, 0);
    }

    /**
     * @param leaderID only read if the leader changed
     */
    // [004CB200]
    static EndianWriter getLeaderResult(int result, int leaderID) {
        // 3 bytes
        EndianWriter w = packet(PacketOperations.Party_Change_Leader, 3);
        w.write(result); // 0
        w.writeShort(leaderID); // 1
        return w;
    }

    /**
     * In both directions 1 stands for experience here, unlike in invitations
     */
    // [004D3A20] [004EE050]
    static EndianWriter getOptions(int lootMode, int payment) {
        // 2 bytes
        EndianWriter w = packet(PacketOperations.Party_Option_Change, 2);
        w.write(lootMode); // 0
        w.write(payment == Party.PayZed ? 0 : 1); // 1
        return w;
    }

    // [00442C90]
    static EndianWriter getChat(String text) {
        if (text.length() > MaxChatLength) text = text.substring(0, MaxChatLength);
        EndianWriter w = packet(PacketOperations.Unk0x00AE, 1 + text.length()); // 174
        w.write(text.length());
        w.writeAsciiString(text);
        return w;
    }

    /**
     * "Party Member name item quantity"; the client says nothing about drops by itself while they are given in order
     *
     * @return null if the client can't show it: it compares the item with the maximum of an index of a drop
     */
    // [004488DE]
    static EndianWriter getLooted(Player player, short itemID, int quantity) {
        if ((itemID & 0xFFFF) >= MaxPickupMessageItem) return null;
        // 10 bytes
        EndianWriter w = packet(PacketOperations.Item_Pickup, 10);
        w.write(0); // 0
        w.write(2); // 1 - message only
        w.writeShort(player.getId()); // 2
        w.writeShort(itemID); // 4
        w.writeInt(quantity); // 6
        return w;
    }

    // region party board

    static class BoardEntry {
        int id, members, job, mapID, level;
        String text, username;
    }

    // [004CB4D0] [0053E580]
    static EndianWriter getBoard(int page, List<BoardEntry> entries) {
        // 3 + 51 * count bytes
        EndianWriter w = packet(PacketOperations.Unk0x00F3, 3 + entries.size() * 51); // 243
        w.write(0); // 0 - 1: failed
        w.write(page); // 1
        w.write(entries.size()); // 2 - at most 10
        for (BoardEntry e : entries) { // 3
            // 51 bytes
            w.writeInt(e.id); // 0
            w.write(e.members > 1 ? 2 : 1); // 4 - 1: solo, 2: party
            w.writeAsciiString(e.text, 21); // 5
            w.writeAsciiString(e.username, 20); // 26
            w.write(e.job); // 46
            w.writeShort(e.mapID); // 47
            // two numbers in the last two columns; that level comes first is an assumption
            w.write(e.level); // 49
            w.write(e.members); // 50
        }
        return w;
    }

    /** the answers to 244, 245 and 246 are only a result */
    // [004CB640] [004CB830] [004CB940]
    static EndianWriter getBoardResult(PacketOperations op, int result) {
        EndianWriter w = packet(op, 1);
        w.write(result);
        return w;
    }

    /**
     * @param party null if there's nothing to show
     */
    // [004CBA50]
    static EndianWriter getBoardMembers(Party party) {
        if (party == null) return getBoardResult(PacketOperations.Unk0x00F7, 1); // 247
        // 6 + 39 * count bytes
        EndianWriter w = packet(PacketOperations.Unk0x00F7, 6 + party.members.size() * 39);
        w.write(0); // 0
        w.writeShort(party.getLeader().getId()); // 1
        w.writeShort(0); // 3 - not used by the client
        w.write(party.members.size()); // 5
        for (Party.Member m : party.members) writeMember(w, m); // 6
        return w;
    }

    // [004CC0D0]
    static EndianWriter getJoinRequest(String username) {
        EndianWriter w = packet(PacketOperations.Unk0x00FD, 20); // 253
        w.writeAsciiString(username, 20);
        return w;
    }

    // [004CC1D0]
    static EndianWriter getJoinResult(int invitationResult, String username) {
        int result;
        switch (invitationResult) {
            case Joined:
                result = 0;
                break;
            case Refused:
                result = 2;
                break;
            case InParty:
                result = 5;
                break;
            case NotInMap:
                result = 6; // "doesn't exist in the current channel"
                break;
            case LevelDifference:
                result = 7;
                break;
            default:
                result = 1; // "You were unable to party with"
        }
        // 21 bytes
        EndianWriter w = packet(PacketOperations.Unk0x00FE, 21); // 254
        w.write(result); // 0
        w.writeAsciiString(username, 20); // 1
        return w;
    }
    // endregion
}
