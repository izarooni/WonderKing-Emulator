package com.izarooni.wkem.life.meta.storage;

import com.izarooni.wkem.packet.accessor.EndianWriter;

import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * @author izarooni
 */
public class Storage {

    public static final int BagSize = 20;
    /** the client has room for 100 slots in each tab [00446B10] */
    public static final int MaxBags = 5;

    private final StorageType type;
    // other threads encode the equipped items while they are changed
    private final ConcurrentHashMap<Byte, Item> items;
    private short capacity;
    private byte bags;

    public Storage(StorageType type, short capacity, byte bags) {
        this.type = type;
        this.capacity = capacity;
        this.bags = bags;
        items = new ConcurrentHashMap<>(20);
    }

    public void encodeItemIDs(EndianWriter w, int count) {
        for (byte i = 0; i < count; i++) {
            Item item = items.get(i);
            if (item != null) w.writeShort(item.getId());
            else w.writeShort(0);
        }
    }

    /**
     * 40 + (11 * count) bytes for a count of 20
     */
    public void encodeItemStats(EndianWriter w, int count) {
        encodeItemIDs(w, count);
        for (byte i = 0; i < count; i++) {
            ItemStats.encode(w, items.get(i));
        }
    }

    /**
     * 300 bytes per bag: 20 item ids, 20 quantities, 20 item stats [00512D10]. The amount of bags is not included
     * because the client expects those of both inventory tabs before the first bag [00446B10]
     */
    public void encodeBags(EndianWriter w) {
        for (int bag = 0; bag < bags; bag++) {
            final int start = BagSize * bag, end = start + BagSize;
            for (int key = start; key < end; key++) {
                Item item = items.get((byte) key);
                w.writeShort(item == null ? 0 : item.getId());
            }
            for (int key = start; key < end; key++) {
                Item item = items.get((byte) key);
                w.writeShort(item == null ? 0 : item.getQuantity());
            }
            for (int key = start; key < end; key++) {
                ItemStats.encode(w, items.get((byte) key));
            }
        }
    }

    public byte getFirstAvailableSlot() {
        for (byte i = 0; i < capacity; i++) {
            if (!items.containsKey(i)) return i;
        }
        return -1;
    }

    /**
     * @return null if the slot is empty
     */
    public Item getItem(int slot) {
        return items.get((byte) slot);
    }

    public Collection<Item> getItems() {
        return Collections.unmodifiableCollection(items.values());
    }

    public void forEach(Consumer<Item> c) {
        items.values().forEach(c);
    }

    public Stream<Item> findItem(Predicate<Item> p) {
        return items.values().stream().filter(p);
    }

    /**
     * @param dst  destination slot in the Map
     * @param item item object to store
     * @return previous item in the specified index if one exists
     */
    public Item putItem(byte dst, Item item) {
        if (dst < 0 || (items.size() >= capacity && !items.containsKey(dst))) {
            throw new IndexOutOfBoundsException(String.format("Can't put more than %d items", capacity));
        }
        item.setInventorySlot(dst);
        item.setStorageType(type);
        return items.put(dst, item);
    }

    public Item equipItem(Item item) {
        return putItem((byte) item.getTemplate().slotNo, item);
    }

    public Item removeItem(Item item) {
        if (type == StorageType.Equipped) {
            return items.remove((byte) item.getTemplate().slotNo);
        } else {
            return items.remove(item.getInventorySlot());
        }
    }

    public short getCapacity() {
        return capacity;
    }

    public void setCapacity(short capacity) {
        this.capacity = capacity;
    }

    public StorageType getType() {
        return type;
    }

    public byte getBags() {
        return bags;
    }

    public void setBags(byte bags) {
        if (bags < 1 || bags > MaxBags) throw new IllegalArgumentException("invalid amount of bags: " + bags);
        this.bags = bags;
        this.capacity = (short) (bags * BagSize);
    }
}
