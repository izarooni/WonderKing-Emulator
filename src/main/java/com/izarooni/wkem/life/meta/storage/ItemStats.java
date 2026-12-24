package com.izarooni.wkem.life.meta.storage;

import com.izarooni.wkem.packet.accessor.EndianWriter;

/**
 * The part of an item that differs between two items of the same id. 11 bytes [00512D10]
 */
public class ItemStats {

    public static final int Size = 11;

    private byte level; // 0
    private byte rarity; // 1 - the client refuses to drop or trade above 10 [006303F0]
    private final byte[] addOptions = new byte[3]; // 2
    private final short[] options = new short[3]; // 5

    /**
     * @param item may be null, which writes zeros
     */
    public static void encode(EndianWriter w, Item item) {
        if (item == null) w.skip(Size);
        else item.getStats().encode(w);
    }

    public void encode(EndianWriter w) {
        w.write(level);
        w.write(rarity);
        for (byte b : addOptions) w.write(b);
        for (short s : options) w.writeShort(s);
    }

    public void set(ItemStats o) {
        level = o.level;
        rarity = o.rarity;
        System.arraycopy(o.addOptions, 0, addOptions, 0, 3);
        System.arraycopy(o.options, 0, options, 0, 3);
    }

    /**
     * @return true for an item as it comes from a shop; only these can share a slot
     */
    public boolean isPlain() {
        return level == 0 && rarity == 0
                && (addOptions[0] | addOptions[1] | addOptions[2]) == 0
                && (options[0] | options[1] | options[2]) == 0;
    }

    public byte getLevel() {
        return level;
    }

    public void setLevel(byte level) {
        this.level = level;
    }

    public byte getRarity() {
        return rarity;
    }

    public void setRarity(byte rarity) {
        this.rarity = rarity;
    }

    public byte getAddOption(int i) {
        return addOptions[i];
    }

    public void setAddOption(int i, byte value) {
        addOptions[i] = value;
    }

    public short getOption(int i) {
        return options[i];
    }

    public void setOption(int i, short value) {
        options[i] = value;
    }
}
