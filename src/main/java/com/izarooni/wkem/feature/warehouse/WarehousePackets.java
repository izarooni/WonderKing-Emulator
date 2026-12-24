package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

class WarehousePackets {

    static final int StatsSize = 11;

    private WarehousePackets() {
    }

    /**
     * byte level, rarity, addOption[3]; short option[3]
     */
    static byte[] getStats(Item item) {
        EndianWriter w = new EndianWriter(StatsSize);
        item.getStats().encode(w);
        return w.array();
    }

    static void setStats(Item item, byte[] stats) {
        ByteBuffer b = ByteBuffer.wrap(stats).order(ByteOrder.LITTLE_ENDIAN);
        item.getStats().setLevel(b.get(0));
        item.getStats().setRarity(b.get(1));
        for (int i = 0; i < 3; i++) {
            item.getStats().setAddOption(i, b.get(2 + i));
            item.getStats().setOption(i, b.getShort(5 + 2 * i));
        }
    }

    /**
     * 16 bytes
     */
    private static void encodeItem(EndianWriter w, int slot, Item item) {
        w.write(slot); // 0
        w.writeShort(item == null ? 0 : item.getId()); // 1
        w.writeShort(item == null ? 0 : item.getQuantity()); // 3
        w.write(item == null ? new byte[StatsSize] : getStats(item)); // 5
    }

    /**
     * Part of the player info packet, after the bags of both inventories. The client only gets the contents of the
     * warehouse here; opening it does not send anything.
     */
    // [00446B10]
    static void encodeGameEnter(EndianWriter w, Warehouse warehouse) {
        if (warehouse == null) {
            w.write(0); // "You must complete the Warehouse Mission."
            return;
        }
        w.write(warehouse.getBags());
        for (int bag = 0; bag < warehouse.getBags(); bag++) {
            // 300 bytes
            int start = bag * Warehouse.SlotsPerBag, end = start + Warehouse.SlotsPerBag;
            for (int i = start; i < end; i++) {
                Item item = warehouse.getItem(i);
                w.writeShort(item == null ? 0 : item.getId()); // 0
            }
            for (int i = start; i < end; i++) {
                Item item = warehouse.getItem(i);
                w.writeShort(item == null ? 0 : item.getQuantity()); // 40
            }
            for (int i = start; i < end; i++) {
                Item item = warehouse.getItem(i);
                w.write(item == null ? new byte[StatsSize] : getStats(item)); // 80
            }
        }
        w.writeInt(warehouse.getMoney());
    }

    /**
     * Contents of the slots after adding or removing an item
     */
    // [004C4ED0] [004C5190]
    static EndianWriter getItemResult(PacketOperations op, Player player, Warehouse warehouse, int inventory, int inventorySlot, int slot) {
        if (op != PacketOperations.Warehouse_Add_Item && op != PacketOperations.Warehouse_Remove_Item)
            throw new IllegalArgumentException();
        EndianWriter w = new EndianWriter(38);
        w.writeShort(op.Id);
        w.write(0); // 0
        w.write(inventory); // 1 - 0: equip, 1: item
        w.write(1); // 2 - count
        encodeItem(w, inventorySlot, Warehouse.findItem(player.getStorage().get(Warehouse.inventoryOf(inventory)), inventorySlot)); // 3
        w.write(1); // 19 - count
        encodeItem(w, slot, warehouse.getItem(slot)); // 20
        return w;
    }

    /**
     * Shows "An error has occurred"
     */
    // [004C4ED0] [004C5190]
    static EndianWriter getItemFailed(PacketOperations op) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(op.Id);
        w.write(1);
        return w;
    }

    /**
     * All slots of one bag. The client copies the slots into a 960 byte buffer, so never send more than 60 at once.
     */
    // [004C4ED0]
    static EndianWriter getBag(Warehouse warehouse, int bag) {
        EndianWriter w = new EndianWriter(6 + Warehouse.SlotsPerBag * 16);
        w.writeShort(PacketOperations.Warehouse_Add_Item.Id);
        w.write(0); // 0
        w.write(0); // 1
        w.write(0); // 2 - no inventory slots
        w.write(Warehouse.SlotsPerBag); // 3
        for (int i = 0; i < Warehouse.SlotsPerBag; i++) {
            int slot = bag * Warehouse.SlotsPerBag + i;
            encodeItem(w, slot, warehouse.getItem(slot));
        }
        return w;
    }

    /**
     * Both amounts are absolute
     */
    // [004C5450]
    static EndianWriter getMoney(Player player, Warehouse warehouse) {
        EndianWriter w = new EndianWriter(11);
        w.writeShort(PacketOperations.Unk0x0067.Id);
        w.write(0); // 0
        w.writeInt(player.getZed()); // 1
        w.writeInt(warehouse.getMoney()); // 5
        return w;
    }

    /**
     * The client ignores the packet unless the first byte is 0
     */
    // [004C5450]
    static EndianWriter getMoneyFailed() {
        EndianWriter w = new EndianWriter(11);
        w.writeShort(PacketOperations.Unk0x0067.Id);
        w.write(1);
        w.skip(8);
        return w;
    }

    // [004CB3F0]
    static EndianWriter getMove(Warehouse warehouse, int source, int destination) {
        EndianWriter w = new EndianWriter(35);
        w.writeShort(PacketOperations.Warehouse_Move_Item.Id);
        w.write(1); // 0
        encodeItem(w, source, warehouse.getItem(source)); // 1
        encodeItem(w, destination, warehouse.getItem(destination)); // 17
        return w;
    }

    /**
     * Must be sent; the client waits for an answer to every move
     */
    // [004CB3F0]
    static EndianWriter getMoveFailed() {
        EndianWriter w = new EndianWriter(35);
        w.writeShort(PacketOperations.Warehouse_Move_Item.Id);
        w.skip(33);
        return w;
    }

    /**
     * Allows the character to open the warehouse, no body
     */
    // [004C7AD0]
    static EndianWriter getUnlock() {
        EndianWriter w = new EndianWriter(2);
        w.writeShort(PacketOperations.Unk0x00B0.Id);
        return w;
    }

    // [004CCEB0]
    static EndianWriter getBagCounts(Player player, Warehouse warehouse) {
        EndianWriter w = new EndianWriter(5);
        w.writeShort(PacketOperations.Unk0x010D.Id);
        w.write(player.getStorage().get(StorageType.Equip).getBags()); // 0
        w.write(player.getStorage().get(StorageType.Item).getBags()); // 1
        w.write(warehouse.getBags()); // 2
        return w;
    }

    static String describe(Warehouse warehouse) {
        StringBuilder sb = new StringBuilder();
        sb.append(warehouse.getBags()).append(" bags, ").append(warehouse.getMoney()).append(" zed");
        for (Map.Entry<Integer, Item> e : warehouse.getItems().entrySet()) {
            sb.append(", ").append(e.getKey()).append(": ").append(e.getValue().getId()).append(" x").append(e.getValue().getQuantity());
        }
        return sb.toString();
    }
}
