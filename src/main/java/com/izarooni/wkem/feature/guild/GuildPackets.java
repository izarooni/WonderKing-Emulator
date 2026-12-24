package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * Player names have 20 bytes, guild names 17, both including the terminator
 */
class GuildPackets {

    static final int NameSize = 20;
    static final int GuildNameSize = 17;
    static final int TitleSize = 11;
    /** of the client's buffers, without the terminator */
    static final int MaxNotice = 60, MaxChat = 127;

    static final int Ok = 0;
    /** most answers show a generic error for any unknown result */
    static final int Failed = 1, Error = 255;

    static final int NameCheck_InUse = 1;

    static final int Create_NoItem = 1;
    static final int Create_LowLevel = 2;
    static final int Create_AlreadyMember = 3;

    static final int Invite_Refused = 1;
    static final int Invite_Busy = 2; // another "has refused your invitation"
    static final int Invite_NotConnected = 3;
    static final int Invite_AlreadyMember = 4;
    static final int Invite_Full = 5;

    static final int Transfer_Refused = 2;
    static final int Transfer_OtherChannel = 3;

    private GuildPackets() {
    }

    private static EndianWriter create(PacketOperations op, int size) {
        EndianWriter w = new EndianWriter(size + 2);
        w.writeShort(op.Id);
        return w;
    }

    private static void writeDate(EndianWriter w, LocalDate date) {
        w.write(date.getYear() - 2000); // the client adds "20" [00502F70]
        w.write(date.getMonthValue());
        w.write(date.getDayOfMonth());
    }

    /**
     * An answer with nothing but a result: opcodes 201 [004C8C10], 202 [004C8C80], 210 [004C95B0], 211 [004C96A0],
     * 213 [004C9AB0] and 221 [004430B0], where 1 means success
     */
    static EndianWriter getResult(PacketOperations op, int result) {
        EndianWriter w = create(op, 1);
        w.write(result);
        return w;
    }

    /**
     * An answer about another player: opcodes 206 [004C8F70], 208 [004C92F0], 219 [004CA2D0]
     */
    static EndianWriter getResult(PacketOperations op, int result, String name) {
        EndianWriter w = create(op, 21);
        w.write(result);
        w.writeAsciiString(name, NameSize);
        return w;
    }

    // [004C8D30]
    static EndianWriter getData(Guild guild) {
        EndianWriter w = create(PacketOperations.Guild_Data, 2 + MaxNotice + guild.members.size() * 38);
        w.write(guild.notice.length() + 1);
        w.writeAsciiString(guild.notice, guild.notice.length() + 1); // the client doesn't clear the previous one
        w.write(guild.members.size());
        for (GuildMember m : guild.members) {
            encodeMember(w, m);
            w.writeAsciiString(m.title, TitleSize); // 27
        }
        return w;
    }

    private static void encodeMember(EndianWriter w, GuildMember m) {
        w.write(Guilds.isOnline(m) ? 1 : 0); // 0
        w.write(m.grade); // 1
        w.write(m.level); // 2
        w.write(m.job); // 3
        writeDate(w, m.joined); // 4 - shown in the list; nothing says which date it is
        w.writeAsciiString(m.name, NameSize); // 7
    }

    // [004C8E30]
    static EndianWriter getInvitation(String inviter, String guild) {
        EndianWriter w = create(PacketOperations.Unk0x00CD, 37);
        w.writeAsciiString(inviter, NameSize); // 0
        w.writeAsciiString(guild, GuildNameSize); // 20
        return w;
    }

    /**
     * Adds a member to the end of the list
     */
    // [004C9160]
    static EndianWriter getJoined(GuildMember m) {
        EndianWriter w = create(PacketOperations.Unk0x00CF, 28);
        w.write(m.guild.members.size()); // the new size
        encodeMember(w, m);
        return w;
    }

    // [004C9430]
    static EndianWriter getTitle(GuildMember m) {
        EndianWriter w = create(PacketOperations.Unk0x00D1, 31);
        w.writeAsciiString(m.name, NameSize); // 0
        w.writeAsciiString(m.title, TitleSize); // 20
        return w;
    }

    // [004C9700]
    static EndianWriter getLeft(GuildMember m, boolean expelled) {
        EndianWriter w = create(PacketOperations.Unk0x00D4, 21);
        w.write(expelled ? 1 : 0);
        w.writeAsciiString(m.name, NameSize);
        return w;
    }

    // [004C9B10]
    static EndianWriter getDisbanded(Guild guild) {
        EndianWriter w = create(PacketOperations.Unk0x00D6, 17);
        w.writeAsciiString(guild.name, GuildNameSize);
        return w;
    }

    // [004C9CA0]
    static EndianWriter getNotice(Guild guild) {
        EndianWriter w = create(PacketOperations.Unk0x00D7, 2 + guild.notice.length());
        w.write(guild.notice.length() + 1);
        w.writeAsciiString(guild.notice, guild.notice.length() + 1);
        return w;
    }

