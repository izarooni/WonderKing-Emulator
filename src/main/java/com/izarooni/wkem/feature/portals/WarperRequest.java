package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Pays an npc to be taken to another map
 */
public class WarperRequest extends PacketRequest {

    private int npcID, index, mapID;

    // [004CC060]
    static EndianWriter getResult(Player player, boolean ok) {
        EndianWriter w = new EndianWriter(9);
        w.writeShort(PacketOperations.UseWarper.Id);
        w.write(ok ? 0 : 1); // 0
        w.writeShort(0); // 1 - not used by the client
        w.writeInt(player.getZed()); // 3
        return w;
    }

    // [0063D880]
    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 6) return false;
        npcID = reader.readShort() & 0xFFFF; // 0
        index = reader.readShort() & 0xFFFF; // 2 - position in the npc's list
        mapID = reader.readShort() & 0xFFFF; // 4
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player != null) Warpers.use(player, npcID, index, mapID);
    }
}
