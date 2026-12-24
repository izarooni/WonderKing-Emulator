package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

class MiningPackets {

    /** the client copies the items to an array of this size without a check [004D35B0] */
    static final int MaxItems = 3;

    private MiningPackets() {
    }

    // [00443A00]
    static EndianWriter getStart(int playerID, Pickaxe pickaxe) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.StartMining.Id);
        w.writeShort(playerID); // 0
        w.writeInt(pickaxe.kind << 12); // 2 - added to the movement flags
        return w;
    }

    // [00443A30]
    static EndianWriter getStop(int playerID) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.StopMining.Id);
        w.writeShort(playerID); // 0
        return w;
    }

    // [004D35B0] only shows the items, the client doesn't add them to the inventory
    static EndianWriter getResult(List<Short> items) {
        if (items.size() > MaxItems) throw new IllegalArgumentException("too many items");
        EndianWriter w = new EndianWriter(3 + items.size() * 2);
        w.writeShort(PacketOperations.MiningResult.Id);
        w.write(items.size()); // 0
        for (short id : items) w.writeShort(id); // 1
        return w;
    }
}
