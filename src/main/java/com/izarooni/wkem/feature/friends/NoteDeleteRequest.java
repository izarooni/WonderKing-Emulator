package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.SQLException;

// [0050C120]
public class NoteDeleteRequest extends PacketRequest {

    private int[] ids;

    @Override
    public boolean process(EndianReader reader) {
        int count = reader.readByte(); // 0
        if (count < 1 || count > NotePackets.PageSize) return false;
        ids = new int[count];
        for (int i = 0; i < count; i++) ids[i] = reader.readInt(); // 1
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        boolean ok = false;
        try {
            ok = Notes.delete(getUser().getPlayer(), ids);
        } catch (SQLException e) {
            getLogger().error("Failed to delete messages of {}", getUser().getPlayer(), e);
        }
        // the client asks for the page again [004CF260]
        getUser().sendPacket(NotePackets.getResult(PacketOperations.Mail_Delete, ok ? 0 : 1));
    }
}
