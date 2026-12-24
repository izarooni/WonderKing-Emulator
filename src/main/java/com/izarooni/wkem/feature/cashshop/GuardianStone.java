package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.feature.jobs.Progress;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Brings a dead player back. The client offers it when the player dies with one in the cash inventory; without one, or
 * if it is declined, it sends PlayerRevive instead [00457620].
 */
class GuardianStone {

    static final short ItemID = 4124;
    static final int CurrentLocation = 0, Town = 1; // [005E89B0]

    private GuardianStone() {
    }

    static int use(Player player, CashItem item, EndianReader reader, CashTransaction t) {
        if (item.getId() != ItemID || player.getMap() == null || player.getHp() > 0) return NotAvailable;
        if (reader.available() < 1) return Error;
        int place = reader.readByte(); // 3, followed by the map id
        if (place != CurrentLocation && place != Town) return Error;
        t.consume(item, 1);
        t.after(() -> {
            if (MapTransfers.resurrect(player, place == Town)) Progress.sendHpMp(player);
        });
        return Ok;
    }
}
