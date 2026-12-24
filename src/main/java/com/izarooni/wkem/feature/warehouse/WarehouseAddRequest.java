package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

// [00537E50] [00538990]
public class WarehouseAddRequest extends WarehouseRequest {

    private int inventory, inventorySlot;
    private short itemID;
    private int quantity;
    private int slot;

    @Override
    public String toString() {
        return String.format("WarehouseAdd{inventory=%d, inventorySlot=%d, itemID=%d, quantity=%d, slot=%d}", inventory, inventorySlot, itemID, quantity, slot);
    }

    @Override
    public boolean process(EndianReader reader) {
        // 11 bytes
        inventory = reader.readByte(); // 0 - 0: equip, 1: item
        inventorySlot = reader.readByte() & 0xFF; // 1
        itemID = reader.readShort(); // 2
        quantity = reader.readShort() & 0xFFFF; // 4
        slot = reader.readByte() & 0xFF; // 6
        readNpc(reader); // 7
        return true;
    }

    @Override
    EndianWriter handle(Player player, Warehouse warehouse) {
        if (!warehouse.deposit(player, inventory, inventorySlot, itemID, quantity, slot)) return null;
        return WarehousePackets.getItemResult(PacketOperations.Warehouse_Add_Item, player, warehouse, inventory, inventorySlot, slot);
    }

    @Override
    EndianWriter getFailed() {
        return WarehousePackets.getItemFailed(PacketOperations.Warehouse_Add_Item);
    }
}
