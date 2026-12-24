package com.izarooni.wkem.event;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.InventoryPackets;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * [00512F60] [00516750]
 *
 * @author izarooni
 */
public class ItemMoveRequest extends PacketRequest {

    private byte srcTab, dstTab;
    private int src, dst;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        srcTab = reader.readByte(); // 0
        src = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        dstTab = reader.readByte(); // 4
        dst = reader.readByte() & 0xFF; // 5
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            Storage storage = player.getStorage().get(srcTab == 0 ? StorageType.Equip : StorageType.Item);
            // the answer has no way to move something to the other tab
            boolean valid = srcTab == dstTab && (srcTab == 0 || srcTab == 1) && dst < storage.getCapacity();
            Item item = valid ? PlayerItems.find(storage, src, itemID) : null;
            if (item == null) {
                getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Item_Move));
                return;
            }
            if (src != dst) move(storage, item);
            getUser().sendPacket(InventoryPackets.getMove(storage, src, dst));
        }
    }

    private void move(Storage storage, Item item) {
        Item other = storage.getItem(dst);
        if (other != null && PlayerItems.canStack(item, other) && other.getQuantity() < other.getMaxStack()) {
            int n = Math.min(item.getQuantity(), other.getMaxStack() - other.getQuantity());
            other.setQuantity(other.getQuantity() + n);
            if (n == item.getQuantity()) storage.removeItem(item);
            else item.setQuantity(item.getQuantity() - n);
            return;
        }
        storage.removeItem(item);
        if (other != null) {
            storage.removeItem(other);
            storage.putItem((byte) src, other);
        }
        storage.putItem((byte) dst, item);
    }
}
