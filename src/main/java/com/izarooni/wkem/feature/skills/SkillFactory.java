package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.io.DataReader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Loads value/basemagicdata.dat [004117B0]
 * <pre>
 * 0 int32  signed sum of every byte from offset 4
 * 4 uint8  version, 5
 * 5 int32  amount of records
 * 9        records
 * </pre>
 */
public class SkillFactory {

    static final int RecordSize = 21060;
    static final int HeaderSize = 9;
    static final int Version = 5;
    /** ids are used as an index by the client */
    public static final int MaxSkillID = 800;
    public static final int LevelCount = 50;

    private static final Charset CodePage = Charset.forName("Windows-1252");
    private static TemplateSkill[] skills = new TemplateSkill[MaxSkillID];

    private SkillFactory() {
    }

    /**
     * @return null if there's no such skill
     */
    public static TemplateSkill get(int skillID) {
        return skillID < 0 || skillID >= MaxSkillID ? null : skills[skillID];
    }

    public static Stream<TemplateSkill> getSkills() {
        return Arrays.stream(skills).filter(Objects::nonNull);
    }

    public static int load(File file) throws IOException {
        byte[] data;
        try (InputStream in = DataReader.openFile(file)) {
            data = in.readAllBytes();
        }
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (data.length < HeaderSize || data[4] != Version) {
            throw new IOException("unsupported version of " + file);
        }
        int count = b.getInt(5);
        if (count < 0 || data.length != HeaderSize + (long) count * RecordSize) {
            throw new IOException(String.format("%s has %d bytes, too few or many for %d records", file, data.length, count));
        }
        int sum = 0;
        for (int i = 4; i < data.length; i++) sum += data[i];
        if (sum != b.getInt(0)) {
            throw new IOException("checksum mismatch of " + file);
        }
        TemplateSkill[] loaded = new TemplateSkill[MaxSkillID];
        for (int i = 0; i < count; i++) {
            TemplateSkill t = read(b, HeaderSize + i * RecordSize);
            if (t.id < 0 || t.id >= MaxSkillID || t.maxLevel < 0 || t.maxLevel > LevelCount) {
                throw new IOException("invalid record " + i + " in " + file);
            }
            loaded[t.id] = t;
        }
        skills = loaded;
        return count;
    }

    private static TemplateSkill read(ByteBuffer b, int o) {
        TemplateSkill t = new TemplateSkill();
        t.id = b.getInt(o);
        t.kind = b.getInt(o + 28);
        t.effectKind = b.getInt(o + 32);
        t.effectType = b.getInt(o + 36);
        t.owner = b.getInt(o + 40);
        t.classNo = b.getInt(o + 44);
        t.name = string(b, o + 60, 20);
        t.description = string(b, o + 80, 512);
        t.requiredSkills = ints(b, o + 592, 3);
        t.requiredSkillLevels = ints(b, o + 604, 3);
        t.target = b.getInt(o + 628);
        t.weaponType = b.getInt(o + 632);
        t.maxLevel = b.getInt(o + 640);
        t.element = b.getInt(o + 17244);
        t.maxTargets = b.getInt(o + 19064);

        t.cooldown = levels(b, o + 644);
        t.duration = levels(b, o + 1244);
        t.str = levels(b, o + 2044);
        t.dex = levels(b, o + 2244);
        t.intelligence = levels(b, o + 2444);
        t.wisdom = levels(b, o + 3044);
        t.elementDamage = elements(b, o + 3244);
        t.elementSkillDamage = elements(b, o + 4844);
        t.elementResistance = elements(b, o + 5644);
        t.speed = new float[LevelCount];
        for (int i = 0; i < LevelCount; i++) t.speed[i] = b.getFloat(o + 6444 + i * 4);
        t.heal = levels(b, o + 8044);
        t.healMp = levels(b, o + 8244);
        t.maxHp = levels(b, o + 8644);
        t.maxMp = levels(b, o + 8844);
        t.skillDamage = levels(b, o + 9644);
        t.attack = levels(b, o + 9844);
        t.defense = levels(b, o + 10044);
        t.skillPointCost = levels(b, o + 10644);
        t.zedCost = levels(b, o + 10844);
        t.evasion = levels(b, o + 11044);
        t.hitRate = levels(b, o + 11244);
        t.hpCost = levels(b, o + 12044);
        t.mpCost = levels(b, o + 12244);
        t.ammoCost = levels(b, o + 12844);
        t.percent = levels(b, o + 13044);
        t.magicAttack = levels(b, o + 13244);
        t.chance = levels(b, o + 14044);
        t.requiredLevel = levels(b, o + 14244);
        t.hpFluctuation = levels(b, o + 14444);
        t.mpFluctuation = levels(b, o + 14644);
        t.hpFluctuationTime = levels(b, o + 14844);
        t.mpFluctuationTime = levels(b, o + 15044);
        t.affectedStat = levels(b, o + 15444);
        t.statIncrease = levels(b, o + 15644);
        t.criticalDamage = levels(b, o + 17648);
        return t;
    }

    private static int[] ints(ByteBuffer b, int offset, int count) {
        int[] v = new int[count];
        for (int i = 0; i < count; i++) v[i] = b.getInt(offset + i * 4);
        return v;
    }

    private static int[] levels(ByteBuffer b, int offset) {
        return ints(b, offset, LevelCount);
    }

    private static int[][] elements(ByteBuffer b, int offset) {
        int[][] v = new int[4][];
        for (int i = 0; i < v.length; i++) v[i] = levels(b, offset + i * LevelCount * 4);
        return v;
    }

    private static String string(ByteBuffer b, int offset, int size) {
        int length = 0;
        while (length < size && b.get(offset + length) != 0) length++;
        return new String(b.array(), offset, length, CodePage).trim();
    }
}
