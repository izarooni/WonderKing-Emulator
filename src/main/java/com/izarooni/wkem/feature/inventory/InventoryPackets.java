package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.ItemStats;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

/**
 * An empty slot is written as item 0 with quantity 0
 */
public class InventoryPackets {

    /** the client copies the entries of a gain packet to a 960 byte buffer [00448310] */
    public static final int MaxGainEntries = 60;

    private InventoryPackets() {
    }

    /**
     * @return 0 for the equipment tab, 1 for the item tab
     */
    public static int tabOf(StorageType type) {
        switch (type) {
            case Equip:
                return 0;
            case Item:
                return 1;
            default:
                throw new IllegalArgumentException("not an inventory tab: " + type);
        }
    }

    // 17 bytes
    private static void encodeSlot(EndianWriter w, int tab, int slot, Item item) {
        w.write(tab); // 0
        w.write(slot); // 1
        w.writeShort(item == null ? 0 : item.getId()); // 2
        w.writeShort(item == null ? 0 : item.getQuantity()); // 4
        ItemStats.encode(w, item); // 6
    }

    // 15 bytes; equipped items have no quantity
    private static void encodeEquipped(EndianWriter w, boolean cash, int slotNo, Item item) {
        w.write(cash ? 1 : 0); // 0
        w.write(slotNo); // 1
        w.writeShort(item == null ? 0 : item.getId()); // 2
        ItemStats.encode(w, item); // 4
    }

