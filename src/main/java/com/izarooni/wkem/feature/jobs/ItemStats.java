package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * The fields of baseitemdata.dat that change character stats. The offsets come from the client's own
 * calculation [0046BFC0] and the names from the item tooltip functions [005CD7E0] to [005CF000]
 */
public class ItemStats {

    private static final int RecordSize = 932;
    private static final ItemStats None = new ItemStats();
    private static Map<Integer, ItemStats> items;

    public int type; // 8
    public final int[] jobs = new int[4]; // 88, 24, 28, 32 - required job of each tier, 0 for any [005A7190]
    public int level; // 80
    public int gender; // 84
    public final int[] stats = new int[6]; // 116 - str, dex, int, vit, luk, wis
    public final int[] minElementDamage = new int[4]; // 140 - fire, water, dark, holy
    public final int[] maxElementDamage = new int[4]; // 156
    public final int[] bonusElementDamage = new int[4]; // 172
    public final int[] resistance = new int[4]; // 188
    public int hp, mp; // 264, 268; 204, 208 for the few items that only have those
    public float walkSpeed, jumpSpeed; // 216, 220
    public int defense; // 224
    public int evasion; // 280
    public int hitRate; // 284
    public int magicAttack; // 292
    public int critical; // 296
    public int minAttack, maxAttack; // 308, 312
    public int physicalDamage; // 316

    private ItemStats() {
    }

    static void load() throws IOException {
        try (FileInputStream in = DataReader.openFile(new File("value", "baseitemdata.dat"))) {
            EndianReader r = new EndianReader(in.readAllBytes());
            r.seek(5);
            int count = r.readInt();
            Map<Integer, ItemStats> loaded = new HashMap<>(count * 2);
            for (int i = 0; i < count; i++) {
                int o = 9 + i * RecordSize;
                ItemStats t = new ItemStats();
                t.type = readInt(r, o + 8);
                t.jobs[0] = readInt(r, o + 88);
                read(r, o + 24, t.jobs, 1);
                t.level = readInt(r, o + 80);
                t.gender = readInt(r, o + 84);
                read(r, o + 116, t.stats, 0);
                read(r, o + 140, t.minElementDamage, 0);
                read(r, o + 156, t.maxElementDamage, 0);
                read(r, o + 172, t.bonusElementDamage, 0);
                read(r, o + 188, t.resistance, 0);
                // [0046BFC0] adds 204 and 208, but the tooltips show 264 and 268 and most equipment only has those
                t.hp = readInt(r, o + 264);
                if (t.hp == 0) t.hp = readInt(r, o + 204);
                t.mp = readInt(r, o + 268);
                if (t.mp == 0) t.mp = readInt(r, o + 208);
                t.walkSpeed = Float.intBitsToFloat(readInt(r, o + 216));
                t.jumpSpeed = Float.intBitsToFloat(readInt(r, o + 220));
                t.defense = readInt(r, o + 224);
                t.evasion = readInt(r, o + 280);
                t.hitRate = readInt(r, o + 284);
                t.magicAttack = readInt(r, o + 292);
                t.critical = readInt(r, o + 296);
                t.minAttack = readInt(r, o + 308);
                t.maxAttack = readInt(r, o + 312);
                t.physicalDamage = readInt(r, o + 316);
                loaded.put(readInt(r, o), t);
            }
            items = loaded;
        }
    }

    private static int readInt(EndianReader r, int offset) {
        r.seek(offset);
        return r.readInt();
    }

    private static void read(EndianReader r, int offset, int[] dst, int from) {
        r.seek(offset);
        for (int i = from; i < dst.length; i++) dst[i] = r.readInt();
    }

    public static synchronized ItemStats get(int itemID) {
        if (items == null) {
            try {
                load();
            } catch (IOException e) {
                throw new IllegalStateException("unable to load item stat data", e);
            }
        }
        return items.getOrDefault(itemID & 0xFFFF, None);
    }

    /**
     * Bows, bracers and guns use the range attack fields of the player [0044D090] [0044DCB0]
     */
    public boolean isRangedWeapon() {
        return type == 4 || type == 31 || type == 33 || type == 34 || type == 35;
    }

    /**
     * Arrows, throwing stars and bullets; the client adds their damage to the range attack by itself
     */
    public boolean isAmmunition() {
        return type == 22 || type == 27 || type == 32;
    }
}
