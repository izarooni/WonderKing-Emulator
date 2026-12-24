package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * The part of basemagicdata.dat that is needed to limit damage
 */
public class SkillDamageData {

    static final int MaxLevel = 50;
    private static final int HeaderSize = 9;
    private static final int RecordSize = 21060;
    /**
     * Maximum damage per level: fire, water, dark, holy, physical [0044CB00]
     */
    private static final int[] DamageOffsets = {4844, 5044, 5244, 5444, 9644};

    // damage added to criticals [00453840]
    private static final int CriticalBonusOffset = 17644;

    private static HashMap<Integer, SkillDamageData> skills = new HashMap<>();
    private static HashMap<Integer, SkillDamageData> criticalSkills = new HashMap<>();

    private int kind; // 2: basic attack
    private final int[] damage = new int[MaxLevel];
    private final int[] criticalBonus = new int[MaxLevel];

    static SkillDamageData get(int id) {
        return skills.get(id);
    }

    /**
     * @return skills that add damage to criticals, by id
     */
    static Map<Integer, SkillDamageData> getCriticalSkills() {
        return criticalSkills;
    }

    public static int size() {
        return skills.size();
    }

    public static void load() throws IOException {
        byte[] data;
        try (FileInputStream fin = DataReader.openFile(new File("value", "basemagicdata.dat"))) {
            data = fin.readAllBytes();
        }
        EndianReader reader = new EndianReader(data);
        int count = reader.readInt(5);
        HashMap<Integer, SkillDamageData> loaded = new HashMap<>(count * 2), critical = new HashMap<>();
        for (int i = 0; i < count; i++) {
            int offset = HeaderSize + i * RecordSize;
            SkillDamageData skill = new SkillDamageData();
            skill.kind = reader.readInt(offset + 28);
            for (int table : DamageOffsets) {
                for (int level = 0; level < MaxLevel; level++) {
                    skill.damage[level] = Math.max(skill.damage[level], reader.readInt(offset + table + level * 4));
                }
            }
            boolean bonus = false;
            for (int level = 0; level < MaxLevel; level++) {
                skill.criticalBonus[level] = reader.readInt(offset + CriticalBonusOffset + level * 4);
                bonus |= skill.criticalBonus[level] > 0;
            }
            int id = reader.readInt(offset);
            loaded.put(id, skill);
            if (bonus) critical.put(id, skill);
        }
        skills = loaded;
        criticalSkills = critical;
    }

    boolean isBasicAttack() {
        return kind == 2;
    }

    /**
     * @param level 1 to {@link #MaxLevel}
     */
    int getDamage(int level) {
        return damage[level - 1];
    }

    /**
     * Entry 1 of this table is for level 1, unlike the damage tables which start with it. The client doesn't subtract 1
     *
     * @param level 1 to {@link #MaxLevel}
     */
    int getCriticalBonus(int level) {
        return Math.max(criticalBonus[level - 1], criticalBonus[Math.min(level, MaxLevel - 1)]);
    }
}
