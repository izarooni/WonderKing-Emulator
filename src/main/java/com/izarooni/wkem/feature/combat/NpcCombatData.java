package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;

/**
 * The part of basenpcstatdata.dat that is only needed for combat
 */
public class NpcCombatData {

    static final int TypeBreakable = 7;
    private static final int TypeUntouchable = 11;
    private static final int HeaderSize = 9;
    private static final int RecordSize = 792;
    private static final int MaxLoot = 20;

    public static class Loot {
        public final short itemID;
        public final int quantity;

        Loot(short itemID, int quantity) {
            this.itemID = itemID;
            this.quantity = quantity;
        }
    }

    private static HashMap<Integer, NpcCombatData> npcs = new HashMap<>();

    int id;
    int type;
    int protection; // 2: can't be hit [00443FF0]
    int weakness; // most damage that a negative elemental resistance adds [00444090]
    int knockback; // distance
    float knockbackSeconds;
    int minMoney, maxMoney, moneyChance;
    int[] items, chances, quantities;

    public static NpcCombatData get(int id) {
        return npcs.get(id);
    }

    static int size() {
        return npcs.size();
    }

    static void load() throws IOException {
        byte[] data;
        try (FileInputStream fin = DataReader.openFile(new File("value", "basenpcstatdata.dat"))) {
            data = fin.readAllBytes();
        }
        EndianReader reader = new EndianReader(data);
        int count = reader.readInt(5);
        HashMap<Integer, NpcCombatData> loaded = new HashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            int offset = HeaderSize + i * RecordSize;
            NpcCombatData npc = new NpcCombatData();
            npc.id = reader.readInt(offset + 4);
            npc.type = reader.readInt(offset + 8);
            npc.knockback = reader.readInt(offset + 776) > 0 ? 0 : reader.readInt(offset + 40); // 776 - never pushed
            npc.knockbackSeconds = Float.intBitsToFloat(reader.readInt(offset + 48));
            for (int j = 0; j < 4; j++) npc.weakness = Math.max(npc.weakness, -reader.readInt(offset + 100 + j * 4));
            // The client doesn't use the money and chance fields. Their meaning is a guess from the values:
            // min is never above max and no chance is above 100.
            npc.minMoney = reader.readInt(offset + 192);
            npc.maxMoney = reader.readInt(offset + 196);
            npc.moneyChance = reader.readInt(offset + 200);
            int drops = Math.max(0, Math.min(MaxLoot, reader.readInt(offset + 204)));
            npc.items = new int[drops];
            npc.chances = new int[drops];
            npc.quantities = new int[drops];
            for (int j = 0; j < drops; j++) {
                npc.items[j] = reader.readInt(offset + 208 + j * 4);
                npc.chances[j] = reader.readInt(offset + 288 + j * 4);
                npc.quantities[j] = reader.readInt(offset + 368 + j * 4);
            }
            npc.protection = reader.readInt(offset + 724);
            loaded.put(npc.id, npc);
        }
        npcs = loaded;
    }

    // [00443FF0]
    boolean isAttackable() {
        return type != TypeUntouchable && protection != 2 && id != 194;
    }

    boolean isMovedByHits() {
        if (knockback < 1) return false;
        switch (id) {
            // these have a distance, but the client doesn't use it for them [0048C6A0] [0048C8C0] [0048CFC0]
            case 29: case 38: case 53: case 54: case 55: case 194: case 205: case 210: case 222: case 275: case 276:
            case 277: case 278: case 327: case 328: case 348: case 478:
                return false;
            default:
                return true;
        }
    }

    List<Loot> roll(Random rng) {
        return roll(rng, 100);
    }

    /**
     * @param rate percentage of the usual chance of each item
     */
    public List<Loot> roll(Random rng, int rate) {
        List<Loot> loot = new ArrayList<>();
        if (maxMoney > 0 && rng.nextInt(100) < moneyChance) {
            int amount = minMoney + rng.nextInt(Math.max(0, maxMoney - minMoney) + 1);
            // the client reads 16 bits
            while (amount > 0) {
                int part = Math.min(amount, 0xFFFF);
                loot.add(new Loot(MapDrops.MoneyItem, part));
                amount -= part;
            }
        }
        for (int i = 0; i < items.length; i++) {
            if (rng.nextInt(100) >= chances[i] * rate / 100) continue;
            if (ItemFactory.getBaseItem((short) items[i]) == null) continue;
            loot.add(new Loot((short) items[i], Math.max(1, quantities[i])));
        }
        return loot;
    }
}
