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
 * [00589BE0] [006303F0] [0063FA60]
 */
public class ItemDropRequest extends PacketRequest {

    private byte tab;
    private int slot;
    private short itemID;
    private int quantity;

    @Override
    public boolean process(EndianReader reader) {
        tab = reader.readByte(); // 0
        slot = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        if (itemID == PlayerItems.ZedItemID) {
            quantity = reader.readInt(); // 4 [00589BE0]
        } else {
            quantity = reader.readShort() & 0xFFFF; // 4
            // 6 - level of the item
        }
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        synchronized (PlayerGains.class) {
            if (!(itemID == PlayerItems.ZedItemID ? dropMoney(player) : dropItem(player))) {
                getUser().sendPacket(InventoryPackets.getFailed(PacketOperations.Item_Drop));
            }
        }
    }

    private boolean dropMoney(Player player) {
        ItemDrops.Handler handler = ItemDrops.handler;
        if (handler == null || quantity < 1 || quantity > player.getZed()) return false;
        player.setZed(player.getZed() - quantity);
        if (!accepted(handler, player, new Item(itemID, quantity))) {
            player.setZed(player.getZed() + quantity);
            return false;
        }
        getUser().sendPacket(InventoryPackets.getDropMoney(player.getZed()));
        return true;
    }

    private boolean dropItem(Player player) {
        ItemDrops.Handler handler = ItemDrops.handler;
        if (handler == null || tab < 0 || tab > 1) return false;
        StorageType type = tab == 0 ? StorageType.Equip : StorageType.Item;
        Storage storage = player.getStorage().get(type);

        Item item = PlayerItems.find(storage, slot, itemID);
        // the client itself only checks the rarity; untradeable items could be handed over on the ground otherwise
        if (item == null || item.getTemplate().untradeable || item.getStats().getRarity() > 10) return false;
        Item dropped = PlayerItems.takeFrom(player, type, slot, itemID, quantity, false);
        if (dropped == null) return false;
        if (!accepted(handler, player, dropped)) {
            Item left = storage.getItem(slot);
            if (left == null) storage.putItem((byte) slot, dropped);
            else left.setQuantity(left.getQuantity() + dropped.getQuantity());
            return false;
        }
        getUser().sendPacket(InventoryPackets.getDrop(tab, slot, storage.getItem(slot)));
        return true;
    }

    private boolean accepted(ItemDrops.Handler handler, Player player, Item item) {
        try {
            return handler.drop(player, item);
        } catch (RuntimeException e) {
            getLogger().error("failed to drop item {}", item.getId(), e);
            return false;
        }
    }
}
