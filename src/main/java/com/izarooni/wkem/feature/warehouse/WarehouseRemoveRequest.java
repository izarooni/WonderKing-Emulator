package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

// [00512F60] [00516750] [00538990]
public class WarehouseRemoveRequest extends WarehouseRequest {

    private int slot;
    private short itemID;
    private int quantity;
    private int inventory, inventorySlot;

    @Override
    public String toString() {
        return String.format("WarehouseRemove{slot=%d, itemID=%d, quantity=%d, inventory=%d, inventorySlot=%d}", slot, itemID, quantity, inventory, inventorySlot);
    }

    @Override
    public boolean process(EndianReader reader) {
        // 11 bytes
        slot = reader.readByte() & 0xFF; // 0
        itemID = reader.readShort(); // 1
        quantity = reader.readShort() & 0xFFFF; // 3
        inventory = reader.readByte(); // 5 - 0: equip, 1: item
        inventorySlot = reader.readByte() & 0xFF; // 6
        readNpc(reader); // 7
        return true;
    }

    @Override
    EndianWriter handle(Player player, Warehouse warehouse) {
        if (!warehouse.withdraw(player, slot, itemID, quantity, inventory, inventorySlot)) return null;
        return WarehousePackets.getItemResult(PacketOperations.Warehouse_Remove_Item, player, warehouse, inventory, inventorySlot, slot);
    }

    @Override
    EndianWriter getFailed() {
        return WarehousePackets.getItemFailed(PacketOperations.Warehouse_Remove_Item);
    }
}
