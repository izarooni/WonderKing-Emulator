package com.izarooni.wkem.feature.shops;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The client sends one request per line of the shopping cart, after the {@link ShopSellRequest} if there is one
 */
public class ShopBuyRequest extends PacketRequest {

    public static final byte Result_NoSpace = 1; // "Not enough inventory space"
    public static final byte Result_NoMoney = 2; // "Insufficient funds"
    public static final byte Result_Error = 3; // "Normal Error"
    public static final byte Result_WrongNpc = 4; // "This is not the right NPC"

    /**
     * The client copies the slots to a buffer on its stack without checking the count
     */
    private static final int MaxSlots = 60;

    private int npcID, index, itemID, quantity;

    // [004C38F0]
    public static EndianWriter getBuyFailed(byte result) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.NPC_Buy_Item.Id);
        w.write(result);
        return w;
    }

    /**
     * @param type  0 for the equip bag, 1 for the item bag
     * @param items new content of every slot that changed
     * @param zed   the player's money after the purchase
     */
    // [004C38F0]
    public static EndianWriter getBuySuccess(int type, List<Item> items, int zed) {
        if (items.size() > MaxSlots) throw new IllegalArgumentException("too many slots: " + items.size());
        EndianWriter w = new EndianWriter(9 + items.size() * 16);
        w.writeShort(PacketOperations.NPC_Buy_Item.Id);
        w.write(0); // 0 - result
        w.write(type); // 1
        w.write(items.size()); // 2
        for (Item item : items) { // 3
            // 16 bytes
            w.write(item.getInventorySlot()); // 0
            w.writeShort(item.getId()); // 1
            w.writeShort(item.getQuantity()); // 3
            // 5 - level, rarity, add options 1 to 3
            // 10 - options 1 to 3 (int16)
            // always 0 for a new item; ignored for the item bag
            w.skip(11);
        }
        w.writeInt(zed);
        return w;
    }

    /**
     * @return the response to send to the player
     */
    public static EndianWriter buy(Player player, int npcID, int index, int itemID, int quantity) {
        List<ShopItem> shop = ShopFactory.getNearbyShop(player, npcID);
        if (shop.isEmpty()) return getBuyFailed(Result_WrongNpc);
        if (index < 0 || index >= shop.size()) return getBuyFailed(Result_Error);

        ShopItem line = shop.get(index);
        if (line.id != itemID || quantity < 1 || quantity > line.getMaxQuantity()) {
            return getBuyFailed(Result_Error);
        }
        long total = (long) line.price * quantity;

        // held for the whole purchase so that a concurrent request can't spend the same money
        synchronized (PlayerGains.class) {
            if (total > player.getZed()) return getBuyFailed(Result_NoMoney);

            HashMap<Byte, Long> equips = getContents(player, StorageType.Equip);
            HashMap<Byte, Long> items = getContents(player, StorageType.Item);
            if (!PlayerGains.giveItem(player, (short) line.id, line.bundle * quantity)) {
                return getBuyFailed(Result_NoSpace);
            }
            if (!PlayerGains.gainZed(player, (int) -total)) {
                throw new IllegalStateException("purchase was given but not paid for: " + player + " " + line);
            }

            List<Item> changes = getChanges(player, StorageType.Equip, equips);
            int type = 0;
            if (changes.isEmpty()) {
                changes = getChanges(player, StorageType.Item, items);
                type = 1;
            }
            if (changes.size() > MaxSlots) changes = Collections.emptyList();
            return getBuySuccess(type, changes, player.getZed());
        }
    }

    private static long encode(Item item) {
        return ((long) item.getId() << 32) | item.getQuantity();
    }

    private static HashMap<Byte, Long> getContents(Player player, StorageType type) {
        HashMap<Byte, Long> contents = new HashMap<>();
        player.getStorage().get(type).forEach(i -> contents.put(i.getInventorySlot(), encode(i)));
        return contents;
    }

    private static List<Item> getChanges(Player player, StorageType type, Map<Byte, Long> before) {
        List<Item> changes = new ArrayList<>();
        Storage storage = player.getStorage().get(type);
        storage.forEach(i -> {
            Long previous = before.get(i.getInventorySlot());
            if (previous == null || previous != encode(i)) changes.add(i);
        });
        return changes;
    }

    // [0051C7E0]
    @Override
    public boolean process(EndianReader reader) {
        npcID = reader.readShort() & 0xFFFF; // 0
        index = reader.readShort() & 0xFFFF; // 2 - position in the stock
        itemID = reader.readShort() & 0xFFFF; // 4
        quantity = reader.readShort() & 0xFFFF; // 6 - number of bundles
        reader.readShort(); // 8 - object id of the npc, or 999 if the client can't find it [00416A90]
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        getUser().sendPacket(buy(player, npcID, index, itemID, quantity));
    }
}
