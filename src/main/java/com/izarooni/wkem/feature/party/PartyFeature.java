package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.stream.Collectors;

/**
 * Parties, their chat and the party board
 */
public class PartyFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(PartyFeature.class);
    /** milliseconds between two updates of the health of members */
    private static final long UpdateInterval = 500;
    private static final int FirstDemoID = 3990;

    @Override
    public void init() throws Exception {
        PacketOperations.Party_Request.handler = PartyInviteRequest.class;
        PacketOperations.Party_Request_Response.handler = PartyAnswerRequest.class;
        PacketOperations.Unk0x0086.handler = PartyLeaveRequest.class; // 134
        PacketOperations.Player_Quit.handler = PartyVoteRequest.class; // 152, both
        PacketOperations.Unk0x00AE.handler = PartyChatRequest.class; // 174
        PacketOperations.Party_Change_Leader_Request.handler = PartyLeaderRequest.class;
        PacketOperations.Party_Change_Leader.handler = PartyLeaderRequest.Answer.class;
        PacketOperations.Party_Option_Change.handler = PartyOptionsRequest.class;

        PacketOperations.Unk0x00F3.handler = PartyBoardRequest.class; // 243
        PacketOperations.Unk0x00F4.handler = PartyBoardRequest.Post.class; // 244
        PacketOperations.Unk0x00F5.handler = PartyBoardRequest.Delete.class; // 245
        PacketOperations.Unk0x00F6.handler = PartyBoardRequest.Change.class; // 246
        PacketOperations.Unk0x00F7.handler = PartyBoardRequest.Members.class; // 247
        PacketOperations.Unk0x00FD.handler = PartyBoardRequest.Join.class; // 253
        PacketOperations.Unk0x00FE.handler = PartyBoardRequest.JoinAnswer.class; // 254

        MapTransfers.onEnter(Parties::onMapEnter);
        TaskExecutor.executeRepeating(PartyFeature::update, UpdateInterval, UpdateInterval);
        Commands.register("party", "party [points <n> | demo <members> | demo off]", PartyFeature::runCommand);
    }

    private static void update() {
        try {
            Parties.update(System.currentTimeMillis());
        } catch (RuntimeException e) {
            // the executor never runs a task again after it throws
            LOGGER.error("Failed to update parties", e);
        }
    }

    @Override
    public void onGameLeave(Player player) {
        Parties.leave(player, true);
    }

    private static String runCommand(Player player, String[] args) {
        if (args.length > 1 && args[0].equals("demo")) return showDemo(player, args[1]);
        synchronized (Parties.lock) {
            Party party = Parties.get(player);
            if (party == null) return "not in a party";
            if (args.length > 1 && args[0].equals("points")) Parties.addPoints(party, Math.max(0, Long.parseLong(args[1])));
            return party.members.stream()
                    .map(m -> String.format("%s (%d) level %d map %d", m.player.getUsername(), m.player.getId(), m.level, m.mapID))
                    .collect(Collectors.joining(", "))
                    + String.format(". loot mode %d, payment %d, points %d", party.lootMode, party.payment, party.points);
        }
    }

    /**
     * Fills the client's party with members who don't exist, to look at the interface alone
     */
    private static String showDemo(Player player, String arg) {
        if (Parties.get(player) != null) return "leave your party first";
        Parties.send(player, PartyPackets.getMemberLeft(player.getId(), player.getId()));
        if (arg.equals("off")) return "party cleared";

        int count = Math.max(2, Math.min(PartyRules.MaxMembers, Integer.parseInt(arg)));
        EndianWriter w = PartyPackets.packet(PacketOperations.Party_List, 5 + count * 39);
        w.writeShort(player.getId());
        w.writeShort(0);
        w.write(count);
        PartyPackets.writeMember(w, new Party.Member(player));
        for (int i = 1; i < count; i++) {
            PartyPackets.writeMember(w, FirstDemoID + i, "Member" + i, i, 10 * i, player.getMapId(), 100 - 20 * i, 100, 20 * i, 100);
        }
        Parties.send(player, w);
        Parties.send(player, PartyPackets.getPoints(1234));
        return count + " members shown, only in this client";
    }
}
