package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Throws the entire content of a slot away. The client asks the player to confirm [00519610]
 */
public class ItemDestroyRequest extends PacketRequest {

    private byte tab;
    private int slot;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        tab = reader.readByte(); // 0
        slot = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            if (tab == 0 || tab == 1) {
                StorageType type = tab == 0 ? StorageType.Equip : StorageType.Item;
                Item item = PlayerItems.find(player.getStorage().get(type), slot, itemID);
                if (item != null) {
                    player.getStorage().get(type).removeItem(item);
                    getUser().sendPacket(InventoryPackets.getDestroy(tab, slot));
                    return;
                }
            }
            getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Unk0x00EA));
        }
    }
}
