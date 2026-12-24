package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

// [004F7170]
public class WhisperRequest extends PacketRequest {

    private String name, text;

    @Override
    public boolean process(EndianReader reader) {
        // 22 bytes and the text
        reader.readByte(); // 0 - always 0
        name = FriendPackets.readName(reader); // 1
        int length = reader.readByte() & 0xFF; // 21
        text = FriendPackets.cleanText(reader.readAsciiString(length), FriendPackets.MaxTextLength); // 22
        return FriendsFeature.isInGame(getUser()) && !text.isEmpty();
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        Player target = Friends.findOnline(name);
        if (target == null) {
            getUser().sendPacket(FriendPackets.getUndelivered(PacketOperations.Player_Whisper, FriendPackets.Offline, name));
            return;
        }
        if (target != player && GameOptions.isRefused(target, GameOptions.RefuseWhispers)) {
            getUser().sendPacket(FriendPackets.getUndelivered(PacketOperations.Player_Whisper, FriendPackets.RefusesWhispers, target.getUsername()));
            return;
        }
        EndianWriter w = FriendPackets.getWhisper(player.getUsername(), text);
        target.getUser().sendPacket(w);
        // the client doesn't show what it sent, and leaves its own name out of the list of whispering players [004F5F40]
        if (target != player) getUser().sendPacket(w);
    }
}
