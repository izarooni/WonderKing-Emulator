package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Sent every second while the player touches a drop
 * <p>
 * [00457620]
 */
public class ItemPickupRequest extends PacketRequest {

    private int index;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 2) return false;
        index = reader.readShort() & 0xFFFF;
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null || player.getMap() == null || player.getHp() < 1) return;
        player.getMap().getDrops().pickup(player, index);
    }
}
