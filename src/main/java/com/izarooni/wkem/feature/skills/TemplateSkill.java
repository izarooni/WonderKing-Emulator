package com.izarooni.wkem.feature.skills;

/**
 * One record of basemagicdata.dat. Arrays have {@link SkillFactory#LevelCount} entries and are indexed by
 * skill level - 1, except that the costs and requirements of learning the next level are read with the current level.
 */
public class TemplateSkill {

    /** values of {@link #kind} */
    public static final int Active = 0, Passive = 1, BasicAttack = 2;
    /** values of {@link #effectKind} */
    public static final int NoEffect = 0, Buff = 1, Debuff = 2;
    /** value of {@link #effectType}: Skill_Effect also moves the target [00418C90] */
    public static final int MovesTarget = 4;
    /** value of {@link #weaponType} that every weapon satisfies [00606480] */
    public static final int AnyWeapon = 55;

    public int id; // 0
    public int kind; // 28
    public int effectKind; // 32
    public int effectType; // 36
    public int owner; // 40 - 0: player, 1: pet, 2: monster, 3: status
    public int classNo; // 44 - 0: every class, otherwise the job number
    public String name; // 60
    public String description; // 80
    public int[] requiredSkills; // 592
    public int[] requiredSkillLevels; // 604
    public int target; // 628 - 0: self, 1: party, 2: self and party, 3 and 5: enemies
    public int weaponType; // 632
    public int maxLevel; // 640
    public int element; // 17244 - 0: none, otherwise ordinal of Element + 1
    public int maxTargets; // 19064 - 0: default

    // names are those of the client's tooltips [005FB000 - 00601700]
    public int[] cooldown; // 644 - seconds
    public int[] duration; // 1244 - seconds
    public int[] str; // 2044
    public int[] dex; // 2244
    public int[] intelligence; // 2444
    public int[] wisdom; // 3044
    public int[][] elementDamage; // 3244, 3444, 3644, 3844
    public int[][] elementSkillDamage; // 4844, 5044, 5244, 5444 - upper bound of the damage of the skill itself
    public int[][] elementResistance; // 5644, 5844, 6044, 6244
    public float[] speed; // 6444
    public int[] heal; // 8044
    public int[] healMp; // 8244
    public int[] maxHp; // 8644
    public int[] maxMp; // 8844
    public int[] skillDamage; // 9644 - upper bound of the damage of the skill itself
    public int[] attack; // 9844
    public int[] defense; // 10044
    public int[] skillPointCost; // 10644
    public int[] zedCost; // 10844
    public int[] evasion; // 11044
    public int[] hitRate; // 11244
    public int[] hpCost; // 12044
    public int[] mpCost; // 12244
    public int[] ammoCost; // 12844
    public int[] percent; // 13044 - if not 0, bonuses are percentages
    public int[] magicAttack; // 13244
    public int[] chance; // 14044 - percentage
    public int[] requiredLevel; // 14244
    public int[] hpFluctuation; // 14444
    public int[] mpFluctuation; // 14644
    public int[] hpFluctuationTime; // 14844 - seconds
    public int[] mpFluctuationTime; // 15044 - seconds
    public int[] affectedStat; // 15444 - 1: str, 2: dex, 3: int, 0: all
    public int[] statIncrease; // 15644
    public int[] criticalDamage; // 17648

    /**
     * Potions, transformations and the like are also in the file but cost no skill points
     */
    public boolean isLearnable() {
        return owner == 0 && maxLevel > 0 && skillPointCost[0] > 0 && !name.contains("(x)");
    }

    public boolean isPercent(int level) {
        return percent[level - 1] != 0;
    }

    @Override
    public String toString() {
        return "TemplateSkill{id=" + id + ", name='" + name + "', classNo=" + classNo + ", maxLevel=" + maxLevel + '}';
    }
}
