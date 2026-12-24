package com.izarooni.wkem.event;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.EquipRules;
import com.izarooni.wkem.feature.inventory.InventoryPackets;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * [00512F60] [005495A0]
 *
 * @author izarooni
 */
public class ItemUnequipRequest extends PacketRequest {

    private int slotNo, slot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        reader.readByte(); // 0 - 1 for cash items, which are unequipped with opcode 262 instead
        slotNo = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        reader.readByte(); // 4 - tab, always 0
        slot = reader.readByte() & 0xFF; // 5
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            if (!unequip(player)) {
                getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Item_Unequip));
            }
        }
    }

    private boolean unequip(Player player) {
        Storage equipped = player.getStorage().get(StorageType.Equipped);
        Storage inventory = player.getStorage().get(StorageType.Equip);

        Item item = EquipRules.isEquipmentSlot(slotNo) ? equipped.getItem(slotNo) : null;
        if (item == null || item.getId() != itemID || slot >= inventory.getCapacity()) return false;

        // dragging it onto something for the same slot equips that instead
        Item other = inventory.getItem(slot);
        if (other != null && (other.getTemplate().slotNo != slotNo || !EquipRules.canEquip(player, other.getTemplate(), equipped))) {
            // the client also asks for slot 0 if it found no empty slot
            other = null;
            slot = inventory.getFirstAvailableSlot();
            if (slot < 0) return false;
        }
        equipped.removeItem(item);
        if (other != null) {
            inventory.removeItem(other);
            equipped.equipItem(other);
        }
        inventory.putItem((byte) slot, item);

        getUser().sendPacket(InventoryPackets.getUnequip(false, slotNo, other, slot, item));
        PlayerItems.equippedChanged(player);
        return true;
    }
}
