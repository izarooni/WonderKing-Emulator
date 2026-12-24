package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;

/**
 * Checks shared by every warehouse packet
 */
public abstract class WarehouseRequest extends PacketRequest {

    private static final int NpcType = 8; // npc template + 8 [005C5330]

    // the npc the warehouse was opened from; both are 0 if opened from the player's own menu [005A51B0]
    private int npcID, objectID;

    void readNpc(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF;
        objectID = reader.readShort() & 0xFFFF;
    }

    /**
     * Runs under the lock that also covers saving
     *
     * @return packet to answer with, null if the request is invalid
     */
    abstract EndianWriter handle(Player player, Warehouse warehouse);

    abstract EndianWriter getFailed();

    private boolean isNpcPresent(Player player) {
        if (npcID == 0 && objectID == 0) return true;
        if (player.getMap() == null || player.getMap().getNpcs() == null) return false;
        Npc npc = player.getMap().getNpcs().get(objectID);
        return npc != null && npc.getTemplate().id == npcID && NpcFactory.getNpc(npcID).unk1 == NpcType;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;

        EndianWriter answer = null;
        try {
            synchronized (PlayerGains.class) {
                Warehouse warehouse = isNpcPresent(player) ? WarehouseFeature.open(player) : null;
                if (warehouse != null) answer = handle(player, warehouse);
            }
        } finally {
            if (answer == null) {
                getLogger().warn("rejected {} from {}", this, player);
                answer = getFailed();
            }
            getUser().sendPacket(answer);
        }
    }
}
