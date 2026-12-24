package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.packet.accessor.EndianWriter;

/**
 * An item in the cash inventory or a cash equip slot
 */
public class CashItem extends Item {

    /**
     * Seconds of each duration type, where 0 never expires
     */
    // [005D3900]
    private static final int[] DURATIONS = {0, 86400, 7 * 86400, 30 * 86400, 90 * 86400, 1800, 3600, 3 * 3600, 6 * 3600};

    private final byte duration;
    private final int startTime;

    public CashItem(short id, int quantity, byte duration, int startTime) {
        super(id, quantity);
        if (!isDuration(duration)) {
            throw new IllegalArgumentException("invalid duration type: " + duration);
        }
        this.duration = duration;
        this.startTime = startTime;
    }

    public CashItem(CashItem item, int quantity) {
        this(item.getId(), quantity, item.duration, item.startTime);
        setInventorySlot(item.getInventorySlot());
    }

    public static boolean isDuration(int duration) {
        return duration >= 0 && duration < DURATIONS.length;
    }

    public static int now() {
        return (int) (System.currentTimeMillis() / 1000);
    }

    public byte getDuration() {
        return duration;
    }

    public int getStartTime() {
        return startTime;
    }

    public boolean isExpired(int now) {
        return duration != 0 && (long) startTime + DURATIONS[duration] <= now;
    }

    /**
     * 9 bytes
     *
     * @param item null for an empty slot
     */
    // [0050FC50]
    public static void encode(EndianWriter w, CashItem item) {
        w.writeShort(item == null ? 0 : item.getId()); // 0
        w.writeShort(item == null ? 0 : item.getQuantity()); // 2
        encodeTime(w, item); // 4
    }

    /**
     * 5 bytes
     */
    public static void encodeTime(EndianWriter w, CashItem item) {
        w.write(item == null ? 0 : item.duration); // 0
        w.writeInt(item == null ? 0 : item.startTime); // 1
    }
}
