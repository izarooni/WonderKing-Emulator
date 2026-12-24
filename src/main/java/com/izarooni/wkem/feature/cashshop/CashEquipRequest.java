package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Wearing a cash item, which swaps places with what is already in its equip slot
 */
// [004E2660]
public class CashEquipRequest extends PacketRequest {

    private byte slot, equipSlot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        slot = reader.readByte(); // 0
        itemID = reader.readShort(); // 1
        equipSlot = reader.readByte(); // 3
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::equip);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Cash_Equip, status));
        }
    }

    private int equip(CashTransaction t) {
        CashItem item = t.find(slot, itemID);
        if (item == null || item.getQuantity() != 1 || item.getTemplate().slotNo != equipSlot || !canWear(t, item.getTemplate())) {
            return Error;
        }
        t.setItem(slot, t.getEquip(equipSlot));
        t.setEquip(equipSlot, item);
        t.send(CashPacketCreator.getEquip(t, slot, equipSlot));
        return Ok;
    }

    // [00510570]
    private boolean canWear(CashTransaction t, TemplateItem template) {
        Player player = getUser().getPlayer();
        if (template.slotNo < 1 || template.slotNo >= CashTransaction.EQUIP_SLOTS) return false;
        if (template.itemTypeId == Item.Type.Store_Stall.Id) return false;
        if (template.levelRequirement > player.getLevel()) return false;
        if (template.sexNo != 0 && template.sexNo != player.getGender()) return false;
        if (template.weaponSomething != 0 && template.weaponSomething != player.getJob()) return false;

        // a full-body item also takes a second slot
        if (template.slotNo2 != 0 && t.getEquip((byte) template.slotNo2) != null) return false;
        return t.getEquipped().stream().noneMatch(i -> i.getTemplate().slotNo2 == template.slotNo && i.getTemplate().slotNo != template.slotNo);
    }
}
