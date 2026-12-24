package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Sent after every map change
 */
// [00446B10]
public class CashInventoryRequest extends PacketRequest {

    @Override
    public boolean process(EndianReader reader) {
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        CashShop.execute(getUser().getPlayer(), t -> {
            t.send(CashPacketCreator.getInventory(t));
            return Ok;
        });
    }
}
