package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.util.ArrayList;
import java.util.List;

/**
 * What the client can ask about guilds. Permissions and names are checked by {@link Guilds}
 */
class GuildRequests {

    private GuildRequests() {
    }

    private abstract static class Request extends PacketRequest {
        Player player;

        @Override
        public final boolean process(EndianReader reader) {
            player = getUser().getPlayer();
            if (player == null || player.getUser() != getUser()) return false;
            read(reader);
            return true;
        }

        void read(EndianReader reader) {
        }

        static String readString(EndianReader reader, int size) {
            String s = reader.readAsciiString(size);
            int end = s.indexOf('\0');
            return end < 0 ? s : s.substring(0, end);
        }

        static String readName(EndianReader reader) {
            return readString(reader, GuildPackets.NameSize);
        }
    }

    // [00505BB0]
    public static class NameCheck extends Request {
        private String name;

        @Override
        void read(EndianReader reader) {
            name = readString(reader, GuildPackets.GuildNameSize);
        }

        @Override
        public void run() {
            Guilds.checkName(player, name);
        }
    }

    // [00505BB0]
    public static class Create extends Request {
        private String name;
        private int slot;
        private short itemID;

        @Override
        void read(EndianReader reader) {
            name = readString(reader, GuildPackets.GuildNameSize); // 0
            reader.readByte(); // 17 - always 1, the item inventory
            slot = reader.readByte() & 0xFF; // 18
            itemID = reader.readShort(); // 19
        }

        @Override
        public void run() {
            Guilds.create(player, name, slot, itemID);
        }
    }

    // [004FB880] [00446B10]
    public static class Data extends Request {
        @Override
        public void run() {
            Guilds.sendData(player);
        }
    }

    // [005068D0] [00632100] [004E2040]
    public static class Invite extends Request {
        private String username;

        @Override
        void read(EndianReader reader) {
            username = readName(reader); // 0
            // 20 - name of the guild
        }

        @Override
        public void run() {
            Guilds.invite(player, username);
        }
    }

    // [005068D0]
    public static class InviteAnswer extends Request {
        private boolean accepted;
        private String inviter;

        @Override
        void read(EndianReader reader) {
            accepted = reader.readByte() == 0; // 0
            inviter = readName(reader); // 1
        }

        @Override
        public void run() {
            Guilds.answerInvitation(player, accepted, inviter);
        }
    }

    // [00507940]
    public static class Title extends Request {
        private String username, title;

        @Override
        void read(EndianReader reader) {
            username = readName(reader); // 0
            title = readString(reader, GuildPackets.TitleSize); // 20
        }

        @Override
        public void run() {
            Guilds.changeTitle(player, username, title);
        }
    }

    // [005068D0]
    public static class Leave extends Request {
        @Override
        public void run() {
            Guilds.leave(player);
        }
    }

    // [005068D0]
    public static class Expel extends Request {
        private String username;

        @Override
        void read(EndianReader reader) {
            username = readName(reader);
        }

        @Override
        public void run() {
            Guilds.expel(player, username);
        }
    }

    // [005068D0]
    public static class Disband extends Request {
        private String name;

        @Override
        void read(EndianReader reader) {
            name = readString(reader, GuildPackets.GuildNameSize);
        }

        @Override
        public void run() {
            Guilds.disband(player, name);
        }
    }

    // [00503460]
    public static class Notice extends Request {
        private String notice;

        @Override
        void read(EndianReader reader) {
            notice = readString(reader, reader.readByte() & 0xFF); // the length includes a terminator
        }

        @Override
        public void run() {
            Guilds.changeNotice(player, notice);
        }
    }

    // [00508170] [004E20E0]
    public static class Grade extends Request {
        private boolean promotion;
        private String username;

        @Override
        void read(EndianReader reader) {
            promotion = reader.readByte() == 0; // 0
            username = readName(reader); // 1
        }

        @Override
        public void run() {
            Guilds.changeGrade(player, promotion, username);
        }
    }

    // [005068D0]
    public static class Transfer extends Request {
        private String username;

        @Override
        void read(EndianReader reader) {
            username = readName(reader);
        }

        @Override
        public void run() {
            Guilds.offerTransfer(player, username);
        }
    }

    // [005068D0]
    public static class TransferAnswer extends Request {
        private boolean accepted;
        private String master;

        @Override
        void read(EndianReader reader) {
            accepted = reader.readByte() == 0; // 0
            master = readName(reader); // 1
        }

        @Override
        public void run() {
            Guilds.answerTransfer(player, accepted, master);
        }
    }

    // [00403050] the packet is nothing but the compressed picture
    public static class Mark extends Request {
        private byte[] mark;

        @Override
        void read(EndianReader reader) {
            mark = reader.read(reader.available());
        }

        @Override
        public void run() {
            Guilds.changeMark(player, mark);
        }
    }

    // [004F7170]
    public static class Chat extends Request {
        private String text;
        private final List<String> usernames = new ArrayList<>();

        @Override
        void read(EndianReader reader) {
            text = readString(reader, reader.readByte() & 0xFF);
            int count = reader.readByte() & 0xFF;
            for (int i = 0; i < count; i++) usernames.add(readName(reader));
        }

        @Override
        public void run() {
            Guilds.chat(player, text, usernames);
        }
    }

    // [00503460]
    public static class MemberInfo extends Request {
        private String username;

        @Override
        void read(EndianReader reader) {
            username = readName(reader);
        }

        @Override
        public void run() {
            Guilds.sendMemberInfo(player, username);
        }
    }
}
