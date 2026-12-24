package com.izarooni.wkem.feature.party;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * 6 bytes. A page of the party board [0053CC50]
 */
public class PartyBoardRequest extends PacketRequest {

    private int page, type, mapID, minLevel, maxLevel;

    @Override
    public boolean process(EndianReader reader) {
        page = reader.readByte() & 0xFF; // 0
        type = reader.readByte(); // 1 - 0: all, 1: solo, 2: party
        mapID = reader.readShort() & 0xFFFF; // 2 - 0: all
        minLevel = reader.readByte() & 0xFF; // 4
        maxLevel = reader.readByte() & 0xFF; // 5 - 0: all
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        PartyBoard.list(getUser().getPlayer(), page, type, mapID, minLevel, maxLevel);
    }

    /** 21 bytes [0053F8F0] */
    public static class Post extends PacketRequest {

        private String text;

        @Override
        public boolean process(EndianReader reader) {
            // 20 - always 0
            // other clients use the text as a format string [0053E580]
            text = PartyInviteRequest.readName(reader).replace('%', ' ');
            return getUser().getPlayer() != null && !text.isEmpty();
        }

        @Override
        public void run() {
            PartyBoard.add(getUser().getPlayer(), text);
        }

        String getText() {
            return text;
        }
    }

    /** 21 bytes, the same as a new post [0053F8F0] */
    public static class Change extends Post {
        @Override
        public void run() {
            PartyBoard.change(getUser().getPlayer(), getText());
        }
    }

    public static class Delete extends PacketRequest {
        @Override
        public boolean process(EndianReader reader) {
            return getUser().getPlayer() != null;
        }

        @Override
        public void run() {
            PartyBoard.delete(getUser().getPlayer());
        }
    }

    /** 4 bytes. The members of a party on the board [004E21A0] */
    public static class Members extends PacketRequest {

        private int postID;

        @Override
        public boolean process(EndianReader reader) {
            postID = reader.readInt();
            return getUser().getPlayer() != null;
        }

        @Override
        public void run() {
            PartyBoard.showMembers(getUser().getPlayer(), postID);
        }
    }

    /** 20 bytes. Asks someone on the board to party [004E21E0] */
    public static class Join extends PacketRequest {

        private String username;

        @Override
        public boolean process(EndianReader reader) {
            username = PartyInviteRequest.readName(reader);
            return getUser().getPlayer() != null;
        }

        @Override
        public void run() {
            Player target = Features.getOnlinePlayer(username);
            if (target != null && !PartyBoard.hasPost(target)) target = null; // since the list was requested
            Parties.invite(getUser().getPlayer(), target, username, true, Party.LootBasic, Party.PayExp);
        }
    }

    /** 21 bytes [00540360] */
    public static class JoinAnswer extends PacketRequest {

        private boolean accepted;
        private String username;

        @Override
        public boolean process(EndianReader reader) {
            accepted = reader.readByte() == 0; // 0 - 1 if refused
            username = PartyInviteRequest.readName(reader); // 1
            return getUser().getPlayer() != null;
        }

        @Override
        public void run() {
            Player player = Features.getOnlinePlayer(username);
            if (player != null) Parties.answer(getUser().getPlayer(), player, true, accepted);
        }
    }
}
