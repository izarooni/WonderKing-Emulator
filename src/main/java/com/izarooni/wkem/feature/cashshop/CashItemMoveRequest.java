package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Moving an item within the cash inventory, swapping it with what is already there
 */
// [00510570]
public class CashItemMoveRequest extends PacketRequest {

    private byte src, dst;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        src = reader.readByte(); // 0
        itemID = reader.readShort(); // 1
        dst = reader.readByte(); // 3
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), t -> {
            CashItem item = t.find(src, itemID);
            if (item == null || dst < 0 || dst >= CashTransaction.CAPACITY || src == dst) return Error;
            t.setItem(src, t.getItem(dst));
            t.setItem(dst, item);
            t.send(CashPacketCreator.getMove(t, src, dst));
            return Ok;
        });
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Cash_Move, status));
        }
    }
}
