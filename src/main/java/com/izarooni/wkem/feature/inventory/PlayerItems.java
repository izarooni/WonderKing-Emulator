package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.cashshop.CashShop;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/**
 * What {@link PlayerGains} is made of. PlayerGains.class is the lock for the items and money of every player: hold it
 * around several calls that must happen together. Every other lock is taken after
 * this one: that of a player, then those of cash accounts, books, maps and drops
 */
public class PlayerItems {

    /** this item stands for money in drop and pickup packets [004C30E0] */
    public static final short ZedItemID = 435;
    /** entries of a cash inventory packet are copied to a 100 byte buffer [004D2C70] */
    private static final int MaxCashEntries = 10;

    private PlayerItems() {
    }

    /**
     * @return true if the entire quantity fits
     */
    public static boolean canHold(Player player, short itemID, int quantity) {
        TemplateItem template = ItemFactory.getBaseItem(itemID);
        if (template == null || quantity < 1) return false;
        synchronized (PlayerGains.class) {
            if (Item.getHomeStorage(template) == StorageType.Cash) return CashShop.canHold(player, itemID, quantity);
            return plan(player.getStorage().get(Item.getHomeStorage(template)), new Item(itemID, quantity)) != null;
        }
    }

    /**
     * Gives a copy of the item, including its stats
     *
     * @return false, changing nothing, if there is not enough space
     */
    public static boolean give(Player player, Item item) {
        if (item.getQuantity() < 1) return false;
        synchronized (PlayerGains.class) {
            if (item.getId() == ZedItemID) return PlayerGains.gainZed(player, item.getQuantity());
            // cash items are written to the database at once, everything else when the player is saved
            if (Item.getHomeStorage(item.getTemplate()) == StorageType.Cash) {
                return CashShop.giveItem(player, item.getId(), item.getQuantity(), (byte) 0);
            }

            Storage storage = player.getStorage().get(Item.getHomeStorage(item.getTemplate()));
            List<Byte> slots = add(storage, item);
            if (slots == null) return false;
            sendGain(player, storage, slots);
            return true;
        }
    }

    /**
     * Adds a copy of the item, including its stats, without telling the client
     *
     * @return the changed slots or null, changing nothing, if there is not enough space
     */
    public static List<Byte> add(Storage storage, Item item) {
        TreeMap<Byte, Integer> plan = plan(storage, item);
        if (plan == null) return null;
        for (java.util.Map.Entry<Byte, Integer> e : plan.entrySet()) {
            Item stack = storage.getItem(e.getKey());
            if (stack == null) storage.putItem(e.getKey(), item.copy(e.getValue()));
            else stack.setQuantity(stack.getQuantity() + e.getValue());
        }
        return new ArrayList<>(plan.keySet());
    }

    /**
     * @return the quantity to add to each slot, stacks of the same item first, or null if it doesn't fit
     */
    private static TreeMap<Byte, Integer> plan(Storage storage, Item item) {
        TreeMap<Byte, Integer> plan = new TreeMap<>();
        int max = item.getMaxStack(), left = item.getQuantity();
        if (max > 1 && item.getStats().isPlain()) {
            for (int i = 0; i < storage.getCapacity() && left > 0; i++) {
                Item stack = storage.getItem(i);
                if (stack == null || !canStack(stack, item) || stack.getQuantity() >= max) continue;
                int n = Math.min(left, max - stack.getQuantity());
                plan.put((byte) i, n);
                left -= n;
            }
        }
        for (int i = 0; i < storage.getCapacity() && left > 0; i++) {
            if (storage.getItem(i) != null) continue;
            int n = Math.min(left, max);
            plan.put((byte) i, n);
            left -= n;
        }
        return left > 0 ? null : plan;
    }

    public static boolean canStack(Item a, Item b) {
        return a.getId() == b.getId() && a.getMaxStack() > 1 && a.getStats().isPlain() && b.getStats().isPlain();
    }

    /**
     * Equipped items don't count
     */
    public static int count(Player player, short itemID) {
        TemplateItem template = ItemFactory.getBaseItem(itemID);
        if (template == null) return 0;
        synchronized (PlayerGains.class) {
            return player.getStorage().get(Item.getHomeStorage(template))
                    .findItem(i -> i.getId() == itemID).mapToInt(Item::getQuantity).sum();
        }
    }

    /**
     * @return false, changing nothing, if the player has fewer than the quantity
     */
    public static boolean take(Player player, short itemID, int quantity) {
        if (quantity < 1) return false;
        synchronized (PlayerGains.class) {
            if (count(player, itemID) < quantity) return false;
            Storage storage = player.getStorage().get(Item.getHomeStorage(ItemFactory.getBaseItem(itemID)));
            if (storage.getType() == StorageType.Cash) return CashShop.takeItem(player, itemID, quantity);
            List<Byte> changed = new ArrayList<>();
            for (int i = 0; i < storage.getCapacity() && quantity > 0; i++) {
                Item item = storage.getItem(i);
                if (item == null || item.getId() != itemID) continue;
                int n = Math.min(quantity, item.getQuantity());
                remove(storage, item, n);
                quantity -= n;
                changed.add((byte) i);
            }
            sendSlots(player, storage, changed);
            return true;
        }
    }

