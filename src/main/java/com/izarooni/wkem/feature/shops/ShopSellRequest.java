package com.izarooni.wkem.feature.shops;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

public class ShopSellRequest extends PacketRequest {

    public static final byte Result_Error = 3; // "Normal Error"
    public static final byte Result_WrongNpc = 4; // "This is not the right NPC"
    public static final byte Result_NoItem = 5; // "This item doesn't exist"

    private static final int MaxLines = 10; // size of the shopping cart

    public static class Line {
        final int type, slot, itemID, quantity;

        /**
         * @param type 0 for the equip bag, 1 for the item bag
         */
        public Line(int type, int slot, int itemID, int quantity) {
            this.type = type;
            this.slot = slot;
            this.itemID = itemID;
            this.quantity = quantity;
        }
    }

    private int npcID;
    private List<Line> lines;

    // [004C3B50]
    public static EndianWriter getSellFailed(byte result) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.NPC_Sell_Item.Id);
        w.write(result);
        return w;
    }

    /**
     * What is left in a slot; the response to the sale doesn't change the client's bags
     */
    // [004C4C30]
    private static EndianWriter getSlot(Line line, Item left) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Update_Inventory_Slot.Id);
        w.write(line.type); // 0
        w.write(line.slot); // 1
        w.writeShort(left == null ? 0 : left.getId()); // 2
        w.writeShort(left == null ? 0 : left.getQuantity()); // 4
        return w;
    }

    /**
     * Does not remove anything from the client's bag, see {@link #getSlot}
     *
     * @param zed the player's money after the sale
     */
    // [004C3B50]
    public static EndianWriter getSellSuccess(int zed) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.NPC_Sell_Item.Id);
        w.write(0); // 0 - result
        w.writeInt(zed); // 1
        return w;
    }

    /**
     * Sells either every line or nothing
     *
     * @return the response to send to the player
     */
    public static EndianWriter sell(Player player, int npcID, List<Line> lines) {
        if (ShopFactory.getNearbyShop(player, npcID).isEmpty()) return getSellFailed(Result_WrongNpc);
        if (lines.isEmpty() || lines.size() > MaxLines) return getSellFailed(Result_Error);

        synchronized (PlayerGains.class) {
            HashSet<Integer> slots = new HashSet<>();
            List<Item> items = new ArrayList<>(lines.size());
            long total = 0;
            for (Line line : lines) {
                // the same slot twice would be paid for twice
                if (line.type < 0 || line.type > 1 || line.quantity < 1 || !slots.add(line.type << 8 | line.slot)) {
                    return getSellFailed(Result_Error);
                }
                StorageType type = line.type == 0 ? StorageType.Equip : StorageType.Item;
                Optional<Item> first = player.getStorage().get(type)
                        .findItem(i -> (i.getInventorySlot() & 0xFF) == line.slot).findFirst();
                if (!first.isPresent() || first.get().getId() != (short) line.itemID
                        || first.get().getQuantity() < line.quantity) {
                    return getSellFailed(Result_NoItem);
                }
                Item item = first.get();
                if (!ShopFactory.isSellable(item.getTemplate())) return getSellFailed(Result_Error);
                items.add(item);
                total += (long) ShopFactory.getSellPrice(item.getTemplate()) * line.quantity;
            }
            if (player.getZed() + total > Integer.MAX_VALUE) return getSellFailed(Result_Error);
            if (!PlayerGains.gainZed(player, (int) total)) return getSellFailed(Result_Error);

            // PlayerGains.takeItem can't choose the slot, but equips with the same id may have different stats
            for (int i = 0; i < items.size(); i++) {
                Line line = lines.get(i);
                Item item = items.get(i);
                boolean all = item.getQuantity() == line.quantity;
                if (all) player.getStorage().get(line.type == 0 ? StorageType.Equip : StorageType.Item).removeItem(item);
                else item.setQuantity(item.getQuantity() - line.quantity);
                if (player.getUser() != null) player.getUser().sendPacket(getSlot(line, all ? null : item));
            }
            return getSellSuccess(player.getZed());
        }
    }

    // [0051C7E0]
    @Override
    public boolean process(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF; // 0
        int count = reader.readByte() & 0xFF; // 2
        if (count < 1 || count > MaxLines || reader.available() < count * 6) {
            getLogger().warn("Invalid sell request from {}: {}", getUser().getPlayer(), reader);
            return false;
        }
        lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) { // 3
            // 6 bytes
            lines.add(new Line(
                    reader.readByte() & 0xFF, // 0 - bag
                    reader.readByte() & 0xFF, // 1 - slot
                    reader.readShort() & 0xFFFF, // 2
                    reader.readShort() & 0xFFFF)); // 4
        }
        // int16 - object id of the npc, or 999 if the client can't find it [00416A90]
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        getUser().sendPacket(sell(player, npcID, lines));
    }
}
