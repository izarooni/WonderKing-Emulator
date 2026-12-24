package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.DynamicStats.Bonus;
import com.izarooni.wkem.life.meta.Element;
import com.izarooni.wkem.life.meta.Stat;

import java.util.Arrays;

/**
 * Adds the bonuses of passive skills and buffs to {@link DynamicStats}. Percentages are of the values before any skill,
 * so the order of the skills doesn't matter.
 */
class SkillBonuses {

    /** "Increases Physical Damage of summoning skills", not of the player */
    private static final int SpiritMastery = 724;

    private final DynamicStats stats;
    private final int minWeapon, maxWeapon, minRange, maxRange, defense, hitRate, evasion, magicAttack, maxHp, maxMp;
    private final float walkSpeed;
    private final int[] baseStats, damage, resistance;

    /**
     * @param stats without any skill
     */
    SkillBonuses(DynamicStats stats) {
        this.stats = stats;
        baseStats = Arrays.stream(Stat.values()).mapToInt(stats::getStat).toArray();
        minWeapon = stats.getMinWeaponAttack();
        maxWeapon = stats.getMaxWeaponAttack();
        minRange = stats.getMinRangeAttack();
        maxRange = stats.getMaxRangeAttack();
        defense = stats.getPDD();
        hitRate = stats.getHitRate();
        evasion = stats.getEvasion();
        magicAttack = stats.getMagicAttack();
        maxHp = stats.getMaxHp();
        maxMp = stats.getMaxMp();
        walkSpeed = stats.getWalkSpeed();
        Element[] elements = Element.values();
        damage = new int[elements.length];
        resistance = new int[elements.length];
        for (Element e : elements) {
            damage[e.ordinal()] = stats.getDamage(e);
            resistance[e.ordinal()] = stats.getResistance(e);
        }
    }

    /**
     * Some passive skills only change other skills or have a condition that isn't in the file
     */
    static boolean isPassiveBonus(TemplateSkill t) {
        if (t == null || t.kind != TemplateSkill.Passive || t.id == SpiritMastery) return false;
        switch (t.effectType) {
            case 2: // Elemental Coating
            case 8: // Poisonous Body
            case 12:
            case 13:
            case 15: // speed
                return true;
            default:
                return false;
        }
    }

    void add(TemplateSkill t, int level, boolean buff) {
        int i = level - 1;
        boolean percent = t.isPercent(level);

        // the client only shows "attack power" and has no separate value for ranged weapons
        stats.addMinWeaponAttack(of(minWeapon, t.attack[i], percent));
        stats.addMaxWeaponAttack(of(maxWeapon, t.attack[i], percent));
        stats.addMinRangeAttack(of(minRange, t.attack[i], percent));
        stats.addMaxRangeAttack(of(maxRange, t.attack[i], percent));
        stats.addPDD(of(defense, t.defense[i], percent));
        stats.addHitRate(of(hitRate, t.hitRate[i], percent));
        stats.addMagicAttack(of(magicAttack, t.magicAttack[i], percent));
        stats.addMaxHp(of(maxHp, t.maxHp[i], percent));
        stats.addMaxMp(of(maxMp, t.maxMp[i], percent));
        for (Element e : Element.values()) {
            int o = e.ordinal();
            stats.addDamage(e, of(damage[o], t.elementDamage[o][i], percent));
            stats.addResistance(e, of(resistance[o], t.elementResistance[o][i], percent));
        }

        // the tooltip of 707, 728 and 745 shows a percentage; the client adds it itself only for 591, which isn't one
        int evasion = of(this.evasion, t.evasion[i], percent);
        if (buff) stats.addBonus(Bonus.Evasion, evasion);
        else stats.addEvasion(evasion);

        addStat(0, t.str[i], percent);
        addStat(1, t.dex[i], percent);
        addStat(2, t.intelligence[i], percent);
        addStat(5, t.wisdom[i], percent);
        if (t.statIncrease[i] != 0) {
            int stat = t.affectedStat[i];
            for (int s = 0; s < baseStats.length; s++) {
                if (stat == 0 || stat - 1 == s) addStat(s, t.statIncrease[i], percent);
            }
        }

        stats.addWalkSpeed(getSpeed(walkSpeed, t, level));
    }

    private void addStat(int stat, int value, boolean percent) {
        // the first bonuses are the six stats in the same order
        stats.addBonus(Bonus.values()[stat], of(baseStats[stat], value, percent));
    }

    private static int of(int base, int value, boolean percent) {
        return percent ? base * value / 100 : value;
    }

    /**
     * @return change of a walking speed [005F8E30]
     */
    static float getSpeed(float base, TemplateSkill t, int level) {
        float value = t.speed[level - 1];
        if (value == 0) return 0;
        return t.isPercent(level) ? value * 0.01f * base : value;
    }
}
