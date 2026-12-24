package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NoSpace;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Taking off a cash item
 */
// [004E2240]
public class CashUnequipRequest extends PacketRequest {

    private byte equipSlot, slot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        equipSlot = reader.readByte(); // 0
        itemID = reader.readShort(); // 1
        slot = reader.readByte(); // 3
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::unequip);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Cash_UnEquip, status));
        }
    }

    private int unequip(CashTransaction t) {
        CashItem item = t.getEquip(equipSlot);
        if (item == null || item.getId() != itemID) return Error;
        if (slot < 0 || slot >= CashTransaction.CAPACITY || t.getItem(slot) != null) {
            slot = t.getFirstFreeSlot();
            if (slot < 0) return NoSpace;
        }
        t.setEquip(equipSlot, null);
        t.setItem(slot, item);
        t.send(CashPacketCreator.getUnequip(t, equipSlot, slot));
        return Ok;
    }
}
