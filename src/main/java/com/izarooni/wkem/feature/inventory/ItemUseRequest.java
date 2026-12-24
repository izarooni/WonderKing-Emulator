package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * [004E1AB0]
 */
public class ItemUseRequest extends PacketRequest {

    private byte tab;
    private int slot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        tab = reader.readByte(); // 0 - always 1
        slot = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        // 4 - always 0
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            Storage storage = player.getStorage().get(StorageType.Item);
            Item item = tab == 1 ? PlayerItems.find(storage, slot, itemID) : null;
            if (item == null || !ItemUse.apply(player, item)) {
                getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Inventory_Update));
                return;
            }
            // the effect may have given or taken items
            if (storage.getItem(slot) == item) {
                PlayerItems.takeFrom(player, StorageType.Item, slot, itemID, 1, false);
            }
            getUser().sendPacket(InventoryPackets.getUse(tab, slot, storage.getItem(slot)));
        }
    }
}
