package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.Collection;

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

    // [00447AC0] [00443F30]
    static EndianWriter getItemSpawn(Collection<MapDrops.Drop> drops) {
        if (drops.size() > Byte.MAX_VALUE) throw new IllegalArgumentException("count is a signed byte");
        EndianWriter w = new EndianWriter(3 + drops.size() * 13);
        w.writeShort(PacketOperations.Item_Spawn.Id);
        w.write(drops.size());
        for (MapDrops.Drop drop : drops) {
            // 13 bytes
            w.write(drop.getOwnerSecondsLeft()); // 0 - only the owner can pick it up until this many seconds pass
            w.writeShort(drop.ownerID); // 1
            w.writeShort(drop.index); // 3
            w.writeShort(drop.itemID); // 5
            w.writeShort(drop.quantity); // 7
            w.writeShort(drop.x); // 9
            w.writeShort(drop.y); // 11
        }
        return w;
    }

    // [004409F0]
    static EndianWriter getItemDisappear(MapDrops.Drop drop) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.Item_Disappear.Id);
        w.writeShort(drop.index);
        return w;
    }

    // [00448310]
    static EndianWriter getItemPickup(Player player, MapDrops.Drop drop) {
        // 10 bytes
        EndianWriter w = new EndianWriter(12);
        w.writeShort(PacketOperations.Item_Pickup.Id);
        w.write(0); // 0 - anything else is ignored
        w.write(1); // 1 - 0: inventory and money update, 1: picked up, 2: message only
        w.writeShort(player.getId()); // 2
        w.writeShort(drop.index); // 4
        w.writeInt(drop.quantity); // 6 - int32 for money, int16 for items
        return w;
    }

    // [00448BA0]
    static EndianWriter getPlayerVitals(Player player) {
        // 6 bytes
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Player_UpdateHPMP.Id);
        w.writeShort(player.getHp()); // 0
        w.writeShort(player.getMp()); // 2
        w.writeShort(1000); // 4 - fuel, same as on login
        return w;
    }

    // [00440D10]
    static EndianWriter getPlayerDeath(Player player) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.Player_Death.Id);
        w.writeShort(player.getId());
        return w;
    }
}
