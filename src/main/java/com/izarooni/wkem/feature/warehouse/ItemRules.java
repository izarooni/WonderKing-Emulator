package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * The fields of baseitemdata.dat the client checks before it lets an item into the warehouse [00537E50]
 */
class ItemRules {

    private static final int RecordSize = 932;
    private static final Map<Short, ItemRules> rules = new HashMap<>();

    final int category; // 4 - 0 to 2: equip inventory, 3 to 5: item inventory
    final int type; // 8
    private final int maxStack; // 64

    private ItemRules(int category, int type, int maxStack) {
        this.category = category;
        this.type = type;
        this.maxStack = maxStack;
    }

    static void load() throws IOException {
        try (FileInputStream fin = DataReader.openFile(new File("value", "baseitemdata.dat"))) {
            EndianReader r = new EndianReader(fin.readAllBytes());
            r.seek(5);
            int count = r.readInt();
            rules.clear();
            for (int i = 0; i < count; i++) {
                int offset = 9 + i * RecordSize;
                rules.put((short) r.readUnsignedInt(offset), new ItemRules(
                        (int) r.readUnsignedInt(offset + 4),
                        (int) r.readUnsignedInt(offset + 8),
                        (int) r.readUnsignedInt(offset + 64)));
            }
        }
    }

    static ItemRules get(short itemID) {
        return rules.get(itemID);
    }

    /**
     * @return the inventory the client keeps the item in, or null if it can't be picked up at all
     */
    StorageType getInventory() {
        if (category >= 0 && category <= 2) return StorageType.Equip;
        if (category >= 3 && category <= 5) return StorageType.Item;
        return null;
    }

    /**
     * Mixers and recipe books: "Cannot store in warehouse."
     */
    boolean isStorable() {
        return type != 47 && type != 48;
    }

    int getMaxStack() {
        return Math.max(1, maxStack);
    }
}
