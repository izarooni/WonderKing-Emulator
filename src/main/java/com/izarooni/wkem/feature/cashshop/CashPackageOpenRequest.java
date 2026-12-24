package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NoSpace;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Replacing a package with everything in it
 */
// [005EA600]
public class CashPackageOpenRequest extends PacketRequest {

    private byte slot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        slot = reader.readByte(); // 0
        itemID = reader.readShort(); // 1
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::open);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Unk0x0108, status));
        }
    }

    private int open(CashTransaction t) {
        CashItem item = t.find(slot, itemID);
        CashProduct product = item == null ? null : CashCatalogue.get(itemID);
        if (product == null || product.contents.isEmpty()) return NotAvailable;
        t.consume(item, 1);
        if (product.contents.size() > t.getFreeSlots()) return NoSpace;
        for (CashProduct.Content c : product.contents) {
            t.add(c.itemID, c.quantity, c.duration);
        }
        // the reply has no body for success [004CCC30]
        t.send(CashPacketCreator.getUpdate(t, t.getChangedSlots()));
        return Ok;
    }
}