    /**
     * Takes from one slot, for requests in which the player chose it. The values may come straight from a packet
     *
     * @param notify false if the caller answers the request with the new content of the slot
     * @return what was taken, stats included, or null, changing nothing, if the slot doesn't hold that much of the item
     */
    public static Item takeFrom(Player player, StorageType type, int slot, short itemID, int quantity, boolean notify) {
        synchronized (PlayerGains.class) {
            Storage storage = player.getStorage().get(type);
            Item item = find(storage, slot, itemID);
            if (item == null || quantity < 1 || quantity > item.getQuantity()) return null;
            Item taken = item.copy(quantity);
            remove(storage, item, quantity);
            if (notify) sendSlots(player, storage, Collections.singletonList((byte) slot));
            return taken;
        }
    }

    /**
     * @return the item in the slot, or null if the slot doesn't exist, is empty or holds another item
     */
    public static Item find(Storage storage, int slot, short itemID) {
        if (slot < 0 || slot >= storage.getCapacity()) return null;
        Item item = storage.getItem(slot);
        return item != null && item.getId() == itemID ? item : null;
    }

    public static void remove(Storage storage, Item item, int quantity) {
        if (item.getQuantity() == quantity) storage.removeItem(item);
        else item.setQuantity(item.getQuantity() - quantity);
    }

    /**
     * Merges stacks and closes gaps. The client has no request for this
     */
    public static void sort(Player player, StorageType type) {
        synchronized (PlayerGains.class) {
            Storage storage = player.getStorage().get(type);
            List<Item> items = new ArrayList<>(storage.getItems());
            items.sort(Comparator.comparingLong((Item i) -> i.getTemplate().itemTypeId)
                    .thenComparingInt(Item::getId).thenComparingInt(Item::getInventorySlot));
            List<Byte> slots = new ArrayList<>();
            for (Item i : items) slots.add(i.getInventorySlot());
            items.forEach(storage::removeItem);

            byte next = 0;
            Item last = null;
            for (Item item : items) {
                if (last != null && canStack(last, item)) {
                    int n = Math.max(0, Math.min(item.getQuantity(), item.getMaxStack() - last.getQuantity()));
                    last.setQuantity(last.getQuantity() + n);
                    item.setQuantity(item.getQuantity() - n);
                    if (item.getQuantity() == 0) continue;
                }
                if (!slots.contains(next)) slots.add(next);
                storage.putItem(next++, last = item);
            }
            sendGain(player, storage, slots);
        }
    }

    /**
     * @return false if the client can't show another bag
     */
    public static boolean addBag(Player player, StorageType type) {
        synchronized (PlayerGains.class) {
            Storage storage = player.getStorage().get(type);
            if (storage.getBags() >= Storage.MaxBags) return false;
            storage.setBags((byte) (storage.getBags() + 1));
            send(player, InventoryPackets.getBags(player));
            return true;
        }
    }

    /**
     * To be called after anything changed in {@link StorageType#Equipped} or {@link StorageType#EquippedCash}
     */
    public static void equippedChanged(Player player) {
        player.recalculate();
        send(player, GamePacketCreator.getPlayerUpdateLocalStats(player));
        Map map = player.getMap();
        if (map != null) map.sendPacket(GamePacketCreator.getRemotePlayerUpdateAvatar(player));
    }

    private static void sendGain(Player player, Storage storage, List<Byte> slots) {
        if (isInventoryTab(storage)) {
            for (int i = 0; i < slots.size(); i += InventoryPackets.MaxGainEntries) {
                send(player, InventoryPackets.getGain(player, storage, slots.subList(i, Math.min(slots.size(), i + InventoryPackets.MaxGainEntries))));
            }
        } else {
            sendSlots(player, storage, slots);
        }
    }

    public static void sendSlots(Player player, Storage storage, List<Byte> slots) {
        if (isInventoryTab(storage)) {
            for (byte slot : slots) send(player, InventoryPackets.getSlot(storage, slot));
        } else if (storage.getType() == StorageType.Cash) {
            for (int i = 0; i < slots.size(); i += MaxCashEntries) {
                send(player, InventoryPackets.getCashSlots(storage, slots.subList(i, Math.min(slots.size(), i + MaxCashEntries))));
            }
        }
    }

    private static boolean isInventoryTab(Storage storage) {
        return storage.getType() == StorageType.Equip || storage.getType() == StorageType.Item;
    }

    static void send(Player player, EndianWriter w) {
        if (player.getUser() != null) player.getUser().sendPacket(w);
    }
}
