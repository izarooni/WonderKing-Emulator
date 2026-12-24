package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.SQLException;

// [0050C0A0] [0050C120]
public class NoteListRequest extends PacketRequest {

    private int page;

    @Override
    public boolean process(EndianReader reader) {
        page = reader.readByte();
        return FriendsFeature.isInGame(getUser()) && page >= 0 && page < NotePackets.Pages;
    }

    @Override
    public void run() {
        EndianWriter w;
        try {
            w = NotePackets.getList(Notes.list(getUser().getPlayer(), page));
        } catch (SQLException e) {
            getLogger().error("Failed to load the messages of {}", getUser().getPlayer(), e);
            w = NotePackets.getResult(PacketOperations.Mail_List, 1);
        }
        getUser().sendPacket(w);
    }
}
