package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.Arrays;

// [0050D9C0]
public class NoteSendRequest extends PacketRequest {

    private String name;
    private String[] lines;

    @Override
    public boolean process(EndianReader reader) {
        // 21 bytes and 41 for every line that isn't empty
        name = FriendPackets.readName(reader); // 0
        int count = reader.readByte(); // 20
        if (count < 0 || count > NotePackets.MaxLines) return false;
        String[] lines = new String[NotePackets.MaxLines];
        Arrays.fill(lines, "");
        int used = 0;
        for (int i = 0; i < count; i++) {
            int index = reader.readByte(); // 0
            if (index < 0 || index >= lines.length) return false;
            lines[index] = reader.readAsciiString(NotePackets.LineLength); // 1
            used = Math.max(used, index + 1);
        }
        this.lines = Arrays.copyOf(lines, used);
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        int result = Notes.send(getUser().getPlayer(), name, lines);
        getUser().sendPacket(NotePackets.getResult(PacketOperations.Mail_Write, result));
    }
}
