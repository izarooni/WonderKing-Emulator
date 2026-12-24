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
 * [00512F60]
 *
 * @author izarooni
 */
public class ItemEquipRequest extends PacketRequest {

    private int slot, slotNo;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        reader.readByte(); // 0 - tab, always 0
        slot = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        reader.readByte(); // 4 - 1 for cash items, which are equipped with opcode 261 instead
        slotNo = reader.readByte() & 0xFF; // 5
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            Storage inventory = player.getStorage().get(StorageType.Equip);
            Storage equipped = player.getStorage().get(StorageType.Equipped);

            Item item = PlayerItems.find(inventory, slot, itemID);
            if (item == null || item.getTemplate().slotNo != slotNo
                    || !EquipRules.canEquip(player, item.getTemplate(), equipped)) {
                getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Item_Equip));
                return;
            }
            Item previous = equipped.getItem(slotNo);
            inventory.removeItem(item);
            if (previous != null) {
                equipped.removeItem(previous);
                inventory.putItem((byte) slot, previous);
            }
            equipped.equipItem(item);

            getUser().sendPacket(InventoryPackets.getEquip(slot, previous, false, slotNo, item));
            PlayerItems.equippedChanged(player);
        }
    }
}
