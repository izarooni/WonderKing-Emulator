package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.SQLException;

// [0050C120]
public class NoteReadRequest extends PacketRequest {

    private int id;

    @Override
    public boolean process(EndianReader reader) {
        id = reader.readInt();
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        String[] lines = null;
        try {
            lines = Notes.read(getUser().getPlayer(), id);
        } catch (SQLException e) {
            getLogger().error("Failed to load message {}", id, e);
        }
        // "Unable to see the message."
        getUser().sendPacket(lines == null ? NotePackets.getResult(PacketOperations.Mail_Read, 1) : NotePackets.getNote(lines));
    }
}