    // [004C9D60]
    static EndianWriter getGradeResult(int result, String name) {
        EndianWriter w = create(PacketOperations.Unk0x00D8, 22);
        w.write(result); // 0
        w.write(0); // 1 - not read by the client
        w.writeAsciiString(name, NameSize); // 2
        return w;
    }

    // [004C9EA0]
    static EndianWriter getGrade(GuildMember m) {
        EndianWriter w = create(PacketOperations.Unk0x00D9, 21);
        w.write(m.grade);
        w.writeAsciiString(m.name, NameSize);
        return w;
    }

    // [004CA1C0]
    static EndianWriter getTransferOffer(String master) {
        EndianWriter w = create(PacketOperations.Unk0x00DA, 20);
        w.writeAsciiString(master, NameSize);
        return w;
    }

    /**
     * The client makes the old master a regular member
     */
    // [004CA490]
    static EndianWriter getNewMaster(String oldMaster, String newMaster) {
        EndianWriter w = create(PacketOperations.Unk0x00DC, 40);
        w.writeAsciiString(oldMaster, NameSize); // 0
        w.writeAsciiString(newMaster, NameSize); // 20
        return w;
    }

    /**
     * Guild names above players the client already knows, itself included
     */
    // [00443130]
    static EndianWriter getPlayerGuilds(Collection<GuildMember> members) {
        EndianWriter w = create(PacketOperations.SetGuild, 2 + members.size() * 20);
        w.writeShort(members.size());
        for (GuildMember m : members) encodePlayerGuild(w, m);
        return w;
    }

    /**
     * The same for a single player who isn't the receiver
     */
    // [00443330]
    static EndianWriter getPlayerGuild(GuildMember m) {
        EndianWriter w = create(PacketOperations.SetGuildToOthers, 20);
        encodePlayerGuild(w, m);
        return w;
    }

    private static void encodePlayerGuild(EndianWriter w, GuildMember m) {
        w.writeShort(m.playerID); // 0
        w.write(Guilds.publishMarks ? m.guild.markVersion : 0); // 2 - 0 if there is no mark
        w.writeAsciiString(m.guild.name, GuildNameSize); // 3
    }

    // [00443400]
    static EndianWriter getPlayerGuildRemoved(int playerID) {
        EndianWriter w = create(PacketOperations.Unk0x00E5, 2);
        w.writeShort(playerID);
        return w;
    }

    // [004CA700]
    static EndianWriter getOnline(GuildMember m, boolean online) {
        EndianWriter w = create(PacketOperations.Guild_Member_Status, 21);
        w.write(online ? 0 : 1);
        w.writeAsciiString(m.name, NameSize);
        return w;
    }

    // [004432B0]
    static EndianWriter getChat(String text) {
        EndianWriter w = create(PacketOperations.Unk0x00E0, 1 + text.length());
        w.write(text.length());
        w.writeAsciiString(text);
        return w;
    }

    /**
     * The guild of the player; most things in the client depend on the name being set
     *
     * @param guild null for none
     */
    // [004CA960]
    static EndianWriter getOwnGuild(Guild guild) {
        EndianWriter w = create(PacketOperations.SetGuild2, 20);
        w.writeAsciiString(guild == null ? "" : guild.name, GuildNameSize); // 0
        if (guild == null) w.skip(3);
        else writeDate(w, guild.created); // 17 - next to the master's name [00502F70]
        return w;
    }

    // [004CA9A0]
    static EndianWriter getLevel(GuildMember m) {
        EndianWriter w = create(PacketOperations.Unk0x00E2, 21);
        w.write(m.level);
        w.writeAsciiString(m.name, NameSize);
        return w;
    }

    // [004CAA80]
    static EndianWriter getJob(GuildMember m) {
        EndianWriter w = create(PacketOperations.Unk0x00E3, 21);
        w.write(m.job);
        w.writeAsciiString(m.name, NameSize);
        return w;
    }

    /**
     * Where an online member is
     */
    // [004CB0E0]
    static EndianWriter getMemberInfo(int channelID, int job, int mapID) {
        EndianWriter w = create(PacketOperations.Unk0x00EE, 5);
        w.write(channelID); // 0 - index in the world, five for each of the zones A, B and C [004FC650]
        w.write(job); // 1
        w.write(0); // 2 - unknown, not displayed
        w.writeShort(mapID); // 3
        return w;
    }

    /**
     * Guild names of the character selection. The client copies them when it opens the character selection, so this
     * comes before the list of characters
     */
    // [004D7FC0]
    static EndianWriter getCharacterGuilds(List<Player> players) {
        EndianWriter w = create(PacketOperations.Character_Guild, 1 + players.size() * 18);
        w.write(players.size());
        for (Player player : players) {
            w.write(player.getLoginPosition());
            w.writeAsciiString(Guilds.getName(player), GuildNameSize);
        }
        return w;
    }
}