    /**
     * Every item request has to be answered: the client ignores further ones until then (dword_915EF8). For equip,
     * unequip, drop and use this also shows a failure message
     */
    public static EndianWriter getFailed(PacketOperations op) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(op.Id);
        w.write(0);
        return w;
    }

    // [004C2D70] 35 bytes; the client uses the tab of the second slot for both
    public static EndianWriter getMove(Storage storage, int src, int dst) {
        int tab = tabOf(storage.getType());
        EndianWriter w = new EndianWriter(37);
        w.writeShort(PacketOperations.Item_Move.Id);
        w.write(1); // 0
        encodeSlot(w, tab, src, storage.getItem(src)); // 1
        encodeSlot(w, tab, dst, storage.getItem(dst)); // 18
        return w;
    }

    // [004C2E40] 33 bytes
    public static EndianWriter getEquip(int slot, Item inSlot, boolean cash, int slotNo, Item equipped) {
        EndianWriter w = new EndianWriter(35);
        w.writeShort(PacketOperations.Item_Equip.Id);
        w.write(1); // 0
        encodeSlot(w, 0, slot, inSlot); // 1
        encodeEquipped(w, cash, slotNo, equipped); // 18
        return w;
    }

    // [004C2F90] 33 bytes
    public static EndianWriter getUnequip(boolean cash, int slotNo, Item equipped, int slot, Item inSlot) {
        EndianWriter w = new EndianWriter(35);
        w.writeShort(PacketOperations.Item_Unequip.Id);
        w.write(1); // 0
        encodeEquipped(w, cash, slotNo, equipped); // 1
        encodeSlot(w, 0, slot, inSlot); // 16
        return w;
    }

    // [004C30E0] 18 bytes; what is left in the slot
    public static EndianWriter getDrop(int tab, int slot, Item left) {
        EndianWriter w = new EndianWriter(20);
        w.writeShort(PacketOperations.Item_Drop.Id);
        w.write(1); // 0
        encodeSlot(w, tab, slot, left); // 1
        return w;
    }

    // [004C30E0] 18 bytes
    public static EndianWriter getDropMoney(int zed) {
        EndianWriter w = new EndianWriter(20);
        w.writeShort(PacketOperations.Item_Drop.Id);
        w.write(1); // 0
        w.writeShort(0); // 1
        w.writeShort(PlayerItems.ZedItemID); // 3
        w.writeInt(zed); // 5 - what the player has left
        w.skip(9);
        return w;
    }

    // [004C3230] 15 bytes; changes an item while it is equipped
    public static EndianWriter getEquippedUpdate(int slotNo, Item item) {
        EndianWriter w = new EndianWriter(17);
        w.writeShort(PacketOperations.Unk0x0039.Id);
        w.write(1); // 0
        w.write(slotNo); // 1
        w.writeShort(item == null ? 0 : item.getId()); // 2
        ItemStats.encode(w, item); // 4
        return w;
    }

    // [004D0AF0] 7 bytes; what is left in the slot
    public static EndianWriter getUse(int tab, int slot, Item left) {
        EndianWriter w = new EndianWriter(9);
        w.writeShort(PacketOperations.Inventory_Update.Id);
        w.write(1); // 0
        w.write(tab); // 1
        w.write(slot); // 2
        w.writeShort(left == null ? 0 : left.getId()); // 3
        w.writeShort(left == null ? 0 : left.getQuantity()); // 5
        return w;
    }

    // [004C4C30] 6 bytes; silent, item stats are not changed
    public static EndianWriter getSlot(Storage storage, int slot) {
        Item item = storage.getItem(slot);
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Update_Inventory_Slot.Id);
        w.write(tabOf(storage.getType())); // 0
        w.write(slot); // 1
        w.writeShort(item == null ? 0 : item.getId()); // 2
        w.writeShort(item == null ? 0 : item.getQuantity()); // 4
        return w;
    }

    // [00448310] plays the pickup sound; also overwrites the money shown by the client
    public static EndianWriter getGain(Player player, Storage storage, List<Byte> slots) {
        if (slots.size() > MaxGainEntries) throw new IllegalArgumentException("too many slots");
        EndianWriter w = new EndianWriter(10 + (slots.size() * 16));
        w.writeShort(PacketOperations.Item_Pickup.Id);
        w.write(0); // 0
        w.write(0); // 1 - 0: inventory slots, 1: remove from ground, otherwise: chat message
        w.write(tabOf(storage.getType())); // 2
        w.write(slots.size()); // 3
        for (byte slot : slots) { // 4
            Item item = storage.getItem(slot);
            w.write(slot);
            w.writeShort(item == null ? 0 : item.getId());
            w.writeShort(item == null ? 0 : item.getQuantity());
            ItemStats.encode(w, item);
        }
        w.writeInt(player.getZed());
        return w;
    }

    // [004C3B50] 5 bytes; the answer to selling an item, which is also the only silent way to change the money
    public static EndianWriter getMoney(Player player) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.NPC_Sell_Item.Id);
        w.write(0); // 0
        w.writeInt(player.getZed()); // 1
        return w;
    }

    // [004CCEB0] 3 bytes
    public static EndianWriter getBags(Player player) {
        EndianWriter w = new EndianWriter(5);
        w.writeShort(PacketOperations.Unk0x010D.Id);
        w.write(player.getStorage().get(StorageType.Equip).getBags()); // 0
        w.write(player.getStorage().get(StorageType.Item).getBags()); // 1
        w.write(player.getStorage().get(StorageType.Warehouse).getBags()); // 2
        return w;
    }

    // [004CADA0] 3 bytes
    public static EndianWriter getDestroy(int tab, int slot) {
        EndianWriter w = new EndianWriter(5);
        w.writeShort(PacketOperations.Unk0x00EA.Id);
        w.write(1); // 0
        w.write(tab); // 1
        w.write(slot); // 2
        return w;
    }

    // [004D2C70] 2 bytes + 10 per slot
    public static EndianWriter getCashSlots(Storage storage, List<Byte> slots) {
        EndianWriter w = new EndianWriter(4 + (slots.size() * 10));
        w.writeShort(PacketOperations.Cash_ItemUse.Id);
        w.write(0); // 0
        w.write(slots.size()); // 1
        for (byte slot : slots) { // 2
            Item item = storage.getItem(slot);
            w.write(slot);
            w.writeShort(item == null ? 0 : item.getId());
            w.writeShort(item == null ? 0 : item.getQuantity());
            w.write(0); // unknown
            w.writeInt(0); // unknown
        }
        return w;
    }
}
