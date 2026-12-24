package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * A button of the stat window [00548170]
 */
public class StatPointRequest extends PacketRequest {

    private Stat stat;

    @Override
    public boolean process(EndianReader reader) {
        int index = reader.readByte();
        if (index < 0 || index >= Stat.values().length) {
            getLogger().warn("invalid stat {}", index);
            return false;
        }
        stat = Stat.values()[index];
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player != null) Progress.spendStatPoint(player, stat);
    }
}
