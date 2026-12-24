package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;

import java.util.Arrays;

/**
 * What one side of a trade gives. The items stay in the inventory, where their owner can still use or drop them, so this
 * only names them and has to be compared with the inventory again before it is handed over.
 */
class TradeOffer {

    static final int Slots = 8;
    /** slot number that stands for the money */
    static final int ZedSlot = 8;
    /** the most the client lets a player enter [0051FFB0] */
    static final int MaxZed = 10_000_000;

    static class Entry {
        final StorageType type;
        final int slot;
        final Item item; // a copy with the offered quantity

        Entry(StorageType type, int slot, Item item) {
            this.type = type;
            this.slot = slot;
            this.item = item;
        }
    }

    final Player player;
    final Entry[] entries = new Entry[Slots];
    int zed;
    boolean confirmed;

    TradeOffer(Player player) {
        this.player = player;
    }

    boolean contains(StorageType type, int slot) {
        for (Entry e : entries) {
            if (e != null && e.type == type && e.slot == slot) return true;
        }
        return false;
    }

    /**
     * Takes the offered items out of a copy of the inventory
     *
     * @return false if they are not there anymore, exactly as the other player saw them
     */
    boolean removeFrom(Storage equip, Storage item) {
        for (Entry e : entries) {
            if (e == null) continue;
            Storage storage = e.type == StorageType.Equip ? equip : item;
            Item found = PlayerItems.find(storage, e.slot, e.item.getId());
            if (found == null || found.getQuantity() < e.item.getQuantity() || !sameStats(found, e.item)) return false;
            PlayerItems.remove(storage, found, e.item.getQuantity());
        }
        return true;
    }

    /**
     * Puts the offered items into a copy of the inventory of the other player
     *
     * @return false if they don't fit
     */
    boolean addTo(Storage equip, Storage item) {
        for (Entry e : entries) {
            if (e == null) continue;
            Storage storage = Item.getHomeStorage(e.item.getTemplate()) == StorageType.Equip ? equip : item;
            if (PlayerItems.add(storage, e.item) == null) return false;
        }
        return true;
    }

    static boolean sameStats(Item a, Item b) {
        return Arrays.equals(encodeStats(a), encodeStats(b));
    }

    private static byte[] encodeStats(Item item) {
        EndianWriter w = new EndianWriter();
        item.getStats().encode(w);
        return w.array();
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(player.getUsername()).append(": ").append(zed).append(" zed");
        for (Entry e : entries) {
            if (e != null) sb.append(", ").append(e.item.getId()).append(" x").append(e.item.getQuantity());
        }
        return confirmed ? sb.append(" (confirmed)").toString() : sb.toString();
    }
}
