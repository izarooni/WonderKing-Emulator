package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

class CombatPackets {

    private CombatPackets() {
    }

    // [00441360]
    static EndianWriter getNpcHpMp(Npc npc) {
        // 10 bytes
        EndianWriter w = new EndianWriter(12);
        w.writeShort(PacketOperations.Unk0x0040.Id); // 64
        w.writeShort(npc.getObjectID()); // 0
        w.writeInt(npc.getHp()); // 2 - a damage number is shown if this is below the HP the client has
        w.writeInt(npc.getMp()); // 6
        return w;
    }
}
