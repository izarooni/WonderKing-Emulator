package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Contents of an account's warehouse as seen by one logged-in character. Every operation either completes on both
 * sides or changes nothing. Callers must hold the {@link PlayerGains} class lock, which also covers saving.
 */
class Warehouse {

    static final int SlotsPerBag = 20;
    static final int MaxBags = 5; // the client has room for 100 slots [00446B10]

    private final TreeMap<Integer, Item> items = new TreeMap<>();
    private int money;
    private int bags = 1;
    private long revision;

    /**
     * Clears and refills the contents from the database, does not count as a change
     */
    void reset(int bags, int money, Map<Integer, Item> contents) {
        this.bags = Math.max(1, Math.min(MaxBags, bags));
        this.money = money;
        items.clear();
        items.putAll(contents);
    }

    Map<Integer, Item> getItems() {
        return Collections.unmodifiableMap(items);
    }

    Item getItem(int slot) {
        return items.get(slot);
    }

    int getMoney() {
        return money;
    }

    int getBags() {
        return bags;
    }

    /**
     * @return a number that increases with every change
     */
    long getRevision() {
        return revision;
    }

    boolean isSlot(int slot) {
        return slot >= 0 && slot < bags * SlotsPerBag;
    }

    boolean addBag() {
        if (bags >= MaxBags) return false;
        bags++;
        revision++;
        return true;
    }

    static StorageType inventoryOf(int inventory) {
        return inventory == 0 ? StorageType.Equip : inventory == 1 ? StorageType.Item : null;
    }

    static Item findItem(Storage storage, int slot) {
        return storage.findItem(i -> i.getInventorySlot() == slot).findFirst().orElse(null);
    }

    boolean deposit(Player player, int inventory, int inventorySlot, short itemID, int quantity, int slot) {
        StorageType type = inventoryOf(inventory);
        if (type == null || quantity < 1 || !isSlot(slot)) return false;
        ItemRules rules = ItemRules.get(itemID);
        // sets (category 6) are kept with the other items but couldn't be taken out again
        if (rules == null || !rules.isStorable() || rules.getInventory() != type) return false;

        Storage storage = player.getStorage().get(type);
        Item item = findItem(storage, inventorySlot);
        if (item == null || item.getId() != itemID || item.getQuantity() < quantity) return false;
        // "Gacha items cannot be inserted into a warehouse." [00537E50]
        if (WarehousePackets.getStats(item)[1] > 10) return false;

        Item existing = items.get(slot);
        if (!fits(existing, item, quantity, rules)) return false;

        boolean all = item.getQuantity() == quantity;
        // the same object is stored so nothing that belongs to it is lost
        Item moved = all ? item : copy(item, quantity);
        if (all) {
            if (storage.removeItem(item) != item) {
                throw new IllegalStateException("inventory slot " + inventorySlot + " does not hold " + itemID);
            }
        } else {
            item.setQuantity(item.getQuantity() - quantity);
        }
        if (existing == null) items.put(slot, moved);
        else existing.setQuantity(existing.getQuantity() + quantity);
        revision++;
        return true;
    }

    boolean withdraw(Player player, int slot, short itemID, int quantity, int inventory, int inventorySlot) {
        StorageType type = inventoryOf(inventory);
        if (type == null || quantity < 1) return false;
        Item item = items.get(slot);
        if (item == null || item.getId() != itemID || item.getQuantity() < quantity) return false;
        ItemRules rules = ItemRules.get(itemID);
        if (rules == null || rules.getInventory() != type) return false;

        Storage storage = player.getStorage().get(type);
        if (inventorySlot < 0 || inventorySlot >= storage.getCapacity()) return false;
        Item existing = findItem(storage, inventorySlot);
        if (!fits(existing, item, quantity, rules)) return false;

        boolean all = item.getQuantity() == quantity;
        if (existing == null) {
            if (storage.getItems().size() >= storage.getCapacity()) return false;
            storage.putItem((byte) inventorySlot, all ? item : copy(item, quantity));
        } else {
            existing.setQuantity(existing.getQuantity() + quantity);
        }
        if (all) items.remove(slot);
        else item.setQuantity(item.getQuantity() - quantity);
        revision++;
        return true;
    }

    /**
     * Stacks onto the same item, otherwise swaps
     */
    boolean move(int source, short itemID, int destination) {
        if (!isSlot(source) || !isSlot(destination) || source == destination) return false;
        Item item = items.get(source);
        if (item == null || item.getId() != itemID) return false;
        Item other = items.get(destination);

        int max = ItemRules.get(itemID) == null ? 1 : ItemRules.get(itemID).getMaxStack();
        if (other != null && canStack(item, other) && other.getQuantity() < max) {
            int n = Math.min(item.getQuantity(), max - other.getQuantity());
            other.setQuantity(other.getQuantity() + n);
            if (n == item.getQuantity()) items.remove(source);
            else item.setQuantity(item.getQuantity() - n);
        } else {
            items.put(destination, item);
            if (other == null) items.remove(source);
            else items.put(source, other);
        }
        revision++;
        return true;
    }

    boolean depositMoney(Player player, int amount) {
        if (amount < 1 || (long) money + amount > Integer.MAX_VALUE) return false;
        if (!PlayerGains.gainZed(player, -amount)) return false;
        money += amount;
        revision++;
        return true;
    }

    boolean withdrawMoney(Player player, int amount) {
        if (amount < 1 || amount > money) return false;
        if (!PlayerGains.gainZed(player, amount)) return false;
        money -= amount;
        revision++;
        return true;
    }

    private static boolean fits(Item existing, Item item, int quantity, ItemRules rules) {
        if (existing != null && !canStack(existing, item)) return false;
        return (long) (existing == null ? 0 : existing.getQuantity()) + quantity <= rules.getMaxStack();
    }

    private static boolean canStack(Item a, Item b) {
        return a.getId() == b.getId() && Arrays.equals(WarehousePackets.getStats(a), WarehousePackets.getStats(b));
    }

    private static Item copy(Item item, int quantity) {
        Item copy = new Item(item.getId(), quantity);
        WarehousePackets.setStats(copy, WarehousePackets.getStats(item));
        return copy;
    }
}
