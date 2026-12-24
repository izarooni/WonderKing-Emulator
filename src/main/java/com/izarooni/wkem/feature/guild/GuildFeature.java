package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.Trunk;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class GuildFeature implements Feature {

    private static final int RefreshSeconds = 3;
    private static final String Usage = "guild [info | create <name> | join <guild name> | leave]";

    @Override
    public void init() {
        PacketOperations.Guild_Name_Check.handler = GuildRequests.NameCheck.class;
        PacketOperations.Guild_Create.handler = GuildRequests.Create.class;
        PacketOperations.Guild_Data.handler = GuildRequests.Data.class;
        PacketOperations.Unk0x00CD.handler = GuildRequests.Invite.class;
        PacketOperations.Unk0x00CE.handler = GuildRequests.InviteAnswer.class;
        PacketOperations.Unk0x00D0.handler = GuildRequests.Title.class;
        PacketOperations.Unk0x00D2.handler = GuildRequests.Leave.class;
        PacketOperations.Unk0x00D3.handler = GuildRequests.Expel.class;
        PacketOperations.Unk0x00D5.handler = GuildRequests.Disband.class;
        PacketOperations.Unk0x00D7.handler = GuildRequests.Notice.class;
        PacketOperations.Unk0x00D8.handler = GuildRequests.Grade.class;
        PacketOperations.Unk0x00DA.handler = GuildRequests.Transfer.class;
        PacketOperations.Unk0x00DB.handler = GuildRequests.TransferAnswer.class;
        PacketOperations.Unk0x00DD.handler = GuildRequests.Mark.class;
        PacketOperations.Unk0x00E0.handler = GuildRequests.Chat.class;
        PacketOperations.Unk0x00EE.handler = GuildRequests.MemberInfo.class;

        MapTransfers.onEnter(Guilds::onMapEnter);
        GuildSender.repeat(Guilds::refresh, RefreshSeconds);
        Commands.register("guild", Usage, GuildFeature::runCommand);
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/guild.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        Guilds.load(con);
    }

    @Override
    public void onGameEnter(Player player) {
        Guilds.onGameEnter(player);
    }

    @Override
    public void onGameLeave(Player player) {
        Guilds.onGameLeave(player);
    }

    /**
     * Has to be called before the list of characters is sent
     */
    public static void sendCharacterGuilds(User user) {
        List<Player> players = new ArrayList<>();
        for (Player player : user.getPlayers()) {
            if (player != null && !Guilds.getName(player).isEmpty()) players.add(player);
        }
        user.sendPacket(GuildPackets.getCharacterGuilds(players));
    }

    private static String runCommand(Player player, String[] args) {
        String action = args.length == 0 ? "info" : args[0].toLowerCase();
        if (action.equals("info")) return Guilds.describe(player);
        if (action.equals("leave")) {
            Guilds.leave(player);
            return Guilds.getName(player).isEmpty() ? "Not in a guild" : "A guild master has to disband the guild";
        }
        if (args.length != 2) return Usage;
        if (action.equals("join")) return Guilds.join(player, args[1]) ? "Joined" : "No such guild, no space or already in a guild";
        if (!action.equals("create")) return Usage;
        // without the Guild Union Stone
        User user = player.getUser();
        if (user == null) return "Not in the game";
        synchronized (user) {
            try (Connection con = Trunk.getConnection()) {
                synchronized (PlayerGains.class) {
                    int result = Guilds.canCreate(player, args[1]);
                    if (result == GuildPackets.Create_LowLevel) return "Must be level " + Guilds.RequiredLevel;
                    if (result == GuildPackets.Create_AlreadyMember) return "Already in a guild";
                    return result == GuildPackets.Ok && Guilds.found(con, player, args[1]) ? "Created" : "The name is invalid or in use";
                }
            } catch (SQLException e) {
                return "The database is not available";
            }
        }
    }
}
